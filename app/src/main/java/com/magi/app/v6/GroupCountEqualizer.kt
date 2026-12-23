package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * グループ内の回数を、採点の fair と同じ物差しでそろえる（画面の「グループ内の回数をそろえる」、希望の反映と同じく利用者が押して上書きする操作）。
 * 手は同じ日の 2 人のシフトの入れ替え＝日ごとのシフト別人数は変わらない。1 組ずつの段は同じグループの 2 人だけ（グループのシフト別合計も不変）、
 * 焼きなましは別のグループの人とも入れ替える（グループの合計が動き、fair の基準＝重み付き中央値も手ごとに動く）。
 * ずれは採点の fair と同じ値（達成率＝個人の範囲・適切回数の目標の中の位置をそろえる）。最も減る入れ替えから当てる。当てない手:
 * 希望・手動固定のマス、置けないシフト（`mayPlaceAt`）、個人の下限・上限から外れる（すでに外れている側はそれ以上悪くしない）、必須違反が増える。
 * 要調整（c1・並び・曜日など）は悪くなってもよい（利用者決定）。[shifts] を渡すとそのシフトの回数だけをそろえる（ほかのシフトの回数は
 * 入れ替えで動くことがあるが、個人の下限・上限は守る）。1 組ずつ当てて止まったら、月全体の入れ替えを焼きなましで探す（[anneal]、
 * 別のグループの人との入れ替えも使う＝グループの合計が動くので、ずれは毎回数え直す [groupDev]）。
 */
object GroupCountEqualizer {
    /** [noTarget]＝選んだシフトにそろえる対象の (グループ,シフト) が 1 つも無かった（2 人以上で比べる組が無い＝何もしていない）。
     *  「対象はあるがこれ以上そろえられない」（swaps=0）と呼び出し側が見分けるための印。 */
    data class Result(val schedule: Array<IntArray>, val swaps: Int, val spreadBefore: Long, val spreadAfter: Long, val noTarget: Boolean = false)

    /** グループ×シフトごとの対象（2 人以上）。母集団は採点の fair と同じ「置ける人、またはいまそのシフトに入っている人」
     *  （`fairDevOfBucket`。旧: 置ける人だけ＝上限 0 なのに入っている人と置ける人の 2 人の組を、fair は数えるのにそろえる側が外していた）。
     *  シフトを選ばない・対象が 1 人以下なら null。 */
    internal fun eligible(p: Problem, shifts: Set<Int>?, cnt: Array<IntArray>): Array<Array<IntArray?>> =
        Array(p.groupMembers.size) { g ->
            val m = p.groupMembers[g]
            Array(p.K) { k ->
                if (m.size < 2 || (shifts != null && k !in shifts) || k !in p.bucket[g]) null
                else m.filter { p.mayPlace(it, k) || cnt[it][k] > 0 }.toIntArray().takeIf { it.size >= 2 }
            }
        }

    /** グループ g・シフト k のずれ＝採点の fair と同じ値（`Problem.fairDevOfBucket`）。 */
    private fun groupDev(p: Problem, g: Int, k: Int, cnt: Array<IntArray>): Double =
        p.fairDevOfBucket(g, k, members = false) { x -> cnt[x][k] }.total.toDouble()

    private fun totalDev(p: Problem, elig: Array<Array<IntArray?>>, cnt: Array<IntArray>): Long {
        var d = 0.0
        for (g in elig.indices) for (k in 0 until p.K) if (elig[g][k] != null) d += groupDev(p, g, k, cnt)
        return Math.round(d)
    }

    private const val ANNEAL_ITERS = 400_000
    /** ［ブースト］の焼きなましの手数（3.727.160）。実データ 2027-01 で既定 40 万手より偏りが 1〜6 減り、時間は約 4 倍（1→4〜5 秒）。 */
    const val BOOST_ANNEAL_ITERS = 2_000_000
    private const val ANNEAL_RUNS = 3

