#!/usr/bin/env bash
# One step for new data: add the pasted batches, fetch photos, regenerate the app data,
# bump the app version and build the APK.
#   tools/update.sh data/batches/NEW.txt [more.txt ...]
set -euo pipefail
cd "$(dirname "$0")/.."
[ $# -gt 0 ] && python3 tools/flashcards.py add "$@"
python3 tools/flashcards.py images
python3 tools/flashcards.py credits
python3 tools/flashcards.py gen
python3 - <<'PY'
import re
p = "android/AndroidManifest.xml"
s = open(p).read()
code = int(re.search(r'versionCode="(\d+)"', s).group(1)) + 1
s = re.sub(r'versionCode="\d+"', f'versionCode="{code}"', s)
s = re.sub(r'versionName="[^"]+"', f'versionName="{code - 1}.0"', s)
open(p, "w").write(s)
print("App version", f"{code - 1}.0")
PY
android/build.sh
