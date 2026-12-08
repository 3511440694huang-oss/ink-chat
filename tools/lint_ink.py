#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""ink-chat 静态闸门：纸面语言 + 正则 ICU 安全 + 占位实现。

用法：python3 tools/lint_ink.py [工程根目录]
退出码 0 = 全部通过；1 = 有违规（逐条打印）。
这是 lead 的验收脚本，子代理改动后由 lead 统一跑。
"""
import os
import re
import sys

ROOT = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app", "src", "main", "java")
TEST = os.path.join(ROOT, "app", "src", "test", "java")

violations = []


def add(kind, path, line, detail):
    rel = os.path.relpath(path, ROOT)
    violations.append(f"[{kind}] {rel}:{line} {detail}")


def kotlin_files(base):
    for dirpath, _, names in os.walk(base):
        for n in names:
            if n.endswith(".kt"):
                yield os.path.join(dirpath, n)


# 1) 正则：ICU 对未转义的 { } 敏感（Android 16/17 直接抛 PatternSyntaxException）
REGEX_LITERAL = re.compile(r'Regex\(\s*("(?:[^"\\]|\\.)*")')
for p in kotlin_files(SRC):  # 测试目录故意包含坏正则做夹具，不扫
    text = open(p, encoding="utf-8", errors="ignore").read().splitlines()
    for i, line in enumerate(text, 1):
        if line.lstrip().startswith("//"):
            continue
        for m in REGEX_LITERAL.finditer(line):
            raw = m.group(1)
            # 取出模式正文（去掉引号），逐个字符扫花括号，判断是否被反斜杠转义、是否在字符类内
            body = raw[1:-1]
            # Kotlin 源码里的转义要先还原（\\ -> \；\" -> "），否则会把 \{ 误判成未转义
            body = body.replace('\\\\', '\\').replace('\\"', '"')
            escaped = False
            in_class = False
            for ch in body:
                if in_class and ch != "]":
                    continue
                if escaped:
                    escaped = False
                    continue
                if ch == "\\":
                    escaped = True
                    continue
                if ch == "[":
                    in_class = True
                elif ch == "]":
                    in_class = False
                elif ch == "{":
                    add("REGEX", p, i, f"未转义的 '{{' 可能被 ICU 当作量词起始：{raw}")
                elif ch == "}":
                    add("REGEX", p, i, f"未转义的 '}}' 在 Android 16+ ICU 直接抛异常：{raw}")

# 2) 纸面语言：不允许动画 / 彩色（字符串里的 hex 颜色、Color.Red 之类）
BANNED_API = ["AnimatedVisibility", "AnimatedContent", "Crossfade", "rememberInfiniteTransition",
              "animateFloatAsState", "animateDpAsState", "animateColorAsState",
              "rememberRipple", "ripple("]
BANNED_PATTERNS = [re.compile(r"(?<!be)(?<![a-z])tween\s*\("), re.compile(r"(?<![a-z])spring\s*\("),
                   re.compile(r"\bindication\s*=(?!\s*null)")]
COLOR_LITERAL = re.compile(r"\bColor\((0x[0-9A-Fa-f]{6,8}|[A-Z][A-Za-z]+)\)")
COLOR_NAMED = re.compile(r"\bColor\.(Red|Green|Blue|Yellow|Magenta|Cyan)\b")
for p in kotlin_files(SRC):
    text = open(p, encoding="utf-8", errors="ignore").read().splitlines()
    for i, line in enumerate(text, 1):
        s = line.lstrip()
        if s.startswith("//") or s.startswith("*"):
            continue
        for api in BANNED_API:
            if api in line:
                add("MOTION", p, i, f"出现动画/涟漪 API：{api}")
        for rx in BANNED_PATTERNS:
            m2 = rx.search(line)
            if m2:
                add("MOTION", p, i, f"出现动画/涟漪用法：{m2.group(0)}")
        for m in COLOR_LITERAL.finditer(line):
            if "Color(0x" in line and "theme/" in p.replace(os.sep, "/"):
                continue
            add("COLOR", p, i, f"出现字面色：{m.group(0)}")
        if COLOR_NAMED.search(line):
            add("COLOR", p, i, "出现具名彩色：" + COLOR_NAMED.search(line).group(0))

# 3) 占位实现
for p in kotlin_files(SRC):
    text = open(p, encoding="utf-8", errors="ignore").read().splitlines()
    for i, line in enumerate(text, 1):
        if re.search(r"\bTODO\(\s*\)", line) or "NotImplementedError" in line:
            add("STUB", p, i, "占位实现（TODO()/NotImplementedError）")

print(f"扫描完毕，共 {len(violations)} 条。")
for v in violations:
    print(v)
sys.exit(1 if violations else 0)
