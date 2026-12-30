cd /tmp/w/tool; export PIN=1; for f in $1; do for m in now vns; do echo "$f $m $(timeout 90 ./c3probe ../b/$f.flat $m 60 7 4 2>/dev/null | grep "^$m" | cut -c1-260)"; done; done > cmp_$2.txt
