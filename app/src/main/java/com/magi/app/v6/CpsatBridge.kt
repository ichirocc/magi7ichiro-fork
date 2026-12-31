package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * CP-SAT（OR-Tools）の JNI 境界（`app/src/main/cpp/magi_cpsat_jni.inc`、設計 `docs/cpsat_formal.md`）。
 * OR-Tools を組み込んだビルドの .so だけが入口を持つ。無いビルド・JVM のテストでは [available]=false で、作成は従来どおり動く。
 */
object CpsatBridge {
    val available: Boolean by lazy {
        NativeBridge.available && runCatching { nativeCpsatAvailable() }.getOrDefault(false)
    }

    @JvmStatic external fun nativeCpsatAvailable(): Boolean
    @JvmStatic external fun nativeCpsatCreate(problemHandle: Long): Long
    @JvmStatic external fun nativeCpsatDestroy(handle: Long)
    @JvmStatic external fun nativeCpsatStop(handle: Long)
    /** 戻り値 [status, hard, weighted, hardBound, weightedBound, hardProven, wallMillis]。終わるまで戻らない。 */
    @JvmStatic external fun nativeCpsatSolve(handle: Long, hint: IntArray, maxSeconds: Double, workers: Int, seed: Long, hardCap: Long): LongArray
    /** 最終盤面の解き直し（`magi_cpsat::polishBoard`）。戻り値 [iters, accepted, optimal, hard, weighted, startWeighted, wallMillis]。終わるまで戻らない。
     *  最良の盤面は [nativeCpsatPoll]。 */
    @JvmStatic external fun nativeCpsatCohort(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long, k: Int): LongArray
    /** グループ内の回数をそろえる（`magi_cpsat::improve`、戻り値は上と同じだが重みは偏り 1 件を [evenPoints] 点と見た値）。[evenShifts] は K 個で、0 以外がそろえるシフト。
     *  個人の下限・上限からの外れ量は [start] より増やさない（`magi_cpsat::ImproveOptions::keepRangeOut`）。 */
    @JvmStatic external fun nativeCpsatEven(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long, evenPoints: Long, evenShifts: IntArray): LongArray
    /** 目安の回数に近づける（`magi_cpsat::improve`、戻り値は上と同じだが重みは目安の回数との差・個人の合計の 1 件を [points] 点と見た値）。
     *  個人の下限・上限の扱いは [nativeCpsatEven] と同じ。 */
    @JvmStatic external fun nativeCpsatTarget(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long, points: Long): LongArray
    /** [lo]〜[hi] 日（0 始まり、両端を含む）×全員だけを 1 回解く（`magi_cpsat::solveDays`、戻り値は上と同じ）。 */
    @JvmStatic external fun nativeCpsatDays(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long, lo: Int, hi: Int): LongArray
    /** 戻り値 [version, hard, weighted, weightedBound, hardBound, hardProven]。version が [knownVersion] と違えば [out] に最良の盤面。 */
    @JvmStatic external fun nativeCpsatPoll(handle: Long, knownVersion: Long, out: IntArray): LongArray
    /** 上限 0 の日の救済（`magi_cpsat::dayCapRelief`）。戻り値 [hard, 上限 0 の日に置いた数, 証明（1＝必須が最少・2＝置いた数が最少、の和）, wallMillis, 盤面 S*T]。必須が減らなければ長さ 4（証明の 1 は、もう減らないと分かった印）。終わるまで戻らない。 */
    @JvmStatic external fun nativeCpsatDayCapRelief(handle: Long, input: IntArray, inputHard: Long, maxSeconds: Double, workers: Int, seed: Long): IntArray
    /** 指定シフト以外の日の不足日数の最少（`magi_cpsat::freeDayFloor`）。戻り値 [下限, 見つけた最少（-1＝無し）, 必須の件数の上限]。[FreeDayFloor] だけが呼ぶ。 */
    @JvmStatic external fun nativeCpsatFreeDayFloor(handle: Long, board: IntArray, hardCap: Long, fixedCounts: Boolean, seconds: Double, workers: Int): LongArray
    /** 全員がそろう日の規則 [rule] の窓 [win] をそろえる（`magi_cpsat::allHandsWeek`）。戻り値 [状態, 盤面 S*T]。見つからなければ長さ 1。終わるまで戻らない。 */
    @JvmStatic external fun nativeCpsatAllHandsWeek(handle: Long, start: IntArray, rule: Int, win: Int, maxSeconds: Double, workers: Int, seed: Long): IntArray
    /** 職員 [staff] のシフト [shift] が個人の下限・上限から外れた回数を 1 回以上減らす（`magi_cpsat::rangeFix`）。戻り値は上と同じ。 */
    @JvmStatic external fun nativeCpsatRangeFix(handle: Long, start: IntArray, staff: Int, shift: Int, maxSeconds: Double, workers: Int, seed: Long): IntArray
    /** 戻り値 [核の数, 各核: minimal, 件数, 件数×(kind, i, j, k, rule)]。[HardCauses.decode] で読む。 */
    @JvmStatic external fun nativeCpsatExplain(
        problemHandle: Long, input: IntArray, maxCores: Int, secondsPerSolve: Double, workers: Int, totalSeconds: Double,
    ): IntArray
    /** 戻り値 [proven, 段×(必須, 上限 0 の日に置く数, 希望の数, 希望×(i, j, k))]（`magi_cpsat::HardExplainer::wishLadder`）。[HardCauses.decodeLadder] で読む。 */
    @JvmStatic external fun nativeCpsatWishLadder(problemHandle: Long, input: IntArray, workers: Int, seconds: Double): IntArray
}

