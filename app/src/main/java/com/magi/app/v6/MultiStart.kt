package com.magi.app.v6

import com.magi.app.model.MagiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 「おまかせ」の長い作成: 短い作成を [RUNS] 回以上して一番良い表を選び、残りの時間でその表だけを解き直す（[CpsatResolve.polish]）。
 * 1 回の長い探索は出来が乱数で大きくばらつくので、選ぶ回数を持つほうが良い（測定は docs/history の 3.727.179）。
 * 1 回目は元の表から、2 回目からはそれまでの一番良い表を少し崩した所から始め、探索の段ごとに停滞を見て早く次へ進む。空いた時間でもう 1 回つくる。
 */
object MultiStart {
    const val RUNS = 3
    /** これより短い時間は 1 回の作成のまま（1 回あたりの探索が足りなくなる）。 */
    const val MIN_SEC = 211
    /** 早く終わった時間で足す回の、探索の最短の秒数と、回数の上限。31 秒は「違反集中→組み替え」になる最短。 */
    const val MIN_EXTRA_SEC = 31
    private const val MAX_RUNS = 12
    /** 探索の 1 段の停滞とみなす長さ（[EngineConfig.phaseStallMs]）。測定は docs/history の 3.727.188。 */
    const val PHASE_STALL_MS = 4_000L
    /** 2 回目からは、それまでの一番良い表のこの割合のマスを崩した表から始める（毎回元の表から始めるより良い。測定は同じ所）。 */
    const val KICK_PERCENT = 15

    /** 1 回目（[from] が null）は停滞で切り上げない。早く切り上げると、2 回目からの出発点になる表が悪くなる（測定は docs/history の 3.727.189）。 */
    internal fun stallMs(from: Array<IntArray>?): Long = if (from == null) 0L else PHASE_STALL_MS

    /** 1 回あたりの探索の秒数。全体（制限時間＋後処理＋玉突き）の 8 割を [RUNS] 回で分け、2 割を最後の解き直しに残す。解き直しが使えないときは全部を回に使う。 */
    fun searchSec(seconds: Int, polish: Boolean): Int {
        val reserve = POST_RESERVE_SEC + CHAIN_RESERVE_SEC
        val all = seconds + reserve
        return (if (polish) all * 4 / 5 else all) / RUNS - reserve
    }

    /** [once]（秒・種・始める表（null＝元の表）・進みの知らせ）を [RUNS] 回以上。知らせる採点はそれまでの最良より悪くしない。 */
    internal suspend fun run(
        state: MagiState, seconds: Int, seed: Long?, config: EngineConfig, label: V6FinalPort.AlgorithmLabel,
        onProgress: (String, ViolationReport?, Long, Long) -> Unit,
        once: suspend (Int, Long?, Array<IntArray>?, (String, ViolationReport?, Long, Long) -> Unit) -> V6FinalPort.ActionResult,
    ): V6FinalPort.ActionResult = withContext(Dispatchers.Default) {
        val startMs = EngineClock.nowMs()
        val endMs = startMs + (seconds + POST_RESERVE_SEC + CHAIN_RESERVE_SEC) * 1000L
        val canPolish = config.cpsatCohortPolish && CpsatBridge.available
        val results = ArrayList<V6FinalPort.ActionResult>()
        var best: V6FinalPort.ActionResult? = null
        val each = searchSec(seconds, canPolish)
        val runsEndMs = startMs + (each + POST_RESERVE_SEC + CHAIN_RESERVE_SEC) * 1000L * RUNS
        var n = 0
        while (n < MAX_RUNS) {
            // 早く終わった回があれば、残りに収まる長さでもう 1 回つくる（[EngineConfig.phaseStallMs]）。
            val sec = if (n < RUNS) each else minOf(each.toLong(), (runsEndMs - EngineClock.nowMs()) / 1000 - POST_RESERVE_SEC - CHAIN_RESERVE_SEC).toInt()
            if (n >= RUNS && (config.phaseStallMs <= 0L || sec < MIN_EXTRA_SEC)) break
            val kept = best
            val from = if (kept == null || KICK_PERCENT <= 0) null else
                DestroyRepairOperators.perturb(state, kept.schedule, java.util.Random((seed ?: startMs) + 1000L * n), KICK_PERCENT / 100.0)
            val r = once(sec, seed?.let { it + 1000L * n }, from) { phase, rep, iters, ms ->
                onProgress(phase, if (rep != null && kept != null && !betterReport(rep, kept.report)) kept.report else rep, iters, ms)
            }
            results += r
            if (kept == null || betterReport(r.report, kept.report)) { best = r; OptimizerRuntime.keepBest(r) }
            // 違反が無い、または証明された下限に届いた表は、もう一度つくっても良くならない。
            if (r.report.total == 0 || r.bound?.stoppedByGap == true) break
            n++
        }
        val chosen = best!!
        var toldMs = 0L
        val context = currentCoroutineContext()
        val polished = if (!canPolish) null else CpsatResolve.polish(state, cachedProblem(state), chosen.schedule, chosen.schedule, chosen.report,
            endMs - EngineClock.nowMs(), seed ?: startMs, onWait = {
                val now = EngineClock.nowMs()
                if (now - toldMs >= 1_000L) { toldMs = now; onProgress("$COHORT_PHASE 最大${(endMs - startMs) / 1000}秒", chosen.report, 0L, now - startMs) }
            }) { !context.isActive }
        context.ensureActive()
        merge(state, chosen, results, polished, seconds, EngineClock.nowMs() - startMs, label)
    }

