cd /tmp/c41/draft; L=~/.cache/magi-host-libs; export LANG=C.utf8 LC_ALL=C.utf8; mkdir -p res
for s in 11 12 13; do for f in sample_state_v6 golden_state sept2026_state blocked_covu_state oct2026_grid_state; do for m in D draft draft0; do
o=res/${f}_${s}_$m.log; [ -s $o ] && continue; t=60; [ $m = D ] && t=75
java -Xmx3g -Dfile.encoding=UTF-8 -Djava.library.path=/tmp/spread/lib -cp "$L/kotlin-stdlib-2.3.21.jar:$L/kotlinx-coroutines-core-jvm-1.8.1.jar:$L/json-20240303.jar:/tmp/spread/main" probe.spread.SpreadBenchKt dat_$m $f $s $t main 2>&1 | grep -E "^(RUN|LINE|FAM|BOARD)|xception" > $o.p; mv $o.p $o
done; done; done; touch done2
