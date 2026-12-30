package probe.freeday
import com.magi.app.model.*
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import org.json.*
import java.io.File
// 指定シフト以外の日(freeDay)を全グループに足して作り、残った窓を書き出す。 args: resources out secs seed files rules
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    println("native=${NativeBridge.available} cpsat=${CpsatBridge.available}")
    for (f in a[4].split(",")) for (rule in a[5].split(",")) {
        val js = JSONObject(File("${a[0]}/$f.json").readText())
        val st00 = StateParser.parse(js.toString())!!
        val ks = st00.shifts.map { it.kigou }
        val rest = ks.filter { it in setOf("休", "有", "希") }
        val d0 = java.time.LocalDate.parse(st00.startDate.replace('/', '-'))
        val t0 = st00.dayCount
        val we = (0 until t0).filter { d0.plusDays(it.toLong()).dayOfWeek.value == 6 }.map { s -> if (s + 1 < t0) "${s + 1}-${s + 2}" else "${s + 1}" }
        val (sh, per, mn) = when (rule) {
            "asis" -> Triple(emptyList(), "", 0)
            "weekend" -> Triple(ks - rest.toSet(), we.joinToString(","), 1)
            "day3" -> Triple(rest + "Dﾃ", "毎週", 3)
            "week3" -> Triple(rest + "Dﾃ", "第3週", 1)
            "work5" -> Triple(rest, "毎週", 5)
            else -> error(rule)
        }
        val used = st00.staff.map { it.groupIdx }.toSet()
        if (rule != "asis") {
            val rows = JSONArray()
            for ((gi, g) in st00.groups.withIndex()) if (gi in used)
                rows.put(JSONObject().put("groupKigou", g.kigou).put("shifts", JSONArray(sh)).put("period", per).put("min", "$mn"))
            js.put("consFreeDay", rows)
        }
        val st = StateParser.parse(js.toString())!!
        val b0 = st.schedule.map { it.toIntArray() }.toTypedArray()
        val p = Problem(st)
        val tm = System.currentTimeMillis()
        val r = runBlocking { V6FinalPort.handleOptimize(st, b0, secondsRaw = a[2].toInt(), workers = 4, allowImpossible = true, seed = a[3].toLong()) }
        val el = (System.currentTimeMillis() - tm) / 1000
        js.put("schedule", JSONArray(r.schedule.map { JSONArray(it.toList()) }))
        val tag = "$f-$rule-s${a[3]}"
        File("${a[1]}/$tag.json").writeText(js.toString())
        var need = 0; var wins = 0; var forced = 0; val left = ArrayList<String>()
        for (c in p.consFreeDay) for (i in p.groupMembers[c.groupIdx]) for (t in c.wins.indices step 3) {
            wins++; need += c.wins[t + 2]
            var free = 0; var can = 0
            for (j in c.wins[t]..c.wins[t + 1]) {
                val x = r.schedule[i][j]; if (x < 0 || !c.banned[x]) free++
                if (if (p.wishLocked(i, j)) !c.banned[p.wish[i][j]] else (0 until p.K).any { !c.banned[it] && p.mayPlace(i, it) }) can++
            }
            val fo = maxOf(0, c.wins[t + 2] - can); forced += fo
            if (free < c.wins[t + 2]) left += "$i:${c.wins[t] + 1}-${c.wins[t + 1] + 1}:不足${c.wins[t + 2] - free}:強制$fo"
        }
        val bd = r.report.breakdown
        println("RES $tag ${el}s 窓$wins 必要$need 入力の不足${UnifiedViolationChecker.check(st, b0).breakdown["freeDay"]} 不足${bd["freeDay"]} うち入力で決まる$forced 必須${r.report.hard} 重み${r.report.weightedScore.toLong()} ${bd.filterValues { it > 0 }}")
        println("LEFT $tag ${left.joinToString(" ")}")
    }
    System.exit(0)
}
