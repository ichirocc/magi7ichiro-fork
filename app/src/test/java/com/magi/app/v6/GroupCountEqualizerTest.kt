package com.magi.app.v6

import com.magi.app.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** グループ内の回数をそろえる（[GroupCountEqualizer]、3.727.115）。 */
class GroupCountEqualizerTest {
    private val k = 3   // 0 休・1 D・2 A

    private fun state(sched: List<List<Int>>, staffRange: Map<String, Range> = emptyMap(), wishes: Map<String, Int> = emptyMap()) = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-14",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("D", "D", "", ""), Shift("A", "A", "", "")),
        groups = listOf(Group("G0", "G0"), Group("G1", "G1")), staff = sched.indices.map { Staff("s$it", if (it < 3) 0 else 1, 0) },
        use2Patterns = false, groupShift = listOf(List(k) { 1 }, List(k) { 1 }), groupShiftApt = listOf(List(k) { "" }, List(k) { "" }),
        schedule = sched, wishes = wishes, staffRange = staffRange, needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    private fun dayCounts(s: Array<IntArray>, t: Int) = (0 until t).map { j -> s.groupingBy { it[j] }.eachCount() }

    @Test fun equalizesWithinGroupAndKeepsEachDay() {
        // G0 の 3 人: s0 は D ばかり、s2 は休ばかり → 同じ日の入れ替えでそろう
        val sched = listOf(List(14) { 1 }, List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { 0 }, List(14) { 2 })
        val st = state(sched)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        val r = GroupCountEqualizer.apply(st, b)
        assertTrue(r.swaps > 0)
        assertTrue(r.spreadAfter < r.spreadBefore)
        assertEquals(dayCounts(b, 14), dayCounts(r.schedule, 14))
        val d = (0..2).map { i -> r.schedule[i].count { it == 1 } }
        assertTrue("D の回数の差が 1 以内: $d", d.max() - d.min() <= 1)
        // 1 人だけのグループ（s3）は目標を持たないが、別のグループとの入れ替えの相手にはなる＝日ごとの人数だけ確かめる
    }

    /** 1 組ずつでは進めない盤面（[monthWideChainWhenSingleSwapsAreBlocked] と同じ＝焼きなましだけが進める）。 */
    private fun blockedBoard(): Pair<MagiState, Array<IntArray>> {
        val sched = listOf(List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { if (it % 2 == 0) 0 else 2 }, List(14) { 2 })
        val range = mapOf("0,0" to Range("7", "7"), "1,0" to Range("7", "7"), "2,1" to Range("0", "0"), "2,2" to Range("14", "14"))
        return state(sched, range) to sched.map { it.toIntArray() }.toTypedArray()
    }

    /** ［ブースト］は既定の走りに長い走りを足す＝同じ種の既定よりそろいが悪くならない（構造の保証）。必須・個人の範囲・日ごとの人数も守る。
     *  既定の手数を小さくして（焼きなましが届かないことがある）、種を変えて確かめる。 */
    @Test fun boostNeverEndsWorseThanDefault() {
        val (st, b) = blockedBoard()
        val hard0 = UnifiedViolationChecker.check(st, b).hard
        var annealed = false; var better = 0
        for (iters in listOf(30, 3_000)) for (seed in 1L..3L) {
            val base = GroupCountEqualizer.apply(st, b, setOf(1), annealIters = iters, seed = seed)
            val boosted = GroupCountEqualizer.apply(st, b, setOf(1), annealIters = iters, seed = seed, boost = true)
            val tag = "iters=$iters seed=$seed"
            assertTrue("$tag ${boosted.spreadAfter} <= ${base.spreadAfter}", boosted.spreadAfter <= base.spreadAfter)
            assertTrue(tag, boosted.spreadAfter < boosted.spreadBefore)   // 長い走りは焼きなましでそろえる（1 組ずつでは 0 件の盤面）
            if (boosted.swaps > 0) annealed = true
            if (boosted.spreadAfter < base.spreadAfter) better++
            assertTrue(tag, UnifiedViolationChecker.check(st, boosted.schedule).hard <= hard0)
            assertEquals(tag, listOf(7, 7), (0..1).map { i -> boosted.schedule[i].count { it == 0 } })
            assertEquals(tag, 14, boosted.schedule[2].count { it == 2 })
            assertEquals(tag, dayCounts(b, 14), dayCounts(boosted.schedule, 14))
            // boost ありは既定の結果を候補に含む＝既定と同じ盤面か、それより厳密にそろった盤面（同点で別の盤面へは替えない）
            assertTrue("$tag 既定と同じ盤面か厳密にそろう", boosted.spreadAfter < base.spreadAfter ||
                boosted.schedule.map { it.toList() } == base.schedule.map { it.toList() })
            // boost なしは種が同じなら何度でも同じ盤面（決定的）
            val again = GroupCountEqualizer.apply(st, b, setOf(1), annealIters = iters, seed = seed)
            assertEquals(tag, base.schedule.map { it.toList() }, again.schedule.map { it.toList() })
        }
        assertTrue(annealed)
        assertTrue("長い走りを足しているなら、既定では届かない組のどれかで厳密によくなる", better > 0)
    }

