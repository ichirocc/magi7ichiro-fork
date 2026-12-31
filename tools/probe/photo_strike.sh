#!/usr/bin/env bash
# 仮想のスマホで、架空の勤務表の写真の「線で消して書き直したマス」を測る（app/src/androidTest の PhotoStrikeMeasure）。
# android-emulator-runner の中から呼ぶ。APK は先に組んであること。結果は $1 のフォルダーへ。
set -x
OUT=${1:-photo-strike-out}; mkdir -p "$OUT"
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -e class com.magi.app.ui.PhotoStrikeMeasure com.magi.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/instrument.txt"
adb logcat -d -s PHOTOM:I AndroidRuntime:E TestRunner:* > "$OUT/logcat.txt" || true
D=/sdcard/Android/data/com.magi.app/files
for f in photo_strike.txt photo_strike_0.png photo_strike_1.png photo_strike_2.png; do adb pull "$D/$f" "$OUT/$f" || true; done
exit 0
