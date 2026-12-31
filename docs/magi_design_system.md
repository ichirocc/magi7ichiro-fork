# MAGI デザインシステム仕様（実装直前レベル）

添付画像（Time Allowances / Shortcuts / Reminders / Calendar）の“テイスト”を抽出し、
Apple直コピーではなく **Jetpack Compose / Material 3 に自然に落とし込む** ための実装仕様。

- 対象: `app/src/main/java/com/magi/app/`（純Kotlin / Compose / Material3）
- ベース方針: 「明るく静かなベースの上に、柔らかいカード・大きな数値・意味ある色分け・
  見やすいカレンダー・迷わない操作導線を置く」
- 互換: Material3 の `MaterialTheme.colorScheme / typography / shapes` を一次ソースとし、
  不足分（spacing・意味色・シフト色・アクセント）だけを `MagiTokens` で補う。

実装状況の凡例: ✅=実装済 / 🟡=部分 / ⬜=未

> 全画面・ポップアップ・メッセージの画像付き定義は [`screen_spec.md`（画面仕様書）](screen_spec.md) を参照。

---

## 0. 導入順（Phase）

| Phase | 内容 | 状況 |
|---|---|---|
| A | テーマ整備（色・角丸・タイポ・スペーシング） | ✅ 色/角丸/タイポ（`MainActivity.MagiTheme`） + ✅ `MagiTokens`（spacing/意味色） |
| B | 共通コンポーネント（カード/タイル/チップ/セグメント/ゲージ/ダイアログ） | 🟡 `MagiSegmentedControl`/`MagiScoreGauge`/`MagiTagChip`/`BigStat`/`Affordance.kt`・`MagiGroup`・`MagiCardHeader` ほか（§4 の表） |
| C | 画面反映（今月/勤務表/条件/設定。3.727.181 で 4 タブ） | 🟡 ホーム✅ 勤務表(非色手がかり3段階)✅ 分析(ゲージ)🟡 編集(3ドア＋年間マスター5節)✅ 設定(冗長除去・見出し統一)✅（**§5 に現物を記載**・3.425.0 で実測して訂正。旧記述の「カレンダー」表示は存在しない） |
| D | 画面最適化（横/折りたたみ等） | 対象外（ユーザー指示により非対応） |

---

## 1. カラートークン

### 1.1 Material3 colorScheme（実装済 / **値の一次ソース＝`MainActivity.MagiTheme`**）

> **値をここに転記しない**。過去に転記した表は 3.89.0（deep teal への刷新）で全ロールが変わったあとも
> 旧 Tailwind 系の HEX を載せ続け、**実装と一致しない状態で「実装済」と称していた**。値はコードを見る。
> ここに置くのは**コードから読み取れない規則**だけ。

- **配色は明 1 つ（リデザイン B段、2026-12-22 利用者決定で D8「外観は UD 固定」を解除）**。紙色の地＋白いカード＋ディープティール。
  `MagiTheme(mode)` の呼び出しは 3 の 2 箇所のまま（3・0・1 は明、端末の暗い設定に追従しない）。暗は定義のみ（`mode=2` の呼び出しは無い）。
  設定タブに配色の選択は無い。ロールの表・コントラストの検算・`outline`／`outlineVariant` の使い分けは `docs/DESIGN.md` §3.1。
- ロールの意味: `primary`=CTA・実行中 / `tertiary`=成功・配布可 / `error`=重大違反 /
  `surfaceVariant`=副次面 / `outline`=境界 / `onSurfaceVariant`=補助テキスト。
- **純黒本文を使わない・重い影を使わない**（`design_lint` P1/P3 が機械検査）。階層は境界と surface トーンで作る。

### 1.2 MagiTokens 意味色・アクセント（実装済 / `MagiTokens.kt`・`object MagiAccent`）

colorScheme に無い「意味色／シフト色」を一元化する。**値の一次ソースは `MagiAccent`**（同上の理由で転記しない）。

| トークン | 意味 |
|---|---|
| `blue` | 実行中 / 早番 |
| `green` | 成功 / 日勤 |
| `orange` | 警告 / 夜勤 |
| `purple` | 遅番 / 個人属性 |
| `pink` | 希望 / 個人属性 |
| `red` | 重大違反 / NG制約 |
| `gray` | 休み / 無効 |
| `blueText` | 文字に使う青（曜日の「土」など）。`blue` は紙色の地で 4.42:1＝文字に足りないため（`blueText` は白いカード 6.38:1・紙色の地 5.92:1。パレット `all` の外、3.657.0） |

意味付け: 最適化成功=green / 実行中=blue / 警告=orange / 重大違反=red / 希望・個人属性=pink|purple。
**上の「早番/日勤/…」は色の由来を説明する語であって、シフトの判定には使わない**（次項）。

### 1.3 シフト色の解決規則

`ShiftAppearance.resolveShiftColor(explicit, index)` が唯一の解決点。順に:

