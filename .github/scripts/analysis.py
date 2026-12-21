"""Static analysis summaries and supplementary PR comments. Uses only Python and gh."""

import io
import json
import os
import re
import subprocess
import sys
import zipfile
from collections import defaultdict
from pathlib import Path
from typing import NamedTuple
from urllib.parse import quote, unquote, urlencode

TOOLS = {"detekt": "Detekt", "error-prone": "Error Prone"}
WORKFLOW = ".github/workflows/build.yml"
LIMIT = 8 * 1024 * 1024
MAX_LINE = 10_000_000
MAX_ROWS = 40
HUNK = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@", re.M)
MARKER = "<!-- sbo:analysis-outside-diff:v1 -->"
SHA = re.compile("[a-f0-9]{40}")
SOURCE = re.compile(r"(?:versions/[\w.-]+/)?src/(?:main|test)/(?:java|kotlin)/[\w./-]+\.(?:kt|java)", re.ASCII)
RULE = re.compile(r"[\w.-]{1,100}", re.ASCII)


def api(path, *, raw=False, method="GET", body=None):
    # Never pass artifact data as arguments, expressions, API paths or workflow commands.
    cmd = ["gh", "api", "--method", method, f"repos/{os.environ['GITHUB_REPOSITORY']}/{path}"]
    data = None
    if body is not None:
        cmd.extend(["--input", "-"])
        data = json.dumps({"body": body}).encode()
    output = subprocess.run(cmd, input=data, capture_output=True, check=True, timeout=45).stdout
    return output if raw or not output else json.loads(output)


def pages(path, field=None):
    for page in range(1, 31):
        sep = "&" if "?" in path else "?"
        response = api(f"{path}{sep}per_page=100&page={page}")
        items = response[field] if field else response
        yield from items
        if len(items) < 100:
            return
    raise ValueError("Incomplete API listing")


class Finding(NamedTuple):
    tool: str
    rule: str
    path: str
    line: int
    message: str
    targets: str


def findings(tool, data):
    # Treat even successful fork builds as untrusted. Never extract files to disk.
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        info, = archive.infolist()
        if (info.filename != tool + ".sarif" or info.file_size > LIMIT or info.flag_bits & 1
                or info.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED)):
            raise ValueError("Unexpected SARIF archive")
        with archive.open(info) as stream:
            content = stream.read(LIMIT + 1)
        if len(content) > LIMIT:
            raise ValueError("Oversized report")
    run, = json.loads(content)["runs"]
    if run["tool"]["driver"]["name"].lower() != TOOLS[tool].lower():
        raise ValueError("Unexpected analyzer")
    for result in run["results"]:
        loc = result["locations"][0]["physicalLocation"]
        targets = result.get("properties", {}).get("sboTargets", [])
        line = loc["region"]["startLine"]
        if type(line) is not int or not 1 <= line <= MAX_LINE:
            raise ValueError("Invalid line")
        yield Finding(tool, result["ruleId"], unquote(loc["artifactLocation"]["uri"]),
                      line, result["message"]["text"], ", ".join(targets))


def reports(run_id, sha):
    artifacts = list(pages(f"actions/runs/{run_id}/artifacts", "artifacts"))
    results = []
    for tool in TOOLS:
        artifact, = [a for a in artifacts if a["name"] == f"analysis-{tool}-{sha}"]
        if artifact["expired"] or not 0 < artifact["size_in_bytes"] <= LIMIT:
            raise ValueError("Missing or oversized artifact")
        data = api(f"actions/artifacts/{int(artifact['id'])}/zip", raw=True)
        results.extend(findings(tool, data))
    return results


def baseline(base):
    if not SHA.fullmatch(base):
        raise ValueError("Invalid base SHA")
    runs = api(f"actions/workflows/build.yml/runs?event=push&branch=dev&head_sha={base}&status=success")
    for run in runs["workflow_runs"]:
        if (run["head_sha"] == base and run["path"] == WORKFLOW and run["conclusion"] == "success"
                and run["event"] == "push" and run["head_branch"] == "dev"):
            return reports(run["id"], base)
    raise ValueError("No matching dev run")


