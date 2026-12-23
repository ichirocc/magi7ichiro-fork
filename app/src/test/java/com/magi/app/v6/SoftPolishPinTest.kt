package com.magi.app.v6

import com.magi.app.model.C1Row
import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Range
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「要調整を減らせるか試す」の研磨は、下限＝上限の回数固定を動かさない。採点では固定も罰の 1 つなので、守らせないと別の違反と引き換えに崩れる。 */
class SoftPolishPinTest {
    /** 休は 2 回に固定。「2 日の窓に休 1 回以上」は 7 日で休が 3 回要る＝固定を 1 回越えると採点は良くなる。 */
    private fun state(row: List<Int>) = MagiState(
        startDate = "2026-07-01", endDate = "2026-07-07",
        shifts = listOf(Shift("休", "休", "0", "", ShiftRole.Rest), Shift("A", "A", "0", "")),
        groups = listOf(Group("G0", "G0")), staff = listOf(Staff("s0", 0)), use2Patterns = false,
        groupShift = listOf(listOf(1, 1)), groupShiftApt = listOf(listOf("", "")),
        schedule = listOf(row), wishes = emptyMap(), staffRange = mapOf("0,0" to Range("2", "2")), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = listOf(C1Row("2", "休", "1")), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    private fun rests(b: Array<IntArray>) = b[0].count { it == 0 }
    private fun polish(st: MagiState, keepPins: Boolean): SearchPolish.PolishResult {
        var left = 20_000
        return runBlocking { SearchPolish.hf80PostPolish(st, cachedProblem(st).initialAssignment(), 1, 7L, shouldStop = { --left < 0 }, keepPins = keepPins) }
    }

    @Test fun aPinnedCountStaysWhereItIsWhileTheRestImproves() {
        val st = state(listOf(0, 0, 1, 1, 1, 1, 1))
        val before = UnifiedViolationChecker.check(st, cachedProblem(st).initialAssignment())
        assertEquals("固定を守らせなければ休は 3 回になる", 3, rests(polish(st, keepPins = false).schedule))
        val kept = polish(st, keepPins = true)
        assertEquals(2, rests(kept.schedule))
        assertTrue("固定の中でも窓の不足は減らせる", betterReport(kept.report, before))
        assertEquals(2, rests(runBlocking { V6NativeOptimizer.softPolishOnly(st, cachedProblem(st).initialAssignment(), 1) }))
    }

    @Test fun aCountAlreadyOffItsPinNeverMovesFurtherAway() {
        val st = state(listOf(0, 1, 1, 1, 1, 1, 1))
        val kept = polish(st, keepPins = true)
        assertTrue("1 回から 2 回へ近づくのはよいが、3 回を越えて離れない", rests(kept.schedule) in 2..3)
    }
}
