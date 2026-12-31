package com.magi.app.ui

import com.magi.app.v6.CoverageDiagnosis
import com.magi.app.v6.ForbiddenRunDiagnosis
import com.magi.app.v6.C1PlateauDiagnosis
import com.magi.app.v6.MirrorKeys
import com.magi.app.v6.ObjectiveMethod
import com.magi.app.v6.V6Algorithm
import com.magi.app.v6.V6PortReport

// [リファクタ Phase3] UI 状態モデルを MagiViewModel.kt から分離（同一パッケージ・挙動不変）。
internal val emptyBreakdown: Map<String, Int> = MirrorKeys.all.associateWith { 0 }

/** [3.529.0/外部仕様書取り入れ] 自動保存の状態。旧: SaveGate の世代ゲート自体は既にあったが、結果は
 *  ログ(logOp)にしか出ておらず、UIから今の保存状態を読み取れなかった。 */
enum class SaveState { Dirty, Saving, Saved, Failed }

/** 保存の失敗を知らせるダイアログ（FIRST＝成功から失敗に変わった、AGAIN＝失敗中のやり直しも失敗した）。 */
enum class SaveFailDialog { FIRST, AGAIN }

data class UiState(
    val loaded: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,        // [Web反映] 手動修正ループ用の「やり直し」
    val staff: Int = 0,
    val days: Int = 0,
    val shifts: Int = 0,
    val groups: Int = 0,
    val use2: Boolean = false,
    val initHard: Long = 0,
    val initSoft: Long = 0,
    /** 進捗の基準を取った盤面の族ごとの件数（進捗行の「開始」を単位つきで言う）。空＝基準なし。 */
    val initBreakdown: Map<String, Int> = emptyMap(),
    /** 実行中の**表示**。可否の判定には使わない（[MagiViewModel.optimizeInFlight] が唯一の根拠）。 */
    val running: Boolean = false,
    // [3.568.0/外部レビュー] 画面消灯防止の可否。旧: 画面が `running` を見ていたが、これは背景実行・
    //   読み込み・違反チェックでも真＝仕様（screen_spec §「前景最適化中」）より広く点けっぱなしにしていた。
    val keepScreenOn: Boolean = false,
    val hasResult: Boolean = false,
    /**
     * [3.475.0/論理監査] エンジン（最適化/仕上げ/下書き/背景）が**この盤面に対して一度でも走ったか**。
     * [hasResult] は手編集・取込でも true になる「盤面がある」旗なので、今月タブの「計算済み／計算後に
     * 残っている項目」の判定には使えない（手編集だけで「計算後」と語っていた）。読込・取込で false に戻す。
     */
    val engineRan: Boolean = false,
    /** 直前の作成で前の勤務表のほうが良く、前のままにした（作成の札とお知らせの言い方を変える）。 */
    val keptPrevious: Boolean = false,
    /** 自動作成のあとに手で変えたか（engineRan が手操作で false に戻った盤面）。上部の「手で変更あり」だけが読む。state 非保存。 */
    val ranBeforeEdit: Boolean = false,
    /** いまの盤面が S6（設定を緩めて手順を当てる）の結果か。今月タブの注記だけが読む。engineRan を書く箇所で false に戻す。 */
    val relaxedBoard: Boolean = false,
    /**
     * [3.502.0/バックログ#10] 表示中の検査結果の世代。makeUi（検査完了・最適化完了など報告の反映）のたびに増える。
     * 「押したあとの再検査が盤面に追いついたか」を schedule の変化でなくこの世代で判定する（schedule は setCell 直後に
     * 変わるが coverageDiag はまだ古い＝そこで候補を再有効化すると連打で covO/covU を同時に作れる）。
     */
    val checkRev: Long = 0,
    /** [3.716.0] 検査した設定の状態指紋（`StateFingerprint.of`）。「前回と同じ結果」の照合に使う（C# `StateKey` と同じ）。 */
    val stateKey: Long = 0L,
    val bestHard: Long = 0,
    val bestSoft: Long = 0,
    /** [3.509.4] 直近の最適化の前後比較 1 行（変更人数・セル数・希望充足・個人回数）。完了カードに出す。
     *  盤面が変わる操作（pushUndo）・元に戻す・読込で消す＝別の盤面の比較を完了カードに残さない。 */
    val runSummary: String? = null,
    /** [iOS のヘルスケア「ハイライト」] この作成で必須違反・要調整がいくつからいくつになったか（変化なしは null）。runSummary と同じ寿命。 */
    val runDelta: String? = null,
    val preDraftNotice: String? = null,   // 下書きに置き換える前の勤務表のほうが良い（作成の結果がそれに負けたとき）。盤面が動けば消す
    val totalViolations: Int = 0,
    val weightedScore: Double = 0.0,
    val breakdown: Map<String, Int> = emptyBreakdown,
    val violationCells: Map<String, String> = emptyMap(),
    val needViolations: Map<String, String> = emptyMap(),
    val countViolations: Map<String, String> = emptyMap(),
    // [Set化] セル("i,j")の全違反クラス（重み降順。violationCells は最重1クラス）。タップ全列挙とE7整合に使う。
    val violationCellFamilies: Map<String, List<String>> = emptyMap(),
    // [/code-review] 回数キー("i,k")/被覆キー("k,j")の全違反クラス（重み降順）。cellFamiliesの兄弟。
    //   違反の場所の一覧が重い族に隠れた軽い族の場所を取りこぼさないために使う。
    val countFamilies: Map<String, List<String>> = emptyMap(),
    val needFamilies: Map<String, List<String>> = emptyMap(),
    // [場所表示] fair/weekly の職員単位の偏り箇所。"weekly"->[[i,dev],..] / "fair"->[[i,k,dev],..]（dev降順）。
    //   内訳パネルの場所表示専用（グリッドには出さない）。表示のみ・スコア不変。
    val distLocations: Map<String, List<List<Int>>> = emptyMap(),
    /** 期間の制約の不足区間（[c1Shortages]）。画面の表示専用の印と帯を作る元。 */
    val c1Shortages: List<C1Shortage> = emptyList(),
    /** 個人の上限0のシフトが入っているセル（[zeroCapCells]）。画面の表示専用の印。 */
    val zeroCapCells: Set<String> = emptySet(),
    /** 許容0の超過のセル → 表示クラス（[zeroAllowCells]）。画面の表示専用の印。 */
    val zeroAllowCells: Map<String, String> = emptyMap(),
    val fixSuggestions: List<com.magi.app.v6.FixSuggestion> = emptyList(),  // [改善提案] 違反を減らす1手（変更/交換）
    val fixSearching: Boolean = false,
    /** 直し方の探索を終えた依頼の鍵（`FixFocus.key`、空＝画面全体や未完了）。印・セルのシートが自分の結果か見分ける。 */
    val fixDoneKey: String = "",
    /** 直し方の探索が失敗した依頼の鍵（`FixFocus.key`）。 */
    val fixFailedKey: String = "",
    val fixCancelledKey: String = "",   // 利用者が止めた探索の対象（止めたことを言い、もう一度探せるようにする）
    val fixTiers: FixTierView? = null,   // 見ている問題の案を段に分けたもの（鍵＝依頼の FixFocus.key。別の依頼では使わない）
    val draftStage: Boolean = false,   // 最後のエンジン実行が下書きづくり（手を入れたかは engineRan で見る）
    val draftConfirm: String? = null,   // 下書きで今の勤務表を置き換える前の確認の文（null＝出さない）
    val fixTimedOut: Boolean = false,   // [仕様 §7] 直近の直し方の探索が締切で打ち切られたか（見つからない理由を「時間不足」と言う）
    /** 同じ依頼が続けて案 0 件で終わったときの依頼の鍵（`FixFocus.key`、null＝続いていない）。 */
    val fixEmptyRepeatKey: String? = null,
    /** 前回の作成と同じ設定から同じ盤面が出た（[sameResultVisible] で今の盤面・設定と照合）。 */
    val sameResult: SameResultNote? = null,
    val fixSearched: Boolean = false,   // [思考誘導S0] 盤面全体の1手探索を今の盤面で終えたか（未探索と「探して0件」を分ける）
    val stalledHardFamilies: List<String> = emptyList(),   // [思考誘導S4] 直近の実行で長く改善せず採用盤面にも残った必須族（盤面を変えたら空）
    val stopSummary: com.magi.app.v6.V6FinalPort.StopSummary? = null,   // [3.643.0] 直近の実行がどう終わったか（ホームの説明行）。結果が無効になる操作で null
    val boundSummary: com.magi.app.v6.V6FinalPort.BoundSummary? = null,   // [3.727.72] CP-SAT の下限とギャップ（根拠の一行）。stopSummary と同じく結果が無効になる操作で null
    val hardCauses: List<com.magi.app.v6.HardCauseText.Block> = emptyList(),   // [3.727.78] 必須違反の原因の組（今月タブの札）。stopSummary と同じ寿命
    /** 相談する希望の段（[hardCauses] と一緒に入れ、[hardCauses] が空の間は出さない）。 */
    val wishAdvice: com.magi.app.v6.HardCauseText.WishAdvice? = null,
    val fixFocusName: String = "",                                           // 絞り込み対象スタッフ名（空=全体）
    val logs: List<String> = emptyList(),
    val elapsedMs: Long = 0,
    /** 組み直し（［グループ内の回数をそろえる］・［目安の回数に近づける］、[ResolveKind]）の実行中か。進捗の行・札・状態の 1 行が作成用の語と時間枠を出さないための印（[running] が真の間だけ意味を持つ）。保存しない。 */
    val equalizing: Boolean = false,
    /** [equalizing] が真の間だけ意味を持つ: 実行中の組み直しが［目安の回数に近づける］か。 */
    val aimingTarget: Boolean = false,
    val workers: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8),
    val budgetSec: Int = 300,   // 探索の時間。後処理は POST_RESERVE_SEC を後ろに足す（3.727.90 利用者指示: 既定 60→300）
    val nativeAccel: Boolean = true,           // [Stage4] C++ネイティブ加速（SAチャンク）のユーザートグル
    val nativeParity: Boolean = true,          // [照合トグル] Kotlinパリティ照合。OFF=純ネイティブ(検証/ベンチ用・誤結果の可能性)
    // [3.409.21] adaptiveEscape / portfolioRoleParallelSa は削除（単体 A/B 中立＝機構ごと撤去）
    val searchStrength: SearchStrength = SearchStrength.NORMAL,  // じっくり＝SearchStrength.apply の4フラグON。保存しない
    val aptFairToleranceUnguarded: Boolean = false,  // !AptFairPolish.heavySoftGuard（測定用・既定OFF）。じっくりの容認 6% でだけ効く。保存しない
    val objectiveMethod: ObjectiveMethod = ObjectiveMethod.PRIORITY,  // ObjectiveWeights.method（直す順番）。アプリの既定は優先順位（3.727.40）。保存しない
    val ejectionChain: EjectionChainMode = EjectionChainMode.PIPELINE,  // 玉突きで直す（既定＝見込みのある所だけ、3.656.0）。保存しない
    val ejectionPipelineHardLeg: Boolean = false,  // PolishGate.ejectionPipelineHardLeg。保存しない
    val membraneCellLns: Boolean = true,  // PolishGate.membraneCellLns（膜の細胞 LNS）。保存しない
    val seesawRelink: Boolean = true,  // PolishGate.seesawRelink（シーソーの交換の候補、docs/seesaw.md §6.3）。アプリの既定は ON（3.727.45）。保存しない
    val floorShortStall: Boolean = true,  // PolishGate.floorShortStall。保存しない
    val normalStallFraction: Double = 0.9,  // PolishGate.normalStallFraction（停滞閾値の割合、(0,1)）。保存しない
    val wishConflictFloorMode: com.magi.app.v6.WishFloorMode = com.magi.app.v6.WishFloorMode.OFF,  // PolishGate.wishConflictFloorMode。保存しない
    val ejectionChainScope: EjectionChainScope = EjectionChainScope.BY_KIND,  // 保存しない
    val ejectionChainSeconds: Int = 10,  // PolishGate.ejectionChainMaxMillis / 1000（既定10＝3.659.0）。保存しない
    val softPolish: Boolean = true,   // [既定ON] 仕上げ最適化（品質研磨）。keep-best で悪化しない
    val agentAuto: Boolean = true,    // 作成のあと代行で仕上げる（AX）。保存しない
    val agentRunning: Boolean = false,
    val agentRecord: AgentRecord? = null,
    /** 代行の判定をやり直す合図。閉じている間の作成は、実行中の旗を下ろした時点では編集のガードがまだ閉じていて代行が断られるので、開いたあとに増やす。 */
    val agentCue: Int = 0,
    val v6Algorithm: V6Algorithm = V6Algorithm.AUTO,
    val staffNames: List<String> = emptyList(),
    val staffIds: List<Int> = emptyList(),   // staffNames と同じ並びの職員 ID（相談の対象を ID で引く）
    val staffGroupSymbols: List<String> = emptyList(),
    val shiftSymbols: List<String> = emptyList(),
    val shiftColorHex: List<String> = emptyList(),
    val shiftTextHex: List<String> = emptyList(),
    val violationColorHex: String = "",   // 違反の表示色（空＝テーマのエラー色）。shiftColors["__vio__"] に保存。
    // [見直し候補] セル修正時に「基本ルールの見直し候補にする」で積むメモ（セッション内のみ・state 非保存）。
    val reviewMemos: List<String> = emptyList(),
    val consults: List<ConsultItem> = emptyList(),   // [3.645.0] 相談してから決める判断（セッション内のみ・state 非保存。主カードの行は consultLine）
    val violationSoftColorHex: String = "",   // 要調整(ソフト違反)の表示色（空＝既定の橙）。shiftColors["__vioSoft__"] に保存。
    // [違反色/族別] 族(c1/c3n/…)ごとの個別色。shiftColors["__vioFam_<fam>__"] 由来。未設定族は重大度色へフォールバック。
    val violationFamilyColorHex: Map<String, String> = emptyMap(),
    val schedule: List<List<Int>> = emptyList(),
    val wishes: Map<String, Int> = emptyMap(),   // ws3 希望 "i,j"->shiftIdx（表示融合用）
    val lockedWishKeys: Set<String> = emptySet(),   // [S5] 試算できる希望のキー（実現可能で手動固定でない）
    val manualPins: Set<String> = emptySet(),       // [#41] 手動固定のセル "i,j"
    val extBanned: Map<String, Set<Int>> = emptyMap(), // 拡張希望: セル "i,j" → その日に禁止のシフト index
    /** 拡張希望の登録の結果（画面が成功時だけ閉じ、失敗時は理由を出すため）。 */
    val extWishResult: ExtWishResult? = null,
    val wishSelfConflicts: List<com.magi.app.v6.WishSelfConflict> = emptyList(),   // [S5] 希望どうしの衝突（兄弟の希望を候補に足す）
    val hardWishConflict: Int = 0,                  // 必須のうち希望どうしのぶつかり（計算では消せない）の件数
    val wishTrialRev: Int = 0,                      // [S5] 試算が終わるたびに進む（画面は vm.wishTrialFor で読み直す）
    val wishTrialBusy: String? = null,              // [S5] 試算中の行 "i,j"（null＝なし）
    val restCapRev: Int = 0,                        // 休の上限の試算が進むたびに進む（画面は vm.restCapView で読み直す）
    val restCapBusy: Boolean = false,
    val needTrialRev: Int = 0,                      // 必要人数の試算が進むたびに進む（画面は vm.needTrialView で読み直す）
    val needTrialBusy: Boolean = false,
    val wishConsultRev: Int = 0,                    // 相談する希望の試算が進むたびに進む（画面は vm.wishConsultView で読み直す）
    val wishConsultBusy: Boolean = false,
    val freeFloorRev: Int = 0,                      // 指定シフト以外の日の最少が進むたびに進む（画面は vm.freeFloorView で読み直す）
    val freeFloorBusy: Boolean = false,
    val allHandsRev: Int = 0,                       // 全員がそろう日の試算が進むたびに進む（画面は vm.allHandsView で読み直す）
    val allHandsBusy: Boolean = false,
    val rangeFixRev: Int = 0,                       // 上限超過・下限割れの試算が進むたびに進む（画面は vm.rangeFixView で読み直す）
    val rangeFixBusy: Boolean = false,
    val relaxFlow: RelaxApproval.Flow? = null,    // [S6] 承認フロー R1〜R5（null＝閉じている）
    val relaxRev: Int = 0,                          // [S6] 試算が終わるたびに進む（画面は vm.relaxTrialFor で読み直す）
    val relaxSearching: Boolean = false,            // [S6] 背景で設定の壁を探している
    val wishCancelOutcome: WishCancelOutcome? = null,   // [S5] 直近の「希望を取り消して再作成」の結果（表示は vm.wishCancelOutcomeLine）
    val fixOutcome: FixOutcome? = null,       // [3.643.0] 直近に当てた直し方の結果 1 行（表示は vm.fixOutcomeLine＝盤面が変わったら出さない）
    val csvSavedAt: String? = null,           // [3.643.0] この盤面を勤務表 CSV に保存した時刻 HH:mm（表示は vm.csvSavedLine）
    val monthMovePrompt: MonthMovePlan? = null,   // [3.643.0] 対象の月を移す前の確認（引き継ぐもの・消えるもの）。null＝閉じている
    val appliedFix: AppliedFix? = null,          // [3.669.0] 案の一覧から当てた手の結果（同じ依頼の画面で残る問題へ案内）
    val chainPreview: ChainFixPreview? = null,    // [3.644.0] 複数人の入替を当てる前の一覧（だれの・どの日の・何→何）。null＝閉じている
    val liveSchedule: List<List<Int>> = emptyList(),      // [DefragLiveView] 計算中の最良盤面（実行中のみ）
    val v6: V6PortReport? = null,
    val constraintsEdited: Boolean = false,
    val structureEdited: Boolean = false,
    // [再構成保証] 構造編集(apt/群/シフト等)ごとに単調増加。structureEdited は Boolean で既 true 時に copy が
    //   同値となり StateFlow が emit せず、かつ currentSchedule=null 時は refreshCheck も早期returnするため、
    //   editScope の編集画面が再構成されず「+/-で数字が変わらない」実機バグを
    //   生んでいた。applyStructure が毎回これを増やして必ず distinct な UiState を emit＝確実に再構成させる。
    val editRev: Int = 0,
    /** 印と一文の写し（[DisplaySnapshot]）。検査結果の反映（makeUi）で作り直す。state 非保存。 */
    val display: DisplaySnapshot? = null,
    /** ホームの先頭の直す手が解消する必須違反の名と場所（VM が Default で作る。[TopFixResolved.matches] で鮮度を照合）。state 非保存。 */
    val topFixResolved: TopFixResolved? = null,
    /** 必須違反を減らすすべての案の解消の鍵の和集合（今月タブの 3 点目。VM が Default で作る）。state 非保存。 */
    val fixResolvedUnion: FixResolvedUnion? = null,
    val message: String? = null,
    /** 操作の通知（「元に戻す」付き）。検査の進み具合の [message] とは別のイベント＝再検査で上書きされない。 */
    val opNotice: OpNotice? = null,
    // [3.400.0] 直近メッセージが「失敗・拒否」か。Snackbar の色（errorContainer）と表示時間（長め）を分ける。
    //   **`notify(text, "W")` が唯一の true の書き手**で、`clearMessage` が false へ戻す。素の
    //   `copy(message = …)` は触らない＝既定 false のまま＝旧来どおりの見た目になる（退行しない）。
    val messageIsError: Boolean = false,
    // [判断設計監査 #3] 「データを開く」直前の1世代退避が存在するか（設定タブの復元導線の表示条件）。
    val prevBackupAvailable: Boolean = false,
    // 操作コパイロット: 満足度(0-100) / 研磨の限界 / ガチャ操作の助言
    val satisfaction: Int = 0,
    val polishExhausted: Boolean = false,
    val copilotHint: String? = null,
    val preRunCheck: com.magi.app.v6.PreRunCheck.Summary? = null,   // [つくる前の確認] 非 null の間シートを出す
    val preRunRepeatHint: String? = null,   // 同じ設定で再作成するときの一言（シートの中に出す）
    val csvImportPrompt: List<String>? = null,   // 勤務表CSV（重ね合わせ）を反映する前の確認の行（csvImportPreviewLines）。非 null＝確認待ち
    val csvImportPartial: Boolean = false,   // 上の確認が、引用符が閉じていないCSVの読めた部分だけのとき
    val impossibleWishCount: Int = 0,
    val opLog: List<String> = emptyList(),
    val alternatives: List<String> = emptyList(), // 他の案（採用案以外の候補サマリ）
    val alternativesWorse: List<Boolean> = emptyList(),   // 他の案ごとに、計算した時点の勤務表より悪いか
    val alternativeLines: List<AltLine> = emptyList(),   // 他の案ごとのカードの表示（札・減る・増える、docs/screen_spec.md §01）。alternatives と同じ順・同じ数
    val alternativeApplied: Int = -1,             // いま盤面に適用している他の案の添字（-1=どれでもない）
    val coverageDiag: CoverageDiagnosis? = null,  // 人員不足(covU)/人員過剰(covO)の原因診断（充足不可/充足可能の切り分け・過剰がなぜ動かせないか）
    val forbiddenDiag: ForbiddenRunDiagnosis? = null,  // [3.280.0] 禁止連続(c3n)の「なぜ崩せないか」診断（c3n=0 なら null）
    val c1Plateau: C1PlateauDiagnosis? = null,  // [3.322.0] 窓の要件(c1)がなぜ直せなかったかの構造化診断（直近の最適化の観測。残存なし/未実行なら null）
    // [3.325.0] 直近の最適化で「回数固定(lo==hi)だけが却下の理由だった」**計測済みの候補試行数**。
    //   全手数でも改善予測でもない。**[3.327.0 で範囲を訂正]** 計測しているのは後処理研磨のうち
    //   `V6HotfixPasses` の19パス＋最終LNS 2本（`C1JointLns`/`PersonalBalanceJointLns`）＝**21パス**
    //   （3.350.0 で追加。それまで LNS 2本は却下するだけで数えておらず、real_state で 1,898件が
    //   UI から抜けていた＝配線後は総数 181→1,617）。`EliteIntegration`(4)/`C1TemporalFlow`(1)/
    //   `CombinatorialRepair`(2)/`C1RepairAnalysis`(1) の計8箇所と探索本体(SA/ALNS/LAHC)は計測外。
    //   最大4巡を重複排除せず加算する。0 は「緩めても変わらない」の証明にならない。
    val observedPinBlockedAttempts: Int = 0,
    // [3.326.0] 緩和の対象候補（どのピンが何回止めたか・多い順）。空＝観測なし。
    val pinTargets: List<PinTargetView> = emptyList(),
    val settingIssues: List<com.magi.app.v6.SettingIssue> = emptyList(), // 制約/希望の設定ミスと直し方の誘導
    val startDate: String = "",                   // 期間開始日（カレンダー表示の曜日整列に使用）
    val bgRunning: Boolean = false,               // 閉じている間の作成（Worker）が走っている
    val interruptedRun: Boolean = false,          // 前回の計算がプロセスkill等で中断された
    val interruptedInfo: String? = null,
    val saveState: SaveState = SaveState.Saved,   // [3.529.0] 自動保存の状態（設定タブ表示用）
    val saveFailDialog: SaveFailDialog? = null,   // 保存の失敗を知らせるダイアログ（null＝閉じている）
)

