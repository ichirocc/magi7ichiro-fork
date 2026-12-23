package com.magi.app.v6

import com.magi.app.model.MagiState
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/**
 * Final bridge for Web App-level handlers.
 *
 * V6 Web kept many behaviors inside React App methods instead of standalone
 * worker functions: handleSmartInitial, handleCheck, handleOptimize, busy-detail
 * construction, impossible-wish gate, algorithm labels, and post-optimization
 * HF80/HF67/HF66/HF70 chaining.  This object ports those App-level semantics as
 * pure Kotlin so ViewModel/Compose can call the same workflow without WebView.
 */
/** 勤務表最適化のタイムアウト上限（秒）。高精度を保ったまま5分(300s)以内へ圧縮（停滞早期脱出＋RSI++をこの予算に収める）。 */
const val MAX_OPTIMIZE_SEC = 600
/** 後処理（研磨）の取り分（秒）。制限時間＝探索の時間で、後処理はその後ろにこの秒数だけ足す（3.659.0 利用者指示「60秒 + 10秒」）。 */
const val POST_RESERVE_SEC = 10
/** 玉突き（パイプラインの深い探索）の取り分（秒）。後処理の後ろにさらに足す（3.659.0 利用者指示「探索60秒後処理10秒玉突き検索10秒」）。 */
const val CHAIN_RESERVE_SEC = 10
/** CP-SAT 併走のワーカー数（探索の 8 本と同時に走る。docs/cpsat_formal.md）。 */
const val CPSAT_WORKERS = 2
/** 解き直し（[CpsatResolve]）へ切り替える停滞: 探索の最良がこの時間 改善しなければ探索を終える（2026-11-16 ユーザー指示「暫定値は改善なし 10秒」＝HF77 明示数値）。 */
const val CPSAT_RESOLVE_STALL_MS = 10_000L

/** 上限 0 の日に置いて必須違反を減らす最終段（[DayCapHardRelief]）の持ち時間。 */
const val DAYCAP_RELIEF_MS = 3_000L
/** 同じ最終段の CP-SAT 版（[DayCapHardRelief.applyCpsat]）の持ち時間（秒）。必須が減らないと分かれば数秒で終わる。 */
const val DAYCAP_CPSAT_RELIEF_SEC = 20.0
/** その段の進み具合の知らせの名前。探索の外の知らせ＝受け手は「改善の無い時間」の計測に使わない。 */
const val DAYCAP_RELIEF_PHASE = "上限0の日の救済（CP-SAT）"
/** 解き直しの最良がこの時間更新されなければ打ち切る（`PolishGate.mafs2Enabled` のときだけ。暫定値、測定は 3.727.106）。 */
const val RESOLVE_STALL_STOP_MS = 30_000L
/** 操作ログの所要時間の行に添える後処理パスの数。 */
const val TIME_POST_TOP_N = 3

/** 解き直しへ移る条件。ほかの早期終了と同じく最短実行（[minRunMs]）を待ってから、探索が [CPSAT_RESOLVE_STALL_MS] 改善しないときだけ。 */
internal fun resolveStallReached(now: Long, startMs: Long, minRunMs: Long, lastImproveMs: Long): Boolean =
    now - startMs >= minRunMs && now - lastImproveMs >= CPSAT_RESOLVE_STALL_MS

/** 解き直しへ移ってよいか: 併走の CP-SAT の最良が探索の最良と同じ必須の件数まで来ていること（来ていない＝そのデータでは CP-SAT が
 *  探索に追いつけていない。sept2026 は併走が必須 1 のまま、探索は 30 秒以降も伸び、切り替えると重み +43〜52%）。併走が無いときは従来どおり。 */
internal fun resolveCoRunCaughtUp(coRunHard: Int?, searchBestHard: Int, coRunEnabled: Boolean): Boolean =
    !coRunEnabled || (coRunHard != null && coRunHard <= searchBestHard)
/** 下限とのギャップがこの割合以下なら予算の途中でも探索を終える（2026-11-10 ユーザー指示「差 1% 以下」＝HF77 明示数値）。 */
const val CPSAT_GAP_STOP = 0.01

/** 最終盤面への組の解き直しの持ち時間の上限（ms）。12 月・付属の実データの最終盤面は 30〜55 秒で全組が最適と証明できる（3.727.140）。 */
const val COHORT_MAX_MS = 60_000L

/** [E0] 希望衝突の床での頭打ちの型（A/B 用）。 */
enum class WishFloorMode { OFF, E0A, E0B }

object V6FinalPort {
    /** 直近の [handleOptimize] が最適化器へ渡した種（テスト用）。 */
    @Volatile internal var lastOptimizerSeed: Long = 0L

    /** [backlog#35] 残りHARDが「解けないと証明済み」か＝covU は床以下で、非covU は c3n だけかつ c3n 壁（[c3nWall]）。 */
    /** [E0] [wishReached]（[wishFloorReached]）も解けない残りと数え、c3w は希望どうしの衝突で証明された件数（[c3wProven]）まで c3n と同列。既定は従来と同一。 */
    internal fun isStructuralHardResidual(
        report: ViolationReport, hardFloor: Int, wishReached: Boolean = false, c3wProven: Int = 0, c3nWall: () -> Boolean,
    ): Boolean {
        if (report.hard <= 0) return false
        if (wishReached) return true
        val covU = report.breakdown["covU"] ?: 0
        if (covU > hardFloor) return false
        val nonCovU = report.hard - covU
        val c3w = report.breakdown["c3w"] ?: 0
        val c3wOk = if (c3w <= c3wProven) c3w else 0
        return nonCovU == 0 || (nonCovU == (report.breakdown["c3n"] ?: 0) + c3wOk && c3nWall())
    }

    /** [UX調査] regression!=null（Sentinel発火＝後処理盤面が棄却された）のとき、その盤面を観測した
     *  各パスのログ行（CovORelief:/C1Polish:/CoverageDiag等）を採用盤面の実態と誤読させないよう
     *  行単位で明示する。ログは落とさない方針(3.327.0)は不変＝目印を足すだけ。 */
    internal fun annotateStaleLogsIfRegressed(logs: List<MirrorLog>, regression: String?): List<MirrorLog> =
        if (regression != null) logs.map { it.copy(message = "[棄却盤面の観測] " + it.message) } else logs

    data class BusyDetail(
        val algorithm: String,
        val base: String = algorithm,
        val problemSize: String,
        val constraintCount: String,
        val subtitle: String = "",
        val phaseDesc: String = "",
        val expectedSec: String = "",
        val estimatedIter: String = "",
        val uiFrozen: Boolean = false,
        val startedAt: Long = System.currentTimeMillis(),
    )

    data class AlgorithmLabel(val icon: String, val name: String, val desc: String, val tech: String)

    sealed class OptimizationPlan {
        data class V5(val seconds: Int) : OptimizationPlan()
        data class ALNS(val seconds: Int, val restarts: Int) : OptimizationPlan()
        data class RSIThenALNS(val rsiSec: Int, val alnsSec: Int, val alnsRestarts: Int) : OptimizationPlan()
        // [3.266.0] 旧RSIPlusから改称。211秒以上はRSI++クローン群でなく、ALNS/RSI/RSI++の異種
        //   非同期適応ポートフォリオ(V6Algorithm.PORTFOLIO)を使う（HypothesisDiversityPolicy.
        //   autoAlgorithmForBudget と同じ閾値・同じ意図。旧実装はここが独立した別ロジックのままで、
        //   SelectionHeuristics.chooseAlgorithm側だけを直しても実際のAUTOフローには反映されなかった）。
        data class Portfolio(val seconds: Int) : OptimizationPlan()
    }

    data class ImpossibleWishGate(
        val allowed: Boolean,
        val count: Int,
        val message: String,
        val logs: List<MirrorLog>,
    )

    /** 探索がどう終わったか（画面の説明用、3.643.0）。採否・探索・早期終了には配線しない。種別の決め方は [stopKindOf]。 */
    enum class StopKind { DEADLINE, PLATEAU_FLOOR, WISH_FLOOR, HARD_FLOOR_PROVEN, C3N_WALL_CERTIFIED, C3N_WALL_EMPIRICAL, NORMAL_STALL }
    /** [provenHard]＝早く終えた根拠にした必須の最少（[StopKind.HARD_FLOOR_PROVEN] のときだけ。上限 0 の日に置かない範囲の件数）。最終段がその日に置いて減らすと [remainingHard] はこれより少ない。
     *  [pinHold]＝回数固定を優先して残した必須（固定をゆるめれば上限 0 の日に置いて減る）。[capDays]＝上限 0 の日がある（証明はその日に置かない範囲のもの）。 */
    data class StopSummary(
        val earlyStop: Boolean, val kind: StopKind, val usedSec: Int, val budgetSec: Int, val stalledSec: Int, val remainingHard: Int, val provenHard: Int? = null,
        val pinHold: DayCapHardRelief.PinHold? = null, val capDays: Boolean = false,
    )
    /**
     * 終わり方の種別（`docs/stall_escape.md` §5.6）。条件と順序は Watchdog 行の「実効閾値の種別」と同じ（人員不足の床 → 希望衝突の床 → 証明 → c3n 壁 → 通常）。
     * ただし [reliefCut]＝上限 0 の日の救済（[DayCapHardRelief]）が必須を減らした回は先に分ける: 「床」「壁」は上限 0 の日に置かない前提＝残った必須の説明にならない
     * （証明 [floorProven] だけは「置かない範囲の最少」として言える＝[StopSummary.provenHard]）。壁は最終盤面の診断で証明相当（全セル希望固定）と経験的に分ける。
     */
    internal fun stopKindOf(fired: Boolean, reliefCut: Boolean, floorProven: Boolean, covUFloor: Boolean, wishFloor: Boolean, wall: Boolean, wallCertified: () -> Boolean): StopKind = when {
        !fired -> StopKind.DEADLINE
        reliefCut -> if (floorProven) StopKind.HARD_FLOOR_PROVEN else StopKind.NORMAL_STALL
        covUFloor -> StopKind.PLATEAU_FLOOR
        wishFloor -> StopKind.WISH_FLOOR
        floorProven -> StopKind.HARD_FLOOR_PROVEN
        wall -> if (wallCertified()) StopKind.C3N_WALL_CERTIFIED else StopKind.C3N_WALL_EMPIRICAL
        else -> StopKind.NORMAL_STALL
    }

    data class ActionResult(
        val schedule: Array<IntArray>,
        val report: ViolationReport,
        val phase: String,
        val busyDetail: BusyDetail,
        val logs: List<MirrorLog>,
        val post: V6PostOptimizationResult? = null,
        /** [3.335.0/外部レビュー P1] この実行の「他の案」。旧実装は呼び出し側が可変 static を返却後に
         *  読んでおり、実行が重なると別の実行の候補を掴み得た。 */
        val alternatives: List<Array<IntArray>> = emptyList(),
        /** 入口で外した個人上限 0 のセル（無ければ null）。 */
        val capZero: CapZeroNotice? = null,
        /** 探索の終わり方（3.643.0）。背景実行の再開経路では null。 */
        val stop: StopSummary? = null,
        /** CP-SAT の下限とギャップ（`docs/cpsat_formal.md`）。CP-SAT を使わなかった実行では null。 */
        val bound: BoundSummary? = null,
        /** この実行の所要時間の内訳。最適化以外の操作では null。 */
        val time: TimeSummary? = null,
        /** 回数固定だけが止めた手: 後処理の記録（その盤面を採ったときだけ＝[post] と同じ）と、上限 0 の日の救済の記録。無ければ null。 */
        val pinBlocks: PinBlockAttribution? = null,
    )

    /** 所要時間の内訳（ms）。`phases` は実行順、`postTop` は後処理で時間のかかったパスの上位。 */
    data class TimeSummary(val totalMs: Long, val phases: List<Pair<String, Long>>, val postTop: List<Pair<String, Long>>, val overBudget: Boolean) {
        /** 操作ログの 1 行。1 秒未満の段は省き、長い順に並べる。後処理は上位パスを括弧で添える。 */
        fun opLine(): String {
            fun sec(ms: Long) = if (ms / 1000L >= 10L) "${(ms + 500L) / 1000L}" else String.format(java.util.Locale.ROOT, "%.1f", ms / 1000.0)
            val parts = phases.filter { it.second >= 1000L }.sortedByDescending { it.second }.map { (name, ms) ->
                val pct = ms * 100L / totalMs.coerceAtLeast(1L)
                val detail = if (name == "後処理" && postTop.isNotEmpty())
                    postTop.joinToString("・", "（", "）") { (k, v) -> "$k ${sec(v)}秒" } else ""
                "$name ${sec(ms)}秒（$pct%）$detail"
            }
            return "所要 ${sec(totalMs)}秒${if (overBudget) "（予算超過）" else ""}: " + (parts.ifEmpty { listOf("内訳はどれも1秒未満") }).joinToString(" ・ ")
        }
    }

    /** 採用した勤務表の根拠: 必須の件数の下限（証明済みか）と、重み（weightedScore）の下限・ギャップ。下限は fair を実際の値以下の近似で数える＝必ず実際の値以下。
     *  [capDays]＝上限 0 の日がある（下限はその日に置かない範囲のもの）。 */
    data class BoundSummary(val hardBound: Long, val hardProven: Boolean, val weightedBound: Long, val adoptedWeighted: Double, val gap: Double?, val stoppedByGap: Boolean, val capDays: Boolean = false)

    /** 入口で上限 0 のセルを外した件数と、外す前後の必須件数（生の入力→外した入力）。件数の内訳は
     *  [aptZero]＝実効の目安 0、[dayCap]＝日の上限人数 0、残り＝個人上限 0。 */
    data class CapZeroNotice(val count: Int, val hardBefore: Int, val hardAfter: Int, val aptZero: Int = 0, val dayCap: Int = 0) {
        val raisedHard: Boolean get() = hardAfter > hardBefore
        private val personal get() = count - aptZero - dayCap
        private val what get() = listOfNotNull(
            personal.takeIf { it > 0 }?.let { "個人上限0のセル${it}件" },
            aptZero.takeIf { it > 0 }?.let { "目安0のセル${it}件" },
            dayCap.takeIf { it > 0 }?.let { "日の上限人数0のセル${it}件" },
        ).joinToString("・")

        fun logLine(): String =
            if (raisedHard) "入口: ${what}を外しました（必須 ${hardBefore}→${hardAfter}）。最適化は上限0の勤務を置かないため、入力の必須${hardBefore}件に戻らないことがあります"
            else "入口: ${what}を外しました（必須 ${hardBefore}→${hardAfter}）。最適化は上限0の勤務を置きません（表示・重みは不変）"

        fun keptNote(): String? = if (!raisedHard) null else
            (if (personal == count) "今の勤務表には個人の上限0のシフトが${count}件入っています"
            else "今の勤務表には上限0のシフトが${count}件（${what}）入っています") +
                "（だれのどの日かはホームの『設定の見直し』に出ます）。" +
                "最適化は上限0の勤務を置かないため、必須${hardBefore}件まで戻らないことがあります。" +
                listOfNotNull(
                    if (personal + aptZero > 0) "編集タブの『年間マスター』の『③ 回数（1人あたり）』" else null,
                    if (dayCap > 0) "その日の必要人数の『上限人数』" else null,
                ).joinToString("か") + "で上限を見直すか、このまま使えます"
    }

    fun buildBusyDetail(state: MagiState, algorithm: String, overrides: Map<String, String> = emptyMap()): BusyDetail {
        val n = state.staffCount
        val t = state.dayCount
        val k = state.shiftCount
        val totalHardCons = state.cons1.size + state.cons2.size + state.cons3.size + state.cons3n.size + state.cons41.size + state.cons42.size
        val totalSoftCons = state.cons3m.size + state.cons3mn.size
        val wishCount = state.wishes.size
        return BusyDetail(
            algorithm = algorithm,
            problemSize = "${n}名 × ${t}日 × ${k}シフト = ${n * t * k} セル",
            constraintCount = "HARD ${totalHardCons}件 / SOFT ${totalSoftCons}件 / 希望 ${wishCount}件",
            subtitle = overrides["subtitle"].orEmpty(),
            phaseDesc = overrides["phaseDesc"].orEmpty(),
            expectedSec = overrides["expectedSec"].orEmpty(),
            estimatedIter = overrides["estimatedIter"].orEmpty(),
            uiFrozen = overrides["uiFrozen"]?.toBooleanStrictOrNull() ?: false,
        )
    }

    fun confirmDespiteImpossibleWishes(state: MagiState, allowImpossible: Boolean = false): ImpossibleWishGate {
        val imp = V6SanityPort.detectImpossibleWishes(state)
        if (imp.isEmpty()) return ImpossibleWishGate(true, 0, "不可能希望なし", emptyList())
        val lines = imp.groupBy { it.staffName }.entries.take(12).map { (name, rows) ->
            "・$name: ${rows.size}件 (${rows.take(3).joinToString { "${it.dayIndex + 1}日=${it.shiftSymbol}" }})"
        }
        val msg = "不可能希望が ${imp.size}件あります。担当範囲外シフトへの希望は永久に充足できません。\n" +
            lines.joinToString("\n") +
            if (imp.size > lines.sumOf { line -> Regex("\\d+件").find(line)?.value?.removeSuffix("件")?.toIntOrNull() ?: 0 }) "\n…詳細はSanityCheckを確認" else ""
        val level = if (allowImpossible) "W" else "E"
        val logs = listOf(MirrorLog(level = level, tag = "ImpossibleWishGate", message = msg.replace("\n", " / ")))
        return ImpossibleWishGate(allowImpossible, imp.size, msg, logs)
    }

    fun optimizationPlan(seconds: Int): OptimizationPlan {
        // [review #4] Honor the user's budget: the algorithm is still chosen by range, but the
        // run time uses the requested `seconds` (previously fixed 10/30/90/150+75... regardless).
        // [5分圧縮] 上限300sでも最上位のフェーズが回るよう閾値を前倒し。
        val s = seconds.coerceAtLeast(1)
        return when {
            s <= 30 -> OptimizationPlan.V5(s)
            // [実機指摘「60秒予算を1つだけのアルゴリズムで使用」] 旧: 31〜90s は ALNS 単発で、詰まった
            //   HARD 族（c3n 等）を狙う RSI フェーズが一度も走らなかった。短予算でも複合
            //   （RSI=違反集中 2/3 → ALNS=研磨 1/3）へ。各段は入力比 keep-best 番兵つき＝退化なし。
            s <= 210 -> { val rsi = (s * 2) / 3; OptimizationPlan.RSIThenALNS(rsi, s - rsi, 2) }
            // [3.266.0] 211秒以上は同型RSI++クローン8本でなく、ALNS/RSI/RSI++の異種非同期適応
            //   ポートフォリオ(V6Algorithm.PORTFOLIO)を使う。旧実装はここが一貫してRSIPlusを返すため、
            //   SelectionHeuristics.chooseAlgorithm側の同種の変更だけでは実際のAUTOフローに反映されず、
            //   本来の狙い（長時間AUTOでの基盤/役割多様化）が発現しない欠陥があった。
            else -> OptimizationPlan.Portfolio(s)
        }
    }

