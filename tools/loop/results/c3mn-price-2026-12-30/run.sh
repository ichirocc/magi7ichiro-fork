#!/bin/bash
# run.sh <OR-Tools 9.12 の場所> build ／ run.sh <OR-Tools> <データ名> <種> [v|g] [1 通りの秒=6]（盤面は boards.csv、NOPIN=1 で回数の固定を守らない）
set -e
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../../../.." && pwd); O=$1; W=${WORK:-/tmp/c3mn-price}
if [ "$2" = build ]; then
  mkdir -p "$W"
  g++ -O2 -DNDEBUG -std=c++20 -DMAGI_HOST_TEST -DMAGI_WITH_CPSAT -DOR_PROTO_DLL= -DUSE_GLOP -DUSE_BOP -w -I "$ROOT/tools/native" -I "$ROOT/app/src/main/cpp" -I "$O/include" "$HERE/probe.cpp" -pthread \
    -L"$O/lib" -lortools -lprotobuf $(ls "$O"/lib/libabsl_*.so | sed 's#.*/lib\(.*\)\.so#-l\1#') -Wl,-rpath,"$O/lib" -o "$W/probe"; exit
fi
"$W/probe" "$ROOT/tools/loop/results/ortools-use-2026-12-28/start/$2.s21.flat" "$(grep "^BOARD,$2,$3," "$HERE/boards.csv" | head -1 | cut -d, -f5)" "$2.$3" "${4:-v}" "${5:-6}" 4
