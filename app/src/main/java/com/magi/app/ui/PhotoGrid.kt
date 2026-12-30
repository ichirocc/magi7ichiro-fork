package com.magi.app.ui

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 勤務表の写真の罫線から升目を出し、セルの地の色（黄色系・グレー系＝希望）を画素で判定する。AI の答えに頼らず、同じ写真なら毎回同じ。
 * 斜めから撮った写真は台形を直してから測り、残った反りは罫線をたどって合わせる。罫線の無い表・升目が数えられない表は null。Android に依存しない。
 */
object PhotoGrid {
    /** ARGB の画素（`Bitmap.getPixels` と同じ並び）。 */
    class Picture(val px: IntArray, val w: Int, val h: Int)

    /**
     * ひとかたまりの表: [rows]＝横の罫線の y、[cols]＝縦の罫線の x（どちらも [Grid.flat] の座標、まっすぐでない罫線は真ん中の値）。
     * [xs]・[ys]＝横の罫線 r と縦の罫線 c の交点（紙の反りや傾きが残っていても、セルの場所が合う）。
     */
    class Block(val rows: IntArray, val cols: IntArray, val xs: Array<FloatArray>, val ys: Array<FloatArray>) {
        constructor(rows: IntArray, cols: IntArray) : this(rows, cols,
            Array(rows.size) { FloatArray(cols.size) { c -> cols[c].toFloat() } }, Array(rows.size) { r -> FloatArray(cols.size) { rows[r].toFloat() } })

        /** セル（行 [r]・列 [c]）の四角（左・上・右・下）。 */
        fun cell(r: Int, c: Int): IntArray = intArrayOf(
            ((xs[r][c] + xs[r + 1][c]) / 2).roundToInt(), ((ys[r][c] + ys[r][c + 1]) / 2).roundToInt(),
            ((xs[r][c + 1] + xs[r + 1][c + 1]) / 2).roundToInt(), ((ys[r + 1][c] + ys[r + 1][c + 1]) / 2).roundToInt())
    }

    /** [flat]＝台形を直した写真（直さなかったときは元の写真）。字もこの写真から切り出す。 */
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
    private const val SMOOTH = 4
    private const val DARK = 0.955

    /**
     * 台形の直し方を、紙の縁まで入れた四隅・表の罫線の四隅・直さない、の順に試し、日の列の幅がそろったものを採る
     * （幅の違う表が並ぶ・紙の縁が片側だけ写るなど、四隅を取り違えた直し方を使わない）。どれもそろわなければ、いちばんマスの多いもの。
     */
    fun find(photo: Picture): Grid? {
        val (hl, vl) = rules(photo, max(photo.w, photo.h) / 60, max(photo.w, photo.h) / 60)
        val tries = sequenceOf(false, true, null).map { tablesOnly -> if (tablesOnly == null) shrink(photo) else straighten(photo, parts(hl, vl, photo.w, photo.h, tablesOnly)) }
        var best: Grid? = null; var most = 0
        for (t in tries) {
            val g = tables(t ?: continue) ?: continue
            if (g.blocks.all { even(it) }) return g
            val cells = g.blocks.filter { even(it) }.sumOf { it.rows.size * it.cols.size } * 10 + g.blocks.sumOf { it.rows.size * it.cols.size }
            if (cells > most) { best = g; most = cells }
        }
        return best
    }

    /** 列の幅が左半分と右半分でそろっているか（氏名の列を除く）。 */
    private fun even(b: Block): Boolean {
        val gaps = (1 until b.cols.size - 1).map { b.cols[it + 1] - b.cols[it] }
        if (gaps.size < 4) return false
        fun mid(l: List<Int>) = l.sorted()[l.size / 2].toDouble()
        val left = mid(gaps.take(gaps.size / 2)); val right = mid(gaps.drop(gaps.size / 2))
        return abs(left - right) <= 0.08 * max(left, right) + 1
    }

