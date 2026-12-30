# MAGI DESIGN.md — デザイン憲法（人にも AI にも読める）

> melta-ui（@tsubotax, https://github.com/tsubotax/melta-ui）の「AI-Ready Design System」思想を
> Jetpack Compose / Material 3 に翻案した MAGI の**デザイン憲法**。melta-ui は Tailwind 前提のため
> *クラス*ではなく*方法*（憲法＋トークン＋禁止事項＋検証ハーネス）を移植する。
>
> **一次ソース**：色/タイポ/角丸＝`MainActivity.MagiTheme`、意味色/シフト色/余白＝`MagiTokens.kt`。
> 本書はそれらの**意図と判断基準**を自然言語で固定する層（＝melta の DESIGN.md 相当）。
> 検証ハーネス＝`tools/design_lint.py`（禁止事項を機械チェック）。

## 1. ブランド identity ＝「Ward（病棟）」
看護師/スタッフが**毎日・片手一本指**で使う professional な道具。目指す質感は
**「静かで正確、信頼できる」＝ clinical calm**。装飾より可読と一目性を優先する。

- **紙**：冷たいクリニカルペーパー（寒色寄りの白 `#F4F7F7`）。旧・暖色クリームから刷新。
- **主色**：ディープティール `#0E6E63`（医療的な落ち着き・確信）。旧・ダスティブルーから刷新。
- **幾何**：同心の角（2026-10-29、iOS 26 から）＝カードの中の面 10dp・カード 26dp（10＋余白 16）・シート 28dp、1 行の操作の札はカプセル（`CornerMetrics`・`MagiCorners.capsule`）。
- **本文インク**：純黒を使わず暖色寄りの濃インク `#171D1C`（目が疲れない）。

## 2. 原則（melta-ui 由来）
1. **トークンが唯一の真実源**：色・角丸・余白・タイポは Theme/Tokens 経由で使う。画面に生値を撒かない。
2. **純黒を本文/背景に使わない**：`onSurface` 等のトークン（暖色寄り濃インク）を使う。純黒 `#000000` は
   `scrim` だけ（旧 UD 配色の黒い文字・黒い輪郭は 2026-12-22 の B段の配色で無くなった）。
3. **重い影を使わない**：階層は「境界（outline）＋ surface トーン（surfaceContainer*）」で作る。
   影は最小限（`Card` の既定 tonalElevation 程度）に留める。
4. **意味で色を選ぶ**：赤=必須(error)／橙=要調整(warn/amber)／緑=成功(tertiary)／灰=情報。
   重大度は色に依存させず、記号（▼不足/▲過剰/⚡窓/破線）でも冗長化する（色覚多様性）。
5. **コントラストを満たす**：本文/on* は 4.5:1 以上、UI（outline/container/大文字）は 3:1 以上。アクセント色の白地での比（3.719.0）:

   | 色 | 値 | 白地 #FFFFFF | #E5E5E5（旧 UD のカード地） | 用途 |
   |---|---|---|---|---|
   | `MagiAccent.orange`＝要調整の既定色 | `#B86E00` | 3.99:1 | 3.16:1 | 要調整の札・バッジ・枠（旧 #E08A1E 2.68:1／#F59E0B 2.15:1 は不足） |
   | `MagiAccent.red` | `#D23B34` | 4.76:1 | 3.78:1 | 重大違反・NG |
   | `MagiAccent.green` | `#2E9E62` | 3.40:1 | 2.70:1 | 成功（文字は tertiary を使う） |
   | `MagiAccent.blueText` | `#2A5DB0` | 6.38:1 | 5.07:1 | 文字に使う青 |

   数は `A11y.kt` の `contrastRatio` と同じ式で計算（テストで見張るのは orange の行だけ＝`Review3719Test`。ほかの行の色を変えたら表も計算し直す）。表示のみ＝保存済みのユーザー指定色は不変。
   勤務表は白い面の上に、シフトの色を面の色へ半分なじませた淡い塗り（`shiftTile`）で描く。隣との切り分けは行の線と 4dp のすき間が持ち、淡い色だけに輪郭を足すことはしない（3.727.174。輪郭が要る人は設定の「セルの枠線」）。
