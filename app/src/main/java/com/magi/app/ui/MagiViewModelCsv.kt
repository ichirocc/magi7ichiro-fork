package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.csvAmbiguousText
import com.magi.app.v6.CsvPartialImport
import com.magi.app.v6.ScheduleRunResult
import com.magi.app.v6.ScheduleCsvBridge
import com.magi.app.v6.UnifiedViolationChecker
import com.magi.app.v6.copy2D
import com.magi.app.model.MagiState
import com.magi.app.model.MojibakeRepair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [MagiViewModel] の CSV 取込（勤務表の重ね合わせ・部分取込と反映前の確認）。本体から extension 関数として抽出（全面改修 P6e）。
//   盤面の差し替えは本体の commitCsvBoard、失敗時の巻き戻しは本体の rollbackBoardCommit（書き込みは本体だけ）。

fun MagiViewModel.importCsv(rawText: String) {
    // [3.404.0] 旧: 入口ガードが無く、`job = viewModelScope.launch` が走行中の最適化の参照を
    //   **キャンセルせずに上書き**していた＝その最適化は「やめる」で止められないゾンビになる
    //   （3.271.0 が generateSmartInitial で直したのと同型の取り残し）。
    if (runBlockedByInFlight("CSV取込")) return
    val st = state ?: return
    val sched = currentSchedule ?: return
    runCsvImport(st, sched) { parseCsv(st, sched, rawText) }
}

internal fun MagiViewModel.dropCsvImport() {
    csvImportPending = null
    if (_ui.value.csvImportPrompt != null) _ui.update { it.copy(csvImportPrompt = null, csvImportPartial = false) }
}

/** 確認の「取り込む」。指紋が作成時と同じときだけ、確認済みとして同じ結果を当てる。 */
fun MagiViewModel.confirmCsvImport() {
    val pending = csvImportPending ?: run { dropCsvImport(); return }
    dropCsvImport()
    if (pending.image != null) closeAiImage()
    if (runBlockedByInFlight(importWord(pending.image != null))) return
    val st = state; val sched = currentSchedule
    if (st == null || sched == null || stateKey(st) != pending.stateKey || boardKey(sched) != pending.boardKey) { notify(CsvPartialImport.STALE, "W"); return }
    runCsvImport(st, sched, confirmed = true, image = pending.image) { pending.parsed }
}

fun MagiViewModel.cancelCsvImport() {
    val had = csvImportPending != null
    dropCsvImport()
    aiImage.update { it?.copy(asking = false) }
    if (had) notify(CsvPartialImport.CANCELLED)
}


/** 読んだ勤務表。[brokenAfter]＝引用符が閉じておらず、この行までしか読めなかった（null＝全部読めた）。 */
internal class CsvParsed(val result: ScheduleRunResult, val brokenAfter: Int? = null)

/** 読んだ結果を返す。引用符が閉じていなくて読めた職員がいないときは、断りを画面に出して null。 */
internal suspend fun MagiViewModel.parseCsv(st: MagiState, sched: Array<IntArray>, rawText: String): CsvParsed? {
    val text = MojibakeRepair.repair(rawText)
    // [3.282.0] JSON 側(loadAsync)と同じ是正: BOM 除去だけの健全な CSV で誤警告しない。
    if (MojibakeRepair.wasDecoded(rawText, text)) logOp("W", "文字化け（二重エンコード）を自動修復してCSVを取り込みました。元のファイル自体は修復されません")
    when (val v = withContext(Dispatchers.Default) { CsvPartialImport.judge(text, st, sched) }) {
        is CsvPartialImport.Verdict.Ask -> return CsvParsed(v.result, v.endLine)
        CsvPartialImport.Verdict.NothingReadable -> {
            _ui.update { it.copy(messageIsError = true, running = false, message = "CSVを取り込めませんでした。${CsvPartialImport.NOTHING_READABLE}。引用符（\"）の閉じ忘れを直してから、もう一度取り込んでください") }
            logOp("W", "CSV取込 失敗: 引用符が閉じていなくて読めた職員の行がないため取込を中止しました")
            return null
        }
        CsvPartialImport.Verdict.WellFormed -> Unit
    }
    return CsvParsed(withContext(Dispatchers.Default) { ScheduleCsvBridge.parse(text, st, sched) })
}