    private fun tables(flat: Picture): Grid? {
        val (hl, vl) = rules(flat, max(flat.w, flat.h) / 30)
        val lines = rowLines(flat, hl)
        if (lines.size < 4) return null
        // かたまり＝縦の罫線が 10 本以上通る行が続くところ（かたまりの間の空いた行で切る）
        val blocks = ArrayList<Block>()
        var from = 0
        val ups = ArrayList<List<Pair<Float, Float>>>()
        for (k in 0 until lines.size) {
            val up = if (k + 1 < lines.size) uprights(flat, vl, lines[k], lines[k + 1]) else emptyList()
            if (up.size >= 10) { ups += up; continue }
            if (k - from >= 3) block(flat, lines.subList(from, k + 1), ups)?.let { blocks += it }
            ups.clear(); from = k + 1
        }
        return if (blocks.isEmpty()) null else Grid(flat, blocks)
    }

    /** 罫線をたどった折れ線: [t]＝たどった向きの場所、[v]＝その場所での位置。 */
    private class Track(val t: ArrayList<Float>, val v: ArrayList<Float>) {
        /** 場所 [x] での位置。端の外は、端の近くの傾きで延ばす。 */
        fun at(x: Float): Float {
            if (t.size == 1) return v[0]
            if (x <= t[0]) { val k = min(3, t.size - 1); return v[0] + (v[k] - v[0]) / (t[k] - t[0]) * (x - t[0]) }
            val n = t.size - 1
            if (x >= t[n]) { val k = max(0, n - 3); return v[n] + (v[n] - v[k]) / (t[n] - t[k]) * (x - t[n]) }
            var i = 0; while (t[i + 1] < x) i++
            return v[i] + (v[i + 1] - v[i]) * (x - t[i]) / (t[i + 1] - t[i])
        }
    }

    /** 帯ごとの山 [bands]（場所, 位置の並び）を、となりの帯のいちばん近い山へつないで折れ線にする。[skip]＝山が抜けてもつなぐ帯の数。 */
    private fun link(bands: List<Pair<Float, List<Float>>>, tol: Float, skip: Int): List<Track> {
        val done = ArrayList<Track>(); val lastBand = ArrayList<Int>()
        for ((b, band) in bands.withIndex()) {
            val (t, peaks) = band
            val used = HashSet<Int>()
            val pairs = ArrayList<Triple<Float, Int, Int>>()
            for (i in done.indices) if (b - lastBand[i] <= skip) for (p in peaks.indices) { val e = abs(done[i].at(t) - peaks[p]); if (e <= tol) pairs += Triple(e, i, p) }
            for ((_, i, p) in pairs.sortedBy { it.first }) if (lastBand[i] != b && used.add(p)) { done[i].t += t; done[i].v += peaks[p]; lastBand[i] = b }
            for (p in peaks.indices) if (p !in used) { done += Track(arrayListOf(t), arrayListOf(peaks[p])); lastBand += b }
        }
        return done
    }

    /** 横の罫線（上から順）。写真を縦の帯に分け、帯ごとの山をつなぐ＝紙の反りで曲がった線もたどれる。 */
    private fun rowLines(p: Picture, hl: BooleanArray): List<Track> {
        val bw = max(8, p.w / 24)
        val bands = (0 until p.w / bw).map { b ->
            val count = IntArray(p.h) { y -> var s = 0; for (x in b * bw until (b + 1) * bw) if (hl[y * p.w + x] || (y > 0 && hl[(y - 1) * p.w + x]) || (y + 1 < p.h && hl[(y + 1) * p.w + x])) s++; s }
            (b + 0.5f) * bw to humps(count, bw * 6 / 10)
        }
        val tracks = link(bands, max(4f, p.h / 160f), 6)
        val most = tracks.maxOfOrNull { it.t.size } ?: return emptyList()
        return tracks.filter { it.t.size >= 0.5 * most }.sortedBy { it.at(p.w / 2f) }
    }

