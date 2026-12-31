package com.magi.app.ui

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 勤務表の写真の罫線から升目を出し、セルの地の色（[Hue]）を画素で判定する。AI の答えに頼らず、同じ写真なら毎回同じ。
 * 斜めから撮った写真は台形を直してから測り、残った反りは罫線をたどって合わせる。罫線の無い表・升目が数えられない表は null。Android に依存しない。
 */
object PhotoGrid {
    /** ARGB の画素（`Bitmap.getPixels` と同じ並び）。 */
    class Picture(val px: IntArray, val w: Int, val h: Int)

    /**
     * ひとかたまりの表: [rows]＝横の罫線の y、[cols]＝縦の罫線の x（どちらも [Grid.flat] の座標、まっすぐでない罫線は真ん中の値）。
     * [xs]・[ys]＝横の罫線 r と縦の罫線 c の交点（紙の反りや傾きが残っていても、セルの場所が合う）。
     * [labels]＝氏名の列と見た列のさらに左の列（1 列ずつの表、近い順）。氏名と日の間に「予定」などの列がある表では、こちらが氏名。
     */
    class Block(val rows: IntArray, val cols: IntArray, val xs: Array<FloatArray>, val ys: Array<FloatArray>, val labels: List<Block> = emptyList()) {
        constructor(rows: IntArray, cols: IntArray) : this(rows, cols,
            Array(rows.size) { FloatArray(cols.size) { c -> cols[c].toFloat() } }, Array(rows.size) { r -> FloatArray(cols.size) { rows[r].toFloat() } })

        /** 行 [rs] だけの表。 */
        fun part(rs: IntRange): Block = Block(rows.copyOfRange(rs.first, rs.last + 2), cols, xs.copyOfRange(rs.first, rs.last + 2), ys.copyOfRange(rs.first, rs.last + 2), labels.map { it.part(rs) })

        /** セル（行 [r]・列 [c]）の四角（左・上・右・下）。 */
        fun cell(r: Int, c: Int): IntArray = intArrayOf(
            ((xs[r][c] + xs[r + 1][c]) / 2).roundToInt(), ((ys[r][c] + ys[r][c + 1]) / 2).roundToInt(),
            ((xs[r][c + 1] + xs[r + 1][c + 1]) / 2).roundToInt(), ((ys[r + 1][c] + ys[r + 1][c + 1]) / 2).roundToInt())
    }

    /** [flat]＝台形を直した写真（直さなかったときは元の写真）。字もこの写真から切り出す。[above]＝台形を直すときに切り落とした、[flat] の上の帯（題名が写っていることがある）。 */
    class Grid(val flat: Picture, val blocks: List<Block>, val above: Picture? = null)

    /** 読み取った文字の 1 行（[flat] の座標の中心）。 */
    class Text(val text: String, val x: Int, val y: Int)

    /** 直した写真の長辺の上限（px）。罫線と色を測るには足り、作業の配列は 40 MB 足らずで済む。写真もこの大きさで開いて渡す。 */
    const val FLAT_MAX = 2000
    /** セルの地の色の仲間。 */
    enum class Hue(val label: String) { YELLOW("黄色系"), GREEN("緑系"), RED("赤系"), BLUE("青系"), GREY("灰色系") }

    /** 色の判定: 紙を 1 とした赤・緑・青の、いちばん大きい割合と小さい割合の差（大きい割合に対する比）がこれを超えれば色つき。黄色は [PALE_TINT]。 */
    private const val TINT = 0.16
    private const val PALE_TINT = 0.10
    private const val DEEP = 0.85
    private const val DARK_YELLOW = 0.6
    /** 色の判定: 紙の明るさに比べてこれより暗く、色みの少ないものがグレー系。 */
    private const val GREY = 0.90
    private const val GREY_BESIDE = 0.905
    private const val SMOOTH = 4
    private const val DARK = 0.955
    /** 縞の境: 紙の写真は 0.013 以下、画面を撮った写真は 0.027 以上（実測）。 */
    private const val STRIPES = 0.02

