package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogicTest {
    private val sha = "ab".repeat(32)
    private fun json(
        tag: String = "v3.728.0", name: String = "MagiShiftOptimizer-3.728.0.apk", digest: String = "\"sha256:$sha\"", size: Long = 22_000_000,
        url: String = "https://github.com/ichirocc/magi7ichiro-fork/releases/download/v3.728.0/MagiShiftOptimizer-3.728.0.apk",
    ) = """{"tag_name":"$tag","assets":[{"name":"notes.txt","size":1,"digest":null,"browser_download_url":"x"},{"name":"$name","size":$size,"digest":$digest,"browser_download_url":"$url"}]}"""

    @Test fun readsPublishedRelease() {
        val r = parseLatestRelease(json())!!
        assertEquals("3.728.0", r.version)
        assertEquals(sha, r.sha256)
        assertEquals(22_000_000L, r.size)
    }

    @Test fun refusesUnexpectedShapes() {
        assertNull(parseLatestRelease(json(tag = "win-v1.0.8")))
        assertNull(parseLatestRelease(json(tag = "v3.53.1-fix7")))
        assertNull(parseLatestRelease(json(name = "app-release.apk")))
        assertNull(parseLatestRelease(json(digest = "null")))
        assertNull(parseLatestRelease(json(digest = "\"md5:00\"")))
        assertNull(parseLatestRelease(json(size = 0)))
        assertNull(parseLatestRelease(json(url = "https://example.com/a.apk")))
        assertNull(parseLatestRelease(json(url = "http://github.com/ichirocc/magi7ichiro-fork/releases/download/a.apk")))
        assertNull(parseLatestRelease("{}"))
        assertNull(parseLatestRelease("<html>"))
    }

    @Test fun comparesVersionsAsNumbers() {
        assertTrue(isNewerVersion("3.728.0", "3.727.189"))
        assertTrue(isNewerVersion("3.727.190", "3.727.189"))
        assertTrue(isNewerVersion("3.727.100", "3.727.99"))   // 文字の順では小さい
        assertFalse(isNewerVersion("3.727.189", "3.727.189"))
        assertFalse(isNewerVersion("3.727.9", "3.727.189"))
        assertFalse(isNewerVersion("不明", "3.727.189"))
        assertFalse(isNewerVersion("3.728.0", "不明"))
    }
}
