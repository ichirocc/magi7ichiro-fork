#include <sstream>
// covo floor <flat> - <必須の上限>   必須を増やさずに到達できる人員過剰の最少
// covo price <flat> <board|-> [half=3] [sec=15]  過剰マスごとに、前後 half 日×全員を自由にして covO を 1 以上減らす最安の手
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
MagiProblem p; magi_cpsat::HardW hw;
void score(const std::vector<int>& b, long long& h, long long& w, long long* bd){ long long o[2]; fullEvalParts(p,b.data(),o,bd); h=o[0];
 w=o[1]+bd[15]*hw.groupViol+bd[10]*hw.covU+bd[3]*hw.c3n+bd[19]*hw.c3w+bd[12]*hw.pref+bd[20]*hw.extWish; }
int covOf(const std::vector<int>& b,int k,int j){int c=0;for(int i=0;i<p.S;i++)c+=b[(size_t)i*p.T+j]==k;return c;}

int covOTotal(const std::vector<int>& b){int t=0;for(int j=0;j<p.T;j++)for(int k=0;k<p.K;k++)t+=p.covOCell(k,j,covOf(b,k,j));return t;}
// 過剰のある日を 1 日ずつ、前後 half 日×全員を自由にし、過剰を今より 1 件以上減らす条件で解く。点が良くなったら採って先頭から。
std::vector<int> cutPass(const std::vector<int>& start,double secs,double sub,long long seed,int& tried,int& acc,int& inf){
 using namespace magi_cpsat; using namespace magi_cpsat::improve_detail;
 auto t0=std::chrono::steady_clock::now(); auto el=[&]{return std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();};
 std::vector<int> best=start; Score bs=scoreOf(p,hw,best); tried=acc=inf=0;
 std::vector<char> dead(p.T,0);
 for(bool again=true;again&&el()<secs;){ again=false;
  for(int half:{3,7}){ for(int j0=0;j0<p.T&&el()<secs;j0++){ if(dead[j0]==2)continue; bool any=false;for(int k=0;k<p.K;k++)any|=p.covOCell(k,j0,covOf(best,k,j0))>0; if(!any)continue;
   Options o;o.workers=4;o.randomSeed=seed*100+tried;o.fairFixedRef=true;o.force=best;
   for(int i=0;i<p.S;i++)for(int j=std::max(0,j0-half);j<=std::min(p.T-1,j0+half);j++)o.force[(size_t)i*p.T+j]=-1;
   pinWindow(p,best,o.countMin,o.countMax);
   Model m(p,hw);m.build(best,o);m.cp().AddLessOrEqual(m.hardCount(),bs.hard);m.cp().AddLessOrEqual(m.covOSum_,covOTotal(best)-1);m.cp().Minimize(m.objective());
   tried++; auto r=sat::SolveWithParameters(m.cp().Build(),params(o,std::min(sub,std::max(0.05,secs-el()))));
   if(r.status()==sat::INFEASIBLE){inf++;continue;}
   if(r.status()!=sat::OPTIMAL&&r.status()!=sat::FEASIBLE)continue;
   auto nb=m.boardFrom(r);Score ns=scoreOf(p,hw,nb);
   if(better(ns,bs)&&pinsKept(p,start,nb)){printf("  cut day %d half %d %+lld covO %d->%d\n",j0+1,half,ns.w-bs.w,covOTotal(best),covOTotal(nb));best=nb;bs=ns;acc++;again=true;break;}
  } if(again)break; } }
 return best;}

