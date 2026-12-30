package com.magi.app.ui

import com.magi.app.v6.FreeDayFloor

/** 「指定シフト以外の日」が最少で何日残るかの表示。[now]＝調べた勤務表の不足日数、[span]＝最少（null＝まだ・分からなかった）、
 *  [stale]＝調べたあとで勤務表か設定が変わった、[stopped]＝途中で止めた。 */
internal data class FreeDayFloorView(
    val now: Int, val span: FreeDayFloor.Span?, val rows: List<FreeDayFloor.Row>, val running: Boolean, val stale: Boolean, val failed: Boolean, val stopped: Boolean = false,
)

internal const val FREE_FLOOR_TITLE = "「指定シフト以外の日」が残る理由"
internal const val FREE_FLOOR_FOOTER = "設定は自動では変えません。必須違反を増やさないときの日数です。"
internal const val FREE_FLOOR_START = "調べる"
internal const val FREE_FLOOR_RETRY = "もう一度調べる"
internal const val FREE_FLOOR_ROWS_HEAD = "1 つずつ無かったことにすると、最少は"
internal const val FREE_FLOOR_STALE = "勤務表か設定が変わりました。もう一度調べてください。"
internal const val FREE_FLOOR_STOPPED = "途中で止めました。"
internal const val FREE_FLOOR_FAILED = "計算できませんでした。もう一度お試しください。"

internal fun freeFloorSeconds(): Int = (FreeDayFloor.BASE_SEC + FreeDayFloor.CAUSE_SEC * FreeDayFloor.Kind.entries.size).toInt()

internal fun freeFloorIntro(now: Int): String =
    "このルールの不足が ${now}日 残っています。作り直せば減るのか、設定のほうに理由があるのかを調べます（最大で約${freeFloorSeconds()}秒）。"

internal fun freeFloorProgress(v: FreeDayFloorView): String = if (v.span == null) "最少の日数を調べています…" else "理由を調べています…"

internal fun freeFloorHead(now: Int, s: FreeDayFloor.Span): String = when {
    s.hi == 0 -> "0日 にできます"
    s.lo >= now -> "いまの ${now}日 が最少です"
    s.proven -> "最少でも ${s.lo}日 は残ります"
    else -> "最少は ${s.lo}〜${s.hi}日 の間です"
}

internal fun freeFloorDetail(now: Int, s: FreeDayFloor.Span): String = when {
    s.hi == 0 -> "いまの不足は ${now}日 です。設定ではなく、ほかの決まりとの釣り合いで残っています。0日 にすると、ほかの要調整が重くなることがあります。"
    s.lo >= now -> "作り直しても減りません。減らすには、設定の見直しが要ります。"
    s.proven -> "いまの不足は ${now}日 です。作り直しても、減るのは多くて ${now - s.lo}日 です。"
    else -> "いまの不足は ${now}日 です。最少が何日かは、時間内に決まりませんでした。"
}

internal fun freeFloorKind(k: FreeDayFloor.Kind): String = when (k) {
    FreeDayFloor.Kind.NEED -> "必要人数"
    FreeDayFloor.Kind.WISH -> "希望"
    FreeDayFloor.Kind.FORBIDDEN -> "禁止の並び"
    FreeDayFloor.Kind.FIXED_COUNT -> "個人の回数の固定"
}

/** 外すと、いまの最少より減ると分かった条件か。 */
internal fun freeFloorHelps(base: FreeDayFloor.Span, r: FreeDayFloor.Row): Boolean = r.span != null && r.span.hi < base.lo

internal fun freeFloorRowValue(base: FreeDayFloor.Span, r: FreeDayFloor.Row): String {
    val s = r.span
    return when {
        s != null && freeFloorHelps(base, r) -> if (s.proven) "${s.hi}日" else "${s.hi}日以下"
        s != null && base.proven && s.lo >= base.hi -> "変わらない"
        else -> "分かりませんでした"
    }
}

internal fun freeFloorLanding(k: FreeDayFloor.Kind): EditLanding = when (k) {
    FreeDayFloor.Kind.NEED -> EditLanding(scope = 2, section = "yr_ws1")   // 必要人数は①
    FreeDayFloor.Kind.WISH -> EditLanding(scope = 0, section = null)
    FreeDayFloor.Kind.FORBIDDEN -> EditLanding(scope = 2, section = "yr_cons")
    FreeDayFloor.Kind.FIXED_COUNT -> EditLanding(scope = 2, section = "yr_count")
}
