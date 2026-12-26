package com.magi.app.v6

/**
 * 探索の 1 段だけの停滞の見張り（`docs/stall_escape.md` §5.9）。段の中の最良が [limitMs] 改善しなければ、その段だけを終わらせる。
 * 実行全体を止める見張り（`V6FinalPort.WatchdogBest`）とは別で、止めたあとは次の段へ進む。[limitMs] が 0 なら何もしない。
 */
internal class PhaseStall(private val limitMs: Long, private val outerStop: () -> Boolean, private val now: () -> Long = EngineClock::nowMs) {
    private var best: ViolationReport? = null
    @Volatile private var lastImprovedMs = now()

    val stop: () -> Boolean = if (limitMs <= 0L) outerStop else { { outerStop() || now() - lastImprovedMs > limitMs } }

    fun watch(forward: (String, ViolationReport?, Long, Long) -> Unit): (String, ViolationReport?, Long, Long) -> Unit =
        if (limitMs <= 0L) forward else { phase, report, iters, elapsed ->
            if (report != null) synchronized(this) {
                val b = best
                if (b == null || betterReport(report, b)) { best = report; lastImprovedMs = now() }
            }
            forward(phase, report, iters, elapsed)
        }
}
