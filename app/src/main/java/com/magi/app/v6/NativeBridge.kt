package com.magi.app.v6

/**
 * [ネイティブ加速] C++ (NDK) ライブラリ magi_native との JNI 境界。
 *
 * 方針（ユーザー指示「ネイティブ開発言語にして実行速度改善」・ホットパス限定で合意）:
 * - Kotlin 実装（Evaluator/DeltaEvaluator/探索）を常に「正」として残す。
 * - C++ 側はホットパスの高速版。実行時に Kotlin Evaluator と同一盤面のパリティ照合を行い
 *   （NativeEval.parityCheck）、一致した場合のみネイティブ経路を使う。
 * - .so のロード失敗（未同梱ABI・JVMユニットテスト等）は available=false となり、
 *   全経路が従来どおり Kotlin で動く。機能差ゼロ・速度のみの最適化に限定する。
 *
 * Stage2: 平坦化 Problem の受け渡し（nativeCreateProblem）＋ C++ フル評価器（nativeFullEval）。
 */
object NativeBridge {
    /** Kotlin 側が期待する ABI バージョン。C++ 側と不一致ならネイティブ経路を使わない。 */
    const val ABI_VERSION = 16

    /** .so がロードでき、ABI が一致するときだけ true（初回参照時に一度だけ判定）。 */
    val available: Boolean by lazy {
        try {
            System.loadLibrary("magi_native")
            val v = nativeAbiVersion()
            if (v != ABI_VERSION) loadError = "ABI 不一致（.so=$v・アプリ=$ABI_VERSION）"
            v == ABI_VERSION
        } catch (t: Throwable) {
            loadError = "${t.javaClass.simpleName}: ${t.message}".take(240)
            false
        }
    }

    /** 読み込めなかった理由（[available] が false のとき。ログに出して原因を読めるようにする＝3.727.51 の実機ログは「未ロード」としか出なかった）。 */
    @Volatile var loadError: String? = null
        private set

    @JvmStatic
    private external fun nativeAbiVersion(): Int

    /** 平坦化 Problem からネイティブ側の問題を構築（レイアウトは NativeEval.flatten と一致）。0=失敗。 */
    @JvmStatic
    external fun nativeCreateProblem(
        meta: IntArray, staff: IntArray, canDo: IntArray, wish: IntArray,
        needs: IntArray, ranges: IntArray, cons: IntArray, c3: IntArray,
        bucket: IntArray,
    ): Long

    /** [#50] 採点の SOFT の重み（[ObjectiveWeights.Soft.toLongArray] の並び）を差し替える。 */
    @JvmStatic
    external fun nativeSetSoftWeights(handle: Long, weights: LongArray)

    @JvmStatic
    external fun nativeDestroyProblem(handle: Long)

    /** C++ フル評価（Evaluator.fullEvalParts と同値であるべき）。戻り値 [hard, soft]。失敗時 [-1,-1]。 */
    @JvmStatic
    external fun nativeFullEval(handle: Long, schedule: IntArray): LongArray

    /** [Stage3] SA チャンク（冷却ラダー1本）。cur/best は S*T 平坦・status==0 のときのみ書き戻し。
     *  戻り値 [status, curScore, bestScore, iters, improvedInChunk, tailIters]。 */
    @JvmStatic
    external fun nativeSaChunk(
        handle: Long, cur: IntArray, best: IntArray, bestScore: Long, seed: Long,
        t0: Double, tf: Double, alpha: Double, chain: Int,
    ): LongArray

    // ---- [Stage8] ALNS チャンク ----
    /** ALNS チャンク状態を生成（problemHandle＋初期盤面 cur）。accept: 0=SA 1=GD 2=Lam / opSel: 0=roulette 1=thompson。0=失敗。 */
    @JvmStatic
    external fun nativeAlnsCreate(problemHandle: Long, cur: IntArray, seed: Long, accept: Int, opSel: Int, explore: Double): Long
    @JvmStatic
    external fun nativeAlnsDestroy(handle: Long)
    /** 1チャンク実行。戻り値 [status, curScore, bestScore, bestImproved, iters, kicks]。status!=0 で退化。 */
    @JvmStatic
    external fun nativeAlnsChunk(handle: Long, iters: Int, frac: Double): LongArray
    /** which: 0=best, 1=cur を out(S*T) へ読み出す。 */
    @JvmStatic
    external fun nativeAlnsRead(handle: Long, which: Int, out: IntArray)

    // ---- [Stage10/第3期] Polish チャンク（hf80PostPolish の C++ 版） ----
    /** Polish チャンク状態を生成（problemHandle＋初期盤面）。0=失敗。 */
    @JvmStatic
    external fun nativePolishCreate(problemHandle: Long, cur: IntArray, seed: Long, keepPins: Boolean): Long
    @JvmStatic
    external fun nativePolishDestroy(handle: Long)
    /** 1チャンク実行。戻り値 [status, curScore, bestScore, bestImproved, iters]。status!=0 で退化。 */
    @JvmStatic
    external fun nativePolishChunk(handle: Long, iters: Int): LongArray
    /** which: 0=best, 1=cur を out(S*T) へ読み出す。 */
    @JvmStatic
    external fun nativePolishRead(handle: Long, which: Int, out: IntArray)

