#!/bin/bash
# 最後の解き直し（polishBoard）の設定を、同じ元の表・同じ秒数で比べる。
# polish.sh build <OR-Tools 9.12> <OR-Tools 9.15>  → polish.sh run <データ名> <元の表 21〜23> <種> [秒=60]
# 形＝名前:組の人数:1 部分の上限秒:窓の割合%:改善なしで打ち切るミリ秒（0＝しない）:前処理を軽くする（1＝する）:実行ファイル
set -e
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../../../.." && pwd); W=${WORK:-/tmp/polish}
if [ "$1" = build ]; then
  mkdir -p "$W/inc"; cp "$ROOT/app/src/main/cpp/magi_cpsat.h" "$ROOT"/tools/native/{cpsat_cohort_greedy.cpp,host_parity_bench.cpp,priority_weights.h} "$W/inc/"
  patch -s "$W/inc/magi_cpsat.h" "$HERE/polish_exp.patch"
  for v in 12 15; do
    O=$([ $v = 12 ] && echo "$2" || echo "$3")
    g++ -O2 -DNDEBUG -std=c++20 -DMAGI_HOST_TEST -DMAGI_WITH_CPSAT -DOR_PROTO_DLL= -DUSE_GLOP -DUSE_BOP -w -I "$W/inc" -I "$ROOT/app/src/main/cpp" -I "$O/include" "$W/inc/cpsat_cohort_greedy.cpp" -pthread \
      -L"$O/lib" -lortools -lprotobuf $(ls "$O"/lib/libabsl_*.so | sed 's#.*/lib\(.*\)\.so#-l\1#') -Wl,-rpath,"$O/lib" -o "$W/g$v" &
  done; wait; [ -x "$W/g12" ] && [ -x "$W/g15" ]; exit
fi
F=$2; B=$3; S=$4; T=${5:-60}
for a in $(printf '%s\n' base:3:3:50:0:0:12 v15:3:3:50:0:0:15 w75:3:3:75:0:0:12 w100:3:3:100:0:0:12 stall700:3:3:50:700:0:12 sub6:3:6:50:0:0:12 light:3:3:50:0:1:12 k4:4:3:50:0:0:12 | shuf --random-source=<(yes "$F$B$S")); do
  IFS=: read -r n k su pc st li g <<< "$a"
  echo "ARM $F $B $S $n"; [ "$li" = 1 ] && export LIGHT=1 || unset LIGHT
  STALLMS=$st "$W/g$g" "$HERE/start/$F.s$B.flat" "$k" "$T" "$su" 4 - "$pc" "$S"
done
