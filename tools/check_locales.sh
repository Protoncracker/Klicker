#!/usr/bin/env bash
set -euo pipefail

# Verifies 100% key parity, duplicate absence, non-empty values, format specifier parity,
# genuine translation (except canonical Lexicon terms), and forbidden-claim absence
# across values, values-pt-rBR, and values-es.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if command -v python3 >/dev/null 2>&1 && python3 -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="python3"
elif command -v python >/dev/null 2>&1 && python -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="python"
else
    echo "ERROR: python3 or python is required to run check_locales.sh" >&2
    exit 1
fi

"$PYTHON_BIN" - "$REPO_ROOT" <<'PY'
import os
import re
import sys
import xml.etree.ElementTree as ET

repo_root = sys.argv[1]
res_dir = os.path.join(repo_root, "app", "src", "main", "res")

locales = {
    "en": os.path.join(res_dir, "values", "strings.xml"),
    "pt-rBR": os.path.join(res_dir, "values-pt-rBR", "strings.xml"),
    "es": os.path.join(res_dir, "values-es", "strings.xml"),
}

canonical_lexicon_keys = {
    "app_name",
    "nav_humanizer",
    "humanizer_title",
    "nav_backends",
    "field_macro",
    "humanizer_dist_triangular",
    "mode_name_freerun",
    "mode_name_multipoint",
    "mode_name_synchronous",
    "mode_name_longclick",
    "mode_name_replay",
    "mode_name_slidingclick",
    "mode_name_perimeterclick",
    "mode_name_regionclick",
    "backend_name_a11y",
    "backend_name_shizuku",
    "backend_name_root",
}

fmt_spec_re = re.compile(r'%(?:\d+\$)?[-#+ 0,(]*(?:\d+)?(?:\.\d+)?[a-zA-Z%]')

forbidden_re = re.compile(
    r'\b(?:'
    r'conceal\w*|evad\w*|evasion|undetect\w*|bypass\w*|stealth\w*|anti-detect\w*|'
    r'cannot\s+be\s+killed|never\s+killed|unkillable|resists?\s+being\s+killed|'
    r'ocultar(?:se|\s+la\s+presencia|\s+a\s+presen[çc]a|\s+detec\w*)|'
    r'evadir\w*|evas[ií][oó]n|indetect\w*|eludir\w*|burlar\w*|camuflar\w*|disfar[çc]ar\w*|disimular\w*|'
    r'imposible\s+de\s+(?:cerrar|matar)|nunca\s+ser[aá]\s+cerrad[oa]|'
    r'n[aã]o\s+pode\s+ser\s+(?:encerrad[oa]|mort[oa])|imposs[ií]vel\s+de\s+encerrar'
    r')\b',
    re.IGNORECASE,
)

def parse_strings(path: str):
    if not os.path.isfile(path):
        raise RuntimeError(f"Missing strings file: {path}")
    tree = ET.parse(path)
    root = tree.getroot()
    entries = {}
    duplicates = []
    empty_keys = []
    for elem in root.findall("string"):
        name = elem.attrib.get("name")
        if not name:
            raise RuntimeError(f"Found <string> without name attribute in {path}")
        text = "".join(elem.itertext())
        if name in entries:
            duplicates.append(name)
        entries[name] = text
        if text.strip() == "":
            empty_keys.append(name)
    return entries, duplicates, empty_keys

def extract_format_specs(text: str):
    return [m.group(0) for m in fmt_spec_re.finditer(text) if m.group(0) != "%%"]

errors = []
parsed = {}

for loc, path in locales.items():
    try:
        entries, dups, empties = parse_strings(path)
    except Exception as exc:
        errors.append(f"[{loc}] Parse error: {exc}")
        continue
    parsed[loc] = entries
    for d in dups:
        errors.append(f"[{loc}] Duplicate key: {d}")
    for e in empties:
        errors.append(f"[{loc}] Empty value for key: {e}")
    for k, v in entries.items():
        if forbidden_re.search(v):
            errors.append(f"[{loc}] Forbidden concealment/unkillable claim in '{k}': {v}")

if len(parsed) == 3:
    en_keys = set(parsed["en"].keys())
    for loc in ("pt-rBR", "es"):
        loc_keys = set(parsed[loc].keys())
        missing = sorted(en_keys - loc_keys)
        extra = sorted(loc_keys - en_keys)
        for k in missing:
            errors.append(f"[{loc}] Missing key: {k}")
        for k in extra:
            errors.append(f"[{loc}] Extra key not in values/strings.xml: {k}")
        for k in sorted(en_keys & loc_keys):
            en_val = parsed["en"][k]
            loc_val = parsed[loc][k]
            en_specs = extract_format_specs(en_val)
            loc_specs = extract_format_specs(loc_val)
            if sorted(en_specs) != sorted(loc_specs):
                errors.append(
                    f"[{loc}] Format specifier mismatch for '{k}': en={en_specs} vs {loc}={loc_specs}"
                )
            if k not in canonical_lexicon_keys and en_val == loc_val:
                stripped = fmt_spec_re.sub("", en_val)
                if any(ch.isalpha() for ch in stripped):
                    errors.append(f"[{loc}] Untranslated value identical to English for '{k}': {loc_val}")

if errors:
    print("FAIL: Locale parity checks failed:", file=sys.stderr)
    for err in errors:
        print(f"  {err}", file=sys.stderr)
    sys.exit(1)

print(f"OK: All 3 locales have 100% parity ({len(parsed['en'])} keys), valid format specifiers, and clean translations.")
PY
