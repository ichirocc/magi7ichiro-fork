#!/bin/bash
# ホスト JVM で v6/model（＋Android 非依存の ui/work）と全 JUnit テストを実コンパイル・実行する。
#   tools/host/hosttest.sh            # このリポジトリ
#   tools/host/hosttest.sh <ROOT>     # 別ツリー（バグ注入検証はこちらに渡す。既定は本体を見る）
# 依存 jar は初回に Maven Central から ~/.cache/magi-host-libs へ落とす（Java 21 が必要。Android SDK は不要）。
# stubs/KigouFormat.kt は android.icu の Transliterator を置き換える JVM 版（表示用の全角→半角）。
set -u
# POSIX ロケールだと kotlinc が日本語の文字列リテラルを化かしたまま class へ焼き込む（実行時に
#   「休みシフトが設定されていません」が ??? になり hf66 のガードで全ケースが落ちた。2026-09-22）。
export LANG=C.utf8 LC_ALL=C.utf8
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=${1:-$(cd "$HERE/../.." && pwd)}
# エンジンだけの変更では android-sdk.yml を回さない運用のため、release-build.yml の gate が初めて
#   lint を見る＝タグビルドまで気づけなかった（P6 誤検知・P10 baseline 陳腐化、2026-09-22）。
#   別ツリーのバグ注入検証など lint を見たくないときは MAGI_SKIP_LINT=1。
if [ "${MAGI_SKIP_LINT:-0}" != "1" ]; then
  python3 "$ROOT/tools/design_lint.py" > /tmp/magi-design-lint.log 2>&1 || { tail -n 20 /tmp/magi-design-lint.log; echo "DESIGN LINT FAILED"; exit 1; }
