package com.magi.app.ui

import com.magi.app.toHankakuKigou
import androidx.lifecycle.AndroidViewModel
import android.app.Application
import androidx.lifecycle.viewModelScope
import com.magi.app.v6.PreRunCheck
import com.magi.app.v6.betterReport
import com.magi.app.v6.csvAmbiguousText
import com.magi.app.v6.ScheduleRunResult
import com.magi.app.v6.Problem
import com.magi.app.v6.ScheduleCsvBridge
import com.magi.app.v6.UnifiedViolationChecker
import com.magi.app.v6.ViolationReport
import com.magi.app.v6.c3SeqKey
import com.magi.app.v6.cachedProblem
import com.magi.app.v6.V6PortAnalyzer
import com.magi.app.v6.SettingIssue
import com.magi.app.v6.SettingFixAction
import com.magi.app.v6.IssueKind
import com.magi.app.v6.FixSuggester
import com.magi.app.v6.FixCell
import com.magi.app.v6.FixKind
import com.magi.app.v6.FixSuggestion
import com.magi.app.v6.V6PortReport
import com.magi.app.v6.CoverageDiagnosis
import com.magi.app.v6.ForbiddenRunDiagnosis
import com.magi.app.v6.C1PlateauDiagnosis
import com.magi.app.v6.PinBlockAttribution
import com.magi.app.v6.V6Algorithm
import com.magi.app.v6.V6FinalPort
import com.magi.app.v6.OptimizerRuntime
import com.magi.app.v6.V6NativeOptimizer
import com.magi.app.v6.V6SanityPort
import com.magi.app.v6.V6SanityReport
import com.magi.app.v6.Hf63Infeasibility
import com.magi.app.v6.WishTrial
import com.magi.app.v6.RelaxTrial
import com.magi.app.v6.Ws1Ops
import com.magi.app.v6.Ws1Result
import com.magi.app.v6.canDoShiftsForStaff
import com.magi.app.v6.canDo
import com.magi.app.v6.c1Applies
import com.magi.app.v6.mayPlace
import com.magi.app.v6.copy2D
import com.magi.app.v6.toIntArray2D
import com.magi.app.v6.withSchedule
import com.magi.app.v6.restShiftIndex
import com.magi.app.v6.lockTo
import com.magi.app.v6.pinned
import com.magi.app.model.togglePin
import com.magi.app.model.withPinsFollowing
import com.magi.app.model.withPinsFollowingBoard
import com.magi.app.v6.wishLocked
import com.magi.app.work.OptimizationRepository
import com.magi.app.work.OptimizationWorker
import com.magi.app.work.writeFileAtomically
import com.magi.app.model.Range
import com.magi.app.model.C1Row
import com.magi.app.model.Group
import com.magi.app.model.Shift
import com.magi.app.model.Staff
import com.magi.app.model.C2Row
import com.magi.app.model.C3Row
import com.magi.app.model.C41Row
import com.magi.app.model.C42Row
import com.magi.app.model.MagiState
import com.magi.app.model.MojibakeRepair
import com.magi.app.model.StateParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 勤務表最適化のタイムアウト上限（秒）。10分（3.727.90、利用者指示「ユーザー指定は 2分から10分」）。
 * 唯一の真実源はエンジン層の [com.magi.app.v6.MAX_OPTIMIZE_SEC]。UI 側はそれを参照し、
 * UI 設定の上限とエンジンの頭打ちが乖離しないようにする。
 */
const val MAX_BUDGET_SEC = com.magi.app.v6.MAX_OPTIMIZE_SEC

/**
 * [saveNow メインスレッドI/O] onStop/onPause は「プロセスがこの直後に破棄されうる」区間なので、
 * saveNow() の同期書込は**意図的**（Dispatchers.IO へ逃がすと、ディスパッチされたコルーチンが走る前に
 * プロセスが死にうる＝saveNow が存在する動機そのものを壊す。onSaveInstanceState も同じ理由で同期）。
 * データは業務上限（最大30名×31日, CLAUDE.md参照）で小さく通常は数msで終わる想定＝この閾値超過だけを
 * 異常として記録する（起きていないことは静かなまま・起きたら操作ログに残る）。
 */
private const val SAVE_NOW_SLOW_MS = 100L

/** 表示だけの変更（[MagiViewModel.applyDisplayOnly]）の undo 名。まとめる目印は UndoSnap.colorKey。 */
private const val DISPLAY_EDIT_LABEL = "表示色の変更"


class MagiViewModel(app: Application) : AndroidViewModel(app) {

    // [分割V3] MagiViewModelIo.kt 等の extension ファイルが参照するため internal 化（var の書き込みは本体のみ＝private set）。
    //   _ui は update も extension 側から呼ぶ（UiState は copy ベースの単方向フローのみ＝書き手の規約は不変）。
    internal val _ui = MutableStateFlow(UiState())
    /** 勤務表の画像の読み取りの今（[startAiImage]）。null＝していない。画面の作り直しで仕事も結果も消えないよう、画面でなくここに置く。 */
    internal val aiImage = MutableStateFlow<AiImage.Session?>(null)
    internal var aiImageJob: Job? = null
    /** 聞き返しの答えを照らし直すときの、読み取った文の下ごしらえ（どのデータの・どの文か）。同じ文の問いに続けて答える間だけ使い回す。 */
    @Volatile internal var aiHeard: Triple<MagiState, String, AiInput.Heard>? = null
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    internal var originalJson: String? = null
        private set
    // [分割V1] extension ファイル（MagiViewModelConstraints.kt 等）が読むため internal 化。
    //   書き込みは従来どおり本体の入口（loadAsync/applyStructure/mutateConstraints/undo系）だけ＝private set。
    internal var state: MagiState? = null
        private set
    // [分割V2] extension ファイル（MagiViewModelWs1.kt 等）が読むため internal 化。書き込みは従来どおり本体のみ＝private set。
    internal var currentSchedule: Array<IntArray>? = null
        private set
    internal var resultSchedule: Array<IntArray>? = null
        private set
    internal var job: Job? = null
    private var checkJob: Job? = null
    /** ［グループ内の回数をそろえる］の計算（二重起動を防ぐ）。 */
    private var equalizeJob: Job? = null
    internal var fixJob: Job? = null   // [競合解消] 改善提案探索。連続タップ時に前探索をキャンセルし古い結果で上書きしない
    private var checkSeq = 0L
    /** [3.392.0] 直し方の探索も seq で世代管理する（cancel() が非同期なため。詳細は findFixSuggestions）。 */
    internal var fixSeq = 0L

    /** 「完了時に盤面と設定を丸ごと差し替える前景ジョブ」の段階。短い違反チェック(`checkJob`)を
     *  ここへ入れてはいけない＝検査の完了で実行中が解除され全ガードが素通りになる（history 3.328.0/3.404.0）。 */
    private val phases = MagiPhaseMachine { OptimizationRepository.running.value }


    /**
     * [3.408.0] エンジン実行の通し番号。操作ログ（履歴）と診断ログ（直近1回）を突き合わせるための唯一の鍵。
     * `activeRunSerial` は「いま実行中の番号」（0＝実行外）で、`logOp` がこれを各行へ刻む。
     */
    private var runSerial = 0

    @Volatile private var activeRunSerial = 0

    internal fun beginBoardJob(phase: MagiPhase, engineRun: Boolean = false): Int {
        dropCsvImport()    // 確認待ちの取込は、盤面を動かすジョブが始まった時点で古い
        cancelWishTrial()   // [S5 §8] 盤面を差し替えるジョブの前に試算の CPU を返す
        cancelRelaxTrial()  // [S6 §8] 同じ
        cancelDayTrials()
        cancelFixSearch()   // 直し方の探索も同じ（走らせたままだと差し替え前の盤面の提案が完了後に残る）
        agentJob?.cancel()  // 代行も同じ（結果は盤面が変わって捨てるだけ＝作成と CPU を取り合っていた。2026-10-25 実機ログ #7）
        _ui.update { it.copy(agentRecord = null) }   // 当てた手の記録は差し替え前の盤面のもの（「代行の分を元に戻す」も意味を失う）
        // 走っている違反チェックは差し替え前の盤面のもの＝失効させる（完了順によって古い表示が戻らないように、UI-03）。
        ++checkSeq; checkJob?.cancel()
        val jobToken = phases.begin(phase)
        if (phase.keepsScreenOn) _ui.update { it.copy(keepScreenOn = true) }
        if (engineRun) {
            runSerial++
            activeRunSerial = runSerial
        }
        return jobToken
    }

    /** 自分が始めた仕事を終えたら true（後から始まった仕事に替わっていれば false＝後片付けはそちらに任せる）。 */
    internal fun endBoardJob(token: Int): Boolean {
        val mine = phases.end(token)
        if (mine) {
            activeRunSerial = 0
            _ui.update { it.copy(keepScreenOn = false) }
        }
        return mine
    }

    /** 画面のメッセージで「何の実行中か」を言うための名前。背景 Worker には名前が無いので既定を返す。 */
    internal fun busyWhat(): String = currentPhase().busyLabel ?: MagiPhase.Background.busyLabel!!

    /** いまの段階。`MagiMediator` はこれを見て裁定するので、段階の表現はここ 1 つだけ。 */
    internal fun currentPhase(): MagiPhase = phases.phase

    /**
     * [3.328.0 → 3.336.0/外部レビュー P1] **編集・実行の可否はここだけを見る**。`ui.running` は
     * 画面へ出すための写しで、初期化時の WorkManager 問い合わせが失敗すれば false のまま残る
     * （＝背景で走っているのにガードが全部開く）。3.336.0 で早期 return するガード14箇所を
     * こちらへ寄せ、`ui.running` は表示専用へ降格した。
     * [3.404.0] 対象は最適化に限らない（[phases] 参照）＝関数名は据え置くが意味は
     * 「盤面を丸ごと差し替えるジョブが走っている」。
     */
    internal fun optimizeInFlight(): Boolean =
        phases.hasJob || OptimizationRepository.running.value || bgGuard.closed

    /** 背景実行だけ（自分の前景ジョブは数えない）。起動時の復元の読み込みは背景の最中にも走るので、終わりの running はこれで戻す。 */
    private fun bgInFlight(): Boolean = OptimizationRepository.running.value || bgGuard.closed

    /** 背景実行の投入から反映し終えるまで閉じる編集ガード（Worker が running を立てる前後の窓を塞ぐ）。 */
    private val bgGuard = com.magi.app.work.BgEditGuard()

    // ===== [v2.22] 自動保存・復元（端末内）と「元に戻す」 =====
    private val autosaveFile get() = getApplication<Application>().filesDir.resolve("magi_autosave.json")
    // [判断設計監査 #3] 「データを開く」直前の状態を1世代だけ退避（開く=取消不能な置換だった穴を塞ぐ）。
    private val prevBackupFile get() = getApplication<Application>().filesDir.resolve("magi_prev_before_open.json")
    private var hydrated = false           // 復元完了前の自動保存を抑止（Web HF514 と同思想）
    private val restoreLoaded = MutableStateFlow(false)   // [外部レビュー R6] 起動時の復元の読込が終わった（背景結果の受付開始）
    private var saveJob: Job? = null
    // [3.485.0] 保存の世代（main で採番）と、古い世代の書き込みを捨てるゲート（SaveGate の KDoc 参照）。
    private var saveGen = 0
    private val saveGate = com.magi.app.work.SaveGate()
    // [3.529.0/外部仕様書取り入れ] label は「この snap の後に行われた操作」の名前＝undo() が拾って
    //   「元に戻す: <label>」に使う。redo() へ渡すときも同じ label を引き継ぐ（同じ操作を指すため）。
    //   alts は snap の盤面/設定に対して有効だった「他の案」＝元に戻す/やり直すで盤面と一緒に一覧も戻す。
    //   colorKey は表示色だけの段（applyDisplayOnly）で変えた色の対象。非 null なら元に戻す/やり直すも結果を外さない。
    internal data class UndoSnap(val st: MagiState, val sched: Array<IntArray>, val label: String? = null, val alts: AltSnap? = null, val colorKey: String? = null, val serial: Long = 0)
    internal class AltSnap(val scheds: List<Array<IntArray>>, val summaries: List<String>, val applied: Int, val boardKey: Long, val stateKey: Long, val lines: List<AltLine> = emptyList(), val worse: List<Boolean> = emptyList())
    internal val undoStack = ArrayDeque<UndoSnap>()
    private val redoStack = ArrayDeque<UndoSnap>()   // [Web反映] undo で退避→redo で復元（手動修正ループ）
    /** 段 [serial] を積んだときに消えたやり直しの段 [redo] と、30 段を超えて落ちた古い段 [oldest]（段ごと外すときに戻す＝[rollbackBoardCommit]）。 */
    private class PushLoss(val serial: Long, val redo: List<UndoSnap>, val oldest: List<UndoSnap>)
    private var pushLoss: PushLoss? = null
    private fun snapNow(label: String? = null, colorKey: String? = null): UndoSnap? {
        val st = state ?: return null; val sc = currentSchedule ?: return null
        val alts = alternativeScheds.takeIf { it.isNotEmpty() && altBoardKey == boardKey(sc) && altStateKey == stateKey(st) }
            ?.let { AltSnap(it, _ui.value.alternatives, _ui.value.alternativeApplied, altBoardKey, altStateKey, _ui.value.alternativeLines, _ui.value.alternativesWorse) }
        return UndoSnap(st, Array(sc.size) { sc[it].clone() }, label, alts, colorKey, ++undoSerialSeq)
    }
    private var undoSerialSeq = 0L
    private var opNoticeSeq = 0L

    /** 操作の結果を通知で出す（[setCell] と同じ形。[undoable] なら直前に積んだ元に戻すの段に結ぶ）。再検査の文言では上書きされない。 */
    internal fun postOpNotice(text: String, undoable: Boolean = true) {
        val n = OpNotice(++opNoticeSeq, text, undoStack.lastOrNull()?.serial ?: 0L, undoable)
        _ui.update { it.copy(messageIsError = false, opNotice = n) }
    }

    /** undo/redo の復元先に退避してあった「他の案」を戻す（無ければ外す）。 */
    private fun restoreAlts(a: AltSnap?) {
        alternativeScheds = a?.scheds ?: emptyList()
        altBoardKey = a?.boardKey ?: 0L
        altStateKey = a?.stateKey ?: 0L
    }

