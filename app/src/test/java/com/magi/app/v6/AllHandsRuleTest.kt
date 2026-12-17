package com.magi.app.v6

import com.magi.app.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 全員がそろう日（allHands）: 期間ごとに、グループの全員が除くシフト以外に就く日を必要日数以上（3.727.156）。 */
class AllHandsRuleTest {
    private val k = 4   // 0 休・1 有・2 D・3 A

    private fun rule(period: String, days: String, banned: Set<Int> = setOf(0, 1)): AllHands {
        val w = FreeDayRule.windows(period, "2026-12-01", 31)!!
        val n = days.toInt()
        return AllHands(0, BooleanArray(k) { it in banned }, w.flatMap { listOf(it[0], it[1], minOf(n, it[1] - it[0] + 1)) }.toIntArray())
    }

    @Test fun deficitCountsMissingAllInDaysAndMarksTheClosestDay() {
        // 3 人とも第3週（12/14〜12/20）は D。そこから 2 人目の 12/15 を休、3 人目の 12/15 を休・12/16 を有にする
        val a = Array(3) { IntArray(31) { 2 } }
        val m = intArrayOf(0, 1, 2)
        assertEquals(0, AllHandsRule.deficit(a, m, rule("第3週", "7")))
        a[1][14] = 0; a[2][14] = 0; a[2][15] = 1
        assertEquals(2, AllHandsRule.deficit(a, m, rule("第3週", "7")))   // そろう日は 5 日
        assertEquals(0, AllHandsRule.deficit(a, m, rule("第3週", "5")))
        a[2][13] = -1                                                        // 空きは出勤でない
        assertEquals(1, AllHandsRule.deficit(a, m, rule("第3週", "5")))
        assertEquals(0, AllHandsRule.deficit(a, intArrayOf(), rule("第3週", "7")))   // 職員のいないグループは数えない
        // 足りない窓では、出勤していない人がいちばん少ない日（同数なら早い日）の、出勤していない人だけに印
        for (j in 13..19) a[0][j] = 0
        val marks = ArrayList<Pair<Int, Int>>()
        AllHandsRule.violatingCells(a, m, rule("第3週", "1")) { i, j -> marks.add(i to j) }
        assertEquals(listOf(0 to 16), marks)
    }

    @Test fun matchesBruteForceOnRandomBoards() {
        val rng = Random(20261216)
        repeat(2_000) {
            val s = 1 + rng.nextInt(5); val m = IntArray(s) { it }
            val a = Array(s) { IntArray(31) { if (rng.nextInt(5) == 0) rng.nextInt(k + 1) - 1 else 2 + rng.nextInt(2) } }
            val c = rule(listOf("毎週", "第2週", "1-10, 12/20〜12/31", "15")[rng.nextInt(4)], "${1 + rng.nextInt(4)}", setOf(rng.nextInt(k)))
            var want = 0
            val marks = ArrayList<Pair<Int, Int>>(); val wantMarks = ArrayList<Pair<Int, Int>>()
            for (t in c.wins.indices step 3) {
                val days = c.wins[t]..c.wins[t + 1]
                fun absent(j: Int) = m.filter { val x = a[it][j]; x < 0 || c.banned[x] }
                val ok = days.count { absent(it).isEmpty() }
                if (ok < c.wins[t + 2]) {
                    want += c.wins[t + 2] - ok
                    val best = days.filter { absent(it).isNotEmpty() }.minByOrNull { absent(it).size }!!
                    absent(best).forEach { wantMarks.add(it to best) }
                }
            }
            assertEquals(want, AllHandsRule.deficit(a, m, c))
            AllHandsRule.violatingCells(a, m, c) { i, j -> marks.add(i to j) }
            assertEquals(wantMarks, marks)
        }
    }

    private fun randomState(rng: Random): MagiState {
        val s = 6; val t = 31
        return MagiState(
            startDate = "2026-12-01", endDate = "2026-12-31",
            shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("有", "有", "", ""), Shift("D", "D", "1", "1"), Shift("A", "A", "1", "")),
            groups = listOf(Group("柳", "柳"), Group("G1", "G1")), staff = (0 until s).map { Staff("s$it", it % 2, it % 2) },
            use2Patterns = true, groupShift = listOf(List(k) { 1 }, List(k) { 1 }),
            groupShiftApt = listOf(List(k) { "" }, List(k) { "" }),
            schedule = List(s) { List(t) { if (rng.nextInt(4) == 0) rng.nextInt(k + 1) - 1 else 2 + rng.nextInt(2) } },
            wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
            consAllHands = listOf(
                AllHandsRow("柳", listOf("有", "休"), "第3週", "2"),
                AllHandsRow("G1", listOf("休"), "毎週", "3"),
                AllHandsRow("柳", listOf("A"), "1-10, 12/20〜12/31", "4"),
            ),
        )
    }

    @Test fun checkerAndEvaluatorAgree() {
        val rng = Random(20261216)
        var saw = false
        repeat(300) {
            val st = randomState(rng)
            val p = Problem(st)
            assertEquals(3, p.consAllHands.size)
            val b = normalizeSchedule(st.schedule.map { it.toIntArray() }.toTypedArray(), p)
            val r = UnifiedViolationChecker.check(st, b)
            val bd = HashMap<String, Long>()
            Evaluator(p).fullEvalParts(b, bd)
            assertEquals((r.breakdown["allHands"] ?: 0).toLong(), bd["allHands"] ?: 0L)
            val manual = p.consAllHands.sumOf { c -> AllHandsRule.deficit(b, p.groupMembers[c.groupIdx], c) }
            assertEquals(manual, r.breakdown["allHands"] ?: 0)
            if (manual > 0) saw = true
        }
        assertTrue(saw)
    }

    @Test fun deltaMatchesFull() {
        val rng = Random(12)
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
            assertEquals(bd["allHands"] ?: 0L, de.familyRaw()["allHands"])
        }
    }

    @Test fun unreadableRowsAreReportedNotEvaluated() {
        val st = randomState(Random(1)).copy(consAllHands = listOf(
            AllHandsRow("無い", listOf("休"), "毎週", "1"), AllHandsRow("柳", listOf("無"), "毎週", "1"),
            AllHandsRow("柳", listOf("休"), "来週", "1"), AllHandsRow("柳", listOf("休"), "毎週", "0"),
        ))
        val p = Problem(st)
        assertEquals(0, p.consAllHands.size)
        assertEquals(4, p.unresolvedRows.count { it.first == "全員がそろう日" })
    }

    @Test fun csvAndJsonRoundTripKeepRows() {
        val st = randomState(Random(5))
        val r = ConstraintsCsvIO.parse(ConstraintsCsvIO.build(st), st)!!
        assertEquals(st.consAllHands, r.state.consAllHands)
        assertEquals(0, r.rejected)
        val back = StateParser.parse(StateParser.serialize(st, st.schedule.map { it.toIntArray() }.toTypedArray()))
        assertEquals(st.consAllHands, back.consAllHands)
    }

    @Test fun renamesAndRefCountsFollowRows() {
        val st = randomState(Random(6))
        assertEquals(2, Ws1Ops.shiftRefCount(st, "休"))
        assertEquals(2, Ws1Ops.groupRefCount(st, "柳"))
        assertTrue(StateFingerprint.of(st) != StateFingerprint.of(st.copy(consAllHands = emptyList())))
    }
}
