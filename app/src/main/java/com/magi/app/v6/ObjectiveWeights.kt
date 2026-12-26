package com.magi.app.v6

/** [#50、docs/weightless_objective.md §7.2] 採点の方式。WEIGHTS＝今の重み（エンジン単体の既定）、PRIORITY＝段の並びを近似する重み（アプリの既定）。 */
enum class ObjectiveMethod { WEIGHTS, PRIORITY }

/**
 * 採点に使う重み（評価器・差分評価・チェッカーの weightedScore・修復の見積り・C++）。方式で切り替わる。
 * 違反の色・重なりの優先（表示）は方式に関わらず [MirrorKeys.weights] のまま（2026-11-06 ユーザー決定「色は今のまま」）。
 *
 * PRIORITY の重み（2026-11-06 ユーザー確定、HF77）: 必須（T0）は今のまま、T1（low・c1・high・c3mn・freeDay・allHands）＝200、
 * T2（c3・c3m・c41・c42・c41s・c42s・gap）＝20、T3（weekly）＝1、fair＝50（3.727.80、旧 20）、c2・apt＝20（3.727.87、旧 1）、covO＝50（3.727.97、段は T3 のまま）。根拠は §7.5 の 2 腕比較。
 */
object ObjectiveWeights {
    @Volatile var method: ObjectiveMethod = ObjectiveMethod.WEIGHTS

    private val priority: Map<String, Double> = LinkedHashMap(MirrorKeys.weights).also { m ->
        for (f in TierObjective.tiers[1]) m[f] = 200.0
        for (f in TierObjective.tiers[2]) m[f] = 20.0
        for (f in TierObjective.tiers[3]) m[f] = 1.0
        // fair（グループ内の公平化）は 50（2026-11-13 ユーザー明示指示「50」、HF77。旧 20）。段の鍵の段（T3）は変えない＝重みだけ。
        m["fair"] = 50.0
        // 個人の合計（c2）と目安の回数との差（apt）は 20（2026-11-15 ユーザー明示指示「20」、HF77。旧 1）。段は T3 のまま。
        m["c2"] = 20.0
        m["apt"] = 20.0
        // 人員過剰（covO）は 50（2026-11-17 ユーザー明示指示「50」、HF77。旧 1）。余った人を偏り（fair 50）より軽く扱わない。段は T3 のまま。
        m["covO"] = 50.0
    }

    fun table(m: ObjectiveMethod = method): Map<String, Double> = if (m == ObjectiveMethod.PRIORITY) priority else MirrorKeys.weights

    /** 公平化／適切回数の 6% 許容（[PolishGate.aptFairSoftTolerance]）を使える方式か。PRIORITY では apt/fair の重さを採点表の値
     *  （fair 50・apt 20）で決めるので、採否に別の許容を重ねない（2026-11-09 ユーザー指示「優先順位のときは自動で OFF」）。 */
    fun allowsAptFairTolerance(m: ObjectiveMethod = method): Boolean = m != ObjectiveMethod.PRIORITY

    /** 族 1 つの採点の重み（[MirrorKeys.weightOf] の採点版。aptLow/aptHigh は apt）。研磨・修復の見積りが読む。 */
    fun of(family: String): Double = when (family) {
        "aptLow", "aptHigh" -> table()["apt"] ?: 0.0
        else -> table()[family] ?: 0.0
    }

    /** SOFT の族ごとの重み（Long）。評価器と差分評価がホットパスで読む。 */
    class Soft(private val t: Map<String, Double>) {
        private fun w(f: String): Long = t.getValue(f).also { check(it == Math.floor(it)) { "$f の重み $it は整数でない" } }.toLong()
        @JvmField val c1 = w("c1"); @JvmField val c2 = w("c2"); @JvmField val c3 = w("c3"); @JvmField val c3m = w("c3m"); @JvmField val c3mn = w("c3mn")
        @JvmField val c41 = w("c41"); @JvmField val c42 = w("c42"); @JvmField val c41s = w("c41s"); @JvmField val c42s = w("c42s")
        @JvmField val covO = w("covO"); @JvmField val low = w("low"); @JvmField val high = w("high")
        @JvmField val apt = w("apt"); @JvmField val fair = w("fair"); @JvmField val weekly = w("weekly")
        @JvmField val covU = w("covU"); @JvmField val gap = w("gap"); @JvmField val freeDay = w("freeDay")
        @JvmField val allHands = w("allHands")
        /** C++ へ渡す並び（`magi_native.cpp` の `SoftW` と同じ順）。 */
        fun toLongArray(): LongArray = longArrayOf(c1, c2, c3, c3m, c3mn, c41, c42, c41s, c42s, covO, low, high, apt, fair, weekly, covU, gap, freeDay, allHands)
    }

    private val softWeights = Soft(MirrorKeys.weights)
    private val softPriority = Soft(priority)

    fun soft(m: ObjectiveMethod = method): Soft = if (m == ObjectiveMethod.PRIORITY) softPriority else softWeights
}
