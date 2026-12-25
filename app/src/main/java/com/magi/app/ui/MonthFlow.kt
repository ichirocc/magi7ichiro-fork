package com.magi.app.ui

import com.magi.app.v6.SettingIssue
import com.magi.app.v6.fixItems

/** 下のタブの番号。直す（旧「分析」）は「今月」の中の「残っている問題」にある。 */
internal const val TAB_MONTH = 0
internal const val TAB_TABLE = 1
internal const val TAB_COND = 2
internal const val TAB_SET = 3
internal val TAB_LABELS = listOf("今月", "勤務表", "条件", "設定")

internal enum class FlowState { DONE, CHECK, NOW, LATER }

/** 今月の流れの 1 段。[note] はその段のいまの状態（短い 1 語）。 */
internal data class FlowStep(val label: String, val note: String, val state: FlowState)

internal const val FLOW_COND = "条件"
internal const val FLOW_MAKE = "つくる"
internal const val FLOW_FIX = "直す"
internal const val FLOW_SEND = "配る"
internal const val PROBLEMS_HEADING = "残っている問題"
internal const val DETAIL_HEADING = "くわしい診断"

/**
 * 今月の流れ（条件 → つくる → 直す → 配る）。いまの段は 1 つだけ: 作成中か結果が無ければ「つくる」、必須違反が残れば「直す」、0 件なら「配る」。
 * 条件に見直しが残っていれば、先へ進んでいても ✓ にしない。
 * [made] は自動作成の状態（[boardStatusLines] の 1 つ目）、[hard] は必須違反の語（[hardText]）、[csvSaved] は今の内容の勤務表 CSV を保存済みか。
 */
internal fun monthFlow(running: Boolean, hasResult: Boolean, hardCount: Long, hard: String, issues: Int, made: String, csvSaved: Boolean): List<FlowStep> {
    val now = when { running || !hasResult -> 1; hardCount > 0L -> 2; else -> 3 }
    fun state(i: Int) = when { i == now -> FlowState.NOW; i < now -> FlowState.DONE; else -> FlowState.LATER }
    return listOf(
        FlowStep(FLOW_COND, if (issues > 0) "見直し ${issues}件" else "見直しなし", if (issues > 0) FlowState.CHECK else state(0)),
        FlowStep(FLOW_MAKE, if (running) "作成中" else made, state(1)),
        FlowStep(FLOW_FIX, when { running || !hasResult -> "このあと"; hardCount > 0L -> "必須 $hard"; else -> "必須 0件" }, state(2)),
        FlowStep(FLOW_SEND, if (now == 3) (if (csvSaved) "保存済み" else "確認へ") else "このあと", state(3)),
    )
}

/** 設定の見直しの見出し。直す件数は流れの「条件 見直し N件」と同じ数え方で、上限0の案内は分けて言う。 */
internal fun settingIssuesTitle(issues: List<SettingIssue>): String {
    val fix = fixItems(issues).size
    val notes = issues.size - fix
    return "設定の見直し（${fix}件${if (notes > 0) "・上限0の案内 ${notes}件" else ""}）"
}

/** 上の札（結果が無いとき）。要調整の件数は単位が混ざって読めないので出さず、「くわしい診断」に任せる。 */
internal fun boardBadgeLabel(checked: Boolean, hard: Long, breakdown: Map<String, Int>): String =
    if (checked && hard > 0L) "必須違反 ${hardText(breakdown, hard)}" else "作成前"
