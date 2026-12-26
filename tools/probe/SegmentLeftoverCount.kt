package probe.segcount
import com.magi.app.model.*
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.stream.IntStream
// 作り終えた勤務表の並びの違反のまわりで、2 人の区間を入れ替えて良くなる手を全部数える。 args: resources secs seeds files
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    for (f in a[3].split(",")) for (seed in a[2].split(",").map { it.toLong() }) {
        val st = StateParser.parse(File("${a[0]}/$f.json").readText())!!
        val r = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = a[1].toInt(), workers = 4, allowImpossible = true, seed = seed) }
        val p = Problem(st); val b = r.schedule; val rep = r.report
        val fam = setOf("c3", "c3m", "c3mn", "c3n", "c3w")
        val cells = ArrayList<Pair<Int, Int>>()
        for (v in rep.violations.keys) { val (i, j) = v.split(",").map { it.toInt() }; if (rep.violations[v]!!.removePrefix("vio-") in fam || rep.violations[v]!! in fam) cells.add(i to j) }
        val free = { i: Int, j: Int, k: Int -> !p.wishLocked(i, j) && p.pin[i][j] < 0 && p.mayPlaceAt(i, j, k) }
        val segs = ArrayList<IntArray>()
        for (s in 0 until p.T) for (e in s until minOf(p.T, s + 5)) segs.add(intArrayOf(s, e))
        val jobs = LinkedHashSet<List<Int>>()
        for ((i, j) in cells) for (sg in segs) if (j in sg[0]..sg[1]) for (ip in 0 until p.S) if (ip != i) jobs.add(listOf(i, ip, sg[0], sg[1]))
        val list = jobs.toList()
        fun ok(i: Int, ip: Int, x: Int, y: Int): Boolean { for (j in x..y) if (b[i][j] != b[ip][j] && !(free(i, j, b[ip][j]) && free(ip, j, b[i][j]))) return false; return true }
        val tried = java.util.concurrent.atomic.AtomicLong(); val good = java.util.concurrent.atomic.AtomicInteger(); val best = java.util.concurrent.atomic.AtomicReference(rep)
        IntStream.range(0, list.size).parallel().forEach { q ->
            val (i, ip, x, y) = list[q]
            if (ok(i, ip, x, y)) for (w in listOf<IntArray?>(null) + segs) {
                if (w != null && (w[0] <= y && w[1] >= x || !ok(i, ip, w[0], w[1]))) continue
                val c = Array(p.S) { if (it == i || it == ip) b[it].copyOf() else b[it] }
                for (sg in listOf(intArrayOf(x, y), w)) if (sg != null) for (j in sg[0]..sg[1]) { val t = c[i][j]; c[i][j] = c[ip][j]; c[ip][j] = t }
                tried.incrementAndGet()
                val rr = UnifiedViolationChecker.check(st, c)
                if (betterReport(rr, rep)) { good.incrementAndGet(); best.accumulateAndGet(rr) { u, v -> if (betterReport(v, u)) v else u } }
            }
        }
        println("RES $f 種$seed 必須${rep.hard} 重み${rep.weightedScore.toLong()} 並びの違反${fam.associateWith { rep.breakdown[it] }} マス${cells.size} 試した${tried.get()} 良くなる手${good.get()} 最良 ${best.get().hard}/${best.get().weightedScore.toLong()}")
    }
}
