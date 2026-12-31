# MAGI Android — モジュール構成と依存・呼び出し関係（知識グラフ）

本書は **MAGI ネイティブ（Android / Kotlin / Jetpack Compose / Material3 / MVVM）** の主要モジュール・サービスと、その依存・呼び出し関係を **entities / relations / observations** 形式でまとめたもの。各 entity の役割は短い observation として併記する。関係は実コード（import / 参照）で裏取りしている。画面の挙動は `screen_spec.md`、デザイン基盤は `magi_design_system.md` を参照。

- リポジトリ: `ichirocc/magi7ichiro-fork`（作業用 fork）／ パッケージ: `com.magi.app`
- 最終更新: 2026-10-24（全面改修 P7＝P3〜P6e・P10 の新しい構造に合わせて正規化）
- ソース: `app/src/main/java/com/magi/app/`（パッケージ: `model/` `v6/` `ui/` `work/` ＋ `MainActivity`）

---

## レイヤ概観（上から下へ）

```
MainActivity (Activity)
        │ hosts
        ▼
MagiApp (UI シェル・4タブ)
        │ observes / calls
        ▼
MagiViewModel  ── produces ─▶ UiState ──▶ UI 画面群（勤務表/分析/編集…）
        │ holds                                   │ use
        │ ▶ MagiState（ドメイン＝JSONスキーマ）      ▼
        │ calls                              Affordance / MagiComponents（共有部品）
        ▼
V6FinalPort.handleOptimize（実行の組み立て。EngineConfig を 1 回写し、TimeBudget を作る）
        │ calls
        ▼
V6NativeOptimizer（公開入口・方針の選択）── 実行状態 ─▶ OptimizerRuntime
   ├ runs ─▶ PortfolioSearch / AlnsSearch / RsiSearch（探索器）── 最後に ─▶ SearchPolish（探索直後の研磨）
   ├ uses ─▶ SaOptimizer / V6 operators / V6 seeders / V6 web-parity
   ├ scores-with ─▶ Evaluator / DeltaEvaluator ── use ─▶ MirrorCore（24族・重み）／ ConstraintCatalog（位置の空間）
   └ depends-on ─▶ Problem ◀── built-from ── MagiState
V6HotfixPasses.runPostOptimization（後処理チェーン: 前段→中段→終段、段の名前は PostStages）

OptimizationWorker（WorkManager 前景サービス）── runs ─▶ V6NativeOptimizer
StateParser（JSON I/O） / ScheduleCsvBridge（CSV I/O）── map ─▶ MagiState
```

役割の分担：**UI** は表示と操作のみ、**ViewModel** が唯一のハブ（状態・操作・最適化起動・I/O。責務ごとに extension 関数のファイルへ分割＝state と盤面の書き込みは本体だけ）、**v6 エンジン**が探索・研磨・評価、**model** がデータ、**work** が中断耐性のある背景実行。盤面を採る経路ごとの検査は `docs/adoption.md`。

### UI 層の再構成（3.558.0〜3.565.0、Stage A〜D 完了）

ユーザー指示「すべてのコンポーネントを Root の配下に置き、各コンポーネントは MVP の Passive View として
描画に関わるパラメータだけを操作し、動作は Chain of Responsibility でイベントをバブリングさせて、
ステートマシンとして振る舞う Mediator に裁定させる」に沿って、UI 層を次の形へ移す。

```
MagiRoot（唯一の合成ルート）
    │ 描画パラメータだけを配る            ▲ MagiEvent を上げる
    ▼                                   │
各 Composable = Passive View  ──────────┘
                                        │
                              MagiMediator（ステートマシン）
                                 │ MagiArbiter が段階×種別で可否を裁定
                                 ▼
                              MagiEventHandler の鎖（Chain of Responsibility）
```

- `MagiPhase`: 盤面を差し替えるジョブの段階。`Idle` 以外は編集・実行を閉じる（旧 `boardJobLabel` の型化）。
- `MagiArbiter`: 「いま通してよいか」を決める唯一の場所。旧実装は `runBlockedByInFlight` /
  `editBlockedNow` / `structuralEditBlocked` の3つに分かれ、14 箇所以上の入口が個別に
  `optimizeInFlight()` を呼んでいた。
- `MagiEvent`: 画面で起きた操作の型。`kind` が権限の種類だけを表す。
- `MagiMediator`: 段階を持ち、裁定を通ったイベントだけをハンドラの鎖へ流す。鎖は最初に名乗り出た輪で止まる。

これらは Compose にも Android にも依存しない＝`tools/host/hosttest.sh` の白名単に載せてホスト JVM と CI で
検証する（`VioBuckets.kt` を UI ファイルから切り出したのと同じ理由）。Compose はこのサンドボックスでは
ビルドできないため、**壊れうるロジックを Compose の外へ出すこと自体が検証可能性の担保**になっている。

