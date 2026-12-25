package com.magi.app.v6

import com.magi.app.model.C3Row
import com.magi.app.model.MagiState
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Native port of the V6 Web overview / risk / load analysis layer. */
data class V6DayRisk(
    val dayIndex: Int,
    val label: String,
    val shortage: Int,
    val detail: String,
    val surplus: Int = 0,
)

data class V6StaffProfile(
    val staffIndex: Int,
    val name: String,
    val groupSymbol: String,
    val workCount: Int,
    val violationCount: Int,
    val workloadText: String,
)

data class V6PortReport(
    val coveragePct: Int?,
    val demand: Int,
    val covU: Int,
    val hardCore: Int,
    val hardGuard: Int,
    val softCore: Int,
    val topRiskDay: Int,
    val topRiskLabel: String,
    val topRiskShortage: Int,
    val dayRisks: List<V6DayRisk>,
    val staffProfiles: List<V6StaffProfile>,
    val aptPenalty: Double,
    val equPenalty: Double,
    val sanityWarnings: List<String>,
    val sanityNotes: List<String>,
) {
    /** Days that still have a coverage shortage (referenced by the V6 RISK gauge). */
    val highRiskDays: Int get() = dayRisks.count { it.shortage > 0 }
}

/** 充足不可(infeasible)＝担当可能な職員数が必要数に届かない / 充足可能(fixable)＝枠は足りるが最適化が未到達。 */
enum class CoverageVerdict { INFEASIBLE, FIXABLE }

/** 人員不足(covU)が残る 1 つの (日, シフト) 枠の診断。読み取り専用・エンジン非変更。 */
data class CoverageShortfall(
    val dayIndex: Int,
    val dayLabel: String,
    val shiftIndex: Int,
    val shiftSymbol: String,
    val need: Int,
    val got: Int,
    val miss: Int,
    /** その日そのシフトに法的に配置し得る最大職員数（担当可 かつ 別シフトへ希望固定されていない）。 */
    val capacity: Int,
    val verdict: CoverageVerdict,
    val reason: String,
    /**
     * [3.344.0] **いまの希望・盤面のままでは埋められない**と実証した枠。
     *
     * `verdict` は「担当できる人数 >= 必要数」という静的判定なので、希望を1件でも変えれば直りうる枠は
     * FIXABLE のまま残す（3.263.0 の意図的な区別）。だがそのせいで、サマリが「充足可能3枠」と言いながら
     * 各枠の説明は「現在の希望のままではどう組んでも解消できません」という**矛盾したメッセージ**に
     * なっていた。判定は reason と同じ根拠（空き番が居るか／`findCovUChain` で玉突きが実在するか）で、
     * 文字列でなく値として持つ。
     */
    val blockedNow: Boolean = false,
    /** [S5b] 担当できる（mayPlace）のに、この日は別の勤務で希望固定されている職員（capacity から外した人。職員順）。 */
    val wishPinned: List<Int> = emptyList(),
    /** [3.642.0] 玉突き（多人数の入替）の手順が実在する枠（[chainFixOps] で手順を取り出せる）。UI は単独移動の次にこの枠の入替を案内する。 */
    val chainVerified: Boolean = false,
    /** [3.642.0] 移すと禁止連続(c3n)になるため候補から外れた人数（⑤の並びへの導線の根拠）。 */
    val forbidCount: Int = 0,
    /** [3.687.0/R01] `blockedNow` のうち、移せる候補はいるのに限定探索（[chainFills]）で入れ替えの手順が見つからなかっただけの枠。不能の証明ではない。 */
    val searchMiss: Boolean = false,
    /** [3.692.0] 枠単独では担当できる人数が足りるが、その日の日の証明（[ConstraintMus.dayShortProofs]＝設定ミス診断「必要人数と固定希望の衝突」と同じ根拠。
     *  希望固定と個人上限0の人を置けない側に数える）で不足が避けられないと示せたので INFEASIBLE にした枠。 */
    val dayProof: Boolean = false,
) {
    /** [3.694.0] 枠行の根拠の語。既存のフィールドだけから決める（reason の文字列では判定しない）。null＝付けない。 */
    fun basis(): String? = when {
        dayProof -> "日の証明"
        verdict == CoverageVerdict.INFEASIBLE && wishPinned.isNotEmpty() -> "希望固定を含む人数の不足"
        verdict == CoverageVerdict.INFEASIBLE -> "担当できる人数の不足"
        verdict == CoverageVerdict.FIXABLE && blockedNow && searchMiss -> "試した入れ替えの範囲、証明ではない"
        else -> null
    }
}

/** 人員過剰(covO)が残る 1 つの (日, シフト) 枠の診断。読み取り専用・エンジン非変更。 */
data class CoverageSurplus(
    val dayIndex: Int,
    val dayLabel: String,
    val shiftIndex: Int,
    val shiftSymbol: String,
    val need: Int,
    val got: Int,
    val excess: Int,
    /**
     * [3.406.0] 構造的には動かせるのに、**1人動かす手がどれも目的関数に負ける**とき、いちばん重く
     * 悪化した族（`MirrorKeys` の生キー・負けなかった/試していないなら null）。画面は
     * `breakdownLabels` で日本語にして出す（ログは C1Plateau と同じく生キーのまま）。
     */
    val blockedFamily: String? = null,
    /** この枠の在勤者中、他シフトへ動かせる／動かせない内訳と理由。 */
    val reason: String,
    /**
     * [3.492.0] この枠を**本人希望で固定**している在勤者（`wishLocked` かつ希望＝このシフト）。reason の
     * 「希望固定N人」の N の中身。画面はここから「誰の希望を取り消せば解消に近づくか」を名指しして、
     * その場で希望を取り消す導線を出す（旧: 人数しか出ず、データ修正のサポートが無かった）。
     */
    val pinnedStaff: List<Int> = emptyList(),
)

/** covU(人員不足)の原因診断。どの枠が「数学的に充足不可」か「充足可能だが未到達」かを切り分ける。 */
data class CoverageDiagnosis(
    val totalShortfall: Int,
    val infeasibleSlots: Int,
    val fixableSlots: Int,
    val shortfalls: List<CoverageShortfall>,
    val relaxations: List<String> = emptyList(),  // [IIS/緩和案] 担当追加で解ける見込みの提案（データは変えない）
    /** [人員過剰(covO)の「なぜ減らないか」診断] shortfalls と対の存在。データは変えない。 */
    val totalSurplus: Int = 0,
    val surpluses: List<CoverageSurplus> = emptyList(),
) {
    val hasShortage: Boolean get() = totalShortfall > 0
    /** 不足が全て「充足不可」＝このデータでは HARD=0 にできない（想定内の残存）。 */
    val allInfeasible: Boolean get() = hasShortage && fixableSlots == 0
    /** [3.344.0] 「いまの希望のままでは埋められない」と実証した枠の数（`allInfeasible` とは別軸）。 */
    val blockedNowSlots: Int get() = shortfalls.count { it.blockedNow }
    /** [3.687.0/R01] `blockedNow` のうち限定探索で見つからなかっただけの枠（「不能」と言わない）。 */
    val searchMissSlots: Int get() = shortfalls.count { it.blockedNow && it.searchMiss }
    /** `blockedNow` のうち候補がいない＝いまの希望・並びのままでは入れる人がいないと示せた枠。 */
    val provenBlockedSlots: Int get() = blockedNowSlots - searchMissSlots

    private fun blockedNote(): String {
        val parts = ArrayList<String>()
        if (provenBlockedSlots > 0) parts.add("${provenBlockedSlots}枠は いまの希望のままでは不能")
        if (searchMissSlots > 0) parts.add("${searchMissSlots}枠は 試した入れ替えでは埋まらなかった")
        return if (parts.isEmpty()) "" else "（うち" + parts.joinToString("、") + "）"
    }

    /**
     * [3.344.0] 不足枠が**全部**「充足不可 or いまの希望のままでは不能」＝この希望・担当のままでは
     * どう探索しても covU は減らない。`allInfeasible`（データ上の不能）より広く、実データではこちらが真になる。
     */
    val allBlockedNow: Boolean get() = hasShortage &&
        shortfalls.all { it.verdict == CoverageVerdict.INFEASIBLE || it.blockedNow }
    val hasSurplus: Boolean get() = totalSurplus > 0

    /** 診断ログ（エクスポートされる「MAGI ログ」に載る形式の文字列）。 */
    fun logLines(): List<String> {
        val out = ArrayList<String>()
        if (hasShortage) {
            out.add("[W] CoverageDiag: 人員不足 合計${totalShortfall} — 充足不可${infeasibleSlots}枠 / 充足可能${fixableSlots}枠" +
                blockedNote() +
                (if (allBlockedNow) (if (searchMissSlots == 0) " ＝この希望・担当のままでは人員不足は減りません" else " ＝試した入れ替えの範囲では人員不足は減りませんでした") else ""))
            for (s in shortfalls.take(8)) {
                val v = when {
                    s.verdict == CoverageVerdict.INFEASIBLE -> "充足不可"
                    s.blockedNow && s.searchMiss -> "試した入れ替えでは埋まらなかった"
                    else -> "充足可能"
                }
                out.add("[W] CoverageDiag: ${s.dayLabel} ${s.shiftSymbol} 必要${s.need}/現状${s.got}(不足${s.miss}) — ${v}: ${s.reason}${s.basis()?.let { "（根拠: $it）" } ?: ""}")
            }
            if (shortfalls.size > 8) out.add("[W] CoverageDiag: ほか${shortfalls.size - 8}枠")
            for (r in relaxations.take(4)) out.add("[W] CoverageDiag 緩和案: $r")
        }
        if (hasSurplus) {
            out.add("[W] CoverageDiag: 人員過剰 合計${totalSurplus} — ${surpluses.size}枠（なぜ減らないか）")
            for (s in surpluses.take(8)) {
                val fam = s.blockedFamily?.let { "（主因 $it）" } ?: ""
                out.add("[W] CoverageDiag: ${s.dayLabel} ${s.shiftSymbol} 必要${s.need}/現状${s.got}(過剰${s.excess}) — ${s.reason}$fam")
            }
            if (surpluses.size > 8) out.add("[W] CoverageDiag: ほか${surpluses.size - 8}枠（過剰）")
        }
        return out
    }
}

/** 禁止連続(c3n)違反 run の1セルの脱出可否分類。 */
enum class ForbiddenCellEscape {
    /** 安全な代替シフトが存在（適用すれば HARD が厳密に減る＝探索未到達の可能性）。 */
    FREE,
    /** 直接は離脱元シフトが covU 化するが、玉突き連鎖（findCovUChain）で埋め直せることを実証済み。 */
    CHAIN,
    /** 代替は全て新たな禁止連続を作るが、隣接日調整（tryFixForbiddenRunViaAdjacentDay）で崩せることを実証済み。 */
    ADJACENT,
    /** 1 マスの変更で必須違反の合計は減るが、抜けた席の人員不足など別の無理が出る（「変更案を探す」は出さない。作り直せば採られる）。 */
    REMAKE,
    /** 本人の希望で固定（希望セルは wishLocked＝探索が動かさない。HARD 件数で正味改善しないときだけ名乗る）。 */
    PINNED,
    /** 全ての代替が塞がっている（新たな禁止連続・covU受け皿なし・代替シフトなし）。 */
    BLOCKED,
}

