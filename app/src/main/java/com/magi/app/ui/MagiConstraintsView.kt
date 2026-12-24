package com.magi.app.ui

import com.magi.app.model.MagiState

/** 族ひとつぶんの見出しと、表示用に整形した行。 */
internal data class ConstraintFamilyView(val key: String, val title: String, val rows: List<String>)

/** 1日人数の上下限を意味で圧縮して短く表す。見出しが「人数(上下限)」の文脈を担うので行は記号のみで足りる。 */
private fun boundLabel(l: String, u: String): String {
    val lo = l.ifBlank { null }; val hi = u.ifBlank { null }
    return when {
        lo != null && hi != null && lo == hi -> "ちょうど$lo"
        lo != null && hi != null -> "$lo〜$hi"
        lo != null -> "$lo 以上"
        hi != null -> "$hi 以下"
        else -> "制限なし"
    }
}

internal fun seqFamilyJp(family: String): String = when (family) {
    "cons3" -> "守るとよい並び"
    "cons3n" -> "禁止の並び"
    "cons3m" -> "推奨の並び"
    "cons3mn" -> "回避の並び"
    else -> family
}

/** 並びの正規化（先頭から最初の空白まで・最大5）。追加・変更・重複判定で同じ規則を使う。 */
internal fun normalizeSeq(pattern: List<String>): List<String> =
    pattern.map { it.trim() }.takeWhile { it.isNotEmpty() }.take(5)

/** 途中に空欄があるか（空欄の後ろに記号がある）。正規化で黙って切れる＝CSV 取込は同じ形を形式エラーで断る。 */
internal fun seqHasGap(pattern: List<String>): Boolean {
    val cells = pattern.map { it.trim() }
    val last = cells.indexOfLast { it.isNotEmpty() }
    return cells.take(last.coerceAtLeast(0)).any { it.isEmpty() }
}

/** 並び族の起点見出し。行は1行ずつ別に数える（同じ起点の行どうしを「どれか」で束ねない）。 */
internal fun seqStartHeading(family: String, first: String): String = when (family) {
    "cons3n" -> "【$first の次の日に禁止】"
    "cons3" -> "【$first の次の日に守るとよい】"
    "cons3m" -> "【$first の次の日に推奨】"
    "cons3mn" -> "【$first の次の日は避ける】"
    else -> "【$first の次の日】"
}

/** 記号1つだけの禁止の並び＝そのシフトを置いた日がすべて違反になる（エンジンの意味論どおり）。 */
internal fun singleForbiddenNote(kigou: String): String = "1つだけの禁止は、$kigou をどの日にも置けなくします"

/** ダイアログで確定できない理由（null＝確定可）。`Problem` が捨てる 0 以下・必ず違反になる値を断る。
 *  空欄は理由を出さない。[dayCount]=0（勤務表なし）は期間の上限を見ない。 */
internal fun cons1InputError(d1: String, d2: String, dayCount: Int): String? {
    val days = d1.trim().toIntOrNull(); val need = d2.trim().toIntOrNull()
    val maxDays = if (dayCount > 0) dayCount else Int.MAX_VALUE
    return when {
        days != null && days !in 1..maxDays -> if (dayCount > 0) "「何日間」は 1〜$dayCount で入れてください（勤務表は $dayCount 日です）" else "「何日間」は 1 以上で入れてください"
        need != null && need < 1 -> "「必要数」は 1 以上で入れてください"
        days != null && need != null && need > days -> "「必要数」は「何日間」以下にしてください（超えると必ず違反になります）"
        else -> null
    }
}

/** シフトの間隔の日数。かたまりどうしは必ず 2 日以上離れる（間に 1 日以上ある）ので、2 以下は必ず満たされて意味が無い。 */
internal fun consGapInputError(days: String, dayCount: Int = 0): String? =
    days.trim().toIntOrNull()?.let {
        when {
            it < 3 -> "日数は 3 以上で入れてください（2 以下はいつも満たされます）"
            dayCount in 1 until it -> "日数は 3〜$dayCount で入れてください（勤務表は $dayCount 日です）"
            else -> null
        }
    }

/** 指定シフト以外の日の入力。期間は [com.magi.app.v6.FreeDayRule.windows] で読めること、日数は 1 以上で最も長い期間の日数以下。 */
internal fun consFreeDayInputError(period: String, min: String, startDate: String, dayCount: Int): String? {
    if (period.isBlank()) return null
    val wins = com.magi.app.v6.FreeDayRule.windows(period, startDate, dayCount)
        ?: return "期間は「毎週」「第3週」「14-20」「12/14-12/20」をカンマで区切って入れてください"
    val n = min.trim().toIntOrNull() ?: return null
    val longest = wins.maxOf { it[1] - it[0] + 1 }
    return when {
        n < 1 -> "日数は 1 以上で入れてください"
        n > longest -> "日数は ${longest} 以下にしてください（いちばん長い期間が ${longest} 日です）"
        else -> null
    }
}