6. **一目性 > 密度、ただし数値は最大**：見出しは静か、数値（件数・回数）は大きく。
7. **スコアリング不変**：デザイン変更は表示のみ。重み/データ/目的関数に触れない（HF77）。
8. **一覧は島で組む**（3.727.62、Apple の inset grouped list の配置だけを借りる。色はテーマのトークンのまま）：見出しは島の外の上、
   島は既存の `MagiGroup`（設定の一覧と同じ入れ物）、行の間は左 16dp を空けた細い区切り線、行は 48dp 以上。行全体のタップ＝開く（右端「›」）、
   削除は右端の赤い文字、追加は島のいちばん下の「＋ ○○」。部品は `GroupedList.kt`（`GroupedSection`/`GroupedRow`/`GroupedAddRow`/`GroupedDeleteButton`）。
   1 つを選ぶ設定は、2〜3 択の短い語＝`MagiSegmentedControl`、4 択以上か語が長い＝`ChoiceRows`（選んだ行の右端に ✓）。スイッチは行の右端。
   今月タブの診断の札の見出しは `TileTitle`（小さめの太字・必須＝error・他＝primary）。
   カードの地は島と同じ（`magiCardColors()`＝surfaceContainer。意味の色を持つカードだけ別）。
   カードの中に島、島の中にカードを置かない（箱の中の箱）。カードの中の一覧は `GroupedSection(inCard = true)`＝行と区切り線だけ。
   適用済み：条件タブ ①期間・シフト種別・グループ、②スキルグループ・③グループ一括設定・④人数と組み合わせ・⑤並び・期間の制約、日別の必要人数（例外）一覧。

## 3. トークン参照
### 3.1 色（`MainActivity.MagiTheme` = Material3 colorScheme）
**2026-12-22 利用者決定で D8（外観は UD 固定）を解除し、リデザイン B段の配色を入れた（手順15）。** 配色は明 1 つ＝紙色の地に白いカード、
主色はディープティール、文字は純黒でない濃インク。`MagiTheme(mode)` の呼び出しは 3 の 2 箇所（`MainActivity`・`BubbleActivity`）のままで、
3 も 0・1 も明になる。端末の暗い設定には追従しない。**暗は値の定義だけ**（`mode=2` を渡す呼び出しは無い＝配線は 2026-12-22 に見送り）。配色を選ぶ UI は無い。

| ロール | 明 | 暗（定義のみ） | 用途 |
|---|---|---|---|
| `background` | `#F4F7F7` | `#0E1514` | 紙色の地（上部バー・勤務表の固定見出しも同じ面） |
| `surface`／`surfaceContainerLowest`／`surfaceContainer` | `#FFFFFF` | `#161D1B`／`#161D1B`／`#1A211F` | カード・島の面 |
| `surfaceContainerLow`／`High`／`Highest` | `#F1F5F4`／`#E8EEEC`／`#E0E7E4` | `#161D1B`／`#252B2A`／`#2F3634` | 段差・シートとダイアログの面（`surfaceContainerLow`。白い島・カードとは 1.10:1）・下部タブの帯・違反なしの行 |
| `surfaceVariant` | `#E8EEEC` | `#3F4947` | 副次面・セグメントの溝 |
| `onSurface`／`onBackground` | `#171D1C` | `#DDE4E1` | 本文（純黒不使用） |
| `onSurfaceVariant` | `#4A5553` | `#BEC9C6` | 補助テキスト |
| `primary`／`onPrimary` | `#0E6E63`／`#FFFFFF` | `#86D6C9`／`#00382F` | 主操作・実行中・選択 |
| `primaryContainer`／on | `#D6EEEA`／`#00201C` | `#005046`／`#A7F2E6` | 淡い強調の面（これだけで選択を示さない＝白地と 1.22:1） |
| `secondary`／container／on | `#4A6360`／`#E3EEEB`／`#05201C` | `#B1CCC7`／`#334B47`／`#CDE8E3` | 補助 |
| `tertiary`／container／on | `#2F6B3F`／`#D3EFD0`／`#002200` | `#A3D397`／`#26501F`／`#BFF0AF` | 成功／配布可 |
| `error`／`onError`／container／on | `#B3261E`／`#FFFFFF`／`#F9DEDC`／`#410E0B` | `#FFB4AB`／`#690005`／`#93000A`／`#FFDAD6` | 重大違反（必須） |
| `outline` | `#6F7977` | `#8B9593` | **操作部品の輪郭・意味のある線と印** |
| `outlineVariant` | `#DDE4E2` | `#3F4947` | **装飾の区切りだけ**（島の行の間・ダイアログの線・暦の週の線） |
| `inverseSurface`／`inverseOnSurface`／`inversePrimary` | `#2B3231`／`#ECF2F0`／`#86D6C9` | `#DDE4E1`／`#2B3231`／`#0E6E63` | スナックバー |