/** 禁止連続(c3n)違反 run 1件ぶんのセル別診断。 */
data class ForbiddenRunCell(
    val dayIndex: Int,
    val dayLabel: String,
    val shiftSymbol: String,
    val escape: ForbiddenCellEscape,
    /** 分類の根拠（代替の内訳件数など）。 */
    val detail: String,
    /** [ForbiddenCellEscape.PINNED] のうち、手で固定したマス（直すのは本人との相談でなく、勤務表で固定を外すこと）。 */
    val byHand: Boolean = false,
    /** [byHand] のうち、固定を外しても本人の希望で残るマス（希望が同じシフトか、希望のシフトへ動いても禁止の並びになる）。 */
    val alsoWish: Boolean = false,
    /** [ForbiddenCellEscape.PINNED] のうち、固定を外してもこのマスを変えるだけでは崩せないマス（代わりに入れるシフトか、抜けた席に入る人が要る）。 */
    val stuck: Boolean = false,
)

/** 禁止連続(c3n)違反 run 1件の診断（CoverageShortfall/CoverageSurplus と対の存在）。 */
data class ForbiddenRunDiag(
    val staffIndex: Int,
    val staffName: String,
    val startDay: Int,
    /** 例: "Cｱ→Aｱ"（禁止パターンの記号列）。 */
    val seqLabel: String,
    val cells: List<ForbiddenRunCell>,
    /** run 全体の判定と次の一手の案内。 */
    val hint: String,
    /** ほかの人や別の日との組み合わせまで探した結果（[V6PortAnalyzer.confirmForbiddenWalls]）。null＝まだ探していないか時間切れ。 */
    val oneMove: Boolean? = null,
) {
    val escapable: Boolean get() = oneMove == true || cells.any {
        it.escape != ForbiddenCellEscape.PINNED && it.escape != ForbiddenCellEscape.BLOCKED
    }
    /** 見つかっているのは、別の無理が出る手だけ（[ForbiddenCellEscape.REMAKE]）。 */
    val remakeOnly: Boolean get() = hint == V6PortAnalyzer.FORBIDDEN_REMAKE_HINT
    /** 全セルが本人の希望か手の固定＝辞書式意味論（pref > c3n）の下で証明相当の壁。3.284.0 の区別を値で持つ（3.643.0）。 */
    val certified: Boolean get() = cells.isNotEmpty() && cells.all { it.escape == ForbiddenCellEscape.PINNED }
    /** [certified] のうち、希望か手の固定を 1 か所変えれば崩せる run（[ForbiddenRunCell.stuck] でない固定がある）。 */
    val oneRelease: Boolean get() = certified && cells.any { !it.stuck }
    /** 希望を 1 件変えるだけで崩せるマスがある。 */
    val freedByWish: Boolean get() = cells.any { !it.stuck && !it.byHand }
    /** 手の固定を 1 つ外すだけで崩せるマスがある。 */
    val freedByUnpin: Boolean get() = cells.any { !it.stuck && it.byHand && !it.alsoWish }
}

/**
 * [3.280.0] 禁止連続(c3n, HARD)の「なぜ崩せないか」診断。CoverageDiag（covU/covO）と対。
 * 実機で c3n=1 が HARD 専任ワーカー67エポックでも不動だった事例（2026-12 データ・アリフ Cｱ→Aｱ）で、
 * 「構造的に不能」か「探索漏れ」かをログから判別できなかった穴を埋める。読取専用・スコア不変。
 */
data class ForbiddenRunDiagnosis(
    val totalRuns: Int,
    val runs: List<ForbiddenRunDiag>,
) {
    val hasRuns: Boolean get() = totalRuns > 0
    /** 全 run が塞がっている（固定だけでできた run と、試した手では崩せなかった run）。 */
    val allBlocked: Boolean get() = hasRuns && runs.none { it.escapable }
    /** 全 run が証明相当（全セル希望固定）で塞がっている。それ以外の塞がりは「探索手の全滅」＝経験的な壁（3.643.0）。 */
    val allBlockedCertified: Boolean get() = hasRuns && runs.all { it.certified }
    /** 塞がっているか、別の無理が出る手しか見つかっていない run のうち、証明相当でなく、組み合わせの手もまだ探していないもの。 */
    val uncheckedWalls: List<ForbiddenRunDiag> get() = runs.filter { (!it.escapable || it.remakeOnly) && !it.certified && it.oneMove == null }

    /** 診断ログ（エクスポートされる「MAGI ログ」に載る形式の文字列）。 */
    fun logLines(): List<String> {
        if (!hasRuns) return emptyList()
        val out = ArrayList<String>()
        out.add("[W] ForbiddenDiag: 禁止連続(c3n) ${totalRuns}件 — なぜ崩せないか")
        for (r in runs.take(6)) {
            val cellsTxt = r.cells.joinToString(" / ") { c ->
                val tag = when (c.escape) {
                    ForbiddenCellEscape.FREE -> "崩せる"
                    ForbiddenCellEscape.CHAIN -> "玉突きで崩せる"
                    ForbiddenCellEscape.ADJACENT -> "隣接日調整で崩せる"
                    ForbiddenCellEscape.REMAKE -> "作り直せば崩せる"
                    ForbiddenCellEscape.PINNED -> if (c.alsoWish) "希望と手で固定" else if (c.byHand) "手で固定" else "希望固定"
                    ForbiddenCellEscape.BLOCKED -> "塞がり"
                }
                "${c.dayLabel}=${c.shiftSymbol}:${tag}(${c.detail})"
            }
            out.add("[W] ForbiddenDiag: ${r.staffName} ${r.seqLabel} — $cellsTxt")
            out.add("[W] ForbiddenDiag: ${r.staffName} ${r.seqLabel} → ${r.hint}")
        }
        if (runs.size > 6) out.add("[W] ForbiddenDiag: ほか${runs.size - 6}件")
        return out
    }
}

object V6PortAnalyzer {
    /**
     * [3.503.0] 診断が探索本体の関数を「実際に試す」ときの回数・予算。値は従来どおり（HF77: 変えていない）。
     * 8 seed は rng 順（候補の並べ替え）に依存する網羅性の揺らぎを吸収する数で、実データ 200 seed 総当たりの
     * 結果と一致した最小の実用値（3.263.0）。過剰プローブ 240 は checker 約 72µs（3.395.0）で数 ms に収まる上限。
     */
    private object Probe {
        const val CHAIN_SEEDS = 8
        const val SURPLUS_PROBE_BUDGET = 240
        const val ADJACENT_SEED = 7L
        const val MIN_RELAX_CANDIDATES = 2
        /** [3.515.0] deepSurplus=true 時、FixSuggester（複数職員・別日を含む7種の手）へ回す時間の合計上限。
         *  実測（実データ4件・S=11/T=31）: 1呼出あたり完走で900〜1700ms。呼び出し元は編集ロック解除後の
         *  別ジョブとして呼ぶため応答性には掛からない（`MagiViewModel.deepCovODiagFollowUp`、経緯: history 3.515.1）。 */
        const val SURPLUS_DEEP_BUDGET_MS = 8000L
        /** 1呼出あたりの上限（総予算を早い者勝ちで使い切らせない）。 */
        const val SURPLUS_DEEP_PER_CALL_MS = 2000L
        /** 禁止の並びの壁を確かめる探索（[confirmForbiddenWalls]）の合計と、職員 1 人あたりの上限。1 人ぶんはセルのシートの「変更案を探す」と同じ。 */
        const val WALL_BUDGET_MS = 8000L
        const val WALL_PER_STAFF_MS = 3000L
    }

    /** `findCovUChain`（探索本体と同一関数）を [Probe.CHAIN_SEEDS] 通りの rng 順で試し、1 つでも成立すれば真。 */
    private fun chainFills(p: Problem, board: Array<IntArray>, k: Int, j: Int, exclude: Int = -1): Boolean =
        (0 until Probe.CHAIN_SEEDS).any { seed -> findCovUChain(p, board, k, j, java.util.Random(seed.toLong()), EngineConfig.currentWideC3nBreakDays(), exclude = exclude) != null }

    /** [3.642.0/UX監査 高1] 玉突き（多人数の入替）の手順。[chainFills] と同じ `findCovUChain`・同じ seed 順で、最初に成立した手順を返す。
     *  盤面は変えない。`chainVerified` の枠では必ず見つかる（同じ関数・同じ順序）。 */
    internal fun chainFixOps(p: Problem, schedule: Array<IntArray>, k: Int, j: Int): List<FixCell>? {
        val norm = normalizeSchedule(schedule, p)
        for (seed in 0 until Probe.CHAIN_SEEDS) {
            val moves = findCovUChain(p, norm, k, j, java.util.Random(seed.toLong()), EngineConfig.currentWideC3nBreakDays()) ?: continue
            return moves.map { FixCell(it[0], it[1], it[2]) }
        }
        return null
    }

    /** [3.642.0] [chainFixOps] の手順を改善提案（`FixSuggestion`）の形にする。評価は正式チェッカーの前後差分（[FixApplyGate] と同じ基準）。 */
    internal fun chainFixSuggestion(state: MagiState, p: Problem, schedule: Array<IntArray>, k: Int, j: Int, label: String): FixSuggestion? {
        val ops = chainFixOps(p, schedule, k, j) ?: return null
        val before = UnifiedViolationChecker.check(state, schedule)
        val work = schedule.copy2D()
        for (op in ops) work[op.staff][op.day] = op.toShift
        val after = UnifiedViolationChecker.check(state, work)
        // 見せる前に当てるときと同じ規則で弾く（別の職員・日・枠に必須違反を新たに生む入れ替えは出さない）。
        if (introducesHardViolation(before, after)) return null
        return suggestionOf(FixKind.CHAIN, ops, label, before, after)
    }

    /** [3.687.0/R08] 手を正式チェッカーの前後 1 回ずつで採点した案にする（未評価の 0 を確認の画面に出さない）。 */
    fun evaluatedSuggestion(state: MagiState, schedule: Array<IntArray>, kind: FixKind, ops: List<FixCell>, label: String): FixSuggestion {
        val before = UnifiedViolationChecker.check(state, schedule)
        val work = schedule.copy2D()
        for (op in ops) if (op.staff in work.indices && op.day in work[op.staff].indices) work[op.staff][op.day] = op.toShift
        return suggestionOf(kind, ops, label, before, UnifiedViolationChecker.check(state, work))
    }

    private fun suggestionOf(kind: FixKind, ops: List<FixCell>, label: String, before: ViolationReport, after: ViolationReport): FixSuggestion {
        val diff = ArrayList<Pair<String, Int>>()
        for (key in (before.breakdown.keys + after.breakdown.keys)) {
            val d = (after.breakdown[key] ?: 0) - (before.breakdown[key] ?: 0)
            if (d != 0) diff.add(key to d)
        }
        diff.sortBy { it.second }
        return FixSuggestion(kind, ops, label, after.hard - before.hard, after.total - before.total, diff)
    }

