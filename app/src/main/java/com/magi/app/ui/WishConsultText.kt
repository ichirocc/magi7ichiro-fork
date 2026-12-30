package com.magi.app.ui

import com.magi.app.v6.WishConsult

/** 希望を 1 件ずつ外して試した結果の表示。欄の意味は [RestCapView] と同じ。 */
internal data class WishConsultView(val rows: List<WishConsult.Row>, val total: Int, val running: Boolean, val stale: Boolean, val failed: Boolean, val unsettled: Boolean = false) {
    val done: Int get() = rows.size
}

internal const val WISH_CONSULT_TITLE = "相談すると良くなる希望"
internal const val WISH_CONSULT_FOOTER = "希望は自動では外しません。1人だけ相談したときの見込みで、作り直した結果とは違うことがあります。"
internal const val WISH_CONSULT_EDIT = "この日の希望を見直す"
internal const val WISH_CONSULT_SHOW = 5
internal const val WISH_CONSULT_NAMES = 4

/** 長くてかかる秒数（日ごとの比べる元と、希望 1 件ずつ）。 */
internal fun wishConsultSeconds(wishes: Int, days: Int, threads: Int): Int {
    fun rounds(n: Int) = (n + threads - 1) / threads
    return ((rounds(days) + rounds(wishes)) * WishConsult.PER_SOLVE_MS / 1000).toInt()
}

internal fun wishConsultIntro(wishes: Int, seconds: Int): String =
    "希望 ${wishes}件を1件ずつ外して前後${WishConsult.HALF}日を組み直し、勤務表が良くなるかを調べます（長くて約${seconds}秒）。"

internal fun wishConsultProgress(v: WishConsultView): String = "試しています… ${v.done}/${v.total}件"

/** 同じ日の希望をまとめた 1 行。[rows] は良くなる順。 */
internal data class WishConsultGroup(val day: Int, val rows: List<WishConsult.Row>) {
    val best: WishConsult.Row get() = rows.first()
}

private val bestFirst = compareBy<WishConsult.Row>({ it.hard - it.hardControl }, { -it.drop }, { it.cell.day }, { it.cell.staff })

/** はっきり良くなる希望だけを、良くなる順に。 */
internal fun wishConsultGroups(rows: List<WishConsult.Row>): List<WishConsultGroup> =
    rows.filter { it.helps }.sortedWith(bestFirst).groupBy { it.cell.day }.map { (d, r) -> WishConsultGroup(d, r) }

internal fun wishConsultHead(g: WishConsultGroup, startDate: String): String =
    "${DayText.full(startDate, g.day)}：" + if (g.best.hard < g.best.hardControl) "必須違反が減る" else "要調整の重みが約${g.best.dropPercent}%減る"

/** 相談する人。2 人以上いれば、そのうちの 1 人でよい。 */
internal fun wishConsultPeople(g: WishConsultGroup, names: List<String>, shifts: List<String>): String {
    fun who(r: WishConsult.Row) = "${names.getOrElse(r.cell.staff) { "?" }}さん「${shifts.getOrElse(r.cell.shift) { "?" }}」"
    if (g.rows.size == 1) return "相談する希望：${who(g.best)}"
    val shown = g.rows.take(WISH_CONSULT_NAMES).joinToString("・") { who(it) + if (it.hard < it.hardControl) "" else " ${it.dropPercent}%" }
    return "どれか1件を相談：$shown" + if (g.rows.size > WISH_CONSULT_NAMES) "・ほか${g.rows.size - WISH_CONSULT_NAMES}件" else ""
}

/** 試し終えた（または止めた）あとのまとめ。言うことが無ければ null＝行が言う。 */
internal fun wishConsultSummary(v: WishConsultView): String? {
    if (v.running || v.failed) return null
    if (v.unsettled) return REST_CAP_UNSETTLED
    val groups = wishConsultGroups(v.rows).size
    return when {
        v.done == 0 -> "止めました。まだどの希望も試していません。"
        v.done < v.total -> "途中で止めました（${v.total}件のうち ${v.done}件を試しました）。" + if (groups > 0) "" else "試した希望は、外してもはっきりとは良くなりませんでした。"
        groups == 0 -> "どの希望も、1件外すだけでははっきりとは良くなりませんでした。"
        groups > WISH_CONSULT_SHOW -> "ほかに${groups - WISH_CONSULT_SHOW}日あります。効き目の大きい順に${WISH_CONSULT_SHOW}日を出しています。"
        else -> null
    }
}
