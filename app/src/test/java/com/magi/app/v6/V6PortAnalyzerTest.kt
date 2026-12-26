package com.magi.app.v6

import com.magi.app.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class V6PortAnalyzerTest {
    @Test
    fun v6OverviewComputesAptAndRisk() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-03",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "1")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = true,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "2")),
            schedule = listOf(listOf(1, 1, 1), listOf(0, 0, 0)),
            wishes = emptyMap(),
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val report = UnifiedViolationChecker.check(st)
        val v6 = V6PortAnalyzer.analyze(st, st.schedule.toIntArray2D(), report)
        assertEquals(3, v6.demand)
        assertEquals(100, v6.coveragePct)
        assertTrue(v6.aptPenalty > 0.0)
        assertTrue(v6.sanityNotes.any { it.contains("groupShiftApt") })
    }

    // [実バグ修正の回帰] diagnoseCoverage が need1 のみを見て miss=need1-got を計算していたため、
    // need1 未設定・need2 単独定義（Problem.covUCell の「片方定義=その値」対応セル）の covU 違反が
    // 診断から丸ごと消えていた。need1="" / need2="2" で1人しか配置しない盤面を使い、
    // covUCell（source of truth）どおり不足1として検出されることを固定する。
    @Test
    fun diagnoseCoverageCatchesNeed2OnlyShortfall() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "", "2")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = true,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "")),
            schedule = listOf(listOf(1), listOf(0)),
            wishes = emptyMap(),
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val diag = V6PortAnalyzer.diagnoseCoverage(st)
        assertEquals(1, diag.totalShortfall)
        assertEquals(1, diag.shortfalls.size)
        val sf = diag.shortfalls.single()
        assertEquals(1, sf.shiftIndex)
        assertEquals(1, sf.got)
        assertEquals(1, sf.miss)
    }

    // [3.263.0, 600秒改善ゼロの深い停滞調査で判明] 「玉突き」判定は1ホップ(直接移動が別のcovUを
    // 生むか)のみで、その先が実際に埋まる保証がなかった。実データ(findCovUChainを200 seed総当たり)
    // で「玉突き候補はいるが下流の唯一の候補が希望固定で誰も動けない」真の壁を確認したため、
    // findCovUChainで実在を検証してから案内を出し分けるよう修正。この2件は同一形状(X の covU、
    // Aが唯一の直接候補でYを空けるとcascade、CがYを埋める唯一の depth2 候補)で、Cの希望有無だけを
    // 変え、chainVerified の有無で案内文が変わることを固定する。
    private fun cascadeChainState(cWished: Boolean): MagiState = MagiState(
        startDate = "2026-08-01", endDate = "2026-08-01",
        shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("X", "X", "1", ""), Shift("Y", "Y", "1", "")),
        groups = listOf(Group("GA", "GA"), Group("GC", "GC")),
        staff = listOf(Staff("A", 0), Staff("C", 1)),
        use2Patterns = false,
        groupShift = listOf(listOf(1, 1, 1), listOf(1, 0, 1)),   // GA:休/X/Y可 / GC:休/Y可(Xは不可)
        groupShiftApt = listOf(listOf("", "", ""), listOf("", "", "")),
        schedule = listOf(listOf(2), listOf(0)),                 // A=Y, C=休
        wishes = if (cWished) mapOf("1,0" to 0) else emptyMap(), // Cが休に希望固定
        staffRange = emptyMap(),
        needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
        cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
    )

    // [3.642.0/UX監査 高1] 玉突きが実在する枠は chainVerified を値として持ち、複数人の手順を取り出せる
    @Test
    fun chainVerifiedShortfallYieldsAMultiPersonChainFix() {
        val state = cascadeChainState(cWished = false)
        val sf = V6PortAnalyzer.diagnoseCoverage(state).shortfalls.single { it.shiftIndex == 1 }
        assertTrue("玉突きが実在する枠は値として持つ", sf.chainVerified)
        val sched = state.schedule.map { it.toIntArray() }.toTypedArray()
        val ops = V6PortAnalyzer.chainFixOps(cachedProblem(state), sched, sf.shiftIndex, sf.dayIndex)
        assertTrue("手順が取り出せる", ops != null)
        assertTrue("複数人の入替（2コマ以上）", ops!!.size >= 2)
        val work = sched.copy2D()
        for (op in ops) work[op.staff][op.day] = op.toShift
        val before = UnifiedViolationChecker.check(state, sched)
        val after = UnifiedViolationChecker.check(state, work)
        assertTrue("手順を適用すると人員不足が減る", (after.breakdown["covU"] ?: 0) < (before.breakdown["covU"] ?: 0))
    }

    @Test
    fun diagnoseCoverageConfirmsCascadeWhenChainActuallyResolves() {
        val diag = V6PortAnalyzer.diagnoseCoverage(cascadeChainState(cWished = false))
        val sf = diag.shortfalls.single { it.shiftIndex == 1 }
        assertTrue("玉突き候補が本当に解消できるときは従来どおりの案内",
            sf.reason.contains("複数人を順に入れ替える手（玉突き）") && sf.reason.contains("必要"))
        assertTrue("「どう組んでも解消できません」は出さない", !sf.reason.contains("どう組んでも"))
    }

    @Test
    fun diagnoseCoverageWarnsWhenCascadeIsBlockedByDownstreamWish() {
        // Cが唯一のdepth2候補だが休へ希望固定＝findCovUChainの候補から除外され連鎖が完成しない。
        // [3.692.0] この日は X と Y の 2 席に置ける人が A だけ＝日の証明が立つので、「試した範囲」でなく証明つきの充足不可と言う。
        val diag = V6PortAnalyzer.diagnoseCoverage(cascadeChainState(cWished = true))
        val sf = diag.shortfalls.single { it.shiftIndex == 1 }
        assertTrue(sf.dayProof && !sf.searchMiss)
        assertTrue(sf.reason.startsWith(V6PortAnalyzer.DAY_PROOF_REASON) && !sf.reason.contains("担当を追加"))
    }

    /**
     * [3.344.0] 「充足可能N枠」というサマリと「いまの希望のままではどう組んでも解消できません」という
     * 説明が**同じ枠に同時に出ていた**。`verdict` は「担当できる人数 >= 必要数」の静的判定なので
     * FIXABLE のまま残すのが正しい（希望を1件変えれば直りうる）が、それだけを数えたサマリは
     * 説明と矛盾する。実データ（real/user）でも `充足可能=3 不能=0` と出しながら3枠とも
     * 「どう組んでも解消できません」だった。判定を文字列でなく値（`blockedNow`）として持たせる。
     */
    @Test
    fun blockedNowSeparatesStaticCapacityFromWhatCanActuallyBeFilledNow() {
        val blocked = V6PortAnalyzer.diagnoseCoverage(cascadeChainState(cWished = true))
        val sfB = blocked.shortfalls.single { it.shiftIndex == 1 }
        // [3.692.0] 枠単独では足りるが日の証明が立つ＝INFEASIBLE（dayProof）。blockedNow とは二重に数えない。
        assertEquals(CoverageVerdict.INFEASIBLE, sfB.verdict)
        assertTrue(sfB.dayProof && !sfB.blockedNow)
        assertEquals("サマリと説明が一致する", 1, blocked.infeasibleSlots)
        assertTrue("この盤面は探索を続けても covU が減らない", blocked.allBlockedNow)

        val fixable = V6PortAnalyzer.diagnoseCoverage(cascadeChainState(cWished = false))
        val sfF = fixable.shortfalls.single { it.shiftIndex == 1 }
        assertTrue("玉突きが実在するなら『今は不能』とは言わない", !sfF.blockedNow)
        assertEquals(0, fixable.blockedNowSlots)
        assertTrue("再実行で解消し得る盤面を『減りません』と断定しない", !fixable.allBlockedNow)
    }

    // [人員過剰(covO)の「なぜ減らないか」診断] 在勤2人のうち誰も希望固定・禁止連続に阻まれない盤面では
    // 「動かせる」人数が過剰人数と一致し、解消可能ヒントが出ることを固定する。
    @Test
    fun diagnoseCoverageMarksFreelyRelievableSurplus() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = false,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "")),
            schedule = listOf(listOf(1), listOf(1)),   // 両者ともA（必要1に対し現状2＝過剰1、休へ動かす余地あり）
            wishes = emptyMap(),
            // [2026-08-27, covO 1→5 で fair 版の反例が崩れたため差替] 旧: staffRange 空で「休へ動かすと
            //   fair(重み1)が悪化し covO(旧重み1)の改善を上回る」という trade-off だったが、covO=5 では
            //   その差し引きが逆転し moved が改善してしまう（fair の swing は covO の重みに関わらず一定な
            //   ので、covO 側を重くするほど「動かさない方が良い」側の反例が壊れやすい）。
            //   high(45) は covO(5)よりずっと重く設計されている（このセッションの覚書どおり covO は
            //   high/low を上書きしない位置づけ）ため、休（shift0）側に個人上限0を課して「動かすと
            //   high が立つ」形にすれば、covO の重みが今後さらに動いても崩れにくい。
            staffRange = mapOf("0,0" to Range("0", "0"), "1,0" to Range("0", "0")),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val diag = V6PortAnalyzer.diagnoseCoverage(st)
        assertEquals(1, diag.totalSurplus)
        assertEquals(1, diag.surpluses.size)
        val sp = diag.surpluses.single()
        assertEquals(1, sp.shiftIndex)
        assertEquals(2, sp.got)
        assertEquals(1, sp.excess)
        assertTrue(sp.reason.contains("動かせる2人"))
        // [3.406.0] **旧テストは over-promise を固定していた**。まず前提（この手は本当に改善しない）を
        //   engine で確かめてから、文言を固定する。休（shift0）の個人上限0により、動かすと
        //   high(重み45) が立ち、covO(重み5)の改善では割に合わない＝betterReport は必ず拒否する。
        val moved = UnifiedViolationChecker.check(st, arrayOf(intArrayOf(0), intArrayOf(1)))
        val base = UnifiedViolationChecker.check(st, arrayOf(intArrayOf(1), intArrayOf(1)))
        assertTrue("1人動かす手は目的関数を改善しない", !betterReport(moved, base))
        assertTrue(sp.reason.contains("最適化は採用しません"))
        assertTrue(!sp.reason.contains("解消できます"))
        assertEquals("high", sp.blockedFamily)
    }

    /**
     * [3.406.0] 断言してよいのは**実際に目的関数が良くなるときだけ**。上と同じ形でも、2名を
     * 別グループにすると fair は m<2 で対象外になり、covO 1→0 が純粋な改善になる
     * （実測: before total=3 → after total=2・betterReport=true）。このときだけ
     * 「『変更案を探す』で解消できます」と言い、主因は付けない。
     */
    @Test
    fun diagnoseCoveragePromisesAFixOnlyWhenTheObjectiveActuallyImproves() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "")),
            groups = listOf(Group("G0", "G0"), Group("G1", "G1")),
            staff = listOf(Staff("s0", 0), Staff("s1", 1)),
            use2Patterns = false,
            groupShift = listOf(listOf(1, 1), listOf(1, 1)),
            groupShiftApt = listOf(listOf("", ""), listOf("", "")),
            schedule = listOf(listOf(1), listOf(1)),
            wishes = emptyMap(),
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val moved = UnifiedViolationChecker.check(st, arrayOf(intArrayOf(0), intArrayOf(1)))
        val base = UnifiedViolationChecker.check(st, arrayOf(intArrayOf(1), intArrayOf(1)))
        assertTrue("1人動かす手は目的関数を改善する", betterReport(moved, base))
        val sp = V6PortAnalyzer.diagnoseCoverage(st).surpluses.single()
        assertTrue(sp.reason.contains("解消できます"))
        assertNull(sp.blockedFamily)
    }

    // 両者とも希望固定（希望どおりに配置済み＝pref違反ゼロ）だと、動かすと希望未充足に化けるため
    // 「動かせる」人数は0になり、希望調整が必要という理由が出ることを固定する
    // （実機ログで「回数制限のない有が増えない」問い合わせの根本原因の再現）。
    @Test
    fun diagnoseCoverageMarksWishPinnedSurplusAsUnmovable() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = false,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "")),
            schedule = listOf(listOf(1), listOf(1)),
            wishes = mapOf("0,0" to 1, "1,0" to 1),   // 両者ともAを希望固定
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val diag = V6PortAnalyzer.diagnoseCoverage(st)
        assertEquals(1, diag.totalSurplus)
        val sp = diag.surpluses.single()
        assertEquals(1, sp.excess)
        assertTrue(sp.reason.contains("本人の希望2人"))
        assertTrue(sp.reason.contains("希望"))
    }

    /** [3.515.0] 同日1手はs0のA下限(1〜1)を割るため改善しないが、別日への付け替え
     *  （day0 A→休・day1 休→Aを同時に）ならA回数を保ったまま解消できる＝deepSurplus=trueのときだけ
     *  FixSuggesterがこれを見つけることを固定する。 */
    @Test
    fun diagnoseCoverageDeepSurplusFindsCrossDayRelocationSameDayMissed() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-02",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "1")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = false,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "")),
            schedule = listOf(listOf(1, 0), listOf(1, 0)),   // day0: s0=A,s1=A(過剰1) / day1: 二人とも休(Aが不足1)
            wishes = emptyMap(),
            // 両者ともAは月合計ちょうど1回＝同日1手（相方だけ休へ動かす）はどちらを選んでも低下側の下限を割る。
            staffRange = mapOf("0,1" to Range("1", "1"), "1,1" to Range("1", "1")),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val shallow = V6PortAnalyzer.diagnoseCoverage(st, deepSurplus = false).surpluses.single()
        assertTrue("同日1手のみでは改善なしと正しく判定", shallow.reason.contains("最適化は採用しません"))
        assertFalse(shallow.reason.contains("解消できます"))

        val deep = V6PortAnalyzer.diagnoseCoverage(st, deepSurplus = true).surpluses.single()
        assertTrue("別日の付け替えで見つかる改善を案内する", deep.reason.contains("他の職員や別日と組み合わせれば"))
        assertTrue(deep.reason.contains("解消できます"))
    }

    /** [3.515.0] includeSurplus=false は過剰(covO)診断を丸ごと省く（ViolationComponentRepair等、
     *  shortfallsしか読まない内部呼出の無駄を無くすためのゲート）。 */
    @Test
    fun diagnoseCoverageIncludeSurplusFalseSkipsSurplusComputation() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = false,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "")),
            schedule = listOf(listOf(1), listOf(1)),
            wishes = emptyMap(),
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val withSurplus = V6PortAnalyzer.diagnoseCoverage(st, includeSurplus = true)
        assertEquals(1, withSurplus.totalSurplus)
        val without = V6PortAnalyzer.diagnoseCoverage(st, includeSurplus = false)
        assertEquals(0, without.totalSurplus)
        assertTrue(without.surpluses.isEmpty())
    }

    // ==== [3.280.0] 禁止連続(c3n)の「なぜ崩せないか」診断 ====

    private fun forbiddenState(
        schedule: List<List<Int>>,
        cons3n: List<C3Row>,
        wishes: Map<String, Int> = emptyMap(),
        shifts: List<Shift> = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("X", "X", "", ""), Shift("Y", "Y", "", "")),
        staff: List<Staff> = listOf(Staff("s0", 0)),
        groupShift: List<List<Int>> = listOf(List(3) { 1 }),
        cons3w: List<com.magi.app.model.C3wRow> = emptyList(),
    ): MagiState {
        val days = schedule[0].size
        return MagiState(
            startDate = "2026-01-01", endDate = "2026-01-" + days.toString().padStart(2, '0'),
            shifts = shifts, groups = List(groupShift.size) { Group("G$it", "G$it") },
            staff = staff, use2Patterns = false,
            groupShift = groupShift, groupShiftApt = groupShift.map { g -> g.map { "" } },
            schedule = schedule, wishes = wishes, staffRange = emptyMap(),
            needDay1 = emptyMap(), needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(),
            cons3n = cons3n, cons3m = emptyList(), cons3mn = emptyList(),
            cons41 = emptyList(), cons42 = emptyList(), cons3w = cons3w,
        )
    }

    // 外部レビュー R3: 前日セルの代替が全て c3w（希望の前日に禁止）を作る＝正味 HARD は減らない。
    @Test
    fun diagnoseForbiddenRunsCountsC3wCreatedByAlternative() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1)),
            cons3n = listOf(C3Row(listOf("X", "X"))),
            wishes = mapOf("0,1" to 1),
            cons3w = listOf(com.magi.app.model.C3wRow("X", "休"), com.magi.app.model.C3wRow("X", "Y")),
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val run = diag.runs.single()
        assertTrue(run.cells.none { it.escape == ForbiddenCellEscape.FREE })
        assertTrue(diag.allBlocked)
    }

    // 需要も希望も無い盤面の禁止連続は、どのセルも休へ変えるだけで安全に崩せる＝FREE。
    // FREE を含む run は「『変更案を探す』で直せる」と案内される（もし残っていたら探索未到達の本物のシグナル）。
    @Test
    fun diagnoseForbiddenRunsMarksFreelyBreakableRunAsEscapable() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 0)),               // X X 休 → [X,X] が1件
            cons3n = listOf(C3Row(listOf("X", "X"))),
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        assertEquals(1, diag.totalRuns)
        val run = diag.runs.single()
        assertTrue("安全な代替がある run は escapable", run.escapable)
        assertTrue(run.cells.any { it.escape == ForbiddenCellEscape.FREE })
        assertTrue("変更案を探すへの案内", run.hint.contains("『変更案を探す』で直せます"))
    }

    // 両セルとも本人希望どおり＝動かすと c3n −1 / pref +1 で HARD 件数が減らず、探索は希望セルを動かさない（設計どおり）。
    // 全セル PINNED → 構造的に崩せないことを正直に案内する（実機 c3n=1 が67エポック不動だった穴の再現）。
    @Test
    fun diagnoseForbiddenRunsReportsWishPinnedRunAsStructurallyBlocked() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 0)),
            cons3n = listOf(C3Row(listOf("X", "X"))),
            wishes = mapOf("0,0" to 1, "0,1" to 1),           // 両セルとも X を希望固定
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val run = diag.runs.single()
        assertTrue("全セル希望固定", run.cells.all { it.escape == ForbiddenCellEscape.PINNED })
        assertTrue(diag.allBlocked)
        assertTrue("希望固定の明示と対処の案内", run.hint.contains("本人の希望") && run.hint.contains("残ります"))
    }

    // 手で固定したセルは「本人希望」と言わない（直す場所は勤務表の固定）。旧: 手動固定も「本人と相談して希望を調整」と案内した。
    @Test
    fun manuallyPinnedForbiddenRunIsNotCalledAWish() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 0)),
            cons3n = listOf(C3Row(listOf("X", "X"))),
            wishes = mapOf("0,0" to 1),
        ).copy(manualPins = listOf(com.magi.app.model.ManualPin(0, 1, 1)))
        val run = V6PortAnalyzer.diagnoseForbiddenRuns(st).runs.single()
        assertTrue(run.cells.all { it.escape == ForbiddenCellEscape.PINNED })
        assertTrue(run.cells[1].detail, run.cells[1].detail.startsWith("手で固定=X"))
        assertTrue(run.cells[0].detail, run.cells[0].detail.startsWith("本人希望=X"))
        assertTrue(run.hint, run.hint.contains("手で固定したマス: ") && run.hint.contains("本人の希望: "))
        assertTrue(run.hint, run.hint.contains("残ります。勤務表で手の固定を外すか、本人と相談して希望を1件調整してください"))
        assertEquals(listOf(false, true), run.cells.map { it.byHand })
        val handOnly = V6PortAnalyzer.diagnoseForbiddenRuns(st.copy(wishes = emptyMap(),
            manualPins = listOf(com.magi.app.model.ManualPin(0, 0, 1), com.magi.app.model.ManualPin(0, 1, 1)))).runs.single()
        assertTrue(handOnly.hint, handOnly.certified && handOnly.hint.contains("残ります。勤務表で手の固定を外してください"))
    }

    // 希望と手の固定が同じマスに重なっていたら、固定を外すだけでは崩せない＝両方を言う。固定だけのマスがあれば、それを外せば足りる。
    @Test
    fun aCellHeldByBothAWishAndAPinNeedsBothChanges() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 0)),
            cons3n = listOf(C3Row(listOf("X", "X"))),
            wishes = mapOf("0,0" to 1, "0,1" to 1),
        ).copy(manualPins = listOf(com.magi.app.model.ManualPin(0, 0, 1), com.magi.app.model.ManualPin(0, 1, 1)))
        val run = V6PortAnalyzer.diagnoseForbiddenRuns(st).runs.single()
        assertTrue(run.cells[0].detail, run.cells.all { it.byHand && it.alsoWish && it.detail.startsWith("本人希望と手の固定=X") })
        assertTrue(run.hint, run.certified && run.hint.contains("残ります。勤務表で手の固定を外し、本人と相談してその日の希望も調整してください"))
        assertEquals(false to false, run.freedByWish to run.freedByUnpin)
        val pinOnly = V6PortAnalyzer.diagnoseForbiddenRuns(st.copy(wishes = mapOf("0,0" to 1))).runs.single()
        assertTrue(pinOnly.hint, pinOnly.hint.contains("残ります。勤務表で1/2(金)の手の固定を外してください"))
        assertEquals(false to true, pinOnly.freedByWish to pinOnly.freedByUnpin)
    }

    // 並べた日の一部しか効かないときは、効く日を名指しする（変えても抜けた席に入る人がいない日・希望を変えても固定が残る日を選ばせない）。
    @Test
    fun theHintNamesTheDayWhenOnlySomeOfTheListedDaysWork() {
        val xy = listOf(C3Row(listOf("X", "Y")))
        val st = forbiddenState(schedule = listOf(listOf(1, 2)), cons3n = xy, wishes = mapOf("0,0" to 1, "0,1" to 2))
        fun run(s: MagiState) = V6PortAnalyzer.diagnoseForbiddenRuns(s).runs.single()
        assertTrue(run(st).hint, "残ります。本人と相談して、どちらか1件の希望を調整してください" in run(st).hint)
        val needY = run(st.copy(shifts = st.shifts.map { if (it.kigou == "Y") it.copy(need1 = "1") else it }))
        assertEquals(listOf(false, true), needY.cells.map { it.stuck })
        assertTrue(needY.hint, "残ります。本人と相談して1/1(木)の希望を調整してください" in needY.hint)
        val alsoPinned = run(st.copy(manualPins = listOf(com.magi.app.model.ManualPin(0, 1, 2))))
        assertTrue(alsoPinned.hint, "残ります。本人と相談して1/1(木)の希望を調整してください" in alsoPinned.hint)
    }

    // 手の固定が本人の希望と違うシフトなら、固定を外すと希望のシフトへ動く。そこでも禁止の並びになるなら、固定を外すだけでは崩せない。
    @Test
    fun unpinningOntoAWishThatIsAlsoForbiddenNeedsBothChanges() {
        val base = forbiddenState(
            schedule = listOf(listOf(1, 2)), cons3n = listOf(C3Row(listOf("X", "Y")), C3Row(listOf("X", "Z"))),
            shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("X", "X", "", ""), Shift("Y", "Y", "", ""), Shift("Z", "Z", "", "")),
            groupShift = listOf(List(4) { 1 }), wishes = mapOf("0,1" to 3),
        ).copy(manualPins = listOf(com.magi.app.model.ManualPin(0, 0, 1), com.magi.app.model.ManualPin(0, 1, 2)))
        val run = V6PortAnalyzer.diagnoseForbiddenRuns(base).runs.single()
        assertEquals(listOf(false, true), run.cells.map { it.alsoWish })
        assertTrue(run.cells[1].detail, run.cells[1].detail.startsWith("手で固定=Y") && "固定を外し、希望も変えれば崩せます" in run.cells[1].detail)
        assertTrue(run.hint, "残ります。勤務表で1/1(木)の手の固定を外してください" in run.hint)
        val fine = V6PortAnalyzer.diagnoseForbiddenRuns(base.copy(cons3n = base.cons3n.take(1))).runs.single()
        assertEquals(listOf(false, false), fine.cells.map { it.alsoWish })
        assertTrue(fine.hint, "残ります。勤務表で手の固定を外してください" in fine.hint)
        // 希望は、上限 0 でふだんは置かないシフトでも反映される＝固定を外すだけで足りる。
        val capped = base.copy(
            schedule = listOf(listOf(3, 2)), cons3n = listOf(C3Row(listOf("Z", "Y"))), wishes = mapOf("0,0" to 3, "0,1" to 1),
            staffRange = mapOf("0,1" to com.magi.app.model.Range("", "0")),
            manualPins = listOf(com.magi.app.model.ManualPin(0, 0, 3), com.magi.app.model.ManualPin(0, 1, 2)))
        assertTrue(cachedProblem(capped).wishFixed(0, 1) && 1 !in cachedProblem(capped).allowedShiftsForStaff(0))
        val capRun = V6PortAnalyzer.diagnoseForbiddenRuns(capped).runs.single()
        assertEquals(listOf(true, false), capRun.cells.map { it.alsoWish })
        assertTrue(capRun.hint, "残ります。勤務表で1/2(金)の手の固定を外してください" in capRun.hint)
    }

    // c3n −1 / pref +1 は HARD 件数が同じでも重みでは点数が良くなる＝分類は PINNED のまま、文言にだけ一文を添える。
    @Test
    fun wishPinnedCellShowsScoreHintWhenWeightedScoreImproves() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 0)),
            cons3n = listOf(C3Row(listOf("X", "X"))),
            wishes = mapOf("0,0" to 1, "0,1" to 1),
        )
        val run = V6PortAnalyzer.diagnoseForbiddenRuns(st).runs.single()
        assertTrue(run.cells.all { it.escape == ForbiddenCellEscape.PINNED })
        assertTrue(run.cells.all { it.detail.endsWith(V6PortAnalyzer.WISH_SCORE_HINT) })
        assertTrue(run.hint.endsWith(V6PortAnalyzer.WISH_SCORE_HINT))
    }

    // 希望を破るとその日の人員不足（covU）が空く局面では点数も良くならない＝一文を添えない。
    @Test
    fun wishPinnedCellOmitsScoreHintWhenDepartureOpensCovU() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1)),
            cons3n = listOf(C3Row(listOf("P", "P"))),
            shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("P", "P", "1", ""), Shift("Q", "Q", "", "")),
            staff = listOf(Staff("s0", 0)),
            groupShift = listOf(List(3) { 1 }),
            wishes = mapOf("0,0" to 1, "0,1" to 1),
        )
        val run = V6PortAnalyzer.diagnoseForbiddenRuns(st).runs.single()
        assertTrue(run.cells.none { it.detail.contains(V6PortAnalyzer.WISH_SCORE_HINT) })
        assertFalse(run.hint.contains(V6PortAnalyzer.WISH_SCORE_HINT))
    }

    // 離脱すると covU 穴が空くが、玉突き連鎖（findCovUChain=探索本体と同一関数）で埋め直せる局面は
    // CHAIN（実証済みの多段手）として案内される。
    @Test
    fun diagnoseForbiddenRunsVerifiesChainEscapeWhenDepartureCreatesCovU() {
        // P(需要1/日)を s0 が2連続（[P,P]禁止）。s0 が抜けた穴は休中の s1 が埋められる。
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1), listOf(0, 0)),
            cons3n = listOf(C3Row(listOf("P", "P"))),
            shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("P", "P", "1", ""), Shift("Q", "Q", "", "")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            groupShift = listOf(List(3) { 1 }),
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val run = diag.runs.single()
        assertTrue("玉突き連鎖の実在を実証したうえで escapable",
            run.cells.any { it.escape == ForbiddenCellEscape.CHAIN })
        assertTrue(run.hint.contains("玉突き") || run.hint.contains("隣接日"))
    }

    // [3.643.0/根拠の精度] 壁の「証明相当（全セル希望固定）」と「探索手の全滅（経験的）」を値で区別する
    @Test
    fun forbiddenRunCertificateIsOnlyTheAllWishPinnedRun() {
        val shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("P", "P", "1", ""), Shift("Q", "Q", "", ""))
        val staff = listOf(Staff("s0", 0), Staff("s1", 0))
        val exhausted = forbiddenState(schedule = listOf(listOf(1, 1), listOf(0, 0)), cons3n = listOf(C3Row(listOf("P", "P"))),
            wishes = mapOf("1,0" to 0, "1,1" to 0), shifts = shifts, staff = staff)
        val d1 = V6PortAnalyzer.diagnoseForbiddenRuns(exhausted)
        assertTrue(d1.allBlocked)
        assertFalse("受け皿なしの壁は証明相当ではない", d1.allBlockedCertified)
        val pinned = forbiddenState(schedule = listOf(listOf(1, 1)), cons3n = listOf(C3Row(listOf("X", "X"))), wishes = mapOf("0,0" to 1, "0,1" to 1))
        val d2 = V6PortAnalyzer.diagnoseForbiddenRuns(pinned)
        assertTrue(d2.allBlocked)
        assertTrue("全セル希望固定の壁は証明相当", d2.allBlockedCertified)
    }

    private val wallShifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("P", "P", "1", ""), Shift("Q", "Q", "", ""))
    private fun wallState(wishes: Map<String, Int>) = forbiddenState(schedule = listOf(listOf(1, 1), listOf(0, 0)),
        cons3n = listOf(C3Row(listOf("P", "P"))), wishes = wishes, shifts = wallShifts, staff = listOf(Staff("s0", 0), Staff("s1", 0)))

    // 受け皿の無い壁: 組み合わせの手まで探しても無い＝「試していない」とは書かず、塞がったままにする。
    @Test
    fun confirmForbiddenWallsKeepsAWallWithoutAMove() {
        val st = wallState(mapOf("1,0" to 0, "1,1" to 0))
        val before = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        assertEquals(1, before.uncheckedWalls.size)
        assertTrue(before.runs.single().hint.contains("試していません"))
        val after = V6PortAnalyzer.confirmForbiddenWalls(st, st.schedule.toIntArray2D(), before)
        val run = after.runs.single()
        assertEquals(false, run.oneMove)
        assertFalse(run.escapable); assertTrue(after.allBlocked)
        assertTrue("調べ終えた壁はもう調べない", after.uncheckedWalls.isEmpty())
        assertFalse(run.hint, run.hint.contains("試していません"))
        assertTrue(run.hint, run.hint.contains("組み合わせる手も探しましたが"))
        assertTrue("次の一手の案内は残る", run.hint.contains("周辺の希望を1件調整するか"))
    }

    // 並びのセルからの手が見つからなくても、組み合わせの手で必須が減るなら「崩せる」側へ移す（判定が手を見落とした形を、塞がりの記録で作る）。
    @Test
    fun confirmForbiddenWallsMovesAWallWithAMoveToTheEscapableSide() {
        val st = wallState(emptyMap())
        val real = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val missed = real.copy(runs = real.runs.map { r -> r.copy(cells = r.cells.map { it.copy(escape = ForbiddenCellEscape.BLOCKED) }) })
        assertTrue(missed.allBlocked)
        val after = V6PortAnalyzer.confirmForbiddenWalls(st, st.schedule.toIntArray2D(), missed)
        val run = after.runs.single()
        assertEquals(true, run.oneMove)
        assertTrue(run.escapable); assertFalse(after.allBlocked)
        assertEquals(V6PortAnalyzer.FORBIDDEN_ONE_MOVE_HINT, run.hint)
    }

    // 必須は減っても、同じ日に別の禁止の並びができるだけの手では「崩せる」と言わない。
    //   2 日目を入れ替えると s1 の W→Z は消えるが、s0 は X→Y から X→Z（これも禁止）に替わるだけ（1 日目の X は s0 の希望）。
    @Test
    fun confirmForbiddenWallsIgnoresAMoveThatOnlySwapsTheForbiddenRun() {
        val shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest)) + listOf("X", "Y", "Z", "W").map { Shift(it, it, "", "") }
        val st = forbiddenState(schedule = listOf(listOf(1, 2), listOf(4, 3)), wishes = mapOf("0,0" to 1), shifts = shifts,
            cons3n = listOf(C3Row(listOf("X", "Y")), C3Row(listOf("X", "Z")), C3Row(listOf("W", "Z"))),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)), groupShift = listOf(List(5) { 1 }),
        ).copy(needDay1 = mapOf("1,0" to "1", "4,0" to "1", "2,1" to "1", "3,1" to "1"))
        val board = st.schedule.toIntArray2D()
        val swap = FixSuggester.suggestResult(st, board, focusStaff = 0, maxResults = Int.MAX_VALUE, deadlineMs = 3000L).suggestions
        assertTrue("必須が減る入れ替えは在る", swap.any { s -> s.deltaHard < 0 && s.ops.any { it.staff == 0 && it.day == 1 } })
        val after = V6PortAnalyzer.confirmForbiddenWalls(st, board, V6PortAnalyzer.diagnoseForbiddenRuns(st))
        val mine = after.runs.single { it.staffIndex == 0 }
        assertEquals(false, mine.oneMove); assertFalse(mine.escapable)
        assertTrue("相手の並びは本当に消える", after.runs.single { it.staffIndex == 1 }.escapable)
    }

    // 同じ人の別の並びが崩れる手や、並びの日に足りないシフトを埋める手は、この並び（X→Y。X の次は何を置いても禁止）を崩したと数えない。
    @Test
    fun confirmForbiddenWallsCountsOnlyMovesThatFreeADayOfThisRun() {
        val names = listOf("休", "X", "Y", "Z", "P", "Q")
        val shifts = names.map { Shift(it, it, "", "", if (it == "休") com.magi.app.model.ShiftRole.Rest else com.magi.app.model.ShiftRole.None) }
        val afterX = names.map { C3Row(listOf("X", it)) }
        fun state(row: List<Int>, cons: List<C3Row>, need: Map<String, String> = emptyMap()) = forbiddenState(schedule = listOf(row), cons3n = cons,
            wishes = mapOf("0,0" to 1), shifts = shifts, staff = listOf(Staff("s0", 0)), groupShift = listOf(List(6) { 1 })).copy(needDay1 = need)
        val otherRun = state(listOf(1, 2, 0, 4, 5), afterX + C3Row(listOf("P", "Q")))
        val shortage = state(listOf(1, 2, 0), afterX, need = mapOf("3,1" to "1"))
        for (st in listOf(otherRun, shortage)) {
            val board = st.schedule.toIntArray2D()
            assertTrue("この並びの日を変えて必須が減る手は在る", FixSuggester.suggestResult(st, board, focusStaff = 0, maxResults = Int.MAX_VALUE, deadlineMs = 3000L)
                .suggestions.any { s -> s.deltaHard < 0 && s.ops.any { it.day == 1 } })
            val wall = V6PortAnalyzer.confirmForbiddenWalls(st, board, V6PortAnalyzer.diagnoseForbiddenRuns(st)).runs.single { it.startDay == 0 }
            assertEquals(false, wall.oneMove); assertFalse(wall.escapable)
        }
    }

    // 全部のマスが固定なら、代わりに入れるシフトや人が無くても「変えないかぎり崩せない」壁＝探さない。1 か所外すだけでは足りないことを言う。
    @Test
    fun aRunOfFixedCellsIsCertifiedEvenWithoutAReceiver() {
        val noReceiver = mapOf("1,0" to 0, "1,1" to 0)
        val pins = listOf(com.magi.app.model.ManualPin(0, 0, 1), com.magi.app.model.ManualPin(0, 1, 1))
        for (st in listOf(wallState(noReceiver + mapOf("0,0" to 1, "0,1" to 1)), wallState(noReceiver).copy(manualPins = pins))) {
            val d = V6PortAnalyzer.diagnoseForbiddenRuns(st)
            val run = d.runs.single()
            assertTrue(run.hint, d.allBlockedCertified && d.uncheckedWalls.isEmpty())
            assertTrue(run.cells.all { it.stuck } && !run.oneRelease)
            assertTrue(run.cells[0].detail, run.cells[0].detail.contains("このマスだけでは崩せません: 代替2件全滅"))
            assertTrue(run.hint, run.hint.contains("残ります。" + V6PortAnalyzer.FORBIDDEN_RELEASE_NOT_ENOUGH))
        }
        assertTrue(V6PortAnalyzer.diagnoseForbiddenRuns(wallState(mapOf("0,0" to 1, "0,1" to 1))).runs.single().oneRelease)
    }

    private val releaseShifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest)) + listOf("X", "Y", "Z").map { Shift(it, it, "", "") }
    private fun releaseState(row: List<Int>, rules: List<List<String>>, wishes: Map<String, Int>, need: Map<String, String>) = forbiddenState(schedule = listOf(row),
        cons3n = rules.map { C3Row(it) }, wishes = wishes, shifts = releaseShifts, groupShift = listOf(List(4) { 1 })).copy(needDay1 = need)

    // 固定や希望を外したあとは、抜けた席が不足しても、その 1 マスの変更で必須の合計が減るなら直し方に数える。
    @Test
    fun aReleaseThatLowersTheTotalIsNamedEvenWhenTheSeatItLeavesStaysEmpty() {
        val need = listOf(0, 1).flatMap { d -> listOf("${1 + d},$d" to "1", "3,$d" to "1") }.toMap()   // どちらの日も、いまのシフトと Z が 1 人ずつ（Z は居ない）
        val short = releaseState(listOf(1, 2), listOf(listOf("X", "Y")), mapOf("0,0" to 1, "0,1" to 2), need)
        val both = V6PortAnalyzer.diagnoseForbiddenRuns(short).runs.single()
        assertTrue(both.hint, both.hint.endsWith("本人と相談して、どちらか1件の希望を調整してください"))
        val board = short.schedule.toIntArray2D(); val hard = UnifiedViolationChecker.check(short, board).hard
        board[0][1] = 3
        assertTrue("言ったとおりにすると必須が減る", UnifiedViolationChecker.check(short.copy(wishes = mapOf("0,0" to 1)), board).hard < hard)
        // 言ったとおりに外した直後は、作り直せば減ると言う（「変更案を探す」は、別の所に不足を作る案を出さない）。
        val open = short.copy(wishes = mapOf("0,0" to 1))
        val now = open.schedule.toIntArray2D()
        assertEquals(emptyList<FixSuggestion>(), FixSuggester.suggest(open, now, deadlineMs = 8000L))
        val after = V6PortAnalyzer.diagnoseForbiddenRuns(open)
        for (d in listOf(after, V6PortAnalyzer.confirmForbiddenWalls(open, now, after))) {
            assertEquals(V6PortAnalyzer.FORBIDDEN_REMAKE_HINT, d.runs.single().hint)
            assertTrue(d.runs.single().escapable)
        }
        assertEquals(1, after.uncheckedWalls.size)   // 不足を作らずに崩せる組み合わせがあれば、そちらを言う
        // 真ん中の日だけ、1 日で 2 本の並びが消える。
        val middle = releaseState(listOf(1, 1, 1), listOf(listOf("X", "X")), (0..2).associate { "0,$it" to 1 }, (0..2).associate { "1,$it" to "1" })
        for (run in V6PortAnalyzer.diagnoseForbiddenRuns(middle).runs) assertTrue(run.hint, run.hint.endsWith("本人と相談して1/2(金)の希望を調整してください"))
        // 隣の日も変えれば崩せる（X休XX休 → X休X休X）。
        val next = releaseState(listOf(1, 0, 1, 1, 0), listOf(listOf("休", "休"), listOf("X", "X")), mapOf("0,2" to 1, "0,3" to 1), emptyMap())
            .copy(groupShift = listOf(listOf(1, 1, 0, 0)))
        val byNext = V6PortAnalyzer.diagnoseForbiddenRuns(next).runs.single()
        assertTrue(byNext.hint, byNext.hint.endsWith("本人と相談して1/4(日)の希望を調整してください"))
        assertTrue("外した直後も同じ答え", V6PortAnalyzer.diagnoseForbiddenRuns(next.copy(wishes = next.wishes - "0,3")).runs.single().escapable)
    }

    // 「『変更案を探す』で直せます」は、本当にその案が出る手だけに言う。必須の合計は減るのに案に出ない手は、作り直しを案内する。
    @Test
    fun theSuggestionPromiseHoldsExactlyWhenTheChangeIsOffered() {
        val xy = listOf(listOf("X", "Y")); val first = mapOf("0,0" to 1)
        val alreadyShort = releaseState(listOf(1, 2), xy, first, mapOf("2,1" to "2", "3,1" to "1"))   // 抜ける席は前から不足
        val banBefore = releaseState(listOf(1, 1, 1), listOf(listOf("X", "X")), mapOf("0,0" to 1, "0,2" to 1), emptyMap())
            .copy(cons3w = listOf("休", "Y", "Z").map { com.magi.app.model.C3wRow("X", it) })   // 崩すと希望の前日の禁止に当たる
        val exactCount = releaseState(listOf(1, 2), xy, first, emptyMap()).copy(staffRange = mapOf("0,2" to Range("1", "1")))   // Y は 1 回ちょうど
        for ((st, offered) in listOf(alreadyShort to true, banBefore to false, exactCount to false)) {
            assertEquals(offered, FixSuggester.suggest(st, st.schedule.toIntArray2D(), deadlineMs = 8000L).any { it.deltaHard < 0 })
            for (run in V6PortAnalyzer.diagnoseForbiddenRuns(st).runs) {
                assertEquals(offered, run.hint.contains("『変更案を探す』で直せます"))
                assertEquals(!offered, run.remakeOnly)
            }
        }
    }

    // 外したあとの設定で見る: 固定を外すと、上限 0 でふだんは置かない希望のシフトへ動く。希望を取り消すと、埋まっていた目安のシフトがまた置ける。
    @Test
    fun theReleaseIsJudgedWithTheSettingsAfterIt() {
        val rules = listOf(listOf("X", "Y"), listOf("X", "休"), listOf("X", "X"))
        val capped = releaseState(listOf(1, 2), rules, mapOf("0,1" to 3), mapOf("1,0" to "1"))
            .copy(staffRange = mapOf("0,3" to Range("", "0")), manualPins = listOf(1, 2).mapIndexed { d, k -> ManualPin(0, d, k) })
        val byWish = V6PortAnalyzer.diagnoseForbiddenRuns(capped).runs.single()
        assertTrue(byWish.hint, byWish.hint.endsWith("勤務表で1/2(金)の手の固定を外してください"))
        assertTrue("外した直後も同じ答え", V6PortAnalyzer.diagnoseForbiddenRuns(capped.copy(manualPins = capped.manualPins.take(1))).runs.single().escapable)
        val target = releaseState(listOf(1, 2), rules, mapOf("0,0" to 1, "0,1" to 2), mapOf("1,0" to "1")).copy(groupShiftApt = listOf(listOf("", "", "", "1")))
        val byTarget = V6PortAnalyzer.diagnoseForbiddenRuns(target).runs.single()
        assertTrue(byTarget.hint, byTarget.hint.endsWith("本人と相談して1/2(金)の希望を調整してください"))
        // 希望を取り消すと、同じ日の拡張希望の禁止が効き始める日は名指ししない。
        val under = releaseState(listOf(1, 1, 1), listOf(listOf("X", "X")), (0..2).associate { "0,$it" to 1 }, emptyMap())
            .copy(extWishes = listOf(ExtWish(0, listOf("2026-01-02"), listOf("休", "Y", "Z"))))
        assertEquals(listOf("1/1(木)", "1/3(土)"), V6PortAnalyzer.diagnoseForbiddenRuns(under).runs.map { it.hint.substringAfterLast("本人と相談して").substringBefore("の希望を調整してください") })
    }

    // 希望か手の固定だけでできた壁は証明済み＝探さない。時間が無いときは、確かめたと言わず元の判定のまま。
    @Test
    fun confirmForbiddenWallsSkipsCertifiedWallsAndLeavesUntriedOnesUnchanged() {
        val pinned = forbiddenState(schedule = listOf(listOf(1, 1)), cons3n = listOf(C3Row(listOf("X", "X"))), wishes = mapOf("0,0" to 1, "0,1" to 1))
        val d = V6PortAnalyzer.diagnoseForbiddenRuns(pinned)
        assertTrue(d.allBlockedCertified); assertTrue(d.uncheckedWalls.isEmpty())
        assertSame(d, V6PortAnalyzer.confirmForbiddenWalls(pinned, pinned.schedule.toIntArray2D(), d))
        val st = wallState(mapOf("1,0" to 0, "1,1" to 0))
        val before = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        assertSame(before, V6PortAnalyzer.confirmForbiddenWalls(st, st.schedule.toIntArray2D(), before, budgetMs = 0L))
    }

    // 同じ局面で唯一の受け皿 s1 が両日とも休へ希望固定されると連鎖が実在しなくなり、
    // 「covU受け皿なし」として全セル BLOCKED＝構造的な壁を正直に報告する（3.263.0 の教訓の c3n 版）。
    @Test
    fun diagnoseForbiddenRunsReportsNoReceiverWallWhenChainCannotFill() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1), listOf(0, 0)),
            cons3n = listOf(C3Row(listOf("P", "P"))),
            wishes = mapOf("1,0" to 0, "1,1" to 0),           // s1 は両日とも休へ希望固定＝連鎖の受け皿なし
            shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("P", "P", "1", ""), Shift("Q", "Q", "", "")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            groupShift = listOf(List(3) { 1 }),
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val run = diag.runs.single()
        assertTrue("全セルが受け皿なしで塞がる", run.cells.all { it.escape == ForbiddenCellEscape.BLOCKED })
        assertTrue(run.cells.all { it.detail.contains("受け皿なし") })
        assertTrue(diag.allBlocked)
        // [3.284.0] 「証明」の強さを限定: 受け皿なしの塞がりは「探索手の全滅を検証」であり
        //   全空間の数学的証明ではない＝断定を避けた文言になったことを固定。
        assertTrue(run.hint.contains("試していません"))
        assertFalse("検証した範囲を「すべて」と言わない", run.hint.contains("すべてを検証"))
    }

    // 代替が全て新たな禁止連続を作る局面でも、隣接日調整（tryFixForbiddenRunViaAdjacentDay=
    // 探索本体と同一関数）で崩せるなら ADJACENT として実証つきで案内される。
    @Test
    fun diagnoseForbiddenRunsVerifiesAdjacentDayEscape() {
        // s0: [Q, P, P, 休]。禁止=[P,P](run@1-2)・[Q,休]・[Q,Q]。
        //   day1 の代替は 休→[Q,休]@0 / Q→[Q,Q]@0 と全て新たな禁止連続を作るが、
        //   day0 を Q→休 に隣接日調整すれば day1=休 が安全に置ける＝ADJACENT。
        //   day2 は休へ変えるだけで安全＝FREE（同一 run 内で両分類が同時に検証される）。
        val st = forbiddenState(
            schedule = listOf(listOf(2, 1, 1, 0)),
            cons3n = listOf(C3Row(listOf("P", "P")), C3Row(listOf("Q", "休")), C3Row(listOf("Q", "Q"))),
            shifts = listOf(Shift("休", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("P", "P", "", ""), Shift("Q", "Q", "", "")),
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val run = diag.runs.single { it.seqLabel == "P→P" }
        val day1 = run.cells.single { it.dayIndex == 1 }
        val day2 = run.cells.single { it.dayIndex == 2 }
        assertEquals(ForbiddenCellEscape.ADJACENT, day1.escape)
        assertEquals(ForbiddenCellEscape.FREE, day2.escape)
        assertTrue(run.escapable)
    }

    /**
     * [3.297.0 壁の緩和導線の前提] ForbiddenDiag の `seqLabel` が、cons3n 行から
     * `Problem.resolveC3` と同じ意味論（**最初の空白まで**を本体とする）で作ったキーと一致すること。
     *
     * MagiViewModel.relaxForbiddenRule はこのキー一致だけを頼りに「壁になっている並び」を削除するため、
     * ここがずれると「削除ボタンを押しても何も消えない」か「別のルールが消える」。UI 層はホストで
     * コンパイルできないので、依存する不変条件を v6 層のテストとして固定する。
     * 空白を**除去**する `SettingFixAction.DELETE_DUP_SEQ` のキーとは意味が違う点も同時に押さえる。
     */
    @Test
    fun forbiddenRunSeqLabelMatchesRuleKeyDerivedFromCons3nRows() {
        val rows = listOf(
            C3Row(listOf("X", "X")),
            C3Row(listOf("X", "Y", "")),          // 末尾空白（実データで普通に出る形）
            C3Row(listOf("Y", "", "X")),          // 途中空白＝resolveC3 は ["Y"] として扱う
        )
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 2, 0)),   // X X Y 休 → [X,X] と [X,Y] が1件ずつ
            cons3n = rows,
        )
        fun ruleKey(row: C3Row): String {
            val end = row.pattern.indexOfFirst { it.isBlank() }
            val body = if (end >= 0) row.pattern.subList(0, end) else row.pattern
            return body.joinToString("\u2192")
        }
        val keys = rows.map { ruleKey(it) }
        assertEquals(listOf("X\u2192X", "X\u2192Y", "Y"), keys)

        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        assertTrue("違反 run が検出されること", diag.totalRuns > 0)
        for (run in diag.runs) {
            assertTrue("seqLabel=${run.seqLabel} が cons3n 行のキーに含まれること", run.seqLabel in keys)
        }
        // 削除導線は同じ並びの重複行をまとめて消す＝キー一致で数えられること。
        assertEquals(1, keys.count { it == "X\u2192X" })
    }

    /**
     * [3.311.0] 1セルが**複数の**禁止連続 fire に関与する局面では、希望どおりのセルでも動かす価値がある。
     * 禁止「X→X」・行 X,X,X の中央セルは 2件の fire に関与し、休へ動かすと c3n 2→0 / pref 0→1 ＝
     * betterReport の第1キー hard が 2→1 と厳密に改善する（isBetter は採用する）。
     * 旧実装は `wishLocked && wish == cur` で HARD 差分を見ずに即 PINNED を返し、run 全体を
     * 「構造壁」と誤診していた。偽の壁は 3.281.0 の短い停滞タイムアウトを早期に発火させうる。
     */
    @Test
    fun wishPinnedCellIsNotAWallWhenMovingItRemovesTwoForbiddenFires() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 1, 1)),              // X X X → [X,X] が2件
            cons3n = listOf(C3Row(listOf("X", "X"))),
            wishes = mapOf("0,1" to 1),                      // 中央セルだけ X を希望固定
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        val center = diag.runs.flatMap { it.cells }.filter { it.dayIndex == 1 }
        assertTrue("中央セルが検出される", center.isNotEmpty())
        // 希望固定の徹底（規則 A）で探索は希望どおりのセルを動かさない＝崩せる手でも「希望固定」と名乗る（2026-10-06）。
        assertTrue("探索が打たない手を探索未到達に見せない: ${center.map { it.escape }}",
            center.all { it.escape == ForbiddenCellEscape.PINNED && it.detail.contains("この希望を1件変えれば崩せます") })
        assertFalse("希望でない両端は崩せる＝この盤面を構造壁と誤診しない", diag.allBlocked)
    }

    /**
     * [3.343.0] **隣接日調整でも「正味の HARD が減るか」まで見る**。
     *
     * 3.311.0 で PINNED 判定へ `prefCost` を入れたとき、隣接日調整（ADJACENT）の分岐には入れ忘れて
     * いた。隣接日調整はこの職員の複数日を動かすので、本セルだけでなく行全体の希望違反が増えうる。
     *
     * この盤面（担当可能=休/X/Y の1名・T=3・行 X,Y,X・day1 は Y を希望固定）:
     *  - day0 はどの代替も新たな禁止連続を作り、隣接日 day1 は希望固定で動かせない＝BLOCKED。
     *  - day1 を「休」にすると `休→X` が新たに発火するが、day2 を「休」へ変えれば並びは崩せる。
     *    ところが day1 の希望を破るので **c3n 1→0 に対し pref 0→1＝正味の HARD は減らない**
     *    （weighted では 9000−7000＝+2000 の悪化で、`betterReport` は決して採用しない）。
     * 旧実装はこれを ADJACENT＝「崩せる」と誤って主張し、①利用者へ「探索が見つけていないだけ」と
     * 誤った期待を与え ②3.281.0 の停滞打ち切り（全 run 塞がりなら短い閾値）を発火させなくしていた。
     */
    @Test
    fun adjacentDayFixIsNotAnEscapeWhenItOnlyTradesForbiddenRunForABrokenWish() {
        val st = forbiddenState(
            schedule = listOf(listOf(1, 2, 1)),              // X Y X → [X,Y] が1件
            cons3n = listOf(
                C3Row(listOf("X", "Y")),                     // 本命の違反
                C3Row(listOf("Y", "Y")),                     // day0 を Y にしても崩れない
                C3Row(listOf("休", "X")),                    // day1 を休にすると新たに発火する
                C3Row(listOf("休", "Y")),                    // day0 を休にしても崩れない
            ),
            wishes = mapOf("0,1" to 2),                      // day1 は Y を希望固定
        )
        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(st)
        assertEquals("違反 run は1件", 1, diag.totalRuns)
        val cells = diag.runs.flatMap { it.cells }
        assertTrue(
            "希望を破る代金のほうが高い手を『崩せる』と主張してはいけない: ${cells.map { it.dayIndex to it.escape }}",
            cells.none { it.escape == ForbiddenCellEscape.ADJACENT },
        )
        val pinned = cells.filter { it.dayIndex == 1 }
        assertTrue(
            "希望が効いていることを『希望固定』として説明する: ${pinned.map { it.escape }}",
            pinned.all { it.escape == ForbiddenCellEscape.PINNED },
        )
        assertTrue("全セル塞がり＝停滞打ち切りが正しく発火できる", diag.allBlocked)
    }

    /**
     * [3.377.0/実機ログ起因] 実機ログの同じ実行の中で、`CoverageDiag` が
     * 「充足可能2枠（うち2枠は いまの希望のままでは不能）＝この希望・担当のままでは人員不足は減りません」
     * と出し、設定ミス診断(検査9)が同じ2日を「証明つき」で名指ししているのに、`残存分析` だけが
     * `covU 2件` を **「まだ狙える」** に入れていた。原因は covU の構造判定が `hardFloor`
     * （有資格者数ベースの静的下限）しか見ておらず、そのログは `構造的HARD下限=0` だったこと。
     *
     * この盤面（`cascadeChainState(cWished = true)`）はまさに **担当者は足りる(FIXABLE)が
     * 希望固定で玉突きが完成しない** ＝ hardFloor では捉えられない形。
     */
    @Test
    fun residualAnalysisTreatsWishBlockedCovUAsAWallEvenWhenSupplyFloorIsZero() {
        val blocked = V6PortAnalyzer.diagnoseCoverage(cascadeChainState(cWished = true))
        val miss = V6FinalPort.covUBlockedAmount(blocked)
        assertEquals("いまの希望では埋められない不足人数を拾う", 1, miss)
        // hardFloor=0（担当者は足りるので供給下限は立たない）でも壁として数える。
        assertEquals("旧実装が『まだ狙える』に入れていた分が壁になる",
            1, V6FinalPort.covUStructuralWall(covUNow = 1, hardFloor = 0, blockedMiss = miss))

        // 玉突きが実在する盤面は従来どおり「まだ狙える」のまま＝壁と誤断定しない。
        val fixable = V6PortAnalyzer.diagnoseCoverage(cascadeChainState(cWished = false))
        val missF = V6FinalPort.covUBlockedAmount(fixable)
        assertEquals("解ける枠は壁に数えない", 0, missF)
        assertEquals(0, V6FinalPort.covUStructuralWall(covUNow = 1, hardFloor = 0, blockedMiss = missF))

        // 供給下限（従来の判定）は引き続き有効で、壁は covU 件数を超えない。
        assertEquals("構造的下限だけでも壁になる（従来の挙動）",
            2, V6FinalPort.covUStructuralWall(covUNow = 2, hardFloor = 2, blockedMiss = 0))
        assertEquals("壁は残存件数を超えない", 3, V6FinalPort.covUStructuralWall(3, 0, 99))
        assertEquals("covU が無ければ壁も無い", 0, V6FinalPort.covUStructuralWall(0, 5, 5))
    }
    // [3.391.0 実バグ回帰] 実現不能な希望（担当できないシフトへの希望）を「別シフトへ固定」として
    // capacity から外していたため、verdict が FIXABLE→INFEASIBLE へ倒れ「データ上、充足不可」という
    // 誤った断定を出していた。s1 は A を担当できるが、担当できない B への希望を持つ＝
    // wishLocked=false なのでこの枠へ回せる。旧実装なら capacity=1 < need=2 で INFEASIBLE。
    @Test
    fun infeasibleWishDoesNotShrinkCoverageCapacity() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "2", "2"), Shift("遅番", "B", "", "")),
            groups = listOf(Group("G", "G"), Group("H", "H")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0)),
            use2Patterns = true,
            // 群G は 休/A のみ担当可（B は担当不可）。
            groupShift = listOf(listOf(1, 1, 0), listOf(1, 1, 1)),
            groupShiftApt = listOf(listOf("", "", ""), listOf("", "", "")),
            schedule = listOf(listOf(1), listOf(0)),
            wishes = mapOf("1,0" to 2),   // s1 は担当できない B を希望＝実現不能
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val p = Problem(st)
        assertFalse("前提: s1 の B 希望は実現不能", p.wishLocked(1, 0))
        val diag = V6PortAnalyzer.diagnoseCoverage(st)
        val sf = diag.shortfalls.single()
        assertEquals("A の不足1件", 1, sf.miss)
        assertEquals("実現不能な希望は capacity を減らさない", CoverageVerdict.FIXABLE, sf.verdict)
        assertFalse("「充足不可」と断定しない", sf.reason.contains("充足不可"))
    }

    // [3.391.0 実バグ回帰] covO 側も同型。**希望が過剰シフトそのものを指し、かつ実現不能**でないと
    // 旧コードの `wish == k` を踏まないので、s0 を「A を担当できないのに A に在勤し、A を希望している」
    // 形にする（＝groupViol も立っている）。旧実装はこれを「希望固定＝動かせない」と案内していたが、
    // 実現不能な希望は凍結しない＝動かせるし、動かせば groupViol も同時に消える。
    @Test
    fun infeasibleWishIsNotReportedAsPinnedInSurplus() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "", "", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "0", "0")),
            groups = listOf(Group("G", "G"), Group("H", "H")),
            staff = listOf(Staff("s0", 0), Staff("s1", 1)),
            use2Patterns = true,
            // 群G(s0) は 休 のみ担当可＝A は担当不可。群H(s1) は両方可。
            groupShift = listOf(listOf(1, 0), listOf(1, 1)),
            groupShiftApt = listOf(listOf("", ""), listOf("", "")),
            schedule = listOf(listOf(1), listOf(0)),   // s0 が担当外の A に在勤＝need 0 に対し過剰1
            wishes = mapOf("0,0" to 1),                 // s0 は担当できない A を希望＝実現不能
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val p = Problem(st)
        assertFalse("前提: s0 の A 希望は実現不能", p.wishLocked(0, 0))
        assertEquals("前提: 担当外セルなので groupViol が立っている",
            1, UnifiedViolationChecker.check(st, st.schedule.toIntArray2D()).breakdown["groupViol"])

        val sp = V6PortAnalyzer.diagnoseCoverage(st).surpluses.single()
        assertEquals("A の過剰1件", 1, sp.excess)
        // reason は 0 件でも「希望固定0人」というラベルを必ず含むので、件数で見る。
        assertTrue("実現不能な希望を「希望固定」に数えない: " + sp.reason, sp.reason.contains("本人の希望0人"))
        assertTrue("動かせる候補として数える: " + sp.reason, sp.reason.contains("動かせる1人"))
    }

    // [回帰] 下限0・上限ありのシフト（休）の過剰は、不足用の `need <= 0` ガードで捨ててはいけない
    //   （日ヘッダの▲N とシフト集計の▲が食い違う。経緯: history 3.557.0）。
    @Test
    fun dayRiskCountsSurplusForShiftWithoutLowerBound() {
        val st = MagiState(
            startDate = "2025-12-01",
            endDate = "2025-12-01",
            shifts = listOf(Shift("休み", "休", "0", "2", com.magi.app.model.ShiftRole.Rest), Shift("早番", "A", "1", "1")),
            groups = listOf(Group("G", "G")),
            staff = listOf(Staff("s0", 0), Staff("s1", 0), Staff("s2", 0)),
            use2Patterns = true,
            groupShift = listOf(listOf(1, 1)),
            groupShiftApt = listOf(listOf("", "")),
            schedule = listOf(listOf(0), listOf(0), listOf(0)),
            wishes = emptyMap(),
            staffRange = emptyMap(),
            needDay1 = emptyMap(),
            needDay2 = emptyMap(),
            cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
            cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
        )
        val sched = st.schedule.toIntArray2D()
        val report = UnifiedViolationChecker.check(st, sched)
        val v6 = V6PortAnalyzer.analyze(st, sched, report)
        val risk = v6.dayRisks[0]
        // チェッカー（source of truth）が covO を立てた日は、ヘッダの▲も同じ数を出す。
        assertEquals("休 3人 / 上限2 = 過剰1", 1, report.breakdown["covO"])
        assertEquals("ヘッダの▲N もチェッカーと同値", 1, risk.surplus)
        assertEquals("A が0人 = 不足1", 1, risk.shortage)
    }
}

