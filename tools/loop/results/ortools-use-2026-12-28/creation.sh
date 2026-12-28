#!/bin/bash
# run.sh <OR-Tools の場所> <データ名> <種> [秒=300] [形]  （先に build を MAGI_BUILD=1 で）
set -e
export LANG=C.utf8 LC_ALL=C.utf8
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../../../.." && pwd); O=$1; W=${WORK:-/tmp/spread}
L=${MAGI_HOST_LIBS:-$HOME/.cache/magi-host-libs}; KV=2.3.21; CV=1.8.1
CP="$L/kotlin-stdlib-$KV.jar:$L/kotlinx-coroutines-core-jvm-$CV.jar:$L/json-20240303.jar"
if [ -n "$MAGI_BUILD" ]; then
  rm -rf "$W"; mkdir -p "$W/main" "$W/lib"
  KC="$L/kotlin-compiler-embeddable-$KV.jar:$L/kotlin-stdlib-$KV.jar:$L/kotlin-script-runtime-$KV.jar:$L/kotlin-reflect-$KV.jar:$L/kotlin-daemon-embeddable-$KV.jar:$L/trove4j-1.0.20200330.jar:$L/annotations-13.0.jar:$L/kotlinx-coroutines-core-jvm-$CV.jar"
  J=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
  g++ -O3 -DNDEBUG -std=c++20 -shared -fPIC -pthread -DMAGI_WITH_CPSAT -DOR_PROTO_DLL= -DUSE_GLOP -DUSE_BOP -I"$J/include" -I"$J/include/linux" -I "$ROOT/app/src/main/cpp" -I "$O/include" \
    "$ROOT/app/src/main/cpp/magi_native.cpp" -L"$O/lib" -lortools -lprotobuf $(ls "$O"/lib/libabsl_*.so | sed 's#.*/lib\(.*\)\.so#-l\1#') -Wl,-rpath,"$O/lib" -o "$W/lib/libmagi_native.so" &
  A=$ROOT/app/src/main/java/com/magi/app
  # 測る間だけ、回数と探索の割合を書き換えられる写しを使う（製品のコードは変えない）。
  mkdir -p "$W/src"; cp -r "$A/v6" "$A/model" "$W/src/"
  sed -i 's/const val RUNS = 3/@JvmField var RUNS = 3\n    @JvmField var searchPercent = 80/; s#all \* 4 / 5#all * searchPercent / 100#; s/const val PHASE_STALL_MS/@JvmField var PHASE_STALL_MS/; s/const val KICK_PERCENT/@JvmField var KICK_PERCENT/' "$W/src/v6/MultiStart.kt"
  sed -i 's/^        while (n < MAX_RUNS) {/        while (n < MAX_RUNS) { val beganMs = EngineClock.nowMs()/; s/{ phase, rep, iters, ms ->$/{ phase, rep, iters, ms -> trace?.invoke(n, EngineClock.nowMs() - beganMs, phase, rep)/; s/^    @JvmField var searchPercent.*/&\n    @JvmField var trace: ((Int, Long, String, ViolationReport?) -> Unit)? = null/' "$W/src/v6/MultiStart.kt"
  sed -i 's/^    @JvmField var trace:.*/&\n    @JvmField var firstFull = false/' "$W/src/v6/MultiStart.kt"
  sed -i 's/^    @JvmField var firstFull = false/&\n    @JvmField var coFirst = false\n    @JvmField var handover = 0.0/' "$W/src/v6/MultiStart.kt"
  sed -i 's/{ sec, s, from, tell -> once(sec, s, multi, from, tell) }/{ sec, s, from, tell -> once(sec, s, if (from != null \&\& MultiStart.coFirst) multi.copy(cpsatCoRun = false) else multi, from, tell) }/' "$W/src/v6/V6FinalPort.kt"
  sed -i 's/^            if (kept == null || betterReport(r.report, kept.report)) { best = r; OptimizerRuntime.keepBest(r) }/&\n            if (handover > 0.0 \&\& kept != null \&\& r.report.hard >= kept.report.hard \&\& r.report.weightedScore > kept.report.weightedScore * (1.0 - handover)) break/' "$W/src/v6/MultiStart.kt"
  [ "$(grep -c 'coFirst\|handover' "$W/src/v6/MultiStart.kt")" = 3 ] && grep -q 'MultiStart.coFirst' "$W/src/v6/V6FinalPort.kt" || exit 1
  [ "$(grep -c 'trace?.invoke\|beganMs = ' "$W/src/v6/MultiStart.kt")" = 2 ] || exit 1
  [ "$(grep -c searchPercent "$W/src/v6/MultiStart.kt")" = 2 ] || exit 1
  java -Xmx3g -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -jvm-target 17 -cp "$CP" -d "$W/main" \
    $(find "$W/src" -name '*.kt') "$ROOT"/tools/host/stubs/*.kt "$HERE/CreationBench.kt" 2>&1 | grep -E "^e: |error:" && exit 1
  wait %1; exit 0
fi
java -Xmx3g -Dfile.encoding=UTF-8 -Djava.library.path="$W/lib" -cp "$CP:$W/main" probe.ortools.CreationBenchKt "$ROOT/app/src/test/resources" "$2" "$3" "${4:-300}" ${5:+"$5"} 2>&1 | grep --line-buffered -E "^(RUN|LINE|TRACE)|xception"
