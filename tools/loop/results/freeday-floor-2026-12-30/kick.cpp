// 残った窓ごとに: 不足0を条件に窓±2日を解いた盤面(B)から improve で解き直す / 同じ合計時間、元の盤面から improve（対照）。
#define KICK
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "ortools/sat/cp_model.h"
#include "ortools/sat/sat_parameters.pb.h"
#include <functional>
#include <mutex>
#include <thread>
#include <atomic>
#include <unordered_set>
#include <random>
#include <map>
#include <set>
#define private public
#include "magi_cpsat.h"
#undef private
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base;
    if (argc < 4 || !loadFlat(argv[1], p, base)) return 2;
    setPriority(p); setDayCap(p);
    const double sa = atof(argv[2]), sc = atof(argv[3]);
    magi_cpsat::HardW hw;
    auto score = [&](const std::vector<int>& b, long long& hard, long long& w, long long* bd) {
        long long out[2]; fullEvalParts(p, b.data(), out, bd); hard = out[0];
        w = out[1] + bd[15] * hw.groupViol + bd[10] * hw.covU + bd[3] * hw.c3n + bd[19] * hw.c3w + bd[12] * hw.pref + bd[20] * hw.extWish; };
    long long h0, w0, bd0[kBreakdownCount]; score(base, h0, w0, bd0);
    printf("START 必須%lld 重み%lld freeDay=%lld\n", h0, w0, bd0[22]);
    int n = 0;
    auto imp = [&](const std::vector<int>& s, double t, int seed) { magi_cpsat::ImproveOptions io; io.maxSeconds = t; io.threads = 4; io.randomSeed = seed; io.skipProven = true; io.wideCohort = true; return magi_cpsat::improve(p, s, io, hw); };
    for (const auto& c : p.consFreeDay) for (int i : p.members[(size_t)c.g]) for (size_t t = 0; t + 2 < c.wins.size(); t += 3) {
        const int a = c.wins[t], b = c.wins[t + 1], req = c.wins[t + 2];
        auto freeOf = [&](const std::vector<int>& bo) { int f = 0; for (int j = a; j <= b; j++) { int x = bo[(size_t)i * p.T + j]; if (x < 0 || !c.banned[(size_t)x]) f++; } return f; };
        if (freeOf(base) >= req) continue;
        std::vector<int> force(base); const int lo = std::max(0, a - 2), hi = std::min(p.T - 1, b + 2);
        for (int s = 0; s < p.S; s++) for (int j = lo; j <= hi; j++) force[(size_t)s * p.T + j] = -1;
        magi_cpsat::Options o; o.workers = 4; o.force = force; o.maxSeconds = sa;
        magi_cpsat::Model m(p, hw); m.build(base, o); m.cp().AddLessOrEqual(m.hardCount(), h0);
        sat::LinearExpr nb; for (int j = a; j <= b; j++) for (int k = 0; k < p.K; k++) if (c.banned[(size_t)k]) nb += m.X(i, j, k);
        m.cp().AddLessOrEqual(nb, b - a + 1 - req); m.cp().Minimize(m.objective());
        auto t0 = std::chrono::steady_clock::now();
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, sa)));
        auto r = sat::SolveCpModel(m.cp().Build(), &env);
        if (r.status() != sat::OPTIMAL && r.status() != sat::FEASIBLE) continue;
        const double used = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        n++;
        auto k = imp(m.boardFrom(r), sc, 100 + n), q = imp(base, sc + used, 100 + n);
        long long hk, wk, bk[kBreakdownCount], hq, wq, bq[kBreakdownCount]; score(k.board, hk, wk, bk); score(q.board, hq, wq, bq);
        printf("KICK %s %d %d-%d met=%d | kick 必須%lld 差%+lld fd%+lld | ctrl 必須%lld 差%+lld fd%+lld\n", argv[1], i, a + 1, b + 1, freeOf(k.board) >= req, hk, wk - w0, bk[22] - bd0[22], hq, wq - w0, bq[22] - bd0[22]);
        fflush(stdout);
    }
    return 0;
}