    /** そろえる対象なし（選んだシフトに 2 人以上で比べる組が無い）は印 [GroupCountEqualizer.Result.noTarget] で見分けられる。 */
    @Test fun noTargetIsFlagged() {
        val sched = listOf(List(14) { 1 }, List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { 0 }, List(14) { 2 })
        val st = state(sched)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        val none = GroupCountEqualizer.apply(st, b, emptySet())
        assertTrue(none.noTarget)
        assertEquals(0, none.swaps)
        assertEquals(b.map { it.toList() }, none.schedule.map { it.toList() })
        assertTrue(!GroupCountEqualizer.apply(st, b).noTarget)
        // 対象はあるが動かせない（1 組ずつでは進めず、焼きなましもしない）＝対象なしではない
        val (st2, b2) = blockedBoard()
        val stuck = GroupCountEqualizer.apply(st2, b2, setOf(1), annealIters = 0)
        assertEquals(0, stuck.swaps)
        assertTrue(!stuck.noTarget)
    }

    /** 固定する回数が 1 件も無ければ組み直さず開始の盤面を返す（CP-SAT を呼ばない＝CP-SAT の無いホストでも null にならない）。 */
    @Test fun resolveWithNothingToFixReturnsTheStartBoard() {
        val sched = listOf(List(14) { 1 }, List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { 0 }, List(14) { 2 })
        val st = state(sched)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        assertTrue(GroupCountEqualizer.fixedCounts(Problem(st), b, emptySet()).all { it < 0 })
        val r = GroupCountEqualizer.resolveKeepingCounts(st, b, emptySet(), 1.0, 1) { false }
        assertTrue(r != null)
        assertEquals(b.map { it.toList() }, r!!.board.map { it.toList() })
        assertEquals(0L, r.accepted)
        assertEquals(r.before.total, r.after.total)
        assertTrue("走らせていない印", !r.ran)
    }

