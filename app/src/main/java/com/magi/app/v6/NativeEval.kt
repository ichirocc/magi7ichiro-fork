package com.magi.app.v6

/**
 * [ネイティブ加速 Stage2] Problem → JNI 平坦配列の変換と、C++ 評価器の実行時パリティ照合。
 * 配列レイアウトは magi_native.cpp の nativeCreateProblem と厳密に一致させること。
 */
object NativeEval {

    /** Problem を平坦化してネイティブハンドルを作る。使用後は必ず NativeBridge.nativeDestroyProblem。 */
    fun createHandle(p: Problem): Long {
        if (!NativeBridge.available) return 0L
        val s = p.S; val t = p.T; val k = p.K; val g = p.G
        // [3.603.0] JNI meta 配列は Int 固定＝休が無い設定は -1 を渡す（C++ 側の「休なし」センチネルと同じ扱い）。
        val meta = intArrayOf(s, t, k, g, p.restIdx ?: -1, p.dow0, if (p.use2) 1 else 0, 0)   // meta[7]＝旧 quantitativeRangeEval（P2d で撤去、ABI のため 0 固定）
        val staff = IntArray(2 * s) { if (it < s) p.sgrp[it] else p.ssk[it - s] }
        val canDo = IntArray(s * k)
        for (i in 0 until s) for (kk in 0 until k) canDo[i * k + kk] = if (p.canDo(i, kk)) 1 else 0
        val wish = IntArray(s * t)
        for (i in 0 until s) for (j in 0 until t) wish[i * t + j] = p.wish[i][j]
        val needs = IntArray(2 * k * t)
        for (kk in 0 until k) for (j in 0 until t) {
            needs[kk * t + j] = p.need1[kk][j]
            needs[k * t + kk * t + j] = p.need2[kk][j]
        }
        val ranges = IntArray(3 * s * k)
        for (i in 0 until s) for (kk in 0 until k) {
            ranges[i * k + kk] = p.rangeLo[i][kk]
            ranges[s * k + i * k + kk] = p.rangeHi[i][kk]
            ranges[2 * s * k + i * k + kk] = p.apt[i][kk]
        }
        val cons = ArrayList<Int>(64)
        cons.add(p.cons1.size); p.cons1.forEach { cons.add(it.day1); cons.add(it.shiftIdx); cons.add(it.day2) }
        cons.add(p.cons2.size); p.cons2.forEach { cons.add(it.shiftIdx); cons.add(it.count) }
        cons.add(p.cons41.size); p.cons41.forEach { cons.add(it.groupIdx); cons.add(it.shiftIdx); cons.add(it.l); cons.add(it.u) }
        cons.add(p.cons42.size); p.cons42.forEach { cons.add(it.g1); cons.add(it.s1); cons.add(it.g2); cons.add(it.s2) }
        cons.add(p.cons41s.size); p.cons41s.forEach { cons.add(it.groupIdx); cons.add(it.shiftIdx); cons.add(it.l); cons.add(it.u) }
        cons.add(p.cons42s.size); p.cons42s.forEach { cons.add(it.g1); cons.add(it.s1); cons.add(it.g2); cons.add(it.s2) }
        cons.add(p.cons3w.size); p.cons3w.forEach { cons.add(it.wishIdx); cons.add(it.prevIdx) }
        // [#41] 手動固定 [nPin,(i,j,k)*]（採点は読まず、盤面へ書く手の判定 wishLockedN/lockToN だけが読む）。
        val pins = ArrayList<Int>()
        for (i in 0 until s) for (j in 0 until t) if (p.pin[i][j] >= 0) { pins.add(i); pins.add(j); pins.add(p.pin[i][j]) }
        cons.add(pins.size / 3); cons.addAll(pins)
        // 拡張希望の禁止 [nBan,(i,j,k)*]（採点の extWish＝3.653.0 と、盤面へ書く手の判定 extBanned が読む）。
        val bans = ArrayList<Int>()
        if (p.hasExtBan) for (i in 0 until s) for (j in 0 until t) for (kk in 0 until k) if (p.extWishBanned(i, j, kk)) { bans.add(i); bans.add(j); bans.add(kk) }
        cons.add(bans.size / 3); cons.addAll(bans)
        // 日の上限 0 で置かないセル [nCap,(i,j,k)*]（ABI 12。盤面へ書く手の判定だけが読み、採点は読まない）。
        val capBans = ArrayList<Int>()
        if (p.dayCapZero != null) for (i in 0 until s) for (j in 0 until t) for (kk in 0 until k) if (p.dayCapBanned(i, j, kk)) { capBans.add(i); capBans.add(j); capBans.add(kk) }
        cons.add(capBans.size / 3); cons.addAll(capBans)
        // シフトの間隔 [nGap,(si,days)*]（ABI 13）。
        cons.add(p.consGap.size); p.consGap.forEach { cons.add(it.shiftIdx); cons.add(it.days) }
        // 指定シフト以外の日 [nFd,(g, nx, x*, nw, (a,b,req)*)*]（ABI 14）。
        cons.add(p.consFreeDay.size)
        for (c in p.consFreeDay) {
            cons.add(c.groupIdx)
            val xs = (0 until k).filter { c.banned[it] }
            cons.add(xs.size); cons.addAll(xs)
            cons.add(c.wins.size / 3); c.wins.forEach { cons.add(it) }
        }
        // 全員がそろう日 [nAh,(g, nx, x*, nw, (a,b,req)*)*]（ABI 15、形は指定シフト以外の日と同じ）。
        cons.add(p.consAllHands.size)
        for (c in p.consAllHands) {
            cons.add(c.groupIdx)
            val xs = (0 until k).filter { c.banned[it] }
            cons.add(xs.size); cons.addAll(xs)
            cons.add(c.wins.size / 3); c.wins.forEach { cons.add(it) }
        }
        val c3 = ArrayList<Int>(64)
        for (fam in listOf(p.cons3, p.cons3n, p.cons3m, p.cons3mn)) {
            c3.add(fam.size)
            for (row in fam) { c3.add(row.seq.size); row.seq.forEach { c3.add(it) } }
        }
        val bucket = ArrayList<Int>(g * 4)
        for (gg in 0 until g) {
            val b = p.bucket.getOrNull(gg) ?: IntArray(0)
            bucket.add(b.size); b.forEach { bucket.add(it) }
        }
        val h = NativeBridge.nativeCreateProblem(
            meta, staff, canDo, wish, needs, ranges,
            cons.toIntArray(), c3.toIntArray(), bucket.toIntArray(),
        )
        // [#50] 採点の重みは方式で切り替わる（Kotlin の評価器と同じ表を渡す。既定の方式なら C++ の既定と同じ値）。
        if (h != 0L) NativeBridge.nativeSetSoftWeights(h, ObjectiveWeights.soft().toLongArray())
        return h
    }