// 上限を超えた希望の日ごとに、その希望の人を 1 人ずつ外し、前後 half 日×全員を解き直して点の下がり方を比べる。対照＝誰も外さない同じ解き直し。
int wishMain(int argc,char**argv){ std::vector<int> b; if(!loadFlat(argv[2],p,b))return 2; setPriority(p);setDayCap(p);
 std::string bs=argv[3];if(bs.size()>20){b.clear();std::stringstream ss(bs);std::string t;while(std::getline(ss,t,'.'))b.push_back(atoi(t.c_str()));}
 int half=atoi(argv[4]);double secs=atof(argv[5]);
 const std::vector<int> wish0=p.wish; auto s0=magi_cpsat::improve_detail::scoreOf(p,hw,b);
 auto solve=[&](int j0,long long& w,bool& opt,int& cov,int& got,int i0){ magi_cpsat::Options o;o.workers=4;o.fairFixedRef=true;o.force=b;
  for(int i=0;i<p.S;i++)for(int j=std::max(0,j0-half);j<=std::min(p.T-1,j0+half);j++)o.force[(size_t)i*p.T+j]=-1;
  magi_cpsat::improve_detail::pinWindow(p,b,o.countMin,o.countMax);
  magi_cpsat::Model m(p,hw);m.build(b,o);m.cp().AddLessOrEqual(m.hardCount(),s0.hard);m.cp().Minimize(m.objective());
  auto r=sat::SolveWithParameters(m.cp().Build(),magi_cpsat::params(o,secs)); if(r.status()!=sat::OPTIMAL&&r.status()!=sat::FEASIBLE)return false;
  auto nb=m.boardFrom(r);auto s=magi_cpsat::improve_detail::scoreOf(p,hw,nb);w=std::min(s.w,s0.w)-s0.w;opt=r.status()==sat::OPTIMAL;cov=covOTotal(nb)-covOTotal(b);got=i0<0?-1:nb[(size_t)i0*p.T+j0];return true;};
 for(int j=0;j<p.T;j++)for(int k=0;k<p.K;k++){ int n=0;for(int i=0;i<p.S;i++)n+=wish0[(size_t)i*p.T+j]==k; int ex=p.covOCell(k,j,n); if(ex<=0)continue;
  long long w=0;bool op=false;int cv=0,g=0; bool ok=solve(j,w,op,cv,g,-1); printf("WISH day %d shift %d over %d control %+lld%s |",j+1,k,ex,ok?w:0,ok?(op?"":"*"):"?");
  for(int i=0;i<p.S;i++){size_t c=(size_t)i*p.T+j;if(wish0[c]!=k)continue;p.wish=wish0;p.wish[c]=-1;setDayCap(p);ok=solve(j,w,op,cv,g,i);printf(" s%d:%+lld%s(covO%+d ->k%d)",i,ok?w:0,ok?(op?"":"*"):"?",cv,g);}
  p.wish=wish0;setDayCap(p);printf("\n");fflush(stdout);} return 0;}
