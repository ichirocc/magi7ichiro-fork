// fair_probe <flat> <board.txt|-> <mode> [secs] [workers] [arg]
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
#include <fstream>
#include <sstream>
namespace sat = magi_cpsat::sat;
static const char* NM[24]={"c1","c2","c3","c3n","c3m","c3mn","c41","c42","c41s","c42s","covU","covO","pref","low","high","groupViol","apt","fair","weekly","c3w","extWish","gap","freeDay","allHands"};
int main(int argc,char**argv){
  MagiProblem p; std::vector<int> b; if(argc<4||!loadFlat(argv[1],p,b)) return 2;
  setPriority(p); setDayCap(p);
  if(std::string(argv[2])!="-"){ std::ifstream f(argv[2]); b.clear(); int x; while(f>>x) b.push_back(x); if((int)b.size()!=p.S*p.T){printf("bad board %zu\n",b.size());return 2;} }
  std::string mode=argv[3]; double secs=argc>4?atof(argv[4]):60; int wk=argc>5?atoi(argv[5]):4; double arg=argc>6?atof(argv[6]):0;
  const int S=p.S,T=p.T,K=p.K; magi_cpsat::HardW hw;
  auto score=[&](const std::vector<int>&x,long long&h,long long&w,long long*bd){long long out[2];fullEvalParts(p,x.data(),out,bd);h=out[0];
    w=out[1]+bd[15]*hw.groupViol+bd[10]*hw.covU+bd[3]*hw.c3n+bd[19]*hw.c3w+bd[12]*hw.pref+bd[20]*hw.extWish;};
  long long h0,w0,bd0[kBreakdownCount];score(b,h0,w0,bd0);
  auto dump=[&](const char*t,long long h,long long w,long long*bd){printf("%s hard=%lld w=%lld fair=%lld |",t,h,w,bd[17]);for(int i=0;i<24;i++)if(bd[i])printf(" %s:%lld",NM[i],bd[i]);printf("\n");};
  auto cnt=[&](const std::vector<int>&x){std::vector<int>c((size_t)S*K,0);for(int i=0;i<S;i++)for(int j=0;j<T;j++){int k=x[(size_t)i*T+j];if(k>=0&&k<K)c[(size_t)i*K+k]++;}return c;};
  if(mode=="show"){
    dump("BOARD",h0,w0,bd0);auto c=cnt(b);
    for(int g=0;g<(int)p.members.size();g++){ if(p.members[g].size()<2)continue; printf("group %d n=%zu\n",g,p.members[g].size());
      for(int k:p.bucket[g]){long long d=fairDevOfBucket(p,g,k,[&](int x){return c[(size_t)x*K+k];}); printf("  k%d dev=%lld :",k,d);
        for(int x:p.members[g]){size_t q=(size_t)x*K+k;int lo=p.rangeLo[q],hi=p.rangeHi[q];int wl=0;for(int j=0;j<T;j++)if(p.wish[(size_t)x*T+j]==k)wl++;
          printf(" s%d=%d[",x,c[q]);if(lo!=INT32_MIN)printf("%d",lo);printf("-");if(hi!=INT32_MAX)printf("%d",hi);printf("]a%d w%d%s",p.apt[q],wl,p.pl(x,k)?"":"x");}
        printf("\n");}}
    return 0;}
  // mode frontier: minimize fair s.t. hard<=h0, nonfair weighted <= base+arg
  // mode weight: minimize total objective, all free
  // mode group: for each group with dev, free members + all combos of `arg` extra staff, whole month
  auto run=[&](const std::vector<int>&force,int kind,double sec,double slack,long long&bound,int&st,std::vector<int>&nb){
    magi_cpsat::Options o;o.workers=wk;o.maxSeconds=sec;o.force=force; if(getenv("PIN"))magi_cpsat::improve_detail::pinWindow(p,b,o.countMin,o.countMax); if(getenv("REF"))o.fairFixedRef=true; magi_cpsat::Model m(p,hw);m.build(b,o);
    m.cp().AddLessOrEqual(m.hardCount(),h0);
    if(kind==0){ if(slack>=0) m.cp().AddLessOrEqual(m.weighted(),(long long)(w0-bd0[17]*p.w.fair+slack)); m.cp().Minimize(m.objective()-m.weighted()); }
    else m.cp().Minimize(m.objective());
    auto proto=m.cp().Build(); magi_cpsat::completeHint(proto,o,std::min(1.0,sec));
    sat::Model env;env.Add(sat::NewSatParameters(magi_cpsat::params(o,sec)));auto r=sat::SolveCpModel(proto,&env);
    st=r.status();bound=(long long)std::ceil(r.best_objective_bound()-1e-6);
    if(st==sat::OPTIMAL||st==sat::FEASIBLE){nb=m.boardFrom(r);return true;}return false;};
  if(mode=="frontier"||mode=="weight"){
    long long bound;int st;std::vector<int>nb; bool ok=run({},mode=="weight"?1:0,secs,arg,bound,st,nb);
    printf("%s slack=%g status=%s bound=%lld (fair units %.1f)\n",mode.c_str(),arg,st==sat::OPTIMAL?"OPTIMAL":"timeout",bound,(double)bound/p.w.fair);
    dump(" before",h0,w0,bd0); if(ok){long long h,w,bd[24];score(nb,h,w,bd);dump(" after ",h,w,bd);
      if(argc>7){std::ofstream f(argv[7]);for(int x:nb)f<<x<<" ";}}
    return 0;}
  if(mode=="group"){
    auto c=cnt(b);int extra=(int)arg;int tot=0,opt=0,imp=0;long long bestW=w0;
    std::set<std::vector<int>> seen;
    for(int g=0;g<(int)p.members.size();g++){ if(p.members[g].size()<2)continue;long long d=0;for(int k:p.bucket[g])d+=fairDevOfBucket(p,g,k,[&](int x){return c[(size_t)x*K+k];});
      if(d==0)continue; std::vector<int>others;for(int i=0;i<S;i++)if(p.sgrp[i]!=g)others.push_back(i);
      std::vector<int>mask(others.size(),0);for(int e=0;e<extra&&e<(int)mask.size();e++)mask[mask.size()-1-e]=1;
      do{std::vector<int>fr=p.members[g];for(size_t e=0;e<mask.size();e++)if(mask[e])fr.push_back(others[e]);
        std::vector<int>force=b;for(int i:fr)for(int j=0;j<T;j++)force[(size_t)i*T+j]=-1;
        long long bound;int st;std::vector<int>nb;bool ok=run(force,1,secs,0,bound,st,nb);tot++;if(st==sat::OPTIMAL)opt++;
        if(ok){long long h,w,bd[24];score(nb,h,w,bd);if(h<h0||w<w0){imp++;bestW=std::min(bestW,w);printf("  g%d(dev %lld)+",g,d);for(size_t e=0;e<mask.size();e++)if(mask[e])printf("s%d ",others[e]);printf(": ");dump("better",h,w,bd);}}
      }while(std::next_permutation(mask.begin(),mask.end()));}
    printf("GROUP extra=%d solves=%d optimal=%d improved=%d best=%lld (from %lld)\n",extra,tot,opt,imp,bestW,w0);return 0;}
  if(mode=="lam"){ // arg=lambda
    MagiProblem q=p;q.w.fair=(int)arg;magi_cpsat::ImproveOptions io;io.maxSeconds=secs;io.threads=wk;io.keepRangeOut=true;io.skipProven=true;
    std::vector<int>st0=b;if(const char*sf=getenv("START")){std::ifstream f(sf);st0.clear();int x;while(f>>x)st0.push_back(x);}if(const char*sd=getenv("SEED"))io.randomSeed=atoll(sd);io.wideCohort=getenv("WIDE")!=nullptr;auto r=magi_cpsat::improve(q,st0,io,hw);long long h,w,bd[24];score(r.board,h,w,bd);int mv=0;for(size_t i=0;i<b.size();i++)mv+=b[i]!=r.board[i];
    printf("LAM %g %.0fs iters=%lld acc=%lld: fair %lld->%lld other %+lld net %+lld hard %lld->%lld cells %d |",arg,r.wallSeconds,r.iters,r.accepted,bd0[17],bd[17],(w-bd[17]*p.w.fair)-(w0-bd0[17]*p.w.fair),w-w0,h0,h,mv);
    for(int i=0;i<24;i++)if(bd[i]!=bd0[i]&&i!=17)printf(" %s%+lld",NM[i],bd[i]-bd0[i]);printf("\n");
    if(argc>7){std::ofstream f(argv[7]);for(int x:r.board)f<<x<<" ";}return 0;}
  if(mode=="price"){ // free=argv[7] comma list; min nonfair s.t. fair<=fair0-arg
    std::vector<int>force=b;std::stringstream ss(argv[7]);std::string t;while(std::getline(ss,t,','))for(int j=0;j<T;j++)force[(size_t)atoi(t.c_str())*T+j]=-1;
    magi_cpsat::Options o;o.workers=wk;o.maxSeconds=secs;o.force=force;if(getenv("PIN"))magi_cpsat::improve_detail::pinWindow(p,b,o.countMin,o.countMax);magi_cpsat::Model m(p,hw);m.build(b,o);m.cp().AddLessOrEqual(m.hardCount(),h0);
    m.cp().AddLessOrEqual(m.objective()-m.weighted(),(long long)((bd0[17]-(long long)arg)*p.w.fair));m.cp().Minimize(m.weighted());
    sat::Model env;env.Add(sat::NewSatParameters(magi_cpsat::params(o,secs)));auto r=sat::SolveCpModel(m.cp().Build(),&env);long long nf0=w0-bd0[17]*p.w.fair;
    printf("PRICE {%s} fair-%d: %s",argv[7],(int)arg,r.status()==sat::OPTIMAL?"OPT":r.status()==sat::FEASIBLE?"feas":r.status()==sat::INFEASIBLE?"INFEASIBLE":"none");
    if(r.status()==sat::OPTIMAL||r.status()==sat::FEASIBLE){auto nb=m.boardFrom(r);long long h,w,bd[24];score(nb,h,w,bd);printf(" nonfair %+lld (bound %+.0f) net %+lld |",w-bd[17]*p.w.fair-nf0,r.best_objective_bound()-nf0,w-w0);for(int i=0;i<24;i++)if(bd[i]!=bd0[i])printf(" %s%+lld",NM[i],bd[i]-bd0[i]);}
    printf("\n");return 0;}
  if(mode=="cohort"){ // arg=K, argv[7]=shard, argv[8]=shards
    int KK=(int)arg,sh=atoi(argv[7]),ns=atoi(argv[8]);std::vector<int>mask(S,0);for(int e=0;e<KK;e++)mask[e]=1;int n=0,tot=0,opt=0,imp=0,fimp=0;long long bestW=w0;
    do{ if(n++%ns!=sh)continue; std::vector<int>force=b;std::string nm;for(int i=0;i<S;i++)if(mask[i]){nm+="s"+std::to_string(i)+" ";for(int j=0;j<T;j++)force[(size_t)i*T+j]=-1;}
      long long bound;int st;std::vector<int>nb;bool ok=run(force,1,secs,0,bound,st,nb);tot++;if(st==sat::OPTIMAL)opt++;
      if(ok){long long h,w,bd[24];score(nb,h,w,bd);if(h<h0||w<w0){imp++;if(bd[17]<bd0[17])fimp++;bestW=std::min(bestW,w);printf("  %s: d=%lld fair %lld->%lld | ",nm.c_str(),w-w0,bd0[17],bd[17]);dump("",h,w,bd);}}
    }while(std::prev_permutation(mask.begin(),mask.end()));
    printf("COHORT K=%d shard %d/%d solves=%d optimal=%d improved=%d fairImproved=%d best=%lld (from %lld)\n",KK,sh,ns,tot,opt,imp,fimp,bestW,w0);return 0;}
  return 1;}