    /**
     * 1 組ずつの入れ替えでは範囲や禁止の並びにかかって進めないとき用の焼きなまし（月全体、2 人の入れ替え・3 人の回し・前後 2 日をまとめた入れ替え。相手は別のグループの人も）。
     * 途中は個人の範囲を外れても必須が増えてもよい（罰として数える）が、採るのは「各 (職員,シフト) の範囲からの外れ量が元以下・
     * 必須が元以下」の盤面のうち、目標からのずれがいちばん小さいものだけ。よりそろった盤面が見つかれば [work] を書き換えて true。
     */
    private fun anneal(p: Problem, work: Array<IntArray>, cnt0: Array<IntArray>, elig: Array<Array<IntArray?>>, iters: Int, seed: Long, fastCool: Boolean,
                       shouldStop: () -> Boolean = { false }): Boolean {
        // 手は 1 手ごとに無作為に作る（全部を先に並べると 30 人・31 日で数十万件になる）: 2 人の同じ日の入れ替え・3 人の回し・
        // 同じ 2 人の前後 2 日をまとめた入れ替えを等しい割合で。1 人目はグループから、相手は半分は同じグループ・半分は誰でも
        // （同じグループの中だけでは禁止の並びや希望で動けない回数を、別のグループの人との入れ替えで動かす。12 月の実データで
        // 厳密に解くと、同じグループだけの最小のずれ 719 に対し別のグループとも入れ替えると 119）。希望・手動固定のマスに当たる手は捨てる。日ごとの人数は変わらない。
        val groups = p.groupMembers.filter { it.size >= 2 }
        if (groups.isEmpty() || p.T == 0) return false
        val pairW = groups.map { it.size * (it.size - 1) / 2 }
        val pairTotal = pairW.sum()
        val cnt = Array(p.S) { cnt0[it].copyOf() }
        fun lo(i: Int, k: Int) = p.rangeLo[i][k].let { if (it == Int.MIN_VALUE) 0 else it }
        fun out(i: Int, k: Int, n: Int) = maxOf(0, lo(i, k) - n) + p.rangeHi[i][k].let { if (it == Int.MAX_VALUE) 0 else maxOf(0, n - it) }
        val out0 = Array(p.S) { i -> IntArray(p.K) { k -> out(i, k, cnt[i][k]) } }
        val groupOf = IntArray(p.S) { -1 }.also { a -> p.groupMembers.forEachIndexed { g, m -> for (i in m) a[i] = g } }
        /** 範囲の外れ量のうち元を超えた分。 */
        fun excess(i: Int, k: Int, n: Int) = maxOf(0, out(i, k, n) - out0[i][k])
        var devCur = 0.0
        for (g in elig.indices) for (k in 0 until p.K) if (elig[g][k] != null) devCur += groupDev(p, g, k, cnt)
        val tg = IntArray(24); val tk = IntArray(24)   // この手で変わる (グループ,シフト)
        var exCur = 0
        var hardCur = 0   // 元からの必須の増減
        val cur = work.copy2D()
        val bits = C3nBitScan.usable(p)   // 64 日以内＝禁止の並びをビットで数える（30 人・31 日が業務の上限）
        val masks = if (bits) Array(p.S) { C3nBitScan.buildRowMask(p, cur[it]) } else emptyArray()
        val old2 = Array(2) { IntArray(2) }; val old3 = Array(2) { IntArray(3) }   // 日ごとの元の値（2 人・3 人）
        var bestDev = devCur
        var best: Array<IntArray>? = null
        val rnd = java.util.Random(seed)
        val t0 = 1.0; val t1 = 0.02
        val cool = Math.pow(t1 / t0, 1.0 / iters); var temp = t0
        val wEx = 2.0; val wHard = 20.0
        val ci = IntArray(12); val ck = IntArray(12); val cd = IntArray(12)   // この手での (職員,シフト) ごとの回数の増減
        val locked = BooleanArray(p.S * p.T) { p.wishLocked(it / p.T, it % p.T) }   // 希望・手動固定（毎手引くと重い）
        val who2 = IntArray(2); val who3 = IntArray(3); val day1 = IntArray(1); val day2 = IntArray(2)
        for (step in 0 until iters) {
            if ((step and 1023) == 0 && shouldStop()) break   // 停止の合図を約 1,000 手ごとに見る（それまでの最良は残す）
            temp *= cool
            var gi = rnd.nextInt(pairTotal); var g = 0
            while (gi >= pairW[g]) { gi -= pairW[g]; g++ }
            val m = groups[g]
            val kind = rnd.nextInt(3)
            val n = if (kind == 1 && m.size >= 3) 3 else 2
            val who = if (n == 2) who2 else who3
            who[0] = m[rnd.nextInt(m.size)]
            val wide = rnd.nextBoolean()   // 相手を誰からでも選ぶ
            fun pick() = if (wide) rnd.nextInt(p.S) else m[rnd.nextInt(m.size)]
            do { who[1] = pick() } while (who[1] == who[0])
            if (n == 3) do { who[2] = pick() } while (who[2] == who[0] || who[2] == who[1])
            val d1 = rnd.nextInt(p.T)
            val days = if (kind == 2 && p.T >= 2) {
                var d2: Int
                do { d2 = rnd.nextInt(p.T) } while (d2 == d1)
                day2[0] = d1; day2[1] = d2; day2
            } else { day1[0] = d1; day1 }
            var lockHit = false
            for (d in days) for (t in 0 until n) if (locked[who[t] * p.T + d]) lockHit = true
            if (lockHit) continue
            var ok = true; var moved = false; var nc = 0
            for (d in days) {
                for (t in 0 until n) {
                    val from = cur[who[t]][d]; val to = cur[who[(t + 1) % n]][d]
                    if (from !in 0 until p.K || to !in 0 until p.K) { ok = false; break }
                    if (from == to) continue
                    if (!p.mayPlaceAt(who[t], d, to)) { ok = false; break }
                    for (q in 0..1) {
                        val i = who[t]; val k = if (q == 0) from else to; val dd = if (q == 0) -1 else 1
                        var e = 0
                        while (e < nc && !(ci[e] == i && ck[e] == k)) e++
                        if (e == nc) { ci[nc] = i; ck[nc] = k; cd[nc] = 0; nc++ }
                        cd[e] += dd
                    }
                    moved = true
                }
                if (!ok) break
            }
            if (!ok || !moved) continue
            var dDev = 0.0; var dEx = 0
            for (e in 0 until nc) {
                val i = ci[e]; val k = ck[e]; val dd = cd[e]
                if (dd == 0) continue
                dEx += excess(i, k, cnt[i][k] + dd) - excess(i, k, cnt[i][k])
            }
            var nt = 0
            for (e in 0 until nc) {
                val g = groupOf[ci[e]]; val k = ck[e]
                if (cd[e] == 0 || g < 0 || elig[g][k] == null) continue
                var seen = false
                for (q in 0 until nt) if (tg[q] == g && tk[q] == k) seen = true
                if (!seen) { tg[nt] = g; tk[nt] = k; nt++ }
            }
            if (nt > 0) {
                for (q in 0 until nt) dDev -= groupDev(p, tg[q], tk[q], cnt)
                for (e in 0 until nc) cnt[ci[e]][ck[e]] += cd[e]
                for (q in 0 until nt) dDev += groupDev(p, tg[q], tk[q], cnt)
                for (e in 0 until nc) cnt[ci[e]][ck[e]] -= cd[e]
            }
            // その場で当てて、必須の差は変わった日だけ数える（同じ日の並べ替え＝日の人数は不変。2 日は 1 日ずつ当てて足す）
            var dHard = 0
            for ((di, d) in days.withIndex()) {
                val o = (if (n == 2) old2 else old3)[di]
                for (t in 0 until n) o[t] = cur[who[t]][d]
                for (t in 0 until n) {
                    cur[who[t]][d] = o[(t + 1) % n]
                    if (bits) C3nBitScan.move(p, masks[who[t]], d, o[t], o[(t + 1) % n])
                }
                dHard += if (bits) HardDelta.sameDayPermutationDeltaBits(p, cur, masks, d, who, o)
                    else HardDelta.sameDayPermutationDelta(p, cur, d, who, o)
            }
            val df = dDev + wEx * dEx + wHard * dHard
            if (df <= 0 || rnd.nextDouble() < Math.exp(-df / temp)) {
                for (e in 0 until nc) cnt[ci[e]][ck[e]] += cd[e]
                devCur += dDev; exCur += dEx; hardCur += dHard
                if (exCur == 0 && hardCur <= 0 && devCur < bestDev - 1e-9) {
                    bestDev = devCur
                    best = (best ?: Array(p.S) { IntArray(p.T) }).also { bb -> for (i in 0 until p.S) cur[i].copyInto(bb[i]) }
                }
            } else for (di in days.indices.reversed()) {
                val d = days[di]; val o = (if (n == 2) old2 else old3)[di]
                for (t in 0 until n) {
                    if (bits) C3nBitScan.move(p, masks[who[t]], d, cur[who[t]][d], o[t])
                    cur[who[t]][d] = o[t]
                }
            }
            if (fastCool) temp *= cool
        }
        val bb = best ?: return false
        for (i in 0 until p.S) bb[i].copyInto(work[i])
        return true
    }

