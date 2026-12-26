package probe.allhands
import com.magi.app.model.*
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
// 「全員がそろう日」を足して作り、足りない日数を数える。 args: resources secs seed
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    for (c in a[3].split(",")) {
        val (f, g) = c.split("|")
        val st0 = StateParser.parse(File("${a[0]}/$f.json").readText())!!
        val st = st0.copy(consAllHands = listOf(AllHandsRow(g, listOf("休", "有"), "毎週", "1")))
        val b0 = st.schedule.map { it.toIntArray() }.toTypedArray()
        val p = Problem(st); val gi = st.groups.indexOfFirst { it.kigou == g }
        val rule = p.consAllHands.single()
        val n = p.groupMembers[gi].size
        // 希望で休む人がいて、そろえようが無い週を除いた上限
        fun off(j: Int) = p.groupMembers[gi].any { i -> p.wishLocked(i, j) && rule.banned[p.wish[i][j]] }
        var possible = 0; var need = 0
        for (t in rule.wins.indices step 3) { need += rule.wins[t + 2]; if ((rule.wins[t]..rule.wins[t + 1]).any { !off(it) }) possible += rule.wins[t + 2] }
        val r = runBlocking { V6FinalPort.handleOptimize(st, b0, secondsRaw = a[1].toInt(), workers = 4, allowImpossible = true, seed = a[2].toLong()) }
        val bd = r.report.breakdown
        println("RES $f/$g 人$n 必要$need 希望から可能$possible 入力の不足${UnifiedViolationChecker.check(st, b0).breakdown["allHands"]} → 不足${bd["allHands"]} 必須${r.report.hard} 重み${r.report.weightedScore.toLong()} c1=${bd["c1"]} low=${bd["low"]} high=${bd["high"]}")

        // 残った週ごとに、その日の休みを全員に禁じて最終盤面から 10 秒解き直し、元の採点で比べる＝探索の取り逃しか、釣り合いか
        val d0 = java.time.LocalDate.parse(st.startDate.replace('/', '-'))
        for (t in rule.wins.indices step 3) {
            val days = (rule.wins[t]..rule.wins[t + 1])
            if (days.any { j -> p.groupMembers[gi].all { i -> !rule.banned[r.schedule[i][j]] } }) continue
            val cand = days.filterNot { off(it) }
            val res = cand.map { j ->
                val s2 = st.copy(extWishes = st.extWishes + p.groupMembers[gi].map { ExtWish(it, listOf(d0.plusDays(j.toLong()).toString()), listOf("休", "有")) })
                val p2 = Problem(s2)
                val q = CpsatResolve.polish(s2, p2, r.schedule, r.schedule, UnifiedViolationChecker.check(s2, r.schedule), 8_000, 7) { false }
                val rr = q?.let { UnifiedViolationChecker.check(st, it.board) }
                "${j + 1}日:必須${rr?.hard}/${rr?.weightedScore?.toLong()}/不足${rr?.breakdown?.get("allHands")}"
            }
            println("  GAP 週${rule.wins[t] + 1}-${rule.wins[t + 1] + 1} 今 ${r.report.hard}/${r.report.weightedScore.toLong()}  $res")
        }
    }
}
