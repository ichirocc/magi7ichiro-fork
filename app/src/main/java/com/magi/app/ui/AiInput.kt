package com.magi.app.ui

import com.magi.app.model.MagiState
import java.text.Normalizer

/**
 * 端末内の生成 AI（AICore の Gemini Nano）で、利用者が書いた文を希望・ルールに直す（3.727.141）。
 * AI には「1 行 1 件・縦棒区切り」の単純な形だけを書かせ、名前・記号・日付の照合と検査はここで決まった手順どおりに行う
 * （AI の出力は信用しない＝実在しない職員・シフト・日、範囲外の数は捨てて理由を返す。登録の前に必ず画面で確かめる）。
 * 最適化の計算には使わない（論文の評価で LLM は組合せの制約を守り切れず、1 回に秒単位かかる）。Android に依存しない＝ホストで試験できる。
 */
object AiInput {
    /** 端末内の窓（約 4,000 トークン）に収めるための入力の上限（文字数）。 */
    const val MAX_INPUT_CHARS = 1_200
    /** 要約に渡すログの上限（日本語は 1 文字 1 トークン以上になり得る＝指示と出力を足して窓に収まる量）。 */
    const val MAX_LOG_CHARS = 1_500

    data class WishDraft(val staff: Int, val day: Int, val shift: Int, val line: String)
    sealed interface RuleDraft {
        val line: String
        /** 禁止の並び（cons3n）。 */
        data class Forbidden(val kigou: List<String>, override val line: String) : RuleDraft
        /** 期間の制約（c1）: [days] 日の中に [kigou] を [min] 回以上。 */
        data class Period(val days: Int, val kigou: String, val min: Int, override val line: String) : RuleDraft
        /** 個人の回数の下限・上限（空欄＝その側は決めない）。 */
        data class StaffRange(val staff: Int, val shift: Int, val lo: String, val hi: String, override val line: String) : RuleDraft
    }
    data class Rejected(val line: String, val reason: String)
    data class Parsed<T>(val items: List<T>, val rejected: List<Rejected>)