段階: A=イベント/段階/鎖 → B=派生描画値の単一算出 → C=Composable の Passive View 化 → D=`editRev` と
バイパス問い合わせ経路の撤去。**4 段階とも完了**（3.565.0）。到達点は次の 3 つ:

- Composable の `vm` 参照は 0（Root の `MagiApp` と鎖の `MagiHandlers` を除く）。`key(ui.editRev)` の包みは全廃。
- 描画に要る派生値は Root が組み立てる 4 つのビューデータに集約: `MagiViewState`（盤面）/ `ConstraintsView`（制約）/
  `Ws1View`（ws1）/ `ConditionsView`（月次条件）。いずれも Compose/Android 非依存＝ホストテスト白名単。
- 残す問い合わせは 2 つだけで、どちらも「開いたときにその場で 1 回」の性質＝表にして持ち回るものではない:
  `GuidedFixDialog` の `shortageFixCandidates`、`MagiApp` の `violationRange` / `wishOutOfScopeCount`。

---

## Entities（type ｜ 役割＝observation）

### アプリ基盤
| Entity | type | 役割 |
|---|---|---|
| `MainActivity` | Activity | アプリの入口。テーマ/Shapes を設定し `MagiApp` をホストする |
| `MagiApp` | UI-Shell | 画面骨格。4タブ（今月/勤務表/条件/設定）＋ TopBar（状態チップ）＋ BottomCommandBar |
| `MagiViewModel` | ViewModel-Hub | **中央ハブ**。状態保持・全操作・最適化起動・I/O・`UiState` 生成（最大級・約250KB。責務の一部は `MagiViewModel*.kt` の extension 関数へ分割、下の「主要ファイルと役割」） |
| `UiState` | UI-State | UI 表示用の派生状態（違反/breakdown/schedule/色/満足度 等） |

### ドメイン・データ（model）
| Entity | type | 役割 |
|---|---|---|
| `MagiState` | Domain-Model | ドメイン状態＝**JSON 入出力スキーマ**（shifts/groups/staff/cons1..42/wishes/staffRange/manualPins/shiftColors）。手動固定の付け外し・追従は `togglePin`/`withPinsFollowing`（backlog #41） |
| `StateParser` | IO-JSON | JSON ↔ `MagiState` の解析・直列化 |

