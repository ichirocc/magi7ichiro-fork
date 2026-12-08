package com.magi.app.v6

import com.magi.app.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 指定シフト以外の日（freeDay）: 期間ごとに、グループの各職員が指定シフト以外の日を必要日数以上（3.727.146）。 */
class FreeDayRuleTest {
    private fun wins(period: String) = FreeDayRule.windows(period, "2026-12-01", 31)?.map { it[0] to it[1] }

    @Test fun periodsAreMondayStartWeeksAndDayRanges() {
        // 2026-12-01 は火曜＝1 週目は 12/1〜12/6、3 週目は 12/14〜12/20
        assertEquals(listOf(13 to 19), wins("第3週"))
        assertEquals(listOf(0 to 5, 6 to 12, 13 to 19, 20 to 26, 27 to 30), wins("毎週"))
        assertEquals(listOf(0 to 2, 13 to 19), wins("14-20、12/1〜12/3"))
        assertEquals(listOf(13 to 19), wins("第３週, 第3週"))
        assertEquals(listOf(9 to 9), wins("10"))
        assertNull(wins("第6週"))
        assertNull(wins("第99999999999週"))
        assertNull(wins("20-14"))
        assertNull(wins("来週"))
        assertNull(wins(""))
    }

    private val k = 4   // 0 休・1 有・2 D・3 A

    private fun rule(period: String, min: String, banned: Set<Int> = setOf(0, 1)): FreeDay {
        val w = FreeDayRule.windows(period, "2026-12-01", 31)!!
        val n = min.toInt()
        return FreeDay(0, BooleanArray(k) { it in banned }, w.flatMap { listOf(it[0], it[1], minOf(n, it[1] - it[0] + 1)) }.toIntArray())
    }

    @Test fun deficitCountsMissingDaysPerWindowAndClampsShortWeeks() {
        val row = IntArray(31) { 0 }
        assertEquals(1, FreeDayRule.deficit(row, rule("第3週", "1")))
        row[15] = 3
        assertEquals(0, FreeDayRule.deficit(row, rule("第3週", "1")))
        row[16] = -1                                                            // 空きセルも指定以外
        assertEquals(0, FreeDayRule.deficit(row, rule("第3週", "2")))
        assertEquals(1, FreeDayRule.deficit(row, rule("第3週", "3")))
        // 毎週 5 日: 最終週は 4 日しか無い＝必要 4。週ごとの不足 5+5+(5-2)+5+4
        assertEquals(5 + 5 + 3 + 5 + 4, FreeDayRule.deficit(row, rule("毎週", "5")))
        val marks = ArrayList<Int>()
        FreeDayRule.violatingCells(row, rule("第3週", "3")) { marks.add(it) }
        assertEquals(listOf(13, 14, 17, 18, 19), marks)
    }

    private fun randomState(rng: Random): MagiState {
        val s = 6; val t = 31
        return MagiState(
            startDate = "2026-12-01", endDate = "2026-12-31",
            shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("有", "有", "", ""), Shift("D", "D", "1", "1"), Shift("A", "A", "1", "")),
            groups = listOf(Group("柳", "柳"), Group("G1", "G1")), staff = (0 until s).map { Staff("s$it", it % 2, it % 2) },
            use2Patterns = true, groupShift = listOf(List(k) { 1 }, List(k) { 1 }),
            groupShiftApt = listOf(List(k) { "" }, List(k) { "" }),
            schedule = List(s) { List(t) { rng.nextInt(k + 1) - 1 } },
            wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
            consFreeDay = listOf(
                FreeDayRow("柳", listOf("有", "休", "D"), "第3週", "2"),
                FreeDayRow("G1", listOf("休"), "毎週", "5"),
                FreeDayRow("柳", listOf("A"), "1-10, 12/20〜12/31", "6"),
            ),
        )
    }

    @Test fun checkerEvaluatorAndTierAgree() {
        val rng = Random(20261208)
        var saw = false
        repeat(300) {
            val st = randomState(rng)
            val p = Problem(st)
            assertEquals(3, p.consFreeDay.size)
            val b = normalizeSchedule(st.schedule.map { it.toIntArray() }.toTypedArray(), p)
            val r = UnifiedViolationChecker.check(st, b)
            val bd = HashMap<String, Long>()
            Evaluator(p).fullEvalParts(b, bd)
            assertEquals((r.breakdown["freeDay"] ?: 0).toLong(), bd["freeDay"] ?: 0L)
            val manual = p.consFreeDay.sumOf { c -> (0 until p.S).sumOf { i -> if (p.sgrp[i] == c.groupIdx) FreeDayRule.deficit(b[i], c) else 0 } }
            assertEquals(manual, r.breakdown["freeDay"] ?: 0)
            assertEquals(manual, TierObjective.t1PerStaff(p, b).getValue("freeDay").sum())
            if (manual > 0) saw = true
        }
        assertTrue(saw)
    }

    @Test fun deltaMatchesFull() {
        val rng = Random(11)
        repeat(20) {
            val p = Problem(randomState(rng))
            val ev = Evaluator(p)
            val de = DeltaEvaluator(p)
            de.reset(randomState(rng).schedule.map { r -> IntArray(r.size) { maxOf(0, r[it]) } }.toTypedArray())
            repeat(3_000) {
                val i = rng.nextInt(p.S); val j = rng.nextInt(p.T)
                val old = de.at(i, j)
                de.apply(i, j, rng.nextInt(k))
                assertEquals(ev.fullEval(de.snapshot()), de.score())
                if (rng.nextBoolean()) { de.apply(i, j, old); assertEquals(ev.fullEval(de.snapshot()), de.score()) }
            }
            val bd = HashMap<String, Long>()
            ev.fullEvalParts(de.snapshot(), bd)
            assertEquals(bd["freeDay"] ?: 0L, de.familyRaw()["freeDay"])
        }
    }

    @Test fun unreadableRowsAreReportedNotEvaluated() {
        val st = randomState(Random(1)).copy(consFreeDay = listOf(
            FreeDayRow("無い", listOf("休"), "毎週", "1"), FreeDayRow("柳", listOf("無"), "毎週", "1"),
            FreeDayRow("柳", listOf("休"), "来週", "1"), FreeDayRow("柳", listOf("休"), "毎週", "0"),
        ))
        val p = Problem(st)
        assertEquals(0, p.consFreeDay.size)
        assertEquals(4, p.unresolvedRows.count { it.first == "指定シフト以外の日" })
    }

    @Test fun csvAndJsonRoundTripKeepRows() {
        val st = randomState(Random(5))
        val r = ConstraintsCsvIO.parse(ConstraintsCsvIO.build(st), st)!!
        assertEquals(st.consFreeDay, r.state.consFreeDay)
        assertEquals(0, r.rejected)
        val back = StateParser.parse(StateParser.serialize(st, st.schedule.map { it.toIntArray() }.toTypedArray()))
        assertEquals(st.consFreeDay, back.consFreeDay)
    }

    @Test fun renamesAndRefCountsFollowRows() {
        val st = randomState(Random(6))
        assertEquals(2, Ws1Ops.shiftRefCount(st, "休"))
        assertEquals(2, Ws1Ops.groupRefCount(st, "柳"))
        assertTrue(StateFingerprint.of(st) != StateFingerprint.of(st.copy(consFreeDay = emptyList())))
    }
}