1. **利用者の明示色** `state.shiftColors[kigou]` があればそれ（第1優先）。
2. 無ければ**一覧上の位置**（`index % SHIFT_WORK_PALETTE.size`）。
3. 位置も不明なら中立色 `NEUTRAL_SHIFT_COLOR`（どのシフトでも同じ＝記号による優劣を持たない）。

> **記号・名称からカテゴリを推測しない**（3.417.0 で撤去）。旧実装は「休/夜/早/遅/日」を含むかで色を決める
> `shiftAccentFallback(kigou, name)` 相当を持っていたが、①「公」「OFF」の職場では効かない
> ②「休日」のように複数のカテゴリ語を含む名称は先に書いた条件が勝つだけ、で当てにならない。
> いまは `resolveShiftColor` の**シグネチャに文字列を渡す余地が無い**＝構造的に再発しない。
> 同じ型の分岐は `design_lint` **P10** がラチェットで見張る（§4 の禁止事項）。

各ピル/タイルのテキスト色は `ShiftAppearance.pickTextColor(bg)` で黒/白を自動選択。

---

## 2. Shape / Spacing / Elevation

### 2.1 Shapes（実装済 / `MainActivity.MagiTheme`）
`extraSmall 10 / small 10 / medium 26 / large 18 / extraLarge 28`（dp, RoundedCorner。`large` 以外は `CornerMetrics`）。
- 入力・カードの中の面 = `extraSmall`/`small`(10) / カード・一覧の入れ物 = `medium`(26) / シート = `extraLarge`(28) /
  1 行の札・チップ・切替 = `MagiCorners.capsule`。
- **任意の dp を新規に使わない**（`design_lint` P4 がラチェット監視・3.409.6 で baseline 0 まで下げ済み）。

### 2.2 Spacing（実装済 / `MagiTokens.kt`・`object MagiSpacing`）
4dp グリッド。

| 名称 | dp | 用途 |
|---|---|---|
| `xs` | 4 | アイコン-文字間 |
| `sm` | 8 | チップ内・密な行 |
| `md` | 12 | カード内行間 |
| `lg` | 16 | カード内余白（標準） |
| `xl` | 20 | カード内余白（広） |
| `section` | 20 | セクション（カード）間 |
| `screenH` | 16 | 画面左右パディング |
| `section` | 20 | セクション（カード）間 |
| `screenH` | 16 | 画面左右パディング |

（現状ホームは `horizontal=16` / `spacedBy(20)` で既にこの値に整合。）

### 2.3 Elevation
影はごく薄く。Card は `CardDefaults.cardElevation(1.dp)` 相当（既定の tonal でも可）。
過度な影は使わず、面（surface/surfaceVariant）と outline で分離する。
上部バー（`MagiTopBar`）は影 0・地は `background`（リデザイン A段 手順3）。

---

## 3. Typography（実装済 / `MainActivity.kt`）

| ロール | size/weight | 用途 |
|---|---|---|
| `displaySmall` | 40 Bold（行高 46・等幅数字） | 大数値（数値ヒーロー・スコア等） |
| `headlineMedium` | 28 Bold（行高 34） | 各タブの画面名 |
| `headlineSmall` | 24 Bold（行高 30・等幅数字） | カード内の主数値・画面タイトル |
| `titleLarge` | 22 SemiBold（行高 28） | ダイアログ・シートの題、セクションタイトル |
| `titleMedium` | 18 SemiBold | カード見出し |
| `titleSmall` | 16 SemiBold | 行タイトル |
| `bodyLarge/Medium/Small` | 17/16/14 | 本文・補助 |
| `labelLarge/Medium` | 16/14 | ボタン・ラベル |
| `labelSmall` | 14 Medium | チップ・凡例・補足の**下限**（11sp→13→14 と継続して底上げ） |

ルール: 画面タイトル大・本文静か・**数値最大**。`sp` はシステム文字サイズに追従。
本文・ラベル層は実機の「文字が小さい」指摘を受けて +1sp 底上げ済み（最小 tier=14sp）。そのとき見出し層は据え置き、
のちリデザイン A段で `displaySmall` 34→40・`titleLarge` 20→22・`headlineMedium` 28 新設・`titleMedium` 17→18＝**この2層は同じ数字にならない**。
数値を担う `displaySmall`・`headlineSmall` は等幅数字（`fontFeatureSettings = "tnum"`）。本文・ラベルの中の数値をそろえるときは `MagiTokens.kt` の `TextStyle.tabular()` を使う。
大数値は `displaySmall`（40）を使う。

---

## 4. 共通コンポーネント仕様

部品は `com.magi.app.ui`（`MagiComponents.kt`・`Affordance.kt` など）にある。最初の設計で決めた 14 個のうち、別の名前で入ったものと作らないものは次のとおり（番号は当時のまま）。

