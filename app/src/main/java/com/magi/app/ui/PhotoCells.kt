package com.magi.app.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 勤務表の写真のマスを 1 つずつ切り出す（[PhotoGrid] の升目）。Android に依存しない。 */
object PhotoCells {
    /** 切り出したマスの置き場所: [block]・[row]・[col]（0＝氏名、1〜＝日、負＝氏名の左の列 [PhotoGrid.Block.labels]）と、並べ直した画像の中の四角。 */
    class Spot(val block: Int, val row: Int, val col: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)
    class Sheet(val pic: PhotoGrid.Picture, val spots: List<Spot>)

    /** マスの中の字の濃さ（0＝地の色、1＝黒）。罫線を避けて端から [inset] 画素を除く。地の色で割るので、影と色つきのマスの違いは消える。 */
    class Ink(val v: FloatArray, val w: Int, val h: Int) {
        /** 画素の間は近くの 4 画素を混ぜる（[x]・[y] は中に収まっていること）。 */
        fun at(x: Float, y: Float): Float {
            val a = x.toInt(); val b = y.toInt(); val a1 = min(a + 1, w - 1); val b1 = min(b + 1, h - 1); val u = x - a; val t = y - b
            return (v[b * w + a] * (1 - u) + v[b * w + a1] * u) * (1 - t) + (v[b1 * w + a] * (1 - u) + v[b1 * w + a1] * u) * t
        }
    }

