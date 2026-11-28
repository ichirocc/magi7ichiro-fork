package com.magi.app.v6

import com.magi.app.model.MagiState
import kotlin.math.max

/**
 * 初期解生成（賢い版）。既存の`GreedyMirrorScheduler`(希望→個人下限→必要人数→残り埋め)は
 * C1(窓の要件)を一切考慮せず後段の研磨任せだった。本スケジューラは「①希望シフト→②C1窓制約→
 * ③日別必要人数→④個人下限→⑤残り埋め」の順で初期解を組み立て、C1を構築段階から考慮する。
 *
 * ②のC1充足は`C1TemporalDp`（既存の月内最適配置DP）を流用したいが、あちらは「対象シフトの
 * 月間回数を厳密保存しつつ限られた移設数で再配置する」ポリッシュ専用（既存回数0=ゼロからの
 * 構築には使えない）。そのため本ファイルに`solveConstructionDp`を新設: 回数保存・移設数上限を
 * 課さず、希望で確定済みの日(forced)だけ固定し、窓ごとの不足量の和(最優先。c1 の件数＝不足のまとまりの 2 乗とは別の式で、和が最小でも 2 乗が最小とは限らない)→対象日数(次点、他制約への
 * 自由度を残すため最小化)の順で最適な対象/非対象の月内配置をビットマスクDPで直接求める。
 *
 * 生成した解はそのまま`currentSchedule`を置き換える下書き。以降の本最適化(SA/ALNS)や後段研磨は
 * 従来どおり別ボタン「勤務表をつくる」が担う（本関数は初期解生成のみ、続けて最適化は行わない）。
 */
object SmartInitialScheduler {
    private data class C1Rule(val days: Int, val minimum: Int)

    /**
     * `solveConstructionDp`の状態数上限（3.596.0 ユーザー指示の数値。実測の根拠は docs/history）。
     * 時間でなく状態数で切るのは、同じ入力・同じseedなら必ず同じ初期解になる決定性を保つため。
     */
    private const val MAX_DP_STATES = 200_000

    /** ③〜⑤で、置くとシフトの間隔（gap）の不足が 1 日増えるごとに足す罰（個人上限超過 1000 より下、回数の偏り 1〜2 より上）。 */
    private const val GAP_PENALTY = 10

    /** ③の前に、間隔の規則があり日ごとの必要人数があるシフトを月全体で先に配る（[dealSpaced]）。既定 **true**（12 月＋full_coverage の 180 秒 12 対で 8 勝 4 敗・必須増 0、3.727.138）。 */
    @Volatile var spacedDeal: Boolean = true

