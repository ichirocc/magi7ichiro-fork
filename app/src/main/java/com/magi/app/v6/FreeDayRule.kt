package com.magi.app.v6

import java.time.LocalDate

/**
 * 指定シフト以外の日（族 freeDay、SOFT）。期間（窓）ごとに、行の中で [FreeDay.banned] でないシフト（空きセルも含む）の日を数え、
 * 必要日数に足りない日数を数える。必要日数は窓の日数で頭打ち（月の端の短い週でも直せる）。
 * チェッカー・評価器・差分評価・C++ が同じ式を使う。
 */
object FreeDayRule {
    fun deficit(row: IntArray, c: FreeDay): Int {
        var sum = 0
        val w = c.wins
        var t = 0
        while (t < w.size) {
            var free = 0
            for (j in w[t]..w[t + 1]) { val x = row[j]; if (x < 0 || x >= c.banned.size || !c.banned[x]) free++ }
            if (free < w[t + 2]) sum += w[t + 2] - free
            t += 3
        }
        return sum
    }

    /** 足りない窓の、指定シフトの日（直す候補のセル）。 */
    fun violatingCells(row: IntArray, c: FreeDay, out: (Int) -> Unit) {
        val w = c.wins
        var t = 0
        while (t < w.size) {
            var free = 0
            for (j in w[t]..w[t + 1]) { val x = row[j]; if (x < 0 || x >= c.banned.size || !c.banned[x]) free++ }
            if (free < w[t + 2]) for (j in w[t]..w[t + 1]) { val x = row[j]; if (x >= 0 && x < c.banned.size && c.banned[x]) out(j) }
            t += 3
        }
    }

    /**
     * 期間の書き方を窓 (開始日, 終了日)（0 始まり・両端含む）へ。区切りはカンマ・読点・空白。
     * 「毎週」＝月曜始まりの各週（1 週目は 1 日目を含む週）、「第N週」、「D」「D-D」「M/D-M/D」（`-`・`〜`・`~`）。
     * 同じ窓は 1 つにまとめる。読めない語があれば null。
     */
    fun windows(period: String, startDate: String, t: Int): List<IntArray>? {
        if (t <= 0) return null
        val start = runCatching { LocalDate.parse(startDate) }.getOrNull()
        val mon0 = start?.let { (it.dayOfWeek.value + 6) % 7 } ?: 0
        fun weekOf(j: Int) = (j + mon0) / 7 + 1
        val weeks = weekOf(t - 1)
        fun week(n: Int): IntArray? {
            if (n !in 1..weeks) return null
            val a = (0 until t).first { weekOf(it) == n }
            val b = (0 until t).last { weekOf(it) == n }
            return intArrayOf(a, b)
        }
        fun day(s: String): Int? {
            val v = s.trim()
            val md = Regex("""(\d{1,2})/(\d{1,2})""").matchEntire(v)
            if (md != null) {
                val m = md.groupValues[1].toInt(); val d = md.groupValues[2].toInt()
                if (start == null) return null
                return (0 until t).firstOrNull { val x = start.plusDays(it.toLong()); x.monthValue == m && x.dayOfMonth == d }
            }
            val d = v.toIntOrNull() ?: return null
            if (start == null) return (d - 1).takeIf { it in 0 until t }
            return (0 until t).firstOrNull { start.plusDays(it.toLong()).dayOfMonth == d }
        }
        val out = ArrayList<IntArray>()
        val tokens = period.split(Regex("""[,、，\s]+""")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        for (raw in tokens) {
            val tok = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC)
            when {
                tok == "毎週" -> for (n in 1..weeks) out += week(n)!!
                Regex("""第(\d+)週""").matches(tok) -> out += week(Regex("""\d+""").find(tok)!!.value.toIntOrNull() ?: return null) ?: return null
                else -> {
                    val parts = tok.split(Regex("""[-〜~～]"""))
                    if (parts.size !in 1..2) return null
                    val a = day(parts[0]) ?: return null
                    val b = if (parts.size == 2) day(parts[1]) ?: return null else a
                    if (b < a) return null
                    out += intArrayOf(a, b)
                }
            }
        }
        return out.distinctBy { it[0] * 1000 + it[1] }.sortedBy { it[0] * 1000 + it[1] }
    }
}
