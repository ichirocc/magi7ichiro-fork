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
int main(int argc,char**argv){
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