    /**
     * 間隔で配る／詰めて配る（利用者 2026-11-27「シフトの間隔の制約研磨…詰めて配る。間隔で配る。」「初期解生成に反映する」）。
     * 日を順に見て、そのシフト X の必要人数が足りない日ごとに、空いている職員から 1 人ずつ選ぶ:
     * 前日も X でブロックを続けられる人（推奨の並びの X の連続まで＝詰める）を先に、次に前の X のかたまりから
     * 間隔 N 日以上空いた人のうち、翌日がもう休の人→翌日が空きの人の順に、空きの長い人（間隔で配る）。間隔が足りない人・置けない人・上限の人・禁止の並びになる人は選ばない。
     * 選べる人がいなければその枠は③に任せる。
     */
    private fun dealSpaced(p: Problem, schedule: Array<IntArray>, restK: Int): Int {
        var dealt = 0
        val counts = countMatrix(p, schedule)
        val cov = coverage(p, schedule)
        for (g in p.consGap) {
            val x = g.shiftIdx
            if (x !in 0 until p.K || g.days <= 0) continue
            // 詰める長さ＝推奨・必須の並びの先頭に続く X の数の最大（無ければ 1＝続けない）
            var blockMax = 1
            for (c in p.cons3 + p.cons3m) {
                var r = 0
                while (r < c.seq.size && c.seq[r] == x) r++
                if (r > blockMax) blockMax = r
            }
            for (j in 0 until p.T) {
                while (p.covUCell(x, j, cov[j][x]) > 0) {
                    var best = -1; var bestKey = Long.MAX_VALUE
                    for (i in 0 until p.S) {
                        if (schedule[i][j] >= 0 || !p.mayPlace(i, x) || p.extBanned(i, j, x)) continue
                        val hi = p.rangeHi[i][x]
                        if (hi != Int.MAX_VALUE && counts[i][x] >= hi) continue
                        if (p.makesForbiddenRun(schedule, i, j, x)) continue
                        var last = -1
                        for (d in j - 1 downTo 0) if (schedule[i][d] == x) { last = d; break }
                        var next = -1
                        for (d in j + 1 until p.T) if (schedule[i][d] == x) { next = d; break }
                        if (next > j + 1 && next - j < g.days) continue
                        val key: Long = if (last == j - 1) {
                            var run = 0
                            var d = j - 1
                            while (d >= 0 && schedule[i][d] == x) { run++; d-- }
                            if (run >= blockMax) continue
                            0L
                        } else {
                            if (last >= 0 && j - last < g.days) continue
                            val rest = if (last < 0) p.T + 1 else j - last
                            // 翌日がもう休（期間の制約の段・希望で置いた休）の人を先に＝あとで休を足して休の回数・窓とぶつからない
                            val tail = when {
                                j + 1 >= p.T -> 0L
                                schedule[i][j + 1] == restK -> 0L
                                schedule[i][j + 1] < 0 -> 1L
                                else -> 2L
                            }
                            tail * 10_000_000L + 1_000_000L - rest * 1_000L + counts[i][x]
                        }
                        if (key < bestKey) { bestKey = key; best = i }
                    }
                    if (best < 0) break
                    schedule[best][j] = x; counts[best][x]++; cov[j][x]++; dealt++
                }
            }
        }
        return dealt
    }

    /** (i,j) に k を置いたときに増える gap の不足日数（空きセル -1 は k でない扱い＝チェッカーと同じ式）。 */
    private fun gapIncrease(p: Problem, row: IntArray, i: Int, j: Int, k: Int): Int {
        var inc = 0
        for (c in p.consGap) {
            if (c.shiftIdx != k || !p.c1Applies(i, k)) continue
            val before = GapRule.deficit(row, k, c.days)
            val old = row[j]; row[j] = k
            inc += GapRule.deficit(row, k, c.days) - before
            row[j] = old
        }
        return inc
    }

