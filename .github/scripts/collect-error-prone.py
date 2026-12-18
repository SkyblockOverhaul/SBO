#!/usr/bin/env python3
"""Pass Gradle output to setup-java, routing Error Prone diagnostics to SARIF only."""

import json
import re
import sys
from pathlib import Path


# Error Prone prefixes its diagnostics with a check name, e.g. [OperatorPrecedence].
# Leave ordinary javac diagnostics (including lowercase -Xlint keys) untouched.
DIAGNOSTIC = re.compile(r"^(.+\.java):(\d+): (warning|error): \[([A-Z]\w*)\] (.+)$")


def forward_log(lines):
    # Keep diagnostics readable without triggering setup-java's file:line: warning: matcher.
    for line in lines:
        sys.stdout.write(DIAGNOSTIC.sub(r"\1:\2: Error Prone \3: [\4] \5", line))


def collect(lines):
    rules = {}
    results = []
    for line in lines:
        match = DIAGNOSTIC.match(line)
        if not match:
            continue
        path, number, level, check, message = match.groups()
        rules[check] = {"id": check, "helpUri": f"https://errorprone.info/bugpattern/{check}"}
        results.append({
            "ruleId": check,
            "level": level,
            "message": {"text": message},
            "locations": [{"physicalLocation": {
                "artifactLocation": {"uri": path},
                "region": {"startLine": int(number)},
            }}],
        })

    return {"version": "2.1.0", "runs": [{
        "tool": {"driver": {"name": "Error Prone", "rules": list(rules.values())}},
        "results": results,
    }]}


if __name__ == "__main__":
    forward_log(sys.stdin)
    # Read only task outputs so live and cached compilations follow the same path.
    reports = sorted(Path(sys.argv[1]).glob("*.txt"))
    if not reports:
        sys.exit("No Java compile reports found. Refusing to report a clean scan.")
    report = collect(line for path in reports for line in path.read_text().splitlines())
    Path(sys.argv[2]).write_text(json.dumps(report) + "\n")
