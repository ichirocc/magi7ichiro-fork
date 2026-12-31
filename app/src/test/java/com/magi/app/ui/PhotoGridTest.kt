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
        expect(colours(grid, t.nameAt))
    }

    @Test fun lightShadowAndColourCastDoNotMakeWishes() {
        val t = table(wish)
        val grid = PhotoGrid.find(PhotoGrid.Picture(light(t), t.w, t.h))!!
        expect(colours(grid, t.nameAt))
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
        val at = grid.blocks.flatMap { raw -> PhotoGrid.fit(raw, days)!!.let { b -> (2 until b.rows.size - 1).map { r -> b.cell(r, 0).let { (it[0] + it[2]) / 2 to (it[1] + it[3]) / 2 } } } }
        expect(colours(grid, at))
    }

    /** 紙が反って横の罫線が曲がっても、マスの場所は字に合う（行と列を 1 本の直線と見ると、端で隣の行に入る）。 */
    @Test fun aBentPaperKeepsEveryCellInItsRow() {
        val t = table(wish)
        val h = t.h + 40
        fun bend(x: Int) = (14 * Math.sin(Math.PI * x / t.w)).roundToInt()
        val lit = light(t)
        val px = IntArray(t.w * h) { i -> val x = i % t.w; val y = i / t.w - 20 + bend(x); if (y in 0 until t.h) lit[y * t.w + x] else 0xF0F0F0 }
        val grid = PhotoGrid.find(PhotoGrid.Picture(px, t.w, h))!!
        assertEquals(2, grid.blocks.size)
        val b = PhotoGrid.fit(grid.blocks[0], days)!!
        for (r in 2 until 5) for (c in 0..days) {
            val q = b.cell(r, c); val x = (q[0] + q[2]) / 2
            assertEquals("行 $r 列 $c", (r + 0.5) * 26 + 40 + 20 - bend(x), (q[1] + q[3]) / 2.0, 4.0)
        }
        expect(colours(grid, t.nameAt.map { (x, y) -> x to y + 20 - bend(x) }))
    }

    /** 点のあるセル（行, 列）。 */
    private fun PhotoGrid.Block.at(x: Int, y: Int): Pair<Int, Int>? =
        (0 until rows.size - 1).flatMap { r -> (0 until cols.size - 1).map { r to it } }.firstOrNull { (r, c) -> cell(r, c).let { x >= it[0] && x < it[2] && y >= it[1] && y < it[3] } }

    private fun colours(grid: PhotoGrid.Grid, nameAt: List<Pair<Int, Int>>): Map<Int, BooleanArray> {
        val blocks = grid.blocks.map { PhotoGrid.fit(it, days) }
        return nameAt.withIndex().mapNotNull { (i, at) ->
            blocks.firstNotNullOfOrNull { b -> b?.at(at.first, at.second)?.takeIf { it.second == 0 }?.let { i to PhotoGrid.hues(grid.flat, b)[it.first].map { h -> h != null }.toBooleanArray() } }
        }.toMap()
    }

    /** 色の仲間は、暗い緑も明るい緑も緑、少し赤みや青みのかかった黄色も黄色。薄い影は紙の色。 */
    @Test fun coloursFallIntoWideFamilies() {
        fun hue(r: Int, g: Int, b: Int) = PhotoGrid.hue(r / 255.0, g / 255.0, b / 255.0)
        assertEquals(List(4) { PhotoGrid.Hue.YELLOW }, listOf(hue(255, 235, 60), hue(255, 200, 40), hue(235, 240, 70), hue(255, 245, 200)))
        assertEquals(List(3) { PhotoGrid.Hue.GREEN }, listOf(hue(30, 110, 70), hue(120, 190, 80), hue(60, 160, 90)))
        assertEquals(List(3) { PhotoGrid.Hue.RED }, listOf(hue(210, 40, 50), hue(240, 150, 160), hue(200, 60, 130)))
        assertEquals(PhotoGrid.Hue.BLUE, hue(50, 100, 200))
        assertEquals(PhotoGrid.Hue.GREY, hue(150, 150, 155))
        assertNull(hue(250, 246, 240))
    }

    /** 横向き・逆さの写真は、回して元の並びに戻る。 */
    @Test fun turningAPictureFourTimesGivesItBack() {
        val p = PhotoGrid.Picture(IntArray(6) { it }, 3, 2)
        val once = PhotoGrid.turn(p, 1)
        assertEquals(listOf(2, 3) to listOf(3, 0, 4, 1, 5, 2), listOf(once.w, once.h) to once.px.toList())
        assertEquals(PhotoGrid.turn(once, 1).px.toList(), PhotoGrid.turn(p, 2).px.toList())
        assertEquals(p.px.toList(), PhotoGrid.turn(once, 3).px.toList())
    }

    /** 遠近が残って列の幅が左から右へ狭くなる表と、氏名と 1 日の間に別の列がある表。 */
    @Test fun columnsThatNarrowAcrossThePageStillFit() {
        val start = 300.0; val cols = intArrayOf(20, 60, 240) + IntArray(days + 1) { d -> (start + 47.0 * d * 1.1 / (1 + 0.1 * d / days)).roundToInt() }
        val fit = PhotoGrid.fit(PhotoGrid.Block(intArrayOf(0, 40, 80, 120), cols), days)!!
        assertEquals(cols.drop(3), fit.cols.drop(1))
        assertEquals(240, fit.cols[0])
        assertEquals(listOf(60 to 240), fit.labels.take(1).map { it.cols[0] to it.cols[1] })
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
        // 右に続く集計の列（同じ幅）と、途切れて拾えなかった 1 本
        val more = PhotoGrid.fit(PhotoGrid.Block(b.rows, b.cols + intArrayOf(1090, 1120)), days)!!
        assertEquals(130 to 1060, more.cols[1] to more.cols[days + 1])
        val gap = PhotoGrid.fit(PhotoGrid.Block(b.rows, b.cols.filter { it != 430 }.toIntArray()), days)!!
        assertEquals(430, gap.cols[11])
    }

    @Test fun aTableWithBrokenLinesTakesTheColumnsOfTheOneAbove() {
        val rows = intArrayOf(0, 10, 20, 30)
        val whole = intArrayOf(5) + IntArray(days + 1) { 130 + it * 30 }
        // 3 本に 1 本が途切れ、1 本は字の画（433）を拾った表。全体が 1 画素右へずれている
        val broken = whole.filterIndexed { i, _ -> i == 0 || i % 3 != 0 }.map { if (it == 430) 434 else it + 1 }.toIntArray()
        assertNull(PhotoGrid.fit(PhotoGrid.Block(rows, broken), days))
        val fit = PhotoGrid.fitAll(listOf(PhotoGrid.Block(rows, whole), PhotoGrid.Block(rows, broken)), days)[1]!!
        for (d in 0..days) assertEquals("日の線 $d", 131.0 + d * 30, fit.cols[d + 1].toDouble(), 1.0)
        // 下の表ほど広がって 1 列近くずれても、左の列の線が合えば同じ並びと見る
        val wider = broken.map { (it * 1.02).roundToInt() + 12 }.toIntArray()
        val drift = PhotoGrid.fitAll(listOf(PhotoGrid.Block(rows, whole), PhotoGrid.Block(rows, wider)), days)[1]!!
        for (d in 0..days) assertEquals("広がった表の日の線 $d", (131.0 + d * 30) * 1.02 + 12, drift.cols[d + 1].toDouble(), 2.0)
        // 日の列の場所だけが合わない表は、そろえずに落とす
        assertNull(PhotoGrid.fitAll(listOf(PhotoGrid.Block(rows, whole), PhotoGrid.Block(rows, broken.map { if (it > 100) it + 15 else it }.toIntArray())), days)[1])
        // 1 つの表の中でも、前後の真ん中からずれた線は字の画と見て補う
        val off = whole.copyOf().also { it[12] += 6 }
        assertEquals(whole[12], PhotoGrid.fit(PhotoGrid.Block(rows, off), days)!!.cols[12])
    }

    /** 氏名の列の左の線が写真の外にあっても、写真の端までを氏名の列と見る。 */
    @Test fun aNameColumnCutByTheEdgeOfThePhotoIsKept() {
        val plan = 40; val first = 180
        val b = PhotoGrid.Block(IntArray(8) { it * 26 }, intArrayOf(first - plan) + IntArray(days + 1) { first + it * 30 })
        val f = PhotoGrid.fit(b, days)!!
        assertEquals(first - plan, f.cols[0])
        assertEquals(listOf(0, first - plan), f.labels.single().cols.toList())
    }
}
