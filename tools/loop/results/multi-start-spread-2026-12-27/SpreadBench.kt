package probe.spread
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

private data class Arm(val name: String, val runs: Int, val searchPercent: Int, val stallMs: Long = 0L, val kick: Int = 0)

/** 300 秒の「おまかせ」を形ごとに 1 回ずつ。now＝3 回・解き直し 2 割（今の形）、polish40＝3 回・解き直し 4 割、runs5＝5 回・解き直し 2 割、stall2・stall4・stall8＝段の最良が 2・4・8 秒改善しなければ次の段へ進み、空いた時間で回数を足す、kick5・kick15＝stall4 で 2 回目からはそれまでの最良の 5・15% のマスを崩した表から始める。引数: データの場所 データ名 種 [秒] [形の名前を / で並べる]。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a.getOrNull(3)?.toInt() ?: 300
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    check(CpsatBridge.available) { "no cpsat" }
    val arms = listOf(Arm("now", 3, 80), Arm("polish40", 3, 60), Arm("runs5", 5, 80), Arm("stall4", 3, 80, 4_000L), Arm("stall8", 3, 80, 8_000L), Arm("stall2", 3, 80, 2_000L), Arm("kick5", 3, 80, 4_000L, 5), Arm("kick15", 3, 80, 4_000L, 15))
        .filter { a.size < 5 || it.name in a[4].split("/") }
    // 走る順は種ごとに回す。乱数の種も形ごとに変え、同じ探索を 2 度使わない。
    for (x in arms.indices) {
        val k = ((x + seed) % arms.size).toInt(); val (name, runs, share, stall) = arms[k]
        MultiStart.RUNS = runs; MultiStart.searchPercent = share; MultiStart.PHASE_STALL_MS = stall; MultiStart.KICK_PERCENT = arms[k].kick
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