    fun ink(p: PhotoGrid.Picture, q: IntArray, inset: Int = 3): Ink {
        val x0 = max(0, q[0] + inset); val y0 = max(0, q[1] + inset); val x1 = min(p.w, q[2] - inset + 1); val y1 = min(p.h, q[3] - inset + 1)
        val w = max(1, x1 - x0); val h = max(1, y1 - y0)
        fun dark(tone: (Int) -> Float): FloatArray {
            val t = FloatArray(w * h) { i -> tone(p.px[min(p.h - 1, y0 + i / w) * p.w + min(p.w - 1, x0 + i % w)]) }
            val ground = t.sortedArray()[t.size * 7 / 10].coerceAtLeast(1f)
            return FloatArray(t.size) { (1f - t[it] / ground).coerceIn(0f, 1f) }
        }
        // 画素の縞を字の濃さと見ないように、縞のあるマスはならしてからくらべる
        fun top(v: FloatArray) = Ink(v, w, h).let { k -> smooth(k).takeIf { rough(k, it) >= ROUGH } ?: k }.v.sortedArray()[v.size * 97 / 100]
        val plain = dark { c -> (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3f }
        // 緑や赤のマスの赤い字は明るさが地と同じになる＝赤・緑・青のうち、はっきり濃く写る色で見る
        val best = if (top(plain) >= PALE) plain else intArrayOf(16, 8, 0).map { s -> dark { c -> ((c shr s) and 0xFF).toFloat() } }.maxBy { top(it) }.takeIf { top(it) > 1.5f * top(plain) } ?: plain
        return withoutRules(withoutTexture(withoutEdgeRules(Ink(best, w, h))))
    }

    /**
     * 画面を撮った写真の画素の縞や紙のざらつきを落とす: まわり 3×3 画素をならし、字でない所（薄い方から [GROUND] まで）の濃さの上限より下を 0 にする。
     * ならす前と後の差（細かいざらつき）が小さいマスはそのまま＝影や、となりの色がかかっただけのマスの薄い字を消さない。
     */
    private fun withoutTexture(k: Ink): Ink {
        val s = smooth(k)
        if (rough(k, s) < ROUGH) return k
        val floor = 1.2f * s.v.sortedArray()[(s.v.size * GROUND).toInt()]; val top = s.v.max()
        // ならすと字も薄くなるので、縞よりはっきり濃い字があるマスだけ元の濃さへ戻す
        val full = if (top > 3 * floor) k.v.max() else top
        return Ink(FloatArray(s.v.size) { ((s.v[it] - floor) / (top - floor).coerceAtLeast(0.05f) * full).coerceIn(0f, 1f) }, k.w, k.h)
    }

    private fun rough(k: Ink, smooth: Ink): Float = FloatArray(k.v.size) { abs(k.v[it] - smooth.v[it]) }.sortedArray()[k.v.size / 2]

    private fun smooth(k: Ink): Ink = Ink(FloatArray(k.v.size) { i ->
        val x = i % k.w; val y = i / k.w; var s = 0f; var n = 0f
        for (yy in max(0, y - 1)..min(k.h - 1, y + 1)) for (xx in max(0, x - 1)..min(k.w - 1, x + 1)) { val u = (if (xx == x) 2f else 1f) * if (yy == y) 2f else 1f; s += u * k.v[yy * k.w + xx]; n += u }
        s / n
    }, k.w, k.h)

    /** 端の近く（[NEAR_EDGE] まで）を端から端まで通る線（太い罫線、少しずれた罫線）と、その外側を消す。 */
    private fun withoutEdgeRules(k: Ink): Ink {
        val top = k.v.max(); if (top <= 0f) return k
        fun full(n: Int, at: (Int) -> Float) = (0 until n).count { at(it) > 0.35f * top } >= 0.8f * n
        val dx = (k.w * NEAR_EDGE).toInt(); val dy = (k.h * NEAR_EDGE).toInt()
        fun line(x: Int) = full(k.h) { k.v[it * k.w + x] }
        fun row(y: Int) = full(k.w) { k.v[y * k.w + it] }
        val l = (0..dx).lastOrNull { line(it) }?.plus(2) ?: 0; val r = (k.w - 1 - dx until k.w).firstOrNull { line(it) }?.minus(2) ?: (k.w - 1)
        val t = (0..dy).lastOrNull { row(it) }?.plus(2) ?: 0; val b = (k.h - 1 - dy until k.h).firstOrNull { row(it) }?.minus(2) ?: (k.h - 1)
        for (i in k.v.indices) if (i % k.w !in l..r || i / k.w !in t..b) k.v[i] = 0f
        return k
    }

    private const val GROUND = 0.7f
    /** 細かいざらつきの境: 紙の写真のマスは 0.007 以下、画面を撮った写真は 0.012 以上（実測）。 */
    private const val ROUGH = 0.011f
    private const val NEAR_EDGE = 0.2f

    /** 端からつながった濃い画素のうち、端から [RULE] 画素より内へ届かないもの（残った罫線）を消す。内へ届くもの（端に触れた字）は残す。 */
    private fun withoutRules(k: Ink): Ink {
        val seen = BooleanArray(k.v.size); val queue = IntArray(k.v.size)
        fun depth(i: Int) = min(min(i % k.w, k.w - 1 - i % k.w), min(i / k.w, k.h - 1 - i / k.w))
        for (i in k.v.indices) {
            if (seen[i] || depth(i) != 0 || k.v[i] < RULE_INK) continue
            var n = 0; var at = 0; var deep = 0
            queue[n++] = i; seen[i] = true
            while (at < n) {
                val c = queue[at++]; val x = c % k.w; val y = c / k.w
                deep = max(deep, depth(c))
                for ((nx, ny) in arrayOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) if (nx in 0 until k.w && ny in 0 until k.h) {
                    val o = ny * k.w + nx
                    if (!seen[o] && k.v[o] >= RULE_INK) { seen[o] = true; queue[n++] = o }
                }
            }
            if (deep <= RULE) for (q in 0 until n) k.v[queue[q]] = 0f
        }
        return k
    }

    private const val PALE = 0.25f
    private const val RULE = 4
    private const val RULE_INK = 0.08f

    /** 氏名の列（とその左の列）。大きさと間隔を変えて 2 枚（片方で読めない行を、もう片方で読めることが多い）。 */
    fun names(grid: PhotoGrid.Grid, blocks: List<PhotoGrid.Block?>): List<Sheet> =
        listOf(sheet(grid, blocks, -PhotoGrid.LABELS..0, 4, 10, sharpen = true), sheet(grid, blocks, -PhotoGrid.LABELS..0, 2, 40, sharpen = true))

    /** 見出し（日付と曜日）の行＝各表の上の [HEAD_ROWS] 行。大きさを変えて 2 枚。 */
    fun heads(grid: PhotoGrid.Grid, blocks: List<PhotoGrid.Block?>): List<Sheet> =
        listOf(sheet(grid, blocks, 1..31, 3, 8, HEAD_ROWS, sharpen = true), sheet(grid, blocks, 1..31, 2, 2, HEAD_ROWS))

    /** 題名のある所＝いちばん上の表（[blocks]、[PhotoRead.tables] で分けたあと）より上。無ければ null。 */
    fun title(grid: PhotoGrid.Grid, blocks: List<PhotoGrid.Block?>): PhotoGrid.Picture? {
        val h = blocks.filterNotNull().minOf { it.rows[0] }.coerceIn(0, grid.flat.h)
        return if (h < 24) grid.above else PhotoGrid.Picture(grid.flat.px.copyOf(grid.flat.w * h), grid.flat.w, h)
    }

    const val HEAD_ROWS = 3

    /** 紙のざらつき・罫線のにじみと見て消す薄さ。 */
    private const val HAZE = 0.15f

    /** 薄い字（ぼけた写真）を、いちばん濃い所が黒になるまで濃くする。 */
    private fun bold(k: Ink): Ink {
        val top = k.v.sortedArray()[k.v.size * 98 / 100].coerceIn(0.3f, 1f)
        return Ink(FloatArray(k.v.size) { ((k.v[it] / top - HAZE) / (1 - HAZE)).coerceIn(0f, 1f) }, k.w, k.h)
    }

    /** マスを罫線なしの白地に [scale] 倍で並べ直した画像（文字の読み取りの部品へ渡す）。[blocks] は [PhotoGrid.fit] のあとの表、[cols]＝入れる列、[rows]＝上から何行か、[sharpen]＝輪郭を立てる。 */
    private fun sheet(grid: PhotoGrid.Grid, blocks: List<PhotoGrid.Block?>, cols: IntRange, scale: Int, gap: Int, rows: Int = Int.MAX_VALUE, sharpen: Boolean = false): Sheet {
        val spots = ArrayList<Spot>(); val inks = ArrayList<Ink>()
        var y = gap; var width = 1
        for ((bi, b) in blocks.withIndex()) {
            b ?: continue
            for (r in 0 until min(rows, b.rows.size - 1)) {
                var x = gap; var high = 0
                for (c in cols) {
                    if (c >= b.cols.size - 1) break
                    val cell = if (c >= 0) b.cell(r, c) else (b.labels.getOrNull(-c - 1) ?: continue).cell(r, 0)
                    val k = bold(ink(grid.flat, cell)).let { if (sharpen) sharp(it, 2) else it }
                    spots += Spot(bi, r, c, x, y, x + k.w * scale, y + k.h * scale); inks += k
                    x += k.w * scale + gap; high = max(high, k.h * scale)
                }
                width = max(width, x); y += high + gap
            }
        }
        val px = IntArray(width * y) { -1 }
        for ((s, k) in spots.zip(inks)) paint(px, width, s, k, 1f / scale)
        return Sheet(PhotoGrid.Picture(px, width, y), spots)
    }

    /** [k] を [s] の四角へ白地に黒で描く（[step]＝画像の 1 画素ぶんの [k] の画素）。 */
    private fun paint(px: IntArray, width: Int, s: Spot, k: Ink, step: Float) {
        for (yy in s.top until s.bottom) for (xx in s.left until s.right) {
            val g = (255 * (1 - k.at(((xx - s.left + 0.5f) * step - 0.5f).coerceIn(0f, k.w - 1f), ((yy - s.top + 0.5f) * step - 0.5f).coerceIn(0f, k.h - 1f)))).toInt().coerceIn(0, 255)
            px[yy * width + xx] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
    }

    /** 形をくらべるための字の絵の一辺（px）。 */
    private const val SIDE = 24
    private const val EDGE = 2
    /** 同じ形と見る似かた。細かく分かれるぶんには困らない（同じ記号のまとまりがいくつあってもよい）。 */
    private const val SAME = 0.95f
    /** これより濃い画素の割合が小さいマスは空と見る。 */
    private const val BLANK = 0.012f

    /** 見本の一辺（マスの短い辺の何倍か。[SAMPLE_UP] 倍に引き伸ばした大きさ）と、重ねるマスの数。 */
    private const val SAMPLE_UP = 3f
    private const val SAMPLE = 3.3f
    private const val SAMPLE_CELLS = 40
    private const val FAINT = 0.25f

    /** 濃さの重心。空のマスは null。 */
    private fun centre(k: Ink): Pair<Float, Float>? {
        var s = 0f; var sx = 0f; var sy = 0f; var dark = 0
        for (i in k.v.indices) { val v = if (k.v[i] < 0.08f) 0f else k.v[i]; s += v; sx += v * (i % k.w); sy += v * (i / k.w); if (k.v[i] > 0.15f) dark++ }
        return if (dark < BLANK * k.v.size || dark < 6) null else sx / s to sy / s
    }

    /** 字の絵: 濃さの重心を真ん中に置き、[unit]（マスの短い辺）を基準に [SIDE]×[SIDE] へ縮めて、平均 0・長さ 1 にそろえたもの。空のマスは null。 */
    private fun shape(k: Ink, unit: Float): FloatArray? {
        val (cx, cy) = centre(k) ?: return null
        val step = unit / SIDE
        return unitOf(FloatArray(SIDE * SIDE) { i ->
            val fx = cx + (i % SIDE - (SIDE - 1) / 2f) * step; val fy = cy + (i / SIDE - (SIDE - 1) / 2f) * step
            if (fx < 0 || fy < 0 || fx > k.w - 1 || fy > k.h - 1) 0f else k.at(fx, fy)
        })
    }

    private fun unitOf(v: FloatArray): FloatArray {
        val mean = v.average().toFloat(); var n = 0f
        for (i in v.indices) { v[i] -= mean; n += v[i] * v[i] }
        val d = kotlin.math.sqrt(n).coerceAtLeast(1e-6f)
        for (i in v.indices) v[i] /= d
        return v
    }

    /** 2 つの字の絵の似かた（1＝同じ）。前後 [EDGE] 画素のずれは合わせてからくらべる。 */
    private fun alike(a: FloatArray, b: FloatArray): Float {
        var best = -1f
        for (dy in -EDGE..EDGE) for (dx in -EDGE..EDGE) best = max(best, overlap(a, b, dx, dy))
        return best
    }

    /** [b] を右へ dx・下へ dy 動かすと [a] にいちばん合うずれ。 */
    private fun shift(a: FloatArray, b: FloatArray): Pair<Int, Int> =
        (-EDGE..EDGE).flatMap { dy -> (-EDGE..EDGE).map { dx -> dx to dy } }.maxBy { (dx, dy) -> overlap(a, b, dx, dy) }

    private fun overlap(a: FloatArray, b: FloatArray, dx: Int, dy: Int): Float {
        var s = 0f
        for (y in max(0, dy) until min(SIDE, SIDE + dy)) for (x in max(0, dx) until min(SIDE, SIDE + dx)) s += a[y * SIDE + x] * b[(y - dy) * SIDE + x - dx]
        return s
    }

    /**
     * 線で消したマス（手で書き直した表）か: 字を横切る線＝字の幅の中央値 [glyph] の [STRUCK] 倍より長く続き、その上にも下にも字がある、傾き 0.3 までの線。
     * 横棒だけの記号（「－」）は線の上下に字が無いので当たらない。
     */
    internal fun struck(k: Ink, glyph: Float): Boolean {
        val th = max(0.12f, 0.35f * k.v.max()); val need = STRUCK * glyph
        fun dark(x: Int, y: Int) = (max(0, y - 1)..min(k.h - 1, y + 1)).any { k.v[it * k.w + x] > th }
        // 上か下の少し離れた所より濃い＝線。縦棒と交わる所と、影で広く暗い所は当たらない
        fun ridge(x: Int, y: Int) = (max(0, y - 1)..min(k.h - 1, y + 1)).any { k.v[it * k.w + x].let { v -> v > th && v - min(k.v[max(0, it - 4) * k.w + x], k.v[min(k.h - 1, it + 4) * k.w + x]) > 0.6f * th } }
        for (tilt in -3..3) for (y0 in k.h / 4..k.h * 3 / 4) {
            var from = 0; var end = -1; var miss = 0; var thin = 0; var best = 0; var bestFrom = 0
            for (x in 0 until k.w) {
                val y = y0 + (tilt * 0.1f * (x - k.w / 2)).toInt()
                if (y in 0 until k.h && dark(x, y)) {
                    if (end < 0) { from = x; thin = 0 }
                    end = x; miss = 0; if (ridge(x, y)) thin++
                    if (end - from + 1 > best && thin >= THIN * (end - from + 1)) { best = end - from + 1; bestFrom = from }
                } else if (end >= 0 && ++miss > 2) { end = -1; miss = 0 }
            }
            if (best < need) continue
            var up = 0; var down = 0
            for (x in bestFrom until bestFrom + best) { val y = y0 + (tilt * 0.1f * (x - k.w / 2)).toInt(); for (yy in 0 until k.h) if (k.v[yy * k.w + x] > th) { if (yy < y - 3) up++ else if (yy > y + 3) down++ } }
            if (min(up, down) >= 0.15f * glyph) return true
        }
        return false
    }

    /** 字の幅（濃い画素のある左右の端まで）。空のマスは null。 */
    internal fun wide(k: Ink): Int? {
        if (centre(k) == null) return null
        val th = max(0.12f, 0.35f * k.v.max()); val xs = (0 until k.w).filter { x -> (0 until k.h).count { k.v[it * k.w + x] > th } >= 2 }
        return if (xs.isEmpty()) null else xs.last() - xs.first() + 1
    }

    /**
     * マスの中のいちばん長いまっすぐな線（画素）: first＝横に近い線（±[FLAT_DEG] 度）、second＝斜めの線（それより急で [SLANT_DEG] 度まで）。
     * 線で消したマス（二重線・斜線）は、字の画より長い線を持つ。
     */
    fun lines(k: Ink): Pair<Float, Float> {
        var flat = 0f; var slant = 0f
        val reach = kotlin.math.hypot(k.w.toDouble(), k.h.toDouble()).toFloat()
        for (deg in -SLANT_DEG..SLANT_DEG step 5) {
            val a = Math.toRadians(deg.toDouble()); val dx = kotlin.math.cos(a).toFloat(); val dy = kotlin.math.sin(a).toFloat()
            var best = 0f
            var off = -reach / 2
            while (off <= reach / 2) {
                // 中心を通る向き (dx, dy) の線を、垂直に off だけずらしたもの
                val ox = k.w / 2f - dy * off; val oy = k.h / 2f + dx * off
                var run = 0; var gap = 0; var t = -reach / 2
                while (t <= reach / 2) {
                    val x = ox + dx * t; val y = oy + dy * t
                    if (x >= 0 && y >= 0 && x <= k.w - 1 && y <= k.h - 1 && k.at(x, y) > LINE_INK) { run += 1 + gap; gap = 0; best = max(best, run.toFloat()) }
                    else if (run > 0 && gap < 1) gap++ else { run = 0; gap = 0 }
                    t += 1f
                }
                off += 1f
            }
            if (kotlin.math.abs(deg) <= FLAT_DEG) flat = max(flat, best) else slant = max(slant, best)
        }
        return flat to slant
    }

    /**
     * [lines] で消し線と見る長さ（表の中の横の線の中央値の何倍か）。架空の写真 3 枚で、消していないマスは横 1.10 倍・斜め 1.35 倍まで、
     * 二重線は横 1.30 倍から、斜線は斜め 1.80 倍から。
     */
    private const val LONG_FLAT = 1.2f
    private const val COMMON = 0.05f
    private const val LONG_SLANT = 1.6f
    private const val LINE_INK = 0.35f
    private const val FLAT_DEG = 10
    private const val SLANT_DEG = 60
    private const val STRUCK = 1.15f
    private const val THIN = 0.7f

    /** 同じ形の字のまとまり。[of]＝マス（渡した順）ごとのまとまりの番号（空のマスは -1）、[sure]＝そのまとまりとの似かた。[struck]＝線で消したマスのまとまり（1 マスずつ）。 */
    class Groups(val of: IntArray, val sure: FloatArray, val count: Int, val struck: Set<Int> = emptySet())

    /** [groups] のうち、線で消してある（[struck]）マスを 1 マスずつのまとまりに分ける。よく出る記号で、同じ形の仲間の半分以上に同じ線があるなら、横棒の長い記号と見る。 */
    fun marked(p: PhotoGrid.Picture, cells: List<IntArray>, q: Groups): Groups {
        val inks = cells.indices.map { if (q.of[it] < 0) null else ink(p, cells[it]) }
        val glyph = inks.mapNotNull { k -> k?.let { wide(it) } }.sorted().let { it.getOrNull(it.size / 2) ?: return q }.toFloat()
        val n = q.of.toList().groupingBy { it }.eachCount()
        // 字の画より長いまっすぐな線（斜めも）。長さは、表の中の空でないマスの横の線の中央値とくらべる
        val long = inks.map { k -> k?.let { lines(it) } }
        val flat = long.mapNotNull { it?.first }.filter { it > 0f }.sorted().let { it.getOrNull(it.size / 2) ?: 0f }
        val crossed = BooleanArray(cells.size) { i -> inks[i]?.let { k -> struck(k, glyph) || long[i]!!.let { flat > 0f && (it.first >= LONG_FLAT * flat || it.second >= LONG_SLANT * flat) } } ?: false }
        val crossedIn = cells.indices.filter { crossed[it] }.groupingBy { q.of[it] }.eachCount()
        // 横棒の長い記号と見るのは、表のよく出る記号（字のあるマスの [COMMON] 以上）で、仲間の半分以上に同じ線があるときだけ。
        //   消し線のマスは、消していない同じ記号のまとまりにも、消し線のマスどうしの小さなまとまりにも入る
        val common = COMMON * inks.count { it != null }
        val hit = cells.indices.filter { i -> crossed[i] && (n.getValue(q.of[i]) < max(FEW.toFloat(), common) || 2 * crossedIn.getValue(q.of[i]) < n.getValue(q.of[i])) }
        val of = q.of.copyOf(); hit.forEachIndexed { k, i -> of[i] = q.count + k }
        return Groups(of, q.sure, q.count + hit.size, (q.count until q.count + hit.size).toSet())
    }

    fun groups(p: PhotoGrid.Picture, cells: List<IntArray>, same: Float = SAME): Groups {
        val unit = cells.map { min(it[2] - it[0], it[3] - it[1]).toFloat() }.sorted()[cells.size / 2]
        val shapes = cells.map { shape(ink(p, it), unit) }
        val means = ArrayList<FloatArray>()
        for (s in shapes) if (s != null && means.none { alike(it, s) >= same }) means += s.copyOf()
        val of = IntArray(cells.size) { -1 }; val sure = FloatArray(cells.size)
        var centres: List<FloatArray> = means
        repeat(4) { round ->
            for (i in shapes.indices) {
                val s = shapes[i] ?: continue
                var a = -1; var best = -1f
                for (c in centres.indices) { val q = alike(centres[c], s); if (q > best) { best = q; a = c } }
                of[i] = a; sure[i] = best
            }
            if (round == 3) return@repeat
            val sums = centres.map { FloatArray(SIDE * SIDE) }; val n = IntArray(centres.size)
            for (i in shapes.indices) { val s = shapes[i] ?: continue; val t = sums[of[i]]; for (k in s.indices) t[k] += s[k]; n[of[i]]++ }
            val merged = ArrayList<FloatArray>()
            for (c in centres.indices.sortedByDescending { n[it] }) if (n[c] > 0) { val m = unitOf(sums[c]); if (merged.none { alike(it, m) >= same + (1 - same) / 2 }) merged += m }
            centres = merged
        }
        var count = centres.size; var c = 0
        while (c < count) {
            val half = halves(shapes, of.indices.filter { of[it] == c })
            if (half == null) c++ else { for (i in half) of[i] = count; count++ }
        }
        return Groups(of, sure, count)
    }

    /**
     * まとまり [members] に 2 つの字が混ざっていれば、その片方（ぼけた「夜」と「有」は 1 マスずつでは [SAME] を超えるほど似る）。
     * いちばん離れた 2 つを種に二分し、それぞれを平均してざらつきを消した絵が [HALVES] より似ていなければ、別の字と見る。
     */
    private fun halves(shapes: List<FloatArray?>, members: List<Int>): List<Int>? {
        if (members.size < 2 * FEW) return null
        fun mean(l: List<Int>): FloatArray { val s = FloatArray(SIDE * SIDE); for (i in l) for (k in s.indices) s[k] += shapes[i]!![k]; return unitOf(s) }
        val all = mean(members); val far = members.minBy { alike(all, shapes[it]!!) }
        var a = shapes[far]!!; var b = shapes[members.minBy { alike(a, shapes[it]!!) }]!!; var part = emptyList<Int>(); var rest = members
        repeat(5) {
            val (x, y) = members.partition { alike(a, shapes[it]!!) > alike(b, shapes[it]!!) }
            part = x; rest = y
            if (part.size < FEW || rest.size < FEW) return null
            a = mean(part); b = mean(rest)
        }
        return part.takeIf { alike(a, b) < HALVES }
    }

    private const val HALVES = 0.98f
    private const val FEW = 3

    /**
     * まとまりごとの見本: まとまりのマスを重ねて平均した字の絵（1 マスでは紙のざらつきやぼけで読めない字も、重ねると読める）。
     * 一辺は [SAMPLE]×マスの短い辺、いちばん濃い所を 1 にそろえる。
     */
    fun samples(p: PhotoGrid.Picture, cells: List<IntArray>, groups: Groups): List<Ink> {
        val unit = cells.map { min(it[2] - it[0], it[3] - it[1]).toFloat() }.sorted()[cells.size / 2]
        val side = (unit * SAMPLE).toInt()
        return (0 until groups.count).map { g ->
            val sum = FloatArray(side * side); var first: FloatArray? = null
            for (i in cells.indices.filter { groups.of[it] == g }.sortedByDescending { groups.sure[it] }.take(SAMPLE_CELLS)) {
                val k = ink(p, cells[i]); val s = shape(k, unit) ?: continue
                val (cx, cy) = centre(k) ?: continue
                val f = first ?: s.also { first = it }
                val (dx, dy) = shift(f, s)
                val at = unit / SIDE
                for (y in 0 until side) for (x in 0 until side) {
                    val fx = cx + x / SAMPLE_UP - side / (2 * SAMPLE_UP) - dx * at; val fy = cy + y / SAMPLE_UP - side / (2 * SAMPLE_UP) - dy * at
                    if (fx >= 0 && fy >= 0 && fx <= k.w - 1 && fy <= k.h - 1) sum[y * side + x] += k.at(fx, fy)
                }
            }
            // 薄いにじみと、端に残った罫線の影を落とす
            val top = sum.sortedArray()[sum.size * 99 / 100]; val edge = side / 20
            Ink(FloatArray(sum.size) {
                val x = it % side; val y = it / side
                if (min(min(x, y), side - 1 - max(x, y)) < edge) 0f else ((sum[it] / max(1e-6f, top) - FAINT) / (1 - FAINT)).coerceIn(0f, 1f)
            }, side, side)
        }
    }

    /** ぼけた字の輪郭を立てる（まわり [r] 画素の平均との差を強める）。 */
    private fun sharp(k: Ink, r: Int, much: Float = 1.6f): Ink {
        val sum = FloatArray((k.w + 1) * (k.h + 1)); val w1 = k.w + 1
        for (y in 0 until k.h) { var row = 0f; for (x in 0 until k.w) { row += k.v[y * k.w + x]; sum[(y + 1) * w1 + x + 1] = sum[y * w1 + x + 1] + row } }
        return Ink(FloatArray(k.v.size) { i ->
            val x = i % k.w; val y = i / k.w
            val x0 = max(0, x - r); val y0 = max(0, y - r); val x1 = min(k.w, x + r + 1); val y1 = min(k.h, y + r + 1)
            val mean = (sum[y1 * w1 + x1] - sum[y0 * w1 + x1] - sum[y1 * w1 + x0] + sum[y0 * w1 + x0]) / ((x1 - x0) * (y1 - y0))
            (k.v[i] + much * (k.v[i] - mean)).coerceIn(0f, 1f)
        }, k.w, k.h)
    }

    /** 見本を並べる画像: そのままと、輪郭を立てたもの（見本が多ければ、それぞれ何枚かに分ける）。 */
    fun sampleSheets(samples: List<Ink>): List<Sheet> = trim(samples).let { k -> sampleSheet(k) + sampleSheet(k.map { sharp(it, 5) }) }

    /** 確認の画面に出す字の絵（白地に黒）。 */
    fun picture(k: Ink): PhotoGrid.Picture = PhotoGrid.Picture(IntArray(k.v.size) { val g = (255 * (1 - k.v[it])).toInt().coerceIn(0, 255); (0xFF shl 24) or (g shl 16) or (g shl 8) or g }, k.w, k.h)

    /** 写真のマス [q] を、そのままの色で切り出したもの。 */
    fun crop(p: PhotoGrid.Picture, q: IntArray): PhotoGrid.Picture {
        val x0 = q[0].coerceIn(0, p.w - 1); val y0 = q[1].coerceIn(0, p.h - 1); val w = (q[2] - x0).coerceIn(1, p.w - x0); val h = (q[3] - y0).coerceIn(1, p.h - y0)
        return PhotoGrid.Picture(IntArray(w * h) { p.px[(y0 + it / w) * p.w + x0 + it % w] or (0xFF shl 24) }, w, h)
    }

    /** 見本の余白を、いちばん大きい字に合わせて同じだけ落とす（字の間が空きすぎると、文字の読み取りの部品が文字の行と見ない）。端まで届くもの（残った罫線）は大きさに数えない。 */
    private fun trim(samples: List<Ink>): List<Ink> {
        val side = samples.firstOrNull()?.w ?: return samples
        val reach = samples.map { k -> k.v.indices.filter { k.v[it] > FAINT }.maxOfOrNull { max(abs(it % side - side / 2), abs(it / side - side / 2)) } ?: 0 }
        val half = min(side / 2, (reach.filter { it < side * 2 / 5 }.maxOrNull() ?: (side / 2)) + side / 10)
        val from = side / 2 - half; val w = 2 * half
        return samples.map { k -> Ink(FloatArray(w * w) { k.v[(from + it / w) * side + from + it % w] }, w, w) }
    }

    /**
     * 見本を [MIXED] 個ずつの行に、並ぶ相手を変えて [MIXED_TIMES] 回ずつ、2 つの大きさで並べた画像。置き場所の表＝見本の番号。
     * 同じ字だけを並べた行は、文字の読み取りの部品が文字の行と見ないことが多い（実測）。
     */
    private fun sampleSheet(samples: List<Ink>): List<Sheet> {
        val pages = ArrayList<Sheet>(); var spots = ArrayList<Spot>(); var y = 40; var width = 1; val n = samples.size
        fun page() {
            val px = IntArray(width * y) { -1 }
            for (s in spots) { val k = samples[s.block]; paint(px, width, s, k, k.w.toFloat() / (s.right - s.left)) }
            pages += Sheet(PhotoGrid.Picture(px, width, y), spots)
            spots = ArrayList(); y = 40; width = 1
        }
        // どの見本も同じ回数だけ並ぶ歩幅
        val steps = (1..max(1, n)).filter { gcd(it, n) == 1 }
        for ((hi, h) in MIXED_HEIGHTS.withIndex()) for (r in 0 until MIXED_TIMES) for (from in 0 until n step MIXED) {
            for (k in 0 until MIXED) {
                val g = ((from + k) * steps[r % steps.size] + r) % n
                spots += Spot(g, hi * MIXED_TIMES + r, from + k, 40 + k * h, y, 40 + k * h + h, y + h)
            }
            width = max(width, 80 + MIXED * h); y += h + h / 2
            if (y > PAGE) page()
        }
        if (spots.isNotEmpty()) page()
        return pages
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** 見本の画像 1 枚の高さの目安（px）。 */
    private const val PAGE = 2400
    private const val MIXED = 10
    private const val MIXED_TIMES = 4
    private val MIXED_HEIGHTS = listOf(64, 40)
}