| 番号 | 設計のときの名前 | いま |
|---|---|---|
| 4.1 | MagiCard | `Card`＋`magiCardColors()`、設定風のまとまりは `MagiGroup`・`MagiGroupRow` |
| 4.2 | セクション見出し | `MagiCardHeader`（カード）・`TileTitle`（小さい札）・`CollapsibleSection`（畳む節） |
| 4.3 | MagiStatCard | `BigStat` |
| 4.4 | MagiQuickActionTile | 作らない（ホームのタイルは 3.112.0 で撤去） |
| 4.7 | MagiLabeledSlider | 作らない（数字は選ぶタイルと ± のボタン） |
| 4.9 | MagiListRow | `MagiGroupRow` |
| 4.10 | MagiEditSheet | `DialogHeader`＋共有ボタン＋`W1Shell`（§4.14） |
| 4.11 | MagiColorPickerRow | `ColorPickerDialog` |
| 4.12 | MagiCalendarMonthView | 作らない（月カレンダーは 3.193.0 で撤去、日を選ぶ丸は `CalendarDayNumber`） |
| 4.13 | MagiScreenScaffold | 作らない。大タイトルは `MagiScreenTitle` |
| — | （あとから追加） | `MagiPrimaryButton`・`MagiOutlinedButton`・`MagiTextButton`・`MagiFilterChip`・`RemovableChip`・`MagiAlertDialog`・`MagiNoticeCapsule` |

### 4.5 MagiSegmentedControl ✅（Time Allowances テイスト）
```kotlin
@Composable fun MagiSegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier)
```
- `Surface` を並べた自前の描画（溝＝`surfaceVariant` のカプセル、各セグメントは `Surface(onClick)`）。
- 選択中=白いピル（`surface`）＋`outline` 1dp の輪郭＋太字（リデザイン B段 手順15。淡い面だけでは溝と見分けられない）、各セグメント最小高 48dp。
- 用途: 条件タブの区分（月次条件／職員管理／年間マスター）、希望｜必要人数、表示のかんたん／プロ など。

### 4.6 MagiScoreGauge ✅（Time Allowances の中央大数値）
```kotlin
@Composable fun MagiScoreGauge(score: Int, max: Int = 100, label: String, sub: String? = null)
```
- 中央に大数値（`displaySmall`＝40sp Bold・等幅数字。リデザイン A段 手順6）、下に 8dp の `LinearProgressIndicator(progress=score/max)`。
- 色: score高=green / 中=blue / 低=orange（しきい値は呼び出し側）。
- 用途: 今月タブの総合スコア。

### 4.8 MagiTagChip ✅（Reminders のカテゴリ）
```kotlin
@Composable fun MagiTagChip(text: String, color: Color, leadingIcon: ImageVector? = null)
```
- カプセル / 枠なし / `color.copy(alpha=.14f)` 背景 + `ensureReadable` を通した `color` 文字 / 余白 横 12・縦 8dp（リデザイン A段 手順6 で 1dp の枠を外した）。
- 用途: シフト種別・制約タグ・希望タグ・違反タグ・グループタグ。

### 4.13 画面の外枠と、あとから入れた共通部品
- **大タイトル（リデザイン A段 手順3）**: `MagiScreenTitle(text, modifier)`（`MagiComponents.kt`、`headlineMedium`・`onBackground`・`heading()`）を各タブ本文の先頭（`MagiApp` の縦スクロール列の最初）に置く。上部バーは「MAGI」の文字＋状態の札だけで、画面名は薄い帯に縮んだときだけ出す。タブ切替は本文の 150ms フェードイン。
- **カードの見出し（リデザイン A段 手順4）**: `MagiCardHeader(title, modifier, trailing)`（`MagiComponents.kt`、`titleMedium`・`heading()`＋右端の補助 1 つ）。既存カードは 3.727.162 の手順 7〜13 で置き換えた。島（`MagiGroup`）の見出しは上に 4dp（積んだ島の間 8→12dp）、`ScopeHeaderCard` の副題は `bodySmall`。
- **ボタンの共通ラッパー（リデザイン A段 手順5）**: `MagiPrimaryButton`（塗り）/ `MagiOutlinedButton`（外枠）を `MagiComponents.kt` に新設（capsule・最小の高さ 48dp・labelLarge・横余白 20dp、色は Material の既定）。`MagiTextButton` の形の既定を capsule に（地 onSurface 8% は不変）。画面側の直呼びは 3.727.162 の手順 7〜13 で置き換えた（色つきのボタンなど、直呼びのまま残した物を除く）。
- **チップ・ゲージ・ダイアログ・注記（リデザイン A段 手順6）**: `MagiTagChip` は枠なし・地 14%・余白 横 12/縦 8。`MagiScoreGauge` は数値 `displaySmall`（等幅数字）・バー 8dp。`MagiAlertDialog` は題 `titleLarge`・題と本文の間 16dp。`SectionNote` は面なしの `bodySmall` 1 文。

