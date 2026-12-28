package probe.ortools
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

private data class Arm(val name: String, val coFirst: Boolean = false, val handover: Double = 0.0, val searchPercent: Int = 80)

/**
 * 300 秒の「おまかせ」を形ごとに 1 回ずつ。main＝今の形、cofirst＝作成と同時の CP-SAT を 1 回目だけにする、
 * hand＝前の回より 0.5% 以上良くならなかったら、残りの時間を全部、最後の解き直しに回す。both＝両方。share90＝最後の解き直しを全体の 2 割から 1 割に減らし、作る回に回す。share90co＝それと cofirst。
 * 引数: データの場所 データ名 種 [秒] [形の名前を / で並べる]。
 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a.getOrNull(3)?.toInt() ?: 300
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    check(CpsatBridge.available) { "no cpsat" }
    val arms = listOf(Arm("main"), Arm("cofirst", coFirst = true), Arm("hand", handover = 0.005), Arm("both", true, 0.005), Arm("share90", searchPercent = 90), Arm("share90co", true, searchPercent = 90))
        .filter { a.size < 5 || it.name in a[4].split("/") }
    // 走る順は種ごとに回す。乱数の種も形ごとに変え、同じ探索を 2 度使わない。
    for (x in arms.indices) {
        val k = ((x + seed) % arms.size).toInt(); val name = arms[k].name
        MultiStart.coFirst = arms[k].coFirst; MultiStart.handover = arms[k].handover; MultiStart.searchPercent = arms[k].searchPercent
        val best = HashMap<Int, ViolationReport>(); val lines = ArrayList<String>()
        MultiStart.trace = { n, ms, phase, rep ->
            synchronized(lines) {
                val b = best[n]
                if (rep != null && (b == null || betterReport(rep, b))) { best[n] = rep; lines += "$n;$ms;${rep.hard};${rep.weightedScore.toLong()};${phase.replace(';', ' ').replace(',', ' ').take(24)}" }
            }
        }
        val t = System.nanoTime()
        val r = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = sec, workers = 4, allowImpossible = true, softPolish = true, seed = seed * 1_000_000L + k * 100_000L) }
        // 固定した回数（下限＝上限）からのずれの合計
        val p = Problem(st)
        val pinOff = (0 until p.S).sumOf { i -> (0 until p.K).sumOf { k ->
            val lo = p.rangeLo[i][k]
            if (lo != p.rangeHi[i][k] || lo == Int.MIN_VALUE || lo == Int.MAX_VALUE) 0 else kotlin.math.abs(r.schedule[i].count { it == k } - lo)
        } }
        println("RUN,$fx,$seed,$name,${MultiStart.searchSec(sec, true)},${r.report.hard},${r.report.weightedScore.toLong()},${(System.nanoTime() - t) / 1_000_000},$pinOff")
        // 1 回ごとの、最良が良くなった時刻（回;ミリ秒;必須;重み;段）。
        println("TRACE,$fx,$seed,$name," + lines.joinToString("|"))
        println("LINE $name ${r.logs.first().message}")
    }
}
