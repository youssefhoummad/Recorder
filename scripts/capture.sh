#!/usr/bin/env bash
# CI screenshot capture for Recorder.
# Args: <shot-name> <locale> <rotation 0|1>
set -e
NAME="$1"; LANG="$2"; ROT="$3"
PKG=com.temzit.recorder
LOG=shots/$NAME-log.txt
mkdir -p shots

adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell cmd locale set-app-locales $PKG --locales "$LANG"

# Rotation: lock to user_rotation, then power-cycle so it applies.
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation "$ROT"
adb shell input keyevent 26; sleep 3
adb shell input keyevent 26; sleep 3
adb shell input keyevent 82; sleep 2

{
  echo "name=$NAME lang=$LANG rot=$ROT"
  echo -n "wm size: "; adb shell wm size
  echo -n "user_rotation: "; adb shell settings get system user_rotation
} > "$LOG"

adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 8

# Tap the bottom-most clickable node (onboarding Next / Allow-and-start), locale-independent.
tap_bottom_button() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || return 0
  adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null 2>&1 || return 0
  local XY
  XY=$(python3 - <<'PY'
import re
try:
    xml = open('/tmp/ui.xml', encoding='utf-8').read()
except Exception:
    raise SystemExit
H = 0
best = None
for m in re.finditer(r'<node[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*?/>', xml):
    node = m.group(0)
    if 'clickable="true"' not in node:
        continue
    x1,y1,x2,y2 = map(int, m.groups())
    H = max(H, y2)
    cy = (y1+y2)/2
    if best is None or cy > best[0]:
        best = (cy, (x1+x2)//2, (y1+y2)//2)
# Only tap if the lowest clickable is in the lower half (a button, not a list item)
if best and H and best[0] > H*0.5:
    print(best[1], best[2])
PY
)
  if [ -n "$XY" ]; then adb shell input tap $XY; echo "tap_bottom: $XY" >> "$LOG"; fi
  sleep 3
}

for i in 1 2 3 4; do tap_bottom_button; done

shot() { adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "shots/$1.png" > /dev/null; }
shot "$NAME-record"

# Library: second clickable icon in the top strip (forced-LTR header: settings, library).
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true
adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null 2>&1 || true
LIB=$(python3 - <<'PY'
import re
try:
    xml = open('/tmp/ui.xml', encoding='utf-8').read()
except Exception:
    raise SystemExit
nodes = []
H = 0
for m in re.finditer(r'<node[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*?/>', xml):
    node = m.group(0)
    if 'clickable="true"' not in node:
        continue
    x1,y1,x2,y2 = map(int, m.groups())
    H = max(H, y2)
    nodes.append(((x1+x2)//2, (y1+y2)//2))
top = sorted([n for n in nodes if n[1] < H*0.09], key=lambda n: n[0])
if len(top) >= 2:
    print(top[1][0], top[1][1])
PY
)
if [ -n "$LIB" ]; then adb shell input tap $LIB; echo "tap_library: $LIB" >> "$LOG"; fi
sleep 3
shot "$NAME-library"
echo "done: $(ls shots/)"