    fun wishPrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表の希望を読み取る係です。次の文に書かれた希望を、1行に1件「職員名|日|シフト記号」の形だけで出力してください。")
        append("日は数字だけ（例: 3）。複数の日はそれぞれ1行にします。希望が読み取れなければ何も出力しません。説明や前置きは書かないでください。\n")
        append("職員: ").append(st.staff.joinToString(", ") { it.name }).append('\n')
        append("シフト記号（名前）: ").append(st.shifts.joinToString(", ") { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }).append('\n')
        append("期間: ").append(st.startDate).append("〜").append(st.endDate).append('\n')
        append("文: ").append(text.take(MAX_INPUT_CHARS)).append('\n')
    }

    fun rulePrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表のルールを読み取る係です。次の文に書かれたルールを、1行に1件、次の3つの形のどれかだけで出力してください。説明や前置きは書かないでください。\n")
        append("・並びの禁止（この順に続けて入れない）: 禁止|シフト記号|シフト記号（3日の並びなら記号を3つ）\n")
        append("・期間の最低回数（何日の中に何回以上）: 期間|日数|シフト記号|最低回数\n")
        append("・個人の回数（1か月の下限と上限。決めない側は空欄）: 回数|職員名|シフト記号|下限|上限\n")
        append("職員: ").append(st.staff.joinToString(", ") { it.name }).append('\n')
        append("シフト記号（名前）: ").append(st.shifts.joinToString(", ") { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }).append('\n')
        append("文: ").append(text.take(MAX_INPUT_CHARS)).append('\n')
    }

    /** 要約に渡す部分: ログの全文は窓に収まらないので、結果と原因を言う行だけを先頭から拾う。 */
    fun summarySource(log: String): String {
        val keys = listOf("状態:", "UnifiedCheck:", "必須の原因", "残存分析", "StopSummary", "設定ミス", "CoverageDiag", "ForbiddenDiag", "最適化 完了", "HF70")
        val picked = log.lines().map { it.trim() }.filter { l -> keys.any { l.contains(it) } }.distinct()
        val out = StringBuilder()
        for (l in picked) { if (out.length + l.length + 1 > MAX_LOG_CHARS) break; out.append(l).append('\n') }
        return out.toString()
    }

    fun summaryPrompt(log: String): String = buildString {
        append("次は看護師の勤務表を自動で作ったときの記録です。看護師長に向けて、結果と残った問題、次にすべきことを、")
        append("3〜5行の平易な日本語で要約してください。記録に無いことは書かないでください。\n")
        append(log.take(MAX_LOG_CHARS))
    }

    /** 音声認識へ「優先して聞き取る語」として渡す一覧（`RecognizerIntent.EXTRA_BIASING_STRINGS`、3.727.143）:
     *  職員のフルネーム・空白で区切った姓と名・シフトの記号と名前。重複を除き [MAX_VOCAB] 語まで（職員を先に）。 */
    fun vocabulary(st: MagiState): List<String> {
        val out = LinkedHashSet<String>()
        for (s in st.staff) {
            val n = s.name.trim()
            if (n.isEmpty()) continue
            out += n
            n.split(Regex("[\\s　]+")).filter { it.length >= 2 }.forEach { out += it }
        }
        for (sh in st.shifts) { if (sh.name.isNotBlank()) out += sh.name.trim(); if (sh.kigou.isNotBlank()) out += sh.kigou.trim() }
        return out.take(MAX_VOCAB)
    }
    const val MAX_VOCAB = 100

    /** 全角・半角と前後の空白・中黒の揺れを寄せる（照合用）。 */
    internal fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).replace(Regex("[\\s　・]"), "").lowercase()

    /** 職員名の照合: 完全一致 → 空白を除いて一致 → 部分一致が 1 人だけ。 */
    internal fun matchStaff(st: MagiState, raw: String): Int? {
        val q = norm(raw).removeSuffix("さん")
        if (q.isEmpty()) return null
        val names = st.staff.map { norm(it.name) }
        names.indexOf(q).takeIf { it >= 0 }?.let { return it }
        if (q.length < 2) return null   // 1 文字の部分一致は別人を拾いやすい
        val partial = names.indices.filter { names[it].contains(q) || q.contains(names[it]) }
        if (partial.isNotEmpty()) return partial.singleOrNull()
        // 音声入力の漢字違い（福澤→福沢など）: 3 文字以上で 1 文字違いが 1 人だけなら同じ人とみなす（確認画面で必ず見せる）
        if (q.length < 3) return null
        return names.indices.filter { names[it].length >= 3 && editDistanceAtMostOne(names[it], q) }.singleOrNull()
    }

    /** 置き換え・挿入・削除のどれか 1 回以内で同じになるか。 */
    internal fun editDistanceAtMostOne(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var diff = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++diff > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        return diff + (a.length - i) + (b.length - j) <= 1
    }

    /** シフトの照合: 記号 → 名前（全角・半角を寄せて）。 */
    internal fun matchShift(st: MagiState, raw: String): Int? {
        val q = norm(raw)
        if (q.isEmpty()) return null
        st.shifts.indexOfFirst { norm(it.kigou) == q }.takeIf { it >= 0 }?.let { return it }
        return st.shifts.indexOfFirst { it.name.isNotBlank() && norm(it.name) == q }.takeIf { it >= 0 }
    }

    /** 日: 「3」「3日」「12/3」「12月3日」（月は期間の月と合うときだけ）→ 0 始まり。 */
    internal fun matchDay(st: MagiState, raw: String): Int? {
        val s = Normalizer.normalize(raw, Normalizer.Form.NFKC).replace(Regex("\\(.*?\\)"), "").trim()   // 「12/24(木)」の曜日を外す
        val md = Regex("^(\\d{1,2})\\s*[/月]\\s*(\\d{1,2})\\s*日?$").find(s)
        val (month, day) = if (md != null) md.groupValues[1].toInt() to md.groupValues[2].toInt()
            else (Regex("^(\\d{1,2})\\s*日?$").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: return null).let { null to it }
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return null
        val t = st.dayCount
        for (j in 0 until t) {
            val d = start.plusDays(j.toLong())
            if (d.dayOfMonth == day && (month == null || d.monthValue == month)) return j
        }
        return null
    }

    private fun cells(line: String): List<String>? {
        val l = Normalizer.normalize(line, Normalizer.Form.NFKC).trim().trimStart('-', '*', '・', ' ')
        if (!l.contains('|')) return null
        return l.split('|').map { it.trim() }
    }

    fun parseWishes(st: MagiState, aiOutput: String): Parsed<WishDraft> {
        val ok = ArrayList<WishDraft>(); val bad = ArrayList<Rejected>()
        val seen = HashSet<Pair<Int, Int>>()
        for (line in aiOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val c = cells(line) ?: continue
            if (c.size < 3) { bad += Rejected(line, "形が違います"); continue }
            val i = matchStaff(st, c[0]) ?: run { bad += Rejected(line, "職員「${c[0]}」が見つかりません"); null } ?: continue
            val j = matchDay(st, c[1]) ?: run { bad += Rejected(line, "日「${c[1]}」が期間にありません"); null } ?: continue
            val k = matchShift(st, c[2]) ?: run { bad += Rejected(line, "シフト「${c[2]}」が見つかりません"); null } ?: continue
            if (!seen.add(i to j)) { bad += Rejected(line, "同じ人・同じ日の希望が重なっています"); continue }
            ok += WishDraft(i, j, k, line)
        }
        return Parsed(ok, bad)
    }

    fun parseRules(st: MagiState, aiOutput: String): Parsed<RuleDraft> {
        val ok = ArrayList<RuleDraft>(); val bad = ArrayList<Rejected>()
        for (line in aiOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val c = cells(line) ?: continue
            when (c[0]) {
                "禁止" -> {
                    val ks = c.drop(1).filter { it.isNotEmpty() }
                    if (ks.size !in 2..5) { bad += Rejected(line, "並びは 2〜5 日で書きます"); continue }
                    val idx = ks.map { matchShift(st, it) }
                    if (idx.any { it == null }) { bad += Rejected(line, "シフト「${ks[idx.indexOf(null)]}」が見つかりません"); continue }
                    ok += RuleDraft.Forbidden(idx.map { st.shifts[it!!].kigou }, line)
                }
                "期間" -> {
                    if (c.size < 4) { bad += Rejected(line, "形が違います"); continue }
                    val days = c[1].filter { it.isDigit() }.toIntOrNull()
                    val k = matchShift(st, c[2])
                    val min = c[3].filter { it.isDigit() }.toIntOrNull()
                    when {
                        days == null || days !in 1..st.dayCount -> bad += Rejected(line, "日数「${c[1]}」は 1〜${st.dayCount} で書きます")
                        k == null -> bad += Rejected(line, "シフト「${c[2]}」が見つかりません")
                        min == null || min !in 1..days -> bad += Rejected(line, "最低回数「${c[3]}」は 1〜$days で書きます")
                        else -> ok += RuleDraft.Period(days, st.shifts[k].kigou, min, line)
                    }
                }
                "回数" -> {
                    if (c.size < 5) { bad += Rejected(line, "形が違います"); continue }
                    val i = matchStaff(st, c[1])
                    val k = matchShift(st, c[2])
                    val loIn = c[3].filter { it.isDigit() }; val hiIn = c[4].filter { it.isDigit() }
                    if (i == null) { bad += Rejected(line, "職員「${c[1]}」が見つかりません"); continue }
                    if (k == null) { bad += Rejected(line, "シフト「${c[2]}」が見つかりません"); continue }
                    if (loIn.isEmpty() && hiIn.isEmpty()) { bad += Rejected(line, "下限か上限のどちらかを書きます"); continue }
                    // 書かなかった側は今の設定を残す（確認画面にも登録後の値を出す）
                    val (lo, hi) = mergeRange(st.staffRange["$i,$k"], loIn, hiIn)
                    when {
                        lo.toIntOrNull()?.let { it > st.dayCount } == true || hi.toIntOrNull()?.let { it > st.dayCount } == true ->
                            bad += Rejected(line, "回数は 0〜${st.dayCount} で書きます")
                        lo.toIntOrNull() != null && hi.toIntOrNull() != null && lo.toInt() > hi.toInt() ->
                            bad += Rejected(line, "下限が上限より大きくなります（今の設定 ${lo}〜${hi}）")
                        else -> ok += RuleDraft.StaffRange(i, k, lo, hi, line)
                    }
                }
                else -> bad += Rejected(line, "ルールの種類が分かりません")
            }
        }
        return Parsed(ok, bad)
    }

    /** 個人の回数を入れるときの値: 書かなかった側（空欄）は今の設定を残す（「上限だけ 3」で既存の下限を消さない）。 */
    fun mergeRange(existing: com.magi.app.model.Range?, lo: String, hi: String): Pair<String, String> =
        lo.ifEmpty { existing?.lo.orEmpty() } to hi.ifEmpty { existing?.hi.orEmpty() }

    /** 確認画面の 1 行（日本語）。 */
    fun describe(st: MagiState, w: WishDraft): String =
        "${st.staff[w.staff].name}　${DayText.full(st.startDate, w.day)}　${st.shifts[w.shift].kigou}"

    fun describe(st: MagiState, r: RuleDraft): String = when (r) {
        is RuleDraft.Forbidden -> "禁止の並び: ${r.kigou.joinToString("→")}"
        is RuleDraft.Period -> "期間の制約: ${r.days} 日の中に ${r.kigou} を ${r.min} 回以上"
        is RuleDraft.StaffRange -> "個人の回数: ${st.staff[r.staff].name} の ${st.shifts[r.shift].kigou} を ${r.lo.ifEmpty { "－" }}〜${r.hi.ifEmpty { "－" }} 回"
    }
}