    /** [dropIdleSwaps] がまとめて戻す入れ替えの単位の数の上限（1 つ戻すと個人の範囲を外れるとき、打ち消す単位を足していく深さ＋1）。 */
    private const val DROP_CHAIN_UNITS = 4
    /** [dropIdleSwaps] の「まとめて戻す」試行の回数の上限（暴走の歯止め。実データ・同梱データの実測では 1 回の呼び出しで 800 回未満）。 */
    private const val DROP_CHAIN_TRIES = 20_000

    /**
     * そろえた盤面 [bb] から、そろえる対象のずれに効いていない入れ替えを押す前の盤面 [base] へ戻す（[bb] を書き換え、戻したマスの数を返す）。
     * 焼きなましは対象の回数を変えない手も必ず受理し、最良盤面は盤面全体の写し＝選んだシフトと無関係なマスが入れ替わったまま返っていた。
     * 戻す単位は「同じ日の中で閉じた入れ替え」（2 人の交換・3 人以上の回し）＝戻しても日ごとのシフト別人数は変わらない。
     * 戻すのは、そろえる対象のずれが増えず・各 (職員,シフト) の範囲からの外れ量が増えず・必須が増えない単位だけ。1 つでは個人の範囲を
     * 外れる単位は、その回数を打ち消す別の単位と合わせて（[DROP_CHAIN_UNITS] 個まで）、ずれ・必須で戻せない単位は同じ人を含む別の単位と
     * 2 つで試す。順は日→職員の昇順で固定（乱数なし＝決定的）。探索そのものは変えない＝ずれは焼きなましの最良より悪くならない。
     * 実測（2027-01 の実データと同梱 3 件 × シフトの選び方 5 通り × 種 5 つ、boost あり＝100 回）: ずれは 100 回とも同じ、
     * 押す前から変わったマスは平均 48.0→39.4（選んでいないシフトどうしのマスは 19.4→13.6）、必須は不変、所要は最大 53 ms。
     * 不採用: 対象の回数を変えない手を捨てる案は 100 回中 27 回でずれが悪くなった（無関係な入れ替えが次の手の足場になっている）。
     */
    internal fun dropIdleSwaps(p: Problem, base: Array<IntArray>, bb: Array<IntArray>, elig: Array<Array<IntArray?>>,
                               shouldStop: () -> Boolean = { false }): Int {
        val units = ArrayList<IntArray>()   // 単位ごとのマス（職員×T＋日）
        for (d in 0 until p.T) {
            val changed = (0 until p.S).filter { base[it][d] != bb[it][d] }
            if (changed.isEmpty()) continue
            val used = BooleanArray(p.S)
            for (a in changed) {   // 2 人の交換を先に（いちばん小さい単位）
                if (used[a]) continue
                val b = changed.firstOrNull { it > a && !used[it] && base[it][d] == bb[a][d] && bb[it][d] == base[a][d] } ?: continue
                used[a] = true; used[b] = true
                units.add(intArrayOf(a * p.T + d, b * p.T + d))
            }
            for (s in changed) {   // 残りは回し: 行き先のシフトを元に持っていた人をたどり、閉じたところで 1 単位に切る
                if (used[s]) continue
                val path = ArrayList<Int>(); path.add(s); used[s] = true
                while (path.isNotEmpty()) {
                    val to = bb[path.last()][d]
                    val q = path.indexOfFirst { base[it][d] == to }
                    if (q >= 0) {
                        units.add(IntArray(path.size - q) { path[q + it] * p.T + d })
                        while (path.size > q) path.removeAt(path.size - 1)
                    } else {
                        val nx = changed.firstOrNull { !used[it] && base[it][d] == to } ?: break   // 閉じない残りは戻さない
                        used[nx] = true; path.add(nx)
                    }
                }
            }
        }
        if (units.isEmpty()) return 0
        val cnt = counts(p, bb)
        fun out(i: Int, k: Int, n: Int): Int {
            val lo = p.rangeLo[i][k].let { if (it == Int.MIN_VALUE) 0 else it }; val hi = p.rangeHi[i][k]
            return maxOf(0, lo - n) + (if (hi == Int.MAX_VALUE) 0 else maxOf(0, n - hi))
        }
        val groupOf = IntArray(p.S) { -1 }.also { a -> p.groupMembers.forEachIndexed { g, m -> for (i in m) a[i] = g } }
        val prev = bb.copy2D()   // 必須の差を数える相手（戻すたびに追従させる）
        val done = BooleanArray(units.size)
        var reverted = 0
        var failI = 0; var failK = 0; var failUp = false   // 範囲で戻せなかった (職員,シフト) と、回数が上限を超える側か
        /** [cells] をまとめて戻せるなら戻して 0。戻せないときは理由: 1＝個人の範囲、2＝ずれ、3＝必須。 */
        fun tryRevert(cells: IntArray): Int {
            val touched = LinkedHashMap<Int, Int>()   // 回数の変わる (職員×K＋シフト) → 戻す前の範囲からの外れ量
            for (c in cells) {
                val i = c / p.T; val d = c % p.T
                for (k in intArrayOf(bb[i][d], base[i][d])) touched.getOrPut(i * p.K + k) { out(i, k, cnt[i][k]) }
            }
            fun toBase() { for (c in cells) { val i = c / p.T; val d = c % p.T; cnt[i][bb[i][d]]--; cnt[i][base[i][d]]++ } }
            fun toCur() { for (c in cells) { val i = c / p.T; val d = c % p.T; cnt[i][bb[i][d]]++; cnt[i][base[i][d]]-- } }
            toBase()
            for ((x, o) in touched) {
                val i = x / p.K; val k = x % p.K
                if (out(i, k, cnt[i][k]) > o) {
                    failI = i; failK = k; failUp = p.rangeHi[i][k] != Int.MAX_VALUE && cnt[i][k] > p.rangeHi[i][k]
                    toCur(); return 1
                }
            }
            val buckets = LinkedHashSet<Int>()   // ずれの変わりうる (グループ×K＋シフト)
            for (x in touched.keys) { val g = groupOf[x / p.K]; val k = x % p.K; if (g >= 0 && elig[g][k] != null) buckets.add(g * p.K + k) }
            if (buckets.isNotEmpty()) {
                var after = 0.0; for (b in buckets) after += groupDev(p, b / p.K, b % p.K, cnt)
                toCur()
                var before = 0.0; for (b in buckets) before += groupDev(p, b / p.K, b % p.K, cnt)
                if (after > before + 1e-9) return 2
                toBase()
            }
            for (c in cells) bb[c / p.T][c % p.T] = base[c / p.T][c % p.T]
            if (HardDelta.delta(p, prev, bb) > 0) {
                for (c in cells) bb[c / p.T][c % p.T] = prev[c / p.T][c % p.T]
                toCur(); return 3
            }
            for (c in cells) prev[c / p.T][c % p.T] = bb[c / p.T][c % p.T]
            reverted += cells.size
            return 0
        }
        var tries = DROP_CHAIN_TRIES
        /** 単位の組 [set] をまとめて戻す。戻せなければ、あと [more] 個まで単位を足して試す。 */
        fun chain(set: IntArray, more: Int): Boolean {
            var n = 0; for (u in set) n += units[u].size
            val cells = IntArray(n); n = 0
            for (u in set) for (c in units[u]) cells[n++] = c
            val why = tryRevert(cells)
            if (why == 0) { for (u in set) done[u] = true; return true }
            if (more == 0 || --tries <= 0 || shouldStop()) return false
            if (why == 1) {   // 個人の範囲: その (職員,シフト) の回数を逆へ動かす単位を足す
                val i = failI; val k = failK; val up = failUp
                for (v in units.indices) {
                    if (done[v] || v in set) continue
                    if (units[v].none { c -> c / p.T == i && (if (up) bb[i][c % p.T] == k else base[i][c % p.T] == k) }) continue
                    if (chain(set + v, more - 1)) return true
                }
            } else if (set.size == 1) {   // ずれ・必須: 同じ人を含む単位と 2 つで
                val u = set[0]
                for (v in units.indices) {
                    if (done[v] || v == u) continue
                    if (units[u].none { a -> units[v].any { b -> a / p.T == b / p.T } }) continue
                    if (chain(intArrayOf(u, v), 0)) return true
                }
            }
            return false
        }
        var again = true
        while (again && !shouldStop()) {
            again = false
            for (u in units.indices) if (!done[u] && tryRevert(units[u]) == 0) { done[u] = true; again = true }   // まず 1 つずつ（安い）
            if (!again) for (u in units.indices) if (!done[u] && chain(intArrayOf(u), DROP_CHAIN_UNITS - 1)) again = true
        }
        return reverted
    }

