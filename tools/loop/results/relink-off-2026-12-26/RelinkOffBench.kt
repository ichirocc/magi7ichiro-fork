package probe.relinkoff
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
/** 3 回つくって選ぶ「おまかせ」（300 秒）で、「他の案」を作る段（3 秒×3 回）あり・なしを比べる。引数: データの場所 データ名 種 秒。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY
    val fx = a[1]; val seed = a[2].toLong(); val sec = a[3].toInt()
    check(CpsatBridge.available) { "no cpsat" }
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    val input = st.schedule.map { it.toIntArray() }.toTypedArray()
    for (x in 0 until 2) {
        val on = (x + seed) % 2 == 0L
        PolishGate.seesawRelink = on
        val t0 = System.currentTimeMillis()
        val r = runBlocking { V6FinalPort.handleOptimize(st, input.map { it.copyOf() }.toTypedArray(), secondsRaw = sec, workers = 4, allowImpossible = true, softPolish = true, seed = seed * 100_000L) }
        println("ARM,$fx,$seed,0,${if (on) 0 else 1},0,1,${r.report.hard},${r.report.weightedScore.toLong()},${r.alternatives.size},${System.currentTimeMillis() - t0}")
        println("LINE ${r.logs.first().message.take(400)}")
    }
}
