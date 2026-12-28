// 職員ごとの 1 か月の行を列にした集合分割（列生成）。cg <flat> <秒> [元の表.flat ...]
#include <string>
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#define private public
#include "magi_cpsat.h"
#undef private
#include "priority_weights.h"
#include "ortools/linear_solver/linear_solver.h"
#include <set>
#include <sstream>
#include <mutex>
using namespace operations_research;
static double now(){static auto t0=std::chrono::steady_clock::now();return std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();}
static MagiProblem oneRow(const MagiProblem&p,int i){
  MagiProblem q=p; const int T=p.T,K=p.K; q.S=1; auto sl=[&](auto&v,size_t n){ if(!v.empty()) v.assign(v.begin()+i*n,v.begin()+(i+1)*n); };
  auto a=p; sl(q.sgrp,1);sl(q.ssk,1);sl(q.canDo,K);sl(q.wish,T);sl(q.pin,T);sl(q.rangeLo,K);sl(q.rangeHi,K);sl(q.apt,K);sl(q.c3wBan,(size_t)T*K);sl(q.extBan,(size_t)T*K);sl(q.capBan,(size_t)T*K);
  q.need1.assign((size_t)K*T,-1);q.need2.assign((size_t)K*T,-1);q.cons41.clear();q.cons42.clear();q.cons41s.clear();q.cons42s.clear();q.consAllHands.clear();
  for(size_t g=0;g<q.members.size();g++){ bool in=false; for(int x:p.members[g]) in|=x==i; q.members[g].clear(); if(in) q.members[g].push_back(0);} 
  q.fairTab.clear(); q.buildPlacementTables(); return q;}
static long long total(const MagiProblem&p,const std::vector<int>&x,long long*hard=nullptr,long long*bdo=nullptr){ magi_cpsat::HardW hw; long long out[2],bd[kBreakdownCount]; fullEvalParts(p,x.data(),out,bd); if(hard)*hard=out[0]; if(bdo) std::copy(bd,bd+kBreakdownCount,bdo);
  return out[1]+bd[15]*hw.groupViol+bd[10]*hw.covU+bd[3]*hw.c3n+bd[19]*hw.c3w+bd[12]*hw.pref+bd[20]*hw.extWish;}
