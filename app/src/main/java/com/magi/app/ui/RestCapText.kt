package com.magi.app.ui

import com.magi.app.v6.RestCapTrial

/** 休の上限を試した結果の表示。[unsettled]＝設定を変えなくてもまだ良くなる勤務表なので日ごとの比較をしなかった。[done]/[total]＝試し終えた日数、[running]＝試している最中、[stale]＝試したあとで勤務表か設定が変わった。 */
internal data class RestCapView(val rows: List<RestCapTrial.Row>, val total: Int, val running: Boolean, val stale: Boolean, val failed: Boolean, val unsettled: Boolean = false) {
    val done: Int get() = rows.size
}

internal const val REST_CAP_TITLE = "休の上限を増やすと良くなる日"
internal const val REST_CAP_FOOTER = "上限は自動では変えません。必須が増える日は「良くなる」に入れません。"
internal const val REST_CAP_STALE = "勤務表か設定が変わりました。もう一度試してください。"
internal const val REST_CAP_FAILED = "計算の途中で止まりました。もう一度お試しください。"
internal const val REST_CAP_UNSETTLED = "この勤務表は、設定を変えなくてもまだ良くなります。先に作り直してから試してください。"
internal const val REST_CAP_RETRY = "もう一度試す"
internal const val REST_CAP_EDIT = "この日の上限を見直す"

/** 押す前の説明。所要は対照の 1 回を足した秒数。 */
internal fun restCapIntro(days: Int): String =
    "休の上限が 0 人の日が ${days}日あります。1日ずつ上限を 1 人にして組み直し、良くなるかを調べます（約${restCapSeconds(days)}秒）。"

internal fun restCapSeconds(days: Int): Int = ((days + 1) * RestCapTrial.PER_DAY_MS / 1000).toInt()

internal fun restCapProgress(v: RestCapView): String = "試しています… ${v.done}/${v.total}日"

/** 良くなる日の 1 行目と 2 行目。人数は上限 1 人で組み直した盤面で実際に休む人の数（上限を超えることもある）。 */
internal fun restCapRowHead(r: RestCapTrial.Row, startDate: String): String = DayText.full(startDate, r.day) + "：" +
    if (r.hard < r.hardControl) "必須違反が減る" else "要調整の重みが約${r.dropPercent}%減る"

internal fun restCapRowPeople(r: RestCapTrial.Row): String = "この日に休む人 ${r.restBefore}人→${r.restAfter}人" +
    if (r.restAfter > 1) "（上限 1 人を超えます）" else ""

/** 試し終えた（または止めた）あとのまとめ。良くなる日があって最後まで試したときは null＝行が言う。 */
internal fun restCapSummary(v: RestCapView, startDate: String): String? {
    if (v.running || v.failed) return null
    if (v.unsettled) return REST_CAP_UNSETTLED
    val helps = v.rows.any { it.helps }
    val part = v.done < v.total
    return when {
        part && v.done == 0 -> "止めました。まだどの日も試していません。"
        part -> "途中で止めました（${v.total}日のうち ${v.done}日を試しました）。" + if (helps) "" else "試した日は、はっきりとは良くなりませんでした。"
        !helps -> "どの日も、上限を増やしてもはっきりとは良くなりませんでした。"
        else -> v.rows.filterNot { it.helps }.takeIf { it.isNotEmpty() }
            ?.joinToString("・", prefix = "はっきりとは良くならなかった日：") { DayText.short(startDate, it.day) }
    }
}
