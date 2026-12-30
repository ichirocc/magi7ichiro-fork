// 残った c42/c42s の組ごとに「その組を崩した表」の最安を CP-SAT で解く。c42probe <flat> <秒/部分> [盤面 "a.b.c/..."]
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include <algorithm>
#include <functional>
#include <map>
#include <optional>
#include <random>
#include <set>
#include <string>
#include <thread>
#include <unordered_set>
#include <mutex>
#include <atomic>
#define private public
#include "magi_cpsat.h"
#undef private
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base;
    if (argc < 3 || !loadFlat(argv[1], p, base)) return 2;
    setPriority(p); setDayCap(p);
    if (argc > 3) { std::vector<int> b; int v = 0; bool neg = false, any = false;
        for (const char* c = argv[3];; c++) { if (*c == '-') neg = true; else if (*c >= '0' && *c <= '9') { v = v * 10 + *c - '0'; any = true; } else { if (any) b.push_back(neg ? -v : v); v = 0; neg = any = false; if (!*c) break; } }
        if (b.size() != base.size()) { printf("bad board %zu\n", b.size()); return 3; } base = b; }
    const double secs = atof(argv[2]); const int S = p.S, T = p.T; magi_cpsat::HardW hw;
    auto score = [&](const std::vector<int>& b, long long& hard, long long& w, long long* bd) {
        long long out[2]; fullEvalParts(p, b.data(), out, bd); hard = out[0];
        w = out[1] + bd[15] * hw.groupViol + bd[10] * hw.covU + bd[3] * hw.c3n + bd[19] * hw.c3w + bd[12] * hw.pref + bd[20] * hw.extWish; };
    long long h0, w0, bd0[kBreakdownCount]; score(base, h0, w0, bd0);
    printf("START hard=%lld W=%lld c42=%lld c42s=%lld\n", h0, w0, bd0[7], bd0[9]);
    struct P { int fam, r, a, b, j, s1, s2; }; std::vector<P> ps;
    for (int fam = 0; fam < 2; fam++) { auto& L = fam ? p.cons42s : p.cons42; auto& g = fam ? p.ssk : p.sgrp;
        for (size_t r = 0; r < L.size(); r++) { auto& c = L[r]; const bool same = c.g1 == c.g2 && c.s1 == c.s2;
            for (int j = 0; j < T; j++) for (int a = 0; a < S; a++) if (g[a] == c.g1 && base[a * T + j] == c.s1)
                for (int b = same ? a + 1 : 0; b < S; b++) if (b != a && g[b] == c.g2 && base[b * T + j] == c.s2) ps.push_back({fam, (int)r, a, b, j, c.s1, c.s2}); } }
    std::mt19937 rng(7);
    // 戻り: 状態と新しい表。brk なら組を崩す制約つき。
    auto solve = [&](const std::vector<int>& force, const P* brk, long long& h, long long& w, long long* bd) -> int {
        magi_cpsat::Options o; o.workers = 4; o.force = force; o.maxSeconds = secs; o.fairFixedRef = true;
        magi_cpsat::improve_detail::pinWindow(p, base, o.countMin, o.countMax); magi_cpsat::Model m(p, hw); m.build(base, o);
        m.cp().AddLessOrEqual(m.hardCount(), h0);
        if (brk) m.cp().AddLessOrEqual(m.X(brk->a, brk->j, brk->s1) + m.X(brk->b, brk->j, brk->s2), 1);
        m.cp().Minimize(m.objective());
        auto proto = m.cp().Build(); if (!brk) magi_cpsat::completeHint(proto, o, 1.0);
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, secs)));
        auto r = sat::SolveCpModel(proto, &env);
        if (r.status() == sat::OPTIMAL || r.status() == sat::FEASIBLE) { auto nb = m.boardFrom(r); score(nb, h, w, bd); return r.status() == sat::OPTIMAL ? 1 : 2; }
        return r.status() == sat::INFEASIBLE ? 0 : 3; };
    const char* SN[] = {"INFEAS", "OPT", "FEAS", "UNK"};
    for (auto& q : ps) {
        auto cell = [&](int i, int s) { const int c = i * T + q.j; int n = 0; for (int k : p.allowed[i]) if (k != s && !(p.capBan.size() && p.capBan[c * p.K + k]) && !p.extWishBanned(i, q.j, k)) n++;
            return wishLockedN(p, i, q.j) ? std::string("LOCK") : std::to_string(n); };
        printf("PAIR fam=%s rule=%d day=%d staff=%d/%d shift=%d/%d free=%s/%s\n", q.fam ? "c42s" : "c42", q.r, q.j + 1, q.a, q.b, q.s1, q.s2, cell(q.a, q.s1).c_str(), cell(q.b, q.s2).c_str());
        const bool la = wishLockedN(p, q.a, q.j), lb = wishLockedN(p, q.b, q.j);
        if (la && lb) { printf("  BOTHLOCK\n"); continue; }
        auto show = [&](const std::string& n, int st, long long h, long long w, long long* bd) {
            printf("  BREAK %s %s", n.c_str(), SN[st]);
            if (st == 1 || st == 2) { printf(" dH=%lld dW=%lld |", h - h0, w - w0); for (int x = 0; x < kBreakdownCount; x++) if (bd[x] != bd0[x]) printf(" %s%+lld", kBreakdownNames[x], bd[x] - bd0[x]); }
            printf("\n"); fflush(stdout); };
        // 手作りの近傍: 片方 a と第三者 c を j 日と別の 0〜2 日で入れ替える（全列挙・必須が増えず組が崩れる手の最安）
        long long bestW[3] = {1LL << 40, 1LL << 40, 1LL << 40}; std::vector<int> t(base); long long bd[kBreakdownCount], h, w; long long nmv = 0;
        for (int side = 0; side < 2; side++) { const int a = side ? q.b : q.a, sh = side ? q.s2 : q.s1; if (side ? lb : la) continue;
            for (int c = 0; c < S; c++) if (c != a) { auto ok = [&](int d) { const int x = base[a * T + d], y = base[c * T + d]; if (wishLockedN(p, a, d) || wishLockedN(p, c, d)) return false;
                    auto may = [&](int i, int k) { if (std::find(p.allowed[i].begin(), p.allowed[i].end(), k) == p.allowed[i].end()) return false; const int cc = i * T + d; return !(p.capBan.size() && p.capBan[cc * p.K + k]) && !p.extWishBanned(i, d, k); };
                    return x != y && may(a, y) && may(c, x); };
                if (base[c * T + q.j] == sh || !ok(q.j)) continue;
                auto sw = [&](int d) { std::swap(t[a * T + d], t[c * T + d]); };
                auto ev = [&](int n) { nmv++; score(t, h, w, bd); if (h <= h0 && magi_cpsat::improve_detail::pinsKept(p, base, t) && t[q.a * T + q.j] * 1000 + t[q.b * T + q.j] != q.s1 * 1000 + q.s2) bestW[n] = std::min(bestW[n], w - w0); };
                sw(q.j); ev(0);
                std::vector<int> ds; for (int d = 0; d < T; d++) if (d != q.j && ok(d)) ds.push_back(d);
                for (size_t x = 0; x < ds.size(); x++) { sw(ds[x]); ev(1); for (size_t y = x + 1; y < ds.size(); y++) { sw(ds[y]); ev(2); sw(ds[y]); } sw(ds[x]); }
                sw(q.j); } }
        printf("  SWAP 1day=%lld 2day=%lld 3day=%lld (n=%lld)\n", bestW[0], bestW[1], bestW[2], nmv);
        for (int kind = 0; kind < 2; kind++) { std::vector<int> f(base); int R = kind ? 3 : 0; for (int i = 0; i < S; i++) for (int d = std::max(0, q.j - R); d <= std::min(T - 1, q.j + R); d++) f[i * T + d] = -1;
            int st = solve(f, &q, h, w, bd); show(kind ? "win7" : "day", st, h, w, bd); }
        for (int c = 0; c < S; c++) if (c != q.a && c != q.b) { std::vector<int> f(base); for (int i : {q.a, q.b, c}) for (int d = 0; d < T; d++) f[i * T + d] = -1;
            int st = solve(f, &q, h, w, bd); show("row3:" + std::to_string(c), st, h, w, bd); }
    }
    { std::vector<int> t(base); long long h, w, bd[kBreakdownCount], best = 0; int cnt = 0, B[4] = {}; std::string fb;
      auto may = [&](int i, int d, int k) { if (std::find(p.allowed[i].begin(), p.allowed[i].end(), k) == p.allowed[i].end()) return false; const int cc = i * T + d; return !(p.capBan.size() && p.capBan[cc * p.K + k]) && !p.extWishBanned(i, d, k); };
      for (int a = 0; a < S; a++) for (int c = a + 1; c < S; c++) { std::vector<int> ds; for (int d = 0; d < T; d++) { const int x = base[a * T + d], y = base[c * T + d]; if (x != y && !wishLockedN(p, a, d) && !wishLockedN(p, c, d) && may(a, d, y) && may(c, d, x)) ds.push_back(d); }
        auto sw = [&](int d) { std::swap(t[a * T + d], t[c * T + d]); };
        auto ev = [&](int d, int e) { score(t, h, w, bd); if (h <= h0 && w < w0 && magi_cpsat::improve_detail::pinsKept(p, base, t)) { cnt++; if (w - w0 < best) { best = w - w0; B[0] = a; B[1] = c; B[2] = d + 1; B[3] = e + 1; fb = ""; for (int x = 0; x < kBreakdownCount; x++) if (bd[x] != bd0[x]) fb += std::string(" ") + kBreakdownNames[x] + ":" + std::to_string(bd[x] - bd0[x]); } } };
        for (size_t x = 0; x < ds.size(); x++) { sw(ds[x]); ev(ds[x], -1); for (size_t y = x + 1; y < ds.size(); y++) { sw(ds[y]); ev(ds[x], ds[y]); sw(ds[y]); } sw(ds[x]); } }
      printf("ALL2 improving=%d best=%lld staff %d/%d day %d/%d%s\n", cnt, best, B[0], B[1], B[2], B[3], fb.c_str()); }
    { // 必須を増やさない範囲での c42+c42s の最小（ほかの点は無視）
        MagiProblem p2 = p; p2.w = {}; p2.w.c1=p2.w.c2=p2.w.c3=p2.w.c3m=p2.w.c3mn=p2.w.c41=p2.w.c41s=p2.w.covO=p2.w.low=p2.w.high=p2.w.apt=p2.w.fair=p2.w.weekly=p2.w.gap=p2.w.freeDay=p2.w.allHands=0; p2.w.c42=p2.w.c42s=1;
        magi_cpsat::HardW z{}; magi_cpsat::Options o; o.workers = 4; o.maxSeconds = 20; o.fairFixedRef = true; o.families = 8u | 16u | 32u | 256u;
        magi_cpsat::Model m(p2, z); m.build(base, o); m.cp().AddLessOrEqual(m.hardCount(), h0);
        sat::LinearExpr e = m.objective() - 0; m.cp().Minimize(e - 0);
        auto proto = m.cp().Build(); sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, 20))); auto r = sat::SolveCpModel(proto, &env);
        if (r.status() == sat::OPTIMAL || r.status() == sat::FEASIBLE) { auto nb = m.boardFrom(r); long long h, w, bd[kBreakdownCount]; score(nb, h, w, bd); printf("FLOOR %s c42=%lld c42s=%lld hard=%lld\n", SN[r.status() == sat::OPTIMAL ? 1 : 2], bd[7], bd[9], h); }
    }
    return 0;
}