**検算（`ui/A11y.kt` の `contrastRatio` と同じ式を python で再計算、2026-12-22）**
- 明・本文 4.5:1: 全ての on* と地の組、`onSurface`・`onSurfaceVariant`・`primary`・`error`・`tertiary`・`secondary` と 7 つの面
  （background・surface・surfaceContainer・Low・High・Highest・surfaceVariant）の全ての組が 4.5:1 以上。最小は `primary`／`surfaceContainerHighest` 4.88。
- 明・輪郭 3:1: `outline` は白地 4.49・background 4.17・`surfaceContainerHighest` 3.57（全ての面で 3:1 以上）。仕様の値のまま直した値は無い。
- 暗（定義のみ）: 仕様の `outline #899391` は `surfaceVariant` と 2.95:1 で 3:1 に届かないため、満たす最も近い `#8B9593`（3.02:1）にした。他は仕様のまま全て満たす。
- **面どうしは近い**（白いカード／紙色の地 1.08:1、白／`surfaceVariant` 1.18:1、`primaryContainer`／`surfaceContainerHigh` 1.03:1、`outlineVariant`／白 1.29:1）。
  よって次を規則にする:
  - 意味のある枠・線・印は `outline`（`outlineVariant` は飾りの区切りだけ）。手順15 で付け替えた所＝下部タブの帯の境界、勤務表の操作の束のカプセル、
    固定の見出しの境目の線、違反の無いセルの輪郭（`plainBorder`、設定で選んだときだけ）、グループの変わり目の行の線、回数マトリクスのセルの枠、凡例の見本の枠、色見本（`Swatch`）の枠、
    絞り込みチップ（0 件）の輪郭、ホームの日の帯の「問題なし」の点。日別の必要人数の未設定「—」は文字なので `onSurfaceVariant`。
  - 選択を淡い面だけで示さない。セグメント（`MagiSegmentedControl`）の選択＝白いピル＋`outline` 1dp の輪郭（溝と 3.82:1）＋太字。
    下部タブの選択＝`primary` のカプセル＋`onPrimary` のアイコン（帯の地と 5.21:1）＋`primary` のラベル。
    問題一覧の選んだ行（`ProblemItemRow`）＝`primaryContainer` の地＋`primary` 2dp の枠。選べる札（`MagiFilterChip`＝色指定なしの FilterChip の共通の包み）＝
    選択は `primary` 2dp の枠、非選択は `outline` 1dp の枠（絞り込みチップ `BucketChip` も選択は `primary` 2dp・非選択は `outline` 1dp）。
- アクセント色（`MagiAccent`・不変）は紙色の地 `#F4F7F7` の上では白地より少し下がる（orange 3.70・red 4.41・green 3.15・gray 2.79・blueText 5.92）。
  カード（白）の上では §2-5 の表のまま。地の上に直接置くアクセントの文字は `blueText`・テーマロールを使う（問題の行の札「希望のまま」は `magiWarnColors` の文字色＝白 7.74・シートの地 7.04・選んだ行 6.36）。
- 補助のボタン（`MagiTextButton`）の地は `onSurface` 8% を面に重ねた色。既定の文字色 `primary` は白 5.22・紙色 4.87・`surfaceContainerLow` 4.78 だが、色付きの面では 4.5:1 を割る
  （`secondaryContainer` 4.41・要調整の面 4.45・`primaryContainer` 4.32・`tertiaryContainer` 4.25・`errorContainer` 4.14）ので、色付きの面の上では `contentColor` にその面の on* 色を渡す
  （同じ地で `onSecondaryContainer` 12.30・要調整の文字色 5.63・`onTertiaryContainer` 11.86・`onErrorContainer` 10.99）。
- 今月タブの数値ヒーローの一文は段落を `bodyLarge`（行高は未指定）にし、「必須」の数字だけに `displaySmall` の大きさを掛ける（折り返した行が 46sp の行高にならない）。

### 3.2 意味色・シフト色（`MagiTokens.kt`）
- `magiWarnColors()`＝要調整（amber container/onContainer、テーマ明暗で切替）。
- `magiSeverityColors(severity)`＝セル編集シートの 1 行の状態（背景・アイコン・文字）。必須＝`errorContainer`/`error`、要調整＝`magiWarnColors`＋橙のアイコン、
  違反なし＝`surfaceContainerHighest`。生の色値は持たずテーマロールから明暗を得る（2026-09-25）。
- `MagiMarks`＝勤務表の違反の印の太さ（必須の実線 3dp／要調整の破線 2dp・角 10dp）。必須が先に目に入るよう太さで差を付け、色はユーザーの違反色と surface のハローのまま。
  拡張希望の×は `extCross`（9dp）の枠に線で描く（3.651.0。文字の「×」は行の高さで下へ伸び、中央の記号に接した）。
