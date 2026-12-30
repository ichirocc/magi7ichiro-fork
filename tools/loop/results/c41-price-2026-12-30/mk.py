import json,shutil
R='/home/claude/magi7ichiro-fork/app/src/test/resources/'
def row(g,s,l,u): return {'groupKigou':g,'shiftKigou':s,'l':l,'u':u}
V={
 'golden_state':[row('V','休','','1'),row('V','A4','1',''),row('V','Cｵ','','1')],
 'sample_state_v6':[row('V','休','','1'),row('V','A4','1',''),row('V','Cｵ','','1')],
 'sept2026_state':[row('G0','休','','1'),row('G1','休','','1'),row('G0','Cｵ','1','')],
 'blocked_covu_state':[row('べ','休','','1'),row('V','休','','1'),row('べ','A4','1','')],
 'oct2026_grid_state':[row('柳','休','','2'),row('桐','休','','2'),row('桐','Dﾃ','1','')],
}
S={'oct2026_grid_state':[row('L','A4','1',''),row('F','B4','','1')]}
for f,r in V.items():
    d=json.load(open(R+f+'.json')); assert not d.get('cons41') and not d.get('cons41s')
    d['cons41']=r; d['cons41s']=S.get(f,[])
    json.dump(d,open(f'data/{f}.json','w'),ensure_ascii=False)
shutil.copy(R+'full_coverage_state.json','data/')
