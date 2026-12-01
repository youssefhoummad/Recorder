#!/usr/bin/env bash
# CI screenshot capture: install APK, set locale/rotation, dismiss onboarding, shoot 2 screens.
# Args: <shot-name> <locale> <rotation 0|1>
set -e
NAME="$1"; LANG="$2"; ROT="$3"
PKG=com.temzit.recorder
adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell cmd locale set-app-locales $PKG --locales "$LANG"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation "$ROT"
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 8
read W H <<< "$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tr 'x' ' ')"
tap() { adb shell input tap $(( $1 * W / 100 )) $(( $2 * H / 100 )); sleep 2; }
# Onboarding pager: Next, Next, Allow-and-start (bottom-center button area)
tap 50 92
tap 50 92
tap 50 92
sleep 3
mkdir -p shots
shot() { adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "shots/$1.png" > /dev/null; }
shot "$NAME-record"
# Library screen: library icon is 2nd from top-left (forced LTR header)
read W2 H2 <<< "$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tr 'x' ' ')"
adb shell input tap $(( 13 * W2 / 100 )) $(( 5 * H2 / 100 )) > /dev/null || true
sleep 3
shot "$NAME-library"
echo "captured: $(ls shots/)"
