import sys,re
b=[]
def fl():
    if b: print("   best:",min(b)[1][:170],"| proven",sum('OPT' in x[1] for x in b),'/',len(b))
for l in open(sys.argv[1]):
    if l.startswith('PAIR'): fl(); b=[]
    if re.match(r'START|PAIR|  BOTH|  SWAP|ALL2|FLOOR',l):
        if l.startswith('ALL2'): fl(); b=[]
        print(l.rstrip())
    m=re.search(r'BREAK.*dW=(-?\d+)',l)
    if m: b.append((int(m[1]),l.strip()))
fl()
