# CLAUDE.md — MAGI ShiftOptimizer（Android）

看護師のシフト表を最適化する Android アプリ（Kotlin/Compose、内蔵エンジン MAGI V6）。設計・仕様・業務ルールは README の目次から
`docs/*.md`（業務ルール＝`docs/business-logic.md`、データ項目＝`docs/data-models.md`（存在しない項目を創作しない）、全体像＝`docs/sudo_model.md`）。
コードを改修したら影響する文書と README の目次・最終更新を**同じコミットで**更新する。
作業記録は `docs/history/INDEX.md` で当たりを付けて本文を版数で引く（`grep -n 'キーワード' docs/history/INDEX.md` → `grep -n '（3.409.21' docs/history/3.4xx.md`）。
**同じ領域を触る前に索引を引く**＝測って否決した案・同型のバグ・決定記録を二度踏まないため。新しい記録は INDEX の先頭 1 行＋`docs/history/3.4xx.md` の先頭へ。
教訓は `docs/lessons.md` を**更新**する（新しいメモを作らない）。応答は簡潔・結論先出し・日本語。コード識別子は英語のまま。

## 環境の注意点（見ても分からない罠）
- 画面（Compose）のコンパイルと Android Lint は `tools/host/android_check.sh` で手元でも回る（約 4 分、`dl.google.com` に届く環境だけ。2026-12-28）。APK の組み立ては CI だけなので、**UI を触ったら `android-sdk.yml` を `workflow_dispatch` で作業ブランチに走らせて実コンパイルを確認する**（約 9〜13 分。`docs/environment.md`）。エンジン層と JUnit は
  `tools/host/hosttest.sh` でホスト JVM で回る（約 7 分＝コンパイル約 2 分＋JUnit をコア数の JVM へ振り分けて約 5 分。`MAGI_HOST_OUT` で出力先を分けるとベンチ中でも安全）。UI 層（Compose）は `android_check.sh`。
- 規模の上限は職員 30 名・31 日（業務前提）。ビット化経路（`C3nBitScan`・C++ `SaChunk`）はこの範囲で常に有効＝スカラー経路は防御。
- **Kotlin が正**。C++（`magi_native.cpp`）と C#（`ichirocc/-MAGI_PC`）は同値の移植。評価器を変えたら C++ を同じコミットで
  （`.claude/rules/weights.md`）、C# は同日に同期。パリティは CI（native-parity）が守る。
- 派生 `ichirocc/MAGI-Godot`（Godot UI 版）は 2026-09-15 に削除済み＝同期・互換の義務なし（ユーザー指示、3.552.2）。
  3.552.0 で取り込んだ起動診断・`.so` 整列検査はこの repo 単体の機能として維持する。
- 2 層番兵（C++ 自己整合＋Kotlin `fullEval` 照合）は正しさの根幹＝削らない。不一致なら `NativeGate` が閉じて Kotlin へ退化する（誤出力でなく速度低下として現れる）。
- 片手一本指（ドラッグ不可、例外は条件タブのシフト種別/グループ/職員一覧の並び替えのみ＝3.515.6・3.530.0 ユーザー明示指示）・最小デザイン。色/角丸/影は `docs/DESIGN.md` の原則と `tools/design_lint.py`。
- 並列のエージェント（fork）を使うときは作業ブランチの HEAD を checkout させ、push はまとめて 1 回、ファイルの分割・移動のあとは `bash tools/prepush_check.sh`（`docs/environment.md`）。
- Serena は名前の分かるシンボルの定義/参照に使い、意味検索・文言・docs は Grep。初期化に失敗したら Grep で進める。
- リポジトリは `ichirocc/magi7ichiro-fork`（作業用 fork）。環境固有の手順（CI 監視・probe・プラグイン）は `docs/environment.md`。