    /** 組み直しの採否の番兵: 個人の下限・上限からの外れ量が開始の盤面より増えた (職員,シフト) を数える（判定は採点の low/high と同じ）。 */
    @Test fun rangeOutGrownCountsOnlyNewOrDeeperBreaches() {
        // s0: 休 7・D 7。範囲は 休 7〜7・D 上限 6（開始から 1 超過）・A 下限 0（＝下限なしと同じ扱い）。s3 は範囲なし。
        val sched = listOf(List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { 0 }, List(14) { 0 }, List(14) { 2 })
        val st = state(sched, mapOf("0,0" to Range("7", "7"), "0,1" to Range("", "6"), "0,2" to Range("0", ""), "1,0" to Range("10", "")))
        val p = Problem(st)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        fun with(vararg set: Triple<Int, Int, Int>) = b.map { it.copyOf() }.toTypedArray().also { c -> for ((i, j, v) in set) c[i][j] = v }
        assertEquals(0, GroupCountEqualizer.rangeOutGrown(p, b, b))
        // 休→A: 休が 7 を割る（新しい下限割れ）。A は下限 0＝外れなし
        assertEquals(1, GroupCountEqualizer.rangeOutGrown(p, b, with(Triple(0, 1, 2))))
        // D→A: D が 7→6＝もとの上限超過が消える。増えた外れは無い
        assertEquals(0, GroupCountEqualizer.rangeOutGrown(p, b, with(Triple(0, 0, 2))))
        // 休→D: 休の下限割れと、D の上限超過が 1→2 に深まる＝2 件
        assertEquals(2, GroupCountEqualizer.rangeOutGrown(p, b, with(Triple(0, 1, 1))))
        // s1（休 14・下限 10）: 13 へ減っても範囲の中。10 を割れば 1 件。範囲の無い s3 はどう変えても 0
        assertEquals(0, GroupCountEqualizer.rangeOutGrown(p, b, with(Triple(1, 0, 1), Triple(3, 0, 0), Triple(3, 1, 1))))
        assertEquals(1, GroupCountEqualizer.rangeOutGrown(p, b, with(*(0..4).map { Triple(1, it, 1) }.toTypedArray())))
        // 開始に空きマスが 1 つある人（s0 の 0 日目）: 組み直しはそのマスを必ず埋める＝上限の側は 1 回ぶん広げて見る。
        //   D は 6 回（上限 6）から、空きを D で埋めた 7 回までは数えない。さらに 休→D で 8 回になれば 休の下限割れと合わせて 2 件。
        val e = with(Triple(0, 0, -1))
        fun from(vararg set: Triple<Int, Int, Int>) = e.map { it.copyOf() }.toTypedArray().also { c -> for ((i, j, v) in set) c[i][j] = v }
        assertEquals(0, GroupCountEqualizer.rangeOutGrown(p, e, from(Triple(0, 0, 1))))
        assertEquals(0, GroupCountEqualizer.rangeOutGrown(p, e, from(Triple(0, 0, 2))))
        assertEquals(2, GroupCountEqualizer.rangeOutGrown(p, e, from(Triple(0, 0, 1), Triple(0, 1, 1))))
    }

    /** 空きマス（-1）のある人の回数は固定しない（CP-SAT はマスを必ず埋める＝固定すると解なし）。全員にあれば固定が 1 件も無い＝対象はあるが組み直さない。 */
    @Test fun staffWithBlankCellsAreNotFixed() {
        val full = listOf(List(14) { 1 }, List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { 0 }, List(14) { 2 })
        fun blank(vararg who: Int) = full.mapIndexed { i, r -> if (i in who) r.take(13) + listOf(-1) else r }
        val st = state(blank(0, 1, 2))
        val eq = GroupCountEqualizer.apply(st, st.schedule.map { it.toIntArray() }.toTypedArray())
        assertTrue(!eq.noTarget); assertTrue(eq.swaps > 0)
        val r = GroupCountEqualizer.resolveKeepingCounts(st, eq.schedule, null, 1.0, 1) { false }!!
        assertTrue("走らせていない印", !r.ran)
        assertEquals(eq.schedule.map { it.toList() }, r.board.map { it.toList() })
        val one = state(blank(1))
        val fix = GroupCountEqualizer.fixedCounts(Problem(one), one.schedule.map { it.toIntArray() }.toTypedArray(), null)
        for (x in 0 until k) { assertEquals(-1, fix[k + x]); assertTrue(fix[x] >= 0 && fix[2 * k + x] >= 0) }
    }

    /** ずれがすでに 0（全員同じ回数）なら探さない＝盤面は変わらない（ブーストでも）。 */
    @Test fun zeroSpreadLeavesTheBoardAlone() {
        val sched = listOf(List(14) { it % 3 }, List(14) { (it + 1) % 3 }, List(14) { (it + 2) % 3 }, List(14) { 2 })
        val st = state(sched.map { it.take(12) + listOf(0, 0) })   // 12 日は 3 人で回し、残り 2 日は全員休＝3 人とも 休 6・D 4・A 4
        val b = st.schedule.map { it.toIntArray() }.toTypedArray()
        for (boost in listOf(false, true)) {
            // 探さない＝焼きなましの走りに入らない: 停止の合図を見るのは 1 組ずつの段の 1 回だけ（走りに入れば走りごとに見る）
            var asked = 0
            val r = GroupCountEqualizer.apply(st, b, boost = boost) { asked++; false }
            assertTrue("boost=$boost 停止の合図を見た回数 $asked", asked <= 2)
            assertEquals(0L, r.spreadBefore); assertEquals(0L, r.spreadAfter)
            assertEquals(0, r.swaps)
            assertTrue(!r.noTarget)
            assertEquals(b.map { it.toList() }, r.schedule.map { it.toList() })
        }
    }

