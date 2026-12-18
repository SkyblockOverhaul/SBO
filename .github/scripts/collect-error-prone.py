#!/usr/bin/env python3
"""Pass Gradle output to setup-java, routing Error Prone diagnostics to SARIF only."""

import json
import re
import sys
from pathlib import Path


# Error Prone prefixes its diagnostics with a check name, e.g. [OperatorPrecedence].
# Leave ordinary javac diagnostics (including lowercase -Xlint keys) untouched.
DIAGNOSTIC = re.compile(r"^(.+\.java):(\d+): (warning|error): \[([A-Z]\w*)\] (.+)$")


def collect(lines):
    rules = {}
    results = []
    for line in lines:
        match = DIAGNOSTIC.match(line)
        if not match:
            sys.stdout.write(line)
            continue

        path, number, level, check, message = match.groups()
        # Keep the diagnostic readable without triggering setup-java's file:line: warning: matcher.
        print(f"{path}:{number}: Error Prone {level}: [{check}] {message}")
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
    report = collect(sys.stdin)
    Path(sys.argv[1]).write_text(json.dumps(report) + "\n")
