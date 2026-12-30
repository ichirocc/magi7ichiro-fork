package probe.eq
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import java.io.File
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY
    check(CpsatBridge.available)
    val st = StateParser.parse(File(a[0]).readText())!!; val v = File(a[1]).readText().trim().split(Regex("\\s+")).map { it.toInt() }
    val t = v.size / st.staff.size; val b = Array(st.staff.size) { i -> IntArray(t) { v[i * t + it] } }
    val r0 = UnifiedViolationChecker.check(st, b)
    fun d(tag: String, r: ViolationReport) { val f0 = r0.breakdown["fair"] ?: 0; val f = r.breakdown["fair"] ?: 0
        val net = (r.weightedScore - r0.weightedScore).toLong()
        println("EQ ${a[2]} $tag fair $f0->$f other ${net - (f - f0) * 50} net $net hard ${r0.hard}->${r.hard} | " + r.breakdown.filter { (k, x) -> k != "fair" && x != (r0.breakdown[k] ?: 0) }.map { (k, x) -> "$k${"%+d".format(x - (r0.breakdown[k] ?: 0))}" }.joinToString(" ")) }
    val e = GroupCountEqualizer.apply(st, b.map { it.copyOf() }.toTypedArray())
    d("equalize", UnifiedViolationChecker.check(st, e.schedule))
    val q = GroupCountEqualizer.resolveKeepingCounts(st, e.schedule, null, a[3].toDouble(), 4) { false }!!
    d("resolved", q.after)
    File(a[1] + ".eq").writeText(q.board.joinToString(" ") { it.joinToString(" ") })
}
