"""Run with python3 -B -m unittest discover -s .github/scripts."""

import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import analysis as a


BASE, HEAD, MERGE = "1" * 40, "2" * 40, "3" * 40
REPO = {"full_name": "owner/SBO", "id": 11}
FORK = {"full_name": "fork/SBO", "id": 12}
KT = "versions/test-next/src/main/kotlin/Example.kt"
JAVA = "src/main/java/Example.java"


def sarif(tool, rows):
    results = [{
        "ruleId": rule, "message": {"text": message},
        "locations": [{"physicalLocation": {"artifactLocation": {"uri": path},
                                            "region": {"startLine": line}}}],
    } for rule, path, line, message in rows]
    return {"runs": [{"tool": {"driver": {"name": "detekt" if tool == "detekt" else "Error Prone"}},
                      "results": results}]}


def archive(tool, rows, filename=None):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(filename or tool + ".sarif", json.dumps(sarif(tool, rows)))
    return stream.getvalue()


class Reporting(unittest.TestCase):
    def setUp(self):
        self.enterContext(patch.dict(os.environ, GITHUB_REPOSITORY=REPO["full_name"]))
        self.run_data = {
            "id": 22, "repository": REPO, "head_repository": FORK, "head_branch": "fix",
            "path": a.WORKFLOW, "conclusion": "success", "event": "pull_request",
            "head_sha": HEAD, "created_at": "2026-01-01", "pull_requests": [],
        }
        self.pr = {
            "number": 405, "merge_commit_sha": MERGE, "state": "open",
            "base": {"repo": REPO, "ref": "dev", "sha": BASE},
            "head": {"repo": FORK, "ref": "fix", "sha": HEAD},
        }
        self.files = [{"filename": KT, "status": "modified", "additions": 1, "deletions": 0,
                       "patch": "@@ -3,2 +3,3 @@\n context\n+added\n context"}]
        self.checks = [
            {"id": i, "name": name, "app": {"slug": "github-advanced-security"},
             "status": "completed", "conclusion": "success", "started_at": "2026-01-02",
             "output": {"summary": "[View all](?query=pr%3A405+tool%3A...)"}}
            for i, name in enumerate(("detekt", "Error Prone"))]
        self.data = {
            "pulls?state=open&head=fork%3Afix": [self.pr], "pulls/405": self.pr,
            f"git/commits/{MERGE}": {"parents": [{"sha": BASE}, {"sha": HEAD}]},
            f"actions/workflows/build.yml/runs?event=push&branch=dev&head_sha={BASE}&status=success":
                {"workflow_runs": [{"id": 21, "event": "push", "head_branch": "dev",
                                    "path": a.WORKFLOW, "head_sha": BASE, "conclusion": "success"}]},
            f"compare/{BASE}...{MERGE}": {"files": self.files},
            f"commits/{HEAD}/check-runs?filter=all": {"check_runs": self.checks},
            "check-runs/0/annotations": [{"path": KT, "start_line": 7, "end_line": 9}],
            "check-runs/1/annotations": [],
            "pulls/405/files": self.files,
            "pulls/405/comments": [{"user": {"login": "github-advanced-security[bot]"},
                                    "path": KT, "line": 15, "start_line": 12}],
            "issues/405/comments": [],
        }
        for sha in [MERGE, HEAD]:
            self.data[f"git/trees/{sha}?recursive=1"] = {
                "truncated": False, "tree": [{"path": path, "mode": "100644", "sha": "blob"} for path in (KT, JAVA)]}
        self.artifacts(21, BASE, [("Rule", KT, 20, "same"), ("Fixed", JAVA, 1, "gone")], [])
        self.artifacts(22, MERGE, [("Rule", KT, i, "same") for i in [4, 21]]
                       + [("Warn", KT, i, "message") for i in [3, 5, 8, 14, 32, 32]],
                       [("Check", JAVA, 23, "unsafe | @all\n::error::")])
        self.writes = []
        self.enterContext(patch.object(a, "api", self.api))

    def artifacts(self, run_id, sha, detekt, java):
        artifacts = []
        for i, (tool, rows) in enumerate([("detekt", detekt), ("error-prone", java)]):
            key = run_id * 10 + i
            data = archive(tool, rows)
            self.data[f"actions/artifacts/{key}/zip"] = data
            artifacts.append({"name": f"analysis-{tool}-{sha}", "id": key,
                              "size_in_bytes": len(data), "expired": False})
        self.data[f"actions/runs/{run_id}/artifacts"] = {"artifacts": artifacts}

    def api(self, path, *, raw=False, method="GET", body=None):
        if method != "GET":
            self.writes.append((method, path, body))
            return
        key = path.split("per_page=")[0].rstrip("?&")
        self.assertIn(key, self.data)
        return self.data[key]

    def test_fork_to_comment_and_reruns(self):
        report = a.compare(self.run_data)
        self.assertFalse(self.writes)
        self.assertEqual(report["rows"], [("detekt", "Warn", KT, 32), ("error-prone", "Check", JAVA, 23)])
        self.data["issues/405/comments"].append({"user": {"login": "author"}, "body": a.MARKER + "\n"})
        a.comment(self.run_data, report)
        method, endpoint, body = self.writes.pop()
        self.assertEqual((method, endpoint), ("POST", "issues/405/comments"))
        self.assertIn(HEAD, body)
        self.assertNotIn("@all", body)
        self.data["issues/405/comments"].append({"id": 42, "user": {"login": "github-actions[bot]"}, "body": body})
        a.comment(self.run_data, report)
        self.assertFalse(self.writes)
        report["rows"].pop()
        a.comment(self.run_data, report)
        self.assertEqual(self.writes.pop()[:2], ("PATCH", "issues/comments/42"))
        report["rows"].clear()
        a.comment(self.run_data, report)
        self.assertEqual(self.writes, [("DELETE", "issues/comments/42", None)])

    def test_stale_pr_base(self):
        self.pr["base"]["sha"] = "9" * 40
        a.comment(self.run_data, a.compare(self.run_data))
        self.assertIn(BASE[:8], self.writes[0][2])

    def test_summary_and_missing_baseline(self):
        self.pr["base"]["sha"] = "9" * 40
        with tempfile.TemporaryDirectory() as temp:
            event, output = Path(temp, "event"), Path(temp, "summary")
            event.write_text(json.dumps({"pull_request": self.pr}))
            self.enterContext(patch.dict(os.environ, GITHUB_EVENT_PATH=str(event), GITHUB_RUN_ID="22",
                                         GITHUB_SHA=MERGE, GITHUB_STEP_SUMMARY=str(output)))
            self.enterContext(patch.object(sys, "argv", ["analysis.py", "summary"]))
            a.main()
            text = output.read_text()
            self.assertIn("| Detekt | 7 | 1 | 1 |", text)
            self.assertIn(f"{BASE}/{JAVA}#L1", text)
            self.assertIn("unsafe │ @all ::error::", text)
            self.data["actions/runs/21/artifacts"]["artifacts"][0]["expired"] = True
            output.write_text("")
            a.main()
            self.assertIn("### Current (9)", output.read_text())
            with self.assertRaises(ValueError):
                a.compare(self.run_data)

    def test_duplicate_before_shifted_context(self):
        self.artifacts(21, BASE, [("Rule", KT, 4, "same")], [])
        for line in (4, 2):
            with self.subTest(line=line):
                self.artifacts(22, MERGE, [("Rule", KT, i, "same") for i in (line, 5)], [])
                groups = a.comparison(BASE, MERGE, a.reports(22, MERGE))
                expected = [("detekt", "Rule", KT, 2)] if line == 2 else []
                self.assertEqual(a.compare(self.run_data)["rows"], expected)
                self.assertEqual([f.line for f in groups["New"]], [line])
                self.assertEqual([f.line for f in groups["Existing"]], [5])

    def test_original_line_across_hunks(self):
        diff = ("@@ -0,0 +1 @@\n+first\n@@ -2 +2,0 @@\n-removed\n"
                "@@ -4,3 +4,2 @@ function\n before\n-deleted\n after\n"
                "\\ No newline at end of file")
        self.assertEqual([a.original_line(i, diff) for i in range(1, 7)],
                         [None, 1, 3, 4, 6, 7])
        self.assertIsNone(a.original_line(6, "@@ -3,2 +3,3 @@\n context\n+added"))

    def test_renamed_and_shifted(self):
        self.files.append({"filename": JAVA, "previous_filename": "Old.java"})
        self.artifacts(21, BASE, [], [("Check", "Old.java", 2, "same")])
        self.artifacts(22, MERGE, [], [("Check", JAVA, 20, "same")])
        self.assertFalse(a.compare(self.run_data)["rows"])

    def test_no_incomplete_or_unrelated_scans(self):
        check = self.checks[0]
        for change in ({"status": "queued"}, {"output": {"summary": "pr%3A4050+"}},
                       {"started_at": "2025"}, {"app": {"slug": "other"}}):
            with patch.dict(check, change), self.assertRaises(ValueError):
                a.compare(self.run_data)

    def test_incomplete_patch_and_merge_changes(self):
        self.files[0]["additions"] = 2
        self.data[f"git/trees/{HEAD}?recursive=1"]["tree"][1]["sha"] = "different"
        self.assertFalse(a.compare(self.run_data)["rows"])

    def test_stale_or_unrelated_run(self):
        report = a.compare(self.run_data)
        for change in ({"head_sha": "4" * 40}, {"head_repository": dict(FORK, id=99)},
                       {"path": "other.yml"}, {"event": "push"}, {"conclusion": "failure"}):
            with self.assertRaises(ValueError):
                a.comment(dict(self.run_data, **change), report)
        self.data["pulls/405"] = dict(self.pr, merge_commit_sha="5" * 40)
        with self.assertRaises(ValueError):
            a.comment(self.run_data, report)
        self.assertFalse(self.writes)

    def test_job_handoff_and_untrusted_artifacts(self):
        self.artifacts(22, MERGE, [
            ("Injected\nnumber=999", KT, 33, "evil"),
            ("Rule", "src/main/java/Unknown.java", 1, "evil"),
            ("Rule", KT, 34, "ignored\nreport=evil\n::add-mask::evil"),
        ], [])
        with tempfile.TemporaryDirectory() as temp:
            event, output = Path(temp, "event"), Path(temp, "output")
            event.write_text(json.dumps({"workflow_run": self.run_data}))
            self.enterContext(patch.dict(os.environ, GITHUB_EVENT_PATH=str(event), GITHUB_OUTPUT=str(output)))
            with patch.object(sys, "argv", ["analysis.py", "compare"]):
                a.main()
            number, report = output.read_text().splitlines()
            self.assertEqual(number, "number=405")
            self.assertNotIn("evil", report)
            payload = report.removeprefix("report=")
            self.assertEqual(json.loads(payload)["rows"], [["detekt", "Rule", KT, 34]])
            # The writer must never request any artifacts or checks.
            self.data = {k: v for k, v in self.data.items() if k.startswith(("pulls", "issues", "git/commits/"))}
            with patch.dict(os.environ, REPORT=payload), patch.object(sys, "argv", ["analysis.py", "comment"]):
                a.main()
            self.assertEqual(self.writes.pop()[:2], ("POST", "issues/405/comments"))
            with self.assertRaises(ValueError):
                a.comment(self.run_data, dict(json.loads(payload), number=999))
            self.assertFalse(self.writes)

    def test_wrong_merge_or_artifact(self):
        with patch.dict(self.data, {f"git/commits/{MERGE}": {"parents": [{"sha": HEAD}]}}):
            with self.assertRaises(ValueError):
                a.compare(self.run_data)
        self.data["actions/runs/22/artifacts"]["artifacts"][0]["name"] = f"analysis-detekt-{HEAD}"
        with self.assertRaises(ValueError):
            a.compare(self.run_data)

    def test_malicious_input(self):
        with self.assertRaises(ValueError):
            list(a.findings("detekt", archive("detekt", [], "../../detekt.sarif")))
        with patch.object(a, "LIMIT", 10), self.assertRaises(ValueError):
            list(a.findings("detekt", archive("detekt", [])))
        report = a.compare(self.run_data)
        for i, value in enumerate(["other", "Rule\nreport=evil", "src/main/java/../X.java", True]):
            row = list(report["rows"][0])
            row[i] = value
            with self.assertRaises(ValueError):
                a.comment(self.run_data, dict(report, rows=[row]))
        self.assertFalse(self.writes)