    fun generate(state: MagiState): ScheduleRunResult {
        val t0 = System.nanoTime()
        val p = Problem(state)
        if (p.T <= 0 || p.S <= 0 || p.K <= 0) throw IllegalArgumentException("期間/職員/シフトが不足しています")
        // [3.603.0] 休シフト未設定はここも入口＝ブロックする。
        val restK = restShiftIndex(state) ?: throw IllegalArgumentException("休みシフトが設定されていません")
        // [3.261.0, ユーザー実機報告「初期解生成後にC1違反になる/何度も出来ない」で判明した実バグ修正]
        // 旧実装は既存スケジュールの充足率で「既存表ベース(そのまま保持)/空表ベース(ゼロから構築)」を
        // 切り替えていたが、本関数の呼出元(ボタン)は「初期解を(作り直す)」という常に**ゼロから組み立て
        // 直す**操作である以上、これは有害だった: ①1回目の生成が完了すると盤面は必ず100%充足済みに
        // なり、②次に呼ぶと「既存表ベース」判定でschedule=既存のまま=希望/C1/必要人数/個人下限/残り埋め
        // の全ステップが「空きセルが無い」ため丸ごとno-op（実データで検証: run1=C1充足セル0件・
        // c1=78、run2はrun1と盤面が完全一致=無変化、対照の白紙強制ではC1充足セル57件・c1=31と大幅改善）。
        // 実運用データは最初からschedule欄が埋まっていることも多く、**初回の生成ですらこの穴を踏み得た**。
        // 希望(state.wish)は盤面と独立に保持されるため、常に白紙から組み立てても希望登録は失われない。
        // 呼出元(generateSmartInitial)は実行前に必ずpushUndo()する＝元の盤面へはいつでも復元可能。
        val schedule = Array(p.S) { IntArray(p.T) { -1 } }

        // ① 希望シフト（担当可能な希望のみ直接適用。担当外は据え置き＝後段の診断で案内される）。
        var wishIn = 0
        var wishOut = 0
        for (i in 0 until p.S) for (j in 0 until p.T) {
            if (schedule[i][j] >= 0) continue
            if (p.pinned(i, j)) { schedule[i][j] = p.pin[i][j]; continue }   // [#41] 手動固定が先（希望より強い）。以降の段は空きセルだけ埋める
            val w = p.wish[i][j]
            if (w !in 0 until p.K) continue
            if (p.canDo(i, w)) { schedule[i][j] = w; wishIn++ } else wishOut++
        }

        // ② C1(窓の要件)。対象シフトごとに規則をまとめ、シフトindex順（決定的）に処理する。
        //   同一職員が複数シフトのC1規則を持つ場合、先に処理したシフトの決定が後続シフトの forced を
        //   自然に制約する（空きセルのみ埋めるため、既存の希望/決定済みセルを上書きしない）。
        val rulesByShift = LinkedHashMap<Int, MutableList<C1Rule>>()
        for (c in p.cons1) {
            if (c.shiftIdx !in 0 until p.K || c.day1 <= 0 || c.day2 <= 0) continue
            rulesByShift.getOrPut(c.shiftIdx) { ArrayList() }.add(C1Rule(c.day1, c.day2))
        }
        var c1Filled = 0
        var c1Skipped = 0
        for (x in rulesByShift.keys.sorted()) {
            val rules = rulesByShift.getValue(x)
            for (i in 0 until p.S) {
                if (!p.mayPlace(i, x)) continue
                val forced = IntArray(p.T) { j ->
                    // 拡張希望で x が禁止の空き日は選べない日（0）として渡す
                    when (schedule[i][j]) { -1 -> if (p.extBanned(i, j, x)) 0 else -1; x -> 1; else -> 0 }
                }
                val cap = p.rangeHi[i][x]
                val targetDays = solveConstructionDp(p.T, rules, forced, cap)
                if (targetDays == null) { c1Skipped++; continue }
                for (j in 0 until p.T) {
                    if (targetDays[j] && schedule[i][j] < 0) { schedule[i][j] = x; c1Filled++ }
                }
            }
        }

        // ③ 日別必要人数(need1/need2=covUCellのOR)。不足の大きいシフトから、超過/回数の少ない職員を
        //   優先して埋める（GreedyMirrorSchedulerの充足フィルと同一ロジック）。
        //   [need2単独定義セル見落とし修正] need1のみを見ると、need1未設定・need2のみで需要が定義された
        //   シフトがdemandOrderへ一切追加されず初期解が積極的に埋めない（3.173.0のCoverageDiagnosis修正と
        //   同根、covUCellをsource of truthとして統一）。
        if (spacedDeal && p.consGap.isNotEmpty()) dealSpaced(p, schedule, restK)
        var counts = countMatrix(p, schedule)
        var cov = coverage(p, schedule)
        for (j in 0 until p.T) {
            val demandOrder = ArrayList<Pair<Int, Int>>()
            for (k in 0 until p.K) {
                val deficit = p.covUCell(k, j, cov[j][k])
                if (deficit > 0) demandOrder.add(deficit to k)
            }
            demandOrder.sortWith { a, b ->
                val d = b.first.compareTo(a.first)
                if (d != 0) d else a.second.compareTo(b.second)
            }
            for (pair in demandOrder) {
                val k = pair.second
                while (p.covUCell(k, j, cov[j][k]) > 0) {
                    var bestI = -1
                    var bestPenalty = Int.MAX_VALUE
                    for (i in 0 until p.S) {
                        if (schedule[i][j] >= 0 || !p.mayPlace(i, k) || p.extBanned(i, j, k)) continue
                        val hi = p.rangeHi[i][k]
                        val over = hi != Int.MAX_VALUE && counts[i][k] >= hi
                        // 間隔の不足は同点のときだけの決め手（人員の穴埋めの選び方を変えると後の日の必須が増える）
                        val penalty = ((if (over) 1000 else 0) + counts[i][k] * 2) * 100 + gapIncrease(p, schedule[i], i, j, k) +
                            (if (p.makesForbiddenRun(schedule, i, j, k)) 50 else 0)
                        if (penalty < bestPenalty) { bestPenalty = penalty; bestI = i }
                    }
                    if (bestI < 0) break
                    schedule[bestI][j] = k
                    counts[bestI][k]++
                    cov[j][k]++
                }
            }
        }

        // ④ 個人下限(rangeLo)。
        counts = countMatrix(p, schedule)
        for (i in 0 until p.S) {
            val allowed = p.allowedShiftsForStaff(i)
            val free = ArrayList<Int>()
            for (jj in 0 until p.T) if (schedule[i][jj] < 0) free.add(jj)
            var pos = 0
            for (k in allowed) {
                val lo = p.rangeLo[i][k].takeIf { it != Int.MIN_VALUE } ?: 0
                var need = max(0, lo - counts[i][k])
                while (need > 0 && pos < free.size) {
                    // 拡張希望の禁止の日は飛ばす（禁止が無ければ q == pos で従来どおり）。間隔の不足が増えない日があればそちらを先に
                    var q = pos
                    while (q < free.size && p.extBanned(i, free[q], k)) q++
                    if (q >= free.size) break
                    if (p.consGap.isNotEmpty() && gapIncrease(p, schedule[i], i, free[q], k) > 0) {
                        var r = q + 1
                        while (r < free.size && (p.extBanned(i, free[r], k) || gapIncrease(p, schedule[i], i, free[r], k) > 0 ||
                                p.makesForbiddenRun(schedule, i, free[r], k))) r++
                        if (r < free.size) q = r
                    }
                    if (q != pos) { val t = free[q]; free[q] = free[pos]; free[pos] = t }
                    val j = free[pos++]
                    schedule[i][j] = k
                    counts[i][k]++
                    need--
                }
            }
        }

        // ⑤ 残りの空きセルをペナルティ最小で埋める。
        counts = countMatrix(p, schedule)
        for (i in 0 until p.S) {
            val allowed = p.allowedShiftsForStaff(i)
            for (j in 0 until p.T) {
                if (schedule[i][j] >= 0) continue
                var bestK = restK
                var bestPenalty = Int.MAX_VALUE
                for (k in allowed) {
                    if (p.extBanned(i, j, k)) continue   // 拡張希望の禁止へは置かない（全部禁止なら fallbackShift）
                    val hi = p.rangeHi[i][k]
                    val over = hi != Int.MAX_VALUE && counts[i][k] >= hi
                    var covNow = 0
                    for (ii in 0 until p.S) if (schedule[ii][j] == k) covNow++
                    // [need2単独定義セル見落とし修正] 上のstep③と同根。need1のみでなくcovUCell(OR)で判定。
                    val demandBonus = if (p.covUCell(k, j, covNow) > 0) -100 else 0
                    // [3.345.0] 休は通常のシフト種の一つ＝残り埋めで優先しない（旧: 休だけ -10 のボーナス）。
                    //   実データ3件で hard/covO/covU/low/high/c1 が全て同一＝この優先は実質不活性だった。
                    // 禁止の並び（必須）を作る候補は、間隔の規則の有無に関わらず後回し（3.727.129: 6 データ中 5 件で下書きの必須が減り悪化なし）
                    val penalty = (if (over) 1000 else 0) + counts[i][k] + demandBonus + GAP_PENALTY * gapIncrease(p, schedule[i], i, j, k) +
                        (if (p.makesForbiddenRun(schedule, i, j, k)) 500 else 0)
                    if (penalty < bestPenalty) { bestPenalty = penalty; bestK = k }
                }
                if (bestPenalty == Int.MAX_VALUE) bestK = fallbackShift(p, i, j, restK)
                schedule[i][j] = bestK
                counts[i][bestK]++
            }
        }

        val report = UnifiedViolationChecker.check(state, schedule)
        val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L)
        val log = MirrorLog(
            tag = "SmartInitial",
            message = "初期解生成: HARD=${report.hard} total=${report.total} " +
                "希望seed=${wishIn}件/担当外=${wishOut}件 C1充足セル=${c1Filled}件" +
                (if (c1Skipped > 0) " C1配置を省いた職員×シフト=${c1Skipped}件（状態数上限・希望で上限超過など）" else "") + " (${elapsedMs}ms)",
        )
        return ScheduleRunResult(schedule, report.copy(logs = listOf(log) + report.logs))
    }

    /**
     * [3.262.0, V6SanityPort検査2b-3(個人内壁検知)向け] 個人上限(rangeHi)を無視した場合に、
     * 指定の窓ルール群(同一シフトの複数規則も可)を**同時に**完全充足するには最低何日必要かを、
     * 構築本体(`solveConstructionDp`)自身で計算する。旧2b-3は非重複窓の粗い下界
     * （`day2*floor(T/day1)`）を使っており、スライド窓の真の必要量を過小評価していた
     * （実データ検証: 15日窓4回以上の粗い下界=8だが、実際にDPが0違反へ到達するには9〜11日
     * 必要な職員が複数存在し、粗い下界では「上限8/9で足りている」と誤って見逃していた）。
     * 窓を右端の昇順に見て、不足している窓へ**右端に近い空き日から**足す貪欲。窓制約の係数行列は
     * consecutive-ones＝全単模なので、この貪欲が厳密な最小値を与える（交換論法: 右端へ置く方が
     * 以降の窓を必ず同等以上に覆う）。0違反が原理的に不可能（窓長より多い回数を要求する等）ならnull。
     * 3.596.0 で指数的なDPから置換（経緯と実測は docs/history、厳密性は総当たりオラクル照合で担保）。
     */
    fun minDaysForFullCompliance(t: Int, rules: List<Pair<Int, Int>>): Int? {
        // 旧DPのビットマスク由来の上限を踏襲＝対象外の長期間で診断の挙動を変えない（業務上限は31日）。
        if (t <= 0 || t > 62) return null
        val valid = rules.filter { it.first in 1..t && it.second > 0 }
        if (valid.isEmpty()) return null
        return minDaysWithFixed(t, valid, IntArray(t) { -1 })
    }

    /** [minDaysForFullCompliance] に日ごとの固定を足したもの。[forced]: 1＝すでに x（回数に数える）・0＝x にできない・-1＝自由。
     *  同じ貪欲で厳密（総当たり照合）。固定の日のせいで満たせない窓があれば null。 */
    fun minDaysWithFixed(t: Int, rules: List<Pair<Int, Int>>, forced: IntArray): Int? {
        val chosen = BooleanArray(t) { forced[it] == 1 }
        var used = chosen.count { it }
        for (end in 0 until t) {
            for ((days, minimum) in rules) {
                if (days !in 1..t || minimum <= 0 || end + 1 < days) continue
                val from = end - days + 1
                var cnt = 0
                for (j in from..end) if (chosen[j]) cnt++
                var j = end
                while (cnt < minimum) {
                    while (j >= from && (chosen[j] || forced[j] == 0)) j--
                    if (j < from) return null
                    chosen[j] = true
                    used++
                    cnt++
                }
            }
        }
        return used
    }

    /**
     * 単一シフトxのC1規則群を満たす「対象日か否か」の月内配置を、ゼロからビットマスクDPで
     * 直接求める（`C1TemporalDp`と異なり回数保存・移設数上限は課さない＝構築専用）。
     *
     * @param forced[day] 1=希望等で既にx確定・0=希望等で既に他シフト確定(選べない)・-1=自由。
     * @param maxCount 対象日数の上限（`staffRange`の個人上限=rangeHi。未設定はInt.MAX_VALUE）。
     *   C1充足のためだけに個人上限を超えて割り当てない（high超過は初期解では作らず、探索の採否に任せる）。
     *   forced済み(希望由来)の対象日もこの上限に含める＝希望だけで既に上限超過なら
     *   (=既存の別問題)これ以上は増やさずnullで安全側に諦める。
     * @return 目的= まず窓ごとの不足量の和（c1 の件数と同じ）を最小化、次に対象日数を最小化（他制約(③④⑤)への自由度を残す）、
     *   同点は対象日のビット列の小さい方で一意に選ぶ（決定的）。
     */
    private fun solveConstructionDp(
        t: Int,
        rules: List<C1Rule>,
        forced: IntArray,
        maxCount: Int = Int.MAX_VALUE,
    ): BooleanArray? {
        if (t <= 0 || t > 62 || forced.size != t) return null
        val validRules = rules.filter { it.days in 1..t && it.minimum > 0 }
        if (validRules.isEmpty()) return null
        val maxWindow = validRules.maxOf { it.days }
        if (maxWindow >= 62) return null
        val keepBits = (maxWindow - 1).coerceAtLeast(0)
        val keepMask = if (keepBits == 0) 0L else (1L shl keepBits) - 1L
        // t以上のcapは実質無制限（対象日はt日を超えられない）＝既存の無制限挙動と完全に同値。
        val capBound = if (maxCount >= t) t else maxCount.coerceAtLeast(0)

        data class Rec(val cost: Long, val bits: Long)

        // 状態キー=(直近maxWindow-1日分のビット列, 累積対象日数)。累積数がcapBoundを超える遷移は
        // 生成しない＝個人上限を構造的に超過できない。
        var dp = HashMap<Pair<Long, Int>, Rec>()
        dp[0L to 0] = Rec(0L, 0L)
        for (day in 0 until t) {
            val next = HashMap<Pair<Long, Int>, Rec>(maxOf(16, dp.size * 2))
            val choices = when (forced[day]) {
                1 -> intArrayOf(1)
                0 -> intArrayOf(0)
                else -> intArrayOf(0, 1)
            }
            for ((key, rec) in dp) {
                val (mask, cnt) = key
                for (bit in choices) {
                    val newCnt = cnt + bit
                    if (newCnt > capBound) continue
                    val full = (mask shl 1) or bit.toLong()
                    var fireInc = 0
                    for (rule in validRules) {
                        if (day + 1 < rule.days) continue
                        val rm = (1L shl rule.days) - 1L
                        fireInc += maxOf(0, rule.minimum - java.lang.Long.bitCount(full and rm))
                    }
                    val cost = rec.cost + fireInc.toLong() * 1_000_000L + bit.toLong() * 1_000L
                    val newMask = full and keepMask
                    val bits = if (bit == 1) rec.bits or (1L shl day) else rec.bits
                    val nk = newMask to newCnt
                    val old = next[nk]
                    if (old == null || cost < old.cost ||
                        (cost == old.cost && java.lang.Long.compareUnsigned(bits, old.bits) < 0)
                    ) {
                        next[nk] = Rec(cost, bits)
                        if (next.size > MAX_DP_STATES) return null
                    }
                }
            }
            if (next.isEmpty()) return null
            dp = next
        }
        var best: Rec? = null
        for (rec in dp.values) {
            val b = best
            if (b == null || rec.cost < b.cost ||
                (rec.cost == b.cost && java.lang.Long.compareUnsigned(rec.bits, b.bits) < 0)
            ) {
                best = rec
            }
        }
        val chosen = best ?: return null
        return BooleanArray(t) { day -> ((chosen.bits ushr day) and 1L) != 0L }
    }

    /**
     * 置けるシフトがどれも禁止（拡張希望・日の上限 0）か、置けるシフトが無いマスに置くシフト。空欄にはできないので、違反のいちばん軽いものを選ぶ:
     * 拡張希望に当たらないもののうち、個人上限 0（上限超過）と日の上限 0（人員過剰）は採点の重みの軽いほうを先に（どちらも要調整）→
     * 置けるシフトのうち拡張希望に当たるもの（必須）→ 担当できるシフト → 休（担当できるシフトが無い職員だけ＝グループ外は避けられない）。
     */
    internal fun fallbackShift(p: Problem, i: Int, j: Int, restK: Int): Int {
        val can = (0 until p.K).filter { p.canDo(i, it) }
        val noExt = can.filter { !p.extWishBanned(i, j, it) }
        fun cost(k: Int) = (if (!p.mayPlace(i, k)) ObjectiveWeights.of("high") else 0.0) + (if (p.dayCapBanned(i, j, k)) ObjectiveWeights.of("covO") else 0.0)
        return noExt.minByOrNull { cost(it) }
            ?: p.allowedShiftsForStaff(i).firstOrNull()
            ?: can.firstOrNull()
            ?: restK
    }
}