## 判断の基準
- チェッカー（`UnifiedViolationChecker`）が source of truth。最適化器（`Evaluator`/`DeltaEvaluator`）は同じ目的関数（Δ×フル整合）。
- 研磨は keep-best（`betterReport`＝hard→weightedScore→total の辞書式、単一ソースは `reportComparator`）。採用基準を増やさない
  （例外＝apt/fair研磨限定の`PolishGate.aptFairSoftTolerance`、既定OFF・3.535.0 HF77明示数値指示・直す順番が優先順位のときは使わない（3.727.48）。詳細は`docs/business-logic.md`）。
- 探索動学の変更は測ってから採否（`tools/loop/` のペア比較、または実データ 4 件の probe で最終盤面のハッシュ比較）。便益が測れない／負なら入れない。
  否決済みの案は history にある（戦略的振動・nonlinear restart・GLS スイープ・targeted-perturb・big-destroy・softFocusProb）。
- ソフト研磨は構造的下限（3.94.0）。効き所は「解ける HARD が残る盤面」＝`ViolationComponentRepair`（拒否候補の結合は巡の末尾、
  起点からの候補生成は共同 LNS の**後**の最終段。巡の中で単セル covU 修正を採ると LNS の余地を先に使う）。
- 読みが分かれて成果物が変わるときだけ止まって聞く（AskUserQuestion、選択肢に推奨度⭐と理由）。それ以外は仮定を明記して進める。
- 周囲のコードのコメント密度・命名に合わせる。コミット前に `comment-check` で追加コメントを 1 行ずつ判定する。
- **画面文言の用語は「グループ」に統一**（「群」は使わない。制約名も「グループのレンジ／グループペア禁止／スキルグループ」、
  3.549.0 ユーザー決定）。例外＝CSV 種別タグ（`群回数`/`群組合せ禁止`、保存データの互換）とコード識別子・
  business-logic/CLAUDE.md の技術略記（c41=群/日 範囲 等）は据え置き。「読込」(JSON を開く)と「取込」(CSV を重ねる)は別語。
- 画面（`ui/` の Composable）を触ったら `design-review`、非自明な変更・仕様判断の前は `grilling`（一問ずつ、推奨案つき）。
- この repo に入っているスキルは `.claude/skills/` の 4 つ（`yomiyasu` は外部 nanaism/yomiyasu 8d5abee の写し・MIT、2026-10-03 ユーザー指示）。無いスキル名を前提にしない。

## 制約ファミリーと重み（実装＝`MirrorKeys.weights` が正）
- **c1**（窓制約, SOFT, 重み90）: `C1(day1=窓, shiftIdx=単一シフト, day2=最低数)`。窓day1内にshiftIdxがday2回以上。
  **件数＝不足している窓が続くまとまりごとに「不足量 `day2 − 回数` の和」の 2 乗**（`C1Cost`、3.727.111。長い違反ほど重く：不足 1 の窓が 3 つ続く＝9 件。旧 3.727.79 は窓ごとの不足量の和）。
  **担当不可スタッフと、そのシフトの個人上限が 0 回のスタッフ（休を除く）は対象外**（`Problem.c1Applies`、3.727.105）。構造上単一シフトのみ（複数種類変種なし）。
- **c2**（職員別合計, SOFT, 重み4）。
- **c3族**（ws4の列パターン。ws3=希望シフトとは別物）:
  - c3 = MUST/want（SOFT, 重み15）, c3m = Want（SOFT, 重み6）— **非forbidden**。
  - c3n = FORBIDDEN（HARD, 重み9000）, c3mn = Hate（SOFT, 重み25）— **forbidden**。
  - **c3w**（希望の前日に禁止, HARD, 重み9000＝c3n 同格）: `C3wRow(wishKigou, prevKigou)`＝希望(`wishFixed`＝実現可能な希望。手動固定は含まない)で固定した X の
    **前日**セルが Y なら違反（前日側セルが違反箇所）。希望でない X・初日は対象外。静的表 `Problem.c3wBan` を3者＋C++＋`makesForbiddenRun` が共有。
  - 評価モデル: **非forbiddenの単一シフト連 → run-deficit**（C3Run.rowDeficit。完成runを罰しない）。
    それ以外（複数シフト連 / forbidden）→ **窓マッチ #fire**。非forbidden の複数シフト連は、一致した窓の中（2 つ目以降のセル）を
    書き出しと数えない（`C3Run.wantFires`、3.727.102。同じ族で同じシフトから始まる別の並びが完成した窓の中も同じ、3.727.177）。
