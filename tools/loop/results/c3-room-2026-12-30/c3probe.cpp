// c3probe <flat> <mode> <secs> [args]   mode: full | floor | rows <n> (職員 n 人の行の組を総当たり) 
#include <set>
#include <map>
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#define private public
#include "magi_cpsat.h"
#undef private
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
static magi_cpsat::HardW hw;
static void score(const MagiProblem& p, const std::vector<int>& b, long long& h, long long& w, long long* bd) {
    long long out[2]; fullEvalParts(p, b.data(), out, bd); h = out[0];
    w = out[1] + bd[15]*hw.groupViol + bd[10]*hw.covU + bd[3]*hw.c3n + bd[19]*hw.c3w + bd[12]*hw.pref + bd[20]*hw.extWish;
}
// 並びの族（c3・c3m・c3n・c3mn、長さ 2 か同じシフトの連だけ）を、職員ごとの状態の流れ（直前のシフト×連の長さ）で表す
static bool FLOW=false;
static bool flowable(const MagiProblem& p) { for (auto* l : {&p.cons3,&p.cons3m}) for (auto& r : *l) if (!r.singleRun && r.seq.size()!=2) return false; for (auto* l : {&p.cons3n,&p.cons3mn}) for (auto& r : *l) if (r.seq.size()!=2) return false; return true; }
static sat::LinearExpr addFlow(const MagiProblem& p, magi_cpsat::Model& m, sat::LinearExpr& soft) {
    auto& cp = m.cp(); const int K=p.K,T=p.T; sat::LinearExpr hard;
    std::vector<int> L(K,1); for (auto* l : {&p.cons3,&p.cons3m}) for (auto& r : *l) if (r.singleRun) L[r.seq[0]]=std::max(L[r.seq[0]],(int)r.seq.size());
    auto endc=[&](int k,int r){ long long c=0; for(auto& u:p.cons3) if(u.singleRun&&u.seq[0]==k) c+=(long long)p.w.c3*std::max(0,(int)u.seq.size()-r); for(auto& u:p.cons3m) if(u.singleRun&&u.seq[0]==k) c+=(long long)p.w.c3m*std::max(0,(int)u.seq.size()-r); return c; };
    for (int i=0;i<p.S;i++) {
        std::map<std::pair<int,int>,sat::LinearExpr> node, next;   // (シフト, 連) -> その日の流れ
        for (int k=0;k<K;k++) if (m.mayBe(i,0,k)) node[{k,1}]=m.X(i,0,k);
        for (int j=0;j+1<T;j++) { next.clear(); std::map<int,sat::LinearExpr> in;
            for (auto& [st,e] : node) { sat::LinearExpr out; const auto [k,r]=st;
                for (int b=0;b<K;b++) if (m.mayBe(i,j+1,b)) { auto z=cp.NewBoolVar(); out+=z; next[{b, b==k?std::min(r+1,L[k]):1}]+=z; in[b]+=z;
                    long long c= b==k?0:endc(k,r); for(auto& u:p.cons3) if(!u.singleRun&&u.seq[0]==k&&u.seq[1]!=b) c+=p.w.c3; for(auto& u:p.cons3m) if(!u.singleRun&&u.seq[0]==k&&u.seq[1]!=b) c+=p.w.c3m; for(auto& u:p.cons3mn) if(u.seq[0]==k&&u.seq[1]==b) c+=p.w.c3mn; int h=0; for(auto& u:p.cons3n) if(u.seq[0]==k&&u.seq[1]==b) h++;
                    if (c) soft+=c*z; if (h) hard+=h*z; }
                cp.AddEquality(out,e); }
            for (auto& [b,e] : in) cp.AddEquality(e,m.X(i,j+1,b));
            node=next; }
        for (auto& [st,e] : node) if (long long c=endc(st.first,st.second)) soft+=c*e;
    }
    return hard;
}
static int solve(const MagiProblem& p, const std::vector<int>& base, const std::vector<int>& force, long long hcap, double secs, int workers, std::vector<int>& nb, double& lb) {
    magi_cpsat::Options o; o.workers = workers; o.force = force; o.maxSeconds = secs; if (getenv("PIN")) magi_cpsat::improve_detail::pinWindow(p, base, o.countMin, o.countMax);
    if (FLOW) o.families &= ~16u;
    magi_cpsat::Model m(p, hw); m.build(base, o); sat::LinearExpr obj=m.objective(), hc=m.hardCount();
    if (FLOW) { sat::LinearExpr sf; auto h=addFlow(p,m,sf); obj+=sf+hw.c3n*h; hc+=h; }
    m.cp().AddLessOrEqual(hc, hcap); m.cp().Minimize(obj);
    auto proto = m.cp().Build(); magi_cpsat::completeHint(proto, o, std::min(1.0, secs));
    sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, secs)));
    auto r = sat::SolveCpModel(proto, &env); lb = r.best_objective_bound();
    if (r.status() != sat::OPTIMAL && r.status() != sat::FEASIBLE) { fprintf(stderr,"status %d %s\n",(int)r.status(),r.solution_info().c_str()); return 0; }
    nb = m.boardFrom(r); return r.status() == sat::OPTIMAL ? 2 : 1;
}
static void line(const char* tag, const MagiProblem& p, const std::vector<int>& a, const std::vector<int>& b, int st, double lb) {
    long long h0,w0,h1,w1,x[kBreakdownCount],y[kBreakdownCount]; score(p,a,h0,w0,x); score(p,b,h1,w1,y);
    int d=0; std::set<int> who; for (size_t c=0;c<a.size();c++) if (a[c]!=b[c]) { d++; who.insert(c/p.T); }
    printf("%s st=%d hard %lld->%lld w %lld->%lld lb %.0f cells %d staff %d |", tag, st, h0,h1,w0,w1,lb,d,(int)who.size());
    for (int f=0;f<kBreakdownCount;f++) if (x[f]!=y[f]) printf(" %s %lld->%lld", kBreakdownNames[f], x[f], y[f]);
    if (d<=6) for (size_t c=0;c<a.size();c++) if (a[c]!=b[c]) { int i=c/p.T; printf(" [%d %d日 %d->%d 範囲 %d..%d / %d..%d 回数 %d %d]",i,(int)(c%p.T)+1,a[c],b[c],p.rangeLo[i*p.K+a[c]],p.rangeHi[i*p.K+a[c]],p.rangeLo[i*p.K+b[c]],p.rangeHi[i*p.K+b[c]],(int)std::count(a.begin()+i*p.T,a.begin()+(i+1)*p.T,a[c]),(int)std::count(a.begin()+i*p.T,a.begin()+(i+1)*p.T,b[c])); }
    printf("\n"); fflush(stdout);
}