### 4.14 ポップアップ共有部品 ✅（`Affordance.kt`・全ダイアログ/シート/ピッカーの正典）
```kotlin
@Composable fun DialogHeader(title: String, onClose: () -> Unit, compact: Boolean = false) // タイトル＋右上✕（compact＝長い題を titleMedium に）
@Composable fun DialogConfirmButton(text: String, onClick: () -> Unit, enabled: Boolean = true) // 確定=塗り
@Composable fun DialogDismissButton(onClick: () -> Unit, text: String = "キャンセル")            // 取消=枠線
@Composable fun DialogDangerButton(text: String, onClick: () -> Unit, enabled: Boolean = true)  // 破壊的=⚠＋エラー色
```
- **`DialogHeader`**: `Row[ Text(title, titleLarge, weight 1f) + IconButton(Close) ]`。フォーム系ダイアログ・ボトムシート・ピッカーのタイトルスロットに置き、ドラッグ不要の明示的な閉じる導線を上部に与える（no-drag方針）。単純な確認ダイアログ（削除の確認 等）には付けず素のタイトル。
- **3ボタン**: いずれも `Modifier.heightIn(min = 48.dp)`。`AlertDialog` の `confirmButton`=右・`dismissButton`=左に割り当てることで、Material標準により**確定=右／取消=左**が全画面で固定。`DialogDangerButton` は `Icons.Filled.Warning`(18dp)＋エラー色で破壊的操作（削除/全リセット/すべて削除）に使用。
- **規約**: ダイアログ/シートのボタンに生の `Button`/`TextButton` を直書きしない（左右逆・サイズ不揃い・危険色の付け忘れを防ぐ）。多択（CSV取込の5択等）は `DialogConfirmButton` を縦積みにし、選択肢に✓は付けない（選択であり確定ではない）。縦積みのときは**取消も同じ列の最後に置き、`dismissButton` は使わない**（3.658.0: 縦積みの列と取消を 2 つの枠に分けると、取消が枠線ボタンで横に入り切らず、列の 2 段目と重なった＝実機の「複数人の入れ替え」の［相談事項に登録］と［やめる］）。
- **フォーム外殻 `W1Shell`**(`Ws1Editor.kt`): `AlertDialog`＋縦スクロール本文の共通殻。`DialogHeader`＋3ボタンを内包し、シフト/グループ/スタッフ/一括追加の各フォームで共有。
- 適用: 全 `AlertDialog`（約10箇所）＋`W1Shell`（フォーム4種）＋ボトムシート2種（`ShiftPickerSheet`/`WishBulkSheet`）＋ピッカー（色/職員）＝**全ポップアップ**。

---

## 5. 画面反映（**いま画面にある構成**）

> **§5 は現物だけ**を書く。
> 撤去した部品の名前は `>` 引用で「存在しない」と明示して残す（旧記述をそのまま消すと、
> 古い版を読んだ人が「あるはずのものが無い」と探し直すため）。

> 下図は **6 月の見た目の古い見本**（道具で描いた絵。実機の写真ではない）。色・タブ・カードの並びは今と違い、
> カレンダーの表示はもう無い。今の画面の正は本文と `docs/screen_spec.md`。`tools/mock_render_dogfood.py`（要 `pip install pillow`）で再生成できる
> （出力先 `docs/screens/`）。運用フロー **初期解 → 手動修正 → 最適化** をたどって検証した版。

| 画面 | 図 |
|---|---|
| ① ホーム | ![ホーム](screens/01_home.png) |
| ② 勤務表 7日 | ![勤務表7日](screens/02_schedule7.png) |
| ③ シフト選択シート | ![シフト選択](screens/03_picker.png) |
| ④ カレンダー月表示 | ![カレンダー](screens/04_calendar.png) |
| ⑤ 確認ダイアログ | ![ダイアログ](screens/05_dialog.png) |

### 5.1 ホーム ✅
`InterruptedBanner` → `OperatorNextActionCard`(思考誘導＝主導線・`GuidedFixDialog` へ) →
`LiveScheduleCard`(実行中の途中経過) → `AnalysisCauseCard` → `FixSuggestionCard` → `SettingIssuesCard` → 「くわしい診断」（`UnfixableReasonsCard` ほか）→
`AlternativesCard`。
[3.483.0] でき具合の括弧は5分岐（`homeRemainingLabel`: 必須>0 は件数を札に任せて何も添えない（希望どうしのぶつかりが M>0 なら「必須のうち希望のまま M件」＝`UiState.hardWishConflict`、`V6SanityPort.wishConflictHardShare`）／人手不足「人員不足の日 残りN日」／必須0で件数の要調整あり「要調整 N件」（件で数える族だけ）／公平化・曜日の偏りの pt だけ「残りは偏りのみ」／「解消済み」）、
実行中はでき具合行を出さず進捗行だけ。必須違反が残り、人手不足がないときは「なおし方を見る」の大ボタンを出さない（AI提案に一本化）。
`AlternativesCard` はセグメントの下に全案の要約を常時列挙。
> 旧記述の `StatusHero` / `SummaryCard` / `ActionCard` / `QuickActionGrid` は**いずれも存在しない**
> （3.112.0 の冗長性削減で撤去。MagiApp.kt の該当箇所に撤去理由がコメントで残っている）。

