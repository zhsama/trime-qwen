#!/usr/bin/env bash
# Export slim 雾凇 files from ~/Library/Rime to a staging dir or adb-push to /sdcard/rime
set -euo pipefail
SRC="${RIME_SRC:-$HOME/Library/Rime}"
DEST="${1:-$HOME/github/trime-qwen/rime-profile-slim}"

rm -rf "$DEST"
mkdir -p "$DEST/cn_dicts" "$DEST/en_dicts" "$DEST/lua" "$DEST/opencc"

copy() {
  local rel="$1"
  if [[ -e "$SRC/$rel" ]]; then
    mkdir -p "$DEST/$(dirname "$rel")"
    cp -R "$SRC/$rel" "$DEST/$rel"
  fi
}

# schemas / lua / opencc / phrase
for f in \
  rime_ice.schema.yaml rime_ice.dict.yaml rime_ice.custom.yaml \
  melt_eng.schema.yaml melt_eng.dict.yaml \
  radical_pinyin.schema.yaml radical_pinyin.dict.yaml \
  t9.schema.yaml \
  default.yaml default.custom.yaml \
  custom_phrase.txt \
  symbols_v.yaml \
  lua opencc
do
  copy "$f"
done

for f in 8105.dict.yaml base.dict.yaml ext.dict.yaml others.dict.yaml; do
  copy "cn_dicts/$f"
done

for f in en.dict.yaml en_ext.dict.yaml en_programmer.dict.yaml; do
  copy "en_dicts/$f"
done

# slim: drop tencent import and grammar
python3 - <<PY
from pathlib import Path
d = Path("$DEST")
ice = d / "rime_ice.dict.yaml"
if ice.exists():
    lines = []
    for line in ice.read_text().splitlines(True):
        if "cn_dicts/tencent" in line:
            continue
        if "cn_dicts/41448" in line:
            continue
        lines.append(line)
    ice.write_text("".join(lines))

custom = d / "rime_ice.custom.yaml"
if custom.exists():
    text = custom.read_text()
    # drop grammar block so Android librime without grammar plugin is happy
    out = []
    skip = False
    for line in text.splitlines(True):
        if line.startswith("  grammar:"):
            skip = True
            continue
        if skip:
            if line.startswith("    "):
                continue
            skip = False
        out.append(line)
    custom.write_text("".join(out))

default_custom = d / "default.custom.yaml"
patch = """
  schema_list:
    - schema: rime_ice
"""
if default_custom.exists():
    t = default_custom.read_text()
    if "schema_list:" not in t:
        default_custom.write_text(t.rstrip() + "\n" + patch)
PY

# user.yaml hint
printf 'var:\n  previously_selected_schema: rime_ice\n' > "$DEST/user.yaml"

echo "exported slim profile -> $DEST"
echo "adb: adb push $DEST/. /sdcard/rime/"
