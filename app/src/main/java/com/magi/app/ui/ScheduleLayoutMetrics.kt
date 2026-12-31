package com.magi.app.ui

import java.time.LocalDate

/** 勤務表タブの縦の寸法（dp）の単一の置き場。Composable と host テストが同じ定数を読む。表示のみ・採点不変。 */
internal object ScheduleLayoutMetrics {
    const val ROW_DP = 48
    const val DAY_HEADER_DP = 72
    /** この幅で 7 日が収まるなら名前の列を広いままにする。 */
    const val CELL_COMFORT_DP = 36
    /** これより狭いと 2 文字の記号が読めない（端末の幅 268dp 未満だけ）。 */
    const val CELL_MIN_DP = 28
    const val CELL_MAX_DP = 48

    /** 文字拡大 1.3× 超は行・日ヘッダの高さと、セルの幅の上限だけを広げる。セルの幅は 7 日が収まる幅のまま（記号も幅で止まる）。 */
    const val GROW_FROM_FONT_SCALE = 1.3f
    const val MAX_FONT_SCALE = 2.0f
    fun growth(fontScale: Float): Float = (fontScale.coerceIn(1f, MAX_FONT_SCALE) / GROW_FROM_FONT_SCALE).coerceAtLeast(1f)
    fun rowDp(fontScale: Float): Int = Math.round(ROW_DP * growth(fontScale))
    fun dayHeaderDp(fontScale: Float): Int = Math.round(DAY_HEADER_DP * growth(fontScale))
    fun cellMaxDp(fontScale: Float): Int = Math.round(CELL_MAX_DP * growth(fontScale))
    const val TOP_BAR_DP = 60
    const val NAV_BAR_DP = 80

    const val COMMAND_BUTTON_DP = 60
    const val COMMAND_BAR_PAD_V_DP = 10
    const val COMMAND_BAR_DP = COMMAND_BUTTON_DP + 2 * COMMAND_BAR_PAD_V_DP

    const val MERGED_BAR_PAD_V_DP = 2
    const val MERGED_BAR_DP = COMMAND_BUTTON_DP + 2 * MERGED_BAR_PAD_V_DP
    const val ICON_BUTTON_DP = 48

    const val OLD_SCHEDULE_NAV_BAR_DP = 60

    const val SHEET_PEEK_DP = 144

    private const val FILTER_BAR_DP = 120
    private const val SEARCH_BAR_DP = 72
    /** 要確認（絞り込み）・検索・凡例を並べた道具の 1 行。 */
    private const val TOOLS_ROW_DP = 48
    private const val SECTION_TITLE_DP = 32
    private const val OLD_HINT_DP = 28
    private const val CARD_PAD_DP = 16
    private const val GAP_DP = 20
    private const val SPACER_SMALL_DP = 4
    private const val SPACER_GRID_TOP_DP = 12
    private const val SPACER_BELOW_TITLE_DP = 8

    /** タブ本体の左右の余白。表はこの外まで広げ（画面の左端から右端まで）、左の分は名前の列の内側の余白にする。 */
    const val GRID_GUTTER_START_DP = 16
    /** 名前の列が 80dp で 7 日（読みやすいセルの幅）が収まる幅なら 80、収まらなければ 56（D4）。[availDp]＝表に使える幅（端末−左の余白）。 */
    fun gridNameDp(availDp: Float): Float = if (availDp - 80f >= CELL_COMFORT_DP * 7) 80f else 56f
    /** セルの幅＝(使える幅−名前の列)/7＝1 週間がいつも収まる。最大で止め、広い端末はより多くの日が見える。 */
    fun gridCellDp(availDp: Float, cellMaxDp: Float): Float =
        ((availDp - gridNameDp(availDp)) / 7f).coerceIn(CELL_MIN_DP.toFloat(), cellMaxDp)

    /** タブ本体の縦スクロールが先頭のとき、日ヘッダの上にあるもの。after＝道具の 1 行（画面名と必須の数は上部バー）、
     *  before＝旧フィルタ＋検索の 2 枚と旧タイトル/ヒント（3.481.0 前。3.481.0〜3.647.0 の 2 枚構成は 264）。 */
    fun bodyAboveAtTop(after: Boolean): Int {
        if (after) return SPACER_SMALL_DP + GAP_DP + TOOLS_ROW_DP + GAP_DP + SPACER_GRID_TOP_DP
        return SPACER_SMALL_DP + FILTER_BAR_DP + GAP_DP + SEARCH_BAR_DP + GAP_DP + CARD_PAD_DP + SPACER_GRID_TOP_DP +
            SECTION_TITLE_DP + SPACER_BELOW_TITLE_DP + OLD_HINT_DP + SPACER_BELOW_TITLE_DP
    }

    /** タブを開いた直後に表の上端へ寄せた状態（表の上の余白だけが残る。3.727.83 でカードの余白は無くなった）。 */
    fun bodyAboveAtEntryAfter(): Int = SPACER_GRID_TOP_DP