![ホーム](screens/01_home.png)

状態バッジ（配布可/要確認/実行中）・満足度・**人員不足の原因**（充足不可/充足可能を `MagiTagChip` で明示）
までをひと目で提示し、下部コマンドバーの「最適化する」へ親指誘導。

### 5.2 勤務表 ✅
[3.648.0/3.650.0] `ScheduleToolsCard`（1 行。必須の数は上部の札だけ、3.727.175: 「要確認 Nか所」・種別フィルタのチップ＋［集中］＋［違反の日を順に見る］・枠と印の短い一覧
［凡例］の `LegendSheet`・［検索］） → `ScheduleGrid`(`MagiFlatGrid`、左上は見えている日の範囲) →
`WishActionsRow`（［希望を反映する］［希望の一括操作］、集計の上） → `TallyCard`(**既定は展開**＝3.514.0。3.648.0 の折りたたみは 3.650.0 で戻した。
職員別/日別を `MagiSegmentedControl` で切替。[3.651.0] 見出し行は `StickyHeaderTable` で本体の上端に留める＝日ヘッダと同じ手。
条件タブ「回数（1人あたり）」の `StaffShiftMatrixCard` は目標(apt)編集も兼ねる別ビューとして併存)。
旧 `ViolationFilterBar`・`SearchLegendBar`・`WishApplyCard` は廃止。
セル編集は `CellEditSheet`（画面下の固定パネル・固定配置のシフトボタン、2026-09-25）。シフト色は §1.3。
[3.481.0] **日ヘッダは縦スクロールで画面上端に留まる**（`MagiFlatGrid` のヘッダ行を本体と `hScroll` 共有の独立行にし、
ビューポート上端との差分だけ `graphicsLayer` で平行移動。位置はスクロール量から出す＝`StickyBody`、3.727.204）。**週送り(前週/次週)と違反ナビ(＜前の違反/次の違反＞)は
`Scaffold` 下部バー（`ScheduleCommandBar`＝64dp の 1 本、旧 `ScheduleNavBar`＋`BottomCommandBar`、勤務表タブ表示中のみ）に常駐**＝スクロール位置に
関係なく親指で押せる（3.444.0 の「グリッド下」配置から引き上げ。状態は `ScheduleNavState`）。右端まで送ると最終週（端数の週も）になり、それ以上は[週▶]が押せない。
[3.648.0] グリッドが画面の外（集計を読んでいる途中）で押すと、まずグリッドの上端へ戻す（`revealGrid`）。
縦スクロールは**タブごと**に持つ。今月の「勤務表で見る」は注目セルの日へ横に、行へ縦に（固定した日ヘッダの下へ）動かす。
違反は**3段階の非色手がかり**（必須=実線 / 重いソフト=破線 / 軽いソフト=右上の角マーク・3.99.0）＋
凡例 `ViolationLegend`。セル幅は「1週間(7日)が名前列と同時に収まる」よう動的計算（3.100.0）。
> 旧記述の**表示切替セグメント(7日/カレンダー/1ヶ月)と `MagiCalendarMonthView`/`DayShiftCell`/
> `ShiftEventPill` は存在しない**（§4.12 と同じ訂正。月全体の俯瞰=E5 はユーザーの明示 go まで保留）。

![勤務表7日](screens/02_schedule7.png)
![シフト選択](screens/03_picker.png)
![カレンダー](screens/04_calendar.png)

