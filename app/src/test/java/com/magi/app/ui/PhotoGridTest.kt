package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** 勤務表の写真の罫線と地の色（[PhotoGrid]）。架空の表を画素で描き、写真のように明るさ・色かぶり・台形をつけて確かめる。 */
class PhotoGridTest {
    private val days = 31
    private val names = listOf("青木 はるえ", "森田 一郎", "加納 すみ子", "坂上 とめ", "木村 遥", "大野 健")
    private val yellow = 0xFFF2A0; private val grey = 0xD9D9D9; private val head = 0xE1EBF8

    /** 2 つのかたまり（見出し 2 行＋職員 3 行）。[wish]＝(職員, 日) → 色。 */
    private class Table(val px: IntArray, val w: Int, val h: Int, val nameAt: List<Pair<Int, Int>>)

    private fun table(wish: Map<Pair<Int, Int>, Int>): Table {
        val nameW = 120; val cell = 30; val row = 26; val x0 = 10; val y0 = 40
        val w = x0 * 2 + nameW + days * cell; val h = y0 + 2 * 6 * row + 20
        val px = IntArray(w * h) { 0xFFFFFF }
        fun fill(x: Int, y: Int, ww: Int, hh: Int, c: Int) { for (yy in y until y + hh) for (xx in x until x + ww) px[yy * w + xx] = c }
        val at = ArrayList<Pair<Int, Int>>()
        var y = y0
        for (b in 0 until 2) {
            val top = y
            for (r in 0 until 5) {
                if (r < 2) fill(x0, y, nameW + days * cell, row, head)
                else {
                    val s = b * 3 + r - 2
                    at += (x0 + nameW / 2) to (y + row / 2)
                    for (d in 0 until days) wish[s to d]?.let { fill(x0 + nameW + d * cell, y, cell, row, it) }
                    // 記号の代わりの黒い字
                    for (d in 0 until days) fill(x0 + nameW + d * cell + 10, y + 8, 10, 10, 0x202020)
                    fill(x0 + 10, y + 8, 60, 10, 0x202020)
                }
                y += row
            }
            for (r in 0..5) fill(x0, top + r * row, nameW + days * cell + 2, 2, 0x505050)
            for (c in 0..days + 1) fill(if (c == 0) x0 else x0 + nameW + (c - 1) * cell, top, 2, 5 * row, 0x505050)
            y += row
        }
        return Table(px, w, h, at)
    }

    /** 写真らしく: 右ほど明るく、左下に影、青みの色かぶり。 */
    private fun light(t: Table): IntArray = IntArray(t.px.size) { i ->
        val x = i % t.w; val y = i / t.w
        val f = 0.78 + 0.22 * x / t.w - 0.15 * Math.exp(-((x - t.w * 0.3) * (x - t.w * 0.3) + (y - t.h * 0.7) * (y - t.h * 0.7)) / (2 * (t.w * 0.15) * (t.w * 0.15)))
        val c = t.px[i]
        fun ch(v: Int, k: Double) = (v * f * k).roundToInt().coerceIn(0, 255)
        (ch((c shr 16) and 0xFF, 0.96) shl 16) or (ch((c shr 8) and 0xFF, 1.0) shl 8) or ch(c and 0xFF, 1.05)
    }

    private val wish = mapOf((0 to 3) to yellow, (0 to 4) to yellow, (1 to 10) to grey, (2 to 30) to yellow, (3 to 0) to grey, (4 to 15) to yellow, (4 to 16) to grey, (5 to 22) to grey)

    private fun expect(got: Map<Int, BooleanArray>) {
        for (s in names.indices) {
            val row = got[s]
            assertNotNull("行が見つからない: ${names[s]}", row)
            assertEquals(names[s], (0 until days).filter { (s to it) in wish }, (0 until days).filter { row!![it] })
        }
    }

    @Test fun aScreenCaptureGivesTheColouredCells() {
        val t = table(wish)
        val grid = PhotoGrid.find(PhotoGrid.Picture(t.px, t.w, t.h))
        assertNotNull(grid)
        assertEquals(2, grid!!.blocks.size)
        assertTrue(grid.blocks.all { it.rows.size == 6 && it.cols.size == days + 2 })
        val texts = names.mapIndexed { i, n -> PhotoGrid.Text(n.replace(" ", ""), t.nameAt[i].first, t.nameAt[i].second) }
        expect(PhotoGrid.wishes(grid, texts, names, days))
    }