/**
 * [3.326.0] 回数固定(lo==hi)の緩和対象1件。
 * `attempts` は「目的関数が採用を認めた手を、このピンのガードだけが止めた**計測できた回数**」。
 * 手の数ではなく試行の回数で、研磨の巡（最大4）を重複排除せず数えている。
 * **0 件でも緩和が無意味とは限らない** — 緩和は下限割れ(low)の罰も外すため、
 * 「ピン以外の理由で」却下されていた候補が通るようになる経路が別にある（実測で確認済み）。
 */
data class PinTargetView(
    val staff: Int,
    val shift: Int,
    val staffName: String,
    val shiftKigou: String,
    /** 固定されている回数（lo==hi の値）。 */
    val pinnedCount: Int,
    val attempts: Int,
)

/** [S5] 「希望を取り消して再作成」の結果（`docs/s5_wish_trial.md` §9）。`line` は次にやることカードに出す 1 行。 */
/** 拡張希望の登録 1 回の結果。[error]＝null なら保存した。 */
data class ExtWishResult(val serial: Long, val error: String?)

/** 操作の通知。[undoSerial] はその操作が積んだ元に戻すの段（通知から戻すのはこの段が先頭のときだけ）。 */
/** [undoable]＝false は「元に戻す」を付けない結果の通知（元に戻す・やり直す自身の結果など）。 */
data class OpNotice(val id: Long, val text: String, val undoSerial: Long, val undoable: Boolean = true)

