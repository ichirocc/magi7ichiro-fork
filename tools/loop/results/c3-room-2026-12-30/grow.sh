#!/bin/bash
# run.sh <OR-Tools の場所> <データ名> <種> [秒=300] [形]  （先に build を MAGI_BUILD=1 で）
set -e
export LANG=C.utf8 LC_ALL=C.utf8
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../../../.." && pwd); O=$1; W=${WORK:-/tmp/grow}
L=${MAGI_HOST_LIBS:-$HOME/.cache/magi-host-libs}; KV=2.3.21; CV=1.8.1
CP="$L/kotlin-stdlib-$KV.jar:$L/kotlinx-coroutines-core-jvm-$CV.jar:$L/json-20240303.jar"
if [ -n "$MAGI_BUILD" ]; then
  rm -rf "$W"; mkdir -p "$W/main" "$W/lib"
  KC="$L/kotlin-compiler-embeddable-$KV.jar:$L/kotlin-stdlib-$KV.jar:$L/kotlin-script-runtime-$KV.jar:$L/kotlin-reflect-$KV.jar:$L/kotlin-daemon-embeddable-$KV.jar:$L/trove4j-1.0.20200330.jar:$L/annotations-13.0.jar:$L/kotlinx-coroutines-core-jvm-$CV.jar"
  J=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
  A=$ROOT/app/src/main/java/com/magi/app
  mkdir -p "$W/src"; cp -r "$A/v6" "$A/model" "$ROOT/app/src/main/cpp" "$W/src/"; patch -s -d "$W/src" -p1 < "$HERE/grow.patch"
  g++ -O3 -DNDEBUG -std=c++20 -shared -fPIC -pthread -DMAGI_WITH_CPSAT -DOR_PROTO_DLL= -DUSE_GLOP -DUSE_BOP -I"$J/include" -I"$J/include/linux" -I "$W/src/cpp" -I "$O/include" \
    "$W/src/cpp/magi_native.cpp" -L"$O/lib" -lortools -lprotobuf $(ls "$O"/lib/libabsl_*.so | sed 's#.*/lib\(.*\)\.so#-l\1#') -Wl,-rpath,"$O/lib" -o "$W/lib/libmagi_native.so" &
  # 製品のコードは変えず、写しに grow.patch（最後の解き直しの新しい形）を当てて測る。
  java -Xmx3g -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -jvm-target 17 -cp "$CP" -d "$W/main" \
    $(find "$W/src" -name '*.kt') "$ROOT"/tools/host/stubs/*.kt "$HERE/GrowBench.kt" 2>&1 | grep -E "^e: |error:" && exit 1
  wait %1; exit 0
fi
java -Xmx3g -Dfile.encoding=UTF-8 -Djava.library.path="$W/lib" -cp "$CP:$W/main" probe.grow.GrowBenchKt "$ROOT/app/src/test/resources" "$2" "$3" "${4:-300}" ${5:+"$5"} 2>&1 | grep --line-buffered -E "^(RUN|LINE|BOARD|GROW)|xception"
