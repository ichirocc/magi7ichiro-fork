package probe.grow
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

/** 300 秒の「おまかせ」を 1 回つくり、最後の解き直しだけを、同じ始めの表・同じ持ち時間・同じ種で 2 つの形にかける（now＝今の形、grow＝尽きたら 4〜5 人）。順番は種ごとに入れ替える。引数: データの場所 データ名 種 [秒]。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a.getOrNull(3)?.toInt() ?: 300
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    check(CpsatBridge.available) { "no cpsat" }
    fun fam(m: Map<String, Int>) = m.filterValues { it != 0 }.entries.joinToString(";") { "${it.key}:${it.value}" }
    val r = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = sec, workers = 4, allowImpossible = true, softPolish = true, seed = seed * 1_000_000L) }
    val (chosen, capMs, s) = MultiStart.last!!
    println("RUN,$fx,$seed,app,${r.report.hard},${r.report.weightedScore.toLong()},$capMs,")
    println("RUN,$fx,$seed,start,${chosen.report.hard},${chosen.report.weightedScore.toLong()},$capMs," + fam(chosen.report.breakdown))
    val p = Problem(st)
    for (arm in if (seed % 2 == 0L) listOf("now", "grow") else listOf("grow", "now")) {
        CpsatResolve.COHORT_K = if (arm == "grow") 103 else 3
        val o = CpsatResolve.polish(st, p, chosen.schedule, chosen.schedule, chosen.report, capMs, s) { false }
        val rep = o?.report ?: chosen.report
        println("RUN,$fx,$seed,$arm,${rep.hard},${rep.weightedScore.toLong()},$capMs," + fam(rep.breakdown))
        println("BOARD,$fx,$seed,$arm," + (o?.board ?: chosen.schedule).joinToString("/") { it.joinToString(".") })
        println("LINE $arm ${o?.line}")
    }
}