/** 希望の表示（希望・試算できる希望・希望どうしの衝突・手動固定）を設定から作り直す。報告の反映と元に戻す/やり直すで共有する。 */
internal fun UiState.withWishDisplay(st: com.magi.app.model.MagiState): UiState = copy(
    wishes = st.wishes,
    manualPins = st.manualPins.mapTo(HashSet()) { VioKey.cell(it.staff, it.day) },
    extBanned = com.magi.app.v6.ExtWishRules.bannedByCell(st),
    lockedWishKeys = com.magi.app.v6.WishTrial.lockedWishKeys(st),
    wishSelfConflicts = com.magi.app.v6.V6SanityPort.wishSelfConflicts(st),
)

/** 表示色（shiftColors 由来）の UI 項目。makeUi と [MagiViewModel.applyDisplayOnly]（検査を回さない）の単一ソース。 */
internal fun UiState.withShiftColors(st: com.magi.app.model.MagiState): UiState = copy(
    shiftColorHex = st.shifts.mapIndexed { i, sh -> com.magi.app.v6.ShiftAppearance.resolveShiftColor(st.shiftColors[sh.kigou], i) },
    shiftTextHex = st.shifts.mapIndexed { i, sh -> com.magi.app.v6.ShiftAppearance.pickTextColor(com.magi.app.v6.ShiftAppearance.resolveShiftColor(st.shiftColors[sh.kigou], i)) },
    violationColorHex = st.shiftColors["__vio__"] ?: "",
    violationSoftColorHex = st.shiftColors["__vioSoft__"] ?: "",
    violationFamilyColorHex = st.shiftColors.entries
        .filter { it.key.startsWith("__vioFam_") && it.key.endsWith("__") }
        .associate { it.key.removePrefix("__vioFam_").removeSuffix("__") to it.value },
)

