package com.magi.app.ui

import com.magi.app.v6.NeedTrial
import com.magi.app.v6.RestCapTrial

/** 必要人数を 1 人減らして試した結果の表示。欄の意味は [RestCapView] と同じ。[total] が null＝試す所をまだ選んでいる。 */
internal data class NeedTrialView(val rows: List<NeedTrial.Row>, val total: Int?, val running: Boolean, val stale: Boolean, val failed: Boolean, val unsettled: Boolean = false) {
    val done: Int get() = rows.size
}

internal const val NEED_TRIAL_TITLE = "必要人数を減らすと良くなる日"
internal const val NEED_TRIAL_FOOTER = "必要人数は自動では変えません。人数を減らしてよいかは、業務の都合で判断してください。"
internal const val NEED_TRIAL_EDIT = "この日の必要人数を見直す"
internal val NEED_TRIAL_INTRO = "人手がちょうどの日とシフトから、効きそうな所を最大 ${NeedTrial.MAX_SPOTS}か所選びます。1か所ずつ必要人数を 1 人減らして組み直し、良くなるかを調べます（最大で約${needTrialSeconds()}秒）。"

/** 対照の 1 回を足した秒数。 */
internal fun needTrialSeconds(): Int = ((NeedTrial.MAX_SPOTS + 1) * RestCapTrial.PER_DAY_MS / 1000).toInt()

internal fun needTrialProgress(v: NeedTrialView): String = if (v.total == null) "試す所を選んでいます…" else "試しています… ${v.done}/${v.total}か所"

private fun spotLabel(r: NeedTrial.Row, startDate: String, shifts: List<String>, full: Boolean): String =
    (if (full) DayText.full(startDate, r.spot.day) else DayText.short(startDate, r.spot.day)) + " " + shifts.getOrElse(r.spot.shift) { "?" }

internal fun needTrialRowHead(r: NeedTrial.Row, startDate: String, shifts: List<String>): String =
    spotLabel(r, startDate, shifts, full = true) + "：" + if (r.hard < r.hardControl) "必須違反が減る" else "要調整の重みが約${r.dropPercent}%減る"

/** 人数は、組み直した盤面でその日にそのシフトへ就く人の数。 */
internal fun needTrialRowPeople(r: NeedTrial.Row, shifts: List<String>): String =
    "この日の ${shifts.getOrElse(r.spot.shift) { "?" }} ${r.before}人→${r.after}人"

/** 試し終えた（または止めた）あとのまとめ。言うことが無ければ null＝行が言う。 */
internal fun needTrialSummary(v: NeedTrialView, startDate: String, shifts: List<String>): String? {
    if (v.running || v.failed) return null
    if (v.unsettled) return REST_CAP_UNSETTLED
    val total = v.total ?: return "止めました。まだどこも試していません。"
    val helps = v.rows.any { it.helps }
    return when {
        total == 0 -> "1 人減らすだけで良くなりそうな所は見つかりませんでした。"
        v.done == 0 -> "止めました。まだどこも試していません。"
        v.done < total -> "途中で止めました（${total}か所のうち ${v.done}か所を試しました）。" + if (helps) "" else "試した所は、はっきりとは良くなりませんでした。"
        !helps -> "試した${total}か所は、1 人減らしてもはっきりとは良くなりませんでした。"
        else -> v.rows.filterNot { it.helps }.takeIf { it.isNotEmpty() }
            ?.joinToString("・", prefix = "はっきりとは良くならなかった所：") { spotLabel(it, startDate, shifts, full = false) }
    }
}