    @Test fun onlyPickedShiftsAreTargeted() {
        // D だけ選ぶ: D の差は縮むが、A だけの偏りのための入れ替えはしない
        val sched = listOf(List(14) { 1 }, List(14) { 0 }, List(14) { 2 }, List(14) { 0 })
        val st = state(sched)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        val onlyA = GroupCountEqualizer.apply(st, b, setOf(2))
        val onlyD = GroupCountEqualizer.apply(st, b, setOf(1))
        val d = (0..2).map { i -> onlyD.schedule[i].count { it == 1 } }
        assertTrue("D の差が縮む: $d", d.max() - d.min() <= 1)
        val a = (0..2).map { i -> onlyA.schedule[i].count { it == 2 } }
        assertTrue("A の差が縮む: $a", a.max() - a.min() <= 1)
        assertEquals(0, GroupCountEqualizer.apply(st, b, emptySet()).swaps)
    }

    /** そろえる対象に効いていない入れ替えは押す前へ戻す（[GroupCountEqualizer.dropIdleSwaps]）。D だけをそろえる盤面で、
     *  効いている入れ替え（0 日目の D）は残し、D に無関係な入れ替え（1 日目）と、1 つずつでは s3 の休の範囲（4 回固定）を外れるので
     *  2 つまとめてしか戻せない入れ替え（2・3 日目）は戻す。 */
    @Test fun idleSwapsAreRevertedAndUsefulOnesKept() {
        val sched = listOf(
            listOf(1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0),
            listOf(0, 2, 0, 2, 0, 2, 0, 2, 0, 2, 0, 2, 0, 2),
            listOf(2, 0, 2, 0, 1, 1, 1, 1, 2, 0, 2, 0, 2, 0),
            listOf(2, 2, 0, 2, 2, 0, 2, 2, 0, 2, 2, 0, 2, 2),
        )
        val st = state(sched, mapOf("3,0" to Range("4", "4")))
        val p = Problem(st)
        val base = sched.map { it.toIntArray() }.toTypedArray()
        val bb = base.map { it.copyOf() }.toTypedArray()
        bb[0][0] = 0; bb[1][0] = 1   // 効いている: s0 の D を s1 へ
        bb[1][1] = 0; bb[2][1] = 2   // 無関係: s1 の A と s2 の休
        bb[2][2] = 0; bb[3][2] = 2   // s3 の休が 1 つ減る
        bb[2][3] = 2; bb[3][3] = 0   // s3 の休が 1 つ戻る
        val elig = GroupCountEqualizer.eligible(p, setOf(1), Array(4) { i -> IntArray(k) { x -> bb[i].count { it == x } } })
        assertEquals(6, GroupCountEqualizer.dropIdleSwaps(p, base, bb, elig))
        val want = base.map { it.copyOf() }.toTypedArray().also { it[0][0] = 0; it[1][0] = 1 }
        assertEquals(want.map { it.toList() }, bb.map { it.toList() })
    }

    /** D だけをそろえると、D の動かない日は押す前のまま（範囲も必須も無い盤面＝D を含まない入れ替えはすべて戻せる）。
     *  ずれは小さくなり、日ごとの人数は不変、同じ種なら同じ盤面（決定的）。boost あり・なしの両方。 */
    @Test fun daysWithoutAPickedShiftMoveStayAsTheyWere() {
        val rng = Random(7)
        var annealed = 0
        repeat(6) { n ->
            val sched = List(6) { List(14) { rng.nextInt(k) } }
            val st = state(sched)
            val b = sched.map { it.toIntArray() }.toTypedArray()
            for (boost in listOf(false, true)) {
                val greedy = GroupCountEqualizer.apply(st, b, setOf(1), annealIters = 0)
                val r = GroupCountEqualizer.apply(st, b, setOf(1), annealIters = 20_000, seed = n + 1L, boost = boost)
                val tag = "盤面 $n boost=$boost"
                assertTrue(tag, r.spreadAfter <= greedy.spreadAfter)
                if (r.spreadAfter < greedy.spreadAfter) annealed++
                assertEquals(tag, dayCounts(b, 14), dayCounts(r.schedule, 14))
                for (j in 0 until 14) {
                    val moved = (0 until 6).filter { r.schedule[it][j] != b[it][j] }
                    assertTrue("$tag ${j}日目: D の動かない入れ替えが残った", moved.isEmpty() || moved.any { b[it][j] == 1 || r.schedule[it][j] == 1 })
                }
                assertEquals(tag, (0 until 6).sumOf { i -> (0 until 14).count { r.schedule[i][it] != b[i][it] } }.let { (it + 1) / 2 }, r.swaps)
                if (n == 0) {   // 決定性は 1 盤面で足りる（6 盤面ぶん回すとこの 1 本で約 55 秒かかった）
                    val again = GroupCountEqualizer.apply(st, b, setOf(1), annealIters = 20_000, seed = n + 1L, boost = boost)
                    assertEquals(tag, r.schedule.map { it.toList() }, again.schedule.map { it.toList() })
                }
            }
        }
        assertTrue("焼きなましが効く盤面が 1 つも無い", annealed > 0)
    }

