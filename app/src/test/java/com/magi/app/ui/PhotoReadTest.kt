package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.time.YearMonth

/** 写真のマスの字を記号に決める所（[PhotoCells]・[PhotoRead]）。文字の読み取りの部品は端末にしか無いので、読めた語は仮想のスマホで測った読み違いの形で渡す。 */
class PhotoReadTest {
    private val symbols = listOf("休", "Pｼ", "Dﾃ", "A4", "Aｱ", "Pﾅ", "Cｵ", "Cｱ", "B4", "有")
    private fun decide(vararg read: List<String>, of: List<String> = symbols): List<String?> = PhotoRead.decide(read.toList(), of).first.map { of.getOrNull(it) }

    @Test fun theMostReadSymbolNamesTheWholeGroup() {
        assertEquals(listOf("休", "B4", "Pｼ"), decide(List(14) { "休" } + List(4) { "体" }, List(9) { "B4" }, List(5) { "Pシ" } + listOf("P", "Pッ")))
        // 2 つしか読めない・票が割れた・何も読めないまとまりは決めない
        assertEquals(listOf(null, null, null), decide(listOf("休", "休"), List(5) { "A4" } + List(4) { "B4" }, emptyList()))
    }

    @Test fun halfWidthKanaReadAsOtherLettersAreStillFound() {
        // 実測の読み違い: Aｱ→A7、Cｱ→C7、Pﾅ→Pけ、Dﾃ→DF、Cｵ→Ct（オは残った 1 つとして決まる）
        assertEquals(listOf("Aｱ", "Cｱ", "Pﾅ", "Dﾃ", "Cｵ"), decide(List(9) { "A7" }, List(9) { "C7" }, List(6) { "Pけ" }, List(6) { "DF" }, List(6) { "Ct" }))
        // 「A7」という記号があるデータでは、そのとおりに読む
        assertEquals(listOf("A7"), decide(List(9) { "A7" }, of = listOf("A7", "Aｱ")))
        // 読み違えた字から決めた記号は推定、そのまま読めた記号は確か
        assertEquals(listOf(false, true), PhotoRead.decide(listOf(List(9) { "A7" }, List(9) { "A4" }), symbols).second.toList())
        // 登録に無い「A4」を、残った 1 つの A の記号（Aｱ）にしない
        assertEquals(listOf<String?>(null), decide(List(9) { "A4" }, of = listOf("休", "Aｱ")))
        // 頭の字が同じ記号が 2 つ残っていれば決めない
        assertEquals(listOf<String?>(null), decide(List(9) { "P?" }))
    }

    @Test fun namesAreMatchedOneToOneAndLookAlikesAreLeftOut() {
        val names = listOf("渡邊 真由美", "岡本 翔太", "青木 直樹", "青木 直美", "東 学")
        val rows = listOf("グループA", "", "渡速真由美", "岡本親太", "青木直樹", "青木直", "東学")
        // 「青木直」は直樹とも直美とも同じだけ似ている
        assertEquals(mapOf(0 to 2, 1 to 3, 2 to 4, 4 to 6), PhotoRead.rowsOf(rows.map { listOf(it) }, names, emptySet()))
        assertFalse(1 in PhotoRead.rowsOf(rows.map { listOf(it) }, names, setOf(1)))
        // 同じ名前の行が 2 つあれば決めない
        assertTrue(PhotoRead.rowsOf(listOf(listOf("東学"), listOf("東学")), listOf("東 学"), emptySet()).isEmpty())
    }

    @Test fun theDatesAndTheMonthAreCheckedAgainstTheColumns() {
        val b = PhotoGrid.Block(IntArray(6) { it * 20 }, IntArray(33) { it * 30 })
        fun heads(shift: Int) = (1..31).associate { Triple(0, 0, it) to "${it + shift}" } + (1..31).associate { Triple(0, 1, it) to "火水木金土日月"[(it - 1) % 7].toString() }
        assertEquals(true, PhotoRead.datesSeen(b, 0, 31, listOf(heads(0))))
        assertEquals(false, PhotoRead.datesSeen(b, 0, 31, listOf(heads(1))))
        assertNull(PhotoRead.datesSeen(b, 0, 31, emptyList()))
        assertEquals(YearMonth.of(2026, 12), PhotoRead.month(listOf(b), 31, listOf("2026年12月 勤務表"), listOf(heads(0))))
        // 離れて書かれた題名（令和9年 1 月＝2027年1月、1 日は金曜）
        val apart = listOf("月" to 300, "令和9年" to 20, "1" to 200).map { (t, x) -> PhotoGrid.Text(t, x, 10) }
        val friday = (1..31).associate { Triple(0, 1, it) to "金土日月火水木"[(it - 1) % 7].toString() }
        assertEquals(YearMonth.of(2027, 1), PhotoRead.month(listOf(b), 31, PhotoRead.titleLines(apart), listOf(friday)))
        // 曜日が合わない年月・2 通り書かれた年月は使わない
        assertNull(PhotoRead.month(listOf(b), 31, listOf("2026年10月 勤務表"), listOf(heads(0))))
        assertNull(PhotoRead.month(listOf(b), 31, listOf("2026年12月", "作成 2026年11月"), listOf(heads(0))))
    }

