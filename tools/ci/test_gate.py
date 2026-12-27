import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gate

W = "w.yml"
DOC = [{"filename": "docs/a.md"}, {"filename": "README.md"}]
CODE = DOC + [{"filename": "app/src/main/A.kt"}]


def fake(compare=None, runs=None, trees=None, pulls=None):
    def get(path):
        path = path[len("repos/o/r/"):]
        if path.startswith("compare/"):
            return compare
        if path.startswith("actions/"):
            sha = path.split("head_sha=")[1].split("&")[0]
            return {"workflow_runs": (runs or {}).get(sha, [])}
        if path.endswith("/pulls"):
            return pulls or []
        return {"commit": {"tree": {"sha": (trees or {}).get(path.split("/")[1], "?")}}}
    return get


def run(event="push", branch="main"):
    return {"event": event, "head_branch": branch}


def cmp(files, status="ahead", behind=0):
    return {"status": status, "behind_by": behind, "files": files, "merge_base_commit": {"sha": "base"}}


def push(get, ref="refs/heads/main", **kw):
    return gate.decide(get, "o/r", W, "push", ref, "new", {"before": "base"}, **kw)[0]


def pull(get, head="claude/x", **kw):
    ev = {"pull_request": {"base": {"sha": "base"}, "head": {"sha": "h", "ref": head}}}
    return gate.decide(get, "o/r", W, "pull_request", "refs/pull/1/merge", "m", ev, **kw)[0]


class GateTest(unittest.TestCase):
    def test_docs_only_needs_a_passed_base(self):
        self.assertTrue(push(fake(cmp(DOC), {"base": [run()]})))
        self.assertFalse(push(fake(cmp(DOC))), "元の main の検査が途中で止まった")
        self.assertFalse(push(fake(cmp(DOC), {"base": [run(branch="claude/x")]})), "作業ブランチ側は飛ばしただけかもしれない")
        self.assertFalse(push(fake(cmp(CODE), {"base": [run()]})))

    def test_branch_push(self):
        b = "refs/heads/claude/x"
        self.assertTrue(push(fake(cmp([], status="behind")), b))
        self.assertTrue(push(fake(cmp(DOC, status="diverged", behind=2), {"base": [run()]}), b))
        self.assertFalse(push(fake(cmp(CODE), {"base": [run()]}), b))

    def test_merge_needs_a_real_pass_on_the_pr_head(self):
        pr = [{"merged_at": "t", "head": {"sha": "h"}}]
        same, other = {"new": "T", "h": "T"}, {"new": "T", "h": "U"}
        self.assertTrue(push(fake(cmp(CODE), {"h": [run(branch="claude/x")]}, same, pr)))
        self.assertFalse(push(fake(cmp(CODE), {"h": [run("pull_request", "claude/x")]}, same, pr)), "PR の実行は飛ばしただけ")
        self.assertFalse(push(fake(cmp(CODE), {"h": [run(branch="claude/x")]}, other, pr)))

    def test_pull_request(self):
        self.assertTrue(pull(fake(cmp(CODE))))
        self.assertFalse(pull(fake(cmp(CODE, behind=1), {"base": [run()]})))
        self.assertFalse(pull(fake(cmp(CODE), {"base": [run()]}), head="dependabot/x"))
        self.assertTrue(pull(fake(cmp(DOC), {"base": [run()]}), head="someone/x"))

    def test_docs_rule_only(self):
        pr = [{"merged_at": "t", "head": {"sha": "h"}}]
        self.assertFalse(push(fake(cmp(CODE), {"h": [run()]}, {"new": "T", "h": "T"}, pr), docs_rule_only=True))
        self.assertTrue(push(fake(cmp(DOC), {"base": [run()]}), docs_rule_only=True))

    def test_manual_run_is_never_skipped(self):
        self.assertFalse(gate.decide(fake(), "o/r", W, "workflow_dispatch", "refs/heads/main", "new", {})[0])

    def test_docs_only_file_list(self):
        self.assertFalse(gate.docs_only([]))
        self.assertFalse(gate.docs_only([{"filename": "docs/a.md"}] * gate.MAX_FILES), "一覧が切れているかもしれない")
        self.assertFalse(gate.docs_only([{"filename": "docs/A.kt", "previous_filename": "app/A.kt"}]), "コードを文書へ移した")
        self.assertFalse(gate.docs_only([{"filename": "app/src/main/assets/a.md"}]))


if __name__ == "__main__":
    unittest.main()