    private fun counts(p: Problem, s: Array<IntArray>) = Array(p.S) { i -> IntArray(p.K).also { c -> for (k in s[i]) if (k in 0 until p.K) c[k]++ } }


    fun apply(state: MagiState, schedule: Array<IntArray>, shifts: Set<Int>? = null, maxSwaps: Int = 2_000,
              annealIters: Int = ANNEAL_ITERS, seed: Long = 1L, boost: Boolean = false, shouldStop: () -> Boolean = { false }): Result {
        // ［ブースト］は既定の手数の走りに「足す」（置き換えない）。旧: 既定の 6 本を手数の違う別の 6 本へ置き換えていた＝
        //   同じ種でも既定より悪く終わりえた。既定の走りを先に同じ種で行い、長い走りは厳密によいときだけ採る＝既定より悪くならない。
        val boostIters = if (boost && annealIters > 0) maxOf(annealIters, BOOST_ANNEAL_ITERS) else 0
        val p = Problem(state)
        val work = normalizeSchedule(schedule, p)
        val input = work.copy2D()   // 押す前の盤面（焼きなましのあと、ずれに効いていない入れ替えをここへ戻す）
        val cnt = counts(p, work)
        val elig = eligible(p, shifts, cnt)
        val before = totalDev(p, elig, cnt)
        if (elig.all { row -> row.all { it == null } }) return Result(work, 0, before, before, noTarget = true)   // そろえる (グループ,シフト) が無い
        fun movable(i: Int, j: Int) = !p.wishLocked(i, j)   // 希望固定と手動固定
        /** 回数 n→n+d で、個人の範囲からの外れ量が増えないか。 */
        fun rangeOk(i: Int, k: Int, d: Int): Boolean {
            val lo = p.rangeLo[i][k].let { if (it == Int.MIN_VALUE) 0 else it }
            val hi = p.rangeHi[i][k]
            fun out(n: Int) = maxOf(0, lo - n) + (if (hi == Int.MAX_VALUE) 0 else maxOf(0, n - hi))
            val n = cnt[i][k]
            return out(n + d) <= out(n)
        }
        val groupOf = IntArray(p.S) { -1 }.also { a -> p.groupMembers.forEachIndexed { g, m -> for (i in m) a[i] = g } }
        val devNow = Array(elig.size) { DoubleArray(p.K) }   // 1 巡ごとのグループ×シフトのずれ（入れ替え前）
        /** a・b（同じグループ）の同じ日の入れ替え x↔y で、そのグループの x・y のずれ（fair）がどれだけ変わるか（負＝そろう）。 */
        fun swapGain(a: Int, b: Int, x: Int, y: Int): Double {
            val g = groupOf[a]
            if (g < 0) return 0.0
            val ks = listOf(x, y).filter { elig[g][it] != null }
            if (ks.isEmpty()) return 0.0
            var before = 0.0; for (k in ks) before += devNow[g][k]
            cnt[a][x]--; cnt[a][y]++; cnt[b][x]++; cnt[b][y]--
            var after = 0.0; for (k in ks) after += groupDev(p, g, k, cnt)
            cnt[a][x]++; cnt[a][y]--; cnt[b][x]--; cnt[b][y]++
            return after - before
        }
        data class Cand(val gain: Double, val a: Int, val b: Int, val d: Int)
        var swaps = 0
        while (swaps < maxSwaps && !shouldStop()) {
            for (g in elig.indices) for (k in 0 until p.K) devNow[g][k] = if (elig[g][k] != null) groupDev(p, g, k, cnt) else 0.0
            val cands = ArrayList<Cand>()
            for (m in p.groupMembers) {
                if (m.size < 2) continue
                for (ai in m.indices) for (bi in ai + 1 until m.size) {
                    val a = m[ai]; val b = m[bi]
                    for (d in 0 until p.T) {
                        val x = work[a][d]; val y = work[b][d]
                        if (x == y || x !in 0 until p.K || y !in 0 until p.K || !movable(a, d) || !movable(b, d)) continue
                        if (!p.mayPlaceAt(a, d, y) || !p.mayPlaceAt(b, d, x)) continue
                        // a: x−1・y+1、b: x+1・y−1（負＝目標へ近づく）
                        val gain = swapGain(a, b, x, y)
                        if (gain > -1e-9) continue
                        if (!rangeOk(a, x, -1) || !rangeOk(a, y, 1) || !rangeOk(b, x, 1) || !rangeOk(b, y, -1)) continue
                        cands.add(Cand(gain, a, b, d))
                    }
                }
            }
            if (cands.isEmpty()) break
            cands.sortWith(compareBy<Cand> { it.gain }.thenBy { it.a }.thenBy { it.b }.thenBy { it.d })
            var done = false
            for (c in cands) {
                val x = work[c.a][c.d]; val y = work[c.b][c.d]
                val prev = work.copy2D()
                work[c.a][c.d] = y; work[c.b][c.d] = x
                if (HardDelta.delta(p, prev, work) > 0) { work[c.a][c.d] = x; work[c.b][c.d] = y; continue }
                cnt[c.a][x]--; cnt[c.a][y]++; cnt[c.b][x]++; cnt[c.b][y]--
                swaps++; done = true
                break
            }
            if (!done) break
        }
        // 焼きなましは乱数で行き着く先が揺れるので、種を変えて ANNEAL_RUNS 回走らせ、いちばんそろった盤面を採る。冷やし方は 2 通り
        //   （速く冷やす＝有効な手で 2 回、ゆっくり＝1 手 1 回で t1 に届く）を両方走らせる。速いほうを先に走らせ同点は先を残す＝速いほうだけより悪くならない。
        var bestRun: Array<IntArray>? = null; var bestRunDev = totalDev(p, elig, cnt)
        //   ずれがすでに 0 なら探さない（採るのは厳密に小さいときだけ＝0 より良い盤面は無く、結果は変わらない）。
        //   手数の段は既定 → ブースト（boost のときだけ、既定と同じ手数なら重ねない）。既定の段は boost の有無で同じ種・同じ順＝
        //   boost なしの結果は変わらず、boost ありは既定の結果を候補に含む。
        val phases = if (annealIters <= 0) emptyList() else if (boostIters > annealIters) listOf(annealIters, boostIters) else listOf(annealIters)
        search@ for (iters in phases) for (run in 0 until ANNEAL_RUNS) for (fastCool in listOf(true, false)) {
            if (bestRunDev <= 0L || shouldStop()) break@search
            val w = work.copy2D()
            if (!anneal(p, w, cnt, elig, iters, seed + run, fastCool, shouldStop)) continue
            val dv = totalDev(p, elig, counts(p, w))
            if (dv < bestRunDev) { bestRunDev = dv; bestRun = w }
        }
        bestRun?.let { bb ->
            dropIdleSwaps(p, input, bb, elig, shouldStop)   // そろえる対象に効いていない入れ替えは結果に残さない
            var changed = 0
            for (i in 0 until p.S) for (j in 0 until p.T) if (bb[i][j] != input[i][j]) changed++
            swaps = (changed + 1) / 2   // 押す前から変わったマスの数で数えた入れ替えの組数（3 人の回しは 2 組と数える。1 組ずつの段の分も含む）
            for (i in 0 until p.S) bb[i].copyInto(work[i])
            for (i in 0 until p.S) { cnt[i].fill(0); for (k in work[i]) if (k in 0 until p.K) cnt[i][k]++ }
        }
        return Result(work, swaps, before, totalDev(p, elig, cnt))
    }

