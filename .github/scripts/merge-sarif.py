#!/usr/bin/env python3
"""Merge one analyzer's reports across shared and Minecraft-specific source sets."""

import json
import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SOURCE = re.compile(r"(?:^|/)(?:build/(?:generated/bloom|preprocessed)|src)/((?:main|test)/(?:kotlin|java)/.+)$")


def normalize_source_paths(result: dict) -> None:
    for location in result.get("locations", []):
        physical = location.get("physicalLocation", {})
        artifact = physical.get("artifactLocation", {})
        match = SOURCE.search(artifact.get("uri", "").replace("\\", "/"))
        if match:
            artifact["uri"] = f"src/{match[1]}"


def finding_key(result: dict) -> tuple:
    primary = result.get("locations", [{}])[0].get("physicalLocation", {})
    artifact = primary.get("artifactLocation", {})
    region = primary.get("region", {})
    return (result.get("ruleId"), artifact.get("uri"), region.get("startLine"),
            region.get("startColumn"), result.get("message", {}).get("text"))


def main() -> None:
    if len(sys.argv) == 1:
        reports = [(p.relative_to(ROOT).parts[1], p)
                   for p in sorted(ROOT.glob("versions/*/build/reports/detekt/*.sarif"))]
        output = ROOT / "sarif-output/detekt.sarif"
    else:
        directory = Path(sys.argv[1])
        versions = json.loads(sys.argv[2])
        if not versions:
            sys.exit("No Minecraft targets configured for Error Prone.")
        reports = [(version, directory / f"{version}.sarif") for version in versions]
        missing = [version for version, path in reports if not path.is_file()]
        if missing:
            sys.exit(f"Missing Error Prone reports for {', '.join(missing)}. Re-run all jobs to regenerate them.")
        output = ROOT / "sarif-output/error-prone.sarif"
    if not reports:
        return

    rules = {}
    results = []
    targets_by_finding = {}
    merged = None
    for target, report in reports:
        document = json.loads(report.read_text())
        if merged is None:
            merged = document
        for run in document["runs"]:
            for rule in run["tool"]["driver"].get("rules", []):
                rules.setdefault(rule["id"], rule)

            for result in run.get("results", []):
                normalize_source_paths(result)
                # Rule indices refer to each input's rule order. ruleId survives the merge.
                if "ruleId" in result:
                    result.pop("ruleIndex", None)
                key = finding_key(result)
                # Preserve repeated findings from the first target while
                # skipping copies reported by other Minecraft versions.
                targets = targets_by_finding.setdefault(key, [])
                if target not in targets:
                    targets.append(target)
                if targets[0] == target:
                    result.setdefault("properties", {})["sboTargets"] = targets
                    results.append(result)

    run = merged["runs"][0]
    merged["runs"] = [run]
    run["tool"]["driver"]["rules"] = list(rules.values())
    run["results"] = results
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(merged, indent=2) + "\n")
    print(f"Merged {len(reports)} SARIF reports into {output.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
