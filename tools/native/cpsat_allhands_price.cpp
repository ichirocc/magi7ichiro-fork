// そろわない週ごとに、そろえる場合の代償を CP-SAT で出す（グループ全員×全日＋全職員×その週、その週のルールだけ 100 行足して解き、製品の重みで採点）
// cpsat_allhands_price <flat> <1 週の秒>  組み方は cpsat_cohort_sweep.cpp と同じ（-pthread）
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
using namespace magi_cpsat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base; if (argc < 3 || !loadFlat(argv[1], p, base)) return 2;
    setPriority(p); setDayCap(p); const double lim = atof(argv[2]); HardW hw;
    
    auto ev = [&](const std::vector<int>& b, long long* bd) { long long out[2]; fullEvalParts(p, b.data(), out, bd); return improve_detail::scoreOf(p, hw, b); };
    long long b0[kBreakdownCount], b1[kBreakdownCount]; auto s0 = ev(base, b0);
    const auto rule = p.consAllHands.at(0);
    for (size_t t = 0; t + 2 < rule.wins.size(); t += 3) {
        const auto& m = p.members[(size_t)rule.g]; int ok = 0;
        for (int j = rule.wins[t]; j <= rule.wins[t + 1]; j++) { bool al = true; for (int i : m) { int x = base[(size_t)i * p.T + j]; if (x < 0 || rule.banned[(size_t)x]) al = false; } ok += al; }
        if (ok >= rule.wins[t + 2]) continue;
        MagiProblem q = p; { auto one = rule; one.wins = {rule.wins[t], rule.wins[t + 1], rule.wins[t + 2]}; for (int c = 0; c < 100; c++) q.consAllHands.push_back(one); }
        Options o; o.workers = 4; o.fairFixedRef = true; o.force = base;
        for (int i : m) for (int j = 0; j < p.T; j++) o.force[(size_t)i * p.T + j] = -1;
        for (int i = 0; i < p.S; i++) for (int j = rule.wins[t]; j <= rule.wins[t + 1]; j++) o.force[(size_t)i * p.T + j] = -1;
        improve_detail::pinWindow(p, base, o.countMin, o.countMax);
        Model md(q, hw); md.build(base, o); md.cp().AddLessOrEqual(md.hardCount(), s0.hard); md.cp().Minimize(md.objective());
        auto proto = md.cp().Build(); completeHint(proto, o, 1.0);
        sat::Model env; env.Add(sat::NewSatParameters(params(o, lim)));
        auto r = sat::SolveCpModel(proto, &env); auto nb = md.boardFrom(r); auto s1 = ev(nb, b1);
        printf("  週%d-%d %s %.1fs 不足%lld→%lld 必須%lld→%lld 点%+lld |", rule.wins[t] + 1, rule.wins[t + 1] + 1, r.status() == sat::OPTIMAL ? "最適" : "途中", r.wall_time(), b0[23], b1[23], s0.hard, s1.hard, s1.w - s0.w);
        for (int f = 0; f < kBreakdownCount; f++) if (f != 23 && b1[f] != b0[f]) printf(" %s%+lld", kBreakdownNames[f], b1[f] - b0[f]);
        printf("\n"); fflush(stdout);
    }
}
