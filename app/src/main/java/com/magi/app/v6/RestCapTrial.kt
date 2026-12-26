package com.magi.app.v6

import com.magi.app.model.MagiState
import kotlin.math.roundToInt

/**
 * 休の上限が 0 人の日を 1 日ずつ 1 人にして短く解き直し、良くなる日を探す（Issue 575）。計算だけ＝state・盤面・保存には書かない。
 * 見分け方の実測は `tools/loop/results/rest-cap-whatif-2026-12-25/`。
 */
object RestCapTrial {
    const val PER_DAY_MS = 10_000L
    /** 設定を変えずに同じ時間解き直した結果（対照）より重みがこの割合以上減った日を「良くなる」と言う。実測: 効く日 12〜43%、効かない日 0〜6%。 */
    const val CLEAR_DROP = 0.10

    /** 1 日分の結果。[drop]＝対照に対する重みの減り（0〜1、増えたら負）。 */
    data class Row(val day: Int, val restBefore: Int, val restAfter: Int, val hardControl: Int, val hard: Int, val drop: Double) {
        val helps: Boolean get() = hard < hardControl || (hard == hardControl && drop >= CLEAR_DROP)
        val dropPercent: Int get() = (drop * 100).roundToInt()
    }

    /** 解き直し 1 回。使えないビルドでは null。 */
    fun interface Solver { fun solve(state: MagiState, problem: Problem, board: Array<IntArray>, before: ViolationReport): Solved? }
    class Solved(val board: Array<IntArray>, val report: ViolationReport)

    /** 休の上限人数が 0 で、人数 2 の値だけで 1 人に上げられる日。休が無い・人数 2 を使わない設定では空。 */
    fun days(state: MagiState): List<Int> {
        val rest = restShiftIndex(state) ?: return emptyList()
        if (!state.use2Patterns) return emptyList()
        return (0 until state.dayCount).filter { j ->
            need(state.needDay2["$rest,$j"], state.shifts[rest].need2) == 0 && need(state.needDay1["$rest,$j"], state.shifts[rest].need1) <= 0
        }
    }

    private fun need(dayValue: String?, default: String): Int = dayValue?.trim()?.toIntOrNull() ?: default.trim().toIntOrNull() ?: -1

    fun raised(state: MagiState, day: Int): MagiState {
        val rest = restShiftIndex(state) ?: return state
        return state.copy(needDay2 = state.needDay2 + ("$rest,$day" to "1"))
    }

    /** 対照＝今の設定のまま同じ時間だけ解き直した採点。 */
    fun control(state: MagiState, board: Array<IntArray>, solver: Solver): ViolationReport? =
        solver.solve(state, Problem(state), board, UnifiedViolationChecker.check(state, board))?.report

    /** 設定を変えない解き直しだけではっきり良くなる勤務表か。真なら各日の差は「まだ途中」の分に埋もれて読めない（実測は history 3.727.184）。 */
    fun unsettled(before: ViolationReport, control: ViolationReport): Boolean =
        control.hard < before.hard || (control.hard == before.hard && before.weightedScore - control.weightedScore >= CLEAR_DROP * before.weightedScore && before.weightedScore > 0.0)

    fun tryDay(state: MagiState, board: Array<IntArray>, day: Int, control: ViolationReport, solver: Solver): Row? {
        val rest = restShiftIndex(state) ?: return null
        val s2 = raised(state, day)
        val r = solver.solve(s2, Problem(s2), board, UnifiedViolationChecker.check(s2, board)) ?: return null
        val drop = if (control.weightedScore > 0.0) (control.weightedScore - r.report.weightedScore) / control.weightedScore else 0.0
        return Row(day, board.count { it[day] == rest }, r.board.count { it[day] == rest }, control.hard, r.report.hard, drop)
    }

    /** 端末の CP-SAT で解く実体。違反が 1 つも無い盤面はそのまま返す。 */
    fun cpsat(shouldStop: () -> Boolean): Solver = Solver { st, p, b, before ->
        if (before.total <= 0) Solved(b, before)
        else CpsatResolve.polish(st, p, b, b, before, PER_DAY_MS, SEED, shouldStop = shouldStop)?.let { Solved(it.board, it.report) }
    }

    private const val SEED = 77L
}
