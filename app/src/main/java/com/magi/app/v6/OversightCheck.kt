package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * 人が見落としやすい点（3.727.149）: 採点の外で、勤務表を人が見たときに気づきにくい偏りを数える。読むだけ・採点に入れない。
 * しきい値は置かず、項目ごとに「いちばん外れた人・日」を全体の中央値と並べて返す（中央値と同じなら返さない）。
 * 勤務＝休以外で、どこかの日に必要人数があるシフト（有給など人数の無いシフトは休みと同じに数える）。
 */
object OversightCheck {
    sealed interface Finding {
        /** 最長の連勤（[from] から [days] 日）。 */
        data class LongRun(val staff: Int, val days: Int, val from: Int, val median: Int) : Finding
        /** シフト [shift] の回数が担当できる人の中でいちばん多い人と少ない人。 */
        data class ShiftSpread(val shift: Int, val most: Int, val mostCount: Int, val least: Int, val leastCount: Int) : Finding
        /** 土日の休みがいちばん少ない人。 */
        data class FewWeekendsOff(val staff: Int, val count: Int, val median: Int) : Finding
        /** 前後を勤務に挟まれた 1 日だけの休みがいちばん多い人。 */
        data class ScatteredOff(val staff: Int, val count: Int, val median: Int) : Finding
        /** 勤務の人数がいちばん少ない日。 */
        data class ThinDay(val day: Int, val working: Int, val median: Int) : Finding
        /** スキルグループ [skill] の誰も勤務していない日。 */
        data class SkillGap(val skill: Int, val days: List<Int>) : Finding
    }

    fun find(st: MagiState, sched: Array<IntArray>): List<Finding> {
        val p = cachedProblem(st)
        val s = sched.size
        val t = st.dayCount
        if (s == 0 || t == 0) return emptyList()
        val work = BooleanArray(st.shifts.size) { k -> k != p.restIdx && p.need1.getOrNull(k)?.any { it > 0 } == true }
        fun works(i: Int, j: Int) = sched[i].getOrNull(j)?.let { it >= 0 && work.getOrElse(it) { false } } == true
        val out = ArrayList<Finding>()

        val runs = IntArray(s); val runFrom = IntArray(s)
        for (i in 0 until s) {
            var len = 0
            for (j in 0 until t) {
                len = if (works(i, j)) len + 1 else 0
                if (len > runs[i]) { runs[i] = len; runFrom[i] = j - len + 1 }
            }
        }
        maxOf(runs)?.let { i -> if (runs[i] > median(runs)) out += Finding.LongRun(i, runs[i], runFrom[i], median(runs)) }

        var best: Finding.ShiftSpread? = null
        for (k in work.indices) {
            if (!work[k]) continue
            val able = (0 until s).filter { p.canDoHas.getOrNull(it)?.getOrNull(k) == true }
            if (able.size < 2) continue
            val cnt = able.associateWith { i -> (0 until t).count { sched[i][it] == k } }
            val most = able.maxByOrNull { cnt.getValue(it) }!!; val least = able.minByOrNull { cnt.getValue(it) }!!
            val gap = cnt.getValue(most) - cnt.getValue(least)
            if (gap > 1 && gap > (best?.let { it.mostCount - it.leastCount } ?: 0)) best = Finding.ShiftSpread(k, most, cnt.getValue(most), least, cnt.getValue(least))
        }
        best?.let { out += it }

        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        if (start != null) {
            val weekend = (0 until t).filter { start.plusDays(it.toLong()).dayOfWeek.value >= 6 }
            if (weekend.isNotEmpty()) {
                val off = IntArray(s) { i -> weekend.count { !works(i, it) } }
                minOf(off)?.let { i -> if (off[i] < median(off)) out += Finding.FewWeekendsOff(i, off[i], median(off)) }
            }
        }

        val single = IntArray(s) { i -> (1 until t - 1).count { j -> !works(i, j) && works(i, j - 1) && works(i, j + 1) } }
        maxOf(single)?.let { i -> if (single[i] > median(single)) out += Finding.ScatteredOff(i, single[i], median(single)) }

        val per = IntArray(t) { j -> (0 until s).count { works(it, j) } }
        minOf(per)?.let { j -> if (per[j] < median(per)) out += Finding.ThinDay(j, per[j], median(per)) }

        for (g in st.skillGroups.indices) {
            val members = (0 until s).filter { st.staff.getOrNull(it)?.skillIdx == g }
            if (members.isEmpty()) continue
            val gaps = (0 until t).filter { j -> members.none { works(it, j) } }
            if (gaps.isNotEmpty()) out += Finding.SkillGap(g, gaps)
        }
        return out
    }

    /** 下側の中央値（整数）。 */
    private fun median(a: IntArray): Int = a.sorted()[(a.size - 1) / 2]
    /** 最大値の位置（同じなら先頭）。 */
    private fun maxOf(a: IntArray): Int? = a.indices.maxByOrNull { a[it] }
    /** 最小値の位置（同じなら先頭）。 */
    private fun minOf(a: IntArray): Int? = a.indices.minByOrNull { a[it] }
}