### 最適化エンジン（v6）
| Entity | type | 役割 |
|---|---|---|
| `Problem` | Engine-Model | `MagiState` から構築する最適化問題（次元・制約・重み）。盤面へ書く経路の縛り＝`wishLocked`/`lockTo`（手動固定＞実現可能な希望、backlog #41）、希望の意味＝`wishFixed` |
| `V6NativeOptimizer` | Engine-Core | **公開入口**（`optimize`・`softPolishOnly`）と方針（アルゴリズム）の選択（全面改修 P10 で約 20KB に） |
| `PortfolioSearch` / `AlnsSearch` / `RsiSearch` | Engine-Search | 探索器: 適応ポートフォリオ・多ワーカー・停止の確認／V5 の SA 多点・ALNS（GLS・Tabu を含む）／RSI・RSI++（P10b） |
| `SearchPolish` | Engine-Polish | 探索直後の研磨 `hf80PostPolish`（後処理チェーンとは別、P10c） |
| `OptimizerRuntime` | Engine-Runtime | 実行状態（`RunSlot`・最良盤面のライブ公開・他の案・エリート・充足困難な族・計測の始まり、P10a） |
| `EngineConfig` / `TimeBudget` | Engine-Config | 実行の開始時に 1 回だけ作る設定の写し（`PolishGate` を読むのはここだけ＝T-7 `PolishGateAccessTest`）／時間予算と取り分（`BudgetShare`、P3） |
| `SaOptimizer` | Engine-SA | 焼きなまし（Metropolis 基準）本体 |
| `Evaluator` / `DeltaEvaluator` | Engine-Scoring | 違反スコアの計算 / 差分評価（高速化） |
| `MirrorCore`（`MirrorKeys`） | Constraint-Defs | **24 族と重み**＝`weightedScore` の唯一の真実 |
| `ConstraintCatalog` | Constraint-Defs | 24 族の表（必須か・位置の空間 CELL/COUNT/NEED/DIST）。重みは `MirrorKeys` を読むだけ（P5、T-11） |
| `PenaltyWeights` | Constraint-Defs | 修復の候補選び・研磨の見積りが掛ける重み（`MirrorKeys.weights` を初期化時に 1 回読む写し） |
| `mapParallel`（`MirrorCore.kt`） | Util | 純関数を並列に適用し**入力順**で返す。後処理の共同 LNS 2 本が候補の評価だけをこれへ配る（生成・採否は逐次＝決定論モードの結果は不変、3.569.0） |
| `V6SearchOperators` / `V6LateOperators` / `V6SwapSuggester` | Engine-Operators | 近傍・交換・修復などの探索手 |
| `SmartInitialScheduler` / `GreedyMirrorScheduler` | Engine-Seed | 初期解の生成（後者はテスト専用の旧生成器） |
| `AiInput` / `OnDeviceAi` / `MagiViewModelAi` | UI-Logic / Platform | 端末内の生成 AI（AICore の Gemini Nano）で言葉から希望・ルールを読み取る／今月タブの思考誘導（次の一手の候補から選ぶ、3.727.150）。AI が書いた値は利用者の文（`AiInput.Heard`）と照らし、文に無ければ聞き返す（3.727.151）。AI の出力は `AiInput` が照合・検査し、確認画面で選んだ行だけを既存の経路で入れる（3.727.141、最適化の計算には使わない）。生成の失敗は `OnDeviceAi.Result` に ML Kit のエラーコードと待ち時間を載せ、混雑（BUSY）は待って 3 回まで試し、理由をログ（「AI の生成に失敗: コード N」）と画面の文（`AiInput.failMessage`）に出す（3.727.155） |
| `AppUpdateLogic` / `AppUpdate` | UI-Logic / Android | アプリの更新（3.727.190）。`AppUpdateLogic`（純 Kotlin）が公開済みの版を読んで比べ、`AppUpdate` が APK を落として照合し、端末の確認画面で入れ替える |
| `AiOrders` / `AiSequence` | UI-Logic | 日をまたぐ並びの決まりを文から読む層（3.727.168、AI は使わない）。`AiOrders`＝文で言った並び（次の日・前の日・並べた順）と同じシフトの続け方（何日まで・何日以上）。`AiSequence`＝入れたいのか入れないのか・強さを文の言い切りで決め、禁止の並び（`cons3n`）・回避の並び（`cons3mn`）・守るとよい並び（`cons3`）へ振り分ける。シフトの間隔（`consGap`）は `AiMeaning.gaps`。AI の行の種類・日数は「その話が出た」手がかりにだけ使う。 |
| `AiMonths` | UI-Logic | 月の名前を付けた日・曜日（「1月の水曜」「1月の希望です。9日休み」）を、日付に開く前に分ける（3.727.168）。期間に無い月の日は開かずに期間の外として断り、どの月か決まらない日は聞く。 |
| `AiAnswer` | UI-Logic | 聞き返しへの声の答えを、その問いの札・数へ当てる（3.727.189、AI は使わない）。余りの語があるか 1 つに決まらなければ選ばない |
| `AiSentence` / `AiMeaning` | UI-Logic | 利用者の文を決まった手順で読む層（3.727.163、AI は使わない）。`AiSentence`＝数の種類（日付・回数・数える幅）と、2 人以上を言った文の「どこが誰の話か」。`AiMeaning`＝向き・強さ・打ち消しを AI の行と照らし、合わなければ行そのものを選ぶ札の問い（`AiInput.WHOLE`）か、行き先の案内（`案内|…`）にする。登録は `AiInput.applyRules`・`applyWishes`（純 Kotlin）が新しい状態と知らせを作り、ViewModel は 1 回で入れる（`applyRuleSet`）。 |
| `AiImage` / `AiImageViews` | UI-Logic / UI | 勤務表の画像を端末内の AI で職員 1 名ずつ読む指示文と答えの照合（3.727.157）。通るのは今のシフト記号で日数が合う行だけ。取り込みは勤務表 CSV（重ね合わせ）と同じ `runCsvImport` へ渡し、希望も同じ確認・同じ元に戻すの段で入れる（`ImageImport`、3.727.163。新しい取込経路は作らない）。 |
| `PhotoGrid` / `PhotoCells` / `PhotoRead` / `ai/PhotoText` | UI-Logic / Android | 勤務表の写真をマスごとに読む（3.727.180・199・204・205）。`PhotoGrid`（純 Kotlin）が台形を直し、反りに沿って罫線をたどって升目とセルの色の仲間（`Hue`）を出す。向きは、職員の氏名が見つかるまで 90 度ずつ回して決める。`PhotoCells`（純 Kotlin）が氏名・見出し・マスの字を切り出し、同じ形の字をまとめて見本の画像に並べる。画面を撮った写真の画素の縞は消し、線で消したマスは記号を決めない。`PhotoText`（ML Kit の文字の読み取り・日本語、部品はアプリに入っている）がその画像を読み、`PhotoRead`（純 Kotlin）が「氏名」の行で表を分け、職員の行と、まとまりごとの記号（`Mark`、そのまま読めたか推定か）を決める。 |
| `PhotoMerge` / `PhotoImportViews` | UI-Logic / UI | 写真から読めた勤務表を、確認の画面での選択（`Choice`＝希望にする色・記号・グループ・職員・マスごとの直し）のとおりに今のデータへ重ねる（3.727.204）。職員・グループ・記号の追加は `Ws1Ops` で作り、勤務表は CSV（重ね合わせ）と同じ経路・同じ元に戻すの段で入る（`ImageImport.base`）。字を読めなかった記号だけ、`OnDeviceAi` の答えの多数で推定する（`guessed`）。 |
| `OversightCheck` | Engine（読むだけ） | 人が見落としやすい点（決まりの外の偏り: 連勤・回数の差・土日の休み・1日だけの休み・人数の少ない日・スキルグループの不在）を中央値と比べて数える。採点に入れない（3.727.149） |
| `DayFinder` | Engine-Edit | 指定の人たちを指定シフト以外にできる日を探す（すでに／同じ日の入れ替えで必須を増やさずに／できない）。画面の［言葉で日を探す］が読むだけで使う（3.727.145） |
| `FreeDayRule` | Engine-Eval | 指定シフト以外の日（族 freeDay）の不足日数・違反セル・期間の文字列を窓へ（3.727.146） |
| `AllHandsRule` | Engine-Eval | 全員がそろう日（族 allHands）の不足日数と違反セル（いちばんそろいに近い日の出勤していない人）。期間は `FreeDayRule.windows`（3.727.156） |
| `GroupCountEqualizer` | Engine-Edit | 画面の［グループ内の回数をそろえる］。同じ日の入れ替え（別のグループの人も相手にする）で、グループ×シフトの偏り（採点の fair と同じ値、3.727.125）を減らす。必須・範囲は元以下（3.727.115〜123）。CP-SAT が使えるビルドは、ばらつき 1 件を 10,000 点と見て解き直す `evenWithCpsat`（3.727.194）。入れ替えの `apply` は使えないビルドだけ |
| `TargetCountSolver` | Engine-Edit | 画面の［目安の回数に近づける］（3.727.203）。目安の回数との差（apt）と個人の合計（c2）の 1 件を 500 点と見て CP-SAT で解き直す。採否の番兵は `GroupCountEqualizer.evenAdoptable`。CP-SAT が使えないビルドでは画面に出さない |
| `V6SanityPort` / `V6FinalPort` / `V6PortAnalyzer` | Engine-Facade | 事前診断・UI 向けファサード・分析層 |
| `ShiftAppearance` | UI-Support | シフト記号→表示色 と 違反キー→重大度 の唯一の解決元（3.393.0 に `V6WebCompat` から切り出し） |
| `ScheduleCsvBridge` | IO-CSV | 勤務表 / 希望 CSV ↔ `MagiState`（文字コード自動判定） |
| `CsvPartialImport` | IO-CSV | 引用符が閉じていない勤務表CSVを、読めた部分だけ取り込むかの判断（読めた範囲・行番号・確認待ちの鮮度。純粋＝ホストでテストできる） |

