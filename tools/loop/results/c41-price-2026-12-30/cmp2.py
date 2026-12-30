import re,glob,random
G={}
for f in glob.glob('res/*.log'):
    fx,s,m=re.match(r'res/(.*)_(\d+)_(\w+)\.log',f).groups(); t=open(f).read()
    r=re.search(r'^RUN,.*$',t,re.M)[0].split(','); e=re.search(r'^FAM,.*,end,(.*)$',t,re.M)[1]
    G[fx,s,m]=(int(r[5]),int(r[6]),sum(int(v) for v in re.findall(r'c41s?:(\d+)',e)))
keys=sorted({k[:2] for k in G if all((k[0],k[1],m) in G for m in('D','draft','draft0'))})
for k in keys: print(k[0],k[1],*[f'{m}:{G[k+(m,)]}' for m in('D','draft','draft0')])
random.seed(1)
def p(r):
    o=abs(sum(r));N=100000;return sum(abs(sum(x if random.random()<.5 else -x for x in r))>=o-1e-9 for _ in range(N))/N
for a,b in(('draft','D'),('draft0','D'),('draft','draft0')):
    d=[(G[k+(a,)][1]-G[k+(b,)][1])/G[k+(b,)][1]*100 for k in keys]; c=[G[k+(a,)][2]-G[k+(b,)][2] for k in keys]
    print(a,'vs',b,'n',len(d),'score mean%% %.2f win %d lose %d p %.3f'%(sum(d)/len(d),sum(x<0 for x in d),sum(x>0 for x in d),p(d)),'| c41 mean %.2f less %d more %d p %.3f'%(sum(c)/len(c),sum(x<0 for x in c),sum(x>0 for x in c),p(c)),'hard diff',sum(G[k+(a,)][0]-G[k+(b,)][0] for k in keys))