/** 取込の適用本体。[produce] が null なら適用しない。[image]＝画像からの取込（文・ログ・元に戻すの段の名前を変え、希望を勤務表と同じ段で入れる＝[wishesOnBoard]）。 */
internal fun MagiViewModel.runCsvImport(
    st: MagiState, sched: Array<IntArray>, confirmed: Boolean = false, image: ImageImport? = null,
    produce: suspend () -> CsvParsed?,
) {
    val word = importWord(image != null)
    _ui.update { it.copy(messageIsError = false, running = true, message = "${word}中…") }
    // 取り込まずに終わったとき（確認待ち・氏名の不一致・中止・失敗）は盤面が変わらない＝始めに外す代行の記録を戻す
    val record = _ui.value.agentRecord; var applied = false
    val boardToken = beginBoardJob(MagiPhase.Importing)
    var pushedUndo = false
    var ui0 = _ui.value; var result0 = resultSchedule
    job = viewModelScope.launch {
        try {
            val parsed = produce() ?: return@launch
            // 画像の取込は、職員やグループを足したデータの上に重ねることがある（元に戻す先は今のデータのまま）
            val from = image?.base?.state ?: st; val board = image?.base?.schedule ?: sched
            val res0 = parsed.result; val partial = parsed.brokenAfter != null
            // 取込失敗の明示: 氏名が1件も一致しなければ適用せず、オペレーターに原因を表示する。
            if (res0.matched == 0) {
                val why = if (image != null) "画像から取り込める職員の行がありませんでした"
                else if (res0.ambiguousNames.isNotEmpty())
                    "CSVを取り込めませんでした。${csvAmbiguousText(res0.ambiguousNames)}。条件タブ＞職員管理とCSVの両方で名前を区別してから、もう一度取り込んでください"
                else
                    "CSVを取り込めませんでした。一致する職員名がありません。CSVの1列目の氏名と列の並び（氏名, 1日目, 2日目, …）を今のデータに合わせてから、もう一度取り込んでください"
                _ui.update { it.copy(messageIsError = true, running = false, message = why) }
                logOp("W", "$word 失敗: 職員名が0件一致のため取込を中止しました（氏名/列レイアウトを確認）")
                return@launch
            }
            // 一緒に入れる希望は取り込んだあとの勤務表と同じ値のマスだけ。検査は希望を入れた設定でやり直す（確認の「必須違反」と結果が同じ数になる）。
            val add = wishesOnBoard(image?.wishes.orEmpty(), res0.schedule, from.wishes)
            val next = if (add.isEmpty()) from else from.copy(wishes = from.wishes + add)
            val res = if (add.isEmpty()) res0 else withContext(Dispatchers.Default) {
                val rep = UnifiedViolationChecker.check(next, res0.schedule.copy2D())
                res0.copy(report = rep.copy(logs = res0.report.logs.take(1) + rep.logs))
            }
            // 反映の前に件数と注意（途中までしか読めないことを含む）を見せる。
            if (!confirmed) {
                val hardNow = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st, sched.copy2D()).hard }
                csvImportPending = MagiViewModel.CsvImportPending(parsed, stateKey(st), boardKey(sched), image)
                _ui.update { it.copy(running = false, messageIsError = false, message = null, csvImportPrompt = csvImportPreviewLines(res, from.staff.size, board, hardNow, add.size, image != null, parsed.brokenAfter, image?.changes.orEmpty()), csvImportPartial = partial) }
                logOp("I", "$word 確認待ち: ${res.matched}/${from.staff.size}名一致 必須=${res.report.hard}" + if (add.isNotEmpty()) " 希望 ${add.size}件" else "" +
                    (parsed.brokenAfter?.let { " 引用符が閉じていません（${it}行目まで）" }.orEmpty()))
                return@launch
            }
            ui0 = _ui.value; result0 = resultSchedule
            pushUndo(word)
            pushedUndo = true
            val pinsMoved = commitCsvBoard(next, board, res)
            // 希望は設定の変更。保存が設定ごと書き出すように、勤務表の差し替えと同じ所で印を立てる（立てないと保存は勤務表と手動固定だけを書き、希望が落ちる）。
            if (add.isNotEmpty() || image?.base != null) _ui.update { it.copy(structureEdited = true, editRev = it.editRev + 1) }
            val pinNote = if (pinsMoved > 0) "｜手動固定 ${pinsMoved} 件を取り込んだ値に合わせました" else ""
            val total = from.staff.size
            // [3.410.0/I-01] シフト一覧に無い記号は取り込めない。旧: 黙って読み飛ばしていたため、
            //   誤字や凡例漏れが「休のまま」「元のまま」として静かに混入した。件数と記号を必ず出す。
            // [3.413.0/I-08] 引用符が閉じないCSVは残りの行が丸ごと消える＝「氏名不一致でスキップ」と
            //   区別が付かず部分的な成功に見える。必ず名指しする。
            val quoteWarn = if (partial) CsvPartialImport.APPLIED_WARNING else ""
            val unk = if (res.unknownCells > 0)
                "｜読めない記号 ${res.unknownCells}セル(${res.unknownSymbols.joinToString("・")})は取り込めませんでした"
            else ""
            // [3.592.0] 実日付ヘッダが今の対象期間とズレたまま列位置で取り込んだ場合の警告。
            val dateWarn = if (res.headerDateMismatches > 0)
                "｜⚠ CSVヘッダの日付が今の期間と${res.headerDateMismatches}列ズレています（列の位置で取り込みました）" else ""
            val dupWarn = (if (res.ambiguousNames.isNotEmpty()) "｜⚠ ${csvAmbiguousText(res.ambiguousNames)}" else "") +
                (if (res.duplicateRowNames.isNotEmpty()) "｜⚠ 同じ職員の行が複数あり、後の行で上書きしました: ${res.duplicateRowNames.joinToString("・")}" else "")
            val lost = csvLostNotes(res, "取り込みませんでした")
            val wishNote = if (add.isNotEmpty()) "｜希望 ${add.size}件を入れました" else ""
            val msg = "${csvImportDoneHead(res, total, image != null)}｜必須=${res.report.hard} 合計=${res.report.total}$wishNote${lost.joinToString("") { "｜⚠ $it" }}$unk$quoteWarn$dateWarn$dupWarn$pinNote"
            pushReport(state ?: st, res.schedule, res.report) { it.copy(
                messageIsError = res.unknownCells > 0 || partial || res.headerDateMismatches > 0 || dupWarn.isNotEmpty() || lost.isNotEmpty(),
                running = false,
                hasResult = true,
                relaxedBoard = false, engineRan = false, ranBeforeEdit = false, keptPrevious = false,   // [3.475.0] CSV取込は手操作扱い
                message = msg,
            ) }
            applied = true
            dropPreDraft()
            if (res.matched in 1 until total && image == null) {
                logOp("W", "CSV取込 一部のみ反映: ${res.matched}/${total}名一致" + csvSkipNote(res, total)?.let { "（$it）" }.orEmpty())
            }
            if (lost.isNotEmpty()) logOp("W", "CSV取込 ${lost.joinToString(" / ")}")
            if (partial) logOp("W", "CSV取込 引用符が閉じていないため、読めた部分だけを取り込みました")
            if (res.unknownCells > 0) {
                logOp("W", "CSV取込 読めない記号 ${res.unknownCells}セル: ${res.unknownSymbols.joinToString("・")}（シフト一覧に無い記号）")
            }
            if (dupWarn.isNotEmpty()) logOp("W", "CSV取込 ${dupWarn.removePrefix("｜⚠ ").replace("｜⚠ ", " / ")}")
            logOp("I", "$word 完了 ${res.matched}名一致 必須=${res.report.hard} 合計=${res.report.total}" + if (add.isNotEmpty()) " 希望 ${add.size}件" else "")
        } catch (e: CancellationException) {
            // [3.592.0] pushUndo済み(=盤面を既に書き換え済み)なら取込前へロールバックする。旧: 診断
            //   (pushReport)の中止・例外を捕まえても内部盤面・自動保存は書き換えたままだった。
            if (pushedUndo) rollbackBoardCommit(st, sched, result0, ui0)
            _ui.update { it.copy(messageIsError = false, running = false, message = "${word}を中止しました") }   // [3.404.0]
            throw e
        } catch (e: Throwable) {
            if (pushedUndo) rollbackBoardCommit(st, sched, result0, ui0)
            val what = if (image != null) "画像を取り込めませんでした（${failureWords(e, FailureKind.LOAD)}）。もう一度お試しください"
                else "CSVを取り込めませんでした（${failureWords(e, FailureKind.LOAD)}）。ファイルの中身を確認して、もう一度お試しください"
            _ui.update { it.copy(running = false, message = what, messageIsError = true) }
        } finally {
            if (endBoardJob(boardToken) && !applied) _ui.update { it.copy(agentRecord = record) }
            // 確認まで進めなかったら、写真の選択の札を選んだまま出し直す
            if (csvImportPending == null) aiImage.update { s -> if (s?.asking == true) s.copy(asking = false, error = _ui.value.message) else s }
        }
    }
}