    /**
     * 塞がっていると出た並び（[ForbiddenRunDiagnosis.uncheckedWalls]）に、画面の「変更案を探す」と同じ探索（[FixSuggester]、同じ規則）を
     * 職員ごとに 1 回かけて、崩す手が本当に無いかを確かめる。この並びを消して必須違反を減らす手（[breaksForbiddenRun]）があれば
     * [ForbiddenRunDiag.oneMove]＝true（崩せる側へ移す）、探し終えて無ければ false。時間切れで見つからなかった並びはそのまま（確かめたと言わない）。
     * 多段の玉突きの段は、残り時間の半分・最長 1.5 秒まで（[FixSuggester] の決まり）＝無いことは不能の証明ではない。
     * 数秒かかるので、勤務表を待たせない別のジョブから呼ぶ。
     */
    fun confirmForbiddenWalls(
        state: MagiState, schedule: Array<IntArray>, diag: ForbiddenRunDiagnosis, budgetMs: Long = Probe.WALL_BUDGET_MS,
    ): ForbiddenRunDiagnosis {
        val p = cachedProblem(state)
        val norm = normalizeSchedule(schedule, p)
        val t0 = EngineClock.nowMs()
        val result = HashMap<ForbiddenRunDiag, Boolean>()
        for ((staff, runs) in diag.uncheckedWalls.groupBy { it.staffIndex }) {
            val left = minOf(Probe.WALL_PER_STAFF_MS, budgetMs - (EngineClock.nowMs() - t0))
            if (left <= 0) break
            val found = FixSuggester.suggestResult(state, norm, focusStaff = staff, maxResults = Int.MAX_VALUE, deadlineMs = left, ejectionChain = true)
            for (r in runs) {
                val breaks = found.suggestions.any { it.deltaHard < 0 && breaksForbiddenRun(p, norm[staff], r, it.ops) }
                if (breaks || !found.timedOut) result[r] = breaks
            }
        }
        if (result.isEmpty()) return diag
        val runs = diag.runs.map { r ->
            when (result[r]) {
                true -> r.copy(oneMove = true, hint = FORBIDDEN_ONE_MOVE_HINT)
                false -> r.copy(oneMove = false, hint = r.hint.replace(FORBIDDEN_TRIED_CELLS, FORBIDDEN_TRIED_WIDE))
                null -> r
            }
        }
        return diag.copy(runs = runs.sortedBy { it.escapable })
    }

    /** 案 [ops] を当てると、並び [run] の日のどれかが、どの禁止の並びにも入らなくなるか（セルの画面が「このセルの禁止の並びが消える案」と見分けるのと同じ物差し）。
     *  別の禁止の並びに替わるだけの案は、必須がほかで減っていても崩したと数えない。 */
    private fun breaksForbiddenRun(p: Problem, row: IntArray, run: ForbiddenRunDiag, ops: List<FixCell>): Boolean {
        val after = row.copyOf()
        for (op in ops) if (op.staff == run.staffIndex) after[op.day] = op.toShift
        val inRun = BooleanArray(p.T)
        for (c in p.cons3n) for (j0 in 0..p.T - c.seq.size)
            if (c.seq.indices.all { after[j0 + it] == c.seq[it] }) for (l in c.seq.indices) inRun[j0 + l] = true
        return run.cells.any { !inRun[it.dayIndex] }
    }

    /**
     * 人員不足(covU)の枠ごとの原因診断。エンジンは変更せず、現在の解だけを読み取り、
     * 各不足枠について「担当可能な職員の最大数(capacity)」を数え、必要数に届くかで判定する。
     *  - capacity < need → INFEASIBLE（どう割り当ててもこの枠は埋まらない＝データ上充足不可）
     *  - capacity >= need → FIXABLE（枠は足りる。他シフトに就いている人を移せば理論上は解消し得るが、
     *    並び/回数などの制約に阻まれ最適化が未到達）
     * [3.503.0] 不足（[diagnoseShortfalls]）・緩和案（[buildRelaxations]）・過剰（[diagnoseSurpluses]）に分割。出力は不変。
     */
    /** [3.692.0] 日の証明で充足不可にした枠の説明（設定ミス診断「必要人数と固定希望の衝突」と同じ根拠）。 */
    /** [3.712.0] 禁止の並びを玉突きか隣の日の調整で崩せるときの説明（画面は行に出さず「詳しく」に 1 回）。 */
    const val FORBIDDEN_CHAIN_HINT = "1セルを変えるだけでは崩せませんが、複数人の入れ替え（玉突き）か隣の日の調整で崩せます。もう一度つくると直る場合があります"
    /** 崩すと別の無理が出るが、必須違反の合計は減るときの説明（希望や手の固定を外した直後、作り直す前にも出る）。 */
    const val FORBIDDEN_REMAKE_HINT = "崩すと、抜けた席の人員不足など別の無理が出ますが、必須違反の合計は減ります。もう一度つくると直る場合があります"

    /** 全部のマスが固定で、どれを 1 つ外しても崩せないとき（[ForbiddenRunCell.stuck]）の次の一手。 */
    const val FORBIDDEN_RELEASE_NOT_ENOUGH = "1か所だけ変えても、崩せる手は見つかりませんでした。代わりに入れるシフトか、代わりに入れる人も増やしてください"
    /** 並びのセルだけでは塞がっているが、ほかの人や別の日と組み合わせると崩せるときの説明（[confirmForbiddenWalls]）。 */
    const val FORBIDDEN_ONE_MOVE_HINT = "この並びのマスだけでは崩せませんが、ほかの人や別の日と組み合わせると崩せます。勤務表のこの並びのセルから『変更案を探す』で直せます（当てると必須違反が減ります）"
    /** 塞がっている並びの説明のうち、試した範囲の部分。[confirmForbiddenWalls] が探し終えて無ければ [FORBIDDEN_TRIED_WIDE] に替える。 */
    const val FORBIDDEN_TRIED_CELLS = "各セルで試したのは 1 セルの変更・そのセルを起点にした人員の玉突き・隣の日の調整までで、" +
        "いずれも不成立でした（複数日にまたがる 2 人の入れ替えなどは試していません）。"
    const val FORBIDDEN_TRIED_WIDE = "各セルの変更・人員の玉突き・隣の日の調整のほか、ほかの人や別の日と組み合わせる手も探しましたが、崩せる手は見つかりませんでした。"

    const val DAY_PROOF_REASON = "この希望と上限のままでは埋まりません。固定された希望と個人上限0の人を除くと、この日の必要人数を同時に満たせません"

    /** [3.692.0] 盤面の人員不足のうち日の証明（[ConstraintMus.dayShortProofs]）で避けられないと示せる件数（日ごとに不足の下限で頭打ち）。HF70 の言い分け用。 */
    fun dayProofCovU(p: Problem, schedule: Array<IntArray>): Int {
        val norm = normalizeSchedule(schedule, p)
        val cov = coverage(p, norm)
        return runCatching { ConstraintMus.dayShortProofs(p) }.getOrDefault(emptyList()).sumOf { dp ->
            minOf(dp.deficit, dp.shifts.sumOf { k -> p.covUCell(k, dp.day, cov[dp.day][k]).coerceAtLeast(0) })
        }
    }

    fun diagnoseCoverage(
        state: MagiState,
        schedule: Array<IntArray> = state.schedule.toIntArray2D(),
        report: ViolationReport = UnifiedViolationChecker.check(state, schedule),
        /** [3.515.0] surplus(covO)診断は他2呼出元（ViolationComponentRepair・V6FinalPortの残存分析）が
         *  shortfalls しか読まないのに毎回計算していた無駄。falseで丸ごと省く（既定trueで挙動不変）。 */
        includeSurplus: Boolean = true,
        /** [3.515.0] trueなら同日1手で改善しない在勤者を、他の職員・別日との組合せまでFixSuggesterで
         *  深追いする（数秒かかりうるためライブ診断では既定false、経緯: history 3.515.0）。 */
        deepSurplus: Boolean = false,
    ): CoverageDiagnosis {
        val p = cachedProblem(state)
        val norm = normalizeSchedule(schedule, p)
        val cov = coverage(p, norm)
        val shortfalls = diagnoseShortfalls(state, p, norm, cov)
        val relaxations = buildRelaxations(state, p, norm, shortfalls.list)
        val surplus = if (includeSurplus) diagnoseSurpluses(state, p, norm, cov, report, deepSurplus) else Surpluses(emptyList(), 0)
        return CoverageDiagnosis(shortfalls.total, shortfalls.infeasible, shortfalls.fixable, shortfalls.list, relaxations, surplus.total, surplus.list)
    }

    private class Shortfalls(val list: List<CoverageShortfall>, val total: Int, val infeasible: Int, val fixable: Int)
    private class Surpluses(val list: List<CoverageSurplus>, val total: Int)

