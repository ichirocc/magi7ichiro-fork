package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 線で消したマス（[PhotoCells.struck]）と、そのマスを AI に聞かないこと（[PhotoMerge.rowsForAi]）。 */
class PhotoStrikeTest {
    private val side = 40; private val n = 20

    /** 横に並んだ [n] マス。どのマスにも四角い字、[flat] のマスには横の長い線、[slant] のマスには斜めの長い線。 */
    private fun row(flat: Set<Int>, slant: Set<Int>): Pair<PhotoGrid.Picture, List<IntArray>> {
        val w = side * n; val px = IntArray(w * side) { -1 }
        fun dot(x: Int, y: Int) { if (x in 0 until w && y in 0 until side) px[y * w + x] = 0xFF202020.toInt() }
        for (c in 0 until n) {
            val x0 = c * side
            for (i in 12..28) for (t in 0..1) { dot(x0 + i, 12 + t); dot(x0 + i, 27 + t); dot(x0 + 12 + t, i); dot(x0 + 27 + t, i) }
            if (c in flat) for (i in 4..36) for (t in 0..1) dot(x0 + i, 19 + t)
            if (c in slant) for (i in 6..34) for (t in 0..1) dot(x0 + i + t, 40 - i)
        }
        return PhotoGrid.Picture(px, w, side) to (0 until n).map { intArrayOf(it * side, 0, it * side + side - 1, side - 1) }
    }

    @Test fun longLinesThroughTheSignAreFound() {
        val (p, cells) = row(setOf(3, 11), setOf(7))
        val got = PhotoCells.struck(p, cells)
        assertEquals(listOf(3, 7, 11), (0 until n).filter { got[it] })
    }

    @Test fun signsAloneAreNotStruck() {
        val (p, cells) = row(emptySet(), emptySet())
        assertFalse(PhotoCells.struck(p, cells).any { it })
    }

    @Test fun aStruckMarkIsNotAskedOfTheAi() {
        val dot = PhotoGrid.Picture(IntArray(1), 1, 1)
        val photo = PhotoRead.Photo(listOf(PhotoRead.Line(0, "架空 一郎", 0, true, dot)), listOf(PhotoRead.Mark(-1, false, "", dot, 1, struck = true)),
            listOf(intArrayOf(0)), listOf(listOf(null)), emptyMap(), 1, true)
        assertEquals(emptyList<Int>(), PhotoMerge.rowsForAi(photo))
    }
}
