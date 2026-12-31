package com.magi.app.ui

import com.magi.app.v6.AllHandsTrial
import com.magi.app.v6.MirrorKeys
import com.magi.app.v6.ObjectiveWeights
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** 全員がそろう日を増やす試算の表示。欄の意味は [RestCapView] と同じ。 */
internal data class AllHandsView(val rows: List<AllHandsTrial.Row>, val total: Int, val running: Boolean, val stale: Boolean, val failed: Boolean) {
    val done: Int get() = rows.size
}

internal const val ALL_HANDS_TITLE = "全員がそろう日を増やすと"
internal const val ALL_HANDS_FOOTER = "勤務表は自動では変えません。必須違反が増えるそろえ方は出しません。"
internal const val ALL_HANDS_APPLY = "この表にする"

internal fun allHandsIntro(gaps: List<AllHandsTrial.Gap>, groups: List<String>): String =
    gaps.map { it.group }.distinct().joinToString("・") { groups.getOrElse(it) { "?" } } +
        " がそろわない期間が ${gaps.size}つあります。1つずつそろえて組み直し、何が悪くなるかを調べます（最大で約${gaps.size * AllHandsTrial.PER_GAP_MS / 1000}秒）。"

internal fun allHandsProgress(v: AllHandsView): String = "試しています… ${v.done}/${v.total}"

private fun num(x: Double): String = String.format(Locale.US, "%,d", x.roundToLong())

internal fun allHandsRange(g: AllHandsTrial.Gap, startDate: String): String = DayText.range(startDate, g.from, g.to)

/** 行の見出し。グループが 2 つ以上あるときだけ名前を付け、1 日だけの期間は日を繰り返さない。 */
internal fun allHandsRowHead(r: AllHandsTrial.Row, startDate: String, groups: List<String>, named: Boolean): String =
    (if (named) groups.getOrElse(r.gap.group) { "?" } + " " else "") + (if (r.gap.from == r.gap.to) "" else allHandsRange(r.gap, startDate) + "：") +
        r.fix!!.days.joinToString("・") { DayText.full(startDate, it) } + " にそろう"

/** 要調整の重みの増減の 1 行（[RangeFixView] と共用）。 */
internal fun trialCostLine(before: Double, after: Double): String {
    val d = after - before
    if (d.roundToLong() == 0L) return "要調整の重みは変わらない"
    val pct = if (before > 0.0) "約${String.format(Locale.US, "%.1f", abs(d) / before * 100)}%" else ""
    return "要調整の重みが$pct${if (d > 0) "増える" else "減る"}（${if (d > 0) "+" else "−"}${num(abs(d))}）"
}

/** 増える違反を重みの大きい順に 2 つ。無ければ null（[RangeFixView] と共用）。 */
internal fun trialGrowLine(diff: Map<String, Int>): String? {
    val up = diff.filter { it.value > 0 }.entries.sortedByDescending { it.value * ObjectiveWeights.of(it.key) }.ifEmpty { return null }
    return up.take(2).joinToString("、", prefix = "増える：") { (k, n) -> "${breakdownLabels[k] ?: k} +$n" } + if (up.size > 2) " ほか" else ""
}

/** 行の 2 行目以降: 点の増減・増える違反（重みの大きい順に 2 つ）・残る不足・変わるマス。 */
internal fun allHandsRowDetail(f: AllHandsTrial.Fix): String {
    val hardDown = -f.diff.filterKeys { it in MirrorKeys.hard }.values.sum()
    val lines = mutableListOf(trialCostLine(f.before, f.after))
    if (hardDown > 0) lines.add(0, "必須違反が${hardDown}件減る")
    trialGrowLine(f.diff - "allHands")?.let { lines += it }
    (f.diff["allHands"] ?: 0).takeIf { it >= 0 }?.let { lines += "ほかの期間で、そろう日が減ります" }
    if (f.shortAfter > 0) lines += "この期間は、まだ ${f.shortAfter}日足りません"
    lines += "変わるマス ${f.changed}"
    return lines.joinToString("\n")
}

internal fun allHandsConfirmTitle(r: AllHandsTrial.Row, startDate: String): String = "${allHandsRange(r.gap, startDate)} をそろえますか？"

internal fun allHandsConfirmText(r: AllHandsTrial.Row, startDate: String, groups: List<String>): String {
    val f = r.fix!!
    return "${groups.getOrElse(r.gap.group) { "?" }} の全員が ${f.days.joinToString("・") { DayText.full(startDate, it) }} に出勤します。\n" +
        "要調整の重み ${num(f.before)}→${num(f.after)}\n変わるマス ${f.changed}\n「元に戻す」で取り消せます。"
}

/** 試し終えた（または止めた）あとのまとめ。言うことが無ければ null＝行が言う。 */
internal fun allHandsSummary(v: AllHandsView, startDate: String): String? {
    if (v.running || v.failed) return null
    if (v.done == 0) return "止めました。まだどこも試していません。"
    val none = v.rows.filter { it.fix == null }.takeIf { it.isNotEmpty() }?.joinToString("・", prefix = "そろえ方が見つからなかった期間：") { allHandsRange(it.gap, startDate) }
    val part = if (v.done < v.total) "途中で止めました（${v.total}つのうち ${v.done}つを試しました）。" else null
    return listOfNotNull(part, none).joinToString("\n").ifEmpty { null }
}
