package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 「この期間に、この人たちを指定シフト以外にできる日」を探す（3.727.145、画面の［言葉で日を探す（端末内 AI）］）。
 * 勤務表は変えない＝読むだけ。各日・各人について、①いまのシフトがすでに指定以外 ②同じ日の誰かとの入れ替えで指定以外にでき、
 * 必須違反が増えない（[HardDelta]、日のシフト別人数は不変）③希望・手動固定でふさがっている／置ける入れ替えが無い、を判定する。
 */
object DayFinder {
    enum class Kind { ALREADY, SWAP, BLOCKED }

    /** [staff] の日 [day] の判定。SWAP は [shift] へ、相手 [partner] は今の自分のシフトへ。 */
    data class Cell(val staff: Int, val kind: Kind, val shift: Int = -1, val partner: Int = -1)
    data class DayResult(val day: Int, val cells: List<Cell>) {
        val ok: Int get() = cells.count { it.kind != Kind.BLOCKED }
    }

    fun find(state: MagiState, schedule: Array<IntArray>, staff: List<Int>, days: IntRange, exclude: Set<Int>): List<DayResult> {
        val p = Problem(state)
        val work = normalizeSchedule(schedule, p)
        val out = ArrayList<DayResult>()
        for (j in days) {
            if (j !in 0 until p.T) continue
            out += DayResult(j, staff.filter { it in 0 until p.S }.map { i -> cellFor(p, work, i, j, exclude) })
        }
        // 全員を指定以外にできる日を先に、同じなら入れ替えの少ない日を先に、同じなら早い日
        return out.sortedWith(compareByDescending<DayResult> { it.ok }.thenBy { r -> r.cells.count { it.kind == Kind.SWAP } }.thenBy { it.day })
    }

    private fun cellFor(p: Problem, work: Array<IntArray>, i: Int, j: Int, exclude: Set<Int>): Cell {
        val x = work[i][j]
        if (x in 0 until p.K && x !in exclude) return Cell(i, Kind.ALREADY, x)
        if (p.wishLocked(i, j)) return Cell(i, Kind.BLOCKED)
        for (k in 0 until p.K) {
            if (k in exclude || k == x || !p.mayPlaceAt(i, j, k)) continue
            for (q in 0 until p.S) {
                if (q == i || work[q][j] != k || p.wishLocked(q, j) || (x in 0 until p.K && !p.mayPlaceAt(q, j, x))) continue
                val cand = work.copy2D()
                cand[i][j] = k; cand[q][j] = x
                if (HardDelta.delta(p, work, cand) <= 0) return Cell(i, Kind.SWAP, k, q)
            }
        }
        return Cell(i, Kind.BLOCKED)
    }
}
