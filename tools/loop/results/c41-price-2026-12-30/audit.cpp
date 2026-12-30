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
