package com.magi.app.ui

import java.text.Normalizer
import java.time.YearMonth
import kotlin.math.max
import kotlin.math.min

/**
 * 勤務表の写真のマスの字を、今のデータのシフト記号に決める。文字の読み取りの部品は小さな記号をよく読み違えるので、1 マスずつは信じず、
 * 同じ形の字のまとまり（[PhotoCells.groups]）ごとに読めた字を数え、いちばん多い記号をまとまり全部の記号にする。
 * 決められないまとまりは決めない（呼び出し側が AI の答えか「読めない」にする）。Android に依存しない。
 */
object PhotoRead {
    /** 写真で見つけた職員の行: [shifts]＝日ごとのシフトの番号（空のマスは [EMPTY]、決められないマスは [UNKNOWN]）、[colours]＝色つき（希望）。 */
    class Row(val shifts: IntArray, val colours: BooleanArray)
    const val EMPTY = -1
    const val UNKNOWN = -2

    /** 見た目がほとんど同じ字を 1 つにそろえる（どちらの向きの読み違いも同じ字になる）。 */
    private val twins = mapOf('才' to 'オ', 'ォ' to 'オ', 'ァ' to 'ア', 'ョ' to 'ヨ', 'ッ' to 'ツ', 'ャ' to 'ヤ', 'ュ' to 'ユ', '丿' to '/', 'ノ' to '/', '曰' to '日', '○' to 'o', '〇' to 'o', '0' to 'o', '1' to 'l', 'i' to 'l', '|' to 'l',
        '髙' to '高', '﨑' to '崎', '齋' to '斎', '齊' to '斎', '斉' to '斎', '邊' to '辺', '邉' to '辺')

