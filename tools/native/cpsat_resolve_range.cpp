// ［そろえて組み直す］の組み直しの段（回数を固定した解き直し＝magi_cpsat::improve の fixCounts）を、「個人の下限・上限からの外れ量を
//   開始の盤面より増やさない」制約（ImproveOptions::keepRangeOut、3.727.167）なし・ありで走らせて比べるホスト検証。
//   組み方は docs/cpsat_formal.md「再実行」の cpsat_bench と同じ。
//   cpsat_resolve_range <flat> [秒=20] [threads=3] [種の数=3] [優先順位=1] [そろえるシフト（, 区切りの番号。無ければ全部）]
//   PRE=<秒> を付けると、先に回数を固定しない解き直しをその秒数だけ走らせた盤面を開始にする。
//   BLANK=<職員の番号> を付けると、その人の月の中日の 1 マスを空きマス（-1）にし、上限を全シフト「今の回数」にする（空きマスを埋めると
//   必ずどれかの上限を 1 超える入力。窓を空きマスの数だけ広げていないと全ての部分モデルが無解になり、採用が 0 のまま終わる）。
// 固定する回数は Kotlin GroupCountEqualizer.fixedCounts と同じ（2 人以上のグループ×担当のシフト、空きマスのある人は固定しない）。
// 出力（種ごと・なし/あり）: 必須・重み付き（fair 込み、エンジンの採点）・下限割れ/上限超過の量・外れ量が増えた (職員,シフト) の数・
//   固定した回数が守られたか・解いた部分/採った数/最適の数・所要。終了コード: 「あり」で外れ量が増えた・開始より悪い・固定が崩れた → 1。
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"

static void setPriority(MagiProblem& p) {   // cpsat_daycap_relief.cpp と同じ（Kotlin ObjectiveWeights の優先順位）
    p.w.low = p.w.c1 = p.w.high = p.w.c3mn = 200;
    p.w.c3 = p.w.c3m = p.w.c41 = p.w.c42 = p.w.c41s = p.w.c42s = p.w.gap = 20;
    p.w.weekly = 1; p.w.covO = p.w.fair = 50; p.w.apt = p.w.c2 = 20;
}