/** 検査の結果（[checked] で作った UiState）を反映するとき、検査の間に変わった手動固定・表示色は今の設定 [now] のものを残す。
 *  この 2 つは採点に効かないので検査を回し直さない（`togglePin`・`applyDisplayOnly`）＝古い検査が画面から巻き戻さないように。
 *  ほかの差がある変更は検査の世代（checkSeq）で古い結果ごと捨てられるので触らない。 */
internal fun UiState.keepDisplayOf(checked: com.magi.app.model.MagiState, now: com.magi.app.model.MagiState?): UiState =
    if (now == null || now === checked || !DisplayOnlyUndo.differsOnlyInPinsOrColors(checked, now)) this
    else withShiftColors(now).withWishDisplay(now)

/** [3.643.0] 直し方を当てた結果の 1 行（文は FixOutcomeText）。 */
data class FixOutcome(val line: String)

/** 案の一覧から確認して当てた手（[focusKey] の依頼の画面へ「変更を反映しました」を返す。[after] と今の盤面が違えば出さない）。 */
data class AppliedFix(val focusKey: String, val label: String, val ops: List<com.magi.app.v6.FixCell>, val before: List<List<Int>>, val after: List<List<Int>>, val target: FixTarget? = null,
                      val hardBefore: Int = -1, val hardAfter: Int = -1, val softBefore: Int = -1, val softAfter: Int = -1,
                      val breakdownBefore: Map<String, Int>? = null, val breakdownAfter: Map<String, Int>? = null)

