// gap_probe <flat> <board> <win秒> <全体秒> : 出来上がった表の gap 1 件ずつに、gap 合計を 1 以上減らす最安の手を解く
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base;
    if (argc < 5 || !loadFlat(argv[1], p, base)) return 2;
    setPriority(p); setDayCap(p);
    base.clear(); { std::string s = argv[2]; for (char& c : s) if (c == '/' || c == '.') c = ' '; std::stringstream ss(s); int v; while (ss >> v) base.push_back(v); }
    if ((int)base.size() != p.S * p.T) return 3;
    const double ws = atof(argv[3]), fs = atof(argv[4]);
    magi_cpsat::HardW hw; const int S = p.S, T = p.T;
    auto score = [&](const std::vector<int>& b, long long& h, long long& w, long long* bd) {
        long long out[2]; fullEvalParts(p, b.data(), out, bd); h = out[0];
        w = out[1] + bd[15]*hw.groupViol + bd[10]*hw.covU + bd[3]*hw.c3n + bd[19]*hw.c3w + bd[12]*hw.pref + bd[20]*hw.extWish; };
    long long h0, w0, bd0[kBreakdownCount]; score(base, h0, w0, bd0);
    int gi = -1; for (int f = 0; f < kBreakdownCount; f++) if (std::string(kBreakdownNames[f]) == "gap") gi = f;
    const long long g0 = bd0[gi];
    printf("BASE 必須 %lld 重み %lld gap %lld |", h0, w0, g0); for (int f = 0; f < kBreakdownCount; f++) if (bd0[f]) printf(" %s %lld", kBreakdownNames[f], bd0[f]); printf("\n");
    std::vector<int> mn, mx; magi_cpsat::countWindowKeepingRange(p, base, mn, mx);
    std::vector<int> hint = base;
    auto solve = [&](const char* tag, const std::vector<int>& force, long long cap, double secs) {
        magi_cpsat::Options o; o.workers = 4; o.force = force; o.maxSeconds = secs; if (!getenv("NOWIN")) { o.countMin = mn; o.countMax = mx; }
        magi_cpsat::Model m(p, hw); m.build(hint, o);
        m.cp().AddLessOrEqual(m.hardCount(), h0); if (getenv("NOWIN")) {} if (cap >= 0) m.cp().AddLessOrEqual(m.gapSum, cap); if (getenv("MING")) m.cp().Minimize(m.gapSum); else m.cp().Minimize(m.objective());
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, secs)));
        auto r = sat::SolveCpModel(m.cp().Build(), &env);
        printf("%s gap<=%lld %s %.0fs", tag, cap, r.status()==sat::OPTIMAL?"最適":r.status()==sat::FEASIBLE?"可能解":r.status()==sat::INFEASIBLE?"解なし":"時間切れ", r.wall_time());
        if (r.status()==sat::OPTIMAL || r.status()==sat::FEASIBLE) {
            auto nb = m.boardFrom(r); long long h1, w1, bd1[kBreakdownCount]; score(nb, h1, w1, bd1);
            int ch = 0; std::vector<char> st(S), dy(T); for (int c = 0; c < S*T; c++) if (nb[c] != base[c]) { ch++; st[c/T]=1; dy[c%T]=1; }
            printf(" 差 %+lld 下限差 %+lld 必須 %lld 変更%dマス%d人%d日 |", w1-w0, std::llround(r.best_objective_bound())-w0, h1, ch, (int)std::count(st.begin(),st.end(),1), (int)std::count(dy.begin(),dy.end(),1));
            for (int f = 0; f < kBreakdownCount; f++) if (bd1[f] != bd0[f]) printf(" %s %+lld", kBreakdownNames[f], bd1[f]-bd0[f]);
        }
        if (getenv("MING")) printf(" 最小gap下限 %.1f", r.best_objective_bound()); printf("\n"); fflush(stdout);
    };
    std::vector<int> freeAll((size_t)S*T, -1);
    if (getenv("ROW")) {
        // 職員ごとの下限: その人の行だけ自由・人員は見ない。必須（担当・希望・禁止の並び）を最小に保ったうえで gap を最小化
        for (int strict = 0; strict < 2; strict++) { long long sum = 0; printf("行 %s:", strict ? "回数の上下限も守る" : "希望と禁止の並びだけ");
            for (int i = 0; i < S; i++) {
                magi_cpsat::Options o; o.workers = 4; o.force = base; o.maxSeconds = 10; o.families = 16u | 32u | 1024u;
                for (int q = 0; q < T; q++) o.force[(size_t)i*T+q] = -1;
                if (strict) { o.countMin.assign((size_t)S*p.K, -1); o.countMax = o.countMin;
                    for (int k = 0; k < p.K; k++) { size_t c = (size_t)i*p.K+k; if (p.rangeLo[c] != INT32_MIN && p.cd(i,k)) o.countMin[c] = p.rangeLo[c]; if (p.rangeHi[c] != INT32_MAX) o.countMax[c] = p.rangeHi[c]; } }
                magi_cpsat::Model m(p, hw); m.build(base, o); m.cp().Minimize(m.hardCount() * 1000 + m.gapSum);
                sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, 10)));
                auto r = sat::SolveCpModel(m.cp().Build(), &env);
                if (r.status() != sat::OPTIMAL) { printf(" 職員%d=%s", i, r.status()==sat::INFEASIBLE ? "回数が両立しない" : "未決"); continue; }
                auto nb = m.boardFrom(r); long long g = 0; for (const auto& c : p.consGap) if (p.c1On(i, c.si)) { long long x = gapDeficitN(&nb[(size_t)i*T], T, c.si, c.days); g += x; if (x) printf(" 職員%d(si%d)=%lld", i, c.si, x); }
                sum += g; }
            printf(" 合計 %lld\n", sum); fflush(stdout); }
        return 0; }
    if (getenv("MING")) { solve("最小gap", freeAll, g0, fs); return 0; }
    if (ws > 0) for (const auto& c : p.consGap) for (int i = 0; i < S; i++) {
        if (!p.c1On(i, c.si)) continue;
        const int* row = &base[(size_t)i*T]; int ps = -1, pe = -1;
        for (int j = 0; j < T; ) {
            if (row[j] != c.si) { j++; continue; }
            int s = j; while (j < T && row[j] == c.si) j++; int e = j-1;
            if (pe >= 0 && s - pe < c.days) {
                bool lk = true; for (int q = ps; q <= pe; q++) if (p.wish[(size_t)i*T+q] < 0) lk = false;
                bool lk2 = true; for (int q = s; q <= e; q++) if (p.wish[(size_t)i*T+q] < 0) lk2 = false;
                int a = std::max(0, ps-3), b = std::min(T-1, e+3); std::vector<int> force(base);
                for (int ii = 0; ii < S; ii++) for (int q = a; q <= b; q++) force[(size_t)ii*T+q] = -1;
                char tag[160]; snprintf(tag, 160, "件 si%d n%d 職員%d [%d-%d][%d-%d] 不足%d 希望固定%d%d 窓%d-%d", c.si, c.days, i, ps+1, pe+1, s+1, e+1, c.days-(s-pe), lk, lk2, a+1, b+1);
                solve(tag, force, g0-1, ws);
            }
            ps = s; pe = e;
        }
    }
    if (const char* e = getenv("WIN")) { std::string t = e; for (char& c : t) if (c == ',') c = ' '; std::stringstream ss(t); std::string q; while (ss >> q) { int a, b; sscanf(q.c_str(), "%d-%d", &a, &b);
        std::vector<int> force(base); for (int ii = 0; ii < S; ii++) for (int d = a-1; d < b; d++) force[(size_t)ii*T+d] = -1; solve(("窓 "+q).c_str(), force, g0-1, 90); } }
    if (fs > 0) { solve("全体 制限なし", freeAll, -1, fs);
        if (g0 > 0) { if (g0/2 < g0-1) solve("全体", freeAll, g0/2, fs); if (g0/2 > 0) solve("全体", freeAll, 0, fs); } }
}