- **c41/c42**（群/日 範囲, SOFT, 重み9）／**c41s/c42s**（スキル群変種, SOFT, 重み10）。
- **covU**（人員不足, HARD, 重み10000）/ **covO**（人員過剰, SOFT, 重み10）。被覆は同日のみ（夜勤繰越なし）。
  最適化器とチェッカーは同じ値（重みの経緯は `docs/business-logic.md` §2）。
  need1=P1, need2=P2。lo=need1, hi=(use2 && need2>=0 ? need2 : need1)。MIN/OR条件は2世代前からの意図的設計。
- **low/high**（staffRange=各職員の各シフト回数の下限/上限, SOFT, 重み120/50。amount計上）。
  **上限 0（hi=0、休を除く）は最適化器が置かない**（`Problem.mayPlace`＝候補生成・入口 hf66・最終番兵の基準。評価・表示は high 50 のまま、
  希望固定は優先。ユーザー決定「最適化器だけ除外、表示は今のまま」）。**実効の目安 0（休を除く）と日の上限人数 0 も同じく置かない**
  （3.727.92、`mayPlace`／`Problem.dayCapBanned`、詳細は `docs/business-logic.md`）。
- **apt**（適切回数=`groupShiftApt[群][シフト]` の**群単位双方向目標**, SOFT, 重み4, L1偏差`|回数-目標|`）。
  担当可シフトのみ有効（`Problem.apt` 構築時に bucket=canDo ガード）。不足=赤(vio-aptLow)/超過=橙(vio-aptHigh)。
  **個人の下限または上限が入っている (職員,シフト) には群目標を適用しない（決定 D9。空欄だけのキーは未設定扱い）。**
  適用される組は「構造的に到達できる範囲」へクランプ（到達下限 = T − Σ他の置けるシフトの実効上限、到達上限 = T − Σ他シフトの実効下限、
  実効値は希望固定込み。例: 休の希望固定 15 日の職員に 休 目標 10 → 15）。評価は実効目標 `Problem.apt`（個人設定あり＝-1）、
  設定ミス診断 6b/6d/6-C は設定値 `Problem.aptRaw` を読む。低/高(staffRange) とは別系統（LimMin/LimMax は別画面 ws5）。
- **fair**（グループ内公平化, SOFT, 重み5, L1偏差）。群×担当ONシフト(`bucket[g]`)ごとに`Problem.fairDevOfBucket`
  が偏差を出す。**達成率モード v2**:
  母集団＝`mayPlace` または回数>0 のメンバー（担当不可で0回は除外）。基準＝範囲staffRange.lo/hi両方有限→帯 [lo,hi]
  （中心(lo+hi)/2・半幅(hi−lo)/2、**回数は帯へクランプ**＝帯の外は high/low の担当）、無ければ実効apt目標（中心t・幅t）。
  達成率=(回数−中心)/幅、基準達成率＝**幅を重みにした中央値**（Σ幅×|達成率−基準|を最小にする点）、各人の偏差＝
  `round(|達成率−基準|×自分の幅)`（幅0は0。分数で計算して四捨五入＝3.727.107）。1人でも基準が無ければ同じ母集団で従来の生回数`round(平均)`のL1偏差へ
  フォールバック。**群×シフトの値＝偏差の和＋最大の偏差**（3.727.77、Martin ら 2013 の MinDev＋MinMax＝1 人への押しつけを重く）。`Problem.groupMembers`使用、m<2は0。目的関数(Evaluator/Delta)/チェッカー3者と
  C++(`magi_native.cpp`の`fairDevOfBucket`)に統合。UI内訳チップには出さない（常時非ゼロになりやすいため
  weightedScore/total のみ算入）。
