package com.magi.app.v6

/**
 * 必須違反の原因（CP-SAT の互いに素な最小の組、[HardCauses]）を診断ログの 1 行ずつへ（3.727.73、S5）。
 * 1 行＝「この中の 1 件を緩めないと、その必須違反は消えない」の証明。日またぎの原因（前日の必要人数と禁止の並び）も名指しする。
 */
object HardCauseText {
    /** [staff]/[shift] は名前・記号、[day] は日付の表示、[seq] は禁止の並びの行の記号列。 */
    fun lines(
        cores: List<HardCauses.Core>,
        staff: (Int) -> String, shift: (Int) -> String, day: (Int) -> String, seq: (Int) -> String,
    ): List<String> = cores.mapIndexed { n, c ->
        val parts = c.causes.map { x ->
            when (x.kind) {
                HardCauses.Kind.WISH -> "希望 ${staff(x.staff)} ${day(x.day)}=${shift(x.shift)}"
                HardCauses.Kind.PIN -> "手動固定 ${staff(x.staff)} ${day(x.day)}=${shift(x.shift)}"
                HardCauses.Kind.NEED -> "必要人数 ${day(x.day)} ${shift(x.shift)} ${x.rule}人"
                HardCauses.Kind.FORBIDDEN_SEQ -> "禁止の並び ${seq(x.rule)}" + (if (x.day >= 0) " ${day(x.day)}〜" else "")
                HardCauses.Kind.OUTSIDE -> "担当外・拡張希望の禁止 ${staff(x.staff)}"
                HardCauses.Kind.DAY_CAP -> "上限0の日 ${day(x.day)} ${shift(x.shift)}"
            }
        }
        "#${n + 1}" + (if (c.minimal) "" else "（最小か未確認）") + ": " + parts.joinToString(" ・ ")
    }

    /** 札で押せる 1 件。[cause] から移り先（設定・勤務表のセル）を決める。 */
    data class Item(val text: String, val cause: HardCauses.Cause)
    /** 同じ種類の原因のまとまり。[label] は「希望」「必要人数」など。 */
    data class Group(val label: String, val items: List<Item>)

    /** 画面の札の 1 組（3.727.78）。[title] は何が成り立たないか、[groups] は種類ごとの原因、[note] は日またぎの説明。 */
    data class Block(val title: String, val groups: List<Group>, val minimal: Boolean, val note: String? = null) {
        /** 1 種類＝1 行の文（AI へ渡す要約が使う）。 */
        val lines: List<String> get() = groups.map { g -> g.label + ": " + g.items.joinToString(" ・ ") { it.text } } + listOfNotNull(note)
    }

    /**
     * 画面用。必要人数を含む組は、その件数がいちばん多い日（同数なら後の日）を見出しにし、ほかの日の必要人数は
     * 「別の日」として分ける＝日またぎの原因（前日の勤務と禁止の並び）が見出しの日と区別して読める。
     */
    fun blocks(
        cores: List<HardCauses.Core>,
        staff: (Int) -> String, shift: (Int) -> String, day: (Int) -> String, seq: (Int) -> String,
    ): List<Block> = cores.map { c ->
        fun of(kind: HardCauses.Kind) = c.causes.filter { it.kind == kind }
        val wishes = of(HardCauses.Kind.WISH); val pins = of(HardCauses.Kind.PIN); val needs = of(HardCauses.Kind.NEED)
        val seqs = of(HardCauses.Kind.FORBIDDEN_SEQ); val outside = of(HardCauses.Kind.OUTSIDE); val caps = of(HardCauses.Kind.DAY_CAP)
        val anchor = needs.groupingBy { it.day }.eachCount().entries.maxWithOrNull(compareBy({ it.value }, { it.key }))?.key
        val fixedStaff = (wishes + pins).map { it.staff }.distinct()
        val title = when {
            anchor != null -> "${day(anchor)} の必要人数を満たせない"
            fixedStaff.size == 1 -> "${staff(fixedStaff[0])}さんの希望・固定が両立しない"
            else -> "希望・固定が両立しない"
        }
        fun cell(x: HardCauses.Cause) = "${staff(x.staff)} ${day(x.day)}=${shift(x.shift)}"
        val (dayNeeds, otherNeeds) = needs.partition { it.day == anchor }
        fun group(label: String, list: List<HardCauses.Cause>, text: (HardCauses.Cause) -> String) =
            if (list.isEmpty()) null else Group(label, list.map { Item(text(it), it) })
        Block(title, listOfNotNull(
            group("希望", wishes, ::cell),
            group("手動固定", pins, ::cell),
            group("必要人数", dayNeeds) { "${shift(it.shift)} ${it.rule}人" },
            group("別の日の必要人数", otherNeeds) { "${day(it.day)} ${shift(it.shift)} ${it.rule}人" },
            group("禁止の並び", seqs) { seq(it.rule) + (if (it.day >= 0) "（${day(it.day)}〜）" else "") },
            group("担当外・拡張希望の禁止", outside) { staff(it.staff) },
            group("上限0の日（置かない）", caps) { "${day(it.day)} ${shift(it.shift)}" },
        ), c.minimal, HARD_CAUSE_CROSS_DAY_NOTE.takeIf { otherNeeds.isNotEmpty() && seqs.isNotEmpty() })
    }

