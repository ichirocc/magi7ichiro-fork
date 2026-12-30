package com.magi.app.v6

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardCausesTest {
    @Test
    fun decodeReadsCoresInJniLayout() {
        val flat = intArrayOf(
            2,
            1, 2, 0, 2, 0, 2, -1, 0, 2, 1, 0, -1,
            0, 1, 2, -1, 28, 5, 1,
        )
        val cores = HardCauses.decode(flat)
        assertEquals(2, cores.size)
        assertTrue(cores[0].minimal)
        assertEquals(
            listOf(
                HardCauses.Cause(HardCauses.Kind.WISH, 2, 0, 2, -1),
                HardCauses.Cause(HardCauses.Kind.WISH, 2, 1, 0, -1),
            ),
            cores[0].causes,
        )
        assertFalse(cores[1].minimal)
        assertEquals(HardCauses.Cause(HardCauses.Kind.NEED, -1, 28, 5, 1), cores[1].causes.single())
    }

    @Test
    fun decodeEmpty() {
        assertTrue(HardCauses.decode(intArrayOf(0)).isEmpty())
        assertTrue(HardCauses.decode(IntArray(0)).isEmpty())
    }

    @Test
    fun decodeLadderReadsEachRung() {
        val ladder = HardCauses.decodeLadder(intArrayOf(1, 4, 0, 0, 2, 0, 1, 9, 5, 8, 0, 3, 2, 6, 5, 0, 8, 0, 0))!!
        assertTrue(ladder.complete)
        assertEquals(listOf(4, 2, 0), ladder.rungs.map { it.hard })
        assertEquals(listOf(0, 0, 3), ladder.rungs.map { it.capDays })
        assertEquals(listOf(HardCauses.Cause(HardCauses.Kind.WISH, 6, 5, 0, -1), HardCauses.Cause(HardCauses.Kind.WISH, 8, 0, 0, -1)), ladder.rungs[2].wishes)
        assertFalse(HardCauses.decodeLadder(intArrayOf(0, 4, 0, 0))!!.complete)
        for (bad in listOf(intArrayOf(), intArrayOf(0), intArrayOf(1, 4), intArrayOf(1, 4, 0, 2, 1, 2, 3))) assertEquals(null, HardCauses.decodeLadder(bad))
    }
}
