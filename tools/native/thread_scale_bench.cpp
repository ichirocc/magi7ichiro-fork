// 端末の上で、焼きなまし（runSaChunk）を何本並べると速くなるかを測る。作り物の問題だけを使う（職員名・実データなし）。
//
//   clang++ -O3 -std=c++17 -pthread -I app/src/main/cpp tools/native/thread_scale_bench.cpp -o /tmp/scale
//   /tmp/scale [秒=10] [本数...=1 2 4 6 8]
//
// 本数ごとに、各スレッドが独立に runSaChunk を回し続け、手数の合計（M 手/秒）・1 本あたりの最小と最大・
// 走ったコアの番号の分布（sched_getcpu、Linux/Android のみ）を出す。アプリの並列（ポートフォリオ）と同じく
// 問題は全スレッドで共有し、盤面は各スレッドが持つ。
#define main magi_parity_main
#include "host_parity_bench.cpp"
#undef main

#include <atomic>
#include <map>
#ifdef __linux__
#include <sched.h>
#endif

static int currentCpu() {
#ifdef __linux__
    return sched_getcpu();
#else
    return -1;
#endif
}

int main(int argc, char** argv) {
    double secs = argc > 1 ? atof(argv[1]) : 10.0;
    std::vector<int> counts;
    for (int ai = 2; ai < argc; ai++) counts.push_back(atoi(argv[ai]));
    if (counts.empty()) counts = {1, 2, 4, 6, 8};
    if (secs <= 0) { printf("usage: %s [seconds] [threads...]\n", argv[0]); return 2; }

    // 端末の実データに近い形（11 名 × 31 日 × 10 シフト、3 グループ、P1+P2）。
    MagiProblem p = buildProblem(11, 31, 10, 3, 20261228ULL, true);
    std::mt19937_64 rng(4242);
    const std::vector<int> start = randomBoard(p, rng);
    SaChunk s0(p, const_cast<int*>(start.data()), 1);
    const long long startScore = s0.score;
    printf("problem S=%d T=%d K=%d G=%d start=%lld cores=%u\n", p.S, p.T, p.K, p.G, startScore,
           std::thread::hardware_concurrency());

    for (int n : counts) {
        std::vector<long long> moves((size_t)n, 0);
        std::vector<long long> bestOut((size_t)n, 0);
        std::vector<std::map<int, int>> cpus((size_t)n);
        std::atomic<bool> stop{false};
        std::vector<std::thread> ts;
        auto t0 = std::chrono::steady_clock::now();
        for (int t = 0; t < n; t++) {
            ts.emplace_back([&, t] {
                std::vector<int> cur = start, best = start;
                long long bestScore = startScore;
                uint64_t seed = 1000 + (uint64_t)t * 7919;
                long long out[6];
                while (!stop.load(std::memory_order_relaxed)) {
                    runSaChunk(p, cur.data(), best.data(), bestScore, seed++, 1000.0, 1.0, 0.95, 1500, out);
                    moves[(size_t)t] += out[3];
                    if (out[2] < bestScore) bestScore = out[2];
                    cpus[(size_t)t][currentCpu()]++;
                }
                bestOut[(size_t)t] = bestScore;
            });
        }
        std::this_thread::sleep_for(std::chrono::duration<double>(secs));
        stop = true;
        for (auto& th : ts) th.join();
        double el = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();

        long long total = 0, mn = LLONG_MAX, mx = 0, bestAll = LLONG_MAX;
        std::map<int, int> hist;
        for (int t = 0; t < n; t++) {
            total += moves[(size_t)t];
            mn = std::min(mn, moves[(size_t)t]);
            mx = std::max(mx, moves[(size_t)t]);
            bestAll = std::min(bestAll, bestOut[(size_t)t]);
            for (auto& kv : cpus[(size_t)t]) hist[kv.first] += kv.second;
        }
        printf("threads=%d total=%.2f M/s per-thread min=%.2f max=%.2f M/s best=%lld cpus=", n,
               total / el / 1e6, mn / el / 1e6, mx / el / 1e6, bestAll);
        for (auto& kv : hist) printf("%d:%d ", kv.first, kv.second);
        printf("\n");
        fflush(stdout);
    }
    return 0;
}