    /** 札の「相談する希望」の 1 段。[text] は「1件を外すと、必須違反は 4件→2件」。 */
    data class WishStep(val text: String, val items: List<Item>)
    data class WishAdvice(val lead: String, val steps: List<WishStep>)

    /** 段が今の 1 つだけ（希望を外しても減らない）で、証明も無ければ null。 */
    fun wishAdvice(ladder: HardCauses.WishLadder, staff: (Int) -> String, shift: (Int) -> String, day: (Int) -> String): WishAdvice? {
        val now = ladder.rungs.first().hard
        val end = ladder.rungs.last().hard
        val steps = ladder.rungs.drop(1).map { r ->
            WishStep("${r.wishes.size}件を外すと、必須違反は ${now}件→${r.hard}件" + (if (r.capDays > 0) "（必要人数が 0人 の日にも置く）" else ""),
                r.wishes.sortedWith(compareBy({ it.day }, { it.staff })).map { Item("${staff(it.staff)} ${day(it.day)}=${shift(it.shift)}", it) })
        }
        return when {
            steps.isEmpty() -> if (ladder.complete && now > 0) WishAdvice(WISH_ADVICE_NONE, steps) else null
            ladder.complete && end > 0 -> WishAdvice("希望をどう外しても、必須違反は ${end}件 残ります。$WISH_ADVICE_NOTE", steps)
            else -> WishAdvice((if (ladder.complete) "" else WISH_ADVICE_PARTIAL) + WISH_ADVICE_NOTE, steps)
        }
    }
}

internal const val WISH_ADVICE_TITLE = "相談する希望の例"
internal const val WISH_ADVICE_NONE = "希望を外しても、必須違反は減りません。必要人数・手動固定・担当できるシフトなど、希望のほかの設定が関わっています。"
internal const val WISH_ADVICE_PARTIAL = "時間内に分かった所までです。相談する件数を増やすと、さらに減ることがあります。"
internal const val WISH_ADVICE_NOTE = "外す件数ごとに、必須違反がいちばん減る組を 1 つずつ出しています。同じだけ減る別の組もあり得ます。要調整の違反は増えることがあります。希望は自動では外しません。"
internal const val HARD_CAUSE_CARD_TITLE = "必須違反の原因"
internal const val HARD_CAUSE_CARD_LEAD = "どの組も、この中の 1 件を緩めないと必須違反が 1 件残ります（証明済み）。押すと、直す所へ移ります。"
internal const val HARD_CAUSE_NOT_MINIMAL = "この組は、もっと少ない原因に絞れるかを確かめきれていません。"
internal const val HARD_CAUSE_CROSS_DAY_NOTE = "別の日の勤務と禁止の並びのために、この日に入れる人が減っています。"
/** 札で最初に出す組の数。残りは「すべて表示」。 */
internal const val HARD_CAUSE_PREVIEW = 3
