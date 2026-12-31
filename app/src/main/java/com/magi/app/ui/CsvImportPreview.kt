package com.magi.app.ui

import com.magi.app.v6.ScheduleRunResult

/** 勤務表 CSV（重ね合わせ）を反映する前の確認（ユーザー提示のスマホ設計案「読み込み内容を確認」）。 */
internal const val CSV_PREVIEW_TITLE = "この内容で取り込みますか？"
internal const val CSV_PREVIEW_PARTIAL_TITLE = "読める部分だけ取り込みますか？"
internal const val CSV_PREVIEW_CONFIRM = "取り込む"
internal const val CSV_PREVIEW_CANCEL = "取り込まない"

/** 画像（端末内 AI で読んだ勤務表）からの取込に付くもの: 勤務表と同じ確認・同じ元に戻すの段で入れる希望（鍵 "職員,日"）と、職員・グループ・記号の追加と変更 [base]（[changes]＝その説明）。 */
internal class ImageImport(val wishes: Map<String, Int>, val base: com.magi.app.v6.Ws1Result? = null, val changes: List<String> = emptyList())

/** 取込元の語（画面の文・ログ・元に戻すの段の名前）。 */
internal fun importWord(fromImage: Boolean): String = if (fromImage) "画像の取込" else "CSV取込"

/** 確認の行（3 点まで＝`CONFIRM_MAX_POINTS`）: 取り込む人数と変わるセル（画像の取込で職員・グループ・記号も変えるときは [changes] を続ける）／必須違反の前後／注意（あれば 1 行にまとめる）。[wishes]＝一緒に入れる希望の件数。[fromImage]＝画像は読んだ職員だけを取り込む（残りを氏名の不一致とは言わない）。[brokenAfter]＝引用符が閉じておらず、ここまでしか読めない行。 */
internal fun csvImportPreviewLines(res: ScheduleRunResult, total: Int, base: Array<IntArray>, hardNow: Int, wishes: Int = 0, fromImage: Boolean = false, brokenAfter: Int? = null, changes: List<String> = emptyList()): List<String> {
    val changed = base.indices.sumOf { i -> base[i].indices.count { j -> res.schedule.getOrNull(i)?.getOrNull(j)?.let { it != base[i][j] } == true } }
    val notes = listOfNotNull(brokenAfter?.let { com.magi.app.v6.CsvPartialImport.promptText(it) }, if (fromImage || brokenAfter != null) null else csvSkipNote(res, total)) + csvLostNotes(res, "取り込まない") + listOfNotNull(
        if (res.unknownCells > 0) "読めない記号 ${res.unknownCells}セル（${res.unknownSymbols.joinToString("・")}）は取り込まない" else null,
        if (res.headerDateMismatches > 0) "見出しの日付が今の期間と${res.headerDateMismatches}列ズレている（列の位置で取り込む）" else null,
        if (res.ambiguousNames.isNotEmpty()) "同じ名前の職員が複数いる${res.ambiguousNames.joinToString("・") { "${it}さん" }}の行は取り込まない" else null,
        if (res.duplicateRowNames.isNotEmpty()) "同じ職員の行が複数ある（後の行で上書き）: ${res.duplicateRowNames.joinToString("・")}" else null,
    )
    return listOfNotNull(
        "${res.matched}/${total}名の勤務を取り込みます（変わるセル ${changed}）" + (if (wishes > 0) "。希望も ${wishes}件入れます" else "") + changes.joinToString("") { "。$it" },
        "必須違反：$hardNow → ${res.report.hard}",
        notes.takeIf { it.isNotEmpty() }?.joinToString("／", prefix = "⚠ "),
    )
}

/** 行が無くて今の値のままになる職員の数。「氏名が合わず」と言うのは、当てる先の決まらない氏名の行が CSV にあるときだけ。 */
internal fun csvSkipNote(res: ScheduleRunResult, total: Int): String? = (total - res.matched - res.staffAfterBlank).takeIf { it > 0 }?.let {
    if (res.unlistedNames.isEmpty() && res.ambiguousNames.isEmpty()) "${it}名は CSV に行がなく、今の値のまま" else "${it}名は氏名が合わずスキップ"
}

/** CSV にあるのに取り込まない行と列（空行の後ろ・今のデータにいない人・期間の外）。[verb]＝確認の前は「取り込まない」、後は「取り込みませんでした」。 */
internal fun csvLostNotes(res: ScheduleRunResult, verb: String): List<String> = listOfNotNull(
    if (res.staffAfterBlank > 0) "CSV の${res.blankRow}行目が空行なので、その後ろの${res.staffAfterBlank}名は$verb" else null,
    if (res.unlistedNames.isNotEmpty()) "今のデータにいない${res.unlistedNames.take(5).joinToString("・") { "${it}さん" }}${if (res.unlistedNames.size > 5) " ほか${res.unlistedNames.size - 5}名" else ""}の行は$verb" else null,
    if (res.cellsBeyondPeriod > 0) "期間の最後の日より後ろの列（${res.cellsBeyondPeriod}セル）は$verb" else null,
)

/** 取込の完了の文の頭（人数まで）。 */
internal fun csvImportDoneHead(res: ScheduleRunResult, total: Int, fromImage: Boolean): String = "${importWord(fromImage)}完了: " + when {
    res.matched !in 1 until total -> "${res.matched}名を更新"
    fromImage -> "${res.matched}/${total}名を更新"
    else -> "${res.matched}/${total}名を更新" + csvSkipNote(res, total)?.let { "（$it）" }.orEmpty()
}

/** 勤務表と同じ段で入れる希望（鍵 "職員,日"）。取り込んだあとの勤務表 [board] と同じ値のマスだけ（取込が「希望と違う勤務」を作らない）。今の希望 [now] と同じものは数えない（件数は実際に変わる数）。 */
internal fun wishesOnBoard(wishes: Map<String, Int>, board: Array<IntArray>, now: Map<String, Int> = emptyMap()): Map<String, Int> = wishes.filter { (key, k) ->
    val ij = key.split(',').mapNotNull { it.toIntOrNull() }
    ij.size == 2 && board.getOrNull(ij[0])?.getOrNull(ij[1]) == k && now[key] != k
}
