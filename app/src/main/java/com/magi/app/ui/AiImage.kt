package com.magi.app.ui

import com.magi.app.model.MagiState
import com.magi.app.v6.ExtWishRules
import com.magi.app.v6.ambiguousStaffKeys
import com.magi.app.v6.nameMatchKey
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth

internal const val AI_IMAGE_BUTTON = "画像から勤務表を取り込む（端末内 AI）"
internal const val AI_IMAGE_NOTE = "勤務表の写真をマスごとに読み、読めない所は端末内の AI（Gemini Nano）が補います。罫線のある表を、真上から明るく撮ると正しく読めます。今のデータにある職員とシフト記号だけを取り込み、黄色系・グレー系のセルは希望として入れられます。読み違いがあり得るので、取り込む前と後に必ず確かめてください"
internal const val AI_IMAGE_WISH = "黄色系・グレー系のセルを希望として入れる"
internal const val AI_IMAGE_NEXT = "勤務表の確認へ進む"
internal const val AI_IMAGE_NOTHING = "画像から職員の行を読み取れませんでした。氏名の列と日付の行が写った写真を選び直してください"
internal const val AI_IMAGE_LOAD_FAILED = "画像を開けませんでした。別の写真を選んでください"
internal const val AI_IMAGE_SAME_NAME = "同じ名前の職員が複数います"
internal const val AI_IMAGE_NO_ANSWER = "AI が答えを返しませんでした"
internal const val AI_IMAGE_STOPPED = "AI が続けて答えを返さなかったため、読み取りを止めました。もう一度画像を選んでください"
/** 画像から取り込めないときの次の一手（勤務表 CSV の取込は列の位置で取り込むので、期間の始まりや画像の大きさに左右されない）。 */
internal const val AI_IMAGE_USE_CSV = "設定タブの「CSVを取り込む」を使ってください"
internal const val AI_IMAGE_NOT_FROM_FIRST = "今のデータの期間が月の 1 日から始まっていないため、画像からは取り込めません（日の位置が合いません）。$AI_IMAGE_USE_CSV"
internal const val AI_IMAGE_NONE_TAKEN = "取り込める職員がいないため進めません。上の理由を確かめて、画像を選び直してください"
/** 答えなし・方針検査がこの人数続いたら読み取りを止める（1 人だけなら飛ばして続ける）。 */
internal const val AI_IMAGE_SILENT_STOP = 2
/** AI が読む画像の短辺（px）。ML Kit（genai-prompt 1.0.0-beta5）は短辺がこれを超える画像を補間なしでこの大きさへ縮め、細い字の線が抜ける＝開くときに補間つきで同じ大きさへ合わせておく（合わせた画像はライブラリ側で縮まない）。 */
internal const val AI_IMAGE_SHORT_EDGE = 768
/** 極端に細長い画像でメモリを使い切らないための長辺の上限（px）。ふつうの写真・画面の写しは届かない。 */
internal const val AI_IMAGE_LONG_MAX = 4096

/** AI に渡す画像の大きさ: 縦横比を保ち、短辺を [shortEdge] 以下・長辺を [longMax] 以下にする。どちらも超えていなければそのまま。 */
internal fun aiImageTargetSize(width: Int, height: Int, shortEdge: Int = AI_IMAGE_SHORT_EDGE, longMax: Int = AI_IMAGE_LONG_MAX): Pair<Int, Int> {
    val short = minOf(width, height)
    if (short <= 0) return width to height
    val scale = minOf(shortEdge.toDouble() / short, longMax.toDouble() / maxOf(width, height))
    if (scale >= 1.0) return width to height
    fun fit(v: Int) = maxOf(1, Math.round(v * scale).toInt())
    return fit(width) to fit(height)
}

/**
 * 勤務表の画像を端末内の AI で読んだ答えの照合（3.727.157）と、写真のマスから読んだ行（[fromPhoto]）。AI の出力は信用しない＝通るのは今のデータにあるシフト記号で、
 * 日数がちょうど合い、1 日目が記号か空の行だけ。取り込みは勤務表 CSV（重ね合わせ）と同じ経路・同じ確認へ渡す（[csv]）。
 */