class CoverageDayProof3692Test {
    // 1 日・A と C に各 1 人。s1 は A も C も個人上限 0＝置けるのは s0 だけ。枠ごとの担当できる人数は各 1（>= 必要数）だが、
    //   日の証明（設定ミス診断「必要人数と固定希望の衝突」と同じ根拠）では 2 席に 1 人＝不足が避けられない。
    private fun state() = MagiState(
        startDate = "2025-12-01",
        endDate = "2025-12-01",
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("早番", "A", "1", "1"), Shift("遅番", "C", "1", "1")),
        groups = listOf(Group("G", "G")),
        staff = listOf(Staff("s0", 0), Staff("s1", 0)),
        use2Patterns = true,
        groupShift = listOf(listOf(1, 1, 1)),
        groupShiftApt = listOf(listOf("", "", "")),
        schedule = listOf(listOf(1), listOf(0)),
        wishes = emptyMap(),
        staffRange = mapOf("1,1" to Range("", "0"), "1,2" to Range("", "0")),
        needDay1 = emptyMap(),
        needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(),
        cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
    )

    @Test fun dayProofMakesSlotInfeasibleEvenWhenSlotCapacitySuffices() {
        val diag = V6PortAnalyzer.diagnoseCoverage(state())
        val sf = diag.shortfalls.single()
        assertEquals(2, sf.shiftIndex)
        assertEquals(1, sf.capacity)
        assertEquals(CoverageVerdict.INFEASIBLE, sf.verdict)
        assertTrue(sf.dayProof)
        assertFalse(sf.searchMiss)
        assertEquals(1, diag.infeasibleSlots)
        assertEquals(0, diag.fixableSlots)
        assertTrue(sf.reason.startsWith(V6PortAnalyzer.DAY_PROOF_REASON))
        val head = diag.logLines().first()
        assertTrue(head, head.contains("充足不可1枠 / 充足可能0枠"))
        assertTrue(diag.logLines()[1], diag.logLines()[1].contains("— 充足不可: この希望と上限のままでは埋まりません"))
        assertEquals(1, V6FinalPort.covUBlockedAmount(diag))
    }

    // 個人上限 0 でも、この枠に希望で固定された人は席を埋める＝担当できる人数と内訳の両方に数える。
    @Test fun breakdownAddsUpToCapacityWhenWishOverridesUpperZero() {
        val base = state()
        val st = base.copy(shifts = base.shifts.map { it.copy(need1 = if (it.kigou == "A") "2" else "", need2 = "") },
            schedule = listOf(listOf(0), listOf(0)), wishes = mapOf("1,0" to 1), staffRange = mapOf("1,1" to Range("", "0")))
        val sf = V6PortAnalyzer.diagnoseCoverage(st).shortfalls.single()
        assertEquals(2, sf.capacity)
        assertTrue(sf.reason, sf.reason.contains("Aを担当できる2人（すでにAに0人）・すぐ移せる2人・入れ替えが要る0人"))
    }

    @Test fun dayProofCovUCountsBoardShortfallUpToDeficit() {
        val st = state()
        assertEquals(1, V6PortAnalyzer.dayProofCovU(cachedProblem(st), st.schedule.toIntArray2D()))
    }

    @Test fun hf70NamesShortfallThatTheDayProofCovers() {
        val st = state()
        val r = HfSwapPolish.detectHF70Anomalies(st, st.schedule.toIntArray2D(), "t")
        assertTrue(r.message, r.message.contains("（うち人員不足 1 件はこの希望と上限のままでは埋まらない）"))
    }

    @Test fun wallWhySaysProvenOnlyForProvenSlots() {
        assertEquals("いまの希望・担当・上限のままでは埋められないと実証済み", V6FinalPort.covUWallWhy(3, 0))
        assertEquals("試した入れ替えでは埋まらなかった", V6FinalPort.covUWallWhy(3, 3))
        assertEquals("実証済み1件・試した入れ替えでは埋まらなかった2件", V6FinalPort.covUWallWhy(3, 2))
    }
}
