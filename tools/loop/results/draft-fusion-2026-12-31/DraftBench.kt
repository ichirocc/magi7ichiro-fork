package probe.draft
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

/** 300 秒の「おまかせ」の 1 回目だけを 1 度つくり、2 回目からを同じ残り時間・同じ種で形ごとに続ける。形: 0＝今、1・2＝MultiStart.draftMode。順番は種ごとに回す。
 *  引数: データの場所 データ名 種 [秒] [形,形,…]。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a.getOrNull(3)?.toInt() ?: 300
    val modes = (a.getOrNull(4) ?: "0,1,2").split(",").map { it.toInt() }
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    check(CpsatBridge.available) { "no cpsat" }
    fun fam(m: Map<String, Int>) = m.filterValues { it != 0 }.entries.joinToString(";") { "${it.key}:${it.value}" }
    fun make() = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = sec, workers = 4, allowImpossible = true, softPolish = true, seed = seed * 1_000_000L) }
    MultiStart.firstOnly = true
    val t0 = System.currentTimeMillis()
    val first = make()
    val ms = System.currentTimeMillis() - t0
    MultiStart.firstOnly = false; MultiStart.pre = first; MultiStart.preMs = ms
    println("RUN,$fx,$seed,first,${first.report.hard},${first.report.weightedScore.toLong()},$ms," + fam(first.report.breakdown))
    val s = (seed % modes.size).toInt()
    for (m in modes.drop(s) + modes.take(s)) {
        MultiStart.draftMode = m
        val t = System.currentTimeMillis()
        val r = make()
        println("RUN,$fx,$seed,m$m,${r.report.hard},${r.report.weightedScore.toLong()},${ms + System.currentTimeMillis() - t}," + fam(r.report.breakdown))
        r.logs.firstOrNull { it.tag == "何回かつくって選ぶ" }?.let { println("LINE m$m ${it.message}") }
        println("BOARD,$fx,$seed,m$m," + r.schedule.joinToString("/") { it.joinToString(".") })
    }
}
