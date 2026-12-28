// 測る道具（cpsat_*.cpp）が使う、アプリの既定の重み（Kotlin ObjectiveWeights の優先順位）。host_parity_bench.cpp のあとに include する。
//   Kotlin とずれたら PriorityWeightsToolTest が落ちる。代入は「p.w.名前 = … = 数値;」の形だけにする（テストが読む）。
#pragma once
static void setPriority(MagiProblem& p) {
    p.w.low = p.w.c1 = p.w.high = p.w.c3mn = p.w.freeDay = p.w.allHands = 200;
    p.w.c3 = p.w.c3m = p.w.c41 = p.w.c42 = p.w.c41s = p.w.c42s = p.w.gap = 20;
    p.w.covO = p.w.fair = 50;
    p.w.c2 = p.w.apt = 20;
    p.w.weekly = 1;
}

// 日の上限 0 で置かないセル（Kotlin Problem.dayCapBanned と同じ式）を p.capBan に作る。flat ファイルには入っていないので、呼ばないと
//   アプリが選べない手（上限 0 の日の休など）まで解いてしまう。
static void setDayCap(MagiProblem& p) {
    p.capBan.assign((size_t)p.S * p.T * p.K, 0);
    for (int i = 0; i < p.S; i++) for (int j = 0; j < p.T; j++) {
        const size_t c = (size_t)i * p.T + j;
        bool escape = false;
        for (int k : p.allowed[i]) if (p.covOCell(k, j, 1) <= 0 && !p.extWishBanned(i, j, k)) escape = true;
        if (!escape) continue;
        for (int k = 0; k < p.K; k++)
            if (p.covOCell(k, j, 1) > 0 && p.wish[c] != k && (p.pin.empty() || p.pin[c] != k)) p.capBan[c * p.K + k] = 1;
    }
}
