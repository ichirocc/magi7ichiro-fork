package com.magi.app.ui

import com.magi.app.v6.ScheduleRunResult
import com.magi.app.v6.ViolationReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 勤務表 CSV を反映する前の確認: 3 点以内（確認ダイアログの上限）で、人数・変わるセル・必須の前後・注意を出す。 */
class CsvImportPreviewTest {
    private val base = arrayOf(intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(0, 0))
    private fun rep(hard: Int) = ViolationReport(emptyMap(), emptyMap(), emptyMap(), breakdown = emptyMap(), total = hard, hard = hard, soft = 0, weightedScore = 0.0)

    @Test fun cleanImportHasTwoPoints() {
        val res = ScheduleRunResult(arrayOf(intArrayOf(1, 1), intArrayOf(1, 1), intArrayOf(0, 2)), rep(0), matched = 3)
        assertEquals(listOf("3/3名の勤務を取り込みます（変わるセル 2）", "必須違反：2 → 0"), csvImportPreviewLines(res, 3, base, 2))
    }

    @Test fun warningsFoldIntoOneLineAndStayWithinTheDialogLimit() {
        val res = ScheduleRunResult(base, rep(1), matched = 1, unknownCells = 2, unknownSymbols = listOf("X"), headerDateMismatches = 1,
            ambiguousNames = listOf("佐藤"), duplicateRowNames = listOf("鈴木"))
        val lines = csvImportPreviewLines(res, 3, base, 1)
        assertTrue(lines.size <= CONFIRM_MAX_POINTS)
        assertEquals("1/3名の勤務を取り込みます（変わるセル 0）", lines[0])
        assertTrue(lines[2], lines[2].startsWith("⚠ 2名は氏名が合わずスキップ／読めない記号 2セル（X）"))
        assertTrue(lines[2], lines[2].contains("佐藤さん") && lines[2].contains("鈴木"))
    }

    @Test fun wishesJoinTheFirstPointSoTheDialogStaysWithinItsLimit() {
        val res = ScheduleRunResult(arrayOf(intArrayOf(1, 1), intArrayOf(1, 1), intArrayOf(0, 2)), rep(0), matched = 3)
        assertEquals(listOf("3/3名の勤務を取り込みます（変わるセル 2）。希望も 4件入れます", "必須違反：2 → 0"), csvImportPreviewLines(res, 3, base, 2, wishes = 4))
    }

    @Test fun wishesGoInOnlyWhereTheImportedBoardHasTheSameShift() {
        val board = arrayOf(intArrayOf(1, 1), intArrayOf(1, 1), intArrayOf(0, 2))
        // 取り込まれなかった行（値が違う）・盤面の外・鍵の形が違うものは入れない
        val wishes = mapOf("0,0" to 1, "0,1" to 2, "2,1" to 2, "5,0" to 1, "2,9" to 0, "x" to 1)
        assertEquals(mapOf("0,0" to 1, "2,1" to 2), wishesOnBoard(wishes, board))
        // 今の希望と同じものは数えない（件数は実際に変わる数）。値が違う今の希望は置き換えるので数える
        assertEquals(mapOf("2,1" to 2), wishesOnBoard(wishes, board, now = mapOf("0,0" to 1, "2,1" to 0)))
    }

    /** 引用符が閉じていない CSV は、読めない所からの注意を同じ確認の中で言う（人数の差を氏名の違いや行の欠けとは言わない）。 */
    @Test fun brokenQuoteIsToldInTheSameConfirmation() {
        val res = ScheduleRunResult(base, rep(0), matched = 1)
        assertEquals("⚠ CSV の4行目より後ろは、引用符が閉じていないため読めない", csvImportPreviewLines(res, 3, base, 0, brokenAfter = 4)[2])
    }

    @Test fun imageImportDoesNotCallUnreadStaffANameMismatch() {
        val res = ScheduleRunResult(base, rep(0), matched = 1)
        assertEquals(listOf("1/3名の勤務を取り込みます（変わるセル 0）", "必須違反：0 → 0"), csvImportPreviewLines(res, 3, base, 0, fromImage = true))
        assertEquals("画像の取込完了: 1/3名を更新", csvImportDoneHead(res, 3, fromImage = true))
        assertEquals("CSV取込完了: 3名を更新", csvImportDoneHead(res.copy(matched = 3), 3, fromImage = false))
    }

    /** 名前の違いと言うのは、当てる先の決まらない氏名の行が CSV にあるときだけ。行が無いだけの人は、行が無いと言う。 */
    @Test fun staffWithoutARowAreNotCalledANameMismatch() {
        val res = ScheduleRunResult(base, rep(0), matched = 1)
        assertEquals("⚠ 2名は CSV に行がなく、今の値のまま", csvImportPreviewLines(res, 3, base, 0)[2])
        assertEquals("CSV取込完了: 1/3名を更新（2名は CSV に行がなく、今の値のまま）", csvImportDoneHead(res, 3, fromImage = false))
        assertEquals("CSV取込完了: 1/3名を更新（2名は氏名が合わずスキップ）", csvImportDoneHead(res.copy(unlistedNames = listOf("水木 花子")), 3, fromImage = false))
    }

    /** CSV にあるのに取り込まない行と列は、確認でも完了の知らせでも名前と数を言う。 */
    @Test fun rowsAndColumnsThatAreLeftOutAreNamed() {
        val res = ScheduleRunResult(base, rep(0), matched = 3, unlistedNames = listOf("水木 花子"), cellsBeyondPeriod = 3)
        assertEquals("⚠ 今のデータにいない水木 花子さんの行は取り込まない／期間の最後の日より後ろの列（3セル）は取り込まない", csvImportPreviewLines(res, 3, base, 0)[2])
        assertEquals(listOf("今のデータにいない水木 花子さんの行は取り込みませんでした", "期間の最後の日より後ろの列（3セル）は取り込みませんでした"), csvLostNotes(res, "取り込みませんでした"))
        // 空行の後ろの人は「氏名が合わず」にも「行がない」にも数えない
        val cut = ScheduleRunResult(base, rep(0), matched = 1, blankRow = 3, staffAfterBlank = 2)
        assertEquals("⚠ CSV の3行目が空行なので、その後ろの2名は取り込まない", csvImportPreviewLines(cut, 3, base, 0)[2])
        assertEquals("CSV取込完了: 1/3名を更新", csvImportDoneHead(cut, 3, fromImage = false))
        val many = ScheduleRunResult(base, rep(0), matched = 3, unlistedNames = (1..7).map { "テスト$it" })
        assertTrue(csvLostNotes(many, "取り込まない")[0], "テスト5さん ほか2名の行" in csvLostNotes(many, "取り込まない")[0])
    }
}
