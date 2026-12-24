package com.magi.app.v6

/**
 * Incremental (delta) evaluator — the native equivalent of the Web's BIT-DELTA framework.
 *
 * Instead of recomputing the whole objective for every candidate (Evaluator.fullEval,
 * O(S * T * constraints)), this maintains running per-piece penalty totals plus the
 * aggregates needed to update them, and computes the score change caused by a single
 * cell move (i, j): old shift -> new shift, touching only the windows/columns that can
 * actually change.
 *
 * Per-worker mutable state; not thread-safe (each SA worker owns one instance).
 *
 * The delta logic was validated against fullEval with a 20,000-move randomized
 * differential test (zero mismatches on both preview and committed score).
 */
class DeltaEvaluator(private val p: Problem) {
    /** 採点の重み（[Evaluator] と同じ方式・同じ表）。 */
    private val w = ObjectiveWeights.soft()

    private val S = p.S; private val T = p.T; private val K = p.K
    private val a: Array<IntArray>

    // aggregates
    private val cntSS = Array(S) { IntArray(K) }      // per-staff per-shift count
    private val cntDay = Array(K) { IntArray(T) }     // per-shift per-day count
    // [統一weekly/3.345.0] per-staff × per-shift の曜日別カウント（休も1シフト＝特別扱いしない）。
    private val wdCnt = Array(S) { Array(K) { IntArray(7) } }
    // 職員×シフトごとの勤務日ビット（bit j＝日 j がそのシフト）。窓の中の回数を popcount で数える（c1At）。
    //   業務上限 31 日なので Long 1 語に収まる。T>63 は使わず従来の走査へ落とす。
    private val useBits = T <= 63
    private val bits = Array(S) { LongArray(K) }

    // running penalty pieces
    private var sc1 = 0L; private var sc2 = 0L; private var sc41 = 0L; private var sc42 = 0L
    private var sc41s = 0L; private var sc42s = 0L   // [スキルグループ] c41s/c42s（ssk ベース、soft）
    private var sc3 = 0L; private var hc3n = 0L; private var sc3m = 0L; private var sc3mn = 0L
    private var hpref = 0L; private var hct = 0L
    // [3.318.0] groupViol（担当できないシフトに就いているセル）。MirrorKeys.hard は元から4族なのに
    //   評価器側だけ3族（c3n/pref/covU）で、同じ盤面に対しチェッカーと評価器の hard が食い違っていた。
    private var hGrpV = 0L
    private var hc3w = 0L                             // [3.542.0] 希望の前日に禁止(c3w, HARD)。セル単位＝Δもこの1セルだけ
    private var hExt = 0L                             // [3.653.0] 拡張希望の違反(extWish, HARD)。同じくセル単位
    private var sApt = 0L                             // [統一apt] 適切回数(双方向目標)の running total（SOFT）
    private var sFair = 0L                            // [統一fair] グループ内公平化の running total（SOFT）
    private var sWeekly = 0L                          // [統一weekly] 曜日平準化の running total（SOFT）
    private var scovO = 0L                            // [統一a] 過剰被覆(covO)の running total（SOFT）
    private var sGap = 0L                             // シフトの間隔(gap)の running total（SOFT）
    // gapCur[r*S+i]＝規則 r の職員 i の不足日数。手は 1 行だけを動かすので、動くシフトの規則だけ行を数え直す。
    private val gapCur = IntArray(p.consGap.size * S)
    // c1Cur[e*S+i]＝規則 e の職員 i の c1 件数（行全体＝C1Cost）。変更前は表を引き、変更後だけ数える（gapCur と同じ形）。
    private val c1Cur = LongArray(p.cons1.size * S)
    private val c1PendE = IntArray(p.cons1.size); private val c1PendV = LongArray(p.cons1.size)
    private var c1PendN = 0
    private val gapPendR = IntArray(p.consGap.size); private val gapPendV = IntArray(p.consGap.size)
    private var gapPendN = 0; private var dGap = 0L
    // 指定シフト以外の日(freeDay)。fdCur[r*S+i]＝規則 r の職員 i の不足日数（gapCur と同じ形）。指定かどうかが変わる手だけ数え直す。
    private var sFree = 0L
    private val fdCur = IntArray(p.consFreeDay.size * S)
    private val fdPendR = IntArray(p.consFreeDay.size); private val fdPendV = IntArray(p.consFreeDay.size)
    private var fdPendN = 0; private var dFree = 0L
    // 全員がそろう日(allHands)。ahAbs[r*T+j]＝規則 r のグループで日 j に出勤していない人数、ahOk[ahWin[r]+w]＝窓 w のそろった日数。
    //   出勤かどうかが変わる手だけ、その日を含む窓の不足を数え直す。
    private var sAll = 0L
    private val ahAbs = IntArray(p.consAllHands.size * T)
    private val ahWin = IntArray(p.consAllHands.size + 1).also { o -> for (r in p.consAllHands.indices) o[r + 1] = o[r] + p.consAllHands[r].wins.size / 3 }
    private val ahOk = IntArray(ahWin[p.consAllHands.size])
    private val ahPendR = IntArray(p.consAllHands.size); private val ahPendA = IntArray(p.consAllHands.size)
    private var ahPendN = 0; private var dAll = 0L
    private var covUTot = 0L   // [監査#4b] per-cell covU の総和（セル局所Δで維持）

    // stashed deltas from the last preview (applied by commit())
    private var lI = -1; private var lJ = -1; private var lOld = -1; private var lNw = -1
    private var dC1 = 0L; private var dC2 = 0L; private var dC41 = 0L; private var dC42 = 0L
    private var dC41s = 0L; private var dC42s = 0L
    private var dC3 = 0L; private var dC3n = 0L; private var dC3m = 0L; private var dC3mn = 0L
    private var dPref = 0L; private var dGrpV = 0L; private var dC3w = 0L; private var dExt = 0L; private var dCt = 0L; private var dApt = 0L; private var dFair = 0L; private var dWeekly = 0L; private var dCovO = 0L; private var nCovU = 0L