- **weekly**（7日周期(曜日)シフト平準化, SOFT, 重み2, L1偏差）。職員ごと**シフトごと**に、そのシフトが入る日の
  **曜日別カウント** w_d の `Σ|7×w_d − 回数| ÷ 7`（整数切り捨て＝厳密目標 回数/7 からの偏差）（**休も1シフトとして数える**。
  「勤務日=非休の二値」ではない）。weekday(j)=`(dow0+j)%7`（`Problem.dow0`=startDate曜日オフセット %7）。
  「夜勤が毎週おなじ曜日」「休みが毎週おなじ曜日」を同じ式で均す。共通ソース=`weeklyDevOfBucket(wd[7])`。
  数式の正は `docs/business-logic.md`。
  Evaluator/Delta/チェッカー3者に統合（fairと同型）。UI内訳では「曜日の偏り」チップに件数表示（場所マップは無し）。
- **gap**（シフトの間隔, SOFT, 重み15、優先順位方式は T2＝20、3.727.109）: `GapRow(shiftKigou, days)`。X が続く日をひとかたまりとし、
  かたまりの最後の日から次のかたまりの最初の日までの差が N 未満なら N − 差 を件数に（`GapRule`、チェッカー・評価器・差分・C++・CP-SAT が同式）。
  対象は `Problem.c1Applies`（担当でき個人上限が 0 でない）。前月は持たない。下書きは間隔の不足を避け、後処理に専用の `GapPolish`（2 人の区間入れ替え、移動できる区間を先に見つけてから採点、3.727.127）。
- **freeDay**（指定シフト以外の日, SOFT, 重み90、優先順位方式は T1＝200、3.727.146）: `FreeDayRow(groupKigou, shifts, period, min)`。
  期間（毎週＝月曜始まりの各週・第N週・D-D・M/D-M/D、カンマ区切り）の窓ごとに、グループの各職員が shifts 以外（空きも含む）の日を
  min(N, 窓の日数) 日以上。不足日数を件数に（`FreeDayRule`、チェッカー・評価器・差分・C++・CP-SAT が同式）。読めない行は `unresolvedRows`。
- **allHands**（全員がそろう日, SOFT, 重み50、優先順位方式は T1＝200、3.727.156）: `AllHandsRow(groupKigou, shifts, period, days)`。期間（freeDay と同じ書き方）の窓ごとに、
  グループの**全員が同じ日に** shifts 以外（空きは出勤でない）に就く日を min(N, 窓の日数) 日以上。足りない日数を件数に（`AllHandsRule`、チェッカー・評価器・差分・C++・CP-SAT が同式）。
- **pref**（希望シフト未充足, HARD, 重み8000）/ **groupViol**（群外シフト, HARD, 重み11000）。
- **extWish**（拡張希望の違反, HARD, 重み8000＝pref 同格）:
  拡張希望（それらの日はそれらのシフト以外）の禁止シフトが入ったセル 1 件（希望シフト日は対象外）。静的表 `Problem.extBanned` を3者＋C++ が共有。
  最適化器は禁止へ置かない（`mayPlaceAt`）。

weightedScore 階層: groupViol(11000) > covU(10000) > c3n(9000)=c3w(9000) > pref(8000)=extWish(8000) > low(120) >
c1(90)=freeDay(90) > high(50)=allHands(50) > c3mn(25) > c3(15)=gap(15) > c41s(10)=c42s(10)=covO(10) > c41(9)=c42(9) > c3m(6) > fair(5) > c2(4)=apt(4) >
weekly(2)。採点だけは方式で切り替わる（`ObjectiveWeights`）: アプリの既定は「直す順番：優先順位」＝SOFT が T1 200／T2 20／T3 1・fair 50・c2 20・apt 20・covO 50（3.727.40、fair は 3.727.80、c2・apt は 3.727.87、covO は 3.727.97、エンジン単体の既定とテストの基準は上の重みのまま）。経緯（旧値・改定の版と指示）は `docs/business-logic.md` §2「重みの経緯」。
この行が stale だと監査が誤誘導されるので、重みを変えたら `MirrorKeys.weights`・`Evaluator.fullEvalParts`・`DeltaEvaluator` の集約式・
`magi_native.cpp` の5箇所・言語跨ぎ期待値3ファイル・`docs/business-logic.md`・この行を**同じコミットで**揃える
（destroy-repair/polish系4ファイルは `PenaltyWeights` 経由で追従＝直さない。詳細は `.claude/rules/weights.md`）。

