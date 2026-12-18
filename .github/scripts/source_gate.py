#!/usr/bin/env python3
"""Runs the live source tests (retrying failures once) and judges each source.

report  : CI. Publishes a per-source table; a failing site never fails the job.
release : also syncs GitHub issues, writes release notes + `disabled=` output,
          and exits 1 if a mandatory source failed.
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

SOURCES = {
    2: "MangaRead", 3: "Manhwaz", 4: "AsuraScan", 5: "MangaDex", 6: "ManhuaTop",
    7: "Mgeko", 8: "MangaKatana", 9: "ManhwaTop", 10: "FreeWebNovel",
}
MANDATORY = {2, 7, 10}
LABEL = "source-unreachable"
ROOT = Path(__file__).resolve().parents[2]
RESULTS = ROOT / "app/build/test-results/testDebugUnitTest"


def test_class(sid):
    return f"{SOURCES[sid]}SourceLiveTest"


def run_gradle(ids, dest):
    """Run the live tests of `ids` and copy their XML results into `dest`."""
    shutil.rmtree(RESULTS, ignore_errors=True)
    cmd = ["./gradlew", ":app:testDebugUnitTest", "--rerun", "-PliveTests", "--continue"]
    for sid in ids:
        cmd += ["--tests", f"*.{test_class(sid)}"]
    env = {k: v for k, v in os.environ.items() if k != "GH_TOKEN"}
    # Exit code ignored on purpose: the XML decides.
    subprocess.run(cmd, cwd=ROOT, env=env)
    if RESULTS.is_dir():
        shutil.copytree(RESULTS, dest, dirs_exist_ok=True)


def read_results(directory):
    """{simple class name: (executed count, ["test: message", ...])}"""
    found = {}
    for path in Path(directory).glob("*.xml"):
        for case in ET.parse(path).getroot().iter("testcase"):
            name = case.get("classname", "").split(".")[-1].split("$")[0]
            executed, failures = found.get(name, (0, []))
            if case.find("skipped") is None:
                executed += 1
            for bad in case.findall("failure") + case.findall("error"):
                message = bad.get("message") or (bad.text or "").strip() or "no message"
                failures = failures + [f"{case.get('name')}: {message[:1000]}"]
            found[name] = (executed, failures)
    return found


def judge(results, ids):
    """{source id: [problems]} for the failed sources only."""
    failed = {}
    for sid in ids:
        executed, failures = results.get(test_class(sid), (0, []))
        if failures:
            failed[sid] = failures
        elif not executed:
            failed[sid] = [f"{test_class(sid)}: missing from results or zero tests executed"]
    return failed


def check_sources(run, work):
    run(list(SOURCES), work / "first")
    results = read_results(work / "first")
    if not any(test_class(sid) in results for sid in SOURCES):
        sys.exit("No live test results at all: build or setup failure, not judging sources.")
    failed = judge(results, SOURCES)
    if failed:
        print("Retrying:", ", ".join(SOURCES[s] for s in failed), flush=True)
        run(list(failed), work / "retry")
        failed = judge(read_results(work / "retry"), failed)
    return failed


def fenced(problems):
    """Scraped text is untrusted: keep it inside a code fence it cannot close."""
    text = "\n".join(problems)[:20000]
    fence = "`" * max([3] + [len(m) + 1 for m in re.findall(r"`+", text)])
    return f"{fence}text\n{text}\n{fence}"


def gh(*args, body=None):
    return subprocess.run(["gh", *args], input=body, text=True, check=True,
                          stdout=subprocess.PIPE).stdout


def sync_issues(failed, gh=gh):
    import json
    gh("label", "create", LABEL, "--force", "--color", "B60205",
       "--description", "Live source tests fail")
    open_issues = json.loads(gh("issue", "list", "--label", LABEL, "--state", "open",
                                "--limit", "100", "--json", "number,title"))
    run_url = "{}/{}/actions/runs/{}".format(
        os.environ.get("GITHUB_SERVER_URL", "https://github.com"),
        os.environ.get("GITHUB_REPOSITORY", ""), os.environ.get("GITHUB_RUN_ID", ""))
    for sid, name in SOURCES.items():
        title = f"Source unreachable: {name} (id {sid})"
        numbers = [str(i["number"]) for i in open_issues if i["title"] == title]
        if sid not in failed:
            for number in numbers:
                gh("issue", "close", number, "--comment", f"Live tests pass again: {run_url}")
            continue
        body = f"Live tests failed twice in {run_url}\n\n{fenced(failed[sid])}\n"
        if numbers:
            gh("issue", "comment", numbers[0], "--body-file", "-", body=body)
        else:
            gh("issue", "create", "--title", title, "--label", LABEL,
               "--body-file", "-", body=body)


def summary(failed):
    lines = ["## Live source tests", "", "| Source | Id | Mandatory | Result |", "|---|---|---|---|"]
    for sid, name in SOURCES.items():
        lines.append(f"| {name} | {sid} | {'yes' if sid in MANDATORY else 'no'} "
                     f"| {'FAILED' if sid in failed else 'passed'} |")
    for sid, problems in failed.items():
        lines += ["", f"### {SOURCES[sid]}", fenced(problems)]
    return "\n".join(lines) + "\n"


def release_notes(failed):
    if not failed:
        return ""
    names = "\n".join(f"- {SOURCES[s]} (unreachable)" for s in failed)
    return f"## Unreachable sources\n\nHidden in this build:\n\n{names}\n"


def append(env_var, text):
    if os.environ.get(env_var):
        with open(os.environ[env_var], "a", encoding="utf-8") as f:
            f.write(text)


def main(mode, run=run_gradle, gh=gh):
    if mode not in ("report", "release"):
        sys.exit("usage: source_gate.py report|release")
    with tempfile.TemporaryDirectory() as work:
        failed = check_sources(run, Path(work))
    table = summary(failed)
    append("GITHUB_STEP_SUMMARY", table)
    for sid in SOURCES:
        print(f"{SOURCES[sid]:<14}{'FAILED' if sid in failed else 'passed'}")
    if mode == "report":
        for sid in failed:
            print(f"::warning title=Live source test::{SOURCES[sid]} failed")
        return
    sync_issues(failed, gh)
    blocked = [SOURCES[s] for s in failed if s in MANDATORY]
    if blocked:
        print(f"::error::Mandatory sources failed, not releasing: {', '.join(blocked)}")
        sys.exit(1)
    append("GITHUB_OUTPUT", "disabled={}\n".format(",".join(map(str, failed))))
    notes = os.environ.get("RELEASE_NOTES_FILE")
    if notes:
        Path(notes).write_text(release_notes(failed), encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "")
