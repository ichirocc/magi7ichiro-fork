package com.magi.app.ui

import com.magi.app.model.ExtWish
import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.ManualPin
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.ui.PhotoGrid.Hue
import com.magi.app.v6.ScheduleCsvBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 写真から読めた勤務表を、選んだとおりに今のデータへ重ねる所（[PhotoMerge]）。氏名は架空。 */
class PhotoMergeTest {
    private val days = 5
    private val st = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-05",
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("夜勤", "Dﾃ", "", ""), Shift("日勤A", "Aｱ", "", "")),
        groups = listOf(Group("北", "北"), Group("南", "南")),
        staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 1)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 0), listOf(1, 0, 1)), groupShiftApt = listOf(listOf("", "", ""), listOf("", "", "")),
        schedule = List(2) { List(days) { 0 } }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )
    private val sched get() = Array(2) { IntArray(days) }
    private val dot = PhotoGrid.Picture(IntArray(1), 1, 1)
    private fun mark(shift: Int, sure: Boolean, word: String) = PhotoRead.Mark(shift, sure, word, dot, 1)

    /** 佐藤＝休(黄) Dﾃ(緑) C2 ？ 空／登録に無い人＝Aｱ 休(灰) 空 空 C2。記号の番号: 0 休・1 Dﾃ・2 Aｱ・3 C2（未登録）・4 読めない字。 */
    private val photo = PhotoRead.Photo(
        listOf(PhotoRead.Line(0, "佐藤 直美", 0, true, dot), PhotoRead.Line(1, "高田 望", -1, false, dot)),
        listOf(mark(0, true, "休"), mark(1, true, "Dテ"), mark(2, true, "Aア"), mark(-1, false, "C2"), mark(-1, false, "")),
        listOf(intArrayOf(0, 1, 3, 4, -1), intArrayOf(2, 0, -1, -1, 3)),
        listOf(listOf(Hue.YELLOW, Hue.GREEN, null, null, Hue.YELLOW), listOf(null, Hue.GREY, null, null, null)),
        mapOf(0 to "梅", 1 to ""), days, true)

    private fun shifts(m: PhotoMerge.Merged, r: Int = 0) = m.rows[r].cells.map { it.shift }
    private fun wishes(m: PhotoMerge.Merged, r: Int = 0) = m.rows[r].cells.map { it.wish }

    @Test fun nothingUnknownIsTakenUntilItIsChosen() {
        val m = PhotoMerge.merge(st, sched, photo, PhotoMerge.Choice())
        assertNull(m.problem); assertNull(m.base)
        assertEquals(listOf(0), m.rows.map { it.staff })
        assertEquals(listOf(0, 1, -1, -1, -1), shifts(m))
        assertEquals(listOf("", "", "C2", "?", ""), m.rows[0].cells.map { it.unread })
        // 既定で希望になるのは黄色系と灰色系。空のマスは色があっても希望にしない
        assertEquals(listOf(true, false, false, false, false), wishes(m))
        assertEquals(listOf(3, 4), PhotoMerge.toCheck(photo).sorted())
    }

    @Test fun pinnedCellsStayAndReplacedWishesAreCounted() {
        val held = st.copy(manualPins = listOf(ManualPin(0, 1, 2), ManualPin(0, 0, 0)), wishes = mapOf("0,0" to 1))
        val m = PhotoMerge.merge(held, sched, photo, PhotoMerge.Choice())
        assertNull(m.base)
        // 固定と同じ記号のマス（1 日）はそのまま入れ、違うマス（2 日）は入れない
        assertEquals(listOf(0, -1, -1, -1, -1), shifts(m))
        assertEquals(listOf("手で固定した 1マスは変えません", "今の希望シフトのうち 1件は、写真の記号に置き換わります"), m.changes)
    }

    @Test fun coloursAndSingleCellsAreChosenByTheUser() {
        val m = PhotoMerge.merge(st, sched, photo, PhotoMerge.Choice(hues = setOf(Hue.GREEN), wish = mapOf((0 to 0) to true, (0 to 1) to false), cells = mapOf((0 to 3) to 2, (0 to 0) to 1), marks = mapOf(3 to 2)))
        assertEquals(listOf(1, 1, 2, 2, -1), shifts(m))
        assertEquals(listOf(true, false, false, false, false), wishes(m))
        // 拡張希望の指定日は希望にしない
        val ext = PhotoMerge.merge(st.copy(extWishes = listOf(ExtWish(0, listOf("2026-12-01"), listOf("Dﾃ")))), sched, photo, PhotoMerge.Choice())
        assertEquals(false to 1, ext.rows[0].cells[0].wish to ext.rows[0].blockedWishes)
    }

    @Test fun newSymbolsPeopleAndGroupsAreAddedTogether() {
        val c = PhotoMerge.Choice(marks = mapOf(3 to PhotoMerge.NEW), staff = mapOf(1 to PhotoMerge.NEW), units = mapOf(0 to PhotoMerge.NEW), people = mapOf(1 to 1))
        val m = PhotoMerge.merge(st, sched, photo, c)
        assertNull(m.problem)
        val base = m.base!!.state
        assertEquals(listOf("休", "Dﾃ", "Aｱ", "C2"), base.shifts.map { it.kigou })
        assertEquals("" to "", base.shifts[3].need1 to base.shifts[3].need2)
        assertEquals(listOf("北", "南", "梅"), base.groups.map { it.name })
        assertEquals(listOf("佐藤 直美" to 2, "山本昌幸" to 1, "高田 望" to 1), base.staff.map { it.name to it.groupIdx })
        // 新しいグループは、入る人が今担当できるシフトと写真で付いたシフト。今あるグループは、足した記号だけが増える
        assertEquals(listOf(listOf(1, 1, 0, 0), listOf(1, 0, 1, 1), listOf(1, 1, 0, 1)), base.groupShift)
        assertEquals(base.shifts.size, base.groupShiftApt[2].size)
        assertEquals(listOf("シフトを 1つ", "グループを 1つ", "職員を 1名", "1名のグループ"), m.changes.map { it.substringBefore("追加").substringBefore("を変え") })
        assertEquals(listOf(0, 1, 3, -1, -1) to listOf(2, 0, -1, -1, 3), shifts(m, 0) to shifts(m, 1))
        // 勤務表 CSV（重ね合わせ）で、足した職員の行にも入る。読めなかったマスは今の値のまま
        val res = ScheduleCsvBridge.parse(AiImage.csv(base, m.rows), base, m.base!!.schedule)
        assertEquals(2, res.matched)
        assertEquals(listOf(listOf(0, 1, 3, 0, 0), listOf(0, 0, 0, 0, 0), listOf(2, 0, 0, 0, 3)), res.schedule.map { it.toList() })
        // 元のデータは変わらない
        assertEquals(3 to 2, st.shifts.size to st.staff.size)
    }

    @Test fun choicesThatCannotBeImportedSayWhy() {
        fun problem(c: PhotoMerge.Choice) = PhotoMerge.merge(st, sched, photo, c).problem.orEmpty()
        assertTrue("グループを選んで" in problem(PhotoMerge.Choice(staff = mapOf(1 to PhotoMerge.NEW))))
        assertTrue("2つ当てて" in problem(PhotoMerge.Choice(staff = mapOf(1 to 0))))
        assertTrue("同じ名前" in problem(PhotoMerge.Choice(staff = mapOf(1 to PhotoMerge.NEW), names = mapOf(1 to "佐藤直美"), people = mapOf(1 to 0))))
        assertTrue("もう登録" in problem(PhotoMerge.Choice(marks = mapOf(3 to PhotoMerge.NEW), markNames = mapOf(3 to "休"))))
        assertTrue("記号を入れて" in problem(PhotoMerge.Choice(marks = mapOf(4 to PhotoMerge.NEW))))
        assertTrue("取り込む職員がいません" in problem(PhotoMerge.Choice(staff = mapOf(0 to PhotoMerge.SKIP))))
    }

    @Test fun theAiGuessesOnlyLettersThatCouldNotBeRead() {
        assertEquals(listOf(0), PhotoMerge.rowsForAi(photo))
        fun ai(vararg k: Int) = mapOf(0 to AiImage.Row(0, k.map { AiImage.Cell(it, false) }))
        val g = PhotoMerge.guessed(photo, ai(0, 1, 2, 2, 0))
        assertEquals(-1, g.marks[3].shift)
        assertEquals(2 to false, g.marks[4].shift to g.marks[4].sure)
        // 日がずれた答えは使わない
        assertEquals(-1, PhotoMerge.guessed(photo, ai(1, 0, 2, 2, 0)).marks[4].shift)
    }

    @Test fun struckCellsAreNeverGuessedByTheAi() {
        val p = PhotoRead.Photo(photo.lines, photo.marks.mapIndexed { m, k -> if (m == 4) PhotoRead.Mark(-1, false, "", dot, 1, struck = true) else k }, photo.cells, photo.hues, photo.units, days, true)
        assertEquals(emptyList<Int>(), PhotoMerge.rowsForAi(p))
        val g = PhotoMerge.guessed(p, mapOf(0 to AiImage.Row(0, listOf(0, 1, 2, 2, 0).map { AiImage.Cell(it, false) })))
        assertEquals(-1, g.marks[4].shift)
        assertEquals(listOf(3, 4), PhotoMerge.toCheck(g).sorted())
    }

    @Test fun theSummaryNamesWhatIsLeftAndWhatChanges() {
        val now = AiImage.Session(null, photo = photo)
        val s = AiImage.photoSummary(st, sched, now)!!
        assertTrue(s.lines.any { "読めない記号 1個（C2）" in it } && "希望シフトは 1件です" in s.lines)
        assertTrue("日付の見出し" !in s.lines.joinToString())
        assertTrue(AiImage.photoSummary(st, sched, now.copy(choice = PhotoMerge.Choice(staff = mapOf(1 to 0))))!!.problem != null)
    }
}