**言葉の入口の責任分担（3.727.189、希望・ルール・日を探すの 3 つに共通）**

| 役 | 受け持つこと | しないこと | 場所 |
|---|---|---|---|
| 音声 | 話した言葉を文字にする | 意味を決める・登録する | 端末標準の音声認識（`rememberVoiceInput`） |
| 生成 AI（端末内） | 最初の文を決まった形の行に直す | 日を数える・可否を決める・聞き返しの答えを解釈する・登録する | `OnDeviceAi` |
| 調整役（普通のプログラム） | 足りない点を 1 問ずつ聞き、札か声の答えで行を埋めて読み直しへ回す | AI を呼び直す・勤務表の良し悪しを決める | 問いを作る＝`AiInput`、声の答え＝`AiAnswer`、問いの順番と確認＝`AiTextInputRow`・`AiAskRow` |
| アプリ | 名簿との照合、違反の計算、確認画面、登録 | 言葉の意味を推測する | `AiInput`・`UnifiedViolationChecker`・`MagiViewModelAi` |

### 背景実行（work）
| Entity | type | 役割 |
|---|---|---|
| `OptimizationWorker` | Background-Service | WorkManager の**前景サービス**で最適化を実行。中断耐性・スナップショット。共有ファイルの所有権・原子置換は `RunFiles`、結果を画面へ渡す間の編集ガード・再確認・保存後の掃除は `BgHandoff` |
| `ForegroundRunKeepAlive` | Background-Service | 前景実行（最適化・ソフト研磨）の間だけ WorkManager の前景サービスを保つ（通知を出して待つだけ。凍結対策・backlog#34） |