object AiImage {
    /** 読み取りの今（3.727.168）。[progress]＝途中の進み具合（終わったら null）。画面の作り直し（回転・分割・折りたたみ・文字の大きさ）で消えないよう、ViewModel が持つ。 */
    data class Session(val progress: String?, val read: Read? = null, val error: String? = null)

    /** [shift]＝シフトの番号（読めないセルは -1＝取り込まない）、[wish]＝背景が黄色系・グレー系（希望）、[unread]＝読めなかった語（空＝画像でも空のセル）。 */
    data class Cell(val shift: Int, val wish: Boolean, val unread: String = "")
    /** [blockedWishes]＝色つきだが拡張希望の指定日なので希望にしないセルの数。[headBlank]・[tailBlank]＝1 日目・最後の日が空（1 セル落として端にカンマを付けた答え＝日が 1 つずれた行と見分けられない。空のセルがほかにあっても同じなので、札で確かめてもらう）。 */
    data class Row(val staff: Int, val cells: List<Cell>, val blockedWishes: Int = 0, val headBlank: Boolean = false, val tailBlank: Boolean = false)
    sealed interface RowRead {
        data class Ok(val row: Row) : RowRead
        /** 画像にその職員の行が無い（AI が「なし」と答えた）。 */
        data object Absent : RowRead
        data class Bad(val reason: String) : RowRead
    }
    /** [bad]＝行はあったが取り込めない職員と理由、[absent]＝画像に行が無い職員、[month]・[written]＝[MonthRead]、[photoRows]＝写真のマスから読んだ行の数（[fromPhoto]）。 */
    data class Read(val rows: List<Row>, val bad: List<Pair<Int, String>>, val absent: List<Int>, val month: YearMonth? = null, val written: YearMonth? = null, val photoRows: Int = 0)
    /** 年月の答え: [month]＝1 日の曜日と日数が合う月、[written]＝画像に書かれていた年月（曜日・日数と合わなくても持つ）。 */
    data class MonthRead(val month: YearMonth?, val written: YearMonth?)
    /** 確認の札の中身: [main]＝読めた量と注意、[wishes]＝希望にするセル（職員ごとに 1 行）、[notTaken]＝取り込まない職員と理由。 */
    class Summary(val main: List<String>, val wishes: List<String>, val notTaken: List<String>)

    /** 読み取りの段（[progressText] の done）: 職員を読む前は負の値。 */
    const val CELLS = -3
    const val PREPARING = -2
    const val READING_MONTH = -1

    fun progressText(done: Int, total: Int): String = when {
        done <= CELLS -> "写真のマスを読んでいます"
        done == PREPARING -> "AI を準備しています"
        done == READING_MONTH -> "年月を読んでいます"
        else -> "${done + 1}/${total}名"
    }

    /** 画像は月の表（1 日から）で、日の位置で取り込む。今のデータが月の 1 日から始まらなければ位置が合わない＝読み取らずに理由を返す。 */
    fun periodProblem(st: MagiState): String? =
        if (runCatching { LocalDate.parse(st.startDate).dayOfMonth }.getOrNull() == 1) null else AI_IMAGE_NOT_FROM_FIRST

    /** 表の形の説明（どの指示文にも付ける）: グループごとのかたまりで、人数はグループごとに違う。 */
    private const val LAYOUT = "画像は看護師の勤務表です。表はグループごとのかたまりに分かれ、かたまりの 1 行目はグループ名と日付（1〜31）、2 行目は曜日、3 行目からが職員 1 名ごとの行（氏名、その右に日ごとのシフト記号）です。グループごとに職員の人数は違います。"
    private const val WEEKDAYS = "月火水木金土日"

    fun monthPrompt(): String =
        LAYOUT + "見出しから 1 日の曜日と最後の日の数字を読み、「曜日|日数」の形で 1 行だけ出力してください（例: 火|31）。" +
            "画像に年と月が書かれていれば、後ろに「|年|月」を続けます（例: 火|31|2026|12）。説明は書かないでください。\n"

