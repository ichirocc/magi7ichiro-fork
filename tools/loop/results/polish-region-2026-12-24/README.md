# 最後の研磨（`polishBoard`）の組み直し方の測定（2026-12-24、どちらも不採用）

条件: 付属の実データ 6 件×探索の種 3（21〜23）＝盤面 18 枚。盤面は製品の最適化 90 秒（優先順位方式、C++ と CP-SAT あり、最後の段は切る。4 コアで 2 本同時）の結果。
`tools/native/cpsat_cohort_greedy.cpp` を 4 ワーカー・1 本ずつ実行（1 部分 3 秒まで、窓 50%）。重みは小さいほど良い。必須の件数は全部の組で同じ。

- `runs.csv`: 1 行 1 実行。`trial`＝`size`（範囲の大きさを自動、60 秒）／`order60`（成績で選ぶ、60 秒）／`order20of60`（最初の 20 秒だけ成績で選ぶ、60 秒）／`order14`（成績で選ぶ、持ち時間 14 秒）。
  `order60` の「今の版」は、full_coverage 以外は `size` の「今の版」と同じ実行（`runs.csv` には 1 度だけ載せた）。
- full_coverage の `size` は `freeDay`・`allHands` の重みを優先順位方式の 200 にしていない（道具 `setPriority` の漏れ。両腕とも同じ条件）。ほかの trial は直した版。
- `adaptive_size.patch`・`pick_by_gain.patch`: 測った変更（製品には入れていない）。後者は環境変数 `A_BANDIT=1` で有効。`A_CONT` は測っていない。`order60` は「最初の 20 秒」の条件が入る前の版。
