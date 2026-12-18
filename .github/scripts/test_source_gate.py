"""Offline self-check: python3 .github/scripts/test_source_gate.py"""
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock
from xml.sax.saxutils import quoteattr

import source_gate as g


def fake_run(outcomes, calls):
    """outcomes: {id: [first, retry]} with 'pass' | 'fail' | 'skip' | 'missing'; default pass."""
    def run(ids, dest):
        attempt = len(calls)
        calls.append(list(ids))
        dest.mkdir(parents=True)
        for sid in ids:
            seq = outcomes.get(sid, ["pass"])
            kind = seq[min(attempt, len(seq) - 1)]
            if kind == "missing":
                continue
            child = {"pass": "", "skip": "<skipped/>",
                     "fail": f"<failure message={quoteattr('boom ``` @x')}/>"}[kind]
            name = f"com.lycoris.noboundrift.source.live.{g.test_class(sid)}"
            (dest / f"TEST-{name}.xml").write_text(
                f'<testsuite name="{name}"><testcase name="browse" classname="{name}">'
                f"{child}</testcase></testsuite>")
    return run


class GateTest(unittest.TestCase):
    def release(self, outcomes, open_issues="[]"):
        self.calls, self.gh_calls = [], []

        def gh(*args, body=None):
            self.gh_calls.append(args)
            return open_issues if args[:2] == ("issue", "list") else ""

        with tempfile.TemporaryDirectory() as tmp:
            out, notes = Path(tmp, "out"), Path(tmp, "notes")
            env = {"GITHUB_OUTPUT": str(out), "RELEASE_NOTES_FILE": str(notes),
                   "GITHUB_STEP_SUMMARY": str(Path(tmp, "sum"))}
            with mock.patch.dict(os.environ, env), mock.patch("builtins.print"):
                g.main("release", fake_run(outcomes, self.calls), gh)
            return out.read_text(), notes.read_text()

    def issue_actions(self, verb):
        return [a for a in self.gh_calls if a[:2] == ("issue", verb)]

    def test_all_pass_closes_recovered_issue(self):
        out, notes = self.release({}, '[{"number": 5, "title": "Source unreachable: Manhwaz (id 3)"}]')
        self.assertEqual((out, notes), ("disabled=\n", ""))
        self.assertEqual(len(self.calls), 1)
        self.assertEqual(self.issue_actions("close")[0][2], "5")
        self.assertEqual(self.issue_actions("create"), [])

    def test_optional_failure_missing_and_skipped_are_disabled(self):
        out, notes = self.release({3: ["fail"], 6: ["missing"], 9: ["skip"]},
                                  '[{"number": 8, "title": "Source unreachable: Manhwaz (id 3)"}]')
        self.assertEqual(out, "disabled=3,6,9\n")
        self.assertIn("ManhuaTop (unreachable)", notes)
        self.assertEqual(self.calls[1], [3, 6, 9])
        self.assertEqual(self.issue_actions("comment")[0][2], "8")
        self.assertEqual(len(self.issue_actions("create")), 2)

    def test_flaky_passes_on_retry(self):
        out, _ = self.release({7: ["fail", "pass"]})
        self.assertEqual(out, "disabled=\n")
        self.assertEqual(self.issue_actions("create"), [])

    def test_mandatory_failure_blocks_after_filing(self):
        for kind in ("fail", "missing", "skip"):
            with self.assertRaises(SystemExit) as e:
                self.release({10: [kind]})
            self.assertEqual(e.exception.code, 1)
            self.assertEqual(len(self.issue_actions("create")), 1)

    def test_no_results_is_build_failure_without_issues(self):
        with self.assertRaises(SystemExit):
            self.release({sid: ["missing"] for sid in g.SOURCES})
        self.assertEqual(self.gh_calls, [])

    def test_report_mode_never_fails_on_sources(self):
        with mock.patch("builtins.print"), mock.patch.dict(os.environ, {}, clear=True):
            g.main("report", fake_run({2: ["fail"]}, []), gh=None)

    def test_fence_cannot_be_closed_by_content(self):
        self.assertTrue(g.fenced(["a ```` b"]).startswith("`````text"))


if __name__ == "__main__":
    unittest.main()
