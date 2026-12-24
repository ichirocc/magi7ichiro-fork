package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 上限 0 の日を守るせいで残る必須違反を、その日に置いて減らす最終段（3.727.95、2026-11-17 利用者「上限0のせいで必須違反」は不具合）。
 * 最適化器は上限 0 の日に置かない（[Problem.dayCapBanned]）が、それで禁止の並び・人員不足が避けられなくなる盤面がある
 * （実機ログ: 休の上限 0 が 12/29〜31 に続き、古泉さんの Dﾃ→B4 が残った）。上限 0 の日のセルを 1 つその値へ変える手と、
 * そのセルの元の値を同じ日の別の職員へ渡す手を試し、**必須の件数が減るときだけ**採る（上限 0 の日の人員過剰は SOFT のまま数える）。
 * 回数固定（下限＝上限）は必須より優先する（3.727.170、利用者「回数の固定を優先で」）: 救済の前より目標から離れる手は採らず、[Result.pinHold] で知らせる。
 *
 * [applyCpsat]（3.727.158）: 上の 1〜2 セルの手で減らない盤面を CP-SAT で解く。実データ 2027-01 は必須 4 が「上限 0 の日に置かない」範囲の
 * 最少で、上限 0 の日に 1 つ置くと 3（4 セルの組み替え）・2 つ置くと 2（11 セル）＝1 手では届かない。必須の件数 → 上限 0 の日に置く数 →
 * 入力から変えるセルの数、の順に最小にする（`magi_cpsat::dayCapRelief`）。ほかの違反は見ない＝このあと [CpsatResolve.polish] が磨き直す。
 * どの段も回数固定（下限＝上限）を入力より目標から離さない。CP-SAT の無いビルド（JVM のテスト・C#）では何もしない。
 */
object DayCapHardRelief {
    /** [leastHard]・[leastPlaced]＝CP-SAT が「必須はこれより減らない」「置く数が最少」を証明した（時間切れ・CP-SAT の無いビルドでは false）。
     *  [pinHold]・[pinBlocks]＝返す盤面から必須を減らせるのに、回数固定が崩れるので採らなかった手（[apply] だけが入れる。必須がいちばん減る 1 つと、固定ごとの数）。 */
    class Result(
        val schedule: Array<IntArray>, val report: ViolationReport, val placed: List<Triple<Int, Int, Int>>, val leastPlaced: Boolean = false, val leastHard: Boolean = false,
        val pinHold: PinHold? = null, val pinBlocks: PinBlockAttribution? = null,
    )

    /** 回数固定を優先して採らなかった手: [place]（「名前 12/30(水)=休」、同じ日の別の職員も変えるなら「・」で続ける）と置けば必須は [hardIf] 件まで減るが、
     *  [pins] の回数が固定から離れる。 */
    data class PinHold(val hardIf: Int, val place: String, val pins: List<PinNeed>)

    /** [name]（「名前さんの休」）は [fixed] 回に固定。[PinHold.place] の手では [needed] 回になる。 */
    data class PinNeed(val staff: Int, val shift: Int, val name: String, val fixed: Int, val needed: Int)

    /** 1〜2 セルの手。回数固定は [pinBase]（救済の前の盤面）より目標から離さない＝CP-SAT のあとでもう一度呼ぶときも同じ基準で比べる。 */
    fun apply(
        state: MagiState, schedule: Array<IntArray>, report: ViolationReport, deadlineMs: Long,
        pinBase: Array<IntArray> = schedule, now: () -> Long = { EngineClock.nowMs() },
    ): Result {
        val p = cachedProblem(state)
        val caps = p.dayCapZero
        if (report.hard <= 0 || caps == null) return Result(schedule, report, emptyList())
        var cur = schedule.copy2D()
        var best = report
        val placed = ArrayList<Triple<Int, Int, Int>>()
        // いまの盤面から始めた 1 巡の記録（手を採ると盤面が変わるので捨てる）。
        var hold: PinHold? = null; var blocks = PinBlockAttribution()
        fun free(i: Int, j: Int) = !p.wishLocked(i, j) && !p.pinned(i, j)
        while (best.hard > 0 && now() < deadlineMs) {
            var pick: Pair<Array<IntArray>, ViolationReport>? = null
            var pickCell: Triple<Int, Int, Int>? = null
            for (j in 0 until p.T) for (i in 0 until p.S) {
                if (now() >= deadlineMs || !free(i, j)) continue
                val old = cur[i][j]
                for (k in p.allowedShiftsForStaff(i)) {
                    if (k == old || !caps[j * p.K + k] || p.extWishBanned(i, j, k)) continue
                    val tries = ArrayList<Array<IntArray>>()
                    tries += cur.copy2D().also { it[i][j] = k }
                    for (i2 in 0 until p.S) {
                        if (i2 == i || !free(i2, j) || cur[i2][j] == old || !p.mayPlaceAt(i2, j, old)) continue
                        tries += cur.copy2D().also { it[i][j] = k; it[i2][j] = old }
                    }
                    for (cand in tries) {
                        val r = UnifiedViolationChecker.check(state, cand)
                        if (r.hard >= best.hard) continue
                        if (exactPinRegression(p, pinBase, cand)) {
                            blocks.record(p, pinBase, cand)
                            val pins = exactPinOffenders(p, pinBase, cand)
                            val h = hold
                            if (h == null || r.hard < h.hardIf || (r.hard == h.hardIf && pins.size < h.pins.size)) {
                                val moved = listOf(Triple(i, j, k)) + (0 until p.S).filter { it != i && cand[it][j] != cur[it][j] }.map { Triple(it, j, cand[it][j]) }
                                hold = PinHold(r.hard, moved.joinToString("・") { cellText(state, it) }, pins.map { (s, x) -> pinNeed(state, p, s, x, cand) })
                            }
                        } else if (pick == null || betterReport(r, pick.second)) { pick = cand to r; pickCell = Triple(i, j, k) }
                    }
                }
            }
            val got = pick ?: break
            cur = got.first; best = got.second; placed += pickCell!!
            hold = null; blocks = PinBlockAttribution()
        }
        return Result(cur, best, placed, pinHold = hold, pinBlocks = blocks.takeIf { !it.isEmpty })
    }

