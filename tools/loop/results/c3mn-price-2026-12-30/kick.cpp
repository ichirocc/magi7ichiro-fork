// kick <flat> <board> <name> <arm base|kick|mix> <secs> <seed>
#include <bits/stdc++.h>
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "ortools/sat/cp_model.h"
#include "ortools/sat/cp_model_solver.h"
#include "ortools/sat/sat_parameters.pb.h"
#include "ortools/util/time_limit.h"
#define private public
#include "magi_cpsat.h"
#undef private
#include "priority_weights.h"
using namespace magi_cpsat;using improve_detail::Score;using improve_detail::better;
struct V{int i,j,r;};
int main(int c,char**a){
  MagiProblem p;std::vector<int> b;if(!loadFlat(a[1],p,b))return 2;setPriority(p);setDayCap(p);HardW hw;
  {std::string s=a[2];for(char&x:s)if(x=='/'||x=='.')x=' ';std::istringstream is(s);std::vector<int> n;int x;while(is>>x)n.push_back(x);if(n.size()!=b.size())return 3;b=n;}
  std::string arm=a[4];double secs=atof(a[5]);long long seed=atoll(a[6]);
  const std::vector<int> start=b;auto T0=std::chrono::steady_clock::now();auto el=[&]{return std::chrono::duration<double>(std::chrono::steady_clock::now()-T0).count();};
  auto sc=[&](const std::vector<int>&x){return improve_detail::scoreOf(p,hw,x);};
  auto cm=[&](const std::vector<int>&x){long long o[2],bd[kBreakdownCount];fullEvalParts(p,x.data(),o,bd);return bd[5];};
  auto viol=[&](const std::vector<int>&b){std::vector<V> o;for(int r=0;r<(int)p.cons3mn.size();r++){auto&q=p.cons3mn[r].seq;for(int i=0;i<p.S;i++)for(int j=0;j+(int)q.size()<=p.T;j++){bool m=true,l1=true;for(size_t l=0;l<q.size();l++){if(b[i*p.T+j+l]!=q[l])m=false;if(!wishLockedN(p,i,j+l))l1=false;}if(m&&!l1)o.push_back({i,j,r});}}return o;};
  std::mt19937_64 rng(seed*1000003ULL+77);
  // 部分を解く。from＝ヒント、ban＝禁止する窓、cut＝目的の上限（0＝なし）。
  auto run=[&](const std::vector<int>&from,std::vector<int> force,const V*v,double sec,long long hard,std::vector<int>&out){
    Options o;o.workers=4;o.force=force;o.randomSeed=(long long)(rng()&0x7fffffff);improve_detail::pinWindow(p,start,o.countMin,o.countMax);
    Model m(p,hw);m.build(from,o);m.cp().AddLessOrEqual(m.hardCount(),hard);
    if(v){sat::LinearExpr e;auto&q=p.cons3mn[v->r].seq;for(size_t l=0;l<q.size();l++)e+=m.X(v->i,v->j+l,q[l]);m.cp().AddLessOrEqual(e,(int)q.size()-1);}
    m.cp().Minimize(m.objective());auto proto=m.cp().Build();double t=std::min(sec,secs-el());if(t<=0.05)return false;
    completeHint(proto,o,std::min(1.0,t));sat::Model env;env.Add(sat::NewSatParameters(params(o,t)));auto r=sat::SolveCpModel(proto,&env);
    if(r.status()!=sat::OPTIMAL&&r.status()!=sat::FEASIBLE)return false;out=m.boardFrom(r);return true;};
  Score s0=sc(b);int kicks=0,wins=0;
  std::vector<int> best=b;Score bs=s0;
  auto polish=[&](double sec){ImproveOptions o;o.maxSeconds=std::min(sec,secs-el());if(o.maxSeconds<=0.1)return;o.subSeconds=3;o.threads=4;o.wideCohort=true;o.randomSeed=seed*100+kicks;auto r=polishBoard(p,best,o,getenv("KK")?atoi(getenv("KK")):3,getenv("KK")?20:50,hw);if(!r.board.empty()){Score s{r.hard,r.weighted};if(better(s,bs)&&improve_detail::pinsKept(p,start,r.board)){best=r.board;bs=s;}}};
  if(arm=="base")polish(secs);
  else{ if(arm=="mix")polish(secs/2);
    std::map<std::pair<int,int>,int> tried;
    while(el()<secs-0.2){auto vs=viol(best);if(vs.empty()){polish(secs);break;}
      std::shuffle(vs.begin(),vs.end(),rng);std::stable_sort(vs.begin(),vs.end(),[&](const V&x,const V&y){return tried[{x.i,x.j}]<tried[{y.i,y.j}];});
      V v=vs[0];int n=tried[{v.i,v.j}]++;kicks++;int D=p.cons3mn[v.r].seq.size();
      // ① 消す: 偶数回目は全員×前後 3 日、奇数回目は本人＋無作為 2 人×全日
      std::vector<int> f(best);
      if(n%2==0){for(int i=0;i<p.S;i++)for(int j=std::max(0,v.j-3);j<std::min(p.T,v.j+D+3);j++)f[i*p.T+j]=-1;}
      else{std::vector<int> o;for(int i=0;i<p.S;i++)if(i!=v.i)o.push_back(i);std::shuffle(o.begin(),o.end(),rng);for(int i:{v.i,o[0],o[1]})for(int j=0;j<p.T;j++)f[i*p.T+j]=-1;}
      std::vector<int> cur;if(!run(best,f,&v,3,bs.hard,cur))continue;Score cs=sc(cur);
      // ② 周りを解き直す: 変わった職員を優先した 3 人×全日を 6 組（並びは禁止のまま）
      std::set<int> ch;for(int i=0;i<p.S;i++)for(int j=0;j<p.T;j++)if(cur[i*p.T+j]!=best[i*p.T+j])ch.insert(i);
      for(int t=0;t<6&&el()<secs-0.2;t++){std::vector<int> o;for(int i=0;i<p.S;i++)o.push_back(i);std::shuffle(o.begin(),o.end(),rng);std::vector<int> g;if(!ch.empty()){auto it=ch.begin();std::advance(it,rng()%ch.size());g.push_back(*it);}for(int i:o)if((int)g.size()<3&&std::find(g.begin(),g.end(),i)==g.end())g.push_back(i);
        std::vector<int> f2(cur);for(int i:g)for(int j=0;j<p.T;j++)f2[i*p.T+j]=-1;std::vector<int> nx;if(!run(cur,f2,&v,2,bs.hard,nx))continue;Score ns=sc(nx);if(better(ns,cs)){for(int i:g)ch.insert(i);cur=nx;cs=ns;}
        if(better(cs,bs))break;}
      if(better(cs,bs)&&improve_detail::pinsKept(p,start,cur)){best=cur;bs=cs;wins++;}
    }}
  printf("R,%s,%s,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%d,%d,%.1f\n",a[3],arm.c_str(),seed,s0.hard,bs.hard,s0.w,bs.w,cm(start),cm(best),kicks,wins,el());
}