### UI 画面・部品（ui）
| Entity | type | 役割 |
|---|---|---|
| `MagiScheduleViews` | UI-Schedule | 勤務表グリッド / セル / 集中モード |
| `CellEditSheet` | UI-Schedule | セル編集シート（画面下の固定パネル・固定配置のシフトボタン） |
| `DisplaySnapshot` | UI-logic（Compose 非依存） | 印と一文の写し（必須件数の言い方・セルの印と状態の 1 行・巡回）を検査結果の反映で 1 回作る（ホストテスト） |
| `CellSheetLogic` | UI-logic（Compose 非依存） | セル編集シートの固定配置・1 行の状態・シフトの印・巡回・回数の 1 行（ホストテスト） |
| `C1Display` | UI-logic（Compose 非依存） | 期間の制約の表示専用の不足区間（印＝変えられる日・帯・満たせない判定・シートの文。ホストテスト） |
| `MagiDashboardCards` ＋ `V6RemainingScreens` | UI-Analysis | 分析カード（違反の内訳 / 俯瞰 / チェック概要 / ボトルネック / 改善提案） |
| `Ws1Editor` / `StaffRangeEditor` / `ConstraintEditor` / `WishEditor` / `NeedDayEditor` / `SkillGroupEditor` / `CountSettingsScreen` / `ShiftColorEditor` | UI-Editors | 「基本マスター」の各エディタ |
| `MagiSetupCards` | UI-Setup | 初期設定・外観・データ操作などのカード群 |
| `MonthFlow` / `MonthFlowStrip` | UI-Logic / UI | 4 つのタブの番号と、今月の流れ（条件 → つくる → 直す → 配る）の段・先頭の帯 |
| `Affordance` ＋ `MagiComponents` | UI-Components | 共有部品（`DialogHeader`・3ダイアログボタン・`MagiSegmentedControl` 等） |

---

## Relations（呼ぶ・依存する など）

UI 層
- `MainActivity` **hosts** `MagiApp`
- `MagiApp` **observes** `MagiViewModel`
- `MagiApp` **renders** `MagiScheduleViews`, `MagiDashboardCards`, `V6RemainingScreens`, 各 Editor, `MagiSetupCards`
- UI 画面群 **call** `MagiViewModel`（操作の委譲）
- UI 画面群 **use** `Affordance`, `MagiComponents`

ViewModel ハブ
- `MagiViewModel` **produces** `UiState`
- `MagiViewModel` **holds** `MagiState`
- `MagiViewModel` **calls** `V6NativeOptimizer`
- `MagiViewModel` **enqueues**（WorkManager 経由）`OptimizationWorker` ／ `ForegroundRunKeepAlive`（前景実行の間だけ）
- `MagiViewModel` **uses** `StateParser`（JSON）, `ScheduleCsvBridge`（CSV）

エンジン（v6）
- `OptimizationWorker` **runs** `V6FinalPort.handleOptimize` → `V6NativeOptimizer` ／ **uses** `StateParser`
- `V6FinalPort` **snapshots** `EngineConfig`（1 回）／ **builds** `TimeBudget` ／ **runs** `V6HotfixPasses.runPostOptimization`
- `V6NativeOptimizer` **runs** `PortfolioSearch` / `AlnsSearch` / `RsiSearch` ／ **publishes-via** `OptimizerRuntime`
- 探索器 **use** `SaOptimizer`, `V6SearchOperators`/`V6LateOperators`, `SmartInitialScheduler`/`GreedyMirrorScheduler` ／ **finish-with** `SearchPolish`
- `V6NativeOptimizer`・探索器 **depend-on** `Problem` ／ **score-with** `Evaluator` / `DeltaEvaluator`
- `DeltaEvaluator` **builds-on** `Evaluator`
- `Evaluator` **depends-on** `Problem`
- `Problem` **built-from** `MagiState`
- `Evaluator`系・`MagiDashboardCards` **use** `MirrorCore`（重み）

データ・I/O
- `StateParser` **parses/serializes** `MagiState`（JSON）
- `ScheduleCsvBridge` **maps** `MagiState`（CSV）

---

## 主要フロー（呼び出し連鎖）

1. **起動**: `MainActivity` → `MagiApp`（タブ・状態を `MagiViewModel` から取得）。
2. **最適化（前景）**: ユーザ操作 → `MagiViewModel.optimize()` → `OptimizationWorker`（前景サービス）→ `V6FinalPort.handleOptimize`（`EngineConfig` を写す・`TimeBudget`）→ `V6NativeOptimizer`（`PortfolioSearch`/`AlnsSearch`/`RsiSearch` → `SearchPolish`）→ `V6HotfixPasses.runPostOptimization`（前段・中段・終段）→ 最終番兵（seed → SA/ALNS/operators、`Evaluator`/`DeltaEvaluator` で採点、`MirrorCore` の重みで `weightedScore`）→ 結果を `MagiViewModel` → `UiState` → UI 反映（中断時はスナップショットから復帰）。
3. **編集 → 再最適化**: UI 編集 → `MagiViewModel` が `MagiState` 更新（自動保存 JSON）→ `Problem` 再構築 → 再最適化。
4. **保存/読込/取込**: JSON は `StateParser`、CSV は `ScheduleCsvBridge` を介して `MagiState` と相互変換。