class Merger(unittest.TestCase):
    def test_targets(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            script = root / ".github/scripts/merge-sarif.py"
            script.parent.mkdir(parents=True)
            script.write_bytes(Path(__file__).with_name(script.name).read_bytes())
            # Mirror the minimal project metadata read by merge-sarif.py.
            (root / "versions").mkdir()
            (root / "versions" / "mainProject").write_text("test-base\n")
            (root / "root.gradle").write_text(
                'def a = createNode("test-base", 1, null)\n'
                'def b = createNode("test-next", 2, null)\n'
                'a.link(b, null)\n'
            )
            versions = ["test-base", "test-next"]
            for tool in a.TOOLS:
                for version in versions:
                    path = (root / "versions" / version / "build/reports/detekt/main.sarif"
                            if tool == "detekt" else root / f"{version}.sarif")
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text(json.dumps(sarif(tool, [("Rule", JAVA, 9, "message")] * 2)))
                args = [] if tool == "detekt" else [temp, json.dumps(versions)]
                subprocess.run([sys.executable, "-I", script, *args], check=True)
                results = json.loads((root / f"sarif-output/{tool}.sarif").read_text())["runs"][0]["results"]
                self.assertEqual(len(results), 2)
                self.assertTrue(all("sboTargets" not in r.get("properties", {}) for r in results))