def comparison(base, sha, current):
    # pull_request checks the test merge commit, so compare against its exact first parent.
    old = baseline(base)
    files = api(f"compare/{base}...{sha}")["files"]
    if len(files) >= 300:
        raise ValueError("Possibly truncated comparison")
    renamed = {f["previous_filename"]: f["filename"] for f in files if "previous_filename" in f}
    changes = {f["filename"]: f for f in files}
    groups = defaultdict(list)
    for item in old:
        groups[item.tool, item.rule, renamed.get(item.path, item.path), item.message].append(item)

    # Pair unchanged lines first, so an earlier copy doesn't make a pre-existing
    # finding look new. Then match moved occurrences regardless of target or line.
    incoming = defaultdict(list)
    for item in current:
        incoming[item.tool, item.rule, item.path, item.message].append(item)
    new, existing = [], []
    for key, items in incoming.items():
        matches = groups[key]
        if matches and len(items) > len(matches):
            old_lines = {item.line for item in matches}
            file = changes.get(key[2])
            if file is None:
                items.sort(key=lambda item: item.line not in old_lines)
            elif (patch := file.get("patch")) and complete_patch(file, patch):
                items.sort(key=lambda item: original_line(item.line, patch) not in old_lines)
        count = min(len(items), len(matches))
        existing.extend(items[:count])
        new.extend(items[count:])
        del matches[:count]
    return {"New": new, "Existing": existing, "Resolved": [f for q in groups.values() for f in q]}


def complete_patch(file, patch):
    return (len(re.findall(r"^\+", patch, re.M)) == file["additions"]
            and len(re.findall(r"^-", patch, re.M)) == file["deletions"])


def original_line(line, patch):
    old = new = 1
    old_end = new_end = 1
    mapped = None
    for row in patch.removesuffix("\n").split("\n"):
        header = HUNK.match(row)
        if header:
            if (old, new) != (old_end, new_end):
                return None
            left, removed, right, added = header.groups()
            # Empty ranges name the line immediately before the change.
            old = int(left) + (removed == "0")
            new = int(right) + (added == "0")
            if old < old_end or old - old_end != new - new_end:
                return None
            if new_end <= line < new:
                mapped = old_end + line - new_end
            old_end = old + int(removed or 1)
            new_end = new + int(added or 1)
        elif row.startswith(" "):
            if new == line:
                mapped = old
            old += 1
            new += 1
        elif row.startswith("-"):
            old += 1
        elif row.startswith("+"):
            new += 1
        elif row != "\\ No newline at end of file":
            return None
    if (old, new) != (old_end, new_end):
        return None
    return old + line - new if line >= new else mapped


def code(text):
    # Inline code keeps analyzer messages, filenames and mentions inert in Markdown tables.
    return "`" + " ".join(text.split()).replace("`", "'").replace("|", "│") + "`"


def link(path, line, sha):
    url = f"https://github.com/{os.environ['GITHUB_REPOSITORY']}/blob/{sha}/{quote(path)}#L{line}"
    return f"[{code(path.split('/')[-1] + ':' + str(line))}]({url})"


def summary(groups, sha, base):
    lines = ["## Static analysis", ""]
    if base:
        lines.append(f"Compared with dev at {code(base[:8])}." if "New" in groups else
                     "No complete baseline available. Showing all current findings.")
    lines += ["", "| Analyzer | " + " | ".join(groups) + " |", "|---|" + "---:|" * len(groups)]
    for tool, label in TOOLS.items():
        counts = [str(sum(f.tool == tool for f in items)) for items in groups.values()]
        lines.append(f"| {label} | " + " | ".join(counts) + " |")
    for title, items in groups.items():
        if not items:
            continue
        lines.extend(["", f"### {title} ({len(items)})", "",
                      "| Analyzer | Location | Rule | Description | Targets |", "|---|---|---|---|---|"])
        for f in items:
            location = link(f.path, f.line, base if title == "Resolved" else sha)
            lines.append(f"| {TOOLS[f.tool]} | {location} | {code(f.rule)} | {code(f.message)} | {code(f.targets or 'unknown')} |")
    # Stay under GitHub's per-step summary limit.
    data = "\n".join(lines).encode()
    if len(data) > 990000:
        data = data[:990000].rsplit(b"\n", 1)[0] + b"\n\nMore results in the SARIF artifacts."
    return data.decode() + "\n"


