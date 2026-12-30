package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.AllHandsTrial
import com.magi.app.v6.CpsatBridge
import com.magi.app.v6.cachedProblem
import com.magi.app.v6.UnifiedViolationChecker
import com.magi.app.v6.copy2D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [MagiViewModel] の「全員がそろう日を増やすと」の試算。形は MagiViewModelRestCap.kt と同じ。勤務表を替えるのは［この表にする］だけ。

/** そろわない期間。ルールが無い・CP-SAT の無いビルドでは空＝カードを出さない。 */
internal fun MagiViewModel.allHandsGaps(): List<AllHandsTrial.Gap> {
    val st = state?.takeIf { it.consAllHands.isNotEmpty() && CpsatBridge.available } ?: return emptyList()
    val b = currentSchedule?.takeIf { s -> s.size == st.staffCount && s.all { it.size == st.dayCount } } ?: return emptyList()
    return AllHandsTrial.gaps(cachedProblem(st), b)
}

internal fun MagiViewModel.groupNames(): List<String> = state?.groups?.map { it.name }.orEmpty()

internal fun MagiViewModel.startAllHandsTrial() {
    val st = state ?: return
    val b = currentSchedule ?: return
    if (optimizeInFlight()) return
    val gaps = allHandsGaps().ifEmpty { return }
    cancelWishTrial()
    cancelDayTrials()
    allHandsJob?.cancel()
    val seq = ++allHandsSeq
    val board = b.copy2D()
    val ctx = MagiViewModel.TrialCtx(st, boardKey(b))
    allHandsCtx = ctx
    allHandsResult = AllHandsView(emptyList(), gaps.size, running = true, stale = false, failed = false)
    _ui.update { it.copy(allHandsBusy = true, allHandsRev = it.allHandsRev + 1) }
    logOp("I", "全員がそろう日の試算 開始（${gaps.size}か所）")
    allHandsJob = viewModelScope.launch {
        try {
            val p = cachedProblem(st)
            val before = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st, board) }
            for (g in gaps) {
                // 途中で設定か勤務表が変わったら、残りは古い盤面の答えになる＝やめる。
                if (seq != allHandsSeq || !ctxMatches(ctx)) break
                val row = withContext(Dispatchers.Default) { AllHandsTrial.tryGap(st, p, board, before, g, AllHandsTrial.cpsat { !isActive }) }
                if (seq != allHandsSeq) break
                if (row == null) { allHandsResult = allHandsResult?.copy(failed = true); break }
                allHandsResult = allHandsResult?.let { it.copy(rows = it.rows + row) }
                _ui.update { it.copy(allHandsRev = it.allHandsRev + 1) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logOp("W", "全員がそろう日の試算 失敗: ${e.javaClass.simpleName}: ${e.message}")
            if (seq == allHandsSeq) allHandsResult = allHandsResult?.copy(failed = true)
        } finally {
            if (seq == allHandsSeq) finishAllHandsTrial()
        }
    }
}

private fun MagiViewModel.finishAllHandsTrial() {
    allHandsResult = allHandsResult?.copy(running = false)
    allHandsResult?.let { v ->
        logOp("I", "全員がそろう日の試算 終了 ${v.done}/${v.total}か所 " + v.rows.joinToString { r ->
            "${r.gap.from + 1}-${r.gap.to + 1}日 " + (r.fix?.let { "${it.before.toLong()}→${it.after.toLong()}" } ?: "なし")
        })
    }
    _ui.update { it.copy(allHandsBusy = false, allHandsRev = it.allHandsRev + 1) }
}

/** 計算だけ止める。試し終えた所の結果は残す（正しさは読むときの照合が守る）。 */
internal fun MagiViewModel.cancelAllHandsTrial() {
    if (!_ui.value.allHandsBusy) return
    allHandsJob?.cancel()
    ++allHandsSeq
    finishAllHandsTrial()
}

internal fun MagiViewModel.allHandsView(): AllHandsView? = allHandsResult?.let { if (ctxMatches(allHandsCtx)) it else it.copy(stale = true) }

/** 試算の盤面を勤務表にする（元に戻せる）。試したあとで勤務表か設定が変わっていれば何もしない。 */
internal fun MagiViewModel.applyAllHands(row: AllHandsTrial.Row) {
    val st = state ?: return
    val fix = row.fix ?: return
    if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
    if (!ctxMatches(allHandsCtx)) { _ui.update { it.copy(message = REST_CAP_STALE, messageIsError = true) }; return }
    cancelDayTrials()
    replaceBoard(st, fix.board.copy2D(), "全員がそろう日（${allHandsRange(row.gap, st.startDate)}）")
}
