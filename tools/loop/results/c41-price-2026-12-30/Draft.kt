package probe.draft
import com.magi.app.model.StateParser
import com.magi.app.v6.*
import java.io.File
fun main(a: Array<String>) {
    ObjectiveWeights.method = ObjectiveMethod.PRIORITY
    for (f in a) {
        val st = StateParser.parse(File(f).readText())!!
        val r = SmartInitialScheduler.generate(st)
        val rep = UnifiedViolationChecker.check(st, r.schedule)
        println("DRAFT," + File(f).nameWithoutExtension + "," + rep.hard + "," + rep.weightedScore.toLong() + "," + rep.breakdown.filterValues { it != 0 }.entries.joinToString(";") { "${it.key}:${it.value}" })
        println("BOARD,x,x,x," + r.schedule.joinToString("/") { it.joinToString(".") })
    }
}