    /** [3.230.0/停滞ウォッチドッグの分離] 「フェーズ公平猶予」と「真の頭打ち検知」を分離した判定を
     *  純関数として抽出（壁時計に依存する周囲のコードから切り離してユニットテスト可能にする）。
     *  旧実装は `max(lastBestImproveMs, lastPhaseChangeMs)` を単一のstallMs(=予算9/10、300s予算で270s)
     *  と比較しており、20〜90秒間隔で頻発するフェーズ遷移のたびにタイマがリセットされ続け、270秒という
     *  長い閾値には実質的に一度も到達し得なかった（改善が本当に無くても検知できない）。
     *  本関数は two-condition AND: ①現フェーズ自身が phaseGraceMs 以上経過（起動直後の誤検知防止のみ）
     *  ②最終改善から effStall 以上経過（フェーズ遷移でリセットしない＝真の頭打ち）。
     *
     *  [3.408.0/実機ログで確定・ユーザー指示「フェーズ名を停滞判定に使うべきではない」]
     *  ①のフェーズ猶予が**並列ワーカーによって恒久的な拒否権になっていた**。適応ポートフォリオの
     *  8ワーカーは1本のフェーズ文字列を共有するため `lastPhaseChangeMs` が絶えず更新され、①が
     *  ほぼ真にならない。実機ログ(2026-08-19)は
     *  「停滞274s・実効閾値37s・発火=なし・未発火の理由=現フェーズ猶予未達(実測0s/7s)」＝
     *  **275秒まるごと無改善なのに一度も発火しない**という形でこれを記録している。
     *  フェーズ猶予は「始まったばかりのフェーズを即殺しない」ための**遅延**であって、
     *  頭打ちの検知そのものを止めてよい根拠は無い。よって①を**遅延に降格**し、
     *  無改善が閾値の [STALL_OVERRIDE_FACTOR] 倍に達したらフェーズ猶予に関わらず発火する。
     *
     *  代償は測ってある: 3.341.1 の実測で早期終了を**外す**と weighted 中央 −3.5%（p≈0.075＝有意でない）
     *  ＝発火を早めるとごく僅かに品質を落とし、時間と電池を大きく節約する。倍率2は
     *  「本当に詰まっている run は閾値の2倍まで待つ」保守側の設定。 */
    internal const val STALL_OVERRIDE_FACTOR = 2
    /** [rerunDraft] が回す入口の種類の数（`HypothesisDiversityPolicy.startPlanFor` の 1〜6）。 */
    internal const val RERUN_DRAFT_KINDS = 6

    internal fun watchdogStagnationFired(
        now: Long, startMs: Long, minRunMs: Long,
        lastPhaseChangeMs: Long, phaseGraceMs: Long,
        lastBestImproveMs: Long, effStall: Long,
    ): Boolean {
        if (now - startMs <= minRunMs) return false
        val stalled = now - lastBestImproveMs
        if (stalled <= effStall) return false
        // フェーズ猶予は遅延であって拒否権ではない（並列ワーカーのフェーズ更新で永久に塞がれない）。
        return now - lastPhaseChangeMs > phaseGraceMs || stalled > effStall * STALL_OVERRIDE_FACTOR
    }

    /** [3.281.0/停滞レビューA] ウォッチドッグの実効停滞閾値の選択を純関数として抽出（ユニットテスト用）。
     *  従来: 「bestHard<=hardFloor(構造的covU床) かつ 非covU HARD=0」のときだけ短い stallHardMs＝
     *  c3n が1件でも残ると常に stallMs(=予算9/10)で、300s予算では発火に270s必要＝**構造的に発火不能**
     *  だった（実機ログ: 125s以降150s無改善のまま探索275sを完走・追加精製0）。covU には structuralHardFloor
     *  という「解けないHARD」の静的判定があるのに c3n には無い非対称が根本原因。
     *  新規: 残る非covU HARD が **c3n のみ**で、かつ 3.280.0 ForbiddenDiag が全 run の塞がりを**証明**した
     *  （c3nWallProven）場合も plateau とみなし stallHardMs へ移行する。証明つきのため誤発火なし・
     *  早期終了は時間/電池の節約のみで品質は keep-best が担保（退化不能）。 */
    /** [E0] 希望衝突の床に「到達」＝HARD がちょうど床 [floor] で、残る HARD が全て希望由来（[allWishOrigin]＝`V6SanityPort.hardAllWishOrigin`）。
     *  床を超えていれば未到達（検査もしない）。構造的 covU の床とは混ぜない。 */
    internal fun wishFloorReached(hard: Int, floor: Int, allWishOrigin: () -> Boolean): Boolean =
        floor > 0 && hard == floor && allWishOrigin()

    internal fun effectiveStallMs(
        bestHard: Int, hardFloor: Int, nonCovUHard: Int, nonCovUAllC3n: Boolean,
        c3nWallProven: Boolean, stallHardMs: Long, stallMs: Long, wishReached: Boolean = false,
        floorShort: Boolean = true,
    ): Long {
        val basePlateau = (floorShort && bestHard <= hardFloor && nonCovUHard == 0) || wishReached
        val c3nWallPlateau = nonCovUHard > 0 && nonCovUAllC3n &&
            bestHard <= hardFloor + nonCovUHard && c3nWallProven
        return if (basePlateau || c3nWallPlateau) stallHardMs else stallMs
    }

    /** [3.422.0/Part B・3.424.0で基準を是正] 「通常」分岐（HARD がまだ構造床に届いていない＝解ける
     *  可能性がある局面）の停滞閾値 `stallMs` の算出（純関数＝`effectiveStallMs`/`watchdogStagnationFired`
     *  と同じ理由でユニットテスト可能にする）。
     *
     *  意味論: **予算×割合**（旧来の `budgetMs*9/10` と既定で厳密に同一）。ただしその値が探索区間
     *  (`searchWindowMs`) 内で一度も発火し得ない帯（後処理予約の下限クランプが探索区間を大きく削る
     *  中程度の予算＝実測60秒帯。判定は `raw >= searchWindowMs`＝`stalled > effStall` が探索終了まで
     *  真になれない）だけ、**探索区間×割合**へフォールバックする。
     *
     *  [3.424.0/code-review指摘の是正] 3.422.0 の初版は無条件に `searchWindowMs*fraction` としており、
     *  到達可能だった帯まで無計測で厳格化していた（300s予算: 270s→247.5s＝−8.3%）。計測が支持しない
     *  既定変更はしない（2.55.0/3.310.1/3.341.1）ため、予算基準を復元し到達不能帯だけを直す形へ。
     *  60秒帯（3.423.0 の A/B で測った帯）はフォールバック側＝挙動不変。
     *
     *  `fraction` は呼び出し側が [EngineConfig] から渡す（省略時は本番既定）。**(0,1) 排他・有限のみ受け付ける**: fraction>=1.0 は
     *  「閾値>=探索区間」＝Part A が直した到達不能バグの再現、NaN は `toLong()=0`→20秒床＝最凶の
     *  早期終了へ静かに化けるため、丸めず落とす（`GlsPenalty.decay` の require と同じ型）。 */
    internal fun normalStallMs(
        budgetMs: Long,
        searchWindowMs: Long,
        fraction: Double = EngineConfig().normalStallFraction,
    ): Long {
        require(fraction.isFinite() && fraction > 0.0 && fraction < 1.0) {
            "normalStallFraction は (0,1) の有限値のみ: $fraction"
        }
        val raw = (budgetMs * fraction).toLong().coerceAtLeast(20_000L)
        if (raw < searchWindowMs) return raw
        return (searchWindowMs * fraction).toLong().coerceAtLeast(20_000L)
    }

    /** 停滞ウォッチドッグの時間の切り方（`docs/stall_escape.md` §5.1 の表）。純関数＝`StallEscapeSpecTest` が表の値を固定する。 */
    internal data class WatchdogBudget(
        val minRunMs: Long, val postReserveMs: Long, val searchDeadlineMs: Long, val searchWindowMs: Long,
        val stallMs: Long, val stallHardMs: Long, val phaseGraceMs: Long,
    )

    internal fun watchdogBudget(
        budgetMs: Long, startMs: Long, hardDeadlineMs: Long,
        fraction: Double = EngineConfig().normalStallFraction,
        postReserveFixedMs: Long? = null,
    ): WatchdogBudget {
        val minRunMs = (budgetMs / 6).coerceIn(8_000L, 45_000L).coerceAtMost(budgetMs)
        val postReserveMs = postReserveFixedMs ?: (budgetMs / 12).coerceIn(8_000L, 25_000L).coerceAtMost(budgetMs / 2)
        val searchDeadlineMs = (hardDeadlineMs - postReserveMs).coerceAtLeast(startMs + minRunMs)
        val searchWindowMs = searchDeadlineMs - startMs
        return WatchdogBudget(
            minRunMs = minRunMs, postReserveMs = postReserveMs, searchDeadlineMs = searchDeadlineMs, searchWindowMs = searchWindowMs,
            stallMs = normalStallMs(budgetMs, searchWindowMs, fraction),
            stallHardMs = (budgetMs / 8).coerceAtLeast(15_000L),
            phaseGraceMs = (budgetMs / 40).coerceIn(2_000L, 15_000L),
        )
    }

    /** 進捗監視の「改善」判定（`docs/stall_escape.md` §3.2）。採否の [betterReport] とは別契約＝weightedScore にだけ 1e-6 の許容差。 */
    internal fun progressImproved(h: Int, wgt: Double, t: Int, bh: Int, bWeighted: Double, bTotal: Int): Boolean =
        h < bh || (h == bh && wgt < bWeighted - 1e-6) || (h == bh && wgt <= bWeighted + 1e-6 && t < bTotal)

    /** 生存盤面の報告が最良の報告と同じ参照か（§5.3）。publishLiveBest と進捗報告は同じ報告参照を渡すので、
     *  参照が同じなら「同じ採用手が出した同じ盤面」。値が等しいだけの別の報告は別の盤面かもしれないので使わない。 */
    /** 層 A の最良追跡と停滞ラッチ（`docs/stall_escape.md` §5.2）。並列ワーカーから読むため atomic、更新は呼び出し側の progressLock 内。 */
    internal class WatchdogBest(startMs: Long) {
        val bestHard = java.util.concurrent.atomic.AtomicInteger(Int.MAX_VALUE)
        var bTotal = Int.MAX_VALUE
        var bWeighted = Double.MAX_VALUE
        val lastBestImproveMs = java.util.concurrent.atomic.AtomicLong(startMs)
        val lastBestImproveIters = java.util.concurrent.atomic.AtomicLong(0)
        val lastBeatInputMs = java.util.concurrent.atomic.AtomicLong(-1)
        val bestNonCovUHard = java.util.concurrent.atomic.AtomicInteger(Int.MAX_VALUE)
        val bestNonCovUAllC3n = java.util.concurrent.atomic.AtomicBoolean(false)
        val bestVersion = java.util.concurrent.atomic.AtomicInteger(0)
        val stagnationFired = java.util.concurrent.atomic.AtomicBoolean(false)
        val stagnationDurationMs = java.util.concurrent.atomic.AtomicLong(-1)
        val stagnationIters = java.util.concurrent.atomic.AtomicLong(-1)
        val stagnationByOverride = java.util.concurrent.atomic.AtomicBoolean(false)
        val stagnationWall = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile var bestReport: ViolationReport? = null

        /** 改善報告。[progressImproved] で改善なら最良・時刻・反復数・非 covU 内訳・世代を更新し、停滞ラッチを降ろす（3.346.0）。 */
        fun observe(report: ViolationReport, nowMs: Long, observedIters: Long, beatsInput: () -> Boolean, wishC3wProven: Int): Boolean {
            if (!progressImproved(report.hard, report.weightedScore, report.total, bestHard.get(), bWeighted, bTotal)) return false
            bestHard.set(report.hard); bTotal = report.total; bWeighted = report.weightedScore
            bestReport = report
            lastBestImproveMs.set(nowMs); lastBestImproveIters.set(observedIters)
            if (beatsInput()) lastBeatInputMs.set(nowMs)
            stagnationFired.set(false); stagnationDurationMs.set(-1); stagnationIters.set(-1); stagnationByOverride.set(false); stagnationWall.set(false)
            val gv = report.breakdown["groupViol"] ?: 0
            val pf = report.breakdown["pref"] ?: 0
            val c3n = report.breakdown["c3n"] ?: 0
            val c3w = report.breakdown["c3w"] ?: 0
            val ext = report.breakdown["extWish"] ?: 0
            bestNonCovUHard.set(gv + pf + c3n + c3w + ext)
            bestNonCovUAllC3n.set(gv == 0 && pf == 0 && ext == 0 && c3w <= wishC3wProven && c3n > 0)
            bestVersion.incrementAndGet()
            return true
        }

        /** 停滞発火。`byOverride`＝フェーズ猶予の中で閾値の 2 倍に達して発火した（§5.4）。`wall`＝c3n 壁の短縮を使った。 */
        fun fire(nowMs: Long, observedIters: Long, byOverride: Boolean, wall: Boolean = false) {
            stagnationDurationMs.set(nowMs - lastBestImproveMs.get())
            stagnationIters.set(observedIters)
            stagnationByOverride.set(byOverride)
            stagnationWall.set(wall)
            stagnationFired.set(true)
        }

        /** 判定時の世代 [expectedVersion] のままだった場合だけ発火を確定する（§5.4）。判定後に改善が届いていれば捨てる。
         *  呼び出し側は progressLock 内で呼ぶ（改善の [observe] と排他にする）。 */
        fun fireIfGeneration(expectedVersion: Int, nowMs: Long, observedIters: Long, byOverride: Boolean, wall: Boolean): Boolean {
            if (bestVersion.get() != expectedVersion) return false
            // 一つのラッチは一度だけ確定する（判定が真のままの後続呼び出しで、時刻と壁の記録を上書きしない）。
            if (!stagnationFired.get()) fire(nowMs, observedIters, byOverride, wall)
            return true
        }
    }

    /** 盤面の内容（完全一致）で鍵をとる 1 件キャッシュ。返す値は必ずその盤面を診断した結果（別盤面の結果は返さない）。 */
    internal class BoardKeyedFlag {
        private val cache = java.util.concurrent.atomic.AtomicReference<Pair<List<List<Int>>, Boolean>?>(null)
        private val lock = Any()
        fun get(board: List<List<Int>>, eval: (List<List<Int>>) -> Boolean): Boolean {
            cache.get()?.let { (b, v) -> if (b === board || b == board) return v }
            // 同じ盤面の診断は一度だけ。並行する呼び出しは結果を待つ（診断は約 20 ms、1 手探索の反証を含めても上限 2 s）。
            synchronized(lock) {
                cache.get()?.let { (b, v) -> if (b === board || b == board) return v }
                val v = eval(board)
                cache.set(board to v)
                return v
            }
        }
    }

    /** c3n 壁の診断（`docs/stall_escape.md` §5.3）。盤面の内容で鍵をとって結果を使い回す。停滞の短縮に使っていた
     *  生存盤面との対応づけ（bound）は c3n 壁の短縮の撤去（全面改修 P2d）で不要になった。 */
    internal class C3nWallProof(private val diagnose: (List<List<Int>>) -> Boolean) {
        private val cache = BoardKeyedFlag()

        /** 最終盤面の診断（残存分析の注記用）。 */
        fun diagnoseBoard(board: List<List<Int>>): Boolean = cache.get(board, diagnose)
    }

    fun getAlgorithmLabel(seconds: Int): AlgorithmLabel = when {
        // name は設定画面の「おまかせ」の説明に出る＝方式チップ（v6AlgorithmLabel）と同じ語にする。
        seconds <= 10 -> AlgorithmLabel("⚡", "高速", "短時間でサッと作成", "v5")
        seconds <= 30 -> AlgorithmLabel("★", "高速", "速さと品質のバランス", "v5")
        // [実機指摘] 31〜210s は複合（違反集中→研磨）に統一。表示ラベルもプランと同期。
        // [3.551.0] desc は設定画面に出る利用者向け文（内部名 RSI/ALNS を出さない）。tech は内部用・テスト固定。
        seconds <= 210 -> AlgorithmLabel("🧬", "違反集中→組み替え", "違反集中のあと組み替えで仕上げ", "RSI→ALNS")
        // [3.266.0] 表示ラベルもプラン(Portfolio)と同期。同型RSI++クローン8本でなく、ALNS/RSI/RSI++が
        //   異なる基盤・役割から非同期に探索し、停滞/重複を検知して再配属する。
        seconds <= 300 -> AlgorithmLabel("🌈", "方式ミックス", "複数の方式を同時に走らせて最良を採用", "PORTFOLIO")
        else -> AlgorithmLabel("🌈", "方式ミックス", "最大限の品質 (${seconds / 60}分)", "PORTFOLIO拡張")
    }

    /** 実際に動かす方式の名前（手で方式を選んだら選んだ方式。おまかせは予算で決まる [getAlgorithmLabel]）。
     *  旧: 完了の行（`optimize:…`）と作成中の表示が予算だけで決まり、V5 を選んでも「RSI→ALNS」と出ていた（実機ログ 2026-10-11）。 */
    fun runLabel(requested: V6Algorithm, seconds: Int): AlgorithmLabel = when (requested) {
        V6Algorithm.AUTO -> getAlgorithmLabel(seconds)
        V6Algorithm.V5 -> AlgorithmLabel("⚡", "高速", "短時間でサッと作成", "v5")
        V6Algorithm.ALNS -> AlgorithmLabel("🧬", "組み替え", "組み替えで仕上げ", "ALNS")
        V6Algorithm.RSI -> AlgorithmLabel("🧬", "違反集中", "違反の多い所から直す", "RSI")
        V6Algorithm.RSI_PLUS -> AlgorithmLabel("🧬", "違反集中＋", "違反の多い所から直して仕上げる", "RSI_PLUS")
        V6Algorithm.PORTFOLIO -> AlgorithmLabel("🌈", "方式ミックス", "複数の方式を同時に走らせて最良を採用", "PORTFOLIO")
    }

    /**
     * [初期解生成(賢い版)] 希望シフト→C1(窓の要件)→日別必要人数→個人下限→残り埋め の順で
     * 初期解を組み立てる`SmartInitialScheduler`のポート。本最適化(SA/ALNS)へは続けず、
     * 生成した下書きをそのまま返す（続けての本最適化は既存の「勤務表をつくる」が担当）。
     */
    /**
     * @param variant 0＝いつもの下書き（ボタン）。1 以上＝自動の作り直し用に下書きを少し変える（[rerunDraft]）。
     */
    suspend fun handleSmartInitial(state: MagiState, allowImpossible: Boolean = false, variant: Int = 0): ActionResult = withContext(Dispatchers.Default) {
        require(state.dayCount > 0) { "対象期間が無効です。終了日を開始日より後の日付にしてください" }
        // [3.360.3] 期間には T>0 のガードがあるのに職員数には無く、非対称だった。S=0 は編集画面からは
        //   作れない（Ws1Ops.removeStaff が最後の1名を消さない）が、**JSON/CSV 取込で外部から入りうる**。
        //   その場合 SaOptimizer の rng.nextInt(S) が IllegalArgumentException を投げ、ViewModel の
        //   catch が「最適化失敗: bound must be positive」という原因の読めない文言を出していた。
        require(state.staff.isNotEmpty()) { "職員が1人も登録されていません。職員管理で追加してください" }
        val gate = confirmDespiteImpossibleWishes(state, allowImpossible)
        if (!gate.allowed) error(gate.message)
        val busy = buildBusyDetail(state, "初期解を作成中", mapOf(
            "subtitle" to "初期解を作成中",
            "phaseDesc" to "希望シフトとC1(期間の制約)を優先し、次に必要人数・個人下限を考慮しています",
            "expectedSec" to "< 1 秒",
            "estimatedIter" to "~800 回",
        ))
        val res = SmartInitialScheduler.generate(state)
        val sched = if (variant > 0) rerunDraft(state, res.schedule, variant) else res.schedule
        val report = if (variant > 0) UnifiedViolationChecker.check(state, sched).copy(logs = res.report.logs) else res.report
        val logs = gate.logs + report.logs + MirrorLog(tag = "MAGI_GenerateInitial",
            message = "初期解生成 完了 HARD=${report.hard} total=${report.total}${if (variant > 0) "（作り直し用の変化 $variant）" else ""}")
        ActionResult(sched, report.copy(logs = logs), "smart_initial", busy, logs)
    }

    /**
     * 自動の作り直し（前回と同じ結果）の下書きを、回ごとに少し変える。探索の入口の多様化（[PortfolioSearch.hypothesisStartFor]）と同じ手で、
     * 希望・手動固定・拡張希望の禁止は崩さない。実データの測定（下書きから 60 秒×24 回ずつ）で、今の結果を下回った率が 25%→37.5%（2026-10-31）。
     */
    internal fun rerunDraft(state: MagiState, draft: Array<IntArray>, variant: Int): Array<IntArray> =
        PortfolioSearch.hypothesisStartFor(state, draft, 1 + (variant - 1) % RERUN_DRAFT_KINDS, variant.toLong())