/**
 * 必須違反の原因（S4、`magi_cpsat::HardExplainer`）。どの核も「この中のどれか 1 件を緩めない限り、必須違反が少なくとも 1 件残る」の証明で、
 * 核どうしは互いに素＝核の数は必須の件数の下限（最適化器と同じく上限 0 の日に置かない前提。最終段 [DayCapHardRelief] がその日に置くと下回り得る）。
 * [Core.minimal] はどの 1 件を外しても証明が成り立たなくなる（それ以上小さくできない）と確かめた核。
 */
object HardCauses {
    enum class Kind { WISH, PIN, NEED, FORBIDDEN_SEQ, OUTSIDE, DAY_CAP }
    /** [staff]・[day]・[shift] は無ければ -1。NEED の [rule] は必要人数、FORBIDDEN_SEQ の [rule] は禁止の並びの行。 */
    data class Cause(val kind: Kind, val staff: Int, val day: Int, val shift: Int, val rule: Int)
    data class Core(val causes: List<Cause>, val minimal: Boolean)

    fun decode(flat: IntArray): List<Core> {
        if (flat.isEmpty() || flat[0] < 0) return emptyList()
        val out = ArrayList<Core>(flat[0])
        var x = 1
        repeat(flat[0]) {
            // JNI の境界: 長さや種類が足りない配列は捨てる（例外で原因の説明ごと落とさない）。
            if (x + 2 > flat.size) return emptyList()
            val minimal = flat[x++] == 1
            val n = flat[x++]
            if (n < 0 || x + 5L * n > flat.size) return emptyList()
            val causes = List(n) {
                val kind = Kind.entries.getOrNull(flat[x]) ?: return emptyList()
                val c = Cause(kind, flat[x + 1], flat[x + 2], flat[x + 3], flat[x + 4]); x += 5; c
            }
            out += Core(causes, minimal)
        }
        return out
    }

    /** 相談する希望の段: [wishes] を外すと必須違反は [hard] 件になる組み方がある（この件数の希望を外して届く最少と証明済み）。
     *  [capDays]＝その組み方が「上限 0 の日」に置く (日, シフト) の数（最終段 [DayCapHardRelief] と同じ扱い）。 */
    data class WishRung(val hard: Int, val capDays: Int, val wishes: List<Cause>)
    /** [rungs] は必須が減る段だけ（先頭は希望を外さないときの最少）。[complete]＝最後の段より減らないことも証明した。 */
    data class WishLadder(val rungs: List<WishRung>, val complete: Boolean)

    /** 読めない配列・段が無い（時間切れ）は null。 */
    fun decodeLadder(flat: IntArray): WishLadder? {
        val rungs = ArrayList<WishRung>()
        var x = 1
        while (x < flat.size) {
            if (x + 3 > flat.size) return null
            val hard = flat[x]; val caps = flat[x + 1]; val n = flat[x + 2]; x += 3
            if (n < 0 || x + 3L * n > flat.size) return null
            rungs += WishRung(hard, caps, List(n) { Cause(Kind.WISH, flat[x], flat[x + 1], flat[x + 2], -1).also { x += 3 } })
        }
        return if (rungs.isEmpty()) null else WishLadder(rungs, flat[0] == 1)
    }

