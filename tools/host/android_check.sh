#!/usr/bin/env bash
# Android の画面（ui/ の Compose）まで手元でコンパイルし、Android Lint を走らせる（2026-12-28）。APK は作らない＝NDK・OR-Tools は要らない。
#   使い方: bash tools/host/android_check.sh [gradle のタスク。既定 lintDebug、コンパイルだけなら compileDebugKotlin]
#   初回は SDK と Gradle を ~/.cache/magi-android へ入れる（約 1GB）。dl.google.com・services.gradle.org・Maven へ届くことが条件。
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
C=${MAGI_ANDROID_CACHE:-$HOME/.cache/magi-android}; mkdir -p "$C"
GV=9.3.1; GSHA=b266d5ff6b90eada6dc3b20cb090e3731302e553a27c5d3e4df1f0d76beaff06   # android-sdk.yml と同じ版・同じ値
if [ ! -x "$C/gradle-$GV/bin/gradle" ]; then
  curl -sSfL --retry 3 -o "$C/g.zip" "https://services.gradle.org/distributions/gradle-$GV-bin.zip"
  echo "$GSHA  $C/g.zip" | sha256sum -c - >/dev/null
  unzip -qo "$C/g.zip" -d "$C"; rm "$C/g.zip"
fi
if [ ! -d "$C/sdk/platforms/android-36" ] || [ ! -d "$C/sdk/build-tools/36.0.0" ]; then
  Z=$(curl -sSf https://dl.google.com/android/repository/repository2-3.xml | grep -oE 'commandlinetools-linux-[0-9]+_latest.zip' | sort -t- -k3 -V | tail -1)
  curl -sSfL --retry 3 -o "$C/t.zip" "https://dl.google.com/android/repository/$Z"
  rm -rf "$C/t"; unzip -qo "$C/t.zip" -d "$C/t"; rm "$C/t.zip"
  (yes || true) | "$C/t/cmdline-tools/bin/sdkmanager" --sdk_root="$C/sdk" --licenses >/dev/null 2>&1 || true
  "$C/t/cmdline-tools/bin/sdkmanager" --sdk_root="$C/sdk" "platforms;android-36" "build-tools;36.0.0" >/dev/null
fi
cd "$ROOT"
LOG="$C/last.log"
for n in 1 2 3 4; do   # Maven が混むと 429 を返す。取れた分はキャッシュに残るので、間を空けて続きから
  if ANDROID_HOME="$C/sdk" GRADLE_USER_HOME="$C/gradle-home" "$C/gradle-$GV/bin/gradle" "${1:-lintDebug}" --no-daemon --console=plain > "$LOG" 2>&1; then
    grep -E '^w: |^BUILD' "$LOG" | sed "s#file://$ROOT/##"
    T="$ROOT/app/build/reports/lint-results-debug.txt"
    if [ "${1:-lintDebug}" = lintDebug ] && [ -f "$T" ]; then grep -E ': (Error|Warning|Hint): ' "$T" | sed "s#$ROOT/##" || true; fi
    exit 0
  fi
  grep -qE 'status code (429|5[0-9][0-9])|timed out|Connection reset' "$LOG" || break
  sleep $((n * 30))
done
grep -E '^e: ' "$LOG" || tail -30 "$LOG"
exit 1