def pull_request(run):
    # For fork builds workflow_run.pull_requests may be empty. Never take a PR number
    # from a downloaded report. Resolve it independently in both jobs.
    repo = os.environ["GITHUB_REPOSITORY"]
    if (run["event"] != "pull_request" or run["conclusion"] != "success"
            or run["path"] != WORKFLOW or run["repository"]["full_name"] != repo):
        raise ValueError("Unexpected run")
    source = run["head_repository"]
    owner = source["full_name"].split("/")[0]
    query = urlencode({"state": "open", "head": f"{owner}:{run['head_branch']}"})
    pr, = [p for p in pages("pulls?" + query) if p["head"]["repo"]
           and p["head"]["repo"]["id"] == source["id"]
           and p["head"]["ref"] == run["head_branch"] and p["head"]["sha"] == run["head_sha"]]
    if (pr["base"]["repo"]["full_name"] != repo or pr["base"]["ref"] != "dev"
            or pr["state"] != "open" or not SHA.fullmatch(pr["merge_commit_sha"] or "")):
        raise ValueError("Not an open dev PR with a test merge")
    return pr


def excluded_lines(run, number):
    # Never compete for a diff location, even if a review is delayed or paginated.
    blocked = defaultdict(list)
    for file in pages(f"pulls/{number}/files"):
        patch = file.get("patch", "")
        hunks = HUNK.findall(patch)
        if not hunks or file["status"] != "modified" or not complete_patch(file, patch):
            blocked[file["filename"]].append((1, MAX_LINE))
        else:
            for _, _, start, count in hunks:
                blocked[file["filename"]].append((int(start), int(start) + int(count or 1) - 1))

    # Require completed scans for this PR and build, not a push or another PR on the same SHA.
    scanned = set()
    for check in pages(f"commits/{run['head_sha']}/check-runs?filter=all", "check_runs"):
        if (check["app"]["slug"] != "github-advanced-security"
                or check["name"].lower() not in ("detekt", "error prone")
                or (check["started_at"] or "") < run["created_at"]
                or f"pr%3A{number}+" not in (check["output"]["summary"] or "")):
            continue
        if check["status"] != "completed" or check["conclusion"] not in ("success", "failure", "neutral"):
            raise ValueError("Incomplete scan")
        scanned.add(check["name"].lower())
        for annotation in pages(f"check-runs/{check['id']}/annotations"):
            blocked[annotation["path"]].append((annotation["start_line"], annotation["end_line"]))
    if scanned != {"detekt", "error prone"}:
        raise ValueError("Missing code scanning results")

    for review in pages(f"pulls/{number}/comments"):
        if review["user"]["login"] == "github-advanced-security[bot]":
            end = review.get("line") or review.get("original_line")
            start = review.get("start_line") or review.get("original_start_line") or end
            blocked[review["path"]].append((start or 1, end or MAX_LINE))
    return blocked


def sources(sha):
    tree = api(f"git/trees/{sha}?recursive=1")
    if tree["truncated"]:
        raise ValueError("Incomplete source tree")
    return {item["path"]: item["sha"] for item in tree["tree"] if item["mode"] in ("100644", "100755")}


def safe_row(row):
    tool, rule, path, line = row
    return (tool in TOOLS and RULE.fullmatch(rule) and len(path) <= 500 and SOURCE.fullmatch(path)
            and not {"", ".", ".."}.intersection(path.split("/"))
            and type(line) is int and 1 <= line <= MAX_LINE)


def merge_base(merge, head):
    # GitHub's PR base.sha can lag behind a regenerated test merge.
    base, parent = api(f"git/commits/{merge}")["parents"]
    if parent["sha"] != head or not SHA.fullmatch(base["sha"]):
        raise ValueError("Stale test merge")
    return base["sha"]


