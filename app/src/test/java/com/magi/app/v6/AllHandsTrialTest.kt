package com.magi.app.v6

import com.magi.app.model.AllHandsRow
import com.magi.app.model.MagiState
import com.magi.app.model.StateParser
import com.magi.app.ui.AllHandsView
import com.magi.app.ui.allHandsIntro
import com.magi.app.ui.allHandsRowDetail
import com.magi.app.ui.allHandsRowHead
import com.magi.app.ui.allHandsSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全員がそろう日を増やす試算。CP-SAT は差し替えて、期間の拾い方・採る条件・文を確かめる。 */
class AllHandsTrialTest {
    private val base: MagiState = StateParser.parse(javaClass.classLoader!!.getResourceAsStream("sept2026_state.json")!!.bufferedReader().readText())!!
    private val st = base.copy(consAllHands = listOf(AllHandsRow("G0", listOf("休", "有"), "毎週", "1")))
    private val p = Problem(st)
    private val board = st.schedule.toIntArray2D()
    private val before = UnifiedViolationChecker.check(st, board)

    @Test fun gapsAddUpToTheCheckersCount() {
        val gaps = AllHandsTrial.gaps(p, board)
        assertTrue(gaps.isNotEmpty())
        assertEquals(before.breakdown["allHands"], gaps.sumOf { it.short })
        assertTrue(AllHandsTrial.gaps(Problem(base), board).isEmpty())
    }

    /** 希望の無い日へ全員を出勤させた盤面: 必須が増えるなら採らず、増えなければその期間の不足が減る。 */
    @Test fun tryGapTakesOnlyBoardsThatKeepTheHardRulesAndFillTheGap() {
        val g = AllHandsTrial.gaps(p, board).first()
        val same = AllHandsTrial.tryGap(st, p, board, before, g) { _, b, _ -> AllHandsTrial.Solved(b.copy2D()) }
        assertNull("そろっていない盤面は採らない", same!!.fix)
        assertNull("解けなければ行も無い", AllHandsTrial.tryGap(st, p, board, before, g) { _, _, _ -> null })
        assertNull(AllHandsTrial.tryGap(st, p, board, before, g) { _, _, _ -> AllHandsTrial.Solved(null) }!!.fix)

        val rule = p.consAllHands[g.rule]
        val rest = restShiftIndex(st)!!
        val all = board.copy2D().also { b -> for (i in p.groupMembers[g.group]) b[i][g.from] = (0 until p.K).first { it != rest && !rule.banned[it] && p.canDo(i, it) } }
        val r = AllHandsTrial.tryGap(st, p, board, before, g) { _, _, _ -> AllHandsTrial.Solved(all) }!!
        val after = UnifiedViolationChecker.check(st, all)
        if (after.hard > before.hard) assertNull("必須が増える盤面は採らない", r.fix)
        val loose = before.copy(hard = Int.MAX_VALUE)
        val f = AllHandsTrial.tryGap(st, p, board, loose, g) { _, _, _ -> AllHandsTrial.Solved(all) }!!.fix
        if (p.keepsWishPins(board, all) && p.holdsManualPins(all) && p.keepsExtBan(board, all) && !exactPinRegression(p, board, all)) {
            assertNotNull(f)
            assertTrue(g.from in f!!.days)
            assertEquals(board.indices.sumOf { i -> board[i].indices.count { board[i][it] != all[i][it] } }, f.changed)
        } else assertNull("固定か希望を崩す盤面は採らない", f)
    }

    @Test fun wordsSayTheDaysTheCostAndWhatIsLeft() {
        val g = AllHandsTrial.Gap(0, 0, 0, 0, 5, 2)
        val f = AllHandsTrial.Fix(board, listOf(3, 4), 0, 68_250.0, 69_986.0, mapOf("c1" to 7, "low" to 2, "fair" to 2, "weekly" to -4, "allHands" to -2), 25)
        val r = AllHandsTrial.Row(g, f)
        assertEquals("9/1〜9/6：9/4(金)・9/5(土) にそろう", allHandsRowHead(r, "2026-09-01", listOf("グループ0"), named = false))
        assertEquals("要調整の重みが約2.5%増える（+1,736）\n増える：期間の制約 +7、下限割れ +2 ほか\n変わるマス 25", allHandsRowDetail(f))
        val oneDay = AllHandsTrial.Row(g.copy(from = 4, to = 4, short = 1), AllHandsTrial.Fix(board, listOf(4), 0, 1.0, 1.0, emptyMap(), 1))
        assertEquals("グループ0 9/5(土) にそろう", allHandsRowHead(oneDay, "2026-09-01", listOf("グループ0"), named = true))
        val partial = AllHandsTrial.Fix(board, listOf(3), 1, 100.0, 90.0, mapOf("allHands" to 0), 3)
        assertEquals("要調整の重みが約10.0%減る（−10）\nほかの期間で、そろう日が減ります\nこの期間は、まだ 1日足りません\n変わるマス 3", allHandsRowDetail(partial))
        assertTrue(allHandsIntro(listOf(g, g.copy(win = 1)), listOf("グループ0")).startsWith("グループ0 がそろわない期間が 2つあります。"))
        val none = AllHandsTrial.Row(g.copy(win = 1, from = 6, to = 12), null)
        assertEquals("そろえ方が見つからなかった期間：9/7〜9/13", allHandsSummary(AllHandsView(listOf(r, none), 2, running = false, stale = false, failed = false), "2026-09-01"))
        assertNull(allHandsSummary(AllHandsView(listOf(r), 1, running = false, stale = false, failed = false), "2026-09-01"))
        assertFalse(allHandsSummary(AllHandsView(emptyList(), 2, running = false, stale = false, failed = false), "2026-09-01").isNullOrEmpty())
    }
}
