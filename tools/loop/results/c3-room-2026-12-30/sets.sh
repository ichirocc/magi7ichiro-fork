cd /tmp/w/tool; f=$1; n=$2; s=$3; for q in 0 1 2 3; do ./c3probe ../b/$f.flat rows $s $n 1 $q 4 > sets_$f.$n.$q.txt 2>/dev/null & done; wait
