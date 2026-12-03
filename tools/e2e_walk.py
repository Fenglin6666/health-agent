#!/usr/bin/env python3
"""端到端走一遍：把账号、令牌、会话、记忆这几个零件拼起来，证明它们真能一起工作。

六步（缺一步就不算通）：

    1. 没有令牌   → 401（ADR-0014：这个应用不提供匿名使用）
    2. 注册       → 拿到第一枚令牌
    3. 登录       → 第二枚令牌，第一枚当场作废
    4. 问一句     → SSE 真的流出回答，会话落库
    5. 新会话     → 上一次问过的事还记得（需要真实模型，见下）
    6. 再登一次   → 前面两枚令牌都 401，新那枚能用

为什么要单独一个脚本、不进 CI：它需要 MySQL 真的在跑、两个进程真的起着，
而这些在 CI 里要么很慢要么很假。它验的是"拼起来"，单测验的是"各自对"。

## 跑之前

    MySQL      127.0.0.1:3307
    user-service  :8082（**发信通道要用 console**，脚本从这里取验证码）
    health-agent  :8080

    # 终端 1：验证码会打到这一行，脚本读它
    java -jar user-service/target/user-service-0.1.0-SNAPSHOT.jar \\
         --server.port=8082 --ha.mail.mode=console > /tmp/us.log 2>&1

    # 终端 2
    java -jar health-agent/target/health-agent-0.1.0-SNAPSHOT.jar --server.port=8080

    # 终端 3
    python tools/e2e_walk.py --log /tmp/us.log

不给 `--log` 也可以：脚本会停下来把 `[mail:console] ... code=` 那行里的六位数字问你。

前端和知识服务不参与：这个脚本只走 HTTP；知识服务连不上会回退内存（ADR-0005）。

## 关于第 5 步

"还记得"要靠模型从对话里抽事实（`Librarian`）。**没有 LLM key 时模型走离线桩，
抽不出任何事实**，这一步只能验到"会话历史还在"，会标成「未定」而不是「通过」——
按本项目的规矩，没跑过的就写未定，不写成通过。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field

PASSWORD = "e2e-Passw0rd!23"  # 只给这个脚本造出来的临时账号用
SYMPTOM = "我对青霉素过敏，最近三天一直头疼"
MEMORY_KEYWORD = "青霉素"


class StepFailed(Exception):
    """某一步没达到预期。消息会原样打给人看，所以要说清「期望什么、实际什么」。"""


@dataclass
class Context:
    base: str
    auth: str
    log: str | None
    email: str
    code: str | None = None
    tokens: dict[str, str] = field(default_factory=dict)
    session_a: str = ""
    session_b: str = ""


# ---------------------------------------------------------------- HTTP 小工具


def call(method: str, url: str, token: str | None = None, body: dict | None = None,
         timeout: float = 30.0) -> tuple[int, str]:
    """发一个请求，返回 (状态码, 正文)。4xx/5xx 不抛异常——状态码本身就是要断言的东西。"""
    data = None
    headers = {"Accept": "application/json"}
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as res:
            return res.status, res.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")


def call_json(method: str, url: str, token: str | None = None, body: dict | None = None,
              timeout: float = 30.0) -> tuple[int, dict]:
    status, text = call(method, url, token, body, timeout)
    try:
        return status, json.loads(text) if text.strip() else {}
    except json.JSONDecodeError:
        return status, {"raw": text}


def stream(url: str, token: str, body: dict, timeout: float = 60.0) -> tuple[list[str], list[str]]:
    """读一条 SSE：返回 (拼起来的回答, 事件名序列)。

    只看 `token` 事件的 delta；`done` 出现就算这一轮说完了。`error` 事件直接抛，
    否则"回答是空的"会被当成模型话少，而不是流真的失败了。
    """
    headers = {"Accept": "text/event-stream", "Content-Type": "application/json",
               "Authorization": f"Bearer {token}"}
    req = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"),
                                 headers=headers, method="POST")
    parts: list[str] = []
    names: list[str] = []
    name = ""
    with urllib.request.urlopen(req, timeout=timeout) as res:
        if res.status != 200:
            raise StepFailed(f"流式请求回了 {res.status}")
        for raw in res:
            line = raw.decode("utf-8", "replace").rstrip("\r\n")
            if line.startswith("event:"):
                name = line[6:].strip()
                names.append(name)
                continue
            if not line.startswith("data:"):
                continue
            payload = line[5:].strip()
            if name == "token":
                try:
                    parts.append(json.loads(payload).get("delta", ""))
                except json.JSONDecodeError:
                    parts.append(payload)
            elif name == "error":
                raise StepFailed(f"流里回了 error 事件：{payload}")
            elif name == "done":
                return parts, names
    return parts, names


def wait_for_code(ctx: Context, timeout: float = 20.0) -> str:
    """从 user-service 的 console 日志里捞这一封信的验证码。捞不到就问人。"""
    if not ctx.log:
        typed = input("把 [mail:console] 那行里的 6 位验证码贴进来：").strip()
        if not re.fullmatch(r"\d{6}", typed):
            raise StepFailed(f"贴进来的不像验证码：{typed!r}")
        return typed

    pattern = re.compile(r"to=" + re.escape(ctx.email) + r".*code=(\d{6})")
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            with open(ctx.log, encoding="utf-8", errors="replace") as f:
                found = pattern.findall(f.read())
            if found:
                return found[-1]
        except FileNotFoundError:
            raise StepFailed(
                f"读不到日志 {ctx.log}。user-service 要用 --ha.mail.mode=console 起，"
                f"并且 stdout 重定向到它；或者干脆不给 --log，脚本会问你"
            ) from None
        time.sleep(0.4)
    raise StepFailed(f"{timeout:.0f} 秒内没在 {ctx.log} 里看到发给 {ctx.email} 的验证码")


# ---------------------------------------------------------------- 六步


def step1_no_token_401(ctx: Context) -> str:
    """没有令牌一律 401。四个入口都要挡，漏一个就是登录墙上的洞。"""
    targets = [
        ("GET", f"{ctx.base}/api/v1/sessions"),
        ("POST", f"{ctx.base}/api/v1/sessions"),
        ("GET", f"{ctx.base}/api/v1/memory/profile"),
        ("GET", f"{ctx.base}/api/v1/places/status"),
    ]
    for method, url in targets:
        status, body = call_json(method, url)
        if status != 401:
            raise StepFailed(f"没令牌打 {method} {url} 期望 401，实际 {status}：{body}")
    return "四个入口都是 401"


def step2_register(ctx: Context) -> str:
    """注册。验证码从邮件日志里拿——这也是顺手验证发信通道没坏的一次。"""
    status, body = call_json("POST", f"{ctx.auth}/auth/code",
                             body={"email": ctx.email, "purpose": "register"})
    if status != 200:
        raise StepFailed(f"要验证码失败：{status} {body}")
    ctx.code = wait_for_code(ctx)

    status, body = call_json("POST", f"{ctx.auth}/auth/register",
                             body={"email": ctx.email, "code": ctx.code, "password": PASSWORD})
    if status != 200 or not body.get("token"):
        raise StepFailed(f"注册失败：{status} {body}")
    ctx.tokens["注册"] = body["token"]
    return f"{ctx.email} 注册成功，拿到第 1 枚令牌 {body['token'][:10]}…"


def step3_login(ctx: Context) -> str:
    """登录。单设备：新的进来，注册那枚当场出局。"""
    status, body = call_json("POST", f"{ctx.auth}/auth/login",
                             body={"email": ctx.email, "password": PASSWORD})
    if status != 200 or not body.get("token"):
        raise StepFailed(f"登录失败：{status} {body}")
    ctx.tokens["登录"] = body["token"]

    status, body = call_json("GET", f"{ctx.base}/api/v1/sessions", token=ctx.tokens["注册"])
    if status != 401:
        raise StepFailed(f"登录之后注册那枚令牌该失效，实际 {status}：{body}")
    return f"拿到第 2 枚令牌，注册那枚已 401"


def step4_ask_once(ctx: Context) -> str:
    """建会话、问一句、把流读完。这是整条链唯一真的经过模型的地方。"""
    token = ctx.tokens["登录"]
    status, body = call_json("POST", f"{ctx.base}/api/v1/sessions", token=token)
    if status != 200 or not body.get("session_id"):
        raise StepFailed(f"建会话失败：{status} {body}")
    ctx.session_a = body["session_id"]

    answer, names = stream(f"{ctx.base}/api/v1/sessions/{ctx.session_a}/messages", token,
                           {"text": SYMPTOM})
    text = "".join(answer)
    if not text.strip():
        raise StepFailed(f"回答是空的；收到的事件：{names}")
    if "token" not in names:
        raise StepFailed(f"没收到 token 事件，流不是流式的：{names}")

    # 落库了才算这一轮结束：历史里应该能读到刚才那两句
    status, body = call_json("GET", f"{ctx.base}/api/v1/sessions/{ctx.session_a}", token=token)
    if status != 200:
        raise StepFailed(f"读会话历史失败：{status} {body}")
    return f"会话 {ctx.session_a} 收到 {len(text)} 字，历史可读"


def step5_new_session_remembers(ctx: Context) -> tuple[str, bool]:
    """再开一个会话，看上一轮问过的事还在不在。

    返回 (说明, 是否真的验到了)。抽不出事实时不算失败，但也不写成通过。
    """
    token = ctx.tokens["登录"]

    # 1. 先让这一轮进账本：抽取是模型干的活，不在读的时候做
    status, body = call_json("POST", f"{ctx.base}/api/v1/sessions/{ctx.session_a}/consolidate",
                             token=token)
    written = body.get("facts_written") if isinstance(body, dict) else None
    if status != 200:
        raise StepFailed(f"整理记忆失败：{status} {body}")

    # 2. 新会话：建的时候就会带上画像摘要
    status, body = call_json("POST", f"{ctx.base}/api/v1/sessions", token=token)
    if status != 200 or not body.get("session_id"):
        raise StepFailed(f"建第二个会话失败：{status} {body}")
    ctx.session_b = body["session_id"]
    new_digest = body.get("profile_digest") or ""

    # 3. 画像接口是另一条读法，两边都得能读到
    status, profile = call_json("GET", f"{ctx.base}/api/v1/memory/profile", token=token)
    if status != 200:
        raise StepFailed(f"读画像失败：{status} {profile}")
    digest = profile.get("digest") or ""

    # 4. 会话列表里应该还看得见第一个会话
    status, listing = call_json("GET", f"{ctx.base}/api/v1/sessions", token=token)
    ids = [s.get("id") or s.get("session_id") for s in (listing.get("sessions") or [])]
    if ctx.session_a not in ids:
        raise StepFailed(f"会话列表里没有 {ctx.session_a}，只有 {ids}")

    if MEMORY_KEYWORD in digest or MEMORY_KEYWORD in new_digest:
        return (f"新会话的画像里有「{MEMORY_KEYWORD}」；历史 {len(ids)} 个会话", True)

    reason = "离线桩抽不出事实（没配 LLM key）" if not written else f"写入了 {written} 条却没进画像"
    return (
        f"新会话能开、历史也在（{len(ids)} 个），但画像里没有「{MEMORY_KEYWORD}」——{reason}",
        False,
    )


def step6_second_login_kills_both(ctx: Context) -> str:
    """再登一次。前面两枚都该 401，新那枚能用。"""
    status, body = call_json("POST", f"{ctx.auth}/auth/login",
                             body={"email": ctx.email, "password": PASSWORD})
    if status != 200 or not body.get("token"):
        raise StepFailed(f"第二次登录失败：{status} {body}")
    fresh = body["token"]
    ctx.tokens["再登录"] = fresh

    for label in ("注册", "登录"):
        status, payload = call_json("GET", f"{ctx.base}/api/v1/sessions", token=ctx.tokens[label])
        if status != 401:
            raise StepFailed(f"{label}那枚令牌该 401，实际 {status}：{payload}")

    status, payload = call_json("GET", f"{ctx.base}/api/v1/sessions", token=fresh)
    if status != 200:
        raise StepFailed(f"最新那枚令牌该能用，实际 {status}：{payload}")
    return "两枚旧令牌 401，新令牌 200"


# ---------------------------------------------------------------- 跑


def main() -> int:
    parser = argparse.ArgumentParser(description="健康管家端到端走一遍（手工跑，不进 CI）")
    parser.add_argument("--base", default="http://localhost:8080", help="health-agent 地址")
    parser.add_argument("--auth", default="http://localhost:8082", help="user-service 地址")
    parser.add_argument("--log", help="user-service 的 stdout 文件；不给就交互式问验证码")
    parser.add_argument("--email", help="指定邮箱（默认按时间戳造一个）")
    args = parser.parse_args()

    email = args.email or f"e2e-{int(time.time())}@example.com"
    ctx = Context(base=args.base.rstrip("/"), auth=args.auth.rstrip("/"),
                  log=args.log, email=email)

    print(f"目标 {ctx.base}（主服务） + {ctx.auth}（账号服务）")
    print(f"账号 {ctx.email}\n")

    steps = [
        ("1/6 没令牌一律 401", step1_no_token_401),
        ("2/6 注册", step2_register),
        ("3/6 登录（注册那枚作废）", step3_login),
        ("4/6 问一句", step4_ask_once),
        ("5/6 新会话仍记着", step5_new_session_remembers),
        ("6/6 再登一次，前两枚失效", step6_second_login_kills_both),
    ]

    results: list[tuple[str, str, str]] = []
    for label, fn in steps:
        started = time.time()
        try:
            outcome = fn(ctx)
        except StepFailed as e:
            print(f"✗ 卡在 {label}：{e}")
            results.append((label, "失败", str(e)))
            break
        except (urllib.error.URLError, TimeoutError) as e:
            print(f"✗ 卡在 {label}：连不上（{e}）——服务起了吗？")
            results.append((label, "失败", f"连不上：{e}"))
            break
        detail, verified = outcome if isinstance(outcome, tuple) else (outcome, True)
        mark = "通过" if verified else "未定"
        flag = "✓" if verified else "…"
        print(f"{flag} {label}：{detail}（{time.time() - started:.1f}s）")
        results.append((label, mark, detail))

    print("\n———— 小结 ————")
    for label, mark, _ in results:
        print(f"  {mark}  {label}")
    if len(results) < len(steps):
        print(f"  没跑到：{'、'.join(l for l, _ in steps[len(results):])}")
        return 1
    if any(mark == "失败" for _, mark, _ in results):
        return 1
    if any(mark == "未定" for _, mark, _ in results):
        print("\n有一步是「未定」：链路本身通了，但那条性质没被真验到。不要写成通过。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