    /**
     * 画像の年月。年と月が書かれていて 1 日の曜日・日数と合えばそれ、合わなければ曜日と日数が合う月のうち今のデータの月にいちばん近いもの（前後 2 年）。
     * 「|」のある行を順に試す（見出しの行が先に付いた答えも読む）。
     */
    fun readMonth(st: MagiState, aiOutput: String): MonthRead {
        val base = runCatching { YearMonth.from(LocalDate.parse(st.startDate)) }.getOrNull() ?: return MonthRead(null, null)
        for (line in aiOutput.lines().map { Normalizer.normalize(it, Normalizer.Form.NFKC).trim().trim('`').trim() }.filter { '|' in it }) {
            val cells = line.split('|').map { it.trim() }
            fun number(i: Int) = cells.getOrNull(i)?.filter { it.isDigit() }?.toIntOrNull()
            val weekday = cells[0].trim('(', ')', ' ').removeSuffix("曜日").removeSuffix("曜").singleOrNull()?.let { WEEKDAYS.indexOf(it) }?.takeIf { it >= 0 } ?: continue
            val days = number(1)?.takeIf { it in 28..31 } ?: continue
            fun fits(m: YearMonth) = m.atDay(1).dayOfWeek.value - 1 == weekday && m.lengthOfMonth() == days
            val written = number(2)?.takeIf { it in 2000..2100 }?.let { y -> number(3)?.takeIf { it in 1..12 }?.let { YearMonth.of(y, it) } }
            if (written != null && fits(written)) return MonthRead(written, written)
            for (d in 0..24L) for (m in listOf(base.plusMonths(d), base.minusMonths(d))) if (fits(m)) return MonthRead(m, written)
            return MonthRead(null, written)
        }
        return MonthRead(null, null)
    }

    fun parseMonth(st: MagiState, aiOutput: String): YearMonth? = readMonth(st, aiOutput).month

    /** AI に読ませる日数: 画像の月が今のデータより短ければ画像の日数（無い日を作らせない）、年月が決まらなければ今のデータの日数。 */
    fun askDays(st: MagiState, month: YearMonth?): Int = minOf(month?.lengthOfMonth() ?: st.dayCount, st.dayCount)

    private const val ABSENT = "なし"
    /** 「読めない」セルの書き方（[Cell.unread] にもこの字で持つ）。 */
    private const val UNSURE = "?"
    private const val BARS = "|｜"
    /** 見出しの行（曜日・日付）を読んだ答えと見なす、順に並んだ語の数（1 週間ぶん）。 */
    private const val HEADER_RUN = 7
    /** 2 人の行が同じかを見る最少のセル数（1 週間ぶん。それより少なければ、ふつうの勤務でも重なる）。 */
    private const val TWIN_CELLS = 7
    private val marks = charArrayOf('*', '＊')
    private val separator = Regex("[,、，|｜\\t]")
    private val blanks = Regex("[\\s　]+")
    // 行頭の箇条書きの印。すぐ後ろが区切り・色の印の「・」は、記号「・」のシフトなので外さない
    private val bullet = Regex("^(?:[-*]\\s+|・(?!\\s*[,、，|｜*＊\\t])\\s*|\\d+[.)]\\s+)")

