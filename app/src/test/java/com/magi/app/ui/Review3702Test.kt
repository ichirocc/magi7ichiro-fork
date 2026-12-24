package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.702.0: 必須違反の一覧の形（G2-3）・セルの確認シート（S-1〜S-6）。 */
class Review3702Test {
    @Test fun hardListShape() {
        assertEquals("残っている問題 3件・2人", hardListTitle("3件・2人"))
        assertEquals("直し方を見る", HARD_LIST_START_BUTTON)
    }

    @Test fun targetLineAndBadge() {
        assertEquals("このマスの確認", CELL_SHEET_TITLE)
        assertEquals("山田さん · 10/3(金) · A4", cellSheetTarget("山田", "10/3(金)", "A4"))
        assertEquals("山田さん · 10/3(金)", cellSheetTarget("山田", "10/3(金)", null))
        assertEquals("必須", cellSheetBadge(CellSeverity.HARD))
        assertEquals("必須 2/5", cellSheetBadge(CellSeverity.HARD, 1, 5))
        assertEquals("要調整", cellSheetBadge(CellSeverity.SOFT, 1, 5))
        assertNull(cellSheetBadge(CellSeverity.NONE))
    }

    @Test fun peekHasExactlyOnePrimary() {
        // 問題のあるセルの割当では主（全幅の塗り）は「変更案を探す」1 つ。緩める候補・希望を外すは外枠（画面側）。
        for (sev in listOf(CellSeverity.HARD, CellSeverity.SOFT)) assertEquals(PEEK_SEARCH_BUTTON, peekSearchAction(0, sev))
        assertEquals("変更案を探す", PEEK_SEARCH_BUTTON)
        assertNull(peekSearchAction(0, CellSeverity.NONE))
        assertNull(peekSearchAction(1, CellSeverity.SOFT))
    }

    @Test fun shortSideIsPrimaryOnlyWhenAlone() {
        assertTrue(shortSideFilled(listOf("covU")))
        assertFalse(shortSideFilled(listOf("covU", "c3n")))
    }
}
