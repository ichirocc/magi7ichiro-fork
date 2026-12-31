package com.magi.app.ui

import com.magi.app.v6.RangeFixTrial

/** 上限超過・下限割れを減らす試算の表示。欄の意味は [RestCapView] と同じ。 */
internal data class RangeFixView(val rows: List<RangeFixTrial.Row>, val total: Int, val running: Boolean, val stale: Boolean, val failed: Boolean) {
    val done: Int get() = rows.size
}

internal const val RANGE_FIX_TITLE = "上限超過・下限割れを減らすと"
internal const val RANGE_FIX_FOOTER = "勤務表は自動では変えません。必須違反の件数が増える減らし方は出しません。出るのは時間内に見つけた中でいちばん軽い減らし方で、もっと軽いものが残っていることがあります。"
internal const val RANGE_FIX_APPLY = "この表にする"
/** 最初に出す行の数。残りは押すと出る。 */
internal const val RANGE_FIX_SHOW = 3

internal fun rangeFixIntro(n: Int): String =
    "回数が個人の上限・下限から外れている所が ${n}か所あります。1か所ずつ1回以上減らして組み直し、代わりに何が悪くなるかを調べます（最大で約${n * RangeFixTrial.PER_SPOT_MS / 1000}秒）。"

internal fun rangeFixProgress(v: RangeFixView): String = "試しています… ${v.done}/${v.total}か所"

/** 見つかった案を、必須違反が減るもの、要調整の重みが軽いものの順に。 */
internal fun rangeFixFound(v: RangeFixView): List<RangeFixTrial.Row> =
    v.rows.filter { it.fix != null }.sortedWith(compareBy({ -it.fix!!.hardDown }, { it.fix!!.after }))

internal fun rangeFixWho(s: RangeFixTrial.Spot, staff: List<String>, shifts: List<String>): String = "${staff.getOrElse(s.staff) { "?" }}さん ${shifts.getOrElse(s.shift) { "?" }}"

internal fun rangeFixHead(r: RangeFixTrial.Row, staff: List<String>, shifts: List<String>): String =
    "${rangeFixWho(r.spot, staff, shifts)}：${r.spot.count}回→${r.fix!!.count}回（${if (r.spot.over) "上限" else "下限"}${r.spot.bound}回）"

internal fun rangeFixDetail(f: RangeFixTrial.Fix): String = listOfNotNull(
    f.hardDown.takeIf { it > 0 }?.let { "必須違反が${it}件減る" }, trialCostLine(f.before, f.after), trialGrowLine(f.diff), "変わるマス ${f.changed}",
).joinToString("\n")

internal fun rangeFixConfirmTitle(r: RangeFixTrial.Row, staff: List<String>, shifts: List<String>): String =
    "${rangeFixWho(r.spot, staff, shifts)}を${r.fix!!.count}回にしますか？"

internal fun rangeFixConfirmText(f: RangeFixTrial.Fix): String = rangeFixDetail(f) + "\n「元に戻す」で取り消せます。"

/** 試し終えた（または止めた）あとのまとめ。言うことが無ければ null＝行が言う。 */
internal fun rangeFixSummary(v: RangeFixView, staff: List<String>, shifts: List<String>): String? {
    if (v.running || v.failed) return null
    if (v.done == 0) return "止めました。まだどこも試していません。"
    val part = if (v.done < v.total) "途中で止めました（${v.total}か所のうち ${v.done}か所を試しました）。" else null
    val none = v.rows.filter { it.fix == null }.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "減らし方が見つからなかった所：") { rangeFixWho(it.spot, staff, shifts) }
    return listOfNotNull(part, none).joinToString("\n").ifEmpty { null }
}