    // ---- [Stage11/第3期] LAHC チャンク（SaOptimizer PhaseB の C++ 版） ----
    /** LAHC チャンク状態を生成（problemHandle＋PhaseB 入口の best 盤面＋履歴長）。0=失敗。 */
    @JvmStatic
    external fun nativeLahcCreate(problemHandle: Long, board: IntArray, seed: Long, lahcLen: Int): Long
    @JvmStatic
    external fun nativeLahcDestroy(handle: Long)
    /** 1チャンク実行。戻り値 [status, curScore, bestScore, bestImproved, iters]。status!=0 で退化。 */
    @JvmStatic
    external fun nativeLahcChunk(handle: Long, iters: Int): LongArray
    /** which: 0=best, 1=cur を out(S*T) へ読み出す。 */
    @JvmStatic
    external fun nativeLahcRead(handle: Long, which: Int, out: IntArray)

    /** 膜の細胞 LNS の 1 細胞（`MembraneCellLns`）。rngState＝[JavaLcg.state]。0=失敗（置けるセルが 2 未満を含む）。 */
    @JvmStatic external fun nativeMembraneCreate(problemHandle: Long, board: IntArray, cell: IntArray, rngState: Long, tempStart: Double, cool: Double): Long
    @JvmStatic external fun nativeMembraneDestroy(handle: Long)
    /** iters 反復。戻り値 [status, rngState, cur, bestScore, hasBest]。check!=0 で末尾に C++ の自己整合（status=1 が不整合）。 */
    @JvmStatic external fun nativeMembraneRun(handle: Long, iters: Int, check: Int): LongArray
    /** 最良の盤面（S*T）。無ければ false。 */
    @JvmStatic external fun nativeMembraneRead(handle: Long, out: IntArray): Boolean
}

/**
 * [退化不能設計] ネイティブ経路のセッション内ゲート。番兵（チャンク自己整合 or Kotlin照合）が
 * 一度でも発火したら以後このプロセスでは Kotlin のみで走る（クラッシュでなく退化）。
 * 理由は診断ログ（V6FinalPort の NativeBridge 行）に出す。
 */
/** [NativeGate.saSeamForTest] の中身＝`NativeBridge.nativeSaChunk` と同じ入出力（handle と温度の引数は持たない）。 */
internal class NativeSaSeam(val saChunk: (cur: IntArray, best: IntArray, bestScore: Long, seed: Long) -> LongArray?)

object NativeGate {
    /** ユーザーの設定トグル（設定タブ「ネイティブ加速」）。番兵ゲート enabled とは独立。 */
    @Volatile var userEnabled: Boolean = true

    /** [照合トグル] Kotlin パリティ照合の実施可否（設定タブ「Kotlin照合」・既定ON・セッション内のみ）。
     *  OFF=純ネイティブ（C++結果を Kotlin と照合せず信頼＝検証/ベンチ用・誤結果の可能性）。
     *  番兵ゲート enabled / C++内部の自己整合(status) とは独立。OFF でも status 番兵は生きるため暴走はしない。 */
    @Volatile var parityCheckEnabled: Boolean = true
    @Volatile var enabled: Boolean = true
        private set
    @Volatile var reason: String? = null
        private set

    fun disable(why: String) { enabled = false; reason = why }

    /** 試験用。ゲートを開け直す（プロセス内で共有の状態を、閉じたテストの後へ持ち越さない）。 */
    internal fun resetForTest() { enabled = true; reason = null }

    /** 試験用の差し替え口（`docs/safety_inventory.md` 機構の穴 1）: 設定すると `.so` の無いホストでも [SaOptimizer] がネイティブ経路を
     *  通り、C++ の SA チャンクの代わりにこれを呼ぶ（番兵・退化はそのまま）。本番は null＝今の JNI 呼び出し。 */
    @Volatile internal var saSeamForTest: NativeSaSeam? = null

    /** 1 層目の番兵（C++ チャンクの自己整合）。戻り値が無い・[minSize] 未満・status!=0 は NG。 */
    fun chunkConsistent(ret: LongArray?, minSize: Int): Boolean = ret != null && ret.size >= minSize && ret[0] == 0L

    /** 2 層目の番兵（Kotlin フル評価と Long== 照合）。不一致なら Kotlin のスコア、一致・照合 OFF は null。
     *  照合 OFF では [kotlin] を呼ばない（フル評価の費用を払わない）。 */
    inline fun parityMismatch(native: Long, kotlin: () -> Long): Long? {
        if (!parityCheckEnabled) return null
        TuningTelemetry.parityChecks.incrementAndGet()
        val k = kotlin()
        return if (k == native) null else k
    }

    /** ネイティブSAチャンクを使ってよいか（ロード成功×番兵ゲート開×ユーザーON）。 */
    val usable: Boolean get() = enabled && userEnabled && NativeBridge.available
}