---

## 補足
- 本書は「主要モジュール」を対象とした要約であり、全ファイルの網羅ではない（`v6/` には Hotfix/解析系の補助ファイルも存在する）。
- `Hf63Infeasibility`（構造的に充足困難な族の学習）は `HypothesisPlanning` と `MagiViewModel` から使われる。
- 関係は import / 参照に基づくが、実行時の動的呼び出しの一部は含まれない場合がある。
- 関連ドキュメント: 画面挙動＝`screen_spec.md`、デザイン基盤＝`magi_design_system.md`、エンジン移植＝`v6_engine_native_port.md`。

## 主要ファイルと役割（CLAUDE.md から移設, 3.505.9）

エンジンは `app/src/main/java/com/magi/app/v6/`:
- `MirrorCore.kt` — **`UnifiedViolationChecker`（UIの違反表示・提案の基準＝source of truth）**。
  `check(state, schedule) -> ViolationReport{violations, needViolations, countViolations, breakdown, hard, total, weightedScore}`。
  `Problem`（`cachedProblem(state)`）, `canDo(i,k)`（担当可否＝評価・表示）, `mayPlace(i,k)`／`allowedShiftsForStaff(i)`（最適化器が置けるか＝
  担当可から個人上限 0 を除く。3.507.0）, `canDoShiftsForStaff(i)`（UI の選択肢）, `countMatrix`, `coverage`,
  `normalizeSchedule`。`MirrorKeys`（hard/soft/all のキー分割）と weightedScore の重み定義もここ。
- `Evaluator.kt` / `DeltaEvaluator.kt` — **最適化器の目的関数**（SA の受理判定）。`Evaluator(p)`（3.393.0 で `c3RunMode` は撤去＝単一シフト連は常に run-deficit）。
  Delta は差分評価。`SaOptimizer` が Delta×Full の整合チェック（安全網）を行うため**両者は常に一致させる**。
- `C3Run.kt` — `isSingleShiftSeq(seq)`, `rowDeficit(a,i,k,L)`（単一シフト連の不足評価）。
- `V6FinalPort.kt` — `handleOptimize`（最適化オーケストレーション）, `handleCheck`（UnifiedViolationChecker）。
  最終番兵 `checkResultWorse`（入力より悪化したら入力へ復帰）。
- `EngineConfig.kt` — 1 回の実行で使うエンジン設定。`handleOptimize` の入口で `PolishGate` から 1 回だけ写す（全面改修 P2・P3、`wideC3nBreakDays` を含めて移行済み）。
  エンジンで `PolishGate` を参照するのはこのファイルだけ（T-7 `PolishGateAccessTest`）。
