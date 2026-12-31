// apt+c2 の合計を「今 − d 以下」と縛り、pinWindow を守って解く。 goal <flat> <board> <秒> <threads> <mode> ...
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
#include <sstream>
#include <mutex>
#include <thread>
#include <random>
#include <set>
namespace sat=operations_research::sat; namespace mc=magi_cpsat; using namespace mc::improve_detail;
static const char* FN[]={"c1","c2","c3","c3n","c3m","c3mn","c41","c42","c41s","c42s","covU","covO","pref","low","high","groupViol","apt","fair","weekly","c3w","extWish","gap","freeDay","allHands"};
MagiProblem p; mc::HardW hw;
std::vector<long long> bdOf(const std::vector<int>&x){ long long o[2]; std::vector<long long> bd(kBreakdownCount); fullEvalParts(p,x.data(),o,bd.data()); return bd; }
struct Res{int st;std::vector<int> b;Score s{0,0};long long lb=0;};
// capD<0: 縛らない
Res run(const std::vector<int>& cur,const std::vector<int>& ref,std::vector<int> force,long long dev,double secs,int workers,int seed,bool fixedRef){
  mc::Options o; o.workers=workers;o.randomSeed=seed;o.fairFixedRef=fixedRef;o.force=force; pinWindow(p,ref,o.countMin,o.countMax);
  mc::Model m(p,hw); m.build(cur,o); auto s=scoreOf(p,hw,cur); m.cp().AddLessOrEqual(m.hardCount(),s.hard);
  if(dev>=0){ sat::LinearExpr e; for(int i=0;i<p.S;i++)for(int k=0;k<p.K;k++){int t=p.apt[i*p.K+k]; if(t<0) continue; auto d=m.cp().NewIntVar({0,p.T}); m.cp().AddGreaterOrEqual(d,m.countOf(i,k)-t); m.cp().AddGreaterOrEqual(d,t-m.countOf(i,k)); e+=d;}
    for(auto&c:p.cons2) for(int i=0;i<p.S;i++) if(p.cd(i,c.si)){ auto f=m.cp().NewBoolVar(); m.cp().AddGreaterOrEqual(m.countOf(i,c.si)+c.c*sat::LinearExpr(f),c.c); e+=f; }
    m.cp().AddLessOrEqual(e,dev); }
  m.cp().Minimize(m.objective()); sat::Model env; env.Add(sat::NewSatParameters(mc::params(o,secs)));
  auto r=sat::SolveCpModel(m.cp().Build(),&env); Res z; z.st=r.status(); if(z.st==4||z.st==2){z.b=m.boardFrom(r); z.s=scoreOf(p,hw,z.b); z.lb=std::llround(r.best_objective_bound());} return z; }