    /** 横の罫線 2 本の間を上から下まで通る縦の罫線（y, x）。 */
    private fun uprights(p: Picture, vl: BooleanArray, top: Track, bottom: Track): List<Pair<Float, Float>> {
        val count = IntArray(p.w)
        for (x in 0 until p.w) {
            val a = top.at(x.toFloat()).roundToInt() + 2; val b = bottom.at(x.toFloat()).roundToInt() - 2
            if (b - a < 4 || a < 0 || b > p.h) continue
            var s = 0
            for (y in a until b) if (vl[y * p.w + x] || (x > 0 && vl[y * p.w + x - 1]) || (x + 1 < p.w && vl[y * p.w + x + 1])) s++
            count[x] = s * 100 / (b - a)
        }
        return humps(count, 80).map { x -> (top.at(x) + bottom.at(x)) / 2 to x }
    }

    /** [th] 以上が続くところの真ん中。 */
    private fun humps(count: IntArray, th: Int): List<Float> {
        val out = ArrayList<Float>()
        var i = 0
        while (i < count.size) {
            if (count[i] < th) { i++; continue }
            var e = i; while (e < count.size && count[e] >= th) e++
            out += (i + e - 1) / 2f
            i = e
        }
        return out
    }

    private fun block(flat: Picture, lines: List<Track>, ups: List<List<Pair<Float, Float>>>): Block? {
        val bands = ups.map { u -> u.map { it.first }.average().toFloat() to u.map { it.second } }
        val cols = link(bands, max(4f, flat.w / 250f), 3).filter { it.t.size >= 0.6 * bands.size }.sortedBy { it.at(bands[bands.size / 2].first) }
        if (cols.size < 3) return null
        val mid = flat.w / 2f
        val xs = Array(lines.size) { r -> FloatArray(cols.size) { c -> cols[c].at(lines[r].at(mid)) } }
        val ys = Array(lines.size) { r -> FloatArray(cols.size) { c -> lines[r].at(xs[r][c]) } }
        return Block(IntArray(lines.size) { r -> lines[r].at(mid).roundToInt() }, IntArray(cols.size) { c -> xs[lines.size / 2][c].roundToInt() }, xs, ys)
    }

    /**
     * 氏名の列＋[days] 列にそろえる。日の列＝同じ幅で続く [days] 列（等間隔の場所の 9 割以上に縦線がある、いちばん左の並び。
     * 字の画や紙の縁を拾った余分な線は使わず、途切れて拾えなかった線は前後から補う）。氏名の列＝その左の線から先（番号などの列も含む）。
     * 見つからなければ null。
     */
    internal fun fit(b: Block, days: Int): Block? {
        val n = b.cols.size
        var best: IntArray? = null; var bestScore = 0.0
        for (s in 1 until n) for (e in s + 1 until n) {
            val pitch = (b.cols[e] - b.cols[s]).toDouble() / days
            if (e - s < 0.9 * days || pitch < 8) continue
            val pick = IntArray(days + 1) { -1 }; var hits = 0; var off = 0.0; var c = s
            for (d in 0..days) {
                val x = b.cols[s] + pitch * d
                while (c + 1 < n && abs(b.cols[c + 1] - x) <= abs(b.cols[c] - x)) c++
                val gap = abs(b.cols[c] - x) / pitch
                if (gap < 0.35) { pick[d] = c; hits++; off += gap }
            }
            val score = hits - 3 * (days + 1 - hits) - 0.5 * off
            if (hits >= 0.9 * (days + 1) && pick[1] >= 0 && pick[days - 1] >= 0 && score > bestScore + 0.5) { best = pick; bestScore = score }
        }
        return best?.let { align(b, steady(b, it, days), days) }
    }

    /** [pick] から、前後の線の真ん中より [STEADY]×列の幅を超えてずれた線（字の画を罫線と取り違えたもの）を外す。外す線が 1/4 を超えるなら、幅がそろわない表と見てそのまま。 */
    private fun steady(b: Block, pick: IntArray, days: Int): IntArray {
        val out = pick.copyOf(); val pitch = (b.cols[pick[days]] - b.cols[pick[0]]).toFloat() / days
        repeat(days / 4) {
            var worst = -1; var most = STEADY * pitch
            for (d in 1 until days) if (out[d] >= 0) {
                val l = (d - 1 downTo 0).first { out[it] >= 0 }; val r = (d + 1..days).first { out[it] >= 0 }
                val gap = abs(b.cols[out[d]] - b.cols[out[l]] - (b.cols[out[r]] - b.cols[out[l]]).toFloat() * (d - l) / (r - l))
                if (gap > most) { most = gap; worst = d }
            }
            if (worst < 0) return out
            out[worst] = -1
        }
        return pick
    }

