package com.magi.app.v6

import com.magi.app.model.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 長い「おまかせ」: 短い作成を 3 回して一番良い表を採る。途中で見せる採点・途中経過は前の回の最良より悪くしない。 */
class MultiStartTest {
    private val st: MagiState = StateParser.parse(javaClass.getResource("/sample_state_v6.json")!!.readText())!!
    private val good = st.schedule.toIntArray2D()
    /** 1 行目を全部同じシフトにした、必ず悪い表。[n] で違う表にする。 */
    private fun bad(n: Int) = good.copy2D().also { b -> for (j in b[n].indices) b[n][j] = b[n][0] }
    private fun result(b: Array<IntArray>, stopped: Boolean = false): V6FinalPort.ActionResult {
        val rep = UnifiedViolationChecker.check(st, b)
        return V6FinalPort.ActionResult(b, rep, "optimize:RSI→ALNS", V6FinalPort.buildBusyDetail(st, "", emptyMap()), rep.logs,
            bound = if (stopped) V6FinalPort.BoundSummary(rep.hard.toLong(), true, 0L, rep.weightedScore, 0.0, stoppedByGap = true) else null)
    }
    private val config = EngineConfig.snapshot().copy(cpsatCohortPolish = false)
    private val label = V6FinalPort.getAlgorithmLabel(300)

    /** 前のテストが残した途中最良（別の大きさの表）が混ざらないように、空から始める。 */
    @Before fun setUp() = tearDown()
    @After fun tearDown() { OptimizerRuntime.keepBest(null); OptimizerRuntime.resetLiveBestForTest() }

    @Test fun theSearchTimeOfOneRunLeavesTheLastPolish() {
        assertEquals(65, MultiStart.searchSec(300, polish = true))
        assertEquals(86, MultiStart.searchSec(300, polish = false))
        for (sec in MultiStart.MIN_SEC..MAX_OPTIMIZE_SEC) for (p in listOf(true, false)) {
            val one = MultiStart.searchSec(sec, p)
            assertTrue("$sec 秒: 1 回 $one 秒", one > 30 && one < MultiStart.MIN_SEC)
            assertTrue(MultiStart.RUNS * (one + POST_RESERVE_SEC + CHAIN_RESERVE_SEC) <= sec + POST_RESERVE_SEC + CHAIN_RESERVE_SEC)
        }
    }

    @Test fun takesTheBestRunAndNeverReportsWorseThanAnEarlierRun() = runBlocking {
        val boards = listOf(bad(0), good, bad(1))
        val goodRep = UnifiedViolationChecker.check(st, good)
        assertTrue("前提", boards.filter { it !== good }.all { betterReport(goodRep, UnifiedViolationChecker.check(st, it)) })
        val seeds = ArrayList<Long?>(); val told = ArrayList<ViolationReport>(); var n = 0; var best = good
        val r = MultiStart.run(st, 300, 7L, config, label, { _, rep, _, _ -> rep?.let { told += it } }) { sec, seed, from, tell ->
            assertEquals(MultiStart.searchSec(300, false), sec)
            seeds += seed
            if (n == 0) assertEquals("1 回目は元の表から", null, from)
            else {
                val f = from!!
                val moved = f.indices.sumOf { i -> f[i].indices.count { j -> f[i][j] != best[i][j] } }
                assertTrue("それまでの一番良い表を少し崩す: $moved マス", moved in 1..(f.size * f[0].size * MultiStart.KICK_PERCENT / 100))
            }
            val b = boards[n++]
            if (n <= 2) best = b
            tell("探索", UnifiedViolationChecker.check(st, b), 0L, 0L)
            result(b)
        }
        assertEquals(3, n); assertEquals(3, seeds.toSet().size)
        assertArrayEquals(good, r.schedule)
        assertEquals("optimize:MULTI_START", r.phase)
        assertEquals("ほかの回の表は他の案に残す", 2, r.alternatives.size)
        assertFalse("前の回より悪い採点を知らせた", betterReport(told[1], told[2]))
        // 途中経過も 3 回目の悪い表へ戻らない
        OptimizerRuntime.publishLiveBest(UnifiedViolationChecker.check(st, bad(1)), bad(1))
        assertEquals(good.map { it.toList() }, OptimizerRuntime.liveBest)
    }

    @Test fun theFirstRunIsNeverCutShort() {
        assertEquals(0L, MultiStart.stallMs(null))
        assertEquals(MultiStart.PHASE_STALL_MS, MultiStart.stallMs(good))
    }

    @Test fun runsThatEndEarlyMakeRoomForAnotherOnlyWhenPhasesMayStop() = runBlocking {
        for ((stall, atLeast) in listOf(0L to 3, MultiStart.PHASE_STALL_MS to 4)) {
            val secs = ArrayList<Int>()
            MultiStart.run(st, 300, null, config.copy(phaseStallMs = stall), label, { _, _, _, _ -> }) { sec, _, _, _ -> secs += sec; result(good) }
            if (stall == 0L) assertEquals(atLeast, secs.size) else assertTrue("${secs.size} 回", secs.size >= atLeast)
            assertTrue(secs.all { it in MultiStart.MIN_EXTRA_SEC..MultiStart.searchSec(300, false) })
        }
    }

    @Test fun stopsWhenAnotherRunCannotHelp() = runBlocking {
        var n = 0
        MultiStart.run(st, 300, null, config, label, { _, _, _, _ -> }) { _, _, _, _ -> n++; result(good, stopped = true) }
        assertEquals(1, n)
    }
}
