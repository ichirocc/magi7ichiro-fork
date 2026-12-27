package com.magi.app.v6

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 測る道具の重み（`tools/native/priority_weights.h`）がアプリの優先順位と同じか。ずれると測定の結論を誤る。 */
class PriorityWeightsToolTest {
    private fun read(path: String) = (File("../$path").takeIf { it.exists() } ?: File(path)).readText()

    @Test fun toolWeightsMatchThePriorityMethod() {
        val got = HashMap<String, Double>()
        for (m in Regex("""((?:p\.w\.\w+ = )+)(\d+);""").findAll(read("tools/native/priority_weights.h"))) {
            for (n in Regex("""p\.w\.(\w+)""").findAll(m.groupValues[1])) got[n.groupValues[1]] = m.groupValues[2].toDouble()
        }
        // 必須の族を除く全部。族を足したのに道具へ足し忘れたときも落ちる。
        val want = ObjectiveWeights.table(ObjectiveMethod.PRIORITY).filterKeys { it !in MirrorKeys.hard }
        assertEquals(want.toSortedMap(), got.toSortedMap())
    }
}
