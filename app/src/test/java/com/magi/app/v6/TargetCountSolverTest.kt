package com.magi.app.v6

import com.magi.app.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 目安の回数に近づける（[TargetCountSolver]、3.727.203）。 */
class TargetCountSolverTest {
    private val sched = listOf(List(14) { if (it < 9) 1 else 0 }, List(14) { if (it < 5) 1 else 0 })

    private fun state(apt: String, cons2: List<C2Row> = emptyList()) = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-14",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("D", "D", "", "")),
        groups = listOf(Group("G0", "G0")), staff = sched.indices.map { Staff("s$it", 0, 0) },
        use2Patterns = false, groupShift = listOf(List(2) { 1 }), groupShiftApt = listOf(listOf("", apt)),
        schedule = sched, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = cons2, cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )
    private fun board() = sched.map { it.toIntArray() }.toTypedArray()

    /** 差は、目安の回数との差の回数と、足りない個人の合計の件数。 */
    @Test fun gapCountsTargetsAndMissingTotals() {
        fun gap(st: MagiState) = TargetCountSolver.gapOf(UnifiedViolationChecker.check(st, board()))
        assertEquals(0L, gap(state("")))
        assertEquals(4L, gap(state("7")))   // 9 回と 5 回、目安 7 回
        assertEquals(5L, gap(state("7", listOf(C2Row("D", "8")))))   // 8 回に足りないのは 1 人
    }

    /** 差が無ければ CP-SAT を呼ばずに開始の盤面を返す（CP-SAT の無いホストでも null にならない）。 */
    @Test fun nothingToApproachReturnsTheStartBoard() {
        val r = TargetCountSolver.solve(state(""), board(), 1.0, 1) { false }!!
        assertTrue(r.noTarget)
        assertEquals(sched, r.board.map { it.toList() })
        assertEquals(0L, r.accepted)
    }
}