    /** 選んだ回の結果に、全体の時間・ほかの回の表・最後の解き直しを反映する。 */
    private fun merge(state: MagiState, chosen: V6FinalPort.ActionResult, results: List<V6FinalPort.ActionResult>, polished: CpsatResolve.Polished?,
                      seconds: Int, totalMs: Long, label: V6FinalPort.AlgorithmLabel): V6FinalPort.ActionResult {
        val schedule = polished?.board ?: chosen.schedule
        val report = polished?.report ?: chosen.report
        val same = polished?.took != true
        val log = MirrorLog(tag = "何回かつくって選ぶ", message = results.withIndex().joinToString("／") { (n, r) ->
            "${n + 1}回目 必須${r.report.hard}・重み${r.report.weightedScore.toLong()}${if (r === chosen) "（採用）" else ""}"
        } + (polished?.let { "／最後の解き直し: ${it.line}" } ?: "") + "。以降の行は採用した回の記録")
        val logs = listOf(log) + chosen.logs
        val others = results.filter { it !== chosen }.sortedWith { a, b -> reportComparator.compare(a.report, b.report) }.map { it.schedule }
        return chosen.copy(
            schedule = schedule, report = report.copy(logs = logs), phase = "optimize:${label.tech}", logs = logs,
            post = chosen.post.takeIf { same },
            alternatives = (others + chosen.alternatives).filter { !it.contentDeepEquals(schedule) }.distinctBy { BoardKey(it) }.take(SeesawRelink.MAX_TRADEOFFS),
            stop = chosen.stop?.copy(usedSec = (totalMs / 1000).toInt(), budgetSec = seconds, remainingHard = report.hard),
            bound = chosen.bound?.let { b -> b.copy(adoptedWeighted = report.weightedScore,
                gap = if (report.hard.toLong() == b.hardBound) CpsatCoRun.gap(report.weightedScore, b.weightedBound) else null) },
            time = V6FinalPort.TimeSummary(totalMs, results.mapIndexed { n, r -> "${n + 1}回目" to (r.time?.totalMs ?: 0L) } +
                ("最後の解き直し" to (totalMs - results.sumOf { it.time?.totalMs ?: 0L }).coerceAtLeast(0L)),
                chosen.time?.postTop ?: emptyList(), overBudget = totalMs > (seconds + POST_RESERVE_SEC + CHAIN_RESERVE_SEC + 2) * 1000L),
            pinBlocks = chosen.pinBlocks.takeIf { same },
        )
    }
}
