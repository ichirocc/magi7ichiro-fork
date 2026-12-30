// 希望を 1 つだけ外し、前後 3 日の全員を解き直した得（外さない解き直しとの差）。2 人とも希望で固定の組に入る希望に印 P。consult <flat> <秒> <盤面> 0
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
    std::set<std::pair<int,int>> pairCell;
    for (int f = 0; f < 2; f++) { auto& L = f ? p.cons42s : p.cons42; auto& g = f ? p.ssk : p.sgrp; for (auto& c : L) for (int j = 0; j < T; j++) for (int a = 0; a < S; a++) for (int b = 0; b < S; b++)
        if (a != b && g[a] == c.g1 && g[b] == c.g2 && base[a*T+j] == c.s1 && base[b*T+j] == c.s2 && wishLockedN(p,a,j) && wishLockedN(p,b,j)) { pairCell.insert({a,j}); pairCell.insert({b,j}); } }
    std::vector<std::pair<int,int>> job; for (int j = 0; j < T; j++) job.push_back({-1, j}); for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) if (wishLockedN(p,i,j)) job.push_back({i,j});
    struct R { long long dw = 0, dh = 0; bool opt = false; std::string fam; }; std::vector<R> res(job.size()); std::atomic<size_t> nx{0};
    auto work = [&] { for (;;) { size_t q = nx++; if (q >= job.size()) return; const int a = job[q].first, j0 = job[q].second; MagiProblem p2 = p; if (a >= 0) p2.wish[a*T+j0] = -1;
        magi_cpsat::Options o; o.workers = 1; o.randomSeed = 1; o.fairFixedRef = true; o.force = base; for (int i = 0; i < S; i++) for (int j = std::max(0, j0-3); j <= std::min(T-1, j0+3); j++) o.force[i*T+j] = -1;
        magi_cpsat::improve_detail::pinWindow(p2, base, o.countMin, o.countMax);
        magi_cpsat::Model m(p2, hw); m.build(base, o); m.cp().AddLessOrEqual(m.hardCount(), s0.hard); m.cp().Minimize(m.objective()); auto pr = m.cp().Build(); magi_cpsat::completeHint(pr, o, 1.0);
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, secs))); auto r = sat::SolveCpModel(pr, &env); auto& z = res[q]; z.opt = r.status() == sat::OPTIMAL;
        if (z.opt || r.status() == sat::FEASIBLE) { auto nb = m.boardFrom(r); auto s = magi_cpsat::improve_detail::scoreOf(p2, hw, nb); auto b0 = magi_cpsat::improve_detail::scoreOf(p2, hw, base); if (magi_cpsat::improve_detail::better(s, b0)) { z.dw = s.w - b0.w; z.dh = s.hard - b0.hard; long long bd[kBreakdownCount], oo[2]; fullEvalParts(p2, nb.data(), oo, bd); for (int f = 0; f < kBreakdownCount; f++) if (bd[f] != bd0[f]) z.fam += std::string(" ") + kBreakdownNames[f] + (bd[f] > bd0[f] ? "+" : "") + std::to_string(bd[f]-bd0[f]); } } } };
    std::vector<std::thread> th; for (int i = 0; i < 4; i++) th.emplace_back(work); for (auto& t : th) t.join();
    std::vector<size_t> ord; int nopt = 0; for (size_t q = 0; q < job.size(); q++) { nopt += res[q].opt; if (q >= (size_t)T) ord.push_back(q); }
    auto net = [&](size_t q) { return res[q].dw - res[job[q].second].dw; };
    std::stable_sort(ord.begin(), ord.end(), [&](size_t a, size_t b) { return net(a) < net(b); });
    long long ctl = 0; for (int j = 0; j < T; j++) ctl = std::min(ctl, res[j].dw);
    printf("W=%lld wishes=%zu opt=%d/%zu controlBest=%lld\n", s0.w, ord.size(), nopt, job.size(), ctl);
    for (size_t k = 0; k < ord.size(); k++) { auto q = ord[k]; const bool P = pairCell.count(job[q]); if (k < 6 || P) printf("#%zu %s staff %d day %d wish %d net=%lld dH=%lld |%s\n", k + 1, P ? "P" : "-", job[q].first, job[q].second + 1, p.wish[job[q].first*T+job[q].second], net(q), res[q].dh, res[q].fam.c_str()); }
}