- `MagiAccent`＝シフト/違反アクセント（blue/green/orange/purple/pink/red/gray）。**7 色の色相位置は固定**（機能色＝
  認識性を保つ）。3.89.0 で "Ward" 地に馴染むよう一段深い「診療チャート」調へ調和（ネオン Tailwind-500 系から更新）。
  **保存済みのユーザー指定シフト色は不変**（既定パレット＋直接使用アクセントのみ更新）。
  文字に使う青は `blueText`（#2A5DB0、白いカードで 6.38:1・紙色の地で 5.92:1。`blue` は紙色の地で 4.42:1＝文字に足りない。パレット `all` には入れない、3.657.0）。
- `ensureReadable(bg, preferred)`＝ユーザー指定色が背景に対し 4.5:1 未満なら黒/白へフォールバック（描画時のみ・保存値不変）。

### 3.3 タイポ（`MagiTheme` Typography）
見出し静か・本文底上げ（最小 14sp）・数値最大。`sp` はシステム文字サイズに追従。
**文字サイズ追従（3.719.0 視覚弱点者対応 第1便）**: 1 行＋「…」で切る文（名前・ホームの主/補助ボタン・上バーの状態・問題一覧の行・
シートの対象の行）は `a11yMaxLines(fontScale)`＝拡大 1.3× 以上で 2 行。ホームの主ボタンの 18 字は `18 ÷ 倍率`、かつ端末の幅に 1 行で入る長さ（`fitsHomeButton`。`homeTargetLabel`・`homeOpenFirstLabel`）。
字が込むとき（文字の倍率×360÷画面の幅 dp が 1.1 以上。幅 360dp で 1.15×、411dp で 1.3×、320dp は等倍から。`a11yStacks`、3.727.191）は横並びを縦に積む: 月えらび・今月の流れ（2 つずつ 2 段）・残っている問題の行・勤務表の名前と ▼▲。勤務表の名前の字は 4 文字が 1 行に入る所で止め、下のバーの印（▶ ■）は外す。
文字を入れる固定高は `heightIn(min=)`（シフトの色チップ 32dp・カレンダーの日 64dp）。勤務表の記号は `(セル幅−4dp)/2` を上限に `15dp×倍率`、
行・日ヘッダの高さは 1.3× まで寸法不変、それ以上は比例（`ScheduleLayoutMetrics.growth`、2.0× で止める）。セルの幅は倍率に関わらず 7 日が収まる幅（3.727.175）。
`display/headline`＝数値ヒーロー、`title`＝カード見出し、`body`＝説明、`label`＝チップ/凡例。
**見出し・数値の役（リデザイン A段）**: `displaySmall` 40 Bold/46＝数値ヒーロー ／ `headlineMedium` 28 Bold/34＝各タブの画面名 ／
`headlineSmall` 24 Bold/30＝カード内の主数値 ／ `titleLarge` 22 SemiBold/28＝ダイアログ・シートの題 ／ `titleMedium` 18 SemiBold/24＝章。
`displaySmall`・`headlineSmall` は等幅数字（`fontFeatureSettings = "tnum"`）。本文・ラベルの中の数値をそろえるときは `TextStyle.tabular()`（`MagiTokens.kt`）。
**編集カード内の階層は意味で決める**（3.515.4、実機報告「フォントサイズがバラツキある」）:
章（カード見出し）＝`titleMedium` ／ 節（カード内の節・族の見出し）＝`titleSmall` ／
本文・一覧の行・切替の名前＝`bodyMedium` ／ 補足説明・注意書き＝`bodySmall`（色は `onSurfaceVariant`/`error`）／
`label*` は部品のラベル（入力欄・ピッカーの見出し）・チップ・凡例だけ。見出しを `label*`＋太字で代用しない
（全部 14sp になり、ボタン(16sp)より見出しが小さい逆転が起きる）。

### 3.4 角丸（`MagiTheme` Shapes）
`extraSmall 10 / small 10 / medium 26 / large 18 / extraLarge 28`（dp）。**任意 dp の角丸を新規に使わない**。
`large` 以外の実値は `CornerMetrics`（`INNER_DP` 10＝extraSmall・small、`CARD_DP` 26＝medium、`SHEET_DP` 28＝extraLarge）。
用途: `small`＝カードの中の面、`medium`＝カード・一覧の入れ物、`extraLarge`＝シート。1 行の札・チップ・切替は `MagiCorners.capsule`（§5 の後ろの「同心の角とカプセル」の項）。
（2026-10-29 の同心の角で small 12→10・medium 14→26・extraLarge 24→28 に変わった。下の P4 に残る「12→small・14→medium」は 3.90.0 当時の値。）

