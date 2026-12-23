# 採否の合成（どの経路がどの検査を通るか）

全面改修 P10d（2026-10-24）。外部の構造レビュー「採否が 1 つの述語に閉じていない」への答えとして、盤面を採る経路ごとに、
どの検査を必ず通るかを 1 枚にまとめた。比較の正本は `reportComparator`（`MirrorCore.kt`、hard → weightedScore → total の辞書式。
`betterReport` はその糖衣）。新しい経路を足すときは、この表の同じ層の行と同じ検査を通すこと。

| 層 | 経路（主なファイル） | 比較 | 手動固定・希望固定 | 回数固定（下限＝上限）を崩さない | 拡張希望の禁止 | 必須を新たに生まない |
|---|---|---|---|---|---|---|
| 探索（内部の受理） | SA・ALNS・RSI の 1 手（`SaOptimizer`、`AlnsSearch`、`RsiSearch`、C++ `SaChunk`） | 差分評価の生スコア（hard を増やさない SA）。Δ と フルは番兵で一致を照合 | 置かない（`Problem.mayPlace`・`wishLocked`） | ―（low/high の重みで罰する） | 置かない（`mayPlaceAt`） | ―（hard ゲート） |
| 探索（最良の更新） | 仮説・ワーカー・ラウンドの keep-best、入口の摂動・エリート（`PortfolioSearch`、`RsiSearch`、`EliteRelinking`、`CandidateCommit`、`V6LateOperators`） | `betterReport` | 同上 | ― | `keepsExtBan`（入口・hf67・エリート） | ― |
| 最良盤面の公開 | ライブ表示・kill 復旧の写し（`OptimizerRuntime.publishLiveBest`） | `betterReport`（CAS） | ― | ― | ― | ―（採用ではない） |
| 探索直後の研磨 | `SearchPolish.hf80PostPolish`（自動で整える も同じ） | 差分評価の SA（hard 非悪化）＋最後に入力と `betterReport` で番兵 | 同上 | 探索の中では ―。利用者が押す［要調整を減らせるか試す］とエージェントの研磨は手ごとに `PinGuard`、最後に `exactPinRegression`（`keepPins`、3.727.172。旧: ―） | `extBanInDiff` | ― |
| 出来上がった盤面の解き直し | `CpsatResolve.polish`（最後の段「組の解き直し」・上限 0 の日の救済のあと・［要調整を減らせるか試す］の先頭、3.727.172） | `CpsatResolve.adoptable` = `betterReport` | `holdsManualPins`・`keepsWishPins` | `exactPinRegression`（モデルでも回数の窓 `pinWindow` で縛る） | `keepsExtBan`（モデルの選択肢にも入れない） | ―（モデルで hard を増やさない） |
| 後処理の各段 | 研磨パス（`V6HotfixPasses` の前段・中段・終段、玉突きパイプライン） | `adoptionGate` = `betterReport` | 同上 | `exactPinRegression`／`blocksImproving`（`adoptionGate` の中） | 各パスの候補生成で `extBanned` | ― |
| 後処理のチェーン | 段を畳むたびの keep-best（`PostChain.runningKeepBestFold`） | `betterReport`（構造的な covU 床が 0 のとき） | ― | ― | ― | ― |
| 後処理の例外 | apt/fair 研磨の許容（`AptFairPolish.toleratedBetter`、既定 OFF、3.535.0 HF77） | 対象族以外の SOFT 合計 +6% まで許容（hard 不増加は不変） | 同上 | 同上 | 同上 | ― |
| 画面の変更案・代行 | `FixApplyGate.apply`（変更案の適用・`AgentLoop`） | `betterReport` | 断る（手動固定・希望固定のセルを変える案） | `exactPinRegression` | 断る | `newHardFamilyViolation`＋`ViolationIdentity.newHard`（族の件数と、職員・日・枠の同一性） |
| 設定の緩和 | `RelaxTrial`→`relaxAndApply` | 試算の必須数の再現（`postCheckOk`） | 固定セルは手順から外す | ― | ― | 再現しなければ復旧 |
| 最終番兵 | `V6FinalPort` の段の比較（入力・探索・統合・後処理を候補に `pickBestStage`）＋`checkResultWorse` | `betterReport` で最良の段（入力は必ず候補） | 手動固定を崩した段・規則 A（`keepsWishPins`、3.727.39）を破った段を外す | ― | 新しく置いた段を外し、戻した盤面を候補に足す | 件数（hard の悪化を断る）。**同一性は採否に使わず、入力に無かった必須違反をログ「必須の入れ替わり」に出す**（3.727.46、MAGI-021） |
| 上限 0 の日の救済 | `DayCapHardRelief`（最終番兵のあと。1〜2 セルの手 `apply`、3.727.96 → CP-SAT `applyCpsat`、3.727.158） | チェッカーの hard が減るものだけ。1〜2 セルの手はその中で `betterReport` の最良、CP-SAT は 必須 → 置く数 → 変えるセルの数。必須が減った盤面の磨き直し（`CpsatResolve.polish`、3.727.172）は `CpsatResolve.adoptable`（採点で良く、固定と置かないセルを守る）のときだけ | 固定セルは動かさない。CP-SAT の答えは `holdsManualPins`・`keepsWishPins` で断る | どちらも `exactPinRegression` で断る（救済の前の盤面より目標から離さない）＝**回数固定が必須より先**（3.727.170、利用者の決定。旧: 1〜2 セルの手は見なかった）。断った手のうち必須がいちばん減る 1 つを `Result.pinHold` でログとホームの説明に、固定ごとの数を `pinBlocks` で［回数の固定が最適化に与えた影響］に出す | 断る（日の上限 0 だけ許す） | 件数（hard が減るときだけ）。入れ替わりはログ「必須の入れ替わり」 |

読み方:
- 「―」はその層では検査しない（下の層か、別の仕組みが受け持つ）。回数固定は**研磨と画面の変更案の層の方針**で、探索層は low/high の重みで罰するだけ
  （2026-10-24 の照合で確認。探索層に足すのは探索の動き方の変更＝測ってから）。
- 必須を新たに生まないことを**同一性まで**見るのは画面の変更案・代行だけ。探索と研磨は hard の件数（辞書式の第 1 キー）で守る。
  そのため最適化の結果では、件数が同じまま種類や場所が入れ替わる（例: 人員不足 1 を解いて禁止連続 1 を作る）ことがありうる＝採否は変えず、
  最終結果に入力に無かった必須違反があればログ「必須の入れ替わり」に族・件数・場所の例を出す（3.727.46、外部監査 MAGI-021/022）。
- 2 層番兵（C++ の自己整合＋Kotlin `fullEval` 照合）はこの表の外側で、ネイティブの結果を Kotlin の評価と突き合わせる（不一致なら `NativeGate` が閉じる）。