int main(int argc,char**argv){ // cut <flat> <board|-> <now|new|cut> <秒> <種> [切り分けの割合=25]
 if(argc>1&&std::string(argv[1])=="wish")return wishMain(argc,argv); if(argc>1&&std::string(argv[1])=="cut"){ std::vector<int> b; if(!loadFlat(argv[2],p,b))return 2; setPriority(p);setDayCap(p);
  std::string bs=argv[3]; if(bs.size()>20){b.clear();std::stringstream ss(bs);std::string t;for(char&c:bs)if(c=='/')c='.';ss.str(bs);while(std::getline(ss,t,'.'))b.push_back(atoi(t.c_str()));if((int)b.size()!=p.S*p.T)return 3;}
  std::string arm=argv[4];double secs=atof(argv[5]);long long seed=atoll(argv[6]);double pct=argc>7?atof(argv[7]):25;
  auto s0=magi_cpsat::improve_detail::scoreOf(p,hw,b);int c0=covOTotal(b),tr=0,ac=0,in=0;auto t0=std::chrono::steady_clock::now();
  std::vector<int> cur=b; if(arm!="now")cur=cutPass(b,arm=="cut"?secs:secs*pct/100,3,seed,tr,ac,in);
  double used=std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();auto s1=magi_cpsat::improve_detail::scoreOf(p,hw,cur);
  if(arm!="cut"){magi_cpsat::ImproveOptions io;io.maxSeconds=secs-used;io.threads=4;io.randomSeed=seed;io.subSeconds=3;io.wideCohort=true;auto r=magi_cpsat::polishBoard(p,cur,io,3,50);if(!r.board.empty())cur=r.board;}
  auto s2=magi_cpsat::improve_detail::scoreOf(p,hw,cur);
  printf("CUT,%s,%s,%lld,%lld,%lld,%lld,%lld,%lld,%d,%d,%d,%d,%d,%.1f\n",argv[2],arm.c_str(),seed,s0.hard,s0.w,s1.w,s2.hard,s2.w,c0,covOTotal(cur),tr,ac,in,used);return 0;}

 std::vector<int> base; if(argc<3||!loadFlat(argv[2],p,base))return 2; setPriority(p); setDayCap(p);
 std::string mode=argv[1];
 if(argc>3&&std::string(argv[3]).size()>20){std::vector<int> b;int v=0;bool neg=false;for(char c:std::string(argv[3])+"/"){if(c=='-')neg=true;else if(isdigit(c))v=v*10+c-'0';else{b.push_back(neg?-1:v);v=0;neg=false;}} if((int)b.size()!=p.S*p.T)return 3;base=b;}
 long long h0,w0,bd0[kBreakdownCount];score(base,h0,w0,bd0);
 const int O=p.S; int iO=-1;for(int f=0;f<kBreakdownCount;f++)if(std::string(kBreakdownNames[f])=="covO")iO=f;
 if(mode=="floor"){ long long cap=argc>4?atoll(argv[4]):h0; magi_cpsat::Options o;o.workers=4;o.families=getenv("FAM")?atoi(getenv("FAM")):(16|32|256);
  magi_cpsat::Model m(p,hw);m.build(base,o);m.cp().AddLessOrEqual(m.hardCount(),cap);m.cp().Minimize(m.covOSum_);
auto r=sat::SolveWithParameters(m.cp().Build(),magi_cpsat::params(o,40));
  if(r.status()!=sat::OPTIMAL&&r.status()!=sat::FEASIBLE){printf("FLOOR hard<=%lld status %d\n",cap,(int)r.status());return 0;}
  auto b=m.boardFrom(r);long long h,w,bd[kBreakdownCount];score(b,h,w,bd);
  printf("FLOOR %s hard<=%lld covO %lld bound %g weight %lld |",argv[2],cap,bd[iO],r.best_objective_bound(),w);
  for(int j=0;j<p.T;j++)for(int k=0;k<p.K;k++){int c=p.covOCell(k,j,covOf(b,k,j));if(c)printf(" d%d:k%d+%d",j+1,k,c);}printf("\n");return 0; }
 printf("BASE hard %lld weight %lld covO %lld |",h0,w0,bd0[iO]);
 for(int j=0;j<p.T;j++)for(int k=0;k<p.K;k++){int c=p.covOCell(k,j,covOf(base,k,j));if(c)printf(" d%d:k%d+%d",j+1,k,c);}printf("\n");
 int half=argc>4?atoi(argv[4]):3;double secs=argc>5?atof(argv[5]):15;int step=argc>6?atoi(argv[6]):1;
 for(int j0=0;j0<p.T;j0++){ bool any=false;for(int k=0;k<p.K;k++)any|=p.covOCell(k,j0,covOf(base,k,j0))>0; if(!any)continue;
  std::vector<int> force(base);for(int i=0;i<p.S;i++)for(int j=std::max(0,j0-half);j<=std::min(p.T-1,j0+half);j++)force[(size_t)i*p.T+j]=-1;
  magi_cpsat::Options o;o.workers=4;o.force=force;magi_cpsat::Model m(p,hw);m.build(base,o);
  m.cp().AddLessOrEqual(m.hardCount(),h0);m.cp().AddLessOrEqual(m.covOSum_,bd0[iO]-step);m.cp().Minimize(m.objective());
  auto t=std::chrono::steady_clock::now();
  auto r=sat::SolveWithParameters(m.cp().Build(),magi_cpsat::params(o,secs));
  double el=std::chrono::duration<double>(std::chrono::steady_clock::now()-t).count();
  if(r.status()!=sat::OPTIMAL&&r.status()!=sat::FEASIBLE){printf("DAY %d half %d %s %.1fs\n",j0+1,half,r.status()==sat::INFEASIBLE?"infeasible":"unknown",el);fflush(stdout);continue;}
  auto b=m.boardFrom(r);long long h,w,bd[kBreakdownCount];score(b,h,w,bd);int mv=0;for(size_t c=0;c<b.size();c++)mv+=b[c]!=base[c];
  printf("DAY %d half %d %s %.1fs hard %lld dW %+lld bound %+lld moved %d |",j0+1,half,r.status()==sat::OPTIMAL?"opt":"feas",el,h,w-w0,(long long)std::llround(r.best_objective_bound())-w0,mv);
  for(int f=0;f<kBreakdownCount;f++)if(bd[f]!=bd0[f])printf(" %s%+lld",kBreakdownNames[f],bd[f]-bd0[f]);printf("\n");fflush(stdout);
 }
}