    /**
     * 台形の直し方を、紙の縁まで入れた四隅・表の罫線の四隅・直さない、の順に試し、日の列の幅がそろったものを採る
     * （幅の違う表が並ぶ・紙の縁が片側だけ写るなど、四隅を取り違えた直し方を使わない）。どれもそろわなければ、いちばんマスの多いもの。
     */
    fun find(photo: Picture): Grid? {
        val (hl, vl) = rules(photo, max(photo.w, photo.h) / 60, max(photo.w, photo.h) / 60)
        val tries = sequenceOf(false, true, null).map { tablesOnly -> if (tablesOnly == null) shrink(photo) to null else straighten(photo, parts(hl, vl, photo.w, photo.h, tablesOnly)) }
        var best: Grid? = null; var most = 0
        for (t in tries) {
            val (flat, up) = t ?: continue
            val g = tables(flat, up) ?: continue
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

    private fun tables(flat: Picture, above: Picture?): Grid? {
        val (hl, vl) = rules(flat, max(flat.w, flat.h) / 30)
        val lines = more(rowLines(flat, hl), rowLines(flat, rules(flat, max(flat.w, flat.h) / 45).first), flat.w / 2f)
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
        return if (blocks.isEmpty()) null else Grid(flat, blocks, above)
    }

    /** 罫線をたどった折れ線: [t]＝たどった向きの場所、[v]＝その場所での位置。 */
    private class Track(val t: ArrayList<Float>, val v: ArrayList<Float>) {
        /** 場所 [x] での位置。端の外は、端の近くの傾きで延ばす。 */
        fun at(x: Float): Float {
            if (t.size == 1) return v[0]
            if (x <= t[0]) { val k = min(5, t.size - 1); return v[0] + (v[k] - v[0]) / (t[k] - t[0]) * (x - t[0]) }
            val n = t.size - 1
            if (x >= t[n]) { val k = max(0, n - 5); return v[n] + (v[n] - v[k]) / (t[n] - t[k]) * (x - t[n]) }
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

    /** 横の罫線 [sure] に、短く途切れた線まで拾った [fine] のうち、どの罫線からも行の高さの [APART] 倍より離れたものを足す（傾いて途切れた罫線を落とさない）。 */
    private fun more(sure: List<Track>, fine: List<Track>, mid: Float): List<Track> {
        if (sure.size < 4) return sure
        val high = (1 until sure.size).map { sure[it].at(mid) - sure[it - 1].at(mid) }.sorted()[(sure.size - 1) / 2]
        val out = sure.toMutableList()
        for (f in fine) if (out.none { abs(it.at(mid) - f.at(mid)) < APART * high }) out += f
        return out.sortedBy { it.at(mid) }
    }

    private const val APART = 0.75f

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
        val cols = link(bands, max(4f, flat.w / 250f), 8).filter { it.t.size >= 0.35 * bands.size }.sortedBy { it.at(bands[bands.size / 2].first) }
        if (cols.size < 3) return null
        val mid = flat.w / 2f
        val xs = Array(lines.size) { r -> FloatArray(cols.size) { c -> cols[c].at(lines[r].at(mid)) } }
        val ys = Array(lines.size) { r -> FloatArray(cols.size) { c -> lines[r].at(xs[r][c]) } }
        return Block(IntArray(lines.size) { r -> lines[r].at(mid).roundToInt() }, IntArray(cols.size) { c -> xs[lines.size / 2][c].roundToInt() }, xs, ys)
    }

    /**
     * 氏名の列＋[days] 列にそろえる。日の列＝同じ幅（または遠近で少しずつ変わる幅、[LEANS]）で続く [days] 列（決まった場所の 9 割以上に縦線がある、いちばん左の並び。
     * 字の画や紙の縁を拾った余分な線は使わず、途切れて拾えなかった線は前後から補う）。氏名の列＝その左の線から先（番号などの列も含む）。
     * 見つからなければ null。
     */
    internal fun fit(b: Block, days: Int): Block? = fit(b, days, LEANS, 0.9, 0.35)

    /** [least]＝日の線のうち見つかった割合の下限、[tol]＝決まった場所からのずれの上限（列の幅の何倍か）。線が多く欠けた表は、ずれを厳しく見る。 */
    private fun fit(b: Block, days: Int, leans: List<Double>, least: Double, tol: Double): Block? {
        val n = b.cols.size
        var best: IntArray? = null; var bestScore = -1e9
        // 両端のどちらか 1 本が拾えていない表もあるので、線 s・e を 1 本内側と見た場合も試す
        for (s in 1 until n) for (e in s + 1 until n) for (ds in 0..1) for (de in days - 2..days) for (lean in leans) {
            val across = (b.cols[e] - b.cols[s]).toDouble(); val pitch = across / (de - ds)
            if (e - s < least * days || pitch < 8) break
            fun place(d: Int) = d * (1 + lean) / (1 + lean * d / days)
            val scale = across / (place(de) - place(ds))
            val pick = IntArray(days + 1) { -1 }; var hits = 0; var off = 0.0; var c = 0
            for (d in 0..days) {
                val x = b.cols[s] + scale * (place(d) - place(ds))
                while (c + 1 < n && abs(b.cols[c + 1] - x) <= abs(b.cols[c] - x)) c++
                val gap = abs(b.cols[c] - x) / pitch
                if (gap < tol) { pick[d] = c; hits++; off += gap }
            }
            if (hits < least * (days + 1) || pick[ds] != s || pick[de] != e || ds == 1 && pick[0] >= 0 || (de + 1..days).any { pick[it] >= 0 }) continue
            // 日の列の左は、幅の違う氏名などの列。同じ幅の列が続くなら 1 日ずれている
            val before = b.cols[s] - scale * (place(ds) - place(-1))
            val same = (0 until s).any { abs(b.cols[it] - before) < 0.12 * pitch }
            // 1 日の左端が拾えていないと見るなら、その左の線は 1 日と氏名などの列の幅だけ離れている
            val near = ds == 1 && b.cols[s] - b.cols[s - 1] < 2.2 * pitch
            val score = hits - 3 * (days + 1 - hits) - 0.5 * off - abs(lean) - (if (same) 6 else 0) - if (near) 6 else 0
            if (score > bestScore + 0.5) { best = pick; bestScore = score }
        }
        return best?.let { align(b, steady(b, it, days), days) }
    }

    /** 直しきれなかった遠近の強さ（0＝列の幅が全部同じ。0.2＝左端の列が右端の約 1.4 倍）。 */
    private val LEANS = listOf(0.0, 0.05, -0.05, 0.1, -0.1, 0.15, -0.15, 0.2, -0.2)
    private val FINE_LEANS = (-12..12).map { it * 0.02 }.sortedBy { abs(it) }

    /** [pick] から、前後の線の真ん中より [STEADY]×列の幅を超えてずれた線（字の画を罫線と取り違えたもの）を外す。外す線が 1/4 を超えるなら、幅がそろわない表と見てそのまま。 */
    private fun steady(b: Block, pick: IntArray, days: Int): IntArray {
        val out = pick.copyOf(); val ends = pick.indices.first { pick[it] >= 0 } to pick.indices.last { pick[it] >= 0 }
        val pitch = (b.cols[pick[ends.second]] - b.cols[pick[ends.first]]).toFloat() / (ends.second - ends.first)
        repeat(days / 4) {
            var worst = -1; var most = STEADY * pitch
            for (d in ends.first + 1 until ends.second) if (out[d] >= 0) {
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
     * 表を全部 [fit] する。線が足りず合わなかった表は、合った表と日の列の場所がそろっていれば同じ並びの表と見る（[beside]）＝影やぼけで
     * 縦の線が途切れた表も落とさない。どの表も合わなければ、少ない線でも決まった場所にぴったり並ぶところを探す。
     */
    fun fitAll(blocks: List<Block>, days: Int): List<Block?> {
        val sure = blocks.map { fit(it, days) }.toMutableList()
        if (sure.all { it == null }) blocks.indices.maxByOrNull { blocks[it].cols.size }?.let { sure[it] = fit(blocks[it], days, FINE_LEANS, 0.6, 0.12) }
        // 日の列の場所がいちばん多くの表でそろう並びを手本にし、違う並びになった表も手本に合えば直す（1 枚の紙の表は日の列が縦にそろう）
        // そろう＝両端の場所が同じか、（斜めに写って下の表ほど広がっても変わらない）左の列の幅が日の列の幅の何倍かが同じ
        fun agree(x: Block, y: Block): Boolean {
            val pitch = (x.cols[days + 1] - x.cols[1]).toFloat() / days
            fun wide(b: Block) = (b.cols[1] - b.cols[0]).toFloat() * days / (b.cols[days + 1] - b.cols[1])
            return listOf(1, days + 1).all { abs(x.cols[it] - y.cols[it]) < 0.4 * pitch } || abs(wide(x) - wide(y)) < 0.3 && abs(x.cols[1] - y.cols[1]) < 0.8 * pitch
        }
        val model = sure.filterNotNull().maxWithOrNull(compareBy({ m -> sure.count { it != null && agree(m, it) } }, { it.rows.size })) ?: return sure
        return blocks.indices.map { i -> sure[i]?.takeIf { agree(model, it) } ?: beside(blocks[i], model, days) ?: sure[i] }
    }
    /**
     * 表 [b] を、合った表 [f] の日の列に合わせる。表の間で少しずつずれてよい（ずれは日に比例）。半分以上の線が [SAME_COLUMN]×列の幅の中に来なければ null。
     * 日の列は同じ幅で続き、1 列ずれても重なるので、幅の違う左の列（氏名など）の線も合う並びを選ぶ（大きくずれた表では必ず要る）。
     */
    private fun beside(b: Block, f: Block, days: Int): Block? {
        val pitch = (f.cols[days + 1] - f.cols[1]).toFloat() / days
        fun nearest(x: Float) = b.cols.indices.minBy { abs(b.cols[it] - x) }
        val left = listOf(f.cols[0]) + f.labels.map { it.cols[0] }
        var best = emptyMap<Int, Int>(); var bestScore = 0
        for (p in 0..days) for (q in p + days / 3..days) for (i in b.cols.indices) for (j in i + 1 until b.cols.size) {
            val dp = b.cols[i] - f.cols[p + 1]; val dq = b.cols[j] - f.cols[q + 1]
            if (abs(dp) > 1.5f * pitch || abs(dq) > 1.5f * pitch) continue
            val slope = (dq - dp).toFloat() / (f.cols[q + 1] - f.cols[p + 1]); if (abs(slope) > 0.06f) continue
            fun at(x: Int) = x + dp + slope * (x - f.cols[p + 1])
            val fits = HashMap<Int, Int>()
            for (d in 0..days) { val x = at(f.cols[d + 1]); val c = nearest(x); if (abs(b.cols[c] - x) <= SAME_COLUMN * pitch) fits[d] = c }
            val names = left.count { l -> val x = at(l); abs(b.cols[nearest(x)] - x) <= 0.15f * pitch }
            if (names == 0 && max(abs(dp), abs(dq)) > 0.4f * pitch) continue
            val score = fits.size + 4 * names
            if (score > bestScore) { best = fits; bestScore = score }
        }
        if (best.size * 2 <= days) return null
        return align(b, IntArray(days + 1) { best[it] ?: -1 }, days, f)
    }

    /** 氏名を探す、余分に見る左の列の数。 */
    const val LABELS = 2

    /** 右回りに 90 度の [quarters] 倍だけ回した写真（横向き・逆さに写した表を起こす）。 */
    fun turn(p: Picture, quarters: Int): Picture = when (quarters) {
        0 -> p
        1 -> Picture(IntArray(p.px.size) { i -> val x = i % p.h; val y = i / p.h; p.px[(p.h - 1 - x) * p.w + y] }, p.h, p.w)
        2 -> Picture(IntArray(p.px.size) { p.px[p.px.size - 1 - it] }, p.w, p.h)
        else -> Picture(IntArray(p.px.size) { i -> val x = i % p.h; val y = i / p.h; p.px[x * p.w + p.w - 1 - y] }, p.h, p.w)
    }

    private const val SAME_COLUMN = 0.06f

    /**
     * 1 行の縦の線の場所 [x]（0＝氏名の列の左、1〜＝日の線）のうち、日の並び（なめらかに変わる幅＝2 次の曲線）から列の幅の [STRAY] 倍より外れた線を、並びの上へ戻す
     * （斜めの写真で途切れた線を、傾きだけで延ばして字に食い込んだもの）。外れた線が 1/4 を超えるなら、幅のそろわない行と見てそのまま。
     */
    private fun even(x: FloatArray): FloatArray {
        val n = x.size - 1; val pitch = (x[n] - x[1]) / (n - 1); val keep = (0 until n).toMutableList()
        fun t(d: Int) = d.toDouble() / n
        while (true) {
            // 最小二乗（正規方程式を消去で解く）
            val m = Array(3) { i -> DoubleArray(4) { j -> keep.sumOf { d -> t(d).pow(i) * if (j < 3) t(d).pow(j) else x[d + 1].toDouble() } } }
            for (i in 0 until 3) for (k in i + 1 until 3) { val f = m[k][i] / m[i][i]; for (j in i until 4) m[k][j] -= f * m[i][j] }
            val c = DoubleArray(3); for (i in 2 downTo 0) c[i] = (m[i][3] - (i + 1 until 3).sumOf { m[i][it] * c[it] }) / m[i][i]
            fun at(d: Int) = (c[0] + c[1] * t(d) + c[2] * t(d) * t(d)).toFloat()
            val worst = keep.maxBy { abs(x[it + 1] - at(it)) }
            if (abs(x[worst + 1] - at(worst)) <= STRAY * pitch) return FloatArray(x.size) { i -> if (i == 0 || i - 1 in keep) x[i] else at(i - 1) }
            keep -= worst
            if (keep.size * 4 < n * 3) return x
        }
    }

    private const val STRAY = 0.12f

    /** 氏名の列と、日の列の線 [pick]（線の番号、無い線は -1）だけの表にする。無い線は前後から補う（[like]＝列の幅の手本にする表、無ければ等しい幅）。 */
    private fun align(b: Block, pick: IntArray, days: Int, like: Block? = null): Block {
        val nr = b.rows.size
        fun model(d: Int) = like?.cols?.get(d + 1)?.toFloat() ?: d.toFloat()
        fun at(line: (Int) -> Float, d: Int, across: Boolean): Float {
            if (pick[d] >= 0) return line(pick[d])
            val l = (d - 1 downTo 0).firstOrNull { pick[it] >= 0 }; val r = (d + 1..days).firstOrNull { pick[it] >= 0 }
            if (l == null || r == null) { val e = l ?: r!!; return line(pick[e]) + if (across) model(d) - model(e) else 0f }
            return line(pick[l]) + (line(pick[r]) - line(pick[l])) * (model(d) - model(l)) / (model(r) - model(l))
        }
        // 氏名の列の左端: 日の列より広く空いた、いちばん近い線（無ければいちばん左）
        val first = at({ b.cols[it].toFloat() }, 0, true)
        val width = (at({ b.cols[it].toFloat() }, days, true) - first) / days
        val left = b.cols.indices.lastOrNull { first - b.cols[it] > 1.2 * width } ?: 0
        fun row(across: Boolean, line: (Int) -> Float) = FloatArray(days + 2) { c -> if (c == 0) line(left) else at(line, c - 1, across) }
        val xs = Array(nr) { r -> even(row(true) { c -> b.xs[r][c] }) }; val ys = Array(nr) { r -> row(false) { c -> b.ys[r][c] } }
        val labels = ArrayList<Block>(); var right = left
        while (labels.size < LABELS) {
            val l = (right - 1 downTo 0).firstOrNull { b.cols[right] - b.cols[it] > 1.2 * width } ?: break
            labels += Block(b.rows, intArrayOf(b.cols[l], b.cols[right]), Array(nr) { floatArrayOf(b.xs[it][l], b.xs[it][right]) }, Array(nr) { floatArrayOf(b.ys[it][l], b.ys[it][right]) })
            right = l
        }
        // 左に縦の線が無ければ、表の左端が写真の外にある（氏名の途中から写っている）と見て、写真の端までを氏名の列に足す
        if (labels.isEmpty() && left == 0 && b.cols[0] > 1.2 * width) labels += Block(b.rows, intArrayOf(0, b.cols[0]), Array(nr) { floatArrayOf(0f, b.xs[it][0]) }, Array(nr) { floatArrayOf(b.ys[it][0], b.ys[it][0]) })
        return Block(b.rows, IntArray(days + 2) { c -> xs[nr / 2][c].roundToInt() }, xs, ys, labels)
    }

    /**
     * かたまりの行ごと・日ごとの色（null＝紙の色）。セルの内側（端から 1/5 を除く）の明るい 6 割の画素の中央値を地の色とし、
     * 近くのセル（前後 3 行・3 列、見出しの 2 行を除く）のうち明るい半分の平均を紙の色として割る（写真の明るさ・影・色かぶりが場所で変わるため）。
     */
    internal fun hues(p: Picture, b: Block): List<List<Hue?>> {
        val nr = b.rows.size - 1; val nd = b.cols.size - 2
        val med = Array(nr) { r -> Array(nd) { d -> b.cell(r, d + 1).let { cellColour(p, it[0], it[1], it[2], it[3]) } } }
        return List(nr) { r ->
            List(nd) { d ->
                val near = ArrayList<DoubleArray>()
                val first = if (nr > 3) 2 else 0
                for (rr in max(first, r - 3)..min(nr - 1, max(first, r) + 3)) for (dd in max(0, d - 3)..min(nd - 1, d + 3)) near += med[rr][dd]
                val lum = near.map { it.sum() / 3 }.sorted()
                val mid = lum[lum.size / 2]
                val bright = near.filter { it.sum() / 3 >= mid }
                val paper = DoubleArray(3) { c -> bright.sumOf { it[c] } / bright.size }
                val (red, green, blue) = DoubleArray(3) { c -> med[r][d][c] / max(1.0, paper[c]) }.let { Triple(it[0], it[1], it[2]) }
                // 影で行ごと暗いだけのマスを灰色と見ない: 同じ行の前後 3 日のいちばん明るいマスとも比べる
                val beside = (max(0, d - 3)..min(nd - 1, d + 3)).maxOf { med[r][it].sum() }
                hue(red, green, blue)?.takeIf { it != Hue.GREY || med[r][d].sum() < GREY_BESIDE * beside }
            }
        }
    }

    /** 紙を 1 とした赤・緑・青の割合から色の仲間を決める。カメラでは色がずれるので、仲間は広くとり、濃さ（明るい緑と暗い緑）は分けない。 */
    internal fun hue(red: Double, green: Double, blue: Double): Hue? {
        val top = max(red, max(green, blue)); val low = min(red, min(green, blue)); val tint = (top - low) / top
        val angle = if (top == low) 0.0 else when (top) { red -> (green - blue) / (top - low); green -> 2 + (blue - red) / (top - low); else -> 4 + (red - green) / (top - low) }.let { (it * 60 + 360) % 360 }
        val yellow = angle >= 25 && angle < 75
        // 白い紙が青みがかって写ることが多いので、青は紙よりはっきり暗いものだけ。黄色は薄くても見分けやすい
        if (tint <= (if (yellow) PALE_TINT else TINT) || angle >= 175 && angle < 290 && red > DEEP) return if ((red + green + blue) / 3 < GREY) Hue.GREY else null
        // 暗い黄色は無い: 影に入った赤か緑
        return when { angle < 25 || angle >= 290 || yellow && top < DARK_YELLOW && angle < 50 -> Hue.RED; yellow && top >= DARK_YELLOW -> Hue.YELLOW; angle < 175 -> Hue.GREEN; else -> Hue.BLUE }
    }

    private fun cellColour(p: Picture, x0: Int, y0: Int, x1: Int, y1: Int): DoubleArray {
        val dx = (x1 - x0) / 5; val dy = (y1 - y0) / 5
        val list = ArrayList<Int>()
        // 端の行は、延ばした罫線が写真の外へ出ることがある
        for (y in max(0, y0 + dy) until min(p.h, y1 - dy)) for (x in max(0, x0 + dx) until min(p.w, x1 - dx)) list += p.px[y * p.w + x]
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
        // 画面を撮った写真の画素の縞は、線と直角の向きにも 3 画素ならして消す（紙の細い線は薄めない）
        val rough = (0 until h - 2 step 7).flatMap { y -> (1 until w - 2 step 7).map { x -> abs(lum(p.px[(y + 1) * w + x]) - mean(x, y + 1, 1, 1)) / mean(x, y + 1, 1, 1).coerceAtLeast(1.0) } }.sorted().let { it[it.size / 2] }
        val side = if (rough > STRIPES) 1 else 0
        val hi = BooleanArray(w * h); val vi = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val th = mean(x, y, 15, 15) * DARK
            hi[y * w + x] = mean(x, y, SMOOTH, side) < th
            vi[y * w + x] = mean(x, y, side, SMOOTH) < th
        }
        return hi to vi
    }

    /**
     * 罫線の画素 [lines] の四隅で台形を直す。四隅は x＋y と x−y のいちばん大きい・小さい画素。罫線が無い・囲む面積が写真の 15% に
     * 満たないときは null。もうまっすぐなとき（画面の写し）はそのまま（大きすぎれば [FLAT_MAX] へ縮めるだけ）。
     */
    private fun straighten(p: Picture, lines: BooleanArray): Pair<Picture, Picture?>? {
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
        if ((0 until 4).all { k -> hypot(q[k][0] - box[k][0], q[k][1] - box[k][1]) < 0.01 * max(x1 - x0, y1 - y0) }) return shrink(p) to null
        var w = max(hypot(q[1][0] - q[0][0], q[1][1] - q[0][1]), hypot(q[2][0] - q[3][0], q[2][1] - q[3][1]))
        var h = max(hypot(q[3][0] - q[0][0], q[3][1] - q[0][1]), hypot(q[2][0] - q[1][0], q[2][1] - q[1][1]))
        val s = min(1.0, FLAT_MAX / max(w, h)); w *= s; h *= s
        val W = w.roundToInt(); val H = h.roundToInt()
        val m = homography(listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(W.toDouble(), 0.0), doubleArrayOf(W.toDouble(), H.toDouble()), doubleArrayOf(0.0, H.toDouble())), q)
        // 端の罫線を画像の縁に置かないための余白と、題名のある上の帯
        val edge = max(W, H) / 100; val up = H / 8
        return warp(p, moved(m, edge, edge) ?: return null, W + 2 * edge, H + 2 * edge) to moved(m, 0, up)?.takeIf { up >= 24 }?.let { warp(p, it, W, up) }
    }

    /** 射影 [m] に (x − [dx], y − [dy]) を入れたもの。写せない向きまで延びるときは null。 */
    private fun moved(m: DoubleArray, dx: Int, dy: Int): DoubleArray? {
        val k = 1 - m[6] * dx - m[7] * dy
        if (k <= 0.1) return null
        return doubleArrayOf(m[0], m[1], m[2] - m[0] * dx - m[1] * dy, m[3], m[4], m[5] - m[3] * dx - m[4] * dy, m[6], m[7]).also { for (i in it.indices) it[i] /= k }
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