data class WishCancelOutcome(
    val name: String, val day: Int, val symbol: String,
    val h0: Int, val pCancel: Int, val g: Int, val line: String,
)

/** 設定画面「玉突きで直す」。PolishGate の 2 フラグへ振り分ける（同じ段で重複実行しないので 3 択）。 */
/** 設定画面「玉突きで探す範囲」。2 手目以降の候補を月全体にするか、必須以外の起点だけ前後 7 日に絞るか（既定 BY_KIND）。 */
enum class EjectionChainScope {
    MONTH, BY_KIND;

    fun apply() {
        com.magi.app.v6.C1EjectionChainPolish.defaultHoleFocus = this != MONTH
        com.magi.app.v6.C1EjectionChainPolish.defaultHoleSoftOnly = this == BY_KIND
    }
}

/** PIPELINE＝予察つきのパイプライン（期間の制約→その他のソフト）。C1/ALL＝従来の常時フル（パイプラインは切る＝同じ後処理で両方は走らせない）。 */
enum class EjectionChainMode {
    OFF, PIPELINE, C1, ALL;

    fun apply() {
        com.magi.app.v6.PolishGate.c1EjectionChain = this == C1
        com.magi.app.v6.PolishGate.allFamilyEjectionChain = this == ALL
        com.magi.app.v6.PolishGate.ejectionPipelineFocus =
            if (this == PIPELINE) com.magi.app.v6.EjectionChainPipeline.Focus.BOTH else com.magi.app.v6.EjectionChainPipeline.Focus.OFF
    }
}

