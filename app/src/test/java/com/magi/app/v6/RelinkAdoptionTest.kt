package com.magi.app.v6

import com.magi.app.model.StateParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 解き直した盤面を採ってよい条件（[CpsatResolve.adoptable]）。CP-SAT が無い所では段そのものが動かない。 */
class RelinkAdoptionTest {
    private fun golden() = StateParser.parse(javaClass.classLoader!!.getResource("golden_state.json")!!.readText())!!

    @Test fun `採点で良く固定を守る盤面だけを採る`() {
        val st = golden(); val p = cachedProblem(st)
        val worse = p.withManualPins(normalizeSchedule(st.schedule.map { it.toIntArray() }.toTypedArray(), p))
        val better = runBlocking { V6NativeOptimizer.softPolishOnly(st, worse, 3) }
        val rw = UnifiedViolationChecker.check(st, worse); val rb = UnifiedViolationChecker.check(st, better)
        assertTrue(betterReport(rb, rw))
        assertEquals(!exactPinRegression(p, worse, better) && p.keepsWishPins(worse, better), CpsatResolve.adoptable(p, worse, worse, rw, better, rb))
        assertFalse(CpsatResolve.adoptable(p, better, better, rb, worse, rw))   // 悪い盤面は採らない
        assertFalse(CpsatResolve.adoptable(p, better, better, rb, better, rb))  // 同じ盤面も採らない
    }

    @Test fun `CP-SAT の無いビルドでは解き直しを飛ばし、今までの研磨だけをする`() {
        val st = golden(); val p = cachedProblem(st); val b = normalizeSchedule(st.schedule.map { it.toIntArray() }.toTypedArray(), p)
        assertNull(CpsatResolve.polish(st, p, b, b, UnifiedViolationChecker.check(st, b), 10_000L, 1L) { false })
        var line = ""
        val r = runBlocking { V6NativeOptimizer.softPolishOnly(st, b, 1, relink = true, onLine = { line = it }) }
        assertEquals("", line)
        assertFalse(betterReport(UnifiedViolationChecker.check(st, b), UnifiedViolationChecker.check(st, r)))
    }
}