### 3.5 余白（`MagiTokens.MagiSpacing`）
4dp グリッド：`xs4 / sm8 / md12 / lg16 / xl20`、`section20`（カード間）、`screenH16`（画面左右）。
タブ本文のカード間（`MagiApp.kt` の縦の `spacedBy`）は生値でなく `MagiSpacing.section` を参照する。

## 4. 禁止事項（machine-checkable ＝ `tools/design_lint.py`）
- **P1 純黒本文/背景**：`ui/*.kt` で `Color(0xFF000000)` / `Color.Black` を直書き禁止（`MainActivity` は例外＝`scrim` の黒）。
- **P2 生 hex の散布**：`ui/*.kt`（`MagiTokens.kt` 除く）に新規の `Color(0x……)` 直書きを増やさない。
  **3.409.5 でラチェット化**＝`P2_BASELINE` を超えたら lint が exit 1（旧: 報告するだけで増えても
  通っていた＝「増分を監視」が実態でなかった）。減ったときも定数の更新を促して落とす（下げ忘れると
  次の増加を見逃すため）。**3.409.6 で baseline を 0 に**＝残っていた1件（`ensureReadable` の第2引数の
  `Color(0xFFFFFFFF)`）を、同じ呼び出しをしている兄弟サイトと同じ `Color.White` に揃えて解消した。
  以後この検査は「既存分を許す」ではなく**1件でも増えたら落ちる**。
- **P3 重い影**：`.shadow(` / 大きな `shadowElevation` の使用禁止（境界＋surfaceトーンで階層）。
- **P4 任意角丸**：カード/チップ級（**≥8dp**）の新規任意角丸禁止（`MaterialTheme.shapes.*` を使う）。
  密なデータセル（**≤6dp**：グリッド/カレンダー/集計）と pill（999）は意図的例外。3.90.0 で tier と同値の
  カード級角丸（12→small・14→medium・10→extraSmall）を全て `MaterialTheme.shapes.*` へ移行（**視覚不変**）。
  **3.409.6 で残る 12 件も tier へ寄せて baseline 0**。3.90.0 が「非同値だから backlog」と残した分で、
  寄せ先は 3.4 の tier 表がそのまま決める＝**8dp → `extraSmall`(10dp, chip/入力)・16dp → `large`(18dp,
  タイル/シート)**。対象は日セル・色見本・集計セル・シフト選択タイル・ドロップダウン枠で、いずれも
  tier 表が名指ししている用途。例外は「最低>上限」のエラー枠だけで、3.403.0 が同じ枠に使った
  `medium` に合わせた（**同じ UI 要素は同じトークン**）。**視覚は +2dp 変わる**（不変ではない）。
  以後この検査も**1件でも増えたら落ちる**。
- **P5 テンプレート食い込み**：`"$count件"` のように変数の直後へ日本語を書かない。Kotlin は日本語を識別子
  文字として扱うため `count件` という未定義シンボルになり**必ずコンパイルエラー**（3.290.0/3.397.0 で実際に
  ビルドを落とした）。`${count}件` と波括弧で囲む。exit 1。
- **P6 message の severity**：`copy(message = …)` を書くなら `messageIsError` も必ず同じ `copy` の中で書く。
  `copy` は既定値でなく**現在値を引き継ぐ**ため、直前がエラーなら成功が失敗色で出る（逆も同じ）。
  コンパイルは通るので lint が要る（3.400.0 で作り込み・3.406.0 で全数修正・**3.409.0 で複数行の
  `copy(...)` を見落としていた検査自身を修正**）。exit 1。
- **P8 デザインシステムの ✅ 誤表示**：`docs/magi_design_system.md` が「実装済(✅)」と書いた共通
  コンポーネントが実装に存在するかを突き合わせる。この ✅ は読み手が「部品が用意されている」と信じる
  根拠になり、実際 3.409.8 では**✅ を理由に未使用コンポーネントの撤去を見送った**。ところが実測すると
  §4.4 `QuickActionTile` と §4.12 `MagiCalendarMonthView`/`ShiftEventPill` は**コードに存在しない**＝
  状態列そのものが信用できなかった（3.409.10 で訂正＋機械検査化）。
  **[3.425.0] 地の文の「`名前`✅」も対象**に広げた。§4 の状態列だけを見ていたので、§5(画面反映)が
  同じ ✅ で撤去済みの部品を並べ続けていたのを見逃していた（`StatusHero`/`SummaryCard`/`ActionCard`/
  `QuickActionGrid`/`MagiCalendarMonthView`/`DayShiftCell`/`ShiftEventPill` の**7件が存在しないのに ✅**）。
  閉じバッククォートの直後の ✅ だけを見るので、ファイル名や「⬜（… ✅ を訂正）」には当たらない。exit 1。