    /** シフト k を参照する規則の添字（[byK]）と、規則 e が k を参照するか（[has]、e*K+k）。盤面非依存。 */
    private class ShiftIndex(val byK: Array<IntArray>, val has: BooleanArray)
    private fun shiftIndex(n: Int, refs: (Int) -> IntArray): ShiftIndex {
        val has = BooleanArray(n * K)
        val lists = Array(K) { ArrayList<Int>() }
        for (e in 0 until n) for (k in refs(e)) if (k in 0 until K && !has[e * K + k]) { has[e * K + k] = true; lists[k].add(e) }
        return ShiftIndex(Array(K) { lists[it].toIntArray() }, has)
    }
    // previewMove は旧/新シフトを参照する規則だけを測る。参照しない規則は (i,j) の old→nw 書換えで値が変わらない＝差分 0。
    private val c3Lists = arrayOf(p.cons3, p.cons3n, p.cons3m, p.cons3mn)
    private val c3Single = Array(4) { f -> val l = c3Lists[f]; BooleanArray(l.size) { C3Run.isSingleShiftSeq(l[it].seq) } }
    // 推奨の並び（複数シフト）の件数は、同じシフトで始まる別の並びが完成したかにもよる（[C3Run.wantFires]）＝その並びのシフトでも引く。
    private val c3Covers = Array(4) { f -> val l = c3Lists[f]
        Array(l.size) { if (f == 1 || f == 3 || c3Single[f][it] || l[it].seq.isEmpty()) IntArray(0) else C3Run.coverRules(l, l[it].seq) } }
    private val c3Index = Array(4) { f -> val l = c3Lists[f]
        shiftIndex(l.size) { e -> c3Covers[f][e].fold(l[e].seq) { acc, q -> acc + l[q].seq } } }
    private val c3InRange = Array(4) { f -> val l = c3Lists[f]; BooleanArray(l.size) { e -> l[e].seq.all { it in 0 until K } && c3Covers[f][e].all { q -> l[q].seq.all { it in 0 until K } } } }
    private val c1Index = shiftIndex(p.cons1.size) { intArrayOf(p.cons1[it].shiftIdx) }
    // [fairCur] g*K+k＝群 g・シフト k の公平化偏差の現在値（rebuild が全件、commit が動いた 2 件を更新）。
    private val fairCur = LongArray(p.G * K)
    private var fairOldAfter = 0L; private var fairNwAfter = 0L
    private val fairScratch = Array(p.G) { FairScratch(p.groupMembers[it].size) }
    // [c3Cur] c3 族 f の規則 e の職員 i の行全体の寄与（生の件数、i*件数+e）。ビット経路でだけ持つ＝変更前を数え直さない。
    //   直前の previewMove が測った変更後の値を [c3PendE]/[c3PendV] に置き、commit が表へ書く。
    private val c3Cached = useBits && (0 until 4).all { f -> c3InRange[f].indices.all { e -> c3InRange[f][e] } }
    private val c3Cur = Array(4) { f -> LongArray(if (c3Cached) S * c3Lists[f].size else 0) }
    private val c3PendE = Array(4) { f -> IntArray(c3Lists[f].size) }
    private val c3PendV = Array(4) { f -> LongArray(c3Lists[f].size) }
    private val c3PendN = IntArray(4)

    init {
        a = p.initialAssignment()
        rebuild()
    }

    /** Reset to a fresh assignment and recompute all aggregates / totals.
     *
     *  [3.410.0/D-01] 旧: 行長・値域を検証せず `System.arraycopy` していたため、S×T に満たない盤面で
     *  `IndexOutOfBoundsException`、範囲外シフト値で `rebuild()` の `cntSS/cntDay` 添字が飛んだ。
     *  正規経路（`Problem.initialAssignment` / `allowedShiftsForStaff` 由来）では起きないが、この関数は
     *  internal＝直接呼出で到達しうる。**丸めず落とす**: `rebuild()` は `cntSS[i][k]++` を無検証で行うので
     *  センチネル -1 を入れても結局そこで飛ぶし、`restIdx` へ黙って丸めるのは「静かに意味を変える」
     *  fail-open そのもの。この不変条件（盤面は必ず S×T かつ全セルが [0,K)）は `initialAssignment` が
     *  入口で保証しており、破れているなら呼出側のバグ＝その場で名指しするのが正しい。 */
    fun reset(init: Array<IntArray>) {
        require(init.size >= S) { "reset: rows ${init.size} < S=$S" }
        for (i in 0 until S) {
            val row = init[i]
            require(row.size >= T) { "reset: row $i has ${row.size} cells < T=$T" }
            for (j in 0 until T) {
                val k = row[j]
                require(k in 0 until K) { "reset: cell($i,$j)=$k out of [0,$K)" }
            }
        }
        // 検証を書き込みの前に終える＝拒否したとき盤面と集計が食い違わない。
        for (i in 0 until S) System.arraycopy(init[i], 0, a[i], 0, T)
        rebuild()
    }

    fun snapshot(): Array<IntArray> = Array(S) { a[it].copyOf() }

    /** Copy the current assignment into a caller-owned buffer (no allocation; hot-loop best capture). */
    fun snapshotInto(dst: Array<IntArray>) {
        for (i in 0 until S) System.arraycopy(a[i], 0, dst[i], 0, T)
    }

    /** Current shift assigned at (i,j). */
    fun at(i: Int, j: Int): Int = a[i][j]

    /** Running per-staff count of shift k (O(1) lookup; backs the findXxx targeted fixers). */
    fun countForStaff(i: Int, k: Int): Int = cntSS[i][k]

    /** Running per-day count of shift k on day j (O(1) lookup; backs findCovOFix). */
    fun countOnDay(k: Int, j: Int): Int = cntDay[k][j]

    /**
     * [3.371.0/soft全族の完全差分] running per-family の生カウント（`MirrorKeys.all` の各キーと
     * 一対一・checker の `report.breakdown[key]` と同一単位）を検証専用に公開する。
     *
     * `score()`(soft集約) は各フィールドへ重みを乗じて合算するため、**総和が一致しても族ごとの誤差が
     * 相殺されて隠れる余地がある**（例: c2 と apt は同じ重みを持つため、片方+1・もう片方-1
     * の誤りは総和では検出できない。重みが異なる族どうしでも整数倍の組合せで同じ穴がある。
     * covO は重み10＝上記2組とは別の値だが、この関数は生カウントを個別に突き合わせるため重みの値自体には
     * 依存しない）。
     * このマップは checker の `breakdown` と**1キーずつ**突き合わせる per-family パリティ検証のために
     * 存在する（`DeltaEvaluatorTest` 参照）。low/high だけは [rangeWeighted] を参照（下記）。
     */
    internal fun familyRaw(): Map<String, Long> = linkedMapOf(
        "c1" to sc1, "c2" to sc2, "c41" to sc41, "c42" to sc42, "c41s" to sc41s, "c42s" to sc42s,
        "c3" to sc3, "c3n" to hc3n, "c3m" to sc3m, "c3mn" to sc3mn,
        "pref" to hpref, "groupViol" to hGrpV, "c3w" to hc3w, "apt" to sApt, "fair" to sFair, "weekly" to sWeekly,
        "covO" to scovO, "covU" to covUTot, "extWish" to hExt, "gap" to sGap, "freeDay" to sFree, "allHands" to sAll,
    )

    /**
     * [3.371.0/soft全族の完全差分] `hct` は low(重み120)/high(重み50) を**その場で重み適用済み**の1つの
     * running total へ合算している（`rangeViol` 参照）。checker の `breakdown["low"]`/`breakdown["high"]`
     * は生カウント(UNweighted)なので、単体では直接比較できない。検証は
     * `breakdown["low"]*120 + breakdown["high"]*50 == rangeWeighted()` の形で行う。
     */
    internal fun rangeWeighted(): Long = hct

