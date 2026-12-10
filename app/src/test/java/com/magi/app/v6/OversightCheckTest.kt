package com.magi.app.v6

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import org.junit.Assert.assertEquals
import org.junit.Test

/** 人が見落としやすい点（[OversightCheck]、3.727.149）: 中央値から外れた人・日だけを返す。有給など人数の無いシフトは休みに数える。 */
class OversightCheckTest {
    private val t = 14
    // 0: D を 7 連勤のあと休み／1: D と休を交互／2: 2 日だけ D／3: 全部「有」（勤務に数えない）
    private val sched = arrayOf(
        IntArray(t) { if (it < 7) 1 else 0 },
        IntArray(t) { if (it % 2 == 0) 1 else 0 },
        IntArray(t) { if (it == 3 || it == 10) 1 else 0 },
        IntArray(t) { 2 },
    )
    private val st = MagiState(
        startDate = "2026-12-07", endDate = "2026-12-20",   // 12/7 は月曜＝土日は 5・6・12・13 日目
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("日勤", "D", "1", ""), Shift("有給", "有", "", "")),
        groups = listOf(Group("G", "G")), skillGroups = listOf(Group("ベテラン", "V")),
        staff = listOf(Staff("一郎", 0, skillIdx = 0), Staff("二郎", 0), Staff("三郎", 0), Staff("四郎", 0)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1)), groupShiftApt = listOf(listOf("", "", "")),
        schedule = sched.map { it.toList() }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    @Test fun outliersAgainstTheMedianAreReported() {
        assertEquals(listOf(
            OversightCheck.Finding.LongRun(0, 7, 0, 1),
            OversightCheck.Finding.ShiftSpread(1, 0, 7, 3, 0),
            OversightCheck.Finding.ScatteredOff(1, 6, 0),
            OversightCheck.Finding.ThinDay(7, 0, 1),
            OversightCheck.Finding.SkillGap(0, (7 until 14).toList()),
        ), OversightCheck.find(st, sched))
    }

    @Test fun evenSchedulesReportNothing() {
        val even = Array(4) { i -> IntArray(t) { j -> if ((i + j) % 2 == 0) 1 else 0 } }
        val s = st.copy(skillGroups = emptyList(), staff = st.staff.map { it.copy(skillIdx = -1) })
        // 交互なので連勤・回数・1 日だけの休み・人数はそろう。土日の休みも 2 日ずつ
        assertEquals(emptyList<OversightCheck.Finding>(), OversightCheck.find(s, even))
    }
}