    @Test fun monthWideChainWhenSingleSwapsAreBlocked() {
        // 休は 2 人とも 7 回固定。偶数日の D↔休 は 1 組では休の範囲を外れ、奇数日の 休↔A は D が動かない
        // → 偶数日と奇数日の 2 組を合わせて初めて D がそろう（焼きなまし）。s2 は D 不可・A 14 回固定で動かない。
        val sched = listOf(List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { if (it % 2 == 0) 0 else 2 }, List(14) { 2 })
        val range = mapOf("0,0" to Range("7", "7"), "1,0" to Range("7", "7"), "2,1" to Range("0", "0"), "2,2" to Range("14", "14"))
        val st = state(sched, range)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        assertEquals(0, GroupCountEqualizer.apply(st, b, setOf(1), annealIters = 0).swaps)
        val r = GroupCountEqualizer.apply(st, b, setOf(1))
        val d = (0..1).map { i -> r.schedule[i].count { it == 1 } }
        assertTrue("D の差が 1 以内: $d", kotlin.math.abs(d[0] - d[1]) <= 1)
        assertEquals(listOf(7, 7), (0..1).map { i -> r.schedule[i].count { it == 0 } })
        assertEquals(dayCounts(b, 14), dayCounts(r.schedule, 14))
    }

