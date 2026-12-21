package com.magi.app.ui

import com.magi.app.model.MagiState
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth

internal const val AI_IMAGE_BUTTON = "画像から勤務表を取り込む（端末内 AI）"
internal const val AI_IMAGE_NOTE = "端末内の AI（Gemini Nano）が勤務表の写真を職員 1 名ずつ読み取ります。今のデータにある職員とシフト記号だけを取り込み、黄色系・グレー系のセルは希望として入れられます。読み違いがあり得るので、取り込む前と後に必ず確かめてください"
internal const val AI_IMAGE_WISH = "黄色系・グレー系のセルを希望として入れる"
internal const val AI_IMAGE_NEXT = "勤務表の確認へ進む"
internal const val AI_IMAGE_NOTHING = "画像から読み取れた職員の行がありませんでした"
internal const val AI_IMAGE_LOAD_FAILED = "画像を開けませんでした"

/**
 * 勤務表の画像を端末内の AI で読んだ答えの照合（3.727.157）。AI の出力は信用しない＝通るのは今のデータにあるシフト記号で、
 * 日数がちょうど合う行だけ。取り込みは勤務表 CSV（重ね合わせ）と同じ経路・同じ確認へ渡す（[csv]）。
 */
object AiImage {
    /** [shift]＝シフトの番号（読めないセルは -1＝取り込まない）、[wish]＝背景が黄色系・グレー系（希望）。 */
    data class Cell(val shift: Int, val wish: Boolean)
    data class Row(val staff: Int, val cells: List<Cell>)
    sealed interface RowRead {
        data class Ok(val row: Row) : RowRead
        /** 画像にその職員の行が無い。 */
        data object Absent : RowRead
        data class Bad(val reason: String) : RowRead
    }
    /** [bad]＝行はあったが取り込めない職員と理由、[absent]＝画像に行が無い職員の数。 */
    data class Read(val rows: List<Row>, val bad: List<Pair<Int, String>>, val absent: Int, val month: YearMonth? = null)

    /** 表の形の説明（どの指示文にも付ける）: グループごとのかたまりで、人数はグループごとに違う。 */
    private const val LAYOUT = "画像は看護師の勤務表です。表はグループごとのかたまりに分かれ、かたまりの 1 行目はグループ名と日付（1〜31）、2 行目は曜日、3 行目からが職員 1 名ごとの行（氏名、その右に日ごとのシフト記号）です。グループごとに職員の人数は違います。"
    private const val WEEKDAYS = "月火水木金土日"

    fun monthPrompt(): String =
        LAYOUT + "見出しから 1 日の曜日と最後の日の数字を読み、「曜日|日数」の形で 1 行だけ出力してください（例: 火|31）。" +
            "画像に年と月が書かれていれば、後ろに「|年|月」を続けます（例: 火|31|2026|12）。説明は書かないでください。\n"

    /**
     * 画像の年月。年と月が書かれていればそれ、無ければ 1 日の曜日と日数が合う月のうち今のデータの月にいちばん近いもの（前後 2 年）。
     * 決められなければ null。
     */
    fun parseMonth(st: MagiState, aiOutput: String): YearMonth? {
        val base = runCatching { YearMonth.from(LocalDate.parse(st.startDate)) }.getOrNull() ?: return null
        val cells = aiOutput.lines().map { Normalizer.normalize(it, Normalizer.Form.NFKC).trim() }.firstOrNull { '|' in it }?.split('|')?.map { it.trim() } ?: return null
        val weekday = cells[0].removeSuffix("曜日").removeSuffix("曜").singleOrNull()?.let { WEEKDAYS.indexOf(it) }?.takeIf { it >= 0 } ?: return null
        val days = cells.getOrNull(1)?.toIntOrNull()?.takeIf { it in 28..31 } ?: return null
        fun fits(m: YearMonth) = m.atDay(1).dayOfWeek.value - 1 == weekday && m.lengthOfMonth() == days
        val year = cells.getOrNull(2)?.toIntOrNull()?.takeIf { it in 2000..2100 }
        val month = cells.getOrNull(3)?.toIntOrNull()?.takeIf { it in 1..12 }
        if (year != null && month != null) YearMonth.of(year, month).takeIf { fits(it) }?.let { return it }
        for (d in 0..24L) for (m in listOf(base.plusMonths(d), base.minusMonths(d))) if (fits(m)) return m
        return null
    }

    private const val ABSENT = "なし"
    private val marks = charArrayOf('*', '＊')

