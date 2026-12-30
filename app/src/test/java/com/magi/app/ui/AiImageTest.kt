package com.magi.app.ui

import com.magi.app.model.ExtWish
import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.v6.ScheduleCsvBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test fun shiftsOutsideTheGroupAreNamedBeforeImport() {
        val narrow = st.copy(groupShift = listOf(listOf(1, 0, 1)))
        val row = (AiImage.parseRow(narrow, 0, "休,Dﾃ*,Aｱ,Dﾃ,休") as AiImage.RowRead.Ok).row
        val lines = AiImage.summary(narrow, AiImage.Read(listOf(row), emptyList(), listOf(1)))
        assertTrue(lines.toString(), lines.any { it.startsWith("⚠ 担当外のシフトが 2個あります（佐藤 直美 2日 Dﾃ・佐藤 直美 4日 Dﾃ）") })
        assertTrue(AiImage.summary(st, AiImage.Read(listOf(row), emptyList(), listOf(1))).none { "担当外" in it })
    }

    @Test fun wrongLengthAbsentAndUnreadableRowsAreNotTaken() {
        assertTrue(AiImage.parseRow(st, 0, "休,休,休,休") is AiImage.RowRead.Bad)
        assertTrue(AiImage.parseRow(st, 0, "休,休,休,休,休,休,休") is AiImage.RowRead.Bad)
        assertTrue(AiImage.parseRow(st, 0, "X,Y,Z,W,V") is AiImage.RowRead.Bad)
        assertEquals(AiImage.RowRead.Absent, AiImage.parseRow(st, 0, "なし"))
        // 空の答えは「行が無い」とは言えない＝理由つきで取り込まない
        assertTrue(AiImage.parseRow(st, 0, " \n") is AiImage.RowRead.Bad)
    }

    @Test fun monthComesFromTheFirstWeekdayAndLength() {
        // 2026-12 は 1 日が火曜・31 日。今のデータ（2026-12）にいちばん近い月を選ぶ
        assertEquals(java.time.YearMonth.of(2026, 12), AiImage.parseMonth(st, "火|31"))
        assertEquals(java.time.YearMonth.of(2026, 10), AiImage.parseMonth(st, "木曜|３１"))
        assertEquals(java.time.YearMonth.of(2027, 6), AiImage.parseMonth(st, "火|30|2027|6"))
        // 書かれた年月が曜日と合わなければ、曜日と日数から決め直す
        assertEquals(java.time.YearMonth.of(2026, 12), AiImage.parseMonth(st, "火|31|2025|3"))
        assertEquals(null, AiImage.parseMonth(st, "わかりません"))
        assertTrue(AiImage.summary(st, AiImage.Read(emptyList(), emptyList(), emptyList(), java.time.YearMonth.of(2026, 10))).any { it.startsWith("⚠") })
    }

    @Test fun csvGoesThroughTheScheduleImportAndKeepsUnreadCells() {
        val rows = listOf(ok(1, "Dﾃ,B9,Aｱ,休,Dﾃ"))
        val base = Array(2) { IntArray(days) { 2 } }
        val res = ScheduleCsvBridge.parse(AiImage.csv(st, rows), st, base)
        assertEquals(1, res.matched)
        assertEquals(listOf(1, 2, 2, 0, 1), res.schedule[1].toList())
        assertEquals(listOf(2, 2, 2, 2, 2), res.schedule[0].toList())
        assertEquals(0, res.unknownCells)
        assertEquals(2, AiImage.summary(st, AiImage.Read(rows, listOf(0 to "日数が合いません"), emptyList())).count { "取り込みません" in it })
    }

    @Test fun blankCellsAreToldApartFromUnreadableSymbolsWhichAreNamed() {
        val lines = AiImage.summary(st, AiImage.Read(listOf(ok(0, "休,,B9,,Dﾃ"), ok(1, "休,B9,84,休,休")), emptyList(), emptyList()))
        assertTrue(lines.toString(), "読めない記号 3個（B9×2・84）は取り込みません（今の値のまま）" in lines && "空のセル 2個は今の値のままにします" in lines)
    }

    @Test fun staffWithTheSameNameAreNotRead() {
        // 空白だけ違う名前も同じ名前（勤務表 CSV の取込の照合と同じ）
        val same = st.copy(staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 0), Staff("佐藤直美", 0)), schedule = List(3) { List(days) { 0 } })
        assertEquals(setOf(0, 2), AiImage.sameNamed(same))
        assertEquals(emptySet<Int>(), AiImage.sameNamed(st))
    }

    @Test fun colouredCellOnAnExtWishDayIsNotAWishAndIsCounted() {
        val ext = st.copy(extWishes = listOf(ExtWish(0, listOf("2026-12-02"), listOf("Dﾃ"))))
        val row = (AiImage.parseRow(ext, 0, "休*,休*,Aｱ,休,休") as AiImage.RowRead.Ok).row
        assertEquals(listOf(true, false, false, false, false), row.cells.map { it.wish })
        assertEquals(listOf(0 to 0), AiImage.wishes(listOf(row)).map { it.day to it.shift })
        assertTrue(AiImage.summary(ext, AiImage.Read(listOf(row), emptyList(), emptyList())).any { it == "拡張希望の指定日にある色つきのセル 1個は、希望に入れません" })
    }

    @Test fun colouredCellsThatDifferFromTheCurrentWishAreAnnounced() {
        val wished = st.copy(wishes = mapOf("0,0" to 2, "0,2" to 2))
        val lines = AiImage.summary(wished, AiImage.Read(listOf(ok(0, "休*,休,Aｱ*,休,休")), emptyList(), emptyList()))
        assertEquals(1, lines.count { it == "⚠ 色つきのセル 1個は今の希望と違います（希望として入れると置き換えます）" })
        assertTrue(AiImage.summary(st, AiImage.Read(listOf(ok(0, "休*,休,Aｱ*,休,休")), emptyList(), emptyList())).none { "今の希望と違います" in it })
    }

    @Test fun symbolsThatOnlyDifferByWidthOrCaseAreNotGuessed() {
        val twins = st.copy(shifts = st.shifts + Shift("早番", "a", "", "") + Shift("遅番", "A", "", ""), groupShift = listOf(listOf(1, 1, 1, 1, 1)), groupShiftApt = listOf(listOf("", "", "", "", "")))
        val row = (AiImage.parseRow(twins, 0, "a,A,Ａ,休,Dテ") as AiImage.RowRead.Ok).row
        assertEquals(listOf(3, 4, -1, 0, 1), row.cells.map { it.shift })
    }

    @Test fun symbolsWithACommaSurviveTheCsv() {
        val odd = st.copy(shifts = st.shifts + Shift("半日", "A,1", "", ""), groupShift = listOf(listOf(1, 1, 1, 1)), groupShiftApt = listOf(listOf("", "", "", "")))
        val rows = listOf(AiImage.Row(0, List(days) { AiImage.Cell(3, false) }))
        val res = ScheduleCsvBridge.parse(AiImage.csv(odd, rows), odd, Array(2) { IntArray(days) })
        assertEquals(List(days) { 3 }, res.schedule[0].toList())
    }

    @Test fun aShiftWithAnEmptySymbolDoesNotSwallowBlankCells() {
        // 記号が空のシフトは編集画面では作れないが、読み込んだデータにはあり得る
        val odd = st.copy(shifts = st.shifts + Shift("名無し", "", "", ""), groupShift = listOf(listOf(1, 1, 1, 1)), groupShiftApt = listOf(listOf("", "", "", "")))
        val row = (AiImage.parseRow(odd, 0, "休,,B9,*,Dﾃ") as AiImage.RowRead.Ok).row
        assertEquals(listOf(0, -1, -1, -1, 1), row.cells.map { it.shift })
        val res = ScheduleCsvBridge.parse(AiImage.csv(odd, listOf(row)), odd, Array(2) { IntArray(days) { 2 } })
        assertEquals(listOf(0, 2, 2, 2, 1), res.schedule[0].toList())
        assertTrue(AiImage.rowPrompt(odd, 0).trimEnd().endsWith("使える記号: 休, Dﾃ, Aｱ"))
    }

    @Test fun rowsThatMayBeOneDayOffAreNotTaken() {
        fun bad(out: String) = assertTrue(out, AiImage.parseRow(st, 0, out) is AiImage.RowRead.Bad)
        // 空のセルがある行で 1 個多い答え＝空の数え違いと末尾のカンマを見分けられない
        bad("休*,,,,Dﾃ,")
        // 先頭に氏名でない語が残り、末尾のセルが省かれて個数が合ってしまう答え
        bad("山本昌幸,休*,Dﾃ,Aｱ,休"); bad("佐藤,休*,Dﾃ,Aｱ,休"); bad("佐藤直美さん,休*,Dﾃ,Aｱ,休"); bad("3,休*,Dﾃ,Aｱ,休"); bad("佐藤直美,休*,Dﾃ,Aｱ,休")
        // 空のセルが無い行の末尾のカンマ・氏名つき・1 日目が空のセルは通す
        assertEquals(listOf(0, 0, 1, 2, 0), ok(0, "休,休,Dﾃ,Aｱ,休,").cells.map { it.shift })
        assertEquals(listOf(0, 1, 2, 0, 0), ok(0, "佐藤 直美,休*,Dﾃ,Aｱ,休,休").cells.map { it.shift })
        assertEquals(listOf(-1, 1, 2, 0, 0), ok(0, ",Dﾃ,Aｱ,休,休").cells.map { it.shift })
    }

    @Test fun aRowThatMayHaveLostACellIsFlaggedAndTwoRowsAreNotGuessed() {
        // 端の日が空の行: その日が空なのか、1 セル落として端にカンマを付けたのか見分けられない＝取り込むが札で確かめてもらう
        val tail = ok(0, "休,Dﾃ,Aｱ,休,")
        assertEquals(listOf(0, 1, 2, 0, -1), tail.cells.map { it.shift })
        assertTrue(tail.tailBlank)
        assertTrue(AiImage.summary(st, AiImage.Read(listOf(tail), emptyList(), listOf(1))).any { it.startsWith("⚠ 佐藤 直美の行は最後の日が空です") })
        // 読めないセル・ほかの日の空のセルがあっても付ける（1 セル落とした行は、もとの空のセルも残る）。端まで記号の行には付けない
        assertTrue(ok(0, "休,?,B9,休,").tailBlank); assertTrue(ok(0, "休,,Aｱ,休,").tailBlank)
        ok(0, ",Dﾃ,Aｱ,休,").let { assertTrue(it.headBlank && it.tailBlank) }; ok(0, ",休,Dﾃ,Aｱ,休").let { r -> assertTrue(r.headBlank && !r.tailBlank)
            assertTrue(AiImage.summary(st, AiImage.Read(listOf(r), emptyList(), listOf(1))).any { it.startsWith("⚠ 佐藤 直美の行は 1 日目が空です") }) }
        ok(0, "休,Dﾃ,Aｱ,休,休").let { assertTrue(!it.headBlank && !it.tailBlank) }
        // 空白で区切った 2 行の答えは、どちらがその職員の行か決めない
        assertEquals("答えが 2 行以上あります", (AiImage.parseRow(st, 0, "休 休 休 休 休\nDﾃ Dﾃ Dﾃ Dﾃ Dﾃ") as AiImage.RowRead.Bad).reason)
        assertEquals(listOf(0, 1, 2, 0, 0), ok(0, "休 Dﾃ Aｱ 休 休").cells.map { it.shift })
        // 画像から取り込めない理由には次の一手を添える
        assertTrue(AI_IMAGE_NOT_FROM_FIRST.endsWith(AI_IMAGE_USE_CSV))
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.REQUEST_TOO_LARGE, image = true).endsWith(AI_IMAGE_USE_CSV))
    }

    @Test fun bulletsAndBoldAreNotWishMarksAndTwoRowsAreNotGuessed() {
        // 「・」が記号のシフトの行は、頭の「・」を箇条書きの印として外さない（区切り・色の印が続くとき）
        val dot = st.copy(shifts = st.shifts + Shift("有給", "・", "", ""), groupShift = st.groupShift.map { it + 1 }, groupShiftApt = st.groupShiftApt.map { it + "" })
        for ((out, first) in listOf("・,Dﾃ,Aｱ,休,休" to "・", "・*,Dﾃ,Aｱ,休,休" to "・", "・休,Dﾃ,Aｱ,休,休" to "休", "・ 休,Dﾃ,Aｱ,休,休" to "休"))
            assertEquals(out, first, (AiImage.parseRow(dot, 0, out) as AiImage.RowRead.Ok).row.cells.first().shift?.let { dot.shifts[it].kigou })
        for (out in listOf("* 休,Dﾃ,Aｱ,休,休", "**休,Dﾃ,Aｱ,休,休**", "- 休,Dﾃ,Aｱ,休,休", "1. 休,Dﾃ,Aｱ,休,休", "・休,Dﾃ,Aｱ,休,休")) {
            val row = ok(0, out)
            assertEquals(out, listOf(0, 1, 2, 0, 0), row.cells.map { it.shift })
            assertTrue(out, row.cells.none { it.wish })
        }
        // 色の印は記号のすぐ後ろだけ。記号そのものに * が入るシフトはそのシフト
        val star = st.copy(shifts = st.shifts + Shift("特", "A*", "", ""), groupShift = listOf(listOf(1, 1, 1, 1)), groupShiftApt = listOf(listOf("", "", "", "")))
        val one = (AiImage.parseRow(star, 0, "A*,休,A**,*休,休 *") as AiImage.RowRead.Ok).row
        assertEquals(listOf(3, 0, 3, -1, 0), one.cells.map { it.shift })
        assertEquals(listOf(false, false, true, false, true), one.cells.map { it.wish })
        // 「A」と「A*」の両方があるデータの「A*」は、そのシフトか色つきの A か決めない（読めないセルにして札に出す。1 日目でも行は捨てない）
        val starred = st.copy(shifts = st.shifts + Shift("特", "A*", "", "") + Shift("早", "A", "", ""), groupShift = listOf(listOf(1, 1, 1, 1, 1)), groupShiftApt = listOf(listOf("", "", "", "", "")))
        val row = (AiImage.parseRow(starred, 0, "A*,A,A**,*休,休 *") as AiImage.RowRead.Ok).row
        assertEquals(listOf(-1, 4, 3, -1, 0), row.cells.map { it.shift })
        assertEquals(listOf(false, false, true, false, true), row.cells.map { it.wish })
        assertEquals("A*", row.cells[0].unread)
        assertTrue(AiImage.summary(starred, AiImage.Read(listOf(row), emptyList(), listOf(1))).any { it.contains("読めない記号") && it.contains("A*") })
        assertTrue(AiImage.parseRow(st, 0, "休,休,休,休,休\nDﾃ,Dﾃ,Dﾃ,Dﾃ,Dﾃ") is AiImage.RowRead.Bad)
        assertEquals(listOf(0, 0, 0, 0, 0), ok(0, "休,休,休,休,休\n休,休,休,休,休").cells.map { it.shift })
    }

    @Test fun aShorterMonthInThePhotoIsReadByItsOwnLength() {
        val dec = st.copy(endDate = "2026-12-31", schedule = List(2) { List(31) { 2 } })
        val nov = java.time.YearMonth.of(2026, 11)
        assertEquals(30, AiImage.askDays(dec, nov))
        assertEquals(31, AiImage.askDays(dec, null))
        assertEquals(31, AiImage.askDays(dec, java.time.YearMonth.of(2027, 1)))
        assertTrue(AiImage.rowPrompt(dec, 0, 30).contains("1 日から 30 日まで") && AiImage.rowPrompt(dec, 0, 30).contains("ちょうど 30 個"))
        val row = (AiImage.parseRow(dec, 0, List(30) { "休" }.joinToString(","), 30) as AiImage.RowRead.Ok).row
        val res = ScheduleCsvBridge.parse(AiImage.csv(dec, listOf(row)), dec, Array(2) { IntArray(31) { 2 } })
        assertEquals(List(30) { 0 } + 2, res.schedule[0].toList())
        assertTrue(AiImage.parseRow(dec, 0, List(31) { "休" }.joinToString(","), 30) is AiImage.RowRead.Bad)
        assertTrue(AiImage.summary(dec, AiImage.Read(listOf(row), emptyList(), listOf(1), nov)).contains("画像は 30 日までなので、31 日は取り込みません（今の値のまま）"))
        // 画像のほうが長いときは今のデータの日数まで読む
        val novData = st.copy(startDate = "2026-11-01", endDate = "2026-11-30", schedule = List(2) { List(30) { 2 } })
        assertEquals(30, AiImage.askDays(novData, java.time.YearMonth.of(2026, 12)))
        assertTrue(AiImage.summary(novData, AiImage.Read(emptyList(), emptyList(), emptyList(), java.time.YearMonth.of(2026, 12))).contains("今のデータは 30 日までなので、画像の 31 日は取り込みません"))
    }

    /** 2 人にまったく同じ行が返ったら知らせる（別の人の行を読んだ疑い）。取り込みは止めない＝同じ勤務の人もいる。 */
    @Test fun twoPeopleWithTheSameRowAreFlagged() {
        val dec = st.copy(endDate = "2026-12-31", schedule = List(2) { List(31) { 2 } })
        fun row(staff: Int, head: List<String>) = (AiImage.parseRow(dec, staff, (head + List(31 - head.size) { "休" }).joinToString(","), 31) as AiImage.RowRead.Ok).row
        fun twins(rows: List<AiImage.Row>) = AiImage.summary(dec, AiImage.Read(rows, emptyList(), emptyList())).filter { "すべて同じ" in it }
        assertEquals(listOf("⚠ 佐藤 直美・山本昌幸の行がすべて同じです。同じ勤務の人でなければ、1 人の行を2人ぶんに読んでいます（取り込む前に確かめてください）"),
            twins(listOf(row(0, listOf("Dﾃ", "Aｱ")), row(1, listOf("Dﾃ", "Aｱ")))))
        // 1 マスでも違う・読めたセルが少ない行には付けない
        assertEquals(emptyList<String>(), twins(listOf(row(0, listOf("Dﾃ", "Aｱ")), row(1, listOf("Dﾃ", "休")))))
        val few = List(3) { "休" } + List(28) { "?" }
        assertEquals(emptyList<String>(), twins(listOf(row(0, few), row(1, few))))
    }

    @Test fun tableRowsHeaderRowsAndUnsureCellsAreHandled() {
        // 表の行の形（両端に縦棒）: 個数の合う行は通し、1 個足りない行は通さない
        assertEquals(listOf(0, 1, 2, 0, 0), ok(0, "| 休 | Dﾃ | Aｱ | 休 | 休 |").cells.map { it.shift })
        assertEquals(listOf(-1, 1, 2, 0, -1), ok(0, "|  | Dﾃ | Aｱ | 休 |  |").cells.map { it.shift })
        assertTrue(AiImage.parseRow(st, 0, "| 休 | Dﾃ | Aｱ | 休 |") is AiImage.RowRead.Bad)
        // 記号に「日」や数字があるデータで、曜日の行・日付の行を読んだ答えは職員の行にしない
        val dec = st.copy(endDate = "2026-12-31", schedule = List(2) { List(31) { 0 } },
            shifts = st.shifts + Shift("日勤", "日", "", "") + Shift("1 番", "1", "", ""), groupShift = listOf(listOf(1, 1, 1, 1, 1)), groupShiftApt = listOf(listOf("", "", "", "", "")))
        val weekdays = List(31) { "火水木金土日月"[it % 7].toString() }.joinToString(",")
        assertEquals("曜日の行を読んだ答えでした", (AiImage.parseRow(dec, 0, weekdays) as AiImage.RowRead.Bad).reason)
        assertEquals("日付の行を読んだ答えでした", (AiImage.parseRow(dec, 0, (1..31).joinToString(",")) as AiImage.RowRead.Bad).reason)
        // 「日」が続くだけの行・番号の記号が並ぶだけの行は本物の行
        assertTrue(AiImage.parseRow(dec, 0, List(31) { "日" }.joinToString(",")) is AiImage.RowRead.Ok)
        assertTrue(AiImage.parseRow(dec, 0, List(31) { "1" }.joinToString(",")) is AiImage.RowRead.Ok)
        // 読めないセルは ? と書かせる。? は取り込まず、記号の名前としては出さない（1 日目の ? はずれの疑いにしない）
        assertTrue(AiImage.rowPrompt(st, 0).contains("読めないセルは ? と書きます"))
        val row = ok(0, "?,Dﾃ,？*,B9,休")
        assertEquals(listOf(-1, 1, -1, -1, 0), row.cells.map { it.shift })
        assertTrue(row.cells.none { it.wish })
        val lines = AiImage.summary(st, AiImage.Read(listOf(row), emptyList(), emptyList()))
        assertTrue(lines.toString(), "読めなかったセル 2個は取り込みません（今の値のまま）" in lines && "読めない記号 1個（B9）は取り込みません（今の値のまま）" in lines)
        // 印の前のバックスラッシュ（Markdown の書き方）と、バッククォートで囲んだ年月の答え
        assertEquals(listOf(true, false, false, false, false), ok(0, "休\\*,Dﾃ,Aｱ,休,休").cells.map { it.wish })
        assertEquals(java.time.YearMonth.of(2026, 12), AiImage.parseMonth(st, "`火|31`"))
    }

    @Test fun monthIsReadFromLooseAnswersAndTheWrittenMonthIsShown() {
        for (out in listOf("火曜日|31日", "曜日|日数\n火|31", "（火）|31")) assertEquals(out, java.time.YearMonth.of(2026, 12), AiImage.parseMonth(st, out))
        // 画像に書かれた年月が 1 日の曜日と合わなくても、書かれていたことは出す（今のデータの月と違えば ⚠）
        val read = AiImage.readMonth(st, "火|31|2027|1")
        assertEquals(java.time.YearMonth.of(2026, 12), read.month)
        assertEquals(java.time.YearMonth.of(2027, 1), read.written)
        val line = AiImage.summary(st, AiImage.Read(emptyList(), emptyList(), emptyList(), read.month, read.written)).single { "画像の年月" in it }
        assertTrue(line, line.startsWith("⚠") && "画像には 2027年1月 と書かれています" in line)
        assertEquals("画像の年月: 2026年12月（1 日の曜日と日数から）", AiImage.summary(st, AiImage.Read(emptyList(), emptyList(), emptyList(), java.time.YearMonth.of(2026, 12))).single { "画像の年月" in it })
        assertTrue(AiImage.summary(st, AiImage.Read(emptyList(), emptyList(), emptyList())).contains("画像の年月は読めませんでした。今のデータの月の勤務表か確かめてください"))
    }

    @Test fun staffWithoutARowAreNamedAndAnInterruptedReadIsTold() {
        val lines = AiImage.summary(st, AiImage.Read(emptyList(), emptyList(), listOf(1)))
        assertTrue(lines.toString(), "1名は画像に行がありません（山本昌幸）" in lines && "残りの 1名は読み取る前に止まりました" in lines)
    }

    @Test fun wishCellsAreShownPerStaffWithTheWishTheyReplace() {
        val wished = st.copy(wishes = mapOf("0,0" to 2, "0,2" to 2))
        val read = AiImage.Read(listOf(ok(0, "休*,休,Aｱ*,休,休"), ok(1, "休,Dﾃ,休,休,休")), listOf(0 to "x"), listOf(1))
        val parts = AiImage.summaryParts(wished, read)
        assertEquals(listOf("佐藤 直美: 1日 休（今は Aｱ）・3日 Aｱ"), parts.wishes)
        // 札の並び: 読めた量と注意 → 希望の中身 → 取り込まない職員。summary は希望の中身を除いた行
        assertTrue(parts.main.first().startsWith("2/2名の行を読み取りました"))
        assertEquals(listOf("1名は画像に行がありません（山本昌幸）", "佐藤 直美さんは取り込みません — x"), parts.notTaken)
        assertEquals(parts.main + parts.notTaken, AiImage.summary(wished, read))
    }

    @Test fun dataThatDoesNotStartOnTheFirstIsNotRead() {
        assertEquals(null, AiImage.periodProblem(st))
        assertEquals(AI_IMAGE_NOT_FROM_FIRST, AiImage.periodProblem(st.copy(startDate = "2026-12-16", endDate = "2026-12-20")))
        assertEquals(AI_IMAGE_NOT_FROM_FIRST, AiImage.periodProblem(st.copy(startDate = "")))
    }

    @Test fun progressNamesTheStageBeforeTheFirstStaff() {
        assertEquals("AI を準備しています", AiImage.progressText(AiImage.PREPARING, 11))
        assertEquals("年月を読んでいます", AiImage.progressText(AiImage.READING_MONTH, 11))
        assertEquals("1/11名", AiImage.progressText(0, 11))
    }

    @Test fun failureWordsForAnImageDoNotPointAtTheTextBox() {
        for (code in listOf(AiInput.GenAiCode.BUSY, AiInput.GenAiCode.BATTERY_QUOTA, AiInput.GenAiCode.BACKGROUND_BLOCKED, AiInput.GenAiCode.REQUEST_TOO_LARGE, AiInput.GenAiCode.INVALID_IMAGE, 99)) {
            val text = AiInput.failMessage(code, image = true)
            assertTrue(text, "文を短く" !in text && "押して" !in text && "押すか" !in text)
        }
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.BUSY, image = true).endsWith("数秒おいてからもう一度画像を選んでください"))
        // 方針検査（その入力だけの失敗）は次の職員へ進める。混雑・割り当て・前面外は全員に効く
        assertTrue(listOf(4, 11, 15).all { AiInput.failsThisInputOnly(it) })
        assertTrue(listOf(AiInput.GenAiCode.BUSY, AiInput.GenAiCode.BATTERY_QUOTA, AiInput.GenAiCode.BACKGROUND_BLOCKED, AiInput.GenAiCode.INVALID_IMAGE, 0).none { AiInput.failsThisInputOnly(it) })
    }

    @Test fun theMonthLineSaysWhereTheMonthCameFrom() {
        val dec = java.time.YearMonth.of(2026, 12)
        fun line(read: AiImage.Read) = AiImage.summary(st, read).single { "画像の年月" in it }
        assertEquals("画像の年月: 2026年12月", line(AiImage.Read(emptyList(), emptyList(), emptyList(), dec, dec)))
        assertEquals("⚠ 画像の年月: 2027年1月（画像の表記から。1 日の曜日と日数は合いません）。今のデータは 2026年12月です（日の位置で取り込みます）",
            line(AiImage.Read(emptyList(), emptyList(), emptyList(), null, java.time.YearMonth.of(2027, 1))))
    }

    @Test fun thePictureIsFittedToTheSizeTheModelReads() {
        assertEquals(1024 to 768, aiImageTargetSize(4000, 3000))
        assertEquals(768 to 1707, aiImageTargetSize(1080, 2400))
        // 小さい画像は引き伸ばさない
        assertEquals(640 to 480, aiImageTargetSize(640, 480))
        assertEquals(768 to 768, aiImageTargetSize(768, 768))
        // 短辺はちょうど 768 にする（1 でも超えるとライブラリが補間なしで縮め直す）
        for (short in 769..4000 step 37) assertEquals(768 to 1536, aiImageTargetSize(short, short * 2))
        // 細長い画像は長辺の上限で止める
        assertEquals(147 to 4096, aiImageTargetSize(1080, 30000))
    }

    /** ViewModel はホストでコンパイルしないので、取り込む順序はソースを読んで固定する（[ScheduleWriteSitesTest] と同じやり方）。 */
    @Test fun wishesFromAnImageGoInOnlyThroughTheImportConfirmation() {
        val dir = listOf("app/src/main/java/com/magi/app/ui", "src/main/java/com/magi/app/ui").map(::File).first { it.isDirectory }
        fun body(file: String, head: String): String = File(dir, file).readText().substringAfter(head).substringBefore("\n}\n")
        val apply = body("MagiViewModelAi.kt", "fun MagiViewModel.applyAiImage(")
        assertTrue(apply, "applyAiWishes(" !in apply && "applyStructure(" !in apply && "runCsvImport(" in apply)
        // 希望を入れた設定で勤務表を差し替え、同じ所で保存の印を立てる（立てないと保存から希望が落ちる）。元に戻すの段はその前に 1 つ
        val run = body("MagiViewModelCsv.kt", "internal fun MagiViewModel.runCsvImport(")
        val commit = run.indexOf("commitCsvBoard(next, sched, res)")
        assertTrue(commit >= 0 && run.indexOf("structureEdited = true", commit) in commit..commit + 400)
        assertTrue(run.indexOf("pushUndo(word)") in 0 until commit)
    }

    @Test fun aRowReadFromThePhotoKeepsItsCellsAndTakesOnlyTheGapsFromTheAi() {
        val shifts = st.shifts.map { it.kigou }
        fun at(vararg k: String) = IntArray(k.size) { when (k[it]) { "" -> PhotoRead.EMPTY; "?" -> PhotoRead.UNKNOWN; else -> shifts.indexOf(k[it]) } }
        val colours = booleanArrayOf(false, true, true, true, false)
        val photo = PhotoRead.Row(at("休", "Dﾃ", "?", "Aｱ", ""), colours)
        // AI の答えが写真で読めたマスと合えば、読めなかったマスだけを埋める。AI の * は使わない
        val filled = AiImage.fromPhoto(st, 0, photo, ok(0, "休*,Dﾃ,休,Aｱ,休"))
        assertEquals(at("休", "Dﾃ", "休", "Aｱ", "").toList(), filled.cells.map { it.shift })
        assertEquals(listOf(false, true, true, true, false), filled.cells.map { it.wish })
        // 1 日ずれた答え・答えなしは使わない＝「読めない」のまま、希望にもしない
        for (ai in listOf(ok(0, "Dﾃ,休,Aｱ,休,休"), null)) {
            val kept = AiImage.fromPhoto(st, 0, photo, ai)
            assertEquals(AiImage.Cell(-1, false, "?"), kept.cells[2])
            assertEquals(at("休", "Dﾃ").toList(), kept.cells.take(2).map { it.shift })
        }
        // 拡張希望の指定日の色は希望にしない
        val ext = st.copy(extWishes = listOf(ExtWish(0, listOf("2026-12-04"), listOf("Dﾃ"))))
        val got = AiImage.fromPhoto(ext, 0, photo, null)
        assertEquals(listOf(false, true, false, false, false), got.cells.map { it.wish })
        assertEquals(1, got.blockedWishes)
        val read = AiImage.Read(listOf(got), emptyList(), emptyList(), photoRows = 1)
        assertTrue(AiImage.summary(st, read).contains("記号と色は、写真のマスごとに読みました"))
        assertEquals("写真のマスを読んでいます", AiImage.progressText(AiImage.CELLS, 11))
    }
}
