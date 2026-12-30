cd /tmp/w/tool; export PIN=1; for x in $1; do set -- $(echo $x | tr : ' '); f=$1; s=$2
python3 - $f $s <<'P'
import sys,json,random,subprocess
f,s=sys.argv[1:]; d=json.load(open(f'/tmp/w/b/{f}.json')); r=random.Random(int(s))
W={tuple(map(int,k.split(','))) for k in d['wishes']}; b=d['schedule']; T=len(b[0])
# 15% の日で、同じ日に置ける人どうしを入れ替えて崩す（人数は保つ）
gs=d['groupShift']; g=[x['groupIdx'] for x in d['staff']]
for _ in range(int(.15*len(b)*T/2)):
    j=r.randrange(T); i,q=r.sample(range(len(b)),2)
    if (i,j) in W or (q,j) in W or not gs[g[i]][b[q][j]] or not gs[g[q]][b[i][j]]: continue
    b[i][j],b[q][j]=b[q][j],b[i][j]
json.dump(d,open(f'/tmp/w/b/pre0.json','w')); subprocess.run(['python3','/home/claude/magi7ichiro-fork/tools/native/state_to_flat.py','/tmp/w/b/pre0.json','/tmp/w/b/pre0.flat'],stdout=subprocess.DEVNULL)
P
OUT=/tmp/w/b/pre.sol ./c3probe ../b/pre0.flat draft 12 $s 4 0 >/dev/null 2>&1
python3 - <<'P'
import json,subprocess
d=json.load(open('/tmp/w/b/pre0.json')); v=list(map(int,open('/tmp/w/b/pre.sol').read().split())); T=len(d['schedule'][0]); d['schedule']=[v[i:i+T] for i in range(0,len(v),T)]
json.dump(d,open('/tmp/w/b/pre1.json','w')); subprocess.run(['python3','/home/claude/magi7ichiro-fork/tools/native/state_to_flat.py','/tmp/w/b/pre1.json','/tmp/w/b/pre1.flat'],stdout=subprocess.DEVNULL)
P
for m in now vns; do echo "$f:$s $(timeout 95 ./c3probe ../b/pre1.flat $m 60 $s 4 2>/dev/null | grep "^$m" | cut -c1-90)"; done; done