/** 設定画面「探索の強さ」。THOROUGH は調整用の4フラグを ON、NORMAL は既定値へ戻す（出力は従来どおり）。 */
enum class SearchStrength {
    NORMAL, THOROUGH;

    /** [3.694.0] 4 フラグの値の唯一の源。[apply] と操作ログ（`OpLogText.strengthLine`）が同じ値を読む＝PolishGate を直読みして食い違わない。 */
    data class Flags(val combineExhaustPairs: Boolean, val wideC3nBreakDays: Boolean, val countChainPolish: Boolean, val aptFairSoftTolerance: Boolean)

    fun flags(): Flags { val on = this == THOROUGH; return Flags(on, on, on, on) }

    fun apply() {
        val f = flags()
        com.magi.app.v6.PolishGate.combineExhaustPairs = f.combineExhaustPairs
        com.magi.app.v6.PolishGate.wideC3nBreakDays = f.wideC3nBreakDays
        com.magi.app.v6.PolishGate.countChainPolish = f.countChainPolish
        com.magi.app.v6.PolishGate.aptFairSoftTolerance = f.aptFairSoftTolerance
    }
}

/** 先頭の直す手（[ops]）を [schedule] に当てたとき解消する必須違反の行。盤面と手が今と同じときだけ使う。 */
data class TopFixResolved(val ops: List<com.magi.app.v6.FixCell>, val schedule: List<List<Int>>, val labels: List<String>) {
    fun matches(ops: List<com.magi.app.v6.FixCell>?, schedule: List<List<Int>>): Boolean = ops == this.ops && schedule == this.schedule
}