    @Test fun lightShadowAndColourCastDoNotMakeWishes() {
        val t = table(wish)
        val grid = PhotoGrid.find(PhotoGrid.Picture(light(t), t.w, t.h))!!
        val texts = names.mapIndexed { i, n -> PhotoGrid.Text(n, t.nameAt[i].first, t.nameAt[i].second) }
        expect(PhotoGrid.wishes(grid, texts, names, days))
    }

    @Test fun aPaperShotFromAnAngleIsStraightenedFirst() {
        val t = table(wish)
        // 紙を斜めから: 元の表の四隅が写真のこの 4 点に写る
        val w = t.w + 160; val h = t.h + 120
        val to = listOf(doubleArrayOf(60.0, 50.0), doubleArrayOf(w - 40.0, 30.0), doubleArrayOf(w - 20.0, h - 30.0), doubleArrayOf(40.0, h - 60.0))
        val from = listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(t.w.toDouble(), 0.0), doubleArrayOf(t.w.toDouble(), t.h.toDouble()), doubleArrayOf(0.0, t.h.toDouble()))
        val back = PhotoGrid.homography(to, from)
        val lit = light(t)
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val d = back[6] * x + back[7] * y + 1
            val sx = ((back[0] * x + back[1] * y + back[2]) / d).roundToInt(); val sy = ((back[3] * x + back[4] * y + back[5]) / d).roundToInt()
            if (sx in 0 until t.w && sy in 0 until t.h) lit[sy * t.w + sx] else 0x706458
        }
        val grid = PhotoGrid.find(PhotoGrid.Picture(px, w, h))!!
        assertEquals(2, grid.blocks.size)
        // 直した写真の上で、氏名の升目の中に字がある
        val texts = ArrayList<PhotoGrid.Text>()
        for ((b, raw) in grid.blocks.withIndex()) for (r in 2 until raw.rows.size - 1)
            texts += PhotoGrid.fit(raw, days)!!.let { block -> PhotoGrid.Text(names[b * 3 + r - 2], (block.cols[0] + block.cols[1]) / 2, (block.rows[r] + block.rows[r + 1]) / 2) }
        expect(PhotoGrid.wishes(grid, texts, names, days))
    }

    @Test fun namesNotFoundOrTheWrongNumberOfDaysGiveNothing() {
        val t = table(wish)
        val grid = PhotoGrid.find(PhotoGrid.Picture(t.px, t.w, t.h))!!
        val texts = listOf(PhotoGrid.Text("別の人", t.nameAt[0].first, t.nameAt[0].second), PhotoGrid.Text(names[1], t.nameAt[1].first, t.nameAt[1].second))
        assertEquals(setOf(1), PhotoGrid.wishes(grid, texts, names, days).keys)
        assertTrue(PhotoGrid.wishes(grid, texts, names, days + 3).isEmpty())
        // 同じ名前の職員は入れない
        assertTrue(PhotoGrid.wishes(grid, texts, names, days, skip = setOf(1)).isEmpty())
    }

    @Test fun aPictureWithoutRulesHasNoGrid() {
        val px = IntArray(400 * 300) { 0xFFFFFF }
        for (y in 100 until 110) for (x in 50 until 300) if ((x / 12) % 2 == 0) px[y * 400 + x] = 0x202020
        assertNull(PhotoGrid.find(PhotoGrid.Picture(px, 400, 300)))
    }

    @Test fun extraLinesBesideTheTableAreLeftOut() {
        // 紙の縁（5）・氏名の列（10〜130）・日の列 31（130〜1060）
        val b = PhotoGrid.Block(intArrayOf(0, 10, 20, 30), intArrayOf(5, 10) + IntArray(days + 1) { 130 + it * 30 })
        val fit = PhotoGrid.fit(b, days)!!
        assertEquals(days + 2, fit.cols.size)
        assertEquals(10, fit.cols[0])
        assertNull(PhotoGrid.fit(PhotoGrid.Block(b.rows, b.cols.copyOf(20)), days))
    }
}
