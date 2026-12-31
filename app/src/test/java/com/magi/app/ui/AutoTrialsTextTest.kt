package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTrialsTextTest {
    @Test fun runsOnlyWhileVisibleCoolAndWithinTheLimit() {
        assertNull(autoTrialsBlock(powerSave = false, hot = false, visible = true, usedMs = AUTO_TRIALS_MAX_MS - 1))
        assertEquals("アプリが画面にない", autoTrialsBlock(powerSave = true, hot = true, visible = false, usedMs = 0))
        assertEquals("省電力モード", autoTrialsBlock(powerSave = true, hot = false, visible = true, usedMs = 0))
        assertEquals("端末が熱い", autoTrialsBlock(powerSave = false, hot = true, visible = true, usedMs = 0))
        assertEquals("180秒たった", autoTrialsBlock(powerSave = false, hot = false, visible = true, usedMs = AUTO_TRIALS_MAX_MS))
    }

    @Test fun logNamesWhatRanAndWhyItStopped() {
        assertEquals("自動の試算 終了 12秒: A・B", autoTrialsLog(12, listOf("A", "B"), null))
        assertTrue(autoTrialsLog(0, emptyList(), "省電力モード").endsWith("なし（途中で止めた: 省電力モード）"))
    }
}