    internal fun key(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().filterNot { it.isWhitespace() }.map { twins[it] ?: it }.joinToString("")

    /** 読めた字（[PhotoGrid.Text]、[PhotoCells.Sheet] の座標の中心）を、入っているマスごとに左からつないだ語。 */
    fun words(sheet: PhotoCells.Sheet, chars: List<PhotoGrid.Text>): Map<Triple<Int, Int, Int>, String> {
        val rows = sheet.spots.groupBy { it.top }.toSortedMap()
        val got = HashMap<PhotoCells.Spot, ArrayList<PhotoGrid.Text>>()
        for (c in chars) {
            val row = rows.values.lastOrNull { it[0].top <= c.y } ?: continue
            row.firstOrNull { c.x >= it.left && c.x < it.right && c.y < it.bottom }?.let { got.getOrPut(it) { ArrayList() } += c }
        }
        return got.entries.associate { (s, v) -> Triple(s.block, s.row, s.col) to v.sortedBy { it.x }.joinToString("") { it.text } }
    }

    /**
     * 読む順の途中: 職員の行（[staff]＝職員 → 表と行）、そのマス（職員 × 日）、同じ形の字のまとまりと見本。
     * [sheets] を文字の読み取りの部品へ渡し、読めた語（[words]）を [rows] へ渡す。
     */
    class Plan internal constructor(private val grid: PhotoGrid.Grid, private val blocks: List<PhotoGrid.Block?>, private val days: Int, val staff: Map<Int, Pair<Int, Int>>) {
        private val order = staff.keys.sorted()
        private val cells = order.flatMap { i -> val (b, r) = staff.getValue(i); (1..days).map { blocks[b]!!.cell(r, it) } }
        internal val groups = PhotoCells.groups(grid.flat, cells)

        fun sheets(): List<PhotoCells.Sheet> = PhotoCells.sampleSheets(PhotoCells.samples(grid.flat, cells, groups))

        fun rows(sampleWords: List<Map<Triple<Int, Int, Int>, String>>, symbols: List<String>): Map<Int, Row> {
            val read = sampleWords.flatMap { it.entries }.groupBy({ it.key.first }, { it.value })
            val symbolOf = symbolsOf(List(groups.count) { read[it].orEmpty() }, symbols)
            val colours = blocks.map { b -> b?.let { PhotoGrid.colours(grid.flat, it) } }
            return order.withIndex().associate { (n, i) ->
                val (b, r) = staff.getValue(i)
                i to Row(IntArray(days) { d -> groups.of[n * days + d].let { if (it < 0) EMPTY else symbolOf[it] } }, colours[b]!![r].copyOf(days))
            }
        }
    }

    /**
     * 氏名の列で読めた語 [nameWords] から職員の行を決める。[blocks]＝[PhotoGrid.fit] のあとの表。職員が 1 人も見つからなければ null。
     * 見出しの日付（[headWords]）が列の位置と合わない表は使わない（日がずれたまま取り込まない）。
     */
    fun plan(
        grid: PhotoGrid.Grid, blocks: List<PhotoGrid.Block?>, days: Int, names: List<String>, skip: Set<Int>,
        nameWords: List<Map<Triple<Int, Int, Int>, String>>, headWords: List<Map<Triple<Int, Int, Int>, String>>,
    ): Plan? {
        val places = blocks.withIndex().filter { (bi, b) -> b != null && datesFit(b, bi, days, headWords) }.flatMap { (bi, b) -> (0 until b!!.rows.size - 1).map { bi to it } }
        val found = rowsOf(places.map { (b, r) -> nameWords.mapNotNull { it[Triple(b, r, 0)] } }, names, skip)
        return if (found.isEmpty()) null else Plan(grid, blocks, days, found.mapValues { places[it.value] })
    }

    private val written = Regex("(20\\d{2})\\s*[年/.-]\\s*(\\d{1,2})(?:\\s*月)?")
    private const val WEEKDAYS = "月火水木金土日"

    /** 写真に書かれた年月。題名などの行 [lines] の「2026年12月」が 1 通りだけで、見出しの曜日（4 つ以上）と 1 日の曜日が合うときだけ。 */
    fun month(blocks: List<PhotoGrid.Block?>, days: Int, lines: List<String>, words: List<Map<Triple<Int, Int, Int>, String>>): YearMonth? {
        val m = lines.flatMap { l -> written.findAll(Normalizer.normalize(l, Normalizer.Form.NFKC)).toList() }
            .mapNotNull { r -> r.groupValues[2].toInt().takeIf { it in 1..12 }?.let { YearMonth.of(r.groupValues[1].toInt(), it) } }.distinct().singleOrNull() ?: return null
        val first = HashMap<Int, Int>()
        for ((bi, b) in blocks.withIndex()) if (b != null) for (r in 0 until min(PhotoCells.HEAD_ROWS, b.rows.size - 1)) for (c in 1..days) for (read in words) {
            val w = WEEKDAYS.indexOf(read[Triple(bi, r, c)]?.trim()?.singleOrNull() ?: continue)
            if (w >= 0) first.merge(Math.floorMod(w - (c - 1), 7), 1, Int::plus)
        }
        val best = first.maxByOrNull { it.value } ?: return null
        return m.takeIf { m.lengthOfMonth() >= days && best.value >= 4 && best.value * 2 > first.values.sum() && best.key == m.atDay(1).dayOfWeek.value - 1 }
    }

    /** 見出し（上の 3 行まで）で読めた日付が列の位置と合うか（ずれの大きさごとに数えて、ずれ 0 がいちばん多い）。日付が 5 つ読めなければ確かめようがないので合うと見る。 */
    internal fun datesFit(b: PhotoGrid.Block, bi: Int, days: Int, words: List<Map<Triple<Int, Int, Int>, String>>): Boolean {
        for (r in 0 until min(PhotoCells.HEAD_ROWS, b.rows.size - 1)) {
            val seen = (1..days).flatMap { c -> words.mapNotNull { it[Triple(bi, r, c)] }.map { c to it } }.mapNotNull { (c, w) -> Normalizer.normalize(w, Normalizer.Form.NFKC).trim().toIntOrNull()?.takeIf { it in 1..31 }?.let { it - c } }
            if (seen.size >= 5) return seen.groupingBy { it }.eachCount().let { n -> (n[0] ?: 0) > (n.filterKeys { it != 0 }.values.maxOrNull() ?: 0) }
        }
        return true
    }

    /**
     * まとまりごとの記号（[symbols] の番号、決められなければ [UNKNOWN]）。[read]＝まとまりごとに、見本から読めた語（並べた数だけある）。
     * ①読めた語が記号と同じものを数え、いちばん多い記号に決める（[LEAST] 以上、2 番目の 2 倍以上）。
     * ②残ったまとまりは、半角カナを読み違えた語（「A7」＝Aｱ）を、[loose] で同じになる記号が 1 つだけのときに数える（読めた語の [ROUGH] 以上）。
     * ③それでも残れば、頭の字が同じで、まだどのまとまりにも決まっていない記号がちょうど 1 つなら、それに決める（「Cｵ」を「Ct」と読むなど。同じく [ROUGH] 以上）。
     */
    internal fun symbolsOf(read: List<List<String>>, symbols: List<String>): IntArray {
        val keys = symbols.map { key(it) }
        val rough = keys.map { loose(it) }
        val words = read.map { w -> w.map { key(it) }.filter { it.isNotEmpty() } }
        val out = IntArray(read.size) { UNKNOWN }
        /** [share]＝読めた語のうち、その記号と読めた割合の下限。 */
        fun pass(share: Double, hit: (String) -> Int?) {
            val now = out.copyOf()
            for (c in out.indices) if (out[c] == UNKNOWN) {
                val v = words[c].mapNotNull(hit).groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
                val best = v.firstOrNull() ?: continue
                if (best.value >= LEAST && best.value >= share * words[c].size && (v.size == 1 || best.value >= 2 * v[1].value)) now[c] = best.key
            }
            now.copyInto(out)
        }
        fun one(list: List<String>, w: String) = list.indices.filter { list[it] == w && w.isNotEmpty() }.singleOrNull()
        // となりの字や罫線の影を縦棒と読んで付けた語は、縦棒を外して見る
        fun bare(w: String) = if (w.length > 1) w.trim('l') else w
        pass(0.0) { w -> one(keys, w) ?: one(keys, bare(w)) }
        pass(ROUGH) { w -> one(rough, loose(w)) ?: one(rough, loose(bare(w))) }
        val rest = keys.indices.filter { k -> keys[k].length > 1 && out.none { it == k } }
        pass(ROUGH) { w -> rest.filter { keys[it][0] == w[0] }.singleOrNull() }
        return out
    }

    /** 見本から読めた語のうち、同じ記号と読めた数の下限。 */
    private const val LEAST = 3
    private const val ROUGH = 0.6

    /** 半角カナの代わりに読みやすい字をカナへそろえる（2 字目から）。 */
    private val kana = mapOf('7' to 'ア', 'フ' to 'ア', 'マ' to 'ア', 'ヤ' to 'ア', 'デ' to 'テ', 'チ' to 'テ', 'f' to 'テ', '于' to 'テ', '干' to 'テ', 'け' to 'ナ', 'ツ' to 'シ', 'ジ' to 'シ', '9' to 'シ', '十' to 'ナ', '+' to 'ナ', 'メ' to 'ナ')

    private fun loose(k: String): String = if (k.length <= 1) (if (k == "体") "休" else k) else k.take(1) + k.drop(1).map { kana[it] ?: it }.joinToString("")

    /** 氏名の列で読めた語 [read]（行ごとに、読んだ回数ぶん）と職員 [names] の対応（職員 → 行）。同じ名前が先、残りは互いにいちばん近く、2 番目とはっきり差のある組だけ。 */
    internal fun rowsOf(read: List<List<String>>, names: List<String>, skip: Set<Int>): Map<Int, Int> {
        val r = read.map { w -> w.map { key(it) }.filter { it.isNotEmpty() } }; val n = names.map { key(it) }
        val out = HashMap<Int, Int>()
        for (i in n.indices) if (i !in skip) r.indices.filter { n[i].isNotEmpty() && n[i] in r[it] }.singleOrNull()?.let { out[i] = it }
        val used = out.values.toSet()
        val rows = r.indices.filter { it !in used && r[it].isNotEmpty() }
        val people = n.indices.filter { it !in out && it !in skip && n[it].isNotEmpty() }
        fun like(i: Int, row: Int) = r[row].maxOf { 1.0 - distance(n[i], it).toDouble() / max(n[i].length, it.length) }
        for (i in people) {
            val row = rows.maxByOrNull { like(i, it) } ?: continue
            val s = like(i, row)
            if (s < NAME_LIKE) continue
            val rivalRow = rows.filter { it != row }.maxOfOrNull { like(i, it) } ?: 0.0
            // 決まった職員・同じ名前の職員も比べる＝よく似た名前の別の人の行を取らない
            val rival = n.indices.filter { it != i }.maxOfOrNull { like(it, row) } ?: 0.0
            if (s - rivalRow >= NAME_GAP && s - rival >= NAME_GAP) out[i] = row
        }
        return out
    }

    private const val NAME_LIKE = 0.5
    private const val NAME_GAP = 0.2

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = min(min(cur[j - 1], prev[j]) + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
