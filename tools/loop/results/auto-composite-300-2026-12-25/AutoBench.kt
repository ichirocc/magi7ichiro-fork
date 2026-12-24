package probe.alloc
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val total = a[1].toInt(); val shift = a[2].toInt(); val seed = a[3].toLong(); val fx = a[4]
    System.setProperty("magi.shift", (shift * 1000L).toString())
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    val t0 = System.currentTimeMillis()
    val r = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = total - shift, workers = Integer.getInteger("magi.w", 4), allowImpossible = true, softPolish = true, seed = 1000L + seed) }
    r.logs.forEach { println("LOG ${it.tag}: ${it.message.take(420)}") }
    println("ALTS ${r.alternatives.size}"); println("FINAL,$fx,$seed,$shift,${r.report.hard},${r.report.weightedScore.toLong()},${r.report.total},${System.currentTimeMillis() - t0},${r.report.breakdown}")
}
