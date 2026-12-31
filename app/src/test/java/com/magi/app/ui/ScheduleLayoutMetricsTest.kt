package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 勤務表タブの縦の寸法（行数）・下部バーの種別・タブ入場スクロールの純ロジックを固定する。 */
class ScheduleLayoutMetricsTest {
    private val m = ScheduleLayoutMetrics

    @Test fun `merged bar is 64dp and replaces the 60 plus 80 stack`() {
        assertEquals(64, m.MERGED_BAR_DP)
        assertEquals(80, m.COMMAND_BAR_DP)
        assertEquals(220, m.bottomStackDp(after = false, sheetOpen = false))
        assertEquals(144, m.bottomStackDp(after = true, sheetOpen = false))
        assertEquals(80, m.bottomStackDp(after = true, sheetOpen = true))
        assertEquals(144, m.bottomStackDp(after = true, sheetOpen = true, running = true))
    }

    @Test fun `tap targets and row height stay at 48dp`() {
        assertEquals(48, m.ROW_DP)
        assertEquals(48, m.ICON_BUTTON_DP)
        assertTrue(m.COMMAND_BUTTON_DP >= 60)
    }

    private fun rows(h: Int, after: Boolean, sheet: Int, top: Boolean, entry: Boolean = false): Int {
        val above = if (!top) 0 else if (entry) m.bodyAboveAtEntryAfter() else m.bodyAboveAtTop(after)
        return m.visibleRows(h, m.bottomStackDp(after, sheet > 0), sheet, above)
    }

    @Test fun `visible rows before and after at 915dp and 740dp`() {
        // 画面 915: scrolled / no sheet
        assertEquals(11, rows(915, false, 0, false)); assertEquals(13, rows(915, true, 0, false))
        // peek 144
        assertEquals(8, rows(915, false, m.SHEET_PEEK_DP, false)); assertEquals(11, rows(915, true, m.SHEET_PEEK_DP, false))
        // 画面 740
        assertEquals(8, rows(740, false, 0, false)); assertEquals(9, rows(740, true, 0, false))
        assertEquals(5, rows(740, false, m.SHEET_PEEK_DP, false)); assertEquals(8, rows(740, true, m.SHEET_PEEK_DP, false))
        // tab entry (scroll 0 before, scrolled to grid top after)
        assertEquals(4, rows(915, false, 0, true)); assertEquals(13, rows(915, true, 0, true, entry = true))
        assertEquals(1, rows(740, false, 0, true)); assertEquals(9, rows(740, true, 0, true, entry = true))
    }

    @Test fun `exact gain is about 1_6 rows without a sheet and 2_9 with a peek sheet`() {
        assertEquals(1.58, (220 - 144) / 48.0, 0.01)
        assertEquals(2.92, ((220 - 80)) / 48.0, 0.01)
    }

    @Test fun `bar mode by tab sheet running and violation nav`() {
        assertEquals(BottomBarMode.NONE, bottomBarMode(false, true, false, false))
        assertEquals(BottomBarMode.COMMAND, bottomBarMode(true, false, false, false))
        assertEquals(BottomBarMode.COMMAND, bottomBarMode(true, false, true, true))
        assertEquals(BottomBarMode.MERGED_WEEK, bottomBarMode(true, true, false, false))
        assertEquals(BottomBarMode.HIDDEN, bottomBarMode(true, true, true, false))
        assertEquals(BottomBarMode.HIDDEN, bottomBarMode(true, true, true, false))
        // 最適化中は「やめる」を持つバーを必ず残す（シートが開いていても。違反ナビはシート側の前/次を使う）
        assertEquals(BottomBarMode.MERGED_WEEK, bottomBarMode(true, true, true, true))
    }

    @Test fun `scroll to grid top only on entering the schedule tab`() {
        assertTrue(shouldScrollToGridTop(prevTab = 0, tab = 1, loaded = true, sheetOpen = false, focusPending = false))
        assertTrue(shouldScrollToGridTop(prevTab = -1, tab = 1, loaded = true, sheetOpen = false, focusPending = false))
        assertFalse(shouldScrollToGridTop(prevTab = 1, tab = 1, loaded = true, sheetOpen = false, focusPending = false))
        assertFalse(shouldScrollToGridTop(prevTab = 0, tab = 2, loaded = true, sheetOpen = false, focusPending = false))
        assertFalse(shouldScrollToGridTop(prevTab = 0, tab = 1, loaded = false, sheetOpen = false, focusPending = false))
        assertFalse(shouldScrollToGridTop(prevTab = 0, tab = 1, loaded = true, sheetOpen = true, focusPending = false))
        assertFalse(shouldScrollToGridTop(prevTab = 0, tab = 1, loaded = true, sheetOpen = false, focusPending = true))
    }

