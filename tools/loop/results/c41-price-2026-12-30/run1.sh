# run1.sh fx seed sec
O=$(ls -d /tmp/ort/or-tools*); L=~/.cache/magi-host-libs
export LANG=C.utf8 LC_ALL=C.utf8
java -Xmx3g -Dfile.encoding=UTF-8 -Djava.library.path=/tmp/spread/lib -cp "$L/kotlin-stdlib-2.3.21.jar:$L/kotlinx-coroutines-core-jvm-1.8.1.jar:$L/json-20240303.jar:/tmp/spread/main" probe.spread.SpreadBenchKt /tmp/c41/data $1 $2 $3 main 2>&1 | grep -E "^(RUN|LINE|FAM|BOARD)|xception" > /tmp/c41/out_$1_$2_$3.log