private const val EVERY_WEEK = "毎週"

private fun periodParts(period: String): List<String> =
    period.split(Regex("""[,、，\s]+""")).filter { it.isNotBlank() }
        .map { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFKC) }

private fun isWeekPart(part: String): Boolean = part == EVERY_WEEK || Regex("""第\d+週""").matches(part)

/** 期間の欄で押せる週（「毎週」と、勤務表にある「第N週」）。 */
internal fun periodWeekChoices(startDate: String, dayCount: Int): List<String> =
    listOf(EVERY_WEEK) + generateSequence(1) { it + 1 }.map { "第${it}週" }
        .takeWhile { com.magi.app.v6.FreeDayRule.windows(it, startDate, dayCount) != null }

internal fun periodHasWeek(period: String, week: String): Boolean = week in periodParts(period)

/** 週を押したとき。「毎週」と「第N週」は、あとから押したほうだけを残す。日の指定は残す。 */
internal fun periodToggleWeek(period: String, week: String): String {
    val parts = periodParts(period)
    val kept = when {
        week in parts -> parts - week
        week == EVERY_WEEK -> parts.filterNot(::isWeekPart) + week
        else -> parts - EVERY_WEEK + week
    }
    return kept.joinToString(",")
}

private fun dayPartWindow(part: String, startDate: String, dayCount: Int): IntArray? =
    if (isWeekPart(part)) null else com.magi.app.v6.FreeDayRule.windows(part, startDate, dayCount)?.singleOrNull()

/** 日の指定（「14」「14-20」）に入っている日（0 始まり）。週の指定は含めない。 */
internal fun periodPickedDays(period: String, startDate: String, dayCount: Int): Set<Int> =
    periodParts(period).mapNotNull { dayPartWindow(it, startDate, dayCount) }.flatMap { it[0]..it[1] }.toSet()

/** 日の書き方。同じ日付が 2 回ある長い期間の 2 回目は「月/日」。 */
private fun periodDayText(day: Int, startDate: String, dayCount: Int): String {
    val d = runCatching { java.time.LocalDate.parse(startDate).plusDays(day.toLong()) }.getOrNull() ?: return "${day + 1}"
    val short = "${d.dayOfMonth}"
    val first = com.magi.app.v6.FreeDayRule.windows(short, startDate, dayCount)?.first()?.get(0)
    return if (first == day) short else "${d.monthValue}/$short"
}

/**
 * 日（0 始まり）を押したとき。選んだ範囲の中の日＝その範囲を外す。直前に 1 日だけ選んでいて、あとの日を押す＝「始まり-終わり」にする。
 * ほかは 1 日を足す。「毎週」は最初から入っている値なので、日を選んだら外す（両方要るときは「毎週」をもう一度押す）。
 */
internal fun periodToggleDay(period: String, day: Int, startDate: String, dayCount: Int): String {
    val parts = periodParts(period)
    val kept = parts.filterNot { p -> dayPartWindow(p, startDate, dayCount)?.let { day in it[0]..it[1] } == true }
    if (kept.size < parts.size) return kept.joinToString(",")
    val text = periodDayText(day, startDate, dayCount)
    val last = parts.lastOrNull()?.let { dayPartWindow(it, startDate, dayCount) }
    if (last != null && last[0] == last[1] && last[0] < day) {
        return (parts.dropLast(1) + "${periodDayText(last[0], startDate, dayCount)}-$text").joinToString(",")
    }
    return (parts - EVERY_WEEK + text).joinToString(",")
}

/** 数の欄の −／＋。空欄からは [min]、範囲の外の値は [min]〜[max] へ寄せる。空欄に意味がある欄（[blankable]）は [min] からの − で空欄に戻る。 */
internal fun steppedNumber(value: String, delta: Int, min: Int, max: Int, blankable: Boolean): String {
    val n = value.trim().toIntOrNull() ?: return min.toString()
    if (blankable && delta < 0 && n <= min) return ""
    return (n + delta).coerceIn(min, maxOf(min, max)).toString()
}

internal fun cons2InputError(count: String, dayCount: Int = 0): String? =
    count.trim().toIntOrNull()?.let {
        when {
            it < 1 -> "合計は 1 以上で入れてください"
            dayCount in 1 until it -> "合計は 1〜$dayCount で入れてください（勤務表は $dayCount 日です）"
            else -> null
        }
    }

