package com.magi.app.v6

/**
 * 全員がそろう日（族 allHands、SOFT）。期間（窓）ごとに、グループの全員が [AllHands.banned] 以外のシフトに就いている日
 * （空きのマスは就いていない）を数え、必要日数に足りない日数を件数にする。必要日数は窓の日数で頭打ち、職員のいないグループは数えない。
 * チェッカー・評価器・差分評価・C++ が同じ式を使う。
 */
object AllHandsRule {
    fun present(x: Int, c: AllHands): Boolean = x >= 0 && x < c.banned.size && !c.banned[x]

    fun allIn(a: Array<IntArray>, members: IntArray, c: AllHands, j: Int): Boolean {
        for (i in members) if (!present(a[i][j], c)) return false
        return true
    }

    fun deficit(a: Array<IntArray>, members: IntArray, c: AllHands): Int {
        if (members.isEmpty()) return 0
        var sum = 0
        val w = c.wins
        var t = 0
        while (t < w.size) {
            var ok = 0
            for (j in w[t]..w[t + 1]) if (allIn(a, members, c, j)) ok++
            if (ok < w[t + 2]) sum += w[t + 2] - ok
            t += 3
        }
        return sum
    }

    /** 足りない窓ごとに、いちばんそろいに近い日（出勤していない人が最も少ない日、同数なら早い日）の出勤していない人のマス（直す候補）。 */
    fun violatingCells(a: Array<IntArray>, members: IntArray, c: AllHands, out: (Int, Int) -> Unit) {
        if (members.isEmpty()) return
        val w = c.wins
        var t = 0
        while (t < w.size) {
            var ok = 0; var best = -1; var bestAbsent = Int.MAX_VALUE
            for (j in w[t]..w[t + 1]) {
                var absent = 0
                for (i in members) if (!present(a[i][j], c)) absent++
                if (absent == 0) ok++ else if (absent < bestAbsent) { bestAbsent = absent; best = j }
            }
            if (ok < w[t + 2] && best >= 0) for (i in members) if (!present(a[i][best], c)) out(i, best)
            t += 3
        }
    }
}
