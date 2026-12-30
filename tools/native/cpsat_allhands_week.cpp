// 全員がそろう日: そろわない週ごとに「グループ全員×全日＋全職員×その週」を CP-SAT で解き、残りの時間は今の解き直し。今の解き直しだけと比べる。
// cpsat_allhands_week <flat> <秒> <1 週の上限秒> <乱数>...  組み方は cpsat_cohort_sweep.cpp と同じ（-pthread）
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
using namespace magi_cpsat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base; if (argc < 5 || !loadFlat(argv[1], p, base)) return 2;
    setPriority(p); setDayCap(p);
    const double secs = atof(argv[2]), sub = atof(argv[3]); HardW hw;
    auto show = [&](const char* t, const std::vector<int>& b) {
        long long out[2], bd[kBreakdownCount]; fullEvalParts(p, b.data(), out, bd);
        auto s = improve_detail::scoreOf(p, hw, b); printf("%s %lld/%lld/%lld\n", t, s.hard, s.w, bd[23]); fflush(stdout);
    };
    show("BASE", base);
    auto plain = [&](const std::vector<int>& from, double t, int seed) {
        ImproveOptions io; io.maxSeconds = t; io.threads = 4; io.randomSeed = seed; return polishBoard(p, from, io, 3, 50, hw).board; };
    for (int a = 4; a < argc; a++) {
        const int seed = atoi(argv[a]);
        show("PLAIN", plain(base, secs, seed));
        const auto t0 = std::chrono::steady_clock::now();
        auto el = [&] { return std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); };
        std::vector<int> best = base; auto bs = improve_detail::scoreOf(p, hw, best);
        for (const auto& c : p.consAllHands) for (size_t t = 0; t + 2 < c.wins.size(); t += 3) {
            const auto& m = p.members[(size_t)c.g]; int ok = 0;
            for (int j = c.wins[t]; j <= c.wins[t + 1]; j++) { bool al = true; for (int i : m) { int x = best[(size_t)i * p.T + j]; if (x < 0 || c.banned[(size_t)x]) al = false; } ok += al; }
            if (ok >= c.wins[t + 2] || el() > secs * 0.7) continue;
            Options o; o.workers = 4; o.randomSeed = seed; o.fairFixedRef = true; o.force = best;
            for (int i : m) for (int j = 0; j < p.T; j++) o.force[(size_t)i * p.T + j] = -1;
            for (int i = 0; i < p.S; i++) for (int j = c.wins[t]; j <= c.wins[t + 1]; j++) o.force[(size_t)i * p.T + j] = -1;
            improve_detail::pinWindow(p, best, o.countMin, o.countMax);
            Model md(p, hw); md.build(best, o); md.cp().AddLessOrEqual(md.hardCount(), bs.hard); md.cp().Minimize(md.objective());
            auto proto = md.cp().Build(); const double lim = std::min(sub, secs - el()); completeHint(proto, o, 1.0);
            sat::Model env; env.Add(sat::NewSatParameters(params(o, lim))); double b = el();
            auto r = sat::SolveCpModel(proto, &env); auto was = bs;
            if (r.status() == sat::OPTIMAL || r.status() == sat::FEASIBLE) { auto nb = md.boardFrom(r); auto ns = improve_detail::scoreOf(p, hw, nb);
                if (improve_detail::better(ns, bs) && improve_detail::pinsKept(p, base, nb)) { best = nb; bs = ns; } }
            printf("  週%d-%d %s %.1fs %lld→%lld 下限%.0f\n", c.wins[t] + 1, c.wins[t + 1] + 1, r.status() == sat::OPTIMAL ? "最適" : "途中", el() - b, was.w, bs.w, r.best_objective_bound());
        }
        show(" 週だけ", best);
        if (secs - el() > 1) best = plain(best, secs - el(), seed);
        show("WEEK", best);
    }
}