- `V6NativeOptimizer.kt` — 公開入口（`optimize`・`softPolishOnly`）と方針の選択。探索器は下の `PortfolioSearch.kt` ほか（P10）。
- `V6HotfixPasses.kt`/`V6LateOperators.kt`/`V6SearchOperators.kt` — 後処理チェーン（`runPostOptimization`）と各オペレータ。
- `PenaltyWeights.kt` — 修復の候補選び・研磨の見積りの重み（`MirrorKeys.weights` の写し、2026-10-24）。
- `ObjectiveWeights.kt` — **採点の重みの方式**（3.727.37）。`WEIGHTS`＝`MirrorKeys.weights`（エンジン単体の既定）／`PRIORITY`＝T1 200・T2 20・T3 1（アプリの既定、3.727.40）。評価器・差分評価・チェッカーの weightedScore・研磨/修復の見積り（`PenaltyWeights`・`ObjectiveWeights.of`）・C++（`SoftW`、`nativeSetSoftWeights`）が読む。表示の重み（色・重なり）は `MirrorKeys.weights` のまま。
- `TierObjective.kt` — **重みを使わない目的関数の P1**（3.727.36、`docs/weightless_objective.md` §4・§8）。段の鍵（許容ライン 0）・T1 の職員ごとの不満・fair の leximin を出し、作成の終わりのログ「段の鍵」に並べる。**採否には使わない**（出力不変）。職員ごとの量はチェッカーと同じ数え方（`TierObjectiveTest` が合計の一致を固定）。
- `MembraneCellLns.kt` — **膜の細胞 LNS**（3.727.19、3.727.20 で既定 ON＝`PolishGate.membraneCellLns`）。個人の違反が多い職員＋同じグループの職員 5 名×全期間を細胞にして焼きなまし、`betterReport` で良いときだけ書き戻す後処理の最終段。設計と測定は `docs/membrane_search.md` §10・§11。
- `SeesawRelink.kt` — **シーソーの Path Relinking**（3.727.22。アプリの既定は ON＝3.727.45、3.727.126 で設定画面から外して常に ON。エンジン単体の既定は OFF＝`PolishGate.seesawRelink`、`docs/seesaw.md` §6.3）。後処理の結果から「他の案」の各盤面へ歩き、`betterReport` で良ければ本命を差し替え、交換の候補（`isTradeoff`＝必須の件数が本命と同じ・本命に優越されない・件数が違う）を「他の案」にする（`V6FinalPort` が後処理の直後に呼ぶ）。
- `CovOReliefPolish.kt` — **人員過剰(covO)の退避研磨**（3.554.0）。過剰セルの在勤者を、受け皿のある担当可シフト（B4 のような需要 0 の
  シフトを含む）へ 1 セルずつ動かし、正式チェッカーの `betterReport` で採る。`V6PortAnalyzer.diagnoseSurpluses` が「移すだけで良くなる」と
  見つける手と同じ探索を修復として行う。後処理チェーンの最終段（成分修復の後・HF70 の前）＝後続パスが無いので旧チェーンの結果より
  悪くならない（常に動く。HF66 直後にも置く `covOReliefEarly` は tools/loop で経路が揺れたため 2026-09-25 撤去）。
  C# は `V6HotfixPasses.CovORelief.cs`。
- `ViolationComponentRepair.kt` — **違反起点のトランザクション修復**（Iteration 2 第一弾, 3.505.0）。各研磨パスが単独で不採用にした候補
  （`CombinatorialRepair.Candidate`＝`CyclicSwapResult.rejectedCandidates` で巡ごとに集める）を、違反（セル/回数/人数）を起点に
  「主候補＋職員か日を共有する助候補」へ絞り、`DeltaEvaluator` の推定＋厳密ピンの事前枝刈りでビーム、commit は正式チェッカーの
  `betterReport`。3.505.4 から起点からの候補生成（半径 1）を**共同 LNS の後の最終段**でだけ行う（`componentRepairFinal`。巡の中で行うと
  単セル covU 修正が LNS の余地を先に使い実データで HARD 退行）。常に動く（3.505.1 で既定 ON にし、切り替えは後に外した＝Iteration 2 のベンチで必須退行 0・新良 68/同等 249/旧良 23、
  10% ゲートは未達なので §6 のハイブリッド併用として温存。数値は `docs/history/3.4xx.md`）。
- `V6SwapSuggester.kt` — **`FixSuggester.suggest(...)`**（ユーザー向け修復提案。7種の手を探索）。
- `ConstraintCatalog.kt` — 違反の族 24 個の表（必須か・位置の空間 セル/回数/人数/偏り）。重みは `MirrorKeys.weights` を読むだけ（全面改修 P5）。
- `PortfolioSearch.kt`／`AlnsSearch.kt`／`RsiSearch.kt` — 探索器（適応ポートフォリオ・多ワーカー／V5 の SA 多点・ALNS／RSI・RSI++、全面改修 P10b で `V6NativeOptimizer` から分けた）。`V6NativeOptimizer` は公開入口と方針の選択。
- `SearchPolish.kt` — 探索直後の研磨（`hf80PostPolish`、全面改修 P10c）。各探索の最後と「自動で整える」から呼ぶ。後処理チェーン（`V6HotfixPasses`）とは別。
- `SearchCommon.kt` — 探索器と公開入口が共有する小関数（`better`・`nowMs`・`actualSeed`・`extBanInDiff`、全面改修 P10e）。依存は入口 → 探索器 → ここの一方向。
- `OptimizerRuntime.kt` — 最適化の実行基盤（実行ごとの成果物入れ `RunSlot`・最良盤面のライブ公開・他の案・エリート・充足困難な族・計測の始まり、全面改修 P10a）。探索の意味論は持たない。
- `PostStages.kt` — 後処理の段の名前（進捗の語と記録の key）の定義（全面改修 P4）。実行の順は `V6HotfixPasses.runPostOptimization` が前段 `runPreStages`（HF80・HF67・HF66）→ 中段 `runMidStages`（厳密日割当・巡回研磨・曜日/交互・共同 LNS）→ 終段 `runFinalStages`（最終の修復・玉突きパイプライン・人員過剰の退避）の 3 呼び出しで決める。
- `TimeBudget.kt` — 1 回の作成の時間予算（開始時刻・制限時間・後処理と玉突きの取り分・全体の締切・停滞の見張り）。予算の定義はここだけ（全面改修 P3）。
- `AgentLoop.kt` — 代行役（AX）の輪。`FixSuggester` の案を `FixApplyGate` に通し、合格した先頭を当てて探し直す（勤務の変更だけ・入力不変）。画面側は `MagiViewModel.maybeRunAgent`・`AgentCard`・`AgentText.kt`。
- `Problem.kt` — `C1(day1,shiftIdx,day2)` 等の制約データ型。

