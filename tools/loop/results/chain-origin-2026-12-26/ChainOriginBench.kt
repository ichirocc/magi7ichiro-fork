package probe.chainorigin
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
/** 3 回の短い作成（MultiStart の 300 秒と同じ 1 回の秒数）の一番良い表を、3 つの形（0＝今、1＝玉突きの起点が多い人の組から、2＝1＋起点のまわりの窓）で同じ秒数だけ磨く。引数: データの場所 データ名 種 磨く秒 1回の秒（0＝製品どおり）。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a[3].toInt()
    val each = a[4].toInt().takeIf { it > 0 } ?: MultiStart.searchSec(300, true)
    val ctl = File(System.getenv("MAGI_ORIGIN_CTL"))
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
    // 玉突きで直せずに残った起点（必須・期間の制約・ほかの順に、玉突きと同じ作り方で並べる）。
    val origins = ArrayList<C1EjectionChainPolish.SeedKey>()
    for ((o, skip) in listOf(C1EjectionChainPolish.Origin.HARD to false, C1EjectionChainPolish.Origin.C1 to false, C1EjectionChainPolish.Origin.SOFT to true))
        C1EjectionChainPolish.apply(st, best.schedule, C1EjectionChainPolish.Config(origin = o, skipC1Seeds = skip, maxMillis = Long.MAX_VALUE), indexOnly = { origins += it })
    val perFamily = origins.groupingBy { it.family }.eachCount()
    // 起点の数は族で大きく違う（期間の制約は窓の中の全マス）ので、族の違反の重みを起点の数で割って配る。必須は 1 件 200 とみる。
    fun weight(f: String) = maxOf(1, minOf(200, ObjectiveWeights.of(f).toInt()) * (best.report.breakdown[f] ?: 1) * 10 / perFamily.getValue(f))
    println("SEEDS,$fx,$seed,${origins.size}," + perFamily)
    for (rep in 0 until 2) for (x in 0 until 3) {
        val mode = ((x + rep + seed) % 3).toInt()
        ctl.writeText("$mode ${origins.size}\n" + origins.joinToString("\n") { "${it.i} ${it.j} ${weight(it.family)}" } + "\n")
        val o = CpsatResolve.polish(st, p, best.schedule, best.schedule, best.report, sec * 1000L, seed * 10 + rep) { false }!!
        println("ARM,$fx,$seed,$rep,$mode,${best.report.hard},${best.report.weightedScore.toLong()},${o.report.hard},${o.report.weightedScore.toLong()}")
        println("LINE $mode ${o.line}")
    }
}