### 5.3 編集 🟡
3サブタブ **月次条件（毎月）／職員管理（随時）／年間マスター（制度変更時）**（`MagiSegmentedControl`→`editScope`。
3.114.0 で「いつ触るか」で再編。旧: 今月の調整／シフト希望／基本マスター）。年間マスターは**5節に集約**（①シフト・グループ ②スキルグループ ③回数[目標/個人/グループ] ④人数と組み合わせ[C41/C42/C41s/C42s] ⑤並び・くり返し[cons系]）。各節先頭に `SectionNote`。フォーム/ダイアログは `DialogHeader`＋共有3ボタンで統一（§4.14）。`TableActionsGroup`✅（3.648.0 で勤務表タブの希望の 2 操作を 1 行に。旧 `WishApplyCard`）。一覧の `MagiListRow` 化は段階移行。
[3.482.0] **職員の一覧・入退職・所属・スキル割当は「職員管理」ドアだけ**（年間マスター①の職員節と②の「職員のスキル割当」は撤去＝3.114.0 の「併存」を上書き）。
①の見出しは日本語のみ（旧 LOADOUT/ARSENAL/SQUAD/PARTY/MATRIX の英語コードネームは撤去）。
⑤の並び4族は**起点シフトごとのチップ**（`SeqFamilyGrouped`＝「【Dﾃ の次の日】[B4 ×][A4 ×]… ＋追加」）で集約表示し、同じ並びの重複は追加/変更ダイアログの入口で拒否（族をまたぐ同一の並びも）。
「勤務表をつくる」の作成導線は固定フッター（`BottomCommandBar`）の1か所（月次チェックリストのボタンと「ホームで作成」の案内文は撤去）。
③の回数マトリクスのセルは**2行**（1行目=現在値、2行目=上下限 `10〜10`／`〜0`／`=5` または `目標5`）＋省略記号。
[3.483.0] `SetupGuideCard`（初期設定の手順）は月次条件では「次の一手」だけ。月次チェックリストの入力診断は行タップでその場に展開。
①の期間節は「期間の日数（月単位以外の特殊な期間用）」（対象の月は月次条件の「対象の月」）。担当可否は「グループ × シフト：担当できるか」、
回数マトリクスは「職員 × シフト：月に何回か」の副題で区別し、警告は「目標の合計N回 ＞ 上限M回」の1式・フッター左列に「計 実績/目標」。
⑤の並び見出しは族で出し分け（「【X の次の日に禁止／守るとよい／推奨／は避ける】」）、末尾は「新しい起点で追加」。
同じ起点の並び（2 種類以上のシフト）が2本以上ある守る/推奨には「どれか1つができていれば、その日は違反になりません」を添える（3.727.177）。
記号1つだけの並びは起点の見出しに入れず「X（1つだけ）」の行で出し、禁止の並びでは「X をどの日にも置けなくします」と添える。
職員管理のスキル▼は2行目（グループの横）。

![ダイアログ](screens/05_dialog.png)

### 5.4 今月タブの診断（旧「分析」）🟡
一般/プロの切替は設定タブの「表示」。いまの構成は 1 つ下の [3.727.152]・[3.727.185] の行、`ViolationHubCard` は撤去済み。以下は当時の構成:
**`ViolationHubCard`**（3.459.0＝旧`ConfirmListCard`/`AttentionCardsSection`/
`BreakdownCard`の3枚を統合。①見出し＋設定見直し件数 ②勤務表タブと共有するE7族フィルタ(6バケツ) ③一覧／
日別・人別／内訳の3ビューを切り替えるセグメント。各ビューの中身は`ConfirmListBody`(箇所単位・重大度リスト)/
`AttentionBody`(日別・人別＋「要確認のみ」トグル)/`BreakdownBody`(**違反内訳=全24種/100%**・fair/weekly含む・
「重大のみ」トグル)へロジック不変で分割）/ `FixSuggestionCard`(1手提案。3.483.0: 結果あり＆必須>0なら自動で探索＝ホームと同じ挙動)。
プロ時のみ `V6DashboardCard`。[3.483.0] `AnalysisTriageCard` 末尾の「▶ 勤務表をつくる」は撤去（固定フッターに一本化）。
[3.727.152] 今月タブは ①何が起きているか（`AnalysisStateCard`）→ ②なぜ起きているか（`AnalysisCauseCard`・`HardCauseCard`・`OversightCard`）→ ③どう直すか（`AiGuideCard`・`FixSuggestionCard`）の 3 段（段の見出し `AnalysisStage`）。`AnalysisTriageCard` は 2 枚に分けて撤去。3.727.185 で `HardCauseCard` は `AnalysisCauseCard` の中へ、`AiGuideCard` は主カードの［ほかの候補］へ。
> 旧記述の `OverviewDashboard` / `CheckSummaryView` / `BottleneckCard` は**いずれも撤去済み**
> （3.83.0・3.286.0・3.103.1。`AttentionCardsSection` と `ConfirmListCard` が上位互換だったが、
> その2枚と`BreakdownCard`も3.459.0で`ViolationHubCard`へ統合済み）。
> `WeightTableCard`（直す優先順位）は 3.127.0 で**設定タブへ移動**した。

### 5.5 設定 ✅
外観(`AppearanceCard`：片手モード ＋ かんたん/プロ。**テーマ選択は 3.121.0 で撤去したまま。配色は B段の明 1 つ（2026-12-22 に D8 解除）**) /
シフトの表示色(`ShiftColorCard`) / 違反種別の色(`ColorSettingsView`。3.483.0: 基準色2チップを常時、24種の族別チップは既定で折りたたみ) / 直す優先順位(`WeightTableCard`) /
**最適化設定**(`SettingsCard`：並列・時間予算・計算方式・仕上げ最適化・版表示) /
データ(`DataActionsCard`：JSON/CSV入出力・コンポーネント別出力) /
詳細設定(`AdvancedSettingsSection`・折りたたみ・既定=閉：並列ワーカー/ネイティブ加速/Kotlin照合/
仕上げ最適化などの調整とログの確認・出力)。
**設定の重複を排除（v3.8）**：計算方式/ログの二重表示を解消（旧 FlagsView・トップの OperatorLogView を撤去）、カード見出しを `titleMedium` に統一。

---

## 6. 必須の操作原則（テイスト導入時の品質ゲート）