    fun flatten(schedule: Array<IntArray>): IntArray {
        val s = schedule.size; val t = if (s > 0) schedule[0].size else 0
        val out = IntArray(s * t)
        for (i in 0 until s) System.arraycopy(schedule[i], 0, out, i * t, t)
        return out
    }

    fun unflatten(flat: IntArray, s: Int, t: Int): Array<IntArray> =
        Array(s) { i -> IntArray(t) { j -> flat[i * t + j] } }

    /**
     * 実行時パリティ照合: C++ fullEval と Kotlin Evaluator.fullEvalParts を同一盤面で比較。
     * 戻り値は診断ログ用の1行（null=ネイティブ不可）。不一致の場合も内容を返す（呼び出し側が
     * ネイティブ経路を無効化する判断に使う）。
     */
    fun parityCheck(p: Problem, schedule: Array<IntArray>): ParityResult? {
        if (!NativeBridge.available) return null
        val handle = runCatching { createHandle(p) }.getOrDefault(0L)
        if (handle == 0L) return null
        try {
            // [3.282.0/新領域ログ監査] flatten(Kotlin側の盤面コピー)は計測の外へ。旧: t0 が flatten より前に
            //   取られ、C++側の計測値に flatten＋JNI往復のコールド1回分が混入＝実機ログで「C++ 87µs vs
            //   Kotlin 47µs」とネイティブが遅く見える誤誘導を生んでいた（実スループットはホストベンチで
            //   C++ ×1.9〜2.2。単発値である旨のログ限定句は V6FinalPort 側で併記）。
            val flat = flatten(schedule)
            val t0 = System.nanoTime()
            val native = NativeBridge.nativeFullEval(handle, flat)
            val t1 = System.nanoTime()
            val kotlinBd = HashMap<String, Long>()
            val kotlin = Evaluator(p).fullEvalParts(schedule, kotlinBd)
            val t2 = System.nanoTime()
            // [MAGI-003] 合計だけだと、重みの同じ 2 族が +1／−1 ずれても一致に見える（優先順位の方式は段ごとに重みが同じ）＝族ごとにも比べる。
            val familyDiffs = if (native.size < 2 + MirrorKeys.all.size) listOf("族別の量なし") else
                MirrorKeys.all.withIndex().mapNotNull { (f, k) ->
                    val c = native[2 + f]; val kt = kotlinBd[k] ?: 0L
                    if (c == kt) null else "$k C++$c≠Kotlin$kt"
                }
            return ParityResult(
                match = native.size >= 2 && native[0] == kotlin[0] && native[1] == kotlin[1] && familyDiffs.isEmpty(),
                familyDiffs = familyDiffs,
                nativeHard = native.getOrElse(0) { -1L }, nativeSoft = native.getOrElse(1) { -1L },
                kotlinHard = kotlin[0], kotlinSoft = kotlin[1],
                nativeUs = (t1 - t0) / 1000, kotlinUs = (t2 - t1) / 1000,
            )
        } finally {
            NativeBridge.nativeDestroyProblem(handle)
        }
    }

    data class ParityResult(
        val match: Boolean,
        val familyDiffs: List<String> = emptyList(),
        val nativeHard: Long, val nativeSoft: Long,
        val kotlinHard: Long, val kotlinSoft: Long,
        val nativeUs: Long, val kotlinUs: Long,
    )
}