    /** ［そろえて組み直す］の結果。[board]＝組み直した盤面（改善が無ければ開始の盤面）、[accepted]＝CP-SAT で採った部分の数。
     *  [ran]＝組み直し（CP-SAT）を実際に走らせたか。固定する回数が 1 件も無くて走らせなかったときだけ false
     *  （呼び出し側が「組み直しました」と言わないための印）。 */
    class Resolved(val board: Array<IntArray>, val before: ViolationReport, val after: ViolationReport, val accepted: Long, val wallMs: Long,
                   val ran: Boolean = true,
                   /** 空きマスがあるために回数を固定しなかった人の数（[unfixedForEmpty]。表示用＝計算には使わない）。 */
                   val unfixedStaff: Int = 0)

    /** [fixedCounts] が空きマス（-1）のために回数を固定しなかった人の数: 2 人以上のグループにいて、固定の対象のシフト
     *  （グループの担当のシフト、[shifts] があればその中）が 1 つ以上あり、盤面に空きマスがある人。読み取りだけ。 */
    internal fun unfixedForEmpty(p: Problem, board: Array<IntArray>, shifts: Set<Int>?): Int {
        val hit = BooleanArray(p.S)
        for ((g, m) in p.groupMembers.withIndex()) {
            if (m.size < 2 || p.bucket[g].none { shifts == null || it in shifts }) continue
            for (i in m) if (board[i].any { it !in 0 until p.K }) hit[i] = true
        }
        return hit.count { it }
    }