int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base; if (argc<4 || !loadFlat(argv[1],p,base)) return 2;
    setPriority(p); setDayCap(p); FLOW=getenv("FLOW")&&flowable(p);
    std::string mode=argv[2]; double secs=atof(argv[3]); int W=argc>5?atoi(argv[5]):4;
    long long h0,w0,bd[kBreakdownCount]; score(p,base,h0,w0,bd);
    printf("start hard %lld w %lld |",h0,w0); for(int f=0;f<kBreakdownCount;f++) if(bd[f]) printf(" %s %lld",kBreakdownNames[f],bd[f]); printf("\n"); fflush(stdout);
    std::vector<int> nb; double lb;
    if (mode=="full") { int s=solve(p,base,{},h0,secs,W,nb,lb); if(s){ line("full",p,base,nb,s,lb); printf("SOL "); for(int v:nb) printf("%d ",v); printf("\n"); } else puts("none"); return 0; }
    if (mode=="floor") { MagiProblem q=p; memset((void*)&q.w,0,sizeof q.w); q.w.c3=q.w.c3m=1; int s=solve(q,base,{},h0,secs,W,nb,lb); if(s) line("floor",p,base,nb,s,lb - h0*0); 
        long long out[2], y[kBreakdownCount]; fullEvalParts(p,nb.data(),out,y); long long hardw=y[15]*hw.groupViol+y[10]*hw.covU+y[3]*hw.c3n+y[19]*hw.c3w+y[12]*hw.pref+y[20]*hw.extWish; printf("floor c3+c3m = %lld bound(minus hard) %.0f\n",y[2]+y[4],lb-hardw); return 0; }
    if (mode=="rowlb") { MagiProblem q=p; std::fill(q.need1.begin(),q.need1.end(),-1); std::fill(q.need2.begin(),q.need2.end(),-1); q.w.covO=q.w.fair=q.w.c42=q.w.c42s=q.w.c41=q.w.c41s=0;
        double tl=0; std::vector<int> all(base); for(int i=0;i<p.S;i++){ std::vector<int> force(base); for(int j=0;j<p.T;j++) force[(size_t)i*p.T+j]=-1; 
          long long x[kBreakdownCount],hh,a0; score(q,base,hh,a0,x); int s=solve(q,base,force,99,secs,W,nb,lb); if(!s) {puts("none");continue;} long long y[kBreakdownCount],a1; score(q,nb,hh,a1,y); std::string t="row "+std::to_string(i); line(t.c_str(),q,base,nb,s,lb); tl+=a0-lb; for(int j=0;j<p.T;j++) all[(size_t)i*p.T+j]=nb[(size_t)i*p.T+j]; }
        long long out[2],y[kBreakdownCount]; fullEvalParts(q,all.data(),out,y); printf("rows min soft %lld |",out[1]); for(int f=0;f<kBreakdownCount;f++) if(y[f]) printf(" %s %lld",kBreakdownNames[f],y[f]); printf(" sumgap %.0f\n",tl); return 0; }
    if (mode=="lns") { magi_cpsat::ImproveOptions io; io.maxSeconds=secs; io.threads=W; io.subSeconds=8; io.randomSeed=atoi(argv[4]); io.wideCohort=true; io.skipProven=true; auto r=magi_cpsat::improve(p,base,io,hw); line("lns",p,base,r.board,(int)r.accepted,0); printf("iters %d\nSOL",(int)r.iters); for(int v:r.board) printf(" %d",v); printf("\n"); return 0; }
    if (mode=="now") { magi_cpsat::ImproveOptions io; io.threads=W; io.subSeconds=3; io.skipProven=true; io.randomSeed=atoi(argv[4]); io.maxSeconds=secs; auto x=magi_cpsat::polishBoard(p,base,io,3,50,hw); line("now",p,base,x.board,(int)x.iters,0); return 0; }
    if (mode=="vns") { // 組の人数を 3→4→5 と上げ、W 本が 1 部分ずつ別々に解く。採れたら 3 人から
        auto t0=std::chrono::steady_clock::now(); auto el=[&]{return std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();};
        std::mutex mu; std::vector<int> best=base; long long bh=h0,bw=w0,ver=0; int solved=0,taken=0; int kk=3; size_t nx=0; std::vector<std::vector<int>> q; std::mt19937 rg(atoi(argv[4])); std::string tr;
        auto fill=[&]{ q.clear(); std::vector<int> c; std::function<void(int)> rec=[&](int s){ if((int)c.size()==kk){q.push_back(c);return;} for(int i=s;i<p.S;i++){c.push_back(i);rec(i+1);c.pop_back();} }; rec(0); std::shuffle(q.begin(),q.end(),rg); std::vector<long long> ld(p.S); for(int i=0;i<p.S;i++) ld[i]=magi_cpsat::improve_detail::rowLoad(p,best,i); auto sum=[&](auto&v){long long t=0;for(int i:v)t+=ld[i];return t;}; std::stable_sort(q.begin(),q.end(),[&](auto&a,auto&b){return sum(a)>sum(b);}); nx=0; }; fill();
        std::vector<std::thread> th; for (int t=0;t<W;t++) th.emplace_back([&]{ for(;;){ std::vector<int> cur,set; long long v,ch,cw; { std::lock_guard<std::mutex> g(mu); if(nx>=q.size()){ if(kk>=6) return; kk++; fill(); } set=q[nx++]; cur=best; v=ver; ch=bh; cw=bw; } const double left=secs-el(); if(left<0.2) return;
            std::vector<int> f(cur),nb; double lb; for(int i:set) for(int j=0;j<p.T;j++) f[(size_t)i*p.T+j]=-1; int s=solve(p,cur,f,ch,std::min(left,15.0),1,nb,lb); std::lock_guard<std::mutex> g(mu); solved++; if(!s) continue; long long h1,w1,y[kBreakdownCount]; score(p,nb,h1,w1,y);
            if((h1<bh||(h1==bh&&w1<bw))&&magi_cpsat::improve_detail::pinsKept(p,base,nb)){ best=nb;bh=h1;bw=w1;ver++;taken++; tr+=" "+std::to_string((int)el())+"s/"+std::to_string(set.size())+"人:"+std::to_string(w1); kk=3; fill(); } } }); for(auto&t:th) t.join();
        line("vns",p,base,best,solved,0); printf("  人数 %d まで 採用 %d%s\n",kk,taken,tr.c_str()); return 0; }
    if (mode=="draft") { // draft <全体の秒> <種> <threads> <1段目の秒>: 元の表から全員を一度に解き（FLOW の有無）、残りの秒で部分の解き直し
        double s1=atof(argv[6]); int seed=atoi(argv[4]); auto t0=std::chrono::steady_clock::now(); magi_cpsat::Options o; o.workers=W; o.randomSeed=seed; o.maxSeconds=s1; if (FLOW) o.families&=~16u;
        std::vector<int> cur=base; if (s1>0) { magi_cpsat::Model m(p,hw); m.build(base,o); sat::LinearExpr obj=m.objective(); if (FLOW) { sat::LinearExpr sf; auto h=addFlow(p,m,sf); obj+=sf+hw.c3n*h; } m.cp().Minimize(obj); auto proto=m.cp().Build(); sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o,s1))); auto r=sat::SolveCpModel(proto,&env); if (r.status()==sat::OPTIMAL||r.status()==sat::FEASIBLE) cur=m.boardFrom(r); }
        line("段1",p,base,cur,0,0); magi_cpsat::ImproveOptions io; io.threads=W; io.subSeconds=4; io.wideCohort=true; io.skipProven=true; io.randomSeed=seed; io.maxSeconds=secs-std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count(); auto x=magi_cpsat::improve(p,cur,io,hw); line("段2",p,base,x.board,0,0); if(getenv("OUT")){ FILE*f=fopen(getenv("OUT"),"w"); for(int v:x.board) fprintf(f,"%d ",v); fclose(f);} return 0; }
    if (mode=="ils") { // ils <secs> <seed> <threads> <kind> : 0=無作為に15%のマス 1=並びの重みを4倍で解いてから戻す 2=全部の族の重みを0.5〜2倍で揺らす 3=蹴らない
        int seed=atoi(argv[4]), kind=atoi(argv[6]); std::mt19937 r(seed*7919+kind); auto t0=std::chrono::steady_clock::now(); auto el=[&]{return std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();};
        std::vector<int> best=base; long long bh=h0,bw=w0; int round=0, wins=0; std::string tr;
        while (el()<secs-1) { round++; std::vector<int> cur=best; magi_cpsat::ImproveOptions io; io.threads=W; io.subSeconds=4; io.wideCohort=true; io.skipProven=true; io.randomSeed=r()%1000000;
            if (kind==0) { for(int i=0;i<p.S;i++) for(int j=0;j<p.T;j++) if(!wishLockedN(p,i,j) && r()%100<15) { auto& a=p.allowed[i]; int k=a[r()%a.size()]; if(!p.extBanned(i,j,k)) cur[(size_t)i*p.T+j]=k; } }
            else if (kind==1||kind==2) { MagiProblem q=p; if(kind==1){q.w.c3*=4;q.w.c3m*=4;} else { auto f=[&](auto& w){ w=std::max(1,(int)std::lround(w*std::pow(2.0,(r()%2001-1000.0)/1000.0))); }; f(q.w.c1);f(q.w.c3);f(q.w.c3m);f(q.w.c42);f(q.w.low);f(q.w.high);f(q.w.c3mn);f(q.w.fair);f(q.w.apt);f(q.w.c2);f(q.w.covO);f(q.w.weekly); }
                io.maxSeconds=std::min(15.0,secs-el()); cur=magi_cpsat::improve(q,cur,io,hw).board; }
            io.maxSeconds=std::min(30.0,secs-el()); if (io.maxSeconds<1) break; auto x=magi_cpsat::improve(p,cur,io,hw); long long h1,w1,y[kBreakdownCount]; score(p,x.board,h1,w1,y);
            if (h1<bh||(h1==bh&&w1<bw)) { best=x.board; bh=h1; bw=w1; wins++; tr+=" "+std::to_string((int)el())+"s:"+std::to_string(w1); } }
        std::string t="ils kind "+std::to_string(kind)+" seed "+std::to_string(seed)+" rounds "+std::to_string(round)+" wins "+std::to_string(wins)+tr; line(t.c_str(),p,base,best,0,0); printf("SOL"); for(int v:best) printf(" %d",v); printf("\n"); return 0; }
    int n=atoi(argv[4]); int part=argc>6?atoi(argv[6]):0, parts=argc>7?atoi(argv[7]):1;
    // 並びの違反がある職員を 1 人は含む組だけ
    std::vector<long long> v(p.S,0);
    std::vector<std::vector<int>> sets; std::vector<int> cur;
    std::function<void(int)> rec=[&](int s){ if((int)cur.size()==n){sets.push_back(cur);return;} for(int i=s;i<p.S;i++){cur.push_back(i);rec(i+1);cur.pop_back();} }; rec(0);
    if (argc>8 && (int)sets.size()>atoi(argv[8])) { std::mt19937 r(1); std::shuffle(sets.begin(),sets.end(),r); sets.resize(atoi(argv[8])); }
    int opt=0,imp=0,tot=0; 
    for (size_t q=part;q<sets.size();q+=parts) { std::vector<int> force(base); for(int i:sets[q]) for(int j=0;j<p.T;j++) force[(size_t)i*p.T+j]=-1;
        int s=solve(p,base,force,h0,secs,W,nb,lb); tot++; if(s==2) opt++; if(!s) continue; long long h1,w1,y[kBreakdownCount]; score(p,nb,h1,w1,y);
        if (h1<h0||(h1==h0&&w1<w0)) { imp++; std::string t="set"; for(int i:sets[q]) t+=" "+std::to_string(i); line(t.c_str(),p,base,nb,s,lb); } }
    printf("sets %d optimal %d improved %d\n",tot,opt,imp);
}
