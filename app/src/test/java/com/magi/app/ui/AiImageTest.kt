package com.magi.app.ui

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.v6.ScheduleCsvBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 勤務表の画像を読んだ AI の答えの照合（[AiImage]、3.727.157）。通るのは今のデータにある記号で日数が合う行だけ。 */
class AiImageTest {
    private val days = 5
    private val st = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-05",
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("夜勤", "Dﾃ", "", ""), Shift("日勤A", "Aｱ", "", "")),
        groups = listOf(Group("G", "G")),
        staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 0)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1)), groupShiftApt = listOf(listOf("", "", "")),
        schedule = List(2) { List(days) { 0 } }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    private fun ok(staff: Int, out: String): AiImage.Row = (AiImage.parseRow(st, staff, out) as AiImage.RowRead.Ok).row

    @Test fun rowIsMatchedByWidthFoldedSymbolsAndWishMarks() {
        // 全角カナ・全角英字・全角の区切り・氏名つき・読めない記号（B9）
        val row = ok(0, "佐藤直美、休*,Ｄテ, Aア＊,B9,")
        assertEquals(listOf(0, 1, 2, -1, -1), row.cells.map { it.shift })
        assertEquals(listOf(true, false, true, false, false), row.cells.map { it.wish })
        assertEquals(listOf(Triple(0, 0, 0), Triple(0, 2, 2)), AiImage.wishes(listOf(row)).map { Triple(it.staff, it.day, it.shift) })
    }

    @Test fun wrongLengthAbsentAndUnreadableRowsAreNotTaken() {
        assertTrue(AiImage.parseRow(st, 0, "休,休,休,休") is AiImage.RowRead.Bad)
        assertTrue(AiImage.parseRow(st, 0, "休,休,休,休,休,休,休") is AiImage.RowRead.Bad)
        assertTrue(AiImage.parseRow(st, 0, "X,Y,Z,W,V") is AiImage.RowRead.Bad)
        assertEquals(AiImage.RowRead.Absent, AiImage.parseRow(st, 0, "なし"))
        assertEquals(AiImage.RowRead.Absent, AiImage.parseRow(st, 0, " \n"))
    }

    @Test fun monthComesFromTheFirstWeekdayAndLength() {
        // 2026-12 は 1 日が火曜・31 日。今のデータ（2026-12）にいちばん近い月を選ぶ
        assertEquals(java.time.YearMonth.of(2026, 12), AiImage.parseMonth(st, "火|31"))
        assertEquals(java.time.YearMonth.of(2026, 10), AiImage.parseMonth(st, "木曜|３１"))
        assertEquals(java.time.YearMonth.of(2027, 6), AiImage.parseMonth(st, "火|30|2027|6"))
        // 書かれた年月が曜日と合わなければ、曜日と日数から決め直す
        assertEquals(java.time.YearMonth.of(2026, 12), AiImage.parseMonth(st, "火|31|2025|3"))
        assertEquals(null, AiImage.parseMonth(st, "わかりません"))
        assertTrue(AiImage.summary(st, AiImage.Read(emptyList(), emptyList(), 0, java.time.YearMonth.of(2026, 10))).any { it.startsWith("⚠") })
    }

    @Test fun csvGoesThroughTheScheduleImportAndKeepsUnreadCells() {
        val rows = listOf(ok(1, "Dﾃ,B9,Aｱ,休,Dﾃ"))
        val base = Array(2) { IntArray(days) { 2 } }
        val res = ScheduleCsvBridge.parse(AiImage.csv(st, rows), st, base)
        assertEquals(1, res.matched)
        assertEquals(listOf(1, 2, 2, 0, 1), res.schedule[1].toList())
        assertEquals(listOf(2, 2, 2, 2, 2), res.schedule[0].toList())
        assertEquals(0, res.unknownCells)
        assertEquals(2, AiImage.summary(st, AiImage.Read(rows, listOf(0 to "日数が合いません"), 0)).count { "取り込みません" in it })
    }
}
