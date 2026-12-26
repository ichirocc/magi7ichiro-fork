package com.magi.app.v6

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.model.StateParser
import com.magi.app.ui.RestCapView
import com.magi.app.ui.REST_CAP_UNSETTLED
import com.magi.app.ui.restCapIntro
import com.magi.app.ui.restCapRowHead
import com.magi.app.ui.restCapRowPeople
import com.magi.app.ui.restCapSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 休の上限を 1 日ずつ上げて試す（Issue 575）。CP-SAT は差し替えて、日の選び方・比べ方・文を確かめる。 */
class RestCapTrialTest {
    private fun state(needDay2: Map<String, String>, use2: Boolean = true, needDay1: Map<String, String> = emptyMap(), restNeed2: String = "") = MagiState(
        startDate = "2026-01-01", endDate = "2026-01-04",
        shifts = listOf(Shift("休", "休", "", restNeed2, ShiftRole.Rest), Shift("A", "A", "", "")),
        groups = listOf(Group("G", "G")), staff = listOf(Staff("s0", 0), Staff("s1", 0)),
        use2Patterns = use2, groupShift = listOf(listOf(1, 1)), groupShiftApt = emptyList(),
        schedule = listOf(listOf(0, 1, 1, 1), listOf(1, 1, 1, 1)), wishes = emptyMap(), staffRange = emptyMap(), needDay1 = needDay1, needDay2 = needDay2,
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(),
        cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
    )
    private fun report(weighted: Double, hard: Int = 0): ViolationReport {
        val st = state(emptyMap())
        return UnifiedViolationChecker.check(st, st.schedule.toIntArray2D()).copy(weightedScore = weighted, hard = hard)
    }
    private fun row(day: Int, drop: Double, before: Int = 1, after: Int = 2, hard: Int = 0, hardControl: Int = 0) =
        RestCapTrial.Row(day, before, after, hardControl, hard, drop)

    @Test fun daysAreThoseWhoseRestCapIsZero() {
        assertEquals(listOf(1, 3), RestCapTrial.days(state(mapOf("0,1" to "0", "0,2" to "1", "0,3" to "0", "1,0" to "0"))))
        assertEquals("月の値が 0 で、日の値が 2 の日だけ外れる", listOf(0, 1, 3), RestCapTrial.days(state(mapOf("0,2" to "2"), restNeed2 = "0")))
        assertEquals("人数 2 を使わない設定", emptyList<Int>(), RestCapTrial.days(state(mapOf("0,1" to "0"), use2 = false)))
        assertEquals("人数 1 が 1 人以上なら上限 0 ではない", emptyList<Int>(), RestCapTrial.days(state(mapOf("0,1" to "0"), needDay1 = mapOf("0,1" to "1"))))
    }

    /** 選ぶ日は最適化器が休を置かない日（dayCapZero）と一致し、上げると外れる。 */
    @Test fun daysMatchTheOptimizersZeroCapOnRealData() {
        val st = StateParser.parse(javaClass.classLoader!!.getResourceAsStream("sept2026_state.json")!!.bufferedReader().readText())!!
        val rest = restShiftIndex(st)!!
        val p = Problem(st)
        val days = RestCapTrial.days(st)
        assertTrue(days.isNotEmpty())
        assertEquals((0 until p.T).filter { p.dayCapZero!![it * p.K + rest] }, days)
        for (d in days) assertEquals(days - d, RestCapTrial.days(RestCapTrial.raised(st, d)))
    }

    @Test fun tryDayComparesWithTheControlAndDoesNotTouchTheInput() {
        val st = state(mapOf("0,0" to "0"))
        val board = st.schedule.toIntArray2D()
        var seen: MagiState? = null
        val r = RestCapTrial.tryDay(st, board, 0, report(200.0)) { s, _, b, _ ->
            seen = s
            RestCapTrial.Solved(b.copy2D().also { it[1][0] = 0 }, report(150.0))
        }!!
        assertEquals("1", seen!!.needDay2["0,0"])
        assertEquals("0", st.needDay2["0,0"])
        assertEquals(1, board[1][0])
        assertEquals(1 to 2, r.restBefore to r.restAfter)
        assertEquals(25, r.dropPercent)
        assertTrue(r.helps)
        assertNull(RestCapTrial.tryDay(st, board, 0, report(200.0)) { _, _, _, _ -> null })
    }

    @Test fun helpsNeedsAClearDropAndNoNewHard() {
        assertFalse(row(0, 0.06).helps)
        assertTrue(row(0, 0.12).helps)
        assertFalse("必須が増えた日は良くならない", row(0, 0.40, hard = 1).helps)
        assertTrue("必須が減れば良くなる", row(0, -0.20, hard = 0, hardControl = 1).helps)
    }

    @Test fun boardThatStillImprovesWithoutAnyChangeIsNotCompared() {
        assertTrue(RestCapTrial.unsettled(report(449_028.0), report(254_673.0)))
        assertFalse(RestCapTrial.unsettled(report(69_813.0), report(67_800.0)))
        assertTrue("必須が減った", RestCapTrial.unsettled(report(100.0, hard = 1), report(100.0)))
        assertFalse(RestCapTrial.unsettled(report(0.0), report(0.0)))
    }

    @Test fun texts() {
        assertEquals("休の上限が 0 人の日が 7日あります。1日ずつ上限を 1 人にして組み直し、良くなるかを調べます（約80秒）。", restCapIntro(7))
        assertEquals("1/2(金)：要調整の重みが約36%減る", restCapRowHead(row(1, 0.36), "2026-01-01"))
        assertEquals("1/2(金)：必須違反が減る", restCapRowHead(row(1, 0.36, hardControl = 1), "2026-01-01"))
        assertEquals("この日に休む人 2人→4人（上限 1 人を超えます）", restCapRowPeople(row(1, 0.36, before = 2, after = 4)))
        assertEquals("この日に休む人 0人→1人", restCapRowPeople(row(1, 0.36, before = 0, after = 1)))
        val good = row(1, 0.3); val flat = row(2, 0.01)
        fun view(total: Int, vararg r: RestCapTrial.Row, running: Boolean = false) = RestCapView(r.toList(), total, running, stale = false, failed = false)
        assertNull(restCapSummary(view(2, good, running = true), "2026-01-01"))
        assertNull(restCapSummary(view(1, good), "2026-01-01"))
        assertEquals("はっきりとは良くならなかった日：1/3", restCapSummary(view(2, good, flat), "2026-01-01"))
        assertEquals("どの日も、上限を増やしてもはっきりとは良くなりませんでした。", restCapSummary(view(1, flat), "2026-01-01"))
        assertEquals("途中で止めました（3日のうち 1日を試しました）。", restCapSummary(view(3, good), "2026-01-01"))
        assertEquals(REST_CAP_UNSETTLED, restCapSummary(view(3).copy(unsettled = true), "2026-01-01"))
        assertNull(restCapSummary(view(3).copy(failed = true), "2026-01-01"))
        assertEquals("止めました。まだどの日も試していません。", restCapSummary(view(3), "2026-01-01"))
    }
}
