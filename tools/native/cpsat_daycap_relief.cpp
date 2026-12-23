// 上限 0 の日の救済（magi_cpsat::dayCapRelief）のホスト検証。組み方は docs/cpsat_formal.md「再実行」の cpsat_bench と同じ。
//   cpsat_daycap_relief <flat> <capBan 三つ組のファイル（i j k の並び。無ければ "-"）> [秒=15] [workers=2] [優先順位=1]
// flat（tools/native/state_to_flat.py）は日の上限 0 の表を持たないので、Kotlin Problem.dayCapBanned と同じ表を別のファイルで渡す
//   （tools/loop/HardFloorExport の model.json の allowed − allowedAt − 拡張希望）。
// 出力: ①表を入れた通常の solve の第 1 段（必須の最少と証明までの時間）②救済の結果をエンジンの採点（fullEvalParts）で照合。
// flat は手動固定の表も持たない＝手動固定を守るかはここでは確かめていない（アプリでは Kotlin の採否 `holdsManualPins` が見る）。
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include <fstream>

static void setPriority(MagiProblem& p) {   // cpsat_bench.cpp と同じ（Kotlin ObjectiveWeights の優先順位）
    p.w.low = p.w.c1 = p.w.high = p.w.c3mn = 200;
    p.w.c3 = p.w.c3m = p.w.c41 = p.w.c42 = p.w.c41s = p.w.c42s = p.w.gap = 20;
    p.w.weekly = 1; p.w.covO = p.w.fair = 50; p.w.apt = p.w.c2 = 20;
}

int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> board;
    if (argc < 3 || !loadFlat(argv[1], p, board)) return 2;
    double secs = argc > 3 ? atof(argv[3]) : 15; int workers = argc > 4 ? atoi(argv[4]) : 2;
    if (argc <= 5 || atoi(argv[5]) == 1) setPriority(p);
    if (std::string(argv[2]) != "-") {
        std::ifstream f(argv[2]); int i, j, k; p.capBan.assign((size_t)p.S * p.T * p.K, 0);
        while (f >> i >> j >> k) p.capBan[((size_t)i * p.T + j) * p.K + k] = 1;
    }
    magi_cpsat::HardW hw;
    auto eval = [&](const std::vector<int>& b, long long& hard, long long& w) {
        long long out[2], bd[kBreakdownCount]; fullEvalParts(p, b.data(), out, bd);
        hard = out[0];
        w = out[1] + bd[15] * hw.groupViol + bd[10] * hw.covU + bd[3] * hw.c3n + bd[19] * hw.c3w + bd[12] * hw.pref + bd[20] * hw.extWish;
    };
    long long h0, w0; eval(board, h0, w0);
    {
        magi_cpsat::Options o; o.maxSeconds = 20; o.workers = workers;
        double t1 = -1; auto t0 = std::chrono::steady_clock::now(); long long hb = -1; bool pv = false;
        std::atomic<bool> stop{false}; o.stop = &stop;
        o.onHard = [&](long long, long long b, bool proven) { hb = b; pv = proven; t1 = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); stop = true; };
        auto r = magi_cpsat::solve(p, board, o, hw);
        printf("PHASE1 %.2fs | hard %lld bound %lld proven=%d (input hard %lld)\n", t1, r.hard, hb, (int)pv, h0);
    }
    magi_cpsat::Options o; o.maxSeconds = secs; o.workers = workers;
    if (const char* sd = getenv("CPSAT_SEED")) o.randomSeed = atoll(sd);
    auto r = magi_cpsat::dayCapRelief(p, board, h0, o, hw);
    if (r.board.empty()) { printf("RELIEF %.1fs | 減らない (input hard %lld)\n", r.wallSeconds, h0); return 0; }
    long long h1, w1; eval(r.board, h1, w1);
    int placed = 0, changed = 0, extHit = 0, wishBroken = 0;
    for (int i = 0; i < p.S; i++) for (int j = 0; j < p.T; j++) {
        const size_t c = (size_t)i * p.T + j; const int k = r.board[c];
        if (k != board[c]) { changed++; if (p.capBanned(i, j, k)) placed++; if (wishLockedN(p, i, j) && k != lockToN(p, i, j)) wishBroken++; }
        if (p.extWishBanned(i, j, k) && k != board[c]) extHit++;
    }
    int pinWorse = 0;   // 回数固定（lo==hi）の後退（Kotlin exactPinRegression と同じ見方）
    for (int i = 0; i < p.S; i++) for (int k = 0; k < p.K; k++) {
        const int lo = p.rangeLo[(size_t)i * p.K + k], hi = p.rangeHi[(size_t)i * p.K + k];
        if (lo != hi) continue;
        int n0 = 0, n1 = 0;
        for (int j = 0; j < p.T; j++) { n0 += board[(size_t)i * p.T + j] == k; n1 += r.board[(size_t)i * p.T + j] == k; }
        if (std::abs(n1 - lo) > std::abs(n0 - lo)) pinWorse++;
    }
    printf("回数固定の後退 %d（手動固定は flat に無いので確かめていない）\n", pinWorse);
    printf("RELIEF %.1fs workers=%d | hard %lld -> %lld (model %lld proven=%d) 置いた数の証明=%d | weighted(fair 込み) %lld -> %lld | 上限0に置いた %d (model %lld) 変更 %d (最小にした値 %lld) | 拡張希望 %d 希望固定 %d\n",
           r.wallSeconds, workers, h0, h1, r.hard, (int)r.hardProven, (int)r.capProven, w0, w1, placed, r.capPlaced, changed, r.moved, extHit, wishBroken);
    return (h1 == r.hard && h1 < h0 && extHit == 0 && wishBroken == 0 && pinWorse == 0) ? 0 : 1;
}
