// 貯めた表の行を選び直す。pool <flat> <boards> <秒> <上位の表の数> [何ミリ秒までの表か]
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
  MagiProblem p; std::vector<int> b; if(!loadFlat(argv[1],p,b)) return 2; setPriority(p); setDayCap(p); const double sec=atof(argv[3]); const size_t top=atoi(argv[4]);
  const int S=p.S,T=p.T,K=p.K; std::vector<MagiProblem> row; for(int i=0;i<S;i++) row.push_back(oneRow(p,i));
  std::vector<std::vector<Col>> col(S); std::vector<std::set<std::vector<int>>> seen(S);
  struct Bd{long long h,w,t;std::vector<int> x;}; std::vector<Bd> bs; std::ifstream f(argv[2]); std::string ln; while(std::getline(f,ln)){ std::istringstream q(ln); Bd z; q>>z.h>>z.w>>z.t; int v; while(q>>v) z.x.push_back(v); if(z.x.size()==(size_t)S*T) bs.push_back(z);}
  std::sort(bs.begin(),bs.end(),[](auto&a,auto&b){return a.h!=b.h?a.h<b.h:a.w<b.w;}); const size_t tot=bs.size(); if(bs.size()>top) bs.resize(top);
  std::vector<int> best=bs[0].x; long long h,w=total(p,best,&h);
  for(auto&z:bs) for(int i=0;i<S;i++){ std::vector<int> r(z.x.begin()+i*T,z.x.begin()+(i+1)*T); if(seen[i].insert(r).second) col[i].push_back({r,total(row[i],r)}); }
  size_t nc=0; for(auto&c:col) nc+=c.size(); long long bd[kBreakdownCount]; total(p,best,nullptr,bd);
  printf("%s boards=%zu/%zu cols=%zu best h=%lld w=%lld(app %lld) c1=%lld worst=%lld\n",argv[2],bs.size(),tot,nc,h,w,bs[0].w,bd[0],bs.back().w); const double lim=now()+sec; const double t0=now();
  auto need=[&](int k,int j,int&lo,int&hi){ lo=0; hi=S; for(int n=0;n<=S;n++) if(p.covUCell(k,j,n)>0) lo=n+1; for(int n=S;n>=0;n--) if(p.covOCell(k,j,n)>0) hi=n-1; if(hi<lo) hi=lo; };
  // 整数: 行を 1 つずつ選ぶ＋人数＋ペア禁止
  sat::CpModelBuilder cp; std::vector<std::vector<sat::BoolVar>> v(S); std::vector<sat::LinearExpr> n(K*T); sat::LinearExpr obj; std::vector<std::vector<sat::LinearExpr>> X(S,std::vector<sat::LinearExpr>(K*T));
  for(int i=0;i<S;i++){ for(auto&c:col[i]){ auto y=cp.NewBoolVar(); cp.AddHint(y,std::equal(c.r.begin(),c.r.end(),best.begin()+i*T)); v[i].push_back(y); obj+=c.c*y; for(int j=0;j<T;j++) if(c.r[j]>=0){ n[c.r[j]*T+j]+=y; X[i][c.r[j]*T+j]+=y; } } cp.AddExactlyOne(v[i]); }
  for(int k=0;k<K;k++)for(int j=0;j<T;j++){ int lo,hi; need(k,j,lo,hi); if(lo>0){auto u=cp.NewIntVar({0,S}); cp.AddGreaterOrEqual(u+n[k*T+j],lo); obj+=10000*u;} if(hi<S){auto o=cp.NewIntVar({0,S}); cp.AddLessOrEqual(n[k*T+j]-o,hi); obj+=p.w.covO*o;} }
  for(auto*f:{&p.cons42,&p.cons42s}) for(auto&c:*f){ auto&grp= f==&p.cons42?p.sgrp:p.ssk; const long long wt= f==&p.cons42?p.w.c42:p.w.c42s; for(int j=0;j<T;j++){ sat::LinearExpr A,B; for(int i=0;i<S;i++){ if(grp[i]==c.g1) A+=X[i][c.s1*T+j]; if(grp[i]==c.g2) B+=X[i][c.s2*T+j]; } auto z=cp.NewIntVar({0,S}); cp.AddGreaterOrEqual(z,A+B-1); obj+=wt*z; } }
  cp.Minimize(obj); sat::Model env; magi_cpsat::Options o; o.workers=4; o.linearizationLevel=2; env.Add(sat::NewSatParameters(magi_cpsat::params(o,std::max(5.0,lim-now())))); long long bw=w,bh=h; std::vector<int> bx=best; auto get=[&](const sat::CpSolverResponse&r){ std::vector<int> x; for(int i=0;i<S;i++) for(size_t c=0;c<v[i].size();c++) if(sat::SolutionBooleanValue(r,v[i][c])) x.insert(x.end(),col[i][c].r.begin(),col[i][c].r.end()); return x;};
  env.Add(sat::NewFeasibleSolutionObserver([&](const sat::CpSolverResponse&r){ auto x=get(r); long long hh,ww=total(p,x,&hh); if(hh<bh||(hh==bh&&ww<bw)){bh=hh;bw=ww;bx=x; printf("  %.1fs h=%lld w=%lld\n",now()-t0,hh,ww);} }));
  auto r=sat::SolveCpModel(cp.Build(),&env);
  total(p,bx,&h,bd); printf("POOL %.1fs status=%d obj=%.0f bound=%.0f | h=%lld w=%lld (%+.2f%%) c1=%lld fair=%lld\n",now()-t0,(int)r.status(),r.objective_value(),r.best_objective_bound(),bh,bw,100.0*(bw-w)/w,bd[0],bd[17]);
  if(getenv("OUT")){ std::ifstream g(argv[1]); }
}
