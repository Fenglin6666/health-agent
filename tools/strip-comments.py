#!/usr/bin/env python3
"""读取源码时剥离注释，保留行号对齐。

用法:
  python3 strip-comments.py <file|dir> [<file|dir> ...] [-s]

  -s, --stats   把每个文件的缩减率打到 stderr（stdout 保持纯净）

规则:
  - 注释替换为等长空格（不删除行），单文件输出行号与原文件完全一致
  - Python 用 tokenize 精确识别，同步清理 docstring
  - Java 用状态机，精确处理块注释、字符字面量、文本块
  - JS / TS / Go / Rust / C / SQL 共用状态机，处理 // 与 /* */、反引号模板串
  - 保留语义性注释: # type: / # noqa / # pragma / //noinspection / shebang / coding
  - 目录参数会递归收集受支持的文件，自动跳过 .git / node_modules / venv 等

注意: 输出用于"阅读理解"，不要作为 Edit 的匹配依据——抹掉的注释会导致跨行 old_string 不匹配。
编辑前请对目标区间读取原文。
"""
from __future__ import annotations

import io
import re
import sys
import tokenize
from pathlib import Path

# 语义性注释：整行或行尾都必须保留，否则会改变类型检查 / lint 的行为
KEEP_PATTERNS = (
    re.compile(r"#\s*(type:|noqa|pragma|isort:|fmt:)"),          # Python 工具指令
    re.compile(r"^#!"),                                          # shebang
    re.compile(r"coding[:=]"),                                   # 编码声明
    re.compile(r"(#|//)\s*noinspection"),                        # IDE
    re.compile(r"//\s*(@ts-(ignore|expect-error)|eslint-|prettier-)"),  # TS/JS
)


def keep(line: str) -> bool:
    return any(p.search(line) for p in KEEP_PATTERNS)

C_LIKE = {".java", ".js", ".jsx", ".ts", ".tsx", ".go", ".rs", ".c", ".cpp", ".h"}
SQL_LIKE = {".sql"}
SUPPORTED = {".py"} | C_LIKE | SQL_LIKE
SKIP_DIRS = {".git", "node_modules", "__pycache__", ".venv", "venv", "dist", "build", "target", ".idea"}


def strip_python(src: str) -> str:
    """用 tokenize 精确定位注释与 docstring 的字符区间，替换为空格。"""
    lines = src.splitlines(keepends=True)
    offsets, pos = [], 0
    for line in lines:
        offsets.append(pos)
        pos += len(line)

    buf = list(src)

    def blank(start: tuple[int, int], end: tuple[int, int]) -> None:
        s_abs = offsets[start[0] - 1] + start[1]
        e_abs = offsets[end[0] - 1] + end[1]
        for i in range(s_abs, min(e_abs, len(src))):
            if src[i] != "\n":
                buf[i] = " "

    try:
        for tok in tokenize.generate_tokens(io.StringIO(src).readline):
            if tok.type == tokenize.COMMENT:
                if keep(tok.line):
                    continue
                blank(tok.start, tok.end)
            elif tok.type == tokenize.STRING and tok.string[:3] in ('"""', "'''"):
                blank(tok.start, tok.end)
    except (tokenize.TokenError, IndentationError):
        pass
    return "".join(buf)


def strip_c_like(src: str, line_marker: str = "//", block: bool = True) -> str:
    """状态机：区分 代码 / 行注释 / 块注释 / 字符串 / 字符 / 文本块。"""
    out = list(src)
    n = len(src)
    i = 0
    state = "code"
    lm = len(line_marker)

    while i < n:
        ch = src[i]

        if state == "code":
            if src.startswith(line_marker, i):
                if block:
                    pass
                # 语义性注释整行保留
                eol = src.find("\n", i)
                eol = n if eol == -1 else eol
                if keep(src[i:eol]):
                    i = eol
                    continue
                state = "line"
                for k in range(i, min(i + lm, n)):
                    out[k] = " "
                i += lm
                continue
            if block and src.startswith("/*", i):
                out[i] = out[i + 1] = " "
                state = "block"
                i += 2
                continue
            if src.startswith('"""', i):
                state = "text"
                i += 3
                continue
            if ch == "`":
                state = "template"
                i += 1
                continue
            if ch == '"':
                state = "string"
                i += 1
                continue
            if ch == "'":
                state = "char"
                i += 1
                continue
            i += 1

        elif state == "line":
            if ch == "\n":
                state = "code"
            else:
                out[i] = " "
            i += 1

        elif state == "block":
            if src.startswith("*/", i):
                out[i] = out[i + 1] = " "
                state = "code"
                i += 2
                continue
            if ch != "\n":
                out[i] = " "
            i += 1

        elif state == "string":
            if ch == "\\":
                i += 2
                continue
            if ch == '"' or ch == "\n":
                state = "code"
            i += 1

        elif state == "char":
            if ch == "\\":
                i += 2
                continue
            if ch == "'" or ch == "\n":
                state = "code"
            i += 1

        elif state == "template":
            if ch == "\\":
                i += 2
                continue
            if ch == "`":
                state = "code"
            i += 1

        elif state == "text":
            if src.startswith('"""', i):
                state = "code"
                i += 3
                continue
            i += 1

    return "".join(out)


def strip_file(path: Path) -> str:
    src = path.read_text(encoding="utf-8", errors="replace")
    suffix = path.suffix.lower()
    if suffix == ".py":
        return strip_python(src)
    if suffix in C_LIKE:
        return strip_c_like(src, "//", block=True)
    if suffix in SQL_LIKE:
        return strip_c_like(src, "--", block=True)
    return src


def collect(arg: str) -> list[Path]:
    """文件原样返回；目录递归收集受支持的文件。"""
    path = Path(arg)
    if path.is_file():
        return [path]
    if path.is_dir():
        found = []
        for f in sorted(path.rglob("*")):
            if not f.is_file() or f.suffix.lower() not in SUPPORTED:
                continue
            if SKIP_DIRS & set(f.parts):
                continue
            found.append(f)
        return found
    return []


def density(text: str) -> int:
    return len(re.sub(r"\s", "", text))


def main() -> int:
    argv = sys.argv[1:]
    flags = {a for a in argv if a.startswith("-")}
    args = [a for a in argv if not a.startswith("-")]

    if {"-h", "--help"} & flags or not args:
        print(__doc__)
        return 0 if flags else 1

    paths: list[Path] = []
    for arg in args:
        hits = collect(arg)
        if not hits:
            print(f"# 跳过（无受支持文件）: {arg}", file=sys.stderr)
        paths.extend(hits)

    if not paths:
        return 1

    stats = bool({"-s", "--stats"} & flags)
    multi = len(paths) > 1

    for path in paths:
        try:
            src = path.read_text(encoding="utf-8", errors="replace")
        except OSError as exc:
            print(f"# 读取失败: {path} ({exc})", file=sys.stderr)
            continue
        out = strip_file(path)
        if multi:
            print(f"# ===== {path} =====")
        sys.stdout.write(out)
        if not out.endswith("\n"):
            sys.stdout.write("\n")
        if stats:
            d0, d1 = density(src), density(out)
            cut = 100 * (1 - d1 / d0) if d0 else 0.0
            print(f"# {path}: {cut:.0f}% 缩减 ({d0} → {d1} 非空白字符)", file=sys.stderr)

    return 0


if __name__ == "__main__":
    sys.exit(main())
