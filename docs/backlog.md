# バックログ / 未対応（CLAUDE.md から移設, 3.505.9）

> 完了した項目は打消し線のまま残す（同型の課題を二度登録しないため）。開いている項目はこのファイルが正（CLAUDE.md はここを指すだけ）。
> 一覧の Issue は [#579](https://github.com/ichirocc/magi7ichiro-fork/issues/579)。項目ごとの写しだった Issue #548〜#565 は 2026-12-30 に閉じた。

1. ~~TallyCard の読取/編集モード完全整合（result専用検査結果の plumbing）~~ **→ 3.96.0 で完了**（ユーザー向け機能の TallyCard 項参照）。
2. 未レビュー領域の精読（**2026-09-25 で全領域完了**）: ~~`V6LateOperators`~~（3.507.7）/~~`V6SearchOperators`~~（3.507.9）/~~`V6HotfixPasses` 各パス内部~~（3.508.1）, ~~CSV~~（3.507.8）/~~UI 層~~（3.508.2 でエンジン契約との接点を確認、**2026-09-25 に全面精読**＝5 群で精読し 52 件＋取りこぼし 5 件を是正、`android-sdk.yml` で実コンパイル。history「画面層の精読 #2 の残り」。C# への移植は同節の一覧）。**（3.508.2）** `V6PortAnalyzer`（3.503.0）・`V6SwapSuggester`（3.507.4）・`V6SanityPort`（3.507.5）・`V6LateOperators`（3.507.7）は一巡。
   **(3.84.0, 並列監査で一巡＝`docs/history/3.0xx.md`)**。※`V6WebCompat` は 3.393.0 に撤去済み（Web 版は存在しない）。
3. ~~C++/NDK 移植は**不要**の結論（純Kotlin＋被覆対応Δ評価で十分高速）~~ **→ 撤回（3.136〜／第2期・第3期でネイティブ加速＝
   C++フル評価器＋SA/LAHC/ALNS/Polishチャンク＋JNI＋実行時パリティを実装。監査指摘は下記6/7）**。エンジンは ALNS/Destroy-Repair/
   ChainSwap3-4/C1BlockN/PathRelink/LNS/Reheat/Oscillation/適応的オペレータ重み/希望ロック枝刈り を実装済み。
   ~~§4 ILP matheuristic のみ意図的に未実装。~~ → CP-SAT の併走（3.727.51〜）と 3 人の組の仕上げ（3.727.139 既定 ON）が入った。
4. cons3n のデータ重複（Dﾃ→A4 が2行）は二重計上だが最適化器/チェッカーで一貫（SettingIssue が dedup を提案）。
   **（3.502.0 確定）** エンジン側の dedup は採点を変える＝HF77 対象・C++ パリティ期待値も動くため行わない。`DELETE_DUP_SEQ` のワンタップ修正で運用解消＝閉じる。
5. **E5「月全体の俯瞰」= ユーザーの明示 go まで保留**（決定記録）。指数(見やすさ12指標)で唯一70未満(58)だが、
   最低スコア≠最高価値・片手一本指/編集主体との緊張のため、着手も再提案もしない（明示 go があった場合のみ）。
6. ~~**[ネイティブ・保守性] C++評価器のパリティに自動テスト無し**（3.168.0系精読で判明）。JVM単体テストは arm64 `.so` を
   ロード不可（`NativeBridge.available=false`）→ Kotlin のみ検証。CI(Release Build/Android SDK)は CMake で `.so` を
   ビルドするので**C++コンパイルエラーは捕捉**するが**意味的乖離（重み取り違え等）は捕捉しない**。`Evaluator.kt`（や
   `MirrorCore`/`DeltaEvaluator`）を変えて `magi_native.cpp` を変え忘れると実機で番兵発火→**ネイティブ黙殺（速度退行・誤出力なし）**。
   3.171.0 で緩和策の一つ（ユーザーが明示的に照合を切れる「照合トグル」＋既定ONの維持）を実装。3.172.0 で
   `tools/native/host_parity_bench.cpp`（ホストビルド可能なパリティ+ベンチharness）を追加。
   **→ CI配線 完了（`docs/history/3.1xx.md` の「ネイティブパリティのCI自動化」3.178.0）**。`.github/workflows/native-parity.yml` が
   pull_request→main / push→main / 手動 で harness を g++ ビルド・実行し、mismatch>0 で非ゼロ終了＝ジョブ失敗。
   これで Evaluator.kt を変えて magi_native.cpp を変え忘れる意味的乖離が自動検出される。**残課題**: harness の
   合成問題は S<=64/T<=64・乱数生成で、実データ形状の網羅ではない（fixture 拡充は将来課題）
   **→ 3.357.0 で言語跨ぎパリティも追加**（旧: 照合は C++ scalar vs C++ bit-op ＝同じ言語どうしで、
   両方の C++ 経路を一貫して変えれば通ってしまった。`golden_eval_expected.txt` を Kotlin テストと
   `--expect=` の両側から固定し、片側だけの変更が必ず落ちるようにした）
   **→ 3.199.0 でフィクスチャ拡充**（`tools/native/state_to_flat.py`＝実 state JSON→flat 変換を新設し、
   CI が golden_state.json の実データ問題でも照合＋合成 builder に休シフト range/apt/c1/c2・実現不可能希望・
   -1/非canDo混入盤面を追加。この拡充が実バグ=SaChunk の -1 未対応を実際に捕捉した）。
   **→ 3.362.0 で2つ目の実データ形状 sample_v6 を追加**（golden は入力盤面 hard=0＝C++ の HARD族パスを
   実データで一度も exercise しないため、sample_state_v6 の hard=15 盤面を第2 fixture に。`--expect` を
   flat と出現順で対応づけ1回のベンチで両形状を言語跨ぎ照合。詳細は「パリティネットへ2つ目の…」節）。
   残課題: 合成問題は S<=64/T<=64・乱数生成で、実データ形状の網羅ではない（fixture 拡充は将来課題）
   残: real/user 相当の「構造的 covU が床超で blocked-now」な形状は依然 repo に無い
   **→ 3.409.15 で解消**（2026-08 実運用 state の**匿名化版** `blocked_covu_state.json`＝covU=4 が床0を超えて
   blocked-now、を第3フィクスチャとして追加。言語跨ぎ照合＋形状の回帰テストつき）~~。
   **→ 3.524.0 で「意味的乖離検出」を族単位へ強化して完了**。従来の `--expect=` 照合は hard/soft の集約値2つ
   だけで、golden/sample_v6/blocked_covu の3実データが**そろって apt=c41=c41s=c42s=0**（一度も発火しない）
   と判明——この4族はどちらの側にバグがあっても集約値だけでは検出できない死角だった（2族の重み取り違えが
   打ち消し合うケースも同様）。`Evaluator.fullEvalParts`/C++`fullEvalParts` に任意の族別 breakdown 出力を追加
   （引数省略時は既存呼び出しと挙動不変）し、`--expect=` ファイルに19族(MirrorKeys.all)の内訳行があれば
   `host_parity_bench.cpp` が族単位でも突き合わせるよう拡張。19族すべてを非ゼロにした `full_coverage_state.json`
   を4件目のフィクスチャに追加してこの死角を塞いだ（詳細は `docs/history/3.4xx.md`）。
7. ~~**[ネイティブ・堅牢性] 群index無検証のOOB（潜在）**（3.168.0系精読で判明）。探索オペレータ約13箇所が
   `p.bucket[p.sgrp[i]]`／`grpCnt[sgrp[i]*K+k]` を sgrp範囲未検証で使用しており、不正な groupIdx が渡ると
   C++側はUB（bucket=範囲外読み・grpCnt=範囲外**書込=ヒープ破壊**）でSIGSEGVし得た（Kotlin側は例外→
   runCatchingで安全退化するのと非対称）~~ **→ 3.171.0 で解消**（`nativeCreateProblem` に sgrp 一括範囲検証を
   追加し、外れていればハンドル生成自体を拒否=0返却。既存の「handle==0=native不可→Kotlinへ安全退化」という
   確立済みの契約にそのまま乗るため Kotlin 側の変更は不要）。
8. ~~**[軽微] SAチャンク自己整合の非対称**（3.168.0系精読で判明）。`runSaChunk` の番兵は `full != curVal` のみ。
   他3ランナー（LAHC/ALNS/Polish）は `curVal != st.score` の相互検査も持つ~~ **→ 3.179.0 で解消**
   （`runSaChunk` 末尾を `full != curVal || curVal != st.score` に対称化。受理時 curVal=st.score・revert で復元の
   ため通常は恒真＝挙動不変、不整合時のみ status=1 で Kotlin 退化。ホスト parity harness で compile+mismatch=0 確認）。

9. **[探索動学・要計測] 希望島研磨（3.496.0）への外部レビュー指摘 4 件**（3.500.1 で登録。詳細は `docs/history/3.4xx.md`「外部レビュー…の Android 同期（3.500.1）」）:
   ~~(a) 島ごとの評価枠を同日候補が先に使い切り窓・両翼・巡回が飢餓になる~~ **→ 3.501.0 で交互評価＋巡回 25% 確保（ユーザー指示・計測は history）**、
   ~~(b) `makesForbiddenRun` の事前枝刈りが禁止連続を**減らす**手まで落とす~~ **→ 3.501.0 で増分判定へ**、~~(c) ビームの `expandNode` が
   列挙順の先頭 `beamWidth*beamBranchFactor` 件だけを並べ替える~~ **→ 3.502.0 で走査 2 倍・良い順に保持（計測は中立）**、~~(d) `clearOutOfScopeWishes` が
   非同期診断の `settingIssues` を根拠にする~~ **→ 3.502.0 で `Problem.canDo` から再判定**。4 件すべて完了（Kotlin が正・C# 同期済み）。

10. ~~**[UI・同型] 「なおし方を見る」の連打防止が盤面の変更で解除される**~~ **→ 3.502.0 で `UiState.checkRev`（検査世代）へ**（3.500.2 で登録。-MAGI_PC 側の外部レビュー第3段）。
   `GuidedFixDialog` の `pending = remember(ui.schedule)` は setCell 直後の schedule 変化でリセットされるが、`coverageDiag` の再検査はまだ
   終わっていない＝古い診断の候補が再有効化され、素早い2回操作で covO と covU を同時に作れる。C# は `UiState.CheckRev`（`makeUi` ごとの検査世代）
   を追加し「押下時より新しい世代の反映」でだけ解除する形に直した（`GuidedFixFlow`）。Android も同じ形（UiState に検査世代を足す）で直す。


11. ~~**[UX情報設計・ユーザー決定2026-09-17] 個人上限 0 は設定ミスではなく意図的な制約（パート等）として扱う**~~ **→ 3.723.1 で表示を実装**（2026-10-22 ユーザー決定「推奨で」: 表示名「対象外（上限0）」、入力診断の上限0の案内は `SettingIssue.zeroCap` で直す項目に数えない（分析の上段・編集タブの「！」）、上限を上げる誘導文を削除。採点・エンジン不変。②除外の代償の説明と実機 design-review は残る）。
   再現データでは 桒澤/大島 の該当が 0 になる代わりに c1 32→116・重み付き 2849→4877（残り 4 名の余裕ゼロ）が
   起きるが、これは「働ける人が減った代償」であり是正対象ではない。UI誘導は「上限を上げてください」を主導線に
   **しない**（`mayPlace`/上限0除外(3.507.0)は仕様どおり）。残る論点は表示のみ: ①「0になった」ことがエラーに
   見えないこと（例:「パートのため対象外」）、②除外の代償（他制約が寄る理由）の説明、③ワンタップ設定修正・
   Sanityの誘導文でパートの上限0を「直すべき項目」にしないこと（誤って0になった正規職員の検出は別条件が必要）。
   実機のdesign-review時にこの方針で確認する。
   ~~実機報告「大島愛の Dﾃ が上限 0 なのに 1 件割当」の調査で、`handleOptimize` の最終番兵が発火時に `finalSched` を
   `cappedInput`（`inputReport` と同じ盤面）でなく `normInput`（外す前の生入力）へ戻していたバグを発見・修正~~ **→ 3.513.0 で解消**。
12. ~~**外部レビュー（2026-09-07、ユーザー提示 3 表）の提案＝決定・測定待ち**~~（3.509.2 で仕分け。詳細は history 3.509.2）。
    **→ 2026-12-23 に照合して閉じる**: (a)(b) は測って不合格、部品ごと撤去済み（2026-09-25・2026-10-22。コードに残るのは 4〜5 人の循環交換 `cyclicSwapMaxK` だけ、既定 3）。(c) は決定 D9 のまま（決め直すときだけ）。(d) の 6 案は 3.529.0〜3.727.90 で実装済み。以下は当時の記録＝「既定OFF維持」とある部品は、もう無い。
    (a) 評価定義: C2 を不足量、C41/C41s を距離で評価＝HF77・言語跨ぎ期待値・C++ 5 箇所を同時に変える目的関数変更。300 試行ペア比較（品質 10%・速度 10%・必須退行 0）を通してから。
    (b) 探索動学: C2 専用研磨＝3.511.3 `C2Polish` 実装・iter15 で**全170ペア無変化**（合成ケースのcons2は不足最大1件でバッチ化の優位性を試せていない＝検証不能、既定OFF維持。deficit≥2の合成ケース追加か玉突き拡張の実装後に再計測）
        **→ 3.524.0 で `tools/loop` に `c2deficit`（cons2目標を不足2件以上へ）・`c42pair`（cons42違反を実際に仕込む）の2分類を追加（30→42ケース）し検証可能にした。
        小/中/大×5seedのスコープ付き再測定では `C2Polish`/`C42FlowPolish` とも**全ケースで旧腕と完全同点**（新たに仕込んだ初期違反は一般探索の段階で解消済み＝専用研磨に残作業が無い）。
        「検証不能」から「実測して無風」に前進したが既定OFFは維持（全170ペアでの正式ゲート再測定は未実施、詳細は `docs/history/3.4xx.md`）**／
        C41・C41s の最小費用フロー研磨＝3.511.5 `C41FlowPolish` 実装・iter16 で**不合格**（170ペア新良21/同等143/旧良6、品質+0.14%・速度+1.1%とも10%未達、必須が増えた試行2件、既定OFF維持。c42/c42s は別途 3.511.7 `C42FlowPolish` 実装・iter18 で**全170ペア新旧同等**＝合成ケースにc42違反の仕込みが無く検証不能、既定OFF維持）／
        族選択を件数×重み×改善可能性へ＝3.511.6 `familyPriorityScore` 実装・iter17 で**不合格**（170ペア新良10/同等143/旧良17、品質−0.26%、必須が増えた試行9件、既定OFF維持）。
        3.512.0 で「並べ替えても`repair()`の貪欲な早期採用（最初に成功した起点をすぐ採用）の下では効果が埋もれる」という仮説から
        `Params.bestOfK`（既定1、2以上で最大bestOfK件を実際に`search()`し`betterReport`で客観的に最良の一つを採用）を実装・iter23で**不合格**
        （170ペア新良15/同等138/旧良17、品質−0.17%、必須が増えた試行12件はlarge-infeasibleに集中、既定OFF維持。ユーザー判断で検証終了）／採用 0 時の探索半径拡張＝3.511.1 `StallEscalationConfig` 実装・iter13 で**不合格**（170ペア全件無変化＝発火条件「クラスタ全体で1巡も採用0」が実質発火しない、既定OFF維持）。発火条件を「直近ラウンドの採用数が閾値未満」等へ緩めた再設計が要る（測定）／C1 重複窓の連結成分化＝3.511.9 `C1RepairAnalysis.solveComponent` 実装・iter20 で**全170ペア新旧同等**（合成ケースに複数cons1窓の近接局面が無く検証不能、既定OFF維持）／C3n の前後余白込み LNS＝3.511.8 `C3nMarginLnsPolish` 実装・iter19 で**不合格**（170ペア新良1/同等168/旧良1、品質±0.00%とほぼ無風、既定OFF維持）／
        循環交換の 3〜5 人拡張＝3.511.2 実装・iter14 で必須退行0だが品質・速度10%未達＝**不合格、既定OFF維持**（試行数20回/日では170ペア中1件にしか当たらない、増やせば変わる可能性）／適応的予算配分／~~C3「選択日ペア交換」~~（3.510.0 実装・iter8 で品質 +0.04%＝不合格、既定 OFF 維持。統計ゲートでは合格したため 3.610.0 で現行コードに再測定＝230ペア中229が同一盤面・勝1/負0・p=1.0＝**不合格、昇格見送り**。後続パスが同じ改善を先に拾うようになった）＝いずれも `tools/loop` で測ってから 1 件ずつ。
    (c) D9 の方向別合成（片側だけ個人優先）＝決定 D9 は完全上書き。要件変更の明示があれば。
    (d) UX: 高度修正の適用前プレビュー（対象・変更セル数・必須/ソフト/希望の前後）、自動修正候補の比較、実現不能と探索不足の分離表示、
        時間予算/並列数/アルゴリズムのプリセット化、操作名付き Undo 履歴、利用者向け名称（「破壊」「LNS」「HF80」を出さない）＝画面設計。実機ビルドと design-review が要る。
13. **自動化方針（`docs/automation.md`）の「未」**: (a) 停滞時の探索半径・職員数・窓長の段階的拡大（測定。現行の停滞機構は `docs/stall_escape.md`）／~~(b) 採用ゲートの一本化~~（3.509.5 `adoptionGate`）／
    **→ 2026-12-23 に照合**: (a) は 3.511.1（iter13 で全件無変化）のあと撤去済み。(c) は採用基準を増やさない決定（`CLAUDE.md`）で入れない。(d) は 3.727.90 で利用者が時間の選び方（3/5/7 分・指定）を決めた。残りは (h) だけ＝先に #34 の実機確認。
    (c) 必須減少時のソフト損失上限（5%）＝採用基準の変更（決定待ち）／(d) 時間予算の自動計算（規模・必須数から）／~~(e) 3〜5 職員循環交換の 5 人まで拡張（測定）~~（3.511.2、backlog #12(b) と同一実装）。
    ~~(f) 安全ゲート（`FixApplyGate`）合格の先頭候補を利用者のタップなしで自動適用（自動化 UX 評価 優先 1 の後半。適用後に「変更を見る／元に戻す」）~~（2026-10-23 AX 代行役 `AgentLoop`＝作成の直後に自動適用・ホームのカードで当てた手と［代行の分を元に戻す］）／~~(g) 1 手候補ゼロ→「自動で整える」（区間交換・循環・成分修復・LNS）への自動接続（優先 2、Undo は接続全体で 1 回）~~（2026-10-23 AX 第2段 `AgentLoop.widen`＝仕上げ研磨を 1 回だけ・差分を FixApplyGate に通す）／(h) 前景/背景の自動選択（優先 5）／~~(i) 内部用語の詳細設定への隔離（優先 7、design-review）~~（3.551.0: ラベル/説明/busy 表示の文言を利用者向け語へ。design-review は実機ビルド後）。
14. **[2026-12-23 に照合して閉じる] 重み・時間配分の外部分析（2026-09-08、ユーザー提示。最新 main とログ 10 本の傾向）＝適応制御として導入しペア比較で採否**:
    **→ 照合**: (a) は入った（切替は 3.724.0 までに撤去＝常時）。(b) は今も採用 0 の巡で抜けるので減らさない。(d) は不合格・撤去。(e) は利用者が重みの数値で決めた（fair 50・c2/apt 20・covO 50）。(f) の数値は古い値が前提で、複合手は 3.615.0・3.656.0 で入った。下の「維持」の数値も当時のもの（今の値は `MirrorKeys.weights` と `ObjectiveWeights`）。
    (a) C1 共同 LNS・個人共同 LNS を「短時間試行→改善時だけ拡張」（3.510.2 で `lnsAdaptive` 実装・iter9: 退行 0・品質 ±0・速度 平均 +10%/実データ −23%/中央値 −1.5%＝規則上不合格。**→ 3.514.0/3.518.0 で既定 ON**（`PolishGate.lnsAdaptive = true`、画面トグルあり）。
        ログでは両 LNS が後処理時間の 75〜91% を占め採用 0／(b) 後処理 4 巡→基本 2 巡・採用時だけ最大 4／固定長ブロック交換（11/13/17/19/23/28 日）を違反窓長・禁止連長・希望島半径からの動的窓へ＝3.511.0 `dynamicBlockLengths` 実装・iter12 で**不合格**（大・充足不能ケースで必須+1、既定OFF維持。単一パスのkeep-bestがチェーン全体を保証しない経路依存）／
    (d) C2・C41/C41s を不足量・超過量評価へ（評価仕様変更＝#12(a)）＝3.512.0で`Problem.quantitativeRangeEval`として実装・既定OFF（3.642.0 で統合段 `EliteIntegrationPolish` への伝達漏れを修正＝それまで統合の採点は二値評価だった。「全層」と書いたのは過大だった）、（全面改修 P2d-④ 2026-10-22 で撤去）
        iter21で**不合格**（170ペア新良5/同等153/旧良12、品質±0.00%・速度-1.1%とも10%未達、必須件数が増えた試行6件はlarge-infeasible
        カテゴリのみ〈平均122.00→122.60、供給不足枠で不足量評価が異なる手を選ぶ〉、既定OFF維持）／(e) apt・fair・weekly は重みを変えず辞書式の副目的（apt 偏差→fair 最大偏差→weekly 最大偏差→偏差合計→変更セル数）で比較（採用基準の変更＝決定待ち）／
    (f) low と c3m の A/B（提示時は low=90→60・c3m=2。現行は `MirrorKeys.weights` で low=120・c3m=6＝3.522.0/3.556.0。HF77: 明示数値の指示があれば）。low の値自体より「一時的に low を悪化させ同一トランザクション内で戻す複合手」を先に強化／
    ~~(g) 予算超過の回帰試験（内部ループが 100〜250ms ごとに停止判定、300 秒設定で実時間 305 秒以内、停止要求から 5 秒以内、例外ワーカーで固まらない）~~ **→ 3.511.4 で完了**（`BudgetOverrunTest.kt`。V5/ALNS/RSI/PORTFOLIOは固定スラック±3000msで自然な予算超過を検証、RSI_PLUSはフェーズ下限（backlog#16）を踏まえ別途60秒上限で検証、停止要求は300ms計算後に5秒以内で反映、`runMultiWorker`は一部/全ワーカー例外でも2秒以内に制御が返ることを検証。ループの100〜250ms間隔そのものを直接計測する単体テストは無い（本番コードへの計装が要るため見送り）。2026-09-16 に本行の打消し線漏れを是正（実装は既にmain）。**RSI_PLUS の 35 秒下限は 2026-10-25 に解消**（M-04: 下限の合計が予算を超えるときだけ予算の締切でも止める。41 秒以上とポートフォリオのロールは不変。RSI_PLUS も他の方式と同じ 1 秒＋3 秒の枠で検証）。
    維持: HARD 辞書式・HARD 桁 1e9・HARD 族分類・C1=50/C3mn=90（現行 `MirrorKeys.weights`。提示時は各 30）・8 ワーカー・後処理予約 25 秒・月内完結。
15. **「制約クレジット台帳付き複合修復」（2026-09-08 ユーザー提示設計）＝机上評価済み（history 3.510.2 補遺）** **→ 2026-12-23 に照合して閉じる**: (b)(c)(g)(l) は採用基準を増やさない決定（`CLAUDE.md`）で入れない、(d) は外しても探せる範囲が狭まるだけ、(e)(f)(h)(k) は不合格・撤去（`debtExploration` だけ既定 OFF で残る）。以下は当時の記録:
    ~~(a) 族別 Credit/Debt を採用ログ・完了表示（`ChangeSummary`）へ出す＝判定不変の可視化~~（3.510.3）／(b) 件数倍率上限（≤3/≤1/≤2）と Total 厳密改善＝採用基準の追加。
    実データの採用 31 件中 12 件を却下するので**入れない推奨**。入れるなら明示 go＋weekly/fair/apt を対象外＋opt-in で `tools/loop`／
    (c) 明示個人範囲の最終悪化禁止＝現行採用に影響 0。HARD 扱いにする決定があれば／(d) 一時 HARD 負債の禁止＝既存 `C1JointLnsPolish.hardDebt=1` の撤去（要計測）／(e) C2/C41 不足量評価＝#12(a)。
    設計 v2（3.510.3 補遺）: (f) 中間探索の件数 debt（C1/個人共同 LNS の totalDebt/c1Debt/personalDebt）を重み基準（負債 ≤ クレジット×係数）へ＝3.510.4 `WeightDebt` opt-in 実装、iter10 で新良 0・旧良 15・必須 +2 が 1 件＝**不合格、既定 OFF 維持**／
    (g) 凸型負債 W×D(D+1)/2（族単位で採用 31 件中 1 件却下、職員集中は未計測）＝採用基準の追加、opt-in＋計測／(h) 族別予算 Priority=W×違反量＝HARD 残存盤面で SOFT が 0 になるので下限つきで計測／
    (i) 設定由来倍率（明示個人 ×3）は不要（D9 で群目標を置換済み、チェッカーとずれる）／(j) WeightProfile は重みが設定化されるまで不要。
    仕様 v3（3.510.5）: (k) 成分修復の一時負債予算 `ConstraintRepairInference`＝opt-in 実装、iter11 で新良 8・旧良 12・実データ全件同一＝**不合格、既定 OFF 維持**／(l) 同点処理「変更セル数」の段＝採用基準の追加（決定待ち）／
    (m) C# `ConstraintRepairInference` は origin/main に無い＝push 後に Kotlin と突き合わせる。
    仕様 v2.1（3.512.0、ユーザー提示「適応型制約違反研磨エンジン 完全統合実装仕様」）: iter11 の無差別の一因として `search()` の
    ビームトリムが単一プールのため負債候補が飢餓しうる構造を発見し `Params.debtLaneSlots`（二車線ビーム、既定 0）を実装。
    trimFrontier のビーム縮小バグ（3.512.3）を修正した分離条件 iter22 で**不合格**（170ペア新良8/同等135/旧良27、品質−0.18%、
    個別10%超退行1件、既定OFF維持）。**ユーザー判断（2026-09-09）で検証・追加実装を中止**——仕様書の重い機構
    （結合度認識型負債テンソル§7.1・Restless Bandit§12・並列トランザクション§13・予算再配分）は着手しない。
    WeightDebt(iter10)・ConstraintRepairInference(iter11)・familyPriorityScore(iter17)に続き「族別一時SOFT負債」
    「族優先度スケジューリング」系統は4・5度目の不合格＝新しい具体的な測定可能な仮説を伴わない限り再検証しない。
16. ~~**[探索動学・実機影響は無し・決定待ち] RSI_PLUS のフェーズ予算按分に35秒の暗黙下限**~~ **→ 2026-10-25 に解消（M-04: 段の下限の合計が予算を超えるときは予算の締切でも止める）**（3.511.4 `BudgetOverrunTest` で発見）。
    `runRsiPlus`（V6NativeOptimizer.kt）は Seed/Hypothesis/Refine/Polish の4フェーズへ `max(10, budgetSec*0.2)`/`max(10, budgetSec*0.35)`/
    `max(10, budgetSec*0.3)`/`max(5, 残り)` で予算を按分し、budgetSec<50 ではほぼ常に 10+10+10+5=35秒が下限になる（1秒予算でも実測36秒）。
    production の予算（後処理予約25秒を含め常に数十秒〜300秒、backlog #14(g) の実要件「300秒→305秒以内」も無傷）では発生しないため
    実害は無いが、将来 UI から短い予算（プレビュー・クイック実行等）でRSI_PLUSを呼ぶ機能を足す場合は踏む。フェーズ下限を
    budgetSec に応じて緩めるかは探索動学の変更＝明示指示があれば。現状は放置で良い（実機で踏む経路が無い）。
    関連: 3.600.0 で按分を `rsiPlusPhaseBudgets` に切り出し、`V6OptimizerOptions.roleBudgetFit`（既定OFF、#34(b)・3.601.0 で有意差なし、2026-09-25 撤去）が予算按分側の対処だった。
17. ~~**[表示のみ] 設定タブ・勤務表タブの文字サイズ階層**（3.515.4 の続き）~~ **→ 3.515.5 で完了**。
    `MagiSetupCards.kt`・`MagiScheduleViews.kt`・`MagiDashboardCards.kt`を`docs/DESIGN.md` §3.3の階層
    （章=titleMedium／節=titleSmall／本文・行=bodyMedium／補足=bodySmall／label=部品ラベル・チップ・凡例のみ）へ統一。
18. ~~**[要継続調査・ユーザー承知の上でmainへマージ済み] 重み表全面見直し（3.522.0）後、厳密ピン(staffRange lo==hi)保護に
    残存する穴**~~ **→ 3.523.0で完了**。デバッグ計装（呼出直前に盤面をdeep copyしてからexactPinRegressionで
    比較、`chain.adopt`/`replaceBoard`全箇所＋関数末尾の絶対値チェック）で全経路を追ったが不一致ゼロ＝
    exactPinRegression(staffRange lo==hi)は無傷と判明。実際の失敗はテスト内の**別の**assertion
    （希望固定`lockedCells`の値保持）で、`C1WindowPolish.applyC1IndexChainRepair`の候補日フィルタが
    `p.wishLocked(staff, d)` を見ておらず、他の全パスが持つガードだけこの1関数に欠けていた
    （`C1DeltaPrefilter.screenCell`の合算delta方式はpref+1と他族-1が相殺してNEUTRAL判定になり得るため
    生成側で塞ぐ必要があった）。候補フィルタへ`!p.wishLocked(staff, d)`を追加して修正、
    `PinInvariantTest`green化。`CombinatorialRepairTest`・`ViolationComponentRepairTest`の
    `combineTwoRejectedState`もcons41を4重複させ「単独不採用(タイ)・結合で採用」の性質を新重みで復元
    （詳細はdocs/history/3.4xx.md）。
19. **[探索動学・決着（3.571.0、weightedScore 勝ち 0/40＝既定OFF維持）] HARD 同点時のタイブレークが探索と公式で食い違う**（3.568.0 で測定・登録）。
    公式の `betterReport` は第2キー `weightedScore`（HARD 族の重みも入る）だが、SA/LAHC のコア loop と
    `SaOptimizer` のワーカー横断 best が使う `fullEval` は `hard1` を**生カウント**で合算する＝HARD 件数が
    同点なら族の重みを見ない。乖離が残るのは `fullEval` で決める 11 箇所だけ（RSI・チェーン選抜・研磨・
    番兵の 87 箇所は既に `betterReport`）。実測: 実データ 7 件×3 seed の 21 走行中 12 走行で発生・計 30 件
    （HARD 同点遷移の 0.01〜0.1%）、形はすべて「c3n(9000) −1 / covU(10000) +1 で soft を下げる」。
    ただし最終盤面は 7 件中 6 件が単一族か同重み族へ収束し、**最終出力を決めた形跡は無い**。
    この性質自体は 3.522.0 の重み表全面見直しの動機として業務担当者が既に指摘済みで、隣接案
    （HARD 内部重みを辞書式の独立段にする＝外部仕様 v12.1 Gate 5）は 3.510.3 で決定待ちに登録済み＝**同じ枠**。
    直す場合は `ObjectiveParityTest`（この非対称を固定しているテスト）の期待式も設計変更の対象になる。
    **明示指示＋`tools/loop` のペアベンチが前提**。経緯と再現手順は `docs/history/3.4xx.md` の 3.563.0〜3.568.0 節。
    **→ 3.571.0 で計測実装＋ペアベンチ実施**（`SaParams.officialTieBreak`、既定OFF・選定ロジックは無変更）。
    実データ4件×10seed×20秒×4ワーカー＝40走行で HARD退行0/40・weightedScoreの勝ちは0/40＝**採用基準を満たさず
    既定動作は不変**（この決定自体は維持、詳細は `docs/history/3.4xx.md`）。
    **→ 2026-10-18 の測定（コード不採用）で探索の目的関数側（`PolishGate.searchHardFamilyTiebreak`）も実装・測定**: 6件×5seed×60秒で必須差0/30・weighted平均−20[−101,+61]・
    sample_v6は5/5悪化＝**既定OFF維持**。
20. ~~**[C# パリティ・要調査] `-MAGI_PC` の `PinInvariantTest.PostOptimizationHoldsPinsAcrossRandomStates` が赤**（3.569.0 の同期時に
    発見。random#1「実現可能な希望（職員0 日5）が後処理で動いた」。同期前の 6276edf でも同じ＝今回の変更と無関係）。
    Kotlin の同名テストは緑なので、C# の後処理チェーンのどこかが `wishLocked` を破っている。C# 単独では直さない
    （パリティの原則）＝Kotlin 側の同じ入力（`BusyState(JavaRandom(0x91A7L))` の random#1）で差分を取ってから同期する。~~
    **→ 3.571.0 で解消**。Kotlin側は当初から緑＝原因はC#単独の実装漏れ3件（①`C1IndexChainRepair`候補日フィルタに
    `WishLocked`ガード欠如、②`HF66`/`HF67`の`IsBetter`判定に`ExactPinRegression`ガード欠如、③`HF80StrategicOscillation`
    が基準盤面`original`を持たず`ExactPinRegression`も欠如）。3件とも3.523.0のC1WindowPolishと同型の
    「他パスは持つ厳密ピン保護ガードが1パスだけ欠けていた」移植漏れ。Kotlin/C++は無変更。`-MAGI_PC` commit
    `b1f4b64`、MagiEngine.Tests 856/856緑（詳細は `docs/history/3.4xx.md`）。
21. ~~**[将来課題・実装不要] タグ成果物（リリース APK）を GitHub Release アセットへ移す**~~（3.570.0、ユーザー決定
    「将来的にGitHub Release assetへ移す」）。~~現状は `release-build.yml` が `v*` タグで `actions/upload-artifact`
    （`retention-days: 14`）へ APK を置くだけ＝Actions アーティファクトの保存枠を消費し、`cleanup-artifacts.yml`
    の除外リスト（`app-release-` prefix）で個別に保護している。~~
    **→ 2026-09-22でユーザー明示go・実装完了**。`release-build.yml`にタグビルド専用の`publish-release` job
    を新設し、`gh release create`/`gh release upload`（追加の第三者actionは使わず既存のgh CLIのみ）で`v*`
    タグへAPKをRelease アセットとして添付する。書込みトークンは`report-failure`と同じくこのjob単独に分離
    （3.567.0で確立した「ビルドjobは読み取り専用」方針を踏襲、Gradle子プロセスへ書込み権限を渡さない）。
    `release` jobの受け渡し用アーティファクトは`release-apk-handoff-<sha>`（retention-days:1）へ改名し
    `cleanup-artifacts.yml`の保護対象から外した（恒久コピーはRelease アセット側）。**手動実行
    （workflow_dispatch）はRelease を作らないため`app-release-*`・retention-days:14・cleanup-artifacts.yml
    の保護を従来どおり維持**（署名鍵・Lintゲート・縮小は引き続き対象外＝今回の変更に含まない）。
    **→ 2026-09-22に実タグpushで動作確認完了**。初回`v3.608.0-verify-release-asset`は`gate`のDesign lintで
    落ちた（P6誤検知＋P10 baseline陳腐化、いずれも今回の変更とは無関係の既存不具合。原因調査・修正は同日）。
    修正コミット`fa84633`を`v3.608.1-verify-release-asset`で再検証し、`gate`→`release`→`publish-release`
    全ジョブ緑、GitHub Releaseが実際に作成されAPK（`app-release.apk`、44.9MB）がアセット添付されることを
    確認（使った Release は削除済み）。
    backlog#21は完全に決着。
22. **[要人手対応・ツール権限外・再オープン] main の branch protection / ruleset が未設定**（2026-09-16、
    外部監査で指摘・3.572.0で確認）。force-push・削除・CI未通過コミットの直接 push を防ぐ設定が repo 側に
    無い。このセッションで使える GitHub MCP ツールに branch protection/repository ruleset を変更する手段が
    無く（`gh` CLI・直接 API access も環境上不可）、コードやワークフローの変更では実現できない＝**GitHub
    Web UI（Settings→Branches→Branch protection rules、または Rulesets）から人手で設定が必要**。
    推奨設定: main への直接 push 禁止（PR 必須）、必須ステータスチェック（Design Lint／Native Parity Check／
    V6 Engine Check）、force-push 禁止。CLAUDE.md の運用（「main へのマージは本人の『mainにマージする』で
    squash」「force-push は自分の作業ブランチだけ」）は既にこの制約を前提に運用されているため、設定しても
    通常のワークフローへの影響は無いはず。
    **経緯**: 一度「ユーザーがGitHub Web UIで設定した」との申告を受け完了扱いにしたが（2026-09-16）、
    別の監査で GitHub の設定画面が実際には「Rulesets: You haven't created any rulesets」「Classic branch
    protections: have not been configured」「main branch isn't protected」を示していると報告され、
    完了申告と食い違った。このセッションには branch protection の状態を照会するツールが無く、
    どちらの報告が現状を反映しているか自分では確認できない＝要再確認としていた。**2026-12-25 に確認: main は未設定**（設定は人手。一覧は Issue #579）
    （設定完了時は実際に GitHub の設定画面で Active になっていることを目視確認してから閉じること）。
23. ~~**[将来課題・要専用パス] `docs/screen_spec.md` §08b の SOFT テーブルが古い**~~（2026-09-16、
    外部監査契機の19→20族修正時に発見・3.572.0）。**→ 3.577.0で修正・完了**。`weekly`行を追加し
    「SOFT（できれば・15種）」へ、HARD/SOFT両表の重みを現行値（`MirrorKeys.weights`）へ更新
    （groupViol 11000/covU 10000/c3n・c3w 9000/pref 8000、low 120/c3mn 90/c1 50/high 25/c3 15/
    c41s・c42s・covO 10/c41・c42 9/c3m 6/c2・apt 4/fair・weekly 2）、重み降順の並びに揃え、
    「違反箇所の出し方」のセル系にc3w・場所なしにweeklyを追加。`docs/sudo_model.md:500`の重み値引用
    （c1=30/c3mn=30/covO=5.0という3.522.0以前の値）も現行値へ修正。
24. ~~**[要product判断・実データで実害確認済み＝深刻] `restShiftIndex`（`MirrorCore.kt`）の記号依存＋無言の0退避**~~
    **→ 3.603.0で完了**: 業務担当者の明示go＋grillingを経てフル改修を実装。`ShiftRole{None,Rest}`を
    `Shift`に追加し、`restShiftIndex`は記号一致でなく`role==Rest`の付与先を返す（無ければnull、
    フォールバックは撤去）。`Problem.restIdx`を含む全参照約20ファイルを`Int?`へ全面伝播
    （ユーザー指示で「入口だけブロックする縮小案」を明示的に却下）。JSON後方互換（旧schemaは記号"休"へ
    自動付与）・UIトグル（`Ws1Editor.kt`「休みとして扱う」単一選択）を追加。詳細は
    `docs/history/3.4xx.md`（3.603.0）。
    （2026-09-16、外部監査で指摘・実データ4件で再現確認・3.574.0）。`fun restShiftIndex(state) =
    shifts.indexOfFirst { it.kigou == "休" }.takeIf { it >= 0 } ?: 0` は①表示記号"休"への文字列一致
    ②見つからなければ**無言で index 0 を休とみなす**。設計自体は過去に2度精読済み（`docs/DESIGN.md:116`
    の原則、`design_lint.py` P10のラチェット、`docs/data-models.md:78`が挙動を明記済み。詳細は
    `docs/history/3.4xx.md`3.419.0/3.420.0節）で、3.416.0（方針「休は通常のシフト定義」）が「休」削除禁止を
    撤廃したため到達可能になった、という筋も既知。
    **実データ4件（sept2026/blocked_covu/golden/sample_v6、いずれも実運用データの匿名化版）で
    `Ws1Ops.removeShift`（通常のUI編集操作と同じ経路）により「休」シフトを削除し再現・実害を確認**:
    削除後、`restShiftIndex`は新しい先頭シフト（実データでは一貫して"Pｼ"）を「休」とみなし、`fillShift`が
    旧休セルをそのシフト（担当不可なら群の担当可能な先頭シフト）へ**すべて実勤務として埋める**——
    「休みだった日」が一斉に出勤扱いになる。結果、**4件すべてでHARDが激増**: sept2026 hard 0→60
    （うちc3n＝禁止連 0→60）、blocked_covu 4→44（c3n 0→43）、golden 0→46（c3n 0→46）、
    sample_v6 15→73（c3n 2→65）。weightedScoreも5〜104倍に悪化（例: sept2026 5245→543578）。
    covO/highも軒並み15〜20倍規模で急増（想定外の出勤による人員過剰・上限超過）。**理論上の懸念ではなく、
    通常のシフト編集1回で実データが即座に大量のHARD違反を抱える状態になることを確認済み**。
    **→ 3.576.0でgrilling実施・暫定対応を実装**: ①探索エンジンのHARD一時負債許容（DebtBudget）は
    見送り（既存のkeep-best原則を維持、効果未測定の新機構は入れない）。②3.416.0（休も他シフトと同等に
    削除可）は反転しない＝削除自体は引き続き許可。③スケジュールセルは必ず有効indexという設計（データ
    モデル）は不変。④対応は`Ws1Editor.kt`の削除確認ダイアログに限定＝削除対象が「休」のときだけ
    「休だった日は自動的に他のシフトへ変わります。」を表示し、削除前にユーザーへ明示する（UI層のみ、
    エンジン・チェッカー・restShiftIndexのシグネチャは無変更）。フル改修（`ShiftRole`データモデル追加・
    JSON互換のschema変更）は引き続き保留。**2026-09-20 grillingで再確認**: フル改修は
    `docs/data-models.md`が3.345.0/3.416.0で二度確定させた「休は通常のシフトの一つ・記号一致で解決」の
    方針転換にあたり、参照箇所11ファイル・JSON schema変更を伴う。暫定対応（削除確認ダイアログ）で
    実害は回避済みのため、業務担当者の明示指示があるまで保留を継続（ユーザー判断）。
25. ~~**[運用・要個別判断] Dependabotのminor/patch group化設定後、既存の個別メジャー更新PRが残っている**~~ **→ 解消（2026-09-26、#216・#217 を利用者判断でマージ、両 repo ともオープン PR 0）**
    （2026-09-16、外部監査で指摘）。3.572.0で`dependabot.yml`にgroup設定を追加したが、設定変更は既存の
    オープンPRを自動では統合・クローズしない。既に作成済みのメジャーバージョン更新PR（5件程度、
    actions/checkout・upload-artifact・cache・github-script・setup-android）は個別に採否判断が必要
    （それぞれ独立したメジャー更新でCI結果を見て判断する話＝一括処理は不可）。
26. **[探索エンジン・要個別grilling＋tools/loop測定] 探索ロードマップ（外部提案、2026-09-16）の未着手部分**。
    3.575.0（全工程正式最良保存＝pickBestStage）と3.576.0（削除時の暗黙置換封鎖）で提案の①②③は
    実装済み（①正式比較器hard→weightedScore→totalは無変更・重みと探索予算は別管理のまま、
    ②削除時の意味破壊防止はUI確認ダイアログで対応、③統合の改善を後処理が食い潰す機会損失は
    `pickBestStage`で解消）。残る提案は個別に測定してから採否（**DebtBudget型の一時負債許容は
    3.576.0のgrillingで見送り済み・再提案しない**）:
    - ~~並列所有権・停止・統合経路の監査（親子で同一Semaphoreを共有するとデッドロックし得る、盤面の
      所有権・乱数のワーカー分離・単一Reducerでの最良更新・実行世代スナップショット）。~~
      **→ 2026-09-21 監査実施・該当なしと確認**。`grep -rl "Semaphore" app/src/main/java/`は0件＝
      このコードベースに`Semaphore`は一つも存在しない（並行処理は`Mutex`/`synchronized`のみ使用）。
      外部提案が挙げた「親子で同一Semaphore共有のデッドロック」という具体的な機構は実装に存在せず、
      提案側が本コードベースを正確に把握せず一般的な懸念テンプレートを当てはめたものと判断する。
      盤面所有権・乱数のワーカー分離・単一Reducer・実行世代スナップショットの各観点は、
      `V6NativeOptimizer.RunSlot`（コルーチンコンテキストでの実行ごとの箱運び）・`sharedTrajectories`
      のロック方式など既存の設計で個別に対応済み（本セッションでの精読範囲では新規の欠陥は未発見）。
    - ~~既定OFFの専用修復腕（C2/C42専用・C1成分修復・C3n余白LNS・CountChain等）を「対象違反が残る
      局面でだけ条件付きに接続」する再活性化基準（腕の自己申告改善でなく正式評価での寄与を見る）。~~
      **→ 3.580.0でgrilling実施・メカニズム実装済み**。決定: ①DebtBudgetは対象外（既に見送り済み）。
      ②「正式評価での寄与」＝実行中の`betterReport`/`reportComparator`（オンライン比較。tools/loopの
      gate.py4部門ゲートとは別レイヤーと確認）。③既定は現状維持、条件成立時だけ腕ごとの新規
      `xxxReactivate`フラグ（既定OFF）で「対象違反のbreakdown生値」を見て試す。腕自身の自己申告
      カウンタ（`TuningTelemetry.countChainApplied`等）は判定に使わない。④5腕（C2Polish/C42FlowPolish/
      C1成分修復/C3nMarginLnsPolish/CountChainPolish）同時に同じ形で実装（`V6HotfixPasses.
      targetFamiliesRemain`＋各腕呼び出し箇所のOR条件、`ArmReactivationTest`で固定）。各パス自体は
      既存どおりchain.adopt/replaceBoardで無条件反映されるが、パス内部が自分のkeep-bestで非退行を
      保証する既存設計（`runPostOptimization`のKDoc）は不変＝呼ぶかどうかの判定だけを追加。
      **→ 3.581.0で進捗**: tools/loopに5腕分の`xxxReactivate`featureキーを追加。C2Polish/C42FlowPolish/
      CountChainPolishは既存ケース（c2deficit/c42pair/46ケース）で再ゲート可能なため5seed×46ケースの
      再ベンチマークを実行中（バックグラウンド）。C1成分修復は`sequentialBlindSpotFixture`
      （`C1RepairAnalysisComponentsTest`、5人1組=全可1:休班2:夜班2の単体実証済み構成）を
      8/16/30人×14/28/31日へ比率タイルして`V6HotfixPasses.runPostOptimization`（決定的モード）へ
      直接プローブ（教訓#30＝本番導入前にまず発火確認）した結果、**全9組み合わせで
      useComponents=false/true とも完全同点（c1=0に一致）**＝単体テストでは再現する「視野の狭さでの
      手詰まり」が、フル後処理チェーン内では`exactWindow`の**前**に走る他のC1修復パス
      （時系列DP・広域ビーム・自己再配置・index駆動修復）が先に解消してしまい、component-repair
      固有の効き所へ到達しない（iter20の実データ4件での結果と同じ構造、規模を変えても再現せず）。
      C3nMarginLnsPolishも同型のearly-pass-consumption構造が疑われる（iter19の診断と整合）が未検証。
      **結論**: C1成分修復・C3nMarginLnsPolish用の専用合成ケースは、単に構造的シナリオを再現するだけ
      では作れない（他パスが先に消費する）＝tools/loopのケース生成器という枠組みでは検証が難しい
      可能性が高く、実データで偶然遭遇するのを待つか、`exactWindow`単体を強制的に先頭で呼ぶような
      別の計測手法が要る＝別途grillingで方針を決める（今回はここで打ち切り、無理に合成ケースを
      作らない）。C#(-magi_pc)への同期は5腕の採否確定後。
      **c2polishreactivateの再ゲート結果（5seed×46ケース=230ペア、`iter_c2reactivate.csv`）**:
      辞書式で新が良い0/同等229/旧が良い1、必須違反退行0件、品質改善率 平均-0.01%/中央値+0.00%
      （c2deficitカテゴリでも+0.00%〜-0.13%＝無風）、速度±1%以内。ゲート
      `{退行ゼロ: 合格, 品質≥10%: 不合格, 速度≥10%: 不合格, 安定性: 合格}` → **不合格**。
      「対象違反が残る局面でだけ試す」よう条件を絞っても、main探索が既にc2不足を解消済みのため
      腕の出番自体がほとんど無い（3.524.0の診断がxxxReactivate版でも再確認された）。
      **c2PolishReactivateの既定ON昇格は見送り**（既定OFFのまま、コードは残す）。
      **c42flowreactivateの再ゲート結果（5seed×46ケース=230ペア、`iter_c42reactivate.csv`）**:
      辞書式で新が良い0/同等225/旧が良い5、必須違反退行0件・10%超の個別退行0件（探索経路の分岐由来と
      推定、CountChainPolishのiter記録と同型）、品質改善率 平均-0.01%/中央値+0.00%
      （c42pairカテゴリはmedium区分で-0.32%のみ、他は無風）、速度±1%以内。ゲート
      `{退行ゼロ: 合格, 品質≥10%: 不合格, 速度≥10%: 不合格, 安定性: 合格}` → **不合格**。
      C2Polishと同型の「main探索が既にc42を解消済みで出番が無い」構造を再確認。
      **c42FlowPolishReactivateの既定ON昇格も見送り**（既定OFFのまま、コードは残す）。
      **countchainreactivateの再ゲート結果（5seed×46ケース=230ペア、`iter_countchainreactivate.csv`）**:
      他4腕と違い**実際に発火して盤面を変える**（辞書式で新が良い8/同等215/旧が良い7）。必須違反退行
      （旧hard=0→新hard>0）は0件・10%超の個別退行も0件だが、**下位10%品質(旧の最悪帯)で新が旧以上を
      満たさず**＝`large infeasible`区分（hard>0が前提の充足不能ケース）で一部試行のhardが
      125.30→126.00（平均、必須件数が増えた試行3件）とわずかに悪化。ゲート
      `{退行ゼロ: 不合格, 品質≥10%: 不合格, 速度≥10%: 不合格, 安定性: 合格}` → **不合格**。
      CountChainPolish自身のhistory（3.540.0）が「効く盤面では実害なく効く」と楽観的に記していたのは
      **充足不能（infeasible）な大規模盤面では成立しない例外がある**と訂正が必要＝腕自身の
      keep-bestは自分の呼び出し前後を保証するが、盤面を変えたことで後続パスが辿る探索経路が変わり
      （探索経路の分岐）、下流で結果的にわずかに悪化する場合がある。
      **countChainReactivateの既定ON昇格も見送り**（既定OFFのまま、コードは残す）。
      tools/loopで実際に測定できた3腕（C2Polish/C42FlowPolish/CountChainPolish）はいずれも
      既定ON昇格に不合格と確定。
      **→ 3.586.0でC1成分修復・C3nMarginLnsPolishの測定手法を確定・測定完了**。
      tools/loopの合成ケース生成器はこの2腕の狭い効き所（他パスが先に消費してしまう局面）を
      再現できない（3.581.0で確認済み）と判明していたため、**実データ4件への直接ON/OFF比較**
      （`runPostOptimization`をc1ComponentRepair/c3nMarginLnsEnabledそれぞれtrue/falseで実行し
      breakdown・hard・weightedScoreを比較）という、tools/loopより単純で直接的な手法に切り替えた。
      結果: **golden/sample_v6/blocked_covu/sept2026の4件全てで、ON/OFFの結果が完全に同一
      （hard・c1・c3n・weightedScoreが1件残らず一致）**。特にsample_v6は後処理後もc3n=1
      （HARD、weight9000）が構造的に残る唯一の実データだが、c3nMarginLnsEnabled=trueにしても
      この1件は解消されなかった＝この特定の残存はマージンLNSの対象外の構造（両側wish固定等で
      動かせない完全に手詰まりな配置）である可能性が高い。旧history（3.511.8/3.511.9）の
      「4実データ: 既定OFFのhash 4/4不変」という記述は「OFF同士の再現性確認」であって
      「ON/OFF比較」ではなかった＝今回のほうがより直接的な検証になっている。
      **結論**: 5腕全て（tools/loop測定3腕＋実データ直接比較2腕）で既定ON昇格の根拠なし。
      C1成分修復・C3nMarginLnsPolishも既定OFFのまま維持を確定（コード・テストは残す）。
      今後もし将来の実データ（新しい実機ログ・アップロード）でこの2腕の狙い通りの構造
      （c1なら複数cons1窓の重なりでexhaustive=true手詰まり、c3nならマージン日を使えば解ける
      禁止連続）が実際に見つかれば、その時点で同じ直接比較手法で再検証する。backlog#26は
      これで全項目の測定を完了した。
    - 停滞判定の精緻化（正式最良不変・同一探索範囲の反復・修復途中の進捗・証明済み下限・時間不足を
      区別）と、既存の再配属/摂動/エリート機構への小さな追加としての限定的な専門腕の試行。
      **→ 2026-09-22 grillingで「修復途中の進捗」1点に絞って着手を検討・調査の結果、実装不要と判明**。
      `AdaptiveHypothesisEpochPolicy.shouldRequestNewRole`が使う`improvedThisEpoch`
      （`V6NativeOptimizer.kt:795`）は`better(eliteReport, preEpochEliteReport)`＝正式な
      hard→weightedScore→total辞書式比較器そのもので、HARDが1件でも減ればweightedScore/totalが
      同点・悪化でも既に「改善」と判定される。「HARDが減っているのに停滞扱いされる」という想定した
      具体的な欠陥は存在しない＝正式基準がすでにHARD優先で修復途中の進捗を拾っている。残る3区別
      （証明済み下限・同一探索範囲の反復・時間不足）は狭い1点修正では届かず、当初の「本格再設計」の
      範囲のまま＝合成ケースでこれらの違いを作れるかも不明（backlog#26の他5腕と同型のリスク）。
      具体的で測定可能な仮説が無い限り着手しない（コード変更なし、調査のみ）。
    - ~~業務重み（正式スコア用）と腕選択・予算配分の基準を分離する設計指針の明文化（探索スケジューラに
      新しい重み表を作らない）。~~ **→ 3.723.2 で `docs/stall_escape.md` §6 の「設計指針」節に明文化**。
    比較は同一入力・同一seed群・同一総予算（固定仕事量と壁時計予算の両方）で行い、tools/loopの
    ベンチマークで測ってから個別に採否する（CLAUDE.md「探索動学の変更は測ってから採否」）。
27. **[探索エンジン・①完了] `AptFairPolish.fairTarget`（候補分類）と`Problem.fairDevOfBucket`
    （正式評価・達成率モード）の乖離＝①（候補分類の黒箱観測化）実装・ベンチ判定完了＝既定OFF確定、
    ②（交換探索改良）は2026-10-19に試作・測定し中止（効果が測れない・コード不採用）**
    （外部提案、2026-09-17）。`fairTarget`（群の全メンバーの生回数の単純平均）は`applyFairPolish`が
    `distLocations["fair"]`（`fairDevOfBucket`由来、担当可否でフィルタした母集団の達成率ベース
    幅重み付き中央値）の各セルをhigh/low分類するのに使われるが、母集団・計算式とも独立した別経路。
    **→ 3.588.0で③（乖離の実測）を実施**: 実データ4件（生入力31件＋決定的後処理後34件=計65件）＋
    母集団差を意図的に作った合成ケース(5件)を合わせ、計70件の`distLocations["fair"]`セルを走査。
    `fairDevOfBucket`は判定式を複製せず仮想入力(±1)で黒箱呼び出しして方向を観測
    （`DeltaEvaluator.fairDevAt`と同じ手法）。結果: sept2026の後処理後盤面で**1件、実在する乖離を
    確認**（`fairTarget`は「一致」と判定し何もしないが、達成率モードでは不足方向の是正が有効＝
    取りこぼし）。母集団差（担当不可かつ回数0のメンバー除外）自体は合成ケースで発生を確認したが、
    今回見つかった実データの乖離はそれとは別要因（整数丸めの一致ゾーンのズレ）。`FairTargetDivergenceTest`
    で固定（`fairTargetOmitsACellThatOfficialAchievementRateWouldStillFlag`）。
    **→ 3.590.0でgrillingにより①（分類ロジックの黒箱観測化）を実装**: 分類ループ本体と
    `worsensOwnFair`（玉突きチェーンのavoid述語）の両方を`fairDevOfBucket`の仮想入力(±1)黒箱観測へ
    置換、`PostOptimizationParams.fairAchievementDirection`（既定OFF）でA/B切替可能に。
    `FairAchievementDirectionTest`で取りこぼしの再現(OFF)・修正(ON)を固定。重み・6%許容・keep-best
    採用規則は変更しない（候補分類ロジックだけの改善）。
    **→ 3.591.0でtools/loopのA/Bベンチ判定（5seed×46ケース）完了**: 仕様§4の4基準（退行ゼロ／品質≥10%／
    速度≥10%／安定性）すべて不合格（品質±0%・速度+1.6%で便益測れず、既にHARDが残るinfeasible区分で
    必須件数が増えた試行6件）。backlog#26の5腕と同じ基準で**既定OFFを維持**。オプトイン切替
    (`fairAchievementDirection`)とテストは残す。①は実装・計測完了。②（交換探索の改良）は未着手。
    **→ 2026-10-19 に②を試作・測定（コード不採用）**: `PolishGate.fairExchangeScan`（既定OFF、正味差分つき同日2人交換走査）。
    HandleOptimizeBench `fairx` 6件×5seed×60秒でhard悪化0/30・weighted平均−117.5（95%CI約[−229,−7]）・
    勝15/負8。fair件数自体は減らず経路効果＝既定化は反復測定の後とした→延長測定 52 対で Δweighted −57 [−136,+21]＝効果なしで中止（ユーザー決定、docs/history 2026-10-19）。

28. **[探索エンジン・測定済み（有意差なし）・既定OFF維持] `RsiFocusSelection`の周期枠が呼出しごとにリセットされ、
    短いRSI呼出しでは特定の族(covO等)の専用探索機会が回らない条件がある**（外部提案、2026-09-17）。
    3.592.0の12件修正と合わせて検証し、これだけは探索動学の変更にあたるため保留していた。周期枠(`round%3`)
    はrunRsi呼出しごとにゼロから始まるstack-local変数で、短い(2ラウンド)呼出しを繰り返すと最終ラウンド
    以外の専用枠(`round%3==1`=apt, `==2`=covO)に到達しない。値が静的なケースでは同じ族(c1→apt)を
    毎回選び続けcovOの枠が来ない条件が実測で再現された（サブエージェントで実コード確認済み）。
    **grillingで確定・実装**: 持ち越し先はワーカー専属で共有される`Hf63Infeasibility`（ユーザー指示。
    本来の不能性追跡とは無関係だが、既にrunRsi呼出しをまたぐ寿命を持つため流用）に`gFocusRotationRound`
    を追加し`nextFocusRotationRound()`で取得。`RsiFocusSelection.maxViolatedFamily`に`rotationRound`
    引数を追加（既定=`round`＝挙動不変）、`V6OptimizerOptions.rsiFocusRotationPersist`（既定OFF）が
    ONのときだけ`hf63.nextFocusRotationRound()`を使う。1ラウンドにつき1回だけ進め、早期終了判定(pivot)
    にも同じ値を使い回す。hosttest 823件緑。**tools/loopでのA/Bベンチ・採否判定は未実施**。
    **→ 2026-09-21で判定完了・既定OFF維持**。`PortfolioBudgetBench.kt`に`rsiFocusRotationPersist`腕
    （`PORTFOLIO_BENCH_FEATURE=rsifocusrotation`）を追加し実データ4件×5seed×budgetSec=90sで測定
    （`tools/loop/results/portfoliobudget_rsifocus.csv`）。**結果: 全4件でON(持ち越しあり)がOFFより悪化**
    （golden +2.49%・sample +0.19%・blocked_covu +0.46%・sept2026 +0.35%、weightedScore平均、hard件数は
    全fixture・全seedでON/OFF完全一致、epochOverrunCount=0）。改善する fixture が1件も無い＝
    `RsiFocusSelection`の周期枠を呼出しをまたいで持ち越すこと自体は、この規模の実データでは有害
    （golden以外はほぼ無風だがgoldenで明確に悪化）。**既定OFF維持**、フラグ・コードは残す。
    **→ 2026-09-22 机上見直しで訂正**: 4件とも有意差なし（Welch t=+0.10〜+1.65、最大のgoldenでもp≈0.15）。
    PORTFOLIOは壁時計予算＝同一設定でもばらつく（同じ構造のHandleOptimizeBenchのA/A実測で品質±1.6%）。
    「全件悪化・goldenで明確に悪化」は言い過ぎ＝**「便益の証拠なし」**が正しい。既定OFFの結論は不変。

29. **[完了・3.596.0] `SmartInitialScheduler.solveConstructionDp`の状態爆発**（外部提案、2026-09-17・
    サブエージェントで実コード確認、2026-09-18にgrillingで方針決定後に修正）。状態キーは直近
    `maxWindow-1`日のビット履歴＋累積回数で、希望固定/個人上限が無いと状態が併合されず窓長に対し
    指数的に増える。実測（T=31・cap無制限）: 窓14=0.4秒/窓16=2.0秒/窓18=6.3秒/窓20=13.4秒、
    窓22以上はヒープ3GBでもOOM＝実機では「30日間で8回以上」のような妥当な入力でアプリが落ちる。
    **対処**: (a) 診断パス（`cachedMinDays`→`minDaysForFullCompliance`。セル編集のたびに
    `analyzeStaffConflicts`経由で走る）は0違反の可否と最小日数しか要らず、窓制約はconsecutive-ones＝
    全単模なので**右端優先の厳密貪欲**（O(期間×窓数)）へ置換＝爆発が構造的に消える。
    (b) 構築パスはDPのまま**状態数上限200,000**を超えたらnull＝その職員/シフトのC1充足だけ諦める
    （既存の`?: continue`。後段のSA/ALNSが埋めるので「充足不能」とは誤判定しない）。時間でなく状態数で
    切るのは決定性（同じ入力・同じseedで同じ初期解）を保つため。検証は総当たりオラクル
    （2^T全列挙）との網羅照合＝`MinDaysForFullComplianceTest`。C# も同期済み（`ConstraintMusTest.cs`）。

30. **[完了・3.598.0] `MinCostAssignment.solve`が禁止辺(INF)を含む割当を返しうる**
    （外部提案、2026-09-17・2026-09-18にgrillingで方針決定後に修正）。**実測で再現**: 2x2で列0が両行とも
    禁止のとき`null`でなく禁止辺1本入りの割当を返す（3x3の鳩の巣形も同様）。既存の`j1 == -1`ガードは
    全INF**行**しか捕まえず、全INF**列**は素通りする。
    **呼出側の実害経路（今回判明）**: `DayAssignmentPolish`の列は「その日の既存シフト」なので、空セル(-1)や
    誰も置けないシフトがあるとその列が全INFになりこの穴を確実に踏む。返る禁止辺が担当不可シフトなら
    groupViol(HARD)でゲートが弾くが、`mayPlace`は「担当可かつ**個人上限≠0**」なので**上限0の職員に置く辺**は
    HARDにならずhigh(25)だけ＝ゲートが受理し得る（3.507.0「上限0は最適化器が置かない」に反する）。
    **対処(1)** 返却前に禁止辺の混入を検証してnull＝無条件で修正（3.597.0、再現ケースを
    `PolishRobustnessTest`へ）。**対処(2)** 対角（自分の現シフトを保つ＝盤面を変えない）を常に有限にし、
    恒等割当を常に実行可能にする＝置けない職員/スロットがある日も残りを研磨できる。凍結対の選び方に
    タイブレーク設計が要らず、最大化は費用最小化がそのまま厳密に行う。探索動学の変更なので
    `PostOptimizationParams.dayAssignIdentityFallback`（既定OFF）に置き、tools/loop A/B（5seed×46ケース）で
    計測した。**judgment=不合格→既定OFF維持**（3.598.0）: 230ペアで辞書式 新5/同等224/旧1、品質は平均・
    中央値とも+0.00%、速度+0.3%、必須違反の退行0件。ほぼ完全なno-op＝ベンチ資材では「完全割当が不可能な日」
    がほとんど発生しないということで、当初の「実害は未確認」と整合する。フラグは将来の再評価用に残す
    （腕キー`dayassignidentityfallback`、CSVは`tools/loop/results/`）。

31. ~~**[既定OFF・実害小]**~~ **`C42FlowPolish`のbaseCountが（`C41FlowPolish` は 2026-09-25 撤去）群外の職員も数える**（外部提案、
    **→ 閉じる（2026-10-22 に `C42FlowPolish` もファイルごと撤去）**。
    2026-09-17・実コード確認済み）。群スコープのレンジ制約コストに使う人数集計が、動かす職員以外の
    **全職員**を数えており、対象群のメンバーだけを数えるべき箇所で他群の配置が「満たしている」ように
    誤誘導する。両パスとも既定OFFの実験腕（tools/loopでベンチ済み・不採用、`docs/backlog.md`記録済み）
    のため現状の実害はほぼ無い。ONにする判断が出た場合のみ合わせて修正する。

32. ~~**[意図的・文書化済み] `HardRepairCore.hf67HardRepair`が巡内で古い個人回数を参照する**~~ **→ 3.723.2 で確認済み・閉じる**（C++ に加え Kotlin の該当行にも意図的の 1 行注記）。
    （外部提案、2026-09-17・Kotlin/C++両方で確認済み）。人員不足修復の被覆埋めループは巡開始時に
    回数表を1回作り、巡内の複数割当で更新しない（同一職員へ偏りうる）。C++側
    (`magi_native.cpp`のコメント)に「周内はKotlinと同じく据え置き」と明記された意図的設計（3巡に
    限定）。個人上限のレンジ下限ループは正しく逐次更新している。新規の不具合ではないため、
    優先度は低い（性能とのトレードオフとして残す）。

33. ~~**[低] 初期解DPのseed由来tie(day)項が置く/置かないの両分岐に同一加算され相殺する**~~（外部提案、
    2026-09-17・実コード確認済み）。`solveConstructionDp`の`tie(day)`は日にのみ依存し配置有無で
    同一値のため、全経路に共通する加算定数として比較で相殺される。最終同点処理は固定ビット順で
    seed依存ではない＝seedを変えても初期解が多様化しない。多様化を狙うなら選択に依存した同点処理が
    必要（対応は低優先度）。 **→ 3.727.15（2026-10-31）で解消: 本番の seed は常に固定値 0x517A2 で多様化の場面が無いので、相殺していた `tie(day)` と seed 引数を撤去（Kotlin・C#）。6 fixture の初期解の盤面ハッシュが撤去前と一致＝出力不変**

34. **[凍結対策は3.611.0で実装・実機ログで効果確認待ち] ロールの時間クォンタム超過** → 原因は端末が計算を止めていたこと（2026-09-22 に確定）。残りは 3.611.0 の対策の効果を実機ログで見ることだけ
    （外部提案「Stall Exit設計」2026-09-17をきっかけに再検証。サブエージェントで実コード・history照合、
    2026-09-17に追加の外部検証文書を再確認しさらに機構を特定）。
    外部提案は「クォンタム5〜45秒に対し実測15,000秒」と主張したが、実際にこのrepo自身が記録済みの
    規模は300秒予算が474〜959秒（history 3.409.17、`docs/history/3.4xx.md`）＝最大3〜9倍で、
    提案の300〜3000倍という規模とは一致しない（外部提案の数値は誇張/別ソースの可能性）。
    `stopRole`（`V6NativeOptimizer.kt`のエポックループ）はロール呼出しの**間**でしか効かず、超過検知
    （`epochOverrunNotes`）は呼出し後の事後ログのみ＝根本原因は当時「原因の特定には至っていない」と
    明記され再現も失敗している。
    **確認済み機構1（3.594.0/3.595.0で再検証・3.599.0で訂正）**: `runRsiPlus`（`V6NativeOptimizer.kt:1893-1906`）は
    budgetSec(=quantum)をSeed/Hypothesis(RSI)/Refine(ALNS)/Polishの4フェーズへ按分する際、主要3フェーズに
    各`max(10, budget*0.20/0.35/0.30)`の下限（floor）があり、budgetが小さいと下限**算術和**がbudget自体を
    超える（budget=10sで3フェーズ下限合計30s＝3倍、polish下限5sを足すと35s＝3.5倍）。
    **ただし3.595.0時点の記載は「フェーズが必ず全部走る」前提の誤り**: `:1911`
    `val rsi = if (shouldStop()) seed else runRsi(...)`、`:1915`
    `val refine = if (shouldStop()) base else runAlns(...)`と、Seed完了後に**フェーズ境界のstopRole判定**が
    ある。Seedが下限10sを使い切って`shouldStop()`が真になれば、RSI/ALNSは丸ごとスキップされ実時間は
    35sへ積み上がらない（RSI+ロールが実質V5＝種生成だけへ静かに縮退する、という別の問題ではある）。
    35s固定という数値は「全フェーズが必ず走った場合の上限」であり、実測される超過の主要因という主張は
    未検証のまま。
    **確認済み機構2（同日再検証・確定、変更なし）**: `stopRole`はネイティブチャンク（`nativeAlnsChunk`、200
    イテレーション単位、`V6NativeOptimizer.kt:1435-1459`）やRSIのラウンド境界（`:1775-1776`）でしか
    確認されない協調的（cooperative）ポーリングで、プリエンプティブに強制中断する仕組み（Jobキャンセル・
    `withTimeout`等）は無い。ポートフォリオ外側の`while (nowMs() < deadline)`（`:615`）は1ロール呼出しを
    suspend関数として同期的に待つのみで、ロール内部が唯一の脱出点＝ロールが長時間戻らなければ外側loopも
    進めない。
    **未確認のまま／3.599.0で1点訂正**: 上記2機構が実測の3〜9倍規模を単独で説明できるか、外部提案が
    主張した4.3時間級の規模を説明できるかは未確認。`nativeSaChunk`（`magi_native.cpp:963-965`）の
    `maxIters=200000`は安全上限であり、実際は`for (double t = t0; t >= tf && iters < maxIters; ...)`で
    **冷却条件(t<tf)でも終了する**＝「maxItersのみで制御」という3.594.0の記載は不正確。実測反復数を
    記録していないため、1チャンクが実際にどれだけ時間を使っているかは依然不明。
    **測定手段の欠落（3.599.0で判明）**: `tools/loop/LoopBench.kt`のA/Bベンチは`V6NativeOptimizer.optimize`を
    `algorithm = V6Algorithm.V5, workers = 1`固定で呼ぶ（`:82`）＝ポートフォリオ（`runAdaptivePortfolio`）も
    `runRsiPlus`も`stopRole`も一度も経由しない。したがって現行のtools/loopベンチはbacklog#28（RSI周期枠）・
    本backlog#34のいずれも測定できない。着手前にベンチ側の対応が必要（新しい腕でworkers>1/RSI_PLUSを
    実際に回し、フェーズ別実時間・ネイティブ呼出し実時間・SA実測反復数・予算超過時間を記録する）。
    **修正方針（着手前にgrilling要、測定経路の整備が前提）**: (a)`runRsiPlus`のフェーズ下限を
    **ロール単位**でbudget内に収まるよう比例縮小するか、残時間がロール最小値未満ならそのロールを
    ポートフォリオに配らないか、(b)ロール復帰後`now > roleDeadline`なら次のフェーズへ進まず即epoch break
    するのか、(c)ネイティブチャンク上限を残り時間でcapするのか＝いずれも探索の時間配分（search dynamics）
    を変える設計判断のため、grillingで方針を詰めたのちtools/loopで計測してから採否する
    （CLAUDE.md「探索動学の変更は測ってから採否」）。
    backlog#16(g)（予算超過の回帰試験、3.511.4完了）はこの根本原因を直接検証するものではない
    （固定スラックでの自然超過は確認済みだが、100〜250ms間隔のポーリング自体の単体テストは無い）。
    **3.600.0で着手（P0のみ、P1は不採用）**: 外部パッチ（`stall_deadline_review_fixed.patch`）を
    (a)純粋な正しさ＝既定ON と (b)時間配分の変更＝既定OFFフラグ に分割して取り込んだ。
    **(a) 既定ON**: ①締切/停止済みならロールを始めない（始めれば位相下限ぶん必ず超過する）、
    ②ロール成果を**回収してから**締切判定してbreak（旧パッチ案は回収前にbreakし締切間際の改善解を
    捨てていた）、③`runRsiPlus`入口で停止済みなら入力をそのまま返す。いずれも「時間の無い仕事を
    始めない／既に得た成果を捨てない」だけで探索を悪化させる経路が無いため測定不要と判断。
    **(b) ~~既定OFF=`V6OptimizerOptions.roleBudgetFit`~~（2026-09-25 撤去＝閉じる、再提案しない）**: ロールへ渡す秒数を`min(量子, 残り)`にし、
    `rsiPlusPhaseBudgets`で位相合計を予算ちょうどに収める（予算>=40sなら従来の10s/5s床を維持、
    短いときだけ比率配分＝**短時間でも各段階を一度は試す**、ユーザー決定2026-09-18）。RSI_PLUSの量子は
    base35s/improving45sで**base35sが比例配分側に落ちる＝通常経路の探索動学変更**のため既定OFF。
    単体テストは`RsiPlusPhaseBudgetTest`（合計＝予算の不変条件・短予算でも全位相≥1・大予算で床維持）。
    **計測はまだできない**（上記「測定手段の欠落」のとおり現行tools/loopはポートフォリオを通らない）＝
    ポートフォリオ経路のベンチを用意してから採否する。
    **→ 3.601.0でベンチ整備・(b)の採否判定完了**（本行、当時のbacklog更新漏れ。2026-09-21に追記）。
    `tools/loop/PortfolioBudgetBench.kt`（`run_portfolio_budget_bench.sh`）を新設し、`V6Algorithm.PORTFOLIO`を
    実際に回すA/Bを実データ4件×5seed×budgetSec=90sで実施（`LoopBench.kt`が経由しない
    `V6OptimizerOptions.roleBudgetFit`の可否）。結果: golden -1.9%・sept2026 -2.3%改善、sample ±0.03%同等、
    blocked_covu +0.8%悪化、epochOverrunCountは全件0。**判定＝既定OFF維持→2026-09-25 フラグ・`rsiPlusPhaseBudgets` ごと撤去**（3/4改善もエッジケース悪化ありで
    探索動学変更のリスク・報酬比が不明確、詳細は`docs/history/3.4xx.md`3.601.0節）。これにより
    「測定手段の欠落」は解消済み＝このベンチ基盤は今後backlog#28（RsiFocusSelection周期枠）等の
    ポートフォリオ経由の測定にも再利用できる（フェーズ別実時間・SA実測反復数までは未計装、必要なら追加）。
    **→ 2026-09-22 机上見直しで訂正**: 却下理由の「blocked_covu +0.8%悪化」は、同構造ハーネスのA/A実測で
    得たノイズ幅（品質±1.6%）の内側＝有意差なし。「悪化あり」でなく**「便益・害とも検出できず」**。既定OFFは維持。
    **実データで新しい規模を確認（3.608.0作業中に発見）**: 実機ログ（Google Pixel 10 Pro XL・11名/31日）で
    `W5:MAX_DISTANCE_RSI_PLUS(q=45s→実8166s)`など**量子比で最大約181倍**を観測、これまで記録の3〜9倍を
    大きく超える。同ログで壁時計（`System.currentTimeMillis`基準の操作ログ経過表示）は19,950秒進んでいたが、
    `EngineClock`（`System.nanoTime`＝単調時計、ディープスリープ中は進まない）ベースの内部集計は8,304秒。
    差分約11,646秒はディープスリープ中の空白と考えられ、単調時計化（3.490.0）はここでは正しく機能している
    （壁時計だったら差分ぶんさらに暴走していたはず）。**残る仮説**: ディープスリープでなくバックグラウンド
    実行制限（Doze/App Standby、画面OFF・フォアグラウンドサービス/WakeLock無し）でCPU配分が絞られた場合、
    単調時計は進み続けるがネイティブSAチャンク（本来ミリ秒級）の実行が極端に遅くなり、`stopRole`の次の
    チェックポイント（チャンク境界・RSIラウンド境界）へ到達すること自体が遅延する、という説明がこの規模の
    量子超過と整合する。未検証・要確認。
    **→ 2026-09-22 実機ログ精査でプロセス凍結と確定**。超過3回とも8ロールが同秒数だけ超過し、その秒数は
    「最後の進捗→完了」の空白と一致（締切漏れなら算法ごとにばらつくはず）。診断文を凍結/経路漏れで出し分けた。
    残課題（要判断）: 実行中の凍結防止（WakeLock/前景サービス経路）、復帰時に後処理予約を使うか。
    **→ 2026-09-23 ユーザー指示「すべて」で凍結対策に着手（3.611.0、作業ブランチ）**: 前景実行（最適化・ソフト研磨）の
    間だけ部分 WakeLock（予算+10分で自動解放）を持つ。ただし敵対的レビューで、**前景サービスの無いアプリの WakeLock は
    画面 OFF から約60秒で OS が無効化する**（TOP_SLEEPING は背景扱い→UID idle→PowerManagerService が cached/idle の
    部分 WakeLock を無効化）と判明＝WakeLock 単独では 300 秒実行の凍結を防げない。別アプリへの切替も同様に凍結しうる。
    防げるのは前景サービス（「バックグラウンドでつくる」＝`OptimizationWorker.setForeground` 済み）。
    **ユーザー決定「前景サービス併用」（2026-09-23）**: 前景実行の間だけ `ForegroundRunKeepAlive`（WorkManager の
    expedited Worker が `setForeground` して待つだけ、dataSync 型・同じ通知チャネル、「勤務表をつくっています」の常駐通知）を
    立て、WakeLock と併せて持つ。独自 Service でなく WorkManager に載せたのは、起動直後に止めると startForeground 前の
    停止でクラッシュする競合を避けるため。実行中の画面の出入り（画面OFF/切替の別・秒数つき、回転などの構成変更は除外、
    1実行5回まで）は操作ログに残す。実機での効果確認は次の実機ログ待ち。復帰時に後処理予約を使うかは未着手。
    **→ 2026-09-22 grillingで方針決定・フェーズ別実測ms計装を追加**（このサンドボックスはAndroid実機ではなく
    Doze自体を再現できないため、確証は次の実機ログ取得が前提。まず情報量を増やす）。`runRsiPlus`
    （`V6NativeOptimizer.kt`）の4フェーズ（Seed/Hypothesis/Refine/Polish）は従来HARD/totalしかログに
    出しておらず、8166s(W5:MAX_DISTANCE_RSI_PLUS)がどのフェーズで生じたか特定できなかった。各フェーズの
    `実測Xms(予算Yms)`をMirrorLogへ追加（Kotlinのみ、探索動学・スコア・native/C#は無変更、hosttest 826件緑）。
    **次に実機ログを取得したら**: 突出したフェーズが1つに絞れれば原因箇所の当たりがつく（例: Seedだけが
    突出→SaOptimizer/nativeSaChunk側、全フェーズが均等に伸びる→プロセス全体がフリーズされる系の原因
    （Doze等）を示唆）。Doze/App Standby仮説そのものの検証は依然、実機ログでの確認が前提＝未検証のまま。

35. **[測定済み（実質A/A）・既定OFF維持] 追加精製(ExtraRefine)を「後処理でHARDが減ったとき」だけに絞る案**（外部パッチの
    P1、2026-09-19にユーザー判断で**既定適用を撤回**）。`V6FinalPort`の`canExtra`へ
    `post.report.hard < integrated.report.hard` を足す案だったが、これは「空振り検出」ではなく
    **追加精製の起動方針変更**であり、既定ONにはできない。却下理由（ユーザー指摘）:
    ①**HARD=0のとき常に省略される**＝統合も後処理もHARD=0なら条件が偽になり、配布可能な表のSOFT仕上げを
    潰す。②HARD不変でも後処理で配置が変わり追加ALNSがまだ動かせるケースを、実機1件のログでは否定できない。
    ③「18s・改善なし」は単一実行の結果で一般化できない。④`pickBestStage`があるため追加精製の有無は
    段の候補集合自体を変える＝keep-bestで品質同等とは言えない。
    **grillingで確定・実装**: 元案の生差分ではなく、停滞検知が既に持つ「構造的に解けないと証明済み」判定
    （構造的covU床`hardFloor`／`ForbiddenDiag`が全run塞がりを証明したc3n壁）を流用し、却下理由①②を安全に
    回避する。`handleOptimize`に`extraRefineRequirePostHardDrop: Boolean = false`引数を追加（ViewModelは
    未使用のまま既定値で呼ぶ＝UI挙動不変）。ONのとき、`post.report.hard>0`かつ非covU HARD残が0（covU<=
    hardFloor）または非covU HARD残がc3nのみでForbiddenDiagが証明済みの場合だけExtraRefineを省略する。
    HARD=0・改善可能なHARD残は従来どおり常時実行。hosttest 823件緑。**tools/loopでのA/Bベンチ・採否判定は
    未実施**（3ケース別の時間/スコア比較は今後）。
    **→ 2026-09-21で判定完了・既定OFF維持**。新規`HandleOptimizeBench.kt`（`runPostOptimization`より下しか
    呼ばない既存ベンチでは`handleOptimize`内部のExtraRefine自体を経由できないため新設）で実データ4件×3回×
    secondsBudget=60sを測定（`tools/loop/results/handleoptimize.csv`）。**結果は方向がケースで割れ、
    信号なし**: golden weighted -1.60%（改善）・sample +0.63%（悪化）・blocked_covu -0.32%（改善）・
    sept2026 +0.77%（悪化）、いずれも10%基準に遠く及ばない。速度もgolden -37%・sept2026 +31%と大きく
    ブレるが、`handleOptimize`にはseed引数が無く（内部固定seed=0、実行ごとの差はワーカー間の実時間競合
    ノイズのみ）golden/blocked_covu(hard=0/4で不変)は条件`post.report.hard>0`のゲート上そもそもON/OFFで
    分岐しないはず＝観測されたブレは同一設定内の実行時ノイズであり機能の効果ではない。**既定OFF維持**
    （信号を検出できず、3回では統計的検出力も不足）。フラグ・コードは残す。
    **→ 2026-09-22 机上見直しで訂正**: 実行ログの探査で、4件中3件はフラグが経路上効かない（golden・sept2026は
    停滞検知で元々ExtraRefineを省略、blocked_covuはc3n+covU混在で条件不成立かつ予算を使い切り）＝**実質A/Aテスト**。
    発動し得るのはsample（c3n壁の証明あり）だけ。代わりにこのハーネスのノイズ幅（品質±1.6%・時間±37%）の実測値として
    有用。なおc3n壁が証明されてもSOFTは改善し得るので、省略は品質とのトレードオフ（未測定）。既定OFFは維持。

36. **[完了・3.610.0で既定ON（構造床条件つき）・大規模の負け越し R1 は 2026-09-25 締結] `postChainRunningKeepBest`（3.608.0）のtools/loop A/B判定**（2026-09-21）。
    `LoopBench.kt`に`MAGI_BENCH_FEATURE=runningkeepbest`腕を追加し5seed×46ケース(230ペア)で実施
    （`tools/loop/results/iter_runningkeepbest.csv`）。**結果: 辞書式 新0/同等230/旧0、品質±0.00%、
    速度+0.7〜0.8%、必須違反退行0、安定性 例外0・再現性46/46。ゲート{退行ゼロ:合格,品質≥10%:不合格,
    速度≥10%:不合格,安定性:合格}→不合格**＝46ケース全カテゴリ・実データ4件とも新旧が完全に同点。
    backlog#26の5腕と同型の構造（合成ベンチ資材では「チェーン内の良い一手が別パスの悪化に道連れで
    棄却される」局面自体が発生しない）で、実データ（前回セッションのCovOReliefPolish 10/25 A4→B4修正が
    Sentinelに棄却された事例）で実証済みの問題を合成ケースが再現できないだけ＝機能自体の無意味さを
    意味しない。**既定OFF維持**、フラグ・コードは残し実データで再遭遇時に直接比較（backlog#26の
    3.586.0手法）で再検証する。
    **副次修正**: このベンチが3.603.0（`ShiftRole`導入）以降で初めて走らせたものだったため、
    `LoopBench.kt`の合成ケース生成`Cases.build()`が`Shift("休",...)`を`role`省略（既定`ShiftRole.None`）
    で構築しており`hf66DataHardening`の「休シフト無しは例外で止める」ガード（3.603.0）に即座に
    引っかかって全ケースが起動不能だった。`role = ShiftRole.Rest`を明示して修正（ホストJVMの
    ロケールがPOSIXで`sun.jnu.encoding`がASCIIになり日本語リテラルが化ける問題も同時に踏んだため、
    `LANG=C.utf8 LC_ALL=C.utf8`でのビルド・実行が必須と再確認）。
    **→ 2026-09-22 机上見直しで上記は無効測定と判明・正しい条件で再測定**。既定設定では各パスが自前の keep-best を
    持ちチェーンが単調＝巻き戻しが構造的に起きない（230/230 盤面ハッシュ一致）。実機で道連れ棄却が起きた
    aptFairSoftTolerance ON 条件（`runningkeepbestaft` 腕、両腕とも許容 ON）で 5seed×46 ケースを再測定
    （`tools/loop/results/iter_runningkeepbestaft.csv`）: **勝112/負72・符号検定 p=0.004・速度+28%（タイムアウト 23→11）
    だが、必須件数が増えた試行が5件（全て充足不能カテゴリ、必須+1〜2）＝統計ゲート不合格→既定OFF維持**。
    keep-best が「一時的に悪化してから必須を減らす」逃げ道を塞ぐ型（CountChain 等と同型）。
    **N9（外部レビュー, 2026-09-24）**: 巻き戻したパスでも `PostChain.adopt` が `r.applied` を返し巡の打ち切り（roundApplied）・停滞検知（totalApplied==0）へ流れる件。
    `postChainRollbackCountsZero`（既定 false、C# 同期済み）で 0 と数える版を `n9rollback` 腕（両腕とも許容 ON）で 5seed×46 ケース測定
    （`tools/loop/results/iter_n9rollback.csv`）: 230ペア: 辞書式 新2/同等224/旧4・符号検定 p=0.69・必須退行0・必須増0・品質平均-0.03%・速度平均+3.8%（中央値-4.0%）・安定性 例外0/再現性46/46＝統計ゲート不合格。**既定 false 維持**（フラグは残す）。
    既定（許容OFF）との突き合わせ: 許容ONのみ 98/115（p=0.27）、許容ON+keep-best 97/86（p=0.46）＝**許容ON自体も
    既定より有意に良いとは言えない**（実機は許容ON）。採るなら「充足不能（HARD残が構造的）な盤面では keep-best を
    切る」等の条件付けが要る＝探索動学の設計判断として明示指示待ち。
    **→ 2026-09-23 ユーザー指示「すべて」で条件付けを実装・測定中**: `PostChain` は構造的 covU 床
    （`V6SanityPort.structuralHardFloor`）が 0 より大きい盤面では keep-best を働かせない（合成の充足不能 6 件だけが床>0、
    他 36 件と実データ 4 件は 0）。任意で同点の手も受け入れる `postChainRunningKeepBestAcceptTies`（既定 false、不合格で 2026-09-25 撤去）。
    腕 `rkbstruct`（床条件のみ）と `rkbstructties`（＋同点受け入れ）を許容 ON 同士で比較中。
    **→ 結果（5seed×46、230ペア）**: A（床条件のみ）＝**勝108/負54・p<0.0001・必須退行0・必須増0＝統計ゲート合格**、
    品質+0.21%・速度+24%（`iter_rkbstruct.csv`）。充足不能30ペアは構造上すべて同点（床>0で旧腕と同じ経路）。
    分類別は大規模の c42pair 1/9・dense 1/9・forbidden 3/7・normal 4/6 が負け越し、c2deficit 10/0・wishheavy 10/0・
    中小規模と実データ（7/2/同11）が勝ち越し。B（＋同点受け入れ）＝勝109/負53 だが必須増1（small-dense）で不合格、
    A→B は 27/29 で有意差なし（`iter_rkbstructties.csv`）。**A を既定 ON に昇格（3.610.0、ユーザー指示「すべて」の
    「条件付きで採る」を実測で満たした）**。許容 OFF（既定）ではチェーンが単調＝巻き戻しが起きず出力不変、効くのは
    許容 ON（実機の設定）のときだけ。C# へ同日移植。
    **大規模での負け越しの手がかり（`iter_rkbstruct.csv` から、2026-09-23）**: keep-best あり腕は変更セル数が seed に
    よらずほぼ同じ値に揃う（large-c42pair 148〜201→96〜122、dense 242〜292→236/254、normal 78〜102→37/51）＝巻き戻しで
    序盤の同じ盤面へ戻り、seed ごとに後段パスが見つける改善を捨てている。負けの幅は SOFT 加重で数十〜百数十と小さい。
    「一時的に悪化してから後段で回収する」経路を塞ぐ型（CountChain 等と同型）。改善案（例: 巻き戻しを締切直前だけにする）は
    探索動学の変更＝測定前提で未着手。
    **→ 測定（2026-09-25、`n36finalonly` 腕、両腕とも許容 ON、5seed×46＝230 ペア、`iter_n36finalonly.csv`）**:
    `postChainKeepBestFinalOnly`（既定 false、C# 同期。不合格で同日撤去）＝パス間では巻き戻さず HF70 の前に 1 回だけ最良盤面へ戻す版。
    **勝11/負36・符号検定 p=0.0003・必須退行0・必須増0＝統計ゲート不合格（有意に不利）→既定 OFF 維持**。
    負けは large-dense 3/7・large-normal 0/4・medium c2deficit 1/8・medium wishheavy 0/6、large c42pair/forbidden は 10/10 同点。
    パス間の巻き戻しは後段パスの起点を良くする効果の方が大きく、「序盤へ戻る」ことが大規模の負けの主因ではなかった。
    **訂正**: 上の「許容ONのみ 98/115（p=0.27）、許容ON+keep-best 97/86（p=0.46）＝許容ON自体も既定より有意に良いとは
    言えない」は**無効**。別々に走らせたベンチの CSV どうしを突き合わせており、初期解が時間予算の最適化器で作られるため
    同じ設定の旧腕でも 100〜180/230 組しか一致しない＝比較が交絡していた。許容 ON と既定の比較は未測定（同一ベンチ内の
    腕として測る必要がある）。**→ 再訂正（2026-09-23）**: 同一ベンチ内の正式A/Bは 3.537.0 に既にあった（`iter_aptfairtol.csv`、138ペアで OFF 68勝/ON 38勝・p=0.0046・必須増3＝ON 不利、history 3.537.0）。「未測定」は見落とし。ただし 3.541.0 以降（fair v2・重み改定・走行 keep-best 既定 ON）の前の測定なので、現行コードで `aptfairtol` 腕を再測定する。
    **→ 再測定結果（3.610.0 以降のコード、5seed×46＝230ペア、`iter_aptfairtol_3610.csv`）**: 許容 OFF→ON で **ON 勝50/OFF 勝84・
    p=0.0042・必須増7（全て充足不能）・速度 −23%＝統計ゲート不合格、ON が有意に不利**（3.537.0 と同じ結論）。実データ 4 件は
    ON 2/OFF 1/同点17 でほぼ中立、合成では c42pair（大 1/8・中 0/8）と希望集中（中 1/9）で OFF が大きく勝ち越し。
    走行 keep-best を既定 ON にしても許容 ON の不利は解消しない。既定 OFF は維持。実機は許容 ON で運用中＝OFF に戻すかは利用者の判断
    （ベンチ上は OFF を支持、実データでは差がほぼ無い）。同一ベンチ内の新旧ペア（A・B・iter8・上の 112/72）は初期解が共通なので有効。
    **→ 無害化（2026-09-24、ユーザー指示）後の再測定（`iter_aptfairtol_guarded.csv`、230 ペア）**: ON 勝63/OFF 勝52・p=0.35・
    必須増5（減6、すべて充足不能）・速度 −7.4%＝段1（必須増 0）不合格・段2（有意勝ち）なし→**既定 OFF 維持**。有意な不利は解消し、
    実データ 20/20 は OFF と同値。詳細は history「許容 ON の無害化」。
    **→ R1（大規模の負け越し）締結（2026-09-25）**: 原因は走行 keep-best ではなく**無害化前の許容**。机上調査（大規模 8 件×seed 5、
    同じ保存初期盤面で腕を比較）で、ON 腕の巻き戻し 181 件（無害化前 157・現行 24）はすべて許容を使った FairPolish の出力だった。
    無害化前の `toleratedBetter`（ガードなし）に戻すと負けが再現（c42pair 0/10・dense 1/9・forbidden 3/7）＝fair を減らす代わりに
    weekly・high・c41 等を増やした出力を keep-best が捨て、捨てなかった OFF 腕はその盤面から後段（CyclicSwapPolish・
    WeeklyRebalancePolish・個人回数共同LNS）で回収して勝っていた（上の「変更セル数が揃う」もこの巻き戻し）。現行コードでは
    normal/forbidden/c42pair は両腕で盤面一致、dense は ON 7/OFF 3。
    現行 main（d2421af、`rkbstruct` 腕は prune 後も不変）で 5seed×46＝230 ペアを再測定（`iter_rkbstruct_head.csv`）:
    **勝45/負11/同点174・p<0.0001・必須退行0・必須増0・品質+0.14%・速度+3.4%・再現性46/46**。大規模は normal 6/1
    （負けの 1 件は加重同点で変更セル数の差だけ）・forbidden と c42pair は 10/10 盤面一致・dense 7/3・c2deficit/wishheavy/infeasible は
    全同点・実データ 1/0/同19。事前に決めた基準（必須悪化 0／勝≥負かつ OFF の有意な勝ちなし／大規模 normal・forbidden・c42pair の
    負け各 1/10 以下・dense 3/10 以下／どの大規模分類も負け 5/10 未満）をすべて満たす→**R1 締結、走行 keep-best は既定 ON のまま**。
    **別件（利用者の決定待ち）**: 同じ保存盤面で許容 ON（実機の設定＝無害化＋keep-best）と既定 OFF を比べると
    **ON 勝8/OFF 勝26/同点6（p=0.003）**＝大規模では許容 OFF が有利（`iter_aptfairtol_guarded.csv` でも大規模の充足可能 4 分類は
    ON 15/OFF 21 と同じ向き、全体は p=0.35）。実機の設定を OFF へ切り替える根拠になる。**→ 3.727.48 で達成（優先順位方式では許容を使わない＝設定の操作は不要）**。**利用者の方針（2026-09-25）: 実機も OFF に揃える**（設定画面の操作＝コード変更なし。全体では差が無く実データ 20/20 は同値、OFF の理由は ON が段1〈必須増 0〉不合格・大規模で負け越し・アプリ既定と一致）。
37. **[S5 任意の残作業・2026-09-24 登録]**（本体は Android 0b1d7b3/96a147f/044268d・C# a56506c..ddbb16d で実装済み、`docs/s5_wish_trial.md`）:
    ~~(a) T8 共有 fixture の言語跨ぎ期待値ファイル~~ **済（2026-09-25）**: `wish_trial_expected.txt`（sample_state_v6＋blocked_covu、各 wishLocked 先頭 3 件＋対照）を Kotlin/C# の `WishTrialCrossLanguageTest` が読む。両言語一致／
    ~~(b) 実行マーカーに S5 文脈を載せ中断案内で名指し~~ **済（2026-09-25）**: `work/RunMarker.kt`（`s5`＝staff/day/symbol/name、旧マーカーは従来文）＋`RunMarkerTest`。C# は実行マーカー撤去済み（2026-09-01）＝対象外／
    (c) 「詳しい試算」＝VCR＋後処理チェーンの重い試算を出すか。**利用者の方針（2026-09-25）: 「0」の行（`rk >= h0 && att <= 0`＝
    「この試算では、減る見込みは見つかりませんでした…」）にだけ任意で出す。未実装**。数字の訂正（`s5probe_v2/v3.csv` を再計算）:
    「当たりはほぼ同じ」は VCR 単独（v3 正45/低8/高1）と後処理単独（46/7/1）の比較で、詳しい試算＝VCR＋後処理は 50/3/1＝v3 の 0 の行 14 件の
    見落とし 8 件のうち 6 件を拾う。見落とし 8 件はすべて合成データ（c03・c09・c17・c18）、実データの 0 の行に見落としは無い（v2 は sample の 1 件のみ）。
    詳しい試算の 0 も証明ではない（c18 の 2 件を拾えない）。速度は VCR 中央値 46.5ms・後処理 中央値 1578ms/最大 3030ms（約 34 倍、ホスト）。
    実装前に決めること: ①同じ結果の原則（I9）＝時計依存の 3 秒を許すか、決定的モード（既定上限で C1 共同 LNS だけで 6〜7 秒、3.507.3）か／
    ②保持側の基準（希望を残した盤面の後処理）を盤面ごとに 1 回＝初回は約 2 倍の時間、基準が H0 を下回ると Rk<H0 の文とダイアログ先頭の文が変わる／
    ③停止は途中の最良を返すので明示的に捨てる（`runPostOptimization` は `shouldStop` を受ける＝§ の「締切のみ」は古い）／④確定時にどちらの
    P_cancel を完了文とログ（`MagiViewModel.kt` の S5 結果・§9 のカード行）に使うか／⑤結果の保存を簡易と分ける（今は "i,j,k" だけがキー）／
    ⑥Rk<H0・att≤0 の行も対象にするか。仕様 `s5_wish_trial.md` の「実機で 0 の行が多いと分かってから足す」に従い、実機の 0 の行の頻度を見てから着手を推奨。**利用者の決定（2026-09-25）: 実機で 0 の行が多いと分かってから作る**（それまで未着手）。
38. ~~**[外部机上テスト D2・2026-09-25 登録]** スキルグループ未指定の職員が先頭のスキルグループ（index 0）に入る。~~ **→ 2026-09-25 Android で完了**
    （既定 −1＋最初のスキル群を作るとき全員 −1＝`Ws1Ops.addSkillGroup`、画面の配線は 60e79d4（#221）。C# は `-MAGI_PC` 3e9a5c2 で同日同期。history「backlog #38」）。
    `Staff.skillIdx` の既定が 0（`model/MagiState.kt:27`）で、職員追加 `Ws1Ops.addStaff`（`v6/Ws1Ops.kt:293` の `Staff(name, gi)`）・
    CSV 新規職員（`v6/ScheduleCsvBridge.kt:185`・`:308`）・`skillIdx` 欠落 JSON（`model/StateParser.kt:39` の `optInt("skillIdx", 0)`）が
    すべて 0 になる。正規の「未所属」は -1（`Ws1Ops.kt:544` のグループ削除・`ScheduleCsvBridge.kt:704` の取込）で、c41s/c42s は
    `Problem.kt:129`（`ssk`）経由で 0 の職員を先頭スキルグループの頭数に数える。既定を -1 へ変えると既存データの c41s/c42s の採点が
    変わる（出力が変わる）ため、利用者の決定まで登録のみ。C# も同じ既定（`Staff` の既定値）。
    **利用者の方針（2026-09-25）: 未所属を表すので既定を −1 にする。グループ 0 件から最初の 1 件を作るときは全員を −1 にする（3.327.0 の方針から外れることを了承）**。精読（2026-09-25、両言語で既定だけ −1 にしたスクラッチで
    Kotlin 869/869・C# エンジン 932/932、C# ViewModels は `MagiViewModelWs1Test.cs:514` の 0 期待が 1 件落ちる＝更新が要る）:
    既定の出どころは 6 か所（`MagiState.kt:27`・`StateParser.kt:39`・C# `MagiState.cs:36`・`StateJsonSerializer.cs:62`・両 repo の
    `tools/native/state_to_flat.py`＝native-parity CI）。配列参照は全箇所 `==` か範囲確認済み（-1 は今も削除・取込で出る）、画面は両アプリとも「(なし)」を
    選べる。書き出しは両言語とも常に `skillIdx` を書く＝保存済みの値は明示の 0 のまま残り、既定変更が効くのは新規職員・白紙開始・名簿取込・
    キーの無い外部 JSON だけ。**罠**: 保存済みの 0 は「先頭を選んだ」か「既定で入った」か区別できない。特にスキルグループ 0 件のファイル
    （白紙開始・名簿取込・アプリで追加した職員は全員 0）で最初のスキルグループを作ると全員がそこへ入る（`addSkillGroup` は追加するだけ、
    検査 2i は範囲外だけを見る＝`V6SanityPort.kt:834-838` のコメントは実態とずれ）。対策案＝グループ 0 件から最初の 1 件を作るときだけ全員を −1 にする
    （その時点では意味の無い値なので採点は変わらない。3.327.0 の「自動で書き換えない」方針からは外れる＝要決定）。副作用: 同じ skillIdx で職員を
    まとめる探索（`WishIslandPolish`・`AdaptiveBlockSwapPolish`・`C3RotationPolish`）は 0 と −1 の混在で経路が変わる＝採点は不変でも最終盤面は変わりうる。
    C# 単独の不具合（Windows の選択欄が前に見た職員の値を追加・編集で書く、`EditView.xaml.cs` のコメント「既定0=未所属」の誤り）は別に直す（→ 済み）。
39. **[外部机上テスト SI-3・2026-09-25 登録、測定済み・否決（2026-09-26）]** 初期解の C1 充足がシフト index 順に依存する。
    `SmartInitialScheduler.kt:58-80` は C1 規則をシフトごとにまとめ `rulesByShift.keys.sorted()`（`:68`）の順に空きセルを埋める＝
    同じ職員に複数シフトの C1 があると先のシフトが空きセルを取り、後のシフトの C1 が満たしにくくなる（シフトの並び替えで初期解が変わる）。
    決定的で、後段の最適化器が c1 を目的関数で直すため最終盤面への影響は未測定。順序の変更は初期解（出力）を変えるので登録のみ。
    **否決（2026-09-26）**: 不足度順（`c1ScarcityOrder`）を LoopBench 160 組で測定＝勝ち越し 79/31 だが m03 で必須件数増 2 試行（統計ゲート不合格）、実データ 4 件は初期解が同一で効果 0。入れない（`docs/history/3.4xx.md`）。
40. **[希望固定セルの漏れ・2026-09-25 登録、規則 A で修正・測定合格（2026-09-26）]** 利用者の方針（2026-09-25）: 希望どうしが衝突しても最適化器が希望を崩すことは認めない
    （取り消しは S5 で利用者が選ぶ）。ポートフォリオ経路（予算 211 秒以上）で `EliteRelinking.elitePathRelink`・`EliteIntegrationPolish` の端点採用・
    `personSwapKick` が希望を破った盤面を残していた（c3n 9000→pref 8000 は必須件数が同じで重み付きが下がる＝keep-best が採る。実データの古泉 10/25）。
    **利用者の決定（2026-09-25）＝規則 A**: 希望固定セルは「希望へ」か「今のまま」だけ（希望どおりのセルは動かさない・未反映は希望へ戻すのは可・
    希望でも今の値でもない値へは動かさない）。`PolishGate.wishPinStrict`（既定 ON）、判定は `Problem.wishMoveAllowed`/`keepsWishPins`。
    先に決めた「値によらず凍結」はあとから足した希望が載らなくなる（golden 63〜85%）ため不採用。経路の分類と測定は `docs/history/3.4xx.md`
    「希望固定セルの規則 A」。旧 P1（終了時に崩れた希望 0）は未達＝入力時から崩れていた古泉 10/25 が残る（手で決めたかは記録しないので区別できない）。
41. **[明示の手動固定（案 C）・2026-09-25 登録、実装済み（2026-09-26、利用者 go・決定 Q1〜Q5）]** 規則 A は手で変えたセルが残ることを保証しない（未反映の希望固定セルは最適化器が希望へ戻しうる）。
    セル編集シートの［固定する］でそのセルをいまの値のまま最適化器に書き換えさせない（`manualPins`、手動固定＞規則 A の希望へ戻す＞通常の書き換え）。
    手の編集は可で値が追従、採点・重みは不変。Kotlin・C++（`wishLockedN`/`lockToN`）・C# 同日。経緯と受け入れ 7 項目は `docs/history/3.4xx.md`「手動固定」。
42. **[残作業の棚卸し・2026-09-29 登録]** 開いている残りを 1 か所に集める（詳細は `docs/history/3.4xx.md` の同日節）。
    **→ 2026-12-23 に照合**: (b)(c)(d) と (h)① は閉じる＝(b) は床に届いたときの早い終わり方が常時になり差が測れない、(c) を前提にする判断は無い、(d) は 3.615.0 から常時、(h)① の部品は撤去済み。(a) の S6 は画面に出していない（3.620.0）ので手順から外す。
    (a) **実機確認 B1**（未）: 狭い幅のセルシート／上限0の印・ラベル／S6「例外として緩める候補」でダイアログが開く／組なし・止めたの 1 行と［もう一度試す］／
    S6 確定後にセルへ戻る（`engineRan=false` の表示が不自然でないかも見る）／実行前チェックの「（入れないシフトの指定が関係）」注記／診断 7 の上限0の文／use2 スイッチが隠れている。
    あわせて旧手順 8・10・11・12・13・14。
    (b) **E0 の既定 ON**（保留）: S6 適用後（HARD=床=4）の盤面でホスト A/B 済み（2026-10-01、5 種×120s、`docs/history/3.4xx.md`）＝E0A は壁時計 −58%（中央値 117s→50s）で weighted +0.13%・全本発火・偽停止 0、E0B は −62% だが入力盤面と同一（SOFT 改善 0）。推奨は OFF 維持、E0A は端末（300s）で 5〜10 種の A/B を取って判断（E0B は非推奨）。**2026-10-19 再測定（floorCountsUpperZero 既定 ON 後、4 データ×60s×5seed＋dev1017 300s×3）: HARD 差 0、Δweighted は E0A −58 [−183,+68]・E0B −71 [−216,+74] で測れず、E0B は時間だけ −2〜5s＝OFF 維持。**以前のホスト A/B 11 本（oct2026_grid・300s）は全本床に届かず判定不能だった。→ 3.709.0 で上限0込みの床（floorCountsUpperZero）を既定 ON。E0A/E0B の wishConflictFloorMode は OFF のまま（2026-10-19 再測定でも OFF 維持）
    (c) **ログ 1790635941923 の原本が無い**（手元に無く再解析不可、原本待ち）。
    (d) **差分評価（B6）**: 案 A を実装・既定 OFF（2026-10-03、`C1JointLnsPolish.deltaChildEval`、LNS 単体 3.1〜5.1 倍・G1/G2 合格）。handleOptimize A/B では差を検出できず（120s 8-15、blocked_covu 0-6）。2026-10-03 の判定 A/B（新 seed 112 組、事前固定基準）は 70/32/10・p=0.0002 だが Δweighted% の 95%CI [−1.21, +0.23] が 0 をまたぎ OFF 維持。大きく悪化する対はばらつきと判明（再実行で再現せず）。残る課題＝後処理入口の盤面を固定した LNS 以降だけの時間モード A/B（浮いた時間が後段に回るかの確認）。
    (e) **実機確認のあとに決めること**: 「何度つくっても残る」見出し／~~S6 の入口を実行前チェック・回数シートにも置くか~~（3.620.0 で S6 を画面から外した）／C1g の残り（主因 c3n/low の名指し、「作り直しでは変わらない」の言い回し）／
    ~~ちら見のラベル（「例外として緩める候補を見る」か現状維持か）~~（同上）／並列同期のチャンク 256（未確認）。
    (f) **閉じた・決定済み（再提案しない）**: U10 のうちピンチ（画面仕様）／`roleBudgetFit`（2026-09-25 撤去）／C1 共同 LNS の preEvalDedup／個人共同 LNS の事前評価 2 案／
        - **U10 配色の作り直しは 2026-12-22 利用者決定で解除・実施済み**（D8 解除、リデザイン B段 手順15）。配色は明 1 つ（値は `MainActivity.MagiTheme`、検算は `docs/DESIGN.md` §3.1）。暗の配線は 2026-12-22 に見送り（定義のみ）。
    床の近くでの早期停止／床を 5 とみなす案／コピー削減。次点エリート後処理＝**効果未判定**（測定は途中で停止）。
    (g) branch protection（#22）は引き続き人手の設定待ち。
    (i) **勤務表タブの縦寸法（2026-10-01、決定済み・実装済み＝実機確認待ち）**: 案C（下部バー 64dp の 1 本・シートを開くとバーを隠す・元に戻すはシートの見出し行へ・タブを開くとグリッド上端へ）。計算上の見える行数（画面高 915dp）: シートなし 11→13、ちら見 8→11、タブ先頭 4→12（画面を作り直す 3.727.173〜181 より前の数字）。実機確認は ux_test_checklist の同日項目。
    (h) **レビュー由来の記録のみ（2026-09-30、挙動は変えない）**: ①`C42FlowPolish` の marginal 数えの不具合は確認済みだが既定 OFF（sameSet 行＝g1==g2 && s1==s2 で、同シフトの他者が 11 人以上かつ need=others+1 のときだけ。チェーン全体では隠れる）＝#31 の「ON にすると決めたときだけ直す」のまま。内部重み（pc*1000 など）は `MirrorKeys`（c42 9・c42s 10）と古いままだが HF77 で変えない（記録のみ）。
    ②E0 の論理レビュー: 床は健全（小さな 13040 例の総当たりで違反 0、わざと壊した 2 変種は対照で検出、DP は部分集合列挙と一致）。`hardAllWishOrigin` のガードは HARD==床 になると実質無効＝「届く」は HARD が証明済みの最小という意味（誤到達バグではない）。床は不完全（必要数つきのランダム例の約 8 割で真の最小より低い＝床 4 vs HARD 9 と整合）、`structuralHardFloor` とは合成しない、ログ・名前は「wish」だが希望なしの日の証明も数える、E0B は SOFT 研磨を見送る（ノイズ 1 標本で weighted −105）。ON にする前に品質を測る。既定 OFF・前景のみ・UI 設定なしのまま。
    ③L18: ~~担当できないシフトの固定~~ **決定済み・実装済み（2026-10-01、案 A＝ヒントのみ）**: 固定の登録は従来どおり受け付け（#41 の「利用者の固定が勝つ」）、担当外／必須違反のあるセルでは登録メッセージに 1 文を足す（`pinRegisterHint`）。挙動・採点は不変。
    ④L17: ~~CSV 取込は固定に触れない~~ **決定済み・実装済み（2026-10-01、案 A＝固定が取り込んだ値へ追従）**: 取込で値が変わったセルの固定は新しい値へ（-1／範囲外なら外す）、同じ undo 段、完了メッセージに件数（`withPinsFollowingBoard`）。
    ⑤L4: ~~`ViolationReport` は確保の変更後、要素 1 個以下で可変 ArrayList を持ちうる（参照側に変更する所は無い＝情報のみ）。~~ **→ 3.723.2 で 1 件の列も `listOf` で包む（型の契約、出力は digest で不変を確認、`CheckerReportDigestTest.singleClassFamilyListsAreReadOnly`）**。
    ~~⑥c1 の窓が期間より長い・c2 の回数が期間より大きい行は取込で受理され後の診断で出る（エディタは塞ぐ）＝製品判断待ちでそのまま。~~ **→ 3.723.1**（2026-10-22 ユーザー決定「推奨で」: 取込は断らず、CSV 各制約取込と JSON 読込の完了メッセージにエディタと同じ文言の警告を添える＝`periodOverflowNote`。個人の合計のエディタも期間超えを塞ぐよう揃えた）。
43. **[低優先・2026-10-02 登録]** runV5 FULL は否決・再測定しない（`docs/history/3.4xx.md` 2026-10-02）。残り 2 件:
    ①runV5 NARROW（生 SA 盤面は探索内でだけ使い、最終候補にしない）: 未実装・ログ上の根拠なし。
    ②ExtraRefine の空振り対策: `extraRefineRequirePostHardDrop` は測定済み＝既定 OFF 維持（端末盤面で発火せず節約 0s）。
    進めるなら `isStructuralHardResidual` の c3w 証明を wishOn に依らず数え（ただし wishOn は floorCountsUpperZero 既定 ON により既定で true）、端末水準の盤面で A/B（節約上限 10〜14s）。
44. **[停滞脱出の既定 OFF 機構・2026-10-09 登録]** 採否が未決のまま残る機構（詳細は `docs/stall_escape.md` §5.8・§10・§11）:
    **→ 2026-12-23 に照合して閉じる**: ①② は禁止の並びの壁で早く終える動きごと撤去済み（`c3nWallDeepCheck` は 3.727.172 でホームの「原因の診断」と分析タブの理由の判定に組み込み、スイッチを外した＝終わり方の `C3N_WALL_*` はもう出ない）。③ の腕も 3.724.0 で削除済み。④ は床に届いたときの早い終わり方が常時になり、比べる差が無い（2026-10-19）。
    ①~~`PolishGate.c3nWallDeepCheck`（根拠の段階化、PROPOSAL B）~~（3.727.172 で「なぜ崩せないか」の判定に常時組み込み）: 計測不能＝経験的で反証できる c3n 壁のフィクスチャが実データ 4 件・合成 174 盤面に無い。
    ②PROPOSAL A（追加待機 M）: 未実装。両端（M=0／M=normal−short）は 3.641.0 で非有意＝実装の優先度は低い。
    ③`PolishGate.adaptiveStall`（適応閾値、PROPOSAL C）: 120 s・blocked_covu で既定が良く否決（2026-10-09）。腕は残置。再提案は係数・窓・予算を変えた計測つきで。
    ④`wishConflictFloorMode` E0A/E0B（#42(b)）: 端末 300 s での実データ A/B 待ち（ホスト A/B は 2026-10-01 済）。→ 3.709.0 で上限0込みの床（floorCountsUpperZero）を既定 ON。E0A/E0B の wishConflictFloorMode は OFF のまま（2026-10-19 再測定でも OFF 維持）
45. **[決定済み・3.645.0 で実装]** 業務上の確認・相談・保留状態の扱い（仕様 5.3／UX-05）。ユーザー決定 2026-10-09: 保留＝セッション内の
    相談一覧（`ConsultItem`、state 非保存）、入口＝希望の行・なおし方の候補・入替の一覧・1 手・つくる前の確認、完成の見出しと CSV 書き出しは
    止めず「未確認事項 N 件（相談中）」を添えるだけ（決定 D10）。JSON 保存・書き出し前の確認・見出しの変更は不採用（再提案は明示の go があるときだけ）。

46. **[外部レビュー 20 項目の残り・2026-10-09 登録（3.646.0 で 16 件＋部分 3 件を是正）]** 実装しない・できない項目:
    - Q01 希望の「未提出／希望なし／確認済み」の管理＝データ項目の追加（`docs/data-models.md` に無い項目を作る）。保存しない案（相談一覧と同じくセッション内）もある。業務判断待ち。
    - Q03 最終配置から採用した修正案・判断理由をたどる仕組み＝改善手の適用を操作ログに残すところまで（3.646.0）。JSON への保存・相談に結論を持たせる件は D10 と項目の決定が要る。
    - ~~T02 変更→CSV 保存→元に戻す→再検査→保存一致表示の一連の試験＝`MagiViewModel` が Android 依存で host に乗らない。`CsvCtx`／`csvSavedMatches`／`boardKey` を純粋な `CsvSavedMark` に切り出せば書ける（C# は `MagiViewModelCsvTest` で同型を確認済み）。~~ **→ 3.723.2 で `ui/CsvSavedMark.kt` に切り出し、`CsvSavedMarkTest`（host）を追加。挙動は不変**。
    - T03 文字拡大・タップ領域・キーボード・自動スクロールの実機確認（利用者側）。

47. **[✅ 3.651.0 解消（見出し行を `StickyHeaderTable` で本体の上端に留める、職員別・日別とも）][勤務表タブのシフト集計のヘッダ固定・2026-10-09 登録]** 3.648.0 の配置見直し（利用者レビュー）で「集計のヘッダに日ヘッダと同じ固定が必要か確認する」。確認結果: 職員別（行＝職員、最大 30 行）はシフト記号の見出し行が約 12 行で画面の上へ流れる＝固定の価値あり。日別（行＝シフト、約 10 行）は 1 画面に収まることが多い。3.648.0 は集計を既定で折りたたみにとどめたが、3.650.0 で既定の展開へ戻した（3.514.0 の決定）ので固定の価値は上がった。固定は別版で `MagiFlatGrid` と同じ手（見出し行を本体と分け、`hScroll` を共有し、ビューポート上端との差分だけ `graphicsLayer` で平行移動）。職員別・日別の 2 表とも対象。

48. **[✅ 3.666.0 で測定・記録の欠けを解消][時間モデル 3.659.0 の残り・2026-10-13 登録（外部レビュー T1・V1）]** 結果は `docs/stall_escape.md` §11 の表。
    - V1 60 s モデルの品質: 300 s 比で weighted 約 1% 悪い（8 対、区間 [+54, +524] で決定）、必須は同じ、時間は約 −186 s。60 s を維持（品質と時間の交換＝利用者の判断）。**→ 3.727.90 で既定は 5 分に**。
    - T1 通常閾値の割合 0.9→0.5: 16 対で未決（平均 +59、区間 [−126, +210]）。既定 0.9 のまま（割合は HF77 の対象）。再提案は 136 対規模で。
    - 60 s の損失を後半で取り返す案（余った時間を玉突きの深い探索へ、`ejectionUseLeftover`）は 3.667.0 で 16 対を測って否決（平均 −115、区間 [−282, +26]、深い探索が候補切れで止まり時間を使い切れない）。
    - 記録の欠け: 「計算結果の保存が完了しました（計算完了から X 秒）」（操作ログ）と「玉突きパイプライン全体: Nms・終了時の締切まで残り Mms」（エンジンログ）を足した。

49. **[全ファイル並列トレースの残り・2026-10-23 登録（3.723.3 で 9 件是正）]** 計測・C++・画面の設計が要るので後回しにした指摘（確信度の高い順）。
    - 探索動学（測ってから採否）: ~~weekly 長方形交換の候補選びが旧目標 `round(回数/7)`~~ **→ 2026-10-23 測って否決（実データ 6 件で最終盤面一致・単体で 1 件悪化、history）**／~~`C3RotationPolish.staffObjective` の前フィルタが c3w・extWish を数えない（:294）~~ **→ 2026-10-28 解消（3.727.4）: c3w・extWish をセル単位の静的表で数えて HARD に足した（チェッカーと同じ表）。6 fixture の最終盤面ハッシュ（`BoardHashFixtureTest`）不変＝普段の出力は同じで、必須を減らす手を前フィルタで捨てる経路だけを塞いだ。C# `ComputeStaffObjective` も同日に同期**／~~厳密窓探索が未反映の希望・置けない現シフトを持つ成分で完全割当を作れないのに `exhaustive=true`（`C1RepairAnalysis.kt:356-404`、`provenWalls()` が偽の壁）~~ **→ 3.726.0 で解消済み（葉＝完全配置が 1 つも無い探索は `exhaustive=false`＝`leaves > 0` の条件、再現テスト `C1RepairAnalysisTest.unrealizedWishOutsideTheMultisetMustNotClaimAWall`。2026-10-27 照合: どの日かに置ける割当が無ければ完全配置の葉は 0 になる＝同じ条件で塞がる。探索の採否は変わらない（best/patch の更新は元から葉でだけ）＝盤面ハッシュ比較は不要）**／~~C++ ALNS が拡張希望で捨てた手の moveAug で受理判定（`magi_native.cpp:2123-2155`）~~ **→ 3.726.0（#402）で解決済み**（2026-11-05 照合: 捨てた候補は `nDiffs=0`・`accepted = !banHit && …`・moveAug と lamUpdate も足さない。Kotlin `AlnsSearch` の `extBad` も同形）／`destroyRepairDay` の c41DayMarg が重みなし（Kotlin・C++ 両方）**→ 2026-11-05 見送り（測れない）**: 実データ 4 件（golden・sample_v6・blocked_covu・sept2026）は cons41 が 0 行＝`hasC41=false` で盤面が 1 マスも変わらず、cons41 があるのは合成の full_coverage（1 行）だけ。cons41 のある実データが入ったら HandleOptimizeBench の 2 腕で測る／~~全 SOFT 玉突き連鎖（既定 OFF）に回数固定の検査なし~~（その部品はもう無い）。
    - 実機ログ（2026-10-25、3.725.0、11名/31日 2026-10）: 同じ盤面から 3 回作り直すと毎回「同じ結果」（必須4・合計411、入力のまま＝最終番兵で入力へ戻る）だったのに、下書き（必須57）から作り直すと必須4・合計386 に下がった＝今の盤面からの作り直しが局所解に留まる。「同じ結果」の表示（`MagiDashboardCards.kt:622`）は必須について正しいが、SOFT は下書きからなら下がり得る。案: 同じ結果が続いたら下書きからの作り直しを出す（または自動で起点を変える）。**1 例のみ＝起点（現盤面／下書き）を腕にした対比較（実データ 4 件×seed）で測ってから採否**
      **→ 2026-10-25 測定（`tools/loop/RestartArmBench.kt`、実データ 4 件×seed 1〜3×60 秒×workers 1・4、探索の強さは両腕とも既定で揃えた＝実機の「じっくり 386／ふつう 406」の交絡は入らない）**:
      下書きの結果で**置き換える**のは未決（weighted 平均差 w1 +140 [−74, +373]・w4 −16 [−205, +187]、必須の差は 0）＝採らない。
      **下書きから作り直して今の盤面より良いときだけ採る**（作り直し 1 回ぶん）は w1 で決定（+223 [+63, +413]、8 勝 0 敗 4 分）、w4 は未決（+112 [−8, +260]）。
      「同じ結果」が出る状況（A が入力のまま返った対）に絞ると 15 対で 6 勝 0 敗（p=0.031、構造的に悪化しない）。効くのは必須 0 の盤面（sept2026 6/6、−180〜−990）で、必須が残る sample・oct2026_grid ではほぼ勝てない。
      推奨: 「同じ結果のあとの次の作り直しだけ下書きから始め、良ければ採る」を候補にする。対が 15 と少ないので、実装の前に seed を増やして（目安 30 対）同じ条件で確かめる。結果は `tools/loop/results/2026-10-25-restart-arm/summary.txt`（gitignore）
      **→ 2026-10-26 追加測定（seed 4〜9・workers 1、同じベンチ・同じ条件・旧重み＝c1 50・c3mn 90 のまま。比較は同じ重みの中で閉じる）**:
      「同じ結果」に絞った対は合算 30（w1 23・w4 7）で、良いときだけ下書きを採ると **17 勝 0 敗 13 分（符号検定 p<0.0001）、weighted 差 平均 +223・中央 +48・95% 区間 [+122, +336]**（w1 だけ 23 対: 15 勝 0 敗、+264 [+142, +404]）。
      条件なし（A 対「良ければ下書き」、w1 の 36 対）も +207 [+105, +317]・22 勝 6 敗 8 分 p=0.004 で決定。fixture 別では sept2026 9/9・golden 6/9 で効き、必須が残る sample 4/9・oct2026_grid 2/9。
      **採る**: 「前回と同じ結果」が出たあとの次の作り直しは下書きから始め、今の盤面より良いときだけ採る（悪化は構造的に 0）。実装済み（2026-10-25 a33c64d、ユーザー選択「次の作り直しだけ下書きから」）。
    - 実機ログ（2026-10-25、3.725.0、じっくり＝`aptFairSoftTolerance` ON）: 許容の採用が同じ手で 4 回並び（#7: apt 15→14・合計 390→392 ×3、#18: apt 20→19・合計 407→409 ×4）、最終盤面には残らない（#18 は全族起点玉突き連鎖が 10 秒の予算を使い切って採った 1 手が、許容で上げた重み +6 をちょうど戻す手＝入力と同じ盤面で終了）。2 本のログとも許容の正味の効果は 0、時間は使う。**→ 2026-10-26 測定（c1f5ae6＝旧重み c1=50・c3mn=90、`HandleOptimizeBench` の `tol`＝じっくりの他 3 つと仕上げ最適化は両腕 ON、許容だけ ON/OFF、実データ 4 件×seed 1〜3×60 秒）: workers 4×2 回＝24 対で weighted の差 平均 +8.1（off−on、正＝ON が良い）・95% 区間 [−97.9, +103.8]・12 勝 11 敗 1 分・p=1.0、total 区間 [−4.5, +3.1]、必須の差 0。workers 1＝12 対も区間 [−85, +129]・p=0.77＝区別できない。許容が 1 回でも働いたのは ON の 24 実行中 9（sept2026・oct2026_grid だけ、golden・sample は 0 回）で、働いた対の差は平均 +34.7（6 勝 3 敗）、働かなかった対（ON と OFF で中身が同じ）の差も SD 227＝差は壁時計の揺れに埋もれる。同じ手の繰り返し（sept2026 は 2 回の採用が同じ 1 手）は実機ログと同じく再現。結論: 品質の利得も損も測れない（害なし・益なし）。推奨＝既定の値は変えない（HF77、じっくりで ON のままでも OFF にしても品質は同じ＝時間も差 +2 秒で区別できない）。同じ手の再採用を止める案は出力が変わる探索動学の変更＝測れる利得が無いので入れない**（`tools/loop/results/2026-10-26-tol.txt`、gitignore）
    - C++ の取り残し: ~~hf67 内の hf66 段が `fillShiftIndex`（3.428.0）と上限0セルの除去（3.507.0）に未追随（`magi_native.cpp:1860-1874`、ネイティブ ON/OFF で修復結果が変わる）~~ **→ 3.726.0（C-03）で解消済み。2026-10-27 に静的に照合: 埋めシフト（休が置けるなら休・無ければ先頭の置けるシフト）、上限0セル（`pl`＝`mayPlace`、希望でそのシフトに固定されたものは除く）、手動固定が勝つ、希望固定は希望へ戻す、拡張希望で禁止なら置けるシフトのうち禁止でない先頭＝`HardRepairCore.hf66DataHardening`／`refill`／`fillShiftIndex` と同じ。違いは休の無い設定だけ（Kotlin は入口で止める＝到達しない）**。~~fair の丸めの不一致・JNI 入口の dow0/bucket 検査~~ **→ 3.723.4 で解消**。
    - 画面・VM: ~~巡回位置 `tourAt` が一覧の作り直しに追従せず、直した直後の「次へ」が 1 件飛ぶ／走行中の違反チェックの結果が後の手動固定・表示色の変更を巻き戻す~~ **→ 2026-10-25 解消（`tourRetarget`＝族・職員・日で同じ違反を引き当て、消えたら後ろの最初の残りを「次」に／`togglePin`・`applyDisplayOnly` は走っている検査を今の状態で調べ直す）**／~~進捗コールバックが複数ワーカーからロックなしで VM の変数を書く~~ **→ 2026-10-25 解消（`V6FinalPort` はユーザーのコールバックをロックの外で呼ぶ＝ポートフォリオ・仮説のワーカーのスレッドから同時に届く。前景は間引きの時刻・`HashMap`（同名フェーズの窓）・`Hf63Infeasibility` の配列、背景 Worker は間引きの時刻・所有権の旗・破棄数を読み書きしていた→どちらもコールバック本体を実行ごとの `progressLock` で直列化。表示の値は不変）**／~~「案が無い理由」と c3n 診断が手動固定を「本人の希望」と呼ぶ~~ **→ 3.723.4 で解消**／~~背景実行の所有権確認〜`setRunning(true)` の間の停止で running が残る（`OptimizationWorker.kt:102-131`）~~ **→ 2026-10-25 解消（実在: try の前で無条件に立てていた＝前景化での停止は finally を通らず、所有権確認の後の停止は所有者でないので降ろされなかった。try の中で所有しているときだけ立て、自分が立てて誰も所有していなければ `releaseRunningAtEnd` で降ろす）**。 **（2026-10-27 main 3.726.0 の取り込みで、巡回は `tourCursor`、検査の巻き戻しは `keepDisplayOf`、背景実行の実行中は `RunningHolds` の実装に寄せた＝同じ問題を並行して直した重複を main 側へ統一）**
    - 低: 共同 LNS の短い試行のピン帰属を捨てる（観測のみ）・~~`PolishGate.snapshot` の載せ漏れ 3 フラグ（UI トグルなし）~~ **→ 2026-10-27 照合: PolishGate 自身のフラグは全部載っていた。外に置かれた測定スイッチのうち `EjectionChainPipeline.shallowOnly` だけ載っていなかった→載せた（`heavySoftGuard`・`defaultHoleFocus`・`defaultHoleSoftOnly` は載っていた、往復を `StallEscapeSpecTest` で固定）**・covU 診断の内訳と capacity の母集団の食い違い・~~重みコメントのドリフト数か所~~ **→ 2026-10-27 c1/c3mn 入れ替え後の現行値の記述（`screen_spec.md` の SOFT 表・`sudo_model.md` の階層）を直した。版つきの経緯の記述は残す**。詳細はトレースの出力（セッションの scratchpad、repo には入れない）。
    - **2026-10-26（3.726.0）で解消**: C-01・U1-2・V61-04（背景実行）、C-03・C-05（C++）、v63-F1、U2-02・U1-1（画面）。否決: V61-03（測って効果なし）。C-06 は不具合でない。
    - 実機画面の見直しで残ったもの（実機での確認待ち）: セルのシート上段の本文が行の途中で切れて下に空白が残る／案なしの枠の［閉じる］がダイアログの閉じると重なる（操作も説明の前）／作成中のホームの診断カードが開始時点の不足数を出す（今の数と食い違う）／「ぶつかっている希望」で名前の先頭が欠ける（3.712.0 で対策済み、再発の確認）。 **→ 2026-10-27 照合: ①案なしの枠＝直した（`NoFixBlock` の全面版は載せるダイアログが［閉じる］を持つ＝自分の閉じるを外し、理由の行を先・［問題一覧］を後に）②作成中のホームの診断カード＝現行コードでは再現しない（原因の診断の束・設定ミスのカードは 3.696.0 から `!ui.running` の中＝作成中は出ない。作成中に出るのは進捗の行の「（開始N）」で、これは開始時点の数を意図して添えている。分析タブの問題一覧は作成中も `coverageDiag`（作成前）の行を出すので、実機の画面がそちらなら次の手当ての候補）③セルのシート上段の本文の途中切れ＝上段は `weight(1f, fill = false).verticalScroll` の読む所で、画面の高さで行の途中から隠れ下の固定部・ジェスチャー帯の 32dp が空く＝送れば読めるが送れることが見えない（実機の確認待ち）④名前の先頭が欠ける＝3.712.0 の対策のまま、コードでは再発の原因を見つけられない（実機の確認待ち）** **→ 3.727.2: ②の分析タブ（作成中は作成前の行を並べず 1 行の注記）と③（上段が入りきらないとき「続きを読む ▼」）を手当て。④は実機の確認待ちのまま**
50. **[P0・P1 済み・優先順位方式は 3.727.37 で選択式に・2026-11-01 登録、2026-11-06 更新] 重みを使わない目的関数**（`docs/weightless_objective.md`）。利用者の重みを優先順位の段＋件数の許容ラインに置き換える。
    済み: P0（段の鍵の測定、§7.4）・P0b（§3.4.5）・P1（3.727.36、段の鍵をログに並べる＝採否不変）・P2 の腕 ②（段を近似する重み 200/20/1、18 組で 12 勝 6 敗・T0 悪化 0、§7.5）・腕 ② を詳細設定「直す順番：優先順位（試験）」として選択式で製品へ（3.727.37、当時の既定は今の重み → 3.727.40 からアプリの既定は優先順位）。
    **次の一手**: 腕 ③（§5.2 の層別化＝段の順に解く）を作って腕 ② と比べるか（「② より ③ が良くなければ ② で済ませる」）。残る決定事項は Q1〜Q22 のうち §9.1 の代行判断（未確認）を利用者が決めるもの（既定の切り替えは 3.727.40、段の割り当ては 2026-11-04 に決定）。
51. **[✅ 3.727.19 実装・3.727.20 既定 ON][2026-11-01 登録] 膜計算を改良拡張した頭打ち盤面の探索**（`docs/membrane_search.md`）。~~次の一手は M0（PC 上の測定）・決定事項 Q-M1〜Q-M4~~ → どちらも済み（`docs/membrane_search.md` §8）。
52. **[S1〜S4 実施済み・残りは利用者の判断・2026-11-01 登録、2026-11-05 更新] シーソーの改良拡張**（`docs/seesaw.md`）。~~次の一手は S1（`WeightSwapProbe` を拡張して交換の表・地図・揺れ）と S2a（集めた盤面での優越の判定）、どちらも出力不変。~~ **→ S1（地図 6 族、3.727.25・3.727.27）・S2a（24 枚中 0 枚、§13.2）・S2b（24 枚中 15 枚で見かけの優越、§13.4）・S3（他の案から交換の候補、3.727.22・既定 OFF・実機で案 3・採用 0）・S4（他の案のカード、3.727.27・3.727.34）まで実施済み。** ~~残りは段の割り当て・fair/apt を c1 より先に直すか（seesaw.md の Q1・Q16）~~ → Q1 は 2026-11-04 に決定、Q16 は「先にしない」（代行の判断）（~~S3 を既定 ON にするか~~ → 3.727.45 で既定 ON、3.727.126 で常時）。~~あわせて `docs/business-logic.md` §2 が挙げる `tools/loop/results/w14-2026-10-31-high50-c3mn25.txt` が main に無いので、S1 で測り直してコミットする。~~ **→ 2026-11-05 測り直してコミット（`tools/loop/results/w14-2026-11-05-high50-c3mn25/`、必須差 0・high −0.39・c3mn +0.72）**。決定事項 Q-S1〜Q-S4。

50b. ~~**[探索動学・要測定・2026-11-04 登録] 膜の細胞 LNS の `staffOrder` が「職員,日」と「職員,シフト」の同じ文字列の鍵を 1 回と数える**（Kotlin `violations.keys + countViolations.keys` の集合の和。C# も 3.727.26 で合わせた）。意味の上では別の印なので両方数えるのが正しいが、直すと細胞の組み方が変わる＝2 腕比較で測ってから採否。~~ **→ 3.727.35 で両方数える形に（2 腕比較 36 組: B 勝23・負10・同3、必須増 0、重み平均 −114、符号検定 p=0.035）**

53. **[2026-11-12 登録・引き継ぎ] 公平と C1 の残り（3.727.71〜77 の続き）**
    - **[2026-11-18] 下限の検査と fair の式（3.727.107）**: 下限は正しい（約 5,000 盤面＋小さい問題の全盤面、違反 0）。fair はモデルで実際と一致（母集団が決まる群）。oct2026 で見つけた最良と下限の差は 1% 以下＝探索の作り直しで大きく下がる余地は無い。~~次は実機ログでギャップを見る~~ → 済み（実機の差は約 6%、history 3.727.93 ほか）。再設計案（MAFS）の残り: 解のアーカイブ・LNS・統合・適応の配分は既にある（適応ポートフォリオ・エリート統合・膜の LNS・解き直し）。下がる余地は下限との差だけ＝余地を広げるのはデータ（希望・必要人数・上限）の見直し。
    - ~~**[2026-11-16] 解き直し（3.727.89）を入れた・残り**~~ **→ 閉じる（3.727.172、#56）**: 完全な開始解は常時。解き直しは探索の途中では走らせず、仕上げの最後の段「組の解き直し」に組み込んだ（スイッチなし）。以下は当時の記録。**次は実機ログ**（スイッチ ON で数回作成し、タグ「CP-SAT」の「解き直し:」の行＝部分の数・改善の数・重みの前後を見る）。見る点: 部分が端末で解き切れているか（最適まで解けた数）、10 秒の切り替えが早すぎないか、30 人規模での部分の大きさ。既定を ON にするか・10 秒の値は実機ログのあと利用者の判断。
    - **[2026-11-16] CP-SAT の使い方**: 3.727.88 で T1 だけの段を外した（利用者指示）。~~次の候補~~（①②とも 3.727.89 で実装済み。②は #56 で既定 OFF に確定）＝①ヒントを完全にする（今は渡した盤面から始まらない。完全にすれば開始の盤面より悪くならない）②探索が頭打ちになったら最良の一部だけを CP-SAT で解き直す（試作で 3 本とも改善 −365／−199／−539、未実装。走らせる時機＝早期終了の残り時間か併走かは利用者の判断待ち）。第 2 段が持ち時間より早く戻る件は未調査。~~3.727.81（fair の近似）の実機での効き目は実機ログ待ちのまま。~~（3.727.107 で実際と一致する式に置き換えた）測定は `docs/cpsat_formal.md`。
    - **[2026-11-14 引き継ぎ] 現状と次の一手**（3.727.78〜81 はすべて main。C#（-MAGI_PC）は 3.727.80 まで main に同期済み、3.727.81 は CP-SAT のみの変更で C# に同期対象なし）。
      - **3.727.81（CP-SAT に fair の近似）は利用者の指示で測定・テストをせずに main へ入れた**。CI（Android SDK＝OR-Tools 込みの実コンパイル・V6 Engine Check・Native Parity・Design Lint）は緑。効き目は未確認＝次は実機ログ（3.727.81 で数回作成）を 3.727.80 のログと比べる: fair（3.727.80 は 56）、c1・high・c3mn・c3m・c42s・apt・weekly、CP-SAT の行（「重みの下限…（fair は近似の下限）」「統合の起点に採用」か）、ギャップ。CP-SAT が fair も見る分、c1・high の詰め具合が落ちていないかを見る。悪化なら `addFair` を切る（`Options.families` の bit 9）か、第 2 段の目的から外す。
      - 実機ログ 2 本のソフト制約（3.727.77 → 3.727.80）: c1 19→21（数え方が 3.727.79 で窓の数→不足量に変わったので比べられない）・high 15→15・low 0→0・c3mn 3→3・c3m 50→50・c42 3→3・c42s 24→23・covO 4→4・apt 21→20・fair 45→56・weekly 243→247・必須 4→4（最少と証明）。
      - **グループ内の偏り（fair）の調べ（2026-11-14、同梱 oct2026・fair 50 の盤面 3 枚）**: 研磨の向きのずれ（群の round(平均) 基準）は直しても効き目なし＝否決（history に記録）。偏り 60 件のうち 52 件には fair を減らす 1 手があるが、どれも c1（22）・low（20）・high（18）・必須（12）を悪くする。大きい偏りはデータ側＝適切回数の合計が実態と合わない（柳の Cｵ: 目標各 5 の合計 20 に対し実際 29、桐の Aｱ: 目標各 8 の合計 32 に対し実際 26）。柳の多くの人は休が 10〜10 固定で、休を動かす手はどれも low/high になる。利用者は「データ（適切回数・休の幅）を見直す」「重みを 200」の 2 案は選ばず、CP-SAT の案を選んだ。
      - 同梱 oct2026 の職員番号と実名の対応（実機ログの回数と突き合わせた推定）: 01 古泉・02 山本・03 福澤・04 桒澤・05 佐藤・06 上條・07 金沢・08 大島・09 モニカ・10 アリフ・11 荒井。柳＝01〜05・11、桐＝06〜10。
      - 未決: 負担の公平（重み 2 つが未指示）、荒井さんの Cｵ の設定（試算は下記、設定は利用者の判断）。
    - **負担の公平（職員ごとの違反の偏り）**: 利用者の決定＝「職員に紐づく品質の違反すべて」を段の重みで合算した職員ごとの負担を、平均からの偏差（MinDev）＋最大（MinMax）で採点に入れる（Martin ら 2013）。**重み 2 つの数値は未指示（HF77）**。設計案: 職員ごとの負担は行で閉じる族（c1・c2・c3・c3m・c3mn・low/high・apt・weekly）＝差分評価は動いた職員 1 人分の差で足りる。fair は二重計上になるので負担に含めない（仮定）。C++・CP-SAT・C# の移植が要る。利用者が「fairのバラツキを整える」へ切り替えたため保留中（2026-11-13 利用者「保留のまま」）。
    - ~~**C1 を連続日数の長さで重くする**: 利用者の要望（2026-11-12）。案＝窓の不足量で数える（休 0 回の窓＝2 件）か、連続勤務の長さで加算。**数え方の選択が未回答**（採点の変更＝HF77）。~~ **→ 3.727.79 で窓の不足量に（利用者の選択、2026-11-13）**
    - **fair＝偏差の和＋最大（3.727.77）の比 1:1** は利用者の「両方を足す」からの仮定。比を変える指示があれば `fairDevCore`（Kotlin・C++ `fairDevOfBucket`・C# `FairDevCore`）の 1 か所。
    - **荒井克枝さん**: Cｵ の上限 0 に Cｵ の希望 12 件（上限 16 件中 12 件と c1 7 件の原因）。データの設定＝利用者の判断。**試算（2026-11-13、同梱の oct2026・優先順位・60 秒・seed 1,2）**: 上限 0 のまま 必須 9・人員不足 4・上限超過 13,14／上限を空欄 必須 8・不足 3・超過 2,5／上限 12 必須 8・不足 3・超過 2,4。本人の c1 は 6,6→9,4／7,7 で減らない＝「c1 7 件の原因」は裏づけられず（c1 は希望の並びから）。設定を変えるかは利用者の判断のまま。
    - ~~**CP-SAT S5 の残り**: 必須違反の原因（`HardCauses`）は操作ログまで（3.727.73）。画面への表示（日またぎの原因の名指し）は未。~~ **→ 3.727.78 で分析タブの札「必須違反の原因」に（利用者の選択）**

54. **[2026-11-16 登録] CP-SAT の使い方の作り直し**（`docs/cpsat_relay.md`）。設計と測定まで。実装（P1 ログ→P2 証明役・改善役→P3 探索への受け渡し→P4 コアの配分）は利用者の go 待ち。コアの配分の数値は HF77（推奨 探索 6・証明 1・改善 1）。 3.727.88〜89 で第 1.5 段の撤去・完全な開始解・頭打ち後の解き直し（既定 OFF）が入った＝残りは探索への受け渡しとコアの配分（`docs/cpsat_relay.md` 冒頭の追記）。 **③探索への受け渡しは 2026-11-19 に測定・否決**（解き直しの終わった盤面から探索 60 秒で −9／0／0、解き直しを続けると −62／−3／0。history 同日）。残りは④コアの配分。

55. **[2026-11-22 登録・レビュー照合の残り]** 外部レビュー数本をコードで照合したあとの未対応（経緯は history 3.727.125〜126）。
   - **C# 同期（済、2026-11-24）**: 3.727.125 の［そろえる］の物差し・2 通りの冷やし方・`baseViolators` は C# へ同期済み（-MAGI_PC 32e5670）。3.727.133 の母集団・停止も同日に同期。CP-SAT は 2026-12-24 に C# にも入った。
   - ~~**要測定（端末）**: 解き直し（CP-SAT）の切り替え条件（探索の改善が 10 秒止まったら切り替える）。OFF／ON（10 秒）／ON（停滞の長さ）の 3 組を実データ×種で比べる。（2026-11-24 にホストへ OR-Tools JNI を組んで ON/OFF を測定＝#56。切り替え条件の 3 組比較は未。）~~ → 作成中の解き直しは 3.727.172 で外した（切り替え条件も無くなった）。
   - **要測定（低）**: gap を探索の狙い先（C++ `collectViolationCells`・`RsiFocusSelection`・修復の費用見積り）に足す（要調整の重みの約 1.6%）。**（2026-11-25 机上・数え上げ）**: 付属 6 件で間隔の規則があるのは full_coverage の 1 件だけで、30 秒最適化後の gap は全 6 件で 0（full_coverage は初期盤面 51→0）＝ホストの盤面では狙い先に足しても余地が無く測れない。測るには間隔の規則があり最適化後も gap が残る実データ（12 月の端末 JSON など）が要る。**（2026-11-26 実データで測定）**: 利用者の 12 月の JSON（間隔の規則 Dﾃ 7 日・休 3 日、必須 3・重み 46,555・gap 14）。①製品の 30 秒最適化（乱数 2 本）は入力から 1 点も下げられず gap 14 のまま。`GapPolish` は 282 手を採点して全部却下（主因 c1 238・high 20・fair 18）。②K 人の組の厳密スイープ（`cpsat_cohort_sweep`、優先順位方式）: K=2・3・4 は全組（45・120・210）で K 最適と証明、K=5 は 252 組中 2 組だけ良くなる（重み 46,555→46,537＝−18、変わるのは A4・Cｵ・B4 などで gap は 14 のまま）。＝この盤面の gap 14 は 5 人までの行を同時に変えても上の段（c1 など）を崩さずには減らせない＝探索で gap を狙っても採れる手が無い。**作らない**（gap を減らすなら段・重みの判断＝HF77）。**（2026-11-27 追記）** 利用者提案「1 人に集めて他へ分配（ブロック移動つき）」も、違反 11 件の範囲（全職員×ブロック±1 日）がすべて CP-SAT で最適と証明＝作らない。C1 共同 LNS の許容を重み付きに・高原での早期打ち切り（採用 0 のまま約 1.5 秒）。
   - **要判断**: 代行（`AgentLoop`）を必須 0 のときの要調整にも広げるか。目安 0 で置かないシフトに c1 が掛かると直せない c1 が残る（休以外に c1 と目安 0 を両方設定したときだけ）＝`c1Applies` に目安 0 を入れるかは採点が変わる（HF77）。Worker が重なったときの採点方式の実行単位の固定。
   - **否決（再提案しない）**: C1 研磨の手のふるいを `C1Cost` へ（決定的後処理で golden WEIGHTS +21%）。C1 共同 LNS の許容を親基準へ（深さとともに際限なく悪化できる）。
56. **[2026-11-24 登録・引き継ぎ・2026-12-23 に解き直しの分を終了] ~~解き直し（`PolishGate.cpsatResolve`）の既定 ON 判断~~と、見つかった不具合の疑い**（途中の解き直しは最後の測定 8 対で 3 勝 5 負＝既定 ON にしない。利用者「既存機能に融合する」で、最後の段「組の解き直し」に組み込んだ＝3.727.172）（ホストで OR-Tools v9.12 の JNI を組んで測定。道具は `tools/probe/FlagBench.kt`・`SlideProbe.kt`、生データ `tools/probe/flag_2026-11-24.csv`）。
   - **測定（180 秒・下書きから・ネイティブ＋CP-SAT・優先順位方式、4 データ×2 種）**: ON の 7 勝 1 負・必須の増加 0。重み golden −15%／−6%、sept −18%／−15%、oct −0.7%／−1.8%、sample −0.1%／+0.1%（負けは +7）。
   - **採る前に直す（机上レビュー）**:
     ① **最優先・不具合の疑い**: sept で「探索の最良 必須0」なのに最終が「CP-SAT の最良 必須1」（OFF/ON 両方）。`betterReport` なら必須 0 が残るはず＝`V6FinalPort` の統合・採用経路を調べる（探索の最良がピンを守らない盤面か、取り違えか）。
     ② **時間が不公平**: ON は golden/sept で約 199 秒＝予算 180 秒を約 20 秒超過（探索 30 秒＋解き直し 150 秒＋前後）。予算内に収めてから同じ壁時計で再比較。
     ③ OFF で「併走の CP-SAT が止める合図から 10 秒で止まらなかった」が再発（golden1・sept1）。
     ①〜③のあと再測定し、必須増加 0・勝ち＞負けなら既定 ON にして history へ。
     **→ 3.727.132（2026-11-24）**: ①は 3.727.131 で解消（実測）、②は不具合でない（全体 200 秒＝探索 180＋後処理 10＋玉突き 10 の定義どおり）、③は `StopRelay` で解消。再測定で ON は 4 勝 4 敗（sept で大負け＝探索の打ち切りが早すぎる）→切り替えを「併走の CP-SAT が探索の必須の件数に届いているとき」に限定し、sept と golden で 3 勝 1 敗。既定 OFF のまま（本数が少ない。既定 ON は利用者の指示待ち）。
     **→ 3.727.132 の全 8 対（2026-11-24、同じ版で OFF も取り直し、`tools/probe/flag_2026-11-24_v132_all.csv`）**: 必須は全対で同数、重みは ON の 3 勝 5 敗（sept −1.2%／+11.0%、golden +7.8%／+1.6%、oct −0.4%／−0.9%、sample +0.5%／+1.7%）、「止まらなかった」0 件。「3 勝 1 敗」は別時刻の OFF との比較だった＝§2.2 の合格に届かない。**既定 OFF で確定**（再提案は切り替え条件か解き直しの区間を変えて測ったときだけ）。
   - **否決（実装しない）**: 休日スライドの増大路（A→B…→C、2 段・3 段）。収束した盤面では採れる手 0（sept seed1 の未収束盤面だけ 114）＝本物の競合の証拠。
   - ~~**残り**: CP-SAT の部分問題に L 字（縦の柱 ∪ 横の梁）を kind 5 として足し `tools/native/cpsat_bench.cpp` で対比較~~ **→ 机上で否決（3.727.132）**: 梁のうち柱の外のマスはその日の他の職員が固定＝人数を変える手しか増えない。柱の部分は既存の 0・2 種と同じ近傍。
   - **机上検証（2026-11-24、history 同日）**: 次の一手は測定のみ＝①~~解き直し ON/OFF を oct・sample で~~（全 8 対で測定済み、上）②~~B17~~（2026-12-25 に測って不採用。日の修復で禁止の並びを作らない候補を先に、Kotlin と C++ を同時に）③U1 は利用者の確定仕様（3.496.0）を変えるかの判断が先。B6・B8 はこちらの判定では見送り（外部の判定は測り待ち、両論は history）。
   - **外部レビュー（2026-11-24、B1〜B20・U1〜U7）の測ってから決める残り**: B6（膜の細胞の種に人員不足が乗らない）・~~B7（生スコアと betterReport の順の食い違い）~~（影響小で現状維持）・B8（GLS がセルの違反だけ）・~~B17（修復の費用に禁止の並びが無い）~~（2026-12-25 に測って不採用）・U1（希望島の局所の条件に人員不足が無い・厳密な減少）・U4・U5（~~U6~~ は現状維持）。判定の一覧は history 3.727.132。

57. **[2026-12-22 登録・端末内 AI（3.727.157〜3.727.170）の残り]** 経緯は history 3.727.163・3.727.168・3.727.170。**言葉の入口（希望・ルール）の改善は終了**（2026-12-23 ユーザー決定、CLAUDE.md D11）＝下の「限界」「書き落とし」「無い機能」は記録で、直す予定は無い。残るのは実機確認・通信の権限・画像の取込。
   - **実機確認待ち**: ①言葉の入口＝実際の Gemini Nano の答えで、札の問いがどれだけ出るか（聞きすぎでないか）。曜日を日付に開いて渡した文（「毎週水曜は休み」→「3日、10日、17日、24日、31日は休み」）で全部の日を書くか。②画像の取込＝本物の勤務表の写真での記号と氏名の読み取りの精度（3.727.205 までに、本物の 6 枚のうち 5 枚で升目と字の形の組分けを手元で確かめた。手ぶれの 1 枚は読めない。文字の読み取りは仮想のスマホと自作の写真だけ）、所要時間、影のある写真の色の見分け、手書きの字、選ぶ画面の使い勝手。③確認の画面＝札が 10 枚近い問いの見え方。④できるだけ守る決まり（3.727.168）＝「できれば」「避けたい」「次まで○日空ける」を実機の AI がどの行に書くか（種類・日数は文で決めるので、行が 1 つも出ないときだけ困る）。
   - **利用者の判断待ち**: (a) 通信の権限。`genai-prompt` が連れてくる `INTERNET`・`ACCESS_NETWORK_STATE` を `tools:node="remove"` で外すか（ML Kit の利用統計が止まる。AI の動作に要るかは実機で確かめる）、説明に書いて残すか。(b) 「できるだけ守る」族への登録は 3.727.168 で対応。(c) 「夜勤の次の日は必ず休み」を、ほかの全シフトを入れない禁止の並びへ開いて入れるか＝推奨は「開かない」（シフトの数だけ行が増え、あとでシフトを足すと穴になる。今は「できるだけ守る決まりで入れる」か「入れない（必ず守る決まりにしたい）」を札で選ぶ）。(d) は 3.727.170 で対応（利用者の答え「回数の固定を優先で」）: 上限 0 の日の 1〜2 セルの救済も回数固定を守る。(e) は 3.727.169 で対応（「推奨で」）: 違反なしのセルの輪郭は紙色の地と比べる。
   - **希望の入口の限界**（安全な側＝聞くか案内する）: 来週・明日・中旬・下旬は日を決められず、日を聞く／「隔週水曜」「第2・第4土日」は開かずに聞く／「水曜は休み。来週は研修です」のように期間が別の話でも入れる日を聞く／「9日休みか10日夜勤」は 2 問、「夜勤は20日まで、水曜は休み」は 3 問／記号（●■）で日ごとに区切った 1 行の文・名簿に無いグループ名の文では、隣の人の話を余分に聞く／まとめた日の問いは「全部」か「1 日」だけ／「毎月8日は休み」は決まりの案内になる／「9日は日勤遅番どちらか」（「か」でつながない形）は遅番の札が出ない／（3.727.168 から）「1月10日に…説明会があるので12日は休み」のように、別の月の日を理由に言った文でも、どの月かを 1 問聞く／「前半は水曜、後半は木曜」は入れる日を聞く。
   - **希望の入口の限界**（黙って入る・抜けることがある。3.727.157 と同じ）: 「3日だけ休み」「3日休みたい」「夜勤3日お願いします」は日付（3 日）と読む／「3日から5日連続で休み」は 3 日から 5 日間、「2日から3日ほど休み」は 2 日と 3 日と読む／「9日から3〜4日休み」で AI が 3・4 と書くと 3 日・4 日に入る（9 とだけ書けば、3 日・4 日も入れるかを聞く）／「9日から3日の間（だけ・で・全部）休み」は 9 日に入れ、3 日も入れるかを聞く／「9日は法事で一日休み」「あと1日、10日に休みたい」は 1 日のことをよけいに聞く／「9日は3人とも休み」「残りの人は10日休み」のように名前の無い人たちは、札で 1 人しか選べない（人ごとに言えば入る）／AI が 1 行も書かないと、「9日は日勤のところ、休みをいただきたいです」「9日は夜勤と聞いていますが、お休みをください」は知らせも出ない／「山本さんは9日と10日夜勤。9日だけは佐藤さんで」（日を並べて言った人の日を、後ろで別の人にした形。範囲・曜日で言えば聞く）は 2 人とも入る／「水曜は休み、第3週は夜勤」（「ただし」の無い形）は第3週の全部の日を夜勤と読む／「10日夜勤、いや11日休み」（日とシフトを両方言い直す）は 2 行とも残る／「1日2日3日で2日休み」（区切りの無い並び）は 3 日とも入る／「31日は休みで、1日は夜勤」の 1 日は来月でなく今月の 1 日に入る／異体字だけ違う 2 人で AI が相手の字で書いた行／祝日・連休で AI が行を書かなければ聞けない／AI が 2 人の話を取り違えた行のうち、「12日の夜勤は佐藤さんで日勤は山本さん」（読点なし）の 2 人を逆に書いたもの／「佐藤さんが出張の9日から11日は、山本さんが夜勤に入ります」で AI が出張の人に書いた夜勤／日付とシフトの間や語の途中（「お（改行）休み」）で行を変えた文の、AI の人・シフトの取り違え。
   - **希望の書き落としを知らせられない形**（AI が一部だけ書くと、残りが出ない）: 曜日で始まる行を並べた文の前の行（「土曜は佐藤さん（改行）水曜は山本さんが休みです」の佐藤）／「日」を付けない数だけの行（「21（改行）22日休み」の 21）／わけの「研修」がグループの名前と同じ文の、後ろの休み／ほかの人の行があるときの矢印の変更（「佐藤さん 9日：日勤→夜勤。山本さん 11日休み」の佐藤）。
   - **ルールの入口の限界**: 回数の前に置いた打ち消し（「入れないのは5回以上」）は向きを確かめない／週あたりの回数を月に直した札は 4 倍の見積もり／「日を探す」は期間を 2 つ言っても 1 つ目だけ、「夜勤にできる日」（そのシフトに入れる日）は探せない／打ち消し・義務・上限の言い方は `AiMeaning` の表にある語だけ／AI が 1 行も書かないと知らせが出ない決まり（「佐藤さん以外は夜勤なし」、「夜勤と遅番はそれぞれ5回まで」、「3回から5回」の範囲、題にシフトを書いて下に人と回数を並べた一覧、「夜勤は2日まで」だけの文、「週に1回」の間隔）。並びの決まりは、AI が書かなくても文から札で聞く（3.727.168）／「今月は夜勤の次の日を休みに」は期間だけの話と見ず、どの日にも効く決まりで入れる（「今月だけ」なら聞く）／「佐藤さんは夜勤なし。夜勤は月4回まで」「…ほかの人は夜勤4回まで」は、佐藤さんの上限の札が「4 回」だけ（0 は数字の欄で打つ）／「夜勤の次の日は休みを挟んでから日勤に」「日勤より休みがいい」「今は3連続まで入っています。2連続までにして」は、1 枚目の札が言いたいことと違う（正しい札も並ぶ）／今ある回避の並びを「絶対に入れないで」と言い直しても、同じ並びがあるとして入らない（一覧の行で種類を変える）／連勤の上限のあとの「夜勤は8日まで」は日付とも日数とも決めずに聞かない／「日を探す」の「どちらでもいいので」「研修以外の全員」は、誰について探すかを確かめない／数と単位の間や語の途中で行を変えた文（「10（改行）日の間に」「5回から（改行）4回に」）は、1 行なら出る問いが出ずに入る（3.727.157 と同じ行が入る）／確かめが 3 つ続く文は札を 3 回押す。
   - **無い機能**: 休んだ人の代わりを探す流れ（日を聞くだけ）／「山本さんも同じで」（前の文を覚えていない）／月あたり「N 日以上」の期間／「前の日」を決める並び（「夜勤の前の日は休み」）・条件つきの並び（「2 日続いたら」）・6 日以上の続け方・期間や 1 人だけの並び（どれも行き先を案内する）／「日を探す」の曜日での絞り込み。
   - **画像の取込の保留**: 混雑（BUSY）で 3 回待っても駄目なら全員ぶん止める／~~色つきセルの担当外の検査が無い~~（済: 3.727.183 で確認の画面に出す）／行の途中のセルを 1 つ読み落とし、末尾にカンマが付いて個数が合った答えは「最後の日が空です」の ⚠ だけ（どのセルを落としたかは分からない）／年月の候補が同点（1 日の曜日と日数が同じ月）のときの選び方。

58. **[2026-12-23 登録・同日に終了] ~~3.727.160〜168 の机上検証で見つけた指摘の残り~~**（直した分は history 3.727.170・3.727.171）。残した下の点は直さない＝利用者「言葉の入口はこれ以上の改善終了する」（2026-12-23、CLAUDE.md D11）。
   - **言葉で希望を入れる（端末内 AI）**: ①日や人が別々の「どのシフトですか」「どの職員ですか」が 1 問にまとまり、どの札でも片方が違う（3.727.168 での後退）。②名簿に無い、姓か名だけ同じ別の人（「山本次郎さん」）の希望が、名簿の人に入る。③正解つきの文 3,645 件（AI の答えが崩れた形を含む）のうち、頼んだ日が黙って抜ける 52 件・黙って違う 1 件。
59. **[2026-12-23 登録] 残件の照合（main 3.727.170 のコード・履歴と突き合わせ）**。済んでいたもの・相手が無くなったものは各項に印を付けた。どの項にも載っていなかった残り:
   - **小さな直し（表示・記録だけ、勤務表は変わらない）**（4 つのうち 3 つは 3.727.183 で済み。残りは末尾の、CP-SAT の段ごとの時刻）: 仕上げの記録の「回数の固定で止めた手」の数が、短い試し走りのぶん少ない（`V6HotfixPasses.kt` の C1 共同・個人回数共同の `r2.copy`、#49）／人員不足の説明で「担当できる人数」と内訳の合計が合わないことがある（`V6PortAnalyzer.kt`、希望か固定で入っている上限 0 の人の数え方）／写真の色つきのマスで担当外のシフトを知らせない（`AiImage.kt`、#57）／CP-SAT の段ごとの時刻がログに無い（`docs/cpsat_relay.md` §6 P1）。
   - ~~**利用者の確認が要る整理**: 詳細設定の試験のスイッチ 3 つ（「頭打ちのあと一部を解き直す」「残りの違反に合わせて探し方を選ぶ」「禁止の並びの壁を 1 手探索で確かめる」）は測って効かなかったか、表示にしか効かない＝外してよいか。~~ → 3 つとも「既存機能に融合する」（利用者 2026-12-23）。3.727.172 で組み込んでスイッチを外した。
   - **端末の操作ログ 1 回で分かること**: 「組の解き直し」の行（解いた部分・採った数・秒）、重みの下限と採用した勤務表の差、［グループ内の回数をそろえる］の組み直しの秒、上限 0 の日の救済の秒。どれも端末の記録がまだ無い。
   - **研磨・探索の候補**: 1 日の組み直しで禁止の並びを先に避ける（B17、#56。Kotlin と C++ を同時に。**2026-12-25 に測って不採用**: 10 組で 4 勝 6 敗）／~~最終盤面に、3 人の組だけでなく日の窓×職員の区間もかける~~ → 3.727.172 で入れた（`docs/cpsat_formal.md`「最終盤面の解き直し」）／~~「仕上げ最適化」が探索の局所研磨だけで、後処理の研磨を通らない~~ → 3.727.172 で、先に「組の解き直し」にかけるようにした（［要調整を減らせるか試す］）／~~上限 0 の日の救済が効く盤面では、最後の段の時間（11〜17 秒）を救済のあとの磨き直しへ回す~~ → 3.727.172 で入れた（`docs/cpsat_formal.md`「上限 0 の日の救済」）／救済のあとの磨き直しに、まだ下がる余地がある（時間を回す前の形で、9 月の盤面 4 枚は、出来上がったあと［要調整を減らせるか試す］を 10 秒かけるとさらに 2〜7%、60 秒で 3〜13% 下がった）。同じ合計の秒数で、救済の答えを 2・3 通り取って良いほうを続ける形は採らない（9 月の盤面 8 枚×種 3、合計 34.5 秒: 2 通り 13 勝 11 敗・平均 −2.1%、3 通り 12 勝 12 敗・平均 −1.3%）。探索が早く終わって 80 秒使える回での 2 通りは未測定／探索が早く終わる回は、探索の最後の知らせから戻るまで 7〜16 秒かかる（通し確認 10 枚のうち早く終わった 4 枚）。作業者がそれぞれ自分の区切りを終えてから、止める合図を 5 秒ずつ確かめるため（`PortfolioSearch.confirmStop`）。1 人が確かめ終えたら全員が抜ける形は未測定。
   - **CP-SAT の C++ を動かす検査が無い**: 最後の段・救済・併走は、CI ではコンパイルするだけで動かさない（最後の採否は Kotlin の番兵が見る）。手で動かす道具は `tools/native/cpsat_*.cpp`（OR-Tools をホストで組む。3.727.172 の測定では GitHub のランナーで組んだ）。
   - ~~**Windows 版（-MAGI_PC）へ写すもの**: 3.727.160・165・167・168・170・171 の Kotlin の変更（CP-SAT と画面固有のものを除く）~~ → 2026-12-23 に写した（同じリポジトリの `windows/README.md`「レビュー対応の記録」。3.727.172 の分も続けて写した）。
   - **決まりの入口**: 読み違える言い方の残り 5 つ（history 3.727.170「残した点」）＝#58 と同じく終了（直さない）。
60. **[2026-12-27 登録] 3.727.173〜188 の端末での確認**（手順は `docs/ux_test_checklist.md` の 17〜22）。どれもコードは main に入っていて、端末の記録がまだ無い: 4 つのタブと今月の流れ・勤務表の新しい見た目（1 週間が収まるか、淡い色で見分けられるか）・集計欄・3 回つくって選ぶ作成の時間と熱・写真の色つきのマス・休の上限の試算の所要・高速化（3.727.186・187）の体感。
