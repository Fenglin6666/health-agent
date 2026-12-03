#!/usr/bin/env python3
"""把 .scratch/ 里的工单投影到 Gitee Issues。

单向：.scratch/ 是唯一真相，Gitee 是投影。本脚本只读文件、只写 Gitee，
唯一会写回文件的是 `Gitee: #N` 那一行——它是幂等键，第二次跑靠它更新而不是重复创建。

用法：
    python tools/sync_gitee_issues.py user-service            # 真同步
    python tools/sync_gitee_issues.py user-service --dry-run  # 只打印要做什么

令牌从 _launch/gitee-token.txt 读（已 gitignore），或环境变量 GITEE_TOKEN。
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API = "https://gitee.com/api/v5"

# Status 行取值 → Gitee 标签。与 docs/agents/triage-labels.md 保持一致。
LABELS = ["needs-triage", "needs-info", "ready-for-agent", "ready-for-human", "wontfix"]
CLOSED_STATUSES = {"wontfix", "resolved"}

TITLE_RE = re.compile(r"^#\s+(\d+)[:：]\s*(.+?)\s*$", re.M)
STATUS_RE = re.compile(r"^\*\*Status:\*\*\s*(\S+)", re.M)
GITEE_RE = re.compile(r"^Gitee:\s*#(\d+)\s*$", re.M)


def read_token() -> str:
    path = ROOT / "_launch" / "gitee-token.txt"
    if path.exists():
        token = path.read_text(encoding="utf-8").strip()
        if token:
            return token
    import os

    token = os.environ.get("GITEE_TOKEN", "").strip()
    if token:
        return token
    sys.exit("找不到令牌：写进 _launch/gitee-token.txt，或设 GITEE_TOKEN")


def repo_from_origin() -> tuple[str, str]:
    url = subprocess.run(
        ["git", "remote", "get-url", "origin"],
        cwd=ROOT, capture_output=True, text=True, check=True,
    ).stdout.strip()
    match = re.search(r"[gitee]\.com[:/]([^/]+)/(.+?)(?:\.git)?$", url)
    if not match:
        sys.exit(f"无法从 origin 解析出 Gitee 仓库：{url}")
    return match.group(1), match.group(2)


def call(method: str, path: str, token: str, payload: dict | None = None) -> dict:
    """调 Gitee API。

    先按 JSON + Authorization 头发。若被拒（Gitee 部分端点只认表单），
    退回到表单编码——令牌仍在请求体里，不进 URL、不进访问日志。
    """
    url = f"{API}{path}"
    body = json.dumps(payload).encode() if payload else None
    headers = {"Content-Type": "application/json", "Authorization": f"token {token}"}
    request = urllib.request.Request(url, data=body, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as error:
        detail = error.read().decode(errors="replace")
        if error.code not in (400, 401, 415):
            raise SystemExit(f"{method} {path} → {error.code}\n{detail}")
        form = urllib.parse.urlencode(payload or {}).encode()
        headers = {
            "Content-Type": "application/x-www-form-urlencoded",
            "Authorization": f"token {token}",
        }
        request = urllib.request.Request(url, data=form, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as second:
            raise SystemExit(
                f"{method} {path} → {second.code}\n{second.read().decode(errors='replace')}"
            )


def ensure_labels(owner: str, repo: str, token: str, dry_run: bool) -> None:
    existing = call("GET", f"/repos/{owner}/{repo}/labels?per_page=100", token)
    have = {item["name"] for item in existing}
    for name in LABELS:
        if name in have:
            continue
        print(f"  + 新建标签 {name}")
        if not dry_run:
            call("POST", f"/repos/{owner}/{repo}/labels", token,
                 {"name": name, "color": "#5319e7"})


def parse_ticket(path: Path) -> dict:
    text = path.read_text(encoding="utf-8")
    title_match = TITLE_RE.search(text)
    if not title_match:
        sys.exit(f"{path.name}: 首行必须是 `# NN: 标题`")
    status_match = STATUS_RE.search(text)
    if not status_match:
        sys.exit(f"{path.name}: 缺 `**Status:**` 行")
    gitee_match = GITEE_RE.search(text)
    number, title = title_match.group(1), title_match.group(2)
    return {
        "path": path,
        "number": number,
        "title": f"{number}: {title}",
        "status": status_match.group(1),
        "issue_number": int(gitee_match.group(1)) if gitee_match else None,
        "body": GITEE_RE.sub("", text).strip() + "\n",
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("feature")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    directory = ROOT / ".scratch" / args.feature / "issues"
    if not directory.is_dir():
        sys.exit(f"没有这个目录：{directory}")

    owner, repo = repo_from_origin()
    token = "" if args.dry_run else read_token()
    print(f"仓库 {owner}/{repo}　目录 {directory.relative_to(ROOT)}")

    tickets = [parse_ticket(p) for p in sorted(directory.glob("[0-9][0-9]-*.md"))]
    if not tickets:
        sys.exit("没有找到 `NN-*.md` 形式的工单文件")
    print(f"共 {len(tickets)} 张\n")

    if not args.dry_run:
        ensure_labels(owner, repo, token, args.dry_run)

    for ticket in tickets:
        label = ticket["status"]
        closed = label in CLOSED_STATUSES
        action = "更新" if ticket["issue_number"] else "新建"
        print(f"{action} {ticket['title']}  [{label}]")
        if args.dry_run:
            continue

        if ticket["issue_number"]:
            call("PATCH", f"/repos/{owner}/{repo}/issues/{ticket['issue_number']}", token,
                 {"title": ticket["title"], "body": ticket["body"],
                  "labels": label, "state": "closed" if closed else "open"})
        else:
            created = call("POST", f"/repos/{owner}/{repo}/issues", token,
                           {"title": ticket["title"], "body": ticket["body"], "labels": label})
            number = created.get("number")
            if not number:
                raise SystemExit(f"创建失败，响应里没有 number：{created}")
            # 回写幂等键：下一次跑靠它更新，而不是又建一个
            text = ticket["path"].read_text(encoding="utf-8")
            marker = f"**Status:** {ticket['status']}"
            updated = text.replace(marker, f"{marker}\n\nGitee: #{number}", 1)
            ticket["path"].write_text(updated, encoding="utf-8")
            print(f"  → #{number}（已回写幂等键）")

    print("\n完成。" + ("（dry-run，未写任何东西）" if args.dry_run else ""))


if __name__ == "__main__":
    main()
