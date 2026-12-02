#!/usr/bin/env bash
# CI: pick each launcher icon color in Settings and assert the app survives
# and the matching launcher alias becomes the enabled one.
# Args: <apk> <outdir>
APK="$1"; OUT="$2"; PKG=com.temzit.recorder
mkdir -p "$OUT"; LOG="$OUT/icon-test.txt"; : > "$LOG"
adb wait-for-device
adb install -r "$APK" >> "$LOG" 2>&1
adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell cmd locale set-app-locales $PKG --locales en
adb logcat -c
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 8

dump() { adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null 2>&1; }
# print "x y" of the first node whose attrs contain $1 (text or content-desc), else nothing
find_node() {
  python3 - "$1" <<'PY'
import re, sys
want = sys.argv[1]
need = 1 if want == 'White' else 2   # accent row reuses Navy/Black/Red labels; need both rows visible
cnt = 0
xml = open('/tmp/ui.xml', encoding='utf-8').read()
hit = None
# the accent swatches reuse the same labels; the icon swatches come LAST
for m in re.finditer(r'<node\b[^>]*>', xml):
    n = m.group(0)
    if f'text="{want}"' in n or f'content-desc="{want}"' in n:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        x1, y1, x2, y2 = map(int, b.groups())
        hit = ((x1+x2)//2, (y1+y2)//2); cnt += 1
if hit and cnt >= need: print(*hit)
PY
}
bottom_button() {
  dump
  python3 - <<'PY'
import re
xml = open('/tmp/ui.xml', encoding='utf-8').read()
nodes = []; H = 0
for m in re.finditer(r'<node\b[^>]*>', xml):
    n = m.group(0)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b: continue
    x1, y1, x2, y2 = map(int, b.groups()); H = max(H, y2)
    if 'clickable="true"' in n: nodes.append(((x1+x2)//2, (y1+y2)//2))
if nodes:
    cx, cy = max(nodes, key=lambda t: t[1])
    if cy > H*0.5: print(cx, cy)
PY
}
# onboarding
for i in 1 2 3 4; do XY=$(bottom_button); [ -n "$XY" ] && adb shell input tap $XY; sleep 3; done
# stop recording that the last onboarding tap may have started
dump; XY=$(find_node "Stop"); [ -n "$XY" ] && adb shell input tap $XY; sleep 2
# open Settings: leftmost clickable in the top strip
dump
XY=$(python3 - <<'PY'
import re
xml = open('/tmp/ui.xml', encoding='utf-8').read()
c = []; H = 0
for m in re.finditer(r'<node\b[^>]*>', xml):
    n = m.group(0); b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b: continue
    x1, y1, x2, y2 = map(int, b.groups()); H = max(H, y2)
    if 'clickable="true"' in n: c.append(((x1+x2)//2, (y1+y2)//2))
top = sorted([p for p in c if p[1] < H*0.09])
if top: print(*top[0])
PY
)
echo "settings tap: $XY" >> "$LOG"
adb shell input tap $XY; sleep 3
FAIL=0
for COLOR in Navy Black White Red; do
  FOUND=""
  for try in 1 2 3 4; do
    dump; XY=$(find_node "$COLOR")
    if [ -n "$XY" ]; then FOUND=1; break; fi
    adb shell input swipe 500 1800 500 400 300; sleep 1
  done
  if [ -z "$FOUND" ]; then echo "$COLOR: swatch NOT FOUND" >> "$LOG"; FAIL=1; continue; fi
  adb shell input tap $XY; sleep 4
  PID=$(adb shell pidof $PKG | tr -d '\r')
  ENABLED=$(adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $PKG | grep -o 'Alias[A-Za-z]*' | sort -u | tr '\n' ' ')
  echo "$COLOR: pid='$PID' launcher-aliases='$ENABLED'" >> "$LOG"
  adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "$OUT/after-$COLOR.png" > /dev/null
  [ -z "$PID" ] && FAIL=1
  case "$ENABLED" in *"Alias$COLOR"*) ;; *) FAIL=1; echo "$COLOR: expected Alias$COLOR enabled" >> "$LOG";; esac
done
adb logcat -d -b crash > "$OUT/crash-log.txt" 2>&1
grep -q "FATAL EXCEPTION" "$OUT/crash-log.txt" && { echo "FATAL EXCEPTION in logcat" >> "$LOG"; FAIL=1; }
echo "RESULT: $([ $FAIL = 0 ] && echo PASS || echo FAIL)" >> "$LOG"
cat "$LOG"
exit 0