1. タップ領域は広く（最小 48dp、リスト行56dp、カレンダー日セル64dp）。
2. 情報を詰め込みすぎない（カード内は1カード1テーマ、セクション間 `section`20dp）。
3. 色に意味を持たせる（§1.2 の意味付けを逸脱しない）。
4. 進捗は必ず視覚化（実行中=blue、`MagiScoreGauge`/`LinearProgressIndicator`）。
5. リストは静かに、重要数値は強く（`displaySmall`）。
6. Androidらしい操作を壊さない（ボトムシート・触覚・スワイプ・OSファイルピッカーを維持）。

---

## 7. 実装メモ

- 一次ソースは Material3 テーマ。`MagiTokens`（`MagiAccent` / `MagiSpacing` / `shiftAccentFallback`）だけを追加し、
  `MagiColors/MagiShapes/MagiTypography` 相当は `MaterialTheme.*` を直接参照する（二重管理を避ける）。
- 新規コンポーネントは `com.magi.app.ui.components` に集約し、画面は段階移行（churn最小）。
- `Surface(onClick=…)` 等 `@ExperimentalMaterial3Api` を使う箇所は明示 opt-in。
- lint は release で非ゲート化済（個人テスト用）。配布版にするときは `checkReleaseBuilds` を戻す。

---

## ユニバーサルデザイン／HCI の根拠（論文・規格にもとづく設計原則）

スマホ特化・指1本・中学生ITレベルのオペレーターという要件を、確立した文献・規格に対応づけて担保する。
各原則は「根拠 → 実装での担保」の形で記す（ドッグフーディングのチェック観点でもある）。

1. **タッチ標的の大きさ（Fitts の法則 / WCAG 2.5.5 / Material）**
   - 根拠: Fitts (1954) "The information capacity of the human motor system…"; WCAG 2.1 SC 2.5.5 Target Size (44×44 CSS px); Material 3 は最小 48dp。
   - 担保: 主要な操作は `heightIn(min = 48.dp)`／56dp。Material3 は `TextButton`/`IconButton` に 48dp の最小インタラクティブ領域を既定で強制。勤務表セルは 52〜58dp。

2. **選択肢を減らす（Hick–Hyman の法則）**
   - 根拠: Hick (1952), Hyman (1953) — 選択肢数に応じて決定時間が対数的に増える。
   - 担保: 思考誘導ホームは **大ボタン1つ＋控えめな補助1つ**。1画面1目的。詳細は折りたたみ（詳細設定）に隔離。

3. **親指ゾーン／片手操作（モバイル到達性）**
   - 根拠: Hoober & Berkman (2011) "Designing Mobile Interfaces"; Hoober のタッチ実地調査（親指中心・画面下部が到達容易）。
   - 担保: 主操作は**下端の固定コマンドバー**。`片手で使う` トグルで内容を下方へ寄せる。横スクロール必須を作らない（勤務表は1週間ずつ）。

4. **色だけに頼らない（WCAG 1.4.1 / 色覚多様性）**
   - 根拠: WCAG 2.1 SC 1.4.1 Use of Color; Color Universal Design (CUDO)。
   - 担保: 違反は色＋**形**（必須=実線枠＋塗りドット／要調整=破線枠＋中空リングドット）＋凡例。配色は明 1 つ（`docs/DESIGN.md` §3.1）。

5. **コントラスト（WCAG 1.4.3）**
   - 根拠: WCAG 2.1 SC 1.4.3 Contrast (Minimum) 4.5:1（本文）。
   - 担保: 各コンテナに対応する `on*` 前景色（Material3 ロール）を使用。状態色は緑/黄/赤＋十分な前景コントラスト。

6. **スクリーンリーダー対応（WCAG 4.1.2 / 1.1.1）**
   - 根拠: WCAG 2.1 SC 4.1.2 Name, Role, Value; 1.1.1 Non-text Content。
   - 担保: 勤務表セルに `contentDescription`（例「7/28(水) シフト Dﾃ・必須違反、タップで変更」）。アイコンボタンに説明、装飾は `contentDescription = null`。

7. **テキストの可読・リフロー（WCAG 1.4.4 / 1.4.10）**
   - 根拠: WCAG 2.1 SC 1.4.4 Resize Text, 1.4.10 Reflow。
   - 担保: 重要な状態文は省略せず折り返す（Compose は内容に合わせて高さ可変）。固定高での切り詰めを避ける。

8. **一貫性と標準（Nielsen ヒューリスティクス #4, #6）**
   - 根拠: Nielsen (1994) "Enhancing the explanatory power of usability heuristics" — 一貫性と標準／記憶より認識。
   - 担保: 全画面で同一のカード様式・ボトムナビ・トップバー・余白・用語（必須違反／でき具合／コンピューターが組んでいます）・状態色を統一。

