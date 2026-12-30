// 曜日の偏り（weekly）の余地を測る（TOOL・出力不変）。cpsat_weekly_room <flat> floor | cycle [人数の上限=4、7 まで] | solve|tie <秒> fix|free（回数を固定/自由） | arm <秒> base|cols|whole|half <種>。
//   組み方は cpsat_window_solve.cpp と同じ（-pthread）
//  floor: 残りを「回数が 7 で割り切れない分」「希望で固まった分」「直せる分」に分ける
//  cycle: 1 人の回数も日ごとの人数も変えない、k 人×k 日の巡回交換（同じ 2 シフト）を数え、採れるだけ採る
//  solve: 盤面全体を CP-SAT で解き直す（目的は全部の点）
//  tie: 必須と、weekly を除く点の合計を増やさずに、weekly だけを最小にする
#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include <bits/stdc++.h>
#include "ortools/sat/cp_model.h"
#include "ortools/sat/cp_model_solver.h"
#include "ortools/sat/model.h"
#include "ortools/sat/sat_parameters.pb.h"
#define private public   // addWeekly と weighted_ を分けて使う（tie）
#include "magi_cpsat.h"
#undef private
#include "priority_weights.h"
namespace sat = magi_cpsat::sat;
struct Sc { long long hard, w, bd[kBreakdownCount]; };
static Sc score(const MagiProblem& p, const std::vector<int>& b) {
    magi_cpsat::HardW hw; Sc s; long long out[2]; fullEvalParts(p, b.data(), out, s.bd);
    s.hard = out[0]; s.w = out[1] + s.bd[15]*hw.groupViol + s.bd[10]*hw.covU + s.bd[3]*hw.c3n + s.bd[19]*hw.c3w + s.bd[12]*hw.pref + s.bd[20]*hw.extWish; return s;
}
static void diff(const Sc& a, const Sc& b) { for (int f = 0; f < kBreakdownCount; f++) if (a.bd[f] != b.bd[f]) printf(" %s %lld→%lld", kBreakdownNames[f], a.bd[f], b.bd[f]); printf("\n"); }

