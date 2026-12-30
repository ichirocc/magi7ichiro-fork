import json,sys,subprocess
fx,log,out=sys.argv[1:4]
b=[l.strip().split(',',4)[4] for l in open(log) if l.startswith('BOARD')][0]
d=json.load(open(f'/tmp/c41/data/{fx}.json')); d['schedule']=[list(map(int,r.split('.'))) for r in b.split('/')]
json.dump(d,open(out+'.json','w'),ensure_ascii=False)
subprocess.run(['python3','/home/claude/magi7ichiro-fork/tools/native/state_to_flat.py',out+'.json',out],check=True)
