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
    /** 一部だけ解き直す。戻り値 [iters, accepted, optimal, hard, weighted, startWeighted, wallMillis]。終わるまで戻らない。最良の盤面は [nativeCpsatPoll]。 */
    @JvmStatic external fun nativeCpsatImprove(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long): LongArray
    /** K 人の組の貪欲な解き直し（`magi_cpsat::cohortGreedy`）。戻り値と最良の盤面の読み方は [nativeCpsatImprove] と同じ。 */
    @JvmStatic external fun nativeCpsatCohort(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long, k: Int): LongArray
    /** [nativeCpsatImprove] に (職員, シフト) の回数の固定（S*K、-1 は固定しない）を足したもの。［そろえて組み直す］用。
     *  固定していない (職員, シフト) も、個人の下限・上限からの外れ量を [start] より増やさない（`magi_cpsat::ImproveOptions::keepRangeOut`）。 */
    @JvmStatic external fun nativeCpsatImproveFixedCounts(handle: Long, start: IntArray, maxSeconds: Double, threads: Int, seed: Long, fixCounts: IntArray): LongArray
    /** 戻り値 [version, hard, weighted, weightedBound, hardBound, hardProven]。version が [knownVersion] と違えば [out] に最良の盤面。 */
    @JvmStatic external fun nativeCpsatPoll(handle: Long, knownVersion: Long, out: IntArray): LongArray
    /** 上限 0 の日の救済（`magi_cpsat::dayCapRelief`）。戻り値 [hard, 上限 0 の日に置いた数, 証明（1＝必須が最少・2＝置いた数が最少、の和）, wallMillis, 盤面 S*T]。必須が減らなければ長さ 4（証明の 1 は、もう減らないと分かった印）。終わるまで戻らない。 */
    @JvmStatic external fun nativeCpsatDayCapRelief(handle: Long, input: IntArray, inputHard: Long, maxSeconds: Double, workers: Int, seed: Long): IntArray
    /** 戻り値 [核の数, 各核: minimal, 件数, 件数×(kind, i, j, k, rule)]。[HardCauses.decode] で読む。 */
    @JvmStatic external fun nativeCpsatExplain(
        problemHandle: Long, input: IntArray, maxCores: Int, secondsPerSolve: Double, workers: Int, totalSeconds: Double,
    ): IntArray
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
 * 探索が頭打ちになったあとの解き直し（`magi_cpsat::improve`、`docs/cpsat_formal.md`「解き直し」）。探索の最良の一部（職員数人・数日の窓）だけを
 * 自由にした小さい問題を、[threads] 本が 1 スレッドずつ CP-SAT で解き、エンジンの採点で良くなった盤面だけを採る。
 * 返す盤面は開始の盤面より悪くならない。呼び出し側はチェッカーで採点し直してから使う。
 */
/** 解き直しの進捗を知らせる間隔。 */
const val RESOLVE_TICK_MS = 15_000L

object CpsatResolve {
    /** [board]＝最良の盤面（改善なしなら開始の盤面と同じ内容）、[parts]＝解いた部分の数、[accepted]＝採った数、[optimal]＝最適まで解けた数。 */
    class Outcome(val board: Array<IntArray>, val parts: Long, val accepted: Long, val optimal: Long, val wallMs: Long)

    /** 直前の [run] が `stallStopMs` で止まったか（ログ用）。 */
    @Volatile var stalledOut: Boolean = false
        private set
    /** 直前の [run] に渡した `stallStopMs`（ログ用）。 */
    @Volatile var lastStallStopMs: Long = 0L
        private set

    /** [shouldStop] が真になるか [maxSeconds] が過ぎるまで解き直す。使えないビルド・作れない問題では null。
     *  [onTick] は [RESOLVE_TICK_MS] ごとに、いまの最良（必須の件数・重み付き）で呼ぶ＝画面と操作ログの進捗。 */
    fun run(problem: Problem, start: Array<IntArray>, maxSeconds: Double, threads: Int, seed: Long,
            onTick: ((hard: Long, weighted: Long) -> Unit)? = null, stallStopMs: Long = 0L, sinceMs: Long = EngineClock.nowMs(),
            fixCounts: IntArray? = null, onImproved: ((Array<IntArray>) -> Unit)? = null, cohortK: Int = 0, shouldStop: () -> Boolean): Outcome? {
        if (!CpsatBridge.available || maxSeconds <= 0.0) return null
        val problemHandle = runCatching { NativeEval.createHandle(problem) }.getOrDefault(0L)
        if (problemHandle == 0L) return null
        val job = CpsatBridge.nativeCpsatCreate(problemHandle)
        if (job == 0L) { NativeBridge.nativeDestroyProblem(problemHandle); return null }
        val flat = NativeEval.flatten(start)
        var stats: LongArray? = null
        stalledOut = false
        lastStallStopMs = stallStopMs
        val thread = Thread({ stats = runCatching {
            if (cohortK > 0) CpsatBridge.nativeCpsatCohort(job, flat, maxSeconds, threads, seed, cohortK)
            else if (fixCounts != null) CpsatBridge.nativeCpsatImproveFixedCounts(job, flat, maxSeconds, threads, seed, fixCounts)
            else CpsatBridge.nativeCpsatImprove(job, flat, maxSeconds, threads, seed)
        }.getOrNull() }, "magi-cpsat-resolve")
            .also { it.isDaemon = true; it.start() }
        var nextTick = EngineClock.nowMs() + RESOLVE_TICK_MS
        val noBoard = IntArray(0)
        var lastVersion = 0L   // 作ったばかりの job の版（最良が良くなるたびに増える＝最初の読みで増えていれば改善）
        // 数え始め＝[sinceMs]（呼び出し側は探索の最後の改善の時刻を渡す＝探索と解き直しを通して最後の改善から数える）
        var lastChangeMs = sinceMs
        while (thread.isAlive) {
            if (shouldStop()) CpsatBridge.nativeCpsatStop(job)
            thread.join(200L)
            // [stallStopMs] 最良が更新されない時間がこれを超えたら止める（0 は止めない）。
            if (stallStopMs > 0L && thread.isAlive) {
                val ver = CpsatBridge.nativeCpsatPoll(job, -1L, noBoard).firstOrNull() ?: lastVersion
                val now = EngineClock.nowMs()
                if (ver != lastVersion) {
                    lastVersion = ver; lastChangeMs = now
                    if (onImproved != null) {
                        val b = IntArray(problem.S * problem.T)
                        val pv = CpsatBridge.nativeCpsatPoll(job, -1L, b)
                        if (pv.size >= 2 && pv[1] >= 0) onImproved(NativeEval.unflatten(b, problem.S, problem.T))
                    }
                }
                else if (now - lastChangeMs >= stallStopMs) { stalledOut = true; CpsatBridge.nativeCpsatStop(job) }
            }
            if (onTick != null && thread.isAlive && EngineClock.nowMs() >= nextTick) {
                nextTick += RESOLVE_TICK_MS
                val v = CpsatBridge.nativeCpsatPoll(job, -1L, noBoard)
                if (v.size >= 3 && v[1] >= 0) onTick(v[1], v[2])
            }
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