/** [backlog #42(h)⑥] 取込（CSV・JSON）で受理した行のうち、期間を超える期間の制約（何日間）と個人の合計。
 *  取込は断らず（データの互換）、エディタと同じ文言で警告だけ返す。 */
internal fun periodOverflowWarnings(st: MagiState): List<String> {
    val t = st.dayCount
    if (t <= 0) return emptyList()
    val out = ArrayList<String>()
    for (r in st.cons1) {
        val d = r.day1.trim().toIntOrNull() ?: continue
        if (d > t) out += "期間の制約「${d}日間に${r.shiftKigou} ${r.day2.trim()}回以上」：" + cons1InputError(r.day1, "", t)
    }
    for (r in st.cons2) {
        val err = cons2InputError(r.count, t) ?: continue
        if ((r.count.trim().toIntOrNull() ?: 0) > t) out += "個人の合計「${r.shiftKigou} ${r.count.trim()}回」：$err"
    }
    return out
}

/** 取込の完了メッセージの末尾（警告なしは空）。3 件まで並べ、残りは件数。 */
internal fun periodOverflowNote(st: MagiState): String {
    val w = periodOverflowWarnings(st)
    if (w.isEmpty()) return ""
    return "｜⚠ 期間を超える行が${w.size}件あります（取り込みましたが満たせません）: " + w.take(3).joinToString(" ／ ") + (if (w.size > 3) " ほか" else "")
}

/** グループ/スキルグループのレンジ: 両方空欄の行は評価されない（`Problem` が未解決行へ落とす）。 */
internal fun rangeBothBlank(l: String, u: String): Boolean = l.isBlank() && u.isBlank()

internal const val RANGE_BOTH_BLANK_HINT = "下限か上限のどちらかを入れてください"
internal const val DUPLICATE_ROW_HINT = "同じ条件がすでにあります。値を変えると確定できます"

/**
 * 制約エディタが描くのに要るものを、`MagiState` から一度だけ組み立てたもの。
 * Composable はこれと `onEvent` だけを受け取る＝画面から ViewModel への問い合わせを無くす。
 */
internal data class ConstraintsView(
    val families: List<ConstraintFamilyView> = emptyList(),
    val skillFamilies: List<ConstraintFamilyView> = emptyList(),
    val shiftKigou: List<String> = emptyList(),
    val groupKigou: List<String> = emptyList(),
    val skillGroupKigou: List<String> = emptyList(),
    /** 族 -> 各行の生値（編集ダイアログのプリフィル用。並びは追加ダイアログの入力順）。 */
    val rows: Map<String, List<List<String>>> = emptyMap(),
    /** 期間の日数（期間の制約の「何日間」の上限）。 */
    val dayCount: Int = 0,
    /** 期間の始まりの日（指定シフト以外の日の「第N週」「M/D」を読む）。 */
    val startDate: String = "",
) {
    fun rowValues(family: String, index: Int): List<String>? = rows[family]?.getOrNull(index)

    /** 並び以外の族で値がすべて同じ行があるか（05 と 5 は同じ）。同じ行が2本だと違反が2倍に数えられ、
     *  重みを変えずに優先度だけ変わる。既存の重複は消さない（入口で止めるだけ）。 */
    fun rowDuplicate(family: String, values: List<String>, excludeIndex: Int? = null): Boolean {
        fun norm(v: List<String>) = v.map { x -> x.trim().let { it.toIntOrNull()?.toString() ?: it } }
        val key = norm(values)
        return rows[family].orEmpty().withIndex().any { (idx, raw) -> idx != excludeIndex && norm(raw) == key }
    }

    /**
     * 同じ並びが既にあれば、その族の日本語名を返す。族をまたいで見る＝HARD の禁止と SOFT の回避へ
     * 同じ並びを二重掛けしても評価は禁止側が支配し回避側は無意味なので、入口で知らせる。
     * `excludeIndex` は変更時に自分自身を除く。
     */
    fun duplicateOf(family: String, pattern: List<String>, excludeIndex: Int? = null): String? {
        val key = normalizeSeq(pattern).joinToString("→")
        if (key.isBlank()) return null
        for (fam in listOf("cons3", "cons3n", "cons3m", "cons3mn")) {
            rows[fam]?.forEachIndexed { idx, raw ->
                if (!(fam == family && idx == excludeIndex) &&
                    normalizeSeq(raw).joinToString("→") == key
                ) return seqFamilyJp(fam)
            }
        }
        return null
    }
}