    private const val STEADY = 0.06f

    /**
     * 表を全部 [fit] する。線が足りず合わなかった表は、合った表と日の列の場所がそろっていれば（ずれをそろえると、両端と半分以上の線が
     * [SAME_COLUMN] 以内で重なる）、同じ並びの表と見る＝影やぼけで縦の線が途切れた表も落とさない。
     */
    fun fitAll(blocks: List<Block>, days: Int): List<Block?> {
        val fitted = blocks.map { fit(it, days) }
        return blocks.indices.map { i ->
            fitted[i] ?: fitted.filterNotNull().firstNotNullOfOrNull { f ->
                val b = blocks[i]; val pitch = (f.cols[days + 1] - f.cols[1]).toDouble() / days
                val near = IntArray(days + 1) { d -> b.cols.indices.minBy { abs(b.cols[it] - f.cols[d + 1]) } }
                fun off(d: Int) = b.cols[near[d]] - f.cols[d + 1]
                val shift = (0..days).map { off(it) }.sorted()[days / 2]
                val pick = IntArray(days + 1) { d -> near[d].takeIf { abs(shift) <= 0.2 * pitch && abs(off(d) - shift) <= SAME_COLUMN * pitch } ?: -1 }
                if (pick[0] > 0 && pick[days] >= 0 && pick.count { it >= 0 } * 2 > days) align(b, pick, days, f) else null
            }
        }
    }

    private const val SAME_COLUMN = 0.05

    /** 氏名の列と、日の列の線 [pick]（線の番号、無い線は -1）だけの表にする。無い線は前後から補う（[like]＝列の幅の手本にする表、無ければ等しい幅）。 */
    private fun align(b: Block, pick: IntArray, days: Int, like: Block? = null): Block {
        val nr = b.rows.size
        fun at(line: (Int) -> Float, d: Int): Float {
            if (pick[d] >= 0) return line(pick[d])
            var l = d; while (pick[l] < 0) l--
            var r = d; while (pick[r] < 0) r++
            val t = if (like == null) (d - l).toFloat() / (r - l) else (like.cols[d + 1] - like.cols[l + 1]).toFloat() / (like.cols[r + 1] - like.cols[l + 1])
            return line(pick[l]) + (line(pick[r]) - line(pick[l])) * t
        }
        // 氏名の列の左端: 日の列より広く空いた、いちばん近い線（無ければいちばん左）
        val width = (b.cols[pick[days]] - b.cols[pick[0]]).toDouble() / days
        val left = (pick[0] - 1 downTo 0).firstOrNull { b.cols[pick[0]] - b.cols[it] > 1.2 * width } ?: 0
        fun row(line: (Int) -> Float) = FloatArray(days + 2) { c -> if (c == 0) line(left) else at(line, c - 1) }
        val xs = Array(nr) { r -> row { c -> b.xs[r][c] } }; val ys = Array(nr) { r -> row { c -> b.ys[r][c] } }
        return Block(b.rows, IntArray(days + 2) { c -> xs[nr / 2][c].roundToInt() }, xs, ys)
    }

