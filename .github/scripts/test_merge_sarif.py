"""Exercise both merge-sarif.py entry points without building Minecraft sources."""

import json
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class MergeSarifTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.script = self.root / ".github/scripts/merge-sarif.py"
        self.script.parent.mkdir(parents=True)
        shutil.copyfile(Path(__file__).with_name(self.script.name), self.script)
        (self.root / "versions").mkdir()
        (self.root / "versions/mainProject").write_text("base\n")
        (self.root / "root.gradle").write_text("""
            def a = createNode("base", 1, null)
            def b = createNode("middle", 2, null)
            def c = createNode("leaf", 3, null)
            def d = createNode("sibling", 4, null)
            def e = createNode("child", 5, null)
            e.link(c, null)
            c.link(b, null)
            a.link(b, null)
            d.link(a, null)
        """)

    def test_detekt(self):
        self.check_merge("detekt", "main/kotlin/Box.kt", "build/generated/bloom")

    def test_error_prone(self):
        self.check_merge("error-prone", "test/java/Box.java", "build/preprocessed")

    def check_merge(self, tool, path, generated):
        for directory in ("src", "versions/middle/src", "versions/sibling/src"):
            source = self.root / directory / path
            source.parent.mkdir(parents=True)
            source.touch()

        def finding(uri):
            return {"ruleId": "Test", "ruleIndex": 0, "message": {"text": "same warning"},
                    "locations": [{"physicalLocation": {"artifactLocation": {"uri": uri},
                                                        "region": {"startLine": 40}}}]}

        targets = ["base", "child", "leaf", "middle", "sibling"]
        for target in targets:
            if tool == "detekt":
                report = self.root / "versions" / target / "build/reports/detekt/main.sarif"
            else:
                report = self.root / f"{target}.sarif"
            report.parent.mkdir(parents=True, exist_ok=True)
            uri = f"file:///runner/versions/{target}/{generated}/{path}"
            results = [finding(uri)]
            if target == "child":
                # Preserve repeats in the first report, even for project-relative paths.
                results.append(finding(f"{generated}/{path}"))
            run = {"tool": {"driver": {"name": tool, "rules": [{"id": "Test"}]}}, "results": results}
            report.write_text(json.dumps({"version": "2.1.0", "runs": [run]}))

        args = [] if tool == "detekt" else [self.root, json.dumps(targets)]
        subprocess.run([sys.executable, self.script, *args], cwd=self.root, check=True)
        output = self.root / "sarif-output" / f"{tool}.sarif"
        results = json.loads(output.read_text())["runs"][0]["results"]
        locations = [r["locations"][0]["physicalLocation"] for r in results]
        self.assertEqual([loc["artifactLocation"]["uri"] for loc in locations], [
            f"src/{path}", f"versions/middle/src/{path}", f"versions/middle/src/{path}",
            f"versions/sibling/src/{path}",
        ])
        self.assertTrue(all(loc["region"]["startLine"] == 40 for loc in locations))
        self.assertFalse(any("ruleIndex" in r for r in results))


if __name__ == "__main__":
    unittest.main()