    /**
     * [3.372.0/レビュー修正] low/high を**別々の生 amount** で返す（検証専用・O(S×K) のフル再計算）。
     * `rangeWeighted()` だけだと `120a+50b` が単射でない（異なる(low,high)の組が同じ加重和になり得る）ため、
     * 「low を1件見落として high を過剰に数える」型の取り違えを検出できない＝soft全族の完全差分という
     * 主張が low/high についてだけ成立していなかった。
     *
     * ホットパスの [rangeViol] は重み適用済みの1本(`hct`)で持つ設計（性能上の意図的な選択）なので、
     * ここは同じ述語を書き下したフル再計算にしてある。両者のドリフトは、テストが
     * `rangeRaw().first*120 + rangeRaw().second*50 == rangeWeighted()` を毎手つき合わせることで検出する
     * （左辺=フル再計算・右辺=差分維持なので、この等式は同時に増分整合性の検査にもなる）。
     */
    internal fun rangeRaw(): Pair<Long, Long> {
        var lowAmt = 0L; var highAmt = 0L
        for (i in 0 until S) for (k in 0 until K) {
            val n = cntSS[i][k]
            val lo = p.rangeLo[i][k]; val hi = p.rangeHi[i][k]
            if (lo != Int.MIN_VALUE && lo != 0 && n < lo && p.canDo(i, k)) lowAmt += (lo - n).toLong()
            if (hi != Int.MAX_VALUE && n > hi) highAmt += (n - hi).toLong()
        }
        return lowAmt to highAmt
    }

    /**
     * 正式評価の比較キー [必須件数, weightedScore, total]（`betterReport` と同じ辞書式）。[score] の必須部は生件数の和で
     * 必須族ごとの重みを含まないため、必須 1→1 で族が入れ替わる手（covU→c3n 等）の優劣を [score] では判定できない。O(S×K)。
     */
    internal fun reportKey(): LongArray {
        val s = score()
        val hard = s / SCORE_HARD_UNIT
        // familyRaw() と同じ値をマップを作らずに読む（手の採否ごとに呼ばれる。整数×整数の重みなので足す順で値は変わらない）。
        val hardW = hGrpV * ObjectiveWeights.of("groupViol") + hc3n * ObjectiveWeights.of("c3n") + covUTot * ObjectiveWeights.of("covU") +
            hpref * ObjectiveWeights.of("pref") + hc3w * ObjectiveWeights.of("c3w") + hExt * ObjectiveWeights.of("extWish")
        val (lo, hi) = rangeRaw()
        val rawSum = sc1 + sc2 + sc41 + sc42 + sc41s + sc42s + sc3 + hc3n + sc3m + sc3mn + hpref + hGrpV + hc3w + sApt + sFair + sWeekly +
            scovO + covUTot + hExt + sGap + sFree + sAll
        return longArrayOf(hard, (s - hard * SCORE_HARD_UNIT) + hardW.toLong(), rawSum + lo + hi)
    }

    /** Fused previewMove + commit for a single cell. Returns the new total score. */
    fun apply(i: Int, j: Int, nw: Int): Long {
        previewMove(i, j, nw)
        commit(i, j, nw)
        return score()
    }

    fun score(): Long = scoreFrom(covUTot)

    private fun scoreFrom(cu: Long): Long {
        val h1 = hc3n + cu + hpref + hGrpV + hc3w + hExt
        // [統一a/b] range(hct, 重み付き) と covO(scovO) を SOFT に含める（旧: hct は h2=表示HARD）。
        // [統一c/c1/apt/fair/weekly] sc1/sc3/sc3m/sc3mn/sApt/sFair/sWeekly に checker 重みを適用
        //   （各カウンタ自体は #fire/run-deficit/L1偏差の生カウント）。[3.522.0/全面見直し、docs/history/3.4xx.md]。
        val soft = weightedSoft(sc1, sc2, sc41, sc42, sc41s, sc42s, sc3, sc3m, sc3mn, hct, sApt, sFair, sWeekly, scovO, sGap, sFree, sAll)
        // `Evaluator.fullEval` と同じ契約: soft が桁を超えると HARD へ繰り上がり、必須の数を取り違える（黙って誤った値を返さない）。
        check(soft in 0 until SCORE_HARD_UNIT) { "soft=$soft が辞書式パックの桁(${SCORE_HARD_UNIT})を超えました。回数の設定か重みを見直してください" }
        return h1 * SCORE_HARD_UNIT + soft
    }

    /** SOFT の重み付き和。線形なので合計にも差分にも同じ式を使う（scoreFrom と previewMove の単一ソース）。 */
    private fun weightedSoft(
        c1: Long, c2: Long, c41: Long, c42: Long, c41s: Long, c42s: Long, c3: Long, c3m: Long, c3mn: Long,
        ct: Long, apt: Long, fair: Long, weekly: Long, covO: Long, gap: Long, freeDay: Long, allHands: Long,
    ): Long = c1 * w.c1 + c2 * w.c2 + c41 * w.c41 + c42 * w.c42 + c41s * w.c41s + c42s * w.c42s + c3 * w.c3 + c3m * w.c3m + c3mn * w.c3mn + ct + apt * w.apt + fair * w.fair + weekly * w.weekly + covO * w.covO + gap * w.gap + freeDay * w.freeDay + allHands * w.allHands

