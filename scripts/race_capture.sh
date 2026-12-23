#!/usr/bin/env bash
# Emulator check for the recorder sweep: does a STOP that lands while the mic is
# still opening actually stop the recording?
# The service is not exported, so `am startservice` cannot reach it: everything here
# goes through the real UI, and a double tap on the record button is the user path
# that hits the start window (two taps land ~150 ms apart).
# Args: <label> <apk path>
set -u
LABEL="$1"; APK="$2"
PKG=com.temzit.recorder
RECS=/sdcard/Android/data/$PKG/files/Music/Recordings
LOG=shots/race-$LABEL-log.txt
START_AR='ابدأ التسجيل'
STOP_AR='إيقاف وحفظ'
LIB_AR='المكتبة'
mkdir -p shots
: > "$LOG"

say() { echo "$@" | tee -a "$LOG"; }
shot() { adb shell screencap -p /sdcard/s.png >/dev/null 2>&1 && adb pull /sdcard/s.png "shots/$1.png" >/dev/null 2>&1; }
count() { adb shell "ls -1 $RECS 2>/dev/null | wc -l" | tr -d '\r '; }

dump_ui() {
  for t in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    if adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1; then
      N=$(grep -c "<node" /tmp/ui.xml || true)
      [ "$N" -gt 0 ] && return 0
    fi
    sleep 2
  done
  return 1
}

# Center of the first node whose label (text or content-desc) contains $1.
find_xy() {
  dump_ui || return 0
  python3 - "$1" <<'PY'
import html, re, sys
needle = sys.argv[1]
try:
    xml = html.unescape(open('/tmp/ui.xml', encoding='utf-8').read())
except Exception:
    raise SystemExit
for m in re.finditer(r'<node\b[^>]*>', xml):
    node = m.group(0)
    if needle not in node:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if b:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
}

has_label() { [ -n "$(find_xy "$1")" ]; }

# Bottom-most clickable node: onboarding "next"/"allow and start" (locale independent).
tap_bottom() {
  dump_ui || return 0
  local XY
  XY=$(python3 - <<'PY'
import html, re
try:
    xml = html.unescape(open('/tmp/ui.xml', encoding='utf-8').read())
except Exception:
    raise SystemExit
nodes = []
for m in re.finditer(r'<node\b[^>]*>', xml):
    node = m.group(0)
    if 'clickable="true"' not in node:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    nodes.append(((x1 + x2) / 2, (y1 + y2) / 2))
if nodes:
    cx, cy = max(nodes, key=lambda n: n[1])
    print(int(cx), int(cy))
PY
)
  if [ -n "$XY" ]; then adb shell input tap $XY >/dev/null 2>&1; fi
  sleep 2
}

adb wait-for-device
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -r "$APK" >> "$LOG" 2>&1
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb shell cmd locale set-app-locales "$PKG" --locales ar >/dev/null 2>&1 || true
adb shell settings put system accelerometer_rotation 0
adb shell cmd window user-rotation lock 0 >/dev/null 2>&1 || true

adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 8
# Onboarding: tap through, but stop the moment the record screen is up, so no tap
# can land on the record button by accident.
for i in 1 2 3 4 5 6; do
  if has_label "$START_AR" || has_label "$STOP_AR"; then break; fi
  tap_bottom
done
sleep 2

# Whatever the onboarding left behind, start from idle.
STOP_XY=$(find_xy "$STOP_AR")
if [ -n "$STOP_XY" ]; then adb shell input tap $STOP_XY; sleep 10; fi
BASE=$(count)
say "baseline: recordings=$BASE record_button_up=$(has_label "$START_AR" && echo yes || echo no)"

START_XY=$(find_xy "$START_AR")
say "record button at '$START_XY'"
if [ -z "$START_XY" ]; then say "ABORT: no record button"; exit 1; fi

say "--- double tap on the record button (start, then stop ~150 ms later)"
adb shell "input tap $START_XY; input tap $START_XY" >/dev/null 2>&1
sleep 10
STILL=$(has_label "$STOP_AR" && echo yes || echo no)
say "10s after the double tap: screen_still_recording=$STILL recordings=$(count) (baseline $BASE)"
adb shell dumpsys activity services "$PKG" 2>/dev/null | grep -E "ServiceRecord|audio.RecordingService" | head -3 | tee -a "$LOG" || true
shot "$LABEL-A-double-tap"
adb shell run-as "$PKG" ls -l files/pending 2>/dev/null | tee -a "$LOG" || true

# Leave nothing running, then look at the library.
STOP_XY=$(find_xy "$STOP_AR")
if [ -n "$STOP_XY" ]; then adb shell input tap $STOP_XY; sleep 12; fi
END=$(count)
say "settled: recordings=$END (new files: $((END - BASE)))"
LIB_XY=$(find_xy "$LIB_AR")
if [ -n "$LIB_XY" ]; then adb shell input tap $LIB_XY; sleep 3; shot "$LABEL-B-library"; adb shell input keyevent KEYCODE_BACK; sleep 2; fi

adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
say "done: $(ls shots/ | tr '\n' ' ')"