internal fun constraintsViewOf(st: MagiState?): ConstraintsView {
    if (st == null) return ConstraintsView()
    fun seq(p: List<String>) = p.filter { it.isNotBlank() }.joinToString(" → ").ifEmpty { "(空)" }
    return ConstraintsView(
        // 節タイトルは違反チップ(breakdownLabels)の語彙を正として一致させる
        //   （違反を見て設定を直しに来たとき同じ名前で見つかるように）。
        families = listOf(
            ConstraintFamilyView("cons1", "期間の制約（○日間で○回など）",
                st.cons1.map { "${it.shiftKigou}：${it.day1}日で${it.day2}回以上" }),
            ConstraintFamilyView("consGap", "シフトの間隔（次まで○日以上空ける）",
                st.consGap.map { "${it.shiftKigou}：次まで${it.days}日以上空ける" }),
            ConstraintFamilyView("cons2", "個人の合計（回数）",
                st.cons2.map { "${it.shiftKigou}：合計${it.count}回以上" }),
            ConstraintFamilyView("cons3", "守るとよい並び", st.cons3.map { seq(it.pattern) }),
            ConstraintFamilyView("cons3n", "禁止の並び", st.cons3n.map { seq(it.pattern) }),
            ConstraintFamilyView("cons3m", "推奨の並び", st.cons3m.map { seq(it.pattern) }),
            ConstraintFamilyView("cons3mn", "回避の並び", st.cons3mn.map { seq(it.pattern) }),
            ConstraintFamilyView("cons3w", "希望の前日に禁止（必ず守る）",
                st.cons3w.map { "${it.wishKigou} の希望の前日は ${it.prevKigou} 禁止" }),
            ConstraintFamilyView("cons41", "グループのレンジ（1日の人数の下限〜上限）",
                st.cons41.map { "${it.groupKigou}・${it.shiftKigou}：${boundLabel(it.l, it.u)}" }),
            ConstraintFamilyView("cons42", "グループペア禁止（同じ日に不可・できるだけ守る）",
                st.cons42.map { "${it.g1Kigou}の${it.s1Kigou} ✕ ${it.g2Kigou}の${it.s2Kigou}" }),
            ConstraintFamilyView("consFreeDay", "指定シフト以外の日（期間ごとに各職員○日以上）",
                st.consFreeDay.map { "${it.groupKigou}：${it.period}に ${it.shifts.joinToString("・")} 以外を${it.min}日以上" }),
            ConstraintFamilyView("consAllHands", "全員がそろう日（期間ごとにグループ全員が出勤する日を○日以上）",
                st.consAllHands.map { "${it.groupKigou}：${it.period}に全員が ${it.shifts.joinToString("・")} 以外の日を${it.days}日以上" }),
        ),
        skillFamilies = listOf(
            ConstraintFamilyView("cons41s", "スキルグループのレンジ（1日の人数の下限〜上限）",
                st.cons41s.map { "${it.groupKigou}・${it.shiftKigou}：${boundLabel(it.l, it.u)}" }),
            ConstraintFamilyView("cons42s", "スキルグループペア禁止（同じ日に不可・できるだけ守る）",
                st.cons42s.map { "${it.g1Kigou}の${it.s1Kigou} ✕ ${it.g2Kigou}の${it.s2Kigou}" }),
        ),
        shiftKigou = st.shifts.map { it.kigou },
        groupKigou = st.groups.map { it.kigou },
        skillGroupKigou = st.skillGroups.map { it.kigou },
        rows = mapOf(
            "cons1" to st.cons1.map { listOf(it.day1, it.shiftKigou, it.day2) },
            "cons2" to st.cons2.map { listOf(it.shiftKigou, it.count) },
            "cons3" to st.cons3.map { it.pattern },
            "cons3n" to st.cons3n.map { it.pattern },
            "cons3m" to st.cons3m.map { it.pattern },
            "cons3mn" to st.cons3mn.map { it.pattern },
            "cons3w" to st.cons3w.map { listOf(it.wishKigou, it.prevKigou) },
            "consGap" to st.consGap.map { listOf(it.shiftKigou, it.days) },
            "consFreeDay" to st.consFreeDay.map { listOf(it.groupKigou, it.shifts.joinToString("・"), it.period, it.min) },
            "consAllHands" to st.consAllHands.map { listOf(it.groupKigou, it.shifts.joinToString("・"), it.period, it.days) },
            "cons41" to st.cons41.map { listOf(it.groupKigou, it.shiftKigou, it.l, it.u) },
            "cons41s" to st.cons41s.map { listOf(it.groupKigou, it.shiftKigou, it.l, it.u) },
            "cons42" to st.cons42.map { listOf(it.g1Kigou, it.s1Kigou, it.g2Kigou, it.s2Kigou) },
            "cons42s" to st.cons42s.map { listOf(it.g1Kigou, it.s1Kigou, it.g2Kigou, it.s2Kigou) },
        ),
        dayCount = st.dayCount,
        startDate = st.startDate,
    )
}
