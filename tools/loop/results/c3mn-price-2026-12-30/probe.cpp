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
// probe <flat> <board|-> <name> <mode v|g> <secs> [threads]
using namespace magi_cpsat;
struct V{int i,j,r;};
static std::vector<V> viol(const MagiProblem&p,const std::vector<int>&b){std::vector<V> o;for(int r=0;r<(int)p.cons3mn.size();r++){auto&q=p.cons3mn[r].seq;for(int i=0;i<p.S;i++)for(int j=0;j+(int)q.size()<=p.T;j++){bool m=true;for(size_t l=0;l<q.size();l++)if(b[i*p.T+j+l]!=q[l])m=false;if(m)o.push_back({i,j,r});}}return o;}
int main(int c,char**a){
  MagiProblem p;std::vector<int> b;if(!loadFlat(a[1],p,b))return 2;setPriority(p);setDayCap(p);HardW hw;
  if(a[2][0]!='-'){std::string s=a[2];for(char&x:s)if(x=='/'||x=='.')x=' ';std::istringstream is(s);std::vector<int> n;int x;while(is>>x)n.push_back(x);if(n.size()!=b.size()){printf("size %zu\n",n.size());return 3;}b=n;}
  double secs=atof(a[5]);int th=c>6?atoi(a[6]):1;const char*nm=a[3];
  auto sc=[&](const std::vector<int>&x,long long*bd){long long o[2];fullEvalParts(p,x.data(),o,bd);auto s=improve_detail::scoreOf(p,hw,x);return s;};
  long long bd0[kBreakdownCount];auto s0=sc(b,bd0);auto vs=viol(p,b);
  setvbuf(stdout,0,_IOLBF,0);printf("BOARD %s hard=%lld w=%lld c3mn=%lld listed=%zu\n",nm,s0.hard,s0.w,bd0[5],vs.size());
  auto diff=[&](const std::vector<int>&x){long long bd[kBreakdownCount];sc(x,bd);std::string s;for(int f=0;f<kBreakdownCount;f++)if(bd[f]!=bd0[f]){char t[80];snprintf(t,80," %s%+lld",kBreakdownNames[f],bd[f]-bd0[f]);s+=t;}int m=0;for(size_t z=0;z<x.size();z++)m+=x[z]!=b[z];return s+" cells="+std::to_string(m);};
  // ban>=0: 違反 v を消す。cut: 重みの上限（未満を探す）
  auto run=[&](std::vector<int> force,const V*v,int maxC3mn,double sec,int w,long long cut,std::vector<int>&out,double&lb){
    Options o;o.workers=w;o.force=force;o.maxSeconds=sec;if(!getenv("NOPIN"))improve_detail::pinWindow(p,b,o.countMin,o.countMax);
    Model m(p,hw);m.build(b,o);m.cp().AddLessOrEqual(m.hardCount(),s0.hard);
    if(cut>0)m.cp().AddLessOrEqual(m.objective(),cut);
    if(v){sat::LinearExpr e;auto&q=p.cons3mn[v->r].seq;for(size_t l=0;l<q.size();l++)e+=m.X(v->i,v->j+l,q[l]);m.cp().AddLessOrEqual(e,(int)q.size()-1);}
    if(maxC3mn>=0){sat::LinearExpr tot;m.addC3Fam(p.cons3mn,true,0,false);
      for(auto&q0:p.cons3mn){auto&q=q0.seq;for(int i=0;i<p.S;i++)for(int j=0;j+(int)q.size()<=p.T;j++){bool ok=true;sat::LinearExpr e;for(size_t l=0;l<q.size();l++){if(!m.mayBe(i,j+l,q[l]))ok=false;e+=m.X(i,j+l,q[l]);}if(!ok)continue;auto f=m.cp().NewBoolVar();m.cp().AddGreaterOrEqual(f,e-((int)q.size()-1));tot+=f;}}
      m.cp().AddLessOrEqual(tot,maxC3mn);}
    m.cp().Minimize(m.objective());auto proto=m.cp().Build();sat::Model env;env.Add(sat::NewSatParameters(params(o,sec)));
    auto r=sat::SolveCpModel(proto,&env);lb=r.best_objective_bound();
    if(r.status()==sat::OPTIMAL||r.status()==sat::FEASIBLE)out=m.boardFrom(r);else out.clear();
    return r.status();};
  if(a[4][0]=='g'){ // 全体: そのまま / c3mn を k-1, 0 以下に
    for(int k:{(int)vs.size()-1,1}){if(k<-1)continue;std::vector<int> o;double lb;auto st=run(std::vector<int>(b.size(),-1),nullptr,k,secs,th,0,o,lb);
      if(o.empty())printf("G %s cap=%d status=%d none\n",nm,k,(int)st);else{long long bd[kBreakdownCount];auto s=sc(o,bd);printf("G %s cap=%d status=%d w%+lld lb=%.0f |%s\n",nm,k,(int)st,s.w-s0.w,lb,diff(o).c_str());}fflush(stdout);}
    return 0;}
  std::atomic<int> nx{0};std::mutex mu;
  auto work=[&]{for(int z;(z=nx++)<(getenv("MAXV")?std::min(atoi(getenv("MAXV")),(int)vs.size()):(int)vs.size());){V v=vs[z];auto&q=p.cons3mn[v.r].seq;int D=q.size();std::string head;{char t[200];std::string sq;for(int k:q)sq+=std::to_string(k)+",";int lk=0;for(int l=0;l<D;l++)lk+=wishLockedN(p,v.i,v.j+l);snprintf(t,200,"V %s staff=%d day=%d seq=%s locked=%d/%d",nm,v.i,v.j+1,sq.c_str(),lk,D);head=t;}
    std::string res=head;long long capA=LLONG_MAX;
    // A: 全職員 × 前後 3 日
    {std::vector<int> f(b);int lo=std::max(0,v.j-3),hi=std::min(p.T-1,v.j+D-1+3);for(int i=0;i<p.S;i++)for(int j=lo;j<=hi;j++)f[i*p.T+j]=-1;std::vector<int> o;double lb;auto st=run(f,&v,-1,secs*4,1,0,o,lb);
     char t[200];if(o.empty()){snprintf(t,200,"\n  A status=%d none",(int)st);res+=t;}else{long long bd[kBreakdownCount];auto s=sc(o,bd);if(s.hard<=s0.hard)capA=s.w;snprintf(t,200,"\n  A status=%d w%+lld lb%+.0f |",(int)st,s.w-s0.w,lb-s0.w);res+=t+diff(o);}}
    // B: その人＋ほか 2 人 × 全日
    {long long best=capA;std::vector<int> bb;int opt=0,unk=0;for(int x=0;x<p.S;x++)for(int y=x+1;y<p.S;y++){if(x==v.i||y==v.i)continue;std::vector<int> f(b);for(int i:{v.i,x,y})for(int j=0;j<p.T;j++)f[i*p.T+j]=-1;std::vector<int> o;double lb;auto st=run(f,&v,-1,secs,1,best==LLONG_MAX?s0.w+4000:best-1,o,lb);
      if(st==sat::OPTIMAL||st==sat::INFEASIBLE)opt++;else unk++;if(!o.empty()){long long bd[kBreakdownCount];auto s=sc(o,bd);if(s.hard<=s0.hard&&s.w<best){best=s.w;bb=o;}}}
     char t[200];if(bb.empty()){snprintf(t,200,"\n  B none(better than A) proven=%d unk=%d",opt,unk);res+=t;}else{snprintf(t,200,"\n  B w%+lld proven=%d unk=%d |",best-s0.w,opt,unk);res+=t+diff(bb);}}
    std::lock_guard<std::mutex> g(mu);puts(res.c_str());fflush(stdout);}};
  std::vector<std::thread> T;for(int t=0;t<th;t++)T.emplace_back(work);for(auto&t:T)t.join();
}