    fun bottomStackDp(after: Boolean, sheetOpen: Boolean, running: Boolean = false): Int = when {
        !after -> OLD_SCHEDULE_NAV_BAR_DP + COMMAND_BAR_DP + NAV_BAR_DP
        sheetOpen && !running -> NAV_BAR_DP
        else -> MERGED_BAR_DP + NAV_BAR_DP
    }

    /** 見えるセル行数＝floor((画面 − 上バー − 下の積み − 日ヘッダ − シート − 本文の上の余白) / 行の高さ)。行と日ヘッダは文字拡大に追従。 */
    fun visibleRows(usableHeightDp: Int, bottomStack: Int, sheetDp: Int, bodyAbove: Int, topBar: Int = TOP_BAR_DP, fontScale: Float = 1f): Int =
        ((usableHeightDp - topBar - bottomStack - dayHeaderDp(fontScale) - sheetDp - bodyAbove) / rowDp(fontScale)).coerceAtLeast(0)
}

/** 勤務表タブの下部バー。タブ・シート・最適化・違反巡回から 1 つに決まる（描画は MagiApp）。 */
internal enum class BottomBarMode { NONE, COMMAND, MERGED_WEEK, HIDDEN }

/**
 * 勤務表タブ以外＝従来の BottomCommandBar。勤務表タブ＝週送り・元に戻す・つくるを 1 本に統合。
 * シートを開いていて最適化中でなければバーごと隠す（シートが代わる）。実行中は「やめる」を必ず残す。
 * 違反の前後はバーに置かない（UI-S4、2026-10-28）＝問題は上部の札で開く一覧とシートの「次の違反 ▶」から。
 */
internal fun bottomBarMode(loaded: Boolean, scheduleTab: Boolean, sheetOpen: Boolean, busy: Boolean, empty: Boolean = false): BottomBarMode = when {
    !loaded -> BottomBarMode.NONE
    !scheduleTab && empty -> BottomBarMode.HIDDEN
    !scheduleTab -> BottomBarMode.COMMAND
    sheetOpen && !busy -> BottomBarMode.HIDDEN
    else -> BottomBarMode.MERGED_WEEK
}

/** タブを開いた（別タブ→勤務表）ときだけ、グリッドの上端へ縦スクロールする。シート・要確認一覧からの注目があれば各自の位置決めに任せる。 */
internal fun shouldScrollToGridTop(prevTab: Int, tab: Int, loaded: Boolean, sheetOpen: Boolean, focusPending: Boolean): Boolean =
    tab == 1 && prevTab != 1 && loaded && !sheetOpen && !focusPending

/**
 * [3.648.0] 横スクロールで実際に見えている日の範囲（0 始まり）。左端は最も近い列、列数はビューポートに収まる数
 * （端数は四捨五入＝px 丸めで 7 列が 6.98 列に見える誤差を吸収）、最後の日で止める。測れていなければ null。
 * 旧: 月曜区切りの週の範囲を出していたため、10/1(木) 始まりで 1〜7 日が見えているのに「10/1」「〜4」と読めた。
 */
internal fun visibleDayRange(scrollPx: Int, viewportPx: Int, cellWpx: Int, days: Int): IntRange? {
    if (cellWpx <= 0 || viewportPx <= 0 || days <= 0) return null
    val first = Math.round(scrollPx.toFloat() / cellWpx).coerceIn(0, days - 1)
    val cols = ((viewportPx + cellWpx / 2) / cellWpx).coerceAtLeast(1)
    return first..(first + cols - 1).coerceAtMost(days - 1)
}

/** 勤務表グリッド左上に出す日の範囲（2 行）。同じ月なら「10/1」「〜7」、月をまたぐなら「10/29」「〜11/4」。 */
internal fun weekRangeCaption(startDate: String, firstDay: Int, lastDay: Int): Pair<String, String>? = runCatching {
    val a = LocalDate.parse(startDate).plusDays(firstDay.toLong())
    val b = LocalDate.parse(startDate).plusDays(lastDay.toLong())
    "${a.monthValue}/${a.dayOfMonth}" to (if (a.monthValue == b.monthValue) "〜${b.dayOfMonth}" else "〜${b.monthValue}/${b.dayOfMonth}")
}.getOrNull()

/** 下部のタブの縮み（純関数）: 先頭では広げ、24px より大きく下へ送れば縮め、24px より大きく上へ戻せば広げる。小さな揺れでは変えない。 */
internal fun navCollapseNext(collapsed: Boolean, last: Int, now: Int): Boolean = when {
    now <= 0 -> false
    now - last > NAV_COLLAPSE_SLOP_PX -> true
    last - now > NAV_COLLAPSE_SLOP_PX -> false
    else -> collapsed
}

internal const val NAV_COLLAPSE_SLOP_PX = 24

/** 表の見出しを画面の上端（[stickyTopPx]、負＝測れない）へ留めるために下へずらす量（純関数）。本体の下端の手前で止める。 */
internal fun stickyHeadShift(stickyTopPx: Float, bodyTopPx: Float, bodyHpx: Float, headHpx: Float): Float =
    if (stickyTopPx >= 0f && bodyHpx > headHpx) (stickyTopPx - (bodyTopPx - headHpx)).coerceIn(0f, bodyHpx - headHpx) else 0f
