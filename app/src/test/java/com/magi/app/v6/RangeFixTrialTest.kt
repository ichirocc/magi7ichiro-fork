package com.magi.app.v6

import com.magi.app.model.MagiState
import com.magi.app.model.StateParser
import com.magi.app.ui.RangeFixView
import com.magi.app.ui.rangeFixConfirmText
import com.magi.app.ui.rangeFixConfirmTitle
import com.magi.app.ui.rangeFixDetail
import com.magi.app.ui.rangeFixFound
import com.magi.app.ui.rangeFixHead
import com.magi.app.ui.rangeFixIntro
import com.magi.app.ui.rangeFixSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 上限超過・下限割れを減らす試算。CP-SAT は差し替えて、外れの拾い方・採る条件・文を確かめる。 */
class RangeFixTrialTest {
    private val st: MagiState = StateParser.parse(javaClass.classLoader!!.getResourceAsStream("sept2026_state.json")!!.bufferedReader().readText())!!
    private val p = Problem(st)
    private val board = st.schedule.toIntArray2D()
    private val before = UnifiedViolationChecker.check(st, board)

    @Test fun spotsAddUpToTheCheckersCount() {
        val spots = RangeFixTrial.spots(p, board)
        assertTrue(spots.isNotEmpty())
        assertEquals(before.breakdown["high"] ?: 0, spots.filter { it.over }.sumOf { it.out })
        assertEquals(before.breakdown["low"] ?: 0, spots.filter { !it.over }.sumOf { it.out })
    }

    @Test fun trySpotTakesOnlyBoardsThatKeepTheRulesAndReduceTheSpot() {
        val s = RangeFixTrial.spots(p, board).first()
        assertNull("解けなければ行も無い", RangeFixTrial.trySpot(st, p, board, before, s) { _, _, _ -> null })
        assertNull(RangeFixTrial.trySpot(st, p, board, before, s) { _, _, _ -> RangeFixTrial.Solved(null) }!!.fix)
        assertNull("外れが減らない盤面は採らない", RangeFixTrial.trySpot(st, p, board, before, s) { _, b, _ -> RangeFixTrial.Solved(b.copy2D()) }!!.fix)

        // 1 マス替えた盤面を総当たりし、採る・採らないを別に数えた条件と突き合わせる。1 マスでは必須が必ず増えるので、必須を問わない場合も見る。
        var taken = 0
        val loose = before.copy(hard = Int.MAX_VALUE)
        for (spot in RangeFixTrial.spots(p, board)) for (j in 0 until p.T) for (k in 0 until p.K) {
            if ((board[spot.staff][j] == spot.shift) != spot.over || (k == spot.shift) == spot.over) continue
            val b = board.copy2D().also { it[spot.staff][j] = k }
            val after = UnifiedViolationChecker.check(st, b)
            val out = { r: ViolationReport -> (r.breakdown["low"] ?: 0) + (r.breakdown["high"] ?: 0) }
            val keeps = p.holdsManualPins(b) && p.keepsWishPins(board, b) && p.keepsExtBan(board, b) && !exactPinRegression(p, board, b)
            fun fix(than: ViolationReport) = RangeFixTrial.trySpot(st, p, board, than, spot) { _, _, _ -> RangeFixTrial.Solved(b) }!!.fix
            val good = out(after) < out(before) && keeps
            assertEquals(good && after.hard <= before.hard, fix(before) != null)
            val f = fix(loose)
            assertEquals(good, f != null)
            if (f != null) { taken++; assertEquals(1, f.changed); assertEquals(1, kotlin.math.abs(f.count - spot.count)) }
        }
        assertTrue("採る場合も通っている", taken > 0)
    }

    @Test fun wordsSayTheCountTheCostAndWhatWasNotFound() {
        val staff = listOf("職員1", "職員2", "職員3"); val shifts = listOf("Aﾃ", "休")
        fun fix(count: Int, after: Double, diff: Map<String, Int>) = RangeFixTrial.Fix(board, count, 1000.0, after, diff, 8)
        val a = RangeFixTrial.Row(RangeFixTrial.Spot(2, 1, 13, 10), fix(12, 1100.0, mapOf("high" to -1, "c1" to 2)))
        val b = RangeFixTrial.Row(RangeFixTrial.Spot(0, 0, 3, 4), fix(4, 1020.0, mapOf("low" to -1)))
        val hard = RangeFixTrial.Row(RangeFixTrial.Spot(1, 0, 5, 4), fix(4, 1500.0, mapOf("high" to -1, "covU" to -1)))
        val none = RangeFixTrial.Row(RangeFixTrial.Spot(1, 1, 11, 10), null)
        assertEquals("職員3さん 休：13回→12回（上限10回）", rangeFixHead(a, staff, shifts))
        assertEquals("職員1さん Aﾃ：3回→4回（下限4回）", rangeFixHead(b, staff, shifts))
        assertEquals("要調整の重みが約10.0%増える（+100）\n増える：期間の制約 +2\n変わるマス 8", rangeFixDetail(a.fix!!))
        assertTrue(rangeFixDetail(hard.fix!!).startsWith("必須違反が1件減る\n"))
        assertEquals("職員3さん 休を12回にしますか？", rangeFixConfirmTitle(a, staff, shifts))
        assertTrue(rangeFixConfirmText(a.fix!!).endsWith("「元に戻す」で取り消せます。"))
        fun view(rows: List<RangeFixTrial.Row>, total: Int) = RangeFixView(rows, total, running = false, stale = false, failed = false)
        assertEquals(listOf(hard, b, a), rangeFixFound(view(listOf(a, none, b, hard), 4)))
        assertEquals("減らし方が見つからなかった所：職員2さん 休", rangeFixSummary(view(listOf(a, none), 2), staff, shifts))
        assertEquals("途中で止めました（3か所のうち 1か所を試しました）。", rangeFixSummary(view(listOf(a), 3), staff, shifts))
        assertNull(rangeFixSummary(view(listOf(a), 1), staff, shifts))
        assertNotNull(rangeFixSummary(view(emptyList(), 2), staff, shifts))
        assertTrue(rangeFixIntro(12).contains("12か所") && rangeFixIntro(12).contains("約120秒"))
    }
}