    /** 上限 0 の日に在る勤務のうち、必須違反を増やさずに外せるものを 1 つずつ別のシフトへ変える（いちばん良い手から。回数固定は離さない）。
     *  元の表を使うときに、必須違反を防ぐ分だけを残すため（2026-12-25 利用者「必須違反を防ぐ分だけにする」）。 */
    fun trim(state: MagiState, schedule: Array<IntArray>, report: ViolationReport): Pair<Array<IntArray>, ViolationReport> {
        val p = cachedProblem(state)
        var cur = schedule.copy2D()
        var rep = report
        while (true) {
            var pick: Pair<Array<IntArray>, ViolationReport>? = null
            for ((i, j) in p.capZeroCells(cur)) {
                if (!p.dayCapBanned(i, j, cur[i][j])) continue
                for (k in p.allowedShiftsForStaff(i)) {
                    if (!p.mayPlaceAt(i, j, k)) continue
                    val cand = cur.copy2D().also { it[i][j] = k }
                    val r = UnifiedViolationChecker.check(state, cand)
                    if (r.hard > rep.hard || exactPinRegression(p, schedule, cand)) continue
                    if (pick == null || betterReport(r, pick.second)) pick = cand to r
                }
            }
            val got = pick ?: return cur to rep
            cur = got.first; rep = got.second
        }
    }

    /** 救済で必須が減る盤面か（[apply] を 1 秒・[applyCpsat] を 4 秒まで試すだけ。盤面は変えない）。 */
    fun lowers(state: MagiState, schedule: Array<IntArray>, report: ViolationReport, seed: Long, shouldStop: () -> Boolean): Boolean {
        if (report.hard <= 0 || cachedProblem(state).dayCapZero == null) return false
        return apply(state, schedule, report, EngineClock.nowMs() + 1_000L).report.hard < report.hard ||
            applyCpsat(state, schedule, report, 6.0, Runtime.getRuntime().availableProcessors().coerceIn(1, 4), seed, shouldStop = shouldStop).report.hard < report.hard
    }

    private fun cellText(state: MagiState, cell: Triple<Int, Int, Int>) =
        "${state.staff.getOrNull(cell.first)?.name ?: cell.first} ${dayLabel(state.startDate, cell.second)}=${state.shifts.getOrNull(cell.third)?.kigou ?: cell.third}"

    private fun pinNeed(state: MagiState, p: Problem, i: Int, k: Int, cand: Array<IntArray>) =
        PinNeed(i, k, "${state.staff.getOrNull(i)?.name ?: i}さんの${state.shifts.getOrNull(k)?.kigou ?: k}", p.rangeLo[i][k], cand[i].count { it == k })

    /** 回数固定を優先して必須を残した 1 行。 */
    fun pinHoldLine(hard: Int, h: PinHold): String =
        "回数固定（下限＝上限）を優先して置かなかった: ${h.place} なら必須 $hard→${h.hardIf} だが、" +
            h.pins.joinToString("・") { "${it.name}が ${it.needed}回（固定 ${it.fixed}回）" } + "になる。必須を減らすなら、この固定をゆるめる"

