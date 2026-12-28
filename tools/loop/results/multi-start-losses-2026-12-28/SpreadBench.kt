package probe.spread
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File

private data class Arm(val name: String, val runs: Int, val searchPercent: Int, val stallMs: Long = 0L, val kick: Int = 0, val firstFull: Boolean = false)

/** 300 秒の「おまかせ」を形ごとに 1 回ずつ。now＝変更前（毎回元の表から 3 回）、main＝3.727.188（段の停滞 4 秒、2 回目からは一番良い表の 15% を崩した表から）、kick＝停滞の切り替えなしで崩して作り直す、first＝1 回目だけ切り替えなし、stall12＝停滞を 12 秒まで待つ。引数: データの場所 データ名 種 [秒] [形の名前を / で並べる]。 */
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a.getOrNull(3)?.toInt() ?: 300
    val st = StateParser.parse(File(a[0], "$fx.json").readText())!!
    check(CpsatBridge.available) { "no cpsat" }
    val arms = listOf(Arm("now", 3, 80), Arm("main", 3, 80, 4_000L, 15), Arm("kick", 3, 80, 0L, 15), Arm("first", 3, 80, 4_000L, 15, true), Arm("stall12", 3, 80, 12_000L, 15))
        .filter { a.size < 5 || it.name in a[4].split("/") }
    // 走る順は種ごとに回す。乱数の種も形ごとに変え、同じ探索を 2 度使わない。
    for (x in arms.indices) {
        val k = ((x + seed) % arms.size).toInt(); val (name, runs, share, stall) = arms[k]
        MultiStart.RUNS = runs; MultiStart.searchPercent = share; MultiStart.PHASE_STALL_MS = stall; MultiStart.KICK_PERCENT = arms[k].kick; MultiStart.firstFull = arms[k].firstFull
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
        // 家族ごとの件数（最後の表と、回ごとの一番良い表）と、最後の表そのもの。
        fun fam(m: Map<String, Int>) = m.filterValues { it != 0 }.entries.joinToString(";") { "${it.key}:${it.value}" }
        println("FAM,$fx,$seed,$name,end," + fam(r.report.breakdown))
        for ((n, b) in best.toSortedMap()) println("FAM,$fx,$seed,$name,$n," + fam(b.breakdown))
        println("BOARD,$fx,$seed,$name," + r.schedule.joinToString("/") { it.joinToString(".") })
        println("LINE $name ${r.logs.first().message}")
    }
}
