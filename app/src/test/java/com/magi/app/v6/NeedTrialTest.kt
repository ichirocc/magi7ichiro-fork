package com.magi.app.v6

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.model.StateParser
import com.magi.app.ui.NEED_TRIAL_INTRO
import com.magi.app.ui.NeedTrialView
import com.magi.app.ui.REST_CAP_UNSETTLED
import com.magi.app.ui.needTrialProgress
import com.magi.app.ui.needTrialRowHead
import com.magi.app.ui.needTrialRowPeople
import com.magi.app.ui.needTrialSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 必要人数を 1 か所ずつ 1 人減らして試す。CP-SAT は差し替えて、所の選び方・比べ方・文を確かめる。 */
class NeedTrialTest {
    private fun state(need1: String = "1", need2: String = "", use2: Boolean = true, wishes: Map<String, Int> = emptyMap(), needDay1: Map<String, String> = emptyMap()) = MagiState(
        startDate = "2026-01-01", endDate = "2026-01-04",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("A", "A", need1, need2)),
        groups = listOf(Group("G", "G")), staff = listOf(Staff("s0", 0), Staff("s1", 0)),
        use2Patterns = use2, groupShift = listOf(listOf(1, 1)), groupShiftApt = emptyList(),
        // s0 は 4 日続けて勤務＝「4 日に休 1 回」が 1 件。どの日の A も s0 の 1 人だけ
        schedule = listOf(listOf(1, 1, 1, 1), listOf(0, 0, 0, 0)), wishes = wishes, staffRange = emptyMap(), needDay1 = needDay1, needDay2 = emptyMap(),
        cons1 = listOf(com.magi.app.model.C1Row("4", "休", "1")), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(),
        cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
    )
    private fun report(weighted: Double, hard: Int = 0): ViolationReport {
        val st = state()
        return UnifiedViolationChecker.check(st, st.schedule.toIntArray2D()).copy(weightedScore = weighted, hard = hard)
    }
    private fun row(day: Int, drop: Double, hard: Int = 0, hardControl: Int = 0) = NeedTrial.Row(NeedTrial.Spot(day, 1), 1, 0, hardControl, hard, drop)
    private fun MagiState.spots() = NeedTrial.candidates(this, schedule.toIntArray2D())

    @Test fun candidatesAreFullyUsedNeedsWhereOneFewerHelps() {
        assertEquals(setOf(0, 1, 2, 3), state().spots().map { it.day }.toSet())
        assertTrue(state().spots().all { it.shift == 1 })
        assertEquals("希望で固定した日は外せない", setOf(1, 2, 3), state(wishes = mapOf("0,0" to 1)).spots().map { it.day }.toSet())
        assertEquals("必要人数 0 の日は減らせない", setOf(0, 1, 3), state(needDay1 = mapOf("1,2" to "0")).spots().map { it.day }.toSet())
        assertEquals("人数 2 が人数 1 より少ないと、人数 1 を減らしても外せない", emptyList<NeedTrial.Spot>(), state(need1 = "1", need2 = "0").spots())
        assertEquals("今の人数が足りていない所は対象外", emptyList<NeedTrial.Spot>(), state(need1 = "2").spots())
    }

    /** 量った減りは、減らした設定で採点し直した値と合う（必須の数え方のずれを見つける）。 */
    @Test fun candidatesOnRealDataAreAtMostOnePerDayAndReallyReachable() {
        val st = StateParser.parse(javaClass.classLoader!!.getResourceAsStream("golden_state.json")!!.bufferedReader().readText())!!
        val b = st.schedule.toIntArray2D()
        val key = b.map { it.toList() }
        val spots = NeedTrial.candidates(st, b)
        assertEquals("入力の盤面は変えない", key, b.map { it.toList() })
        assertEquals(NeedTrial.MAX_SPOTS, spots.size)
        assertEquals(spots.size, spots.map { it.day }.distinct().size)
        val p = Problem(st)
        for (s in spots) {
            val low = NeedTrial.lowered(st, s)
            val q = Problem(low)
            assertEquals(p.need1[s.shift][s.day] - 1, q.need1[s.shift][s.day])
            val got = b.count { it[s.day] == s.shift }
            assertEquals(0, q.covUCell(s.shift, s.day, got - 1))
            val before = UnifiedViolationChecker.check(low, b)
            val better = (0 until p.S).filter { !p.wishLocked(it, s.day) }.any { u ->
                fun tryAll(c: Array<IntArray>) = p.placeable[u].any { k ->
                    c[u][s.day] = k
                    UnifiedViolationChecker.check(low, c).let { r -> r.hard <= before.hard && r.weightedScore < before.weightedScore }
                }
                tryAll(b.copy2D()) || (0 until p.S).any { i -> b[i][s.day] == s.shift && i != u && !p.wishLocked(i, s.day) && p.mayPlaceAt(i, s.day, b[u][s.day]) && tryAll(b.copy2D().also { it[i][s.day] = b[u][s.day] }) }
            }
            assertTrue("${s.day + 1}日 ${st.shifts[s.shift].kigou}", better)
        }
    }

    @Test fun trySpotLowersOnlyThatNeedAndDoesNotTouchTheInput() {
        val st = state(need2 = "1")
        val board = st.schedule.toIntArray2D()
        var seen: MagiState? = null
        val r = NeedTrial.trySpot(st, board, NeedTrial.Spot(2, 1), report(200.0)) { s, _, b, _ ->
            seen = s
            RestCapTrial.Solved(b.copy2D().also { it[0][2] = 0 }, report(150.0))
        }!!
        assertEquals(mapOf("1,2" to "0"), seen!!.needDay1)
        assertEquals("人数 2 は残す", st.needDay2, seen!!.needDay2)
        assertEquals(1, board[0][2])
        assertEquals(1 to 0, r.before to r.after)
        assertEquals(25, r.dropPercent)
        assertTrue(r.helps)
        assertNull(NeedTrial.trySpot(st, board, NeedTrial.Spot(2, 1), report(200.0)) { _, _, _, _ -> null })
    }

    @Test fun helpsNeedsAClearDropAndNoNewHard() {
        assertFalse(row(0, 0.06).helps)
        assertTrue(row(0, 0.12).helps)
        assertFalse("必須が増えた所は良くならない", row(0, 0.40, hard = 1).helps)
        assertTrue("必須が減れば良くなる", row(0, -0.20, hardControl = 1).helps)
    }

    @Test fun texts() {
        val sy = listOf("休", "A"); val d0 = "2026-01-01"
        assertEquals("人手がちょうどの日とシフトから、効きそうな所を最大 8か所選びます。1か所ずつ必要人数を 1 人減らして組み直し、良くなるかを調べます（最大で約90秒）。", NEED_TRIAL_INTRO)
        assertEquals("1/2(金) A：要調整の重みが約36%減る", needTrialRowHead(row(1, 0.36), d0, sy))
        assertEquals("1/2(金) A：必須違反が減る", needTrialRowHead(row(1, 0.36, hardControl = 1), d0, sy))
        assertEquals("この日の A 1人→0人", needTrialRowPeople(row(1, 0.36), sy))
        val good = row(1, 0.3); val flat = row(2, 0.01)
        fun view(total: Int?, vararg r: NeedTrial.Row, running: Boolean = false) = NeedTrialView(r.toList(), total, running, stale = false, failed = false)
        fun sum(v: NeedTrialView) = needTrialSummary(v, d0, sy)
        assertEquals("試す所を選んでいます…", needTrialProgress(view(null, running = true)))
        assertEquals("試しています… 1/3か所", needTrialProgress(view(3, good, running = true)))
        assertNull(sum(view(2, good, running = true)))
        assertNull(sum(view(1, good)))
        assertEquals("はっきりとは良くならなかった所：1/3 A", sum(view(2, good, flat)))
        assertEquals("試した1か所は、1 人減らしてもはっきりとは良くなりませんでした。", sum(view(1, flat)))
        assertEquals("途中で止めました（3か所のうち 1か所を試しました）。", sum(view(3, good)))
        assertEquals("1 人減らすだけで良くなりそうな所は見つかりませんでした。", sum(view(0)))
        assertEquals("止めました。まだどこも試していません。", sum(view(null)))
        assertEquals(REST_CAP_UNSETTLED, sum(view(3).copy(unsettled = true)))
        assertNull(sum(view(3).copy(failed = true)))
    }
}