    /**
     * 救済の 1 行（必須が減らなければ null）。置いたセルは救済の前 [before] と最後 [after] の盤面の差から拾う＝1〜2 セルの手で置いたセルを
     * 続く CP-SAT が動かしても、最後の勤務表と合う。上限 0 の日に新しく置かずに減ったときも、減った事実と変えたセルの数を出す。
     * 救済の前から上限 0 の日に在るセル（前の回の救済・あとから上限 0 にした日）は数だけ添える。逃げ先の無い日（[Problem.dayCapBanned] が偽）も
     * 置いたことに変わりはない＝上限 0 の表 [Problem.dayCapZero] で見る（希望・手動固定でそうなるセルは除く）。
     */
    fun logLine(state: MagiState, before: Array<IntArray>, hardBefore: Int, after: Array<IntArray>, hardAfter: Int, leastPlaced: Boolean = true, leastHard: Boolean = true): String? {
        if (hardAfter >= hardBefore) return null
        val p = cachedProblem(state)
        var changed = 0; var already = 0; val placed = ArrayList<Triple<Int, Int, Int>>()
        for (i in 0 until p.S) for (j in 0 until p.T) {
            val k = after[i][j]; val moved = k != before[i][j]
            if (moved) changed++
            if (k !in 0 until p.K || p.dayCapZero?.get(j * p.K + k) != true || p.wish[i][j] == k || p.pin[i][j] == k) continue
            if (moved) placed += Triple(i, j, k) else already++
        }
        val tail = "（必須 $hardBefore→$hardAfter・変えたセル $changed${if (already > 0) "・前から上限 0 の日に在るセル $already" else ""}"
        fun unsure(what: List<String>) = if (what.isEmpty()) "" else "。${what.joinToString("も")}${if (what.size > 1) "も" else "は"}最少とは限らない"
        val hard = if (leastHard) emptyList() else listOf("必須")
        return if (placed.isEmpty()) "必須違反を減らした。上限 0 の日に新しく置いたセルは無い$tail${unsure(hard)}）"
        else "必須違反を避けるため、上限 0 の日に置いた: " + placed.joinToString("、") { cellText(state, it) } + "$tail。上限 0 の日の人員過剰として数える${unsure(if (leastPlaced) hard else hard + "置いた数")}）"
    }

    /** CP-SAT の救済。必須が減り、手動固定・希望固定・拡張希望の禁止・回数固定を守る盤面だけ採る（[Result.placed] は上限 0 の日に新しく置いたセル）。
     *  [onWait] は解いている間 200 ms ごとに呼ぶ（画面・通知の経過時間を進めるため）。 */
    fun applyCpsat(
        state: MagiState, schedule: Array<IntArray>, report: ViolationReport, maxSeconds: Double, workers: Int, seed: Long,
        onWait: () -> Unit = {}, shouldStop: () -> Boolean = { false },
    ): Result {
        val none = Result(schedule, report, emptyList())
        val p = cachedProblem(state)
        if (report.hard <= 0 || p.dayCapZero == null || maxSeconds < 1.0 || shouldStop() || !CpsatBridge.available) return none
        val problemHandle = runCatching { NativeEval.createHandle(p) }.getOrDefault(0L)
        if (problemHandle == 0L) return none
        val job = CpsatBridge.nativeCpsatCreate(problemHandle)
        if (job == 0L) { NativeBridge.nativeDestroyProblem(problemHandle); return none }
        try {
            var out: IntArray? = null
            val flat = NativeEval.flatten(schedule)
            val thread = Thread({ out = runCatching {
                CpsatBridge.nativeCpsatDayCapRelief(job, flat, report.hard.toLong(), maxSeconds, workers, seed)
            }.getOrNull() }, "magi-cpsat-relief").also { it.isDaemon = true; it.start() }
            while (thread.isAlive) {
                // 知らせの失敗でここを抜けない（解いている最中の job を finally が壊す）。
                if (shouldStop()) CpsatBridge.nativeCpsatStop(job) else runCatching(onWait)
                thread.join(200L)
            }
            val r = out ?: return none
            if (r[0] < 0) return Result(schedule, report, emptyList(), leastHard = r[2] and 1 != 0)
            if (r.size != 4 + p.S * p.T) return none
            val cand = NativeEval.unflatten(r.copyOfRange(4, r.size), p.S, p.T)
            if (!p.holdsManualPins(cand) || !p.keepsWishPins(schedule, cand) || !p.keepsExtWishBan(schedule, cand) ||
                exactPinRegression(p, schedule, cand)) return none
            val rep = UnifiedViolationChecker.check(state, cand)
            if (rep.hard >= report.hard) return none
            val placed = ArrayList<Triple<Int, Int, Int>>()
            for (i in 0 until p.S) for (j in 0 until p.T) {
                val k = cand[i][j]
                if (k != schedule[i][j] && p.dayCapBanned(i, j, k)) placed += Triple(i, j, k)
            }
            return Result(cand, rep, placed, leastPlaced = r[2] and 2 != 0, leastHard = r[2] and 1 != 0)
        } finally {
            CpsatBridge.nativeCpsatDestroy(job)
            NativeBridge.nativeDestroyProblem(problemHandle)
        }
    }
}
