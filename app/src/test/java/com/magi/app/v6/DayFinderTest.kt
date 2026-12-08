package com.magi.app.v6

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import org.junit.Assert.assertEquals
import org.junit.Test

/** 指定シフト以外にできる日を探す（[DayFinder]、3.727.145）。勤務表は変えない。 */
class DayFinderTest {
    // 休・D・A。s0 は毎日 D、s1 は毎日 A、s2 は毎日 休で 1 日目だけ希望 休（固定）。s3 は別グループで毎日 A
    private val st = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-03",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("D", "D", "", ""), Shift("A", "A", "", "")),
        groups = listOf(Group("柳", "柳"), Group("桐", "桐")), staff = (0..3).map { Staff("s$it", if (it < 3) 0 else 1, 0) },
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1), listOf(1, 1, 1)), groupShiftApt = listOf(listOf("", "", ""), listOf("", "", "")),
        schedule = listOf(List(3) { 1 }, List(3) { 2 }, List(3) { 0 }, List(3) { 2 }), wishes = mapOf("2,0" to 0), staffRange = emptyMap(),
        needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    @Test fun findsAlreadySwapAndBlocked() {
        val b = st.schedule.map { it.toIntArray() }.toTypedArray()
        val before = b.map { it.copyOf() }
        val r = DayFinder.find(st, b, listOf(0, 1, 2), 0..2, setOf(0, 1))
        val day0 = r.first { it.day == 0 }
        assertEquals(DayFinder.Kind.SWAP, day0.cells[0].kind)          // s0 は別グループの s3（A）と入れ替えて A
        assertEquals(2, day0.cells[0].shift)
        assertEquals(3, day0.cells[0].partner)                         // 対象の s1 とは入れ替えない（s1 が D になるため）
        assertEquals(DayFinder.Kind.ALREADY, day0.cells[1].kind)       // s1 はすでに A
        assertEquals(DayFinder.Kind.BLOCKED, day0.cells[2].kind)       // s2 は希望の固定
        assertEquals(2, day0.ok)
        // 2・3 日目: s2 も A にしたいが A を持つ相手は s1（対象・D は渡せない）と s3（s0 が使用済み）だけ＝できない
        val day1 = r.first { it.day == 1 }
        assertEquals(DayFinder.Kind.BLOCKED, day1.cells[2].kind)
        assertEquals(before.map { it.toList() }, b.map { it.toList() })   // 勤務表は変えない
    }
}
