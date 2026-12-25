package probe.multi
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val total = a[1].toInt(); val n = a[2].toInt(); val seed = a[3].toLong(); val fx = a[4]; val each = a[5].toInt()
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    val t0 = System.currentTimeMillis()
    val input = st.schedule.map { it.toIntArray() }.toTypedArray()
    var best: V6FinalPort.ActionResult? = null
    for (k in 0 until n) {
        val r = runBlocking { V6FinalPort.handleOptimize(st, input.map { it.copyOf() }.toTypedArray(), secondsRaw = each, workers = 4, allowImpossible = true, softPolish = true, seed = 1000L * (k + 1) + seed) }
        println("RUN $k ${r.report.hard} ${r.report.weightedScore.toLong()} ${System.currentTimeMillis() - t0}ms")
        val b = best
        if (b == null || betterReport(r.report, b.report)) best = r
    }
    var sched = best!!.schedule; var rep = best!!.report
    val left = total * 1000L - (System.currentTimeMillis() - t0)
    if (left > 3000) { val p = Problem(st); val o = CpsatResolve.polish(st, p, sched, sched, rep, left, seed) { false }; if (o != null) { println("POLISH ${o.line}"); sched = o.board; rep = o.report } }
    sched.forEachIndexed { i, row -> println("BOARD $i " + row.joinToString(" ")) }
    println("FINAL,$fx,$seed,0,${rep.hard},${rep.weightedScore.toLong()},${rep.total},${System.currentTimeMillis() - t0},${rep.breakdown}")
}
