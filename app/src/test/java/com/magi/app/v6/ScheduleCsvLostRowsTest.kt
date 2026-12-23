package com.magi.app.v6

import com.magi.app.model.StateParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** 勤務表CSVの取り込みで捨てる行と列（今のデータにいない人・途中の空行の後ろ・期間の外）を、黙って捨てずに数える。 */
class ScheduleCsvLostRowsTest {

    private val st = StateParser.parse("""
        {
          "startDate": "2026-07-01", "endDate": "2026-07-03",
          "shifts": [{"name":"日勤","kigou":"日","need1":"0","need2":""},{"name":"夜勤","kigou":"夜","need1":"0","need2":""},{"name":"休み","kigou":"休","need1":"0","need2":""}],
          "groups": [{"name":"A","kigou":"A"}],
          "staff": [{"name":"山田","groupIdx":0,"skillIdx":0},{"name":"鈴木","groupIdx":0,"skillIdx":0},{"name":"佐藤","groupIdx":0,"skillIdx":0}],
          "schedule": [[0,0,0],[2,2,2],[1,1,1]]
        }
    """.trimIndent())
    private val base = arrayOf(intArrayOf(0, 0, 0), intArrayOf(2, 2, 2), intArrayOf(1, 1, 1))
    private fun parse(csv: String) = ScheduleCsvBridge.parse(csv, st, base.map { it.clone() }.toTypedArray())

    @Test
    fun rowOfSomeoneNotInTheDataIsNamed() {
        val r = parse("山田,休,休,休\n水木 花子,日,夜,休\n鈴木,日,日,日\n佐藤,休,日,日\n")
        assertEquals(3, r.matched)
        assertEquals(listOf("水木 花子"), r.unlistedNames)
        assertEquals(0, r.blankRow)
    }

    @Test
    fun weekdayCountAndMemoRowsAreNotTakenForStaff() {
        val r = parse("曜日,水,木,金\n山田,休,休,休\n日勤の人数,1,2,1\n※ 希望は太字,,,\n")
        assertEquals(1, r.matched)
        assertEquals(emptyList<String>(), r.unlistedNames)
    }

    @Test
    fun rowsBehindABlankLineAreCountedAndTheTallyIsNot() {
        val r = parse("山田,休,休,休\n,,,\n鈴木,日,日,日\n佐藤,夜,夜,夜\n\n集計,日,夜,休\n鈴木,3,0,0\n")
        assertEquals(1, r.matched)
        assertEquals(2, r.blankRow)
        assertEquals(2, r.staffAfterBlank)
        for (i in 1..2) assertArrayEquals("空行の後ろは取り込まない $i", base[i], r.schedule[i])
        // このアプリが書き出した CSV（空行＋集計）と、全員の行のあとに続く表は数えない
        assertEquals(0, parse(ScheduleCsvBridge.build(st, base)).staffAfterBlank)
        assertEquals(0, parse("山田,休,休,休\n鈴木,日,日,日\n佐藤,夜,夜,夜\n\n山田,0,0,3\n").staffAfterBlank)
    }

    @Test
    fun cellsBehindTheLastDayAreCounted() {
        val r = parse("山田,休,休,休,日,夜\n鈴木,日,日,日,,3\n")
        assertEquals(2, r.cellsBeyondPeriod)
        assertArrayEquals(intArrayOf(2, 2, 2), r.schedule[0])
    }

    /** 記号が空のシフトがあっても、空欄をそのシフトと読まない（今の勤務を残す）。 */
    @Test
    fun aBlankCellNeverBecomesTheShiftWithoutASymbol() {
        val named = st.copy(shifts = st.shifts + st.shifts[0].copy(name = "名無し", kigou = ""), groupShift = listOf(listOf(1, 1, 1, 1)))
        val r = ScheduleCsvBridge.parse("山田,休,,日\n", named, base.map { it.clone() }.toTypedArray())
        assertArrayEquals(intArrayOf(2, 0, 0), r.schedule[0])
    }
}