    suspend fun handleCheck(state: MagiState, schedule: Array<IntArray> = state.schedule.toIntArray2D()): ActionResult = withContext(Dispatchers.Default) {
        val busy = buildBusyDetail(state, "違反チェック中", mapOf(
            "subtitle" to "違反チェック",
            "phaseDesc" to "勤務表のすべての違反を確認しています（最適化結果は変更しません）",
            "expectedSec" to "< 0.1 秒",
            "estimatedIter" to "評価のみ （反復なし）",
        ))
        val report = UnifiedViolationChecker.check(state, schedule)
        val hc = report.hard
        val sc = report.soft
        val logs = report.logs + MirrorLog(tag = "UnifiedCheck", message = if (report.total == 0) "違反なし ✓" else "HARD ${hc}件・品質 ${sc}件")
        ActionResult(schedule.copy2D(), report.copy(logs = logs), "check", busy, logs)
    }

    suspend fun handleOptimize(
        state: MagiState,
        schedule: Array<IntArray> = state.schedule.toIntArray2D(),
        secondsRaw: Int,
        workers: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8),
        softPolish: Boolean = false,
        requestedAlgorithm: V6Algorithm = V6Algorithm.AUTO,
        allowImpossible: Boolean = false,
        /** [測定中/backlog#35] ExtraRefineを、後処理後の残りHARDが構造的に解けないと証明済み（covU床のみ／
         *  ForbiddenDiag確定のc3n壁）のときだけ省略する。改善可能なHARD残・HARD=0では従来どおり実行。既定OFF。 */
        extraRefineRequirePostHardDrop: Boolean = false,
        /** [E0/測定中] 希望衝突の床に到達（[wishFloorReached]）したら頭打ち。E0A＝後処理は通常どおり、E0B＝後処理の研磨を省いて時間を返す。
         *  既定 OFF。前面の実行だけが [PolishGate.wishConflictFloorMode] を渡す（背景 Worker は渡さない）。 */
        wishFloorMode: WishFloorMode = WishFloorMode.OFF,
        /** ベンチ用の乱数種。null（既定）は従来どおり [V6OptimizerOptions.seed]=0＝時刻由来。0 も時刻由来。
         *  種を固定しても、ワーカー並列と壁時計の予算・後処理の時刻由来の種があるため盤面の再現は保証しない。 */
        seed: Long? = null,
        /** 既定は呼び出し時の [PolishGate] の写し＝この実行の間は変わらない。 */
        config: EngineConfig = EngineConfig.snapshot(),
        onProgress: (String, ViolationReport?, Long, Long) -> Unit = { _, _, _, _ -> },
    ): ActionResult = withContext(Dispatchers.Default) {
        // [3.388.0/外部レビュー] 計測は**この1回の「つくる」ぶん**。旧実装は optimize() の入口で
        //   落としていたため、AUTO の 31〜210秒帯（RSI → ALNS → ExtraRefine で optimize() を最大3回）では
        //   後続が先行ぶんを上書きし、診断に出るのは最後の pass だけだった。
        OptimizerRuntime.beginTelemetry()
        require(state.dayCount > 0) { "対象期間が無効です。基本情報で終了日を開始日より後にしてください" }
        // [3.360.3] 期間には T>0 のガードがあるのに職員数には無く、非対称だった。S=0 は編集画面からは
        //   作れない（Ws1Ops.removeStaff が最後の1名を消さない）が、**JSON/CSV 取込で外部から入りうる**。
        //   その場合 SaOptimizer の rng.nextInt(S) が IllegalArgumentException を投げ、ViewModel の
        //   catch が「最適化失敗: bound must be positive」という原因の読めない文言を出していた。
        require(state.staff.isNotEmpty()) { "職員が1人も登録されていません。職員管理で追加してください" }
        // [3.333.0/外部レビュー] 上限は [MAX_OPTIMIZE_SEC]（現在 600s＝10分、3.727.90）。呼び出し側に依らずここで
        //   頭打ちにする。旧コメントは「10分(600s)」のままで実装と食い違っていた（HF77: コメント≠実装）。
        val seconds = secondsRaw.coerceIn(1, MAX_OPTIMIZE_SEC)
        val gate = confirmDespiteImpossibleWishes(state, allowImpossible)
        if (!gate.allowed) error(gate.message)
        // [最終番兵用] 入力の評価を保持。万一パイプラインが入力より悪い結果を出した場合に復帰する（多重防御）。
        val baseProblem = cachedProblem(state)
        // [#41] 手動固定セルは入口で固定の値に合わせる（画面の編集で常に揃っているので通常は同じ盤面）。
        val normInput = baseProblem.withManualPins(normalizeSchedule(schedule, baseProblem))
        // [3.507.0] 番兵の基準は「個人上限 0 のセルを外した入力」。上限 0 のセルは最適化器が置かない（mayPlace）ので、
        //   生の入力（上限超過 45 のまま）と比べると、外した代償のぶん結果が「悪化」に見えて入力へ戻ってしまう。
        val (cappedInput, cappedCount) = HardRepairCore.clearCappedCells(state, normInput)
        val inputReport = UnifiedViolationChecker.check(state, cappedInput)
        val capZero = if (cappedCount > 0) {
            var aptZero = 0; var dayCap = 0
            for (i in 0 until baseProblem.S) for (j in 0 until baseProblem.T) {
                val k = normInput[i][j]
                if (!baseProblem.isCapZeroCell(i, j, k)) continue
                if (baseProblem.mayPlace(i, k)) dayCap++ else if (baseProblem.rangeHi[i][k] != 0) aptZero++
            }
            CapZeroNotice(cappedCount, UnifiedViolationChecker.check(state, normInput).hard, inputReport.hard, aptZero, dayCap)
        } else null
        val cappedLog = if (capZero != null) listOf(MirrorLog(tag = "CapZero", message = capZero.logLine())) else emptyList()
        val label = runLabel(requestedAlgorithm, seconds)
        val plan = optimizationPlan(seconds)
        val busy = buildBusyDetail(state, label.name, mapOf(
            "subtitle" to label.desc,
            "phaseDesc" to "${label.name} で最適化中",
            "expectedSec" to "約 ${seconds + POST_RESERVE_SEC + CHAIN_RESERVE_SEC} 秒",
            "estimatedIter" to "問題サイズに応じて自動調整",
        ))
        // [review #1] When the user explicitly picks an algorithm (not AUTO), honor it with the
        // full requested budget. AUTO keeps the time-budget-based plan. [review #3] postPolish=false
        // so optimize() does NOT polish internally — the single post chain below owns polishing.
        val opts = if (requestedAlgorithm != V6Algorithm.AUTO) {
            V6OptimizerOptions(requestedAlgorithm, seconds.coerceAtLeast(1), workers, softPolish, restarts = 2, postPolish = false)
        } else when (plan) {
            is OptimizationPlan.V5 -> V6OptimizerOptions(V6Algorithm.V5, plan.seconds, workers, softPolish, restarts = 1, postPolish = false)
            is OptimizationPlan.ALNS -> V6OptimizerOptions(V6Algorithm.ALNS, plan.seconds, workers, softPolish, restarts = plan.restarts, postPolish = false)
            is OptimizationPlan.RSIThenALNS -> V6OptimizerOptions(V6Algorithm.RSI, plan.rsiSec, workers, softPolish, restarts = plan.alnsRestarts, postPolish = false)
            is OptimizationPlan.Portfolio -> V6OptimizerOptions(V6Algorithm.PORTFOLIO, plan.seconds, workers, softPolish, restarts = 2, postPolish = false)
        }
        val optsR = opts.copy(rectSwap = V6LateOperators.optFlagBool(state, "rectSwap", true),   // [HF532移植] optFlags.rectSwap 既定ON
            seed = seed ?: opts.seed, config = config)
        lastOptimizerSeed = optsR.seed
        // [review: 予算一本化] optimize() + runPostOptimization() を一つの予算で管理する。
        // 後処理は元々 deadline も progress も持たず、optimize が予算を使い切った後も走り続け、
        // 合計が予算を大きく超過していた(実機44分。当時の上限は600s)。ここで全体に hardDeadline を張り、
        // coroutine キャンセル(計算を止める)と束ねて後処理へ伝播する。
        // 予算の定義は TimeBudget だけ（P3a）。制限時間は探索の時間で、後処理と玉突きの取り分はその後ろに足す。
        val tb = TimeBudget.start(seconds)
        val startMs = tb.startMs
        val budgetMs = tb.searchMs
        val postReserveFixedMs = tb.reserveMs
        val hardDeadlineMs = tb.hardDeadlineMs
        // [仮説数上限撤廃・ユーザー指示] 診断ログ表示専用。実際の dispatch は V6NativeOptimizer.optimize()
        //   内の同名関数呼出が担うため、ここも同じ HypothesisPlanning.hypothesisCount から導出し独立再計算による
        //   表示/実挙動の乖離を防ぐ（3.212.0 と同じ設計原則）。
        // [3.372.0/レビュー修正] 旧: hypothesisCount(workers) をそのまま「実効仮説」として印字していたが、
        //   runMultiWorker 経路(ALNS/RSI/RSI_PLUS)は workers>コア数のとき hypothesisSpawnPlan が spawn数を
        //   コア数まで畳む（3.371.0）。同じ実行の V6Dispatcher 行は正しい spawn 数を出すため、TIME 行だけが
        //   食い違って見えていた（例: workers=16/8コア → V6Dispatcher「実効仮説8」vs TIME「実効仮説16」）。
        //   PORTFOLIO は runMultiWorker を経由せず w 本のロールを spawn するため畳まれない。
        //   V5 は仮説の概念を使わず workers をそのまま SA チェーン数にするため、その旨を表示側で分ける。
        val plannedHypotheses = HypothesisPlanning.hypothesisCount(workers)
        val effHypotheses = when (opts.algorithm) {
            V6Algorithm.ALNS, V6Algorithm.RSI, V6Algorithm.RSI_PLUS ->
                HypothesisPlanning.hypothesisSpawnPlan(workers, plannedHypotheses).first
            else -> plannedHypotheses
        }

        // ----- 停滞早期脱出ウォッチドッグ -----
        // 進捗ストリームから「最良解(hard→total→重み付きの辞書順)」の更新時刻を追跡し、一定時間
        // (stallMs)改善が無ければ予算上限を待たずに終了する。改善が続く限り止めない＝それまでの最良を保持する
        // （長く探した場合と同じ品質を保証するものではない）。フェーズ遷移は猶予を遅らせるだけでタイマは戻さない（3.230.0/3.408.0）。
        // 狙い: 「データ上 HARD=0 にできない / 既に研磨が頭打ち」の局面で、最大10分の予算を無駄に
        // 回し続ける（=ユーザーには『ハングして常に10分かかる』と映る）問題を解消する。
        // [早期脱出方針] 実機ログで停滞検知が予算上限とほぼ同時(301s)に発火＝時間がほぼ節約できていなかった。
        //   停滞許容を短縮して「無改善なら早く返す」方針へ。globalBest は生スコア管理のため早期終了でもそれまでの最良を保持する
        //   （最後の改善時刻でタイマをリセット＝改善が続く限り止めない。続けて探せば改善した可能性は残る）。
        // [3.314.0] 下限 8 秒は「UI 経路は 10 秒下限」を前提にした値で、直接 API 呼出で 1〜7 秒を
        //   指定すると minRunMs / postReserveMs が予算を上回り、searchDeadlineMs が hardDeadlineMs を
        //   追い越して**要求したタイムアウトを超えて**いた。予算そのものでクランプして searchDeadline
        //   <= hardDeadline を構造的に保証する（10 秒以上では minRunMs が支配するため結果は不変）。
        val wdb = tb.watchdog(config.normalStallFraction)
        val minRunMs = wdb.minRunMs   // 最初の猶予（早すぎる停止を防ぐ）
        // [後処理予約] 探索が予算を使い切ると後処理(平準化/fair等のkeep-best研磨)が時間切れ(実機8ms)になる。
        //   末尾に postReserveMs を予約し、探索は searchDeadlineMs で止め、後処理は hardDeadlineMs まで走らせる。
        //   stall早期終了時は探索が早く返るので後処理は自然に余裕を得る＝無改善の末尾だけを後処理へ回す。
        //   [3.422.0/ユーザー報告「停滞の早期終了が実質効いていない」＝E-14(3.410.0)の続き] stallMs 等を
        //   ここより前に計算していたため、判定は budgetMs（探索+後処理を含む全体予算）の割合で決まっていた。
        //   ところが探索そのものは searchDeadlineMs（=budgetMs から postReserveMs を引いた分）で止まる。
        //   postReserveMs は 8〜25s の下限クランプを持つため、中程度の予算（実測: 60秒予算）では
        //   postReserveMs が searchWindow を budgetMs より大きく削り、stallMs(=budgetMs*9/10) が
        //   searchWindow(=searchDeadlineMs-startMs) そのものを超えてしまい、判定の「達したかどうか」が
        //   探索終了まで一度も真にならなかった（60秒予算の実測で stallMs=54s > searchWindow=52s を確認）。
        //   [3.424.0/code-review指摘の是正] 3.422.0 の初版は3閾値すべてを searchWindowMs 基準へ
        //   書き換えたが、それは到達可能だった帯まで無計測で厳格化していた（300s予算: stallMs 270s→247.5s・
        //   stallHardMs 37.5s→34.4s・phaseGraceMs 7.5s→6.9s）＝「修正帯の外はビット単位で同一」という
        //   当時の主張は偽。予算基準を復元し、stallMs だけ「予算基準の値が探索区間内で発火し得ない帯」に
        //   限って探索区間×割合へフォールバックする（normalStallMs 参照）。stallHardMs/phaseGraceMs は
        //   元から常に探索区間内で発火可能（budget/8 <= window/… の小さい値）＝rebase する理由が無かった。
        val postReserveMs = wdb.postReserveMs
        val searchDeadlineMs = wdb.searchDeadlineMs
        val searchWindowMs = wdb.searchWindowMs
        // [5分強化] HARD>0（=未配布・配れない）は最優先で解消すべき失敗状態。予算の大半を使って多様化
        //   （多仮説＋HF80 戦略的振動）で HARD クリアを試みる。旧 budgetMs/6(=300s予算で50s) は早すぎ、
        //   実機ログで HARD=1 のまま 50s で早期終了し残り 250s を捨てていた。→ budgetMs*9/10(=270s)。
        //   改善が続く限り lastBestImproveMs がリセットされるので、生産的な探索は自然に締切まで走る。
        // [3.422.0 Part B・3.424.0で基準是正] 固定 9/10 を `EngineConfig.normalStallFraction`
        //   （既定 0.9＝旧値と同一）へ外出しし、算出は `normalStallMs`（純関数・同一 object 内）へ委譲。
        //   意味論=予算×割合、予算基準の値が探索区間内で発火し得ない帯（実測60秒帯）だけ探索区間×割合へ
        //   フォールバック。既定では到達可能な帯の値は旧来と1ミリ秒も変わらない。詳細は関数 KDoc 参照。
        val stallMs = wdb.stallMs
        // [5分圧縮] HARD=0到達後（=配布可・残りは研磨のみ）は頭打ちをより早く検知して終了（頭打ちの判定＝それまでの最良を保持する）。
        //   [3.424.0] 3.422.0 が searchWindowMs 基準へ変えていたのを budgetMs 基準へ復元（無計測の厳格化だった。
        //   この値は budget/8 <= budget/2 <= searchWindow で常に探索区間内＝rebase する理由が元から無い）。
        val stallHardMs = wdb.stallHardMs   // 5分予算→37.5s
        // [賢い早期脱出] 証明可能に解消不能な「データ起因HARD」の下限（report.hard と同単位）。
        //   ＝有資格者を全員そのシフトに就けても埋まらない席（構造的covU）。どう探索しても消えない HARD なので、
        //   HARD がこの下限まで到達したら「HARD=0 到達」と同じく頭打ち(plateau)とみなし短い stallHardMs へ移行して
        //   残り予算を SOFT 制約の研磨に充てる（データ起因HARDを配慮しつつソフト研磨へ移行）。
        //   下限超のHARD（解ける可能性がある）は従来どおり stallMs(=予算9/10)でしっかり粘るため退行しない。
        //   [修正] 旧版は detectImpossibleWishes().size を下限にしていたが、監査#11②で実現不能希望は pref から
        //     対称除外＝HARD寄与0のため下限にならず、逆に「解けるHARD」を早々に諦める誤りだった。構造的covUへ是正。
        //   構造(assignability/need)のみ依存で最適化中に不変＝一度だけ算出する。
        val hardFloor = try { V6SanityPort.structuralHardFloor(state) } catch (_: Exception) { 0 }
        // [E0] 希望衝突の床（上限 0 込み＝3.709.0 で既定、P2d で常時）。到達で短い閾値へ移る。
        val wishP = cachedProblem(state)
        val wishPartsMp = try { V6SanityPort.wishConflictFloorParts(wishP, zeroCapBinding = true) } catch (_: Exception) { 0 to 0 }
        val wishFloorMp = wishPartsMp.first + wishPartsMp.second
        // 頭打ちの床は上限0込み（最適化器は上限0へ置かない＝mayPlace を守る盤面では健全）。
        val wishParts = wishPartsMp
        val wishFloorLogged = wishParts.first + wishParts.second
        val wishC3wProven = V6SanityPort.wishConflictC3wCount(wishP)
        val e0Fired = java.util.concurrent.atomic.AtomicBoolean(false)
        fun wishReachedOn(board: Array<IntArray>?, hard: Int): Boolean = board != null && wishFloorReached(hard, wishFloorLogged) {
            try {
                val r = UnifiedViolationChecker.check(state, board)
                r.hard == wishFloorLogged && V6SanityPort.hardAllWishOrigin(wishP, board, r, wishParts.second)
            } catch (_: Exception) { false }
        }
        // [レビュー#9 3.213.0→3.230.0で本格分離] 「最良改善」と「フェーズ遷移」の時計を分離。
        //   [3.230.0/ドッグフーディングで発見・修正] 3.213.0時点では両者を max() で合成していたため、
        //   stallMs=270s(予算9/10)という長い閾値が、20〜90秒間隔で頻発するフェーズ遷移
        //   （RSI各ラウンド・ALNS各restart等）のたびにリセットされ続け、実質的に一度も発火し得ない
        //   状態だった（実機ログでPhase1完了直後から270秒以上一切改善が無いまま予算を使い切る事例を
        //   確認）。フェーズ遷移は「今始まったばかりのフェーズを即座に打ち切らない」ための短い個別
        //   猶予(phaseGraceMs、下記)としてのみ機能させ、「本当に改善が無い時間」は lastBestImproveMs
        //   単独で計測する（フェーズが何回切り替わっても改善が無ければ着実に積み上がる）。
        val wd = WatchdogBest(startMs)
        val lastPhaseChangeMs = java.util.concurrent.atomic.AtomicLong(startMs)
        // [停滞時間のログ出力] 発火の瞬間に「何ms無改善だったか」を記録する（ログ側で再計算すると
        //   後処理(runPostOptimization)の所要時間が混入し、実際に判定へ使った値とズレるため）。
        // [3.375.0/ユーザー指示「停滞脱出のログにイテ回数と時間を出す」] 時刻だけでは
        //   「そもそも回していないから改善が無い」のか「大量に回しても改善が無い」のかが区別できず、
        //   停滞閾値が妥当かを実機ログから判断できなかった。進捗ストリームで観測した反復数を
        //   「最終改善の瞬間」と「停滞発火の瞬間」に記録する。
        //   ※各ワーカー/フェーズは**自分のカウンタ**を報告する（役割が変わると 0 から数え直す）ので、
        //     単純な最大値だと最大の1本で頭打ちになり増分が見えない（実測で「無改善のまま0回転」と
        //     出て誤りに気づいた）。フェーズ文字列ごとの増分を足し合わせる。
        //   [3.375.1/精度を実測して確認] これは**進捗報告に現れたぶんだけ**の下限であり、真の総量ではない。
        //     golden_state を30秒予算で3回計測した実測: 終了時の値 1,734/2,615/2,898万回に対し
        //     AdaptivePortfolio の `合計iter`（各役割の返り値を厳密に合算した真の総量）は
        //     2,950/4,620/5,972万回＝**捕捉率 49〜59%**。各役割が返す最終反復数まで報告が届かないため。
        //     さらに停滞窓内のレートは全体レート比 0.5〜2.1倍にぶれる（並列ワーカーの報告が改善の後に
        //     まとめて届き、その多くは改善と**並行して**行われた仕事のため）。
        //     よってログでは「進捗報告ぶん・目安」と明示し、総量は AdaptivePortfolio 行を参照させる。
        //     用途は「そもそも回していない」と「大量に回しても改善しない」の**桁の区別**に限る。
        val itersByPhase = HashMap<String, Long>()
        val observedIters = java.util.concurrent.atomic.AtomicLong(0)
        // [hardFloor 精度] best の「非covU HARD」(groupViol/pref/c3n=解けるHARD)件数。hardFloor は構造的covU
        //   のみの下限なので、`bestHard<=hardFloor` だけだと、担当不可の過配置(groupViol)が covU を構造下限より
        //   見かけ上へこませたケースで、解ける groupViol が残っているのに短い stallHardMs へ早期移行してしまう。
        //   非covU HARD が 0（＝残るHARDが構造的covUのみ）を追加条件にし、上記コメント(214行)の設計意図と一致させる。
        // [3.281.0/停滞レビューA] c3n構造壁の動的床（covU の structuralHardFloor と対）。残る非covU HARD が c3n のみで、
        //   ForbiddenDiag が生存盤面の各 run の塞がりを確かめたら、その c3n を「解けないHARD」として stallHardMs へ移行する。
        //   診断は停滞が stallHardMs を超えてから遅延実行する（約 20 ms）。
        // [3.592.0] 診断の鍵は盤面の内容（[BoardKeyedFlag]）。世代と結果を別々に持つと、並行する診断の間で旧盤面の結果が
        //   新しい盤面に結び付いた。鍵を盤面にして、結果は必ずその盤面のものにする。
        // 壁の証明は [C3nWallProof] に集約する（生存盤面の対応・持ち越し・測定の基準腕）。
        val deepRefuted = java.util.concurrent.atomic.AtomicInteger(0)
        val deepConfirmed = java.util.concurrent.atomic.AtomicInteger(0)
        val wallProof = C3nWallProof(
            diagnose = { b ->
                try {
                    val arr = Array(b.size) { r -> IntArray(b[r].size) { c -> b[r][c] } }
                    val diag = V6PortAnalyzer.diagnoseForbiddenRuns(state, arr)
                    when {
                        !(diag.hasRuns && diag.allBlocked) -> false
                        // 根拠の段階化（[EngineConfig.c3nWallDeepCheck]）: 希望固定だけの壁は証明相当。探索手の全滅だけの壁は、
                        //   1 手探索（上限 2 s）でも必須を減らす手が無いときだけ壁とみなす。
                        !config.c3nWallDeepCheck || diag.allBlockedCertified -> true
                        V6PortAnalyzer.c3nWallRefutedByOneMove(state, arr) -> { deepRefuted.incrementAndGet(); false }
                        else -> { deepConfirmed.incrementAndGet(); true }
                    }
                } catch (_: Exception) { false }
            },
        )
        var lastPhase = ""
        val progressLock = Any()   // [競合解消] 並列ワーカーから呼ばれる best 追跡の read-modify-write を直列化
        val progressWatch: (String, ViolationReport?, Long, Long) -> Unit = { phase, report, iters, elapsed ->
            synchronized(progressLock) {
                // [3.375.0] フェーズごとの増分を足して総反復数にする（同期ブロック内＝競合なし）。
                val prevIt = itersByPhase[phase] ?: 0L
                observedIters.addAndGet(if (iters >= prevIt) iters - prevIt else iters)
                itersByPhase[phase] = iters
                val base = phase.substringAfter("/ ").trim().ifEmpty { phase }   // 「仮説N本探索中 / 」接頭辞を除去
                if (base != lastPhase) { lastPhase = base; lastPhaseChangeMs.set(EngineClock.nowMs()) }
                if (report != null) {
                    wd.observe(report, EngineClock.nowMs(), observedIters.get(), { betterReport(report, inputReport) }, wishC3wProven)
                }
            }
            onProgress(phase, report, iters, elapsed)   // ユーザーコールバックはロック外で呼ぶ
        }
        // [3.230.0] 現フェーズ自身にも与える短い個別猶予（フェーズ開始直後の誤検知防止のみが目的。
        //   真の頭打ち検知は effStall/lastBestImproveMs が単独で担う）。stallMs(=予算9/10)のような
        //   長さは不要で、「フェーズがまだ何も試していない」瞬間を除外できれば十分。
        //   [3.422.0] postReserveMs/searchDeadlineMs/searchWindowMs は上（stallMs 等の直前）で計算済み。
        //   [3.424.0] 3.422.0 の searchWindowMs 基準を budgetMs 基準へ復元（stallHardMs と同じ理由）。
        val phaseGraceMs = wdb.phaseGraceMs
        // [E0] 到達判定は best 世代ごとに一度だけ（床ちょうどのときだけ盤面を検査する）。
        val wishReachedCache = java.util.concurrent.atomic.AtomicReference(-1 to false)
        val wishStaleCheckAtMs = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE / 2)
        fun bestWishReached(): Boolean {
            val v = wd.bestVersion.get()
            if (wishReachedCache.get().first != v) {
                val now = EngineClock.nowMs()
                if (now - wishStaleCheckAtMs.get() < 200L) return false
                wishStaleCheckAtMs.set(now)
                val board = OptimizerRuntime.liveBest?.let { b -> Array(b.size) { r -> IntArray(b[r].size) { c -> b[r][c] } } }
                val hb = wd.bestHard.get()
                val ok = wishReachedOn(board, hb)
                // liveBest は best 報告より遅れて届く経路がある。盤面が最良の報告と同じ（必須・重み・合計が一致）と
                //   確かめられたときだけ世代に保存する。必須の件数だけの一致では別の盤面を取り違え、「到達」も「未到達」も誤って保存し得た。
                val fresh = hb != wishFloorLogged || (board != null && runCatching {
                    val r = UnifiedViolationChecker.check(state, board); val b = wd.bestReport
                    r.hard == hb && b != null && r.weightedScore == b.weightedScore && r.total == b.total
                }.getOrDefault(false))
                if (fresh) { wishReachedCache.set(v to ok); wishStaleCheckAtMs.set(Long.MIN_VALUE / 2) } else return false   // 確かめられない盤面では「未到達」＝遅く止まる側
            }
            return wishReachedCache.get().second
        }
        // [CP-SAT 併走、docs/cpsat_formal.md] 下限・ギャップを得て、差が 1% 以下（必須は証明済みの最少と同じ件数）なら予算の途中でも止める。
        val cpsat = if (config.cpsatCoRun && CpsatBridge.available) CpsatCoRun(state, baseProblem) else null
        // 解き直し（既定 OFF）: 探索が [CPSAT_RESOLVE_STALL_MS] 改善しなければ探索を終え、残りの探索の持ち時間を解き直しに使う。
        val resolveOn = config.cpsatResolve && CpsatBridge.available
        val resolveStallHit = java.util.concurrent.atomic.AtomicBoolean(false)
        // 探索は止まったが、併走の CP-SAT が探索の必須の件数に届いていないので切り替えなかった（ログ用）。
        val resolveGateHeld = java.util.concurrent.atomic.AtomicBoolean(false)
        val cpsatLock = Any()
        var cpsatPolledAt = 0L
        var cpsatGapHit = false
        // 併走の CP-SAT が必須の最少を証明し、いまの最良がその件数＝必須はもう減らない（ほかの床と同じく頭打ちとみなす）。
        val cpsatHardFloorReached = java.util.concurrent.atomic.AtomicBoolean(false)
        // CP-SAT が自分の前の盤面より良い勤務表を出した最後の時刻。停滞は探索と CP-SAT の両方が改善しなくなってから（3.727.63）。
        //   良し悪しはチェッカーで採点して比べる（CP-SAT の返す重みは fair を含まず、目的の fair 近似とも物差しが違う）。
        val cpsatImprovedAt = java.util.concurrent.atomic.AtomicLong(0L)
        val cpsatClockResets = java.util.concurrent.atomic.AtomicInteger(0)
        var cpsatSeenBoard: Array<IntArray>? = null
        var cpsatSeenReport: ViolationReport? = null
        fun cpsatGapReached(now: Long): Boolean = synchronized(cpsatLock) {
            if (cpsat == null || cpsatGapHit || now - cpsatPolledAt < 1_000L) return@synchronized cpsatGapHit
            cpsatPolledAt = now
            val snap = cpsat.poll()
            val board = snap.board
            if (snap.hard >= 0 && board != null && board !== cpsatSeenBoard) {
                cpsatSeenBoard = board
                val r = runCatching { UnifiedViolationChecker.check(state, board) }.getOrNull()
                if (r != null && cpsatSeenReport.let { it == null || betterReport(r, it) }) {
                    cpsatSeenReport = r; cpsatImprovedAt.set(now); cpsatClockResets.incrementAndGet()
                    // 途中経過（と kill 復旧の退避）へ。探索の最良より良いときだけ置き換わる（publishLiveBest が比べる）
                    if (isActive && baseProblem.holdsManualPins(board) && baseProblem.keepsWishPins(cappedInput, board)) OptimizerRuntime.publishLiveBest(r, board)
                }
            }
            val best = wd.bestReport ?: return@synchronized false
            cpsatHardFloorReached.set(snap.hardProven && snap.hardBound >= 0 && best.hard.toLong() == snap.hardBound)
            if (!snap.hardProven || best.hard.toLong() != snap.hardBound) return@synchronized false
            val g = CpsatCoRun.gap(best.weightedScore, snap.weightedBound) ?: return@synchronized false
            if (g <= CPSAT_GAP_STOP) cpsatGapHit = true
            cpsatGapHit
        }
        fun cpsatBoardNow(): Array<IntArray>? = synchronized(cpsatLock) { cpsat?.poll()?.board }
        val shouldStop = {
            val now = EngineClock.nowMs()
            val gen = wd.bestVersion.get()   // 判定の世代。発火はこの世代のままだった場合だけ確定する（§5.4）
            // [賢い早期脱出] bestHard が「解消不能な下限(hardFloor=構造的covU)」以下＝解けるHARDは出し切った状態。
            //   この時点で残るのは構造的に埋まらない covU 席のみなので、HARD=0 と同様に短い猶予で頭打ち終了。
            //   ただし非covU HARD(groupViol/pref/c3n=解ける可能性あり)が残る間は long stall で粘る（214行の設計意図）。
            //   担当不可過配置が covU を構造下限より見かけ上へこませ、bestHard<=hardFloor でも groupViol が残るケースを防ぐ。
            //   hardFloor=0 かつ 非covU HARD=0（＝bestHard==0）なら従来の「bestHard==0」と完全一致＝挙動不変。
            // [3.281.0/A] 追加: 残る非covU HARD が c3n のみで ForbiddenDiag が全 run の塞がりを証明した場合も
            //   plateau（解けないHARD）として stallHardMs へ移行（実機ログの「c3n=1のまま150s無改善でも
            //   270s閾値のため発火不能」を解消）。診断は停滞が stallHardMs を超えてから遅延実行（~20ms/世代1回）。
            val nonCovU = wd.bestNonCovUHard.get()
            // c3n 壁での短縮は 3.673.0 で既定 OFF・P2d で撤去（c3nWallProven=false）。
            val effStall = effectiveStallMs(
                wd.bestHard.get(), hardFloor, nonCovU, wd.bestNonCovUAllC3n.get(), false, stallHardMs, stallMs,
                (wd.bestHard.get() == wishFloorLogged && bestWishReached()) || (config.floorShortStall && cpsatHardFloorReached.get()),
                floorShort = config.floorShortStall,
            )
            when {
                now >= searchDeadlineMs || !isActive -> true
                cpsatGapReached(now) -> true
                resolveOn && resolveStallReached(now, startMs, minRunMs, wd.lastBestImproveMs.get()) &&
                    resolveCoRunCaughtUp(synchronized(cpsatLock) { cpsatSeenReport?.hard }, wd.bestHard.get(), cpsat != null)
                    .also { if (!it) resolveGateHeld.set(true) } -> { resolveStallHit.set(true); true }
                watchdogStagnationFired(now, startMs, minRunMs, lastPhaseChangeMs.get(), phaseGraceMs,
                    maxOf(wd.lastBestImproveMs.get(), cpsatImprovedAt.get()), effStall) -> {
                    // 判定の世代のままなら確定する。判定後に改善が届いていれば発火しない（progressWatch の observe と同じロック）。
                    val fired = synchronized(progressLock) {
                        wd.fireIfGeneration(gen, now, observedIters.get(), byOverride = now - lastPhaseChangeMs.get() <= phaseGraceMs, wall = false)
                    }
                    if (fired) e0Fired.set((wd.bestHard.get() == wishFloorLogged && bestWishReached()) || (config.floorShortStall && cpsatHardFloorReached.get()))
                    fired
                }
                else -> false
            }
        }
        // [3.346.1/方針B] `shouldStop` が真のとき、それが**単調な停止**かを返す。探索締切とキャンセルは
        //   一度真なら永久に真だが、停滞シグナルは他のワーカーが改善を1件出せば偽に戻る。適応
        //   ポートフォリオは後者だけを確認窓で再確認する（一瞬のシグナルで片肺運転にしないため）。
        //   締切側でこれを返さないと、探索締切のたびに全ワーカーが確認窓ぶん待って後処理予約を食う
        //   （実測: 探索109.99s→114.998s・後処理8.48s→4.95s）。
        val stopIsFinal = { EngineClock.nowMs() >= searchDeadlineMs || !isActive }
        // 後処理(runPostOptimization)用の別締切。stall では止めず予約枠 hardDeadlineMs まで使える。
        val e0bSkip = { wishFloorMode == WishFloorMode.E0B && wd.stagnationFired.get() && e0Fired.get() }
        val postShouldStop = { EngineClock.nowMs() >= hardDeadlineMs || !isActive || e0bSkip() }

        val cpsatOn = cpsat?.start(cappedInput, ((searchDeadlineMs - EngineClock.nowMs()) / 1000.0).coerceAtLeast(1.0), CPSAT_WORKERS, optsR.seed) ?: false
        val tFirst0 = EngineClock.nowMs()
        val first = V6NativeOptimizer.optimize(state, schedule, optsR, shouldStop, progressWatch, stopIsFinal)
        val tFirst1 = EngineClock.nowMs()
        // [review #5] RSIThenALNS は RSI(first)→ALNS(chained) を同一予算内で直列実行する。各段は
        //   postPolish=false（optsR で統一）なので段内 polish は走らない。最終 polish は段ではなく
        //   下流の runPostOptimization() に一度だけ集約しているため、ここでの二重 polish は意図的に無い。
        val chained = if (requestedAlgorithm == V6Algorithm.AUTO && plan is OptimizationPlan.RSIThenALNS && !shouldStop()) {
            V6NativeOptimizer.optimize(state, first.schedule, optsR.copy(algorithm = V6Algorithm.ALNS, totalBudgetSec = plan.alnsSec), shouldStop, progressWatch, stopIsFinal)
        } else first
        val tChain1 = EngineClock.nowMs()
        // [3.377.0/実機ログ起因] 停滞ウォッチドッグの遠隔測定は**探索フェーズの話**なのに、ログは
        //   `lastBestImproveMs` を出力時（後処理・追加精製のあと）に読んでいた。ExtraRefine(3.102.0)の
        //   改善も `progressWatch` を通るので lastBestImproveMs は tChain1 より後へ進み、
        //   `tChain1 - lastImp` が負→0 に丸められて「最終改善=経過287s・探索終了時の停滞0s」（探索は274sで終了）
        //   という**時間軸の混ざった自己矛盾**になっていた（読み手は「探索は一度も停滞していない」と誤読する）。
        //   探索終了時点でスナップショットし、ウォッチドッグの数字は全てこの時刻基準で揃える。
        val lastImpAtSearchEnd = wd.lastBestImproveMs.get()
        val lastBeatInputAtSearchEnd = wd.lastBeatInputMs.get()
        val lastPhaseAtSearchEnd = lastPhaseChangeMs.get()
        val itersAtSearchEnd = observedIters.get()
        val lastImpItersAtSearchEnd = wd.lastBestImproveIters.get()
        //   解き直し（CP-SAT）の進捗もフェーズの時刻を進めるので、解き直しより前（探索の終わり）で写す（旧: 後ろで写して猶予が負になった）。
        // CP-SAT を止めて最良を読む。良ければ統合の起点にする（手動固定・希望固定を崩した盤面は使わない＝最終番兵と同じ多重防御）。
        // 解き直し: 探索の最良の一部だけを CP-SAT で解き直す（証明役の併走は続けたまま、残りのコアを 1 スレッドずつ）。探索の締切まで。
        val resolveThreads = (Runtime.getRuntime().availableProcessors() - CPSAT_WORKERS).coerceAtLeast(1)
        val resolveLeftSec = (searchDeadlineMs - EngineClock.nowMs()) / 1000.0
        val resolveRuns = resolveOn && !cpsatGapHit && isActive && resolveLeftSec >= 2.0
        // 開始の盤面＝探索の最良と、併走の CP-SAT のいまの最良（固定を崩していないもの）の良いほう。
        val resolveStart = if (resolveRuns) {
            val coRun = (if (cpsatOn) cpsatBoardNow() else null)
                ?.let { b -> StageCandidate("CP-SAT", b, UnifiedViolationChecker.check(state, b)) }
                ?.takeIf { baseProblem.holdsManualPins(it.sched) && baseProblem.keepsWishPins(cappedInput, it.sched) }
            pickBestStage(listOfNotNull(StageCandidate("探索", chained.schedule, chained.report), coRun))
        } else null
        val resolveOut = resolveStart?.let { st ->
            val resolveT0 = EngineClock.nowMs()
            progressWatch("解き直し（CP-SAT） 開始・最大${resolveLeftSec.toLong()}秒", null, 0L, resolveT0 - startMs)
            CpsatResolve.run(baseProblem, st.sched, resolveLeftSec, resolveThreads, optsR.seed, onTick = { hard, weighted ->
                val now = EngineClock.nowMs()
                progressWatch("解き直し（CP-SAT） 必須${hard} 重み${weighted}（残り${((searchDeadlineMs - now) / 1000L).coerceAtLeast(0L)}秒）", null, 0L, now - startMs)
            },
                // 停滞とみなす長さ（設定）を解き直しにも効かせる＝探索の最後の改善から数えて改善が無ければ打ち切る（試験 mafs2Enabled は従来の 30 秒・解き直しの開始から）。
                stallStopMs = if (config.mafs2Enabled) RESOLVE_STALL_STOP_MS
                    else if (config.floorShortStall && cpsatHardFloorReached.get()) stallHardMs else stallMs,
                sinceMs = if (config.mafs2Enabled) EngineClock.nowMs() else maxOf(wd.lastBestImproveMs.get(), cpsatImprovedAt.get()),
                onImproved = { b ->
                    if (isActive && baseProblem.holdsManualPins(b) && baseProblem.keepsWishPins(cappedInput, b))
                        runCatching { OptimizerRuntime.publishLiveBest(UnifiedViolationChecker.check(state, b), b) }
                },
            ) { EngineClock.nowMs() >= searchDeadlineMs || !isActive }
        }
        val tResolve1 = EngineClock.nowMs()
        val resolveStage = resolveOut?.takeIf { it.accepted > 0 }?.let { o -> StageCandidate("CP-SAT 解き直し", o.board, UnifiedViolationChecker.check(state, o.board)) }
            ?.takeIf { baseProblem.holdsManualPins(it.sched) && baseProblem.keepsWishPins(cappedInput, it.sched) }
        val cpsatSnap = if (cpsatOn) cpsat!!.finish() else null
        val cpsatStage = cpsatSnap?.board?.let { b -> StageCandidate("CP-SAT", b, UnifiedViolationChecker.check(state, b)) }
            ?.takeIf { baseProblem.holdsManualPins(it.sched) && baseProblem.keepsWishPins(cappedInput, it.sched) }
        val searchRoot = pickBestStage(listOfNotNull(StageCandidate("探索", chained.schedule, chained.report), cpsatStage, resolveStage)).sched

        // [3.268.0/エリート統合] 旧「エリート再結合(Path Relinking)」を置換。8役の最終1解だけでなく、
        //   非同期適応ポートフォリオが全epochから保存した品質/距離/橋渡しエリート(lastFusionElites)を
        //   統合する: 双方向Path Relinking＋不一致セル限定Fusionを同じ期限で実行。PORTFOLIO以外の
        //   アルゴリズムではlastFusionElitesが空のため、旧来のlastAlternatives(最大3件)にフォールバック
        //   する（挙動は変わらず、対象が無ければ即no-op）。
        val integrationBudgetMs = (budgetMs / 20).coerceIn(6_000L, 16_000L)
        // [監査修正を継承] 旧relinkと同じ理由でintegrationもhardDeadlineMs-postReserveMs/2で止め、
        //   後処理(fair/weekly/c41s 研磨)へ予約枠の半分を必ず残す（両者 keep-best＝退化なし）。
        val integrationDeadline = minOf(hardDeadlineMs - postReserveMs / 2, EngineClock.nowMs() + integrationBudgetMs)
            .coerceAtLeast(EngineClock.nowMs())
        val integrationStop = { EngineClock.nowMs() >= integrationDeadline || !isActive || e0bSkip() }
        // [3.335.0/外部レビュー P1] 可変 static でなく**この実行の返り値**から読む（実行が重なっても
        //   別の実行の値を拾わない）。読む対象は従来どおり最後の段（RSIThenALNS なら ALNS 段）。
        val archivedElites = chained.fusionElites
        val fusionElites = if (archivedElites.isNotEmpty()) archivedElites else {
            chained.alternatives.mapIndexed { index, sched ->
                AdaptiveElite(
                    schedule = sched.copy2D(),
                    report = UnifiedViolationChecker.check(state, sched),
                    role = HypothesisEpochRole.ELITE_RELINK,
                    worker = index,
                    epoch = 0,
                    bridge = false,
                )
            }
        }
        val integrated = EliteIntegrationPolish.apply(
            state = state,
            rootSchedule = searchRoot,
            elites = fusionElites,
            shouldStop = integrationStop,
            deadlineMs = integrationDeadline,
        )
        val tIntegration1 = EngineClock.nowMs()

        // 実行開始時の写し（config）から作る＝下の tuningLog も同じ値を使う。
        val postParams = config.postParams()
        // [E0B] 希望衝突の床で頭打ちしたら後処理の研磨を丸ごと省き、検査・HF70 だけにする（最終番兵は下で通常どおり）。
        val post = if (e0bSkip()) V6HotfixPasses.minimalPost(state, integrated.schedule, label.tech)
        else V6HotfixPasses.runPostOptimization(
            state, integrated.schedule, label.tech,
            shouldStop = postShouldStop,
            onPhase = { phase -> progressWatch(phase, null, EngineClock.nowMs() - startMs, budgetMs) },
            deadlineMs = hardDeadlineMs,   // [残予算ガード] HF66 が後段パスを押し出さないよう全体締切を渡す
            params = postParams,
        )
        val tPost1 = EngineClock.nowMs()
        // [高精度化/予算残の活用] 後処理予約枠(budget/12, 8〜25s)は後処理が早期にフィックスポイント到達すると
        //   大半が未使用のまま返っていた(実機: 予約25s中 実使用0.45s＝約24.5s廃棄)。残り5s以上かつ違反が残る場合、
        //   最終盤面を起点に keep-best の追加精製(ALNS)へ回す。runAlns は入力比番兵つき＝結果は post 以上を保証。
        //   停滞検知(stagnationFired)による早期終了時はスキップ＝「無改善なら早く返す」方針を壊さない。
        // 後処理が統合より悪い盤面を返したとき（apt/fair の 6% 許容が後処理の中で重みを悪化させた場合）は統合の盤面から続ける
        //   （旧: 悪い方から歩き、最終番兵が統合を採ってシーソー・追加精製の成果ごと捨てていた。実機ログ 3.727.47 #6）。
        val postRegressed = betterReport(integrated.report, post.report) && !exactPinRegression(cachedProblem(state), post.schedule, integrated.schedule)
        var refSched = if (postRegressed) integrated.schedule else post.schedule
        var refReport = if (postRegressed) integrated.report else post.report
        var extraLog = emptyList<MirrorLog>()
        // [シーソー S3、docs/seesaw.md §6.3] 後処理の結果から「他の案」へ歩く Path Relinking（既定 OFF）。良ければ本命を差し替え（betterReport）、
        //   本命に優越されない交換の盤面を「他の案」にする（S4）。上限 3 秒・全体の締切まで。
        var seesawTradeoffs: List<Array<IntArray>> = emptyList()
        var seesawLog = emptyList<MirrorLog>()
        // 歩く先＝探索の「他の案」（211 秒以上の並列方式だけが作る）＋どの予算でもある探索・統合の段の盤面（3.727.43）。
        //   シーソーの価値は本命の改善より交換の候補（選べる別案）なので、停滞で早く終えたときも走らせる（上限 3 秒）。
        val seesawGuides = (chained.alternatives + listOf(chained.schedule, integrated.schedule))
            .filter { !it.contentDeepEquals(refSched) }.distinctBy { BoardKey(it) }
        if (config.seesawRelink && seesawGuides.isNotEmpty() && isActive) {
            val cap = minOf(3_000L, (hardDeadlineMs - EngineClock.nowMs()).coerceAtLeast(0L))
            val sr = SeesawRelink.apply(state, refSched, seesawGuides, maxMillis = cap, shouldStop = { !isActive })
            if (betterReport(sr.report, refReport) && !exactPinRegression(cachedProblem(state), refSched, sr.schedule)) { refSched = sr.schedule; refReport = sr.report }
            seesawTradeoffs = sr.tradeoffs; seesawLog = sr.logs
        }
        // 組の解き直し: 最終盤面に 3 人の組×全日の CP-SAT を、違反の多い職員の組から順に残り時間（60 秒まで）でかける。
        //   全組が最適と証明できたら早く終わる。採るのは本命より良く固定を守る盤面だけ。
        var cohortLog = emptyList<MirrorLog>()
        var cohortRan = false
        if (config.cpsatCohortPolish && CpsatBridge.available && isActive && refReport.total > 0) {
            val capMs = minOf(COHORT_MAX_MS, hardDeadlineMs - EngineClock.nowMs())
            if (capMs >= 2_000L) {
                cohortRan = true
                val c0 = EngineClock.nowMs()
                val cohortDeadline = c0 + capMs
                progressWatch("組の解き直し（CP-SAT） 開始・最大${capMs / 1000}秒", null, 0L, c0 - startMs)
                val out = CpsatResolve.run(baseProblem, refSched, capMs / 1000.0,
                    Runtime.getRuntime().availableProcessors().coerceIn(1, 4), optsR.seed, cohortK = 3,
                ) { EngineClock.nowMs() >= cohortDeadline || !isActive }
                val cand = out?.takeIf { it.accepted > 0 }?.board
                val candRep = cand?.let { UnifiedViolationChecker.check(state, it) }
                val took = cand != null && candRep != null && betterReport(candRep, refReport) &&
                    baseProblem.holdsManualPins(cand) && baseProblem.keepsWishPins(cappedInput, cand) &&
                    !exactPinRegression(cachedProblem(state), refSched, cand)
                cohortLog = listOf(MirrorLog(level = "I", tag = "CP-SAT", message = "組の解き直し: 解いた組 ${out?.parts ?: 0}・採った ${out?.accepted ?: 0}・" +
                    "${EngineClock.nowMs() - c0}ms・" + if (took) "重み ${refReport.weightedScore.toLong()}→${candRep!!.weightedScore.toLong()}" else "本命のまま" +
                    (if (candRep != null) "（候補 必須${candRep.hard}・重み${candRep.weightedScore.toLong()}／本命 必須${refReport.hard}・重み${refReport.weightedScore.toLong()}" +
                        "・固定${baseProblem.holdsManualPins(cand!!)}・希望${baseProblem.keepsWishPins(cappedInput, cand)}・回数固定の後退${exactPinRegression(cachedProblem(state), refSched, cand)}）" else "")))
                if (took) { refSched = cand!!; refReport = candRep!! }
            }
        }
        val tExtra0 = if (cohortRan) EngineClock.nowMs() else tPost1
        run {
            // [監査(3e)] 上限は後処理予約枠(postReserveMs, 8〜25s)＝「未使用の予約を再利用する」設計意図に固定。
            //   全予算走行なら残り≒予約枠で従来どおり。N4 早期脱出等 stagnationFired 以外の早期復帰では
            //   残りが数分になり得るが、その節約(電池/熱)を ExtraRefine が食い潰さないよう予約枠でキャップする。
            val extraMs = minOf(hardDeadlineMs - tExtra0, postReserveMs)
            // [3.378.0] 予算が残っているのに走らせなかったときは理由を残す（旧: 無言で skip＝
            //   「残り25sあるのに何もしていない」がログから読めなかった）。予算不足は TIME 行から自明なので出さない。
            //   判定は1回だけ評価して分岐と説明で共有する（`isActive` を2度読むと食い違い得るため）。
            val stopRequested = !isActive
            val stagnated = wd.stagnationFired.get()
            // [測定中/backlog#35] post.report の残りHARDが「解けないと証明済み」かどうか。HARD=0（SOFT仕上げの
            //   余地）や、証明できない残りHARD（改善可能かもしれない）は false のまま＝常にExtraRefineを許可する。
            val structuralHardResidual = extraRefineRequirePostHardDrop &&
                isStructuralHardResidual(post.report, hardFloor,
                    wishReachedOn(post.schedule, post.report.hard), wishC3wProven) {
                    try {
                        val diag = V6PortAnalyzer.diagnoseForbiddenRuns(state, post.schedule)
                        diag.hasRuns && diag.allBlocked
                    } catch (_: Exception) { false }
                }
            val canExtra = !stopRequested && !stagnated && refReport.total > 0 && !structuralHardResidual
            if (extraMs >= 5_000 && !canExtra) {
                val why = when {
                    stopRequested -> "停止要求"
                    structuralHardResidual -> "残るHARDが解けないと証明済み（構造的covU床のみ、またはc3n壁）"
                    stagnated -> "停滞検知で早期終了済み（無改善なら早く返す方針）"
                    else -> "違反が残っていない"
                }
                // [3.379.0/レビュー] `extraMs` は予約枠(postReserveMs)でクランプ済みなので、これを「予算残」と
                //   呼ぶと**未使用の予算を過小に報告する**（300s 予算で 150s に停滞終了すると実際は約145s 余るのに
                //   「予算残25s」と出る）。まさにその無駄を見せるための行なので、実測の残りを主に出す。
                val leftMs = (hardDeadlineMs - tExtra0).coerceAtLeast(0L)
                extraLog = listOf(MirrorLog(level = "I", tag = "ExtraRefine",
                    message = "締切まで残り${leftMs / 1000}s（うち探索予算${seconds}sの残り${((startMs + budgetMs - tExtra0).coerceAtLeast(0L)) / 1000}s・残りは後置の予約枠。追加精製に使える上限は予約枠の${extraMs / 1000}s）だが実行せず: $why"))
            }
            if (extraMs >= 5_000 && canExtra) {
                val extraDeadline = tExtra0 + extraMs
                val extraStop = { EngineClock.nowMs() >= extraDeadline || !isActive }
                // [3.335.0] 「他の案」は `chained.alternatives`（この実行の返り値）で保持済みなので、
                //   追加精製が static を上書きしても失われない＝旧来の退避/復元は不要になった。
                // [敵対的レビュー3.212.0、仮説数上限撤廃後も維持] 微小予算(5〜25s)の追加精製は本走行と異なり
                //   仮説数を workers まで増やすと悪化しうる（チェーン毎の固定費=入口hf67+フルcheck×2+
                //   nativeハンドル生成 が小予算を侵食し、3.102.0が回収した予約枠が高worker設定で再び浪費
                //   される）→ ここだけ意図的に MAX_HYPOTHESES(5) までにキャップ＝旧来の5×1構成を維持。
                val extra = V6NativeOptimizer.optimize(
                    // 今の本命（シーソーが差し替えたならその盤面）から始めて、今の本命と比べる（3.727.42。旧: 後処理の盤面から始めて後処理と比べ、
                    //   シーソーの改善より小さい改善でも本命を上書きして、シーソーの盤面を捨てていた）。シーソー OFF なら refSched＝post で不変。
                    state, refSched,
                    optsR.copy(algorithm = V6Algorithm.ALNS, totalBudgetSec = (extraMs / 1000L).toInt().coerceAtLeast(5),
                        workers = optsR.workers.coerceAtMost(HypothesisPlanning.MAX_HYPOTHESES)),
                    extraStop,
                    // 進捗の段名に「追加精製」を前置する（旧: 後処理の後に「ALNS restart 1/2」と出て探索へ戻ったように読めた）。
                    { phase, rep, iters, elapsed -> progressWatch("追加精製 $phase", rep, iters, elapsed) },
                )
                // [3.287.0 keep-best統一] hard→weighted→total（betterReport と同順）。
                val imp = betterReport(extra.report, refReport)
                if (!imp) {
                    // [3.378.0/実機ログ起因] 旧: 改善したときだけログしていたため、**12秒（予算の4%）を
                    //   使った追加精製が1行も残らない**実行があった（実機ログ: TIME 行に 追加精製12.007s と
                    //   出るのに ExtraRefine 行が無く、効果0なのか実行されなかったのか区別できない）。
                    extraLog = listOf(MirrorLog(level = "I", tag = "ExtraRefine",
                        message = "予算残${extraMs / 1000}sで追加精製: 改善なし" +
                            "（HARD ${refReport.hard} / total ${refReport.total} のまま後処理の結果を採用）"))
                }
                if (imp) {
                    val before = refReport
                    refSched = extra.schedule; refReport = extra.report
                    extraLog = listOf(
                        MirrorLog(level = "I", tag = "ExtraRefine",
                            message = "予算残${extraMs / 1000}sで追加精製: HARD ${before.hard}→${extra.report.hard} / total ${before.total}→${extra.report.total}"),
                        // [監査(3c)/N3と同型] ログ末尾の UnifiedCheck/違反詳細は「精製前の盤面」の診断のまま残るため、
                        //   採用した勤務表の集計を明示して件数の取り違えを防ぐ。
                        MirrorLog(level = "I", tag = "UnifiedCheck",
                            message = "採用した勤務表の集計: HARD=${extra.report.hard} 合計=${extra.report.total}（直近のUnifiedCheck行・違反詳細は追加精製前の盤面の診断）"),
                    )
                }
            }
        }
        val tExtra1 = EngineClock.nowMs()
        val integrationLog = integrated.logs
        // [3.283.0/ログ強化] ウォッチドッグの内部状態を非発火時も1行で可視化。旧: 発火時の EarlyStop 行のみで、
        //   「なぜ発火しなかったか」（実効閾値の選択・探索終了時点の停滞量・c3n壁診断の結果）がログから読めず、
        //   実機ログ解析がコード推論頼みだった（2026-12 ログの150s無改善×発火なしの切り分けに実際に必要だった情報）。
        //   読取専用・表示のみ。
        // [3.288.0/ログ強化=時間軸] 「いつ探索全体を切り上げるか」を決める予算配分を1行で開示。
        //   旧: minRunMs/stallMs/stallHardMs/searchDeadline/postReserve は全てコード内の導出値で、
        //   ログには結果（発火した/しなかった）しか出ず「なぜその閾値だったか」を追えなかった。
        //   実行ごと1行のみ＝スパムなし。読取専用・表示のみ。
        val budgetPlanLog = MirrorLog(
            level = "I", tag = "TimeBudget",
            message = "予算配分: 総${(hardDeadlineMs - startMs) / 1000}s = 探索${(searchDeadlineMs - startMs) / 1000}s + 後処理予約${postReserveMs / 1000}s（予算${seconds}s＋後処理${POST_RESERVE_SEC}s＋玉突き${CHAIN_RESERVE_SEC}s）" +
                " / 早期終了の条件: 最短実行${minRunMs / 1000}s経過かつ無改善が" +
                "${stallMs / 1000}s(通常)〜${stallHardMs / 1000}s(頭打ち=HARD下限到達 or c3n構造壁)続いたとき" +
                "（現フェーズの開始から${phaseGraceMs / 1000}sは待つ。無改善が閾値の${STALL_OVERRIDE_FACTOR}倍を超えたら待たない）" +
                " / 構造的HARD下限=${hardFloor} / 希望衝突の床=${wishFloorLogged}(衝突${wishParts.first}+日の証明${wishParts.second}・" +
                "到達で頭打ち=上限0込み・上限0を拘束とみなすと${wishFloorMp}・covU の床とは別)",
        )
        val watchdogLog = run {
            val lastImp = lastImpAtSearchEnd
            val endStallS = (tChain1 - lastImp).coerceAtLeast(0L) / 1000
            val nonCovU = wd.bestNonCovUHard.get()
            val wishReachedEnd = wd.bestHard.get() == wishFloorLogged && (bestWishReached() || wishReachedOn(chained.schedule, wd.bestHard.get()))
            val kind = when {
                config.floorShortStall && wd.bestHard.get() <= hardFloor && nonCovU == 0 && wishReachedEnd -> "plateau+希望衝突の床=短${stallHardMs / 1000}s"
                config.floorShortStall && wd.bestHard.get() <= hardFloor && nonCovU == 0 -> "plateau=短${stallHardMs / 1000}s"
                wishReachedEnd -> "希望衝突の床=短${stallHardMs / 1000}s"
                config.floorShortStall && cpsatHardFloorReached.get() -> "CP-SAT の必須の最少=短${stallHardMs / 1000}s"
                wd.stagnationWall.get() && wd.bestNonCovUAllC3n.get() -> "c3n壁=短${stallHardMs / 1000}s"
                else -> "通常=長${stallMs / 1000}s"
            }
            // [3.375.2/実測で判明] 発火しなかったとき**どの条件が塞いだか**を出す。実測(golden・150s予算)で
            //   「停滞47s > 閾値18s なのに発火=なし」が起き、ログからは理由が読めなかった。原因は
            //   `phaseGraceMs`(予算/40)のリセット判定が **"/ " 以降＝内側のフェーズ名**（"V5 SA"/"ALNS restart 1/1"/
            //   "RSI apt"…）を見ており、これは**8本のワーカーで共有される**ため、並列が本当に動くと base が
            //   絶え間なく入れ替わり `now - lastPhaseChangeMs` が猶予を超えなくなること。
            //   ＝3.375.0 で hardRaceArmed を直して 8本が走るようにした副作用で、PORTFOLIO では
            //   ウォッチドッグがほぼ無効化された（修正前は7本が死んでおり W1 のフェーズしか出ず猶予を満たしていた）。
            //   挙動そのもの（予算を使い切る）は利用者の指定どおりで、3.341.1 の実測でも早期終了を減らす方向は
            //   品質にわずかに有利だったため**ここでは頻度を変えない**。まず理由が読めるようにする。
            // [3.377.0] 判定時刻も**探索終了時**へ揃える（旧: 出力時の now＝後処理ぶんが混ざり、
            //   3条件のどれも「探索中の状況」を表していなかった）。
            // [3.383.0/ユーザー指示「検証できないと見送った項目をログ強化」] **実測値を併記**する。
            //   3.375.2 は「phaseGrace を並列非依存にするかは要 A/B と業務判断」として頻度の変更を保留したが、
            //   ログは「猶予2s未達」としか言わず、**惜しかったのか桁で足りないのかが読めなかった**＝
            //   その判断に必要な材料が出ていなかった。実測(a/b の形)を出せば実機ログだけで判断できる。
            val blockNote = if (!wd.stagnationFired.get()) {
                val reasons = ArrayList<String>()
                if (tChain1 - startMs <= minRunMs)
                    reasons.add("最短実行未達(実測${(tChain1 - startMs) / 1000}s/${minRunMs / 1000}s)")
                val effStallForLog = if (kind.startsWith("通常")) stallMs else stallHardMs
                // [3.408.0] フェーズ猶予は**遅延**に降格した（閾値の STALL_OVERRIDE_FACTOR 倍で上書き発火）
                //   ので、理由として挙げるのは「まだ上書き倍率にも達していない」ときだけ。
                if (tChain1 - lastPhaseAtSearchEnd <= phaseGraceMs &&
                    tChain1 - lastImp <= effStallForLog * STALL_OVERRIDE_FACTOR)
                    reasons.add("現フェーズ猶予未達(実測${(tChain1 - lastPhaseAtSearchEnd) / 1000}s/${phaseGraceMs / 1000}s" +
                        "＝並列ワーカーがフェーズ名を共有し頻繁に更新されるため満たしにくい。停滞が" +
                        "${effStallForLog * STALL_OVERRIDE_FACTOR / 1000}s に達すれば猶予に関わらず発火する)")
                if (tChain1 - lastImp <= effStallForLog)
                    reasons.add("停滞が閾値未満(実測${(tChain1 - lastImp) / 1000}s/${effStallForLog / 1000}s)")
                if (reasons.isEmpty()) "" else "・未発火の理由=${reasons.joinToString("＋")}"
            } else ""
            // 探索の後（後処理・追加精製）で改善したなら別項目として出す。探索フェーズの停滞と混ぜない。
            val afterNote = if (wd.lastBestImproveMs.get() > tChain1)
                "・探索後も改善あり(経過${((wd.lastBestImproveMs.get() - startMs) / 1000)}s＝後処理/追加精製)" else ""
            val wallNote = (if (deepRefuted.get() + deepConfirmed.get() > 0) "・1手探索の反証${deepRefuted.get()}回／確認${deepConfirmed.get()}回" else "")
            listOf(MirrorLog(
                level = "I", tag = "Watchdog",
                message = "停滞監視: 最終改善=経過${((lastImp - startMs) / 1000).coerceAtLeast(0)}s・" +
                    "入力超えの最終改善=${if (lastBeatInputAtSearchEnd < 0) "なし" else "経過${((lastBeatInputAtSearchEnd - startMs) / 1000).coerceAtLeast(0)}s"}・" +
                    "探索終了時の停滞${endStallS}s(探索の最終改善から)・実効閾値($kind)・" +
                    "希望衝突の床${wishFloorLogged}=${if (wishReachedEnd) "到達" else "未到達"}(best ${wd.bestHard.get()})・" +
                    "covU床${hardFloor}=${if (wd.bestHard.get() <= hardFloor && nonCovU == 0) "到達" else "未到達"}・" +
                    "CP-SAT の必須の最少=${if (cpsatHardFloorReached.get()) "到達" else "未到達"}・発火=${if (wd.stagnationFired.get()) "あり" else "なし"}" +
                    // [3.375.0] 時刻に加えて反復数も出す（「回していない」のか「回しても改善しない」のかの区別）。
                    "・反復(進捗報告ぶん・目安)=最終改善時${fmtIter(lastImpItersAtSearchEnd)}→" +
                    "探索終了時${fmtIter(itersAtSearchEnd)}（無改善のまま約${fmtIter(itersAtSearchEnd - lastImpItersAtSearchEnd)}転・" +
                    "総量はAdaptivePortfolioの合計iter参照）$blockNote$afterNote$wallNote",
            ))
        }
        val stagnationLog = if (wd.stagnationFired.get()) listOf(MirrorLog(
            level = "I", tag = "EarlyStop",
            message = "停滞検知: 改善が無いため早期終了（予算${seconds}s中 主探索を${(tChain1 - startMs) / 1000}sで停止${if (tChain1 >= searchDeadlineMs - 1_000L) "＝探索の締切と同時で時間の節約なし" else ""}・後処理の終了${(tPost1 - startMs) / 1000}s・" +
                "発火時点の停滞${wd.stagnationDurationMs.get() / 1000}s無改善(探索とCP-SATの両方)" +
                (if (cpsatClockResets.get() > 0) "・CP-SAT が自分の前の解より良くなり停滞の時計を戻した${cpsatClockResets.get()}回(最終 経過${(cpsatImprovedAt.get() - startMs) / 1000}s)" else "") +
                // [3.375.0] 何回転ぶん空回りしたか（時間だけでは実施量が読めない）。
                (if (wd.stagnationIters.get() >= 0)
                    "・発火までに無改善のまま約${fmtIter(wd.stagnationIters.get() - wd.lastBestImproveIters.get())}転(進捗報告ぶん・目安)" else "") +
                "・${if (wd.stagnationByOverride.get()) "段の切替直後の猶予中だが無改善が閾値の${STALL_OVERRIDE_FACTOR}倍を超えたので発火" else "無改善が閾値に達したので発火"}・解は最良を維持）" +
                (if (e0Fired.get()) "（必須の下限に到達＝${if (cpsatHardFloorReached.get()) "CP-SAT の証明" else "希望衝突の床"}${if (wishFloorMode == WishFloorMode.E0B) "・後処理の研磨を省略" else ""}）" else "") +
                // [3.281.0/A] c3n構造壁（証明つき）が短い閾値への移行理由だった場合はそれを明示。
                (if (wd.stagnationWall.get()) "（残る必須=禁止連続はForbiddenDiagが限定した手（1マス・玉突き・隣接日）では崩せないと判定。希望固定=証明相当/それ以外=探索で改善が見つかっていないだけ）" else ""),
        )) else emptyList()
        // [最終番兵/多重防御・3.575.0で強化] 「入力」と最終結果の2点比較だと、途中の段の改善が
        //   後段の悪化で丸ごと失われる（実機ログで確認、経緯: docs/history/3.4xx.md 3.575.0）。
        //   主要な段を全部候補にし [pickBestStage] で最良を選ぶ。
        //   [#41] 手動固定を崩した段は候補から外す（入力は入口で固定に合わせてあるので必ず残る）。
        val stages = listOf(
            StageCandidate("入力", cappedInput, inputReport),
            StageCandidate("探索", chained.schedule, chained.report),
            StageCandidate("統合", integrated.schedule, integrated.report),
            StageCandidate("後処理", refSched, refReport),
        ) + listOfNotNull(cpsatStage, resolveStage)
        val pinSafeStages = stages.filter { baseProblem.holdsManualPins(it.sched) }
        val pinLog = (stages - pinSafeStages.toSet()).map { MirrorLog(level = "W", tag = "Sentinel",
            message = "${it.label}の盤面が手動固定を崩していたため候補から外しました（多重防御）") } +
            capZeroLogs(state, baseProblem, pinSafeStages)
        val capSafeStages = excludeCapZeroStages(baseProblem, pinSafeStages) +
            clearedCapZeroStages(state, baseProblem, pinSafeStages)
        val extLog = extBanLogs(state, baseProblem, cappedInput, capSafeStages)
        val extSafeStages = excludeExtBanStages(baseProblem, cappedInput, capSafeStages) +
            revertedExtBanStages(state, baseProblem, cappedInput, capSafeStages)
        // 規則 A（希望固定は「希望どおり」か「入力のまま」）を盤面で確かめる。各経路は手ごとに守る＝ここは多重防御（入力は必ず残る）。
        val safeStages = extSafeStages.filter { baseProblem.keepsWishPins(cappedInput, it.sched) }
        val wishLog = (extSafeStages - safeStages.toSet()).map { MirrorLog(level = "W", tag = "Sentinel",
            message = "${it.label}の盤面が希望固定のセルを希望でない値へ変えていたため候補から外しました（多重防御）") }
        // 入力・各段が上限 0 の日に置いて必須を減らした盤面なら、それを残した版も候補に（全部外した版より必須が少ないときだけ）。
        //   日の上限 0 のセルは [keepsExtBan] では禁止に数えるので、救済と同じく拡張希望の禁止だけで検査する（[keepsExtWishBan]）。
        val dayCapKept = (listOfNotNull(HardRepairCore.dayCapKeptBaseline(state, normInput, inputReport)
            ?.let { (s, r) -> StageCandidate("入力（上限0の日を保つ）", s, r) }) +
            dayCapKeptStages(state, baseProblem, pinSafeStages))
            .filter { baseProblem.holdsManualPins(it.sched) && baseProblem.keepsExtWishBan(cappedInput, it.sched) && baseProblem.keepsWishPins(cappedInput, it.sched) }
        val bestStage = pickBestStage(safeStages + dayCapKept)
        // 上限 0 の日を守るせいで残る必須違反は、その日に置いて減らす（必須が減り、回数固定が崩れないときだけ）。
        val tRelief0 = EngineClock.nowMs()
        val relief1 = DayCapHardRelief.apply(state, bestStage.sched, bestStage.report, EngineClock.nowMs() + DAYCAP_RELIEF_MS)
        // 1〜2 セルの手で減らない分は CP-SAT で（必須が減るときだけ。止める操作のあとは走らせない）。
        //   待つ間は 1 秒ごとに、盤面の採点つきで直に知らせる: 背景の実行の画面と通知は採点の無い知らせを捨て、自分で進む時計も持たない（経過と残りが止まって見える）。
        //   監視（[progressWatch]）には通さない＝探索の最良と停滞の判定を動かさない。
        var reliefToldMs = 0L
        val reliefCp = DayCapHardRelief.applyCpsat(state, relief1.schedule, relief1.report, DAYCAP_CPSAT_RELIEF_SEC,
            Runtime.getRuntime().availableProcessors().coerceIn(1, 4), optsR.seed, onWait = {
                val nowMs = EngineClock.nowMs()
                if (nowMs - reliefToldMs >= 1_000L) {
                    reliefToldMs = nowMs
                    onProgress("$DAYCAP_RELIEF_PHASE 最大${DAYCAP_CPSAT_RELIEF_SEC.toLong()}秒", relief1.report, observedIters.get(), nowMs - startMs)
                }
            }) { !isActive }
        // CP-SAT が減らしてもまだ残るなら、その盤面でもう一度 1〜2 セルの手を見る（時間切れの取りこぼしと、残りを止めている回数固定を確かめる）。
        val relief = if (reliefCp.report.hard >= relief1.report.hard) relief1
            else DayCapHardRelief.apply(state, reliefCp.schedule, reliefCp.report, EngineClock.nowMs() + DAYCAP_RELIEF_MS, pinBase = bestStage.sched)
        val tRelief1 = EngineClock.nowMs()
        val finalSched = relief.schedule
        val finalReport = relief.report
        // 所要時間は救済まで含める（終わり方の「使った時間」と同じ終わり）。予算超過は救済の前の枠で見る＝救済は枠の外に置いた段。
        val overBudget = tb.overBudget(tExtra1)
        val timingLog = MirrorLog(
            level = if (overBudget) "W" else "I",
            tag = "TIME",
            message = "総${(tRelief1 - startMs) / 1000.0}s (予算${seconds}s＋後処理${POST_RESERVE_SEC}s＋玉突き${CHAIN_RESERVE_SEC}s${if (overBudget) " 超過" else ""}): " +
                "探索${(tFirst1 - tFirst0) / 1000.0}s + 連鎖${(tChain1 - tFirst1) / 1000.0}s + 解き直し${(tResolve1 - tChain1) / 1000.0}s + 統合${(tIntegration1 - tResolve1) / 1000.0}s + 後処理${(tPost1 - tIntegration1) / 1000.0}s + 追加精製${(tExtra1 - tPost1) / 1000.0}s + 上限0の日の救済${(tRelief1 - tRelief0) / 1000.0}s " +
                "/ workers設定${workers} " +
                (if (opts.algorithm == V6Algorithm.V5) "SAチェーン${workers}本"
                 else "実効仮説${effHypotheses}${if (effHypotheses < plannedHypotheses) "（設定${plannedHypotheses}をコア数まで縮小）" else ""}"),
        )
        val timeSummary = TimeSummary(
            totalMs = tRelief1 - startMs,
            phases = listOf("探索" to tFirst1 - tFirst0, "連鎖" to tChain1 - tFirst1, "解き直し" to tResolve1 - tChain1,
                "統合" to tIntegration1 - tResolve1, "後処理" to tPost1 - tIntegration1, "追加精製" to tExtra1 - tPost1, "上限0の日の救済" to tRelief1 - tRelief0),
            postTop = post.passMs.entries.sortedByDescending { it.value }.take(TIME_POST_TOP_N).filter { it.value >= 1000L }.map { it.key to it.value },
            overBudget = overBudget,
        )
        val reliefLog = listOfNotNull(
            DayCapHardRelief.logLine(state, bestStage.sched, bestStage.report.hard, finalSched, finalReport.hard,
                reliefCp.leastPlaced && relief.placed.isEmpty(), reliefCp.leastHard),
            relief.pinHold?.let { DayCapHardRelief.pinHoldLine(finalReport.hard, it) },
        ).map { MirrorLog(level = "W", tag = "上限0の日", message = it) }
        // [MAGI-021/022] 採否は必須の「件数」で比べる（docs/adoption.md）＝人員不足 1 を解いて禁止連続 1 を作る入れ替わりは件数では見えない。
        //   採否は変えず、入力に無かった必須違反（族・場所）と解消した必須違反をログに出す（画面の変更案の同一性検査と説明を揃える）。
        val identityLog = identitySwapLog(state, inputReport, finalReport)
        // CP-SAT の下限は CP-SAT の定義域（探索と同じ置ける値＋入力の値）の盤面についての値＝外れた盤面（上限 0 の日に置いた最終段など）には
        //   当てはまらないので、根拠に使わない。
        val boundApplies = cpsatSnap != null && CpsatCoRun.inDomain(baseProblem, cappedInput, finalSched)
        val boundSummary = cpsatSnap?.takeIf { it.hardBound >= 0 && boundApplies }?.let { s ->
            BoundSummary(s.hardBound, s.hardProven, s.weightedBound, finalReport.weightedScore,
                CpsatCoRun.gap(finalReport.weightedScore, s.weightedBound).takeIf { finalReport.hard.toLong() == s.hardBound }, cpsatGapHit, capDays = baseProblem.dayCapZero != null)
        }
        val cpsatLog = (cpsatSnap?.let { s -> listOf(MirrorLog(level = "I", tag = "CP-SAT", message = cpsatLogLine(s, boundSummary, cpsatStage, chained.report, outOfDomain = !boundApplies))) } ?: emptyList()) +
            (if (cpsat?.lingered == true) listOf(MirrorLog(level = "W", tag = "CP-SAT", message = "併走の CP-SAT が止める合図から 10 秒で止まらなかった（解放は止まったあと）")) else emptyList()) +
            listOfNotNull(
                if (resolveOut != null && resolveStart != null) MirrorLog(level = "I", tag = "CP-SAT",
                    message = resolveLogLine(resolveOut, resolveThreads, resolveStage, resolveStart, resolveStallHit.get(), (tChain1 - startMs) / 1000))
                else if (resolveOn) MirrorLog(level = "I", tag = "CP-SAT", message = "解き直し: 走らせなかった（" + when {
                    cpsatGapHit -> "ギャップ ${(CPSAT_GAP_STOP * 100).toInt()}% 以下で探索を終えた"
                    resolveLeftSec < 2.0 && resolveGateHeld.get() -> "探索が止まっても併走の CP-SAT が探索の最良の必須の件数に届かなかったので、探索を締切まで続けた"
                    resolveLeftSec < 2.0 -> "探索の締切まで ${"%.1f".format(resolveLeftSec.coerceAtLeast(0.0))} 秒しか残っていなかった"
                    else -> "中止された・または CP-SAT を始められなかった"
                } + "）" + if (resolveStallHit.get()) "。探索は ${CPSAT_RESOLVE_STALL_MS / 1000} 秒改善が無く ${(tChain1 - startMs) / 1000} 秒で終えた" else "") else null,
            )
        // [レビュー修正/3.575.0] 全段が同値（無改善）のときも reduce は最初の候補（入力）を残す＝
        //   label が「後処理」でなくなるが、これは退化ではないので警告しない。実際に refReport（後処理の
        //   最終値）が bestStage より悪いとき（= checkResultWorse が非null）だけ多重防御ログを出す。
        val regression = if (bestStage.label != "後処理") checkResultWorse(bestStage.report, refReport) else null
        // 採用した盤面が後処理の盤面でないのに、後処理より良くて regression が立たない場合（後処理の段が上限0・手動固定で
        //   候補から外れたとき）も、後処理系の行は採用していない盤面の観測。どの段を採ったかを名指しして目印を付ける。
        val staleWithoutRegression = regression == null && bestStage.label != "後処理" &&
            !finalSched.contentDeepEquals(post.schedule)
        val adoptedLog = if (staleWithoutRegression) listOf(MirrorLog(level = "I", tag = "UnifiedCheck",
            message = "採用した勤務表=${bestStage.label}（HARD=${finalReport.hard} 合計=${finalReport.total}）。以降の後処理系の行・違反詳細は採用していない盤面の観測")) else emptyList()
        val sentinelLog = if (regression != null) listOf(
            MirrorLog(
                level = "W", tag = "Sentinel",
                message = "後処理結果が${bestStage.label}より悪化を検知したため${bestStage.label}を採用しました" +
                    "（多重防御）: $regression",
            ),
            // [N3] ログ末尾には棄却盤面(post)の UnifiedCheck/診断行が履歴として残るため、
            //   採用した勤務表の集計を明示して読者の取り違え（例: covU詳細と件数の不一致に見える）を防ぐ。
            MirrorLog(
                level = "I", tag = "UnifiedCheck",
                message = "採用した勤務表の集計: HARD=${finalReport.hard} 合計=${finalReport.total}（直近のUnifiedCheck行・違反詳細は棄却盤面の診断）",
            ),
        ) else emptyList()
        // [ネイティブ加速 Stage2/3] C++フル評価器と Kotlin Evaluator を採用盤面で照合し、結果を診断ログへ。
        //   照合は read-only（採用結果に影響なし）。SA チャンク(Stage3)の使用可否・番兵発火もここで可視化。
        val nativeLog = run {
            // [照合トグル] OFF=純ネイティブ（起動時パリティも含め Kotlin 照合を一切行わない）。native未ロード時は従来どおり。
            val parityOff = NativeBridge.available && NativeGate.userEnabled && !NativeGate.parityCheckEnabled
            if (!parityOff && NativeBridge.available) TuningTelemetry.parityChecks.incrementAndGet()
            val parity = if (parityOff) null else runCatching { NativeEval.parityCheck(baseProblem, finalSched) }.getOrNull()
            // フル評価パリティ不一致もゲートを閉じる（以後の実行で SA チャンクを使わない＝退化）。
            if (parity?.match == false) NativeGate.disable("フル評価パリティ不一致")
            val gate = if (NativeGate.enabled) "" else "／番兵発火→Kotlinへ退化: ${NativeGate.reason}"
            // [表示バグ修正] 有効/無効は usable（番兵×ユーザートグル×ロード）で判定する。旧: enabled（番兵のみ）
            //   参照のため、設定トグル OFF の実行でも「有効」と表示され A/B ログの判読を妨げていた。
            val searchState = when {
                NativeGate.usable && parityOff -> "有効(照合OFF・純ネイティブ)"
                NativeGate.usable -> "有効(SA＋LAHC＋ALNS＋研磨チャンク)"
                !NativeGate.userEnabled -> "無効(設定トグルOFF)"
                else -> "無効"
            }
            MirrorLog(
                level = if (parityOff || parity?.match == false || !NativeGate.enabled) "W" else "I",
                tag = "NativeBridge",
                message = when {
                    parityOff -> "ネイティブ加速: Kotlin照合OFF＝純ネイティブ（検証/ベンチ用・誤結果の可能性）・ネイティブ探索=$searchState$gate"
                    parity == null -> "ネイティブ加速: 未ロード（Kotlin実行・機能差なし）" + (NativeBridge.loadError?.let { "・理由: $it" } ?: "")
                    parity.match -> "ネイティブ加速: C++評価器パリティ一致 (hard=${parity.kotlinHard} soft=${parity.kotlinSoft} / C++ ${parity.nativeUs}µs vs Kotlin ${parity.kotlinUs}µs=単発・JNI往復込みの参考値)・ネイティブ探索=$searchState$gate"
                    // [3.358.0/外部レポート起因] 旧文言は両方の値を並べるだけで、読者は
                    //   「ソースの乖離」と「.so が古い」を区別できなかった（実際そのレポートは
                    //   soft の差 113 から weekly の定義差を推定していたが、当時の main は既に一致していた）。
                    //   3.357.0 で言語跨ぎパリティが CI に入ったので、ソースが揃っていれば残る原因は
                    //   ビルドの取り残し＝差分と次の一手まで書く。
                    else -> "ネイティブ加速: パリティ不一致のためネイティブ経路は使いません " +
                        "(C++ hard=${parity.nativeHard}/soft=${parity.nativeSoft} ≠ Kotlin hard=${parity.kotlinHard}/soft=${parity.kotlinSoft}" +
                        "・差 hard=${parity.nativeHard - parity.kotlinHard} soft=${parity.nativeSoft - parity.kotlinSoft}" +
                        (if (parity.familyDiffs.isEmpty()) "" else "・族のずれ ${parity.familyDiffs.take(5).joinToString("、")}") + ")" +
                        "／CIは言語跨ぎパリティ(golden実データ)を検証済み＝ソースが揃っていれば .so が古い可能性が高い（再ビルドを試す）$gate"
                },
            )
        }
        // [3.356.0/ユーザー指示「オプションを減らせるようにログ強化する」] 詳細設定の調整トグル6つが
        //   その実行で実際に何をしたかを1行で開示する。数回まわして毎回「観測なし」なら消してよい、と
        //   利用者が判断できる材料にする（旧: 崩し範囲・立て直し方は実行の痕跡が一切出なかった）。
        val tuningLog = MirrorLog(level = "I", tag = "設定の効き", message = TuningTelemetry.summary(
            nativeOn = NativeGate.usable,
            parityOn = NativeBridge.available && NativeGate.userEnabled && NativeGate.parityCheckEnabled,
            softPolishOn = softPolish,
            combineExhaustPairs = postParams.combineExhaustPairs,
            aptFairSoftTolerance = postParams.aptFairSoftTolerance,
            countChainPolish = postParams.countChainEnabled,
            wideC3nBreakDays = postParams.wideC3nBreakDays,
        ))
        // [3.694.0] 容認採用の中身（族・件数・合計・必須・容認量・差）を最大 5 行。件数は上の 6% 許容の行と同じ源（G4）。
        val toleratedLogs = TuningTelemetry.toleratedLines(TuningTelemetry.aptFairToleranceUsed.get()).map { MirrorLog(level = "I", tag = "容認採用", message = it) }
        // [3.288.0/ログ強化=状態軸] 「本当に改善可能な制約が残るか」を最終盤面で1行に集約。
        //   残った族を ①構造的な壁（もう直せない: 構造的covU下限・証明済みc3n壁）
        //   ②まだ狙える（追えば減る見込み）に仕分ける。旧: 族別件数(UnifiedCheck/違反詳細)は出るが
        //   「どれを追う価値があるか」の判定はコード推論頼みだった。実行ごと1行のみ＝スパムなし。read-only。
        val residualLog = run {
            val bd = finalReport.breakdown
            val infeasLearned = chained.infeasibleFamilies   // [3.335.0] この実行の返り値から
            // 壁は最終盤面を改めて診断する（約 20 ms）。探索中の判定（同じ参照で結んだもの）とは別の根拠。
            val c3nWall = wd.bestNonCovUAllC3n.get() && wallProof.diagnoseBoard(finalSched.map { it.toList() })
            val walls = ArrayList<String>()
            val open = ArrayList<String>()
            // CP-SAT が必須の最少を証明し、採用盤面がその件数なら、重みは下限より下がらない＝ほかの族を変えずに減らせる量の上限が出る。
            val roomToBound = boundSummary?.takeIf { it.hardProven && it.weightedBound >= 0 && finalReport.hard.toLong() == it.hardBound }
                ?.let { (finalReport.weightedScore - it.weightedBound).coerceAtLeast(0.0) }
            fun openItem(key: String, n: Int): String {
                val w = ObjectiveWeights.of(key)
                val cap = if (roomToBound == null || w <= 0.0) null else kotlin.math.floor(roomToBound / w).toInt()
                return if (cap != null && cap < n) "$key ${n}件(${key}だけで減らすなら多くて${cap}件)" else "$key ${n}件"
            }
            // [3.375.0/実機ログ起因] 構造床は**族ループより先に**計算する。旧実装は床を後から walls へ
            //   足すだけで **open 側から差し引いていなかった**ため、同じ1行が
            //   「もう直せない: weekly のうち57件 ／ まだ狙える: … weekly 159件」と出て
            //   57+159=216 > 全体159 という自己矛盾になっていた（`weekly内訳` 行は正しく
            //   159 = 床57 + 減らせる102 と出しており、この行だけが食い違っていた）。
            val weeklyNow = bd["weekly"] ?: 0
            val weeklyWall = if (weeklyNow <= 0) 0 else minOf(weeklyNow, runCatching {
                val pw = cachedProblem(state); val cw = countMatrix(pw, finalSched)
                var f = 0
                for (i in 0 until pw.S) for (k in 0 until pw.K) f += weeklyFloorOfCount(cw[i][k])
                f
            }.getOrDefault(0))
            val personalFloor = runCatching { V6SanityPort.structuralPersonalFloor(cachedProblem(state)) }.getOrDefault(0)
            val aptHighNow = (bd["apt"] ?: 0) + (bd["high"] ?: 0)
            // apt+high の床は**2族の和**に対して立つ（片方だけには割り振れない）ので、床が立つときは
            //   open 側もまとめて "apt+high" の1項目として残りを出す。
            val personalWall = if (personalFloor > 0 && aptHighNow > 0) minOf(personalFloor, aptHighNow) else 0
            // [3.377.0/実機ログ起因] covU の構造判定が `hardFloor`（有資格者数ベースの静的下限）だけを
            //   見ており、実データでいちばん多い「担当者は足りるが**いまの希望・禁止連続では埋められない**」枠を
            //   丸ごと「まだ狙える」へ入れていた。同じログの `CoverageDiag` が
            //   「充足可能2枠（うち2枠は いまの希望のままでは不能）＝この希望・担当のままでは人員不足は
            //   減りません」と出し、設定ミス診断(検査9=ConstraintMus)が同じ2日を「証明つき」で名指ししているのに、
            //   **この1行だけが「covU 2件＝まだ狙える」と食い違っていた**（3.375.0 で直した weekly の
            //   二重計上と同型の、床を open から差し引かない/そもそも床を持たない誤り）。
            //   判定は `CoverageDiagnosis`（3.344.0 の `blockedNow`＝空き番なし・玉突き連鎖も `findCovUChain` で
            //   不成立を実証）を**単一ソース**として読む（ここで再実装すると必ずドリフトする）。
            //   read-only＝探索・採否・早期終了には一切配線しない（3.361.0 で「早期終了は keep-best-safe でない」と
            //   実測して却下した判断はそのまま維持する）。
            val covUNow = bd["covU"] ?: 0
            val covUFloor = if (hardFloor > 0 && covUNow in 1..hardFloor) covUNow else 0
            val covUDiag = if (covUNow <= 0) null else runCatching {
                V6PortAnalyzer.diagnoseCoverage(state, finalSched, finalReport, includeSurplus = false)
            }.getOrNull()
            val covUBlocked = covUDiag?.let { covUBlockedAmount(it) } ?: 0
            val covUSearchMiss = covUDiag?.shortfalls?.filter { it.verdict == CoverageVerdict.FIXABLE && it.blockedNow && it.searchMiss }?.sumOf { it.miss } ?: 0
            val covUWall = covUStructuralWall(covUNow, hardFloor, covUBlocked)
            // 希望どうしの衝突（希望を1件取り消すまで c3n/c3w か pref が必ず残る）。族別に open から差し引く。
            val selfConflict = runCatching { V6SanityPort.wishConflictHard(cachedProblem(state), finalSched) }.getOrDefault(emptyMap())
            // [3.653.0] 手動固定のセルにある拡張希望の違反は、最適化器が変えない＝もう直せない側（仕様: 自動では外さない）。
            val extPinned = runCatching {
                val p = cachedProblem(state)
                (0 until p.S).sumOf { i -> (0 until p.T).count { j -> p.pin[i][j] >= 0 && p.extWishBanned(i, j, finalSched[i][j]) } }
            }.getOrDefault(0)
            // 回避の並び（c3mn）が希望だけでできている窓も、希望を取り消すまで残る（要調整）。
            val avoidSelf = runCatching { V6SanityPort.wishAvoidSoft(cachedProblem(state), finalSched) }.getOrDefault(0)
            // 期間の制約（c1）のうち、固定のセルを変えない限り足りない窓（希望を調整するまで残る）。
            val c1Wall = minOf(bd["c1"] ?: 0, runCatching { V6SanityPort.wishC1Floor(cachedProblem(state), finalSched) }.getOrDefault(0))
            // 人員過剰（covO）のうち、希望の人数だけで日の上限人数を超える分（希望を調整するまで残る）。
            val covOWall = minOf(bd["covO"] ?: 0, runCatching { V6SanityPort.wishCovOExcess(cachedProblem(state)).values.sumOf { it.second } }.getOrDefault(0))
            // 個人の上限（high）のうち、希望の固定だけで上限を超える回数（希望を調整するまで残る）。
            val highWall = minOf(bd["high"] ?: 0, runCatching { V6SanityPort.wishHighFloor(cachedProblem(state), finalSched) }.getOrDefault(0))
            var avoidShown = 0
            val selfConflictShown = ArrayList<Pair<String, Int>>()
            for (key in MirrorKeys.all) {
                val n0 = bd[key] ?: 0
                if (n0 <= 0) continue
                if (personalWall > 0 && (key == "apt" || key == "high")) continue   // 下でまとめて出す
                val structural = when {
                    key == "c3n" && c3nWall -> "証明済みの壁"
                    else -> null
                }
                val self = minOf(n0, selfConflict[key] ?: 0)
                if (self > 0) selfConflictShown.add(key to self)
                // 希望どうしの衝突は壁より先に名指しする（直し方＝希望を1件取り消す、が分かる方を優先）。
                if (structural != null) { if (n0 - self > 0) walls.add("$key ${n0 - self}件($structural)"); continue }
                if (key == "c3mn") avoidShown = minOf(n0, avoidSelf)
                val n = when (key) {
                    "weekly" -> n0 - weeklyWall
                    "covU" -> n0 - covUWall
                    "extWish" -> n0 - minOf(n0, extPinned)
                    "c3mn" -> n0 - avoidShown
                    "c1" -> n0 - c1Wall
                    "high" -> n0 - highWall
                    "covO" -> n0 - covOWall
                    else -> n0
                } - self
                if (n > 0) open.add(openItem(key, n))
            }
            if (selfConflictShown.isNotEmpty()) walls.add("希望と禁止の衝突 ${selfConflictShown.sumOf { it.second }}件(" +
                selfConflictShown.joinToString("・") { "${it.first} ${it.second}" } + "＝希望を1件取り消すまで解消しない)")
            if (avoidShown > 0) walls.add("希望どうしの回避の並び c3mn ${avoidShown}件(希望を1件取り消すまで解消しない)")
            if (covUWall > 0) {
                // 床が全部を覆うときだけ従来どおり「構造的下限」（供給不足）と名乗る。それ以外は
                //   「担当者は居るが いまの希望では動かせない」＝データ側で希望を1件調整すれば動きうる、を明示。
                val why = if (covUFloor >= covUNow) "構造的下限" else covUWallWhy(covUWall, covUSearchMiss)
                walls.add("covU ${covUWall}件($why)")
            }
            // [3.354.0/実機ログ起因] apt と high は「個人の担当構成」から下限が立つ。実機ログでは
            //   apt=30 のうち19件が桒澤美幸のB4（他シフトの上限合計11回では31日を埋めきれず B4 が最低20回
            //   ＝目標1との差19）で、旧実装はこれを丸ごと「まだ狙える」に入れて誤解を招いていた。
            //   個人上限は SOFT なので apt 単独の下限とは言えないが、上限を破った分は high に移るだけなので
            //   **apt+high の和**には真の下限が立つ（structuralPersonalFloor の KDoc 参照）。
            // [3.355.0] weekly も同型: 回数が7の倍数でないぶんは配置では消せない（`weeklyFloorOfCount`）。
            //   実データ3件の実測では 40〜56%（golden 73/183・real 126/226・user 106/214）が床＝追っても減らない。
            if (weeklyWall > 0) walls.add("weekly のうち${weeklyWall}件(回数が7の倍数でない＝配置では消せない)")
            if (extPinned > 0) walls.add("extWish のうち${extPinned}件(手動固定のセル＝自動では変えない)")
            if (covOWall > 0) walls.add("covO のうち${covOWall}件(希望の人数だけで日の上限人数を超える＝希望か上限を調整するまで解消しない)")
            if (highWall > 0 && personalWall <= 0) walls.add("high のうち${highWall}件(希望の固定だけで個人の上限を超える＝希望か上限を調整するまで解消しない)")
            if (c1Wall > 0) walls.add("c1 のうち${c1Wall}件(窓の中が希望・固定で埋まり足りない＝希望を調整するまで解消しない)")
            if (personalWall > 0) {
                walls.add("apt+high のうち${personalWall}件(個人の担当構成＝データ側)")
                val rest = aptHighNow - personalWall
                if (rest > 0) open.add("apt+high ${rest}件")
            }
            val wallTxt = if (walls.isEmpty()) "なし" else walls.joinToString(" / ")
            val openTxt = if (open.isEmpty()) "なし＝これ以上は追っても減りません" else open.joinToString(" / ") +
                (roomToBound?.let { "（重みはあと${it.toLong()}点しか下がらない＝CP-SAT の下限）" } ?: "")
            // 採用盤面の必須を「希望どうしのぶつかり（希望を1件取り消すまで消えない）」と「それ以外」に分ける（表示・計測用）。
            val hardWishFloor = V6SanityPort.wishConflictHardShare(selfConflict, bd, finalReport.hard)
            listOf(MirrorLog(
                level = "I", tag = "残存分析",
                message = "もう直せない: $wallTxt ／ まだ狙える: $openTxt" +
                    // HF63 の推定は探索中の履歴（解除済みも含む）で、最終盤面がいま直せないことの根拠ではない。
                    (if (infeasLearned.isEmpty()) "" else " ／ 探索中に充足困難と推定した履歴: ${infeasLearned.sorted().joinToString(",")}") +
                    (relief.pinHold?.let { " ／ 回数固定をゆるめれば必須 ${finalReport.hard}→${it.hardIf}（「上限0の日」の行）" } ?: ""),
            ), MirrorLog(
                level = "I", tag = "必須内訳",
                message = "必須 ${finalReport.hard}件 = 希望どうしのぶつかり ${hardWishFloor}件 + それ以外 ${finalReport.hard - hardWishFloor}件",
            )) + listOf(runCatching {
                // [#50 P1] 重みを使わない比べ方の鍵を並べて出すだけ（採否には使わない）。失敗しても理由を残す（MAGI-005: 旧は無言で欠落）。
                MirrorLog(level = "I", tag = "段の鍵", message = TierObjective.logLine(TierObjective.key(cachedProblem(state), finalSched, finalReport)))
            }.getOrElse { e -> MirrorLog(level = "W", tag = "段の鍵", message = "段の鍵を出せませんでした（${e.javaClass.simpleName}: ${e.message?.take(120)}）。採否には影響しません") })
        }
        // [3.387.0/3.388.0] 並行アクセスの実レースは実機でしか確かめられない、と記録してきた項目の
        //   唯一の実測点。`publishLiveBest` の CAS が再試行した回数＝別スレッドと同時に publish が
        //   起きた回数。0 のときは出さない（毎回出すとログが太るだけで、意味があるのは非ゼロのとき）。
        val contentionLog = OptimizerRuntime.liveBestContentionCount().let { n ->
            if (n <= 0) emptyList()
            else listOf(
                MirrorLog(
                    level = "W",
                    tag = "LiveBestContention",
                    // [3.388.0/外部レビュー] 主張を観測の範囲へ戻す。この数は **CAS の再試行回数**＝
                    //   「複数ワーカーが同時に途中最良を publish した回数」であって、3.385.0 が直した
                    //   特定の交錯（CAS に勝った側が盤面コピーの途中で止まる）そのものを数えてはいない。
                    //   非ゼロは必要条件であって十分条件ではない、と書く（3.324.0/3.263.0 の規律）。
                    message = "途中最良の同時publish: ${n}回（複数ワーカーが同時に最良を更新した回数。" +
                        "3.385.0 で直した競合が成立しうる条件が実機で揃っている＝0 なら揃っていない）",
                ),
            )
        }
        // [3.378.0/実機ログ起因・デバッグ用] **段をまたいだスコアの収支を1行で追えるようにする**。
        //   旧: 各段が自分の before→after を別々の行で出すだけで、しかも母集団が繋がっていなかった
        //   （実機ログ: AdaptivePortfolio「採用 total=307」→ EliteIntegration「307->307」→
        //   SoftPolishVerify「**299**->299」→ C1JointLNS「**295**->295」→ PersonalJointLNS「295->294」。
        //   307→299 と 299→295 がどの段で起きたのか1行も無く、時間だけの POST 行と突き合わせても追えない）。
        //   ここで各段の**採用値**を同じ物差しで並べる。keep-best は hard→weightedScore→total の順なので
        //   **重みも出す**＝「total は同じなのに採用された」（EliteIntegration 採用=1 で total 307→307）が
        //   矛盾でなく weighted の改善だと読めるようにする。read-only・全ての値は既に各段が持つ report から。
        val ledgerLog = run {
            data class Stage(val name: String, val r: ViolationReport)
            val stages = listOf(
                Stage("入力", inputReport),
                Stage("探索", chained.report),
                Stage("統合", integrated.report),
                Stage("後処理", post.report),
                Stage("追加精製", refReport),
                Stage(if (bestStage.label == "後処理") "採用" else "採用(=${bestStage.label})", finalReport),
            )
            val sb = StringBuilder("スコア収支（各段の採用値・必須/合計/重み）: ")
            var prev: ViolationReport? = null
            val idle = ArrayList<String>()
            for ((idx, st) in stages.withIndex()) {
                if (idx > 0) sb.append(" → ")
                val w = st.r.weightedScore
                sb.append("${st.name} ${st.r.hard}/${st.r.total}/w${w.toLong()}")
                val p = prev
                if (p != null) {
                    val dt = st.r.total - p.total
                    val dw = w - p.weightedScore
                    if (dt == 0 && kotlin.math.abs(dw) < 0.5) {
                        sb.append("(±0)"); idle.add(st.name)
                    } else {
                        sb.append("(合計${if (dt > 0) "+$dt" else "$dt"}")
                        if (kotlin.math.abs(dw) >= 0.5) sb.append("・重み${if (dw > 0) "+" else ""}${dw.toLong()}")
                        sb.append(")")
                    }
                }
                prev = st.r
            }
            // 「時間を使ったのに1点も動かなかった段」を名指しする（どこを削れるかの判断材料）。
            // [3.379.0/レビュー] **探索も対象に入れる**。旧: 統合/後処理/追加精製しか写像しておらず、
            //   いちばん時間を食う探索（実測 golden 20s 中 12.0s）が `(±0)` でも名前が出なかった。
            val ms = mapOf(
                "探索" to (tChain1 - tFirst0),
                "解き直し" to (tResolve1 - tChain1), "統合" to (tIntegration1 - tResolve1), "後処理" to (tPost1 - tIntegration1),
                "追加精製" to (tExtra1 - tPost1),
            )
            val wasted = idle.mapNotNull { n -> ms[n]?.takeIf { it >= 1_000 }?.let { "$n${it / 1000}s" } }
            if (wasted.isNotEmpty()) sb.append(" ／ 変化なしに費やした段: ${wasted.joinToString("・")}")
            listOf(MirrorLog(level = "I", tag = "スコア収支", message = sb.toString()))
        }
        // post.report.logs = [HF80/67/66/70 logs + POST timing + UnifiedViolationChecker logs]。
        // post.logs は post.report.logs の部分集合なので両方足すと重複する → post.report.logs のみ使う。
        // [UX調査] sentinelLog（1文）だけでは後続の個々の行まで読者が覚えていられない（history参照）。
        val postReportLogs = annotateStaleLogsIfRegressed(post.report.logs, regression ?: if (staleWithoutRegression) "" else null)
        // 終わり方の要約（画面の説明用）。種別は [stopKindOf]。採否・探索には使わない。ログにも同じ値を 1 行出す＝画面の説明を後から照合できる。
        val stopSummary = run {
            val nonCovU = wd.bestNonCovUHard.get()
            val wishReachedEnd = wd.bestHard.get() == wishFloorLogged && (bestWishReached() || wishReachedOn(chained.schedule, wd.bestHard.get()))
            // 発火しても探索が締切まで走った（発火が締切の直前で、離脱の確認窓のあいだに締切が来た）なら時間は節約されていない＝締切どおりの終わり方。
            // 解き直しが停滞で打ち切られて締切より早く終えたときも、停滞で早めに終えた（通常の停滞）として数える（旧: DEADLINE と出ていた）。
            val resolveStalledEarly = resolveOut != null && CpsatResolve.stalledOut && tResolve1 < searchDeadlineMs - 1_000L
            // ギャップが 1% 以下になって探索を終えた回も早く終えた回。必須は証明済みの最少と同じ件数（[cpsatGapReached]）＝説明は証明の床。
            val gapEnded = cpsatGapHit && tChain1 < searchDeadlineMs - 1_000L
            val fired = (wd.stagnationFired.get() && tChain1 < searchDeadlineMs - 1_000L) || resolveStalledEarly || gapEnded
            // 壁で止まったときだけ最終盤面を診断する（約 20 ms）。残存分析の `wallProof.diagnoseBoard` とは別＝そちらは変えない。
            fun wallCertified() = runCatching { V6PortAnalyzer.diagnoseForbiddenRuns(state, finalSched).allBlockedCertified }.getOrDefault(false)
            val kind = stopKindOf(fired, reliefCut = finalReport.hard < bestStage.report.hard,
                floorProven = gapEnded || (config.floorShortStall && cpsatHardFloorReached.get()),
                covUFloor = config.floorShortStall && wd.bestHard.get() <= hardFloor && nonCovU == 0,
                wishFloor = wishReachedEnd, wall = wd.stagnationWall.get() && wd.bestNonCovUAllC3n.get(), wallCertified = ::wallCertified)
            StopSummary(
                earlyStop = fired,
                kind = kind,
                usedSec = ((EngineClock.nowMs() - startMs) / 1000).toInt(),
                budgetSec = seconds,
                stalledSec = ((tChain1 - lastImpAtSearchEnd).coerceAtLeast(0L) / 1000).toInt(),
                remainingHard = finalReport.hard,
                provenHard = cpsatSnap?.hardBound?.toInt()?.takeIf { kind == StopKind.HARD_FLOOR_PROVEN },
                pinHold = relief.pinHold, capDays = baseProblem.dayCapZero != null,
            )
        }
        val stopLog = listOf(MirrorLog(level = "I", tag = "StopSummary",
            message = "終わり方: ${stopSummary.kind}（早期終了=${if (!stopSummary.earlyStop) "なし" else if (cpsatGapHit) "あり・ギャップ ${(CPSAT_GAP_STOP * 100).toInt()}% 以下" else "あり・停滞"}）・使用${stopSummary.usedSec}s／予算${stopSummary.budgetSec}s" +
                "・探索終了時の無改善${stopSummary.stalledSec}s・必須${stopSummary.remainingHard}件" + (stopSummary.provenHard?.let { "（上限 0 の日に置かない範囲の最少 ${it}件を証明）" } ?: "")))
        val logs = listOf(timingLog, budgetPlanLog, nativeLog, tuningLog) + toleratedLogs + cappedLog + pinLog + extLog + wishLog + identityLog + reliefLog + cpsatLog + adoptedLog + sentinelLog + integrationLog + seesawLog + cohortLog + extraLog + watchdogLog + contentionLog + ledgerLog + residualLog + stagnationLog + stopLog + gate.logs + first.phaseLogs + (if (chained !== first) chained.phaseLogs else emptyList()) + postReportLogs
        // [3.327.0/外部レビュー High1] `post` の診断（C1頭打ち・回数固定の却下記録）は **post.schedule を
        //   観測した結果**。ところが finalSched はこのあと ExtraRefine で差し替わる（refSched）か、
        //   最終番兵で入力へ戻る（cappedInput）ことがある。そのまま渡すと「いま表示している勤務表の理由」
        //   として**別の盤面の観測**を見せてしまう（3.324.0 で ViewModel 側の keep-best 分岐は塞いだが、
        //   エンジン内部のこの2経路が残っていた）。盤面が一致するときだけ診断を通す。
        //   ログ（post.report.logs）は「その実行で何が起きたか」の記録なので落とさない。
        val postForResult = post.takeIf { finalSched.contentDeepEquals(it.schedule) }
        // [3.491.0/外部レビュー第7弾] 停止は**必ず例外で**返す（呼出側の ViewModel は CancellationException で
        //   「直前の勤務表を保持」へ分岐する）。各段は `!isActive` を締切と同列の「止まる条件」にしているため
        //   ここまでは keep-best の盤面を持って来られるが、外側の `withContext(Dispatchers.Default)` が完了時に
        //   親のキャンセルを見て自分で投げるので、実効上は元から例外で返っていた（StopSemanticsTest の変異検証で
        //   確認）。この1行は契約を読める場所に明示する保険＝挙動は不変。実在した非対称は Windows 版だった。
        ensureActive()
        // 交換の候補はシーソーの時点の本命と比べて選んだ＝最終の本命（追加精製・最終番兵の後）と比べ直し、必須が違うか優越されるものは外す。
        val finalTradeoffs = seesawTradeoffs.filter { t -> SeesawRelink.isTradeoff(finalReport, UnifiedViolationChecker.check(state, t)) }
        ActionResult(finalSched, finalReport.copy(logs = logs), "optimize:${label.tech}", busy, logs, postForResult,
            // 交換の候補を先に、空いた枠（最大 3）を探索の他の案で埋める（旧: 候補が 1 件でもあると他の案を全部置き換えていた）。
            alternatives = if (finalTradeoffs.isEmpty()) chained.alternatives
                else (finalTradeoffs + chained.alternatives).filter { !it.contentDeepEquals(finalSched) }.distinctBy { BoardKey(it) }.take(SeesawRelink.MAX_TRADEOFFS),
            capZero = capZero, stop = stopSummary, bound = boundSummary, time = timeSummary,
            pinBlocks = listOfNotNull(postForResult?.pinBlocks, relief.pinBlocks).takeIf { it.isNotEmpty() }?.let { all -> PinBlockAttribution().apply { all.forEach { merge(it) } } })
    }

    /**
     * [3.377.0] 「もう直せない covU」の量。`CoverageDiagnosis` を単一ソースとして読む
     * （INFEASIBLE=データ上充足不可／`blockedNow`=空き番なし・玉突き連鎖も `findCovUChain` で不成立を実証）。
     * 単位は `breakdown["covU"]` と同じ**不足人数の合計**（枠数ではない）。
     */
    internal fun covUBlockedAmount(diag: CoverageDiagnosis): Int =
        diag.shortfalls.filter { it.verdict == CoverageVerdict.INFEASIBLE || it.blockedNow }.sumOf { it.miss }

    /**
     * [3.377.0] 残存 covU のうち「もう直せない」ぶん。
     *
     * 旧実装は `hardFloor`（有資格者数ベースの静的下限）しか見ておらず、実データでいちばん多い
     * 「担当者は足りるが**いまの希望・禁止連続では埋められない**」枠を丸ごと「まだ狙える」へ入れていた。
     * 供給不足（floor）と いま埋められない（blocked）の**どちらか大きいほう**を壁として扱う
     * （blocked は verdict=INFEASIBLE も含むので通常は floor を包含する。両方0なら壁なし＝従来どおり全部 open）。
     */
    /** [3.692.0] 残存分析の covU 壁の理由。「実証済み」は証明つきの枠（充足不可・候補なし）だけ＝限定探索の不発（searchMiss）は「試した入れ替えでは埋まらなかった」。 */
    internal fun covUWallWhy(wall: Int, searchMissAmount: Int): String {
        val miss = minOf(wall, searchMissAmount.coerceAtLeast(0))
        val proven = wall - miss
        return when {
            miss == 0 -> "いまの希望・担当・上限のままでは埋められないと実証済み"
            proven == 0 -> "試した入れ替えでは埋まらなかった"
            else -> "実証済み${proven}件・試した入れ替えでは埋まらなかった${miss}件"
        }
    }

    internal fun covUStructuralWall(covUNow: Int, hardFloor: Int, blockedMiss: Int): Int {
        if (covUNow <= 0) return 0
        val floorPart = if (hardFloor > 0 && covUNow <= hardFloor) covUNow else 0
        return minOf(covUNow, maxOf(floorPart, blockedMiss.coerceAtLeast(0)))
    }

    /** [3.375.0] 反復数を読める形に（例: 54476513 → 5,447万）。停滞ログで桁を一目で掴むため。 */
    internal fun fmtIter(n: Long): String = when {
        n < 0 -> "?"
        n < 10_000 -> "${n}回"
        n < 100_000_000 -> "%,d万回".format(n / 10_000)
        else -> "%,d億回".format(n / 100_000_000)
    }

    /** [3.575.0] 最終番兵が比較する「パイプラインの主要な段」の1つ（入力/探索/統合/後処理）。
     *  [sched] は必ずその段が実際に持つ盤面（[3.513.0]の教訓＝「入力」段は正規化前の生入力ではなく
     *  `cappedInput`＝`inputReport`と同じ基準の盤面を渡すこと）。 */
    internal data class StageCandidate(val label: String, val sched: Array<IntArray>, val report: ViolationReport)

    /** 個人上限 0 のセル（[isCapZeroCell]）を含む段を外す。入力（先頭＝入口で外し済み）は必ず残す。 */
    internal fun excludeCapZeroStages(p: Problem, stages: List<StageCandidate>): List<StageCandidate> =
        stages.filterIndexed { idx, st -> idx == 0 || p.capZeroCells(st.sched).isEmpty() }

    /** 上限0のセルを含む段（入力以外）から、入口と同じ手順（[HardRepairCore.clearCappedCells]）でそのセルを外した盤面を作る。
     *  探索が上限0のセルを抱えたまま進むと全段が [excludeCapZeroStages] で外れ、入口の盤面へ戻って探索の成果を丸ごと失う。
     *  これを候補に足すだけなので選ばれる結果は悪化しない。外し切れない盤面・手動固定を崩す盤面は足さない。 */
    internal fun clearedCapZeroStages(
        state: MagiState, p: Problem, stages: List<StageCandidate>,
    ): List<StageCandidate> =
        stages.drop(1).filter { p.capZeroCells(it.sched).isNotEmpty() }.mapNotNull { st ->
            val cleared = HardRepairCore.clearCappedCells(state, st.sched).first
            if (p.capZeroCells(cleared).isNotEmpty() || !p.holdsManualPins(cleared)) null
            else StageCandidate("${st.label}（上限0を外す）", cleared,
                UnifiedViolationChecker.check(state, cleared))
        }

    /** 上限 0 のセルを含む段（入力以外）ごとに、日の上限 0 のセルだけ残した盤面（[HardRepairCore.dayCapKeptBaseline]）を、
     *  全部外した盤面より必須が少ないときだけ候補に足す。外した盤面を土台に [DayCapHardRelief] が同じセルを置き直すと、土台が
     *  探索の段に偏り後処理の良い盤面を取りこぼしていた（sept2026: 後処理 w21,773 でなく探索 w24,718 を採用）。入力は呼び出し側の
     *  dayCapKept が扱う。手動固定・拡張希望の禁止（日の上限 0 は除く）・希望固定の検査は呼び出し側。 */
    internal fun dayCapKeptStages(
        state: MagiState, p: Problem, stages: List<StageCandidate>,
    ): List<StageCandidate> =
        stages.drop(1).filter { p.capZeroCells(it.sched).isNotEmpty() }.mapNotNull { st ->
            val cleared = HardRepairCore.clearCappedCells(state, st.sched).first
            HardRepairCore.dayCapKeptBaseline(state, st.sched, UnifiedViolationChecker.check(state, cleared))
                ?.takeIf { (s, _) -> p.holdsManualPins(s) }
                ?.let { (s, r) -> StageCandidate("${st.label}（上限0の日を保つ）", s, r) }
        }

    /** [excludeCapZeroStages] で外した段ごとの W ログ（違反セルは先頭 5 件）。 */
    internal fun capZeroLogs(state: MagiState, p: Problem, stages: List<StageCandidate>): List<MirrorLog> =
        stages.drop(1).mapNotNull { st ->
            val cells = p.capZeroCells(st.sched)
            if (cells.isEmpty()) null else MirrorLog(level = "W", tag = "Sentinel",
                message = "${st.label}の盤面に上限0の勤務が${cells.size}件あったため、外した盤面を候補にしました（多重防御）: " +
                    cells.take(5).joinToString("、") { (i, j) ->
                        "${state.staff.getOrNull(i)?.name ?: i}/${j + 1}日目/${state.shifts.getOrNull(st.sched[i][j])?.kigou ?: st.sched[i][j]}"
                    })
        }

    /** 拡張希望の禁止を入力から新しく置いた段を外す。入力（先頭）は必ず残す。 */
    internal fun excludeExtBanStages(p: Problem, input: Array<IntArray>, stages: List<StageCandidate>): List<StageCandidate> =
        stages.filterIndexed { idx, st -> idx == 0 || p.keepsExtBan(input, st.sched) }

    /** 禁止を新しく置いた段（入力以外）から、そのセルを入力の値へ戻した盤面を作る。候補に足すだけなので選ばれる結果は悪化しない。 */
    internal fun revertedExtBanStages(
        state: MagiState, p: Problem, input: Array<IntArray>, stages: List<StageCandidate>,
    ): List<StageCandidate> =
        stages.drop(1).mapNotNull { st ->
            val cells = p.extBanNewCells(input, st.sched)
            if (cells.isEmpty()) return@mapNotNull null
            val back = st.sched.copy2D()
            for ((i, j) in cells) back[i][j] = input[i][j]
            if (!p.keepsExtBan(input, back) || !p.holdsManualPins(back) || p.capZeroCells(back).isNotEmpty()) null
            else StageCandidate("${st.label}（拡張希望の禁止を戻す）", back,
                UnifiedViolationChecker.check(state, back))
        }

    /** [excludeExtBanStages] で外した段ごとの W ログ（候補生成の漏れの目印。セルは先頭 5 件）。 */
    internal fun extBanLogs(state: MagiState, p: Problem, input: Array<IntArray>, stages: List<StageCandidate>): List<MirrorLog> =
        stages.drop(1).mapNotNull { st ->
            val cells = p.extBanNewCells(input, st.sched)
            if (cells.isEmpty()) null else MirrorLog(level = "W", tag = "Sentinel",
                message = "${st.label}の盤面に拡張希望の禁止が${cells.size}件新しく置かれていたため、戻した盤面を候補にしました（多重防御）: " +
                    cells.take(5).joinToString("、") { (i, j) ->
                        "${state.staff.getOrNull(i)?.name ?: i}/${j + 1}日目/${state.shifts.getOrNull(st.sched[i][j])?.kigou ?: st.sched[i][j]}"
                    })
        }

    /** 入力に無かった必須違反（族・場所）と解消した必須違反の 1 行。新しく生まれたものが無ければ空。 */
    /** CP-SAT の結果の 1 行（下限・証明・ギャップ・CP-SAT の最良と探索の最良の比較）。 */
    internal fun cpsatLogLine(s: CpsatCoRun.Snapshot, b: BoundSummary?, stage: StageCandidate?, searchBest: ViolationReport, outOfDomain: Boolean = false): String {
        val hard = "必須の下限 ${s.hardBound}" + if (s.hardProven) "（最少と証明）" else "（未証明）"
        val weight = if (s.weightedBound >= 0) "重みの下限 ${s.weightedBound}（fair 込み）" else "重みの下限なし"
        val gap = when {
            outOfDomain -> "ギャップ —（採用した勤務表は下限を出した範囲の外＝上限 0 の日に置いたなど。比べない）"
            else -> b?.gap?.let { "採用した勤務表とのギャップ ${"%.1f".format(it * 100)}%" } ?: "ギャップ —（必須の件数が下限と違う）"
        }
        val own = stage?.let { "CP-SAT の最良 必須${it.report.hard}・重み${it.report.weightedScore.toLong()}（探索の最良 必須${searchBest.hard}・重み${searchBest.weightedScore.toLong()}" +
            (if (betterReport(it.report, searchBest)) "より良い＝統合の起点に採用）" else "）") } ?: "CP-SAT の解なし"
        return "$hard・$weight・$gap・$own" + if (b?.stoppedByGap == true) "・ギャップ ${(CPSAT_GAP_STOP * 100).toInt()}% 以下で探索を早く終えた" else ""
    }

    internal fun resolveLogLine(o: CpsatResolve.Outcome, threads: Int, stage: StageCandidate?, start: StageCandidate, byStall: Boolean, searchEndSec: Long): String {
        val why = if (byStall) "探索が ${CPSAT_RESOLVE_STALL_MS / 1000} 秒改善しなかったので ${searchEndSec} 秒で探索を終え、" else "探索が ${searchEndSec} 秒で終わったあと、"
        val head = "解き直し: $why${start.label}の最良（必須${start.report.hard}・重み${start.report.weightedScore.toLong()}）の一部を " +
            "${"%.1f".format(o.wallMs / 1000.0)} 秒・${threads} 本で解き直した。部分 ${o.parts} 個のうち ${o.accepted} 個で改善（最適まで解けた ${o.optimal} 個）"
        val tail = when {
            o.accepted == 0L -> "・改善なし"
            stage == null -> "・盤面が固定を崩していたため不採用"
            betterReport(stage.report, start.report) -> "・必須${start.report.hard}→${stage.report.hard}・重み${start.report.weightedScore.toLong()}→${stage.report.weightedScore.toLong()}"
            else -> "・チェッカーの採点では開始の盤面より良くならず不採用（解き直し後 重み${stage.report.weightedScore.toLong()}）"
        }
        return head + tail + if (CpsatResolve.stalledOut) "・最良が ${CpsatResolve.lastStallStopMs / 1000} 秒更新されなかったので解き直しを打ち切った（停滞とみなす長さ）" else ""
    }

    internal fun identitySwapLog(state: MagiState, input: ViolationReport, final: ViolationReport): List<MirrorLog> {
        val born = ViolationIdentity.newHard(input, final)
        if (born.isEmpty()) return emptyList()
        val gone = ViolationIdentity.keys(input, hardOnly = true) - ViolationIdentity.keys(final, hardOnly = true)
        fun fam(ks: Set<ViolationKey>) = ks.groupingBy { it.family }.eachCount().entries.joinToString("・") { (f, n) -> "${FixApplyGate.famLabel(f)}$n" }
        fun where(k: ViolationKey) = when (k.space) {
            ViolationKey.Space.CELL -> "${state.staff.getOrNull(k.a)?.name ?: k.a} ${dayLabel(state.startDate, k.b)}"
            ViolationKey.Space.NEED -> "${state.shifts.getOrNull(k.a)?.kigou ?: k.a} ${dayLabel(state.startDate, k.b)}"
            ViolationKey.Space.COUNT -> "${state.staff.getOrNull(k.a)?.name ?: k.a}/${state.shifts.getOrNull(k.b)?.kigou ?: k.b}"
        }
        return listOf(MirrorLog(level = "W", tag = "必須の入れ替わり",
            message = "入力に無かった必須違反 ${born.size}件（${fam(born)}）・入力の必須で解消 ${gone.size}件" +
                (if (gone.isEmpty()) "" else "（${fam(gone)}）") + "。必須の件数は ${input.hard}→${final.hard}（採否は件数で比べる）。" +
                "例: " + born.take(3).joinToString("、") { "${FixApplyGate.famLabel(it.family)} ${where(it)}" }))
    }

    /** [3.575.0] [reportComparator] で候補中の最良を選ぶ（同値なら早い段を残す）。 */
    internal fun pickBestStage(candidates: List<StageCandidate>): StageCandidate =
        candidates.reduce { a, b -> if (betterReport(b.report, a.report)) b else a }

    fun checkResultWorse(before: ViolationReport?, after: ViolationReport): String? {
        if (before == null) return null
        // [3.287.0 keep-best統一] 判定順を hard→weightedScore→total へ（betterReport と同順）。
        //   旧: total が第2キーで、weighted改善・total悪化の正当な結果（重い族を直し軽い族を差し出す取引）まで
        //   「違反総数が悪化」として入力へ復帰させ得た。weighted を第2キーに昇格し、total は weighted 非改善時のみ判定。
        //   [監査修正の維持] hard>= ガード（HARD改善結果を誤って悪化判定しない）は両clauseで維持。
        return when {
            after.hard > before.hard -> "HARDが悪化しました: ${before.hard} -> ${after.hard}"
            after.hard >= before.hard && after.weightedScore > before.weightedScore -> "重み付きスコアが悪化しました: ${before.weightedScore.toLong()} -> ${after.weightedScore.toLong()}"
            after.hard >= before.hard && after.weightedScore >= before.weightedScore && after.total > before.total -> "違反総数が悪化しました: ${before.total} -> ${after.total}"
            else -> null
        }
    }
}
