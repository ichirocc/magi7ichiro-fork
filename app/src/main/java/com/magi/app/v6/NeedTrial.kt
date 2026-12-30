package com.magi.app.v6

import com.magi.app.model.MagiState
import kotlin.math.roundToInt

/**
 * 必要人数を 1 日・1 シフトだけ 1 人減らして短く解き直し、良くなる所を探す（人手が詰まっている日の試算）。計算だけ＝state・盤面・保存には書かない。
 * 解き直し・比べる元・良くなる境目は [RestCapTrial] と同じ。全部の日は試せないので、先に [candidates] で [MAX_SPOTS] か所にしぼる。
 */
object NeedTrial {
    const val MAX_SPOTS = 8

    data class Spot(val day: Int, val shift: Int)

    /** 1 か所分の結果。[before]/[after]＝その日にそのシフトへ就く人数。 */
    data class Row(val spot: Spot, val before: Int, val after: Int, val hardControl: Int, val hard: Int, val drop: Double) {
        val helps: Boolean get() = hard < hardControl || (hard == hardControl && drop >= RestCapTrial.CLEAR_DROP)
        val dropPercent: Int get() = (drop * 100).roundToInt()
    }

    /** 人数 1 だけを 1 人減らす。人数 2 は残す＝「今の人数でも 1 人少なくてもよい」になる。 */
    fun lowered(state: MagiState, spot: Spot): MagiState {
        val n = Problem(state).need1[spot.shift][spot.day]
        return if (n < 1) state else state.copy(needDay1 = state.needDay1 + ("${spot.shift},${spot.day}" to "${n - 1}"))
    }

    /**
     * 試す所。必要人数ちょうどのシフトから 1 人を外し、その日の中の付け替え（外す人は、別の仕事の人と替わってもよい）だけで
     * 点がどれだけ減るかを量り、減りの大きい順に 1 日 1 か所ずつ選ぶ。未割当のある盤面では空。
     */
    fun candidates(state: MagiState, board: Array<IntArray>, shouldStop: () -> Boolean = { false }): List<Spot> {
        val p = Problem(state)
        val rest = restShiftIndex(state) ?: return emptyList()
        val screen = DeltaScreen(p)
        val b = board.copy2D()
        val base = screen.key(b) ?: return emptyList()
        val covU = ObjectiveWeights.of("covU").toLong()
        val found = ArrayList<Pair<Spot, Long>>()
        for (j in 0 until p.T) {
            if (shouldStop()) return emptyList()
            for (k in 0 until p.K) {
                if (k == rest || !bottleneck(p, k, j, (0 until p.S).count { b[it][j] == k })) continue
                var best = 0L
                // 外した 1 人分の人員不足は、減らした設定では数えない。
                fun tryOff(u: Int) {
                    val old = b[u][j]
                    for (q in p.placeable[u]) {
                        if (q == old || q == k || !p.mayPlaceAt(u, j, q)) continue
                        b[u][j] = q
                        val key = screen.key(b)
                        if (key != null && key[0] - 1 <= base[0]) best = maxOf(best, base[1] - (key[1] - covU))
                    }
                    b[u][j] = old
                }
                for (i in 0 until p.S) {
                    if (b[i][j] != k || p.wishLocked(i, j)) continue
                    tryOff(i)
                    for (u in 0 until p.S) {
                        val v = b[u][j]
                        if (u == i || v == k || v == rest || p.wishLocked(u, j) || !p.mayPlaceAt(i, j, v)) continue
                        b[i][j] = v
                        tryOff(u)
                        b[i][j] = k
                    }
                }
                if (best > 0L) found += Spot(j, k) to best
            }
        }
        return found.sortedByDescending { it.second }.distinctBy { it.first.day }.take(MAX_SPOTS).map { it.first }
    }

    /** 必要人数ちょうどで、人数 1 を減らすと 1 人外せるようになる所か。 */
    private fun bottleneck(p: Problem, k: Int, j: Int, got: Int): Boolean {
        val n1 = p.need1[k][j]
        val n2 = if (p.use2) p.need2[k][j] else -1
        return n1 >= 1 && got == n1 && (n2 < 0 || n2 >= n1)
    }

    fun trySpot(state: MagiState, board: Array<IntArray>, spot: Spot, control: ViolationReport, solver: RestCapTrial.Solver): Row? {
        val s2 = lowered(state, spot)
        val r = solver.solve(s2, Problem(s2), board, UnifiedViolationChecker.check(s2, board)) ?: return null
        val drop = if (control.weightedScore > 0.0) (control.weightedScore - r.report.weightedScore) / control.weightedScore else 0.0
        return Row(spot, board.count { it[spot.day] == spot.shift }, r.board.count { it[spot.day] == spot.shift }, control.hard, r.report.hard, drop)
    }
}
