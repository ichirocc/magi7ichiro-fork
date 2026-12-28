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