9. **認知負荷の最小化（Sweller / 漸進的開示）**
   - 根拠: Sweller (1988) Cognitive Load Theory; Progressive Disclosure（Nielsen）。
   - 担保: 専門記号（c3n/covU/ALNS 等）は画面に出さず、上級/開発項目は詳細設定へ。思考誘導で「次の一手」だけを提示。

10. **グループ化（ゲシュタルト：近接・類同）**
    - 根拠: Wertheimer (1923) ゲシュタルト原理。
    - 担保: 関連項目はカードで近接配置、同種は同形・同色（違反内訳の重大度別チップ等）。

> 検証: 上記 1–10 を「全画面ドッグフーディング」のチェックリストとして用いる（`tools/mock_render_current.py`（要 `pip install pillow`）でトークン忠実モックを生成して点検）。

---

## カラーテイスト：Daily Planner 調（2026-06-14）

デイリープランナー系アプリに共通する「穏やか・温かい・余白多め」のテイストを、固有ブランド資産は複製せず**自前のトークンとして再構成**して取り入れた（介護現場・非技術オペレーターの安心感に合致）。

- **ライト**：地＝温かいクリーム紙 `#F7F2EA`、カード＝白 `#FFFFFF`、文字＝温かいチャコール `#3A352F`（純黒を避ける）。
  主操作＝落ち着いたダスティブルー `#4E6FC2`、補助＝やわらかラベンダー `#7E79C0`、成功＝穏やかセージ `#3DA776`、
  注意＝温かい赤 `#DE5A52`、罫＝温かい淡色 `#E8E0D4`。
- **ダーク**：地/面を温かいチャコール（`#18161A`/`#221F24`）、文字 `#EDE8E0`。アクセントは従来踏襲。
- **高コントラスト(UD)**：アクセシビリティ優先のため**変更しない**（純白地・高コントラスト維持）。→ 2026-12-22 利用者決定で UD 配色は廃止し、B段の明 1 つに置き換えた（`docs/DESIGN.md` §3.1）。
- 形（カード20dp・タイル24dp・ピル）と書体（見出し大・本文静か）は既存が既にプランナー調のため踏襲。
- **意味色は不変**（緑=OK / 赤=注意 / 青=主操作）。違反の非色手がかり（実線/破線＋ドット）も維持。
- 実装は `MainActivity.MagiTheme` の `lightColorScheme`/`darkColorScheme` のみ。シフトセル色（`MagiAccent`/`ShiftAppearance.resolveShiftColor`）は判別性維持のため据え置き。

---

## Material 3 トーナル配色への準拠（2026-06-14）

「Daily Planner 調」を**手選びのサブセット**から、**Material 3 のトーナル・カラーシステム**（Material Theme Builder 相当）へ作り直し、全ロールを種色から導出してアクセシビリティを実測担保した。

- **種色**：主＝ダスティブルー、副＝ラベンダー、三次＝セージ、誤＝M3標準レッド。**ニュートラルを暖色（クリーム）へ傾けて**プランナーの温かさを表現。
- **全ロールを定義**：`primary/secondary/tertiary/error` ＋各 `container/on*`、`surface` と **`surfaceContainerLowest…Highest` / `surfaceBright/Dim`**、`surfaceVariant`、`outline/outlineVariant`、`inverseSurface/inverseOnSurface/inversePrimary`、`surfaceTint`、`scrim`。カードや段差は**トーナル・エレベーション**（白の段差でなく同系トーンの層）で表現。
- **コントラスト実測（WCAG/M3）**：本文ペア（on*/コンテナ・surface）はすべて **4.5:1 以上**、UI ペア（primary/surface・outline/surface）は **3:1 以上** を満たすことを検証済み。
  - ライト例：onSurface/surface=15.5、onPrimary/primary=5.6、primary/surface=5.3、outline/surface=4.2、各 onContainer/container=12〜13。
  - ダーク例：すべて 5.5〜14.4。
- **高コントラスト(UD)テーマ**は最大アクセシビリティ用途として独立維持（変更なし）。→ 2026-12-22 に廃止（同上）。
- 実装は `MainActivity.MagiTheme` の `lightColorScheme`/`darkColorScheme`。検証スクリプトの考え方は Material Design Color Tool / M3 ガイドラインのコントラスト基準に準拠。

### 状態色のロール対応（M3 完遂・2026-06-14）
思考誘導カード等の状態色を、ハードコードからテーマロール／集約トークンへ統一：
- **主操作/実行中** → `primaryContainer`、**成功（配れます）** → `tertiaryContainer`、**埋められない** → `errorContainer`（いずれもテーマロール）。
- **警告（もう少し）** は M3 に warning ロールが無いため `magiWarnColors()`（`MagiTokens`）に集約。surface の明るさで明/暗を判定し、明=淡アンバー#FBEAD0/#6B4E00（実測6.55:1）、暗=#5B4300/#FBEAD0（7.91:1）。`RiskChip` の不足1件もこのトークンを使用。
- これで状態色はすべて「テーマロール or 文書化された独自セマンティック」になり、散在ハードコードを解消。