UI は `app/src/main/java/com/magi/app/ui/`:
- `MagiApp.kt` — タブ: 0=ホーム, 1=勤務表（直接編集＋集計）, 2=編集, 3=分析, 4=設定（`OpLogText.TAB_NAMES` と同順）。下部タブは浮く形でスクロール中に縮む（3.724.0）。
- `MagiViewModel.kt` — 状態管理。`findFixSuggestions`/`applyFixSuggestion`、`refreshCheck`(currentSchedule検査)。
  ジョブ: `job`/`checkJob`/`fixJob`（連続タップ競合回避）。
  extension 関数の分割先（state/currentSchedule の書き込みは本体だけ、拡張は読むか本体の入口を呼ぶ）:
  `MagiViewModelFixSuggestions.kt`（変更案の探索・確認の画面・適用、全面改修 P6a・P6d）／ `MagiViewModelRelaxTrial.kt`（設定を緩める試算と承認フロー、P6b）／
  `MagiViewModelWishTrial.kt`（希望を取り消したらの試算、P6c）／ `MagiViewModelAutoTrials.kt`（作成のあとに下の試算を順に始める。止める条件と文は `AutoTrialsText.kt`）／ `MagiViewModelRestCap.kt`（休の上限を増やすと良くなる日。計算は `v6/RestCapTrial.kt`、文は `RestCapText.kt`）／ `MagiViewModelNeedTrial.kt`（必要人数を減らすと良くなる日。計算は `v6/NeedTrial.kt`、文は `NeedTrialText.kt`）／ `MagiViewModelWishConsult.kt`（相談すると良くなる希望。計算は `v6/WishConsult.kt`、文は `WishConsultText.kt`）／ `MagiViewModelFreeDayFloor.kt`（「指定シフト以外の日」が最少で何日残るか。計算は `v6/FreeDayFloor.kt`、文は `FreeDayFloorText.kt`）／ `MagiViewModelAllHands.kt`（全員がそろう日を増やすと。計算は `v6/AllHandsTrial.kt`、文は `AllHandsText.kt`）／ `MagiViewModelRangeFix.kt`（上限超過・下限割れを減らすと。計算は `v6/RangeFixTrial.kt`、文は `RangeFixText.kt`）／ `MagiViewModelCsv.kt`（CSV 取込、P6e）／ `MagiViewModelConditions.kt`・`MagiViewModelConstraints.kt`・`MagiViewModelWs1.kt`・`MagiViewModelIo.kt`（既存）／
  `MagiViewModelAi.kt`（端末内 AI での入力）／ `MagiViewModelDiagnostics.kt`（原因の診断）。
- `MagiUiState.kt` — `schedule`, `staffNames`, `staffGroupSymbols`, `shiftSymbols`, `countViolations("i,k")`,
  `needViolations("k,j")`, `needFamilies("k,j")`, `breakdown` 等。
  （`resultSchedule` は `MagiViewModel` のメンバで `UiState` には無い。UiState 側の結果スナップショットは
  読み手が現れず 3.393.0 で撤去済み。）
- 再構成で足した Compose 非依存の 7 ファイル（すべて `tools/host/hosttest.sh` の白名単）:
  `MagiPhase.kt`（段階と裁定）/ `MagiEvent.kt`（操作の型）/ `MagiMediator.kt`（段階機械と鎖）/
  `MagiViewState.kt`（盤面の派生描画値）/ `MagiConstraintsView.kt` / `MagiWs1View.kt` /
  `MagiConditionsView.kt`（編集画面のビューデータ）。
  `MagiHandlers.kt`（鎖の中身＝ViewModel への振り分け）だけは ViewModel を参照するため白名単外。
- `MagiScheduleViews.kt` — `ScheduleToolsCard`（必須・種別フィルタ・検索・`LegendSheet`・検索、3.648.0/3.650.0）, `ScheduleGrid`, `ScheduleCommandBar`（下部バー）, **`TallyCard`（シフト集計：職員別/日別＋違反ハイライト、既定は展開）**。
- `MagiDashboardCards.kt` — `BreakdownCard`, `FixSuggestionCard` 等。`MagiTokens.kt` — `MagiAccent`(色)。