    private fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).filterNot { it.isWhitespace() || it == '　' }.lowercase()

    fun rowPrompt(st: MagiState, staff: Int, days: Int = st.dayCount): String = buildString {
        append(LAYOUT).append("氏名「").append(st.staff[staff].name).append("」の行を探し、その行の 1 日から ").append(days)
        append(" 日までのシフト記号を、左から順にカンマ区切りで 1 行だけ出力してください（ちょうど ").append(days).append(" 個）。")
        append("空のセルは空のままにします。読めないセルは ").append(UNSURE).append(" と書きます。セルの背景が黄色系かグレー系のときは、記号のすぐ後ろに * を付けます（例: 休*）。")
        append("その氏名の行が画像に無ければ「").append(ABSENT).append("」とだけ出力します。氏名・日付・説明は書かないでください。\n")
        append("使える記号: ").append(st.shifts.filter { it.kigou.isNotBlank() }.joinToString(", ") { it.kigou }).append('\n')
    }

    /** 同じ名前（空白だけ違う名前も）の職員。指示文は氏名で行を探すので誰の行か決められない＝読まない（勤務表 CSV の取込も同じ名前の行を取り込まない）。 */
    fun sameNamed(st: MagiState): Set<Int> = ambiguousStaffKeys(st).let { keys -> st.staff.indices.filter { nameMatchKey(st.staff[it].name) in keys }.toSet() }

    /** 色の印を外した語（全角の ？ は [UNSURE] にそろえる）。 */
    private fun word(token: String): String = token.trimEnd(*marks).trim().let { if (it == "？") UNSURE else it }

    /** [days]＝AI に読ませた日数（[askDays]）。答えの個数がこれと違う行は取り込まない。 */
    fun parseRow(st: MagiState, staff: Int, aiOutput: String, days: Int = st.dayCount): RowRead {
        // 箇条書きの印と太字の ** は外す（希望の印 * と取り違えない）。
        val lines = aiOutput.lines().map { l ->
            l.trim().trim('`').trim().replace(bullet, "").let { if (it.length >= 4 && it.startsWith("**") && it.endsWith("**")) it.substring(2, it.length - 2) else it }.trim()
        }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return RowRead.Bad("AI の答えが空でした")
        if (lines.any { norm(it).trim('。', '「', '」') == ABSENT }) return RowRead.Absent
        // 1 行ぶんの個数がある行（区切りが無い行は空白で数える）。2 行あれば、どちらがその職員の行か決めない。
        fun count(l: String) = separator.findAll(l).count().let { n -> if (n > 0) n + 1 else l.split(blanks).size }
        val full = lines.filter { l -> count(l) >= days }.distinct()
        if (full.size >= 2) return RowRead.Bad("答えが 2 行以上あります")
        // 表の行の形（両端に縦棒）は外側の 2 本を外す（外さないと、個数の合う行が落ちる）。
        val line = (full.singleOrNull() ?: lines.maxBy { l -> separator.findAll(l).count() })
            .let { if (it.length >= 2 && it.first() in BARS && it.last() in BARS) it.substring(1, it.length - 1) else it }
        var tokens = line.split(separator).map { it.trim() }
        if (tokens.size == 1) tokens = line.split(blanks)
        if (tokens.size > days && norm(tokens.first()) == norm(st.staff[staff].name)) tokens = tokens.drop(1)
        // 記号はまず書いたとおりで引く（勤務表 CSV の取込と同じ）。全角・大小の揺れをそろえた形が 2 つのシフトに当たるときは決めない。
        val exact = HashMap<String, Int>(); val folded = HashMap<String, Int>()
        st.shifts.forEachIndexed { k, s -> if (s.kigou.isNotBlank()) { exact.putIfAbsent(s.kigou.trim(), k); folded.merge(norm(s.kigou), k) { _, _ -> -1 } } }
        fun shiftOf(sym: String): Int = if (sym.isEmpty()) -1 else exact[sym] ?: folded[norm(sym)] ?: -1
        // 語 →（シフトの番号, 色つき）。色の印は記号のすぐ後ろの 1 つだけ。読めなければ null。
        fun marked(t: String): Int = if (t.isEmpty() || t.last() !in marks) -1 else shiftOf(t.dropLast(1).trim().removeSuffix("\\").trim())
        // 「A」と「A*」の両方が記号にあるデータの「A*」は、そのシフトか色つきの A か決められない＝読めないセルにして札に出す。
        fun symbol(t: String): Pair<Int, Boolean>? {
            val plain = shiftOf(t); val wish = marked(t)
            return when {
                plain >= 0 && wish >= 0 -> null
                plain >= 0 -> plain to false
                wish >= 0 -> wish to true
                else -> null
            }
        }
        /** いまの記号の形の語か（どちらのシフトか決められない形も含む＝日のずれを疑う検査では記号として数える）。 */
        fun known(t: String) = shiftOf(t) >= 0 || marked(t) >= 0
        // 末尾のカンマで空の語が 1 つ余る答えは、ほかのセルが全部いまの記号のときだけ受ける（空のセルがある行では、数え違いと見分けられない）。
        if (tokens.size == days + 1 && tokens.last().isEmpty() && tokens.dropLast(1).all { known(it) }) tokens = tokens.dropLast(1)
        // 見出しの行を読んだ答え: 記号に「日」や数字があるデータでは、個数が合って職員の行として通ってしまう。
        val words = tokens.map { word(it) }.filter { it.isNotEmpty() }
        if (words.size >= HEADER_RUN) {
            val weekdays = words.map { w -> w.singleOrNull()?.let { WEEKDAYS.indexOf(it) } ?: -1 }
            if (weekdays.all { it >= 0 } && weekdays.zipWithNext().all { (a, b) -> b == (a + 1) % 7 }) return RowRead.Bad("曜日の行を読んだ答えでした")
            val dates = words.map { it.toIntOrNull() ?: -1 }
            if (dates.all { it >= 1 } && dates.zipWithNext().all { (a, b) -> b == a + 1 }) return RowRead.Bad("日付の行を読んだ答えでした")
        }
        if (tokens.size != days) return RowRead.Bad("日数が合いません（読めた ${tokens.size} 個・必要 ${days} 個）")
        // 1 日目が記号でも空でも「読めない」でもない＝氏名などの語が先頭に残り、個数は合ったまま日が 1 つずれている疑い。
        val first = word(tokens.first())
        if (first.isNotEmpty() && first != UNSURE && !known(tokens.first())) return RowRead.Bad("1 日目が記号ではありません（「${first.take(12)}」）。日がずれている疑いがあります")
        var blocked = 0
        val cells = tokens.mapIndexed { j, t ->
            val s = symbol(t)
            when {
                s == null -> Cell(-1, false, if (known(t)) t else word(t))
                !s.second -> Cell(s.first, false)
                ExtWishRules.wishBlockedBy(st, staff, j) != null -> { blocked++; Cell(s.first, false) }
                else -> Cell(s.first, true)
            }
        }
        if (cells.none { it.shift >= 0 }) return RowRead.Bad("シフト記号を読めませんでした")
        return RowRead.Ok(Row(staff, cells, blocked, headBlank = tokens.first().isEmpty(), tailBlank = tokens.last().isEmpty()))
    }

    /** AI の答えのセルで写真の「読めない」を埋めてよいと見る、写真で読めたセルとの一致の割合（日がずれた答え・別の人の行を入れない）。 */
    private const val AGREE = 0.8

    /**
     * 写真のマスから読んだ職員の行（[PhotoRead]）。決められなかったマスだけを、AI の答え [ai] で埋める（写真で読めたセルと十分に合うときだけ。
     * 合わなければ「読めない」のまま）。読めたシフトのセルだけが希望になり、拡張希望の指定日は希望にしない。
     */
    fun fromPhoto(st: MagiState, staff: Int, photo: PhotoRead.Row, ai: Row?): Row {
        val known = photo.shifts.indices.filter { photo.shifts[it] >= 0 }
        val fits = ai != null && known.isNotEmpty() && known.count { ai.cells.getOrNull(it)?.shift == photo.shifts[it] } >= AGREE * known.size
        var blocked = 0
        val cells = photo.shifts.mapIndexed { j, s ->
            val shift = if (s == PhotoRead.UNKNOWN && fits) ai!!.cells.getOrNull(j)?.shift ?: -1 else s
            val coloured = photo.colours[j] && shift >= 0
            val wish = coloured && ExtWishRules.wishBlockedBy(st, staff, j) == null
            if (coloured && !wish) blocked++
            Cell(maxOf(shift, -1), wish, if (s == PhotoRead.UNKNOWN && shift < 0) UNSURE else "")
        }
        return Row(staff, cells, blocked)
    }

    /** 勤務表 CSV（重ね合わせ）の形: 「氏名, 1 日目, 2 日目, …」。読めないセルは空欄＝今の値を残す。 */
    fun csv(st: MagiState, rows: List<Row>): String = rows.joinToString("") { r ->
        fun cell(s: String) = if (s.any { c -> c == ',' || c == '"' || c == '\n' || c == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        (listOf(st.staff[r.staff].name) + r.cells.map { c -> st.shifts.getOrNull(c.shift)?.kigou.orEmpty() }).joinToString(",") { cell(it) } + "\n"
    }

    fun wishes(rows: List<Row>): List<AiInput.WishDraft> = rows.flatMap { r ->
        r.cells.mapIndexedNotNull { j, c -> if (c.wish && c.shift >= 0) AiInput.WishDraft(r.staff, j, c.shift, "画像") else null }
    }

    private fun ym(m: YearMonth) = "${m.year}年${m.monthValue}月"

    /** 画像の年月（読めなかったときもそう出す）と、今のデータの月と違うときの注意。 */
    private fun monthLine(st: MagiState, read: Read): String {
        val month = read.month; val written = read.written
        val text = if (month == null) {
            if (written == null) return "画像の年月は読めませんでした。今のデータの月の勤務表か確かめてください"
            "画像の年月: ${ym(written)}（画像の表記から。1 日の曜日と日数は合いません）"
        } else if (written == null) "画像の年月: ${ym(month)}（1 日の曜日と日数から）"
        else if (written != month) "画像の年月: ${ym(month)}（1 日の曜日と日数から）。画像には ${ym(written)} と書かれています"
        else "画像の年月: ${ym(month)}"
        val now = runCatching { YearMonth.from(LocalDate.parse(st.startDate)) }.getOrNull() ?: return text
        return if (listOfNotNull(month, written).any { it != now }) "⚠ $text。今のデータは ${ym(now)}です（日の位置で取り込みます）" else text
    }

    /** 行をどこから読んだか（行がないときは出さない）。 */
    private fun sourceLine(read: Read): String? = when {
        read.rows.isEmpty() || read.photoRows == 0 -> null
        read.photoRows >= read.rows.size -> "記号と色は、写真のマスごとに読みました"
        else -> "${read.photoRows}名は写真のマスごとに、残りは AI が行ごとに読みました"
    }

    /** 画像の月と今のデータで日数が違うときの、取り込まない日。 */
    private fun dayCountLine(st: MagiState, month: YearMonth?): String? {
        val photo = month?.lengthOfMonth() ?: return null
        val days = st.dayCount
        fun span(from: Int, to: Int) = if (from == to) "$to 日" else "$from〜$to 日"
        return when {
            photo < days -> "画像は $photo 日までなので、${span(photo + 1, days)}は取り込みません（今の値のまま）"
            photo > days -> "今のデータは $days 日までなので、画像の ${span(days + 1, photo)}は取り込みません"
            else -> null
        }
    }

    private const val WISH_LINE_MAX = 16

    /** 希望にするセルの中身（職員ごとに 1 行）。今の希望と違うマスには今の値を添える。 */
    fun wishLines(st: MagiState, rows: List<Row>): List<String> = rows.mapNotNull { r ->
        val cells = r.cells.withIndex().filter { (_, c) -> c.wish && c.shift >= 0 }
        if (cells.isEmpty()) return@mapNotNull null
        val shown = cells.take(WISH_LINE_MAX).joinToString("・") { (j, c) ->
            val now = st.wishes["${r.staff},$j"]
            "${j + 1}日 ${st.shifts[c.shift].kigou}" + if (now != null && now != c.shift) "（今は ${st.shifts.getOrNull(now)?.kigou ?: "?"}）" else ""
        }
        "${st.staff[r.staff].name}: $shown" + if (cells.size > WISH_LINE_MAX) " ほか${cells.size - WISH_LINE_MAX}件" else ""
    }

    /** 確認の札の中身（[Summary]）: 読めた人数とセル・年月と日数・読めない記号・空のセル・希望にしないセル・置き換える希望／希望の中身／行が無い職員・読む前に止まった人数・取り込めない職員と理由。 */
    fun summaryParts(st: MagiState, read: Read): Summary {
        val unread = read.rows.flatMap { r -> r.cells.filter { it.shift < 0 && it.unread.isNotEmpty() && it.unread != UNSURE }.map { it.unread } }
        val unsure = read.rows.sumOf { r -> r.cells.count { it.shift < 0 && it.unread == UNSURE } }
        val unreadTop = unread.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).joinToString("・") { (s, n) -> s.take(8) + if (n > 1) "×$n" else "" }
        val blank = read.rows.sumOf { r -> r.cells.count { it.shift < 0 && it.unread.isEmpty() } }
        val blocked = read.rows.sumOf { it.blockedWishes }
        val replaced = wishes(read.rows).count { w -> st.wishes["${w.staff},${w.day}"].let { it != null && it != w.shift } }
        // 担当外は取り込まないのではなく、そのまま入って必須違反になる（読み違いか、担当の設定漏れ）＝先に確かめてもらう。
        val outside = read.rows.flatMap { r -> r.cells.mapIndexedNotNull { j, c ->
            if (c.shift < 0 || st.groupShift.getOrNull(st.staff[r.staff].groupIdx)?.getOrNull(c.shift) == 1) null else "${st.staff[r.staff].name} ${j + 1}日 ${st.shifts[c.shift].kigou}"
        } }
        val rest = st.staff.size - read.rows.size - read.bad.size - read.absent.size
        fun names(ix: List<Int>) = ix.take(5).joinToString("・") { st.staff[it].name } + if (ix.size > 5) " ほか${ix.size - 5}名" else ""
        fun shifted(day: String, ix: List<Int>) = if (ix.isEmpty()) null else "⚠ ${names(ix)}の行は${day}が空です。画像では空でなければ、1 セル読み落として日が 1 つずれています（取り込む前に確かめてください）"
        val main = listOfNotNull(
            "${read.rows.size}/${st.staff.size}名の行を読み取りました（${read.rows.sumOf { r -> r.cells.count { it.shift >= 0 } }}セル）",
            monthLine(st, read),
            sourceLine(read),
            dayCountLine(st, read.month),
            if (unread.isNotEmpty()) "読めない記号 ${unread.size}個（$unreadTop）は取り込みません（今の値のまま）" else null,
            if (unsure > 0) "読めなかったセル ${unsure}個は取り込みません（今の値のまま）" else null,
            if (blank > 0) "空のセル ${blank}個は今の値のままにします" else null,
            shifted("最後の日", read.rows.filter { it.tailBlank }.map { it.staff }),
            shifted(" 1 日目", read.rows.filter { it.headBlank }.map { it.staff }),
        ) + read.rows.filter { r -> r.cells.count { it.shift >= 0 } >= TWIN_CELLS }.groupBy { r -> r.cells.map { it.shift } }.values.filter { it.size > 1 }
            .map { g -> "⚠ ${names(g.map { it.staff })}の行がすべて同じです。同じ勤務の人でなければ、1 人の行を${g.size}人ぶんに読んでいます（取り込む前に確かめてください）" } + listOfNotNull(
            if (blocked > 0) "拡張希望の指定日にある色つきのセル ${blocked}個は、希望に入れません" else null,
            if (outside.isNotEmpty()) "⚠ 担当外のシフトが ${outside.size}個あります（${outside.take(5).joinToString("・")}${if (outside.size > 5) " ほか${outside.size - 5}個" else ""}）。読み違いか、担当の設定を確かめてください" else null,
            if (replaced > 0) "⚠ 色つきのセル ${replaced}個は今の希望と違います（希望として入れると置き換えます）" else null,
        )
        val notTaken = listOfNotNull(
            if (read.absent.isNotEmpty()) "${read.absent.size}名は画像に行がありません（${names(read.absent)}）" else null,
            if (rest > 0) "残りの ${rest}名は読み取る前に止まりました" else null,
        ) + read.bad.map { (i, why) -> "${st.staff[i].name}さんは取り込みません — $why" }
        return Summary(main, wishLines(st, read.rows), notTaken)
    }

    /** [summaryParts] の行を順に並べたもの（希望の中身は除く）。 */
    fun summary(st: MagiState, read: Read): List<String> = summaryParts(st, read).let { it.main + it.notTaken }
}
