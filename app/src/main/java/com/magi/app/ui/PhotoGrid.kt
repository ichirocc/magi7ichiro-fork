package com.magi.app.ui

import com.magi.app.v6.nameMatchKey
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 勤務表の写真の罫線から升目を出し、職員の行の地の色（黄色系・グレー系＝希望）を画素で判定する。AI の答えに頼らず、同じ写真なら毎回同じ。
 * 紙を斜めから撮った写真は、罫線の四隅で台形を直してから測る。罫線の無い表・升目が数えられない表は null＝AI の答えのまま。Android に依存しない。
 */
object PhotoGrid {
    /** ARGB の画素（`Bitmap.getPixels` と同じ並び）。 */
    class Picture(val px: IntArray, val w: Int, val h: Int)

    /** ひとかたまりの表: [rows]＝横の罫線の y、[cols]＝縦の罫線の x（どちらも [Grid.flat] の座標）。 */
    class Block(val rows: IntArray, val cols: IntArray)

    /** [flat]＝台形を直した写真（直さなかったときは元の写真）。氏名の文字を探すのもこの写真。 */
    class Grid(val flat: Picture, val blocks: List<Block>)

    /** 読み取った文字の 1 行（[flat] の座標の中心）。 */
    class Text(val text: String, val x: Int, val y: Int)

    /** 直した写真の長辺の上限（px）。罫線と色を測るには足り、作業の配列は 40 MB 足らずで済む。写真もこの大きさで開いて渡す。 */
    const val FLAT_MAX = 2000
    /** 色の判定: 紙の色に比べた黄色み（(赤＋緑)/2 − 青）がこれを超えれば黄色系。 */
    const val YELLOW = 0.10
    /** 色の判定: 紙の明るさに比べてこれより暗く、色みの少ないものがグレー系。 */
    const val GREY = 0.90
    private const val GREY_TINT = 0.06

    fun find(photo: Picture): Grid? {
        val flat = straighten(photo)
        val (hl, vl) = rules(flat, max(flat.w, flat.h) / 30)
        val rows = peaks(DoubleArray(flat.h) { y -> var s = 0.0; for (x in 0 until flat.w) if (hl[y * flat.w + x]) s++; s }, flat.h / 80)
        if (rows.size < 4) return null
        // かたまり＝縦の罫線が 10 本以上通る行が続くところ（かたまりの間の空いた行で切る）
        val blocks = ArrayList<Block>()
        var cur = arrayListOf(rows[0])
        for (k in 1 until rows.size) {
            val a = rows[k - 1] + 2; val b = rows[k] - 2
            val through = DoubleArray(flat.w) { x -> if (b > a && (a until b).count { y -> vl[y * flat.w + x] } > 0.8 * (b - a)) 1.0 else 0.0 }
            if (through.max() > 0 && peaks(through, 3).size >= 10) cur.add(rows[k])
            else { block(flat, vl, cur)?.let { blocks += it }; cur = arrayListOf(rows[k]) }
        }
        block(flat, vl, cur)?.let { blocks += it }
        return if (blocks.isEmpty()) null else Grid(flat, blocks)
    }

    private fun block(flat: Picture, vl: BooleanArray, rows: List<Int>): Block? {
        if (rows.size < 4) return null
        val top = rows[min(2, rows.size - 1)]; val bottom = rows.last()
        val cols = peaks(DoubleArray(flat.w) { x -> var s = 0.0; for (y in top until bottom) if (vl[y * flat.w + x]) s++; s }, flat.w / 80)
        return if (cols.size < 3) null else Block(rows.toIntArray(), cols.toIntArray())
    }

    /**
     * 職員ごとの各日の色（true＝黄色系・グレー系）。氏名は [texts] の文字で探す（空白の違いは見ない）。行が見つからない職員・
     * 日の列が [days]＋氏名の列にならないかたまりの職員は入れない。同じ名前の職員（[skip]）も入れない。
     */
    fun wishes(grid: Grid, texts: List<Text>, names: List<String>, days: Int, skip: Set<Int> = emptySet()): Map<Int, BooleanArray> {
        val out = HashMap<Int, BooleanArray>()
        val blocks = grid.blocks.map { b -> fit(b, days) }
        val colours = blocks.map { b -> b?.let { colours(grid.flat, it) } }
        for ((i, name) in names.withIndex()) {
            if (i in skip) continue
            val key = nameMatchKey(name)
            val hits = texts.filter { nameMatchKey(it.text) == key }
            for (t in hits) {
                val bi = blocks.indexOfFirst { b -> b != null && t.x > b.cols[0] && t.x < b.cols[1] && t.y > b.rows.first() && t.y < b.rows.last() }
                if (bi < 0) continue
                val b = blocks[bi]!!
                val r = (0 until b.rows.size - 1).first { t.y >= b.rows[it] && t.y < b.rows[it + 1] }
                colours[bi]?.getOrNull(r)?.let { out[i] = it.copyOf(days) }
                break
            }
        }
        return out
    }