    /** 固定する回数（S×K、-1 は固定しない）。fair が数える組（2 人以上のグループ×担当のシフト）だけ＝1 人のグループの人まで固定しても
     *  fair は変わらず組み直しの余地だけ減る。 */
    internal fun fixedCounts(p: Problem, board: Array<IntArray>, shifts: Set<Int>?): IntArray {
        val fix = IntArray(p.S * p.K) { -1 }
        val cnt = counts(p, board)
        for ((g, m) in p.groupMembers.withIndex()) {
            if (m.size < 2) continue
            // 空きマス（-1）のある人は固定しない: CP-SAT はマスを必ずどれかのシフトで埋めるので、回数を固定すると解なしになる。
            for (k in p.bucket[g]) if (shifts == null || k in shifts) for (i in m) if (board[i].none { it !in 0 until p.K }) fix[i * p.K + k] = cnt[i][k]
        }
        return fix
    }

    /** 個人の下限・上限からの外れ量が [start] より増えた (職員,シフト) の数。下限・上限の「ある・なし」は採点
     *  （[UnifiedViolationChecker] の low/high）と同じ: 下限は設定あり・0 でない・担当できるシフトだけ、上限は設定ありだけ。
     *  CP-SAT の側の同じ条件は `magi_cpsat::countWindowKeepingRange`（回数 ∈ [min(lo,n0), max(hi,n0 + 空きマス数)]）。
     *  [start] に空きマス（-1）のある人は、組み直しがそのマスを必ず埋めるので、上限の側は空きマスの数だけ広げて見る
     *  （広げないと、空きマスを埋めただけの盤面を丸ごと捨てる）。空きマスが無ければ「外れ量が増えた」と同じ。 */
    internal fun rangeOutGrown(p: Problem, start: Array<IntArray>, cand: Array<IntArray>): Int {
        val c0 = counts(p, start); val c1 = counts(p, cand)
        var grown = 0
        for (i in 0 until p.S) {
            val empty = start[i].count { it !in 0 until p.K }
            for (k in 0 until p.K) {
                val lo = p.rangeLo[i][k]; val hi = p.rangeHi[i][k]
                val n0 = c0[i][k]; val n1 = c1[i][k]
                val low = lo != Int.MIN_VALUE && lo != 0 && p.canDoHas[i][k] && n1 < minOf(lo, n0)
                val high = hi != Int.MAX_VALUE && n1 > maxOf(hi, n0 + empty)
                if (low || high) grown++
            }
        }
        return grown
    }