    // ===== プロセス強制終了の耐性: 実行中マーカー（中断検知 / 仕様書 §3.4 補完） =====
    // 実行開始時にマーカーを書き、正常終了で消す。プロセスがkillされるとマーカーが残るので、
    // 次回起動時に「前回の計算は中断された（入力は自動保存済み）」と気づかせ、再実行へ導く。
    private val runMarkerFile get() = getApplication<Application>().filesDir.resolve("magi_run_marker.json")
    private fun writeRunMarker(mode: String, s5: com.magi.app.work.RunMarker.S5? = null) {
        runCatching {
            runMarkerFile.writeText(com.magi.app.work.RunMarker.format(System.currentTimeMillis(), mode,
                _ui.value.budgetSec, _ui.value.workers, _ui.value.v6Algorithm.name, s5))
        }
    }
    private fun clearRunMarker() { runCatching { if (runMarkerFile.exists()) runMarkerFile.delete() } }
    // [#34] 前景実行中の凍結対策。実機ログの予算超過3回はプロセス凍結だった（2026-09-22）。
    //   前景サービスの無いアプリは画面 OFF から約 60 秒で部分 WakeLock を無効化され、別アプリへの切替でも
    //   凍結されうる。実行中だけ前景サービス（ForegroundRunKeepAlive）と部分 WakeLock を併せて持つ。
    //   画面の出入りは操作ログに残す（凍結の有無を次の実機ログから読むため）。
    private var fgWakeLock: android.os.PowerManager.WakeLock? = null
    private var fgRunKind: String? = null   // 実行中の前景処理名（null=前景実行なし）
    private var fgRunLeftAt = 0L            // 0=画面上、>0=外れた時刻
    private var fgRunLeaves = 0
    private fun beginFgRunGuard(kind: String) {
        fgRunKind = kind; fgRunLeftAt = 0L; fgRunLeaves = 0
        val limitMs = (_ui.value.budgetSec + 600) * 1000L   // 解放漏れでも予算+10分で自動解放
        val title = if (kind == "最適化") "勤務表をつくっています" else "勤務表を整えています"
        if (!com.magi.app.work.ForegroundRunKeepAlive.start(getApplication(), title, limitMs)) logOp("W", "前景サービスを開始できませんでした（画面を消すと計算が止まることがあります）")
        runCatching {
            val pm = getApplication<Application>().getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
            fgWakeLock?.takeIf { it.isHeld }?.release()
            fgWakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MAGI:foregroundRun").apply {
                setReferenceCounted(false)
                acquire(limitMs)
            }
        }.onFailure { logOp("W", "WakeLock を取得できませんでした: ${it.javaClass.simpleName}") }
    }
    private fun endFgRunGuard() {
        fgRunKind = null
        com.magi.app.work.ForegroundRunKeepAlive.stop(getApplication())
        com.magi.app.work.ForegroundRunKeepAlive.takeFailure()?.let { logOp("W", "前景サービスにできませんでした（$it）＝画面を消すと計算が止まることがあります") }
        runCatching { fgWakeLock?.takeIf { it.isHeld }?.release() }
        fgWakeLock = null
    }
    /** アプリが画面から外れた（ON_STOP）。構成変更（回転など）による再生成は数えない。1 実行あたり 5 回まで記録。 */
    fun onAppBackgrounded(changingConfigurations: Boolean) {
        if (!changingConfigurations) appVisible = false
        val kind = fgRunKind ?: return
        if (changingConfigurations || fgRunLeftAt > 0L || fgRunLeaves >= 5) return
        fgRunLeftAt = System.currentTimeMillis(); fgRunLeaves++
        val pm = getApplication<Application>().getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        val how = if (pm?.isInteractive == false) "画面が消えました" else "別の画面へ切り替わりました"
        logOp("I", "${kind}中に$how")
    }
    /** 画面に戻った（ON_START）。外れていた秒数を残す。 */
    fun onAppForegrounded() {
        appVisible = true
        val kind = fgRunKind ?: return
        val left = fgRunLeftAt
        if (left <= 0L) return
        fgRunLeftAt = 0L
        logOp("I", "${kind}中に画面へ戻りました（${(System.currentTimeMillis() - left) / 1000}秒ぶり）")
    }
    /**
     * [3.428.0/#14] 背景実行の共有ファイルを消し、**消し残った名前を必ず記録する**。
     *
     * 3.410.0/B-06 で `RunFiles.clear` が消し残りを返すようにしたのに、その返り値を読んでいたのは
     * 「背景計算の開始直前」の1箇所だけで、**残り9箇所は捨てていた**（自分で書いた契約の取り残し）。
     * 消し残ると次回起動が入力・途中最良・マーカーを掴んで「中断されました・再開できます」と
     * **失敗や停止を中断として誤案内**するのに、痕跡がどこにも残らない。消せないこと自体はここでは
     * 直せないので、せめて後から読めるようにする。
     *
     * @param where どの経路の掃除か（ログを読むときに原因を切り分けるため）。
     */
    private fun clearBgFiles(where: String, keepRunId: Boolean = false) {
        val stuck = runCatching {
            OptimizationWorker.clearFiles(getApplication<Application>(), keepRunId)
        }.getOrElse { e ->
            logOp("W", "$where: 途中状態ファイルの削除に失敗しました（${e.javaClass.simpleName}）")
            return
        }
        if (stuck.isNotEmpty()) {
            logOp("W", "$where: 途中状態ファイルを削除できませんでした: ${stuck.joinToString("・")}" +
                "（次回起動が古い状態を「中断」として掴む可能性があります）")
        }
    }

    fun dismissInterrupted() {
        _ui.update { it.copy(interruptedRun = false, interruptedInfo = null) }
        clearBgFiles("中断の破棄")   // [C1] 破棄で途中状態ファイルを削除
    }

    // ===== 操作ログ（監査）: 追記式・新しい順・時刻/レベル付き =====
    /**
     * [3.408.0] `run` = そのとき走っていたエンジン実行の通し番号（0＝実行外）。
     *
     * 操作ログは**複数回の実行にまたがる履歴**なのに、診断ログは**直近1回ぶん**しか無い。書き出しでは
     * この2つが同じファイルに連結されるため、実行#1 の「グローバル最良更新」と実行#2 の「全体最良更新=0回」が
     * **同一実行の自己矛盾**として読めてしまう（実機ログ 2026-08-19 16:09/16:14 の2回実行で実際に起きた。
     * `globalImproves` 自体は正しい＝ホストJVMで「メッセージ3回＝サマリ3回」を実測して確認済み）。
     * 番号を持たせて「どの行がどの実行のものか」を機械的に分けられるようにする。
     */
    data class OpLogEntry(val timeMs: Long, val level: String, val message: String, val run: Int = 0)
    internal val opLog = ArrayDeque<OpLogEntry>()
    /** [3.694.0] 上限（[OpLogText.OP_LOG_CAP]）を超えて捨てた古い行の数と、この記録の始まり（VM 生成時）。書き出しの注記が読む＝欠けた範囲が見える。 */
    internal var opLogDropped = 0
        private set
    internal val opLogStartedAtMs: Long = System.currentTimeMillis()
    // 診断ログの「非圧縮・全文」を保持（画面表示は compressDiagLogs で圧縮、出力はこちらの全文を使う）。
    internal var rawDiagLogs: List<String> = emptyList()
        private set
    /**
     * [3.379.0/実機ログ起因] **最後に実行したエンジンの診断ログ**（ラベル・時刻つき）。
     *
     * `rawDiagLogs` は `pushReport` のたびに丸ごと差し替わる。ところが `refreshCheck` も pushReport を通るので、
     * **最適化のあとにセルや希望を1つ触るだけで TIME/TimeBudget/スコア収支/Watchdog/残存分析/AdaptivePortfolio/
     * POST が全部消える**（実機ログ 3.378.0: 14:04 に最適化 → 14:16-14:17 に希望を編集 → 20:50 に書き出し、で
     * 診断67件が違反チェックの分だけ＝最適化の診断がゼロ）。「作る → 見る → 直す」という実際の使い方では
     * ほぼ必ずこうなるので、書き出したログで最適化を追えないという致命的な穴だった。
     * エンジン実行のときだけここへ退避し、書き出しでは現在の診断と**別セクション**で併記する。
     */
    /** [3.408.0] `rawDiagLogs` を作った実行の通し番号（0＝実行外の違反チェック等）。書き出しの帰属に使う。 */
    internal var lastDiagSerial = 0
        private set

    /** [3.408.0] `lastRunDiagLogs` を作ったエンジン実行の通し番号。 */
    internal var lastRunDiagSerial = 0
        private set

    internal var lastRunDiagLogs: List<String> = emptyList()
        private set
    internal var lastRunDiagLabel: String = ""
        private set
    internal var lastRunDiagAtMs: Long = 0L
        private set
    /** 入力を維持した（結果を採用しなかった）エンジン実行の診断。表示中の勤務表の診断とは混ぜず、書き出しで別欄に出す。
     *  採用した実行が来たら消す（古い不採用の記録を最新と取り違えないため）。 */
    internal var rejectedRunDiagLogs: List<String> = emptyList()
        private set
    internal var rejectedRunDiagSerial = 0
        private set
    internal var rejectedRunDiagAtMs: Long = 0L
        private set
    private val opLogFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.JAPAN)

    /**
     * 操作ログに1件追記し、UIへ反映（新しい順、リングの上限は下の `while` のとおり **1000件**）。
     * [3.378.0/HF77=コメント≠実装] 旧 KDoc は「最大300件」と書いていたが実装は 1000。
     * 「自分の行がリングから押し出されたのか」を判断する材料なので実装値へ訂正する。
     */
    /** `opLog` と同じ順の整形済み写し。書き換えるのは [logOp] だけ（差し替えのみ・要素は不変）。
     *  [logOp] は main のほか最適化の進捗コールバック（Default）からも呼ばれる＝2 つの deque の更新はモニタで原子化する。 */
    private var opLogLines: List<String> = emptyList()

    internal var hardCauseJob: Job? = null

    /** 必須違反の原因（互いに素な最小の組）を CP-SAT で求めて操作ログと今月タブの札へ（最大 15 秒・結果は表示済み＝待たせない）。日またぎの原因も名指しする。 */
    private fun explainHardCauses(st: com.magi.app.model.MagiState, board: Array<IntArray>, hard: Int) {
        hardCauseJob?.cancel()
        hardCauseJob = viewModelScope.launch(Dispatchers.Default) {
            val p = cachedProblem(st)
            val cores = runCatching { com.magi.app.v6.HardCauses.explain(p, board, maxCores = hard + 2, totalSeconds = 15.0) }.getOrNull()
            if (cores.isNullOrEmpty() || !isActive) return@launch
            val ladder = runCatching { com.magi.app.v6.HardCauses.wishLadder(st, board) }.getOrNull()
            if (!isActive) return@launch
            val staff = { i: Int -> st.staff.getOrNull(i)?.name ?: "$i" }
            val shift = { k: Int -> st.shifts.getOrNull(k)?.kigou ?: "$k" }
            val day = { j: Int -> com.magi.app.v6.dayLabel(st.startDate, j) }
            val seq = { e: Int -> p.cons3n.getOrNull(e)?.seq?.joinToString("→") { k -> shift(k) } ?: "#$e" }
            com.magi.app.v6.HardCauseText.lines(cores, staff, shift, day, seq)
                .forEach { logOpIfChanged("I", "必須の原因（証明・この中の 1 件を緩めないと消えない）$it") }
            val advice = ladder?.let { com.magi.app.v6.HardCauseText.wishAdvice(it, staff, shift, day) }
            advice?.steps?.forEach { s -> logOpIfChanged("I", "${com.magi.app.v6.WISH_ADVICE_TITLE}: ${s.text}" + s.items.joinToString("") { "／${it.text}" }) }
            // 求めている間に盤面か条件が変わっていたら出さない（別の盤面の説明になる。条件を変えると stopSummary が消える）。
            val blocks = com.magi.app.v6.HardCauseText.blocks(cores, staff, shift, day, seq)
            val shown = board.map { it.toList() }
            _ui.update { if (it.hasResult && it.stopSummary != null && it.schedule == shown) it.copy(hardCauses = blocks, wishAdvice = advice) else it }
        }
    }

    @Synchronized
    internal fun logOp(level: String, message: String) {
        val e = OpLogEntry(System.currentTimeMillis(), level, message, activeRunSerial)
        opLog.addFirst(e)
        while (opLog.size > OpLogText.OP_LOG_CAP) { opLog.removeLast(); opLogDropped++ }
        // [3.569.0] 旧: 毎回 1000 行を SimpleDateFormat で作り直していた（最適化中は数秒おき・編集のたび）。新 1 行だけ整形する。
        val keep = opLog.size - 1
        opLogLines = ArrayList<String>(keep + 1).apply { add(formatOpLine(e)); for (i in 0 until keep) add(opLogLines[i]) }
        _ui.update { it.copy(opLog = opLogLines) }
    }

    private var runClockSerial = 0
    private val RUN_CLOCK_TICK_MS = 1_000L
    /**
     * 実行中の経過時間を 1 秒ごとに進める。エンジンの進捗の報告だけで進めていたため、報告の無い区間（解き直しの合間・統合・
     * 後処理・追加精製）で画面の時計が止まって見えた（3.727.104）。次の実行が始まるか、実行が終わると止まる。
     */
    private fun startRunClock(startMs: Long) {
        val serial = ++runClockSerial
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(RUN_CLOCK_TICK_MS)
                if (serial != runClockSerial || !_ui.value.running) break
                _ui.update { if (it.running) it.copy(elapsedMs = System.currentTimeMillis() - startMs) else it }
            }
        }
    }

    /** 同じ見出しの直近の行と本文が同じなら出さない（その行がリングに残っている間だけ＝消えたら出し直す）。 */
    private fun logOpIfChanged(level: String, message: String) {
        val head = message.substringBefore(": ") + ": "
        val last = opLogLines.firstOrNull { it.contains(head) }   // 整形済みの写し（差し替え式＝別スレッドからも安全に読める）
        if (last != null && last.substring(last.indexOf(head)) == message) return
        logOp(level, message)
    }

    /** [3.408.0] 実行中の行だけ `#N` を付ける（実行外＝0 は従来どおり無印）。 */
    private fun formatOpLine(e: OpLogEntry): String {
        val run = if (e.run > 0) "#${e.run} " else ""
        return "${opLogFmt.format(java.util.Date(e.timeMs))} [${e.level}] $run${e.message}"
    }

    // [3.697.0] 画面の操作の唯一の入口（文字列は OpLogText）。同じタブへの連続・開始の無い巡回の終了・案を当てたあとの「閉じる（適用なし）」は出さない。
    private var loggedTab = 0
    private var tourTotal: Int? = null
    private var guidedApplied = false
    internal fun logUi(op: OpLogText.UiOp) {
        when (op) {
            is OpLogText.UiOp.Tab -> { if (op.tab == loggedTab) return; loggedTab = op.tab }
            is OpLogText.UiOp.TourStart -> tourTotal = op.total
            is OpLogText.UiOp.TourEnd -> { val n = tourTotal ?: return; tourTotal = null; logOp("I", OpLogText.uiLine(op, n)); return }
            is OpLogText.UiOp.GuidedOpen -> guidedApplied = false
            OpLogText.UiOp.GuidedClose -> if (guidedApplied) return
            else -> {}
        }
        logOp("I", OpLogText.uiLine(op))
    }

    // 操作再現用デコード（現stateを参照。staff/shift一覧は操作中に不変）。
    internal fun opNm(i: Int): String = state?.staff?.getOrNull(i)?.name ?: "#$i"
    internal fun opSy(k: Int): String = state?.shifts?.getOrNull(k)?.kigou?.let { toHankakuKigou(it) } ?: "#$k"
    internal fun opDays(days: List<Int>): String = if (days.size <= 10) days.joinToString(",") { "${it + 1}日" } else "${days.size}日分"

    init {
        // 直す順番のアプリの既定は優先順位（3.727.40、実データ 16 勝 2 敗）。エンジン単体の既定（重み）とテストの基準は変えない。
        com.magi.app.v6.ObjectiveWeights.method = _ui.value.objectiveMethod
        // 他の案を手がかりに仕上げる（シーソー）もアプリの既定は ON（3.727.45、交換の候補が 18 回中 16 回・必須の悪化 0）。エンジン単体の既定は OFF のまま。
        com.magi.app.v6.PolishGate.seesawRelink = _ui.value.seesawRelink
        // ホームの見出しの「解消する必須違反」の名と場所。盤面と先頭の手が変わるたびに Default で作り直す（main で検査しない）。
        viewModelScope.launch {
            _ui.map { u -> u.fixSuggestions.firstOrNull { it.deltaHard < 0 }?.ops to u.schedule }.distinctUntilChanged().collectLatest { (ops, sch) ->
                val st = state ?: return@collectLatest
                if (ops == null || sch.isEmpty()) return@collectLatest
                val u0 = _ui.value
                val labels = withContext(Dispatchers.Default) {
                    runCatching { resolvedHardLabels(st, Array(sch.size) { sch[it].toIntArray() }, ops, u0.staffNames, u0.shiftSymbols) }.getOrDefault(emptyList())
                }
                _ui.update { it.copy(topFixResolved = TopFixResolved(ops, sch, labels)) }
            }
        }
        // 今月タブの「変更案で直せる必須違反」。必須違反を減らすすべての案の解消の鍵を合わせる（既にある案を読むだけ、探索しない）。
        viewModelScope.launch {
            _ui.map { u -> u.fixSuggestions.filter { it.deltaHard < 0 }.map { it.ops } to u.schedule }.distinctUntilChanged().collectLatest { (opsList, sch) ->
                val st = state ?: return@collectLatest
                if (opsList.isEmpty() || sch.isEmpty()) return@collectLatest
                val keys = withContext(Dispatchers.Default) {
                    runCatching {
                        val s = Array(sch.size) { sch[it].toIntArray() }
                        val before = UnifiedViolationChecker.check(st, s)
                        fixResolvedUnionOf(opsList) { resolvedHardKeys(st, s, before, it) }
                    }.getOrNull()
                } ?: return@collectLatest
                _ui.update { it.copy(fixResolvedUnion = FixResolvedUnion(opsList, sch, keys)) }
            }
        }
        // 起動時: 前回の自動保存があれば復元（無ければ何もしない）
        viewModelScope.launch {
            // [並行I/O] 独立した3つのファイル読み込み（自動保存・中断マーカー・完了結果）は互いに依存しない
            //   ＝async で待ち時間を重ね合わせ起動レイテンシを縮める（snapTxt/bgActive は resultTxt に依存
            //   するため後段で逐次に読む）。marker=中断検知（loadAsync より先にフラグを立て base 経由で保持）、
            //   resultTxt=[C1] bg最適化の完了結果（UI不在でも完走済み＝最優先で採用）。
            val (txt, marker, resultTxt) = coroutineScope {
                val a = async(Dispatchers.IO) { runCatching { autosaveFile.takeIf { it.exists() }?.readText() }.getOrNull() }
                val b = async(Dispatchers.IO) { runCatching { runMarkerFile.takeIf { it.exists() }?.readText() }.getOrNull() }
                val c = async(Dispatchers.IO) { runCatching { OptimizationWorker.resultFile(getApplication<Application>()).takeIf { it.exists() }?.readText() }.getOrNull() }
                Triple(a.await(), b.await(), c.await())
            }
            // [判断設計監査 #3] 前回「データを開く」時の退避があれば復元導線（設定タブ）を有効化。
            val hasPrev = withContext(Dispatchers.IO) { runCatching { prevBackupFile.exists() }.getOrDefault(false) }
            if (hasPrev) _ui.update { it.copy(prevBackupAvailable = true) }
            // [3.406.0/B-02] **読めることを確かめてから**共有ファイルを消す。旧: 解析前に clearFiles して
            //   いたため、完了結果が壊れていると復元に使えたはずの入力・途中最良・マーカーまで同時に失い、
            //   利用者は何も取り戻せなかった。解析できなければ結果だけ捨てて、下の中断/途中結果の経路へ落とす。
            // [3.491.0] 解析できるだけでなく**読込の検証（validate）も通る**ことを確かめる。旧: parse 成功
            //   だけで共有ファイルを消していたため、3.488.0 で validate が厳格化（startDate 不正の拒否）
            //   されて以降、「読めるが validate で落ちる」結果を消してから loadAsync が失敗し、
            //   入力・途中最良まで失う経路が復活していた（3.406.0/B-02 の再発）。
            val resultUsable = !resultTxt.isNullOrBlank() &&
                withContext(Dispatchers.Default) {
                    runCatching { validate(Ws1Ops.normalizeEndDate(StateParser.parse(resultTxt))) == null }.getOrDefault(false)
                }
            if (!resultTxt.isNullOrBlank() && !resultUsable) {
                logOp("W", "前回のバックグラウンド最適化の完了結果が壊れていて読めませんでした（入力と途中結果は残してあります）")
                runCatching { OptimizationWorker.resultFile(getApplication()).delete() }
            }
            // 復元元は、復元した状態の保存が成功してから消す（下の hydrated の後）。
            var clearAfterRestore: String? = null
            if (resultUsable) {
                clearAfterRestore = "前回の完了結果を反映"
                OptimizationRepository.publishResult(null)   // [外部レビュー R6] 同じ結果がメモリにも残っていれば二重に当てない
                if (state == null) loadAsync(resultTxt, markResult = true, fromRestore = true)   // initialAssignment が state.schedule を返すため結果が復元される
                logOp("I", "前回のバックグラウンド最適化の結果を反映しました")
            } else {
                // [#4/C1] 中断時、途中最良解のスナップショットがあれば「途中結果から再開」する。
                val snapTxt = withContext(Dispatchers.IO) {
                    runCatching { OptimizationWorker.snapshotFile(getApplication<Application>()).takeIf { it.exists() }?.readText() }.getOrNull()
                }
                // [監査A4] WorkManagerが実行継続中なら「中断」でなく継続中と案内（marker/snapshotは温存し、
                //   結果到着(applyBgResult)側で回収）。従来は再起動時に誤って中断扱い＋marker消去していた。
                val bgActive = withContext(Dispatchers.IO) {
                    runCatching {
                        androidx.work.WorkManager.getInstance(getApplication())
                            .getWorkInfosForUniqueWork(OptimizationWorker.UNIQUE).get()
                            .any { !it.state.isFinished }
                    }.getOrDefault(false)
                }
                if (bgActive) {
                    // 実行の ID はメモリにしか無い＝再起動で 0 に戻る。所有者の記録から戻し、再開前の「やめる」も背景の停止にする。
                    bgRunId = withContext(Dispatchers.IO) { runCatching { OptimizationWorker.activeRunId(getApplication()) }.getOrDefault(0L) }
                    _ui.update { it.copy(messageIsError = false, running = true, message = "勤務表づくりを続けています…（できたら反映します）") }
                    if (bgRunId != 0L) { bgGuard.begin(bgRunId); releaseGuardIfEndedWithoutResult() }
                    if (state == null && !txt.isNullOrBlank()) loadAsync(txt, fromRestore = true)
                    logOp("I", "バックグラウンド最適化の継続を検知（進捗を購読）")
                } else {
                if (marker != null) {
                    val hasSnap = !snapTxt.isNullOrBlank()
                    val info = if (hasSnap)
                        "前回の最適化は中断されましたが、途中までの最良の勤務表から再開できます。『再作成』で仕上げられます。" + com.magi.app.work.RunMarker.s5Suffix(marker)
                    else com.magi.app.work.RunMarker.interruptedInfo(marker)
                    _ui.update { it.copy(interruptedRun = true, interruptedInfo = info) }
                    clearRunMarker()
                    logOp("W", if (hasSnap) "前回の中断を検知（途中結果あり＝再開可）" else "前回の最適化の中断を検知しました（入力は復元済み）")
                }
                if (state == null) {
                    // 途中最良解を優先して復元（無ければ自動保存の入力）。
                    // [3.592.0/3.406.0-B-02と同じ] 読めることを確かめてから消す。壊れていたら自動保存へ落とす。
                    val snapUsable = !snapTxt.isNullOrBlank() && withContext(Dispatchers.Default) {
                        runCatching { validate(Ws1Ops.normalizeEndDate(StateParser.parse(snapTxt))) == null }.getOrDefault(false)
                    }
                    if (!snapTxt.isNullOrBlank() && !snapUsable) {
                        logOp("W", "途中結果のスナップショットが壊れていて読めませんでした（自動保存の入力から再開します）")
                    }
                    val resumeTxt = if (snapUsable) snapTxt else txt
                    if (!resumeTxt.isNullOrBlank()) loadAsync(resumeTxt, fromRestore = true)
                    if (snapUsable) clearAfterRestore = "途中結果の復元後"   // 消費できたときだけ掃除
                }
                }
            }
            hydrated = true
            job?.join()   // [外部レビュー R6] 上の loadAsync が state を立てるまで待つ
            clearAfterRestore?.let { where ->
                val cleared = com.magi.app.work.clearAfterSaved({ persistNow() }) { clearRunMarker(); clearBgFiles(where) }
                if (!cleared) logOp("W", "$where: 復元した状態を保存できなかったため、復元元のファイルを残しました（次回起動で再び戻せます）")
            }
            restoreLoaded.value = true
        }
        // バックグラウンド最適化（WorkManager）の進捗・結果を購読して画面へ反映（仕様書 §6.3）
        viewModelScope.launch {
            OptimizationRepository.progress.collect { p ->
                if (p != null && _ui.value.running) {
                    // [3.400.0] 旧: `message = "バックグラウンド ${p.phase}"`。前景側（runV6FullOptimize の
                    //   進捗コールバック、同型の [3.400.0] コメント参照）と同じ理由で外す＝
                    //   3.399.0 で message が Snackbar になったため、背景実行中もフェーズが変わるたびに
                    //   Snackbar が出続けてしまう。実行中であることは上部バッジと進捗行が示す（状態）。
                    _ui.update { it.copy(
                        bestHard = p.hard.toLong(), bestSoft = p.soft.toLong(),
                        totalViolations = p.total, elapsedMs = maxOf(it.elapsedMs, p.elapsedMs),   // 後から届いた古い報告で時計を戻さない
                    ) }
                }
            }
        }
        viewModelScope.launch {
            OptimizationRepository.collectResultsAfter(restoreLoaded) { r ->
                // 前景の §10（結果の採用後の失敗）と同じ扱い。ここで漏れた例外はプロセスごと落とし、購読も失う。
                try {
                    applyBgResult(r)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logOp("W", "背景結果の反映に失敗: ${e.javaClass.simpleName}: ${e.message}")
                    // 結果ファイルが残ると次の起動がそれを自動保存より先に読み、この後の編集を消す。
                    bgStateKey = 0L; bgRunId = 0L; bgInput = null; bgGuard.release()
                    discardBgResult("背景結果の反映に失敗")
                    val cur = currentSchedule
                    _ui.update { it.copy(running = false, hasResult = cur != null, messageIsError = true,
                        message = "閉じている間の最適化は終わりましたが、最後の処理でエラーが起きました（${failureWords(e, FailureKind.ENGINE)}）。表示は今の勤務表です。必要なら再作成してください（詳しくは設定＞詳細設定＞ログ）",
                        schedule = cur?.map { row -> row.toList() } ?: it.schedule) }
                    bgHadResult = false
                    recountShown()
                }
            }
        }
        // [3.385.0/外部レビュー High3] Worker が握り潰していた耐久保証（kill 耐性）の失敗を操作ログへ。
        //   旧: 入力・途中最良・完了結果の書き込みが全て runCatching で無言＝失敗しても書き出したログに
        //   1行も残らず、「5分回した実行が消えた」理由を後から追えなかった。
        viewModelScope.launch {
            OptimizationRepository.notes.collect { (level, msg) -> logOp(level, msg) }
        }
        viewModelScope.launch {
            OptimizationRepository.ended.collect { releaseGuardIfEndedWithoutResult() }
        }
        // [3.409.13/レビュー#7] `ui.running`（表示の写し）が背景実行で stale-false になる経路を**源で**塞ぐ。
        //   3.336.0 は「init 時の WorkManager 問い合わせが失敗すると背景で走っているのに写しが false のまま」
        //   としてガード14箇所を optimizeInFlight() へ寄せたが、3.409.12 で足した `enabled = !ui.running` は
        //   写しを読む＝その stale 経路ではボタンが生きたまま「入力し終えてから拒否」が再発する。
        //   Worker は開始時に必ず OptimizationRepository.holdRunning() で true を流すので、その StateFlow を
        //   写しへ反映すればプロセスが生きている限り写しは正になる（問い合わせの成否に依存しない）。
        //   下げる側は **true を見たあとの遷移だけ**＝購読開始時の初期値 false が、init 復元の
        //   「バックグラウンド計算を継続中…」（WorkManager 問い合わせ由来の running=true）を踏み消さないため。
        //   下げるときも前景ジョブ（phases.hasJob）や違反チェック（checkJob）が生きていれば触らない。
        viewModelScope.launch {
            var sawBgRunning = false
            OptimizationRepository.running.collect { bg ->
                if (bg) {
                    sawBgRunning = true
                    val from = OptimizationRepository.startedAt
                    _ui.update { it.copy(running = true, bgRunning = true, elapsedMs = System.currentTimeMillis() - from) }
                    startRunClock(from)
                } else if (sawBgRunning) {
                    sawBgRunning = false
                    _ui.update { it.copy(bgRunning = false) }
                    if (!phases.hasJob && checkJob?.isActive != true) {
                        _ui.update { it.copy(running = false) }
                    }
                }
            }
        }
    }

    /** バックグラウンド（WorkManager / Expedited）で最適化を開始。完了時に通知＋画面反映。 */
    fun runInBackground() {
        val st0 = state ?: return
        val sched0 = currentSchedule ?: return
        if (runBlockedByInFlight("バックグラウンド最適化の開始")) return
        if (!ensureValidForRun(st0, sched0, "閉じている間の最適化")) return
        cancelWishTrial()   // [S5 §8] 背景実行は beginBoardJob を通らない
        cancelRelaxTrial()
        cancelDayTrials()
        cancelFixSearch()
        pushUndo("閉じている間の最適化")
        OptimizationRepository.clear()
        // [3.327.0/外部レビュー High3] この実行の識別子を先に確定する。ファイル名は固定なので、これが無いと
        //   置き換えられた旧実行が新実行の入力を消したり、別データの結果を書き残したりできてしまう。
        //   ミリ秒だと同一ミリ秒での二重 enqueue が衝突しうるので、下位に乱数を混ぜて一意にする。
        val runId = System.currentTimeMillis() * 1000L + (0..999).random()
        // [3.410.0/U-02] **順序を入れ替えた**。旧: `clearFiles()` → runId 生成 → `beginRun()` で、
        //   掃除と所有権の確立のあいだ `activeRunId()` が 0 に落ちる窓があった。そこで `beginRun` が
        //   失敗すると（容量不足など）、**旧実行の復元手段を消しただけで新しい実行も始まらない**。
        //   先に所有権を立てれば、まだ走っている旧実行はその時点で `owns()` が偽になって書き込みを止め、
        //   掃除は「自分が所有者になったあと」に行える＝どちらの実行の復元手段も宙に浮かない。
        // [3.406.0/B-01] マーカーと入力を**両方保存できたときだけ**投入する。旧: どちらも握り潰しで、
        //   書けなくても Work を投入していた。マーカーが無いと Worker は所有権なしと判定して何もせず、
        //   画面だけ「開始しました」＝実行中が永久に残る無言の失敗になる（容量不足・I/O 失敗で再現）。
        val markerOk = OptimizationWorker.beginRun(getApplication(), runId)
        // 所有権を確立してから旧途中状態を掃除する（Worker が開始時に再保存する）。
        //   [3.410.0/B-06] 消し残りは黙って捨てず記録する（残ると次回起動が古い状態を掴む）。
        if (markerOk) {
            clearBgFiles("背景最適化の開始（旧途中状態の掃除）", keepRunId = true)
        }
        // [外部レビュー P1-01] 旧: 素の `writeText`＝非原子。書き込み途中でプロセスが kill されると
        //   `magi_bg_input.json` が壊れた JSON のまま残り、旧ファイルは開始前に既に消してあるため
        //   復元の当てが無い（Worker 自身は doWork() 冒頭で同じファイルを原子的に書き直す＝
        //   OptimizationWorker.kt:118-119 の「入力退避」だが、それが走る**前**に落ちれば意味が無い）。
        //   ここも同じ原子書き込みへ揃える。
        val inputOk = markerOk && runCatching {
            OptimizationWorker.files(getApplication()).writeAtomically(
                OptimizationWorker.inputFile(getApplication()), StateParser.serialize(st0, sched0),
            )
        }.getOrDefault(false)
        if (!markerOk || !inputOk) {
            clearBgFiles("背景最適化の開始に失敗")
            notify("閉じている間の最適化を始められませんでした（作業用のファイルを保存できませんでした）。端末の空き容量を確かめて、もう一度お試しください", "W")
            return
        }
        // [3.328.0] この結果を後で当ててよいかを判断するための入力の指紋。
        bgStateKey = stateKey(st0)
        bgRunId = runId
        bgGuard.begin(runId)   // 投入の時点で閉じる（Worker が running を立てるまで待たない）
        // [3.475.0/論理監査] keep-best の比較先は「この実行に渡した入力」。旧: resultSchedule（前回の結果）と
        //   比較していたため、前回結果のあとに手編集した盤面で背景実行すると、入力より悪化さえしていない
        //   その編集が「前回の結果を維持」の名目で黙って巻き戻された（前景 runV6FullOptimize は元から入力比較）。
        bgInput = sched0.copy2D()
        OptimizationRepository.request = st0 to sched0.copy2D()
        OptimizationRepository.seconds = _ui.value.budgetSec
        OptimizationRepository.workers = _ui.value.workers
        val work = androidx.work.OneTimeWorkRequestBuilder<OptimizationWorker>()
            .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            // [P2修正/レビュー指摘] 予算秒数・並列数を WorkManager の inputData に永続化。プロセス再起動後の
            //   再実行でも開始時の条件（例: 300秒/8並列）が保たれる（旧: インメモリのみで既定60秒/4並列に化けた）。
            //   [外部レビュー N6] 方式・仕上げ最適化も載せる＝前景と同じ条件で計算する（RunConfig の KDoc 参照）。
            .setInputData(androidx.work.Data.Builder()
                .putAll(OptimizationRepository.RunConfig(_ui.value.budgetSec, _ui.value.workers, _ui.value.softPolish, _ui.value.v6Algorithm,
                    com.magi.app.v6.PolishGate.snapshot()).toInput())
                .putLong(OptimizationWorker.KEY_RUN_ID, runId)
                .build())
            .build()
        // [外部レビュー P1-02] 旧: enqueue が例外を投げると、直前に立てたマーカー・入力ファイル・
        //   所有権が残ったまま関数を抜けていた（次回起動が「中断されました」と誤案内しうる）。
        //   保存の成否と同じ扱いへ揃える＝失敗したら所有権を確認したうえで片付け、開始失敗を通知する。
        //   enqueue が成功したときだけ「開始しました」を表示する。
        fun handleEnqueueFailed() {
            OptimizationRepository.request = null
            bgStateKey = 0L
            bgRunId = 0L
            bgGuard.end(runId)
            clearBgFiles("バックグラウンド最適化の投入に失敗")
            notify("閉じている間の最適化を始められませんでした（端末が実行の予約を受け付けませんでした）。もう一度お試しください", "W")
        }
        val op = runCatching {
            androidx.work.WorkManager.getInstance(getApplication())
                .enqueueUniqueWork(OptimizationWorker.UNIQUE, androidx.work.ExistingWorkPolicy.REPLACE, work)
        }.getOrNull()
        if (op == null) {
            handleEnqueueFailed()
            return
        }
        bgHadResult = _ui.value.hasResult
        _ui.update { it.copy(messageIsError = false, running = true, elapsedMs = 0, keptPrevious = false, hasResult = false, interruptedRun = false, interruptedInfo = null, message = "勤務表をつくり始めました。閉じても大丈夫です（できたら通知します）") }
        startRunClock(System.currentTimeMillis())
        writeRunMarker("bg")
        logOp("I", OpLogText.startLine("バックグラウンド最適化 開始 (予算${_ui.value.budgetSec}s, 並列${_ui.value.workers}, 方式${_ui.value.v6Algorithm}, 直す順番=${objectiveMethodLabel(_ui.value.objectiveMethod)})",
            st0.startDate, st0.endDate, st0.dayCount, st0.staffCount, stateKey(st0), boardKey(sched0)))   // [3.694.0] 前景の開始行と同じ項目
        logOpIfChanged("I", OpLogText.settingsStartLine(settingsStartWords()))
        // [3.592.0] runCatchingは同期例外しか捉えない。enqueueUniqueWorkが返すOperationの完了を
        //   非同期に監視し、後から失敗した場合も開始失敗と同じ片付けをする（置き換え済みなら何もしない）。
        viewModelScope.launch {
            val failed = suspendCancellableCoroutine<Boolean> { cont ->
                op.result.addListener({
                    val f = runCatching { op.result.get() }.isFailure
                    if (cont.isActive) cont.resume(f)
                }, { it.run() })
            }
            if (com.magi.app.work.asyncEnqueueFailureCleansUp(failed, bgRunId, runId)) {
                handleEnqueueFailed()
                clearRunMarker()   // 始まっていない＝次の起動で「中断されました」と言わない
                endBackgroundWithoutResult()
            }
        }
    }

    /** [3.475.0] 破棄する背景結果の後始末を一箇所に。旧: 「入力が変わった」分岐だけこれを一切せず、
     *  結果ファイルが残って次回起動時に無関係なデータへ復元されうる穴があった。 */
    private fun discardBgResult(reason: String, keepFiles: Boolean = false) {
        if (!keepFiles) {
            clearRunMarker()
            clearBgFiles(reason)
        }
        OptimizationRepository.request = null
        OptimizationRepository.publishResult(null)
    }

    /** 表示中の盤面を数え直す（途中経過の件数で書き換わった画面を戻す）。待つ間に盤面・設定・実行が変わっていたら触らない。 */
    private fun recountShown() {
        val st = state ?: return; val shown = currentSchedule ?: return
        val board = shown.copy2D()
        viewModelScope.launch {
            try {
                val rep = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st, board) }
                if (state !== st || currentSchedule !== shown || !shown.contentDeepEquals(board) || optimizeInFlight()) return@launch
                pushReport(st, board, rep)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logOp("W", "表示中の勤務表を数え直せませんでした: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** 閉じている間の作成が結果なしで終わった（停止・失敗・破棄）: 始める前の「つくった勤務表」の旗へ戻し、件数を表示中の盤面のものに戻す（前景の停止・失敗と同じ）。 */
    private fun endBackgroundWithoutResult(message: String? = null, isError: Boolean = false) {
        val had = bgHadResult; bgHadResult = false
        _ui.update { it.copy(running = false, hasResult = it.hasResult || had, messageIsError = if (message == null) it.messageIsError else isError, message = message ?: it.message) }
        recountShown()
    }

    /** Worker が結果なしで降りた（開始前の離脱・失敗・停止・置き換え）なら、この実行の編集ガードを開けて、終わったことを知らせる。 */
    private fun releaseGuardIfEndedWithoutResult() {
        val id = bgGuard.pendingRunId
        if (id == 0L || OptimizationRepository.ended.value != id) return
        if (OptimizationRepository.result.value?.runId == id) return   // 結果の反映（applyBgResult）が開ける
        bgGuard.end(id)
        if (bgRunId == id) { bgStateKey = 0L; bgRunId = 0L; bgInput = null }
        clearRunMarker()   // この実行の終わりは今知らせる＝次の起動で「中断されました」と言わない
        if (!phases.hasJob && checkJob?.isActive != true && !OptimizationRepository.running.value) {
            val why = OptimizationRepository.failureOf(id)
            endBackgroundWithoutResult((if (why != null) "勤務表をつくれませんでした（$why）" else "閉じている間の作成は、結果を出さずに終わりました") +
                "。表示は始める前の勤務表です。もう一度お試しください（詳しくは設定＞詳細設定＞ログ）", isError = true)
        }
    }

    private suspend fun applyBgResult(r: OptimizationRepository.BgResult) {
        try { applyBgResultGuarded(r) } finally { bgGuard.end(r.runId) }
        _ui.update { it.copy(agentCue = it.agentCue + 1) }
    }

    /** 反映の直前の再確認に通らなかった結果を捨てる（待つ間に実行・入力・盤面が変わった）。 */
    private fun abandonStaleBgResult() {
        bgStateKey = 0L; bgRunId = 0L; bgInput = null
        logOp("W", "バックグラウンド最適化の結果を破棄しました（反映の直前に実行・入力・盤面のいずれかが変わっていたため）")
        discardBgResult("背景結果: 反映直前の再確認で破棄")
        endBackgroundWithoutResult("閉じている間の最適化の結果は反映しませんでした（実行中に勤務表か設定が変わったため）。今の内容で再作成してください。", isError = true)
    }

    private suspend fun applyBgResultGuarded(r: OptimizationRepository.BgResult) {
        val st0 = state ?: return
        // [3.328.0/外部レビュー] 背景の結果は「開始時の入力」に対して計算されたもの。実行中に別のデータを
        //   開く・取り込むなどで入力が変わっていたら、その結果は今の入力の答えではないので捨てる
        //   （旧: 現在の state へ無条件に当てていた）。指紋が未記録(0)の経路＝プロセス再起動後の
        //   ファイル復元は、結果ファイルが state ごと持つので自己整合＝従来どおり通す。
        // [3.410.0/U-01] 実行の識別子で先に弾く。入力の指紋は**入力が同じなら別の実行でも一致する**ので、
        //   置き換えられた古い実行が完了間際に publish した結果を通してしまう。r.runId==0 は識別子を
        //   持たない経路（プロセス再起動後のファイル復元）＝従来どおり通す。
        if (bgRunId != 0L && r.runId != 0L && r.runId != bgRunId) {
            logOp("W", "バックグラウンド最適化の結果を破棄しました（置き換えられた古い実行の結果）")
            OptimizationRepository.dropResult(r)   // [外部レビュー R6] 残すと次の起動の復元後に当たる
            return
        }
        // [3.475.0/論理監査] `bgStateKey`（インメモリ）はプロセス再起動で 0 に戻り、以後は runId/指紋の両方が
        //   照合されないまま**いま開いている別データへ**結果が当たり得た。Worker が入力から詰めた
        //   `r.stateKey`（0=未対応の旧経路）があれば、bgStateKey が 0 でも常にこれと照合する。
        val mismatch = (bgStateKey != 0L && bgStateKey != stateKey(st0)) ||
            (bgStateKey == 0L && r.stateKey != 0L && r.stateKey != stateKey(st0))
        if (mismatch) {
            bgStateKey = 0L; bgRunId = 0L; bgInput = null
            logOp("W", "バックグラウンド最適化の結果を破棄しました（最適化中に設定またはデータが変わったため）")
            // [3.475.0] 旧: この分岐だけファイル/公開結果を片付けず、次回起動が古い結果を復元しうる穴だった。
            discardBgResult("背景結果: 入力が変わったため破棄")
            endBackgroundWithoutResult("閉じている間の最適化の結果は反映しませんでした（実行中に設定かデータが変わったため）。今の内容で再作成してください。", isError = true)
            return
        }
        // [3.475.0/論理監査] keep-best の比較先は「この実行の入力」（bgInput）。旧: 前回の結果
        //   (resultSchedule) と比較していたため、前回結果のあとに手編集した盤面で背景実行すると、
        //   入力より悪化していないその編集が「前回の結果を維持」の名目で黙って巻き戻された。
        //   bgInput が無い（プロセス再起動後の復元経路）ときだけ、従来どおり前回の結果と比較する。
        val prev = bgInput ?: resultSchedule
        // 投入後に盤面が変わっていたら（ガードをすり抜けた編集）、この結果は今の盤面の答えではない。
        val input = bgInput
        if (input != null && currentSchedule?.contentDeepEquals(input) != true) { abandonStaleBgResult(); return }
        val before = com.magi.app.work.BgApplySnapshot(bgRunId, st0, stateKey(st0), currentSchedule)
        val prevReport = prev?.let { p -> withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st0, p) } }
        // 前景と同じく、比べる基準は個人上限0のセルを外した盤面（表示は維持する盤面そのものの採点）。
        val prevCmp = prev?.let { p -> withContext(Dispatchers.Default) { capZeroClearedReport(st0, p) } } ?: prevReport
        // 評価を待つ間に実行の世代・入力・盤面が変わっていたら当てない。
        val stNow = state
        if (!before.unchanged(bgRunId, stNow, stNow?.let { stateKey(it) } ?: 0L, currentSchedule)) { abandonStaleBgResult(); return }
        bgStateKey = 0L; bgRunId = 0L; bgInput = null
        if (prev != null && prevReport != null) {
            val newHard = r.report.hard.toLong(); val newTotal = r.report.total
            // [3.287.0 keep-best統一 → 3.289.0 で単一ソースへ委譲] 手書きの3節複製をやめ betterReport
            //   （hard→weightedScore→total）に一本化。将来の順序変更でここだけ取り残される事故を防ぐ。
            val worse = betterReport(prevCmp ?: prevReport, r.report)
            if (worse) {
                val nowScore = KeptResultText.Score(newHard, r.report.weightedScore, newTotal)
                val prevScore = KeptResultText.Score(prevReport.hard.toLong(), prevReport.weightedScore, prevReport.total)
                val kept = prev.copy2D()
                currentSchedule = kept
                resultSchedule = kept
                state = st0.withSchedule(kept)
                setPolishDiagnostics(null, 0, kept)
                // [3.475.0/論理監査] runLabel を付ける。旧: 背景実行の診断は「実行外」に分類され、
                //   1回でも手編集すると rawDiagLogs が上書きされて書き出しログから消えていた。
                pushReport(state ?: st0, kept, prevReport, runLabel = "バックグラウンド最適化") { it.copy(
                    messageIsError = false,
                    running = false, hasResult = true, relaxedBoard = false, engineRan = true, ranBeforeEdit = false,
                    message = KeptResultText.screen(r.report.breakdown, prevReport.breakdown), keptPrevious = true,
                ) }
                logOp("I", KeptResultText.log("バックグラウンド", nowScore, prevScore))
                // 前景の維持分岐と同じ＝次回ヒントの族は維持した盤面から取る。
                lastResultHard = prevReport.hard.toLong()
                lastTopHardFamily = if (prevReport.hard > 0) topHardFamilyJp(prevReport.breakdown) else null
                val saved = persistNow()
                if (!saved) logOp("W", "背景結果: 維持した勤務表を保存できなかったため、復元元のファイルを残しました")
                discardBgResult("背景結果: 前回を維持", keepFiles = !saved)
                startAutoTrials()
                return
            }
        }
        val sched = r.schedule.copy2D()
        currentSchedule = sched
        resultSchedule = sched
        state = st0.withSchedule(sched)
        captureAlternatives(r.alternatives)   // [3.592.0] 背景結果にも前景と同じ「他の案」を反映する
        val notes = r.notes
        setPolishDiagnostics(notes?.plateau, notes?.pinBlocks?.attempts ?: 0, sched, notes?.pinBlocks)
        pushReport(state ?: st0, sched, r.report, runLabel = "バックグラウンド最適化") { it.copy(
            messageIsError = false,
            running = false, hasResult = true, relaxedBoard = false, engineRan = true, ranBeforeEdit = false, keptPrevious = false,
            runSummary = prev?.let { runSummaryOf(com.magi.app.v6.ChangeSummary.of(st0, it, sched, r.report, prevReport)) },
            runDelta = prevReport?.let { runDeltaText(it.breakdown, r.report.breakdown) },
            stopSummary = notes?.stop, boundSummary = notes?.bound, hardCauses = emptyList(),
            message = completedText(r.report.hard, r.report.breakdown, "（閉じている間に計算）"),
        ) }
        notes?.time?.let { logOp(if (it.overBudget) "W" else "I", it.opLine()) }
        if (r.report.hard > 0) explainHardCauses(st0.withSchedule(sched), sched.copy2D(), r.report.hard)
        logOp("I", "バックグラウンド最適化 完了 必須=${r.report.hard} 合計=${r.report.total} 重み=${r.report.weightedScore.toLong()}")
        lastResultHard = r.report.hard.toLong()
        lastTopHardFamily = if (r.report.hard > 0) topHardFamilyJp(r.report.breakdown) else null
        // [C1] 完了で途中状態ファイルを削除。ただし反映した盤面の保存が成功してから（保存前に落ちると結果を失う）。
        val cleared = com.magi.app.work.clearAfterSaved({ persistNow() }) { clearRunMarker(); clearBgFiles("背景最適化 完了") }
        if (!cleared) logOp("W", "背景最適化の結果を保存できなかったため、結果のファイルを残しました（次回起動で再び反映できます）")
        // 消費したらクリア（再生成時の二重適用を防ぐ）
        OptimizationRepository.request = null
        OptimizationRepository.publishResult(null)
        startAutoTrials()
    }

    /** 1.2秒デバウンスで状態をアプリ専用領域に保存。失敗は黙殺（次回操作で再試行）。 */
    /**
     * [3.410.0/U-03・B-03] 自動保存を**原子書き込み**にし、失敗を**一度だけ**知らせる。
     *
     * 旧: 素の `writeText` を `runCatching` で握り潰していた。実害2つ——
     * ①書き込み中にプロセスが落ちると**壊れた JSON が自動保存に残る**（起動時にそれを読む＝
     *   編集が丸ごと失われるうえ理由も分からない。3.336.0 が bg 結果に対して直したのと同じ形）
     * ②容量不足などで保存できていないのに画面もログも無反応＝利用者は保存されたと信じて編集を続ける。
     * 1.2秒ごとに走るので毎回は出さず、**成功→失敗へ変わった瞬間**だけ出す。
     */
    internal fun autoSave() {
        if (!hydrated) return
        _ui.update { it.copy(saveState = SaveState.Dirty) }   // [3.529.0] SaveState の KDoc 参照
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(1200)
            val gen = ++saveGen   // main で採番＝入力を固定した時点の状態順
            val build = exportJsonDeferred() ?: return@launch
            val json = withContext(Dispatchers.Default) { build() }   // [3.569.0] 文字列化は main で行わない
            _ui.update { it.copy(saveState = SaveState.Saving) }
            val ok = writeAutosave(gen, json)
                ?: return@launch   // より新しい世代が先に書かれた＝この世代は捨てる（通知しない・状態も上書きしない）
            _ui.update { it.copy(saveState = if (ok) SaveState.Saved else SaveState.Failed) }
            reportNonAtomicSave()   // [3.428.0/#7] 記録は **main へ戻ってから**（下の KDoc 参照）
            reportAutoSave(ok)
            if (ok && resultAdoptedAtMs > 0L) {
                logOp("I", "計算結果の保存が完了しました（計算完了から ${String.format(java.util.Locale.ROOT, "%.1f", (System.currentTimeMillis() - resultAdoptedAtMs) / 1000.0)} 秒）")
                resultAdoptedAtMs = 0L
            }
        }
    }

    /** 自動保存の書き込み本体（IO）。null＝より新しい世代が先に書かれた。 */
    private suspend fun writeAutosave(gen: Int, json: String): Boolean? = withContext(Dispatchers.IO) {
        saveGate.writeTextIfLatest(gen, autosaveFile, json) { nonAtomicSaveSeen = true }
    }

    /**
     * デバウンスせずに今の状態を保存し、**書けたかを返す**。復元元（背景結果・途中最良）を消す前に呼ぶ。
     * より新しい世代が先に書かれていたら、それは今の状態を含むので成功扱い。
     */
    private suspend fun persistNow(): Boolean {
        if (!hydrated) return false
        saveJob?.cancel()
        val gen = ++saveGen
        val build = exportJsonDeferred() ?: return false
        _ui.update { it.copy(saveState = SaveState.Saving) }
        val json = withContext(Dispatchers.Default) { build() }
        val ok = writeAutosave(gen, json) ?: true
        _ui.update { it.copy(saveState = if (ok) SaveState.Saved else SaveState.Failed) }
        reportNonAtomicSave()
        if (reportAutoSave(ok).retryLater) autoSave()   // 取り消したデバウンス保存を戻す
        return ok
    }

    /** 直前の保存が成功したか（失敗を連続で通知しない）と、保存の失敗のダイアログを出す瞬間。 */
    private val saveFail = SaveFailNotifier()
    /** 利用者が「もう一度保存する」を押した保存の最中か（失敗したら「まだ保存できていません」）。 */
    private var saveRetrying = false
    /** 計算の結果を採った時刻（0＝無し）。次に保存が書けた時にログへ「計算完了から何秒で保存できたか」を 1 行出す（測定の前提、backlog #48）。 */
    private var resultAdoptedAtMs = 0L

    /**
     * [3.428.0/#7] 原子置換を諦めた（rename 不能）ことを書き込み側から受け取る旗。
     * **`Dispatchers.IO` から立つ**ので `@Volatile`。ここでは旗を立てるだけにして、記録は
     * [reportNonAtomicSave] が main へ戻ってから行う——`logOp` は `opLog`(ArrayDeque) を変更し
     * `_ui.update` を呼ぶので、背景スレッドから呼ぶと 3.176.0 で決めた
     * 「共有可変と `_ui` への書き込みはメインスレッドの単一ライタに限る」を破る。
     */
    @Volatile private var nonAtomicSaveSeen = false

    /** 一度だけ記録したか（1.2秒ごとに走るので毎回は出さない）。main からのみ触る。 */
    private var nonAtomicSaveLogged = false
    /** 自動保存以外で原子置換を諦めたと記録済みのファイル名（main からのみ触る）。 */
    private val nonAtomicNamesLogged = HashSet<String>()

    /**
     * rename が使えず**原子性を諦めて直接書いた**ことを記録する。書き込みは成功しうるので失敗としては
     * 扱わないが、この経路で書いている最中にプロセスが落ちると**壊れた自動保存が残る**（原子置換を
     * 入れた動機そのもの）。旧: 黙ってフォールバックしており、後から読める痕跡が無かった。
     */
    private fun reportNonAtomicSave() {
        // 自動保存以外（背景の入力・途中経過・完了結果など onNonAtomic を渡さない書き込み）の諦めも、ファイルごとに 1 度だけ残す（M-01）。
        com.magi.app.work.NonAtomicWrites.drain().distinct().filter { nonAtomicNamesLogged.add(it) && it != autosaveFile.name }.takeIf { it.isNotEmpty() }?.let {
            logOp("W", "原子置換（一時ファイルの差し替え）が使えず直接書き込みました: ${it.joinToString("・")}（書き込み中にアプリが強制終了するとそのファイルが使えなくなる可能性があります）")
        }
        if (nonAtomicSaveLogged || !nonAtomicSaveSeen) return
        nonAtomicSaveLogged = true
        logOp("W", "自動保存で原子置換（一時ファイルの差し替え）が使えず直接書き込みました" +
            "（書き込み中にアプリが強制終了すると自動保存が使えなくなる可能性があります）")
    }

    private fun reportAutoSave(ok: Boolean): SaveOutcome {
        val r = saveFail.report(ok, saveRetrying)
        if (r.setDialog) _ui.update { it.copy(saveFailDialog = r.dialog) }
        when (r.notice) {
            SaveNotice.RECOVERED -> logOp("I", "自動保存が復旧しました")
            SaveNotice.FAILED -> notify(SAVE_FAILED_NOTICE, "W")
            null -> {}
        }
        return r
    }

    /** 「もう一度保存する」（ホーム・設定・上部の語・ダイアログ）。失敗したらダイアログを「まだ保存できていません」で出し直す。 */
    fun retrySave() {
        saveRetrying = true
        try { saveNow() } finally { saveRetrying = false }
    }

    /** 上部の「自動保存できていません」から、保存の失敗のダイアログを開き直す。 */
    fun showSaveFailDialog() {
        if (_ui.value.saveState == SaveState.Failed) _ui.update { it.copy(saveFailDialog = it.saveFailDialog ?: SaveFailDialog.FIRST) }
    }

    fun dismissSaveFailDialog() = _ui.update { it.copy(saveFailDialog = null) }

    /**
     * 即時保存（デバウンスなし・同期書込）。バックグラウンド遷移(onStop/onPause)から呼び、
     * 保留中の編集を確実に永続化する。autoSave の1200msデバウンス中に
     * プロセスが破棄されても編集が失われないようにするための保険。
     */
    fun saveNow() {
        if (!hydrated) return
        saveJob?.cancel()
        val t0 = System.nanoTime()
        val gen = ++saveGen
        val json = exportJson() ?: return
        _ui.update { it.copy(saveState = SaveState.Saving) }
        // [3.410.0/U-03] 即時保存も同じ扱い（原子書き込み＋失敗の通知）。
        // saveNow は同期（main）なので旗を立てたその場で記録して構わない。
        // [3.485.0] 走行中の自動保存とはゲートのロックで直列化（同期呼出しの世代は常に最新＝捨てられない）。
        val ok = saveGate.writeTextIfLatest(gen, autosaveFile, json) { nonAtomicSaveSeen = true } ?: true
        _ui.update { it.copy(saveState = if (ok) SaveState.Saved else SaveState.Failed) }
        reportNonAtomicSave()
        reportAutoSave(ok)
        // [賢い修正・saveNowメインスレッドI/O] 意図的な同期I/O（上記 SAVE_NOW_SLOW_MS の KDoc参照）を
        // 前提のまま残すが、想定外に長く main を塞いだ回だけ観測できるようにする（表示・エンジンは不変）。
        val ms = (System.nanoTime() - t0) / 1_000_000
        if (ms >= SAVE_NOW_SLOW_MS) logOp("W", "即時保存に${ms}ms（想定より遅い。端末のストレージ負荷をご確認ください）")
    }

    /** 段を積めたら true（積めないときに通知を前の操作の段へ結ばないため）。 */
    internal fun pushUndo(label: String? = null, invalidate: Boolean = true, colorKey: String? = null): Boolean {
        if (invalidate) dropCsvImport()
        val snap = snapNow(label, colorKey) ?: return false
        undoStack.addLast(snap)
        val oldest = ArrayList<UndoSnap>()
        while (undoStack.size > 30) oldest += undoStack.removeFirst()
        pushLoss = PushLoss(snap.serial, redoStack.toList(), oldest)
        redoStack.clear()   // 新しい操作は redo 履歴を無効化（標準的な undo/redo 挙動）
        if (!invalidate) { _ui.update { it.copy(canUndo = true, canRedo = false) }; return true }
        // [3.475.0/論理監査] 盤面/設定が変わる操作は必ずここを通る＝改善提案（別の盤面で計算した差分）を
        //   その場で無効化する。旧: 提案は findFixSuggestions と applyFixSuggestion でしか書き換えられず、
        //   セル編集・取込・職員削除のあとも古い提案が表示され、適用時に別セル/別職員へ書いていた。
        // [3.529.0/外部仕様書取り入れ] 「他の案」も同根で無効化する（旧: fixSuggestions だけ外していた）。
        alternativeScheds = emptyList()
        // 完了カードの前後比較（runSummary）も直前の実行の盤面の話＝同じ理由で外す。
        _ui.update { it.copy(canUndo = true, canRedo = false, fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, fixDoneKey = "", fixFailedKey = "", stalledHardFamilies = emptyList(), alternatives = emptyList(), alternativeLines = emptyList(), runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList(), preDraftNotice = null) }
        return true
    }

    private fun clearUndo() {
        undoStack.clear()
        redoStack.clear()
        _ui.update { it.copy(canUndo = false, canRedo = false) }
    }

    /** 直前の編集・取込・計算開始前の状態へ戻す（最大30段）。現在状態は redo へ退避。 */
    fun undo() {
        if (job?.isActive == true || optimizeInFlight()) return   // [3.328.0] 背景の最適化中も抑止（job は前景のみ）
        val snap = undoStack.removeLastOrNull() ?: return
        if (restoreDisplayOnly(snap, toRedo = true)) return
        dropCsvImport()
        pendingGuided = null   // 案内で入れた結果の行は、戻した盤面には結ばない
        snapNow(snap.label)?.let { redoStack.addLast(it) }   // [Web反映] 現在をやり直し用に退避（同じ操作名を引き継ぐ）
        state = snap.st
        val restoredSched = Array(snap.sched.size) { snap.sched[it].clone() }
        currentSchedule = restoredSched
        // [3.500.1/外部レビュー] 元に戻すは手操作＝「計算済み」ではない。前の結果盤面と改善提案はこの盤面とは別の実体なので外す
        //   （提案は 3.475.0 の指紋照合でも弾かれるが、画面に古い候補を残さない）。
        resultSchedule = null
        restoreAlts(snap.alts)
        val label = snap.label
        val stalled = stalledAfterRestore(snap.st, restoredSched)
        _ui.update { it.copy(messageIsError = false, structureEdited = true, canUndo = undoStack.isNotEmpty(), canRedo = true,
            relaxedBoard = false, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit, fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, fixDoneKey = "", fixFailedKey = "", stalledHardFamilies = stalled, runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList(), preDraftNotice = null,
            editRev = it.editRev + 1,
            alternatives = snap.alts?.summaries ?: emptyList(), alternativeLines = snap.alts?.lines ?: emptyList(), alternativesWorse = snap.alts?.worse ?: emptyList(), alternativeApplied = snap.alts?.applied ?: -1,
            // [3.592.0] setCell/setCellsと同様、再検査(refreshCheck)を待たず盤面を即時反映する
            //   （再検査が失敗/停止すると画面だけ元のまま残っていた）。
            schedule = restoredSched.map { it.toList() }).withWishDisplay(snap.st) }
        postOpNotice(if (label != null) "元に戻す: $label" else "1つ前に戻しました", undoable = false)
        logOp("I", "元に戻す" + (label?.let { ": $it" } ?: ""))
        refreshCheck()
        autoSave()
    }

    /** [Web反映] 元に戻した操作をやり直す。手動修正のループ（修正→戻す→やり直し）を支える。 */
    fun redo() {
        if (job?.isActive == true || optimizeInFlight()) return   // [3.328.0] 背景の最適化中も抑止（job は前景のみ）
        val snap = redoStack.removeLastOrNull() ?: return
        if (restoreDisplayOnly(snap, toRedo = false)) return
        dropCsvImport()
        pendingGuided = null
        snapNow(snap.label)?.let { undoStack.addLast(it) }
        state = snap.st
        val restoredSched = Array(snap.sched.size) { snap.sched[it].clone() }
        currentSchedule = restoredSched
        resultSchedule = null   // [3.500.1] undo() と同じ理由
        restoreAlts(snap.alts)
        val label = snap.label
        val stalled = stalledAfterRestore(snap.st, restoredSched)
        _ui.update { it.copy(messageIsError = false, structureEdited = true, canUndo = true, canRedo = redoStack.isNotEmpty(),
            relaxedBoard = false, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit, fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, fixDoneKey = "", fixFailedKey = "", stalledHardFamilies = stalled, runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList(), preDraftNotice = null,
            editRev = it.editRev + 1,
            alternatives = snap.alts?.summaries ?: emptyList(), alternativeLines = snap.alts?.lines ?: emptyList(), alternativesWorse = snap.alts?.worse ?: emptyList(), alternativeApplied = snap.alts?.applied ?: -1,
            schedule = restoredSched.map { it.toList() }).withWishDisplay(snap.st) }   // [3.592.0] undo()と同じ理由
        postOpNotice(if (label != null) "やり直す: $label" else "やり直しました", undoable = false)
        logOp("I", "やり直し" + (label?.let { ": $it" } ?: ""))
        refreshCheck()
        autoSave()
    }

    /** 表示色だけの段を戻す軽い経路（applyDisplayOnly と同じく結果・他の案・直し方・完了要約を残し、検査も回さない）。
     *  差が表示色だけでなければ false＝通常の元に戻す/やり直すへ。 */
    private fun restoreDisplayOnly(snap: UndoSnap, toRedo: Boolean): Boolean {
        val key = snap.colorKey ?: return false
        val st = state ?: return false; val sc = currentSchedule ?: return false
        if (!DisplayOnlyUndo.differsOnlyInColors(snap.st, snap.sched, st, sc)) return false
        snapNow(snap.label, key)?.let { (if (toRedo) redoStack else undoStack).addLast(it) }
        state = snap.st
        val verb = if (toRedo) "元に戻す" else "やり直す"
        _ui.update { it.copy(messageIsError = false, structureEdited = true, editRev = it.editRev + 1,
            canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()).withShiftColors(snap.st) }
        postOpNotice("$verb: ${snap.label}", undoable = false)
        logOp("I", if (toRedo) "元に戻す: ${snap.label}" else "やり直し: ${snap.label}")
        autoSave()
        return true
    }

    fun load(json: String, note: String = "", onLoaded: (() -> Unit)? = null) = loadAsync(json, note = note, onLoaded = onLoaded)

    /**
     * [⛏6] ゼロから作る起点。最小の有効データ(1シフト/1グループ/1スタッフ/31日)を
     * 既存の load() 経路(StateParser→validate→Problem→makeUi)にそのまま流す。サンプル
     * (assets/sample_state_v6.json)と同じ構造を最小化したものなので、専用の初期化ロジックを
     * 持たず実行時の不整合リスクを抑える。読み込み後はユーザーが条件タブ(年次マスター)で
     * シフト/グループ/スタッフを一括追加して育てる想定。
     */
    fun initBlankState() {
        // 新しいデータの対象月は来月（月末に来月の勤務表をつくる業務＝setNextMonth と同じ起点）。旧: 2026 年 1 月固定。
        val first = java.time.LocalDate.now().plusMonths(1).withDayOfMonth(1)
        val days = first.lengthOfMonth()
        val sched = (0 until days).joinToString(",") { "0" }
        val seed = """
            {"startDate":"$first","endDate":"${first.plusDays(days - 1L)}",
            "shifts":[{"name":"休み","kigou":"休","need1":"","need2":""}],
            "groups":[{"name":"グループA","kigou":"A"}],
            "staff":[{"name":"職員1","groupIdx":0}],
            "use2Patterns":true,
            "groupShift":[[1]],"groupShiftApt":[[""]],
            "cons1":[],"cons2":[],"cons3":[],"cons3n":[],"cons3m":[],"cons3mn":[],"cons41":[],"cons42":[],
            "wishes":{},"staffRange":{},"needDay1":{},"needDay2":{},
            "schedule":[[$sched]]}
        """.trimIndent()
        load(seed)
    }

    /**
     * [3.409.0] 入口ガードを追加。3.404.0 は「完了時に `currentSchedule` と `state` を丸ごと差し替える」
     * ジョブを3つ（読み込み・CSV取込・初期解生成）名指ししたが、**ここだけガードが無かった**。
     * `job?.cancel()` は前景ジョブしか止めず（背景の最適化は `OptimizationRepository` 側で走り続ける）、
     * さらに走行中の最適化の `NonCancellable` な keep-best ハンドラと競合する。頼れるのは
     * `ui.running` ではない——3.404.0 自身がそれを表示専用へ降格させたため。
     *
     * [fromRestore] は**起動時の復元だけ**が渡す。背景実行の最中にアプリが起動して state を復元するのは
     * 正常な経路なので、ここを塞ぐと退行になる（結果は完了時に `applyBgResult` が別途適用する）。
     */
    /**
     * @param note [3.414.0/I-02] 読込完了メッセージの末尾へ足す一言。CSV取込のように**期間を推定して
     *   いる**経路が、その事実を利用者へ届けるための唯一の口（旧: 呼出側が `_ui.update` で出しても
     *   この関数の「読込完了: …」が必ず上書きしていた）。既定は空＝JSON 読込などは従来どおり。
     */
    fun loadAsync(rawJson: String, markResult: Boolean = false, fromRestore: Boolean = false, note: String = "", onLoaded: (() -> Unit)? = null) {
        if (!fromRestore && runBlockedByInFlight("読み込み")) return
        val json = MojibakeRepair.repair(rawJson)
        // [3.282.0/新領域ログ監査] 旧: 参照比較(`!==`)のため BOM 除去だけの健全なファイルでも毎回
        //   「文字化けを自動修復」と誤警告していた。実際に二重エンコードを復号したときだけ警告し、
        //   元ファイル自体は直らない（再取込のたび修復が走る）ことも案内する。
        val repaired = MojibakeRepair.wasDecoded(rawJson, json)
        job?.cancel()
        _ui.update { it.copy(messageIsError = false, running = true, message = "読込中…") }
        // [3.404.0] 読み込みも「完了時に state と勤務表を丸ごと差し替える」ジョブ＝その間の編集を止める。
        val boardToken = beginBoardJob(MagiPhase.Loading)
        // 差し替えの後で診断(pushReport)が中止・失敗したら読込前へ戻す（importCsv の 3.592.0 と同じ）。
        var rollback: (() -> Unit)? = null
        job = viewModelScope.launch {
            try {
                if (repaired) logOp("W", "文字化け（二重エンコード）を自動修復して読み込みました。元のファイル自体は修復されません（「データを保存」で保存し直すと次回からこの警告は出ません）")
                var endDateFixedFrom: String? = null   // [3.486.0] endDate を日数に合わせて補正したときの旧値
                var normalizedOnLoad = false          // [3.491.0] 読込時の正規化で state が差し替わったか
                val loaded = withContext(Dispatchers.Default) {
                    val parsed = StateParser.parse(json)
                    // [3.486.0] endDate と日数の食い違いは検証を通り抜けていた＝日数を正として endDate を揃える。
                    val st0 = Ws1Ops.normalizeEndDate(parsed)
                    if (st0.endDate != parsed.endDate) endDateFixedFrom = parsed.endDate
                    validate(st0)?.let { return@withContext Result.failure<LoadedProblem>(IllegalArgumentException(it)) }
                    // [3.488.0] 検証を通ったあとで groupShiftApt を G×K に揃える（空配列・行不足は空欄＝目標なし）。
                    val st = Ws1Ops.normalizeGroupShiftApt(st0)
                    normalizedOnLoad = st !== parsed
                    val p = cachedProblem(st)
                    val init = p.initialAssignment()
                    val report = UnifiedViolationChecker.check(st, init)
                    Result.success(LoadedProblem(st, init, report))
                }
                loaded.fold(
                    onSuccess = { lp ->
                        // [判断設計監査 #3] 置換直前の状態を1世代退避。「開く前のデータに戻す」
                        //   （restorePreviousData）で往復できる（戻す操作自体も退避を挟む＝スワップ）。
                        // [3.289.0/外部レビューMedium] 旧: fire-and-forget の launch で退避していたため、
                        //   ①「戻す」を連続で押すと退避ファイルの更新前の内容を読み、同じデータが2回出る
                        //   （＝「もう一度押すと入れ替わる」というUI契約が破れる）②状態切替後・書込前の
                        //   プロセス終了で退避が消えるのに復元可能表示だけ残る、の2つが起こり得た。
                        //   状態を切り替える前に **同期で・一時ファイル経由の原子的置換** で書き、
                        //   書込に成功したときだけ復元可能フラグを立てる。
                        // [外部レビュー P2-01] 旧: この置換をここだけ手書きしており、固定名の一時ファイル
                        //   （`RunFiles.writeAtomically` は呼出ごとに一意な名前＝3.410.0/B-05 が直した
                        //   競合を、ここだけ再現していた）。共通ヘルパーへ統一する。
                        // 書くのは差し替えが確定した後（下の rollback = null の後）。前に書くと、読込を
                        //   やめて巻き戻したとき退避だけが今のデータに上書きされ、2 つ前のデータへ戻れなくなる。
                        val prevJson = if (state != null) exportJson() else null
                        // [3.491.0/自己見直し] 旧: 正規化（endDate 補正・groupShiftApt の G×K 化）をしても
                        //   originalJson は**生のファイル**のままで、structureEdited=false の exportJson は
                        //   その生 JSON に schedule だけ差し込んで返す＝直後の autoSave も「データを保存」も
                        //   補正前の endDate を書き戻し、警告文の「保存し直すと次回から出ません」が嘘だった
                        //   （構造編集をしない限り毎回の起動で同じ警告）。正規化したときだけ、正規化後の
                        //   state を serialize したものを原本にする（extras は serialize が写す）。
                        val json0 = originalJson; val st0 = state; val cur0 = currentSchedule; val res0 = resultSchedule
                        rollback = { originalJson = json0; state = st0; currentSchedule = cur0; resultSchedule = res0; autoSave() }
                        originalJson = if (normalizedOnLoad) StateParser.serialize(lp.state, lp.schedule) else json
                        state = lp.state.withSchedule(lp.schedule)
                        currentSchedule = lp.schedule.copy2D()
                        // [bg復元] markResult=true は「バックグラウンド最適化の結果 JSON」の読込。schedule が
                        //   結果そのものなので resultSchedule/hasResult を立て、上位バーの「未計算」を防ぐ。
                        resultSchedule = if (markResult) lp.schedule.copy2D() else null
                        autoSave()
                        endDateFixedFrom?.let {
                            logOp("W", "期間の終了日（endDate）が日数と合っていなかったため補正しました（$it → ${lp.state.endDate}）。「データを保存」で保存し直すと次回からこの警告は出ません")
                        }
                        clearCsvSaved()   // 前のデータの CSV 保存はこのデータのものではない
                        pushReport(lp.state, lp.schedule, lp.report) {
                            it.copy(
                                messageIsError = false,
                                loaded = true,
                                running = bgInFlight(),
                                hasResult = markResult,
                                relaxedBoard = false, engineRan = markResult, ranBeforeEdit = false, keptPrevious = false,   // [3.475.0] bg結果の復元だけ「計算済み」を引き継ぐ
                                constraintsEdited = false,
                                structureEdited = false,
                                staff = lp.state.staffCount,
                                days = lp.state.dayCount,
                                shifts = lp.state.shiftCount,
                                groups = lp.state.groupCount,
                                use2 = lp.state.use2Patterns,
                                // [3.393.0] 3.313.0 が initSoft に施したのと同じ単位合わせ。旧: Evaluator の
                                //   hard を入れていたが、比較相手の bestHard は checker の report.hard。
                                //   3.318.0 で groupViol が Evaluator の hard にも入り両者は一致するように
                                //   なったが、**別々の計算から取る理由はもう無い**ので checker へ寄せる
                                //   （進捗行の「最初は N」がこの値を使う）。
                                initHard = lp.report.hard.toLong(),
                                // [3.313.0] 単位を checker 基準へ揃える。旧: Evaluator の**重み付き**soft を
                                //   入れていたが、`makeUi`（中央のUI構築）が書く bestSoft は
                                //   `report.soft`＝**生件数**なので、完了後の「改善 N%」が
                                //   重み付き→生件数の引き算になり大幅に水増しされていた。
                                initSoft = lp.report.soft.toLong(),
                                initBreakdown = lp.report.breakdown,
                                elapsedMs = 0,
                                // 前のデータの完了要約・ヒント・他の案・直し方は、このデータのものではない。
                                runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList(), copilotHint = null, alternatives = emptyList(), alternativeLines = emptyList(),
                                fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, fixFocusName = "", stalledHardFamilies = emptyList(),
                                consults = emptyList(),   // 相談も前のデータの対象を指している（T01）
                                sameResult = null,   // [3.716.0] 「前回と同じ結果」も前のデータの実行の印
                                message = "読込完了: ${lp.state.staffCount}名 / ${DayText.range(lp.state.startDate, 0, lp.state.dayCount - 1)}（${lp.state.dayCount}日） / ${lp.state.shiftCount}シフト$note${periodOverflowNote(lp.state)}",
                            )
                        }
                        rollback = null
                        dropPreDraft()
                        lastRunKeys = null   // [3.716.0] 次の実行を前のデータの結果と比べない
                        // 確定後なので中止で途切れさせない。成功したときだけ復元可能にする（3.289.0、既存の退避があれば維持）。
                        var prevNonAtomic = false
                        val prevSaved = prevJson != null && withContext(NonCancellable + Dispatchers.IO) {
                            runCatching { writeFileAtomically(prevBackupFile, prevJson, onNonAtomic = { prevNonAtomic = true }) }.getOrDefault(false)
                        }
                        if (prevNonAtomic) logOp("W", "前のデータの退避で原子置換が使えず直接書き込みました（書き込み中に強制終了すると退避が壊れる可能性があります）")
                        if (prevSaved) _ui.update { it.copy(prevBackupAvailable = true) }
                        alternativeScheds = emptyList()
                        clearUndo()
                        // [3.475.0/論理監査] コパイロットの「前回と同じ設定」ヒントは前回のデータの記憶。
                        //   旧: 別データを開いてもリセットされず、初回の実行なのに「前回と同じ設定です」と
                        //   出たり、別データの必須違反族を名指ししたりしていた。
                        lastSettingsSig = null
                        lastResultHard = -1L
                        lastTopHardFamily = null
                        initBaseKey = null
                        bgHadResult = false
                        logOp("I", OpLogText.loadLine(lp.state.staffCount, lp.state.dayCount, lp.state.shiftCount, lp.state.startDate, lp.state.endDate,
                            stateKey(lp.state), boardKey(lp.schedule), fromRestore))   // [3.694.0] 期間・指紋・取得元（G1・G3・G8。ファイル名は記録しない）
                        onLoaded?.invoke()
                    },
                    onFailure = { err ->
                        // [3.400.0] 旧: `onFailure = { _ui.update { it.copy(message = "読込失敗: ${it.message}") } }`
                        //   内側の `it` は **UiState** を指すので、出ていたのは直前の文言＝「読込失敗: 読込中…」。
                        //   すぐ下の catch は `e.message` で正しく、ここだけ取り違えていた。引数に名前を付けて塞ぐ。
                        logOp("W", "読込失敗: ${err.javaClass.simpleName}: ${err.message}")
                        _ui.update { it.copy(running = bgInFlight(), message = "読み込めませんでした（${failureWords(err, FailureKind.LOAD)}）。ファイルの中身を確認してください", messageIsError = true) }
                    },
                )
            } catch (e: CancellationException) {
                rollback?.invoke()
                _ui.update { it.copy(messageIsError = false, running = bgInFlight(), message = "読み込みを中止しました") }   // [3.404.0] 停止は失敗ではない
                throw e
            } catch (e: Throwable) {
                rollback?.invoke()
                _ui.update { it.copy(running = bgInFlight(), message = "読み込めませんでした（${failureWords(e, FailureKind.LOAD)}）。ファイルの中身を確認してください", messageIsError = true) }
            } finally {
                endBoardJob(boardToken)
            }
        }
    }

    /** [判断設計監査 #3] 「データを開く」直前に退避した1世代前の状態へ戻す。loadAsync 経由のため
     *  現在のデータが再び退避される＝もう一度押すと元へ戻る（スワップ）。 */
    fun restorePreviousData() {
        if (optimizeInFlight()) { _ui.update { it.copy(messageIsError = true, message = "${busyWhat()}の実行中は、開く前のデータに戻せません。終わるか「やめる」を押してから、もう一度お試しください。") }; return }
        viewModelScope.launch {
            val txt = withContext(Dispatchers.IO) {
                runCatching { prevBackupFile.takeIf { it.exists() }?.readText() }.getOrNull()
            }
            if (txt.isNullOrBlank()) {
                _ui.update { it.copy(messageIsError = false, message = "開く前のデータに戻せません（退避したデータが見つかりません）。元のファイルは「データを開く」で開き直せます") }
                return@launch
            }
            logOp("I", "開く前のデータに戻します（もう一度押すと入れ替わります）")
            loadAsync(txt)
        }
    }

    /** Returns a human-readable error message if the state is structurally invalid, else null. */
    private fun validate(st: MagiState): String? {
        if (st.staffCount == 0) return "staff が空です"
        // [3.488.0] 読めない startDate を受理すると Problem.dow0 が黙って日曜へ落ちる（Ws1Ops.startDateError の KDoc）。
        Ws1Ops.startDateError(st)?.let { return it }
        Ws1Ops.countSettingError(st)?.let { return it }
        if (st.dayCount == 0) return "schedule が空です"
        if (st.shiftCount == 0) return "shifts が空です"
        if (st.groupCount == 0) return "groups が空です"
        if (st.schedule.size != st.staffCount) return "schedule の行数が staff 数と一致しません"
        if (st.groupShift.size < st.groupCount) return "groupShift の行数が groups より少ないです"
        st.groupShift.forEachIndexed { g, row ->
            if (row.size < st.shiftCount) return "groupShift[$g] の列数が shifts より少ないです"
            if (row.take(st.shiftCount).none { it == 1 }) return "groupShift[$g] に担当可能シフトがありません"
        }
        st.groupShiftApt.forEachIndexed { g, row ->
            if (g < st.groupCount && row.isNotEmpty() && row.size < st.shiftCount) return "groupShiftApt[$g] の列数が shifts より少ないです"
        }
        st.staff.forEachIndexed { i, s ->
            if (s.groupIdx !in 0 until st.groupCount) return "staff[$i].groupIdx が範囲外です (${s.groupIdx})"
        }
        st.schedule.forEachIndexed { i, row ->
            if (row.size != st.dayCount) return "schedule[$i] の日数が不揃いです"
            row.forEachIndexed { j, k ->
                if (k != -1 && k !in 0 until st.shiftCount) return "schedule[$i][$j] のシフト番号が範囲外です ($k)"
            }
        }
        return null
    }

    /**
     * [native堅牢化] 最適化・生成の実行前に構造を検証する。期間/スタッフ/シフトの不整合や
     * 未割当グループ・範囲外シフト等があれば、クラッシュさせず中止する
     * （添付資料 doc#5/#6/#7 起因の事故をネイティブ側でも明示的に防止）。
     * 検証の文は JSON の項目名（英字）を含むので画面には出さず操作ログへ残す（[what]＝始められなかった操作）。
     */
    private fun ensureValidForRun(st: MagiState, sched: Array<IntArray>, what: String): Boolean {
        val err = validate(st.withSchedule(sched)) ?: return true
        logOp("W", "${what}を中止（データの検証）: $err")
        _ui.update { it.copy(messageIsError = true, running = false, message = "${what}を始められません（データに矛盾があります）。元に戻すか、データを開き直してください（詳しくは設定＞詳細設定＞ログ）") }
        return false
    }

    fun setWorkers(n: Int) { if (structuralEditBlocked()) return; val v = n.coerceIn(1, 16); _ui.update { it.copy(workers = v) }; logOp("I", "設定変更: 並列数 → $v") }
    // タイムアウト上限は10分（`MAX_OPTIMIZE_SEC`）。エンジンは budgetMs を全フェーズで厳守し、超過しない（停滞時はさらに早期終了）。

    /** [照合トグル] Kotlinパリティ照合の ON/OFF。OFF=純ネイティブ（Kotlin照合を行わず C++結果を信頼＝
     *  検証/ベンチ用・誤結果の可能性）。C++内部の自己整合(status)番兵は独立に常時有効。 */
    fun setNativeParity(on: Boolean) {
        com.magi.app.v6.NativeGate.parityCheckEnabled = on
        _ui.update { it.copy(nativeParity = on) }
        logOp(if (on) "I" else "W", "設定変更: Kotlinパリティ照合 → ${if (on) "ON" else "OFF（純ネイティブ・誤結果の可能性）"}")
    }

    fun setSearchStrength(strength: SearchStrength) {
        strength.apply()
        _ui.update { it.copy(searchStrength = strength) }
        logOp("I", OpLogText.strengthLine(searchStrengthLabel(strength), strength.flags(),
            toleranceUnused = !com.magi.app.v6.ObjectiveWeights.allowsAptFairTolerance()))
    }

    fun setAptFairToleranceUnguarded(on: Boolean) {
        com.magi.app.v6.AptFairPolish.heavySoftGuard = !on
        _ui.update { it.copy(aptFairToleranceUnguarded = on) }
        logOp("I", "設定変更: 容認 6% で重い違反の増加も許す → ${if (on) "ON" else "OFF"}")
    }

    fun setObjectiveMethod(m: com.magi.app.v6.ObjectiveMethod) {
        if (m == com.magi.app.v6.ObjectiveWeights.method) return
        // 設定のイベントは実行中も通るが、方式はチェッカーが毎回読む＝走っている最適化の採否が 2 つの重みで混ざる。
        if (optimizeInFlight()) {
            _ui.update { it.copy(objectiveMethod = com.magi.app.v6.ObjectiveWeights.method, messageIsError = true, message = "実行中は直す順番を変えられません。終わってから、もう一度お試しください") }
            return
        }
        com.magi.app.v6.ObjectiveWeights.method = m
        // 改善案は前の方式の点数で並べた差分、他の案の「悪くなる」も前の方式の比べ＝方式と一緒に外す・比べ直す。
        fixJob?.cancel(); fixJob = null
        _ui.update { it.copy(objectiveMethod = m, fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, fixDoneKey = "", fixFailedKey = "") }
        val st = state; val sc = currentSchedule
        if (st != null && sc != null && alternativeScheds.isNotEmpty() && altBoardKey == boardKey(sc) && altStateKey == stateKey(st)) {
            val alts = alternativeScheds
            viewModelScope.launch { captureAlternatives(alts) }
        }
        // 置き換え前の勤務表の重みは前の方式の点数＝新しい方式で付け直す（旧: そのまま比べ、優先順位の 48932 と重みの 43389 を比べて
        //   「今の結果が良い」と判定し、戻す先を捨てていた）。必須・合計は方式に依らない。
        preDraft = preDraft?.let { p ->
            if (st == null || p.stateKey != stateKey(st)) null
            else PreDraftBoard(p.board, p.stateKey, p.hard, com.magi.app.v6.UnifiedViolationChecker.check(st, p.board).weightedScore, p.total, p.hardWord)
        }
        // 「前回と同じ結果」は前の方式での話＝採点が変われば今の盤面からでも同じ谷へ戻るとは限らない（下書きから作り直さない）。
        lastRunKeys = null
        _ui.update { it.copy(preDraftNotice = null, sameResult = null) }
        logOp("I", "設定変更: 直す順番 → ${objectiveMethodLabel(m)}")
        refreshCheck()
    }

    fun setEjectionChain(mode: EjectionChainMode) {
        mode.apply()
        _ui.update { it.copy(ejectionChain = mode) }
        logOp("I", "設定変更: 玉突きで直す → ${ejectionChainLabel(mode)}")
    }

    fun setEjectionChainSeconds(seconds: Int) {
        com.magi.app.v6.PolishGate.ejectionChainMaxMillis = seconds * 1000L
        _ui.update { it.copy(ejectionChainSeconds = seconds) }
        logOp("I", "設定変更: 玉突きの上限時間 → ${seconds}秒")
    }

    fun setEjectionChainScope(scope: EjectionChainScope) {
        scope.apply()
        _ui.update { it.copy(ejectionChainScope = scope) }
        logOp("I", "設定変更: 玉突きで探す範囲 → ${ejectionChainScopeLabel(scope)}")
    }

    fun setEjectionPipelineHardLeg(on: Boolean) {
        com.magi.app.v6.PolishGate.ejectionPipelineHardLeg = on
        _ui.update { it.copy(ejectionPipelineHardLeg = on) }
        logOp("I", "設定変更: 玉突きを必須の違反からも始める → ${if (on) "ON" else "OFF"}")
    }

    fun setNormalStallFraction(fraction: Double) {
        if (!(fraction > 0.0 && fraction < 1.0)) return   // V6FinalPort.normalStallMs の require と同じ範囲
        com.magi.app.v6.PolishGate.normalStallFraction = fraction
        _ui.update { it.copy(normalStallFraction = fraction) }
        logOp("I", "設定変更: 停滞とみなすまでの長さ → ${normalStallFractionLabel(fraction)}")
    }

    fun setWishConflictFloorMode(mode: com.magi.app.v6.WishFloorMode) {
        com.magi.app.v6.PolishGate.wishConflictFloorMode = mode
        _ui.update { it.copy(wishConflictFloorMode = mode) }
        logOp("I", "設定変更: 希望どうしの衝突で必須が止まったら → ${wishFloorModeLabel(mode)}")
    }

    // [3.409.21] setAdaptiveEscape / setPortfolioRoleParallelSa は削除（単体 A/B 中立＝機構ごと撤去。
    //   PolishGate 冒頭の記録参照）。


    fun setBudget(sec: Int) { if (structuralEditBlocked()) return; val v = sec.coerceIn(MIN_BUDGET_SEC, MAX_BUDGET_SEC); _ui.update { it.copy(budgetSec = v) }; logOp("I", "設定変更: 予算 → ${v}秒") }
    fun setV6Algorithm(a: V6Algorithm) { if (structuralEditBlocked()) return; _ui.update { it.copy(v6Algorithm = a) }; logOp("I", "設定変更: 方式 → $a") }
    fun setAgentAuto(b: Boolean) { _ui.update { it.copy(agentAuto = b) }; logOp("I", "設定変更: 作成のあと代行で仕上げる → ${if (b) "ON" else "OFF"}") }

    internal var agentJob: Job? = null
    private val agentSeen = HashSet<Long>()   // 代行が一度見た盤面×設定（元に戻した盤面・同じ結果で輪を回し直さない）
    private var agentResume = false           // 判断待ちを承認した＝次の検査のあと、作成を待たずに代行が続きを回す
    private var agentWasRunning = false       // 直前に見た作成の実行中フラグ（作成が終わった瞬間を捉える）
    /** ［グループ内の回数をそろえる］の結果の盤面の指紋。この盤面では代行を動かさない（代行は採点の重みで動かす＝そろえた回数を崩す、L2）。 */
    private var agentSkipBoardKey: Long? = null
    private var agentRunStateKey: Long? = null // 作成が終わった時点の設定の指紋。これと違えば（作成のあとに制約を変えた）代行は動かない

    /** 希望・設定の判断を承認した入口から呼ぶ（再作成まで走る入口は作成の完了で回るので要らない）。 */
    internal fun agentDecisionApproved() { agentResume = true }

    /**
     * 代行役（AX）: 作成の直後、必須違反が残り未見の盤面なら、[com.magi.app.v6.AgentLoop] で安全ゲート合格の勤務の変更を順に当てる。
     * 希望・設定は変えない（残りはホームの判断のカードへ）。当てた分は「元に戻す」1 回で戻る。途中で盤面か設定が変われば当てない。
     */
    /** 代行のカードの「元に戻す」。代行の段がまだ先頭にあるときだけ戻す（後の別の操作は戻さない）。 */
    fun undoAgent() {
        val rec = _ui.value.agentRecord ?: return
        if (rec.undoSerial != 0L && noticeUndoApplies(undoStack.lastOrNull()?.serial, rec.undoSerial)) {
            undo(); _ui.update { it.copy(agentRecord = null) }
        } else _ui.update { it.copy(messageIsError = true, message = "このあとに別の操作があるため、代行の分だけは戻せません（「元に戻す」ボタンで順に戻せます）") }
    }

    fun maybeRunAgent() {
        val u = _ui.value
        if (agentWasRunning && !u.running) agentRunStateKey = state?.let { stateKey(it) }
        agentWasRunning = u.running
        if (u.running || u.agentRunning || optimizeInFlight()) return
        val resume = agentResume; agentResume = false
        if (!u.agentAuto || !(u.engineRan || resume) || !u.hasResult || u.bestHard <= 0L) return
        if (u.draftStage && !resume) return   // 下書きは作成の出発点＝「作成のあと」ではない（直後に作成が続くことが多い）
        val st = state ?: return
        if (!resume && !agentAfterRun(agentRunStateKey, stateKey(st))) return
        val sched = currentSchedule ?: return
        val key0 = boardKey(sched)
        if (!resume && key0 == agentSkipBoardKey) return
        if (!agentSeen.add(key0 * 31 + stateKey(st))) return
        val snap = sched.copy2D(); val stKey = stateKey(st)
        cancelFixSearch()
        _ui.update { it.copy(agentRunning = true, agentRecord = null) }
        val agentT0 = System.currentTimeMillis()
        agentJob = viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.Default) {
                    com.magi.app.v6.AgentLoop.run(st, snap, System.currentTimeMillis() + AGENT_BUDGET_MS, active = { isActive },
                        widen = { s0, b, leftMs -> V6NativeOptimizer.softPolishOnly(s0, b, (leftMs / 1000L).toInt().coerceIn(1, AGENT_WIDEN_MAX_SEC), shouldStop = { !isActive }) })
                }
                val curSched = currentSchedule; val curSt = state
                if (curSched == null || curSt == null || boardKey(curSched) != key0 || stateKey(curSt) != stKey || optimizeInFlight()) {
                    logOp("W", "代行: 途中で勤務表か設定が変わったため当てませんでした"); return@launch
                }
                val softText = { b: Map<String, Int> -> unitTotals(b, com.magi.app.v6.MirrorKeys.soft) ?: "なし" }
                val rec = AgentRecord(r.steps.map { fixDisplayLabel(it.label) }, r.before.hard, r.after.hard,
                    softText(r.before.breakdown), softText(r.after.breakdown), agentStopWord(r.stop))
                r.steps.forEach { s -> logOp("I", "代行: ${fixDisplayLabel(s.label)}（必須 ${s.hardBefore}→${s.hardAfter}・合計 ${s.totalBefore}→${s.totalAfter}・重み ${s.weightedBefore}→${s.weightedAfter}）") }
                logOp("I", "代行: 終了 ${r.steps.size}手（${rec.stop}）必須 ${r.before.hard}→${r.after.hard} 所要 ${(System.currentTimeMillis() - agentT0 + 500L) / 1000L}秒")
                if (r.steps.isEmpty()) { _ui.update { it.copy(agentRecord = rec) }; return@launch }
                pushUndo("代行（${r.steps.size}手）")
                val recU = rec.copy(undoSerial = undoStack.lastOrNull()?.serial ?: 0L)
                currentSchedule = r.schedule
                state = st.withSchedule(r.schedule)
                agentSeen.add(boardKey(r.schedule) * 31 + stKey)
                autoSave()
                _ui.update { it.copy(schedule = r.schedule.map { row -> row.toList() }, agentRecord = recU,
                    fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, stalledHardFamilies = emptyList()) }
                agentNotice(recU)?.let { postOpNotice(it) }
                refreshCheck()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logOp("W", "代行に失敗: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                _ui.update { it.copy(agentRunning = false) }
            }
        }
    }

    fun refreshCheck() {
        val st = state ?: return
        val sched = currentSchedule?.copy2D() ?: return
        val seq = ++checkSeq
        checkJob?.cancel()
        // 開始の文言は出さない（調べている間は running が示す）＝直前の操作の結果を同じ一歩で上書きしない。
        _ui.update { it.copy(running = true) }
        checkJob = viewModelScope.launch {
            try {
                val res = V6FinalPort.handleCheck(st, sched)
                if (seq != checkSeq) return@launch   // [review #6] a newer check started; drop stale result
                pushReport(st, res.schedule, res.report) { it.copy(
                    messageIsError = false,
                    // [3.328.0] 最適化が動いていれば実行中のまま。旧: 無条件に false で、
                    //   最適化中の設定編集→検査完了で全ガードが素通りになっていた。
                    running = optimizeInFlight(),
                    message = "調べました: ${reportCountsText(res.report.breakdown)}",
                ) }
                logOp("I", "違反チェック 必須=${res.report.hard} 合計=${res.report.total}")
            } catch (e: CancellationException) {
                // [3.284.0/外部レビューHigh③] 停止時の running 固着を解消。新しいチェックによるキャンセル
                //   （seq != checkSeq＝後続が直後に running=true を立て直す）では触らず、stop() による
                //   キャンセルのときだけ実行中表示を戻す。
                if (seq == checkSeq) _ui.update { it.copy(messageIsError = false, running = optimizeInFlight(), message = "調べるのを止めました") }
                throw e
            } catch (e: Throwable) {
                // [3.392.0] Error(OOM等)まで拾う。旧: Exception だけで、Error だと running=true が固着し
                //   3.328.0 で running を根拠にした14個の編集ガードが全て閉じたまま＝アプリが読取専用になった。
                // [3.400.0] 3.382.0 は長い実行4経路へ終端ログを入れたが、毎回のセル編集で走る refreshCheck は
                //   対象外だった＝画面の文言が消えると死因が何も残らない。痕跡を必ず残す。
                logOp("W", "違反チェック 失敗: ${e.javaClass.simpleName}: ${e.message}")
                if (seq == checkSeq) _ui.update { it.copy(running = optimizeInFlight(), message = "問題がないか調べられませんでした（${failureWords(e, FailureKind.ENGINE)}）。設定タブの「いま診断し直す」でもう一度調べられます", messageIsError = true) }
            }
        }
    }

    /**
     * [初期解生成(賢い版)] 希望シフト→C1(窓の要件)→日別必要人数→個人下限→残り埋め の順で
     * 初期解を組み立てる。本最適化(SA/ALNS)へは続けない（続けて最適化したい場合は
     * この後に別途「勤務表をつくる」を押す）。ホームの「勤務表をつくる」の隣に新設。
     */
    fun generateSmartInitial(confirmed: Boolean = false) {
        val st = state ?: return
        val sched = currentSchedule ?: return
        // 手直しや結果のある勤務表を黙って置き換えない。確認の文は置き換える前の必須違反を単位つきで言う。
        val u = _ui.value
        if (!confirmed && !u.running && (u.hasResult || u.engineRan || u.ranBeforeEdit || sched.any { r -> r.any { it >= 0 } })) {
            // 下書きは決まった種で作る（同じ入力なら同じ盤面）＝先に 1 回だけ作り、確認に後の必須を出し、置き換えるときはその結果を使う。
            val before = if (u.hasResult) hardText(u.breakdown, u.bestHard) else null
            val keys = stateKey(st) to boardKey(sched)
            val seq = ++draftConfirmSeq
            viewModelScope.launch {
                val res = runCatching { V6FinalPort.handleSmartInitial(st.withSchedule(sched), allowImpossible = true) }
                    .onFailure { if (it is CancellationException) throw it }.getOrNull()
                // 作っている間に盤面・設定が変わった／別の実行が始まった／もう一度押された＝この確認は古い。出さない。
                val nowSt = state; val nowSc = currentSchedule
                if (seq != draftConfirmSeq || nowSt == null || nowSc == null || keys != (stateKey(nowSt) to boardKey(nowSc)) || optimizeInFlight()) return@launch
                pendingDraft = res?.let { keys to it }
                _ui.update { it.copy(draftConfirm = draftConfirmText(before, res?.let { r -> hardText(r.report.breakdown, r.report.hard.toLong()) })) }
            }
            return
        }
        // [3.692.0] 確認（3.679.0）を通ったかをログで読めるようにする。[3.697.0] 行は完了の後＝置き換える前と後の必須を並べる。
        val replacing = confirmed && u.draftConfirm != null
        // [3.271.0, 実機ログ起因] 実行中ガード。旧: ガード無しのため「勤務表をつくる」の直後に隣接する
        //   本ボタンを連続タップすると、走行中の最適化と初期解生成が併走し、job 参照の上書き
        //   （走行中jobが stop() 不能のゾンビ化）と currentSchedule の同時書き換え（3.161.0 と同じ
        //   別名共有クラス）が起きていた（実機ログ 19:56:41 最適化開始→19:56:48 初期解生成完了 で実証）。
        //   runV6FullOptimize/start/runSoftPolish と同じガードに統一（3.161.0 のセル編集ガードと同方針）。
        //   確認のあとに別の実行が始まっていたら断るだけで確認は閉じない（確認を消してから断ると選び直せない）。
        if (runBlockedByInFlight("下書きづくり")) return
        if (u.draftConfirm != null) _ui.update { it.copy(draftConfirm = null) }
        if (!ensureValidForRun(st, sched, "下書きづくり")) return
        val ui0 = _ui.value
        pushUndo("下書き作成")
        _ui.update { it.copy(messageIsError = false, running = true, hasResult = false, message = "下書きをつくっています…") }
        // [3.404.0] 完了時に currentSchedule/state を丸ごと差し替えるので、その間の編集を止める旗を立てる。
        //   旧: `running=true`（画面は全ロック）なのに `optimizeInFlight()` は false のままで、
        //   `setCell` のガードだけ素通り＝編集が完了時に無言で消えていた。
        val boardToken = beginBoardJob(MagiPhase.Drafting, engineRun = true)
        logOp("I", OpLogText.startLine("初期解生成 開始", st.startDate, st.endDate, st.dayCount, st.staffCount, stateKey(st), boardKey(sched)))   // [3.694.0] 入力の期間・指紋（G3・G8）
        val result0 = resultSchedule
        var done = false   // 表示まで終わった。それより前の中止・失敗は差し替えの前後を問わず下書き前へ戻す（importCsv と同じ）
        job = viewModelScope.launch {
            try {
                val res = pendingDraft?.takeIf { it.first == (stateKey(st) to boardKey(sched)) }?.second
                    ?: V6FinalPort.handleSmartInitial(st.withSchedule(sched), allowImpossible = true)
                pendingDraft = null
                boardReplaceRev++
                currentSchedule = res.schedule.copy2D()
                autoSave()
                resultSchedule = res.schedule.copy2D()
                state = st.withSchedule(res.schedule)
                pushReport(state ?: st, res.schedule, res.report, runLabel = "下書きづくり") { it.copy(
                    messageIsError = false,
                    running = false,
                    hasResult = true,
                    relaxedBoard = false, engineRan = true, ranBeforeEdit = false, keptPrevious = false,
                    elapsedMs = 0,
                    message = "下書きをつくりました: ${reportCountsText(res.report.breakdown)}。画面下の「再作成」で仕上げられます" + if (confirmed) "。$DRAFT_UNDO_NOTE" else "",
                ) }
                done = true
                logOp("I", OpLogText.withBoard("初期解生成 完了 必須=${res.report.hard} 合計=${res.report.total}", boardKey(res.schedule)))
                if (replacing) logOp("I", OpLogText.draftReplaceLine(u.bestHard, res.report.hard))
                // 置き換えた勤務表を覚える（あとの作成がこれに負けたら知らせて戻せるように）。覚えている方が良ければそのまま。
                if (replacing && u.checkRev > 0) {
                    val prev = preDraft?.takeIf { it.stateKey == stateKey(st) }
                    if (prev == null || preDraftBetter(prev.hard, prev.weighted, prev.total, u.bestHard, u.weightedScore, u.totalViolations))
                        preDraft = PreDraftBoard(sched.copy2D(), stateKey(st), u.bestHard, u.weightedScore, u.totalViolations, hardText(u.breakdown, u.bestHard))
                }
            } catch (e: CancellationException) {
                // [3.404.0] 停止・ジョブ上書きを「失敗」と呼ばない（兄弟の refreshCheck 等は分離済みで
                //   ここだけ取り残されていた＝停止するたび「初期解生成失敗」という誤った文言が出ていた）。
                if (!done) rollbackBoardCommit(st, sched, result0, ui0)
                logOp("I", "初期解生成 停止")
                _ui.update { it.copy(messageIsError = false, running = false, message = "下書きづくりを停止しました") }
                throw e
            } catch (e: Throwable) {
                if (!done) rollbackBoardCommit(st, sched, result0, ui0)
                // [3.271.0] 失敗を操作ログにも残す（旧: message のみ＝書き出したログから消えた実行が
                //   追跡不能だった。実機ログ解析で「開始したのに完了も停止も無い実行」の死因特定を阻んだ）。
                logOp("W", "初期解生成 失敗: ${e.javaClass.simpleName}: ${e.message}")
                _ui.update { it.copy(running = false, message = "下書きをつくれませんでした（${failureWords(e, FailureKind.ENGINE)}）。もう一度お試しください（詳しくは設定＞詳細設定＞ログ）", messageIsError = true) }
            } finally {
                endBoardJob(boardToken)
            }
        }
    }

    /** 下書きで置き換える前の勤務表（[preDraftBetter] で作成の結果と比べる）。設定が変われば使わない。 */
    private var preDraft: PreDraftBoard? = null

    /** 読み込み・取り込みで別の勤務表に替わった（比べる相手が無い）。やめた・失敗したときは呼ばない＝控えも、戻すカードも残す。 */
    internal fun dropPreDraft() { preDraft = null; _ui.update { it.copy(preDraftNotice = null) } }

    /** 置き換え前の勤務表へ戻す（元に戻すで取り消せる）。 */
    fun restorePreDraft() {
        val p = preDraft ?: return
        val st = state ?: return
        if (runBlockedByInFlight("置き換え前に戻す")) return
        if (p.stateKey != stateKey(st)) { preDraft = null; _ui.update { it.copy(preDraftNotice = null) }; return }
        pushUndo("置き換え前に戻す")
        val board = p.board.copy2D()
        currentSchedule = board
        state = st.withSchedule(board)
        resultSchedule = null
        preDraft = null
        _ui.update { it.copy(schedule = board.map { r -> r.toList() }, preDraftNotice = null, editRev = it.editRev + 1) }
        postOpNotice("置き換え前の勤務表に戻しました")
        logOp("I", OpLogText.withBoard("置き換え前の勤務表に戻す 必須=${p.hard} 重み=${p.weighted.toLong()}", boardKey(board)))
        autoSave()
        refreshCheck()
    }

    /** 確認のために先に作った下書き（作ったときの設定と盤面の指紋つき。違えば使わず作り直す）。 */
    private var pendingDraft: Pair<Pair<Long, Long>, V6FinalPort.ActionResult>? = null
    private var draftConfirmSeq = 0

    fun dismissDraftConfirm() {
        pendingDraft = null
        if (_ui.value.draftConfirm != null) logOp("I", "下書きで置き換えない（確認で取りやめ）")
        _ui.update { it.copy(draftConfirm = null) }
    }

    // 操作コパイロット用: 直前の実行設定と結果（ガチャ操作検知に使用）
    private var lastSettingsSig: String? = null
    private var lastResultHard: Long = -1L
    /** 進捗の基準（initHard/initSoft）を取った入力の指紋。読込で null に戻す。 */
    private var initBaseKey: Long? = null
    /** 自動の作り直しの回数。下書きを回ごとに変える（`V6FinalPort.rerunDraft`）。 */
    private var rerunDraftVariant = 0
    /** 盤面を丸ごと差し替えた回数（CSV 取込・下書き・他の案）。進捗の基準の指紋に混ぜる＝手の編集では上げない。 */
    private var boardReplaceRev = 0L
    private var lastTopHardFamily: String? = null

    /**
     * [3.322.0] 直近の最適化で「窓の要件(c1)がなぜ直せなかったか」の構造化診断。
     * 研磨が候補を作って却下した記録が唯一の根拠＝盤面から再計算できないため保持する
     * （CoverageDiag/ForbiddenDiag が毎回作り直せるのとはここが違う）。
     */
    private var lastC1Plateau: C1PlateauDiagnosis? = null

    /**
     * [3.323.0] 直近の最適化で、厳密ピン(lo==hi)だけが止めた手の**計測できた**試行数。
     * `isBetter` が採用を認めた手をピンのガードだけが却下した回数。ただし全件ではない
     * （[com.magi.app.v6.V6PostOptimizationResult.observedPinBlockedAttempts] の注記参照）。
     */
    private var lastObservedPinAttempts: Int = 0

    /** [3.326.0] どのピン(職員,シフト)が何回止めたか。緩和対象の提示に使う。 */
    private var lastPinBlocks: PinBlockAttribution? = null

    /**
     * [3.324.0/外部レビュー] 上の2つは「その盤面で研磨が却下した記録」であって盤面から再計算できない。
     * よって**どの盤面に対する観測か**を指紋で持ち、盤面が変わったら自動的に黙る。
     * 手編集・元に戻す・データ読込・CSV取込・初期解生成…と変更サイトごとにフックを足す方式は
     * 必ずどこかを漏らすので、makeUi 側で毎回突き合わせる自己無効化にする。
     */
    private var lastDiagBoardKey: Long = 0L

    /** [3.327.0→3.328.0] 診断を取ったときの入力の指紋。設定が編集されたら診断は失効する。 */
    private var lastDiagStateKey: Long = 0L

    /** [3.328.0] 背景の最適化を開始したときの入力の指紋。結果を当てる前に一致を確かめる。 */
    private var bgStateKey: Long = 0L

    /** [3.410.0/U-01] いま待っている背景実行の ID。0=待っていない／プロセス再起動後の復元経路。 */
    private var bgRunId: Long = 0L

    /** [3.475.0] この実行に渡した入力盤面（keep-best の比較元）。プロセス再起動を跨ぐと null（復元経路）。 */
    private var bgInput: Array<IntArray>? = null

    /** この実行を始める前に、つくった勤務表があったか（結果なしで終わったときに戻す旗）。 */
    private var bgHadResult: Boolean = false

    /** 盤面の内容から決まる指紋。S×T が小さい（30×31）ので毎回の計算コストは無視できる。[3.694.0] 実体は `StateFingerprint.ofBoard`（書き出しの拡張関数と共有）。 */
    /** 直前に完了した作成の（状態指紋, 結果の盤面指紋）。同じ組が続けば「前回と同じ結果」を出す。 */
    private var lastRunKeys: Pair<Long, Long>? = null
    internal var emptyStreak: EmptySearchStreak? = null

    /** [3.716.0] [kept]＝前の勤務表のままにした実行。結果の盤面は捨てたので同じ結果とは言わず、前の印も消す。 */
    private fun noteRunResult(hard: Int, kept: Boolean) {
        if (kept) { _ui.update { it.copy(sameResult = null) }; return }
        val st = state ?: return; val sc = currentSchedule ?: return
        val keys = stateKey(st) to boardKey(sc)
        val same = isSameRunResult(lastRunKeys, keys)
        lastRunKeys = keys
        if (same) logOp("I", OpLogText.sameResultLine(keys.second))
        val floor = if (same && hard > 0) try { PreRunCheck.build(st, sc).floorCount } catch (_: Exception) { 0 } else 0
        _ui.update { u -> u.copy(sameResult = if (same) SameResultNote(hard, keys.first, u.schedule, floor) else null) }
    }

    internal fun boardKey(schedule: Array<IntArray>): Long = com.magi.app.v6.StateFingerprint.ofBoard(schedule)

    /** [3.694.0] 実行の開始点で 1 回だけ読む設定（利用者の設定値と PolishGate の現在値）。語は「設定の効き」と同じ源（`TuningTelemetry.toggleWords`）。 */
    private fun settingsStartWords(): String = com.magi.app.v6.TuningTelemetry.startSettings(
        nativeOn = _ui.value.nativeAccel, parityOn = _ui.value.nativeParity,
        wideOn = com.magi.app.v6.PolishGate.wideC3nBreakDays,
        softPolishOn = _ui.value.softPolish, combineOn = com.magi.app.v6.PolishGate.combineExhaustPairs,
        aptFairOn = com.magi.app.v6.PolishGate.aptFairSoftTolerance && com.magi.app.v6.ObjectiveWeights.allowsAptFairTolerance(),
        countChainOn = com.magi.app.v6.PolishGate.countChainPolish,
    )

    /**
     * [3.328.0/外部レビュー → 3.330.0 で v6 へ移動] 勤務表の意味を決める入力すべての指紋。
     * 実体は [com.magi.app.v6.StateFingerprint]（Android 非依存＝ホストでテストできる）。
     */
    internal fun stateKey(st: MagiState): Long = com.magi.app.v6.StateFingerprint.of(st)

    /** 研磨診断を「この盤面のもの」として保存する。null/0 は診断なし。 */
    private fun setPolishDiagnostics(
        plateau: C1PlateauDiagnosis?,
        observedPinBlockedAttempts: Int,
        forSchedule: Array<IntArray>,
        pinBlocks: PinBlockAttribution? = null,
    ) {
        lastC1Plateau = plateau
        lastObservedPinAttempts = observedPinBlockedAttempts
        lastPinBlocks = pinBlocks
        val fresh = plateau != null || observedPinBlockedAttempts > 0
        lastDiagBoardKey = if (fresh) boardKey(forSchedule) else 0L
        lastDiagStateKey = if (fresh) state?.let { stateKey(it) } ?: 0L else 0L
    }

    private fun hardFamilyJp(key: String): String = when (key) {
        "covU" -> "人員不足（必要人数）"
        "c3n" -> "禁止の並び（連勤など）"
        "c3w" -> "希望の前日の禁止"
        "pref" -> "希望と違う勤務"
        "extWish" -> "拡張希望"
        "groupViol" -> "担当外シフト"
        else -> key
    }

    /** いちばん多い必須違反の族を「『族名』（N件）」で返す。数えるのは必須の族だけ（下限割れ・上限超過は要調整＝「必須違反」と呼ばない）。 */
    private fun topHardFamilyJp(breakdown: Map<String, Int>): String? {
        val keys = listOf("covU", "c3n", "c3w", "pref", "extWish", "groupViol")
        val top = keys.maxByOrNull { breakdown[it] ?: 0 } ?: return null
        val n = breakdown[top] ?: 0
        return if (n > 0) "${hardFamilyJp(top)}（$n${unitOf(top)}）" else null
    }

    /**
     * 5 つの入口（フッター・ホーム・イベント）が通る。作成の前に「勤務表を作成する」シート（自動で行うこと・保持するもの・時間と、
     * 何度つくっても残る／再作成すると外れる項目）を出して止まる（2026-10-14 利用者レビュー「自動作成と半自動修正を分ける」）。
     * 同じデータ（指紋）・同じ計算の設定で一度「勤務表を作成」を押したら、次からは出さない（「閉じてもつくり続ける」で始めたときは次も出す）。
     */
    fun runV6FullOptimize() {
        val st = state; val sched = currentSchedule
        if (st != null && sched != null && !_ui.value.running && (preRunAckFingerprint(st, PreRunCheck.rerunClears(st, sched)) != preRunAckKey || preRunAckSig != runSig())) {
            val sum = PreRunCheck.build(st, sched)
            _ui.update { it.copy(preRunCheck = sum, preRunRepeatHint = repeatHint()) }
            logOp("I", "勤務表を作成する 表示 (消えない${sum.floorCount}件, 外れる${sum.rerunClears.size}件)")
            logUi(OpLogText.UiOp.PreRunOpen)
            return
        }
        startFullOptimize("勤務表の作成", null)
    }

    /** 中断された実行の再開はシートを通さない（利用者決定 2026-09-28）。 */
    fun resumeInterruptedRun() = startFullOptimize("勤務表の作成", null)

    /** 「勤務表を作成」。同じ指紋のあいだは同じ理由で止めない。 */
    fun proceedPreRun() {
        val st = state ?: return
        val sched = currentSchedule ?: return
        preRunAckKey = preRunAckFingerprint(st, PreRunCheck.rerunClears(st, sched)); preRunAckSig = runSig()
        _ui.update { it.copy(preRunCheck = null, preRunRepeatHint = null) }
        logOp("I", "勤務表を作成する 勤務表を作成")
        startFullOptimize("勤務表の作成", null, hintShown = true)
    }

    /** [how] は閉じ方（閉じる／条件を確認する）。開いていなければ何も書かない。 */
    internal fun dismissPreRun(how: OpLogText.UiOp = OpLogText.UiOp.PreRunClose) {
        if (_ui.value.preRunCheck != null) logUi(how)
        _ui.update { it.copy(preRunCheck = null, preRunRepeatHint = null) }
    }

    /** 条件タブの「元の確認へ戻る」: 勤務表を作成するシートを今のデータで作り直して出す（実行はしない）。残る項目が無くても出す（3.704.0）。 */
    fun reopenPreRun() {
        val st = state ?: return
        val sched = currentSchedule ?: return
        val sum = PreRunCheck.build(st, sched)
        _ui.update { it.copy(preRunCheck = sum, preRunRepeatHint = repeatHint()) }; logUi(OpLogText.UiOp.PreRunOpen)
    }

    private var preRunAckKey = 0L
    private var preRunAckSig = ""

    private fun runSig() = "${_ui.value.budgetSec}|${_ui.value.workers}|${_ui.value.v6Algorithm}|${_ui.value.softPolish}"

    private fun repeatHint(): String? = if (runSig() == lastSettingsSig && lastResultHard > 0L) preRunRepeatHintText(lastTopHardFamily) else null

    /** [S5] 確定操作の文脈（§6 の 10）。希望はすでに state から消えている。 */
    private class S5Ctx(
        val staff: Int, val name: String, val day: Int, val dayText: String, val symbol: String,
        val h0: Int, val hx: Int, val rk: Int, val rr: Int, val pCancel: Int,
    ) {
        val label get() = "${name}さん $dayText $symbol"
    }

    /** 本実行。[undoLabel]＝null は Undo を積まない（S5 の確定がすでに積んでいる）。 */
    private fun startFullOptimize(undoLabel: String?, s5: S5Ctx?, hintShown: Boolean = false) {
        val st0 = state ?: return
        val sched0 = currentSchedule ?: return
        if (runBlockedByInFlight("勤務表の作成")) return
        if (!ensureValidForRun(st0, sched0, "勤務表の作成")) return
        if (undoLabel != null) pushUndo(undoLabel)
        val sig = runSig()
        val hint = if (s5 == null && !hintShown) repeatHint() else null
        lastSettingsSig = sig
        val s5Suffix = if (s5 != null) "（希望は外したままです。元に戻すで希望も戻ります）" else ""
        // 停止・失敗で入力の盤面へ戻すときは、実行前の旗へ戻す（一度も計算していない盤面を「計算済み」にしない＝3.500.1）。
        val hadResult = _ui.value.hasResult
        val engineRanBefore = _ui.value.engineRan
        // 前回と同じ結果（今の盤面から作り直しても同じ谷の底に戻る）のあとの 1 回だけ、下書きから作り直して別の谷を探す。
        //   採るのは今の勤務表より良いときだけ（下の keep-best の比較は今の盤面 sched0 のまま）。2026-10-25 計測: 同じ結果の場面で 6 勝 0 敗。
        val fromDraft = s5 == null && sameResultVisible(_ui.value.sameResult, stateKey(st0), _ui.value.schedule)
        _ui.update { it.copy(messageIsError = false, running = true, keptPrevious = false, hasResult = false, copilotHint = hint, wishCancelOutcome = null, runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList(), alternatives = emptyList(), alternativeLines = emptyList(), liveSchedule = emptyList(), interruptedRun = false, interruptedInfo = null, fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, stalledHardFamilies = emptyList(), message = "勤務表をつくり始めました") }
        writeRunMarker("fg", s5?.let { com.magi.app.work.RunMarker.S5(it.staff, it.day, it.symbol, it.name) })
        clearBgFiles("前景実行の開始")   // [C1] fg実行ではbg途中状態は無関係＝掃除
        val startMs = System.currentTimeMillis()
        // HF63: 探索の改善ストリームを追跡し、構造的に充足困難な制約族を検出（重み系は非改変＝安全）。
        val hf63 = Hf63Infeasibility()
        // 進捗コールバックは並列ワーカーから同時に来る＝下の var・HashMap・hf63 はこの錠の中でだけ触る。
        val progressLock = Any()
        // 最適化中ログ強化用のスロットル状態（操作ログへマイルストーンだけを残しスパムを防ぐ）。
        var liveHard = Long.MAX_VALUE
        var livePhase = ""
        // [3.393.0/ちらつき対策] UI へ押した最後の時刻と、間引きで捨てた回を埋める最新の検査結果。
        var lastUiPushMs = Long.MIN_VALUE / 4
        var lastLiveReport: ViolationReport? = null
        val runWall0 = System.currentTimeMillis()   // [N6] 経過表示は壁時計基準（onProgressのelapsedは仮説ローカルで巻き戻る）
        var lastPhaseLogMs = -10_000L
        val phaseNameLastLogMs = HashMap<String, Long>()   // [3.283.0] 同名フェーズの再ログ抑制（60s窓・スパム対策）
        var lastHardLogMs = -10_000L
        val boardToken = beginBoardJob(MagiPhase.Optimizing, engineRun = true)   // [3.328.0/3.404.0]
        // [3.694.0] 開始行は beginBoardJob の後（#N が付く）。期間・人数・入力の指紋と、開始点で読んだ設定を残す（G1・G6・G8）。
        logOp("I", OpLogText.startLine("最適化 開始 (予算${_ui.value.budgetSec}s, 並列${_ui.value.workers}, 方式${_ui.value.v6Algorithm}, 直す順番=${objectiveMethodLabel(_ui.value.objectiveMethod)})",
            st0.startDate, st0.endDate, st0.dayCount, st0.staffCount, stateKey(st0), boardKey(sched0)))
        logOpIfChanged("I", OpLogText.settingsStartLine(settingsStartWords()))
        beginFgRunGuard("最適化")   // 直後の launch の finally で必ず解放
        startRunClock(startMs)
        job = viewModelScope.launch {
            // [3.372.0/実機ログ起因] 終端ログ（完了/停止/失敗）を必ず1行残す保証。実機ログ(2026-08-15)で
            //   「最適化 開始」だけあって終端行が無い実行が2件あり、死因を判別できなかった。全経路が
            //   logOp を持つはずなのに欠けうるのは、停止分岐の logOp が pushReport（診断を回す＝例外を
            //   投げうる）の**後ろ**にあるため。そこが落ちると finally は何も残さず実行が消える。
            //   3.271.0 の「サイレント死の防止」と同じ狙いを、原因に依存しない形で閉じる。
            var terminalLogged = false
            var madeResult = false   // 最後まで終わった（採用でも維持でも）＝自動の試算へ進む
            try {
                // [再実行 keep-best] 実行開始時の入力解(sched0)の違反を評価し、完了時の採用判定の基準にする。
                //   sched0 はデータ編集直後なら新データの初期解なので、編集をまたいでも公平な基準になる。
                val baseReport = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st0, sched0) }
                // [一括修正] 「必須違反 残りN件 に改善」の基準を入力盤面の必須数でシード。旧: Long.MAX_VALUE 始まりの
                //   ため、探索シードが入力より悪い局面(例: 入力1→シード2)でも最初の報告を「改善」と表示していた。
                liveHard = baseReport.hard.toLong()
                // [3.394.0/外部レビュー] 進捗行の基準（「改善◯% (初期→現在)」「最初は N」）を**この実行の
                //   入力盤面**にする。旧: initHard/initSoft は `loadAsync` でしか書かれず、CSV 取込・編集・
                //   再実行のあとも最後に JSON を読んだときの値を指していた＝別のデータや別の実行の基準で
                //   進み具合を出していた。keep-best の判定に使う baseReport がまさにこの実行の入力なので、
                //   同じものを基準にする（満足度 satisfaction も initHard+initSoft から出るので一緒に直る）。
                //   同じデータ（設定・希望の指紋が同じ）の再作成では基準を据え置く＝でき具合の％が再作成のたびに 0 へ戻らない。
                val baseKey = initBaseKeyOf(stateKey(st0), boardReplaceRev)
                if (baseKey != initBaseKey) {
                    initBaseKey = baseKey
                    _ui.update { it.copy(initHard = baseReport.hard.toLong(), initSoft = baseReport.soft.toLong(), initBreakdown = baseReport.breakdown) }
                }
                val start = if (!fromDraft) sched0 else
                    runCatching { V6FinalPort.handleSmartInitial(st0.withSchedule(sched0), allowImpossible = true, variant = ++rerunDraftVariant).schedule }
                        .onFailure { if (it is CancellationException) throw it }.getOrNull()
                        ?.also { logOp("I", OpLogText.withBoard(RERUN_FROM_DRAFT_LOG, boardKey(it))) } ?: sched0
                val res = V6FinalPort.handleOptimize(
                    state = st0,
                    schedule = start.copy2D(),
                    secondsRaw = _ui.value.budgetSec,
                    workers = _ui.value.workers,
                    softPolish = _ui.value.softPolish,
                    requestedAlgorithm = _ui.value.v6Algorithm,
                    allowImpossible = true,
                    wishFloorMode = com.magi.app.v6.PolishGate.wishConflictFloorMode,
                ) { phase, report, _, _ -> synchronized(progressLock) {
                    val rep = report
                    // [3.93.1と同クラスの補正 / 実機ログ起因] 旧: 累積iter(数千万)を渡すと閾値5000が「約20msの無改善」
                    //   相当になり、違反>0の族がほぼ全て即 infeasible 判定＝9族ノイズ警告になっていた。経過時間ベース
                    //   (100単位/秒)に補正し、閾値5000＝「50秒無改善」で発火させる(class は Web 忠実移植のまま)。
                    //   [監査(6)] callback の elapsed はフェーズ境界で巻き戻るローカル時計＝長いフェーズ後に族が永久に
                    //   フラグ不能になるため、最適化開始からの単調な壁時計(startMs基準)を使う。
                    //   探索のあとの段（組の解き直し・上限 0 の日の救済）の知らせは数えない（その時間まで「改善の無い時間」になり、減らせない制約と出ていた）。
                    if (rep != null && !com.magi.app.v6.isAfterSearchPhase(phase)) hf63.updateFromBreakdown(rep.breakdown, ((System.currentTimeMillis() - startMs) / 10L).toInt())
                    // [3.393.0] 壁時計とフェーズ名を前倒しで出す（UI 押し出しの間引き判定と操作ログの
                    //   スロットル判定が同じ値を見るように。旧はログ側だけがここより後で計算していた）。
                    val wallElapsed = System.currentTimeMillis() - runWall0
                    val base = phase.substringAfter("/ ").trim().ifEmpty { phase }
                    // 間引きで捨てた回のぶんを埋めるため、最後に届いた非nullの検査結果を持ち回す
                    //   （report は毎回付くとは限らず、押す回だけ見ると breakdown が飛ぶ）。
                    if (rep != null) lastLiveReport = rep
                    // [3.394.0/外部レビューで判明・3.393.0 の欠陥] 旧実装は「フェーズが変わったら窓を飛ばす」
                    //   抜け道を持っていたが、フェーズ名は**ワーカーごと**に流れる。当時の既定の長時間経路
                    //   （AUTO 211秒以上＝PORTFOLIO・並列8）では実測 **35,559回の押し出しのうち 35,518回
                    //   （99.9%）がこの抜け道**で、窓は事実上無効だった（1,174.7回/秒 → 785.0回/秒）。
                    //   抜け道は「必須違反が減った瞬間」だけに絞る＝これは単調減少なので回数が
                    //   入力の必須件数で上限される。実測 4.3回/秒。フェーズ名の更新は最大 200ms 遅れるだけ。
                    val uiDue = (rep != null && rep.hard.toLong() < liveHard) ||
                        wallElapsed - lastUiPushMs >= OptimizationRepository.PROGRESS_PUSH_MS
                    if (uiDue) {
                        lastUiPushMs = wallElapsed
                        val shown = lastLiveReport
                        _ui.update { it.copy(
                            bestHard = shown?.hard?.toLong() ?: it.bestHard,
                            bestSoft = shown?.soft?.toLong() ?: it.bestSoft,
                            totalViolations = shown?.total ?: it.totalViolations,
                            // 実行中も breakdown をライブ更新（export時に hard と breakdown が食い違う不整合を防ぐ）
                            breakdown = if (shown != null) emptyBreakdown + shown.breakdown else it.breakdown,
                            // [実機報告「残り時間表示が5分から何度も巡回する」修正] onProgressのelapsedは
                            //   フェーズ境界で巻き戻るローカル時計（本関数冒頭の runWall0＝[N6] コメントと同じ既知の性質）。
                            //   progressSummary の「残り」表示はこれを budgetSec から引くため、V5→ALNS→RSI
                            //   ラウンド等の頻繁なフェーズ遷移のたびに残り時間が予算近くまで跳ね戻って見えていた。
                            //   HF63の改善ストリーム追跡（本関数内 hf63.updateFromBreakdown 呼出）と同じ単調な
                            //   壁時計(startMs基準)に統一する。
                            elapsedMs = System.currentTimeMillis() - startMs,
                            // [DefragLiveView] 計算中の最良盤面をライブ表示用に反映（節目で更新される）。
                            liveSchedule = OptimizerRuntime.liveBestShaped(sched0) ?: it.liveSchedule,
                            // [3.400.0] 旧: `message = "V6 $phase 実行中…"`。3.399.0 で message が Snackbar に
                            //   なったため、フェーズが変わるたびに（実行中ずっと）Snackbar が出続ける副作用に
                            //   なっていた。これは**イベントでなく状態**で、実行中であることは上部バッジと
                            //   進捗行が既に示している＝3.399.0 自身が定めた役割分担に従って流さない。
                            //   フェーズの遷移は操作ログ（下のスロットル付き logOp）に残るので追える。
                        ) }
                    }
                    // ---- 最適化中ログ強化（スロットル付き）----
                    // フェーズ遷移と「必須違反が減った瞬間」だけを操作ログへ。頻度上限を設けてスパムを防ぐ。
                    // [ログ欠落バグ修正] スロットル判定に onProgress の仮説ローカル elapsed をそのまま使うと、
                    //   フェーズ境界で elapsed が巻き戻る（N6コメント参照）ため「elapsed - lastXxxMs」が新フェーズ
                    //   開始直後に大きく負になり得た。lastXxxMs は前フェーズ終盤の(大きい)値のまま残るため、新フェーズの
                    //   持続時間がその残存値+閾値に届かない場合、遷移ログが1件も出ないまま丸ごと欠落していた
                    //   （実機ログでRSI++のALNS Refineフェーズ(約90秒)が操作ログから完全に消えていたのはこれが原因）。
                    //   表示に既に使っている壁時計(runWall0基準)へスロットル判定・保持値とも統一する。
                    // [3.283.0] 最良更新・改善は情報価値が高いので同名60秒窓の対象外。
                    // [3.378.0/実機ログ起因] **一律2.5秒ゲートの対象からも外す**。旧実装は「窓の対象外」と
                    //   言いながら `lastPhaseLogMs`（全フェーズ行で共有）で先に弾いており、実機ログでは
                    //   `全体最良更新=17回` に対し操作ログに残ったのは**7行だけ**＝改善の10回が消えていた。
                    //   これは「探索が序盤で止まったのか終盤まで刻んだのか」を読むための唯一の軌跡で、
                    //   3.283.0 が守ろうとした「重要イベントを押し出さない」意図そのもの。300秒で17行＝スパムにならない。
                    val important = base.contains("最良更新") || base.contains("改善")
                    if (base != livePhase && (important || wallElapsed - lastPhaseLogMs >= 2_500)) {
                        // [3.283.0/スパムログ対策] 適応ポートフォリオは V5 SA→RSI→ALNS を数秒周期で循環し、
                        //   遷移ごとにログすると操作ログが探索フェーズ行で埋まる（実機ログ: 68件中約60件が
                        //   フェーズ行＝読込/完了/改善などの重要イベントがリングから押し出される）。
                        //   同名フェーズ（数字を # に正規化: "ALNS restart 1/2" と "2/2" は同一視）は60秒に
                        //   1回まで。最良更新・改善を含む行は情報価値が高いため窓の対象外（従来どおり）。
                        val nameKey = base.replace(Regex("[0-9]+"), "#")
                        // [3.283.1/実機ログで発覚した自己回帰の修正] 旧: 未出フェーズの番兵に Long.MIN_VALUE を
                        //   使い `wallElapsed - Long.MIN_VALUE` が**負へオーバーフロー**＝初出判定が恒偽で
                        //   通常フェーズ行が1件も出なくなっていた（意図は同名60秒窓＝20行台、実機は0行）。
                        //   null 判定へ是正（初出は常にログ・以後は60秒窓）。
                        val lastForName = phaseNameLastLogMs[nameKey]
                        if (important || lastForName == null || wallElapsed - lastForName >= 60_000) {
                            // [3.378.0] 最良更新の行に**その時点の値**を載せる。旧: 「いつ改善したか」は
                            //   出るのに「いくつになったか」が無く、改善の軌跡（例 366→…→294）がログから
                            //   一切追えなかった（スコアの数字は最初の必須改善行と最後の完了行の2点のみ）。
                            // [3.379.0/実機ログ起因] **重みも出す**。3.378.0 で必須/合計だけを載せたが、
                            //   実機ログの軌跡が 540→522→482→430→**467**→452 と途中で合計が増えて見え、
                            //   「最良更新なのに悪化している」という読めない行になった。keep-best は
                            //   hard→weightedScore→total（3.287.0）なので合計の増加は weighted の改善と
                            //   引き換えの正しい取引だが、重みが無いとそれが確かめられない（スコア収支と同じ理由）。
                            val score = if (important && rep != null)
                                "・必須${rep.hard} 合計${rep.total} 重み${rep.weightedScore.toLong()}" else ""
                            logOp("I", "探索フェーズ: $base（経過${wallElapsed / 1000}秒$score）")
                            phaseNameLastLogMs[nameKey] = wallElapsed
                            lastPhaseLogMs = wallElapsed
                        }
                        livePhase = base
                    }
                    if (rep != null && rep.hard.toLong() < liveHard) {
                        if (rep.hard == 0 || wallElapsed - lastHardLogMs >= 1_500) {
                            logOp("I", "必須違反 残り${rep.hard}件 に改善（経過${wallElapsed / 1000}秒・合計${rep.total}）")
                            lastHardLogMs = wallElapsed
                        }
                        liveHard = rep.hard.toLong()
                    }
                } }
                // [再実行 keep-best] 完了結果が入力より悪化なら、入力解を維持して通知する。
                //   「再作成」を繰り返したとき、稀に多様化フェーズ等で入力より悪い解が返り、それを採用して
                //   良い結果(例 HARD=1)を捨てる事象があった(実機ログで確認)。入力以上の結果のみ採用する。
                // [3.289.0/自己監査で発見・runSoftPolish と同型] 判定を betterReport（hard→weightedScore→total）へ
                //   統一。旧: (必須, 合計) のみで weightedScore を見ておらず、3.287.0 で keep-best が正しく採用する
                //   ようになった「HARD同値・weighted改善・total増」の結果を**メイン最適化経路のこの保険が捨てて
                //   入力へ戻していた**（外部レビューが指摘した runSoftPolish より影響が大きい経路）。
                val newHard = res.report.hard.toLong(); val newTotal = res.report.total
                val baseHard = baseReport.hard.toLong(); val baseTotal = baseReport.total
                // 比べる基準はエンジンの番兵と同じ「個人上限0のセルを外した入力」（ユーザー決定 2026-10-06）。生の入力と比べると、
                //   上限0のセルが人員を満たしていた盤面では最適化の結果が毎回「悪化」に見えて前回へ戻っていた（実機 #9）。
                val cmpReport = withContext(Dispatchers.Default) { capZeroClearedReport(st0, sched0) ?: baseReport }
                val worseThanInput = betterReport(cmpReport, res.report)
                if (worseThanInput) {
                    val kept = sched0.copy2D()
                    // [3.324.0/外部レビュー] 採用しなかった盤面の診断は保存しない。旧実装は分岐に関わらず
                    //   res.post を無条件に保存しており、「捨てた盤面で直せなかった理由」を「いま表示中の
                    //   勤務表の理由」として見せうる（維持した勤務表は別の探索の産物）。
                    setPolishDiagnostics(null, 0, kept)
                    rejectedRunDiagLogs = res.logs.map { "[${it.level}] ${it.tag}: ${it.message}" }
                    rejectedRunDiagSerial = activeRunSerial
                    rejectedRunDiagAtMs = System.currentTimeMillis()
                    currentSchedule = kept
                    autoSave()
                    resultSchedule = kept
                    state = st0.withSchedule(kept)
                    // [S5 §9] 維持の分岐は「前回の結果を維持します」だと希望が消えたことが伝わらない＝置き換える。
                    val nowScore = KeptResultText.Score(newHard, res.report.weightedScore, newTotal)
                    val baseScore = KeptResultText.Score(baseHard, baseReport.weightedScore, baseTotal)
                    val capNote = res.capZero?.keptNote()
                    val keptMsg = if (s5 == null && start !== sched0) RERUN_FROM_DRAFT_KEPT
                    else if (s5 == null) KeptResultText.withNote(KeptResultText.screen(res.report.breakdown, baseReport.breakdown), capNote)
                    else if (s5.h0 - baseReport.hard > 0) "希望（${s5.label}）を調整しました（希望は外れています）。必須違反は ${s5.h0}件 → ${hardText(baseReport.breakdown, baseReport.hard.toLong())}（外した分だけ）。再作成しても、それ以上は減りませんでした。元に戻すで希望と勤務表をまとめて戻せます。"
                    else "希望（${s5.label}）を調整しましたが（希望は外れています）、再作成しても必須違反は減りませんでした（必須違反 ${hardText(baseReport.breakdown, baseReport.hard.toLong())}）。元に戻すで希望と勤務表をまとめて戻せます。"
                    // running は下の finally で endBoardJob の後に下ろす（ここで下ろすと、他の案の検査を待つ間だけ画面は操作できるのに裁定は実行中で断る）。
                    pushReport(state ?: st0, kept, baseReport) { it.copy(
                        messageIsError = false,
                        hasResult = true,
                        relaxedBoard = false, engineRan = true, ranBeforeEdit = false,
                        message = keptMsg, keptPrevious = s5 == null,
                        wishCancelOutcome = s5?.let { c -> WishCancelOutcome(c.name, c.day, c.symbol, c.h0, c.pCancel, baseReport.hard, keptMsg) },
                    ) }
                    logOp("I", KeptResultText.withNote(KeptResultText.log("再実行", nowScore, baseScore), capNote))
                    lastResultHard = baseHard
                } else {
                    // [3.324.0/外部レビュー] pushReport(=makeUi の唯一の経路)より**前**に保存する。
                    //   旧実装は pushReport のあとに代入していたため、その回の画面には診断が入らず
                    //   次の再チェックでようやく（しかも古い盤面基準で）出るという順序の逆転だった。
                    setPolishDiagnostics(res.post?.c1Plateau, res.pinBlocks?.attempts ?: 0, res.schedule, res.pinBlocks)
                    rejectedRunDiagLogs = emptyList()
                    currentSchedule = res.schedule.copy2D()
                    resultAdoptedAtMs = System.currentTimeMillis()
                    autoSave()
                    resultSchedule = res.schedule.copy2D()
                    state = st0.withSchedule(res.schedule)
                    val adoptedMsg = if (s5 == null) completedText(res.report.hard, res.report.breakdown, "") +
                        (adoptedDespiteMoreText(baseReport.total, res.report.total, baseReport.weightedScore, res.report.weightedScore)?.let { "。$it" } ?: "") +
                        (if (start !== sched0) "。$RERUN_FROM_DRAFT_ADOPTED" else "")
                    else "希望（${s5.label}）を調整して（希望は外しました）、再作成しました: 必須違反 ${s5.h0}件 → ${hardText(res.report.breakdown, res.report.hard.toLong())}（試算の見込み ${s5.pCancel}件）" +
                        (if (res.report.hard > s5.pCancel) "。見込みまでは減りませんでした。再作成するか、元に戻す（希望と勤務表をまとめて戻す）を選べます。"
                        else if (res.report.hard > 0) "。残りの必須違反 ${hardText(res.report.breakdown, res.report.hard.toLong())} は、次にやることカードから直します。" else "")
                    // [design-review] 旧「最適化（${res.phase}）完了: …」は res.phase="optimize:PORTFOLIO" 等の
                    //   生の内部識別子（label.tech）をそのまま画面へ出していた（operator_ux.md §2「英字符号を
                    //   画面に一切出さない」・3.400.0 が背景進捗の同型漏れを既に除去した先例の取りこぼし）。
                    //   併せて開始メッセージ「勤務表をつくり始めました」と語彙を揃える（同じ操作は同じ形＝3.397.0）。
                    //   詳細な方式は診断ログ(直下logOp)と設定タブ(3.192.0)で確認可能。
                    pushReport(state ?: st0, res.schedule, res.report, runLabel = "最適化") { it.copy(
                        messageIsError = false,
                        hasResult = true,
                        relaxedBoard = false, engineRan = true, ranBeforeEdit = false, keptPrevious = false,
                        runSummary = runSummaryOf(com.magi.app.v6.ChangeSummary.of(st0, sched0, res.schedule, res.report, baseReport)),
                        runDelta = runDeltaText(baseReport.breakdown, res.report.breakdown),
                        stopSummary = res.stop, boundSummary = res.bound, hardCauses = emptyList(),
                        message = adoptedMsg,
                        wishCancelOutcome = s5?.let { c -> WishCancelOutcome(c.name, c.day, c.symbol, c.h0, c.pCancel, res.report.hard, adoptedMsg) },
                    ) }
                    lastResultHard = newHard
                    // [3.727.73/S5] 残った必須違反の原因（CP-SAT の最小の組）を結果の表示の後に裏で求め、操作ログへ。
                    //   下限の行（res.bound）が無くても求める＝上限 0 の日に置いた勤務表は下限の範囲の外だが、原因は同じように求まる。
                    if (res.report.hard > 0) explainHardCauses(st0.withSchedule(res.schedule), res.schedule.copy2D(), res.report.hard)
                }
                lastC1Plateau?.logLines()?.take(4)?.forEach { logOp("W", it.removePrefix("[W] ")) }
                // [3.475.0/論理監査] 採用した盤面の族を覚える。旧: 入力維持の分岐でも捨てた盤面（res.report）
                //   から取っていたため、次回のヒントが「いま表示している勤務表」に無い族を名指しした。
                val adoptedReport = if (worseThanInput) baseReport else res.report
                lastTopHardFamily = if (adoptedReport.hard > 0) topHardFamilyJp(adoptedReport.breakdown) else null
                // [3.694.0] 採用後の盤面（維持なら入力・採用なら結果＝上の分岐が currentSchedule に置いたもの）の指紋。開始行の入力の指紋と並べて読む（G8）。
                logOp(if (res.report.hard == 0) "I" else "W", OpLogText.withBoard("最適化 完了 必須=${res.report.hard} 合計=${res.report.total} 重み=${res.report.weightedScore.toLong()}（${objectiveMethodLabel(_ui.value.objectiveMethod)}） (${res.phase})", currentSchedule?.let { boardKey(it) } ?: 0L))
                noteRunResult(adoptedReport.hard, kept = worseThanInput)
                preDraft?.let { p ->
                    val curKey = state?.let { stateKey(it) }
                    if (p.stateKey != curKey || preDraftBetter(p.hard, p.weighted, p.total, adoptedReport.hard.toLong(), adoptedReport.weightedScore, adoptedReport.total)) preDraft = null
                    else if (preDraftBetter(adoptedReport.hard.toLong(), adoptedReport.weightedScore, adoptedReport.total, p.hard, p.weighted, p.total)) {
                        _ui.update { it.copy(preDraftNotice = preDraftNoticeText(p.hardWord, p.weighted)) }
                        logOp("I", "置き換え前の勤務表のほうが良い: 必須 ${p.hard}・重み ${p.weighted.toLong()}（今の結果 必須 ${adoptedReport.hard}・重み ${adoptedReport.weightedScore.toLong()}）")
                    }
                }
                if (s5 != null) {
                    cancelOutcomeCtx = state?.let { st -> currentSchedule?.let { TrialCtx(st, boardKey(it)) } }
                    logOp("I", "S5 結果: ${s5.h0}/${s5.hx}/${s5.rk}/${s5.rr}/${s5.pCancel} → ${adoptedReport.hard}")
                }
                // [3.409.17/実機ログ 3.409.14] 予算超過の実行は内訳が診断ログ（次の実行で消える）にしか
                //   残らず特定不能だった（13実行中5回が474〜959sまで超過したのに、残った診断は最後の
                //   1回ぶんだけ）。超過時は TIME/エポック超過/後処理パス別 を操作ログへ写して生き残らせる。
                res.time?.let { logOp(if (it.overBudget) "W" else "I", it.opLine()) }
                if (res.logs.any { it.tag == "TIME" && it.level == "W" }) {
                    res.logs.firstOrNull { it.tag == "TIME" }?.let { logOp("W", "予算超過: ${it.message}") }
                    res.logs.firstOrNull { it.tag == "エポック超過" }?.let { logOp("W", it.message) }
                    res.logs.lastOrNull { it.tag == "POST" && it.message.startsWith("後処理パス別") }
                        ?.let { logOp("W", "予算超過の内訳(後処理): ${it.message}") }
                }
                terminalLogged = true
                madeResult = true
                // HF63 検出: 50秒改善のない制約族＝データ上満たせない可能性が高い（業務担当者へ提示）。
                // [実機ログ起因] 探索中の一時盤面でしか違反が無かった族（最終盤面で0）は「充足できている」ので
                //   警告から除外する（旧: 破棄された探索トラックの covO/LimMax まで列挙され誤解を招いた）。
                val stalled = synchronized(progressLock) { hf63.infeasibleBreakdownKeys() }
                val staleKeys = stalled.filter { (res.report.breakdown[it] ?: 0) > 0 }
                // [思考誘導S4] 画面の下限判定は採用した盤面で見る（入力維持の分岐では捨てた盤面の族を出さない）。
                _ui.update { it.copy(stalledHardFamilies = stalled
                    .filter { k -> k in com.magi.app.v6.MirrorKeys.hard && (adoptedReport.breakdown[k] ?: 0) > 0 }) }
                if (staleKeys.isNotEmpty()) {
                    val names = staleKeys.mapNotNull { k -> Hf63Infeasibility.KEY_TO_INDEX[k]?.let { Hf63Infeasibility.CNAMES[it] } }
                    logOp("W", "この実行で減らしきれなかった制約: ${names.joinToString(", ")}（しばらく改善が無かった族。データの見直しで減る場合あり）")
                }
                captureAlternatives(res.alternatives)
            } catch (e: CancellationException) {
                // [停止 keep-best] 中断時は実行中の(未採用の)途中盤面ではなく、直前に確定していた
                //   入力解(sched0)をそのまま保持し、表示の違反数も実際の盤面に合わせる。これにより
                //   「必須=0だったのに停止したら必須が増えて見える」不整合を防ぐ（完了時のkeep-bestと同じ思想）。
                // [3.381.0/実機ログで原因特定] **ハンドラ全体**を NonCancellable で包む。旧実装は
                //   `withContext(NonCancellable + Default)` を checker にだけ掛けており、**その直後に
                //   外側の（既にキャンセル済みの）コンテキストへ再開する時点で CancellationException が
                //   新たに投げられ**、続く `pushReport` と `logOp("停止: …")` が丸ごと飛んでいた。
                //   実害は2つ: ①停止の終端ログが残らない（実機ログ 3.378.0 で 11実行中4件が
                //   `最適化 終了: …いずれも記録されませんでした` になった＝3.372.0 のフォールバックが
                //   拾った正体） ②`_ui` に keep-best の結果が届かず、**画面は探索中の途中盤面の数字のまま**
                //   （データは kept に戻っているのに表示だけ食い違う＝このコメントが防ぐと謳っている
                //   まさにその不整合）。実機ログで裏取り: 11:48:38開始→11:48:57停止のあと、次の
                //   違反チェックが 必須=69 なのに停止直前の表示は 必須=3 だった。
                withContext(NonCancellable) {
                    val kept = sched0.copy2D()
                    val keptReport = withContext(Dispatchers.Default) {
                        UnifiedViolationChecker.check(st0, kept)
                    }
                    currentSchedule = kept
                    resultSchedule = kept
                    state = st0.withSchedule(kept)
                    // 診断(analyzeParallel)が落ちても終端ログだけは必ず残す（原因に依存しない保証）。
                    runCatching {
                        pushReport(state ?: st0, kept, keptReport, nonCancellable = true) { it.copy(
                            messageIsError = false,
                            running = false,
                            hasResult = s5 != null || hadResult,   // 失敗の分岐と同じ（入力の盤面を「つくった」扱いにしない）
                            relaxedBoard = false, engineRan = engineRanBefore,
                            message = "停止しました。直前の勤務表（${reportCountsText(keptReport.breakdown)}）を保持しています。$s5Suffix",
                        ) }
                    }.onFailure { t ->
                        _ui.update { it.copy(running = false, hasResult = s5 != null || hadResult, relaxedBoard = false, engineRan = engineRanBefore,
                            messageIsError = false, wishes = st0.wishes,
                            message = "停止しました。直前の勤務表（${reportCountsText(keptReport.breakdown)}）を保持しています。$s5Suffix") }
                        logOp("W", "停止時の診断に失敗: ${t.javaClass.simpleName}: ${t.message}")
                    }
                    logOp("I", "停止: 直前の勤務表 必須=${keptReport.hard}/合計=${keptReport.total} を保持")
                    terminalLogged = true
                }
                throw e
            } catch (e: Throwable) {
                // [3.271.0, 実機ログ起因] 失敗を操作ログにも残す。旧: message のみのため、書き出した
                //   ログに「最適化 開始」だけあって完了も停止も無い実行が現れても死因（例外で静かに
                //   落ちたのか）を判別できなかった（実機ログ 19:56:41 の消えた実行の解析を阻んだ実例）。
                // [3.382.0] `Exception` → `Throwable`。旧は **`Error`（OutOfMemoryError/StackOverflowError 等）を
                //   1つも拾わず**、8ワーカー×300秒という重い経路でメモリ不足が起きると終端ログすら残らずに
                //   消えていた（3.381.0 で CancellationException 経路を塞いだあと、残っていた最後の穴）。
                //   **Error を再送出しない**のは意図的なトレードオフ: `viewModelScope.launch` の未捕捉例外は
                //   既定ハンドラでプロセスを落とすため、**その死因を説明する操作ログ（メモリ上のリング）ごと
                //   失われる**。ここで捕まえれば `OutOfMemoryError` と名指しした行が残り、書き出せる。
                //   状態の一貫性は保たれる（handleOptimize 内の失敗なら VM の盤面は入力のまま。採用の後で
                //   落ちたときは下の分岐で画面を今の盤面へ揃える）。代償は「プロセス状態が不明なまま
                //   継続しうる」ことで、これは業務判断として受け入れる（利用者は続行/再起動を選べる）。
                val kind = if (e is Error) "重大なエラー(${e.javaClass.simpleName})" else e.javaClass.simpleName
                val lateSt = state?.takeIf { it !== st0 }   // 非 null＝この実行が state を差し替えた後の失敗
                logOp("W", "最適化 失敗${if (lateSt != null) "（結果の採用後）" else ""}: $kind: ${e.message}")
                terminalLogged = true
                // [3.400.0] 画面には失敗の種類と次の一手だけ。内部名「V6」と生の例外文は直上の logOp へ
                //   （3.147.0/3.191.0 の「英字符号・内部名を画面に出さない」方針の取り残し）。
                val failMsg = "勤務表をつくれませんでした（${failureWords(e, FailureKind.ENGINE)}）。もう一度お試しください（詳しくは設定＞詳細設定＞ログ）"
                if (lateSt != null) {
                    // [S5 §10] 採用・維持の分岐が state・盤面・自動保存を書いた後（pushReport・captureAlternatives 等）で落ちた。
                    //   結果は捨てず、画面を VM が持つ今の盤面へ揃える（入力の盤面で描くと保存・書き出しと食い違う）。
                    val curB = currentSchedule ?: sched0
                    val lateMsg = "勤務表の作成は終わりましたが、最後の処理でエラーが起きました（${failureWords(e, FailureKind.ENGINE)}）。表示は今の勤務表です。必要なら再作成してください（詳しくは設定＞詳細設定＞ログ）$s5Suffix"
                    withContext(NonCancellable) {
                        runCatching {
                            val rep = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(lateSt, curB) }
                            pushReport(lateSt, curB, rep, nonCancellable = true) { it.copy(
                                running = false, hasResult = true, messageIsError = true, message = lateMsg) }
                        }.onFailure {
                            // 診断がまた落ちても盤面だけは今のものを出す。
                            _ui.update { it.copy(running = false, hasResult = true, message = lateMsg, messageIsError = true,
                                wishes = lateSt.wishes, schedule = curB.map { r -> r.toList() }) }
                        }
                    }
                } else {
                    // [S5 §10] 希望は消えたまま＝画面もその state で数え直す（refreshCheck は失敗文を上書きするので使わない）。
                    //   通常の実行も同じ＝進捗が書いた途中の件数を、入力の盤面の件数へ戻す。
                    withContext(NonCancellable) {
                        runCatching {
                            val rep = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st0, sched0) }
                            pushReport(st0, sched0, rep, nonCancellable = true) { it.copy(
                                running = false, hasResult = s5 != null || hadResult, messageIsError = true, message = failMsg + s5Suffix) }
                        }.onFailure {
                            _ui.update { it.copy(running = false, message = failMsg + s5Suffix, messageIsError = true, wishes = st0.wishes) }
                        }
                    }
                }
            } finally {
                // [3.404.0] 途中経過の盤面を捨てる。旧: 完了時に消さないので、あとで編集して違反チェックが
                //   走ると（`ui.running` が再び真になり）**前の実行の古い途中経過が現在のものとして出た**。
                if (_ui.value.liveSchedule.isNotEmpty()) _ui.update { it.copy(liveSchedule = emptyList()) }
                clearRunMarker()  // 正常終了・停止・失敗いずれでもマーカーを消す（中断のみ残す）
                endFgRunGuard()
                if (!terminalLogged) logOp("W", "最適化 終了: 完了・停止・失敗のいずれも記録されませんでした（想定外の経路。停止処理自体の失敗が疑われます）")
                // [3.409.0] endBoardJob は**終端ログより後**。旧: 先頭にあったため `activeRunSerial` が
                //   先に 0 へ戻り、この行だけ「実行外」と刻まれていた＝実行IDを最も必要とする診断
                //   （原因不明の終了）が、どの実行のものか分からない形で残っていた。
                endBoardJob(boardToken)   // [3.328.0/3.404.0] 盤面を差し替えるジョブの終了（正常・停止・失敗すべて）
                if (_ui.value.running) _ui.update { it.copy(running = false) }
                if (madeResult) startAutoTrials()
            }
        }
    }

    // ===== [S5] 「この希望を取り消したら」試算と確定（docs/s5_wish_trial.md §6・§8・§14 D） =====
    /** 試算の文脈。state は参照（===）で見る（どの編集でも state が差し替わる＝指紋より厳しい、§7 I4）。 */
    internal class TrialCtx(val st: MagiState, val boardKey: Long)
    private class StalledSnap(val st: MagiState, val boardKey: Long, val families: List<String>)
    internal var wishTrialJob: Job? = null
    /** cancel() は非同期なので世代で古い完了を捨てる（fixSeq と同じ理由）。 */
    internal var wishTrialSeq = 0L
    /** 結果と対照は 1 世代だけ。別の ctx で新しい試算を始めたときにだけ入れ替える（読む・確定するでは消さない）。 */
    internal var trialCtx: TrialCtx? = null
    internal var trialControl: WishTrial.Outcome? = null
    internal val trialResults = HashMap<String, WishTrial.Outcome>()   // "i,j,k"
    internal var cancelOutcomeCtx: TrialCtx? = null
    // つくり終わったあとの自動の試算（本体は MagiViewModelAutoTrials.kt）。
    internal var autoTrialJob: Job? = null
    internal var startingAutoTrial = false
    internal var appVisible = true
        private set
    // 休の上限の試算（本体は MagiViewModelRestCap.kt）。
    internal var restCapJob: Job? = null
    internal var restCapSeq = 0L
    internal var restCapCtx: TrialCtx? = null
    internal var restCapResult: RestCapView? = null
    // 必要人数の試算（本体は MagiViewModelNeedTrial.kt）。
    internal var needTrialJob: Job? = null
    internal var needTrialSeq = 0L
    internal var needTrialCtx: TrialCtx? = null
    internal var needTrialResult: NeedTrialView? = null
    // 相談する希望の試算（本体は MagiViewModelWishConsult.kt）。[wishConsultSeq] は計算のスレッドからも読む。
    internal var wishConsultJob: Job? = null
    @Volatile internal var wishConsultSeq = 0L
    internal var wishConsultCtx: TrialCtx? = null
    internal var wishConsultResult: WishConsultView? = null
    // 指定シフト以外の日の最少（本体は MagiViewModelFreeDayFloor.kt）。
    internal var freeFloorJob: Job? = null
    internal var freeFloorSeq = 0L
    internal var freeFloorCtx: TrialCtx? = null
    internal var freeFloorResult: FreeDayFloorView? = null
    // 全員がそろう日を増やす試算（本体は MagiViewModelAllHands.kt）。
    internal var allHandsJob: Job? = null
    internal var allHandsSeq = 0L
    internal var allHandsCtx: TrialCtx? = null
    internal var allHandsResult: AllHandsView? = null
    // 上限超過・下限割れを減らす試算（本体は MagiViewModelRangeFix.kt）。
    internal var rangeFixJob: Job? = null
    internal var rangeFixSeq = 0L
    internal var rangeFixCtx: TrialCtx? = null
    internal var rangeFixResult: RangeFixView? = null
    // [3.643.0] 直し方を当てた結果の文脈。盤面か設定が変わったら出さない（S5 の結果行と同じ鮮度の規則）。
    internal var fixOutcomeCtx: TrialCtx? = null
    /** [3.644.0/仕様 5.4] 勤務表 CSV の保存済みの印（純粋な部分は `CsvSavedMark`）。 */
    private val csvMark = CsvSavedMark()
    internal fun noteCsvExport(st: MagiState, sched: Array<IntArray>, csv: String) = csvMark.noteExport(st, sched, csv)
    /** 別のデータや別の月に移ったら、前の CSV の保存は今の内容と関係がない＝印を消す。 */
    internal fun clearCsvSaved() { csvMark.clear(); _ui.update { it.copy(csvSavedAt = null) } }
    /** 「なおし方を見る」で 1 人を入れた直後に覚えておく枠。再検査の結果（pushReport）でその枠がまだ足りないかを見て 1 行にする。 */
    internal data class GuidedFixNote(val dayIndex: Int, val shiftIndex: Int, val dayLabel: String, val shiftSymbol: String)
    internal var pendingGuided: GuidedFixNote? = null
    internal fun noteGuidedFix(dayIndex: Int, shiftIndex: Int, dayLabel: String, shiftSymbol: String) { pendingGuided = GuidedFixNote(dayIndex, shiftIndex, dayLabel, shiftSymbol) }
    internal fun fixOutcomeLine(): String? = _ui.value.fixOutcome?.takeIf { ctxMatches(fixOutcomeCtx) }?.line
    /** 保存した内容と今の内容を区別する（仕様 5.4）: 同じなら「この内容で保存済み」、違えば「保存した CSV は今の内容と違う」。 */
    internal fun csvSavedNow(): Boolean = csvMark.savedMatches(state, currentSchedule) == true
    internal fun csvSavedLine(): String? = csvMark.line(_ui.value.csvSavedAt, state, currentSchedule)
    internal fun setMonthMovePrompt(p: MonthMovePlan?) { _ui.update { it.copy(monthMovePrompt = p) } }
    internal fun resolvePendingGuidedFix(st: MagiState, schedule: Array<IntArray>, report: ViolationReport, diag: CoverageDiagnosis?) {
        val g = pendingGuided ?: return
        pendingGuided = null
        guidedApplied = true
        val still = diag?.shortfalls?.firstOrNull { it.dayIndex == g.dayIndex && it.shiftIndex == g.shiftIndex && it.miss > 0 }?.miss
        fixOutcomeCtx = TrialCtx(st, boardKey(schedule))
        _ui.update { it.copy(fixOutcome = FixOutcome(guidedFixOutcomeText(g.dayLabel, g.shiftSymbol, still, report.hard, report.breakdown))) }
    }
    /** 確定の直前の stalledHardFamilies。確定を元に戻して同じ (state, 盤面) に戻ったら復元する（§14 D）。 */
    private var stalledBeforeConfirm: StalledSnap? = null

    /** 確定「希望を取り消して再作成」（§6 の 1〜10。ガードはすべて最初の書き換えより前＝I5）。 */
    internal fun cancelWishAndRebuild(token: WishTrialToken) {
        val st = state ?: return
        val b = currentSchedule ?: return
        if (runBlockedByInFlight("希望の取り消し")) return
        val key = "${token.staff},${token.day}"
        val r = token.result
        if (r == null || st !== token.state || boardKey(b) != token.boardKey || st.wishes[key] != token.shift) {
            val who = st.staff.getOrNull(token.staff)?.name ?: "職員${token.staff + 1}"
            _ui.update { it.copy(messageIsError = true, message = "${who}さん ${DayText.short(st.startDate, token.day)} の希望は外していません（試算のあとで勤務表か希望が変わったため）。もう一度試算してください。") }
            return
        }
        cancelWishTrial()
        val ns = st.copy(wishes = st.wishes - key)
        if (!ensureValidForRun(ns, b, "希望の調整と再作成")) return
        stalledBeforeConfirm = StalledSnap(st, token.boardKey, _ui.value.stalledHardFamilies)
        pushUndo("希望の調整と再作成")
        state = ns
        ++checkSeq; checkJob?.cancel()
        _ui.update { it.copy(wishes = ns.wishes, structureEdited = true, editRev = it.editRev + 1, runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList()) }
        saveNow()
        val name = st.staff.getOrNull(token.staff)?.name ?: "職員${token.staff + 1}"
        val sym = st.shifts.getOrNull(token.shift)?.kigou ?: "?"
        logOp("I", "希望取消＋再作成: $name ${token.day + 1}日（$sym） ${r.h0}/${r.hx}/${r.rk}/${r.rr}/${r.pCancel}")
        startFullOptimize(null, S5Ctx(token.staff, name, token.day, DayText.short(st.startDate, token.day), sym, r.h0, r.hx, r.rk, r.rr, r.pCancel))
    }

    // ===== [S6] 「設定を緩めたら」試算と確定（docs/s6_relax_trial.md §6・§8） =====
    /** 鮮度はデータ（盤面・希望・制約・データに保存される設定）の指紋で見る。実行設定は含まない（S5 と同じ規則）。 */
    internal data class RelaxCtx(val stateKey: Long, val boardKey: Long)
    internal var relaxJob: Job? = null
    internal var relaxSeq = 0L
    internal var relaxCtx: RelaxCtx? = null
    internal var relaxResult: RelaxTrial.Outcome? = null
    internal var relaxDone: Pair<RelaxCtx, String>? = null
    internal var relaxStoppedCtx: RelaxCtx? = null
    internal var relaxFailedCtx: RelaxCtx? = null

    private class AltsBackup(val scheds: List<Array<IntArray>>, val boardKey: Long, val stateKey: Long)

    /** 反映の前の (state, 盤面) と、反映が書き換えた画面の欄・段・結果盤面・他の案・確定の 1 行へ戻す（事後確認の不一致・保存失敗）。 */
    private fun restoreBeforeRelax(st: MagiState, b: Array<IntArray>, rb: RelaxRollback<UndoSnap, Array<IntArray>, AltsBackup>, done: Pair<RelaxCtx, String>?) {
        rb.restoreStacks(undoStack, redoStack)
        state = st
        currentSchedule = b.copy2D()
        resultSchedule = rb.resultSchedule
        alternativeScheds = rb.alts.scheds; altBoardKey = rb.alts.boardKey; altStateKey = rb.alts.stateKey
        relaxDone = done
        _ui.update { rb.restore(it) }
        refreshCheck()
    }

    /** 確定「上限を緩め、手順を当てる」（§6。ガードはすべて最初の書き換えより前）。Undo 1 段で設定と盤面がまとめて戻る。 */
    internal fun relaxAndApply(token: RelaxToken): RelaxApproval.Verdict {
        val st = state
        val b = currentSchedule
        if (st == null || b == null) {
            logOp("W", RelaxApproval.applyLog("失敗", -1) + " 理由=データがない")
            return RelaxApproval.Verdict.Stale
        }
        if (runBlockedByInFlight("設定の緩和")) {
            logOp("W", RelaxApproval.applyLog("失敗", -1) + " 理由=実行中")
            return RelaxApproval.Verdict.Blocked
        }
        if (stateKey(st) != token.stateKey || boardKey(b) != token.boardKey) {
            logOp("W", RelaxApproval.applyLog("失敗", -1) + " 理由=データが変わった")
            return RelaxApproval.Verdict.Stale
        }
        val r = token.result
        val ns0 = RelaxTrial.apply(st, r.prerequisite + r.relaxes)
        val pinP = cachedProblem(st)
        val nb = RelaxTrial.applyMoves(b, r.moves) { i, j -> i in 0 until pinP.S && j in 0 until pinP.T && pinP.pinned(i, j) }
        val got = nb?.let { UnifiedViolationChecker.check(ns0, it.copy2D()).hard }
        if (nb == null || got != r.rr) {
            logOp("W", RelaxApproval.applyLog("失敗", got ?: -1) + " 理由=手順を当てた必須 $got ≠ 試算 ${r.rr}")
            return RelaxApproval.Verdict.NotReproduced
        }
        if (!ensureValidForRun(ns0, nb, "設定の緩和")) {
            logOp("W", RelaxApproval.applyLog("失敗", -1) + " 理由=データに問題")
            return RelaxApproval.Verdict.Blocked
        }
        cancelRelaxTrial()
        cancelDayTrials()
        val before = b.copy2D()
        val rb = RelaxRollback(_ui.value, undoStack.toList(), redoStack.toList(), resultSchedule, AltsBackup(alternativeScheds, altBoardKey, altStateKey))
        val doneBefore = relaxDone
        if (!pushUndo("設定を緩めて、手順を当てる")) {
            logOp("W", RelaxApproval.applyLog("失敗", -1) + " 理由=元に戻す段を積めない")
            return RelaxApproval.Verdict.Blocked
        }
        val ns = ns0.withSchedule(nb)
        state = ns
        currentSchedule = nb
        resultSchedule = null
        val post = UnifiedViolationChecker.check(ns, nb.copy2D()).hard
        if (!RelaxApproval.postCheckOk(r.rr, post)) {
            restoreBeforeRelax(st, before, rb, doneBefore)
            logOp("W", RelaxApproval.applyLog("復旧", post) + " 理由=反映後の必須 $post ≠ 試算 ${r.rr}")
            return RelaxApproval.Verdict.Applied(post)
        }
        relaxDone = RelaxCtx(stateKey(ns), boardKey(nb)) to relaxDoneLine(r.h0, post)
        _ui.update { it.copy(messageIsError = false, hasResult = true, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit, relaxedBoard = true, structureEdited = true, editRev = it.editRev + 1,
            schedule = nb.map { row -> row.toList() }, runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList()) }
        refreshCheck()
        saveNow()
        if (hydrated && _ui.value.saveState == SaveState.Failed) {
            restoreBeforeRelax(st, before, rb, doneBefore)
            logOp("W", RelaxApproval.applyLog("復旧", post) + " 理由=保存に失敗")
            autoSave()
            return RelaxApproval.Verdict.SaveFailed
        }
        postOpNotice("設定を緩めて手順を適用しました（元に戻せます）")
        logOp("I", RelaxApproval.applyLog("成功", post) + " 組 " + (r.prerequisite + r.relaxes).joinToString { "${it.staff + 1}/${it.shift}" } + " 必須 ${r.h0}→$post")
        return RelaxApproval.Verdict.Applied(post)
    }

    /** 元に戻す・やり直しで確定前の (state, 盤面) に戻ったときの stalledHardFamilies（§14 D）。 */
    private fun stalledAfterRestore(st: MagiState, sched: Array<IntArray>): List<String> =
        stalledBeforeConfirm?.takeIf { it.st === st && it.boardKey == boardKey(sched) }?.families ?: emptyList()

    /**
     * [ソフト研磨のみ] 現在の勤務表をHARDガード付きで局所研磨し、SOFT違反だけを削る。
     *   「再作成」と違い破壊/多様化を行わないため必須が一時的に増えることはなく、
     *   keep-best により入力より悪い結果は採用しない（HARD=0 を壊さない）。作成の最後の段と同じ解き直しを先にかける。
     */
    fun runSoftPolish() {
        val st0 = state ?: return
        val sched0 = currentSchedule ?: return
        if (runBlockedByInFlight("仕上げ最適化の開始")) return
        if (!ensureValidForRun(st0, sched0, "仕上げ最適化")) return
        pushUndo("仕上げ最適化")
        writeRunMarker("fg")   // [監査A8]
        val engineRanBefore = _ui.value.engineRan   // 停止・失敗で入力へ戻すとき用（startFullOptimize と同じ）
        val hadResult = _ui.value.hasResult
        _ui.update { it.copy(messageIsError = false, running = true, keptPrevious = false, hasResult = false, runSummary = null, runDelta = null, stopSummary = null, boundSummary = null, hardCauses = emptyList(), liveSchedule = emptyList(), fixSuggestions = emptyList(), fixTiers = null, fixSearched = false, stalledHardFamilies = emptyList(), message = "自動で整えています…") }
        logOp("I", "ソフト研磨 開始 (予算${_ui.value.budgetSec}s)")
        val startMs = System.currentTimeMillis()
        val boardToken = beginBoardJob(MagiPhase.Polishing, engineRun = true)   // [3.328.0/3.404.0]
        beginFgRunGuard("ソフト研磨")   // 直後の launch の finally で必ず解放
        startRunClock(startMs)
        job = viewModelScope.launch {
            var terminalLogged = false   // [3.372.0] 終端ログの保証（runV6FullOptimize と同じ理由）
            try {
                val baseReport = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st0, sched0) }
                var relinkLine = ""
                val polished = withContext(Dispatchers.Default) {
                    V6NativeOptimizer.softPolishOnly(st0, sched0.copy2D(), _ui.value.budgetSec, relink = true, onLine = { relinkLine = it })
                }
                if (relinkLine.isNotEmpty()) logOp("I", "ソフト研磨 組の解き直し: $relinkLine")
                val polishedReport = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st0, polished) }
                // softPolishOnly は退化防止済みだが、VM側でも入力以上のみ採用（保険）。
                // [3.289.0/外部レビューHigh] 判定を betterReport（hard→weightedScore→total）へ統一。
                //   旧: (hard, total) のみを見ており weightedScore を一切参照しなかったため、3.287.0 で
                //   keep-best が正しく採用するようになった「HARD同値・weighted改善・total増」の結果を
                //   この保険だけが「悪化」と誤判定して入力へ戻し、ソフト研磨に限り目的関数の統一を打ち消していた。
                val worse = betterReport(baseReport, polishedReport)
                val finalSched = if (worse) sched0.copy2D() else polished.copy2D()
                val finalReport = if (worse) baseReport else polishedReport
                currentSchedule = finalSched
                autoSave()
                resultSchedule = finalSched
                state = st0.withSchedule(finalSched)
                val gain = baseReport.total - finalReport.total
                // [3.475.0/論理監査] 文言は「採用したか（!worse）」で決める。旧: total の増減だけを見ていたため、
                //   3.287.0 の keep-best が正しく採用する「重み改善・total 増」の盤面を採用しながら
                //   「これ以上は整いませんでした／増減なし」と語っていた（盤面は変わっている）。
                val adopted = !worse && !finalSched.contentDeepEquals(sched0)   // 1 マスも変わらない回は「勤務表は変えていません」
                // [design-review] この関数冒頭の開始メッセージは「自動で整えています…」なのに、完了だけ内部語
                //   「ソフト研磨」に戻っていた（同じ操作の中で語彙が食い違う＝3.397.0と同型）。
                //   operator_ux.md §2「最適化する/RunMAGI → 勤務表をつくる/いい感じに整える」に合わせる。
                pushReport(state ?: st0, finalSched, finalReport, runLabel = "仕上げ最適化") { it.copy(
                    messageIsError = false,
                    running = false,
                    hasResult = true,
                    relaxedBoard = false, engineRan = true, ranBeforeEdit = false, keptPrevious = false,
                    runSummary = runSummaryOf(com.magi.app.v6.ChangeSummary.of(st0, sched0, finalSched, finalReport, baseReport)),
                    runDelta = runDeltaText(baseReport.breakdown, finalReport.breakdown),
                    message = polishResultText(adopted, unitTotals(baseReport.breakdown, com.magi.app.v6.MirrorKeys.soft) ?: "なし",
                        unitTotals(finalReport.breakdown, com.magi.app.v6.MirrorKeys.soft) ?: "なし", finalReport.hard, hardText(finalReport.breakdown, finalReport.hard.toLong())),
                ) }
                logOp("I", "ソフト研磨 完了 必須=${finalReport.hard} 合計=${finalReport.total}（${if (adopted) "採用: 合計${if (gain >= 0) "-$gain" else "+${-gain}"}・重み${baseReport.weightedScore.toInt()}→${finalReport.weightedScore.toInt()}" else "増減なし"}）")
                terminalLogged = true
            } catch (e: CancellationException) {
                // [停止 keep-best] 中断時は直前の確定盤面を保持し表示も整合させる。
                // [3.381.0] 最適化側と同型の修正＝ハンドラ全体を NonCancellable で包む（理由は同関数のコメント参照）。
                withContext(NonCancellable) {
                    val kept = sched0.copy2D()
                    val keptReport = withContext(Dispatchers.Default) {
                        UnifiedViolationChecker.check(st0, kept)
                    }
                    currentSchedule = kept
                    resultSchedule = kept
                    state = st0.withSchedule(kept)
                    runCatching {
                        pushReport(state ?: st0, kept, keptReport, nonCancellable = true) { it.copy(
                            messageIsError = false,
                            running = false,
                            hasResult = hadResult,
                            relaxedBoard = false, engineRan = engineRanBefore,
                            message = "停止しました。直前の勤務表（必須=${keptReport.hard} 合計=${keptReport.total}）を保持しています。",
                        ) }
                    }.onFailure { t ->
                        _ui.update { it.copy(running = false, hasResult = hadResult, relaxedBoard = false, engineRan = engineRanBefore,
                            messageIsError = false,
                            message = "停止しました。直前の勤務表（必須=${keptReport.hard} 合計=${keptReport.total}）を保持しています。") }
                        logOp("W", "停止時の診断に失敗: ${t.javaClass.simpleName}: ${t.message}")
                    }
                    // [3.372.0] 旧: この分岐だけ logOp が1つも無く、停止すると終端行がゼロになっていた
                    //   （最適化側の「停止: …を保持」に対する対象漏れ）。
                    logOp("I", "ソフト研磨 停止: 直前の勤務表 必須=${keptReport.hard}/合計=${keptReport.total} を保持")
                    terminalLogged = true
                }
                throw e
            } catch (e: Throwable) {
                // [3.382.0] 最適化側と同型＝`Error` も拾って終端ログを残す（理由は runV6FullOptimize のコメント）。
                val kind = if (e is Error) "重大なエラー(${e.javaClass.simpleName})" else e.javaClass.simpleName
                logOp("W", "ソフト研磨 失敗: $kind: ${e.message}")   // [3.271.0] 操作ログにも残す
                terminalLogged = true
                // [design-review] 生の例外文(e.message)を画面へ出していた（他の失敗ハンドラは全て
                //   $kind だけで、詳細は直上のlogOpへ＝3.400.0「画面には失敗の種類と次の一手だけ」の
                //   対象漏れ。operator_ux.md §6「生の例外文… を出していないか」）。
                // 最適化の失敗と同じ扱い: 採用の後で落ちたら今の盤面、前なら入力の盤面で数え直し、実行前の旗へ戻す。
                val lateSt = state?.takeIf { it !== st0 }
                val stF = lateSt ?: st0
                val boardF = if (lateSt != null) currentSchedule ?: sched0 else sched0
                val failMsg = if (lateSt != null) "整え終わりましたが、最後の処理でエラーが起きました（${failureWords(e, FailureKind.ENGINE)}）。表示は今の勤務表です。必要ならもう一度整えてください（詳しくは設定＞詳細設定＞ログ）"
                    else "整えられませんでした（${failureWords(e, FailureKind.ENGINE)}）。もう一度お試しください（詳しくは設定＞詳細設定＞ログ）"
                val hasResultF = lateSt != null || hadResult
                withContext(NonCancellable) {
                    runCatching {
                        val rep = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(stF, boardF) }
                        pushReport(stF, boardF, rep, nonCancellable = true) { it.copy(
                            running = false, hasResult = hasResultF, relaxedBoard = false, engineRan = if (lateSt != null) true else engineRanBefore,
                            messageIsError = true, message = failMsg) }
                    }.onFailure {
                        _ui.update { it.copy(messageIsError = true, running = false, hasResult = hasResultF, message = failMsg,
                            schedule = boardF.map { r -> r.toList() }) }
                    }
                }
            } finally {
                if (_ui.value.liveSchedule.isNotEmpty()) _ui.update { it.copy(liveSchedule = emptyList()) }   // [3.404.0]
                clearRunMarker()   // [監査A8]
                endFgRunGuard()
                if (!terminalLogged) logOp("W", "ソフト研磨 終了: 完了・停止・失敗のいずれも記録されませんでした（想定外の経路。停止処理自体の失敗が疑われます）")
                endBoardJob(boardToken)   // [3.328.0/3.404.0] 終端ログより後（実行IDを刻むため・3.409.0）
                if (_ui.value.running) _ui.update { it.copy(running = false) }
            }
        }
    }

    fun stop() {
        job?.cancel(); checkJob?.cancel(); fixJob?.cancel(); agentJob?.cancel()
        cancelWishTrial()
        cancelRelaxTrial()
        cancelDayTrials()
        // [監査A2] バックグラウンド実行(WorkManager)も停止する。従来は前景jobのみで、bg中は
        //   停止ボタンが実質無効・runningが結果到着まで固着していた。
        // 投入の直後・再起動後の再開待ち（Worker が running を立てる前）も背景の停止（bgStopApplies の KDoc）。
        val diskRunId = runCatching { OptimizationWorker.activeRunId(getApplication()) }.getOrDefault(0L)
        val bgWasRunning = com.magi.app.work.bgStopApplies(OptimizationRepository.running.value, phases.hasJob, bgRunId, diskRunId)
        if (!bgWasRunning && bgRunId != 0L && bgRunId != diskRunId) { bgStateKey = 0L; bgRunId = 0L; bgInput = null }
        runCatching { androidx.work.WorkManager.getInstance(getApplication()).cancelUniqueWork(OptimizationWorker.UNIQUE) }
        bgGuard.release()
        if (bgWasRunning) {
            OptimizationRepository.clear()
            // [3.442.0/C1 の押した側] `clear()` は progress/result だけを落とし **running は落とさない**。
            //   Worker 側の解除（`releasedByMe`）は 3.441.0 時点で入っているが、`cancelUniqueWork()` は
            //   非同期で Worker が気づくまで時間がかかる＝その間 `OptimizationRepository.running` は true の
            //   ままなので `optimizeInFlight()`（編集ガード14箇所の根拠・3.328.0）が閉じ続ける。
            //   押した側でも降ろして窓を閉じる。Worker 側の解除と冪等（両方 false にするだけ）。
            //   置き換えで打ち切られた旧実行はここを通らない（`stop()` はユーザー操作のみ）＝
            //   新しい実行の running を落とす経路にはならない。
            OptimizationRepository.clearRunning()
            OptimizationRepository.request = null
            bgStateKey = 0L; bgRunId = 0L; bgInput = null
            clearBgFiles("停止（背景最適化の中断）")
            endBackgroundWithoutResult("停止しました（閉じている間の最適化を中断）")
            logOp("I", "バックグラウンド最適化を停止")
        } else if (_ui.value.running || _ui.value.fixSearching) {
            // [3.284.0/外部レビューHigh③] 前景の違反チェック(checkJob)/改善探索(fixJob)を停止した場合、
            //   それらのコルーチンは running/fixSearching を戻す機会がなく実行中表示が固着していた。
            //   最適化ジョブ(job)自身は CancellationException 側で keep-best と running=false を行うため、
            //   ここでの即時リセットは冪等（後からジョブ側の確定メッセージが上書きする）。
            val wasFixSearching = _ui.value.fixSearching   // リセット前に取る（下の対象判定用）
            _ui.update { it.copy(messageIsError = false, running = false, fixSearching = false, message = "停止しました") }
            // [3.383.0/ユーザー指示「検証できないと見送った項目をログ強化」] **前景の停止だけログが無かった**
            //   （背景は「バックグラウンド最適化を停止」を出していた＝非対称）。3.381.0 で「4件の異常終了は
            //   停止を押した実行」と結論できたのは、直後にユーザーが編集を始めている、という**状況証拠から
            //   推論した**からで、ログには押した事実が1行も無かった。以後は直接読める。
            //   何を止めたかも区別する（最適化なのか、違反チェック/改善探索だけなのかで意味が全く違う）。
            val what = buildList {
                if (phases.hasJob) phases.phase.busyLabel?.let { add(it) }   // [3.404.0] 何のジョブかを名前で言う（旧: 一律「計算」）
                if (wasFixSearching) add("改善探索")
                if (isEmpty()) add("違反チェック")
            }.joinToString("・")
            logOp("I", "停止を押しました（対象: $what）")
        }
        clearRunMarker()
    }


    /** 担当外（そのスタッフのグループで担当不可）な希望の件数。希望で上書き時の確認に使う。 */
    fun wishOutOfScopeCount(): Int {
        val st = state ?: return 0
        val p = cachedProblem(st)
        var n = 0
        for ((key, k) in st.wishes) {
            val i = key.split(',').getOrNull(0)?.toIntOrNull() ?: continue
            if (i in 0 until p.S && k in 0 until p.K && !p.canDo(i, k)) n++
        }
        return n
    }

    /**
     * 希望シフトを勤務表へ上書き反映（Web版の「希望で上書き」相当）。担当外の希望は
     * [includeOutOfScope]=true のときのみ反映。Undo・操作ログ付き。
     */
    fun applyWishes(includeOutOfScope: Boolean) {
        val st = state ?: return
        // [外部レビューH2] setCell/setCells/applyFixSuggestion と同じ理由(1617行のコメント参照)で、
        //   ここも currentSchedule を直接書き換える＝running中は最適化ジョブの sched0 と同一参照のため
        //   良化採用時に上書き消失しうる。3.328.0/3.161.0 の「編集は必ず4入口を通る」の対象漏れだった。
        if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
        val sched = currentSchedule ?: return
        val p = cachedProblem(st)
        // [3.592.0] setCellsと同様、実際に変更する1件目でだけpushUndoする（変更0件でRedo履歴/別候補を
        //   無駄に消し、無意味なUndo段を積んでいた）。
        var first = true
        var applied = 0
        var oos = 0
        for ((key, k) in st.wishes) {
            val parts = key.split(',')
            val i = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val j = parts.getOrNull(1)?.toIntOrNull() ?: continue
            if (i !in 0 until p.S || j !in 0 until p.T || k !in 0 until p.K) continue
            val can = p.canDo(i, k)
            if (!can && !includeOutOfScope) continue
            if (p.pinned(i, j)) continue   // [#41] 手動固定は希望より強い（一括の反映でも書かない）
            if (i in sched.indices && j in sched[i].indices && sched[i][j] != k) {
                if (first) { pushUndo("希望を反映"); first = false }
                sched[i][j] = k
                applied++
                if (!can) oos++
            }
        }
        if (applied == 0) return
        currentSchedule = sched
        state = st.withSchedule(sched)
        autoSave()
        val note = if (oos > 0) "（担当外 ${oos}件含む）" else ""
        logOp(if (oos > 0) "W" else "I", "希望を勤務表へ反映 ${applied}件$note")
        _ui.update { it.copy(
            messageIsError = false,
            hasResult = true,
            relaxedBoard = false, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit,   // [3.475.0] 手操作＝「計算済み」ではない
            schedule = sched.map { it.toList() },
        ) }
        postOpNotice("希望を反映: ${applied}件$note")
        refreshCheck()
    }

    /**
     * グループ内の回数をそろえる（[GroupCountEqualizer]）。希望の反映と同じく利用者が押して勤務表を上書きする操作＝採点で採否を決めない。
     * 必須違反は増やさず、個人の下限・上限は外さない。要調整は悪くなってもよい（利用者決定）。月全体の入れ替えを裏で計算する。Undo・操作ログ付き。
     */
    fun equalizeGroupCounts(shifts: Set<Int>? = null, boost: Boolean = false) {
        val st = state ?: return
        if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
        // 計算中にもう一度押されたら新しく始めない（同じ盤面から計算が重なるだけ＝後の結果は古さの検査で捨てられる）。黙って捨てず知らせる。
        if (equalizeJob?.isActive == true) { postOpNotice(GROUP_EQUALIZE_BUSY, undoable = false); return }
        val sched = currentSchedule ?: return
        val snap = sched.map { it.copyOf() }.toTypedArray()
        postOpNotice(GROUP_EQUALIZE_COMPUTING, undoable = false)
        // 月全体の焼きなましで 1〜数秒かかるので画面を止めない。計算中に勤務表が変わったら当てない。
        equalizeJob = viewModelScope.launch {
            val r = withContext(Dispatchers.Default) {
                val ctx = coroutineContext
                com.magi.app.v6.GroupCountEqualizer.apply(st, snap, shifts, boost = boost) { !ctx.isActive }
            }
            // 計算中（1〜数秒）に作成が始まっていたら当てない＝作成中の盤面をその場で書き換えない。
            if (optimizeInFlight() || state !== st || currentSchedule !== sched || !sched.indices.all { sched[it].contentEquals(snap[it]) }) {
                postOpNotice(GROUP_EQUALIZE_STALE, undoable = false); return@launch
            }
            applyGroupEqualize(st, sched, shifts, r)
        }
    }

    /** ［グループ内の回数をそろえる］を CP-SAT で行う（[GroupCountEqualizer.evenWithCpsat]）。 */
    fun equalizeAndResolve(shifts: Set<Int>? = null) {
        val which = shifts?.sorted()?.joinToString("・") { k -> state?.shifts?.getOrNull(k)?.kigou ?: "$k" } ?: "全シフト"
        runTableResolve(ResolveKind.Even, which,
            solve = { st, board, threads, stop -> com.magi.app.v6.GroupCountEqualizer.evenWithCpsat(st, board, shifts, GROUP_EQUALIZE_RESOLVE_SEC, threads, shouldStop = stop) },
            text = { res, filled -> groupEqualizeResolveText(res.spreadBefore, res.spreadAfter, res.before, res.after, filled) })
    }

    /** ［目安の回数に近づける］（[TargetCountSolver]）。 */
    fun approachTargetCounts() = runTableResolve(ResolveKind.Target, "目安の回数・個人の合計",
        solve = { st, board, threads, stop -> com.magi.app.v6.TargetCountSolver.solve(st, board, TARGET_COUNT_SEC, threads, shouldStop = stop) },
        text = { res, filled -> targetCountText(res.before, res.after, filled) })

    /** 勤務表の全体を CP-SAT で組み直す前景のジョブ。[solve] が解き、変わったら [text]（結果と埋めた空きマスの数）を知らせる。[which] はログに書く対象。
     *  停止は [stop]（[job] の取り消し）で、止めたら押す前の盤面へ戻す。対象なし・変化なし・停止・失敗は元に戻すの段を残さない。 */
    private fun runTableResolve(
        kind: ResolveKind, which: String,
        solve: (MagiState, Array<IntArray>, Int, () -> Boolean) -> com.magi.app.v6.GroupCountEqualizer.Evened?,
        text: (com.magi.app.v6.GroupCountEqualizer.Evened, Int) -> String,
    ) {
        val st0 = state ?: return
        val sched0 = currentSchedule ?: return
        if (runBlockedByInFlight(kind.op)) return
        if (!ensureValidForRun(st0, sched0, kind.op)) return
        val ui0 = _ui.value; val result0 = resultSchedule
        pushUndo(kind.op)
        val undoSerial = undoStack.lastOrNull()?.serial
        // 当てなかった・止めた・失敗したときは押す前へ戻す: 積んだ段を外し、pushUndo が外した表示（完了要約・直し方など）も戻す
        //   （[rollbackBoardCommit]＝下書きづくりの停止・失敗と同じ）。いちばん上の段が自分のものでなければ段は触らず盤面だけ戻す。
        //   返事 [text] は、戻した盤面を数え直してから出す（押したときに調べている途中なら、その検査は [beginBoardJob] が取り消している）。
        suspend fun giveBack(text: String, isError: Boolean = false) = withContext(NonCancellable) {
            if (undoSerial != null && undoStack.lastOrNull()?.serial == undoSerial) rollbackBoardCommit(st0, sched0, result0, ui0)
            else { currentSchedule = sched0; resultSchedule = result0; state = st0; autoSave() }
            runCatching {
                val rep = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(st0, sched0) }
                pushReport(st0, sched0, rep, nonCancellable = true) { it.copy(messageIsError = isError, running = false, message = text) }
            }.onFailure { _ui.update { it.copy(running = false, messageIsError = isError, message = text, schedule = sched0.map { r -> r.toList() }) } }
        }
        // equalizing＝進捗の行・札を組み直しの語と枠で出す印。経過は 0 から（前の作成の経過を 1 拍見せない）。finally で必ず下ろす。
        _ui.update { it.copy(messageIsError = false, running = true, equalizing = true, aimingTarget = kind == ResolveKind.Target, elapsedMs = 0, fixSuggestions = emptyList(), message = kind.resolving) }
        logOp("I", "${kind.op} 開始（$which・最大${kind.seconds.toInt()}秒）")
        val boardToken = beginBoardJob(MagiPhase.Equalizing, engineRun = true)
        beginFgRunGuard(kind.op)
        startRunClock(System.currentTimeMillis())
        job = viewModelScope.launch {
            var terminalLogged = false
            try {
                val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 7)
                val res = withContext(Dispatchers.Default) {
                    val ctx = coroutineContext
                    solve(st0, sched0.copy2D(), threads) { !ctx.isActive }
                }
                if (res == null) {
                    giveBack(kind.failed, isError = true)
                    logOp("W", "${kind.op} 失敗: CP-SAT が使えない")
                    terminalLogged = true
                    return@launch
                }
                val before0 = com.magi.app.v6.normalizeSchedule(sched0, com.magi.app.v6.cachedProblem(st0))
                // 対象なし・変化なしは当てない＝空の元に戻す段を残さない（積んだ段は外す）。
                if (res.noTarget || res.board.contentDeepEquals(before0)) {
                    giveBack(if (res.noTarget) kind.noTarget else kind.unchanged)
                    logOp("I", "${kind.op} 完了（$which）: " +
                        if (res.noTarget) "対象なし" else "変化なし（採った部分 ${res.accepted}・${res.wallMs / 1000}秒）")
                    terminalLogged = true
                    return@launch
                }
                val finalSched = res.board.copy2D()
                val filled = before0.sumOf { r -> r.count { it < 0 } } - finalSched.sumOf { r -> r.count { it < 0 } }
                currentSchedule = finalSched
                resultSchedule = finalSched
                state = st0.withSchedule(finalSched)
                agentSkipBoardKey = boardKey(finalSched)
                autoSave()
                pushReport(state ?: st0, finalSched, res.after, runLabel = kind.op) { it.copy(
                    messageIsError = false, running = false, hasResult = true,
                    relaxedBoard = false, engineRan = true, ranBeforeEdit = false, keptPrevious = false,
                    message = text(res, filled),
                ) }
                logOp("I", "${kind.op} 完了（$which）: ${kind.measure} ${res.spreadBefore}→${res.spreadAfter}・" +
                    "合計 ${res.before.total}→${res.after.total}・重み ${res.before.weightedScore.toInt()}→${res.after.weightedScore.toInt()}" +
                    "（採った部分 ${res.accepted}・${res.wallMs / 1000}秒） 必須=${res.after.hard}")
                terminalLogged = true
            } catch (e: CancellationException) {
                giveBack(kind.stopped)
                logOp("I", "${kind.op} 停止: 押す前の勤務表へ戻した")
                terminalLogged = true
                throw e
            } catch (e: Throwable) {
                logOp("W", "${kind.op} 失敗: ${e.javaClass.simpleName}: ${e.message}")
                terminalLogged = true
                giveBack(kind.failed, isError = true)
            } finally {
                endFgRunGuard()
                if (!terminalLogged) logOp("W", "${kind.op} 終了: 完了・停止・失敗のいずれも記録されませんでした")
                // 印を下ろしてから段階を閉じる＝次の作成が組み直しの語・枠で始まらない。
                _ui.update { it.copy(equalizing = false, aimingTarget = false) }
                endBoardJob(boardToken)
                if (_ui.value.running) _ui.update { it.copy(running = false) }
            }
        }
    }

    private fun applyGroupEqualize(st: MagiState, sched: Array<IntArray>, shifts: Set<Int>?, r: com.magi.app.v6.GroupCountEqualizer.Result) {
        if (r.swaps == 0) { postOpNotice(if (r.noTarget) GROUP_EQUALIZE_NO_TARGET else GROUP_EQUALIZE_NONE, undoable = false); return }
        pushUndo("グループ内の回数をそろえる")
        for (i in sched.indices) for (j in sched[i].indices) sched[i][j] = r.schedule[i][j]
        currentSchedule = sched
        state = st.withSchedule(sched)
        autoSave()
        val which = shifts?.sorted()?.joinToString("・") { st.shifts.getOrNull(it)?.kigou ?: "$it" } ?: "全シフト"
        logOp("I", "グループ内の回数をそろえる（$which）: 入れ替え ${r.swaps}件（グループ内の偏り ${r.spreadBefore}→${r.spreadAfter}）")
        _ui.update { it.copy(
            messageIsError = false,
            hasResult = true,
            relaxedBoard = false, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit,
            schedule = sched.map { row -> row.toList() },
        ) }
        postOpNotice(groupEqualizeDoneText(r.swaps))
        refreshCheck()
    }

    private var alternativeScheds: List<Array<IntArray>> = emptyList()
    // [3.529.0/外部仕様書取り入れ] 「他の案」を計算したときの盤面/設定の指紋。fixBoardKey/fixStateKey と
    //   同じ手法（適用時に照合し、その間の手動編集による上書きを防ぐ）。旧: 次元（職員数×期間）しか
    //   見ておらず、同じ次元のままセルだけ編集した直後に別案を適用すると無警告でその編集を消していた。
    private var altBoardKey = 0L
    private var altStateKey = 0L

    /** 直近の並列最適化で得た「他の案」を取り込み、サマリをUIへ反映。 */
    /** [3.335.0/外部レビュー P1] 「他の案」は可変 static でなく `handleOptimize` の返り値から受け取る
     *  （実行が重なると static は新しい実行の値に置き換わり、別の実行の候補を掴み得た）。 */
    private suspend fun captureAlternatives(source: List<Array<IntArray>>) {
        val st = state ?: return
        val source2 = source.map { it.copy2D() }
        altBoardKey = currentSchedule?.let { boardKey(it) } ?: 0L
        altStateKey = stateKey(st)
        // [Main負荷回避] 他案（最大3件）の違反チェックは同期CPU → Default で実行してから反映。
        val cur = currentSchedule?.copy2D()
        val (alts, rows) = withContext(Dispatchers.Default) {
            val curRep = cur?.let { UnifiedViolationChecker.check(st, it) }
            // [シーソー S4、docs/seesaw.md §6.4] 必須の件数が今と同じ案は、族の件数で比べて「どの項目も同じか少ない」→「交換になる」→ ほかの順に並べ、
            //   交換の説明（良くなる族と譲る族を件数で）を添える。並べ替えは盤面と要約を同じ順に保つ。
            val reps = source2.map { UnifiedViolationChecker.check(st, it) }
            val order = source2.indices.sortedBy { k ->
                val r = reps[k]
                if (curRep == null || r.hard != curRep.hard) 2 else when (altTrade(curRep.breakdown, r.breakdown)) { AltTrade.DOMINATES -> 0; AltTrade.TRADE -> 1; else -> 2 }
            }
            val sorted = order.map { source2[it] }
            val marks = curRep?.let { c -> altEdgeMarks(c.hard, c.breakdown, order.map { reps[it].hard to reps[it].breakdown }) }
            sorted to order.mapIndexed { idx, k ->
                val rep = reps[k]
                val worse = curRep != null && betterReport(curRep, rep)
                val trade = if (curRep != null && rep.hard == curRep.hard) altTradeLine(curRep.breakdown, rep.breakdown) else null
                Triple(alternativeSummary(idx + 1, hardText(rep.breakdown, rep.hard.toLong()), curRep?.hard, rep.hard, worse, curRep != null && betterReport(rep, curRep), trade), worse,
                    curRep?.let { altLine(it.hard, it.breakdown, rep.hard, rep.breakdown).copy(mark = marks?.get(idx)) })
            }
        }
        alternativeScheds = alts
        _ui.update { it.copy(alternatives = rows.map { r -> r.first }, alternativesWorse = rows.map { r -> r.second },
            alternativeLines = if (rows.all { r -> r.third != null }) rows.map { r -> r.third!! } else emptyList(), alternativeApplied = -1) }
    }

    /** 「他の案」を勤務表へ適用（Undo・操作ログ付き）。 */
    fun applyAlternative(i: Int) {
        val st = state ?: return
        // [外部レビューH2] applyWishes と同根＝currentSchedule/state を running 中に直接差し替えると
        //   最適化ジョブの完了時上書きと衝突しうる。
        if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
        val sch = alternativeScheds.getOrNull(i)?.copy2D() ?: return
        // [3.475.0/論理監査] 案は計算時のデータの次元（職員数×期間）を持つ。旧: 別データの読込や職員の
        //   追加/削除のあとも案が残り、採用すると行数の違う盤面が state に入り自動保存され、次回起動で
        //   validate() に落ちて自動保存が開けなくなった。次元が合わなければ捨てる。
        if (sch.size != st.staffCount || sch.any { it.size != st.dayCount }) {
            alternativeScheds = emptyList()
            _ui.update { it.copy(alternatives = emptyList(), alternativeLines = emptyList(), messageIsError = true,
                message = "この案は今のデータ（職員数・期間）と合わないため適用できません。案をもう一度作ってください") }
            logOp("W", "他の案 ${i + 1}: 職員数/期間が今のデータと違うため適用せず")
            return
        }
        // [3.529.0/外部仕様書取り入れ] 次元は合っていても、案を計算した後に盤面/設定が変わっていれば拒否。
        val curSched = currentSchedule
        if (altBoardKey != 0L && curSched != null && (altBoardKey != boardKey(curSched) || altStateKey != stateKey(st))) {
            alternativeScheds = emptyList()
            _ui.update { it.copy(alternatives = emptyList(), alternativeLines = emptyList(), messageIsError = true,
                message = "その後に勤務表か設定が変わったため、この案は適用できません。案をもう一度作ってください") }
            logOp("W", "他の案 ${i + 1}: 案の計算後に盤面/設定が変わったため適用せず")
            return
        }
        // 案は盤面まるごと（差分ではない）＝適用後も残りの案へ切り替えられる。pushUndo() が外した一覧を戻し、
        //   指紋を適用後の盤面へ付け替える（この後に手編集が入れば pushUndo でまた外れる）。
        val keptAlts = alternativeScheds
        val keptSummaries = _ui.value.alternatives
        val keptLines = _ui.value.alternativeLines
        pushUndo("他の案 ${i + 1} を適用")
        boardReplaceRev++
        currentSchedule = sch
        resultSchedule = sch
        state = st.withSchedule(sch)
        alternativeScheds = keptAlts
        altBoardKey = boardKey(sch)
        // 表示の盤面は内部と同時に差し替える（再検査が失敗しても画面と次の操作の対象が食い違わない、UI-02）。
        _ui.update { it.copy(alternatives = keptSummaries, alternativeLines = keptLines, alternativeApplied = i, schedule = sch.map { r -> r.toList() },
            messageIsError = false, message = "他の案 ${i + 1} を適用（違反数を再計算中…）") }
        autoSave()
        recheckReplaced(st, sch, "他の案 ${i + 1}")
    }

    /** 差し替えた盤面を数え直して画面へ出す。[label]＝何を適用したか。 */
    private fun recheckReplaced(st: MagiState, sch: Array<IntArray>, label: String) {
        // [3.475.0/論理監査] 再検査は checkJob/checkSeq に乗せる。旧: 独立した launch で順序保証が無く、
        //   案1→案2 と続けて押すと先の案の報告が後から届いて画面と currentSchedule が食い違った。
        val seq = ++checkSeq
        checkJob?.cancel()
        checkJob = viewModelScope.launch {
            // [3.392.0] 盤面は launch の前に既に差し替わっている。ここが例外で落ちると報告だけ届かず
            //   「盤面は変わったのに違反数は前の案のまま」になるので、必ず理由を残す。
            try {
                val rep = withContext(Dispatchers.Default) { UnifiedViolationChecker.check(state ?: st, sch) }
                if (seq != checkSeq) return@launch
                pushReport(state ?: st, sch, rep) { it.copy(messageIsError = false, hasResult = true, relaxedBoard = false, engineRan = true, ranBeforeEdit = false, keptPrevious = false, message = "$label を適用しました: ${reportCountsText(rep.breakdown)}") }
                logOp("I", "$label を適用 必須=${rep.hard} 合計=${rep.total}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logOp("W", "$label の適用後の再チェックに失敗: ${e.javaClass.simpleName}（盤面は適用済み・違反数は古い可能性）")
                _ui.update { it.copy(messageIsError = true, message = "$label を適用しました。違反数の再計算に失敗したため、表示の違反数は未確認です（${failureWords(e, FailureKind.ENGINE)}）。設定タブの「いま診断し直す」で数え直せます") }
            }
        }
    }

    /** 盤面をまるごと差し替える（1 段で元に戻せる）。次元は呼び出し側が今のデータと合わせてから渡す。 */
    internal fun replaceBoard(st: MagiState, sch: Array<IntArray>, label: String) {
        if (!pushUndo(label)) return
        boardReplaceRev++
        agentSeen.add(boardKey(sch) * 31 + stateKey(st))   // 選んだ盤面を代行が動かさない（そろえた日を崩す・「元に戻す」1 回で戻らない）
        currentSchedule = sch
        resultSchedule = sch
        state = st.withSchedule(sch)
        _ui.update { it.copy(schedule = sch.map { r -> r.toList() }, messageIsError = false, message = "$label を適用（違反数を再計算中…）") }
        autoSave()
        recheckReplaced(st, sch, label)
    }

    /** Set a specific shift in a cell (bottom-sheet picker). */
    /**
     * [3.500.2/外部レビュー] 盤面に書けるシフト index か（-1＝未割当は可、それ以外は 0 until shiftCount）。setCell/setCells の共通ガード。
     * 旧: 上限を見ておらず、古い UI イベントからの範囲外 index が自動保存まで通り、再検査で初めて失敗していた。
     */
    private fun rejectUnknownShift(st: MagiState, shift: Int): Boolean {
        if (shift >= -1 && shift < st.shiftCount) return false
        _ui.update { it.copy(messageIsError = true, message = "選んだシフトが今の設定にないため、勤務表は変えていません。もう一度開いて選び直してください") }
        return true
    }

    fun setCell(i: Int, j: Int, shift: Int) {
        val st = state ?: return
        // [監査(未レビュー領域再監査) 実バグ修正] running中は currentSchedule が最適化ジョブの sched0 と
        //   同一の配列参照＝ここで in-place 変更すると、完了時の baseReport(旧盤面基準)と食い違うか、
        //   良化採用時に編集が無言で上書き消失する。ジョブ完了まで編集を拒否する（他の直接変異API=
        //   setCells/applyFixSuggestion も同根のため同じガードを持つ）。
        if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
        val sched = currentSchedule ?: return
        if (i !in sched.indices || j !in sched[i].indices) return
        if (rejectUnknownShift(st, shift)) return
        if (sched[i][j] == shift) return
        val before = sched[i][j]
        pushUndo("セル編集")
        sched[i][j] = shift
        currentSchedule = sched
        state = st.withSchedule(sched).withPinsFollowing(listOf(i to j), shift)
        autoSave()
        _ui.update { it.copy(
            messageIsError = false,
            hasResult = true,
            relaxedBoard = false, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit,   // [3.475.0] 手操作＝「計算済み」ではない
            schedule = sched.map { it.toList() },
            opNotice = OpNotice(++opNoticeSeq, cellChangedMessage(st.staff.getOrNull(i)?.name ?: "$i", st.startDate, j, st.shifts.getOrNull(shift)?.kigou ?: "$shift"),
                undoStack.lastOrNull()?.serial ?: 0L),
        ) }
        logOp("I", OpLogText.cellChangeLine(opNm(i), DayText.short(st.startDate, j), if (before < 0) OpLogText.EMPTY_CELL else opSy(before), opSy(shift)))
        refreshCheck()
    }

    /** [プロ一括編集] 複数セル(i,j)を1シフトへ一括設定。Undoは1回・再チェックも1回（keep-best互換）。 */
    fun setCells(cells: Collection<Pair<Int, Int>>, shift: Int) {
        val st = state ?: return
        if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
        val sched = currentSchedule ?: return
        if (rejectUnknownShift(st, shift)) return
        var changed = 0
        var first = true
        val staffSet = sortedSetOf<Int>(); val daySet = sortedSetOf<Int>()
        for ((i, j) in cells) {
            if (i !in sched.indices || j !in sched[i].indices) continue
            if (sched[i][j] == shift) continue
            if (first) { pushUndo("複数セルの一括編集"); first = false }
            sched[i][j] = shift
            changed++
            staffSet.add(i); daySet.add(j)
        }
        if (changed == 0) return
        currentSchedule = sched
        state = st.withSchedule(sched).withPinsFollowing(cells, shift)
        autoSave()
        _ui.update { it.copy(
            messageIsError = false,
            hasResult = true,
            relaxedBoard = false, engineRan = false, ranBeforeEdit = it.engineRan || it.ranBeforeEdit,   // [3.475.0] 手操作＝「計算済み」ではない
            schedule = sched.map { it.toList() },
        ) }
        val who = when {
            staffSet.size == 1 -> "${st.staff.getOrNull(staffSet.first())?.name ?: "職員${staffSet.first() + 1}"}さん"
            staffSet.size == st.staffCount -> "全員"
            else -> "${staffSet.size}人"
        }
        // 曜日を選んだ一括は飛び飛びの日＝範囲で書くと間の日まで変えたように読めるので日数で言う。
        val days = if (daySet.last() - daySet.first() + 1 == daySet.size) DayText.range(st.startDate, daySet.first(), daySet.last()) else "${daySet.size}日分"
        postOpNotice("$who $days の ${changed}マスを ${st.shifts.getOrNull(shift)?.kigou ?: shift} に一括変更しました")
        logOp("I", OpLogText.cellsChangeLine(changed, opSy(shift)))
        refreshCheck()
    }

    /** [#41] セル (i,j) の手動固定を付ける（いまの値で）／外す。採点は変わらないので検査は回さない。元に戻すで付け外しと値が一緒に戻る。 */
    fun togglePin(i: Int, j: Int) {
        val st = state ?: return
        if (optimizeInFlight()) { _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }; return }
        val sched = currentSchedule ?: return
        if (i !in sched.indices || j !in sched[i].indices) return
        val cur = sched[i][j]
        if (cur !in 0 until st.shiftCount) return
        val on = st.manualPins.none { it.staff == i && it.day == j }
        val label = if (on) "手動固定" else "手動固定を外す"
        pushUndo(label)
        val ns = st.withSchedule(sched).togglePin(i, j, cur)
        val pinHint = if (on) pinRegisterHint(
            canDo = cur in cachedProblem(st).canDoShiftsForStaff(i),
            families = _ui.value.violationCellFamilies[VioKey.cell(i, j)].orEmpty()) else ""
        state = ns
        autoSave()
        _ui.update { it.copy(messageIsError = false, editRev = it.editRev + 1,
            opNotice = OpNotice(++opNoticeSeq, "${opNm(i)}さん ${DayText.short(st.startDate, j)} を" +
                (if (!on) "手動固定を外しました" else if (pinHint.isEmpty()) "手動固定しました（自動では変更しません）" else "手動固定しました。$pinHint"),
                undoStack.lastOrNull()?.serial ?: 0L)).withWishDisplay(ns) }
        logOp("I", "$label: ${opNm(i)} ${j + 1}日 ${opSy(cur)}")
        forbiddenDiagAfterPin(ns, sched)
    }

    /** [3.697.0] 変更の確認を開いた時刻（0＝開いていない）。「改善手を適用」の末尾の「案を見てから N秒」に使う。 */
    internal var chainPreviewOpenedAtMs = 0L

    // [D7撤去] hintReadOnly（読取モードの案内）は読取モード撤去に伴い削除（UI 参照ゼロ）。

    // ---- constraint editing (ws3-5) -------------------------------------------


    // ---- [見直し候補] 月次の修正から「基本ルールの見直し候補」を積む軽量メモ（セッション内のみ・state 非保存） ----
    fun addReviewMemo(text: String) {
        if (text.isBlank()) return
        val t = text.trim()
        _ui.update {
            if (t in it.reviewMemos) it.copy(messageIsError = false, message = "すでに見直し候補にあります（条件タブ＞年間マスター）")
            else it.copy(messageIsError = false, reviewMemos = it.reviewMemos + t, message = "見直し候補に追加しました（条件タブ＞年間マスター・${it.reviewMemos.size + 1}件）")
        }
    }
    fun removeReviewMemo(index: Int) {
        _ui.update { val l = it.reviewMemos; if (index !in l.indices) it else it.copy(reviewMemos = l.filterIndexed { j, _ -> j != index }) }
    }

    // ---- [3.645.0/仕様 5.3] 相談してから決める判断（セッション内のみ・state 非保存。出力も判定も止めない） ----
    fun addConsult(item: ConsultItem) {
        logOp("I", OpLogText.consultKeepLine(item.chain?.label ?: item.subject))
        _ui.update {
            val withId = consultStampStaffId(item, it.staffNames, it.staffIds)
            val stamped = if (withId.staffName != null && withId.rosterKey == 0) withId.copy(rosterKey = rosterKeyOf(it.staffNames)) else withId
            val next = consultAdd(it.consults, stamped)
            if (next == null) it.copy(messageIsError = false, message = CONSULT_DUPLICATE)
            else it.copy(messageIsError = false, consults = next, message = CONSULT_ADDED)
        }
    }
    // 相談は番号でなく項目そのもので指す（描いたあとに一覧が変わっても別の項目を操作しない＝統合仕様 DISP-5）。見つからなければ何もしない。
    /** 相談中⇄保留（どちらも未解決＝違反は減らさない）。 */
    fun toggleConsultHold(item: ConsultItem) {
        _ui.update { val l = it.consults; val k = l.indexOf(item); if (k < 0) it else it.copy(consults = l.mapIndexed { j, c -> if (j == k) c.copy(held = !c.held) else c }) }
    }
    /** 相談の回答を 回答待ち→了承→不可 と切り替える（記録だけ＝勤務表は変えない）。案が変わって無効になっていた回答は回答待ちから数え直す。 */
    fun cycleConsultAnswer(item: ConsultItem) {
        _ui.update { val l = it.consults; val k = l.indexOf(item); if (k < 0) it else it.copy(consults = l.mapIndexed { j, c ->
            if (j == k) c.copy(answer = consultAnswer(c).next()) else c }) }
    }

    /** いま有効な回答（[consultAnswerOf]＝入れ替えの相談は案が変わると回答待ち）。 */
    fun consultAnswer(c: ConsultItem): ConsultAnswer {
        val sched = currentSchedule; val st = state
        return if (sched == null || st == null) c.answer else consultAnswerOf(c, boardKey(sched), stateKey(st))
    }

    fun removeConsult(item: ConsultItem) {
        if (item !in _ui.value.consults) return
        _ui.update { val l = it.consults; val k = l.indexOf(item); if (k < 0) it else it.copy(consults = l.filterIndexed { j, _ -> j != k }) }
        logOp("I", "相談中を済にしました: ${item.subject}")
        postOpNotice("済にしました（${item.subject}）", undoable = false)
    }
    /** [3.696.0] 「相談中」の札から取り消す（済と違い確認した記録にしない。端末報告「相談中を元に戻せない」）。 */
    fun cancelConsult(item: ConsultItem) {
        if (item !in _ui.value.consults) return
        _ui.update { val l = it.consults; val k = l.indexOf(item); if (k < 0) it else it.copy(consults = l.filterIndexed { j, _ -> j != k }) }
        logOp("I", "相談を取り消しました: ${item.subject}")
        postOpNotice("相談を取り消しました（${item.subject}）", undoable = false)
    }

    /** Apply an edited state (constraints changed), then re-run the unified check on the current table. */
    /**
     * [3.328.0/外部レビュー・実行中編集] 意味論を変える編集が最適化の最中に入るのを止める。
     *
     * 個々の編集画面へ `!ui.running` を配るやり方は、これまで何度も取りこぼしてきた
     * （3.161.0＝セル編集・3.127.0＝一括シート）。編集は最終的に必ず
     * [applyStructure] / [applyStructureWithMessage] / [mutateConstraints] のどれかを通るので、
     * **その3つの入口だけ**を塞ぐ。呼び出し元が先にログを出していることがあるので、
     * 取り消したことも記録して読み手が混乱しないようにする。
     */
    /**
     * [3.383.0/ユーザー指示「検証できないと見送った項目をログ強化」] 実行中に別の実行を頼まれて
     * **黙って無視した**ことを記録する。旧: 5つの入口が `if (optimizeInFlight()) return` で無言に落ちており、
     * 書き出したログには**そのボタンを押した痕跡が一切残らなかった**（利用者から見れば「押したのに何も
     * 起きない」、解析する側から見れば「実行が重なったのか単に押していないのか区別できない」）。
     * 兄弟の `structuralEditBlocked`（3.328.0）は同じ状況を既にログしており、こちらが対象漏れだった。
     */
    internal fun runBlockedByInFlight(what: String): Boolean {
        if (!optimizeInFlight()) return false
        reject(MagiArbiter.arbitrate(busyPhase(), MagiEventKind.RunStart, what))
        return true
    }

    /** 断るときの段階。背景の投入直後は `bgGuard` だけが閉じていて段階は Idle＝裁定が素通りするので、背景として断る。 */
    private fun busyPhase(): MagiPhase = currentPhase().takeIf { it.isBusy } ?: MagiPhase.Background

    /**
     * [3.405.0] 盤面セルを編集できない状態なら、理由を出して true を返す。**画面がシートを開く前に
     * 同じ判定を使う**ためのもの（`setCell` 等が使う文言と1文字も違わないよう同じ定数を読む）。
     * 旧: セルはいつでもタップでき、シートは「タップで割当を即変更。」と言い切ってから拒否していた＝
     * **形が約束したことを守れていなかった**。開かなければ約束は嘘にならない。
     */
    fun editBlockedNow(): Boolean {
        if (!optimizeInFlight()) return false
        _ui.update { it.copy(message = busyEditMessage(), messageIsError = true) }
        return true
    }

    internal fun busyEditMessage(): String =
        (MagiArbiter.arbitrate(busyPhase(), MagiEventKind.BoardEdit) as? Arbitration.Reject)?.userMessage ?: ""

    /** `MagiMediator` が弾いたイベントの拒否を、画面側と同じ経路で出す。 */
    internal fun rejectFromMediator(r: Arbitration.Reject) = reject(r)

    /** 裁定の拒否を画面へ出す唯一の場所（`logLine` が空なら記録しない＝旧 editBlockedNow に logOp は無い）。 */
    private fun reject(verdict: Arbitration) {
        val r = verdict as? Arbitration.Reject ?: return
        if (r.logLine.isNotEmpty()) logOp("W", r.logLine)
        _ui.update { it.copy(messageIsError = true, message = r.userMessage) }
    }

    private fun structuralEditBlocked(): Boolean {
        if (!optimizeInFlight()) return false
        reject(MagiArbiter.arbitrate(busyPhase(), MagiEventKind.StructureEdit))
        return true
    }

    internal fun mutateConstraints(newState: MagiState?, notice: String? = null) {
        val ns = newState ?: return
        if (structuralEditBlocked()) return
        val undoable = pushUndo("制約の変更")
        state = ns
        // [3.222.0, 実機バグ修正「回避の並びなどが削除できない」] constraintsEdited が既に true だと
        //   copy が同値でStateFlowがemitせず（3.185.0/3.189.0と同型）、ConstraintsCard/SkillConstraintsCard
        //   を包む key(ui.editRev) が再構成されず一覧が更新されなかった。editRev を必ず増やして
        //   distinct な UiState を emit する（3.185.0のapplyStructureと同一パターン）。
        _ui.update { it.copy(constraintsEdited = true, editRev = it.editRev + 1) }
        notice?.let { postOpNotice(it, undoable) }
        refreshCheck()
        autoSave()
    }

    // ---- ws1 initial setup ----------------------------------------------------

    internal fun ws1(): Ws1View? =
        ws1ViewOf(state, currentSchedule?.firstOrNull()?.size ?: state?.dayCount ?: 0)

    internal fun applyStructure(ns: MagiState, notice: String? = null) {
        if (structuralEditBlocked()) return
        val undoable = pushUndo("設定の変更")
        state = ns
        // [再構成保証] editRev を必ず増やして distinct な UiState を emit（structureEdited 既true時の非emit＋
        //   currentSchedule=null 時の refreshCheck 早期return で編集画面が再構成されない「+/-で数字が変わらない」修正）。
        _ui.update { it.copy(structureEdited = true, editRev = it.editRev + 1) }
        notice?.let { postOpNotice(it, undoable) }
        refreshCheck()
        autoSave()
    }

    /** 制約（cons*）と設定（個人の回数）にまたがる変更を、元に戻す 1 回で入れる。[mutateConstraints] と [applyStructure] を続けて呼ぶと、元に戻すが 2 回要り、通知も最後の 1 件しか残らない。入れたら true。 */
    internal fun applyRuleSet(ns: MagiState, constraints: Boolean, structure: Boolean, notice: String): Boolean {
        if (structuralEditBlocked()) return false
        val undoable = pushUndo("ルールの追加")
        state = ns
        _ui.update { it.copy(constraintsEdited = it.constraintsEdited || constraints, structureEdited = it.structureEdited || structure, editRev = it.editRev + 1) }
        postOpNotice(notice, undoable)
        refreshCheck()
        autoSave()
        return true
    }

    /** 表示だけの変更（shiftColors はエンジンに影響しない＝`StateFingerprint` も読まない）。他の案・改善提案を消さず
     *  検査も回さない。直前の undo が**同じ色の対象**への変更で差が表示色だけなら積み増さない（見本色の試行を1つの「元に戻す」に）。 */
    internal fun applyDisplayOnly(ns: MagiState) {
        val st = state ?: return
        if (ns == st) return
        if (structuralEditBlocked()) return
        val top = undoStack.lastOrNull()
        val sched = currentSchedule
        val key = DisplayOnlyUndo.colorKey(st.shiftColors, ns.shiftColors)
        val continuing = top != null && top.colorKey == key && sched != null &&
            DisplayOnlyUndo.differsOnlyInColors(top.st, top.sched, st, sched)
        if (continuing) { redoStack.clear(); _ui.update { it.copy(canRedo = false) } }
        else pushUndo(DISPLAY_EDIT_LABEL, invalidate = false, colorKey = key)
        state = ns
        _ui.update { it.copy(structureEdited = true, editRev = it.editRev + 1).withShiftColors(ns) }
        autoSave()
    }

    /**
     * 構造変更(ns)を適用し、再チェック後に独自の完了メッセージを表示（コンポーネント別取込・apt全リセット等で使用）。
     * [ドッグフーディング/3.466.0] 兄弟の `applyStructure(ns: MagiState)` は editRev を必ず増やす（3.189.0の
     * 「+/-で数字が変わらない」修正＝`key(ui.editRev)` で包まれた CollapsibleSection 配下は editRev の増分だけが
     * 再構成を確実に伝える）が、この関数だけ取り残されていた。呼出元 `ws1ResetGroupApt`（`AptSection`＝
     * `CountsCard`＝`key(ui.editRev)` 配下）が対象＝同じ穴を踏む。
     */
    internal fun applyStructureWithMessage(ns: MagiState, doneMessage: String) {
        if (structuralEditBlocked()) return
        pushUndo(doneMessage)
        state = ns
        autoSave()
        val sched = currentSchedule?.copy2D()
        if (sched == null) { _ui.update { it.copy(messageIsError = false, structureEdited = true, editRev = it.editRev + 1, message = doneMessage) }; return }
        val seq = ++checkSeq
        checkJob?.cancel()
        _ui.update { it.copy(messageIsError = false, running = true, structureEdited = true, editRev = it.editRev + 1, message = "$doneMessage（問題がないか調べています…）") }
        checkJob = viewModelScope.launch {
            try {
                val r = V6FinalPort.handleCheck(ns, sched)
                if (seq != checkSeq) return@launch
                pushReport(ns, r.schedule, r.report) { it.copy(messageIsError = false, running = optimizeInFlight(), message = "$doneMessage｜${reportCountsText(r.report.breakdown)}") }
            } catch (e: CancellationException) {
                // [3.284.0/外部レビューHigh③] stop() によるキャンセル時の running 固着を解消（refreshCheck と同型）。
                if (seq == checkSeq) _ui.update { it.copy(messageIsError = false, running = optimizeInFlight(), message = "$doneMessage（調べるのを止めました）") }
                throw e
            } catch (e: Throwable) {
                // [3.392.0] refreshCheck と同型。Error でも running を戻す（固着でアプリが読取専用になるため）。
                if (seq == checkSeq) _ui.update { it.copy(messageIsError = true, running = optimizeInFlight(), message = "$doneMessage（問題がないか調べられませんでした: ${failureWords(e, FailureKind.ENGINE)}。設定タブの「いま診断し直す」で調べ直せます）") }
            }
        }
    }

    /**
     * [ワンタップ修正] 設定の見直しカードの1ボタンで、該当する設定ミスをその場で直す。
     * 画面遷移・スクロール・行探し不要。applyStructure 経由なので Undo 可・自動再診断・自動保存される。
     */
    /**
     * [壁になっている禁止の並びを緩める] ForbiddenDiag が「崩せない」と判定した禁止連続(c3n)ルールを、
     * その場で削除する。制約画面まで行って該当行を探す必要をなくすための導線。
     *
     * データを変えるのは**利用者の明示操作**（HF77 に抵触しない）。`applyStructure` 経由なので
     * Undo 可・自動再診断・自動保存される。同じ並びが重複登録されている場合は全件まとめて消す
     * （1件だけ残ると壁が解消しないため。cons3n の重複は既知＝設定ミス診断でも指摘される）。
     *
     * キーは `Problem.resolveC3` と同じ意味論（**最初の空白まで**を本体とする）で作る。
     * `SettingFixAction.DELETE_DUP_SEQ` の空白除去とは意味が違うので流用しない。
     */
    /**
     * [目標の検算] シフトごとの「適切回数(apt)の合計 vs それを受け止められる上限」。
     *
     * `V6SanityPort.aptBalances` をそのまま返す＝設定ミス診断（検査6-C）と**同じ単一ソース**。
     * 盤面を参照しないので、勤務表を作る前（未計算）でも目標を触るたびに正しい値が出る
     * （`settingIssues` は `refreshCheck` 経由＝盤面が無いと更新されないため、設定中は届かない）。
     */
    fun relaxForbiddenRule(seqLabel: String) {
        if (optimizeInFlight()) { _ui.update { it.copy(messageIsError = true, message = "${busyWhat()}の実行中は設定を変更できません。終わってからもう一度お試しください") }; return }
        val s = state ?: return
        val remain = s.cons3n.filter { c3SeqKey(it.pattern) != seqLabel }
        val removed = s.cons3n.size - remain.size
        if (removed == 0) {
            _ui.update { it.copy(messageIsError = true, message = "禁止の並び「$seqLabel」は見つかりませんでした（すでに変更されています）。条件タブ＞年間マスター＞⑤ 並び・期間の制約で確かめてください") }
            return
        }
        logOp("I", "禁止の並びを削除: $seqLabel（${removed}件）")
        agentDecisionApproved()
        applyStructureWithMessage(s.copy(cons3n = remain), "禁止の並び「$seqLabel」を削除しました（${removed}件・元に戻せます）")
    }

    fun applySettingFix(issue: SettingIssue) {
        val s = state ?: return
        val ns = SettingFixLogic.apply(s, issue)
        if (ns != null) {
            logOp("I", "設定ミスの修正を適用: ${issue.action} @ ${issue.where}")
            agentDecisionApproved()
            applyStructure(ns)
        } else if (SettingFixLogic.wishAlreadyRemoved(s, issue)) {
            _ui.update { it.copy(messageIsError = false, message = SettingFixLogic.WISH_ALREADY_REMOVED_MESSAGE) }
        } else if (SettingFixLogic.wishChanged(s, issue)) {
            _ui.update { it.copy(messageIsError = true, message = SettingFixLogic.WISH_CHANGED_MESSAGE) }
        } else if (SettingFixLogic.wishDiagnosisStale(s, issue)) {
            _ui.update { it.copy(messageIsError = true, message = SettingFixLogic.WISH_STALE_MESSAGE) }
        } else if (issue.action == SettingFixAction.DELETE_DUP_SEQ) {
            // 診断からタップまでに行が変わっていたときは黙って何も起きないより、戻すものが無いことを伝える。
            _ui.update { it.copy(messageIsError = true, message = "${issue.where} の重複は見つかりませんでした（すでに変更されています）。条件タブ＞年間マスター＞⑤ 並び・期間の制約で確かめてください") }
        }
    }

    /**
     * [3.480.0 ホームAIリデザイン] 「担当外の希望」を一括クリア。SettingIssuesCard の一括ボタン用。
     * [IssueKind.WISH かつ REMOVE_WISH] の行だけを対象にする（他種別は行ごとにデータの形が違い一括の
     * 意味が薄いため対象外＝ユーザー提示案の「担当外の希望を一括クリア」という限定範囲に忠実）。
     * applySettingFix を件数ぶん繰り返し呼ぶと undo が件数ぶん積み・再検査(refreshCheck)も件数ぶん
     * 走ってしまうため、1回の state 差し替え・1回の undo・1回の再検査へまとめる。
     */
    fun clearOutOfScopeWishes() {
        val s = state ?: return
        // [3.502.0/バックログ#9(d)] 対象はいまの設定で担当できないシフトへの希望（Problem.canDo＝wishOutOfScopeCount と同じ判定）。
        //   旧: 非同期の診断(settingIssues)に残るキーを消していた＝設定変更直後は古い診断で、いまは担当可能な希望まで消し得た。
        val p = cachedProblem(s)
        val keys = s.wishes.entries.filter { (key, k) ->
            val i = key.substringBefore(",").toIntOrNull() ?: return@filter false
            i in 0 until p.S && k in 0 until p.K && !p.canDo(i, k)
        }.map { it.key }.toSet()
        if (keys.isEmpty()) return
        logOp("I", "担当外の希望を一括クリア: ${keys.size}件")
        agentDecisionApproved()
        applyStructure(s.copy(wishes = s.wishes - keys), notice = "担当外の希望を${keys.size}件クリアしました")
    }

    /** 直し方の適用が盤面を差し替える入口（state/currentSchedule の書き込みは本体だけ）。 */
    internal fun commitFixBoard(st: MagiState, applied: Array<IntArray>) { currentSchedule = applied; state = st.withSchedule(applied) }

    /** [3.475.0/論理監査] 改善提案を計算した盤面/設定の指紋（適用時に照合する。0=未計算）。 */
    internal var fixBoardKey = 0L
    internal var fixStateKey = 0L
    internal var fixSearchKey = ""

    /** 並びの条件のいちばん長い窓（希望の前日の禁止は 2 日）。月の境目の注記に使う。 */
    internal fun maxPatternLen(st: MagiState): Int =
        (listOf(st.cons3, st.cons3n, st.cons3m, st.cons3mn).flatten().maxOfOrNull { it.pattern.size } ?: 0)
            .coerceAtLeast(if (st.cons3w.isNotEmpty()) 2 else 0)

    internal fun applyStructure(r: Ws1Result) {
        if (structuralEditBlocked()) return
        pushUndo("条件タブの変更")
        state = r.state
        // [review 4b] Ws1Result の schedule を防御コピーして取り込む。Undo は pushUndo() の
        // 事前クローンで保護されるが、currentSchedule を以降 in-place 編集する経路があるため、
        // 全 schedule 取り込み口を copy2D() で統一して別名共有を断つ。
        currentSchedule = r.schedule.copy2D()
        _ui.update { it.copy(structureEdited = true, editRev = it.editRev + 1) }
        refreshCheck()
        autoSave()
    }

    /** Ws1Result(状態+勤務表)を適用し、再チェック後に独自メッセージを表示（スタッフ新規追加など行数変化を伴う取込）。 */
    internal fun applyStructureWithMessage(r: Ws1Result, doneMessage: String) {
        // [3.404.0] 3.328.0 は「編集は必ずこの4入口を通るのでその4つだけを塞ぐ」としたが、**ここだけ
        //   ガードが無かった**。通るのは apt全リセットと職員一覧CSV取込で、後者は `currentSchedule` ごと
        //   差し替えるため、最適化中に到達すると 3.161.0 の「別名共有で編集が消える」クラスに触れる。
        if (structuralEditBlocked()) return
        pushUndo(doneMessage)
        state = r.state
        val sched = r.schedule.copy2D()
        currentSchedule = sched
        autoSave()
        val seq = ++checkSeq
        checkJob?.cancel()
        // [ドッグフーディング/3.466.0] 兄弟の `applyStructure(r: Ws1Result)` と同じく editRev を増やす（理由は
        //   上の (ns: MagiState) 版のコメント参照）。
        _ui.update { it.copy(messageIsError = false, running = true, structureEdited = true, editRev = it.editRev + 1, message = "$doneMessage（問題がないか調べています…）") }
        checkJob = viewModelScope.launch {
            try {
                val rep = V6FinalPort.handleCheck(r.state, sched)
                if (seq != checkSeq) return@launch
                pushReport(r.state, rep.schedule, rep.report) { it.copy(messageIsError = false, running = optimizeInFlight(), message = "$doneMessage｜${reportCountsText(rep.report.breakdown)}") }
            } catch (e: CancellationException) {
                // [3.284.0/外部レビューHigh③] stop() によるキャンセル時の running 固着を解消（refreshCheck と同型）。
                if (seq == checkSeq) _ui.update { it.copy(messageIsError = false, running = optimizeInFlight(), message = "$doneMessage（調べるのを止めました）") }
                throw e
            } catch (e: Throwable) {
                // [3.392.0] refreshCheck と同型。Error でも running を戻す（固着でアプリが読取専用になるため）。
                if (seq == checkSeq) _ui.update { it.copy(messageIsError = true, running = optimizeInFlight(), message = "$doneMessage（問題がないか調べられませんでした: ${failureWords(e, FailureKind.ENGINE)}。設定タブの「いま診断し直す」で調べ直せます）") }
            }
        }
    }

    /** [窓ハイライト③] セル(i,j)の違反が c1/c3/c3m のとき、その違反が指す窓/連の範囲(開始日..終了日)を返す。
     *  c1=最初に不足している窓 / c3・c3m=複数シフト窓なら未完成パターンの窓、単一シフト連なら連の実範囲。
     *  該当なし・他族は null（読み取り専用・表示のみ）。 */
    fun violationRange(i: Int, j: Int): Pair<Int, Int>? {
        val st = state ?: return null
        val sched = currentSchedule ?: return null
        val cls = _ui.value.violationCells["$i,$j"] ?: return null
        val p = com.magi.app.v6.cachedProblem(st)
        if (i !in 0 until p.S || j !in 0 until p.T) return null
        when (cls) {
            // 禁止の並びは一致した並びの全日、希望の前日の禁止は前日と希望の翌日（巡回と同じ関連セル）。
            "vio-c3n" -> forbiddenRunAt(p, sched, i, j, p.cons3n)?.let { (seq, j0) -> return j0 to (j0 + seq.size - 1) }
            "vio-c3w" -> return j to minOf(j + 1, p.T - 1)
            "vio-c1" -> for (c in p.cons1) {
                if (!p.c1Applies(i, c.shiftIdx) || j + c.day1 > p.T) continue
                var z = 0
                for (l in 0 until c.day1) if (sched[i][j + l] == c.shiftIdx) z++
                if (z < c.day2) return j to (j + c.day1 - 1)
            }
            "vio-c3", "vio-c3m" -> brokenWantAt(p, sched[i], j, if (cls == "vio-c3") p.cons3 else p.cons3m)?.let { (_, end) -> return j to end }
        }
        return null
    }

    /** 反映前の確認待ちの取込（結果と、作った時点の設定・盤面の指紋。[image]＝画像からの取込）。ui.csvImportPrompt と同時に立て外す。保存しない。 */
    internal class CsvImportPending(val parsed: CsvParsed, val stateKey: Long, val boardKey: Long, val image: ImageImport? = null)
    internal var csvImportPending: CsvImportPending? = null

    /** CSV 取込の盤面の差し替え（state/currentSchedule/resultSchedule の書き込みは本体だけ）。取込で値が変わったセルの手動固定は
     *  取り込んだ値へ追従させる（手の編集 setCell と同じ規約、同じ undo 段）。追従した固定の数を返す。 */
    internal fun commitCsvBoard(st: MagiState, sched: Array<IntArray>, res: ScheduleRunResult): Int {
        boardReplaceRev++
        currentSchedule = res.schedule.copy2D()
        autoSave()
        resultSchedule = res.schedule.copy2D()
        val (followed, pinsMoved) = st.withPinsFollowingBoard(sched, res.schedule)
        state = followed.withSchedule(res.schedule)
        return pinsMoved
    }

    /** [3.592.0] importCsv・下書きづくり・そろえて組み直すの中止や失敗のとき、pushUndo直後の状態(st/sched)へ戻す。pushUndoが積んだ段も外し、消えたやり直しの段を戻す。
     *  [ui0] は pushUndo の前の画面状態＝pushUndo・beginBoardJob と開始時の書き込みが外した表示（完了要約・終わり方・原因・直し方・代行の記録・結果の旗）も戻す。
     *  置き換え前の勤務表のカードは、控え（[preDraft]）が残っているときだけ（取込は、入れ終えてから控えを捨てる）。 */
    internal fun rollbackBoardCommit(st: MagiState, sched: Array<IntArray>, result: Array<IntArray>?, ui0: UiState) {
        currentSchedule = sched
        state = st
        resultSchedule = result
        // 外した段の盤面へ戻る＝元に戻すと同じく、その段に退避した「他の案」も戻す。
        val own = undoStack.removeLastOrNull(); val alts = own?.alts
        pushLoss?.takeIf { it.serial == own?.serial }?.let { undoStack.addAll(0, it.oldest); redoStack.clear(); redoStack.addAll(it.redo) }
        pushLoss = null
        restoreAlts(alts)
        _ui.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty(), alternatives = alts?.summaries ?: emptyList(), alternativeLines = alts?.lines ?: emptyList(), alternativesWorse = alts?.worse ?: emptyList(), alternativeApplied = alts?.applied ?: -1,
            hasResult = ui0.hasResult, engineRan = ui0.engineRan, ranBeforeEdit = ui0.ranBeforeEdit, relaxedBoard = ui0.relaxedBoard, runSummary = ui0.runSummary, runDelta = ui0.runDelta, fixSuggestions = ui0.fixSuggestions, fixTiers = ui0.fixTiers,
            fixSearched = ui0.fixSearched, fixFocusName = ui0.fixFocusName, fixDoneKey = ui0.fixDoneKey, fixFailedKey = ui0.fixFailedKey, stalledHardFamilies = ui0.stalledHardFamilies,
            stopSummary = ui0.stopSummary, boundSummary = ui0.boundSummary, hardCauses = ui0.hardCauses, wishAdvice = ui0.wishAdvice, agentRecord = ui0.agentRecord, preDraftNotice = ui0.preDraftNotice.takeIf { preDraft != null }) }
        autoSave()
    }

    /**
     * 画面へ1行の返事を出す（Snackbar）。ファイルの読み書きのように **ViewModel の外で完結する操作**が
     * 結果を返すための入口。`level` は操作ログの水準（既定 I。失敗は W）。
     * [3.400.0] 旧: ファイル入出力7経路は成功も失敗も画面にもログにも何も出さず、
     *   「保存」を押しても画面が1ミリも変わらなかった（0バイトのファイルだけ残る事故も起こりうる）。
     */
    fun notify(text: String, level: String = "I") {
        logOp(level, text)
        _ui.update { it.copy(message = text, messageIsError = level == "W") }
    }

    /**
     * ファイル書き込みの結果を1行で返す。**成功も必ず返す**のが肝で、旧実装は成功時も無反応だったため
     * 「保存できたのか」を画面で確かめる手段が無かった。
     */
    fun notifySave(result: Result<*>, what: String) {
        result.fold(
            onSuccess = {
                notify("${what}を保存しました")
                // [3.643.0] 勤務表 CSV は「この内容を保存した」事実をホームに残す（内容が変われば消える＝配布の判断の材料）。
                if (what == "勤務表CSV") {
                    csvMark.noteSaved(state, currentSchedule)
                    _ui.update { it.copy(csvSavedAt = java.time.LocalTime.now().toString().take(5)) }
                }
            },
            onFailure = { e ->
                // [UX監査 中7] 画面には利用者の言葉だけを出し、例外の種類と文は記録（ログ）へ残す。
                logOp("W", "${what}の保存に失敗: ${e.javaClass.name}: ${e.message ?: ""}")
                notify("${what}を保存できませんでした（${ioReason(e, saving = true)}）。もう一度お試しください", "W")
            },
        )
    }

    /** ファイル読み込みの失敗を1行で返す（成功時は呼ばない＝読み込めた事実は中身の表示が示す）。 */
    fun notifyOpenFailure(result: Result<*>, what: String) {
        val e = result.exceptionOrNull()
        logOp("W", "${what}の読込に失敗: ${e?.javaClass?.name ?: "例外なし"}: ${e?.message ?: ""}")
        notify("${what}を開けませんでした（${ioReason(e, saving = false)}）。ファイルを確認して、もう一度お試しください", "W")
    }

    /** ファイル入出力の失敗を利用者の言葉へ（[failureWords]。詳しい原因は [notifySave]・[notifyOpenFailure] が logOp へ流す）。 */
    private fun ioReason(e: Throwable?, saving: Boolean): String = failureWords(e, if (saving) FailureKind.SAVE else FailureKind.LOAD)

    /**
     * 直近メッセージを消す。`shown` を渡すと**それがまだ表示中のときだけ**消す（compare-and-clear）。
     * Snackbar を出し終えたあとに素で消すと、その間に届いた新しいメッセージまで消してしまうため。
     */
    fun clearMessage(shown: String? = null) {
        _ui.update { if (shown == null || it.message == shown) it.copy(message = null, messageIsError = false) else it }
    }

    /**
     * makeUi の重い解析4パスの出力を束ねる不変ホルダ。純関数の出力のみを保持するため、
     * どのスレッドで生成しても安全（背景スレッドで作りメインへ受け渡せる）。
     */
    internal data class Analysis(
        val v6: V6PortReport,
        val sanity: V6SanityReport,
        val coverageDiag: CoverageDiagnosis?,
        val forbiddenDiag: ForbiddenRunDiagnosis?,
        val v6Logs: List<String>,
        val rawDiagLogs: List<String>,
    )

    /** 画面へ出した後に裏で求めた深い診断の控え。盤面と設定の鍵が同じ間だけ使う（[pushReport]）。 */
    internal data class DeepDiag(
        val board: Long,
        val settings: Long,
        val walls: ForbiddenRunDiagnosis? = null,
        val surplus: CoverageDiagnosis? = null,
    )
    /** 読み書きは main だけ。 */
    internal var deepDiag: DeepDiag? = null
    /** 深い診断は 1 つずつ求める＝設定を続けて直しても、数秒の探索を重ねない。 */
    internal val deepDiagLock = kotlinx.coroutines.sync.Mutex()

    /** 診断の全文を退避する（rawDiagLogs・lastDiagSerial・lastRunDiag* の書き込みは本体だけ）。[runLabel] はエンジン実行の印。 */
    internal fun commitDiag(rawLogs: List<String>, runLabel: String?) {
        rawDiagLogs = rawLogs
        lastDiagSerial = activeRunSerial
        if (runLabel != null) {
            lastRunDiagLogs = rawLogs
            lastRunDiagLabel = runLabel
            lastRunDiagAtMs = System.currentTimeMillis()
            lastRunDiagSerial = activeRunSerial
        }
    }

    internal fun makeUi(st: MagiState, schedule: Array<IntArray>, report: ViolationReport, analysis: Analysis, base: UiState): UiState {
        val groupSymbols = st.staff.map { staff -> st.groups.getOrNull(staff.groupIdx)?.kigou ?: "" }
        val v6 = analysis.v6
        val sanity = analysis.sanity
        val coverageDiag = analysis.coverageDiag
        val v6Logs = analysis.v6Logs
        // [3.324.0] 研磨診断は観測した盤面のものか（盤面が変わっていれば出さない）。
        // [3.327.0] 盤面**と**制約の両方が観測時と一致するときだけ診断を出す。
        val diagFresh = lastDiagBoardKey != 0L && lastDiagBoardKey == boardKey(schedule) &&
            lastDiagStateKey == stateKey(st)
        val mappedDiag = report.logs.map { "[${it.level}] ${it.tag}: ${it.message}" }
        // rawDiagLogs は pushReport がメインスレッドで設定済み（背景スレッドからは書かない＝レース回避）。
        // 満足度(0-100): 初期からの違反削減率。HARD未解決の間は上限を抑える。
        val initTotal = (base.initHard + base.initSoft).coerceAtLeast(1L)
        val ratio = (1.0 - report.total.toDouble() / initTotal).coerceIn(0.0, 1.0)
        val sat = if (report.hard > 0) (ratio * 55).toInt() else (40 + (ratio * 60).toInt()).coerceIn(0, 100)
        // [backlog#1] この検査対象が結果(ws6)そのものか（＝report が結果専用マップの最新値か）。
        val built = base.copy(
            staff = st.staffCount,
            days = st.dayCount,
            shifts = st.shiftCount,
            groups = st.groupCount,
            use2 = st.use2Patterns,
            bestHard = report.hard.toLong(),
            bestSoft = report.soft.toLong(),
            totalViolations = report.total,
            weightedScore = report.weightedScore,
            breakdown = emptyBreakdown + report.breakdown,
            checkRev = base.checkRev + 1,
            stateKey = stateKey(st),
            violationCells = report.violations,
            needViolations = report.needViolations,
            countViolations = report.countViolations,
            violationCellFamilies = report.cellFamilies,
            countFamilies = report.countFamilies,
            needFamilies = report.needFamilies,
            distLocations = report.distLocations,
            c1Shortages = c1Shortages(cachedProblem(st), schedule),
            zeroCapCells = zeroCapCells(cachedProblem(st), schedule),
            hardWishConflict = if (report.hard <= 0) 0 else runCatching {
                com.magi.app.v6.V6SanityPort.wishConflictHardShare(
                    com.magi.app.v6.V6SanityPort.wishConflictHard(cachedProblem(st), schedule), report.breakdown, report.hard)
            }.getOrDefault(0),
            zeroAllowCells = zeroAllowCells(cachedProblem(st), schedule),
            logs = v6Logs + compressDiagLogs(mappedDiag),
            staffNames = st.staff.map { it.name },
            staffIds = st.staff.map { it.id },
            // 相談の氏名・位置を名簿に合わせる（ID で引く。ID の無い相談は改名だけ追従＝3.651.0）。元に戻す・やり直すも同じ経路を通る。
            consults = followRenameInConsults(base.consults, base.staffNames, st.staff.map { it.name }, st.staff.map { it.id }),
            staffGroupSymbols = groupSymbols.map { toHankakuKigou(it) },
            shiftSymbols = st.shifts.map { toHankakuKigou(it.kigou) },
            schedule = schedule.map { it.toList() },
            v6 = v6,
            satisfaction = sat,
            // 研磨の限界: 必須は解決済みだが微調整が残る → 手修正の検討を促す
            polishExhausted = report.hard == 0 && report.total > 0,
            // 解決したらガチャ助言は消す
            copilotHint = if (report.hard == 0) null else base.copilotHint,
            // 担当外など実現不能な希望（Web版の担当外希望警告に相当）
            impossibleWishCount = sanity.impossibleWishes.size,
            // 人員不足(covU)の原因診断（充足不可/充足可能の切り分け）。不足が無ければ null。
            coverageDiag = coverageDiag,
            // [3.280.0] 禁止連続(c3n)の「なぜ崩せないか」診断。c3n=0 なら null。
            forbiddenDiag = analysis.forbiddenDiag,
            // [3.322.0] c1 頭打ちの構造化診断。再計算できない（研磨中の却下記録が唯一の根拠）ので
            //   ViewModel が保持し、いま c1 が残っているときだけ見せる（解消済みなら黙る）。
            // [3.324.0/外部レビュー] 診断は観測した盤面のものだけ出す。盤面が変わっていれば黙る
            //   （手編集・元に戻す・読込・初期解生成など、あらゆる変更で自動的に外れる）。
            c1Plateau = if (diagFresh) lastC1Plateau?.takeIf { (report.breakdown["c1"] ?: 0) > 0 } else null,
            observedPinBlockedAttempts = if (diagFresh) lastObservedPinAttempts else 0,
            // [3.326.0] 緩和の対象候補。どのピンが何回止めたかを名前つきで渡す（多い順）。
            pinTargets = if (!diagFresh) emptyList() else {
                val pr = cachedProblem(st)
                lastPinBlocks?.byTarget()?.mapNotNull { (i, k, n) ->
                    val lo = pr.rangeLo.getOrNull(i)?.getOrNull(k) ?: return@mapNotNull null
                    val hi = pr.rangeHi.getOrNull(i)?.getOrNull(k) ?: return@mapNotNull null
                    // [3.327.0/外部レビュー High2] **いま固定されているものだけ**出す。緩めたあと
                    //   (lo != hi) も「N回に固定」と表示し続けるのは事実に反する。
                    if (lo == Int.MIN_VALUE || hi == Int.MAX_VALUE || lo != hi) return@mapNotNull null
                    PinTargetView(
                        staff = i, shift = k,
                        staffName = st.staff.getOrNull(i)?.name ?: "#$i",
                        shiftKigou = st.shifts.getOrNull(k)?.kigou ?: "$k",
                        pinnedCount = lo, attempts = n,
                    )
                } ?: emptyList()
            },
            settingIssues = sanity.guidance,
            startDate = st.startDate,
        ).withShiftColors(st).withWishDisplay(st)
        return built
    }

    private data class LoadedProblem(
        val state: MagiState,
        val schedule: Array<IntArray>,
        val report: ViolationReport,
    )
}

