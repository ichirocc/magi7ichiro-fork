package com.magi.app.v6

import com.magi.app.model.MagiState
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * 希望を 1 件ずつ外し、その日の前後 [HALF] 日×全員を解き直して、相談すると勤務表が良くなる希望を探す。計算だけ＝state・盤面・保存には書かない。
 * 比べる元は、何も外さずに同じ日を解き直した結果。見込みと作り直した結果の比べは `tools/loop/results/covo-floor-2026-12-30/`。
 */
object WishConsult {
    const val HALF = 3
    const val PER_SOLVE_MS = 4_000L

    data class Cell(val staff: Int, val day: Int, val shift: Int)

    /** 1 件分の結果。[drop]＝元の盤面の重みに対する、比べる元からの減り（増えたら負）。 */
    data class Row(val cell: Cell, val hardControl: Int, val hard: Int, val drop: Double) {
        val helps: Boolean get() = hard < hardControl || (hard == hardControl && drop >= RestCapTrial.CLEAR_DROP)
        val dropPercent: Int get() = (drop * 100).roundToInt()
    }

    /** [unsettled]＝何も外さない解き直しだけではっきり良くなった日がある（[RestCapTrial.unsettled]）。 */
    data class Outcome(val rows: List<Row>, val unsettled: Boolean)

    /** [days] ×全員を解き直した盤面。良くならなければ [board] のまま、使えないビルドでは null。 */
    fun interface Solver { fun solve(state: MagiState, problem: Problem, board: Array<IntArray>, before: ViolationReport, days: IntRange): Array<IntArray>? }

    /** 試す希望（実現できる希望だけ。手動固定のマスは外しても動かないので除く）。日の順。 */
    fun cells(state: MagiState): List<Cell> {
        val p = cachedProblem(state)
        return (0 until p.T).flatMap { j -> (0 until p.S).filter { p.wishFixed(it, j) && !p.pinned(it, j) }.map { Cell(it, j, p.wish[it][j]) } }
    }

    fun without(state: MagiState, c: Cell): MagiState = state.copy(wishes = state.wishes - "${c.staff},${c.day}")

    /** [threads] 本で並べて試す。[onDone] は 1 件終わるごとに、終わった分だけを渡して呼ぶ（別スレッドから）。解けなければ null。 */
    suspend fun run(
        state: MagiState, board: Array<IntArray>, cells: List<Cell>, threads: Int, solver: Solver,
        shouldStop: () -> Boolean, onDone: (List<Row>) -> Unit = {},
    ): Outcome? {
        val before = UnifiedViolationChecker.check(state, board)
        val days = cells.map { it.day }.distinct()
        val controls = parallel(days, threads, shouldStop) { solved(state, board, it, solver) } ?: return null
        val byDay = days.zip(controls).toMap()
        if (controls.any { it != null && RestCapTrial.unsettled(before, it) }) return Outcome(emptyList(), unsettled = true)
        val rows = ArrayList<Row>()
        parallel(cells, threads, shouldStop) { c ->
            val control = byDay[c.day] ?: return@parallel null
            solved(without(state, c), board, c.day, solver)?.let { after ->
                val drop = if (before.weightedScore > 0.0) (control.weightedScore - after.weightedScore) / before.weightedScore else 0.0
                val row = Row(c, control.hard, after.hard, drop)
                synchronized(rows) { rows += row; onDone(rows.toList()) }
                row
            }
        } ?: return null
        return Outcome(synchronized(rows) { rows.toList() }, unsettled = false)
    }

    private fun solved(state: MagiState, board: Array<IntArray>, day: Int, solver: Solver): ViolationReport? {
        val p = Problem(state)
        val before = UnifiedViolationChecker.check(state, board)
        val b = solver.solve(state, p, board, before, (day - HALF).coerceAtLeast(0)..(day + HALF).coerceAtMost(p.T - 1)) ?: return null
        val after = UnifiedViolationChecker.check(state, b)
        return if (CpsatResolve.adoptable(p, board, board, before, b, after)) after else before
    }

    /** 順に取り出して並べて計算する。止められたら残りは null のまま、どれかが解けなければ全体が null。 */
    private suspend fun <A, B : Any> parallel(items: List<A>, threads: Int, shouldStop: () -> Boolean, f: (A) -> B?): List<B?>? {
        val out = arrayOfNulls<Any>(items.size)
        val next = AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        coroutineScope {
            repeat(threads.coerceIn(1, items.size.coerceAtLeast(1))) {
                launch {
                    while (!shouldStop() && !failed.get()) {
                        val x = next.getAndIncrement()
                        if (x >= items.size) break
                        val r = f(items[x])
                        if (r == null && !shouldStop()) failed.set(true)
                        out[x] = r
                    }
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return if (failed.get()) null else out.map { it as B? }
    }

    /** 端末の CP-SAT で解く実体（1 件 1 本）。 */
    fun cpsat(shouldStop: () -> Boolean): Solver = Solver { _, p, b, before, days ->
        if (before.total <= 0) b
        else CpsatResolve.run(p, b, PER_SOLVE_MS / 1000.0, 1, SEED, days = days, shouldStop = shouldStop)?.board
    }

    fun threads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private const val SEED = 77L
}
