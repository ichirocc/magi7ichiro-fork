package probe.allhandsforce
import com.magi.app.model.*
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
// 残った「そろわない週」を、日を 1 つ決めて全員の休みを禁じ（ban）→ 外して磨く形で直せるか。同じ合計時間の「ただ磨く」と比べる。
// args: resources 作成秒 乱数 データ|グループ|期間|日数,... 決めて解く秒 外して解く秒 比べる回数（グループが - なら登録済みのルールのまま）
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    println("cpsat=${CpsatBridge.available}")
    val ban = a[4].toLong() * 1000; val free = a[5].toLong() * 1000
    for (c in a[3].split(",")) {
        val (f, g, per, nd) = c.split("|")
        val st0 = StateParser.parse(File("${a[0]}/$f.json").readText())!!
        val st = if (g == "-") st0 else st0.copy(consAllHands = listOf(AllHandsRow(g, listOf("休", "有").filter { k -> st0.shifts.any { it.kigou == k } }, per.replace("~", ","), nd)))
        val b0 = st.schedule.map { it.toIntArray() }.toTypedArray()
        val p = Problem(st); val rule = p.consAllHands.single(); val m = p.groupMembers[rule.groupIdx]
        fun off(j: Int) = m.any { i -> p.wishLocked(i, j) && rule.banned[p.wish[i][j]] }
        var need = 0; var poss = 0
        for (t in rule.wins.indices step 3) { need += rule.wins[t + 2]; poss += minOf(rule.wins[t + 2], (rule.wins[t]..rule.wins[t + 1]).count { !off(it) }) }
        val r = runBlocking { V6FinalPort.handleOptimize(st, b0, secondsRaw = a[1].toInt(), workers = 4, allowImpossible = true, seed = a[2].toLong()) }
        fun s(x: ViolationReport?) = if (x == null) "null" else "${x.hard}/${x.weightedScore.toLong()}/不足${x.breakdown["allHands"] ?: 0}"
        println("RES $c 人${m.size} 必要$need 希望から可能$poss → ${s(r.report)}")
        if ((r.report.breakdown["allHands"] ?: 0) == 0) continue
        val ctl = (0 until a[6].toInt()).map { sd -> CpsatResolve.polish(st, p, r.schedule, r.schedule, r.report, ban + free, 7L + sd) { false }?.report }
        println("  CTL ${ctl.map { s(it) }}")
        val d0 = java.time.LocalDate.parse(st.startDate.replace('/', '-'))
        for (t in rule.wins.indices step 3) {
            val days = rule.wins[t]..rule.wins[t + 1]
            val ok = days.count { j -> m.all { i -> AllHandsRule.present(r.schedule[i][j], rule) } }
            if (ok >= rule.wins[t + 2]) continue
            for (j in days) {
                if (off(j) || m.all { i -> AllHandsRule.present(r.schedule[i][j], rule) }) continue
                val absent = m.count { i -> !AllHandsRule.present(r.schedule[i][j], rule) }
                val s2 = st.copy(extWishes = st.extWishes + m.map { ExtWish(it, listOf(d0.plusDays(j.toLong()).toString()), st.shifts.filterIndexed { k, _ -> rule.banned[k] }.map { it.kigou }) })
                val p2 = Problem(s2)
                val q = CpsatResolve.polish(s2, p2, r.schedule, r.schedule, UnifiedViolationChecker.check(s2, r.schedule), ban, 7) { false }
                val m1 = q?.let { UnifiedViolationChecker.check(st, it.board) }
                val q2 = q?.let { CpsatResolve.polish(st, p, r.schedule, it.board, m1!!, free, 8) { false } }
                val x = q2?.report ?: m1
                val gain = if (x == null) "" else "今より${(x.weightedScore - r.report.weightedScore).toLong()}"
                println("  GAP ${rule.wins[t] + 1}-${rule.wins[t + 1] + 1} ${j + 1}日 休み中$absent 決めて ${s(m1)} → 外して ${s(x)} $gain")
            }
        }
    }
}
