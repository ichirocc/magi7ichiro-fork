// 最終盤面への組の解き直し（PolishGate.cpsatCohortPolish）の対比較（測定だけ）。下書きから製品の最適化（優先順位方式・SeesawRelink ON）を
// off/on の 2 腕で走らせ、最終の質とログの「組の解き直し」行を出す。args: files(csv) secs seeds(csv)
package probe.cohortbench

import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

fun main(args: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY
    PolishGate.seesawRelink = true
    val files = args[0].split(','); val secs = args[1].toInt(); val seeds = args[2].split(',').map { it.toLong() }
    fun line(r: ViolationReport) = "必須=${r.hard} 重み=${r.weightedScore.toLong()} c1=${r.breakdown["c1"] ?: 0} gap=${r.breakdown["gap"] ?: 0}"
    println("CpsatBridge.available=${CpsatBridge.available}")
    for (f in files) {
        val st = StateParser.parse(File(f).readText())!!
        val name = File(f).nameWithoutExtension
        val draft = SmartInitialScheduler.generate(st).schedule
        for (seed in seeds) for (arm in listOf("off", "on")) {
            PolishGate.cpsatCohortPolish = arm == "on"
            val t0 = System.currentTimeMillis()
            val res = runBlocking { V6FinalPort.handleOptimize(st, draft.map { it.copyOf() }.toTypedArray(), secondsRaw = secs, workers = 4, allowImpossible = true, softPolish = true, seed = 1000L + seed) }
            val log = res.logs.firstOrNull { it.message.startsWith("組の解き直し") }?.message ?: "-"
            println("FINAL $name seed$seed $arm ${line(res.report)} ${System.currentTimeMillis() - t0}ms | $log")
        }
        PolishGate.cpsatCohortPolish = false
    }
}