    private fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).filterNot { it.isWhitespace() || it == '　' }.lowercase()

    fun rowPrompt(st: MagiState, staff: Int): String = buildString {
        val days = st.dayCount
        append(LAYOUT).append("氏名「").append(st.staff[staff].name).append("」の行を探し、その行の 1 日から ").append(days)
        append(" 日までのシフト記号を、左から順にカンマ区切りで 1 行だけ出力してください（ちょうど ").append(days).append(" 個）。")
        append("空のセルは空のままにします。セルの背景が黄色系かグレー系のときは、記号のすぐ後ろに * を付けます（例: 休*）。")
        append("その氏名の行が画像に無ければ「").append(ABSENT).append("」とだけ出力します。氏名・日付・説明は書かないでください。\n")
        append("使える記号: ").append(st.shifts.joinToString(", ") { it.kigou }).append('\n')
    }

    fun parseRow(st: MagiState, staff: Int, aiOutput: String): RowRead {
        val lines = aiOutput.lines().map { it.trim().trim('`') }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines.any { norm(it).trim('。', '「', '」') == ABSENT }) return RowRead.Absent
        val sep = Regex("[,、，|｜\\t]")
        val line = lines.maxBy { l -> sep.findAll(l).count() }
        var tokens = line.split(sep).map { it.trim() }
        if (tokens.size == 1) tokens = line.split(Regex("\\s+"))
        if (tokens.firstOrNull()?.let { norm(it) } == norm(st.staff[staff].name)) tokens = tokens.drop(1)
        val days = st.dayCount
        if (tokens.size == days + 1 && tokens.last().isEmpty()) tokens = tokens.dropLast(1)
        if (tokens.size != days) return RowRead.Bad("日数が合いません（読めた ${tokens.size} 個・必要 ${days} 個）")
        val byKigou = HashMap<String, Int>()
        st.shifts.forEachIndexed { k, s -> byKigou.putIfAbsent(norm(s.kigou), k) }
        val cells = tokens.map { t ->
            val wish = t.any { it in marks }
            Cell(byKigou[norm(t.filterNot { it in marks })] ?: -1, wish)
        }
        if (cells.none { it.shift >= 0 }) return RowRead.Bad("シフト記号を読めませんでした")
        return RowRead.Ok(Row(staff, cells))
    }

    /** 勤務表 CSV（重ね合わせ）の形: 「氏名, 1 日目, 2 日目, …」。読めないセルは空欄＝今の値を残す。 */
    fun csv(st: MagiState, rows: List<Row>): String = rows.joinToString("") { r ->
        val name = st.staff[r.staff].name.let { if (it.any { c -> c == ',' || c == '"' || c == '\n' }) "\"" + it.replace("\"", "\"\"") + "\"" else it }
        (listOf(name) + r.cells.map { c -> st.shifts.getOrNull(c.shift)?.kigou.orEmpty() }).joinToString(",") + "\n"
    }

    fun wishes(rows: List<Row>): List<AiInput.WishDraft> = rows.flatMap { r ->
        r.cells.mapIndexedNotNull { j, c -> if (c.wish && c.shift >= 0) AiInput.WishDraft(r.staff, j, c.shift, "画像") else null }
    }

    /** 画像の年月と、今のデータの月と違うときの注意。 */
    private fun monthLine(st: MagiState, month: YearMonth?): String? {
        month ?: return null
        val now = runCatching { YearMonth.from(LocalDate.parse(st.startDate)) }.getOrNull()
        val text = "画像の年月: ${month.year}年${month.monthValue}月（1 日の曜日と日数から）"
        return if (now != null && now != month) "⚠ $text。今のデータは ${now.year}年${now.monthValue}月です（日の位置で取り込みます）" else text
    }

    /** 確認の行: 読めた人数とセル／読めないセル／取り込めない職員と理由。 */
    fun summary(st: MagiState, read: Read): List<String> {
        val unread = read.rows.sumOf { r -> r.cells.count { it.shift < 0 } }
        return listOfNotNull(
            "${read.rows.size}/${st.staff.size}名の行を読み取りました（${read.rows.sumOf { r -> r.cells.count { it.shift >= 0 } }}セル）",
            if (unread > 0) "読めないセル ${unread}個は取り込みません（今の値のまま）" else null,
            if (read.absent > 0) "${read.absent}名は画像に行がありません" else null,
            monthLine(st, read.month),
        ) + read.bad.map { (i, why) -> "${st.staff[i].name}さんは取り込みません — $why" }
    }
}
