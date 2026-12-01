#!/usr/bin/env bash
set -euo pipefail

# Scans Kotlin source under app/src/main/kotlin (and flavor kotlin dirs) for hardcoded
# user-visible string literals passed to Text(...) or contentDescription = ... inside @Composable files.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if command -v python3 >/dev/null 2>&1 && python3 -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="python3"
elif command -v python >/dev/null 2>&1 && python -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="python"
else
    echo "ERROR: python3 or python is required to run check_no_hardcoded_strings.sh" >&2
    exit 1
fi

"$PYTHON_BIN" - "$REPO_ROOT" <<'PY'
import os
import re
import sys

repo_root = sys.argv[1]
app_src = os.path.join(repo_root, "app", "src")

if not os.path.isdir(app_src):
    print("OK: app/src not found; nothing to scan.")
    sys.exit(0)

# Collect kotlin source dirs under app/src/*/kotlin (excluding test / androidTest)
kotlin_dirs = []
for entry in sorted(os.listdir(app_src)):
    if entry in ("test", "androidTest") or entry.startswith("test"):
        continue
    kdir = os.path.join(app_src, entry, "kotlin")
    if os.path.isdir(kdir):
        kotlin_dirs.append(kdir)

if not kotlin_dirs:
    print("OK: no Kotlin source directories found under app/src.")
    sys.exit(0)

def strip_comments(src: str) -> str:
    # Preserve newlines so line numbers stay accurate.
    out = []
    i = 0
    n = len(src)
    in_line_comment = False
    in_block_comment = False
    in_string = False
    in_triple_string = False
    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
                out.append("\n")
            else:
                out.append(" ")
            i += 1
        elif in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                out.append("  ")
                i += 2
            elif ch == "\n":
                out.append("\n")
                i += 1
            else:
                out.append(" ")
                i += 1
        elif in_triple_string:
            out.append(ch)
            if src[i:i+3] == '"""':
                out.append('""')
                in_triple_string = False
                i += 3
            else:
                i += 1
        elif in_string:
            out.append(ch)
            if ch == "\\" and i + 1 < n:
                out.append(nxt)
                i += 2
            elif ch == '"':
                in_string = False
                i += 1
            else:
                i += 1
        else:
            if ch == "/" and nxt == "/":
                in_line_comment = True
                out.append("  ")
                i += 2
            elif ch == "/" and nxt == "*":
                in_block_comment = True
                out.append("  ")
                i += 2
            elif src[i:i+3] == '"""':
                in_triple_string = True
                out.append('"""')
                i += 3
            elif ch == '"':
                in_string = True
                out.append('"')
                i += 1
            else:
                out.append(ch)
                i += 1
    return "".join(out)

text_call_re = re.compile(r'\bText\s*\(\s*(?:text\s*=\s*)?"([^"\\]*(?:\\.[^"\\]*)*)"', re.MULTILINE)
cd_assign_re = re.compile(r'\bcontentDescription\s*=\s*"([^"\\]*(?:\\.[^"\\]*)*)"', re.MULTILINE)

violations = []

for kdir in kotlin_dirs:
    for root, _, files in os.walk(kdir):
        for fname in sorted(files):
            if not fname.endswith(".kt"):
                continue
            fpath = os.path.join(root, fname)
            with open(fpath, "r", encoding="utf-8") as f:
                raw = f.read()
            if "@Composable" not in raw:
                continue
            cleaned = strip_comments(raw)
            rel_path = os.path.relpath(fpath, repo_root).replace("\\", "/")
            for pattern, kind in ((text_call_re, "Text(...)"), (cd_assign_re, "contentDescription = ...")):
                for m in pattern.finditer(cleaned):
                    literal = m.group(1)
                    if literal == "":
                        continue
                    line_no = cleaned.count("\n", 0, m.start()) + 1
                    violations.append(f"{rel_path}:{line_no}: hardcoded string in {kind}: \"{literal}\"")

if violations:
    print("FAIL: Hardcoded user-visible string literals found in Composable code:", file=sys.stderr)
    for v in violations:
        print(f"  {v}", file=sys.stderr)
    sys.exit(1)

print("OK: No hardcoded user-visible strings in Composable Kotlin files.")
PY