/** 必須違反を減らす案の手（[opsList]）を [schedule] に当てたとき解消する必須違反の鍵の和集合。 */
data class FixResolvedUnion(val opsList: List<List<com.magi.app.v6.FixCell>>, val schedule: List<List<Int>>, val keys: Set<com.magi.app.v6.ViolationKey>) {
    fun matches(opsList: List<List<com.magi.app.v6.FixCell>>, schedule: List<List<Int>>): Boolean = opsList == this.opsList && schedule == this.schedule
}

/** 案ごとの解消の鍵を合わせる（同じ場所を直す案が重なっても 1 か所）。 */
internal fun fixResolvedUnionOf(opsList: List<List<com.magi.app.v6.FixCell>>, resolve: (List<com.magi.app.v6.FixCell>) -> Set<com.magi.app.v6.ViolationKey>): Set<com.magi.app.v6.ViolationKey> =
    opsList.flatMapTo(LinkedHashSet()) { resolve(it) }

/** 今月タブの「変更案で直せる必須違反 Nか所」の N。未探索・盤面か案が変わった後は null（出さない）。 */
internal fun analysisFixResolved(ui: UiState): Int? {
    if (!ui.fixSearched) return null
    val opsList = ui.fixSuggestions.filter { it.deltaHard < 0 }.map { it.ops }
    if (opsList.isEmpty()) return 0
    return ui.fixResolvedUnion?.takeIf { it.matches(opsList, ui.schedule) }?.keys?.size
}

/** 変更案で直せる必須違反の鍵（[analysisFixResolved] と同じ鮮度）。未探索・古いときは null、案が無ければ空。 */
internal fun fixableHardKeys(ui: UiState): Set<com.magi.app.v6.ViolationKey>? {
    if (!ui.fixSearched) return null
    val opsList = ui.fixSuggestions.filter { it.deltaHard < 0 }.map { it.ops }
    if (opsList.isEmpty()) return emptySet()
    return ui.fixResolvedUnion?.takeIf { it.matches(opsList, ui.schedule) }?.keys
}

/** ホームの見出しが読む解消の行（鮮度が合わなければ空＝件数だけの見出し）。 */
internal fun topFixResolvedLabels(ui: UiState): List<String> {
    val top = ui.fixSuggestions.firstOrNull { it.deltaHard < 0 } ?: return emptyList()
    return ui.topFixResolved?.takeIf { it.matches(top.ops, ui.schedule) }?.labels.orEmpty()
}

/** 前回と同じ結果の印。出したときの盤面と編集の世代を持ち、どちらかが変われば出さない。 */
data class SameResultNote(val hard: Int, val stateKey: Long, val schedule: List<List<Int>>, val floor: Int = 0)