    /** 希望を何件外せば必須違反が何件まで減るか。[board] に残る上限 0 のセルは外してから解く（最適化器はそこへ置かない）。使えないビルドでは null。 */
    fun wishLadder(state: MagiState, board: Array<IntArray>, seconds: Double = 15.0): WishLadder? {
        if (!CpsatBridge.available) return null
        val problem = cachedProblem(state)
        val handle = runCatching { NativeEval.createHandle(problem) }.getOrDefault(0L)
        if (handle == 0L) return null
        try {
            val input = HardRepairCore.clearCappedCells(state, board).first
            return decodeLadder(CpsatBridge.nativeCpsatWishLadder(handle, NativeEval.flatten(input), Runtime.getRuntime().availableProcessors().coerceIn(1, 4), seconds))
        } finally {
            NativeBridge.nativeDestroyProblem(handle)
        }
    }

    /** [board] を入力の値として原因を探す。使えないビルドでは null。 */
    fun explain(problem: Problem, board: Array<IntArray>, maxCores: Int = 10, totalSeconds: Double = 20.0): List<Core>? {
        if (!CpsatBridge.available) return null
        val handle = runCatching { NativeEval.createHandle(problem) }.getOrDefault(0L)
        if (handle == 0L) return null
        try {
            return decode(CpsatBridge.nativeCpsatExplain(handle, NativeEval.flatten(board), maxCores, 5.0, 2, totalSeconds))
        } finally {
            NativeBridge.nativeDestroyProblem(handle)
        }
    }
}

/**
 * 作成と併走する CP-SAT の 1 回分。[start] で別スレッドに解かせ、[poll] で最良と下限を読み、[finish] で止めて結果を返す。
 * 下限 [weightedBound] は fair 込みの下限（fair は実際の値以下で数える）＝チェッカーの weightedScore 以下が常に成り立つ（tools/native/cpsat_bound_check.cpp）。
 */
class CpsatCoRun(private val state: MagiState, private val problem: Problem) {
    data class Snapshot(
        val board: Array<IntArray>?, val hard: Long, val weighted: Long,
        val weightedBound: Long, val hardBound: Long, val hardProven: Boolean,
    )

    private var problemHandle = 0L
    private var job = 0L
    private var thread: Thread? = null
    private var version = -1L
    private val buf = IntArray(problem.S * problem.T)
    @Volatile private var last: Snapshot = Snapshot(null, -1, -1, -1, -1, false)

    /** 解き始める。使えないビルド・作れない問題では false（作成は CP-SAT なしで続ける）。 */
    fun start(hint: Array<IntArray>, maxSeconds: Double, workers: Int, seed: Long): Boolean {
        if (!CpsatBridge.available) return false
        problemHandle = runCatching { NativeEval.createHandle(problem) }.getOrDefault(0L)
        if (problemHandle == 0L) return false
        job = CpsatBridge.nativeCpsatCreate(problemHandle)
        if (job == 0L) { NativeBridge.nativeDestroyProblem(problemHandle); problemHandle = 0L; return false }
        val flat = NativeEval.flatten(hint)
        thread = Thread({ runCatching { CpsatBridge.nativeCpsatSolve(job, flat, maxSeconds, workers, seed, -1L) } }, "magi-cpsat").also {
            it.isDaemon = true; it.start()
        }
        return true
    }

    /** いまの最良と下限（盤面は更新があったときだけ写す）。共有の [buf] を使うので直列化する。 */
    @Synchronized fun poll(): Snapshot {
        if (job == 0L) return last
        val v = CpsatBridge.nativeCpsatPoll(job, version, buf)
        val board = if (v[0] != version && v[1] >= 0) NativeEval.unflatten(buf.copyOf(), problem.S, problem.T) else last.board
        version = v[0]
        last = Snapshot(board, v[1], v[2], v[3], v[4], v[5] == 1L)
        return last
    }

    /** 直前の [finish] で 10 秒待っても止まらず、ハンドルの解放をスレッドの終わりまで後回しにしたか（ログ用）。 */
    @Volatile var lingered: Boolean = false
        private set

