package probe.restcap
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
// 出来た勤務表を、休の上限を 1 日だけ 1 人にした設定で短く解き直す（#575 の試算の時間とばらつき）。args: file createSecs createSeeds trialMs trialSeeds
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val st = StateParser.parse(File(a[0]).readText())!!
    val days = st.needDay2.filter { it.key.startsWith("0,") && it.value == "0" }.keys.map { it.substringAfter(',').toInt() }.sorted()
    for (cs in a[2].split(',').map { it.toLong() }) {
        val res = runBlocking { V6FinalPort.handleOptimize(st, st.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = a[1].toInt(), workers = 4, allowImpossible = true, seed = 1000L + cs) }
        println("BASE create$cs hard=${res.report.hard} w=${res.report.weightedScore.toLong()}")
        for (ts in a[4].split(',').map { it.toLong() }) for (d in listOf(-1) + days) {
            val s2 = if (d < 0) st else st.copy(needDay2 = st.needDay2 + ("0,$d" to "1"))
            val p2 = Problem(s2); val b = res.schedule
            val t0 = System.currentTimeMillis()
            val r = CpsatResolve.polish(s2, p2, b, b, UnifiedViolationChecker.check(s2, b), a[3].toLong(), 77L + ts) { false }
            println("TRIAL create$cs t$ts day${d + 1} hard=${r?.report?.hard} w=${r?.report?.weightedScore?.toLong()} ${System.currentTimeMillis() - t0}ms rest=${if (d < 0 || r == null) "-" else b.count { it[d] == 0 }.toString() + ">" + r.board.count { it[d] == 0 }} c1=${r?.report?.breakdown?.get("c1")} covO=${r?.report?.breakdown?.get("covO")} high=${r?.report?.breakdown?.get("high")}")
        }
    }
}
