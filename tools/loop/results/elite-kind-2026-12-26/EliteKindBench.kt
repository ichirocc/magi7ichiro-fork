package probe.elitekind
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
/** 3 回の短い作成（MultiStart の 300 秒と同じ 1 回の秒数）の表を見本に、同じ最良の表を 3 つの形で同じ秒数だけ磨く。引数: データの場所 データ名 種 磨く秒 1回の秒（0＝製品どおり）。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a[3].toInt()
    val each = a[4].toInt().takeIf { it > 0 } ?: MultiStart.searchSec(300, true)
    val ctl = File(System.getenv("MAGI_ELITE_CTL"))
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    val p = Problem(st)
    check(CpsatBridge.available) { "no cpsat" }
    val input = st.schedule.map { it.toIntArray() }.toTypedArray()
    val rs = (0 until MultiStart.RUNS).map { n ->
        ctl.delete()
        runBlocking { V6FinalPort.handleOptimize(st, input.map { it.copyOf() }.toTypedArray(), secondsRaw = each, workers = 4, allowImpossible = true, softPolish = true, seed = seed * 100_000L + 1000L * n) }
            .also { println("RUN,$fx,$seed,$n,${it.report.hard},${it.report.weightedScore.toLong()}") }
    }
    var best = rs[0]; for (r in rs) if (betterReport(r.report, best.report)) best = r
    val others = rs.filter { it !== best }.map { it.schedule }
    println("DIFF,$fx,$seed," + others.joinToString(",") { o -> o.indices.sumOf { i -> o[i].indices.count { j -> o[i][j] != best.schedule[i][j] } }.toString() } + ",${p.S * p.T}")
    for (rep in 0 until 2) for (x in 0 until 3) {
        val mode = ((x + rep + seed) % 3).toInt()
        ctl.writeText("$mode\n" + others.joinToString("\n") { o -> o.joinToString(" ") { it.joinToString(" ") } } + "\n")
        val o = CpsatResolve.polish(st, p, best.schedule, best.schedule, best.report, sec * 1000L, seed * 10 + rep) { false }!!
        println("ARM,$fx,$seed,$rep,$mode,${best.report.hard},${best.report.weightedScore.toLong()},${o.report.hard},${o.report.weightedScore.toLong()}")
        println("LINE $mode ${o.line}")
    }
}