    /**
     * 氏名の列＋[days] 列ちょうどの縦線にそろえる。多いとき（紙の縁や枠の外の線）は、日の列の幅がいちばんそろう続きの [days]＋2 本を選ぶ。
     * 足りなければ null。
     */
    internal fun fit(b: Block, days: Int): Block? {
        val need = days + 2
        if (b.cols.size < need) return null
        if (b.cols.size == need) return b
        val best = (0..b.cols.size - need).minBy { s ->
            val w = (s + 1 until s + need - 1).map { (b.cols[it + 1] - b.cols[it]).toDouble() }
            val mean = w.average()
            w.sumOf { (it - mean) * (it - mean) } / (mean * mean)
        }
        return Block(b.rows, b.cols.copyOfRange(best, best + need))
    }

    /**
     * かたまりの行ごと・日ごとの色。セルの内側（端から 1/5 を除く）の明るい 6 割の画素の中央値を地の色とし、
     * 近くのセル（前後 3 行・3 列、見出しの 2 行を除く）のうち明るい半分の平均を紙の色として割る（写真の明るさ・影・色かぶりが場所で変わるため）。
     */
    private fun colours(p: Picture, b: Block): List<BooleanArray> {
        val nr = b.rows.size - 1; val nd = b.cols.size - 2
        val med = Array(nr) { r -> Array(nd) { d -> cellColour(p, b.cols[d + 1], b.rows[r], b.cols[d + 2], b.rows[r + 1]) } }
        return List(nr) { r ->
            BooleanArray(nd) { d ->
                val near = ArrayList<DoubleArray>()
                val first = if (nr > 3) 2 else 0
                for (rr in max(first, r - 3)..min(nr - 1, max(first, r) + 3)) for (dd in max(0, d - 3)..min(nd - 1, d + 3)) near += med[rr][dd]
                val lum = near.map { it.sum() / 3 }.sorted()
                val mid = lum[lum.size / 2]
                val bright = near.filter { it.sum() / 3 >= mid }
                val paper = DoubleArray(3) { c -> bright.sumOf { it[c] } / bright.size }
                val (red, green, blue) = DoubleArray(3) { c -> med[r][d][c] / max(1.0, paper[c]) }.let { Triple(it[0], it[1], it[2]) }
                val yellow = (red + green) / 2 - blue > YELLOW
                yellow || ((red + green + blue) / 3 < GREY && abs(red - blue) < GREY_TINT)
            }
        }
    }

    private fun cellColour(p: Picture, x0: Int, y0: Int, x1: Int, y1: Int): DoubleArray {
        val dx = (x1 - x0) / 5; val dy = (y1 - y0) / 5
        val list = ArrayList<Int>()
        for (y in y0 + dy until y1 - dy) for (x in x0 + dx until x1 - dx) list += p.px[y * p.w + x]
        if (list.isEmpty()) return doubleArrayOf(255.0, 255.0, 255.0)
        val lum = list.map { lum(it) }.sorted()
        val cut = lum[(lum.size * 2) / 5]
        val bg = list.filter { lum(it) >= cut }
        fun median(shift: Int) = bg.map { (it shr shift) and 0xFF }.sorted()[bg.size / 2].toDouble()
        return doubleArrayOf(median(16), median(8), median(0))
    }

    private fun lum(c: Int) = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3

    /** 罫線の画素: まわり 31×31 の平均より 10 暗い画素のうち、横に [len] 続くもの（横線）・縦に [vlen] 続くもの（縦線）。 */
    private fun rules(p: Picture, len: Int, vlen: Int = max(1, len / 3)): Pair<BooleanArray, BooleanArray> {
        val ink = ink(p)
        val hl = BooleanArray(p.w * p.h); val vl = BooleanArray(p.w * p.h)
        for (y in 0 until p.h) {
            var x = 0
            while (x < p.w) {
                if (!ink[y * p.w + x]) { x++; continue }
                var e = x; while (e < p.w && ink[y * p.w + e]) e++
                if (e - x >= len) for (k in x until e) hl[y * p.w + k] = true
                x = e
            }
        }
        for (x in 0 until p.w) {
            var y = 0
            while (y < p.h) {
                if (!ink[y * p.w + x]) { y++; continue }
                var e = y; while (e < p.h && ink[e * p.w + x]) e++
                if (e - y >= vlen) for (k in y until e) vl[k * p.w + x] = true
                y = e
            }
        }
        return hl to vl
    }

