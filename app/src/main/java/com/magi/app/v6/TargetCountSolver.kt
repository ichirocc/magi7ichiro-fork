package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 画面の［目安の回数に近づける］。目安の回数との差（apt）と個人の合計（c2）の 1 件を [POINTS] 点と見て、ほかの違反と一緒に CP-SAT で
 * 解き直す（一部ずつ、`magi_cpsat::improve`）。必須の件数と、個人の下限・上限からの外れ量は増やさない。空きマスは埋める。
 */
object TargetCountSolver {
    /** 目安の回数との差・個人の合計の 1 件をこのボタンの中だけで見る点（利用者決定）。採点・作成の重みは変えない。 */
    const val POINTS = 500L

    /** 目安の回数との差の合計＋足りない個人の合計の件数。 */
    internal fun gapOf(r: ViolationReport): Long = (r.breakdown["apt"] ?: 0).toLong() + (r.breakdown["c2"] ?: 0)

    /** 結果の `spreadBefore`・`spreadAfter` は [gapOf]、`noTarget` は差が無い（目安の設定が無い場合も）＝CP-SAT を走らせていない。
     *  CP-SAT が使えないビルド・作れない問題では null。 */
    fun solve(state: MagiState, board: Array<IntArray>, maxSeconds: Double, threads: Int, seed: Long = 1L, shouldStop: () -> Boolean): GroupCountEqualizer.Evened? {
        val p = cachedProblem(state)
        val start = normalizeSchedule(board, p)
        val before = UnifiedViolationChecker.check(state, start)
        val gap0 = gapOf(before)
        if (gap0 == 0L) return GroupCountEqualizer.Evened(start, before, before, 0L, 0L, 0L, 0L, noTarget = true)
        val t0 = EngineClock.nowMs()
        val out = CpsatResolve.run(p, start, maxSeconds, threads, seed, targetPoints = POINTS, shouldStop = shouldStop) ?: return null
        val after = UnifiedViolationChecker.check(state, out.board)
        val gap1 = gapOf(after)
        val wall = EngineClock.nowMs() - t0
        return if (GroupCountEqualizer.evenAdoptable(p, start, before, gap0, out.board, after, gap1))
            GroupCountEqualizer.Evened(out.board, before, after, gap0, gap1, out.accepted, wall)
        else GroupCountEqualizer.Evened(start, before, before, gap0, gap0, 0L, wall)
    }
}
