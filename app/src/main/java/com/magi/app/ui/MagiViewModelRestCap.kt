package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.CpsatBridge
import com.magi.app.v6.RestCapTrial
import com.magi.app.v6.UnifiedViolationChecker
import com.magi.app.v6.copy2D
import com.magi.app.v6.restShiftIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [MagiViewModel] の「休の上限を増やすと良くなる日」の試算（Issue 575）。state・勤務表・Undo には書かない。

/** 試せる日（休の上限 0 の日）。CP-SAT の無いビルドでは空＝カードを出さない。 */
internal fun MagiViewModel.restCapDays(): List<Int> = state?.takeIf { CpsatBridge.available }?.let { RestCapTrial.days(it) }.orEmpty()

internal fun MagiViewModel.restShift(): Int? = state?.let { restShiftIndex(it) }

internal fun MagiViewModel.startRestCapTrial() {
    val st = state ?: return
    val b = currentSchedule ?: return
    if (optimizeInFlight()) return
    val days = restCapDays().ifEmpty { return }
    cancelWishTrial()
    cancelDayTrials()
    restCapJob?.cancel()
    val seq = ++restCapSeq
    val board = b.copy2D()
    val ctx = MagiViewModel.TrialCtx(st, boardKey(b))
    restCapCtx = ctx
    restCapResult = RestCapView(emptyList(), days.size, running = true, stale = false, failed = false)
    _ui.update { it.copy(restCapBusy = true, restCapRev = it.restCapRev + 1) }
    logOp("I", "休の上限の試算 開始（${days.size}日）")
    restCapJob = viewModelScope.launch {
        try {
            val before = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st, board) }
            val control = withContext(Dispatchers.Default) { RestCapTrial.control(st, board, RestCapTrial.cpsat { !isActive }) }
            if (seq == restCapSeq && control != null && RestCapTrial.unsettled(before, control)) {
                restCapResult = restCapResult?.copy(unsettled = true)
                return@launch
            }
            for (d in days) {
                // 途中で設定か勤務表が変わったら、残りは古い盤面の答えになる＝やめる。
                if (seq != restCapSeq || !ctxMatches(ctx)) break
                val row = control?.let { c -> withContext(Dispatchers.Default) { RestCapTrial.tryDay(st, board, d, c, RestCapTrial.cpsat { !isActive }) } }
                if (seq != restCapSeq) break
                if (row == null) { restCapResult = restCapResult?.copy(failed = true); break }
                restCapResult = restCapResult?.let { it.copy(rows = it.rows + row) }
                _ui.update { it.copy(restCapRev = it.restCapRev + 1) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logOp("W", "休の上限の試算 失敗: ${e.javaClass.simpleName}: ${e.message}")
            if (seq == restCapSeq) restCapResult = restCapResult?.copy(failed = true)
        } finally {
            if (seq == restCapSeq) finishRestCap()
        }
    }
}

private fun MagiViewModel.finishRestCap() {
    restCapResult = restCapResult?.copy(running = false)
    restCapResult?.let { v ->
        logOp("I", "休の上限の試算 終了 ${v.done}/${v.total}日 " + (if (v.unsettled) "（設定を変えない解き直しで良くなった＝比べない）" else "") + v.rows.joinToString { "${it.day + 1}日 ${it.dropPercent}%・休${it.restBefore}→${it.restAfter}・必須${it.hard}" })
    }
    _ui.update { it.copy(restCapBusy = false, restCapRev = it.restCapRev + 1) }
}

/** 計算だけ止める。試し終えた日の結果は残す（正しさは読むときの照合が守る）。 */
internal fun MagiViewModel.cancelRestCapTrial() {
    if (!_ui.value.restCapBusy) return
    restCapJob?.cancel()
    ++restCapSeq
    finishRestCap()
}

internal fun MagiViewModel.restCapView(): RestCapView? = restCapResult?.let { if (ctxMatches(restCapCtx)) it else it.copy(stale = true) }
