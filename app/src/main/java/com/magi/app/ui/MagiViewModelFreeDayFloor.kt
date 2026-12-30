package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.CpsatBridge
import com.magi.app.v6.FreeDayFloor
import com.magi.app.v6.copy2D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [MagiViewModel] の「指定シフト以外の日」が残る理由。形は MagiViewModelNeedTrial.kt と同じで、state・勤務表・Undo には書かない。

/** CP-SAT が使え、このルールの不足が残っているか。どちらかが無ければカードを出さない。 */
internal fun freeFloorReady(ui: UiState): Boolean = CpsatBridge.available && (ui.breakdown["freeDay"] ?: 0) > 0

internal fun MagiViewModel.startFreeFloor() {
    val st = state ?: return
    val b = currentSchedule ?: return
    if (optimizeInFlight()) return
    cancelWishTrial()
    cancelDayTrials()
    freeFloorJob?.cancel()
    val seq = ++freeFloorSeq
    val board = b.copy2D()
    val ctx = MagiViewModel.TrialCtx(st, boardKey(b))
    freeFloorCtx = ctx
    freeFloorResult = FreeDayFloorView(_ui.value.breakdown["freeDay"] ?: 0, null, emptyList(), running = true, stale = false, failed = false)
    _ui.update { it.copy(freeFloorBusy = true, freeFloorRev = it.freeFloorRev + 1) }
    logOp("I", "指定シフト以外の日の最少 開始")
    freeFloorJob = viewModelScope.launch {
        val scope = this
        try {
            val solver = FreeDayFloor.cpsat { !scope.isActive }
            val now = withContext(Dispatchers.Default) { FreeDayFloor.now(st, board) }
            val base = withContext(Dispatchers.Default) { FreeDayFloor.base(st, board, solver) }
            if (seq != freeFloorSeq) return@launch
            freeFloorResult = freeFloorResult?.copy(now = now, span = base?.span, failed = base == null)
            _ui.update { it.copy(freeFloorRev = it.freeFloorRev + 1) }
            if (base == null || base.span.hi == 0) return@launch
            for (k in FreeDayFloor.Kind.entries) {
                // 途中で設定か勤務表が変わったら、残りは古い盤面の答えになる＝やめる。
                if (seq != freeFloorSeq || !ctxMatches(ctx)) break
                val row = withContext(Dispatchers.Default) { FreeDayFloor.cause(st, board, base, k, solver) } ?: continue
                if (seq != freeFloorSeq) break
                freeFloorResult = freeFloorResult?.let { it.copy(rows = it.rows + row) }
                _ui.update { it.copy(freeFloorRev = it.freeFloorRev + 1) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logOp("W", "指定シフト以外の日の最少 失敗: ${e.javaClass.simpleName}: ${e.message}")
            if (seq == freeFloorSeq) freeFloorResult = freeFloorResult?.copy(failed = true)
        } finally {
            if (seq == freeFloorSeq) finishFreeFloor(stopped = false)
        }
    }
}

private fun MagiViewModel.finishFreeFloor(stopped: Boolean) {
    freeFloorResult = freeFloorResult?.copy(running = false, stopped = stopped)
    freeFloorResult?.let { v ->
        fun txt(s: FreeDayFloor.Span?) = s?.let { "${it.lo}〜${it.hi}日" } ?: "不明"
        logOp("I", "指定シフト以外の日の最少 終了 いま${v.now}日・最少${txt(v.span)} " + v.rows.joinToString { "${freeFloorKind(it.kind)}なし${txt(it.span)}" })
    }
    _ui.update { it.copy(freeFloorBusy = false, freeFloorRev = it.freeFloorRev + 1) }
}

/** 計算だけ止める。分かった分は残す（正しさは読むときの照合が守る）。 */
internal fun MagiViewModel.cancelFreeFloor() {
    if (!_ui.value.freeFloorBusy) return
    freeFloorJob?.cancel()
    ++freeFloorSeq
    finishFreeFloor(stopped = true)
}

internal fun MagiViewModel.freeFloorView(): FreeDayFloorView? = freeFloorResult?.let { if (ctxMatches(freeFloorCtx)) it else it.copy(stale = true) }