fi
KV=2.3.21; CV=1.8.1
L=${MAGI_HOST_LIBS:-$HOME/.cache/magi-host-libs}; mkdir -p "$L"
M=https://repo1.maven.org/maven2
# [3.568.0] 途中で切れた取得物を残さない: tmp へ落として .sha1 と照合してから置く。
#   .sha1 を引けないとき（網なし）は既存キャッシュを信じる＝オフラインでも回る。
get(){
  f=$(basename "$1"); c="$L/$f"
  want=$(curl -sSfL --max-time 20 "$M/$1.sha1" 2>/dev/null | tr -d '[:space:]' | cut -c1-40)
  if [ -s "$c" ]; then
    [ -z "$want" ] && return 0
    [ "$(sha1sum "$c" | cut -d' ' -f1)" = "$want" ] && return 0
    echo "cache broken, refetching: $f"
  fi
  curl -sSfL -o "$c.tmp" "$M/$1" || { echo "download failed: $1"; rm -f "$c.tmp"; exit 1; }
  if [ -n "$want" ] && [ "$(sha1sum "$c.tmp" | cut -d' ' -f1)" != "$want" ]; then
    echo "sha1 mismatch (取得物が期待と違う): $f"; rm -f "$c.tmp"; exit 1
  fi
  mv "$c.tmp" "$c"
}
get org/jetbrains/kotlin/kotlin-compiler-embeddable/$KV/kotlin-compiler-embeddable-$KV.jar
get org/jetbrains/kotlin/kotlin-stdlib/$KV/kotlin-stdlib-$KV.jar
get org/jetbrains/kotlin/kotlin-script-runtime/$KV/kotlin-script-runtime-$KV.jar
get org/jetbrains/kotlin/kotlin-reflect/$KV/kotlin-reflect-$KV.jar
get org/jetbrains/kotlin/kotlin-daemon-embeddable/$KV/kotlin-daemon-embeddable-$KV.jar
get org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar
get org/jetbrains/annotations/13.0/annotations-13.0.jar
get org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/$CV/kotlinx-coroutines-core-jvm-$CV.jar
get junit/junit/4.13.2/junit-4.13.2.jar
get org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar
get org/json/json/20240303/json-20240303.jar
OUT=${MAGI_HOST_OUT:-/tmp/magi-hostbuild}; rm -rf "$OUT"; mkdir -p "$OUT/main" "$OUT/test"
KC="$L/kotlin-compiler-embeddable-$KV.jar:$L/kotlin-stdlib-$KV.jar:$L/kotlin-script-runtime-$KV.jar:$L/kotlin-reflect-$KV.jar:$L/kotlin-daemon-embeddable-$KV.jar:$L/trove4j-1.0.20200330.jar:$L/annotations-13.0.jar:$L/kotlinx-coroutines-core-jvm-$CV.jar"
CP="$L/kotlin-stdlib-$KV.jar:$L/kotlinx-coroutines-core-jvm-$CV.jar:$L/json-20240303.jar:$L/junit-4.13.2.jar:$L/hamcrest-core-1.3.jar"
A=$ROOT/app/src/main/java/com/magi/app
MAIN_SRC=$(find "$A/v6" "$A/model" -name '*.kt'; ls "$A"/ui/{MagiUiState,AnalysisTriage,BreakdownLabels,ConstraintHelp,VioBuckets,MagiPhase,MagiEvent,MagiMediator,MagiViewState,MagiConstraintsView,MagiWs1View,MagiConditionsView,CellSheetLogic,C1Display,KeptResultText,RestCapText,NeedTrialText,AutoTrialsText,FreeDayFloorText,WishConsultText,AllHandsText,RangeFixText,SettingFixLogic,ScheduleLayoutMetrics,StopExplanation,FailureWords,ChecklistLogic,FixOutcomeText,MonthMovePlan,EditLanding,ChainFixPreview,ConsultList,CornerMetrics,PreDistributionCheck,FixTiers,FixExplain,DisplaySnapshot,OpLogText,A11y,RelaxApproval,RelaxRollback,CsvSavedMark,AgentText,DayDetail,CsvImportPreview,HapticRules,AiInput,AiSentence,AiMonths,AiOrders,AiSequence,AiMeaning,AiAnswer,AiImage,PhotoGrid,PhotoCells,PhotoRead,PhotoMerge,MonthFlow,AppUpdateLogic}.kt "$A"/work/{RunFiles,RunMarker,SaveGate,OptimizationRepository,BgHandoff}.kt "$HERE"/stubs/*.kt)
kotlinc(){ java -Xmx3g -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -jvm-target 17 "$@" 2>&1 | grep -v JAVA_TOOL_OPTIONS; return ${PIPESTATUS[0]}; }
echo "== compile main ($(echo "$MAIN_SRC" | wc -l) files) from $ROOT"
kotlinc -cp "$CP" -d "$OUT/main" $MAIN_SRC | grep -E "^e: |error:|exception" | head -40; [ ${PIPESTATUS[0]} -eq 0 ] || { echo "MAIN COMPILE FAILED"; exit 1; }
TEST_SRC=$(find "$ROOT/app/src/test/java" -name '*.kt')
echo "== compile tests ($(echo "$TEST_SRC" | wc -l) files)"
kotlinc -cp "$CP:$OUT/main" -Xfriend-paths="$OUT/main" -d "$OUT/test" $TEST_SRC | grep -E "^e: |error:|exception" | head -40; [ ${PIPESTATUS[0]} -eq 0 ] || { echo "TEST COMPILE FAILED"; exit 1; }
CLASSES=$(cd "$OUT/test" && find . -name '*Test.class' ! -name '*$*' | sed 's#^\./##; s#\.class$##; s#/#.#g' | sort)
# クラスを JVM の本数（既定はコア数、MAGI_HOST_SHARDS で変える）へ振り分けて並列に流す。重いものから順に、いちばん空いた本へ
#   （所要は test_times.tsv の実測。無いクラスは 1 秒と見る）。1 本だけなら従来どおり 1 つの JVM で順に流す。
SHARDS=${MAGI_HOST_SHARDS:-$(nproc 2>/dev/null || echo 1)}
echo "== run $(echo "$CLASSES" | wc -l) test classes in $SHARDS JVM(s)"
MAGI_CLASSES="$CLASSES" python3 - "$HERE/test_times.tsv" "$SHARDS" "$OUT" <<'PY'
import os, sys
times = {}
try:
    for line in open(sys.argv[1], encoding='utf-8'):
        ms, cls = line.rstrip('\n').split('\t'); times[cls] = int(ms)
except FileNotFoundError:
    pass
n = max(1, int(sys.argv[2])); out = sys.argv[3]
classes = sorted(os.environ['MAGI_CLASSES'].split(), key=lambda c: -times.get(c, 1000))
bins = [[0, []] for _ in range(n)]
for c in classes:
    b = min(bins, key=lambda x: x[0]); b[0] += times.get(c, 1000); b[1].append(c)
for i, (_, cs) in enumerate(bins):
    open(f"{out}/shard{i}.txt", 'w').write('\n'.join(cs))
PY
cd "$ROOT/app" || exit 1
pids=()
for ((i = 0; i < SHARDS; i++)); do
  [ -s "$OUT/shard$i.txt" ] || continue
  java -Xmx3g -cp "$CP:$OUT/main:$OUT/test:$ROOT/app/src/test/resources" org.junit.runner.JUnitCore $(cat "$OUT/shard$i.txt") > "$OUT/shard$i.log" 2>&1 &
  pids+=("$i:$!")
done
rc=0
for e in "${pids[@]}"; do
  i=${e%%:*}; wait "${e#*:}" || rc=1
  echo "-- shard $i: $(grep -E "^OK \(|^Tests run:" "$OUT/shard$i.log" | tail -1)"
  if grep -q "^Tests run:.*Failures: [1-9]" "$OUT/shard$i.log"; then grep -vE "^\s*at |^$|JAVA_TOOL" "$OUT/shard$i.log" | grep -A3 -E "^[0-9]+\) " | head -40; fi
done
[ "$rc" -eq 0 ] || echo "JUNIT FAILED"; exit "$rc"