## 実行前に確認を取る操作／変えない決定
- **HF77**: パラメータ・重み・データ値の変更は**業務担当者の明示数値指示＋1 件ずつ**のみ。コメントの主張と実装を grep で照合する。
  「賢く統一/改善する」等の明示指示は、目的関数統一における重み変更の承認とみなす。
- **決定記録（再提案しない。明示の数値指示・go があった場合のみ）**:
  D3 apt/weekly/fair の重みは apt=4・weekly=2・fair=5（HF77 明示指示で決定、経緯は `docs/business-logic.md` §2。**再確認しない**）／ D4 360dp 帯は対象外、ただし OPPO A5 5G は 3.497.0 で対象（名前列 80dp で 7 日が入らない幅だけ名前列 56dp、3.657.0。3.727.83 で表をカードの外へ出して使える幅＝端末−16dp になり、56dp になるのは 320dp 帯だけ）／
  D5 年度末モード（年間積算 5 項目）は実装不要／ D6 標準値 vs 月別例外の差分表示は実装不要（例外は needDay のみ数える）／
  D7 読取（結果）モードは不要＝勤務表タブは直接編集の 1 本／ D8 外観は UD 固定＝**2026-12-22 利用者決定で解除**（リデザイン B段の配色＝紙色の地＋白いカード＋ディープティールの明 1 つ。値は `MainActivity.MagiTheme`、検算は `docs/DESIGN.md` §3.1。暗は定義のみ・未配線。配色の選択 UI は無いまま）／ E5 月全体の俯瞰は明示 go まで保留。
  D9 個人の下限/上限がある (職員,シフト) には群目標（apt）を適用しない＝個人設定だけを適用（2026-09-07 ユーザー再指示、3.509.0）。
  D10 相談中（保留、`ui.consults`）は出力も判定も止めない＝完成の見出しと CSV 書き出しは不変、主カードに「未確認事項 N 件」を添えるだけ。セッション内のみ・JSON に保存しない（2026-10-09 ユーザー決定、3.645.0）。
  D11 言葉の入口（端末内 AI で希望・ルールを入れる）の改善は終了＝読み取れる言い方を増やす提案はしない（2026-12-23 ユーザー決定、残りは `docs/backlog.md` #57・#58）。
  ws8/ws9 新規シート・Cells()→CodeName 移行・staff タイプ自動判別・LimMax 自動設定は実装不要。cons3n のデータ重複はエンジンで dedup しない。
- VBA 配布物（.bas）は SJIS(CP932)+CRLF のみ。Unicode は ASCII 代替、コメント矢印は `->`。
- 被覆は同日のみ。MIN/OR は意図的設計。covU 構造的不足 -2（供給 153 vs 需要 155）は確定事項。
- main へのマージは本人の「mainにマージする」で（squash、`expectedHeadSha` は `git rev-parse` の値）。force-push は自分の作業ブランチだけ。

## 必要時に読むもの
- `docs/architecture.md`（ファイルと役割、レイヤ）／ `docs/backlog.md`（開いている課題の一覧はこちらが正。精読 #2 は全領域完了、E5 #5 は明示 go まで保留）／
  `docs/history/topics.md`（ネイティブ加速・停滞脱出・目的関数統一・ドッグフーディングの経緯）／ `docs/environment.md`（環境手順）／
  `tools/loop/README.md`（自律改善ループのベンチ）。