int main(int argc,char**argv){
  std::vector<int> b; if(!loadFlat(argv[1],p,b)) return 2; std::string s(argv[2]); for(char&c:s) if(c=='/'||c=='.') c=' '; std::istringstream is(s); for(int&x:b) is>>x;
  double secs=atof(argv[3]); int th=atoi(argv[4]); std::string mode=argv[5]; setPriority(p); setDayCap(p); const int S=p.S,T=p.T;
  auto s0=scoreOf(p,hw,b); auto b0=bdOf(b); long long dev0=b0[16]+b0[1];
  auto diff=[&](const std::vector<int>&x){auto d=bdOf(x);std::string r;for(int f=0;f<kBreakdownCount;f++) if(d[f]!=b0[f]) r+=std::string(" ")+FN[f]+(d[f]>b0[f]?"+":"")+std::to_string(d[f]-b0[f]);return r;};
  if(mode=="sets"){ int n=atoi(argv[6]),cnt=atoi(argv[7]); std::vector<std::vector<int>> js; std::mt19937 g(11);
    std::vector<int> al(S); for(int i=0;i<S;i++)al[i]=i; std::set<std::vector<int>> seen; for(int t=0;t<5000&&(int)js.size()<cnt;t++){auto v=al;std::shuffle(v.begin(),v.end(),g);v.resize(n);std::sort(v.begin(),v.end());if(seen.insert(v).second)js.push_back(v);}
    std::mutex mu; std::atomic<size_t> nx{0}; int opt=0,inf=0,unk=0,neg=0; long long best=1LL<<40; std::string bd; auto w=[&]{for(size_t q;(q=nx++)<js.size();){auto f=b;for(int i:js[q])for(int j=0;j<T;j++)f[i*T+j]=-1; auto r=run(b,b,f,dev0-1,secs,1,q+1,false); std::lock_guard<std::mutex> l(mu); if(r.st==4)opt++; if(r.st==3){inf++;continue;} if(r.b.empty()){unk++;continue;} if(r.s.w<s0.w&&r.s.hard<=s0.hard)neg++; if(r.s.w-s0.w<best){best=r.s.w-s0.w;bd=diff(r.b);} }};
    std::vector<std::thread> v; for(int t=0;t<th;t++)v.emplace_back(w); for(auto&t:v)t.join(); printf("sets n=%d dev0=%lld jobs=%zu opt=%d inf=%d unk=%d neg=%d best=%lld |%s\n",n,dev0,js.size(),opt,inf,unk,neg,best,bd.c_str()); }
  if(mode=="all"){ // 表全体を自由、目標 d ごとの代償。続けて polishBoard で磨く
    for(int a=6;a<argc;a++){ int d=atoi(argv[a]); std::vector<int> f; auto r=run(b,b,f,dev0-d,secs,th,1,true); if(r.b.empty()){printf("all dev<=%lld status=%d\n",dev0-d,r.st);continue;} printf("all dev %lld<=%lld dw=%lld hard=%lld |%s\n",dev0,dev0-d,r.s.w-s0.w,r.s.hard,diff(r.b).c_str()); fflush(stdout);} }
  if(mode=="arm"){ // 同じ時間: base=polishBoard だけ / goal=目安を d 減らす全体の解き + polishBoard。最後は良い方（base の代わりに元の表も残る）
    int seed=atoi(argv[6]); mc::ImproveOptions io; io.maxSeconds=secs; io.threads=th; io.randomSeed=seed; io.wideCohort=true; auto A=mc::polishBoard(p,b,io,3,30,hw);
    double t0=secs/3; std::vector<int> f; auto r=run(b,b,f,dev0-atoi(argv[7]),t0,th,seed,true); auto st=b; if(!r.b.empty()&&r.s.hard<=s0.hard) st=r.b; io.maxSeconds=secs-t0; auto B=mc::polishBoard(p,st,io,3,30,hw); auto bb=B.board; if(!better({B.hard,B.weighted},s0)) bb=b; auto sb=scoreOf(p,hw,bb); auto da=bdOf(A.board),db=bdOf(bb);
    printf("arm seed=%d w0=%lld base=%lld(dev %lld) goal=%lld(dev %lld) start=%lld raw=%lld(dev %lld)\n",seed,s0.w,A.weighted,da[16]+da[1],sb.w,db[16]+db[1],r.s.w,B.weighted,bdOf(B.board)[16]+bdOf(B.board)[1]); }
  if(mode=="boost") for(int a=6;a<argc;a++){ int W=atoi(argv[a]); auto keep=p.w; p.w.apt=p.w.c2=W; mc::ImproveOptions io; io.maxSeconds=secs; io.threads=th; io.randomSeed=1; io.keepRangeOut=true;
    auto r=mc::improve(p,b,io,hw); p.w=keep; auto x=scoreOf(p,hw,r.board); auto d=bdOf(r.board); printf("boost W=%d dev %lld->%lld dw=%lld (w0=%lld) hard %lld->%lld pins=%d |%s\n",W,dev0,d[16]+d[1],x.w-s0.w,s0.w,s0.hard,x.hard,(int)pinsKept(p,b,r.board),diff(r.board).c_str()); fflush(stdout); }
  if(mode=="cmp"){ int seed=atoi(argv[6]); double share=atof(argv[7]); mc::ImproveOptions io; io.threads=th; io.randomSeed=seed; auto dv=[&](const std::vector<int>&x){auto d=bdOf(x);return d[16]+d[1];};
    io.maxSeconds=secs; auto A=mc::polishBoard(p,b,io,3,50,hw); printf("CMP w0=%lld dev0=%lld seed=%d A dw=%lld dev=%lld %.0fs",s0.w,dev0,seed,A.weighted-s0.w,dv(A.board),A.wallSeconds);
    for(int a=8;a<argc;a++){ int W=atoi(argv[a]); auto keep=p.w; p.w.apt=p.w.c2=W; mc::ImproveOptions i1; i1.maxSeconds=secs*share; i1.threads=th; i1.randomSeed=seed; i1.keepRangeOut=true; auto r=mc::improve(p,b,i1,hw); p.w=keep; auto m=scoreOf(p,hw,r.board);
      io.maxSeconds=secs*(1-share); auto B=mc::polishBoard(p,r.board,io,3,50,hw); auto bb=B.board; if(better(s0,scoreOf(p,hw,bb))||!pinsKept(p,b,bb)) bb=b; auto x=scoreOf(p,hw,bb); printf(" | W%d dw=%lld dev=%lld mid=%lld hard%lld",W,x.w-s0.w,dv(bb),m.w-s0.w,x.hard-s0.hard); }
    puts(""); }
}