    /** Preview the score after moving (i,j) -> nw, stashing deltas for commit(). No mutation of totals. */
    internal fun previewMove(i: Int, j: Int, nw: Int): Long {
        // [3.410.0/D-02] 旧: `nw` を無検証で `cntDay[nw][j]` 等の添字に使っており、範囲外で即座に
        //   ArrayIndexOutOfBounds になった。正規の探索オペレータは `allowedShiftsForStaff` から選ぶので
        //   到達しないが、`revert()` は過去の `a[i][j]` を戻すため、盤面の不変条件（reset の require）と
        //   対で保っておく必要がある。ここも丸めずに落とす（理由は reset の KDoc と同じ）。
        require(nw in 0 until K) { "previewMove: nw=$nw out of [0,$K)" }
        val old = a[i][j]
        lI = i; lJ = j; lOld = old; lNw = nw
        if (nw == old) {
            dC1 = 0; dC2 = 0; dC41 = 0; dC42 = 0; dC41s = 0; dC42s = 0; dC3 = 0; dC3n = 0; dC3m = 0; dC3mn = 0
            dPref = 0; dGrpV = 0; dCt = 0; dApt = 0; dFair = 0; dWeekly = 0; dCovO = 0; nCovU = covUTot
            dGap = 0; gapPendN = 0; c1PendN = 0; dFree = 0; fdPendN = 0; dAll = 0; ahPendN = 0
            return score()
        }

        // windowed families (c1, c3 family): before/after via temporary swap
        val bC1 = c1Before(i, old, nw); val bC3 = c3Before(i, j, 0, old, nw)
        val bC3n = c3Before(i, j, 1, old, nw); val bC3m = c3Before(i, j, 2, old, nw)
        val bC3mn = c3Before(i, j, 3, old, nw)
        // [外部レビュー検証/例外安全性] a[i][j] を一時的に nw へ書き換えて after 側を測るこの窓は、
        //   c1After/c3Local が現行の不変条件下では例外を投げない（境界は min/max で常にクランプ済み）
        //   ため実害は未確認だが、将来の変更で throw する経路が増えても「復元されないまま盤面が
        //   壊れる」という最悪の失敗モード（クラッシュではなく以降の全差分計算が静かに狂う）を
        //   構造的に防ぐため try/finally で復元を保証する。プリミティブ var のみ＝ボクシング無し。
        setCell(i, j, nw)
        var aC1 = 0L; var aC3 = 0L; var aC3n = 0L; var aC3m = 0L; var aC3mn = 0L
        dGap = 0L; gapPendN = 0; dFree = 0L; fdPendN = 0; dAll = 0L; ahPendN = 0
        try {
            aC1 = c1After(i, old, nw); aC3 = c3After(i, j, 0, old, nw)
            aC3n = c3After(i, j, 1, old, nw); aC3m = c3After(i, j, 2, old, nw)
            aC3mn = c3After(i, j, 3, old, nw)
            for (r in p.consGap.indices) {
                val c = p.consGap[r]
                if ((c.shiftIdx != old && c.shiftIdx != nw) || !p.c1Applies(i, c.shiftIdx)) continue
                val v = GapRule.deficit(a[i], c.shiftIdx, c.days)
                dGap += v - gapCur[r * S + i]
                gapPendR[gapPendN] = r; gapPendV[gapPendN] = v; gapPendN++
            }
            for (r in p.consFreeDay.indices) {
                val c = p.consFreeDay[r]
                if (p.sgrp[i] != c.groupIdx || freeBanned(c, old) == freeBanned(c, nw)) continue
                val v = FreeDayRule.deficit(a[i], c)
                dFree += v - fdCur[r * S + i]
                fdPendR[fdPendN] = r; fdPendV[fdPendN] = v; fdPendN++
            }
            for (r in p.consAllHands.indices) {
                val c = p.consAllHands[r]
                if (p.sgrp[i] != c.groupIdx) continue
                val now = AllHandsRule.present(nw, c)
                if (AllHandsRule.present(old, c) == now) continue
                val ab = ahAbs[r * T + j]; val nb = if (now) ab - 1 else ab + 1
                if ((ab == 0) != (nb == 0)) dAll += allHandsWinDelta(r, j, if (nb == 0) 1 else -1)
                ahPendR[ahPendN] = r; ahPendA[ahPendN] = nb; ahPendN++
            }
        } finally {
            setCell(i, j, old)
        }
        dC1 = (aC1 - bC1); dC3 = (aC3 - bC3); dC3n = (aC3n - bC3n); dC3m = (aC3m - bC3m); dC3mn = (aC3mn - bC3mn)

        // c2 (per-staff total) for shifts old / nw
        var d2 = 0L
        // [監査#5] 担当不可は対象外（全量/集計/差分の3箇所で同一条件に統一し再乖離を防ぐ）。
        //   in-bucket不変量下では old/nw は常に担当可のため実質no-op（差分恒等性は保たれる）。
        for (c in p.cons2) {
            if (!p.canDo(i, c.shiftIdx)) continue
            when (c.shiftIdx) {
                old -> d2 += viol01(cntSS[i][old] - 1 < c.count) - viol01(cntSS[i][old] < c.count)
                nw -> d2 += viol01(cntSS[i][nw] + 1 < c.count) - viol01(cntSS[i][nw] < c.count)
            }
        }
        dC2 = d2

        // ct (LimMin/LimMax) for shifts old / nw
        dCt = (rangeViol(i, old, cntSS[i][old] - 1) - rangeViol(i, old, cntSS[i][old])) +
              (rangeViol(i, nw, cntSS[i][nw] + 1) - rangeViol(i, nw, cntSS[i][nw]))

        // [統一apt] 適切回数(双方向目標) for shifts old / nw — staff i の old/nw 列のみ変化（range と同形）。
        dApt = (aptViol(i, old, cntSS[i][old] - 1) - aptViol(i, old, cntSS[i][old])) +
               (aptViol(i, nw, cntSS[i][nw] + 1) - aptViol(i, nw, cntSS[i][nw]))

        // [統一fair] グループ内公平化 — staff i の群 gI の old/nw 列のみ偏差が動く（本人 ±1 で平均も動くので群内再計算）。
        val gI = p.sgrp[i]
        dFair = 0L
        fairOldAfter = fairCur[gI * K + old]; fairNwAfter = fairCur[gI * K + nw]
        if (p.canDo(i, old)) { fairOldAfter = fairDevAt(gI, old, i, -1); dFair += fairOldAfter - fairCur[gI * K + old] }
        if (p.canDo(i, nw)) { fairNwAfter = fairDevAt(gI, nw, i, +1); dFair += fairNwAfter - fairCur[gI * K + nw] }

        // [統一weekly/3.345.0] 曜日平準化 — シフト別なので old と nw の2バケットだけが動く（old==nw は不変）。
        //   範囲外セントネル(-1等)はそのバケットを持たないので、範囲ガードで片側だけ動かす。
        // [3.445.0続/L-04経由で発見] ここも c1After/c3Local の a[i][j] 窓と同型の一時書換え→測定→復元
        //   パターン（b[wdIdx]-- ... b[wdIdx]++）で、復元前に例外が飛ぶと wdCnt が恒久的にずれる。
        //   weeklyDevOfBucket は現行不変条件下で例外を投げない純関数（配列を添字なしで走査するのみ・
        //   0除算は 7.0 固定なので発生しない）ため実害は未確認だが、previewMove 冒頭の a[i][j] と
        //   同じ理由で try/finally を掛け、将来の変更でも構造的に安全にする。
        dWeekly = 0L
        val wdIdx = (p.dow0 + j) % 7
        if (old != nw) {
            var accW = 0L
            if (old in 0 until p.K) {
                val b = wdCnt[i][old]
                val before = weeklyDevOfBucket(b).toLong()
                b[wdIdx]--
                try {
                    accW += weeklyDevOfBucket(b).toLong() - before
                } finally {
                    b[wdIdx]++
                }
            }
            if (nw in 0 until p.K) {
                val b = wdCnt[i][nw]
                val before = weeklyDevOfBucket(b).toLong()
                b[wdIdx]++
                try {
                    accW += weeklyDevOfBucket(b).toLong() - before
                } finally {
                    b[wdIdx]--
                }
            }
            dWeekly = accW
        }

        // pref (this cell only)
        val w = p.wish[i][j]
        // [監査#11②] 実現可能な希望のみ pref 計上（不可能希望は全量/集計/差分で対称除外）。
        val wOk = w >= 0 && p.canDo(i, w)
        dPref = (if (wOk && nw != w) 1L else 0L) - (if (wOk && old != w) 1L else 0L)

        // [3.318.0] groupViol（担当できないシフト）はセル単位なので差分もこの1セルだけ。
        //   範囲外セントネル(-1)は canDo の対象外＝0 として扱う（Evaluator/checker と同じ範囲ガード）。
        dGrpV = (if (nw in 0 until K && !p.canDo(i, nw)) 1L else 0L) -
            (if (old in 0 until K && !p.canDo(i, old)) 1L else 0L)
        dC3w = (if (p.c3wBanned(i, j, nw)) 1L else 0L) - (if (p.c3wBanned(i, j, old)) 1L else 0L)
        dExt = (if (p.extWishBanned(i, j, nw)) 1L else 0L) - (if (p.extWishBanned(i, j, old)) 1L else 0L)

        // c41 (group/day range) on day j — only constraints touching this staff's group & shifts
        val gi = p.sgrp[i]
        var d41 = 0L
        for (c in p.cons41) {
            if (c.groupIdx != gi || (c.shiftIdx != old && c.shiftIdx != nw)) continue
            var z = 0
            for (ii in 0 until S) if (p.sgrp[ii] == c.groupIdx && a[ii][j] == c.shiftIdx) z++
            val za = z + (if (c.shiftIdx == nw) 1 else 0) - (if (c.shiftIdx == old) 1 else 0)
            d41 += viol01(za < c.l || c.u < za) - viol01(z < c.l || c.u < z)
        }
        dC41 = d41

        // c42 (group pair) on day j — skip constraints the move cannot change (mirrors c41's guard).
        var d42 = 0L
        for (c in p.cons42) {
            val touch1 = c.g1 == gi && (c.s1 == old || c.s1 == nw)
            val touch2 = c.g2 == gi && (c.s2 == old || c.s2 == nw)
            if (!touch1 && !touch2) continue   // n1a==n1 && n2a==n2 -> delta 0
            var n1 = 0; var n2 = 0
            for (ii in 0 until S) {
                if (p.sgrp[ii] == c.g1 && a[ii][j] == c.s1) n1++
                if (p.sgrp[ii] == c.g2 && a[ii][j] == c.s2) n2++
            }
            val n1a = n1 + (if (c.g1 == gi && c.s1 == nw) 1 else 0) - (if (c.g1 == gi && c.s1 == old) 1 else 0)
            val n2a = n2 + (if (c.g2 == gi && c.s2 == nw) 1 else 0) - (if (c.g2 == gi && c.s2 == old) 1 else 0)
            val same = c.g1 == c.g2 && c.s1 == c.s2
            d42 += c42PairCount(same, n1a, n2a) - c42PairCount(same, n1, n2)
        }
        dC42 = d42

        // c41s (skill group/day range) on day j — same shape as c41 but indexed by ssk
        val gis = p.ssk[i]
        var d41s = 0L
        for (c in p.cons41s) {
            if (c.groupIdx != gis || (c.shiftIdx != old && c.shiftIdx != nw)) continue
            var z = 0
            for (ii in 0 until S) if (p.ssk[ii] == c.groupIdx && a[ii][j] == c.shiftIdx) z++
            val za = z + (if (c.shiftIdx == nw) 1 else 0) - (if (c.shiftIdx == old) 1 else 0)
            d41s += viol01(za < c.l || c.u < za) - viol01(z < c.l || c.u < z)
        }
        dC41s = d41s

        // c42s (skill group pair) on day j — same shape as c42 but indexed by ssk
        var d42s = 0L
        for (c in p.cons42s) {
            val touch1 = c.g1 == gis && (c.s1 == old || c.s1 == nw)
            val touch2 = c.g2 == gis && (c.s2 == old || c.s2 == nw)
            if (!touch1 && !touch2) continue
            var n1 = 0; var n2 = 0
            for (ii in 0 until S) {
                if (p.ssk[ii] == c.g1 && a[ii][j] == c.s1) n1++
                if (p.ssk[ii] == c.g2 && a[ii][j] == c.s2) n2++
            }
            val n1a = n1 + (if (c.g1 == gis && c.s1 == nw) 1 else 0) - (if (c.g1 == gis && c.s1 == old) 1 else 0)
            val n2a = n2 + (if (c.g2 == gis && c.s2 == nw) 1 else 0) - (if (c.g2 == gis && c.s2 == old) 1 else 0)
            val same = c.g1 == c.g2 && c.s1 == c.s2
            d42s += c42PairCount(same, n1a, n2a) - c42PairCount(same, n1, n2)
        }
        dC42s = d42s

        // [監査#4b] covU/covO 差分はセル局所（影響は (old,j)/(nw,j) の2セルのみ）。共有ヘルパで全量と同式。
        val co = cntDay[old][j]
        val cn = cntDay[nw][j]
        val dCovU = (p.covUCell(old, j, co - 1) - p.covUCell(old, j, co)).toLong() +
                    (p.covUCell(nw, j, cn + 1) - p.covUCell(nw, j, cn)).toLong()
        nCovU = covUTot + dCovU
        dCovO = (p.covOCell(old, j, co - 1) - p.covOCell(old, j, co)).toLong() +
                (p.covOCell(nw, j, cn + 1) - p.covOCell(nw, j, cn)).toLong()

        // [統一b] dCt(range) は SOFT へ移動（hard から除外）。
        val dHard = dC3n + (nCovU - covUTot) + dPref + dGrpV + dC3w + dExt
        val dSoft = weightedSoft(dC1, dC2, dC41, dC42, dC41s, dC42s, dC3, dC3m, dC3mn, dCt, dApt, dFair, dWeekly, dCovO, dGap, dFree, dAll)
        return score() + dHard * SCORE_HARD_UNIT + dSoft
    }

