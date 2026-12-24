package com.magi.app.v6

/**
 * [HF507] c3 run-mode helpers — faithful port of the Web `_isSingleShiftSeq` / `_c3RunDeficit`
 * (magi_v6_web.html). For a non-forbidden single-shift c3 sequence (e.g. D-D-D meaning "want a
 * run of L consecutive days of shift k"), the penalty is the run deficit `sum over runs of
 * max(0, L - r)` rather than the per-window count. This matches the authoritative Web fullEval
 * (run-mode default ON) and yields the "true" deficit instead of the span-multiplied count.
 */
object C3Run {

    /** True iff [seq] is a non-empty run of the same shift index (D-D-D / 休-休 ...). */
    fun isSingleShiftSeq(seq: IntArray): Boolean {
        if (seq.isEmpty()) return false
        for (l in 1 until seq.size) if (seq[l] != seq[0]) return false
        return true
    }

    /**
     * Run deficit for staff [i]'s row over shift [k] wanting runs of length [L]:
     * scan consecutive assigned days; each run of length r (1 <= r < L) adds (L - r).
     * Identical scan to the Web `_c3RunDeficit` (bitmask there; row scan here).
     */
    fun rowDeficit(a: Array<IntArray>, i: Int, k: Int, L: Int): Long {
        val row = a[i]
        val t = row.size
        var sub = 0L
        var r = 0
        var j = 0
        while (j <= t) {
            val on = j < t && row[j] == k
            if (on) {
                r++
            } else if (r > 0) {
                val d = L - r
                if (d > 0) sub += d.toLong()
                r = 0
            }
            j++
        }
        return sub
    }
    /** 職員の行 [row] で、日 [js] から [seq] がそのまま並んでいるか（[js] + 長さ ≤ 月の日数のときだけ呼ぶ）。 */
    fun matchAt(row: IntArray, js: Int, seq: IntArray): Boolean {
        for (l in seq.indices) if (row[js + l] != seq[l]) return false
        return true
    }

    /** [list] のうち、[seq] と同じシフトで始まる複数シフトの並び（[seq] 自身を含む）の添字。完成した窓の中を互いに数えない相手。 */
    fun coverRules(list: List<C3>, seq: IntArray): IntArray =
        list.indices.filter { val s = list[it].seq; s.isNotEmpty() && s[0] == seq[0] && !isSingleShiftSeq(s) }.toIntArray()

    /** 日 [js] が、[list] の「シフト [first] で始まる複数シフトの並び」のどれかが完成した窓の中（先頭の日を含む）にあるか。 */
    private fun covered(row: IntArray, js: Int, first: Int, list: List<C3>): Boolean {
        for (c in list) {
            val s = c.seq
            if (s.isEmpty() || s[0] != first || isSingleShiftSeq(s)) continue
            for (l in s.indices) { val st = js - l; if (st >= 0 && st + s.size <= row.size && matchAt(row, st, s)) return true }
        }
        return false
    }

    /**
     * 複数シフトの推奨の並び（c3・c3m）で、日 [js] の窓を 1 件と数えるか: 先頭が一致して並び全体は一致しない窓。
     * ただし、同じ族 [list]（[seq] を含む）で同じシフトから始まる並びが完成した窓の中は数えない
     * （自分の並び＝3.727.102、別の並び＝3.727.177）。[js] ≤ 月の日数 − 長さ。
     */
    fun wantFires(row: IntArray, js: Int, seq: IntArray, list: List<C3>): Boolean =
        row[js] == seq[0] && !covered(row, js, seq[0], list)

    /** [wantFires] のビット版の部品: 開始日の集合 [full] で完成した長さ [d] の窓に入る日の集合（先頭の日を含む）。 */
    fun coverMask(full: Long, d: Int): Long {
        var covered = 0L
        for (l in 0 until d) covered = covered or (full shl l)
        return covered
    }
}
