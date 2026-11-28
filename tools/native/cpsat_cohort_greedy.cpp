// K 人の組の貪欲な解き直し（TOOL・出力不変）: 職員の行の違反量（rowLoad）の和が大きい組から順に、組の行だけを CP-SAT で解き、
//   良くなったらすぐ当てて並べ直す。全体の持ち時間で打ち切る。製品の最終盤面に「組の総当たり」を時間内でどれだけ当てられるかの見積もり（2026-11-28）。
//   cpsat_cohort_greedy <flat> [K=3] [持ち時間秒=30] [1組の上限秒=3] [workers=4] [書き出し先]
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include <set>
namespace sat = magi_cpsat::sat;

static void setPriority(MagiProblem& p) {
    p.w.low = p.w.c1 = p.w.high = p.w.c3mn = 200;
    p.w.c3 = p.w.c3m = p.w.c41 = p.w.c42 = p.w.c41s = p.w.c42s = p.w.gap = 20;
    p.w.weekly = 1; p.w.covO = p.w.fair = 50; p.w.apt = p.w.c2 = 20;
}

int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> cur;
    if (argc < 2 || !loadFlat(argv[1], p, cur)) return 2;
    const int K = argc > 2 ? atoi(argv[2]) : 3;
    const double budget = argc > 3 ? atof(argv[3]) : 30.0;
    const double cap = argc > 4 ? atof(argv[4]) : 3.0;
    const int workers = argc > 5 ? atoi(argv[5]) : 4;
    const char* outPath = argc > 6 ? argv[6] : nullptr;
    setPriority(p);
    const int S = p.S, T = p.T;
    magi_cpsat::HardW hw;
    auto score = [&](const std::vector<int>& b, long long& hard, long long& w) {
        long long out[2], bd[kBreakdownCount]; fullEvalParts(p, b.data(), out, bd);
        hard = out[0];
        w = out[1] + bd[15] * hw.groupViol + bd[10] * hw.covU + bd[3] * hw.c3n + bd[19] * hw.c3w + bd[12] * hw.pref + bd[20] * hw.extWish;
    };
    long long h, w; score(cur, h, w);
    const long long w0 = w;
    std::vector<std::vector<int>> all;
    { std::vector<int> idx((size_t)K); for (int i = 0; i < K; i++) idx[(size_t)i] = i;
      for (;;) { all.push_back(idx); int pos = K - 1; while (pos >= 0 && idx[(size_t)pos] == S - K + pos) pos--; if (pos < 0) break;
        idx[(size_t)pos]++; for (int q = pos + 1; q < K; q++) idx[(size_t)q] = idx[(size_t)(q - 1)] + 1; } }
    const auto t0 = std::chrono::steady_clock::now();
    auto elapsed = [&] { return std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); };
    std::set<std::vector<int>> proven;
    int tried = 0, applied = 0;
    printf("START %s K=%d 組=%zu 必須%lld 重み%lld\n", argv[1], K, all.size(), h, w);
    bool any = true;
    while (any && elapsed() < budget) {
        any = false;
        std::vector<long long> load((size_t)S); for (int i = 0; i < S; i++) load[i] = magi_cpsat::improve_detail::rowLoad(p, cur, i);
        std::vector<std::pair<long long, size_t>> order;
        for (size_t c = 0; c < all.size(); c++) { long long s = 0; for (int i : all[c]) s += load[i]; order.push_back({-s, c}); }
        std::stable_sort(order.begin(), order.end());
        for (auto& [negs, c] : order) {
            const double left = budget - elapsed();
            if (left <= 0.05) break;
            if (proven.count(all[c])) continue;
            std::vector<int> force(cur);
            for (int s : all[c]) for (int j = 0; j < T; j++) force[(size_t)s * T + j] = -1;
            magi_cpsat::Options o; o.workers = workers; o.force = force; o.maxSeconds = std::min(cap, left);
            magi_cpsat::Model m(p, hw);
            m.build(cur, o);
            m.cp().AddLessOrEqual(m.hardCount(), h);
            m.cp().Minimize(m.objective());
            auto proto = m.cp().Build();
            magi_cpsat::completeHint(proto, o, std::min(1.0, o.maxSeconds));
            sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, o.maxSeconds)));
            auto r = sat::SolveCpModel(proto, &env);
            tried++;
            const bool found = r.status() == sat::OPTIMAL || r.status() == sat::FEASIBLE;
            if (found) {
                auto nb = m.boardFrom(r); long long h1, w1; score(nb, h1, w1);
                if (h1 < h || (h1 == h && w1 < w)) {
                    cur = nb; h = h1; w = w1; applied++; proven.clear(); any = true;
                    printf("  %.1fs 組=[", elapsed()); for (size_t q = 0; q < all[c].size(); q++) printf("%s%d", q ? "," : "", all[c][q]);
                    printf("] 負荷%lld 必須%lld 重み%lld\n", -negs, h, w);
                    break;
                }
            }
            if (r.status() == sat::OPTIMAL) proven.insert(all[c]);
        }
    }
    printf("END 試した組=%d 当てた=%d 重み %lld→%lld (%.2f%%) %.1f秒\n", tried, applied, w0, w, 100.0 * (w - w0) / w0, elapsed());
    if (outPath) { FILE* f = fopen(outPath, "w"); if (f) { for (int i = 0; i < S; i++) { for (int j = 0; j < T; j++) fprintf(f, "%d ", cur[(size_t)i * T + j]); fprintf(f, "\n"); } fclose(f); } }
    return 0;
}