    /** Apply the stashed move from the last previewMove(i,j,nw). Internal — external callers use apply(). */
    private fun commit(i: Int, j: Int, nw: Int) {
        require(lI >= 0 && i == lI && j == lJ && nw == lNw) { "commit must match last preview" }
        require(a[i][j] == lOld) { "state changed after preview" }
        val old = lOld
        try {
            if (nw == old) return
            setCell(i, j, nw)
            cntSS[i][old]--; cntSS[i][nw]++
            cntDay[old][j]--; cntDay[nw][j]++
            // [統一weekly/3.345.0] シフト別バケットを更新（previewMove の dWeekly と同ステップ）。
            //   範囲ガードは preview と対称（範囲外セントネルでも wdCnt が乖離しない）。
            if (old != nw) {
                val wIdx = (p.dow0 + j) % 7
                if (old in 0 until K) wdCnt[i][old][wIdx]--
                if (nw in 0 until K) wdCnt[i][nw][wIdx]++
            }
            fairCur[p.sgrp[i] * K + old] = fairOldAfter; fairCur[p.sgrp[i] * K + nw] = fairNwAfter
            if (c3Cached) for (f in 0 until 4) { val n = c3Lists[f].size; val cur = c3Cur[f]
                for (t in 0 until c3PendN[f]) cur[i * n + c3PendE[f][t]] = c3PendV[f][t] }
            sc1 += dC1; sc2 += dC2; sc41 += dC41; sc42 += dC42; sc41s += dC41s; sc42s += dC42s
            sc3 += dC3; hc3n += dC3n; sc3m += dC3m; sc3mn += dC3mn
            hpref += dPref; hGrpV += dGrpV; hc3w += dC3w; hExt += dExt; hct += dCt; sApt += dApt; sFair += dFair; sWeekly += dWeekly; scovO += dCovO
            for (t in 0 until gapPendN) gapCur[gapPendR[t] * S + i] = gapPendV[t]
            for (t in 0 until c1PendN) c1Cur[c1PendE[t] * S + i] = c1PendV[t]
            sGap += dGap
            for (t in 0 until fdPendN) fdCur[fdPendR[t] * S + i] = fdPendV[t]
            sFree += dFree
            for (t in 0 until ahPendN) {
                val r = ahPendR[t]; val nb = ahPendA[t]; val ab = ahAbs[r * T + j]
                ahAbs[r * T + j] = nb
                if ((ab == 0) != (nb == 0)) allHandsShift(r, j, if (nb == 0) 1 else -1)
            }
            sAll += dAll
            covUTot = nCovU
        } finally {
            // invalidate the stash so a stray double-commit cannot corrupt aggregates
            lI = -1; lJ = -1; lOld = -1; lNw = -1
        }
    }

