package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.RangeFixTrial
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

// [MagiViewModel] の「上限超過・下限割れを減らすと」の試算。形は MagiViewModelRestCap.kt と同じ。勤務表を替えるのは［この表にする］だけ。

/** 個人の上限・下限から外れている所。無い・CP-SAT の無いビルドでは空＝カードを出さない。 */
internal fun MagiViewModel.rangeFixSpots(): List<RangeFixTrial.Spot> {
    val st = state?.takeIf { it.staffRange.isNotEmpty() && CpsatBridge.available } ?: return emptyList()
    val b = currentSchedule?.takeIf { s -> s.size == st.staffCount && s.all { it.size == st.dayCount } } ?: return emptyList()
    return RangeFixTrial.spots(cachedProblem(st), b)
}

internal fun MagiViewModel.startRangeFixTrial() {
    val st = state ?: return
    val b = currentSchedule ?: return
    if (optimizeInFlight()) return
    val spots = rangeFixSpots().ifEmpty { return }
    cancelWishTrial()
    cancelDayTrials()
    rangeFixJob?.cancel()
    val seq = ++rangeFixSeq
    val board = b.copy2D()
    val ctx = MagiViewModel.TrialCtx(st, boardKey(b))
    rangeFixCtx = ctx
    rangeFixResult = RangeFixView(emptyList(), spots.size, running = true, stale = false, failed = false)
    _ui.update { it.copy(rangeFixBusy = true, rangeFixRev = it.rangeFixRev + 1) }
    logOp("I", "上限超過・下限割れの試算 開始（${spots.size}か所）")
    rangeFixJob = viewModelScope.launch {
        try {
            val p = cachedProblem(st)
            val before = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st, board) }
            for (s in spots) {
                // 途中で設定か勤務表が変わったら、残りは古い盤面の答えになる＝やめる。
                if (seq != rangeFixSeq || !ctxMatches(ctx)) break
                val row = withContext(Dispatchers.Default) { RangeFixTrial.trySpot(st, p, board, before, s, RangeFixTrial.cpsat { !isActive }) }
                if (seq != rangeFixSeq) break
                if (row == null) { rangeFixResult = rangeFixResult?.copy(failed = true); break }
                rangeFixResult = rangeFixResult?.let { it.copy(rows = it.rows + row) }
                _ui.update { it.copy(rangeFixRev = it.rangeFixRev + 1) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logOp("W", "上限超過・下限割れの試算 失敗: ${e.javaClass.simpleName}: ${e.message}")
            if (seq == rangeFixSeq) rangeFixResult = rangeFixResult?.copy(failed = true)
        } finally {
            if (seq == rangeFixSeq) finishRangeFixTrial()
        }
    }
}

private fun MagiViewModel.finishRangeFixTrial() {
    rangeFixResult = rangeFixResult?.copy(running = false)
    rangeFixResult?.let { v ->
        logOp("I", "上限超過・下限割れの試算 終了 ${v.done}/${v.total}か所 " + v.rows.joinToString { r ->
            "職員${r.spot.staff + 1}・シフト${r.spot.shift + 1} " + (r.fix?.let { "${it.before.toLong()}→${it.after.toLong()}" } ?: "なし")
        })
    }
    _ui.update { it.copy(rangeFixBusy = false, rangeFixRev = it.rangeFixRev + 1) }
}

/** 計算だけ止める。試し終えた所の結果は残す（正しさは読むときの照合が守る）。 */
internal fun MagiViewModel.cancelRangeFixTrial() {
    if (!_ui.value.rangeFixBusy) return
    rangeFixJob?.cancel()
    ++rangeFixSeq
    finishRangeFixTrial()
}

internal fun MagiViewModel.rangeFixView(): RangeFixView? = rangeFixResult?.let { if (ctxMatches(rangeFixCtx)) it else it.copy(stale = true) }

/** 試算の盤面を勤務表にする（元に戻せる）。試したあとで勤務表か設定が変わっていれば何もしない。 */
internal fun MagiViewModel.applyRangeFix(row: RangeFixTrial.Row) {
    val st = state ?: return
    val fix = row.fix ?: return
    if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
    if (!ctxMatches(rangeFixCtx)) { _ui.update { it.copy(message = REST_CAP_STALE, messageIsError = true) }; return }
    cancelDayTrials()
    replaceBoard(st, fix.board.copy2D(), "回数を減らした表（${rangeFixWho(row.spot, _ui.value.staffNames, _ui.value.shiftSymbols)}）")
}
