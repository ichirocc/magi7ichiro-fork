package com.magi.app.v6

import com.magi.app.model.MagiState

/**
 * [3.328.0/外部レビュー → 3.330.0 で ViewModel から移動] 勤務表の意味を決める入力すべての指紋。
 *
 * **何に使うか**（安全機構が2つ、この値の正しさに乗っている）:
 *  - 研磨診断（C1頭打ち・回数固定の却下記録）の鮮度判定。観測したときの入力と今の入力が違えば、
 *    その診断はもう「今の設定の話」ではないので出さない。
 *  - 背景で走らせた最適化の結果を当ててよいかの照合。実行中に別のデータを開く・取り込むと、
 *    結果が別の入力に対して計算されたものになる。
 *
 * **意図的に読まないフィールド**（`MagiState` の27個のうちこの3つだけ。残り24個は全部読む）:
 *  - `schedule`＝盤面。診断は「この盤面のもの」を盤面ハッシュで別に見ており、結果の適用では
 *    盤面が変わるのは当然。ここに混ぜると結果の照合が必ず不一致になって使えなくなる。
 *  - `shiftColors`＝表示色。エンジンに影響しない。
 *  - `extras`＝まだモデル化していない項目を往復のために持っているだけ。エンジンに影響しない。
 *
 * **書き忘れると安全機構が黙って効かなくなる**（変えたのに気づけず古い診断・古い結果が通る）ので、
 * `StateFingerprintTest` が入力の族ごとに「変えたら指紋も変わる」ことを固定している。
 * `MagiState` にフィールドを足したら、ここと そのテストの両方に足すこと。
 *
 * Android に依存しない純関数＝ホスト JVM でテストできる（ViewModel に置いていた間はできなかった）。
 */
object StateFingerprint {
    /** 行の区切り。可変長の行を素通しで連結すると、構造が違うのに同じ値になる。 */
    private const val ROW = 0x5F3759DFL