- **P7 二重エンコードの文字化け**：UTF-8 を Latin-1 として読んだ内容を再び UTF-8 で保存した状態を検出。
  UTF-8 として妥当なので既存のどの検査も素通りし、**同梱 asset が文字化けしたまま出荷されていた**
  （3.407.0 で発見・修復）。exit 1。
- **P9 盤面ジョブの旗の解放漏れ**：`val x = beginBoardJob(…)` には必ず **finally ブロックの中の**
  `endBoardJob(x)` が対であること（＋戻り値を捨てた裸の呼び出しも検出）。外すと `optimizeInFlight()` が
  真のまま戻らず**アプリが読み取り専用に固着する**（例外は出ないので実機で誰かが気づくまで分からない）。
  実際に起きた回帰（3.404.0/3.409.0）はどちらも呼び出し側の書き忘れ＝単体テストでは捕まらないクラス。
  判定はコメント・文字列を落としたうえで**ブロック所属**（`finally {` の中か）を見る（3.409.13 で
  語の有無検索から作り直し＝コメントの finally／コメントアウトされた解放／1行 try-finally の
  偽陽性を注入試験で潰した）。exit 1。
- **P10 シフト記号による分岐**：勤務シフトの意味は**外部データ**（担当可否・必要人数・個人レンジ・希望・
  制約）だけが決める。記号の字面（`kigou == "休"` 等）で分岐すると「その記号を使わない職場では黙って
  効かない」か「同じ字を含む別の勤務に誤って効く」のどちらかが必ず起きる（3.106.0 の記号取り違え・
  監査A5 の「raw "休" 比較が『公』職場で全滅」＝**実際に2回起きている**）。3.417.0 で表示色のカテゴリ
  推測と「希」の割当除外を撤去し baseline 2（`restShiftIndex` と、その解決失敗を告げる検査2g）。
  3.603.0 で `restShiftIndex` が `ShiftRole.Rest` の解決に替わり、**今の baseline は 1**（`StateParser` の
  旧 schema 後方互換だけ。`P10_BASELINE = 1`）。増えたら exit 1。

- **P14 4dp 刻みから外れた余白**（2026-10-28、ユーザー「画面の統一感を揃える」→「8dp に寄せる」）：`spacedBy`・`padding`・`Spacer` の寸法は
  3.5 の 4dp グリッド。6・10dp（間隔の 70 か所）を 8dp、14dp を 12dp に寄せた（100 行）。残る 14 件は部品の内側の寸法
  （削除アイコン 32dp の内側 7dp・札の内側・勤務表のセル・日の見出し・集計の表・上部の帯の高さ）＝baseline 13 のラチェット（`P14_BASELINE = 13`。3.727.176 で集計の表を直して 14→13。リデザイン A段 手順6 で札 `MagiTagChip` の内側を横 12・縦 8 に寄せて 16→14）。2dp 以下は数えない。

**lint の対象外（人が守る規律）**
- **S1 スコアリング混入**：デザイン変更コミットで重み/データ/目的関数（Evaluator/Checker/MirrorKeys 重み）に
  触れない。**機械検査は無い**（旧記述はこれを「P5」と呼んでいたが、`design_lint.py` の P5 は上記の
  テンプレート食い込みで**別物**。同じ番号で違う意味を指していたので改番した）。

## 4b. 片手の可動域・導線・目線（3.718.0、2026-10-18 ユーザー指示）
ユーザー指示（原文）: 「スマホ向け画面とスマホ指可動域と指操作導線と目線も配慮する」「指の動きとオブジェクトを遮蔽しない配慮する」。勤務表の前に出す画面（`SchedulePanel`・`CellEditSheet`・`ProblemListPanel`）が守る規律。lint は無い（人が守る）。
- **可動域**: 修正の輪に要る操作（主ボタン・一覧の行・✕・「一覧へ」・割当/希望の切替）はすべて下 1/3 のパネルの中。✕はパネルの右上（画面の 2/3 の高さ＝親指が届く）、戻るでも閉じる。上部バーにしか無い操作を足さない。
- **導線**: 一覧の行 → 目標のセル（パネルの直上）→ パネルの中のシフトの札、が親指の往復 1 回。行は 48dp 以上・全幅、左右の余白 16dp。横のスクロールは表だけ（パネルは横にスクロールしない）。
- **目線**: 行（巡回の前・次も）でセルを選んだら、表をそのセルがパネルの上端の直上に来るまで送る（行の文字とセルの距離を最小に）。日ヘッダは固定のまま見える。選んだ問題の 1 行はパネルの先頭。
- **指で隠れない**: パネルの 1 行目は押したセルの名前・日・今の勤務（「福澤 · 10/1 · Dﾃ」）＝指の下の内容を指の外で読める。変更の後は結果の行（「休 → 遅番」）を見せ、指の下のセルに頼らない。目標のセルの強調は指より広く＝セルの枠に加えて行の帯・列の帯・日ヘッダ。表の押した所の上下にポップアップ・ツールチップ・スナックバーを出さない（知らせはすべて下のパネルへ）。パネルは下寄せで、押している所（上の表）に重ならない。パネルの上端ぎわのセルを押したらセルが全部見える所まで送る。

