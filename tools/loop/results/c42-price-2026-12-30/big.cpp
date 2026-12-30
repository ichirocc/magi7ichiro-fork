// 5 人×1 か月: 残った組の 2 人＋3 人（A）と、組と関係ない無作為の 5 人（B）。big <flat> <秒> <盤面> <本数上限>
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
#include <set>
#include <thread>
namespace sat = magi_cpsat::sat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base; if (!loadFlat(argv[1], p, base)) return 2; setPriority(p); setDayCap(p);
    { std::vector<int> b; int v = 0; bool neg = false, any = false; for (const char* c = argv[3];; c++) { if (*c == '-') neg = true; else if (*c >= '0' && *c <= '9') { v = v * 10 + *c - '0'; any = true; } else { if (any) b.push_back(neg ? -v : v); v = 0; neg = any = false; if (!*c) break; } } if (b.size() != base.size()) return 3; base = b; }
    const double secs = atof(argv[2]); const size_t cap = atoi(argv[4]); const int S = p.S, T = p.T; magi_cpsat::HardW hw;
    const auto s0 = magi_cpsat::improve_detail::scoreOf(p, hw, base); long long bd0[kBreakdownCount], o0[2]; fullEvalParts(p, base.data(), o0, bd0);
    std::set<std::pair<int,int>> ps;
    for (int f = 0; f < 2; f++) { auto& L = f ? p.cons42s : p.cons42; auto& g = f ? p.ssk : p.sgrp; for (auto& c : L) for (int j = 0; j < T; j++) for (int a = 0; a < S; a++) for (int b = 0; b < S; b++)
        if (a != b && g[a] == c.g1 && g[b] == c.g2 && base[a*T+j] == c.s1 && base[b*T+j] == c.s2 && !(wishLockedN(p,a,j) && wishLockedN(p,b,j))) ps.insert({std::min(a,b), std::max(a,b)}); }
    std::mt19937 rng(11); std::set<std::vector<int>> A, all; std::vector<int> x(5);
    for (int m = 0; m < (1 << S); m++) if (__builtin_popcount(m) == 5) { std::vector<int> v; for (int i = 0; i < S; i++) if (m >> i & 1) v.push_back(i); all.insert(v); for (auto& q : ps) if ((m >> q.first & 1) && (m >> q.second & 1)) A.insert(v); }
    std::vector<std::pair<char, std::vector<int>>> job; std::vector<std::vector<int>> va(A.begin(), A.end()), vb(all.begin(), all.end());
    std::vector<std::vector<int>> vn; for (auto& v : vb) if (!A.count(v)) vn.push_back(v);
    std::shuffle(va.begin(), va.end(), rng); std::shuffle(vn.begin(), vn.end(), rng);
    for (size_t i = 0; i < cap; i++) { if (i < va.size()) job.push_back({'A', va[i]}); if (i < vn.size()) job.push_back({'B', vn[i]}); }
    std::mutex mu; std::atomic<size_t> nx{0}; int n[2] = {}, opt[2] = {}, imp[2] = {}; long long best[2] = {};
    auto work = [&] { for (;;) { size_t q = nx++; if (q >= job.size()) return; const int t = job[q].first == 'B';
        magi_cpsat::Options o; o.workers = 1; o.randomSeed = q + 1; o.force = base; for (int i : job[q].second) for (int j = 0; j < T; j++) o.force[i*T+j] = -1;
        magi_cpsat::improve_detail::pinWindow(p, base, o.countMin, o.countMax);
        magi_cpsat::Model m(p, hw); m.build(base, o); m.cp().AddLessOrEqual(m.hardCount(), s0.hard); m.cp().Minimize(m.objective()); auto pr = m.cp().Build(); magi_cpsat::completeHint(pr, o, 1.0);
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, secs))); auto r = sat::SolveCpModel(pr, &env);
        std::lock_guard<std::mutex> g(mu); n[t]++; if (r.status() == sat::OPTIMAL) opt[t]++;
        if (r.status() == sat::OPTIMAL || r.status() == sat::FEASIBLE) { auto nb = m.boardFrom(r); auto s = magi_cpsat::improve_detail::scoreOf(p, hw, nb);
            if (magi_cpsat::improve_detail::better(s, s0) && magi_cpsat::improve_detail::pinsKept(p, base, nb)) { imp[t]++; best[t] = std::min(best[t], s.w - s0.w); long long bd[kBreakdownCount], oo[2]; fullEvalParts(p, nb.data(), oo, bd);
                printf("%c %lld |", job[q].first, s.w - s0.w); for (int i : job[q].second) printf(" %d", i); printf(" |"); for (int f = 0; f < kBreakdownCount; f++) if (bd[f] != bd0[f]) printf(" %s%+lld", kBreakdownNames[f], bd[f] - bd0[f]); printf("\n"); fflush(stdout); } } } };
    std::vector<std::thread> th; for (int i = 0; i < 4; i++) th.emplace_back(work); for (auto& t : th) t.join();
    printf("W=%lld A pool=%zu", s0.w, A.size()); for (int t = 0; t < 2; t++) printf(" | %c n=%d opt=%d improve=%d best=%lld", "AB"[t], n[t], opt[t], imp[t], best[t]); printf("\n");
}