    // ---- aggregate / total rebuild --------------------------------------------

    /** [C3Run.rowDeficit] のビット版: 勤務日ビット [m] の連（連続する 1）ごとに長さ r<L なら L−r を足す。 */
    private fun rowDeficitBits(m0: Long, L: Int): Long {
        var m = m0; var sub = 0L
        while (m != 0L) {
            val start = java.lang.Long.numberOfTrailingZeros(m)
            val len = java.lang.Long.numberOfTrailingZeros((m ushr start).inv())
            if (len < L) sub += (L - len).toLong()
            val end = start + len
            m = if (end >= 64) 0L else m and ((1L shl end) - 1).inv()
        }
        return sub
    }

    private fun setCell(i: Int, j: Int, k: Int) {
        val old = a[i][j]
        a[i][j] = k
        if (useBits) {
            if (old in 0 until K) bits[i][old] = bits[i][old] and (1L shl j).inv()
            if (k in 0 until K) bits[i][k] = bits[i][k] or (1L shl j)
        }
    }

    private fun rebuild() {
        if (useBits) for (i in 0 until S) {
            java.util.Arrays.fill(bits[i], 0L)
            for (j in 0 until T) { val k = a[i][j]; if (k in 0 until K) bits[i][k] = bits[i][k] or (1L shl j) }
        }
        for (i in 0 until S) java.util.Arrays.fill(cntSS[i], 0)
        for (k in 0 until K) java.util.Arrays.fill(cntDay[k], 0)
        for (i in 0 until S) for (k in 0 until K) java.util.Arrays.fill(wdCnt[i][k], 0)
        for (i in 0 until S) for (j in 0 until T) {
            val k = a[i][j]; cntSS[i][k]++; cntDay[k][j]++
            if (k in 0 until K) wdCnt[i][k][(p.dow0 + j) % 7]++
        }

        sc1 = c1All(); sc2 = c2All(); sc41 = c41All(); sc42 = c42All(); sc41s = c41sAll(); sc42s = c42sAll()
        if (c3Cached) for (f in 0 until 4) { val n = c3Lists[f].size; for (i in 0 until S) for (e in 0 until n) c3Cur[f][i * n + e] = c3Row(i, f, e) }
        sc3 = c3All(p.cons3, false); hc3n = c3All(p.cons3n, true)
        sc3m = c3All(p.cons3m, false); sc3mn = c3All(p.cons3mn, true)
        hpref = prefAll(); hGrpV = groupViolAll(); hc3w = c3wAll(); hExt = extWishAll(); hct = ctAll(); sApt = aptAll(); sFair = fairAll(); sWeekly = weeklyAll(); scovO = covOAll()
        covUTot = covUAll()
        sGap = 0L
        for (r in p.consGap.indices) { val c = p.consGap[r]
            for (i in 0 until S) {
                val v = if (p.c1Applies(i, c.shiftIdx)) GapRule.deficit(a[i], c.shiftIdx, c.days) else 0
                gapCur[r * S + i] = v; sGap += v
            }
        }
        sFree = 0L
        for (r in p.consFreeDay.indices) { val c = p.consFreeDay[r]
            for (i in 0 until S) {
                val v = if (p.sgrp[i] == c.groupIdx) FreeDayRule.deficit(a[i], c) else 0
                fdCur[r * S + i] = v; sFree += v
            }
        }
        sAll = 0L
        for (r in p.consAllHands.indices) { val c = p.consAllHands[r]; val m = p.groupMembers[c.groupIdx]
            for (j in 0 until T) { var n = 0; for (i in m) if (!AllHandsRule.present(a[i][j], c)) n++; ahAbs[r * T + j] = n }
            val w = c.wins; var t = 0; var wi = ahWin[r]
            while (t < w.size) {
                var ok = 0
                for (j in w[t]..w[t + 1]) if (ahAbs[r * T + j] == 0) ok++
                ahOk[wi] = ok
                if (ok < w[t + 2]) sAll += w[t + 2] - ok
                t += 3; wi++
            }
        }
    }

    private fun freeBanned(c: FreeDay, x: Int): Boolean = x >= 0 && x < c.banned.size && c.banned[x]

    /** 規則 [r] の日 [j] がそろった／崩れた（[s]＝+1／-1）ときの不足日数の変化（読むだけ）。 */
    private fun allHandsWinDelta(r: Int, j: Int, s: Int): Long {
        val w = p.consAllHands[r].wins; var t = 0; var wi = ahWin[r]; var d = 0L
        while (t < w.size) {
            if (j >= w[t] && j <= w[t + 1]) {
                val need = w[t + 2]; val ok = ahOk[wi]
                d += maxOf(0, need - (ok + s)) - maxOf(0, need - ok)
            }
            t += 3; wi++
        }
        return d
    }

    private fun allHandsShift(r: Int, j: Int, s: Int) {
        val w = p.consAllHands[r].wins; var t = 0; var wi = ahWin[r]
        while (t < w.size) { if (j >= w[t] && j <= w[t + 1]) ahOk[wi] += s; t += 3; wi++ }
    }

    // ---- helpers ---------------------------------------------------------------

    private fun viol01(b: Boolean): Long = if (b) 1L else 0L

    private fun rangeViol(i: Int, k: Int, n: Int): Long {
        // [統一b] UnifiedViolationChecker と同分類(SOFT)・同重み: low(lo!=0, canDo必須)=amount×120 / high=amount×50。[3.522.0] low 90→120。2026-10-30 high 25→50。
        val lo = p.rangeLo[i][k]; val hi = p.rangeHi[i][k]
        var v = 0L
        if (lo != Int.MIN_VALUE && lo != 0 && n < lo && p.canDo(i, k)) v += (lo - n).toLong() * w.low
        if (hi != Int.MAX_VALUE && n > hi) v += (n - hi).toLong() * w.high
        return v
    }

    /** [統一a] 1セル(shift k, 日 j)の過剰被覆量。上限 hi=(use2&&need2>=0?need2:need1)。checker covO と同一。 */
    private fun covOAll(): Long {
        var s = 0L
        for (k in 0 until K) for (j in 0 until T) s += p.covOCell(k, j, cntDay[k][j]).toLong()
        return s
    }

