import json,os
for m in('D','draft','draft0'):
    os.makedirs('dat_'+m,exist_ok=True)
    for f in 'golden_state sept2026_state blocked_covu_state oct2026_grid_state sample_state_v6'.split():
        d=json.load(open(f'../data/{f}.json')); L=f'{f}.log' if m=='D' else f'{m}_{f}.log'
        b=[l.strip().split(',',4)[4] for l in open(L) if l.startswith('BOARD')][0]
        d['schedule']=[list(map(int,r.split('.'))) for r in b.split('/')]; json.dump(d,open(f'dat_{m}/{f}.json','w'),ensure_ascii=False)