    @Test fun threePersonRotationWhenEveryPairSwapIsBlocked() {
        // 休・D・A・B の 4 種。上限 0 で s0 は B 不可・s1 は D 不可・s2 は A 不可。毎日 s0=D・s1=A・s2=B
        // → どの 2 人の入れ替えも誰かに置けないシフトが入る。3 人の回し（s0←A・s1←B・s2←D）だけが D を s0 から s2 へ渡せる。
        val st = MagiState(
            startDate = "2026-12-01", endDate = "2026-12-14",
            shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("D", "D", "", ""), Shift("A", "A", "", ""), Shift("B", "B", "", "")),
            groups = listOf(Group("G0", "G0")), staff = (0..2).map { Staff("s$it", 0, 0) },
            use2Patterns = false, groupShift = listOf(List(4) { 1 }), groupShiftApt = listOf(List(4) { "" }),
            schedule = listOf(List(14) { 1 }, List(14) { 2 }, List(14) { 3 }), wishes = emptyMap(),
            staffRange = mapOf("0,3" to Range("0", "0"), "1,1" to Range("0", "0"), "2,2" to Range("0", "0")),
            needDay1 = emptyMap(), needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
            cons41 = emptyList(), cons42 = emptyList(),
        )
        val b = st.schedule.map { it.toIntArray() }.toTypedArray()
        assertEquals(0, GroupCountEqualizer.apply(st, b, setOf(1), annealIters = 0).swaps)
        val r = GroupCountEqualizer.apply(st, b, setOf(1))
        val d = listOf(0, 2).map { i -> r.schedule[i].count { it == 1 } }
        assertTrue("D の差が 1 以内: $d", kotlin.math.abs(d[0] - d[1]) <= 1)
        for (j in 0 until 14) {
            assertEquals(setOf(1, 2, 3), (0..2).map { r.schedule[it][j] }.toSet())   // 日ごとの人数は不変
            assertTrue(r.schedule[0][j] != 3 && r.schedule[1][j] != 1 && r.schedule[2][j] != 2)   // 置けないシフトは入らない
        }
    }

    @Test fun crossGroupPartnerMovesCountsTheOwnGroupCannot() {
        // 休・D・A・B。G0＝s0・s1・s2、G1＝s3。毎日 s0=D・s1=A・s2=A・s3=B。s1・s2 は B を置けず（上限 0）、s0 は A を置けない＝
        // G0 の中ではどう入れ替えても D は s0 から動かない。G1 の s3 を介した 3 人の回し（s0←B・s3←A・s1←D）だけが D を渡せる。
        val st = MagiState(
            startDate = "2026-12-01", endDate = "2026-12-14",
            shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("D", "D", "", ""), Shift("A", "A", "", ""), Shift("B", "B", "", "")),
            groups = listOf(Group("G0", "G0"), Group("G1", "G1")), staff = (0..3).map { Staff("s$it", if (it < 3) 0 else 1, 0) },
            use2Patterns = false, groupShift = listOf(List(4) { 1 }, List(4) { 1 }), groupShiftApt = listOf(List(4) { "" }, List(4) { "" }),
            schedule = listOf(List(14) { 1 }, List(14) { 2 }, List(14) { 2 }, List(14) { 3 }), wishes = emptyMap(),
            staffRange = mapOf("0,2" to Range("0", "0"), "1,3" to Range("0", "0"), "2,3" to Range("0", "0")),
            needDay1 = emptyMap(), needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
            cons41 = emptyList(), cons42 = emptyList(),
        )
        val b = st.schedule.map { it.toIntArray() }.toTypedArray()
        assertEquals(0, GroupCountEqualizer.apply(st, b, setOf(1), annealIters = 0).swaps)
        val r = GroupCountEqualizer.apply(st, b, setOf(1))
        val d = (0..2).map { i -> r.schedule[i].count { it == 1 } }
        assertTrue("G0 の D が 1 人に偏らない: $d", d.max() - d.min() < 14)
        assertEquals(dayCounts(b, 14), dayCounts(r.schedule, 14))
        for (j in 0 until 14) assertTrue(r.schedule[0][j] != 2 && r.schedule[1][j] != 3 && r.schedule[2][j] != 3)
    }

    @Test fun keepsWishesRangesAndNeverAddsHard() {
        val rng = Random(11)
        repeat(30) {
            val sched = List(5) { List(14) { rng.nextInt(k) } }
            val wishes = mapOf("0,0" to 1, "1,3" to 0)
            val range = mapOf("1,1" to Range("2", "4"))
            val st = state(sched, range, wishes)
            val b = sched.map { it.toIntArray() }.toTypedArray()
            val before = UnifiedViolationChecker.check(st, b)
            val r = GroupCountEqualizer.apply(st, b)
            val after = UnifiedViolationChecker.check(st, r.schedule)
            assertTrue(after.hard <= before.hard)
            assertTrue(r.spreadAfter <= r.spreadBefore)
            if (b[0][0] == 1) assertEquals(1, r.schedule[0][0])
            if (b[1][3] == 0) assertEquals(0, r.schedule[1][3])
            fun out(s: Array<IntArray>) = s[1].count { it == 1 }.let { maxOf(0, 2 - it) + maxOf(0, it - 4) }
            assertTrue(out(r.schedule) <= out(b))
            assertEquals(dayCounts(b, 14), dayCounts(r.schedule, 14))
        }
    }

    @Test fun lowersCheckerFairOnRealData() {
        // ずれは採点の fair と同じ物差し＝押したあとチェッカーの fair が増えない・必須が増えない
        for (name in listOf("golden_state.json", "oct2026_grid_state.json")) {
            val st = com.magi.app.model.StateParser.parse(javaClass.classLoader!!.getResource(name)!!.readText())!!
            val b = normalizeSchedule(st.schedule.map { it.toIntArray() }.toTypedArray(), Problem(st))
            val before = UnifiedViolationChecker.check(st, b)
            val t0 = System.currentTimeMillis()
            val r = GroupCountEqualizer.apply(st, b)
            val after = UnifiedViolationChecker.check(st, r.schedule)
            println("$name fair ${before.breakdown["fair"]}->${after.breakdown["fair"]} spread ${r.spreadBefore}->${r.spreadAfter} swaps ${r.swaps} ${System.currentTimeMillis() - t0}ms")
            assertTrue(name, (after.breakdown["fair"] ?: 0) <= (before.breakdown["fair"] ?: 0))
            assertTrue(name, after.hard <= before.hard)
        }
    }

    @Test fun resolveFixesOnlyMultiMemberGroups() {
        // G0＝s0〜s2（3 人）、G1＝s3（1 人）。固定するのは G0 の人の D・A・休 だけ、s3 は固定しない。D だけ選べば D だけ。
        val sched = listOf(List(14) { 1 }, List(14) { 0 }, List(14) { 2 }, List(14) { 1 })
        val st = state(sched)
        val p = Problem(st)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        val all = GroupCountEqualizer.fixedCounts(p, b, null)
        assertEquals(14, all[0 * k + 1]); assertEquals(0, all[1 * k + 1]); assertEquals(14, all[2 * k + 2])
        for (kk in 0 until k) assertEquals(-1, all[3 * k + kk])
        val onlyD = GroupCountEqualizer.fixedCounts(p, b, setOf(1))
        assertEquals(14, onlyD[0 * k + 1]); assertEquals(-1, onlyD[0 * k + 0]); assertEquals(-1, onlyD[0 * k + 2])
    }

    @Test fun staffWithAnEmptyCellAreCountedAsUnfixed() {
        // G0＝s0〜s2（3 人）、G1＝s3（1 人）。s1 と s3 に空きマス。数えるのは固定の対象（2 人以上のグループ）の s1 だけ。
        val sched = listOf(List(14) { 1 }, List(14) { if (it == 3) -1 else 0 }, List(14) { 2 }, List(14) { if (it == 0) -1 else 1 })
        val p = Problem(state(sched))
        val b = sched.map { it.toIntArray() }.toTypedArray()
        assertEquals(1, GroupCountEqualizer.unfixedForEmpty(p, b, null))
        assertEquals(1, GroupCountEqualizer.unfixedForEmpty(p, b, setOf(1)))
        assertEquals(0, GroupCountEqualizer.unfixedForEmpty(p, b, emptySet()))
        // fixedCounts と同じ人: 数えた人は全シフト -1、数えない G0 の人は固定あり。
        val fix = GroupCountEqualizer.fixedCounts(p, b, null)
        for (kk in 0 until k) assertEquals(-1, fix[1 * k + kk])
        assertTrue(fix[0 * k + 1] >= 0 && fix[2 * k + 2] >= 0)
        // 空きマスが無ければ 0。
        val full = listOf(List(14) { 1 }, List(14) { 0 }, List(14) { 2 }, List(14) { 1 }).map { it.toIntArray() }.toTypedArray()
        assertEquals(0, GroupCountEqualizer.unfixedForEmpty(p, full, null))
    }

    @Test fun countsStaffHoldingAShiftTheyCannotTakeNewly() {
        // fair の母集団は「置ける人、またはいま入っている人」。s0 は D の上限 0 なのに 6 回入っていて、置けるのは s1 だけ
        // （s2 も D の上限 0・0 回）。旧: 置ける人だけを数えて 1 人＝この組を外し、D を s1 へ回さなかった。
        val sched = listOf(List(14) { if (it < 6) 1 else 0 }, List(14) { 0 }, List(14) { 2 }, List(14) { 0 })
        val range = mapOf("0,1" to Range("", "0"), "2,1" to Range("", "0"))
        val st = state(sched, range)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        val before = UnifiedViolationChecker.check(st, b)
        val r = GroupCountEqualizer.apply(st, b, setOf(1))
        val after = UnifiedViolationChecker.check(st, r.schedule)
        assertTrue(r.swaps > 0)
        assertTrue("s0 の D が減る", r.schedule[0].count { it == 1 } < 6)
        assertTrue("fair が増えない", (after.breakdown["fair"] ?: 0) <= (before.breakdown["fair"] ?: 0))
        assertTrue(after.hard <= before.hard)
        assertEquals(dayCounts(b, 14), dayCounts(r.schedule, 14))
    }

    @Test fun stopsWhenAsked() {
        // 停止の合図で、1 組ずつの段も焼きなましも走らずに戻る（［そろえて組み直す］の停止が効く）
        val sched = listOf(List(14) { 1 }, List(14) { if (it % 2 == 0) 1 else 0 }, List(14) { 0 }, List(14) { 2 })
        val st = state(sched)
        val b = sched.map { it.toIntArray() }.toTypedArray()
        val r = GroupCountEqualizer.apply(st, b) { true }
        assertEquals(0, r.swaps)
        assertEquals(b.map { it.toList() }, r.schedule.map { it.toList() })
    }
}