    /** 変更前の c1（old か nw を数える規則）＝表の値の和。 */
    private fun c1Before(i: Int, old: Int, nw: Int): Long {
        var tot = 0L
        val ix = c1Index
        for (e in ix.byK[old]) tot += c1Cur[e * S + i]
        for (e in ix.byK[nw]) if (!ix.has[e * K + old]) tot += c1Cur[e * S + i]
        return tot
    }

    /** 変更後の c1（盤面は一時的に書き換え済み）。規則ごとの値は commit で表へ移す。 */
    private fun c1After(i: Int, old: Int, nw: Int): Long {
        var tot = 0L
        c1PendN = 0
        val ix = c1Index
        for (e in ix.byK[old]) { val v = c1At(i, p.cons1[e]); c1PendE[c1PendN] = e; c1PendV[c1PendN] = v; c1PendN++; tot += v }
        for (e in ix.byK[nw]) if (!ix.has[e * K + old]) { val v = c1At(i, p.cons1[e]); c1PendE[c1PendN] = e; c1PendV[c1PendN] = v; c1PendN++; tot += v }
        return tot
    }

    private fun c1At(i: Int, c: C1): Long {
        if (!p.c1Applies(i, c.shiftIdx)) return 0L   // [統一] 担当不可は対象外(チェッカーと一致)
        // まとまりの 2 乗は日 j の外へつながるので、行全体の値（[C1Cost]）。前後の差が Δ になる。
        if (c.day1 <= 0 || c.day1 > T) return 0L
        if (useBits && c.day1 in 1..63 && c.shiftIdx in 0 until K) {
            val row = bits[i][c.shiftIdx]; val win = if (c.day1 == 63) Long.MAX_VALUE else (1L shl c.day1) - 1
            val acc = C1Cost.Acc()
            var js = 0
            while (js <= T - c.day1) { acc.add(c.day2 - java.lang.Long.bitCount((row ushr js) and win)); js++ }
            return acc.end()
        }
        return C1Cost.rowCost(a[i], c.shiftIdx, c.day1, c.day2)
    }

    /** 変更前の c3 族 [f] の寄与（old か nw を参照する規則）。表があれば行全体の値の和、無ければ窓の寄与。 */
    private fun c3Before(i: Int, j: Int, f: Int, old: Int, nw: Int): Long {
        if (!c3Cached) return c3Local(i, j, f, old, nw)
        val ix = c3Index[f]; val n = c3Lists[f].size; val cur = c3Cur[f]
        var sub = 0L
        for (e in ix.byK[old]) sub += cur[i * n + e]
        for (e in ix.byK[nw]) if (!ix.has[e * K + old]) sub += cur[i * n + e]
        return sub
    }

    /** 変更後（セルを書き換えた状態）の寄与。表があれば行全体を測り、commit 用に [c3PendE]/[c3PendV] へ置く。 */
    private fun c3After(i: Int, j: Int, f: Int, old: Int, nw: Int): Long {
        if (!c3Cached) return c3Local(i, j, f, old, nw)
        val ix = c3Index[f]; val pe = c3PendE[f]; val pv = c3PendV[f]
        var sub = 0L; var m = 0
        for (e in ix.byK[old]) { val v = c3Row(i, f, e); pe[m] = e; pv[m] = v; m++; sub += v }
        for (e in ix.byK[nw]) if (!ix.has[e * K + old]) { val v = c3Row(i, f, e); pe[m] = e; pv[m] = v; m++; sub += v }
        c3PendN[f] = m
        return sub
    }

    /** 職員 i の行全体での c3 族 [f] の規則 e の寄与（ビット経路・seq は [0,K)）。窓の寄与の行全体の和と等しい。 */
    private fun c3Row(i: Int, f: Int, e: Int): Long {
        val fbd = f == 1 || f == 3
        val seq = c3Lists[f][e].seq; val D = seq.size
        if (D == 0) return 0L
        if (!fbd && c3Single[f][e]) return rowDeficitBits(bits[i][seq[0]], D)
        if (D > T) return 0L
        val range = (-1L) ushr (63 - (T - D))
        return java.lang.Long.bitCount((if (fbd) c3FullMask(i, seq) else c3WantMask(i, f, e)) and range).toLong()
    }

    /** 職員 i の行で、並び [seq] がそのまま始まる日の集合（ビット経路・seq は [0,K)）。 */
    private fun c3FullMask(i: Int, seq: IntArray): Long {
        var full = bits[i][seq[0]]
        for (l in 1 until seq.size) full = full and (bits[i][seq[l]] ushr l)
        return full
    }

    /** [C3Run.wantFires] を満たす開始日の集合（窓の範囲で絞るのは呼び出し側）。 */
    private fun c3WantMask(i: Int, f: Int, e: Int): Long {
        val l = c3Lists[f]
        var covered = 0L
        for (q in c3Covers[f][e]) covered = covered or C3Run.coverMask(c3FullMask(i, l[q].seq), l[q].seq.size)
        return bits[i][l[e].seq[0]] and covered.inv()
    }

    /** c3 族 [f]（0=c3, 1=c3n, 2=c3m, 3=c3mn）のうち old か nw を参照する規則の、セル (i,j) を含む窓の寄与。 */
    private fun c3Local(i: Int, j: Int, f: Int, old: Int, nw: Int): Long {
        val ix = c3Index[f]
        var sub = 0L
        for (e in ix.byK[old]) sub += c3At(i, j, f, e)
        for (e in ix.byK[nw]) if (!ix.has[e * K + old]) sub += c3At(i, j, f, e)
        return sub
    }

    private fun c3At(i: Int, j: Int, f: Int, e: Int): Long {
        val fbd = f == 1 || f == 3
        val seq = c3Lists[f][e].seq; val D = seq.size
        if (D == 0) return 0L
        // [HF507] single-shift run: deficit is per-staff whole-row, not windowed.
        // A move at (i,j) only affects staff i's row, so recompute row i's run deficit
        // (before/after via the caller's swap captures the delta correctly).
        if (!fbd && c3Single[f][e]) {
            return if (useBits && seq[0] in 0 until K) rowDeficitBits(bits[i][seq[0]], D) else C3Run.rowDeficit(a, i, seq[0], D)
        }
        // 推奨の並びは完成した窓の中を数えない（[C3Run.wantFires]）＝セル j は、いちばん長い相手の長さ m で j±(m−1) に始まる窓まで影響する。
        var m = D
        for (q in c3Covers[f][e]) m = maxOf(m, c3Lists[f][q].seq.size)
        val js0 = maxOf(0, j - m + 1); val js1 = minOf(T - D, if (fbd) j else j + m - 1)
        if (useBits && js0 <= js1 && c3InRange[f][e]) {
            // 窓の開始日 js の集合をビットで持つ。
            val range = ((-1L) ushr (63 - (js1 - js0))) shl js0
            return java.lang.Long.bitCount((if (fbd) c3FullMask(i, seq) else c3WantMask(i, f, e)) and range).toLong()
        }
        var sub = 0L
        var js = js0
        while (js <= js1) {
            val fire = if (fbd) C3Run.matchAt(a[i], js, seq) else C3Run.wantFires(a[i], js, seq, c3Lists[f])
            if (fire) sub += 1   // [統一] #fire 計上。重みは soft 集約で適用
            js++
        }
        return sub
    }