struct Col{std::vector<int> r;long long c;};
int main(int argc,char**argv){
  MagiProblem p; std::vector<int> b; if(!loadFlat(argv[1],p,b)) return 2; setPriority(p); setDayCap(p); const double lim=atof(argv[2]);
  const double priceSec=getenv("PS")?atof(getenv("PS")):1.0; const int th=getenv("TH")?atoi(getenv("TH")):4;
  const double PU=getenv("PU")?atof(getenv("PU")):10000; const int S=p.S,T=p.T,K=p.K; std::vector<MagiProblem> row; for(int i=0;i<S;i++) row.push_back(oneRow(p,i));
  std::vector<std::vector<Col>> col(S); std::vector<std::set<std::vector<int>>> seen(S); std::mutex mu;
  auto addCol=[&](int i,const std::vector<int>&r){ long long c=total(row[i],r); std::lock_guard<std::mutex> l(mu); if(!seen[i].insert(r).second) return false; col[i].push_back({r,c}); return true; };
  auto addBoard=[&](const std::vector<int>&x){ for(int i=0;i<S;i++) addCol(i,std::vector<int>(x.begin()+i*T,x.begin()+(i+1)*T)); };
  addBoard(b); std::vector<int> best=b; for(int a=3;a<argc;a++){ MagiProblem q; std::vector<int> x; loadFlat(argv[a],q,x); addBoard(x); if(total(p,x)<total(p,best)) best=x; }
  if(getenv("BOARDS")){ std::ifstream f(getenv("BOARDS")); std::string ln; while(std::getline(f,ln)){ std::istringstream q(ln); long long a,c,t; q>>a>>c>>t; int v; std::vector<int> x; while(q>>v) x.push_back(v); if(x.size()==(size_t)S*T){ addBoard(x); if(total(p,x)<total(p,best)) best=x; } } }
  long long rs=0; for(int i=0;i<S;i++) rs+=total(row[i],std::vector<int>(best.begin()+i*T,best.begin()+(i+1)*T)); long long h; long long w=total(p,best,&h);
  printf("%s start hard=%lld w=%lld rowpart=%lld\n",argv[1],h,w,rs);
  auto need=[&](int k,int j,int&lo,int&hi){ lo=0; hi=S; for(int n=0;n<=S;n++) if(p.covUCell(k,j,n)>0) lo=n+1; for(int n=S;n>=0;n--) if(p.covOCell(k,j,n)>0) hi=n-1; if(hi<lo) hi=lo; };
  std::vector<double> sm; double lpBest=0; double bestLB=-1e18;
  for(int it=0; now()<lim*0.75; it++){
    std::unique_ptr<MPSolver> m(MPSolver::CreateSolver("GLOP")); const double inf=m->infinity();
    std::vector<MPConstraint*> cov(K*T,nullptr); std::vector<MPConstraint*> cv(S); auto*ob=m->MutableObjective(); ob->SetMinimization();
    for(int i=0;i<S;i++) cv[i]=m->MakeRowConstraint(1,1);
    for(int k=0;k<K;k++)for(int j=0;j<T;j++){ int lo,hi; need(k,j,lo,hi); if(lo==0&&hi>=S) continue; auto*c=m->MakeRowConstraint(lo,hi); cov[k*T+j]=c; auto*u=m->MakeNumVar(0,inf,""); auto*o=m->MakeNumVar(0,inf,""); c->SetCoefficient(u,1); c->SetCoefficient(o,-1); ob->SetCoefficient(u,PU); ob->SetCoefficient(o,p.w.covO); }
    for(int i=0;i<S;i++) for(auto&c:col[i]){ auto*v=m->MakeNumVar(0,inf,""); ob->SetCoefficient(v,(double)c.c); cv[i]->SetCoefficient(v,1); for(int j=0;j<T;j++) if(c.r[j]>=0&&cov[c.r[j]*T+j]) { auto*q=cov[c.r[j]*T+j]; q->SetCoefficient(v,1);} }
    m->Solve(); const double lp=ob->Value();
    std::vector<double> du(K*T,0); for(int x=0;x<K*T;x++) if(cov[x]) du[x]=cov[x]->dual_value();
    if(sm.empty()) sm=du; else for(size_t x=0;x<du.size();x++) sm[x]=0.3*sm[x]+0.7*du[x];
    std::atomic<int> nx{0},added{0},opt{0}; std::vector<double> rc(S,0),lbr(S,0);
    auto work=[&]{ for(int i;(i=nx++)<S;){ magi_cpsat::HardW hw; magi_cpsat::Options o; o.families=1u|2u|16u|32u|64u|128u|1024u|2048u; o.workers=1; o.linearizationLevel=1;
        std::vector<int> hint; double br=1e18; for(auto&c:col[i]){ double v=c.c; for(int j=0;j<T;j++) if(c.r[j]>=0) v-=sm[c.r[j]*T+j]; if(v<br){br=v;hint=c.r;} }
        magi_cpsat::Model md(row[i],hw); md.build(hint,o); sat::LinearExpr e=md.weighted()*10; for(int j=0;j<T;j++)for(int k=0;k<K;k++) if(md.mayBe(0,j,k)) e-=(long long)std::llround(sm[k*T+j]*10)*md.X(0,j,k);
        md.cp().Minimize(e); sat::Model env; auto prm=magi_cpsat::params(o,priceSec); prm.set_random_seed(it*31+i+1); env.Add(sat::NewSatParameters(prm)); std::vector<std::vector<int>> sols; env.Add(sat::NewFeasibleSolutionObserver([&](const sat::CpSolverResponse&r){sols.push_back(md.boardFrom(r));}));
        auto r=sat::SolveCpModel(md.cp().Build(),&env); if(r.status()==sat::OPTIMAL) opt++; lbr[i]=r.best_objective_bound()/10; rc[i]=r.objective_value()/10-br;
        int from=std::max(0,(int)sols.size()-6); for(size_t s=from;s<sols.size();s++) added+=addCol(i,sols[s]); } };
    std::vector<std::thread> ths; for(int t=0;t<th;t++) ths.emplace_back(work); for(auto&t:ths) t.join();
    // Lagrange 下限: Σ min(行の費用 − 双対) + 人数の項の最小
    double lb=0; for(double x:lbr) lb+=x; for(int k=0;k<K;k++)for(int j=0;j<T;j++) if(cov[k*T+j]){ int lo,hi; need(k,j,lo,hi); double d=sm[k*T+j]; lb+= d>=0? d*lo : d*hi; }
    bool ok=true; for(double d:sm) ok&= d<=PU+0.001&&d>=-(double)p.w.covO-0.001; if(ok) bestLB=std::max(bestLB,lb);
    size_t n=0; for(auto&c:col) n+=c.size(); double g=0; for(double x:rc) g+=x;
    printf(" it%d %.1fs LP=%.0f cols=%zu added=%d optimal=%d/%d red=%.0f LB=%.0f\n",it,now(),lp,n,(int)added,(int)opt,S,g,bestLB); fflush(stdout); if(added==0&&it>5&&opt==S) break;
  }
  // 整数: 行を 1 つずつ選ぶ＋人数＋ペア禁止
  sat::CpModelBuilder cp; std::vector<std::vector<sat::BoolVar>> v(S); std::vector<sat::LinearExpr> n(K*T); sat::LinearExpr obj; std::vector<std::vector<sat::LinearExpr>> X(S,std::vector<sat::LinearExpr>(K*T));
  for(int i=0;i<S;i++){ for(auto&c:col[i]){ auto y=cp.NewBoolVar(); cp.AddHint(y,std::equal(c.r.begin(),c.r.end(),best.begin()+i*T)); v[i].push_back(y); obj+=c.c*y; for(int j=0;j<T;j++) if(c.r[j]>=0){ n[c.r[j]*T+j]+=y; X[i][c.r[j]*T+j]+=y; } } cp.AddExactlyOne(v[i]); }
  for(int k=0;k<K;k++)for(int j=0;j<T;j++){ int lo,hi; need(k,j,lo,hi); if(lo>0){auto u=cp.NewIntVar({0,S}); cp.AddGreaterOrEqual(u+n[k*T+j],lo); obj+=10000*u;} if(hi<S){auto o=cp.NewIntVar({0,S}); cp.AddLessOrEqual(n[k*T+j]-o,hi); obj+=p.w.covO*o;} }
  for(auto*f:{&p.cons42,&p.cons42s}) for(auto&c:*f){ auto&grp= f==&p.cons42?p.sgrp:p.ssk; const long long wt= f==&p.cons42?p.w.c42:p.w.c42s; for(int j=0;j<T;j++){ sat::LinearExpr A,B; for(int i=0;i<S;i++){ if(grp[i]==c.g1) A+=X[i][c.s1*T+j]; if(grp[i]==c.g2) B+=X[i][c.s2*T+j]; } auto z=cp.NewIntVar({0,S}); cp.AddGreaterOrEqual(z,A+B-1); obj+=wt*z; } }
  cp.Minimize(obj); sat::Model env; magi_cpsat::Options o; o.workers=4; o.linearizationLevel=2; env.Add(sat::NewSatParameters(magi_cpsat::params(o,std::max(5.0,lim-now())))); auto r=sat::SolveCpModel(cp.Build(),&env);
  std::vector<int> x; for(int i=0;i<S;i++) for(size_t c=0;c<v[i].size();c++) if(sat::SolutionBooleanValue(r,v[i][c])) x.insert(x.end(),col[i][c].r.begin(),col[i][c].r.end());
  long long bd[kBreakdownCount]; w=total(p,x,&h,bd); printf("IP %.1fs obj=%.0f bound=%.0f | hard=%lld w=%lld c1=%lld fair=%lld c42=%lld\n",now(),r.objective_value(),r.best_objective_bound(),h,w,bd[0],bd[17],bd[7]);
  if(getenv("OUT")){ std::ofstream f(getenv("OUT")); for(int z:x) f<<z<<" "; f<<"\n"; }
}