    @Test fun `week range caption for the grid corner`() {
        assertEquals("10/1" to "〜7", weekRangeCaption("2026-10-01", 0, 6))
        assertEquals("10/29" to "〜11/4", weekRangeCaption("2026-10-01", 28, 34))
        assertEquals("12/28" to "〜1/3", weekRangeCaption("2026-12-01", 27, 33))
        assertNull(weekRangeCaption("bad", 0, 6))
    }

    /** [3.648.0] 左上の範囲は暦の週でなく、いま見えている列。 */
    @Test fun `visible day range follows the horizontal scroll and the viewport`() {
        assertEquals(0..6, visibleDayRange(0, 700, 100, 31))
        assertEquals(4..10, visibleDayRange(400, 700, 100, 31))      // ［週▶］で 10/5(月) が左端
        assertEquals(24..30, visibleDayRange(2400, 700, 100, 31))    // 右端
        assertEquals(0..6, visibleDayRange(0, 698, 100, 31))         // px 丸めの端数（6.98 列）は 7 列
        assertEquals(3..9, visibleDayRange(260, 700, 100, 31))       // ドラッグの途中は最も近い列
        assertEquals(0..3, visibleDayRange(0, 700, 100, 4))          // 期間が短ければ最後の日で止める
        assertNull(visibleDayRange(0, 700, 0, 31))
        assertNull(visibleDayRange(0, 0, 100, 31))
    }

    @Test fun `corner caption names the visible days not the calendar week`() {
        val start = visibleDayRange(0, 700, 100, 31)!!
        assertEquals("10/1" to "〜7", weekRangeCaption("2026-10-01", start.first, start.last))      // 旧: 月曜区切りで「10/1」「〜4」
        val end = visibleDayRange(2400, 700, 100, 31)!!
        assertEquals("10/25" to "〜31", weekRangeCaption("2026-10-01", end.first, end.last))      // 旧: 最終週「10/26」「〜31」
    }

    /** グリッドの上は道具の 1 行だけ（画面名と必須の数は上部バー）＝タブ先頭でも 915dp の画面で 11 行見える。 */
    @Test fun `one tools row above the grid`() {
        assertEquals(104, m.bodyAboveAtTop(after = true))
        assertEquals(340, m.bodyAboveAtTop(after = false))
        assertEquals(11, rows(915, true, 0, true))
        assertEquals(7, (915 - m.TOP_BAR_DP - m.bottomStackDp(true, false) - m.DAY_HEADER_DP - 264) / m.ROW_DP)
    }

    /** [3.727.83] 表はカードの外（左 16dp だけ空けて右は端まで）。名前の列とセルが広がり、360dp でも 7 日が収まる。 */
    @Test fun `grid outside the card widens the name column and cells`() {
        fun widths(screen: Int) = (screen - m.GRID_GUTTER_START_DP).toFloat().let { a -> m.gridNameDp(a) to m.gridCellDp(a, 48f) }
        assertEquals(80f, widths(360).first); assertEquals(37.71f, widths(360).second, 0.01f)
        assertEquals(80f, widths(390).first); assertEquals(42.0f, widths(390).second, 0.01f)
        assertEquals(80f, widths(412).first); assertEquals(45.14f, widths(412).second, 0.01f)
        assertEquals(56f, widths(320).first)   // 320dp は 80dp だと 7 日が入らない
    }

    @Test fun `seven days always fit whatever the width and the font scale`() {
        for (screen in 270..600) for (fs in listOf(1f, 1.3f, 1.5f, 2f)) {
            val a = (screen - m.GRID_GUTTER_START_DP).toFloat()
            val used = m.gridNameDp(a) + 7 * m.gridCellDp(a, m.cellMaxDp(fs).toFloat())
            assertTrue("$screen dp x$fs: $used", used <= a + 0.01f)
        }
    }

    @Test fun bottomNavCollapsesOnScrollDownAndExpandsOnScrollUpOrTop() {
        assertEquals(true, navCollapseNext(false, 100, 200))
        assertEquals(true, navCollapseNext(true, 200, 190))     // 小さな揺れでは変えない
        assertEquals(false, navCollapseNext(true, 300, 200))
        assertEquals(false, navCollapseNext(true, 50, 0))       // 先頭では広げる
        assertEquals(false, navCollapseNext(false, 0, 10))
    }

    @Test fun stickyHeadStaysAtTheViewportTopWhileTheBodyScrolls() {
        val head = 100f; val body = 1000f; val sticky = 50f
        assertEquals(0f, stickyHeadShift(sticky, 200f, body, head))   // まだ画面の中
        for (top in 150 downTo -750 step 7) assertEquals(sticky, top - head + stickyHeadShift(sticky, top.toFloat(), body, head))
        assertEquals(900f, stickyHeadShift(sticky, -2000f, body, head))   // 本体の下端の手前で止まる
        assertEquals(0f, stickyHeadShift(-1f, -500f, body, head))   // 測れないときは動かさない
        assertEquals(0f, stickyHeadShift(sticky, -500f, 80f, head))   // 見出しより短い本体
    }
}