int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> board;
    if (argc < 2 || !loadFlat(argv[1], p, board)) return 2;
    const double secs = argc > 2 ? atof(argv[2]) : 20; const int threads = argc > 3 ? atoi(argv[3]) : 3;
    const int seeds = argc > 4 ? atoi(argv[4]) : 3;
    if (argc <= 5 || atoi(argv[5]) == 1) setPriority(p);
    const int S = p.S, T = p.T, K = p.K;
    std::vector<char> sel((size_t)K, argc > 6 ? 0 : 1);
    if (argc > 6) { std::string x(argv[6]), t; for (char ch : x + ",") { if (ch == ',') { if (!t.empty()) { const int k = atoi(t.c_str()); if (k >= 0 && k < K) sel[k] = 1; } t.clear(); } else t += ch; } }
    magi_cpsat::HardW hw;
    auto counts = [&](const std::vector<int>& b) {
        std::vector<int> c((size_t)S * K, 0);
        for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) { const int k = b[(size_t)i * T + j]; if (k >= 0 && k < K) c[(size_t)i * K + k]++; }
        return c;
    };
    // PRE=<秒>: 先に回数を固定しない解き直しを走らせ、その結果を開始の盤面にする（作成を終えた盤面の代わり。必須の多い入力用）。
    if (const char* pre = getenv("PRE")) {
        magi_cpsat::ImproveOptions io; io.maxSeconds = atof(pre); io.threads = threads; io.wideCohort = true;
        const auto r = magi_cpsat::improve(p, board, io, hw);
        if (!r.board.empty()) board = r.board;
    }
    if (const char* bl = getenv("BLANK")) {
        const int i = atoi(bl);
        if (i >= 0 && i < S) {
            board[(size_t)i * T + T / 2] = -1;
            const auto c = counts(board);
            for (int k = 0; k < K; k++) p.rangeHi[(size_t)i * K + k] = c[(size_t)i * K + k];
        }
    }
    const auto c0 = counts(board);
    std::vector<int> empty((size_t)S, 0);
    for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) { const int v = board[(size_t)i * T + j]; if (v < 0 || v >= K) empty[i]++; }
    // Kotlin GroupCountEqualizer.fixedCounts と同じ
    std::vector<int> fix((size_t)S * K, -1); int fixed = 0;
    for (int g = 0; g < (int)p.members.size() && g < (int)p.bucket.size(); g++) {
        if (p.members[g].size() < 2) continue;
        for (int k : p.bucket[g]) if (k >= 0 && k < K && sel[k]) for (int i : p.members[g]) {
            bool full = true;
            for (int j = 0; j < T; j++) { const int v = board[(size_t)i * T + j]; if (v < 0 || v >= K) { full = false; break; } }
            if (full && fix[(size_t)i * K + k] < 0) { fix[(size_t)i * K + k] = c0[(size_t)i * K + k]; fixed++; }
        }
    }
    // 外れ量（採点の low/high と同じ判定: 下限は設定あり・0 でない・担当できる、上限は設定あり）
    auto outOf = [&](int i, int k, int n) {
        const int lo = p.rangeLo[(size_t)i * K + k], hi = p.rangeHi[(size_t)i * K + k];
        return ((lo != INT32_MIN && lo != 0 && p.cd(i, k)) ? std::max(0, lo - n) : 0) + (hi != INT32_MAX ? std::max(0, n - hi) : 0);
    };
    struct Ev { long long hard, w, low, high; };
    auto eval = [&](const std::vector<int>& b) {
        long long out[2], bd[kBreakdownCount]; fullEvalParts(p, b.data(), out, bd);
        return Ev{out[0], out[1] + bd[15] * hw.groupViol + bd[10] * hw.covU + bd[3] * hw.c3n + bd[19] * hw.c3w + bd[12] * hw.pref + bd[20] * hw.extWish, bd[13], bd[14]};
    };
    int ranged = 0, out0n = 0;
    for (int i = 0; i < S; i++) for (int k = 0; k < K; k++) {
        const int lo = p.rangeLo[(size_t)i * K + k], hi = p.rangeHi[(size_t)i * K + k];
        if ((lo != INT32_MIN && lo != 0 && p.cd(i, k)) || hi != INT32_MAX) ranged++;
        if (outOf(i, k, c0[(size_t)i * K + k]) > 0) out0n++;
    }
    const Ev e0 = eval(board);
    printf("START S=%d T=%d K=%d | 固定する回数 %d 件 | 範囲のある (職員,シフト) %d・うち開始で外れている %d | hard %lld weighted %lld low %lld high %lld\n",
           S, T, K, fixed, ranged, out0n, e0.hard, e0.w, e0.low, e0.high);
    if (fixed == 0) { printf("固定する回数が無い＝製品は組み直さない\n"); return 0; }
    int bad = 0;
    for (int sd = 1; sd <= seeds; sd++) for (int on = 0; on <= 1; on++) {
        magi_cpsat::ImproveOptions io; io.maxSeconds = secs; io.threads = threads; io.randomSeed = sd;
        io.fixCounts = fix; io.keepRangeOut = on != 0;   // JNI（cpsatImproveImpl の fixArr あり）と同じ: wideCohort なし
        const auto r = magi_cpsat::improve(p, board, io, hw);
        if (r.board.empty()) { printf("seed %d keepRangeOut=%d | 解なし（盤面が返らない）\n", sd, on); if (on) bad = 1; continue; }
        const Ev e1 = eval(r.board); const auto c1 = counts(r.board);
        int grown = 0, grownAmt = 0, fixBroken = 0, changed = 0;
        for (int i = 0; i < S; i++) for (int k = 0; k < K; k++) {
            const size_t c = (size_t)i * K + k;
            const int d = outOf(i, k, c1[c]) - outOf(i, k, c0[c]);
            // 空きマスのある人の上限の側は、空きマスの数だけ広げた窓で見る（countWindowKeepingRange・Kotlin rangeOutGrown と同じ）
            const int hi = p.rangeHi[c];
            const bool filled = empty[i] > 0 && hi != INT32_MAX && c1[c] > c0[c] && c1[c] <= std::max(hi, c0[c] + empty[i]);
            if (d > 0 && !filled) { grown++; grownAmt += d; }
            if (fix[c] >= 0 && c1[c] != fix[c]) fixBroken++;
        }
        for (size_t c = 0; c < board.size(); c++) if (board[c] != r.board[c]) changed++;
        const bool worse = e1.hard != e0.hard ? e1.hard > e0.hard : e1.w > e0.w;
        printf("seed %d keepRangeOut=%d | hard %lld -> %lld | weighted %lld -> %lld | low %lld -> %lld high %lld -> %lld | 外れ量が増えた %d 件（計 %d 回） | 固定の崩れ %d | 変えたマス %d | 部分 %lld・採用 %lld・最適 %lld | %.1fs\n",
               sd, on, e0.hard, e1.hard, e0.w, e1.w, e0.low, e1.low, e0.high, e1.high, grown, grownAmt, fixBroken, changed, r.iters, r.accepted, r.optimal, r.wallSeconds);
        if (e1.hard != r.hard || e1.w != r.weighted) { printf("  採点の不一致: improve hard %lld weighted %lld\n", r.hard, r.weighted); bad = 1; }
        if (on && (grown > 0 || worse || fixBroken > 0)) bad = 1;
        if (on && getenv("BLANK") && r.accepted == 0) { printf("  空きマス入りで 1 件も採れていない（窓が無解）\n"); bad = 1; }
    }
    return bad;
}
