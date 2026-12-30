// audit <flat> <mode> <sec> : full | minc41 | days(窓 ±r)
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
#include <random>
#include <algorithm>
#include <set>
namespace sat = magi_cpsat::sat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base;
    if (argc < 4 || !loadFlat(argv[1], p, base)) return 2;
    setPriority(p); setDayCap(p);
    const MagiProblem p0 = p;
    std::string mode = argv[2]; double secs = atof(argv[3]); int r0 = argc > 4 ? atoi(argv[4]) : 3;
    magi_cpsat::HardW hw;
    typedef std::vector<int> B;
    auto score = [&](const B& b, long long& hard, long long& w, long long* bd) {
        long long out[2]; fullEvalParts(p0, b.data(), out, bd); hard = out[0];
        w = out[1] + bd[15]*hw.groupViol + bd[10]*hw.covU + bd[3]*hw.c3n + bd[19]*hw.c3w + bd[12]*hw.pref + bd[20]*hw.extWish; };
    long long h0, w0, bd0[kBreakdownCount]; score(base, h0, w0, bd0);
    auto show = [&](const char* tag, const long long* bd, long long h, long long w) { printf("%s hard=%lld w=%lld", tag, h, w); for (int f = 0; f < kBreakdownCount; f++) if (bd[f]) printf(" %s:%lld", kBreakdownNames[f], bd[f]); puts(""); };
    auto run = [&](const MagiProblem& q, const B& force, double s, const char* tag) {
        magi_cpsat::Options o; o.workers = getenv("W") ? atoi(getenv("W")) : 4; if (!force.empty()) o.force = force; o.maxSeconds = s;
        if(!getenv("NOPIN")) magi_cpsat::improve_detail::pinWindow(p, base, o.countMin, o.countMax); magi_cpsat::Model m(q, hw); m.build(base, o);
        m.cp().AddLessOrEqual(m.hardCount(), h0); m.cp().Minimize(m.objective());
        auto proto = m.cp().Build(); magi_cpsat::completeHint(proto, o, std::min(1.0, s));
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, s)));
        auto r = sat::SolveCpModel(proto, &env);
        if (r.status() != sat::OPTIMAL && r.status() != sat::FEASIBLE) { printf("%s none\n", tag); return 0LL; }
        auto nb = m.boardFrom(r); long long h, w, bd[kBreakdownCount]; score(nb, h, w, bd);
        printf("%s %s bound=%.0f obj=%.0f gain=%lld ", tag, r.status() == sat::OPTIMAL ? "OPT" : "FEAS", r.best_objective_bound(), r.objective_value(), w0 - w); show("", bd, h, w); fflush(stdout);
        return w0 - w; };
    show("BASE", bd0, h0, w0);
    if (mode=="draft"||mode=="draft0") { MagiProblem q=p; auto& w=q.w; w.c2=w.c3=w.c3m=w.c3mn=w.c42=w.c42s=w.gap=w.covO=w.fair=w.apt=w.weekly=w.freeDay=w.allHands=0; if(mode=="draft0") w.c41=w.c41s=0;
        magi_cpsat::Options o; o.workers=4; o.maxSeconds=secs; magi_cpsat::Model m(q,hw); m.build(base,o); m.cp().AddLessOrEqual(m.hardCount(),h0); m.cp().Minimize(m.objective()); auto pr=m.cp().Build(); magi_cpsat::completeHint(pr,o,1.0); sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o,secs))); auto r=sat::SolveCpModel(pr,&env);
        if(r.status()!=sat::OPTIMAL&&r.status()!=sat::FEASIBLE){puts("none");return 1;} auto nb=m.boardFrom(r); long long h,w1,bd[kBreakdownCount]; score(nb,h,w1,bd); printf("%s bound=%.0f obj=%.0f ",r.status()==sat::OPTIMAL?"OPT":"FEAS",r.best_objective_bound(),r.objective_value()); show("END",bd,h,w1);
        printf("BOARD,x,x,x,"); for(int i=0;i<p.S;i++){ if(i)putchar('/'); for(int j=0;j<p.T;j++) printf(j?".%d":"%d",nb[(size_t)i*p.T+j]); } puts(""); return 0; }
    if (mode.rfind("chain",0)==0) {
        using clk=std::chrono::steady_clock; auto t0=clk::now(); auto el=[&]{return std::chrono::duration<double>(clk::now()-t0).count();};
        const B start=base; B cur=base; long long H=h0,W0=w0; const int S=p.S,T=p.T; const double total=secs, sub=r0; std::vector<std::vector<int>> fr; std::vector<std::string> nm;
        auto add=[&](const std::vector<char>& f,std::string n){ std::vector<int> v; for(size_t c=0;c<f.size();c++) if(f[c]) v.push_back((int)c); fr.push_back(v); nm.push_back(n); };
        if (mode=="chainW"||mode=="chainM") for(int a=0;a+15<=T+3;a+=4){ std::vector<char> f(S*T,0); for(int i=0;i<S;i++) for(int j=a;j<std::min(T,a+15);j++) f[i*T+j]=1; add(f,"W"+std::to_string(a+1)); }
        if (mode=="chainG") { std::set<std::vector<int>> seen; auto g=[&](const auto& rows,const std::vector<int>& grp){ for(auto&c:rows){ std::vector<int> m; for(int i=0;i<S;i++) if(grp[i]==c.g) m.push_back(i); if(!seen.insert(m).second) continue;
              for(int x=0;x<S;x++){ if(std::count(m.begin(),m.end(),x)) continue; std::vector<char> f(S*T,0); for(int i:m) for(int j=0;j<T;j++) f[i*T+j]=1; for(int j=0;j<T;j++) f[x*T+j]=1; add(f,"G"+std::to_string(c.g)+"+"+std::to_string(x)); } } }; g(p.cons41,p.sgrp); g(p.cons41s,p.ssk); }
        int workers=getenv("W")?atoi(getenv("W")):4;
        if (mode=="chainP") { magi_cpsat::ImproveOptions io; io.maxSeconds=total; io.threads=workers; io.randomSeed=5; io.subSeconds=3.0; auto r=magi_cpsat::polishBoard(p,start,io,3,50,hw); cur=r.board; }
        else { if(mode=="chainM"){ magi_cpsat::ImproveOptions io; io.maxSeconds=total/2; io.threads=workers; io.randomSeed=5; io.subSeconds=3.0; auto r=magi_cpsat::polishBoard(p,start,io,3,50,hw); cur=r.board; long long bd[kBreakdownCount]; score(cur,H,W0,bd); printf("half %lld at %.0fs\n",W0,el()); }
            size_t k=0, since=0; int n=0,opt=0; while(since<fr.size() && el()<total){ magi_cpsat::Options o; o.workers=workers; o.force=cur; for(int c:fr[k]) o.force[c]=-1; o.maxSeconds=std::min(sub,total-el()); if(o.maxSeconds<0.2) break;
              magi_cpsat::improve_detail::pinWindow(p,cur,o.countMin,o.countMax); magi_cpsat::Model m(p,hw); m.build(cur,o); m.cp().AddLessOrEqual(m.hardCount(),H); m.cp().Minimize(m.objective()); auto pr=m.cp().Build(); magi_cpsat::completeHint(pr,o,std::min(1.0,o.maxSeconds)); sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o,o.maxSeconds))); auto r=sat::SolveCpModel(pr,&env); n++; opt+=r.status()==sat::OPTIMAL; since++;
              if(r.status()==sat::OPTIMAL||r.status()==sat::FEASIBLE){ auto nb=m.boardFrom(r); long long h,w,bd[kBreakdownCount]; score(nb,h,w,bd); if((h<H||(h==H&&w<W0))&&magi_cpsat::improve_detail::pinsKept(p,start,nb)){ printf("  %.0fs %s %lld->%lld\n",el(),nm[k].c_str(),W0,w); cur=nb;H=h;W0=w;since=0; } }
              k=(k+1)%fr.size(); } printf("solved %d opt %d of %d kinds\n",n,opt,(int)fr.size()); }
        long long h,w,bd[kBreakdownCount]; score(cur,h,w,bd); printf("%s sec=%.0f gain=%lld ",mode.c_str(),el(),w0-w); show("END",bd,h,w); return 0; }
    if (mode == "full") run(p, {}, secs, "FULL");
    else if (mode == "minc41") { MagiProblem q = p; q.w.c41 = q.w.c41s = atoi(argv[4]); run(q, {}, secs, "MINC41"); }
    else {
        const int S = p.S, T = p.T; std::set<int> days;
        auto scan = [&](const auto& rows, const std::vector<int>& grp, const char* nm) { for (auto& c : rows) for (int j = 0; j < T; j++) {
            int z = 0; for (int i = 0; i < S; i++) if (grp[i] == c.g && base[(size_t)i*T+j] == c.s) z++;
            if (z < c.l || z > c.u) { days.insert(j); int wl = 0; for (int i = 0; i < S; i++) if (grp[i] == c.g && base[(size_t)i*T+j] == c.s && p.wish[(size_t)i*T+j] == c.s) wl++;
                printf("V %s g%d k%d [%d,%d] day%d z=%d wish=%d\n", nm, c.g, c.s, c.l, c.u, j+1, z, wl); } } };
        if (mode=="rand4") { std::set<std::vector<int>> grpset; auto a=[&](const auto& rows,const std::vector<int>& grp){for(auto&c:rows){std::vector<int> m;for(int i=0;i<S;i++)if(grp[i]==c.g)m.push_back(i);grpset.insert(m);}}; a(p.cons41,p.sgrp);a(p.cons41s,p.ssk);
            std::mt19937 rng(7); std::set<std::vector<int>> done; while((int)done.size()<14){ std::vector<int> v(S); for(int i=0;i<S;i++)v[i]=i; std::shuffle(v.begin(),v.end(),rng); v.resize(4); std::sort(v.begin(),v.end()); bool has=false; for(auto&m:grpset) if(std::includes(v.begin(),v.end(),m.begin(),m.end())) has=true; if(has||!done.insert(v).second) continue;
              B f(base); for(int i:v) for(int j=0;j<T;j++) f[(size_t)i*T+j]=-1; char t[32]; sprintf(t,"DAY_%d.%d.%d.%d",v[0],v[1],v[2],v[3]); run(p,f,secs,t);} return 0; }
        if (mode=="group") { std::set<std::vector<int>> seen; auto g=[&](const auto& rows,const std::vector<int>& grp){ for(auto& c:rows){ std::vector<int> mem; for(int i=0;i<S;i++) if(grp[i]==c.g) mem.push_back(i); if(!seen.insert(mem).second) continue;
              for (int x=-1;x<S;x++){ if(x>=0&&std::count(mem.begin(),mem.end(),x)) continue; if (x<0) continue; B f(base); for(int i:mem) for(int j=0;j<T;j++) f[(size_t)i*T+j]=-1; for(int j=0;j<T;j++) f[(size_t)x*T+j]=-1; char t[32]; sprintf(t,"DAY_g%d+%d(%d)",c.g,x,(int)mem.size()); run(p,f,secs,t);} } };
            g(p.cons41,p.sgrp); g(p.cons41s,p.ssk); return 0; }
        scan(p.cons41, p.sgrp, "c41"); scan(p.cons41s, p.ssk, "c41s");
        if (mode=="ctl") { std::set<int> c; for (int j=0;j<T;j++) if(!days.count(j)) c.insert(j); days=c; }
        for (int d : days) { B f(base); for (int i = 0; i < S; i++) for (int j = std::max(0,d-r0); j <= std::min(T-1,d+r0); j++) f[(size_t)i*T+j] = -1;
            char t[32]; sprintf(t, "DAY%d", d+1); if(mode=="price"){ MagiProblem q=p; q.w.c41=q.w.c41s=10000; run(q,f,secs,t);} else run(p, f, secs, t); }
    }
}
