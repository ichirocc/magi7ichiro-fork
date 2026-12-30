import glob,re,random,os
r=[]
for f in sorted(glob.glob('ab/*.chainP.txt')):
    g=f.replace('chainP','chainM');G=lambda x:open(x).read()
    try:
        P,M=[re.search(r'END hard=(\d+) w=(\d+)(.*)',G(x)) for x in(f,g)];b=re.search(r'BASE hard=(\d+) w=(\d+)',G(f))
    except Exception: continue
    if not P or not M: print('missing',f);continue
    q=lambda m:sum(int(v) for v in re.findall(r'c41s?:(\d+)',m[3]))
    pw,mw=int(P[2]),int(M[2]);h=(int(P[1]),int(M[1]))
    r.append((mw-pw)/pw*100); steps=[l.strip() for l in G(g).splitlines() if '->' in l]
    print(os.path.basename(f)[:-15],'base',b[2],'P',pw,'M',mw,'diff',mw-pw,'%.2f%%'%r[-1],'hard',h,'c41',q(P),q(M),steps)
n=len(r);obs=abs(sum(r));c=0;N=200000 if n>17 else None
random.seed(1);N=200000
for _ in range(N): c+=abs(sum(x if random.random()<.5 else -x for x in r))>=obs-1e-9
print('n',n,'mean%%',sum(r)/n,'win',sum(x<0 for x in r),'lose',sum(x>0 for x in r),'p',c/N)