    fun of(st: MagiState): Long {
        var h = -3750763034362895579L
        fun mix(v: Long) { h = h * 1099511628211L + v }
        fun txt(t: String?) { if (t == null) mix(0) else { for (c in t) mix(c.code.toLong()); mix(1) } }
        txt(st.startDate); txt(st.endDate); mix(if (st.use2Patterns) 1 else 0)
        // [外部レビュー N2] role（休みとして扱う）も読む。旧: 休みの付け替え・OFFだけの変更で指紋が変わらなかった。
        mix(12); mix(st.shifts.size.toLong())
        for (sh in st.shifts) { txt(sh.name); txt(sh.kigou); txt(sh.need1); txt(sh.need2); mix(sh.role.ordinal.toLong()) }
        // 一覧ごとに識別子と件数を混ぜる。旧: グループとスキルグループの境界が無く、1 件を一方から他方へ移しても指紋が一致した。
        mix(13); mix(st.groups.size.toLong()); for (g in st.groups) { txt(g.name); txt(g.kigou) }
        mix(14); mix(st.skillGroups.size.toLong()); for (g in st.skillGroups) { txt(g.name); txt(g.kigou) }
        mix(15); mix(st.staff.size.toLong())
        for (p in st.staff) { txt(p.name); mix(p.groupIdx.toLong()); mix(p.skillIdx.toLong()); mix(p.id.toLong()) }
        // [3.333.0/外部レビュー] 行の境界を混ぜる。旧は行を素通しで連結していたので
        //   `[[1,1],[0]]` と `[[1],[1,0]]` が同じ値になり、担当可否の構造が違うのに指紋が一致した。
        for (row in st.groupShift) { for (v in row) mix(v.toLong()); mix(ROW) }
        for (row in st.groupShiftApt) { for (v in row) txt(v); mix(ROW) }
        // 項目ごとに識別子と件数を混ぜる。旧: 境界が無く、同じ項目を needDay1→needDay2 へ移しても指紋が一致した（外部レビュー OLD-01）。
        mix(7); mix(st.wishes.size.toLong()); for ((k, v) in st.wishes.entries.sortedBy { it.key }) { txt(k); mix(v.toLong()) }
        mix(8); mix(st.staffRange.size.toLong()); for ((k, r) in st.staffRange.entries.sortedBy { it.key }) { txt(k); txt(r.lo); txt(r.hi) }
        mix(9); mix(st.needDay1.size.toLong()); for ((k, v) in st.needDay1.entries.sortedBy { it.key }) { txt(k); txt(v) }
        mix(10); mix(st.needDay2.size.toLong()); for ((k, v) in st.needDay2.entries.sortedBy { it.key }) { txt(k); txt(v) }
        mix(16); mix(st.cons1.size.toLong())
        for (c in st.cons1) { txt(c.day1); txt(c.shiftKigou); txt(c.day2) }
        mix(17); mix(st.cons2.size.toLong())
        for (c in st.cons2) { txt(c.shiftKigou); txt(c.count) }
        // 連続パターンは行の長さが可変。行の境界を入れないと `[["A","B"]]` と `[["A"],["B"]]` が衝突する。
        for (fam in listOf(st.cons3, st.cons3n, st.cons3m, st.cons3mn)) {
            mix(2); for (row in fam) { for (t in row.pattern) txt(t); mix(ROW) }
        }
        for (fam in listOf(st.cons41, st.cons41s)) {
            mix(3); for (c in fam) { txt(c.groupKigou); txt(c.shiftKigou); txt(c.l); txt(c.u) }
        }
        for (fam in listOf(st.cons42, st.cons42s)) {
            mix(4); for (c in fam) { txt(c.g1Kigou); txt(c.g2Kigou); txt(c.s1Kigou); txt(c.s2Kigou) }
        }
        mix(5); for (c in st.cons3w) { txt(c.wishKigou); txt(c.prevKigou) }
        // [#41] 手動固定。無いときは混ぜない（固定の無いデータの指紋は従来と同じ値）。
        if (st.manualPins.isNotEmpty()) {
            mix(6); for (m in st.manualPins.sortedWith(compareBy({ it.staff }, { it.day }))) { mix(m.staff.toLong()); mix(m.day.toLong()); mix(m.shift.toLong()) }
        }
        // シフトの間隔。無いときは混ぜない（行の無いデータの指紋は従来と同じ値）。
        if (st.consGap.isNotEmpty()) {
            mix(12); for (c in st.consGap) { txt(c.shiftKigou); txt(c.days) }
        }
        // 指定シフト以外の日。無いときは混ぜない。
        if (st.consFreeDay.isNotEmpty()) {
            mix(18); for (c in st.consFreeDay) { txt(c.groupKigou); for (k in c.shifts) txt(k); mix(ROW); txt(c.period); txt(c.min) }
        }
        if (st.consAllHands.isNotEmpty()) {
            mix(19); for (c in st.consAllHands) { txt(c.groupKigou); for (k in c.shifts) txt(k); mix(ROW); txt(c.period); txt(c.days) }
        }
        // 拡張希望（最適化器の候補を変える）。無いときは混ぜない。
        if (st.extWishes.isNotEmpty()) {
            mix(11); for (e in st.extWishes) { mix(e.staff.toLong()); for (d in e.days) txt(d); mix(ROW); for (k in e.shifts) txt(k); mix(ROW) }
        }
        return h
    }

    /**
     * 盤面の内容から決まる指紋（書き出し・操作ログ・「計算中に盤面が変わったか」の照合）。行数・各行の長さ・各値を 1 つずつ強く混ぜる
     * （2026-10-28 外部レビュー No.1: 旧 `h*31+v` は行の区切りも大きさも混ぜず、`[1,0]` と `[0,31]` のように作りの上で衝突した）。
     */
    fun ofBoard(schedule: Array<IntArray>): Long {
        var h = 1125899906842597L
        fun step(v: Long) { h = (h xor (v * -7046029254386353131L)) * -4658895280553007687L; h = h xor (h ushr 31) }
        step(schedule.size.toLong())
        for (row in schedule) { step(BOARD_ROW + row.size); for (v in row) step(v.toLong()) }
        return h
    }

    private const val BOARD_ROW = 1L shl 40
}
