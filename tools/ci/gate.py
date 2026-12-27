#!/usr/bin/env python3
"""CI の gate: 同じ中身を検査済みなら、重い検査を飛ばしてよいかを決める。

使い方: gate.py <ワークフローのファイル名> [--docs-only]   （$GITHUB_OUTPUT へ skip=true/false を書く）
  --docs-only: 文書だけの変更の判定だけを使う（android-sdk.yml。main のキャッシュを作る役があるため、マージは飛ばさない）。

飛ばすのは次のどれか。調べられないとき・どれでもないときは必ず検査する。
  1. 作業ブランチが main と同じか後ろ（main 側の実行が検査する）
  2. claude/** からの PR で、main に遅れていない（同じコミットを push 側の実行が検査する）
  3. main へのマージで、中身が PR のコミットと同じで、そのコミットが検査に合格済み
  4. 元の main から文書だけが変わり、その元の main が検査に合格済み
     （「合格済み」を外すと、文書のマージがコードの検査を途中で止めたとき、未検査のコードが緑になる）
"""
import json
import os
import subprocess
import sys

MAX_FILES = 300   # compare API が返すファイル数の上限。届いたら一覧が切れているかもしれない


def api(path):
    r = subprocess.run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip()[:200])
    return json.loads(r.stdout)


def is_doc(path):
    return path.startswith("docs/") or (path.endswith(".md") and not path.startswith("app/"))


def docs_only(files):
    if not files or len(files) >= MAX_FILES:
        return False
    return all(is_doc(f["filename"]) and is_doc(f.get("previous_filename") or f["filename"]) for f in files)


def passed(get, repo, workflow, sha, branch=None):
    """sha をこのワークフローが検査して合格したか。PR の実行は、飛ばしただけでも success になるので数えない。"""
    runs = get(f"repos/{repo}/actions/workflows/{workflow}/runs?head_sha={sha}&status=success")["workflow_runs"]
    return any(r["event"] != "pull_request" and (branch is None or r["head_branch"] == branch) for r in runs)


def decide(get, repo, workflow, event_name, ref, sha, event, docs_rule_only=False):
    """(飛ばすか, 理由)"""
    if event_name == "pull_request":
        base, head = event["pull_request"]["base"]["sha"], event["pull_request"]["head"]["sha"]
        cmp = get(f"repos/{repo}/compare/{base}...{head}")
        if not docs_rule_only and event["pull_request"]["head"]["ref"].startswith("claude/") and cmp["behind_by"] == 0:
            return True, "同じコミットを push 側の実行が検査する"
        verified = base
    elif event_name == "push" and ref == "refs/heads/main":
        if not docs_rule_only:
            tree = get(f"repos/{repo}/commits/{sha}")["commit"]["tree"]["sha"]
            for pr in get(f"repos/{repo}/commits/{sha}/pulls"):
                h = pr["head"]["sha"]
                if pr.get("merged_at") and get(f"repos/{repo}/commits/{h}")["commit"]["tree"]["sha"] == tree \
                        and passed(get, repo, workflow, h):
                    return True, f"マージした PR のコミット {h[:7]} と同じ中身で、合格済み"
        verified = event["before"]
        cmp = get(f"repos/{repo}/compare/{verified}...{sha}")
        if cmp["status"] != "ahead":
            return False, "直前の main から続いていない"
    elif event_name == "push":
        cmp = get(f"repos/{repo}/compare/main...{sha}")
        if not docs_rule_only and cmp["status"] in ("identical", "behind"):
            return True, "main 側の実行が検査する"
        verified = cmp["merge_base_commit"]["sha"]
    else:
        return False, "手動の実行"
    if docs_only(cmp.get("files")) and passed(get, repo, workflow, verified, branch="main"):
        return True, f"文書だけの変更で、元の main {verified[:7]} は合格済み"
    return False, "まだ検査していない中身"


def main():
    env = os.environ
    try:
        with open(env["GITHUB_EVENT_PATH"], encoding="utf-8") as f:
            event = json.load(f)
        skip, why = decide(api, env["GITHUB_REPOSITORY"], sys.argv[1], env["GITHUB_EVENT_NAME"],
                           env["GITHUB_REF"], env["GITHUB_SHA"], event, "--docs-only" in sys.argv[2:])
    except Exception as e:   # 調べられないときは検査する
        skip, why = False, f"調べられなかった: {e}"
    print(f"skip={str(skip).lower()}: {why}")
    with open(env["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
        f.write(f"skip={str(skip).lower()}\n")


if __name__ == "__main__":
    main()
