package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.CpsatBridge
import com.magi.app.v6.WishConsult
import com.magi.app.v6.copy2D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [MagiViewModel] の「相談すると良くなる希望」の試算。形は MagiViewModelNeedTrial.kt と同じで、state・勤務表・Undo には書かない。

/** 試す希望。CP-SAT の無いビルドでは空＝カードを出さない。 */
internal fun MagiViewModel.wishConsultCells(): List<WishConsult.Cell> = state?.takeIf { CpsatBridge.available }?.let { WishConsult.cells(it) }.orEmpty()

internal fun MagiViewModel.startWishConsult() {
    val st = state ?: return
    val b = currentSchedule ?: return
    if (optimizeInFlight()) return
    val cells = wishConsultCells().ifEmpty { return }
    cancelWishTrial()
    cancelDayTrials()
    wishConsultJob?.cancel()
    val seq = ++wishConsultSeq
    val board = b.copy2D()
    val ctx = MagiViewModel.TrialCtx(st, boardKey(b))
    wishConsultCtx = ctx
    wishConsultResult = WishConsultView(emptyList(), cells.size, running = true, stale = false, failed = false)
    _ui.update { it.copy(wishConsultBusy = true, wishConsultRev = it.wishConsultRev + 1) }
    logOp("I", "相談する希望の試算 開始（${cells.size}件）")
    wishConsultJob = viewModelScope.launch {
        try {
            val out = withContext(Dispatchers.Default) {
                val stop = { !isActive || seq != wishConsultSeq || !ctxMatches(ctx) }
                WishConsult.run(st, board, cells, WishConsult.threads(), WishConsult.cpsat(stop), stop) { rows ->
                    // 終わった順に別スレッドから届く＝多いほうを残す。
                    viewModelScope.launch {
                        if (seq == wishConsultSeq && rows.size > (wishConsultResult?.done ?: 0)) {
                            wishConsultResult = wishConsultResult?.copy(rows = rows)
                            _ui.update { it.copy(wishConsultRev = it.wishConsultRev + 1) }
                        }
                    }
                }
            }
            if (seq == wishConsultSeq) wishConsultResult = wishConsultResult?.let { v -> if (out == null) v.copy(failed = true) else v.copy(rows = out.rows, unsettled = out.unsettled) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logOp("W", "相談する希望の試算 失敗: ${e.javaClass.simpleName}: ${e.message}")
            if (seq == wishConsultSeq) wishConsultResult = wishConsultResult?.copy(failed = true)
        } finally {
            if (seq == wishConsultSeq) finishWishConsult()
        }
    }
}

private fun MagiViewModel.finishWishConsult() {
    wishConsultResult = wishConsultResult?.copy(running = false)
    wishConsultResult?.let { v ->
        logOp("I", "相談する希望の試算 終了 ${v.done}/${v.total}件 " + (if (v.unsettled) "（希望を外さない解き直しで良くなった＝比べない）" else "") +
            wishConsultGroups(v.rows).take(WISH_CONSULT_SHOW).joinToString { "${it.day + 1}日 ${opSy(it.best.cell.shift)} ${it.best.dropPercent}%・必須${it.best.hard}" })
    }
    _ui.update { it.copy(wishConsultBusy = false, wishConsultRev = it.wishConsultRev + 1) }
}

/** 計算だけ止める。試し終えた希望の結果は残す（正しさは読むときの照合が守る）。 */
internal fun MagiViewModel.cancelWishConsult() {
    if (!_ui.value.wishConsultBusy) return
    wishConsultJob?.cancel()
    ++wishConsultSeq
    finishWishConsult()
}

internal fun MagiViewModel.wishConsultView(): WishConsultView? = wishConsultResult?.let { if (ctxMatches(wishConsultCtx)) it else it.copy(stale = true) }