    /** 止めて待ち、最後の値を返す。ハンドルは解くスレッドが終わってから必ず解放する（止まり切らなければ後始末のスレッドが待つ）。 */
    @Synchronized fun finish(): Snapshot {
        if (job == 0L) return last
        CpsatBridge.nativeCpsatStop(job)
        thread?.join(10_000L)
        val s = poll()
        val t = thread
        val j = job; val ph = problemHandle
        if (t?.isAlive != true) {
            CpsatBridge.nativeCpsatDestroy(j)
            NativeBridge.nativeDestroyProblem(ph)
        } else {
            lingered = true
            Thread({
                runCatching { t.join() }
                CpsatBridge.nativeCpsatDestroy(j)
                NativeBridge.nativeDestroyProblem(ph)
            }, "magi-cpsat-reaper").also { it.isDaemon = true; it.start() }
        }
        job = 0L; problemHandle = 0L; thread = null
        return s
    }

    companion object {
        /** 盤面が CP-SAT の定義域（`magi_cpsat::Model::makeVars` と同じ規則）にあるか＝下限が当てはまるか。手動固定はその値・希望は希望か
         *  入力 [input] の値・ほかは置ける値か入力の値（どちらも無ければ休）。外れる例: 上限 0 の日に置いた最終段（[DayCapHardRelief]）。 */
        fun inDomain(p: Problem, input: Array<IntArray>, board: Array<IntArray>): Boolean {
            for (i in 0 until p.S) for (j in 0 until p.T) {
                val v = board.getOrNull(i)?.getOrNull(j) ?: return false
                val h = input.getOrNull(i)?.getOrNull(j) ?: -1
                if (p.wishLocked(i, j)) {
                    if (v != p.lockTo(i, j) && (p.pinned(i, j) || v != h || h !in 0 until p.K)) return false
                    continue
                }
                if (v in 0 until p.K && (v == h || p.mayPlaceAt(i, j, v))) continue
                if (h < 0 && v == (p.restIdx ?: -1) && (0 until p.K).none { p.mayPlaceAt(i, j, it) }) continue
                return false
            }
            return true
        }

        /** ギャップ（実際の最良と下限の差の割合）。下限が無ければ null。 */
        fun gap(bestWeighted: Double, bound: Long): Double? =
            if (bound < 0 || bestWeighted <= 0.0) null else ((bestWeighted - bound) / bestWeighted).coerceAtLeast(0.0)
    }
}

/**
 * 盤面の一部だけを自由にした小さい問題を CP-SAT で解いて差し替える解き直し（`docs/cpsat_formal.md`「最終盤面の解き直し」）。使うのは
 * 出来上がった盤面の磨き直し（[polish]。3 人の組と、職員数人×数日の窓＝`magi_cpsat::polishBoard`）と、［グループ内の回数をそろえる］（[Even] つきの [run]＝`magi_cpsat::improve`）・［目安の回数に近づける］（`targetPoints` つきの [run]）。
 * 返す盤面は開始の盤面より悪くならない。呼び出し側はチェッカーで採点し直してから使う。
 */
object CpsatResolve {
    /** [board]＝最良の盤面（改善なしなら開始の盤面と同じ内容）、[parts]＝解いた部分の数、[accepted]＝採った数、[optimal]＝最適まで解けた数。 */
    class Outcome(val board: Array<IntArray>, val parts: Long, val accepted: Long, val optimal: Long, val wallMs: Long)

    /** [polish] の結果。[took]＝新しい盤面を採ったか、[line]＝操作ログの 1 行。 */
    class Polished(val board: Array<IntArray>, val report: ViolationReport, val took: Boolean, val line: String)