// 1 人の行の weekly の下限: 回数 c を 7 曜日へ、曜日ごとに [fixed, cap] の範囲で配った最小
static int floorFixed(int c, const int* fx, const int* cap) {
    std::vector<int> best(c + 1, 1 << 29); best[0] = 0;
    for (int d = 0; d < 7; d++) { std::vector<int> n(c + 1, 1 << 29); for (int u = 0; u <= c; u++) if (best[u] < (1 << 29)) for (int v = fx[d]; v <= cap[d] && u + v <= c; v++) n[u+v] = std::min(n[u+v], best[u] + std::abs(7*v - c)); best = n; }
    return best[c] / 7;
}
int main(int argc, char** argv) {
    MagiProblem p; std::vector<int> cur; if (argc < 3 || !loadFlat(argv[1], p, cur)) return 2;
    setPriority(p); setDayCap(p);
    const int S = p.S, T = p.T, K = p.K; std::string mode = argv[2];
    auto wd = [&](int j) { return (p.dow0 + j) % 7; };
    auto locked = [&](int i, int j) { int w = p.wish[(size_t)i*T+j]; return w >= 0 && p.cd(i, w); };
    const Sc s0 = score(p, cur);
    if (mode == "floor") {
        int tot = 0, fl = 0, flw = 0; 
        for (int i = 0; i < S; i++) for (int k = 0; k < K; k++) {
            int w[7] = {0}, fx[7] = {0}, cap[7] = {0}, c = 0;
            for (int j = 0; j < T; j++) { const bool on = cur[(size_t)i*T+j] == k; if (on) { w[wd(j)]++; c++; } if (locked(i, j)) { if (on) fx[wd(j)]++, cap[wd(j)]++; } else if (on || !p.extBanned(i, j, k)) cap[wd(j)]++; }
            int zero[7] = {0}, big[7]; for (int& x : big) x = 99;
            tot += (int)weeklyDevOfBucket(w); fl += floorFixed(c, zero, big); flw += floorFixed(c, fx, cap);
        }
        printf("FLOOR %s 職員%d 日%d 必須%lld 点%lld weekly=%d 回数の割り切れなさ=%d 希望など=%d 残り(直せる上限)=%d (点の%.2f%%)\n", argv[1], S, T, s0.hard, s0.w, tot, fl, flw - fl, tot - flw, 100.0*(tot-flw)/s0.w);
        return 0;
    }
    if (mode == "solve" || mode == "tie") {
        const double secs = atof(argv[3]); const bool fix = std::string(argv[4]) == "fix";
        magi_cpsat::HardW hw; magi_cpsat::Options o; o.workers = 4; o.maxSeconds = secs; o.force.assign(cur.size(), -1); o.fairFixedRef = !fix;
        for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) if (locked(i, j)) o.force[(size_t)i*T+j] = cur[(size_t)i*T+j];
        if (fix) { o.fixCounts.assign((size_t)S*K, 0); for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) o.fixCounts[(size_t)i*K + cur[(size_t)i*T+j]]++; }
        magi_cpsat::Model m(p, hw); if (mode == "tie") { o.families = ~128u; m.build(cur, o); const sat::LinearExpr other = m.objective(); m.weighted_ = sat::LinearExpr(); m.addWeekly();
            m.cp().AddLessOrEqual(m.hardCount(), s0.hard); m.cp().AddLessOrEqual(other, s0.w - s0.bd[18]); m.cp().Minimize(m.weighted_); }
        else { m.build(cur, o); m.cp().AddLessOrEqual(m.hardCount(), s0.hard); m.cp().Minimize(m.objective()); }
        auto proto = m.cp().Build(); magi_cpsat::completeHint(proto, o, 1.0);
        sat::Model env; env.Add(sat::NewSatParameters(magi_cpsat::params(o, secs))); auto r = sat::SolveCpModel(proto, &env);
        if (r.status() != sat::OPTIMAL && r.status() != sat::FEASIBLE) { printf("SOLVE %s %s 解なし\n", argv[1], argv[4]); return 0; }
        auto nb = m.boardFrom(r); Sc s1 = score(p, nb);
        printf("%s %s 回数%s %.0fs %s 必須%lld→%lld 点%lld→%lld (%.2f%%) 下限%.0f |", mode.c_str(), argv[1], fix ? "固定" : "自由", secs, r.status() == sat::OPTIMAL ? "最適" : "可能解", s0.hard, s1.hard, s0.w, s1.w, 100.0*(s1.w-s0.w)/s0.w, r.best_objective_bound()); diff(s0, s1); return 0;
    }
    if (mode == "arm") {   // 同じ盤面・同じ秒数で比べる: base＝今の仕上げ、cols＝2〜3 つの曜日の列×全員、whole＝盤面全体で回数固定、half＝base 半分→cols 半分
        const std::string arm = argv[4]; const double secs = atof(argv[3]); const long long seed = atoll(argv[5]); magi_cpsat::HardW hw;
        auto clk0 = std::chrono::steady_clock::now(); auto el = [&] { return std::chrono::duration<double>(std::chrono::steady_clock::now() - clk0).count(); };
        long long iters = 0, opt = 0, acc = 0; std::vector<int> start = cur; Sc best = s0;
        const double polishSecs = arm == "base" ? secs : arm == "half" ? secs / 2 : 0;
        if (polishSecs > 0) { magi_cpsat::ImproveOptions io; io.maxSeconds = polishSecs; io.subSeconds = 3; io.threads = 4; io.randomSeed = seed; io.wideCohort = true;
            auto r = magi_cpsat::polishBoard(p, cur, io, 3, 50); if (!r.board.empty()) { cur = r.board; best = score(p, cur); } iters = r.iters; opt = r.optimal; acc = r.accepted; }
        std::vector<std::vector<int>> sets; for (int a = 0; a < 7; a++) for (int b = a + 1; b < 7; b++) { sets.push_back({a, b}); for (int c = b + 1; c < 7; c++) sets.push_back({a, b, c}); }
        std::mt19937_64 rng(seed); std::shuffle(sets.begin(), sets.end(), rng); size_t at = 0, idle = 0;
        while (arm != "base" && el() < secs - 0.3 && (arm == "whole" ? iters == 0 : idle < sets.size())) {
            magi_cpsat::Options o; o.workers = 4; o.randomSeed = (long long)(rng() & 0x7fffffff); o.fairFixedRef = arm != "whole"; o.force = cur;
            if (arm == "whole") { o.force.assign(cur.size(), -1); o.fixCounts.assign((size_t)S*K, 0); for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) o.fixCounts[(size_t)i*K + cur[(size_t)i*T+j]]++; }
            else { const auto& w = sets[at++ % sets.size()]; for (int i = 0; i < S; i++) for (int j = 0; j < T; j++) if (std::count(w.begin(), w.end(), wd(j))) o.force[(size_t)i*T+j] = -1; magi_cpsat::improve_detail::pinWindow(p, cur, o.countMin, o.countMax); }
            magi_cpsat::Model m(p, hw); m.build(cur, o); m.cp().AddLessOrEqual(m.hardCount(), best.hard); m.cp().Minimize(m.objective());
            auto proto = m.cp().Build(); magi_cpsat::completeHint(proto, o, 1.0); sat::Model env; const double left = std::max(0.05, secs - el());
            env.Add(sat::NewSatParameters(magi_cpsat::params(o, arm == "whole" ? left : std::min(4.0, left)))); auto r = sat::SolveCpModel(proto, &env); iters++; idle++; if (r.status() == sat::OPTIMAL) opt++;
            if (r.status() != sat::OPTIMAL && r.status() != sat::FEASIBLE) continue;
            auto nb = m.boardFrom(r); Sc n = score(p, nb);
            if ((n.hard < best.hard || (n.hard == best.hard && n.w < best.w)) && magi_cpsat::improve_detail::pinsKept(p, start, nb)) { cur = nb; best = n; acc++; idle = 0; }
        }
        const char* nm = strrchr(argv[1], '/'); printf("ARM,%s,%s,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%.1f\n", nm ? nm + 1 : argv[1], arm.c_str(), seed, s0.hard, best.hard, s0.w, best.w, s0.bd[18], best.bd[18], iters, opt, acc, el()); return 0;
    }
    // cycle: 1 人分に分かれる族だけの問題 q（日・グループにまたがる族を外す）で 1 人の 2 日の入れ替えの差を出し、足して見積もる
    MagiProblem q = p; std::fill(q.need1.begin(), q.need1.end(), -1); std::fill(q.need2.begin(), q.need2.end(), -1);
    q.cons41.clear(); q.cons41s.clear(); q.cons42.clear(); q.cons42s.clear(); q.consAllHands.clear();
    const int maxLen = argc > 3 ? atoi(argv[3]) : 4; auto t0 = std::chrono::steady_clock::now();
    auto el = [&] { return std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); };
    Sc cs = s0; int round = 0;
    for (; round < 200 && el() < 60; round++) {
        struct Arc { int i, b; long long c; }; 
        std::map<std::pair<int,int>, std::vector<std::vector<Arc>>> g; long long arcs = 0, neg = 0; const Sc qb = score(q, cur);
        for (int i = 0; i < S; i++) for (int a = 0; a < T; a++) if (!locked(i, a)) for (int b = 0; b < T; b++) if (a != b && !locked(i, b)) {
            int& xa = cur[(size_t)i*T+a]; int& xb = cur[(size_t)i*T+b]; const int x = xa, y = xb; if (x >= y || x < 0) continue;
            if (p.extBanned(i, a, y) || p.extBanned(i, b, x)) continue;
            xa = y; xb = x; const Sc n = score(q, cur); xa = x; xb = y;
            auto& v = g[{x, y}]; if (v.empty()) v.resize(T); v[a].push_back({i, b, n.w - qb.w}); arcs++; if (n.w < qb.w) neg++;
        }
        long long found[8] = {0}, good[8] = {0}, nodes = 0; long long bestW = cs.w; std::vector<int> bestB; int bestLen = 0; Sc bestS = cs;
        for (auto& [xy, adj] : g) {
            for (auto& v : adj) std::sort(v.begin(), v.end(), [](const Arc& a, const Arc& b) { return a.c < b.c; });
            std::vector<std::pair<int,Arc>> path; unsigned long long used = 0, days = 0;
            std::function<void(int,int,long long)> dfs = [&](int st, int at, long long sum) {
                for (const Arc& r : adj[at]) {
                    if (sum + r.c >= 0) break;            // 負の巡回には、途中までの和がずっと負になる始点がある
                    if (++nodes > 300000000LL) return;
                    if (used >> r.i & 1) continue;
                    if (r.b == st && path.size() >= 1) {
                        const int L = (int)path.size() + 1; found[L]++; auto nb = cur; auto pp = path; pp.push_back({at, r});
                        for (auto& [a, e] : pp) std::swap(nb[(size_t)e.i*T+a], nb[(size_t)e.i*T+e.b]);
                        Sc n = score(p, nb); if (n.hard < cs.hard || (n.hard == cs.hard && n.w < cs.w)) { good[L]++; if (n.w < bestW) { bestW = n.w; bestB = nb; bestLen = L; bestS = n; } }
                        continue;
                    }
                    if (r.b == st || (days >> r.b & 1) || (int)path.size() + 2 > maxLen) continue;
                    path.push_back({at, r}); used |= 1ULL << r.i; days |= 1ULL << r.b; dfs(st, r.b, sum + r.c); path.pop_back(); used &= ~(1ULL << r.i); days &= ~(1ULL << r.b);
                }
            };
            for (int st = 0; st < T; st++) { days = 1ULL << st; dfs(st, st, 0); }
        }
        if (round == 0 || bestB.empty()) { printf("CYCLE %s 巡%d 2日の入替%lld 単独で良くなる%lld 組み合わせ", argv[1], round, arcs, neg); for (int L = 2; L <= maxLen; L++) printf(" %d人:%lld/採れる%lld", L, found[L], good[L]); printf(" 調べた%lldM %.1fs\n", nodes/1000000, el()); }
        if (bestB.empty()) break;
        if (round < 6) { printf("   採用 %d人 %lld→%lld |", bestLen, cs.w, bestW); diff(cs, bestS); }
        cur = bestB; cs = bestS; fflush(stdout);
    }
    printf("CYCLE END %s 採用%d回 必須%lld→%lld 点%lld→%lld (%.2f%%) %.1fs |", argv[1], round, s0.hard, cs.hard, s0.w, cs.w, 100.0*(cs.w-s0.w)/s0.w, el()); diff(s0, cs);
}
