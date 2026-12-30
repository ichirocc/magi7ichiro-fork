package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 「指定シフト以外の日」（freeDay）の不足が最少で何日残るかと、何がそれを決めているかを CP-SAT で求める。計算だけ＝state・盤面・保存には書かない。
 * 最少は「必須違反を今より増やさず、固定した回数（下限＝上限）を今より目標から離さない」ときの値で、ほかの要調整は見ない。
 * 理由は、条件を 1 種類ずつ無かったことにして最少を数え直し、減るかどうかで言う。
 */
object FreeDayFloor {
    const val BASE_SEC = 30.0
    const val CAUSE_SEC = 5.0

    enum class Kind { NEED, WISH, FORBIDDEN, FIXED_COUNT }

    /** 最少は [lo]〜[hi] 日。等しければ証明済み。 */
    data class Span(val lo: Int, val hi: Int) { val proven: Boolean get() = lo == hi }

    /** [kind] を無かったことにしたときの最少（null＝時間内に分からなかった）。 */
    data class Row(val kind: Kind, val span: Span?)

    class Answer(val span: Span, val hard: Int)

    /** 1 回分を解く。[hardCap]＝必須の件数の上限（負＝盤面の今の件数）。解けなければ null。 */
    fun interface Solver { fun solve(state: MagiState, board: Array<IntArray>, hardCap: Int, fixedCounts: Boolean, seconds: Double): Answer? }

    fun now(state: MagiState, board: Array<IntArray>): Int = UnifiedViolationChecker.check(state, board).breakdown["freeDay"] ?: 0

    /** [kind] の条件を外した設定（[Kind.FIXED_COUNT] だけは設定でなく解き方で外す）。その条件が登録されていなければ null。 */
    fun without(state: MagiState, kind: Kind): MagiState? = when (kind) {
        Kind.NEED -> if (state.needDay1.isEmpty() && state.needDay2.isEmpty() && state.shifts.all { it.need1.isBlank() && it.need2.isBlank() }) null
            else state.copy(shifts = state.shifts.map { it.copy(need1 = "", need2 = "") }, needDay1 = emptyMap(), needDay2 = emptyMap())
        Kind.WISH -> if (state.wishes.isEmpty() && state.extWishes.isEmpty()) null else state.copy(wishes = emptyMap(), extWishes = emptyList())
        Kind.FORBIDDEN -> if (state.cons3n.isEmpty() && state.cons3w.isEmpty()) null else state.copy(cons3n = emptyList(), cons3w = emptyList())
        Kind.FIXED_COUNT -> state.takeIf { st -> st.staffRange.values.any { it.lo.isNotBlank() && it.lo.trim() == it.hi.trim() } }
    }

    fun base(state: MagiState, board: Array<IntArray>, solver: Solver): Answer? = solver.solve(state, board, -1, true, BASE_SEC)

    /** 理由 1 つ分。登録が無い条件は null＝行を出さない。 */
    fun cause(state: MagiState, board: Array<IntArray>, base: Answer, kind: Kind, solver: Solver): Row? {
        val st = without(state, kind) ?: return null
        return Row(kind, solver.solve(st, board, base.hard, kind != Kind.FIXED_COUNT, CAUSE_SEC)?.span)
    }

    /** CP-SAT で解く。使えないビルドでは null。 */
    fun cpsat(shouldStop: () -> Boolean): Solver = Solver { st, board, hardCap, fixedCounts, seconds ->
        if (!CpsatBridge.available || shouldStop()) return@Solver null
        val handle = runCatching { NativeEval.createHandle(Problem(st)) }.getOrDefault(0L)
        if (handle == 0L) return@Solver null
        val job = CpsatBridge.nativeCpsatCreate(handle)
        var out: LongArray? = null
        try {
            if (job == 0L) return@Solver null
            val flat = NativeEval.flatten(board)
            val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            val thread = Thread({ out = runCatching { CpsatBridge.nativeCpsatFreeDayFloor(job, flat, hardCap.toLong(), fixedCounts, seconds, workers) }.getOrNull() }, "magi-freeday-floor")
                .also { it.isDaemon = true; it.start() }
            while (thread.isAlive) {
                if (shouldStop()) CpsatBridge.nativeCpsatStop(job)
                thread.join(200L)
            }
        } finally {
            if (job != 0L) CpsatBridge.nativeCpsatDestroy(job)
            NativeBridge.nativeDestroyProblem(handle)
        }
        val v = out?.takeIf { it.size == 3 && it[1] >= 0 } ?: return@Solver null
        Answer(Span(v[0].toInt(), v[1].toInt()), v[2].toInt())
    }
}