private fun Int.floorMod(m: Int): Int = ((this % m) + m) % m

/** 完了カードの前後比較 2 行（変更量／族別の改善・悪化）。 */
private fun runSummaryOf(s: com.magi.app.v6.ChangeSummary): String = s.line() + "\n" + s.familyLine(unit = ::unitOf, label = { breakdownLabels[it] ?: it })

/** [S6] 確定の照合に使う試算時の文脈（§6 の 1）。 */
internal class RelaxToken(val stateKey: Long, val boardKey: Long, val result: RelaxTrial.Result)

/** [S5] 試算 1 行の表示状態（`MagiViewModel.wishTrialFor`）。 */
internal sealed interface WishTrialView {
    data object None : WishTrialView
    data object Busy : WishTrialView
    /** 盤面か希望が試算時から変わった（結果は消さずに隠す）。 */
    data object Stale : WishTrialView
    data class Ready(val outcome: WishTrial.Outcome, val token: WishTrialToken) : WishTrialView
}

/** [S5] 確定の照合に使う試算時の文脈（§6 の 3）。`result`＝null は試算できなかった行（確定できない）。 */
internal class WishTrialToken(
    val state: MagiState, val boardKey: Long,
    val staff: Int, val day: Int, val shift: Int,
    val result: WishTrial.Result?,
)