    private fun c1All(): Long {
        var tot = 0L
        for (e in p.cons1.indices) { val c = p.cons1[e]
            for (i in 0 until S) {
                // [統一] 担当不可は対象外(チェッカーと一致)
                val v = if (p.c1Applies(i, c.shiftIdx)) C1Cost.rowCost(a[i], c.shiftIdx, c.day1, c.day2) else 0L
                c1Cur[e * S + i] = v; tot += v
            }
        }
        return tot
    }

    private fun c2All(): Long {
        var tot = 0L
        // [監査#5] 担当不可の職員は対象外（チェッカーと同一条件）
        for (c in p.cons2) for (i in 0 until S) {
            if (!p.canDo(i, c.shiftIdx)) continue
            tot += if (cntSS[i][c.shiftIdx] < c.count) 1L else 0L
        }
        return tot
    }

    private fun c41All(): Long {
        var tot = 0L
        for (c in p.cons41) for (j in 0 until T) {
            var z = 0
            for (i in 0 until S) if (p.sgrp[i] == c.groupIdx && a[i][j] == c.shiftIdx) z++
            tot += if (z < c.l || c.u < z) 1L else 0L
        }
        return tot
    }

    private fun c42All(): Long {
        var tot = 0L
        for (c in p.cons42) for (j in 0 until T) {
            var n1 = 0; var n2 = 0
            for (i in 0 until S) {
                if (p.sgrp[i] == c.g1 && a[i][j] == c.s1) n1++
                if (p.sgrp[i] == c.g2 && a[i][j] == c.s2) n2++
            }
            tot += c42PairCount(c.g1 == c.g2 && c.s1 == c.s2, n1, n2)
        }
        return tot
    }

    private fun c41sAll(): Long {
        var tot = 0L
        for (c in p.cons41s) for (j in 0 until T) {
            var z = 0
            for (i in 0 until S) if (p.ssk[i] == c.groupIdx && a[i][j] == c.shiftIdx) z++
            tot += if (z < c.l || c.u < z) 1L else 0L
        }
        return tot
    }

    private fun c42sAll(): Long {
        var tot = 0L
        for (c in p.cons42s) for (j in 0 until T) {
            var n1 = 0; var n2 = 0
            for (i in 0 until S) {
                if (p.ssk[i] == c.g1 && a[i][j] == c.s1) n1++
                if (p.ssk[i] == c.g2 && a[i][j] == c.s2) n2++
            }
            tot += c42PairCount(c.g1 == c.g2 && c.s1 == c.s2, n1, n2)
        }
        return tot
    }

    private fun c3All(list: List<C3>, fbd: Boolean): Long {
        var sub = 0L
        for (c in list) {
            val seq = c.seq; val D = seq.size
            if (D == 0) continue
            // [HF507] non-forbidden single-shift run -> run deficit (per staff whole-row)
            if (!fbd && C3Run.isSingleShiftSeq(seq)) {
                for (i in 0 until S) sub += C3Run.rowDeficit(a, i, seq[0], D)
                continue
            }
            for (i in 0 until S) {
                var j = 0
                while (j <= T - D) {
                    val fire = if (fbd) C3Run.matchAt(a[i], j, seq) else C3Run.wantFires(a[i], j, seq, list)
                    if (fire) sub += 1   // [統一] #fire 計上。重みは soft 集約で適用
                    j++
                }
            }
        }
        return sub
    }

    private fun prefAll(): Long {
        var h = 0L
        for (i in 0 until S) for (j in 0 until T) {
            val w = p.wish[i][j]; if (w >= 0 && p.canDo(i, w) && a[i][j] != w) h++
        }
        return h
    }

    private fun c3wAll(): Long {
        if (p.c3wBan == null) return 0L
        var h = 0L
        for (i in 0 until S) for (j in 0 until T) if (p.c3wBanned(i, j, a[i][j])) h++
        return h
    }

    private fun extWishAll(): Long {
        if (!p.hasExtBan) return 0L
        var h = 0L
        for (i in 0 until S) for (j in 0 until T) if (p.extWishBanned(i, j, a[i][j])) h++
        return h
    }

    /** [3.318.0] 担当できないシフトに就いているセル数（checker の "groupViol" と同一条件）。 */
    private fun groupViolAll(): Long {
        var h = 0L
        for (i in 0 until S) for (j in 0 until T) {
            val k = a[i][j]; if (k in 0 until K && !p.canDo(i, k)) h++
        }
        return h
    }

    private fun ctAll(): Long {
        var h = 0L
        for (i in 0 until S) for (k in 0 until K) h += rangeViol(i, k, cntSS[i][k])
        return h
    }

    /** [統一apt] 1セル(staff i, shift k)の適切回数偏差。L1 |n-t|。UnifiedViolationChecker の "apt" と一致。 */
    private fun aptViol(i: Int, k: Int, n: Int): Long {
        val t = p.apt[i][k]
        return if (t >= 0) kotlin.math.abs(n - t).toLong() else 0L
    }
    private fun aptAll(): Long {
        var h = 0L
        for (i in 0 until S) for (k in 0 until K) h += aptViol(i, k, cntSS[i][k])
        return h
    }

    /** [統一fair/3.538.0] 群g・シフトk の公平化偏差。staff [special] のカウントに [delta] を加味（preview用）。
     *  `Problem.fairDevOfBucket` を呼ぶだけ（達成率モード、全員に基準が無ければ従来の生回数round(平均)方式）。
     *  UnifiedViolationChecker の "fair" と一致。 */
    private fun fairDevAt(g: Int, k: Int, special: Int, delta: Int): Long {
        val all = p.groupMembers[g]
        if (all.size < 2) return 0L
        val sc = fairScratch[g]
        for (pos in all.indices) { val x = all[pos]; sc.counts[pos] = cntSS[x][k] + (if (x == special) delta else 0) }
        return p.fairDevTotal(g, k, sc).toLong()
    }
    private fun fairAll(): Long {
        var h = 0L
        java.util.Arrays.fill(fairCur, 0L)
        for (g in 0 until p.G) for (k in p.bucket[g]) { val v = fairDevAt(g, k, -1, 0); fairCur[g * K + k] = v; h += v }
        return h
    }

    /** [統一weekly/3.345.0] 全職員×全シフトの曜日平準化偏差の総和。wdCnt を単一ソースとし checker/Evaluator と同一。 */
    private fun weeklyAll(): Long {
        var h = 0L
        for (i in 0 until S) for (k in 0 until K) h += weeklyDevOfBucket(wdCnt[i][k]).toLong()
        return h
    }

    private fun covUAll(): Long {
        var t = 0L
        for (j in 0 until T) for (k in 0 until K) t += p.covUCell(k, j, cntDay[k][j]).toLong()
        return t
    }
}
