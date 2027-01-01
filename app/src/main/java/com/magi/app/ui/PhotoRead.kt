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
    const val UNKNOWN = -2

    /** 写真の 1 行: [block]＝表の番号、[name]＝読めた氏名、[staff]＝当てた職員（-1＝決められない）、[exact]＝氏名がデータと同じ（false＝似ているので推定）、[picture]＝氏名のマス。 */
    class Line(val block: Int, val name: String, val staff: Int, val exact: Boolean, val picture: PhotoGrid.Picture)

    /**
     * 同じと見た記号: [shift]＝シフトの番号（決められなければ -1）、[sure]＝読めた字がそのまま記号と同じ（false＝推定）、[word]＝読めた字（読めなければ空）、
     * [picture]＝字の絵、[cells]＝マスの数、[struck]＝線で消したマス（人が決める）。
     */
    class Mark(val shift: Int, val sure: Boolean, val word: String, val picture: PhotoGrid.Picture, val cells: Int, val struck: Boolean = false)

    /** 写真から読めたもの: [marks] の番号を行 × 日に並べたもの [cells]（-1＝空のマス）と、地の色 [hues]、表ごとの名前 [units]（読めなければ空）、[dated]＝日付の見出しで列の位置を確かめられた。 */
    class Photo(val lines: List<Line>, val marks: List<Mark>, val cells: List<IntArray>, val hues: List<List<PhotoGrid.Hue?>>, val units: Map<Int, String>, val days: Int, val dated: Boolean)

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
     * 読む順の途中: 職員の行と、そのマス（行 × 日）、同じ形の字のまとまりと見本。
     * [sheets] を文字の読み取りの部品へ渡し、読めた語（[words]）を [read] へ渡す。
     */
    class Plan internal constructor(private val grid: PhotoGrid.Grid, private val blocks: List<PhotoGrid.Block?>, private val days: Int, private val lines: List<Pair<Line, Int>>, private val units: Map<Int, String>, private val dated: Boolean) {
        private val cells = lines.flatMap { (l, r) -> (1..days).map { blocks[l.block]!!.cell(r, it) } }
        internal val groups = PhotoCells.marked(grid.flat, cells, PhotoCells.groups(grid.flat, cells))
        private val samples = PhotoCells.samples(grid.flat, cells, groups)

        fun sheets(): List<PhotoCells.Sheet> = PhotoCells.sampleSheets(samples)

        fun read(sampleWords: List<Map<Triple<Int, Int, Int>, String>>, symbols: List<String>): Photo {
            val seen = sampleWords.flatMap { it.entries }.groupBy({ it.key.first }, { it.value })
            // 線で消したマスは、下の記号が読めても使わない
            val read = List(groups.count) { if (it in groups.struck) emptyList() else seen[it].orEmpty() }
            val (shift, sure) = decide(read, symbols)
            // 職員に当たらなかった行のうち、登録した記号が少ない行（集計などの行）は職員の行と見ない
            val kept = lines.indices.filter { n ->
                val on = (0 until days).map { groups.of[n * days + it] }.filter { it >= 0 }
                lines[n].first.staff >= 0 || on.size >= LEAST && on.count { shift[it] >= 0 } >= ROW_KNOWN * on.size
            }
            val used = kept.flatMap { n -> (0 until days).map { groups.of[n * days + it] } }.filter { it >= 0 }.groupingBy { it }.eachCount()
            val word = read.map { clearWord(it) }
            // 決まった記号は記号ごと、推定と未登録は読めた字ごとに 1 つにする。字が読めないまとまりは分けたまま
            val same = used.keys.sortedByDescending { used[it] }.groupBy { c -> if (shift[c] >= 0 && sure[c]) "s${shift[c]}" else if (word[c].isNotEmpty()) "w${shift[c]},${key(word[c])}" else "c$c" }.values.toList()
            val marks = same.map { g -> val c = g[0]; Mark(max(shift[c], -1), sure[c], word[c], PhotoCells.picture(samples[c]), g.sumOf { used.getValue(it) }, c in groups.struck) }
            val markOf = HashMap<Int, Int>(); same.forEachIndexed { m, g -> g.forEach { markOf[it] = m } }
            val hues = blocks.map { b -> b?.let { PhotoGrid.hues(grid.flat, it) } }
            return Photo(kept.map { lines[it].first }, marks, kept.map { n -> IntArray(days) { d -> groups.of[n * days + d].let { if (it < 0) -1 else markOf.getValue(it) } } },
                kept.map { n -> hues[lines[n].first.block]!![lines[n].second].take(days) }, units, days, dated)
        }
    }

    /** 見本から読めた語のうち、はっきり多いもの（半分以上）。無ければ空。 */
    private fun clearWord(read: List<String>): String {
        val v = read.map { it.trim() }.filter { key(it).isNotEmpty() }
        val best = v.groupBy { key(it) }.values.maxByOrNull { it.size } ?: return ""
        return if (best.size >= LEAST && best.size * 2 >= v.size) best.groupingBy { it }.eachCount().maxBy { it.value }.key.let { Normalizer.normalize(it, Normalizer.Form.NFKC) } else ""
    }
    private const val ROW_KNOWN = 0.3

    /**
     * 線がつながって 1 つに見えた表（[blocks]、表計算の画面では表の間や題名の行にも線がある）を、氏名の列で読めた語 [nameWords] の「氏名」の行ごとに分ける。
     * 見出しは「氏名」のひとつ上の行（日付）から。いちばん上の見出しより上の行（題名など）は外す。2 つ目の答え＝分けた表に合わせた [nameWords]。
     */
    fun tables(blocks: List<PhotoGrid.Block?>, nameWords: List<Map<Triple<Int, Int, Int>, String>>): Pair<List<PhotoGrid.Block?>, List<Map<Triple<Int, Int, Int>, String>>> {
        val out = ArrayList<PhotoGrid.Block?>(); val from = ArrayList<Pair<Int, Int>>()
        for ((bi, b) in blocks.withIndex()) {
            val n = (b?.rows?.size ?: 1) - 1
            val heads = (0 until n).filter { r -> nameWords.any { w -> (-PhotoGrid.LABELS..0).any { key(w[Triple(bi, r, it)].orEmpty()) in NAME_HEADS } } }.map { max(0, it - 1) }
                .fold(emptyList<Int>()) { a, r -> if (a.isNotEmpty() && r - a.last() < PhotoCells.HEAD_ROWS) a else a + r }
            if (b == null || heads.isEmpty()) { out += b; from += bi to 0 } else for ((k, r) in heads.withIndex()) { out += b.part(r until (heads.getOrNull(k + 1) ?: n)); from += bi to r }
        }
        return out to nameWords.map { w -> from.flatMapIndexed { i, (bi, r) -> val n = (out[i]?.rows?.size ?: 1) - 1; w.entries.filter { it.key.first == bi && it.key.second - r in 0 until n }.map { Triple(i, it.key.second - r, it.key.third) to it.value } }.toMap() }
    }

    private val NAME_HEADS = setOf("氏名", "名前", "職員名", "職員")

    /**
     * 氏名の列で読めた語 [nameWords] から職員の行を決める。[blocks]＝[PhotoGrid.fit] のあとの表。職員が 1 人も見つからなければ null。
     * 見出しの日付（[headWords]）が列の位置と合わない表は使わない（日がずれたまま取り込まない）。職員に当たらなかった行も、氏名が読めれば残す
     * （職員のいる表と、日付の見出しが読めた表だけ＝集計の表は見ない）。
     */
    fun plan(
        grid: PhotoGrid.Grid, blocks: List<PhotoGrid.Block?>, days: Int, names: List<String>, skip: Set<Int>,
        nameWords: List<Map<Triple<Int, Int, Int>, String>>, headWords: List<Map<Triple<Int, Int, Int>, String>>,
    ): Plan? {
        val dated = blocks.mapIndexed { bi, b -> b?.let { datesSeen(it, bi, days, headWords) } }
        fun nameAt(b: Int, r: Int) = nameWords.flatMap { w -> (-PhotoGrid.LABELS..0).mapNotNull { w[Triple(b, r, it)] } }
        // 横の罫線が途切れて何人かが 1 行になった、背の高い行は読まない
        fun tall(b: PhotoGrid.Block, r: Int): Boolean { val h = (1 until b.rows.size).map { b.rows[it] - b.rows[it - 1] }; return h[r] > 1.6 * h.sorted()[h.size / 2] }
        val places = blocks.withIndex().filter { (bi, b) -> b != null && dated[bi] != false }.flatMap { (bi, b) -> (0 until b!!.rows.size - 1).filter { !tall(b, it) }.map { bi to it } }
        val found = rowsOf(places.map { (b, r) -> nameAt(b, r) }, names, skip)
        if (found.isEmpty()) return null
        val staffAt = found.entries.associate { (i, p) -> places[p] to i }
        val live = staffAt.keys.map { it.first }.toSet()
        fun head(b: Int, r: Int) = r < PhotoCells.HEAD_ROWS && (1..days).count { c -> headWords.any { w -> w[Triple(b, r, c)]?.trim()?.let { it.toIntOrNull() != null || it.length == 1 && it[0] in WEEKDAYS } == true } } >= 5
        val lines = places.mapNotNull { (b, r) ->
            val i = staffAt[b to r]; val read = nameAt(b, r).map { it.trim() }.filter { key(it).length >= 2 && key(it) != "予定" }
            if (i == null && (read.isEmpty() || head(b, r) || b !in live && dated[b] != true)) return@mapNotNull null
            val exact = i != null && nameAt(b, r).any { key(it) == key(names[i]) }
            val name = if (exact) names[i!!] else read.maxByOrNull { w -> read.count { key(it) == key(w) } * 100 + w.length }.orEmpty()
            Line(b, name, i ?: -1, exact, PhotoCells.crop(grid.flat, blocks[b]!!.let { t -> if (t.labels.isNotEmpty() && nameWords.none { it[Triple(b, r, 0)].orEmpty().let { w -> key(w).length >= 2 && key(w) != "予定" } }) t.labels[0].cell(r, 0) else t.cell(r, 0) })) to r
        }
        val units = lines.map { it.first.block }.distinct().associateWith { b ->
            (0 until PhotoCells.HEAD_ROWS).firstNotNullOfOrNull { r -> nameAt(b, r).map { Normalizer.normalize(it, Normalizer.Form.NFKC).trim() }.firstOrNull { w -> w.isNotEmpty() && w.none { it.isDigit() } && NOT_UNITS.none { it in w } } }.orEmpty()
        }
        return Plan(grid, blocks, days, lines, units, live.all { dated[it] == true })
    }

    /** 表の名前のマスにあっても、表の名前ではない語。 */
    private val NOT_UNITS = listOf("氏名", "氏", "名前", "職員", "予定", "日付", "曜日")

    private val written = Regex("(20\\d{2}|令和\\s*(?:\\d{1,2}|元))\\s*[年/.-]\\s*(\\d{1,2})(?:\\s*月)?(?!\\d)")
    private fun year(s: String): Int = if (s.startsWith("令和")) 2018 + (s.drop(2).trim().toIntOrNull() ?: 1) else s.toInt()
    private const val WEEKDAYS = "月火水木金土日"

    /** 題名の所で読めた行 [read] と、それを左から全部つないだもの（「令和9年」「1」「月」と離れて書かれた題名）。 */
    fun titleLines(read: List<PhotoGrid.Text>): List<String> = read.map { it.text } + read.sortedBy { it.x }.joinToString(" ") { it.text }

    /** 写真に書かれた年月。題名などの行 [lines] の「2026年12月」が 1 通りだけで、見出しの曜日（4 つ以上）と 1 日の曜日が合うときだけ。 */
    fun month(blocks: List<PhotoGrid.Block?>, days: Int, lines: List<String>, words: List<Map<Triple<Int, Int, Int>, String>>): YearMonth? {
        val m = lines.flatMap { l -> written.findAll(Normalizer.normalize(l, Normalizer.Form.NFKC)).toList() }
            .mapNotNull { r -> r.groupValues[2].toInt().takeIf { it in 1..12 }?.let { YearMonth.of(year(r.groupValues[1]), it) } }.distinct().singleOrNull() ?: return null
        val first = HashMap<Int, Int>()
        for ((bi, b) in blocks.withIndex()) if (b != null) for (r in 0 until min(PhotoCells.HEAD_ROWS, b.rows.size - 1)) for (c in 1..min(days, m.lengthOfMonth())) for (read in words) {
            val w = WEEKDAYS.indexOf(read[Triple(bi, r, c)]?.trim()?.singleOrNull() ?: continue)
            if (w >= 0) first.merge(Math.floorMod(w - (c - 1), 7), 1, Int::plus)
        }
        val best = first.maxByOrNull { it.value } ?: return null
        // 31 日ぶんの枠に 30 日の月を書いた表もある（余った列は空）
        return m.takeIf { best.value >= 4 && best.value * 2 > first.values.sum() && best.key == m.atDay(1).dayOfWeek.value - 1 }
    }

    /** 見出し（上の 3 行まで）で読めた日付が列の位置と合うか（ずれの大きさごとに数えて、ずれ 0 がいちばん多い）。日付が 5 つ読めなければ確かめようがないので null。 */
    internal fun datesSeen(b: PhotoGrid.Block, bi: Int, days: Int, words: List<Map<Triple<Int, Int, Int>, String>>): Boolean? {
        for (r in 0 until min(PhotoCells.HEAD_ROWS, b.rows.size - 1)) {
            val seen = (1..days).flatMap { c -> words.mapNotNull { it[Triple(bi, r, c)] }.map { c to it } }.mapNotNull { (c, w) -> Normalizer.normalize(w, Normalizer.Form.NFKC).trim().toIntOrNull()?.takeIf { it in 1..31 }?.let { it - c } }
            if (seen.size >= 5) return seen.groupingBy { it }.eachCount().let { n -> (n[0] ?: 0) > (n.filterKeys { it != 0 }.values.maxOrNull() ?: 0) }
        }
        return null
    }

    /**
     * まとまりごとの記号（[symbols] の番号、決められなければ [UNKNOWN]）。[read]＝まとまりごとに、見本から読めた語（並べた数だけある）。
     * ①読めた語が記号と同じものを数え、いちばん多い記号に決める（[LEAST] 以上、2 番目の 2 倍以上）。
     * ②残ったまとまりは、半角カナを読み違えた語（「A7」＝Aｱ）を、[loose] で同じになる記号が 1 つだけのときに数える（読めた語の [ROUGH] 以上）。
     * ③それでも残れば、読めた字に数字が無く、頭の字が同じで、まだどのまとまりにも決まっていない記号がちょうど 1 つなら、それに決める（「Cｵ」を「Ct」と読むなど。同じく [ROUGH] 以上。数字は読み違えにくいので、「A4」を別の A の記号にしない）。
     * 2 つ目の答え＝①で決まったか（②③は推定なので、取り込む前に見てもらう）。
     */
    internal fun decide(read: List<List<String>>, symbols: List<String>): Pair<IntArray, BooleanArray> {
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
        val sure = BooleanArray(out.size) { out[it] >= 0 }
        pass(ROUGH) { w -> one(rough, loose(w)) ?: one(rough, loose(bare(w))) }
        val rest = keys.indices.filter { k -> keys[k].length > 1 && out.none { it == k } }
        pass(ROUGH) { w -> if (w.drop(1).any { it.isDigit() }) null else rest.filter { keys[it][0] == w[0] }.singleOrNull() }
        return out to sure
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
