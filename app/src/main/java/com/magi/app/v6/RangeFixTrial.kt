package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 個人の下限割れ・上限超過を 1 件ずつ 1 回以上減らして組み直し、代わりに何が悪くなるかを出す。計算だけ＝state・盤面・保存には書かない。
 * 作成では、減らすほうが点の悪いものが残る。残す・減らすは人が選ぶ（実測 `tools/loop/results/range-fix-2026-12-31/`）。
 */
object RangeFixTrial {
    const val PER_SPOT_MS = 10_000L

    /** 外れている職員とシフト。[count]＝今の回数、[bound]＝超えた上限か割れた下限。 */
    data class Spot(val staff: Int, val shift: Int, val count: Int, val bound: Int) {
        val over: Boolean get() = count > bound
        val out: Int get() = kotlin.math.abs(count - bound)
    }

    /** 減らした盤面。[count]＝その人の新しい回数、[diff]＝族ごとの件数の増減、[changed]＝変わるマス。[before]/[after]＝要調整の重み（必須の分を除く）。 */
    class Fix(val board: Array<IntArray>, val count: Int, val before: Double, val after: Double, val diff: Map<String, Int>, val changed: Int) {
        /** 減る必須違反の件数（0 以上）。 */
        val hardDown: Int get() = -diff.filterKeys { it in MirrorKeys.hard }.values.sum()
    }

    /** [fix] が null＝減らし方が見つからなかった。 */
    class Row(val spot: Spot, val fix: Fix?)

    fun spots(p: Problem, board: Array<IntArray>): List<Spot> = (0 until p.S).flatMap { i ->
        (0 until p.K).mapNotNull { k ->
            val n = board[i].count { it == k }
            val lo = p.rangeLo[i][k]; val hi = p.rangeHi[i][k]
            when {
                hi != Int.MAX_VALUE && n > hi -> Spot(i, k, n, hi)
                lo != Int.MIN_VALUE && p.canDo(i, k) && n < lo -> Spot(i, k, n, lo)
                else -> null
            }
        }
    }

    /** 1 件を解く。[board] が null＝見つからなかった。解けないビルド・止めたときは [Solver.solve] が null。 */
    class Solved(val board: Array<IntArray>?)
    fun interface Solver { fun solve(problem: Problem, board: Array<IntArray>, spot: Spot): Solved? }

    /** 見つけた盤面は、必須を増やさず固定と希望を守り、その人の外れと全員の外れの合計がどちらも減ったものだけを採る。 */
    fun trySpot(state: MagiState, p: Problem, board: Array<IntArray>, before: ViolationReport, spot: Spot, solver: Solver): Row? {
        val cand = (solver.solve(p, board, spot) ?: return null).board ?: return Row(spot, null)
        val after = UnifiedViolationChecker.check(state, cand)
        val count = cand[spot.staff].count { it == spot.shift }
        val left = spots(p, cand).firstOrNull { it.staff == spot.staff && it.shift == spot.shift }?.out ?: 0
        val ok = after.hard <= before.hard && left < spot.out && total(after) < total(before) && p.holdsManualPins(cand) &&
            p.keepsWishPins(board, cand) && p.keepsExtBan(board, cand) && !exactPinRegression(p, board, cand)
        if (!ok) return Row(spot, null)
        val diff = MirrorKeys.all.associateWith { (after.breakdown[it] ?: 0) - (before.breakdown[it] ?: 0) }.filterValues { it != 0 }
        return Row(spot, Fix(cand, count, soft(before), soft(after), diff, board.indices.sumOf { i -> board[i].indices.count { board[i][it] != cand[i][it] } }))
    }

    private fun total(r: ViolationReport): Int = (r.breakdown["low"] ?: 0) + (r.breakdown["high"] ?: 0)

    private fun soft(r: ViolationReport): Double = r.weightedScore - MirrorKeys.hard.sumOf { (r.breakdown[it] ?: 0) * ObjectiveWeights.of(it) }

    /** 端末の CP-SAT で解く実体。 */
    fun cpsat(shouldStop: () -> Boolean): Solver = Solver { p, board, spot -> run(p, board, spot, shouldStop) }

    private fun run(p: Problem, board: Array<IntArray>, spot: Spot, shouldStop: () -> Boolean): Solved? {
        if (!CpsatBridge.available) return null
        val problemHandle = runCatching { NativeEval.createHandle(p) }.getOrDefault(0L)
        if (problemHandle == 0L) return null
        val job = CpsatBridge.nativeCpsatCreate(problemHandle)
        if (job == 0L) { NativeBridge.nativeDestroyProblem(problemHandle); return null }
        var flat: IntArray? = null
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val thread = Thread({
            flat = runCatching { CpsatBridge.nativeCpsatRangeFix(job, NativeEval.flatten(board), spot.staff, spot.shift, PER_SPOT_MS / 1000.0, workers, SEED) }.getOrNull()
        }, "magi-cpsat-range").also { it.isDaemon = true; it.start() }
        var stopped = false
        while (thread.isAlive) {
            if (shouldStop()) { stopped = true; CpsatBridge.nativeCpsatStop(job) }
            thread.join(200L)
        }
        CpsatBridge.nativeCpsatDestroy(job)
        NativeBridge.nativeDestroyProblem(problemHandle)
        val f = flat
        if (stopped || f == null) return null
        return Solved(if (f.size == 1 + p.S * p.T) NativeEval.unflatten(f.copyOfRange(1, f.size), p.S, p.T) else null)
    }

    private const val SEED = 77L
}
