// 個人の下限割れ・上限超過を 1 件ずつ減らす場合の代償を CP-SAT で出す（magi_cpsat::rangeFix、製品の重みで採点）
// cpsat_range_price <flat> <1 件の秒> [盤面: 日を「.」、職員を「/」で区切った 1 行]  組み方は cpsat_cohort_sweep.cpp と同じ（-pthread）
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
#include <sstream>
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> base; if (argc < 3 || !loadFlat(argv[1], p, base)) return 2;
    if (argc > 3) {
        std::ifstream f(argv[3]); std::string s; std::getline(f, s);
        for (char& c : s) if (c == '/' || c == '.') c = ' ';
        std::istringstream in(s); base.clear(); for (int x; in >> x;) base.push_back(x);
        if (base.size() != (size_t)p.S * p.T) return 2;
    }
    setPriority(p); setDayCap(p);
    magi_cpsat::HardW hw;
    auto ev = [&](const std::vector<int>& b, long long* bd) { long long out[2]; fullEvalParts(p, b.data(), out, bd); return magi_cpsat::improve_detail::scoreOf(p, hw, b); };
    auto count = [&](const std::vector<int>& b, int i, int k) { int n = 0; for (int j = 0; j < p.T; j++) n += b[(size_t)i * p.T + j] == k; return n; };
    long long b0[kBreakdownCount], b1[kBreakdownCount]; const auto s0 = ev(base, b0);
    for (int i = 0; i < p.S; i++) for (int k = 0; k < p.K; k++) {
        const int lo = p.rangeLo[(size_t)i * p.K + k], hi = p.rangeHi[(size_t)i * p.K + k], n = count(base, i, k);
        const bool up = hi != INT32_MAX && n > hi, down = lo != INT32_MIN && lo != 0 && p.cd(i, k) && n < lo;
        if (!up && !down) continue;
        magi_cpsat::Options o; o.workers = 4; o.maxSeconds = atof(argv[2]); o.randomSeed = 77;
        const auto r = magi_cpsat::rangeFix(p, base, i, k, o);
        printf("職員%d シフト%d %d回（%s%d） ", i, k, n, up ? "上限" : "下限", up ? hi : lo);
        if (r.board.empty()) { printf("見つからない 状態%d %.1fs\n", r.status, r.wallSeconds); fflush(stdout); continue; }
        const auto s1 = ev(r.board, b1);
        printf("→%d回 必須%lld→%lld 点%+lld %.1fs |", count(r.board, i, k), s0.hard, s1.hard, s1.w - s0.w, r.wallSeconds);
        for (int f = 0; f < kBreakdownCount; f++) if (b1[f] != b0[f]) printf(" %s%+lld", kBreakdownNames[f], b1[f] - b0[f]);
        printf("\n"); fflush(stdout);
    }
    return 0;
}