    /**
     * かたまりの行ごと・日ごとの色。セルの内側（端から 1/5 を除く）の明るい 6 割の画素の中央値を地の色とし、
     * 近くのセル（前後 3 行・3 列、見出しの 2 行を除く）のうち明るい半分の平均を紙の色として割る（写真の明るさ・影・色かぶりが場所で変わるため）。
     */
    internal fun colours(p: Picture, b: Block): List<BooleanArray> {
        val nr = b.rows.size - 1; val nd = b.cols.size - 2
        val med = Array(nr) { r -> Array(nd) { d -> b.cell(r, d + 1).let { cellColour(p, it[0], it[1], it[2], it[3]) } } }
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

    /** 罫線の画素: 線の向きにならした明るさ（[ink]）がまわり 31×31 の平均より暗い画素のうち、横に [len] 続くもの（横線）・縦に [vlen] 続くもの（縦線）。 */
    private fun rules(p: Picture, len: Int, vlen: Int = max(1, len / 3)): Pair<BooleanArray, BooleanArray> {
        val (hi, vi) = ink(p)
        return runs(hi, p.w, p.h, len, alongX = true) to runs(vi, p.w, p.h, vlen, alongX = false)
    }

    private fun runs(ink: BooleanArray, w: Int, h: Int, len: Int, alongX: Boolean): BooleanArray {
        val out = BooleanArray(w * h)
        val lines = if (alongX) h else w; val n = if (alongX) w else h; val step = if (alongX) 1 else w; val next = if (alongX) w else 1
        for (k in 0 until lines) {
            var i = 0
            while (i < n) {
                if (!ink[k * next + i * step]) { i++; continue }
                var e = i; while (e < n && ink[k * next + e * step]) e++
                if (e - i >= len) for (q in i until e) out[k * next + q * step] = true
                i = e
            }
        }
        return out
    }

    /** 横線・縦線それぞれの暗い画素。線の向きに前後 [SMOOTH] 画素の平均をとってから、まわりの平均の [DARK] 倍より暗いかを見る（ぼけて薄い線も拾え、紙のざらつきは拾わない）。 */
    private fun ink(p: Picture): Pair<BooleanArray, BooleanArray> {
        val w = p.w; val h = p.h
        val sum = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) { row += lum(p.px[y * w + x]); sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row }
        }
        fun mean(x: Int, y: Int, rx: Int, ry: Int): Double {
            val x0 = max(0, x - rx); val y0 = max(0, y - ry); val x1 = min(w, x + rx + 1); val y1 = min(h, y + ry + 1)
            return (sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]).toDouble() / ((x1 - x0) * (y1 - y0))
        }
        val hi = BooleanArray(w * h); val vi = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val th = mean(x, y, 15, 15) * DARK
            hi[y * w + x] = mean(x, y, SMOOTH, 0) < th
            vi[y * w + x] = mean(x, y, 0, SMOOTH) < th
        }
        return hi to vi
    }

    /**
     * 罫線の画素 [lines] の四隅で台形を直す。四隅は x＋y と x−y のいちばん大きい・小さい画素。罫線が無い・囲む面積が写真の 15% に
     * 満たないときは null。もうまっすぐなとき（画面の写し）はそのまま（大きすぎれば [FLAT_MAX] へ縮めるだけ）。
     */
    private fun straighten(p: Picture, lines: BooleanArray): Picture? {
        var tl = -1; var br = -1; var tr = -1; var bl = -1
        var tlv = Int.MAX_VALUE; var brv = Int.MIN_VALUE; var trv = Int.MIN_VALUE; var blv = Int.MAX_VALUE
        for (i in 0 until p.w * p.h) {
            if (!lines[i]) continue
            val x = i % p.w; val y = i / p.w
            if (x + y < tlv) { tlv = x + y; tl = i }; if (x + y > brv) { brv = x + y; br = i }
            if (x - y > trv) { trv = x - y; tr = i }; if (x - y < blv) { blv = x - y; bl = i }
        }
        if (tl < 0) return null
        val q = listOf(tl, tr, br, bl).map { doubleArrayOf((it % p.w).toDouble(), (it / p.w).toDouble()) }
        var area = 0.0
        for (k in 0 until 4) { val a = q[k]; val b = q[(k + 1) % 4]; area += a[0] * b[1] - b[0] * a[1] }
        if (abs(area) / 2 < 0.15 * p.w * p.h) return null
        val x0 = q.minOf { it[0] }; val y0 = q.minOf { it[1] }; val x1 = q.maxOf { it[0] }; val y1 = q.maxOf { it[1] }
        val box = listOf(doubleArrayOf(x0, y0), doubleArrayOf(x1, y0), doubleArrayOf(x1, y1), doubleArrayOf(x0, y1))
        if ((0 until 4).all { k -> hypot(q[k][0] - box[k][0], q[k][1] - box[k][1]) < 0.01 * max(x1 - x0, y1 - y0) }) return shrink(p)
        var w = max(hypot(q[1][0] - q[0][0], q[1][1] - q[0][1]), hypot(q[2][0] - q[3][0], q[2][1] - q[3][1]))
        var h = max(hypot(q[3][0] - q[0][0], q[3][1] - q[0][1]), hypot(q[2][0] - q[1][0], q[2][1] - q[1][1]))
        val s = min(1.0, FLAT_MAX / max(w, h)); w *= s; h *= s
        val W = w.roundToInt(); val H = h.roundToInt()
        val m = homography(listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(W.toDouble(), 0.0), doubleArrayOf(W.toDouble(), H.toDouble()), doubleArrayOf(0.0, H.toDouble())), q)
        return warp(p, m, W, H)
    }

    /**
     * 罫線の画素のうち、つながった広がりが写真の 1/5 以上のもの（題名などの字の画を四隅と取り違えない）。
     * [tablesOnly]＝さらに、横に切ると縦の線が 10 本以上あるもの（表）だけ＝紙の縁・机の線を除く。
     */
    private fun parts(hl: BooleanArray, vl: BooleanArray, w: Int, h: Int, tablesOnly: Boolean): BooleanArray {
        val out = BooleanArray(w * h); val of = IntArray(w * h); val queue = IntArray(w * h); var id = 0
        for (i in 0 until w * h) {
            if (of[i] != 0 || (!hl[i] && !vl[i])) continue
            var n = 0; var k = 0; var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
            id++; queue[n++] = i; of[i] = id
            while (k < n) {
                val c = queue[k++]; val x = c % w; val y = c / w
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val o = yy * w + xx
                    if (of[o] == 0 && (hl[o] || vl[o])) { of[o] = id; queue[n++] = o }
                }
            }
            if (max(x1 - x0, y1 - y0) < max(w, h) / 5) continue
            if (tablesOnly && (1..9).none { t -> val y = y0 + (y1 - y0) * t / 10; (x0 + 1..x1).count { x -> of[y * w + x] == id && of[y * w + x - 1] != id } >= 10 }) continue
            for (q in 0 until n) out[queue[q]] = true
        }
        return out
    }

    /** 射影 [m] で写した大きさ [w]×[h] の写真（近くの 4 画素を混ぜる＝細い線と字が欠けない）。 */
    private fun warp(p: Picture, m: DoubleArray, w: Int, h: Int): Picture {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val d = m[6] * x + m[7] * y + 1
            val sx = ((m[0] * x + m[1] * y + m[2]) / d).coerceIn(0.0, p.w - 1.0)
            val sy = ((m[3] * x + m[4] * y + m[5]) / d).coerceIn(0.0, p.h - 1.0)
            val x0 = sx.toInt(); val y0 = sy.toInt(); val x1 = min(x0 + 1, p.w - 1); val y1 = min(y0 + 1, p.h - 1)
            val fx = ((sx - x0) * 256).toInt(); val fy = ((sy - y0) * 256).toInt()
            val a = p.px[y0 * p.w + x0]; val b = p.px[y0 * p.w + x1]; val c = p.px[y1 * p.w + x0]; val e = p.px[y1 * p.w + x1]
            fun mix(s: Int) = ((((a shr s) and 0xFF) * (256 - fx) + ((b shr s) and 0xFF) * fx) * (256 - fy) + (((c shr s) and 0xFF) * (256 - fx) + ((e shr s) and 0xFF) * fx) * fy) shr 16
            px[y * w + x] = (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }
        return Picture(px, w, h)
    }

    private fun shrink(p: Picture): Picture {
        val s = min(1.0, FLAT_MAX.toDouble() / max(p.w, p.h))
        val m = doubleArrayOf(1 / s, 0.0, 0.0, 0.0, 1 / s, 0.0, 0.0, 0.0)
        return if (s >= 1) p else warp(p, m, max(1, (p.w * s).roundToInt()), max(1, (p.h * s).roundToInt()))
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