    /** [board] の [shifts]（null は全シフト）の各人の回数を固定して CP-SAT で解き直す（`magi_cpsat::Options::fixCounts`）。
     *  開始の盤面より悪くはならない。固定していない (職員,シフト) も、個人の下限・上限からの外れ量は開始の盤面より増やさない
     *  （[rangeOutGrown]）。CP-SAT が使えないビルド・作れない問題では null。 */
    fun resolveKeepingCounts(state: MagiState, board: Array<IntArray>, shifts: Set<Int>?, maxSeconds: Double,
                             threads: Int, seed: Long = 1L, shouldStop: () -> Boolean): Resolved? {
        val p = cachedProblem(state)
        val start = normalizeSchedule(board, p)
        val fix = fixedCounts(p, start, shifts)
        val before = UnifiedViolationChecker.check(state, start)
        // 固定する回数が 1 件も無い（そろえる対象なし・全員に空きマス）ときは組み直さない: 固定なしで解くと
        //   「回数を固定して組み直す」の約束に反する全面の組み直しになる。開始の盤面をそのまま返す（CP-SAT は呼ばない）。
        if (fix.all { it < 0 }) return Resolved(start, before, before, 0L, 0L, ran = false)
        val unfixed = unfixedForEmpty(p, start, shifts)
        val t0 = EngineClock.nowMs()
        val out = CpsatResolve.run(p, start, maxSeconds, threads, seed, fixCounts = fix, shouldStop = shouldStop) ?: return null
        val cand = out.board
        val after = UnifiedViolationChecker.check(state, cand)
        // CP-SAT の採否はチェッカーと同値の採点だが、回数の一致と悪化なしをここでも確かめる（多重防御）。
        val keeps = (0 until p.S).all { i ->
            val c = IntArray(p.K); for (k in cand[i]) if (k in 0 until p.K) c[k]++
            (0 until p.K).all { k -> fix[i * p.K + k] < 0 || c[k] == fix[i * p.K + k] }
        }
        // 個人の下限・上限からの外れ量を増やした盤面は採らない（シートの説明「個人の下限・上限は守ります」。CP-SAT の側も同じ条件を
        //   制約に入れている＝ここは制約が効かなかったときの番兵）。
        val inRange = rangeOutGrown(p, start, cand) == 0
        return if (keeps && inRange && !betterReport(before, after)) Resolved(cand, before, after, out.accepted, EngineClock.nowMs() - t0, unfixedStaff = unfixed)
        else Resolved(start, before, before, 0L, EngineClock.nowMs() - t0, unfixedStaff = unfixed)
    }
}
