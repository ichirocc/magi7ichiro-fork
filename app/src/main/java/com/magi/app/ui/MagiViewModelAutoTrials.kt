package com.magi.app.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.viewModelScope
import com.magi.app.v6.CpsatBridge
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// [MagiViewModel] の「つくり終わったあとの自動の試算」。今月タブの試算の札を、押さなくても上から順に計算しておく。
// 設定・希望・勤務表は変えない（各試算がそう作られている）。

private const val AUTO_TRIALS_TICK_MS = 500L
private const val AUTO_TRIALS_WAIT_MS = 1_500L

private class AutoTrial(val title: String, val ready: () -> Boolean, val start: () -> Unit, val job: () -> Job?)

private fun MagiViewModel.autoTrials(): List<AutoTrial> = listOf(
    AutoTrial(REST_CAP_TITLE, { restCapDays().isNotEmpty() && restShift() != null }, ::startRestCapTrial) { restCapJob },
    AutoTrial(NEED_TRIAL_TITLE, ::needTrialReady, ::startNeedTrial) { needTrialJob },
    AutoTrial(FREE_FLOOR_TITLE, { freeFloorReady(ui.value) }, ::startFreeFloor) { freeFloorJob },
    AutoTrial(ALL_HANDS_TITLE, { allHandsGaps().isNotEmpty() }, ::startAllHandsTrial) { allHandsJob },
    // 「上限超過・下限割れを減らすと」は 1 回で持ち時間のほとんどを使うので入れない。
    // 件数が多く長いので最後。必須違反が残る間は札を出さない（WishConsultCard と同じ）。
    AutoTrial(WISH_CONSULT_TITLE, { ui.value.bestHard == 0L && wishConsultCells().isNotEmpty() }, ::startWishConsult) { wishConsultJob },
)

/** 作成が終わった直後に呼ぶ。必須違反の原因・代行・直し方の探索が先に走っていれば、終わってから始める（CPU を取り合うと試算の比べが狂う。代行は勤務表も替える）。 */
internal fun MagiViewModel.startAutoTrials() {
    autoTrialJob?.cancel()
    if (!CpsatBridge.available) return
    autoTrialJob = viewModelScope.launch {
        // 作成の後始末と、結果の表示をきっかけに始まる代行・直し方の探索を待つ。
        delay(AUTO_TRIALS_WAIT_MS)
        while (optimizeInFlight() || hardCauseJob?.isActive == true || agentJob?.isActive == true || fixJob?.isActive == true) delay(AUTO_TRIALS_TICK_MS)
        val ctx = MagiViewModel.TrialCtx(state ?: return@launch, boardKey(currentSchedule ?: return@launch))
        val t0 = System.currentTimeMillis()
        val ran = ArrayList<String>()
        var why: String? = null
        for (t in autoTrials()) {
            why = autoTrialsBlockNow(System.currentTimeMillis() - t0)
            if (why != null || !ctxMatches(ctx) || optimizeInFlight()) break
            if (!t.ready()) continue
            startingAutoTrial = true
            try { t.start() } finally { startingAutoTrial = false }
            ran += t.title
            while (isActive && t.job()?.isActive == true) {
                delay(AUTO_TRIALS_TICK_MS)
                why = autoTrialsBlockNow(System.currentTimeMillis() - t0)
                if (why != null) { stopDayTrials(); break }
            }
            if (why != null) break
        }
        if (ran.isNotEmpty() || why != null) logOp("I", autoTrialsLog((System.currentTimeMillis() - t0) / 1000, ran, why))
    }
}

private fun MagiViewModel.autoTrialsBlockNow(usedMs: Long): String? {
    val pm = getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager
    val hot = (pm?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_MODERATE
    return autoTrialsBlock(pm?.isPowerSaveMode == true, hot, appVisible, usedMs)
}
