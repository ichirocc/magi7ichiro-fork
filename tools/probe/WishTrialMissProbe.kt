package probe.wm
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import kotlinx.coroutines.runBlocking
import java.io.File
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY; PolishGate.seesawRelink = true
    val fx = a[1]; val seed = a[2].toLong(); val sec = a[3].toInt()
    val st0 = StateParser.parse(File(a[0], "$fx.json").readText())!!
    val b = runBlocking { V6FinalPort.handleOptimize(st0, st0.schedule.map { it.toIntArray() }.toTypedArray(), secondsRaw = sec, workers = 2, allowImpossible = true, softPolish = true, seed = seed) }.schedule
    val st = st0.copy(schedule = b.map { it.toList() })
    val rep = UnifiedViolationChecker.check(st, b); val p = cachedProblem(st)
    println("BOARD $fx $seed hard=${rep.hard} " + rep.breakdown.filter { it.key in MirrorKeys.hard && it.value > 0 })
    if (rep.hard == 0) return
    val D = ViolationComponentRepair.Params()
    val variants = listOf("def" to D, "gen" to D.copy(maxGeneratedPerAnchor = 400, maxPatchesPerAnchor = 400, maxGenerated = 4000),
        "genEval" to D.copy(maxGeneratedPerAnchor = 400, maxPatchesPerAnchor = 400, maxGenerated = 4000, maxEvaluations = 400, maxEstimates = 30000),
        "beam" to D.copy(maxGeneratedPerAnchor = 400, maxPatchesPerAnchor = 400, maxGenerated = 4000, maxEvaluations = 400, maxEstimates = 60000, beamWidth = 40))
    val hot = HashSet<Int>()
    for ((k, _) in rep.violations) { val (i, j) = k.split(",").map { it.toInt() }; for (d in -2..2) hot.add(i * 1000 + j + d) }
    val days = rep.needViolations.filter { it.value == "vio-covU" }.keys.map { it.split(",")[1].toInt() }.toSet()
    val keys = WishTrial.lockedWishKeys(st).filter { val (i, j) = it.split(",").map { x -> x.toInt() }; val h = UnifiedViolationChecker.check(st.copy(wishes = st.wishes - it), b).hard; (i * 1000 + j in hot && rep.violations.any { v -> v.value.removePrefix("vio-") in MirrorKeys.hard && v.key.startsWith("$i,") }) || j in days || h != rep.hard }.take(14)
    for (key in keys) {
        val s2 = st.copy(wishes = st.wishes - key); val hx = UnifiedViolationChecker.check(s2, b).hard
        val c = HardRepairCore.clearCappedCells(s2, b.map { it.copyOf() }.toTypedArray()).first
        val out = variants.map { (n, prm) -> val t = System.nanoTime(); val r = ViolationComponentRepair.repair(s2, c, emptyList(), prm); Triple(n, UnifiedViolationChecker.check(s2, r.newSchedule).hard, (System.nanoTime() - t) / 1000000) to r.logs.joinToString { it.message } }
        val f = FixSuggester.suggest(s2, b, maxResults = 8, deadlineMs = 1500L).minByOrNull { it.deltaHard }
        val hf = hx + minOf(0, f?.deltaHard ?: 0)
        println("ROW $fx $seed $key h0=${rep.hard} hx=$hx " + out.joinToString(" ") { "${it.first.first}=${it.first.second}/${it.first.third}ms" } + " fix=$hf")
        if (hf < out[0].first.second) { println("  MISS ${f!!.kind} ${f.ops} wish=${st.wishes[key]}"); println("  VCR ${out[0].second.take(700)}") }
    }
}
