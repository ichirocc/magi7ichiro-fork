package com.magi.app.v6

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseStallTest {
    private var now = 0L
    private fun report(soft: Int) = ViolationReport(emptyMap(), emptyMap(), emptyMap(), breakdown = emptyMap(), total = soft, hard = 0, soft = soft, weightedScore = soft.toDouble())

    @Test
    fun stopsOnlyAfterTheBestHasNotImprovedForTheLimit() {
        val stall = PhaseStall(4_000L, { false }) { now }
        var forwarded = 0
        val watch = stall.watch { _, _, _, _ -> forwarded++ }
        watch("a", report(10), 0L, 0L)
        now = 3_000L
        watch("a", report(9), 0L, 0L)
        now = 7_000L
        watch("a", report(9), 0L, 0L)   // 同じ値は改善ではない
        watch("a", null, 0L, 0L)
        assertFalse(stall.stop())
        now = 7_001L
        assertTrue(stall.stop())
        assertEquals(4, forwarded)
    }

    @Test
    fun theOuterStopStillWins() {
        assertTrue(PhaseStall(4_000L, { true }) { now }.stop())
    }

    @Test
    fun zeroLeavesTheSearchAsItWas() {
        val outer = { false }
        val forward: (String, ViolationReport?, Long, Long) -> Unit = { _, _, _, _ -> }
        val stall = PhaseStall(0L, outer) { now }
        now = 1_000_000L
        assertSame(outer, stall.stop)
        assertSame(forward, stall.watch(forward))
    }
}
