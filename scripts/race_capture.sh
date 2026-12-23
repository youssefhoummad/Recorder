#!/usr/bin/env bash
# Service-state checks for the recorder sweep: drives RecordingService through the
# three sequences that used to break, and records what the phone shows for each.
# Args: <label> <apk path>
set -u
LABEL="$1"; APK="$2"
PKG=com.temzit.recorder
SVC=$PKG/.audio.RecordingService
RECS=/sdcard/Android/data/$PKG/files/Music/Recordings
LOG=shots/race-$LABEL-log.txt
mkdir -p shots
: > "$LOG"

say() { echo "$@" | tee -a "$LOG"; }
shot() { adb shell screencap -p /sdcard/s.png >/dev/null 2>&1 && adb pull /sdcard/s.png "shots/$1.png" >/dev/null 2>&1; }
svc() { adb shell am startservice -n "$SVC" -a "$1" >/dev/null 2>&1 || true; }
count() { adb shell "ls -1 $RECS 2>/dev/null | wc -l" | tr -d '\r '; }
running() { adb shell dumpsys activity services "$PKG" 2>/dev/null | grep -c "audio.RecordingService" | tr -d '\r '; }

adb wait-for-device
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -r "$APK" >> "$LOG" 2>&1
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb shell cmd locale set-app-locales "$PKG" --locales ar >/dev/null 2>&1 || true
adb shell settings put system accelerometer_rotation 0
adb shell cmd window user-rotation lock 0 >/dev/null 2>&1 || true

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

# Onboarding: tap the bottom-most clickable node (locale independent).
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

# Tap a node whose label contains one of the needles (Arabic or English).
tap_label() {
  dump_ui || return 0
  local XY
  XY=$(python3 - "$@" <<'PY'
import html, re, sys
needles = sys.argv[1:]
try:
    xml = html.unescape(open('/tmp/ui.xml', encoding='utf-8').read())
except Exception:
    raise SystemExit
for m in re.finditer(r'<node\b[^>]*>', xml):
    node = m.group(0)
    if not any(n in node for n in needles):
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if b:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
  if [ -n "$XY" ]; then adb shell input tap $XY >/dev/null 2>&1; fi
  sleep 2
}

adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 8
for i in 1 2 3 4; do tap_bottom; done
sleep 2
svc app.recorder.STOP; sleep 8
BASE=$(count)
say "baseline: recordings=$BASE service_running=$(running)"

say "--- A: START and STOP back to back (the stop lands while the mic is still opening)"
adb shell "am startservice -n $SVC -a app.recorder.START; am startservice -n $SVC -a app.recorder.STOP" >/dev/null 2>&1 || true
sleep 8
say "A after 8s: service_running=$(running) recordings=$(count) (baseline $BASE)"
shot "$LABEL-A-after-start-stop"
svc app.recorder.STOP; sleep 8
A_END=$(count)
say "A settled: recordings=$A_END (new files: $((A_END - BASE)))"

say "--- B: STOP twice while the file is being saved"
svc app.recorder.START; sleep 5
adb shell "am startservice -n $SVC -a app.recorder.STOP; am startservice -n $SVC -a app.recorder.STOP" >/dev/null 2>&1 || true
sleep 16
B_END=$(count)
say "B settled: recordings=$B_END (new files: $((B_END - A_END))) service_running=$(running)"
adb shell run-as "$PKG" ls -l files/pending 2>/dev/null | tee -a "$LOG" || true
tap_label 'المكتبة' 'Library'
sleep 3
shot "$LABEL-B-library"
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1; sleep 2

say "--- C: START again while the recording is paused"
svc app.recorder.START; sleep 4
svc app.recorder.PAUSE; sleep 2
svc app.recorder.START; sleep 3
adb shell dumpsys notification --noredact > /tmp/notif.txt 2>/dev/null || true
grep -E "NotificationRecord|android\.title|android\.text|usesChronometer|when=" /tmp/notif.txt | grep -v "^$" | tail -20 | tee -a "$LOG" || true
adb shell cmd statusbar expand-notifications >/dev/null 2>&1; sleep 3
shot "$LABEL-C-notification"
adb shell cmd statusbar collapse >/dev/null 2>&1; sleep 1
svc app.recorder.STOP; sleep 8
say "C settled: recordings=$(count) service_running=$(running)"

adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
say "done: $(ls shots/ | tr '\n' ' ')"