    /** 盤面 [board]（採点 [report]）を [capMs] まで解き直し、[adoptable] のときだけ差し替える。[input]＝希望の固定を見る元の盤面。
     *  使えないビルド・2 秒未満・違反なしは null。[onWait] は待つ間 0.2 秒ごとに呼ぶ（進みの知らせ）。 */
    fun polish(
        state: MagiState, problem: Problem, input: Array<IntArray>, board: Array<IntArray>, report: ViolationReport, capMs: Long, seed: Long,
        onWait: () -> Unit = {}, shouldStop: () -> Boolean,
    ): Polished? {
        if (!CpsatBridge.available || capMs < 2_000L || report.total <= 0) return null
        val t0 = EngineClock.nowMs()
        val out = run(problem, board, capMs / 1000.0, Runtime.getRuntime().availableProcessors().coerceIn(1, 4), seed, onWait) {
            EngineClock.nowMs() >= t0 + capMs || shouldStop()
        }
        val cand = out?.takeIf { it.accepted > 0 }?.board
        val candRep = cand?.let { UnifiedViolationChecker.check(state, it) }
        val took = cand != null && candRep != null && adoptable(problem, input, board, report, cand, candRep)
        val line = "解いた部分 ${out?.parts ?: 0}（最適 ${out?.optimal ?: 0}）・採った ${out?.accepted ?: 0}・${EngineClock.nowMs() - t0}ms・" +
            (if (took) "重み ${report.weightedScore.toLong()}→${candRep!!.weightedScore.toLong()}" else "本命のまま") +
            (if (cand != null && candRep != null) "（候補 必須${candRep.hard}・重み${candRep.weightedScore.toLong()}／本命 必須${report.hard}・重み${report.weightedScore.toLong()}" +
                "・固定${problem.holdsManualPins(cand)}・希望${problem.keepsWishPins(input, cand)}・回数固定の後退${exactPinRegression(problem, board, cand)}）" else "")
        return Polished(if (took) cand!! else board, if (took) candRep!! else report, took, line)
    }

    /** 採ってよい盤面か: 採点で良く、手動固定と希望の固定を守り、禁止のセル（拡張希望・上限 0 の日）へ新しく置かず、下限＝上限の回数固定を後退させない。 */
    internal fun adoptable(problem: Problem, input: Array<IntArray>, board: Array<IntArray>, report: ViolationReport,
                           cand: Array<IntArray>, candReport: ViolationReport): Boolean =
        betterReport(candReport, report) && problem.holdsManualPins(cand) && problem.keepsWishPins(input, cand) &&
            problem.keepsExtBan(board, cand) && !exactPinRegression(problem, board, cand)

    /** 偏り（fair）1 件を [points] 点と見て、[shifts]（K 個、0 以外が対象）の回数をそろえる。 */
    class Even(val points: Long, val shifts: IntArray)

    /** [targetPoints] が正なら、目安の回数との差・個人の合計の 1 件をその点と見て解き直す（[TargetCountSolver]）。
     *  [shouldStop] が真になるか [maxSeconds] が過ぎるまで解き直す。使えないビルド・作れない問題では null。 */
    fun run(problem: Problem, start: Array<IntArray>, maxSeconds: Double, threads: Int, seed: Long, onWait: () -> Unit = {},
            even: Even? = null, cohortK: Int = 3, days: IntRange? = null, targetPoints: Long = 0L, shouldStop: () -> Boolean): Outcome? {
        if (!CpsatBridge.available || maxSeconds <= 0.0) return null
        val problemHandle = runCatching { NativeEval.createHandle(problem) }.getOrDefault(0L)
        if (problemHandle == 0L) return null
        val job = CpsatBridge.nativeCpsatCreate(problemHandle)
        if (job == 0L) { NativeBridge.nativeDestroyProblem(problemHandle); return null }
        val flat = NativeEval.flatten(start)
        var stats: LongArray? = null
        val thread = Thread({ stats = runCatching {
            if (even != null) CpsatBridge.nativeCpsatEven(job, flat, maxSeconds, threads, seed, even.points, even.shifts)
            else if (targetPoints > 0L) CpsatBridge.nativeCpsatTarget(job, flat, maxSeconds, threads, seed, targetPoints)
            else if (days != null) CpsatBridge.nativeCpsatDays(job, flat, maxSeconds, threads, seed, days.first, days.last)
            else CpsatBridge.nativeCpsatCohort(job, flat, maxSeconds, threads, seed, cohortK)
        }.getOrNull() }, "magi-cpsat-resolve")
            .also { it.isDaemon = true; it.start() }
        while (thread.isAlive) {
            if (shouldStop()) CpsatBridge.nativeCpsatStop(job)
            runCatching { onWait() }   // 知らせの失敗でここを抜けない（解いている最中の job を残さない）
            thread.join(200L)
        }
        val buf = IntArray(problem.S * problem.T)
        val v = CpsatBridge.nativeCpsatPoll(job, -1L, buf)
        CpsatBridge.nativeCpsatDestroy(job)
        NativeBridge.nativeDestroyProblem(problemHandle)
        val s = stats ?: return null
        if (s.size < 7 || v[1] < 0) return null
        return Outcome(NativeEval.unflatten(buf, problem.S, problem.T), s[0], s[1], s[2], s[6])
    }
}