## 5. 検証ハーネス（壊れたら気づく）
`python3 tools/design_lint.py` が P1–P14 を静的に検査し、違反箇所（`file:line`）と baseline 差分を報告する。
`.github/workflows/design-lint.yml` が push/PR ごとに走らせる（python3 のみ・数秒）。
**落ちる検査は途中で止めず全部まとめて報告する**（3.409.6。旧: 最初に当たった1つで `return 1` していたため、
P2 を直して再実行してはじめて P4 が見える、という往復が起きていた）。melta-ui の「壊れたら気づくハーネス」に相当。

---
更新日: 2026-07-08 ・ 対象: Android ネイティブ（`com.magi.app`）・ 一次ソース: `MainActivity.MagiTheme` / `MagiTokens.kt`

**操作の段（2026-10-23）**: 塗り（主・画面に 1 つ）＞外枠（副）＞薄い背景（補助＝`MagiTextButton`、onSurface 8%）。文字だけのボタンは文に見えて押せると分からないので使わない（ダイアログの確定/閉じるは除く）。
- **共通ラッパー（リデザイン A段 手順5）**: 塗り＝`MagiPrimaryButton`、外枠＝`MagiOutlinedButton`（どちらも capsule・最小の高さ 48dp・labelLarge・横余白 20dp、色は Material の既定のまま）。補助＝`MagiTextButton` も形は capsule が既定（地 onSurface 8% は不変、複数行になる行は `shapes.small` を渡す）。画面側の `Button` / `OutlinedButton` 直呼びは 3.727.162 の手順 7〜13 で置き換えた（色つきのボタンなど、直呼びのまま残した物を除く）。
- **整理の規則（2026-10-23、ユーザー「ボタンの整理整頓する」）**: 戻る・閉じる・やめる（取り消し）は補助（薄い背景）＝外枠にしない。開閉は「{名前} ▸」で開き「{名前} ▾」で閉じる（「詳しく」「〜を閉じる」「▶ 開く」等の言い方は使わない、共通語は `DIAG_DETAILS_LABEL/CLOSE`）。移動は「◀ 前」「次 ▶」の記号つき。止める語は「やめる」（作成）・「探すのをやめる」（変更案の探索）。行き先の語は「〜を開く」＝設定・年間マスター・データ（別の画面やファイル）、「〜を見る」＝その場の情報・一覧・セル。「直し方」は漢字（旧「なおし方」）。例外: 勤務表の統合バーの「◀週」「違反▶」は幅が足りない端末で見切れないよう記号の前後に空白を入れない。
- **説明文と縦の長さ（2026-10-23）**: 説明は 1 文・言い直しと括弧の補足を足さない・道順は行き先の名前だけ（「条件タブ＞」を付けない）。ホームは「代行・主カード・相談・他の案・途中経過」を上に、原因の診断は 1 つに畳む。
- **1 画面に 1 つの流れ（3.727.181）**: 今月タブは「条件 → つくる → 直す → 配る」の順に並べ、同じ数・同じ行き先のボタン・同じ設定の一覧を 2 か所に置かない。内訳と理由の説明は「くわしい診断」に畳む。単位の違う数は 1 つの札に足し並べない。
- **カードの数（2026-10-23）**: 同じ話題は 1 枚にまとめる。子は `MagiCardOrPlain(bare)` で枠なしにして親の `inner` に入れる（カードの入れ子はしない）。
- **外枠（リデザイン A段 手順3）**: 上部バー（`MagiTopBar`）は影なし（`tonalElevation`／`shadowElevation` 0）・地は `background`＝本文と地続き。「MAGI」は塗りの札でなく `primary` の文字だけ（縦 6dp の余白は残す＝高さ不変）。状態の札の 4 色（実行中 primaryContainer／確認済 tertiaryContainer／必須違反 errorContainer／それ以外 surfaceVariant）は変えない。画面名は本文の先頭の `MagiScreenTitle`（`headlineMedium`・`heading()`、`MagiComponents.kt`）で、上部バーは薄い帯に縮んだときだけ同じ名前を出す（iOS の大きな見出しが縮む動き）。下部タブは選択＝`primary` のカプセル＋`onPrimary` のアイコン（B段 手順15 で変更）、非選択＝`onSurfaceVariant`、ラベル常時表示。タブを替えると本文が 150ms でフェードイン（`tabFade`。初回は動かさず、端末のアニメーション無効では即時。始まるまでの 1 コマは描かない）。
- **下部タブ（2026-10-23、iOS 26 から）**: 画面の端から浮く角丸の帯（不透明・境界線、影とガラスは使わない）。下へ送ると今のタブだけに縮み、上へ戻す・先頭・押すで広がる（`navCollapseNext`）。 帯の境界線は `outline`、選択は `primary` のカプセル（リデザイン B段 手順15）。
- **カードと島（リデザイン A段 手順4）**: カードの見出しは `MagiCardHeader(title, modifier, trailing)`（`MagiComponents.kt`。題＝`titleMedium`・`heading()`、右端に補助を 1 つだけ）にそろえていく（既存のカードは 3.727.162 の手順 7〜13 で置き換えた）。島（`MagiGroup`＝`GroupedSection` の入れ物）の見出しは上に 4dp 足す＝島を 8dp で積む所で前の島との間が 8→12dp（見出しと島の間は 8dp のまま）。`ScopeHeaderCard` の副題は `bodySmall`（14sp・行高 20、旧 `labelMedium`＝14sp Medium）。
- **チップ・ゲージ・ダイアログ・注記（リデザイン A段 手順6）**: 札 `MagiTagChip` は 1dp の枠を外し、地 14%＋文字色 `ensureReadable` だけ（余白 横 12・縦 8）。`MagiScoreGauge` の数値は `displaySmall`（40sp・等幅数字）、バー 8dp。下から出る札 `MagiAlertDialog` は題 `titleLarge`、題と本文の間 16dp（旧 12dp）、ボタンは主＋外枠の 2 択のまま。節の注記 `SectionNote` は灰色の面をやめ `bodySmall`・`onSurfaceVariant` の 1 文（文言は不変）。
- **一覧の形（2026-10-23、iOS から）**: 設定のような「行を並べる」画面は `MagiGroup`＋`MagiGroupRow`（見出しは入れ物の外、行は同じ高さで細い線で区切る、押せる行は右端の ›、開閉は ▸／▾、注記は入れ物の下）。
- **同心の角とカプセル（2026-10-29、iOS 26 から）**: 内側の角＝外側の角−余白（`concentricCornerDp`）。`shapes.small`＝カードの中の面（10dp）、`shapes.medium`＝カード・一覧の入れ物（26dp）、`shapes.extraLarge`＝シート（28dp）。状態の札・絞り込みの札・選ぶ札・切替（セグメント）は `MagiCorners.capsule`。複数行の行（一覧の行・案のカード）はカプセルにしない（両端が半円に潰れる）。
- **下部の操作の束（2026-10-29、iOS 26 のツールバーから）**: 勤務表の統合バーは［◀週｜週▶｜↶｜↷］を 1 本のカプセル（細い線で区切る、各 48dp）に束ね、主ボタンと分ける。
- **通知の札（2026-10-29、iOS 26 から）**: 操作の結果（Snackbar）は画面の端から浮く角丸の面（`MagiNoticeCapsule`。左右 16dp の余白、角はカードと同じ 26dp＝1 行ならカプセル、影なし）。
- **触覚の手応え（2026-10-29、iOS 26 から）**: 種類は確定（盤面・条件を書き換えた／「つくる」が終わった）と拒否（失敗の通知）の 2 つだけ（`MagiHaptic`・規則は `HapticRules.kt`）。ふつうの通知では震えない。振動の有無は端末の設定に従い、アプリにスイッチは置かない。
- **カレンダー（2026-10-24、iOS から）**: 月の表は日ごとの枠を付けず、選んだ日は `CalendarDayNumber`（塗った丸）、週の間に細い線、印は数字の下。
- **読み上げと印（2026-10-24）**: ▸／▾／› などの印は読み上げに渡さない（`DisclosureText`・`clearAndSetSemantics`）。開閉は `stateDescription` で状態を読む。丸や枠は固定の大きさにせず最小の大きさで（文字拡大で切れない）。
