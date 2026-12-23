// 出来上がった盤面の磨き直し（製品の magi_cpsat::polishBoard＝3 人の組×全日と窓）を、入力 1 件に本物の CP-SAT で動かす（TOOL）。
//   改善した時刻と重み、解いた部分の数（最適まで解けた数）、持ち時間どおりに終わったかを見る。
//   cpsat_cohort_greedy <flat> [K=3] [持ち時間秒=30] [1 部分の上限秒=3] [workers=4] [書き出し先（無ければ -）] [窓の割合 %=50] [種=1]
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"

static void setPriority(MagiProblem& p) {
    p.w.low = p.w.c1 = p.w.high = p.w.c3mn = 200;
    p.w.c3 = p.w.c3m = p.w.c41 = p.w.c42 = p.w.c41s = p.w.c42s = p.w.gap = 20;
    p.w.weekly = 1; p.w.covO = p.w.fair = 50; p.w.apt = p.w.c2 = 20;
}

int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> cur;
    if (argc < 2 || !loadFlat(argv[1], p, cur)) return 2;
    setPriority(p);
    const int K = argc > 2 ? atoi(argv[2]) : 3;
    const char* outPath = argc > 6 && strcmp(argv[6], "-") != 0 ? argv[6] : nullptr;
    magi_cpsat::ImproveOptions o;
    o.maxSeconds = argc > 3 ? atof(argv[3]) : 30.0;
    o.subSeconds = argc > 4 ? atof(argv[4]) : 3.0;
    o.threads = argc > 5 ? atoi(argv[5]) : 4;
    o.randomSeed = argc > 8 ? atoll(argv[8]) : 1;
    o.wideCohort = true;
    const auto t0 = std::chrono::steady_clock::now();
    auto elapsed = [&] { return std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); };
    o.onBest = [&](const std::vector<int>&, long long h, long long w) { printf("  %.1fs 必須%lld 重み%lld\n", elapsed(), h, w); };
    printf("START %s 職員%d人・%d日 K=%d\n", argv[1], p.S, p.T, K);
    const auto r = magi_cpsat::polishBoard(p, cur, o, K, argc > 7 ? atoi(argv[7]) : 50);
    if (r.board.empty()) { printf("END 解ける部分が無い（職員が K 人に満たない）\n"); return 1; }
    printf("END 解いた部分=%lld（最適 %lld）採った=%lld 必須%lld 重み %lld→%lld (%.2f%%) %.1f秒／%.0f秒\n",
           (long long)r.iters, (long long)r.optimal, (long long)r.accepted, r.hard, r.startWeighted, r.weighted,
           100.0 * (double)(r.weighted - r.startWeighted) / (double)std::max(1LL, r.startWeighted), elapsed(), o.maxSeconds);
    if (outPath) if (FILE* f = fopen(outPath, "w")) {
        for (int i = 0; i < p.S; i++) { for (int j = 0; j < p.T; j++) fprintf(f, "%d ", r.board[(size_t)i * p.T + j]); fprintf(f, "\n"); }
        fclose(f);
    }
    return 0;
}