    /** 不足枠ごとに capacity と「なぜ今動かせないか」の 5 分類（在勤/空き番/玉突き/希望固定/禁止連続）。INFEASIBLE→miss 降順。 */
    private fun diagnoseShortfalls(state: MagiState, p: Problem, norm: Array<IntArray>, cov: Array<IntArray>): Shortfalls {
        // [なぜ埋まらないか / 三連・五連など任意長対応] 職員 i を日 j にシフト newK へ動かすと
        //   禁止連続(c3n)を作るか。Problem.makesForbiddenRun が任意長ルールを一般判定する。
        fun c3nAt(i: Int, j: Int, newK: Int): Boolean = p.makesForbiddenRun(norm, i, j, newK)
        val list = ArrayList<CoverageShortfall>()
        var infeasible = 0
        var fixable = 0
        var total = 0
        for (j in 0 until p.T) {
            for (k in 0 until p.K) {
                // [監査/実バグ修正] need1 のみを見て miss=need1-got を計算していたため、need1 が未設定で
                //   need2 単独定義のセル（Problem.covUCell の「片方定義=その値」対応セル）が丸ごと
                //   スキップされ、本物の covU(HARD) 違反が診断から完全に消えていた（need2<need1 の
                //   OR救済無視という既知の理論的エッジケースより広く、通常のデータでも起こり得る）。
                //   covUCell（source of truth）を直接使い、need1/need2 双方の OR 意味論に一致させる。
                val got = cov[j][k]
                val miss = p.covUCell(k, j, got)
                if (miss <= 0) continue
                val need = got + miss   // [表示用] 実際に不足を生んだ実効しきい値（covUCellのOR選択と整合）
                total += miss
                var capacity = 0
                val wishPinned = ArrayList<Int>()
                for (i in 0 until p.S) {
                    // この枠に固定（希望・手動）された人は上限 0 でも席を埋める（placeableFor と同じ数え方）。
                    if (!p.mayPlaceAt(i, j, k) && !(p.wishLocked(i, j) && p.lockTo(i, j) == k)) continue
                    // [3.391.0] 生の `w != k` は**実現不能な希望**（担当できないシフトへの希望）まで
                    //   「別シフトへ固定」として capacity から外していた。実現不能な希望は凍結しない
                    //   （wishLocked の規約）ので、その職員はこの枠へ回せる。過小な capacity は
                    //   verdict を FIXABLE→INFEASIBLE へ倒し「データ上、充足不可」という**誤った断定**を生む。
                    if (p.wishLocked(i, j) && p.lockTo(i, j) != k) { wishPinned.add(i); continue }   // 実現可能な希望が別シフト → この枠には回せない
                    capacity++
                }
                val verdict = if (capacity < need) CoverageVerdict.INFEASIBLE else CoverageVerdict.FIXABLE
                if (verdict == CoverageVerdict.INFEASIBLE) infeasible++ else fixable++
                val sym = state.shifts.getOrNull(k)?.kigou ?: k.toString()
                // [3.344.0] reason と同じ根拠で「いまの希望のままでは埋められない」かを値として持つ。
                var blockedNow = false
                var chainOk = false
                var forbidN = 0
                var missOnly = false
                val reason = if (verdict == CoverageVerdict.INFEASIBLE && wishPinned.isNotEmpty()) {
                    // 希望固定の人を外して数えた結果＝「データ上」は言い過ぎ（希望を取り消せば届きうる）。
                    val who = wishPinned.take(3).joinToString("・") { "${state.staff.getOrNull(it)?.name ?: "#$it"}さん" } +
                        if (wishPinned.size > 3) " ほか${wishPinned.size - 3}人" else ""
                    "いまの希望のままでは${sym}を担当できる人が${capacity}人で、必要数${need}人に届きません（${who}は希望で別の勤務に固定）。" +
                        "本人と相談して希望を調整すると、担当できる人が増えます"
                } else if (verdict == CoverageVerdict.INFEASIBLE) {
                    "担当可能な職員が${capacity}人で必要数${need}に届きません（データ上、充足不可）"
                } else {
                    // [なぜ埋まらないか] 「移せる候補」(canDo・別シフト希望でない)を、なぜ今動かせないかで
                    //   5分類する。既に在勤=capacity には入るが移動候補ではない / 空き番=休/過剰から直接移せる /
                    //   玉突き=引くと別のcovU / 希望固定=本人の希望で固定 / 禁止連続=移すと c3n。読取専用・スコア不変。
                    //   [敵対的レビュー修正] already を明示計上し free+cascade+pinned+forbid+already==capacity を
                    //   保証（旧: already を素通り=capacity と内訳合計が一致せず表示が混乱を招いた）。
                    // 「希望固定」は上の事前フィルタ（別シフトへの実現可能な希望＝capacity 対象外）で既に除外済み＝ここでは常に 0。
                    //   希望と移動先が一致する候補は「固定」でなく最良の候補（pref も同時に消える）なので free/cascade へ委ねる。
                    val pinned = 0
                    var already = 0; var free = 0; var cascade = 0; var forbid = 0
                    for (i in 0 until p.S) {
                        if (!p.mayPlaceAt(i, j, k) && !(p.wishLocked(i, j) && p.lockTo(i, j) == k)) continue
                        val m = norm[i][j]
                        // [3.391.0] 上の capacity と同じ事前フィルタ＝同じ条件に揃える（wishLocked）。
                        if (p.wishLocked(i, j) && p.lockTo(i, j) != k) continue   // 実現可能な希望が別シフト=capacity 対象外
                        if (m == k) { already++; continue }                    // 既にこのシフト=移す対象でない
                        if (c3nAt(i, j, k)) { forbid++; continue }
                        // m から1人引くと covU が増える=玉突き（多人数入替=連鎖でしか解けない）。
                        if (m in 0 until p.K && p.covUCell(m, j, cov[j][m] - 1) > p.covUCell(m, j, cov[j][m])) cascade++ else free++
                    }
                    // [3.263.0, 深い停滞調査(600秒改善ゼロ)で判明] 「玉突き」は1ホップ判定
                    // （このセルへの直接移動は別のcovUを生む）に過ぎず、その先が実際に埋まる保証が
                    // 無かった。実データ検証(findCovUChainを200 seed総当たり)で「玉突き候補はいる
                    // のに、その先を埋める人が全員その日の希望で固定されており実際は誰一人動かせ
                    // ない」という真の壁を確認済み（希望セルは wishLocked＝探索・研磨の全パスが
                    // 動かさないため、希望を破ってまでcovUを直す手は生成されない＝バグではない）。診断が
                    // 「玉突きが必要」と楽観的に言うだけでは、この壁を「もっと粘れば直る」との
                    // 誤解を招くため、findCovUChain（探索本体と同一の関数）で実在を確認してから
                    // 案内を出し分ける。
                    val chainVerified = cascade > 0 && chainFills(p, norm, k, j)
                    blockedNow = free == 0 && !(cascade > 0 && chainVerified)
                    chainOk = chainVerified
                    missOnly = blockedNow && cascade > 0
                    forbidN = forbid
                    val hint = when {
                        free > 0 -> "休みや人数に余裕のある勤務から${free}人を${sym}へ移せば埋まります（勤務表でこのセルの『変更案を探す』から直せます）"
                        cascade > 0 && chainVerified -> "すぐ移せる人がいないため、複数人を順に入れ替える手（玉突き）が必要です"
                        cascade > 0 -> CHAIN_NOT_FOUND_IN_TRIED
                        else -> "移せる人が本人の希望か禁止の並びで動かせません。希望を1件調整するか、担当を追加すると埋まりやすくなります"
                    }
                    "$hint。内訳: ${sym}を担当できる${capacity}人（すでに${sym}に${already}人）・すぐ移せる${free}人・入れ替えが要る${cascade}人・本人の希望${pinned}人・禁止の並びになる${forbid}人"
                }
                list.add(
                    CoverageShortfall(j, dayLabel(state.startDate, j), k, sym, need, got, miss, capacity,
                        verdict, reason, blockedNow, wishPinned, chainOk, forbidN, missOnly)
                )
            }
        }
        // [3.692.0] 日の証明で不足が避けられない枠を INFEASIBLE へ（その日の不足の下限ぶんだけ、不足の大きい枠から）。
        //   これが無いと設定ミス診断は「同時に成立しません」と言うのに、ここは「充足可能」と言い食い違っていた。
        for (dp in runCatching { ConstraintMus.dayShortProofs(p) }.getOrDefault(emptyList())) {
            var left = dp.deficit
            val idx = list.indices.filter { list[it].dayIndex == dp.day && list[it].shiftIndex in dp.shifts && list[it].verdict == CoverageVerdict.FIXABLE }
                .sortedByDescending { list[it].miss }
            for (x in idx) {
                if (left <= 0) break
                left -= list[x].miss
                infeasible++; fixable--
                list[x] = list[x].copy(verdict = CoverageVerdict.INFEASIBLE, blockedNow = false, searchMiss = false, dayProof = true,
                    reason = "$DAY_PROOF_REASON（${list[x].shiftSymbol}を担当できる${list[x].capacity}人のうち、この日はほかの勤務の必要人数と取り合いになります）")
            }
        }
        list.sortWith(
            compareByDescending<CoverageShortfall> { it.verdict == CoverageVerdict.INFEASIBLE }
                .thenByDescending { it.miss }
        )
        return Shortfalls(list, total, infeasible, fixable)
    }

    /**
     * [緩和案/IIS] 構造的に充足不可なシフトについて、担当追加(クロストレーニング)で解ける見込みを提示する。
     * 候補は未活用(需要のあるシフトへの稼働が少ない)職員を優先。これは担当追加の「提案」であって
     * データは一切変更しない（採否は業務担当者が判断）。HF77準拠。
     */
    private fun buildRelaxations(state: MagiState, p: Problem, norm: Array<IntArray>, shortfalls: List<CoverageShortfall>): List<String> {
        val relaxations = ArrayList<String>()
        // [同根修正] need1 単独判定だと need2 単独定義シフトの需要を見落とす（上の miss 計算と同じ穴）。
        val demandShifts = (0 until p.K).filter { kk ->
            (0 until p.T).any { jj -> p.need1[kk][jj] > 0 || (p.use2 && p.need2[kk][jj] > 0) }
        }.toSet()
        fun demandLoad(i: Int): Int = (0 until p.T).count { jj -> norm[i][jj] in demandShifts }
        val infeasByShift = shortfalls.filter { it.verdict == CoverageVerdict.INFEASIBLE }
            .groupBy { it.shiftIndex }
            .mapValues { e -> e.value.maxOf { it.miss } }
        for ((k, peakMiss) in infeasByShift.entries.sortedByDescending { it.value }) {
            val sym = state.shifts.getOrNull(k)?.kigou ?: "$k"
            val cands = (0 until p.S).filter { !p.canDo(it, k) }
                .sortedBy { demandLoad(it) }
                .take((peakMiss + 1).coerceAtLeast(Probe.MIN_RELAX_CANDIDATES))
                .map { state.staff.getOrNull(it)?.name ?: "#$it" }
            if (cands.isNotEmpty()) {
                relaxations.add("「$sym」を担当できる人が足りません（多い日で${peakMiss}人不足）。" +
                    "${cands.joinToString("・") { "${it}さん" }}（勤務が少なめ）に「$sym」の担当を追加すると、埋まりやすくなります")
            }
        }
        return relaxations
    }

    /**
     * [人員過剰(covO)の「なぜ減らないか」診断] covU診断(空き番/玉突き/希望固定/禁止連続)の対。
     * 在勤者を他シフトへ動かせば消えるはずの過剰が、なぜ最適化で解消されないかを枠ごとに示す。
     * covO は軽い SOFT 族（重みは MirrorKeys.weights）のため、動かした先で他の族が1点でも悪化すると
     * isBetter に負けて採用されない＝件数自体は「動かせるか」の構造診断であり、
     * 「動かせるのに動いていない」ことの説明にはならない点に注意（読取専用・スコア不変）。
     * [3.406.0] だから「動かせる」と言う前に、同じ目的関数で実際に 1 手試す（予算 [Probe.SURPLUS_PROBE_BUDGET]）。
     * [3.515.0] 同日1手で改善しない在勤者は、`deepSurplus=true` のときだけ [FixSuggester]（「直し方を探す」
     * と同一の探索＝他の職員との交換・別日への自己付け替え等）まで追加で試す（経緯: history 3.515.0）。
     */
    private fun diagnoseSurpluses(
        state: MagiState, p: Problem, norm: Array<IntArray>, cov: Array<IntArray>, report: ViolationReport,
        deepSurplus: Boolean = false,
    ): Surpluses {
        fun c3nAt(i: Int, j: Int, newK: Int): Boolean = p.makesForbiddenRun(norm, i, j, newK)
        val surplusList = ArrayList<CoverageSurplus>()
        var totalSurplus = 0
        val probe = norm.copy2D()
        var probeBudget = Probe.SURPLUS_PROBE_BUDGET
        var deepBudgetMs = if (deepSurplus) Probe.SURPLUS_DEEP_BUDGET_MS else 0L
        for (j in 0 until p.T) {
            for (k in 0 until p.K) {
                val got = cov[j][k]
                val excess = p.covOCell(k, j, got)
                if (excess <= 0) continue
                val need = got - excess
                totalSurplus += excess
                val sym = state.shifts.getOrNull(k)?.kigou ?: k.toString()
                var pinned = 0; var forbid = 0; var cascade = 0; var free = 0
                val pinnedIdx = ArrayList<Int>()
                // [3.406.0] 構造的に動かせる(free)ことと、最適化が採ることは別。実機ログ(2026-08-19)では covO 焦点の修復が
                //   275秒走ってなお 8件が残り、「『変更案を探す』で解消可」という断言が実測に裏切られていた
                //   （3.401.0 の GuidedFix、3.344.0 の covU 側と同じ「診断が守れない約束をする」型）。
                var freeImproving = 0
                var deepImproving = 0
                var deepTried = false
                var probedAny = false
                val famHits = HashMap<String, Int>()   // 「主因」＝試した手のうち最も多く最重悪化を出した族
                for (i in 0 until p.S) {
                    if (norm[i][j] != k) continue   // このシフトの在勤者だけが移動候補
                    // [3.391.0] 実現不能な希望は凍結しない＝「希望固定で動かせない」と案内するのは誤り
                    //   （むしろ動かすと担当外セル=groupViol も同時に消える）。wishLocked へ統一。
                    if (p.wishLocked(i, j) && p.lockTo(i, j) == k) { pinned++; pinnedIdx.add(i); continue }   // 実現可能な本人希望＝動かすとpref化
                    val alts = p.allowedShiftsForStaff(i).filter { it != k && !p.extBanned(i, j, it) }   // 拡張希望の禁止へは最適化も置かない
                    if (alts.isEmpty()) { forbid++; continue }      // 担当可能な代替シフトが無い
                    var hasRoom = false; var blockedByC3n = true
                    for (m in alts) {
                        if (c3nAt(i, j, m)) continue
                        blockedByC3n = false
                        // m へ1人足しても covO が増えない＝受け皿あり。
                        if (p.covOCell(m, j, cov[j][m] + 1) <= p.covOCell(m, j, cov[j][m])) { hasRoom = true; break }
                    }
                    when {
                        hasRoom -> {
                            free++
                            // 実際に1人動かして目的関数が改善するかを、最適化と同じ betterReport で確かめる。
                            var improvedHere = false
                            for (m in alts) {
                                if (probeBudget <= 0) break
                                if (c3nAt(i, j, m)) continue
                                if (p.covOCell(m, j, cov[j][m] + 1) > p.covOCell(m, j, cov[j][m])) continue
                                probeBudget--
                                probedAny = true
                                probe[i][j] = m
                                val after = UnifiedViolationChecker.check(state, probe)
                                probe[i][j] = k
                                if (betterReport(after, report)) { freeImproving++; improvedHere = true; break }
                                worstWorsenedFamily(after, report)?.let { famHits[it] = (famHits[it] ?: 0) + 1 }
                            }
                            // [3.515.0] 同日1手で負けた在勤者だけ深追い（他の職員・別日を含む7種の手）。
                            if (!improvedHere && deepBudgetMs > 0) {
                                deepTried = true
                                val callBudget = minOf(deepBudgetMs, Probe.SURPLUS_DEEP_PER_CALL_MS)
                                val t0 = EngineClock.nowMs()
                                // [3.515.1/バグ修正] FixSuggester のfocusShiftは日を指定できない（TallyCard向けの
                                //   月単位の意味論）ため、返った手が実際にday j自体を動かすかをここで確認する。
                                val deep = FixSuggester.suggest(state, norm, focusStaff = i, focusShift = k, maxResults = 8, deadlineMs = callBudget)
                                deepBudgetMs -= (EngineClock.nowMs() - t0)
                                if (deep.any { sug -> sug.ops.any { it.staff == i && it.day == j } }) deepImproving++
                            }
                        }
                        !blockedByC3n -> cascade++   // 代替はあるが、どこも受け皿がない＝玉突きが必要
                        else -> forbid++              // 代替は全て禁止連続で塞がる
                    }
                }
                val hint = when {
                    // 実際に試して改善した＝『変更案を探す』も同じ手を見つける。ここでだけ断言してよい。
                    freeImproving > 0 -> "在勤${freeImproving}人は他シフトへ移すだけで全体が良くなります（勤務表でこのセルの『変更案を探す』で解消できます）"
                    // [3.515.0] 同日1手は無いが、他の職員や別日との組合せなら『変更案を探す』が同じ手を見つける。
                    deepImproving > 0 -> "在勤者を1人だけ動かす手はありませんが、他の職員や別日と組み合わせれば全体が良くなります" +
                        "（勤務表でこのセルの『変更案を探す』で解消できます）"
                    // [3.515.1/バグ修正] probedAny=false（同日1手の予算 SURPLUS_PROBE_BUDGET を使い切って
                    //   未試行）でも deepTried=true（深追いは別予算で実施済み）なら「確認は打ち切った」と
                    //   言うのは誤り＝実際に試した範囲をそのまま案内する。
                    free > 0 && (probedAny || deepTried) -> {
                        val tried = if (probedAny && deepTried) "1人で動かす手・他の職員や別日との組合せも"
                            else if (deepTried) "他の職員や別日との組合せも" else "1人動かす手は"
                        "移せる先はありますが、${tried}どれも他の条件を悪化させるため最適化は採用しません" +
                            "（この過剰を減らすには、その条件を緩めるか、過剰を受け入れる必要があります）"
                    }
                    free > 0 -> "移せる先はありますが、全体が良くなるかの確認は途中で打ち切りました（過剰の枠が多いため）"
                    cascade > 0 -> "移動先はどこも定員一杯で、過剰シフトからの多人数入替（玉突き）が必要"
                    else -> "${sym}の人は本人の希望か禁止の並びで動かせません。希望を1件調整するか、担当を減らすと過剰が減りやすくなります"
                }
                surplusList.add(
                    CoverageSurplus(j, dayLabel(state.startDate, j), k, sym, need, got, excess,
                        blockedFamily = if (freeImproving == 0 && deepImproving == 0 && probedAny) MirrorKeys.all.filter { it in famHits }.maxByOrNull { famHits.getValue(it) } else null,
                        reason = "$hint。内訳: ${sym}の${got}人のうち 動かせる${free}人・玉突き必要${cascade}人・本人の希望${pinned}人・禁止の並び${forbid}人",
                        pinnedStaff = pinnedIdx)
                )
            }
        }
        surplusList.sortByDescending { it.excess }
        return Surpluses(surplusList, totalSurplus)
    }

    /**
     * [3.280.0] 禁止連続(c3n)の「なぜ崩せないか」診断。CoverageDiag と同じ設計思想:
     * エンジンは変更せず現在の解だけを読み取り、違反 run の各セルについて「単一セル変更で崩せるか」を
     * HARD 意味論（c3n 正味減・pref・covU 離脱穴）で厳密に分類する。
     *  - FREE: 安全な代替あり＝適用すれば HARD が厳密に減り、「変更案を探す」もその案を出す＝探索未到達の可能性。
     *  - CHAIN: 離脱元が covU 化するが findCovUChain（探索本体と同一関数・8 seed）で埋め直せることを実証。
     *  - ADJACENT: 代替は全て新たな禁止連続を作るが、隣接日調整（tryFixForbiddenRunViaAdjacentDay=
     *    探索本体と同一関数）で崩せることを実証。
     *  - REMAKE: 代替へ動かすと必須の合計は減るが、別の無理が出るので「変更案を探す」は出さない＝作り直せば採られる。
     *  - PINNED: 本人希望どおりのセルで、かつどの代替も**正味の HARD を減らせない**＝isBetter が正しく却下。
     *    （3.311.0 で厳密化。旧実装は希望が一致した時点で無条件に固定扱いしており、1セルが複数の
     *    禁止連続 fire に関与する局面で偽の壁を作っていた。）
     *  - BLOCKED: 全代替が「新たな禁止連続」か「covU 受け皿なし」＝この希望・担当のままでは崩せない。
     * 3.263.0 の教訓（「玉突きが必要」と楽観的に言うだけでは壁を誤解させる）に従い、CHAIN/ADJACENT は
     * 実際に探索本体の関数で成立を確認してからそう名乗る。読取専用・スコアリング不変。
     */
    fun diagnoseForbiddenRuns(
        state: MagiState,
        schedule: Array<IntArray> = state.schedule.toIntArray2D(),
    ): ForbiddenRunDiagnosis {
        val p = cachedProblem(state)
        val norm = normalizeSchedule(schedule, p)
        val cov = coverage(p, norm)
        fun sym(k: Int) = state.shifts.getOrNull(k)?.kigou ?: k.toString()
        val before = lazy { UnifiedViolationChecker.check(state, norm) }
        val runs = ArrayList<ForbiddenRunDiag>()
        val seen = HashSet<String>()   // 重複ルール（DuplicateSeq）由来の同一 run を1件に集約
        for (c in p.cons3n) {
            val seq = c.seq
            val d = seq.size
            if (d == 0 || d > p.T) continue
            val seqLabel = seq.joinToString("→") { sym(it) }
            for (i in 0 until p.S) {
                var j0 = 0
                while (j0 <= p.T - d) {
                    var z = 0
                    for (l in 0 until d) if (norm[i][j0 + l] == seq[l]) z++
                    if (z != d) { j0++; continue }   // checker の forbidden 窓完全一致と同一意味論
                    val key = "$i,$j0,$seqLabel"
                    if (!seen.add(key)) { j0++; continue }
                    val cells = ArrayList<ForbiddenRunCell>()
                    for (l in 0 until d) {
                        val j = j0 + l
                        val cur = norm[i][j]
                        cells.add(diagnoseForbiddenCell(state, p, norm, cov, i, j, cur, before))
                    }
                    val pinnedCells = cells.filter { it.escape == ForbiddenCellEscape.PINNED }
                    val byHand = pinnedCells.filter { it.byHand }
                    val pinnedDays = pinnedCells.filter { !it.byHand || it.alsoWish }.joinToString("・") { it.dayLabel }
                    val handDays = byHand.joinToString("・") { it.dayLabel }
                    val hint = when {
                        cells.any { it.escape == ForbiddenCellEscape.FREE } ->
                            "安全に崩せる手があります。勤務表のこの並びのセルから『変更案を探す』で直せます（当てると必須違反が減ります）"
                        cells.any { it.escape == ForbiddenCellEscape.CHAIN || it.escape == ForbiddenCellEscape.ADJACENT } ->
                            FORBIDDEN_CHAIN_HINT
                        cells.any { it.escape == ForbiddenCellEscape.REMAKE } -> FORBIDDEN_REMAKE_HINT
                        // [3.284.0/外部レビュー] 「証明」の強さを分ける: 全セル希望固定は「本人希望どおりの並びが
                        //   禁止パターンを構成」＝辞書式意味論(pref9000>c3n7000)の下で証明相当。それ以外の塞がり
                        //   (受け皿なし等)は「現在の探索手(単独変更・玉突き連鎖・隣接日調整)を検証して全て不成立」
                        //   という強い証拠であり、全勤務表空間の数学的な非充足証明ではない＝断定を避けた表現にする。
                        cells.all { it.escape == ForbiddenCellEscape.PINNED } && byHand.isNotEmpty() ->
                            "固定どおりに入れると禁止の並びになります（" +
                                listOfNotNull(pinnedDays.ifEmpty { null }?.let { "本人の希望: $it" }, "手で固定したマス: $handDays").joinToString(" / ") + "）。" +
                                "固定を変えない限り、どう組んでもこの禁止の並びは残ります。" +
                                forbiddenReleaseText(cells) + scoreHintOf(cells)
                        cells.all { it.escape == ForbiddenCellEscape.PINNED } ->
                            "本人の希望どおりに入れると禁止の並びになります（本人の希望: $pinnedDays）。" +
                                "希望を変えない限り、どう組んでもこの禁止の並びは残ります。" +
                                forbiddenReleaseText(cells) + scoreHintOf(cells)
                        else ->
                            "全セルが塞がっています" +
                                (if (pinnedDays.isNotEmpty()) "（本人の希望: $pinnedDays）" else "") +
                                (if (handDays.isNotEmpty()) "（手で固定したマス: $handDays）" else "") +
                                "。" + FORBIDDEN_TRIED_CELLS +
                                "周辺の希望を1件調整するか、担当を追加してください" + scoreHintOf(cells)
                    }
                    runs.add(ForbiddenRunDiag(i, state.staff.getOrNull(i)?.name ?: "#$i", j0, seqLabel, cells, hint))
                    j0++
                }
            }
        }
        // 構造的に塞がっている run（＝業務担当者の対処が必要）を先頭へ。
        runs.sortWith(compareBy { it.escapable })
        return ForbiddenRunDiagnosis(runs.size, runs)
    }

    /** 1 ホップの入れ替え候補はいるが、確かめた玉突きでは埋まらなかった枠（埋まらないと断定しない）。 */
    const val CHAIN_NOT_FOUND_IN_TRIED = "試した入れ替えの範囲では埋まりませんでした（自動作成で見つかる場合があります）"

    /** 希望を破ると HARD 件数は同じでも weightedScore が下がるときに添える一文（表示専用）。 */
    const val WISH_SCORE_HINT = "この希望を1件調整すると、全体の点数は良くなります"

    private fun scoreHintOf(cells: List<ForbiddenRunCell>): String =
        if (cells.any { it.escape == ForbiddenCellEscape.PINNED && it.detail.endsWith(WISH_SCORE_HINT) }) "。$WISH_SCORE_HINT" else ""

    /** run 内の1セル (i,j,cur) の脱出可否を判定する（diagnoseForbiddenRuns 専用の下請け）。 */
    /**
     * [3.343.0] 多段手（隣接日調整）を当てた行が、**正味の HARD** で改善しているか。
     * c3n も pref も HARD の件数和なので同じ単位で足して比べる。`tryFixForbiddenRunViaAdjacentDay` と
     * その内部の `findCovUChain` は他職員の希望固定を守るため、行 [i] だけを見れば足りる。
     */
    private fun netHardImproves(
        p: Problem, before: Array<IntArray>, after: Array<IntArray>, i: Int, c3nBefore: Int,
    ): Boolean {
        val c3nAfter = C1DeltaPrefilter.staffC3nFires(p, IntArray(p.T) { after[i][it] })
        return c3nAfter + prefMissesOf(p, after, i) + c3wOf(p, after, i) + extWishOf(p, after, i) <
            c3nBefore + prefMissesOf(p, before, i) + c3wOf(p, before, i) + extWishOf(p, before, i)
    }

    /** 職員 [i] の行の c3w（希望の前日に禁止, HARD）件数。 */
    private fun c3wOf(p: Problem, board: Array<IntArray>, i: Int): Int =
        (0 until p.T).count { d -> p.c3wBanned(i, d, board[i][d]) }

    /** 職員 [i] の行の extWish（拡張希望の違反, HARD）件数。 */
    private fun extWishOf(p: Problem, board: Array<IntArray>, i: Int): Int =
        (0 until p.T).count { d -> p.extWishBanned(i, d, board[i][d]) }

    /** 職員 [i] の行で「実現可能な希望どおりでない」日数（＝pref の HARD 件数）。 */
    private fun prefMissesOf(p: Problem, board: Array<IntArray>, i: Int): Int =
        (0 until p.T).count { d -> p.wishFixed(i, d) && p.wish[i][d] != board[i][d] }

    /** 全部のマスが希望か手の固定でできた禁止の並びの直し方。案内に並べた日の一部しか効かないときは、効く日を名指しする。 */
    private fun forbiddenReleaseText(cells: List<ForbiddenRunCell>): String {
        val open = cells.filter { !it.stuck }
        val wish = open.filter { !it.byHand }
        val unpin = open.filter { it.byHand && !it.alsoWish }
        fun days(works: List<ForbiddenRunCell>) = works.joinToString("か") { it.dayLabel } + "の"
        val wishAsk = if (wish.size < cells.count { !it.byHand || it.alsoWish }) days(wish) + "希望を調整" else "希望を1件調整"
        val unpinAsk = (if (unpin.size < cells.count { it.byHand }) days(unpin) else "") + "手の固定を外"
        return when {
            open.isEmpty() -> FORBIDDEN_RELEASE_NOT_ENOUGH
            wish.size == cells.size -> "本人と相談して、どちらか1件の希望を調整してください"
            wish.isNotEmpty() && unpin.isNotEmpty() -> "勤務表で${unpinAsk}すか、本人と相談して${wishAsk}してください"
            wish.isNotEmpty() -> "本人と相談して${wishAsk}してください"
            unpin.isNotEmpty() -> "勤務表で${unpinAsk}してください"
            else -> "勤務表で${if (open.size < cells.size) days(open) else ""}手の固定を外し、本人と相談してその日の希望も調整してください"
        }
    }

    private fun diagnoseForbiddenCell(
        state: MagiState, p: Problem, norm: Array<IntArray>, cov: Array<IntArray>,
        i: Int, j: Int, cur: Int, before: Lazy<ViolationReport>,
    ): ForbiddenRunCell {
        // 縛った値が今の値と違うマスは、勤務表づくりも「変更案を探す」も、その値へしか動かさない。
        val lock = if (p.wishLocked(i, j)) p.lockTo(i, j) else -1
        val cell = diagnoseForbiddenCellMoves(state, p, norm, cov, i, j, cur, lock.takeIf { it >= 0 && it != cur }, if (lock == cur) null else before.value)
        // 探索・研磨は希望どおりのセルを動かさない（wishPinStrict）。崩せる手が見つかってもそれは固定を変える手＝利用者の操作なので
        //   「探索未到達」に見せず、手が無いセルも「試した手では」に入れず、希望か手の固定として返す。
        if (lock != cur) return cell
        val byHand = p.pinned(i, j)
        val wish = if (p.wishFixed(i, j)) p.wish[i][j] else null
        // 固定や希望を外した設定で、同じ判定をもう一度行う（抜けた席に入る人がいなければ、外しても崩せない）。言ったとおりに外した直後の画面も同じ答えになる。
        fun without(s: MagiState, only: Int? = null) = diagnoseForbiddenCellMoves(s, Problem(s), norm, cov, i, j, cur, only)
        val unpinned = if (byHand) state.copy(manualPins = state.manualPins.filterNot { it.staff == i && it.day == j }) else state
        // 固定を外すと、本人の希望があるマスは希望のシフトへ動く。
        val toWish = byHand && wish != null && wish != cur && without(unpinned, only = wish).escape != ForbiddenCellEscape.BLOCKED
        val free = if (toWish) cell else without(if (wish != null) unpinned.copy(wishes = unpinned.wishes - "$i,$j") else unpinned)
        val stuck = !toWish && free.escape == ForbiddenCellEscape.BLOCKED
        if (cell.escape == ForbiddenCellEscape.PINNED && !stuck && !byHand) return cell
        val alsoWish = byHand && wish != null && !toWish && (wish == cur || !stuck)
        val held = when {
            byHand && wish == cur -> "本人希望と手の固定=${cell.shiftSymbol}（勤務表づくりはどちらも動かしません。"
            byHand -> "手で固定=${cell.shiftSymbol}（勤務表づくりは固定を動かしません。"
            else -> "本人希望=${cell.shiftSymbol}（勤務表づくりは希望を動かしません。"
        }
        val then = when {
            stuck -> "${if (alsoWish) "固定を外して希望を変えて" else if (byHand) "固定を外して" else "この希望を変えて"}も、このマスだけでは崩せません: ${free.detail}）"
            alsoWish -> "勤務表で固定を外し、希望も変えれば崩せます）"
            byHand -> "勤務表で固定を外せば崩せます）"
            else -> "この希望を1件変えれば崩せます）"
        }
        return cell.copy(escape = ForbiddenCellEscape.PINNED, detail = held + then, byHand = byHand, alsoWish = alsoWish, stuck = stuck)
    }

    /** [only]＝このシフトへ動かす手だけを見る（縛った値は、上限 0 でふだんは置かないシフトでも反映する）。
     *  [before]＝いまの盤面の検査結果。渡すと、必須が減る手のうち「変更案を探す」が出す手（別の所に必須違反を作らず、固定した回数も崩さない＝[FixSuggester] と
     *  同じ規則）だけを FREE、ほかを REMAKE と呼ぶ。固定や希望を外した設定での見立てでは分けない。 */
    private fun diagnoseForbiddenCellMoves(
        state: MagiState, p: Problem, norm: Array<IntArray>, cov: Array<IntArray>,
        i: Int, j: Int, cur: Int, only: Int? = null, before: ViolationReport? = null,
    ): ForbiddenRunCell {
        val label = dayLabel(state.startDate, j)
        val curSym = state.shifts.getOrNull(cur)?.kigou ?: cur.toString()
        // [3.311.0] 希望どおりのセルでも**即 PINNED にはしない**。
        //   旧実装は `wishLocked && wish == cur` で HARD 差分を一切見ずに早期 return しており、
        //   その根拠（「pref +1 が c3n −1 を相殺する」）は**そのセルが c3n fire
        //   1件にしか関与しない場合しか成り立たない**。例: 禁止「A→A」・行 A,A,A の中央セルは
        //   2件の fire に関与し、B へ動かすと c3n 2→0 / pref 0→1 ＝ betterReport の第1キー hard が
        //   2→1 と厳密に改善する（weighted も c3n 2件ぶん→pref 1件ぶんへ下がる）。つまり isBetter は採用する＝固定ではない。
        //   偽の PINNED は run 全体を「構造壁」と誤診し、3.281.0 の短い停滞タイムアウトを早期に
        //   発火させうる。そこで pref の増加分を c3n の正味減と同じ土俵で勘定する。
        val prefCost = if (p.wishFixed(i, j) && p.wish[i][j] == cur) 1 else 0
        // 行 fires の正味減判定（C1DeltaPrefilter.screenCell と同じ row-local 差分・staffC3nFires を共用）。
        val row = IntArray(p.T) { norm[i][it] }
        val firesBefore = C1DeltaPrefilter.staffC3nFires(p, row)
        fun c3nAfter(m: Int): Int {
            row[j] = m
            val after = C1DeltaPrefilter.staffC3nFires(p, row)
            row[j] = cur
            return after
        }
        // 離脱で (cur, j) に covU 穴が空くか。空くなら findCovUChain（探索本体と同一関数）で埋まるか実証する。
        val cnt = if (cur in 0 until p.K) cov[j][cur] else 0
        val hole = if (cur in 0 until p.K) p.covUCell(cur, j, cnt - 1) - p.covUCell(cur, j, cnt) else 0
        val departureHole = hole > 0
        fun chainFills(board: Array<IntArray>): Boolean = chainFills(p, board, cur, j, exclude = i)
        fun offered(m: Int): Boolean {
            val tmp = norm.copy2D().also { it[i][j] = m }
            return before == null || !introducesHardViolation(before, UnifiedViolationChecker.check(state, tmp)) && !exactPinRegression(p, norm, tmp)
        }
        var c3nBlocked = 0
        var noReceiver = 0
        var prefBlocked = 0   // c3n は減るが、希望を破る代金（pref +1）を払えない代替の数
        var c3wBlocked = 0    // c3n は減るが、代わりに希望の前日に禁止（c3w）を作る代替の数
        // HARD 件数は同じでも、重み（MirrorKeys.weightOf）では希望を破るほうが点数が良くなる代替があるか（表示専用）。
        var scoreImproves = false
        val c3wCur = if (p.c3wBanned(i, j, cur)) 1 else 0
        // 今のセルが拡張希望の違反なら、代替（禁止へは置かない）へ動かすだけで必須が 1 減る（3.653.0）。
        val extGain = if (p.extWishBanned(i, j, cur)) 1 else 0
        var chainOk: Int? = null      // CHAIN が成立した代替シフト
        var adjOk: Int? = null        // ADJACENT が成立した代替シフト
        var remake: Int? = null       // 必須の合計は減るが「変更案を探す」が出さない代替シフト
        var alts = 0
        for (m in if (only != null) intArrayOf(only) else p.allowedShiftsForStaff(i)) {
            if (m == cur || p.extBanned(i, j, m)) continue   // 拡張希望の禁止へは最適化も置かない
            alts++
            val after = c3nAfter(m)
            // 正味 HARD が減るか（希望を破る手は pref が 1 増える。hard は族横断の件数和なので同じ単位）。
            val c3wDelta = (if (p.c3wBanned(i, j, m)) 1 else 0) - c3wCur
            val otherHard = c3wDelta - extGain
            val netOk = after + prefCost + otherHard < firesBefore
            // 「新たな禁止連続を作る（＝そもそも c3n が減らない）」かどうかは pref 代とは別問題。
            //   両者を混ぜると、c3n は減るのに pref 代を払えないだけの代替まで隣接日調整へ流れてしまう。
            val createsNewRun = after >= firesBefore
            // 必須の合計が減るか。抜けた席が不足しても、着いた先の不足・2 本以上の並び・担当外・希望外れが直れば減ることがある。
            val mends = p.covUCell(m, j, cov[j][m]) - p.covUCell(m, j, cov[j][m] + 1) + (if (p.canDo(i, cur)) 0 else 1) +
                (if (p.wishFixed(i, j) && p.wish[i][j] == m) 1 else 0)
            if (netOk && !departureHole || !createsNewRun && after + prefCost + otherHard + hole - mends < firesBefore) {
                if (offered(m)) return ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.FREE, "代替「${state.shifts.getOrNull(m)?.kigou ?: m}」へ変更可")
                if (remake == null) remake = m
                if (!departureHole) continue
            }
            if (netOk) {
                // 離脱穴あり → 実際に動かした盤面で連鎖が埋まるかを実証。
                if (chainOk == null) {
                    val tmp = Array(p.S) { norm[it].clone() }
                    tmp[i][j] = m
                    if (chainFills(tmp)) chainOk = m else noReceiver++
                } else noReceiver++   // 既に CHAIN 成立済み＝以降の重い連鎖検証は省略（分類は不変）
            } else if (!createsNewRun && after + otherHard >= firesBefore) {
                c3wBlocked++
            } else if (!createsNewRun) {
                // c3n 自体は減るが、希望を破る代金を払うと正味では減らない＝希望が本当に効いている。
                prefBlocked++
                val weighted = (after - firesBefore) * ObjectiveWeights.of("c3n") +
                    prefCost * ObjectiveWeights.of("pref") + c3wDelta * ObjectiveWeights.of("c3w") - extGain * ObjectiveWeights.of("extWish")
                if (prefCost > 0 && !departureHole && after + prefCost + otherHard == firesBefore && weighted < 0) scoreImproves = true
            } else {
                // この代替は新たな禁止連続を作る → 隣接日調整（探索本体と同一関数）で崩せるか実証。
                if (adjOk == null && chainOk == null) {
                    val tmp = Array(p.S) { norm[it].clone() }
                    tmp[i][j] = m   // 隣の日の並びは、このマスを変えたあとの形で見る
                    val extra = tryFixForbiddenRunViaAdjacentDay(p, tmp, i, j, m, java.util.Random(Probe.ADJACENT_SEED), EngineConfig.currentWideC3nBreakDays())
                    if (extra != null) {
                        // 隣接日の手＋本セルの変更を適用し、本セルの離脱穴が残るなら連鎖で埋まるかまで確認。
                        for (mv in extra) tmp[mv[0]][mv[1]] = mv[2]
                        // [3.343.0] **多段手でも正味の HARD が減るかまで見る**。3.311.0 で PINNED 判定へ
                        //   `prefCost` を入れたとき、この分岐（隣接日調整）には入れ忘れていた。隣接日調整は
                        //   この職員の複数日を動かすので、本セルだけでなく**行全体の希望違反**が増えうる。
                        //   実データで「本人希望のセルを休へ変えれば崩せる」と誤って ADJACENT を出しており
                        //   （c3n −1 に対し pref +1 ＝ HARD 件数は正味 0。希望セルは wishLocked で探索が動かさない）、
                        //   利用者に「探索が見つけていないだけ」という誤った期待を与えていた。さらに
                        //   3.281.0 の停滞打ち切り（全 run 塞がりなら短い閾値）が発火せず時間も余計に使う。
                        if (netHardImproves(p, norm, tmp, i, firesBefore) &&
                            (!departureHole || chainFills(tmp))
                        ) {
                            adjOk = m
                        } else if (prefMissesOf(p, tmp, i) > prefMissesOf(p, norm, i)) {
                            // 並びは崩せるが、希望を破る代金のほうが高い＝希望が本当に効いている。
                            prefBlocked++
                        } else {
                            c3nBlocked++
                        }
                    } else c3nBlocked++
                } else c3nBlocked++
            }
        }
        return when {
            chainOk != null -> ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.CHAIN,
                "「${state.shifts.getOrNull(chainOk)?.kigou ?: chainOk}」へ変更＋玉突き連鎖で成立")
            adjOk != null -> ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.ADJACENT,
                "「${state.shifts.getOrNull(adjOk)?.kigou ?: adjOk}」へ変更＋隣接日調整で成立")
            remake != null -> ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.REMAKE,
                "「${state.shifts.getOrNull(remake)?.kigou ?: remake}」へ変更すると必須違反の合計は減る（代わりに別の無理が出る）")
            alts == 0 -> ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.BLOCKED, "代替シフトなし")
            // [3.311.0] 希望どおりのセルで、かつどの代替も正味 HARD を減らせなかったときだけ
            //   「希望固定」と名乗る（旧: 希望が一致した時点で無条件に固定扱い）。
            prefBlocked > 0 -> ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.PINNED,
                "本人希望=$curSym（動かしても正味の必須違反が減らない）" + if (scoreImproves) "。$WISH_SCORE_HINT" else "")
            else -> ForbiddenRunCell(j, label, curSym, ForbiddenCellEscape.BLOCKED,
                "代替${alts}件全滅: 新たな禁止の並び${c3nBlocked}・人員不足の受け皿なし${noReceiver}" +
                    if (c3wBlocked > 0) "・希望の前日に禁止${c3wBlocked}" else "")
        }
    }

    fun analyze(
        state: MagiState,
        schedule: Array<IntArray> = state.schedule.toIntArray2D(),
        report: ViolationReport = UnifiedViolationChecker.check(state, schedule),
    ): V6PortReport {
        val p = cachedProblem(state)
        val normalized = normalizeSchedule(schedule, p)
        val cov = coverage(p, normalized)
        val counts = countMatrix(p, normalized)
        val dayRisks = buildDayRisks(state, p, cov)
        val demand = totalDemand(p)
        val covU = report.breakdown["covU"] ?: 0
        val coveragePct = if (demand > 0) {
            (((demand - covU).coerceAtLeast(0).toDouble() / demand.toDouble()) * 100.0).roundToInt()
        } else null

        var topRiskDay = -1
        var topRiskLabel = "-"
        var topRiskShortage = 0
        for (risk in dayRisks) {
            if (risk.shortage > topRiskShortage) {
                topRiskDay = risk.dayIndex
                topRiskLabel = risk.label
                topRiskShortage = risk.shortage
            }
        }

        val hardGuard = report.breakdown["groupViol"] ?: 0
        val hardCore = (report.breakdown["c3n"] ?: 0) + (report.breakdown["covU"] ?: 0) + (report.breakdown["pref"] ?: 0) + (report.breakdown["c3w"] ?: 0) + (report.breakdown["extWish"] ?: 0)
        val softCore = (report.total - hardGuard - hardCore).coerceAtLeast(0)
        val staffViol = staffViolationCounts(p, report)

        return V6PortReport(
            coveragePct = coveragePct,
            demand = demand,
            covU = covU,
            hardCore = hardCore,
            hardGuard = hardGuard,
            softCore = softCore,
            topRiskDay = topRiskDay,
            topRiskLabel = topRiskLabel,
            topRiskShortage = topRiskShortage,
            dayRisks = dayRisks,
            staffProfiles = buildStaffProfiles(state, p, normalized, counts, staffViol),
            aptPenalty = aptPenalty(state, p, counts),
            equPenalty = equalizationPenalty(state, p, normalized, counts, report.breakdown),
            sanityWarnings = sanityWarnings(state, p, normalized),
            sanityNotes = sanityNotes(state),
        )
    }

    private fun totalDemand(p: Problem): Int {
        var out = 0
        for (j in 0 until p.T) {
            for (k in 0 until p.K) {
                // [3.379.0] need2 単独定義の需要も数える（`covUCell(k,j,0)` = 誰も置かないときの不足＝実効需要）。
                out += p.covUCell(k, j, 0)
            }
        }
        return out
    }

    private fun buildDayRisks(state: MagiState, p: Problem, cov: Array<IntArray>): List<V6DayRisk> {
        val out = ArrayList<V6DayRisk>(p.T)
        for (j in 0 until p.T) {
            var shortfall = 0
            var surplus = 0
            val parts = ArrayList<String>()
            for (k in 0 until p.K) {
                // [3.557.0] 過剰は下限0のシフト（休＝上限だけ設定）でも立つので、不足用の need ガードより前で数える。
                surplus += p.covOCell(k, j, cov[j][k])   // [3.527.0] 日別ヘッダの「▲N」用（ユーザー明示指示）
                // [3.379.0] 同上。need1 だけ見ると need2 単独定義シフトの不足が日別リスクに出なかった。
                val miss = p.covUCell(k, j, cov[j][k])
                val need = p.covUCell(k, j, 0)
                if (need <= 0) continue
                shortfall += miss
                if (miss > 0) {
                    val sym = state.shifts.getOrNull(k)?.kigou ?: k.toString()
                    parts.add("${sym}×${miss}")
                }
            }
            out.add(V6DayRisk(j, dayLabel(state.startDate, j), shortfall, parts.joinToString(" "), surplus))
        }
        return out
    }

    private fun staffViolationCounts(p: Problem, report: ViolationReport): IntArray {
        val out = IntArray(p.S)
        fun addCellKey(key: String) {
            val i = key.substringBefore(',').toIntOrNull() ?: return
            if (i in 0 until p.S) out[i]++
        }
        for (key in report.violations.keys) addCellKey(key)
        for (key in report.countViolations.keys) addCellKey(key)
        return out
    }

    private fun buildStaffProfiles(
        state: MagiState,
        p: Problem,
        schedule: Array<IntArray>,
        counts: Array<IntArray>,
        staffViol: IntArray,
    ): List<V6StaffProfile> {
        // [監査(未レビュー領域再監査) 実バグ修正] 休記号改名時に rest=-1 となり「schedule!=-1」が常に真＝
        //   全職員を全日勤務と誤カウントしていた（3.103.0でweeklyに適用済みの p.restIdx フォールバックへ統一）。
        // [3.603.0] 休シフト未設定(null)なら同じ理由で「全日勤務」表示に自然劣化する（診断表示のみ・
        //   ブロックは入口のV6SanityPortが担う）。
        val rest = p.restIdx
        val profiles = ArrayList<V6StaffProfile>(p.S)
        for (i in 0 until p.S) {
            var work = 0
            for (j in 0 until p.T) if (schedule[i][j] != rest) work++

            val pairs = ArrayList<Pair<Int, Int>>()
            for (k in 0 until p.K) {
                val n = counts[i][k]
                if (n > 0) pairs.add(Pair(k, n))
            }
            pairs.sortByDescending { pair -> pair.second }
            val parts = ArrayList<String>()
            val limit = minOf(3, pairs.size)
            for (idx in 0 until limit) {
                val k = pairs[idx].first
                val n = pairs[idx].second
                val sym = state.shifts.getOrNull(k)?.kigou ?: k.toString()
                parts.add("${sym}:${n}")
            }
            val staff = state.staff.getOrNull(i)
            val g = staff?.groupIdx ?: -1
            profiles.add(
                V6StaffProfile(
                    staffIndex = i,
                    name = staff?.name ?: "#${i}",
                    groupSymbol = state.groups.getOrNull(g)?.kigou ?: "",
                    workCount = work,
                    violationCount = staffViol.getOrElse(i) { 0 },
                    workloadText = parts.joinToString(" / "),
                )
            )
        }
        profiles.sortWith(compareByDescending<V6StaffProfile> { it.violationCount }.thenByDescending { it.workCount })
        return profiles
    }

    /** V6 CountApt port: sum((count - apt)^2 / apt^2), group aptitude expanded to staff. */
    private fun aptPenalty(state: MagiState, p: Problem, counts: Array<IntArray>): Double {
        var out = 0.0
        for (i in 0 until p.S) {
            val g = p.sgrp.getOrNull(i) ?: continue
            val row = state.groupShiftApt.getOrNull(g) ?: continue
            for (k in 0 until p.K) {
                val apt = row.getOrNull(k)?.trim()?.toDoubleOrNull() ?: continue
                if (apt <= 0.0) continue
                val d = counts[i][k].toDouble() - apt
                out += (d * d) / (apt * apt)
            }
        }
        return out
    }

    /** Compact V6 equalization overview: member variance + day-of-week variance with HARD-aware psi. */
    private fun equalizationPenalty(
        state: MagiState,
        p: Problem,
        schedule: Array<IntArray>,
        counts: Array<IntArray>,
        breakdown: Map<String, Int>,
    ): Double {
        if (p.S == 0 || p.T == 0 || p.K == 0 || p.G == 0) return 0.0
        val members = Array(p.G) { ArrayList<Int>() }
        for (i in 0 until p.S) {
            val g = p.sgrp[i]
            if (g in 0 until p.G) members[g].add(i)
        }

        var raw = 0.0
        for (g in 0 until p.G) {
            val gs = state.groupShift.getOrNull(g) ?: continue
            val mem = members[g]
            if (mem.isEmpty()) continue
            for (k in 0 until p.K) {
                if (gs.getOrNull(k) != 1) continue
                if (mem.size == 1) {
                    val i = mem[0]
                    val explicit = explicitTarget(p, i, k)
                    val apt = state.groupShiftApt.getOrNull(g)?.getOrNull(k)?.trim()?.toDoubleOrNull()
                    val target = explicit ?: apt ?: continue
                    val dev = counts[i][k].toDouble() - target
                    raw += dev * dev + abs(dev) * 2.0
                } else {
                    raw += spreadTerm(mem) { i -> counts[i][k] }
                }
            }
        }

        val startDow = startDow(state.startDate)
        val dowCnt = Array(p.S) { Array(7) { IntArray(p.K) } }
        for (i in 0 until p.S) {
            for (j in 0 until p.T) {
                val k = schedule[i][j]
                if (k in 0 until p.K) dowCnt[i][(startDow + j) % 7][k]++
            }
        }
        for (g in 0 until p.G) {
            val gs = state.groupShift.getOrNull(g) ?: continue
            val mem = members[g]
            if (mem.size <= 1) continue
            for (dow in 0 until 7) {
                for (k in 0 until p.K) {
                    if (gs.getOrNull(k) != 1) continue
                    raw += spreadTerm(mem) { i -> dowCnt[i][dow][k] }
                }
            }
        }
        val hard = (breakdown["groupViol"] ?: 0) + (breakdown["c3n"] ?: 0) + (breakdown["covU"] ?: 0) + (breakdown["pref"] ?: 0) + (breakdown["c3w"] ?: 0) + (breakdown["extWish"] ?: 0)
        val psi = max(0.2, 1.0 / (1.0 + 10.0 * hard.toDouble()))
        return raw * psi
    }

    /** 群メンバー間の散らばり: 平均からの二乗偏差和＋最大絶対偏差×2（V6 equalization の項。[3.503.0] 2 か所の複製を統合）。 */
    private inline fun spreadTerm(mem: List<Int>, value: (Int) -> Int): Double {
        var sum = 0
        for (i in mem) sum += value(i)
        val mean = sum.toDouble() / mem.size.toDouble()
        var varSum = 0.0
        var maxDev = 0.0
        for (i in mem) {
            val d = value(i).toDouble() - mean
            varSum += d * d
            maxDev = max(maxDev, abs(d))
        }
        return varSum + maxDev * 2.0
    }

    private fun explicitTarget(p: Problem, i: Int, k: Int): Double? {
        val loSet = p.rangeLo[i][k] != Int.MIN_VALUE
        val hiSet = p.rangeHi[i][k] != Int.MAX_VALUE
        return when {
            loSet && hiSet -> (p.rangeLo[i][k] + p.rangeHi[i][k]).toDouble() / 2.0
            loSet -> p.rangeLo[i][k].toDouble()
            hiSet -> p.rangeHi[i][k].toDouble()
            else -> null
        }
    }

    private fun sanityWarnings(state: MagiState, p: Problem, schedule: Array<IntArray>): List<String> {
        val warns = ArrayList<String>()
        var badAssign = 0
        for (i in 0 until p.S) {
            for (j in 0 until p.T) {
                val k = schedule[i][j]
                if (k in 0 until p.K && !p.canDo(i, k)) badAssign++
            }
        }
        if (badAssign > 0) warns.add("担当外のシフトに入っているセルが ${badAssign} 件あります。勤務表で直すか、条件タブの『年間マスター』の『① シフト・グループ』で担当を追加できます")

        var badWish = 0
        for ((key, k) in state.wishes) {
            val (i, j) = parseKeyPair(key)
            if (i == null || j == null || i !in 0 until p.S || j !in 0 until p.T || k !in 0 until p.K) {
                badWish++
            } else if (!p.canDo(i, k)) {
                badWish++
            }
        }
        if (badWish > 0) warns.add("期間の外か担当外の希望が ${badWish} 件あります。条件タブの『月次条件』の『希望シフト登録』で見直せます")

        var badRange = 0
        for ((key, r) in state.staffRange) {
            val (i, k) = parseKeyPair(key)
            val lo = r.lo.trim().toIntOrNull()
            val hi = r.hi.trim().toIntOrNull()
            if (i == null || k == null || i !in 0 until p.S || k !in 0 until p.K) badRange++
            if (lo != null && hi != null && lo > hi) badRange++
        }
        if (badRange > 0) warns.add("ひとりの回数の上限・下限に、職員かシフトが見つからない行か、下限が上限より大きい行が ${badRange} 件あります。" +
            "条件タブの『年間マスター』の『③ 回数（1人あたり）』で見直せます")

        val dup = duplicatePatternCount(state)
        if (dup > 0) warns.add("勤務の並びのルールに、同じ並びの重複が ${dup} 件あります。条件タブの『年間マスター』の『⑤ 並び・期間の制約』で整理できます")
        return warns
    }

    /** "i,j" 形式のキーを 2 つの Int? に分解する（欠け・非数は null。[3.503.0] wishes/staffRange の重複を統合）。 */
    private fun parseKeyPair(key: String): Pair<Int?, Int?> {
        val parts = key.split(',')
        return Pair(parts.getOrNull(0)?.toIntOrNull(), parts.getOrNull(1)?.toIntOrNull())
    }

    private fun sanityNotes(state: MagiState): List<String> {
        val notes = ArrayList<String>()
        // 使わない設定の案内＝警告（画面の赤）でなく注記（ログだけ）。
        if (state.cons41.isEmpty()) notes.add("グループのレンジが未設定です。グループごとの1日の人数の範囲を使うなら、条件タブの『年間マスター』の『④ 人数と組み合わせ』で設定できます")
        var aptSet = 0
        for (row in state.groupShiftApt) for (cell in row) if (cell.trim().isNotEmpty()) aptSet++
        notes.add("groupShiftApt 適切回数: ${aptSet} 件設定")
        if (state.needDay1.isEmpty() && state.needDay2.isEmpty()) notes.add("needDay1/needDay2 は全空です（shift既定 need を使用）")
        notes.add("V6 Native overview: リスクカレンダー / 負荷プロフィール / SanityCheck 有効")
        return notes
    }

    private fun duplicatePatternCount(state: MagiState): Int {
        return countDuplicatePatternRows(state.cons3) +
            countDuplicatePatternRows(state.cons3n) +
            countDuplicatePatternRows(state.cons3m) +
            countDuplicatePatternRows(state.cons3mn)
    }

    private fun countDuplicatePatternRows(rows: List<C3Row>): Int {
        val seen = HashSet<String>()
        var dup = 0
        for (row in rows) {
            val symbols = ArrayList<String>()
            for (s in row.pattern) {
                if (s.isBlank()) break
                symbols.add(s)
            }
            val key = symbols.joinToString("→")
            if (key.isBlank()) continue
            if (!seen.add(key)) dup++
        }
        return dup
    }
}

fun dayLabel(startDate: String, offset: Int): String {
    return try {
        val d = LocalDate.parse(startDate).plusDays(offset.toLong())
        val wd = "月火水木金土日"[d.dayOfWeek.value - 1]
        "${d.monthValue}/${d.dayOfMonth}(${wd})"
    } catch (_: Exception) {
        "${offset + 1}日"
    }
}

private fun startDow(startDate: String): Int {
    return try {
        LocalDate.parse(startDate).dayOfWeek.value % 7
    } catch (_: Exception) {
        0
    }
}
