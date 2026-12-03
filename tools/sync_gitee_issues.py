#!/usr/bin/env python3
"""把 .scratch/ 里的工单投影到 Gitee 企业议题。

单向：.scratch/ 是唯一真相，Gitee 是投影。本脚本只读文件、只写 Gitee，
唯一会写回文件的是 `Gitee: #XXX` 那一行——它是幂等键，第二次跑靠它更新而不是重复创建。

用法：
    python tools/sync_gitee_issues.py user-service            # 真同步
    python tools/sync_gitee_issues.py user-service --dry-run  # 只打印要做什么

令牌从 _launch/gitee-token.txt 读（已 gitignore），或环境变量 GITEE_TOKEN。

## 为什么这个脚本长得怪

我们的仓库在 Gitee 上属于**企业空间**（`chengdushiyishuntongjiancai` 是公司名，
不是个人账号），工单是「敏捷研发」的企业议题，**挂在项目（program）下，不挂仓库**。
由此三个坑，踩过才知道：

1. `POST /repos/{owner}/{repo}/issues` 对企业仓库返回 404 `{"message":"project or enterprise"}`；
   `GET` 同一路径返回 200 和空数组——不报错，只是看不到东西。真正的创建端点是
   `POST /repos/{owner}/issues`，`owner` 填**空间地址**，`repo` 和 `program` 放在表单里。
   官方 swagger 的企业议题段落里没列这个端点。
2. 工单编号是 `IL00L6` 这种字符串，不是递增数字。
3. 企业议题**打不了标签**：PATCH 带 `labels` 被静默忽略，`/issues/{n}/labels` 的 POST
   恒返回 400 `Problems parsing JSON`。所以 `Status:` 只能落到 `state` 上，
   具体取值留在正文里。看板靠 `state`（open / progressing / closed）+ `issue_type`，
   这恰好也是我们需要的三态。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API = "https://gitee.com/api/v5"

# Status 行取值 → Gitee 议题 state。与 docs/agents/triage-labels.md 保持一致。
# 企业议题只认这三个值；`意向`/`设计中`/`待办的` 这些中文态是网页上的显示名，API 不认。
STATE_BY_STATUS = {
    "needs-triage": "open",
    "needs-info": "open",
    "ready-for-agent": "open",
    "ready-for-human": "open",
    "claimed": "progressing",
    "wontfix": "closed",
    "resolved": "closed",
}

TITLE_RE = re.compile(r"^#\s+(\d+)[:：]\s*(.+?)\s*$", re.M)
STATUS_RE = re.compile(r"^\*\*Status:\*\*\s*(\S+)", re.M)
GITEE_RE = re.compile(r"^Gitee:\s*#(\S+)\s*$", re.M)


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


def load_config(feature: str) -> dict:
    """读 `.scratch/<feature>/gitee.json`。

    ```json
    {"owner": "chengdushiyishuntongjiancai", "repo": "health",
     "program": 928921, "parent": "IKYW3H"}
    ```

    `owner` 是企业/组织的空间地址；`program` 是项目 ID（数字）；
    `parent` 是父议题编号（字符串），11 张种子工单都挂在一条需求下面。
    """
    path = ROOT / ".scratch" / feature / "gitee.json"
    if not path.exists():
        sys.exit(f"缺少配置：{path.relative_to(ROOT)}（owner / repo / program / parent）")
    config = json.loads(path.read_text(encoding="utf-8"))
    for key in ("owner", "repo", "program"):
        if key not in config:
            sys.exit(f"{path.name} 缺字段 {key}")
    return config


def call(method: str, path: str, token: str, payload: dict | None = None):
    """调 Gitee API。

    企业议题的创建端点只认表单，所以一律用表单编码提交；
    令牌放 Authorization 头，不进 URL、不进访问日志。
    """
    url = f"{API}{path}"
    body = urllib.parse.urlencode(payload or {}).encode()
    headers = {
        "Content-Type": "application/x-www-form-urlencoded",
        "Authorization": f"token {token}",
    }
    request = urllib.request.Request(url, data=body, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as error:
        detail = error.read().decode(errors="replace")
        raise SystemExit(f"{method} {path} → {error.code}\n{detail}")
    except urllib.error.URLError as error:
        # 断网、DNS 挂了、代理没起：这些不该甩一屏堆栈，人只需要知道"连不上"
        raise SystemExit(f"{method} {path} → 连不上 gitee：{error.reason}")


def resolve_parent_id(config: dict, token: str) -> int | None:
    """父议题的网页编号（IKYW3H）→ 数字 id，建子工单要后者。"""
    number = config.get("parent")
    if not number:
        return None
    issue = call("GET", f"/enterprises/{config['owner']}/issues/{number}", token)
    return issue.get("id")


def parse_ticket(path: Path) -> dict:
    text = path.read_text(encoding="utf-8")
    title_match = TITLE_RE.search(text)
    if not title_match:
        sys.exit(f"{path.name}: 首行必须是 `# NN: 标题`")
    status_match = STATUS_RE.search(text)
    if not status_match:
        sys.exit(f"{path.name}: 缺 `**Status:**` 行")
    status = status_match.group(1)
    if status not in STATE_BY_STATUS:
        sys.exit(f"{path.name}: Status `{status}` 不在约定取值里（见 triage-labels.md）")
    gitee_match = GITEE_RE.search(text)
    number, title = title_match.group(1), title_match.group(2)
    # 去掉幂等键后常留下连续空行，压成一行，免得 Gitee 上正文顶上多出空洞
    body = re.sub(r"\n{3,}", "\n\n", GITEE_RE.sub("", text)).strip() + "\n"
    return {
        "path": path,
        "number": number,
        "title": f"{number}: {title}",
        "status": status,
        "issue_number": gitee_match.group(1) if gitee_match else None,
        "body": body,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("feature")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    directory = ROOT / ".scratch" / args.feature / "issues"
    if not directory.is_dir():
        sys.exit(f"没有这个目录：{directory}")

    config = load_config(args.feature)
    owner, repo, program = config["owner"], config["repo"], config["program"]
    token = "" if args.dry_run else read_token()
    print(f"企业空间 {owner}　仓库 {repo}　项目 {program}　父议题 {config.get('parent') or '（无）'}")

    tickets = [parse_ticket(p) for p in sorted(directory.glob("[0-9][0-9]-*.md"))]
    if not tickets:
        sys.exit("没有找到 `NN-*.md` 形式的工单文件")
    print(f"共 {len(tickets)} 张，其中已有 {sum(1 for t in tickets if t['issue_number'])} 张建过\n")

    parent_id = None
    if not args.dry_run:
        parent_id = resolve_parent_id(config, token)

    for ticket in tickets:
        state = STATE_BY_STATUS[ticket["status"]]
        action = "更新" if ticket["issue_number"] else "新建"
        print(f"{action} {ticket['title']}  [{ticket['status']} → {state}]")
        if args.dry_run:
            continue

        if ticket["issue_number"]:
            call("PATCH", f"/enterprises/{owner}/issues/{ticket['issue_number']}", token,
                 {"title": ticket["title"], "body": ticket["body"], "state": state})
        else:
            payload = {
                "title": ticket["title"],
                "body": ticket["body"],
                "program": program,
                "repo": repo,
                "issue_type": "任务",
            }
            if parent_id:
                payload["parent_id"] = parent_id
            created = call("POST", f"/repos/{owner}/issues", token, payload)
            number = created.get("number")
            if not number:
                raise SystemExit(f"创建失败，响应里没有 number：{created}")
            # 回写幂等键：下一次跑靠它更新，而不是又建一个
            text = ticket["path"].read_text(encoding="utf-8")
            marker = f"**Status:** {ticket['status']}"
            updated = text.replace(marker, f"{marker}\n\nGitee: #{number}", 1)
            # 显式 newline="\n"：`.gitattributes` 是 eol=lf，Windows 上默认写会成 CRLF
            with ticket["path"].open("w", encoding="utf-8", newline="\n") as handle:
                handle.write(updated)
            print(f"  → {number}（已回写幂等键）")

    print("\n完成。" + ("（dry-run，未写任何东西）" if args.dry_run else ""))


if __name__ == "__main__":
    main()