    private fun ink(p: Picture): BooleanArray {
        val w = p.w; val h = p.h
        val sum = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) { row += lum(p.px[y * w + x]); sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row }
        }
        val r = 15
        return BooleanArray(w * h) { i ->
            val x = i % w; val y = i / w
            val x0 = max(0, x - r); val y0 = max(0, y - r); val x1 = min(w, x + r + 1); val y1 = min(h, y + r + 1)
            val s = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]
            lum(p.px[i]) < s.toDouble() / ((x1 - x0) * (y1 - y0)) - 10
        }
    }

    /** 山（最大の半分を超える所）の真ん中。[minSep] より近い山は先のものだけ。 */
    internal fun peaks(profile: DoubleArray, minSep: Int): List<Int> {
        val th = 0.5 * (profile.maxOrNull() ?: 0.0)
        if (th <= 0) return emptyList()
        val out = ArrayList<Int>()
        var i = 0
        while (i < profile.size) {
            if (profile[i] <= th) { i++; continue }
            var e = i; while (e < profile.size && profile[e] > th) e++
            val mid = (i + e - 1) / 2
            if (out.isEmpty() || mid - out.last() >= minSep) out += mid
            i = e
        }
        return out
    }

    /**
     * 罫線の四隅で台形を直す。四隅は x＋y と x−y のいちばん大きい・小さい罫線の画素。囲む面積が写真の 3 割に満たないとき・
     * もうまっすぐなとき（画面の写し）はそのまま（大きすぎれば [FLAT_MAX] へ縮めるだけ）。
     */
    private fun straighten(p: Picture): Picture {
        // 斜めの線も途切れずに拾え、字の画（1 字の高さまで）は拾わない長さ
        val (hl, vl) = rules(p, max(p.w, p.h) / 60, max(p.w, p.h) / 60)
        var tl = -1; var br = -1; var tr = -1; var bl = -1
        var tlv = Int.MAX_VALUE; var brv = Int.MIN_VALUE; var trv = Int.MIN_VALUE; var blv = Int.MAX_VALUE
        for (i in 0 until p.w * p.h) {
            if (!hl[i] && !vl[i]) continue
            val x = i % p.w; val y = i / p.w
            if (x + y < tlv) { tlv = x + y; tl = i }; if (x + y > brv) { brv = x + y; br = i }
            if (x - y > trv) { trv = x - y; tr = i }; if (x - y < blv) { blv = x - y; bl = i }
        }
        if (tl < 0) return shrink(p)
        val q = listOf(tl, tr, br, bl).map { doubleArrayOf((it % p.w).toDouble(), (it / p.w).toDouble()) }
        var area = 0.0
        for (k in 0 until 4) { val a = q[k]; val b = q[(k + 1) % 4]; area += a[0] * b[1] - b[0] * a[1] }
        if (abs(area) / 2 < 0.3 * p.w * p.h) return shrink(p)
        val x0 = q.minOf { it[0] }; val y0 = q.minOf { it[1] }; val x1 = q.maxOf { it[0] }; val y1 = q.maxOf { it[1] }
        val box = listOf(doubleArrayOf(x0, y0), doubleArrayOf(x1, y0), doubleArrayOf(x1, y1), doubleArrayOf(x0, y1))
        if ((0 until 4).all { k -> hypot(q[k][0] - box[k][0], q[k][1] - box[k][1]) < 0.01 * max(x1 - x0, y1 - y0) }) return shrink(p)
        var w = max(hypot(q[1][0] - q[0][0], q[1][1] - q[0][1]), hypot(q[2][0] - q[3][0], q[2][1] - q[3][1]))
        var h = max(hypot(q[3][0] - q[0][0], q[3][1] - q[0][1]), hypot(q[2][0] - q[1][0], q[2][1] - q[1][1]))
        val s = min(1.0, FLAT_MAX / max(w, h)); w *= s; h *= s
        val W = w.roundToInt(); val H = h.roundToInt()
        val m = homography(listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(W.toDouble(), 0.0), doubleArrayOf(W.toDouble(), H.toDouble()), doubleArrayOf(0.0, H.toDouble())), q)
        val px = IntArray(W * H)
        for (y in 0 until H) for (x in 0 until W) {
            val d = m[6] * x + m[7] * y + 1
            val sx = ((m[0] * x + m[1] * y + m[2]) / d).roundToInt().coerceIn(0, p.w - 1)
            val sy = ((m[3] * x + m[4] * y + m[5]) / d).roundToInt().coerceIn(0, p.h - 1)
            px[y * W + x] = p.px[sy * p.w + sx]
        }
        return Picture(px, W, H)
    }

    private fun shrink(p: Picture): Picture {
        val s = FLAT_MAX.toDouble() / max(p.w, p.h)
        if (s >= 1) return p
        val W = max(1, (p.w * s).roundToInt()); val H = max(1, (p.h * s).roundToInt())
        return Picture(IntArray(W * H) { i -> p.px[min(p.h - 1, ((i / W) / s).toInt()) * p.w + min(p.w - 1, ((i % W) / s).toInt())] }, W, H)
    }

    /** [from] の 4 点を [to] へ写す射影（h33＝1 の 8 個）。 */
    internal fun homography(from: List<DoubleArray>, to: List<DoubleArray>): DoubleArray {
        val a = Array(8) { DoubleArray(9) }
        for (k in 0 until 4) {
            val (x, y) = from[k][0] to from[k][1]; val (u, v) = to[k][0] to to[k][1]
            a[2 * k] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * k + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (c in 0 until 8) {
            val pv = (c until 8).maxBy { abs(a[it][c]) }
            val t = a[c]; a[c] = a[pv]; a[pv] = t
            for (r in 0 until 8) if (r != c) { val f = a[r][c] / a[c][c]; for (k in c until 9) a[r][k] -= f * a[c][k] }
        }
        return DoubleArray(8) { a[it][8] / a[it][it] }
    }
}
