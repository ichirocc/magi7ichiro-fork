// 仕上がった表の apt・c2 が直せるかを測る: ①下限（apt+c2 だけを最小、必須は今の件数以下）②回数の外れを増やさない下限
//  ③全部の点を最小にする解き直し ④残った (職員,シフト) を 1 回だけ目安へ寄せたときの、表全体の点の増減。
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
#include <sstream>
#include <mutex>
#include <thread>
#include <random>
static const char* FN[]={"c1","c2","c3","c3n","c3m","c3mn","c41","c42","c41s","c42s","covU","covO","pref","low","high","groupViol","apt","fair","weekly","c3w","extWish","gap","freeDay","allHands"};
int main(int argc,char**argv){
  MagiProblem p; std::vector<int> b; if(!loadFlat(argv[1],p,b)) return 2;
  std::string s(argv[2]); for(char&c:s) if(c=='/'||c=='.') c=' '; std::istringstream is(s); for(int&x:b) is>>x;
  double secs=atof(argv[3]); int workers=atoi(argv[4]); std::string mode=argv[5];
  setPriority(p); setDayCap(p); const int S=p.S,T=p.T,K=p.K; magi_cpsat::HardW hw;
  auto bdOf=[&](const std::vector<int>&x){ long long o[2]; std::vector<long long> bd(kBreakdownCount); fullEvalParts(p,x.data(),o,bd.data()); return bd; };
  auto sc=[&](const std::vector<int>&x){ return magi_cpsat::improve_detail::scoreOf(p,hw,x); };
  auto cnt=[&](const std::vector<int>&x){ std::vector<int> c(S*K,0); for(int i=0;i<S;i++)for(int j=0;j<T;j++) c[i*K+x[i*T+j]]++; return c; };
  auto s0=sc(b); auto b0=bdOf(b); auto c0=cnt(b);
  auto diff=[&](const std::vector<int>&x){ auto d=bdOf(x); std::string r; for(int f=0;f<kBreakdownCount;f++) if(d[f]!=b0[f]) r+=std::string(" ")+(f<24?FN[f]:"?")+(d[f]>b0[f]?"+":"")+std::to_string(d[f]-b0[f]); int m=0; for(int c=0;c<S*T;c++) m+=x[c]!=b[c]; return r+" | moved "+std::to_string(m); };
  printf("BOARD hard=%lld w=%lld apt=%lld c2=%lld\n",s0.hard,s0.w,b0[16],b0[1]);
  std::vector<std::pair<int,int>> tgt; 
  for(int i=0;i<S;i++)for(int k=0;k<K;k++){int t=p.apt[i*K+k]; if(t>=0&&c0[i*K+k]!=t){ tgt.push_back({i*K+k,c0[i*K+k]>t?-1:1}); if(mode=="list") printf("  staff%d shift%d count=%d target=%d\n",i,k,c0[i*K+k],t);} }
  for(auto&c:p.cons2) for(int i=0;i<S;i++) if(p.cd(i,c.si)&&c0[i*K+c.si]<c.c){ tgt.push_back({i*K+c.si,1}); if(mode=="list") printf("  c2 staff%d shift%d count=%d need=%d place=%d\n",i,c.si,c0[i*K+c.si],c.c,(int)p.pl(i,c.si)); }
  magi_cpsat::Options o; o.maxSeconds=secs; o.workers=workers; o.hardCap=s0.hard; o.fairFixedRef=true;
  if(mode=="floor"||mode=="floorT1"){ auto q=p; q.w=decltype(p.w){}; auto z=[&](auto&w){w=0;}; 
    z(q.w.low);z(q.w.c1);z(q.w.high);z(q.w.c3mn);z(q.w.freeDay);z(q.w.allHands);z(q.w.c3);z(q.w.c3m);z(q.w.c41);z(q.w.c42);z(q.w.c41s);z(q.w.c42s);z(q.w.gap);z(q.w.covO);z(q.w.fair);z(q.w.weekly); q.w.apt=q.w.c2=1;
    magi_cpsat::HardW h0; h0.groupViol=h0.covU=h0.c3n=h0.c3w=h0.pref=h0.extWish=0; if(getenv("FM")) o.families=atoi(getenv("FM")); 
    if(mode=="floorT1") magi_cpsat::countWindowKeepingRange(p,b,o.countMin,o.countMax);
    auto r=magi_cpsat::solve(q,b,o,h0); printf("%s status=%d apt+c2 now=%lld best=%lld bound=%lld %.1fs\n",mode.c_str(),r.status,b0[16]+b0[1],r.weighted,r.weightedBound,r.wallSeconds); return 0; }
  if(mode=="full"){ auto r=magi_cpsat::solve(p,b,o,hw); auto x=sc(r.board); printf("full w %lld -> %lld bound=%lld hard=%lld |%s\n",s0.w,x.w,r.weightedBound,x.hard,diff(r.board).c_str()); }
  if(mode=="improve"){ magi_cpsat::ImproveOptions io; io.maxSeconds=secs; io.threads=workers; auto r=magi_cpsat::improve(p,b,io,hw); auto x=sc(r.board); printf("improve w %lld -> %lld |%s\n",s0.w,x.w,diff(r.board).c_str()); }
  if(mode=="price") for(auto&t:tgt){ auto q=o; q.countMin.assign(S*K,-1); q.countMax.assign(S*K,-1); int n=c0[t.first]+t.second; if(t.second>0) q.countMin[t.first]=n; else q.countMax[t.first]=n;
    auto r=magi_cpsat::solve(p,b,q,hw); printf("price staff%d shift%d %d->%d status=%d ",t.first/K,t.first%K,c0[t.first],n,r.status);
    if(r.board.empty()) puts("none"); else { auto x=sc(r.board); printf("dw=%lld (bound %lld)%s\n",x.w-s0.w,r.weightedBound-s0.w,diff(r.board).c_str()); } fflush(stdout); }
  if(mode=="sub"){ // 目標の職員＋ほか m 人（全組）×全日だけ自由にし、目標の回数を 1 寄せる条件で最小の点を解く
    int m=argc>6?atoi(argv[6]):2; int maxSets=argc>7?atoi(argv[7]):1<<30; struct Job{int t;unsigned set;}; std::vector<Job> js;
    for(int t=0;t<(int)tgt.size();t++){ std::vector<Job> v; int i=tgt[t].first/K; for(unsigned u=0;u<(1u<<S);u++) if((u>>i&1)&&__builtin_popcount(u)==m+1) v.push_back({t,u});
      std::mt19937 g(7+t); std::shuffle(v.begin(),v.end(),g); if((int)v.size()>maxSets) v.resize(maxSets); js.insert(js.end(),v.begin(),v.end()); }
    struct R{long long dw=1LL<<40,lb=1LL<<40;int opt=0,inf=0,unk=0,n=0,neg=0;std::string d;}; std::vector<R> rs(tgt.size()); std::mutex mu; std::atomic<size_t> nx{0};
    auto run=[&]{ for(size_t q;(q=nx++)<js.size();){ auto J=js[q]; auto&tg=tgt[J.t]; magi_cpsat::Options o2; o2.maxSeconds=secs; o2.workers=1; o2.hardCap=s0.hard; o2.force=b; o2.countMin.assign(S*K,-1); o2.countMax.assign(S*K,-1);
        for(int i=0;i<S;i++) if(J.set>>i&1) for(int j=0;j<T;j++) o2.force[i*T+j]=-1;
        int n=c0[tg.first]+tg.second; if(tg.second>0) o2.countMin[tg.first]=n; else o2.countMax[tg.first]=n;
        auto r=magi_cpsat::solve(p,b,o2,hw); std::lock_guard<std::mutex> l(mu); auto&z=rs[J.t]; z.n++; if(r.status==3){z.inf++;continue;} if(r.board.empty()){z.unk++;continue;} if(r.status==4) z.opt++;
        z.lb=std::min(z.lb,r.weightedBound-s0.w); auto x=sc(r.board); if(x.hard>s0.hard) continue; if(x.w<s0.w) z.neg++; if(x.w-s0.w<z.dw){z.dw=x.w-s0.w; z.d=diff(r.board);} } };
    std::vector<std::thread> th; for(int w=0;w<workers;w++) th.emplace_back(run); for(auto&t:th) t.join();
    for(size_t t=0;t<tgt.size();t++){ auto&z=rs[t]; int i=tgt[t].first/K,k=tgt[t].first%K; printf("sub%d staff%d shift%d %d->%d (target %d) sets=%d opt=%d inf=%d unk=%d neg=%d best dw=%lld lb=%lld |%s\n",m+1,i,k,c0[tgt[t].first],c0[tgt[t].first]+tgt[t].second,p.apt[tgt[t].first],z.n,z.opt,z.inf,z.unk,z.neg,z.dw==1LL<<40?999999:z.dw,z.lb==1LL<<40?999999:z.lb,z.d.c_str()); }
  }
}
