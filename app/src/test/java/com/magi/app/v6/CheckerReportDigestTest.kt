package com.magi.app.v6

import com.magi.app.model.MagiState
import com.magi.app.model.StateParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import kotlin.random.Random

/**
 * `UnifiedViolationChecker.check` の出力全体（logs の時間を除く）を、4 つの実データ fixture から作った乱択盤面 2000 枚で
 * 1 つのダイジェストに固定する。期待値は割当削減（ef656a5）の前後で同じ値になることを確かめてある。
 * weightedScore を含むので重みを変えると動く（3.647.0 fair 2→5 で更新。旧: 6d863247…）。breakdown のキーも含むので族を足すと動く
 * （3.653.0 extWish 追加＝全報告に extWish=0 が増える。旧: 35a5e43d…）。
 */
class CheckerReportDigestTest {
    private fun load(name: String): MagiState =
        StateParser.parse(javaClass.getResourceAsStream("/$name")!!.bufferedReader().readText())!!

    private fun StringBuilder.map(tag: String, m: Map<String, *>) {
        append(tag).append('{')
        for ((k, v) in m) append(k).append('=').append(v).append(';')
        append('}')
    }

    private fun canon(r: ViolationReport): String = buildString {
        map("v", r.violations); map("n", r.needViolations); map("c", r.countViolations)
        map("cf", r.cellFamilies); map("kf", r.countFamilies); map("nf", r.needFamilies)
        map("b", r.breakdown); map("d", r.distLocations)
        append("t=").append(r.total).append(";h=").append(r.hard).append(";s=").append(r.soft)
        append(";w=").append(r.weightedScore.toRawBits()).append(";r=").append(r.c1Runs).append('\n')
    }

    @Test
    fun checkerReportDigestIsStable() {
        val fixtures = listOf("oct2026_grid_state.json", "golden_state.json", "sept2026_state.json", "sample_state_v6.json").map(::load)
        val rnd = Random(20260929)
        val md = MessageDigest.getInstance("SHA-256")
        repeat(2000) { n ->
            val st = fixtures[n % fixtures.size]
            val s = st.schedule.toIntArray2D()
            val k = st.shifts.size
            val flips = if (n % 10 == 0) s.size * (s.firstOrNull()?.size ?: 0) else 1 + rnd.nextInt(40)
            repeat(flips) {
                val i = rnd.nextInt(s.size)
                val j = rnd.nextInt(s[i].size)
                s[i][j] = rnd.nextInt(-1, k)
            }
            md.update(canon(UnifiedViolationChecker.check(st, s)).toByteArray())
        }
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        assertEquals(EXPECTED, hex)
    }

    /** backlog#42(h)⑤: 1 件のクラス列も読み取り専用（蓄積用の ArrayList を外へ出さない）。 */
    @Test
    fun singleClassFamilyListsAreReadOnly() {
        val st = load("oct2026_grid_state.json")
        val r = UnifiedViolationChecker.check(st, st.schedule.toIntArray2D())
        val singles = (r.cellFamilies.values + r.countFamilies.values + r.needFamilies.values).filter { it.size == 1 }
        assertTrue(singles.isNotEmpty())
        for (l in singles) {
            assertFalse(l is java.util.ArrayList<*>)
            assertThrows(UnsupportedOperationException::class.java) { (l as MutableList<String>).add("x") }
        }
    }

    private companion object {
        const val EXPECTED = "bbd2055359868806421c5208fee7e592427e4f175ce13a7b161ab1cc3721cb27"   // [3.727.156] 族 allHands を追加（内訳に allHands=0。このキーを除くと旧 f3370b2e… と一致）、[3.727.146] 族 freeDay を追加（内訳に freeDay=0）、[3.727.111] c1＝まとまりの不足量の和の 2 乗、[3.727.109] 族 gap を追加（内訳に gap=0）、[3.727.79] c1＝窓の不足量、[3.727.77] fair＝偏差の和＋最大、 [2026-10-26] c1 50→90・c3mn 90→50、[2026-10-30] high 25→50・c3mn 50→25
    }
}
