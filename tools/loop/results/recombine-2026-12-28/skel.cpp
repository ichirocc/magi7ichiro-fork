#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
int main(int argc,char**argv){
  MagiProblem p; std::vector<int> b; if(!loadFlat(argv[1],p,b)) return 2; setPriority(p); setDayCap(p);
  double secs=atof(argv[2]); magi_cpsat::HardW hw;
  long long out[2],bd[kBreakdownCount];
  auto show=[&](const char*n,const std::vector<int>&x){fullEvalParts(p,x.data(),out,bd); long long t=out[1]+bd[15]*hw.groupViol+bd[10]*hw.covU+bd[3]*hw.c3n+bd[19]*hw.c3w+bd[12]*hw.pref+bd[20]*hw.extWish;
    printf("  %s hard=%lld total=%lld c1=%lld low=%lld high=%lld c3=%lld c3m=%lld c3mn=%lld c42=%lld covO=%lld fair=%lld apt=%lld weekly=%lld\n",n,out[0],t,bd[0],bd[13],bd[14],bd[2],bd[4],bd[5],bd[7],bd[11],bd[17],bd[16],bd[18]);fflush(stdout);};
  printf("%s\n",argv[1]); show("start",b);
  for(int a=3;a<argc;a++){ unsigned f=atoi(argv[a]);
    magi_cpsat::Options fx; fx.fixToHint=true; fx.families=f; fx.workers=1; fx.maxSeconds=10; auto r0=magi_cpsat::solve(p,b,fx,hw);
    magi_cpsat::Options o; o.families=f; o.workers=4; o.maxSeconds=secs; auto r=magi_cpsat::solve(p,b,o,hw);
    printf(" fam=%u start=%lld -> %lld bound %lld hard %lld(bound %lld) %.1fs\n",f,r0.weighted,r.weighted,r.weightedBound,r.hard,r.hardBound,r.wallSeconds);
    if(!r.board.empty()) show("  sol",r.board); }
}
