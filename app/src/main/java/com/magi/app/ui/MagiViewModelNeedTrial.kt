package com.magi.app.ui

import androidx.lifecycle.viewModelScope
import com.magi.app.v6.CpsatBridge
import com.magi.app.v6.NeedTrial
import com.magi.app.v6.RestCapTrial
import com.magi.app.v6.UnifiedViolationChecker
import com.magi.app.v6.copy2D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [MagiViewModel] の「必要人数を減らすと良くなる日」の試算。形は MagiViewModelRestCap.kt と同じで、state・勤務表・Undo には書かない。

/** CP-SAT が使え、必要人数が 1 人以上のシフトがあるか。無ければカードを出さない。 */
internal fun MagiViewModel.needTrialReady(): Boolean {
    val st = state ?: return false
    return CpsatBridge.available && (st.shifts.map { it.need1 } + st.needDay1.values).any { (it.trim().toIntOrNull() ?: 0) >= 1 }
}

internal fun MagiViewModel.startNeedTrial() {
    val st = state ?: return
    val b = currentSchedule ?: return
    if (optimizeInFlight() || !needTrialReady()) return
    cancelWishTrial()
    cancelDayTrials()
    needTrialJob?.cancel()
    val seq = ++needTrialSeq
    val board = b.copy2D()
    val ctx = MagiViewModel.TrialCtx(st, boardKey(b))
    needTrialCtx = ctx
    needTrialResult = NeedTrialView(emptyList(), null, running = true, stale = false, failed = false)
    _ui.update { it.copy(needTrialBusy = true, needTrialRev = it.needTrialRev + 1) }
    logOp("I", "必要人数の試算 開始")
    needTrialJob = viewModelScope.launch {
        try {
            val spots = withContext(Dispatchers.Default) { NeedTrial.candidates(st, board) { !isActive } }
            if (seq != needTrialSeq) return@launch
            needTrialResult = needTrialResult?.copy(total = spots.size)
            _ui.update { it.copy(needTrialRev = it.needTrialRev + 1) }
            if (spots.isEmpty()) return@launch
            val before = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st, board) }
            val control = withContext(Dispatchers.Default) { RestCapTrial.control(st, board, RestCapTrial.cpsat { !isActive }) }
            if (seq == needTrialSeq && control != null && RestCapTrial.unsettled(before, control)) {
                needTrialResult = needTrialResult?.copy(unsettled = true)
                return@launch
            }
            for (s in spots) {
                // 途中で設定か勤務表が変わったら、残りは古い盤面の答えになる＝やめる。
                if (seq != needTrialSeq || !ctxMatches(ctx)) break
                val row = control?.let { c -> withContext(Dispatchers.Default) { NeedTrial.trySpot(st, board, s, c, RestCapTrial.cpsat { !isActive }) } }
                if (seq != needTrialSeq) break
                if (row == null) { needTrialResult = needTrialResult?.copy(failed = true); break }
                needTrialResult = needTrialResult?.let { it.copy(rows = it.rows + row) }
                _ui.update { it.copy(needTrialRev = it.needTrialRev + 1) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logOp("W", "必要人数の試算 失敗: ${e.javaClass.simpleName}: ${e.message}")
            if (seq == needTrialSeq) needTrialResult = needTrialResult?.copy(failed = true)
        } finally {
            if (seq == needTrialSeq) finishNeedTrial()
        }
    }
}

private fun MagiViewModel.finishNeedTrial() {
    needTrialResult = needTrialResult?.copy(running = false)
    needTrialResult?.let { v ->
        logOp("I", "必要人数の試算 終了 ${v.done}/${v.total ?: "-"}か所 " + (if (v.unsettled) "（設定を変えない解き直しで良くなった＝比べない）" else "") +
            v.rows.joinToString { "${it.spot.day + 1}日 ${opSy(it.spot.shift)} ${it.dropPercent}%・${it.before}→${it.after}人・必須${it.hard}" })
    }
    _ui.update { it.copy(needTrialBusy = false, needTrialRev = it.needTrialRev + 1) }
}

/** 計算だけ止める。試し終えた所の結果は残す（正しさは読むときの照合が守る）。 */
internal fun MagiViewModel.cancelNeedTrial() {
    if (!_ui.value.needTrialBusy) return
    needTrialJob?.cancel()
    ++needTrialSeq
    finishNeedTrial()
}

/** 今月タブの試算（休の上限・必要人数・相談する希望・指定シフト以外の日の最少・全員がそろう日・上限超過と下限割れ）を全部止める。同時には走らせない＝CPU を取り合うと差が読めない。 */
internal fun MagiViewModel.cancelDayTrials() {
    // 自動の試算が次の札を始めるときの後始末では、自動の試算そのものは止めない。
    if (!startingAutoTrial) autoTrialJob?.cancel()
    stopDayTrials()
}

/** 走っている試算の計算だけを止める（自動の試算の続きは止めない）。 */
internal fun MagiViewModel.stopDayTrials() {
    cancelRestCapTrial()
    cancelNeedTrial()
    cancelWishConsult()
    cancelFreeFloor()
    cancelAllHandsTrial()
    cancelRangeFixTrial()
}

internal fun MagiViewModel.needTrialView(): NeedTrialView? = needTrialResult?.let { if (ctxMatches(needTrialCtx)) it else it.copy(stale = true) }
