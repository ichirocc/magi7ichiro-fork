package probe.segdescent
import com.magi.app.model.*
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
/** 作り終えた勤務表に「2 人の区間の入れ替え」を良くなる手が無くなるまでかける試作と、同じ 10 秒の比較。args: resources secs seeds files（`-Xfriend-paths` で本体を指す） */
class Seg(val p: Problem, val st: MagiState) {
    val segs = ArrayList<IntArray>().also { for (s in 0 until p.T) for (e in s until minOf(p.T, s + LEN)) it.add(intArrayOf(s, e)) }
    companion object { var LEN = 5; var GATE = true }
    var evals = 0L; var applied = 0
    /** 2 人の行を 1 つか 2 つの区間で入れ替える手を、良くなるものが無くなるまで（組ごとに最良の手を当てる）。 */
    fun descend(b0: Array<IntArray>, deadline: Long): Array<IntArray> {
        val de = DeltaEvaluator(p); de.reset(b0); var cur = de.score(); var rep = UnifiedViolationChecker.check(st, b0); var b = b0.map { it.copyOf() }.toTypedArray()
        fun ok(i: Int, ip: Int, x: Int, y: Int): Boolean { var d = false
            for (j in x..y) { val u = de.at(i, j); val v = de.at(ip, j); if (u == v) continue; d = true
                if (p.wishLocked(i, j) || p.wishLocked(ip, j) || !p.mayPlaceAt(i, j, v) || !p.mayPlaceAt(ip, j, u)) return false }
            return d && de.at(i, x) != de.at(ip, x) && de.at(i, y) != de.at(ip, y) }
        fun sw(i: Int, ip: Int, sg: IntArray) { for (j in sg[0]..sg[1]) { val u = de.at(i, j); val v = de.at(ip, j); if (u != v) { de.apply(i, j, v); de.apply(ip, j, u) } } }
        var idle = 0; var q = 0; val pairs = (0 until p.S).flatMap { i -> (i + 1 until p.S).map { i to it } }
        while (idle < pairs.size && System.currentTimeMillis() < deadline) {
            val (i, ip) = pairs[q++ % pairs.size]
            val c = segs.filter { ok(i, ip, it[0], it[1]) }
            var best = cur; var bm: Pair<IntArray, IntArray?>? = null
            for (x in c.indices) {
                sw(i, ip, c[x]); evals++
                val s1 = de.score(); if (s1 < best) { best = s1; bm = c[x] to null }
                for (y in x + 1 until c.size) if (c[y][0] > c[x][1] + 1) { sw(i, ip, c[y]); evals++; val s = de.score(); if (s < best) { best = s; bm = c[x] to c[y] }; sw(i, ip, c[y]) }
                sw(i, ip, c[x])
                if (System.currentTimeMillis() >= deadline) break
            }
            val m = bm
            if (m == null) { idle++; continue }
            sw(i, ip, m.first); m.second?.let { sw(i, ip, it) }
            val nb = de.snapshot(); val nr = UnifiedViolationChecker.check(st, nb)
            if (betterReport(nr, rep) && !(GATE && exactPinRegression(p, b, nb))) { rep = nr; cur = best; b = nb; applied++; idle = 0 }
            else { m.second?.let { sw(i, ip, it) }; sw(i, ip, m.first); idle++ }
        }
        return b
    }
}
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    for (f in a[3].split(",")) for (seed in a[2].split(",").map { it.toLong() }) {
        val st = StateParser.parse(File("${a[0]}/$f.json").readText())!!; val p = Problem(st)
        fun w(b: Array<IntArray>) = UnifiedViolationChecker.check(st, b).let { "${it.hard}/${it.weightedScore.toLong()}" }
        val b = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = a[1].toInt(), workers = 4, allowImpossible = true, seed = seed) }.schedule
        fun cp(x: Array<IntArray>, ms: Long) = CpsatResolve.polish(st, p, b, x, UnifiedViolationChecker.check(st, x), ms, seed) { false }?.board ?: x
        val s = Seg(p, st); val t0 = System.currentTimeMillis(); val d = s.descend(b, t0 + 10_000); val ms = System.currentTimeMillis() - t0
        Seg.GATE = false; val g = Seg(p, st); val dg = g.descend(b, System.currentTimeMillis() + 10_000); Seg.GATE = true
        val armA = cp(b, 10_000)
        val armB = cp(d, 10_000 - ms)
        val s2 = Seg(p, st); val armC = s2.descend(armA, System.currentTimeMillis() + 10_000)
        println("RES $f 種$seed 元${w(b)} 区間だけ${w(d)}（${s.applied}手 ${s.evals}回 ${ms}ms） 回数固定を守らない${w(dg)}（${g.applied}手） A:解き直し10秒${w(armA)} B:区間→解き直し 計10秒${w(armB)} C:A→区間${w(armC)}（${s2.applied}手）")
    }
}
