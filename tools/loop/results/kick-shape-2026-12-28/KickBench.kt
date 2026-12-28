package probe.kick
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * 300 秒の「おまかせ」を、2 回目からの始め方（MultiStart.shape、kick.patch）ごとに 1 回ずつ。
 * 引数: データの場所 データ名 種 [秒] [形の名前を / で並べる]。
 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a.getOrNull(3)?.toInt() ?: 300
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    check(CpsatBridge.available) { "no cpsat" }
    val shapes = (a.getOrNull(4) ?: "main/rows/days/cross").split("/")
    fun fam(r: ViolationReport) = r.breakdown.entries.filter { it.value != 0 }.joinToString(";") { "${it.key}=${it.value}" }
    // 走る順は種ごとに回す。乱数の種も形ごとに変え、同じ探索を 2 度使わない。
    for (x in shapes.indices) {
        val k = ((x + seed) % shapes.size).toInt(); val name = shapes[k]
        val lines = ArrayList<String>()
        MultiStart.shape = name
        MultiStart.onRun = { n, r -> lines += "FAM,$fx,$seed,$name,${n + 1},${r.hard},${r.weightedScore.toLong()},${fam(r)}" }
        val t = System.nanoTime()
        val r = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = sec, workers = 4, allowImpossible = true, softPolish = true, seed = seed * 1_000_000L + k * 100_000L) }
        println("RUN,$fx,$seed,$name,0,${r.report.hard},${r.report.weightedScore.toLong()},${(System.nanoTime() - t) / 1_000_000},0")
        lines.forEach(::println)
        println("FAM,$fx,$seed,$name,end,${r.report.hard},${r.report.weightedScore.toLong()},${fam(r.report)}")
    }
}
