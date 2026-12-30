package com.magi.app.v6

import com.magi.app.model.C3Row
import com.magi.app.model.FreeDayRow
import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Range
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.ui.freeFloorDetail
import com.magi.app.ui.freeFloorHead
import com.magi.app.ui.freeFloorHelps
import com.magi.app.ui.freeFloorLanding
import com.magi.app.ui.freeFloorRowValue
import com.magi.app.v6.FreeDayFloor.Answer
import com.magi.app.v6.FreeDayFloor.Kind
import com.magi.app.v6.FreeDayFloor.Row
import com.magi.app.v6.FreeDayFloor.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「指定シフト以外の日」の不足の最少と理由。CP-SAT は差し替えて、外す条件・渡す引数・文を確かめる。 */
class FreeDayFloorTest {
    private fun state(
        need: String = "", needDay1: Map<String, String> = emptyMap(), wishes: Map<String, Int> = emptyMap(),
        cons3n: List<C3Row> = emptyList(), staffRange: Map<String, Range> = emptyMap(),
    ) = MagiState(
        startDate = "2026-01-05", endDate = "2026-01-11",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("A", "A", need, "")),
        groups = listOf(Group("G", "G")), staff = listOf(Staff("s0", 0), Staff("s1", 0)),
        use2Patterns = true, groupShift = listOf(listOf(1, 1)), groupShiftApt = emptyList(),
        // s0 は 7 日とも A＝「毎週 2 日は A 以外」に 2 日足りない
        schedule = listOf(List(7) { 1 }, List(7) { 0 }), wishes = wishes, staffRange = staffRange, needDay1 = needDay1, needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = cons3n, cons3m = emptyList(),
        cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        consFreeDay = listOf(FreeDayRow("G", listOf("A"), "毎週", "2")),
    )
    private fun MagiState.board() = schedule.toIntArray2D()

    @Test fun nowCountsMissingDays() = assertEquals(2, state().let { FreeDayFloor.now(it, it.board()) })

    @Test fun withoutRemovesOnlyItsOwnKindAndSkipsUnregistered() {
        val none = state()
        for (k in Kind.entries) assertNull("登録が無い条件は試さない: $k", FreeDayFloor.without(none, k))
        val seq = listOf(C3Row(listOf("A", "休")))
        val st = state(need = "1", needDay1 = mapOf("1,2" to "0"), wishes = mapOf("0,0" to 1), cons3n = seq, staffRange = mapOf("0,1" to Range("7", "7")))
        val need = FreeDayFloor.without(st, Kind.NEED)!!
        assertTrue(need.shifts.all { it.need1.isEmpty() && it.need2.isEmpty() } && need.needDay1.isEmpty())
        assertEquals(st.wishes to seq, need.wishes to need.cons3n)
        assertEquals(st.copy(wishes = emptyMap()), FreeDayFloor.without(st, Kind.WISH))
        assertEquals(st.copy(cons3n = emptyList()), FreeDayFloor.without(st, Kind.FORBIDDEN))
        assertEquals("回数の固定は解き方で外す", st, FreeDayFloor.without(st, Kind.FIXED_COUNT))
        assertNull("下限と上限が違えば固定ではない", FreeDayFloor.without(state(staffRange = mapOf("0,1" to Range("6", "7"))), Kind.FIXED_COUNT))
        assertNull(FreeDayFloor.without(state(staffRange = mapOf("0,1" to Range("", ""))), Kind.FIXED_COUNT))
    }

    /** 理由の計算は、必須の件数を最初の答えの件数でそろえる（外した設定で数え直さない）。 */
    @Test fun causesKeepTheHardCountOfTheFirstAnswer() {
        val calls = mutableListOf<String>()
        val solver = FreeDayFloor.Solver { _, _, cap, fixed, sec -> calls += "$cap $fixed $sec"; Answer(Span(1, 1), 3) }
        val st = state(need = "1", staffRange = mapOf("0,1" to Range("7", "7")))
        val base = FreeDayFloor.base(st, st.board(), solver)!!
        assertEquals(Row(Kind.NEED, Span(1, 1)), FreeDayFloor.cause(st, st.board(), base, Kind.NEED, solver))
        FreeDayFloor.cause(st, st.board(), base, Kind.FIXED_COUNT, solver)
        assertNull(FreeDayFloor.cause(st, st.board(), base, Kind.WISH, solver))
        assertEquals(listOf("-1 true 30.0", "3 true 5.0", "3 false 5.0"), calls)
        assertEquals("解けなければ「分からない」の行を出す", Row(Kind.NEED, null), FreeDayFloor.cause(st, st.board(), base, Kind.NEED) { _, _, _, _, _ -> null })
    }

    @Test fun headSaysOnlyWhatIsProven() {
        assertEquals("最少でも 7日 は残ります", freeFloorHead(8, Span(7, 7)))
        assertTrue(freeFloorDetail(8, Span(7, 7)).contains("多くて 1日"))
        assertEquals("いまの 10日 が最少です", freeFloorHead(10, Span(10, 10)))
        assertEquals("0日 にできます", freeFloorHead(1, Span(0, 0)))
        assertEquals("最少は 3〜12日 の間です", freeFloorHead(15, Span(3, 12)))
    }

    @Test fun rowSaysDaysOnlyWhenItSurelyHelps() {
        val base = Span(7, 7)
        fun v(s: Span?, b: Span = base) = freeFloorRowValue(b, Row(Kind.WISH, s))
        assertEquals("0日", v(Span(0, 0)))
        assertEquals("5日以下", v(Span(2, 5)))
        assertEquals("変わらない", v(Span(7, 7)))
        assertEquals("分かりませんでした", v(Span(5, 7)))
        assertEquals("分かりませんでした", v(null))
        assertEquals("元の最少が決まっていなければ、変わらないとは言わない", "分かりませんでした", v(Span(12, 12), Span(3, 12)))
        assertFalse(freeFloorHelps(Span(3, 12), Row(Kind.WISH, Span(5, 5))))
        assertTrue(freeFloorHelps(base, Row(Kind.WISH, Span(2, 5))))
    }

    @Test fun rowsOpenTheirOwnSettings() {
        assertEquals(listOf("yr_ws1", null, "yr_cons", "yr_count"), Kind.entries.map { freeFloorLanding(it).section })
        assertEquals(listOf(2, 0, 2, 2), Kind.entries.map { freeFloorLanding(it).scope })
    }
}
