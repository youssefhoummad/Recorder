#!/usr/bin/env bash
# CI screenshot capture for Recorder.
# Args: <shot-name> <locale> <rotation 0|1>
set -e
NAME="$1"; LANG="$2"; ORIENT="$3"
PKG=com.temzit.recorder
LOG=shots/$NAME-log.txt
mkdir -p shots

adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell cmd locale set-app-locales $PKG --locales "$LANG"

# Orientation: AVD hw.initialOrientation (pre-launch) + explicit rotation lock.
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation "$ORIENT"
adb shell cmd window user-rotation lock "$ORIENT" > shots/rot-cmd.txt 2>&1 || true
sleep 3

{
  echo "name=$NAME lang=$LANG orient=$ORIENT"
  echo -n "wm size after rotation: "; adb shell wm size
  echo -n "dumpsys display rotation: "; adb shell dumpsys window displays | grep -m2 -E "mRotation|rotation=" || echo unknown; cat shots/rot-cmd.txt
} > "$LOG"

adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 8

dump_ui() {
  for t in 1 2 3; do
    OUT=$(adb shell uiautomator dump /sdcard/ui.xml 2>&1) || true
    if adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null 2>&1; then
      N=$(grep -c "<node" /tmp/ui.xml || true)
      echo "dump attempt $t: $OUT nodes=$N" >> "$LOG"
      [ "$N" -gt 0 ] && return 0
    else
      echo "dump attempt $t failed: $OUT" >> "$LOG"
    fi
    sleep 3
  done
  return 1
}

# Tap the bottom-most clickable node (onboarding Next / Allow-and-start), locale-independent.
tap_bottom_button() {
  dump_ui || return 0
  local XY
  XY=$(python3 - <<'PY'
import re
try:
    xml = open('/tmp/ui.xml', encoding='utf-8').read()
except Exception:
    raise SystemExit
H = 0
nodes = []
for m in re.finditer(r'<node\b[^>]*>', xml):
    node = m.group(0)
    if 'clickable="true"' not in node:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not b:
        continue
    x1,y1,x2,y2 = map(int, b.groups())
    H = max(H, y2)
    nodes.append(((x1+x2)/2, (y1+y2)/2))
if not nodes:
    print("", end="")
else:
    H = max(H, max(y for _, y in nodes))
    cx, cy = max(nodes, key=lambda n: n[1])
    if cy > H * 0.5:
        print(int(cx), int(cy))
PY
)
  echo "tap_bottom -> '$XY'" >> "$LOG"
  if [ -n "$XY" ]; then adb shell input tap $XY; fi
  sleep 3
}

for i in 1 2 3 4; do tap_bottom_button; done

shot() { adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "shots/$1.png" > /dev/null; }
shot "$NAME-record"

# Library: second clickable icon in the top strip (forced-LTR header: settings, library).
dump_ui || true
LIB=$(python3 - <<'PY'
import re
try:
    xml = open('/tmp/ui.xml', encoding='utf-8').read()
except Exception:
    raise SystemExit
nodes = []
H = 0
for m in re.finditer(r'<node\b[^>]*>', xml):
    node = m.group(0)
    if 'clickable="true"' not in node:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not b:
        continue
    x1,y1,x2,y2 = map(int, b.groups())
    H = max(H, y2)
    nodes.append(((x1+x2)//2, (y1+y2)//2))
lib = None
for m in re.finditer(r'<node\b[^>]*?>', xml):
    node = m.group(0)
    if 'Library' in node or 'المكتبة' in node:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if b:
            x1,y1,x2,y2 = map(int, b.groups())
            lib = ((x1+x2)//2, (y1+y2)//2)
if lib:
    print(lib[0], lib[1])
else:
    top = sorted([n for n in nodes if n[1] < H*0.09], key=lambda n: n[0])
    if len(top) >= 2:
        print(top[1][0], top[1][1])
PY
)
echo "tap_library -> '$LIB'" >> "$LOG"
if [ -n "$LIB" ]; then adb shell input tap $LIB; fi
sleep 3
shot "$NAME-library"
echo "done: $(ls shots/)" >> "$LOG"