    /** 記号の代わりに形の違う図形を描いた表。ぼけ・影・位置のずれがあっても、同じ形が 1 つのまとまりになり、空のマスは空になる。 */
    @Test fun cellsWithTheSameShapeFallIntoOneGroup() {
        val rnd = java.util.Random(7); val cw = 44; val ch = 40; val nx = 31; val ny = 8
        val im = BufferedImage(nx * cw, ny * ch, BufferedImage.TYPE_INT_RGB); val g = im.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color.WHITE; g.fillRect(0, 0, im.width, im.height)
        val truth = List(nx * ny) { rnd.nextInt(6) - 1 }
        for ((i, k) in truth.withIndex()) {
            val x = i % nx * cw + 12 + rnd.nextInt(5); val y = i / nx * ch + 10 + rnd.nextInt(5)
            if (rnd.nextInt(6) == 0) { g.color = Color(255, 242, 160); g.fillRect(i % nx * cw, i / nx * ch, cw, ch) }
            g.color = Color(40, 40, 40); g.stroke = java.awt.BasicStroke(3f)
            when (k) { 0 -> g.drawRect(x, y, 18, 18); 1 -> g.drawOval(x, y, 18, 18); 2 -> { g.drawLine(x, y, x + 18, y + 18); g.drawLine(x + 18, y, x, y + 18) }; 3 -> { g.drawLine(x, y + 9, x + 18, y + 9); g.drawLine(x + 9, y, x + 9, y + 18) }; 4 -> { g.drawLine(x, y, x, y + 18); g.drawLine(x, y + 18, x + 18, y + 18) } }
        }
        val px = IntArray(im.width * im.height) { i ->
            val c = im.getRGB(i % im.width, i / im.width); val f = 0.7 + 0.3 * (i % im.width) / im.width; val n = rnd.nextGaussian() * 3
            fun ch(s: Int) = (((c shr s) and 0xFF) * f + n).toInt().coerceIn(0, 255)
            (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        val p = PhotoGrid.Picture(px, im.width, im.height)
        val cells = truth.indices.map { intArrayOf(it % nx * cw, it / nx * ch, it % nx * cw + cw, it / nx * ch + ch) }
        val q = PhotoCells.groups(p, cells)
        for (i in truth.indices) assertEquals("マス $i", truth[i] < 0, q.of[i] < 0)
        for ((_, same) in truth.indices.filter { q.of[it] >= 0 }.groupBy { q.of[it] }) assertEquals(1, same.map { truth[it] }.distinct().size)
        assertTrue("まとまり ${q.count}", q.count in 5..10)
        assertEquals(q.count, PhotoCells.samples(p, cells, q).size)
    }

    /** ぼけて 1 マスずつではほとんど同じに見える 2 つの字も、まとめて平均すると違いが残る＝同じまとまりに混ぜない。 */
    @Test fun twoBlurredLookAlikesAreNotMixed() {
        val rnd = java.util.Random(3); val side = 40; val n = 60; val truth = List(n) { it % 2 }
        val px = IntArray(n * side * side)
        for (i in 0 until n) for (y in 0 until side) for (x in 0 until side) {
            fun edge(v: Int, a: Int, b: Int) = 1 / (1 + Math.exp((a - v) / 1.5)) - 1 / (1 + Math.exp((b - v) / 1.5))
            var dark = edge(x, 11, 29) * edge(y, 11, 29)
            if (truth[i] == 1) dark -= 0.9 * edge(x, 22, 29) * edge(y, 11, 18)
            val v = (235 * (1 - 0.7 * dark) + rnd.nextGaussian() * 6).toInt().coerceIn(0, 255)
            px[y * n * side + i * side + x] = (v shl 16) or (v shl 8) or v
        }
        val q = PhotoCells.groups(PhotoGrid.Picture(px, n * side, side), truth.indices.map { intArrayOf(it * side, 0, it * side + side, side) })
        for ((_, same) in truth.indices.groupBy { q.of[it] }) assertEquals(1, same.map { truth[it] }.distinct().size)
    }
}