def compare(run):
    pr = pull_request(run)
    head, merge = pr["head"]["sha"], pr["merge_commit_sha"]
    base = merge_base(merge, head)
    current = reports(run["id"], merge)
    new = comparison(base, merge, current)["New"]
    blocked = excluded_lines(run, pr["number"])
    # Only link real files with identical contents at the PR head and analyzed merge.
    files, merged = sources(head), sources(merge)
    rows = sorted({f[:4] for f in new if safe_row(f[:4])
                   and f.path in files and files[f.path] == merged.get(f.path)
                   and not any(a <= f.line <= b for a, b in blocked[f.path])})
    return {"number": pr["number"], "merge": merge, "rows": rows[:MAX_ROWS],
            "truncated": len(rows) > MAX_ROWS}


def comment(run, report):
    # Write job: no artifacts, PR code, user-provided messages, links or API targets.
    pr = pull_request(run)
    rows = report["rows"]
    if (pr["merge_commit_sha"] != report["merge"] or pr["number"] != report["number"]
            or not isinstance(rows, list)
            or len(rows) > MAX_ROWS or not all(safe_row(row) for row in rows)):
        raise ValueError("Stale or invalid report")
    number = pr["number"]
    endpoint = f"issues/{number}/comments"
    previous = [c for c in pages(endpoint) if c["user"]["login"] == "github-actions[bot]"
                and c["body"].startswith(MARKER + "\n")]
    if len(previous) > 1:
        raise ValueError("Ambiguous bot comment")
    lines = [MARKER, "### New findings outside the diff reported by the PR build", "",
             "| Analyzer | Rule | Location |", "|---|---|---|"]
    for tool, rule, path, line in rows:
        lines.append(f"| {TOOLS[tool]} | {code(rule)} | {link(path, line, run['head_sha'])} |")
    if report["truncated"]:
        lines.extend(["", f"Showing the first {MAX_ROWS} locations."])
    url = f"https://github.com/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{run['id']}"
    lines.extend(["", f"[Full PR build summary]({url}) · Compared with dev at {code(merge_base(report['merge'], run['head_sha'])[:8])}."])
    body = "\n".join(lines)
    live = api(f"pulls/{number}")
    if (live["state"] != "open" or live["merge_commit_sha"] != report["merge"]
            or live["head"]["sha"] != run["head_sha"] or live["base"]["ref"] != "dev"):
        raise ValueError("PR updated during comparison")
    if previous:
        target = f"issues/comments/{previous[0]['id']}"
        if not rows:
            api(target, method="DELETE")
        elif previous[0]["body"] != body:
            api(target, method="PATCH", body=body)
    elif rows:
        api(endpoint, method="POST", body=body)


def main():
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    mode, = sys.argv[1:]
    if mode == "summary":
        sha = os.environ["GITHUB_SHA"]
        current = reports(os.environ["GITHUB_RUN_ID"], sha)
        base = event.get("pull_request", {}).get("base", {})
        base_sha = base["sha"] if base.get("ref") == "dev" else None
        groups = {"Current": current}
        if base_sha:
            try:
                base_sha = merge_base(sha, event["pull_request"]["head"]["sha"])
                groups = comparison(base_sha, sha, current)
            except (ValueError, KeyError, subprocess.SubprocessError, zipfile.BadZipFile):
                pass  # Older or expired dev builds may have no usable baseline.
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as output:
            output.write(summary(groups, sha, base_sha))
    elif mode == "compare":
        try:
            report = compare(event["workflow_run"])
        except (ValueError, KeyError, TypeError, IndexError, subprocess.SubprocessError, zipfile.BadZipFile):
            print("Skipping comment. No verified current PR, matching reports or complete scan data.")
            return
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            print("number=" + str(report["number"]), file=output)
            print("report=" + json.dumps(report, separators=(",", ":")), file=output)
    elif mode == "comment":
        comment(event["workflow_run"], json.loads(os.environ["REPORT"]))
    else:
        sys.exit("Unknown command")


if __name__ == "__main__":
    main()
