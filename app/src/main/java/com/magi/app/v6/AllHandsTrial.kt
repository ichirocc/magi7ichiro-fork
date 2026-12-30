package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 「全員がそろう日」がそろわない期間を 1 つずつそろえて組み直し、代わりに何が悪くなるかを出す。計算だけ＝state・盤面・保存には書かない。
 * 作成では、そろえるほうが点が悪い期間は残る。残す・そろえるは人が選ぶ（実測 `tools/loop/results/allhands-cpsat-2026-12-30/`）。
 */
object AllHandsTrial {
    const val PER_GAP_MS = 10_000L

    /** そろわない期間。[rule]＝`Problem.consAllHands` の行、[win]＝その行の窓（0 始まり）、[from]〜[to]＝日（両端を含む）、[short]＝足りない日数。 */
    data class Gap(val rule: Int, val win: Int, val group: Int, val from: Int, val to: Int, val short: Int)

    /** そろえた盤面。[days]＝そろう日、[diff]＝族ごとの件数の増減、[changed]＝変わるマス。[before]/[after]＝要調整の重み（必須の分を除く）。 */
    class Fix(val board: Array<IntArray>, val days: List<Int>, val shortAfter: Int, val before: Double, val after: Double, val diff: Map<String, Int>, val changed: Int)

    /** [fix] が null＝そろえ方が見つからなかった。 */
    class Row(val gap: Gap, val fix: Fix?)

    fun gaps(p: Problem, board: Array<IntArray>): List<Gap> = p.consAllHands.flatMapIndexed { r, c ->
        val m = p.groupMembers[c.groupIdx]
        if (m.isEmpty()) emptyList() else (0 until c.wins.size / 3).mapNotNull { w ->
            val short = c.wins[w * 3 + 2] - fullDays(p, board, r, w).size
            if (short > 0) Gap(r, w, c.groupIdx, c.wins[w * 3], c.wins[w * 3 + 1], short) else null
        }
    }

    private fun fullDays(p: Problem, board: Array<IntArray>, rule: Int, win: Int): List<Int> {
        val c = p.consAllHands[rule]
        return (c.wins[win * 3]..c.wins[win * 3 + 1]).filter { AllHandsRule.allIn(board, p.groupMembers[c.groupIdx], c, it) }
    }

    /** 1 つの期間を解く。[board] が null＝見つからなかった。解けないビルド・止めたときは [Solver.solve] が null。 */
    class Solved(val board: Array<IntArray>?)
    fun interface Solver { fun solve(problem: Problem, board: Array<IntArray>, gap: Gap): Solved? }

    /** 見つけた盤面は、必須を増やさず固定と希望を守り、その期間の不足が減ったものだけを採る。 */
    fun tryGap(state: MagiState, p: Problem, board: Array<IntArray>, before: ViolationReport, gap: Gap, solver: Solver): Row? {
        val cand = (solver.solve(p, board, gap) ?: return null).board ?: return Row(gap, null)
        val after = UnifiedViolationChecker.check(state, cand)
        val days = fullDays(p, cand, gap.rule, gap.win)
        val short = (p.consAllHands[gap.rule].wins[gap.win * 3 + 2] - days.size).coerceAtLeast(0)
        val ok = after.hard <= before.hard && short < gap.short && p.holdsManualPins(cand) && p.keepsWishPins(board, cand) &&
            p.keepsExtBan(board, cand) && !exactPinRegression(p, board, cand)
        if (!ok) return Row(gap, null)
        val diff = MirrorKeys.all.associateWith { (after.breakdown[it] ?: 0) - (before.breakdown[it] ?: 0) }.filterValues { it != 0 }
        return Row(gap, Fix(cand, days, short, soft(before), soft(after), diff, board.indices.sumOf { i -> board[i].indices.count { board[i][it] != cand[i][it] } }))
    }

    private fun soft(r: ViolationReport): Double = r.weightedScore - MirrorKeys.hard.sumOf { (r.breakdown[it] ?: 0) * ObjectiveWeights.of(it) }

    /** 端末の CP-SAT で解く実体。 */
    fun cpsat(shouldStop: () -> Boolean): Solver = Solver { p, board, gap -> run(p, board, gap, shouldStop) }

    private fun run(p: Problem, board: Array<IntArray>, gap: Gap, shouldStop: () -> Boolean): Solved? {
        if (!CpsatBridge.available) return null
        val problemHandle = runCatching { NativeEval.createHandle(p) }.getOrDefault(0L)
        if (problemHandle == 0L) return null
        val job = CpsatBridge.nativeCpsatCreate(problemHandle)
        if (job == 0L) { NativeBridge.nativeDestroyProblem(problemHandle); return null }
        var flat: IntArray? = null
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val thread = Thread({
            flat = runCatching { CpsatBridge.nativeCpsatAllHandsWeek(job, NativeEval.flatten(board), gap.rule, gap.win, PER_GAP_MS / 1000.0, workers, SEED) }.getOrNull()
        }, "magi-cpsat-allhands").also { it.isDaemon = true; it.start() }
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
