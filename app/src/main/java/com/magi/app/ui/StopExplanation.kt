package com.magi.app.ui

import com.magi.app.v6.V6FinalPort

/** 次の一手の種類（ホームの結果カードは既存のボタンへ対応づける）。 */
internal enum class StopNext { NONE, MORE_TIME, REVIEW_STAFFING, REVIEW_WISHES, FIND_FIX, RELAX_PIN }

/** 停滞で早く終えた理由と次の一手の一文（3.643.0、`docs/stall_escape.md` §12）。内部名を出さない。純関数＝ホストでテストする。 */
internal data class StopExplanation(val line: String, val next: StopNext)

internal fun stopExplanationOf(s: V6FinalPort.StopSummary, breakdown: Map<String, Int> = emptyMap()): StopExplanation? {
    val hard = hardText(breakdown, s.remainingHard.toLong())
    // 使った時間は後処理まで含めた全体、無改善の秒数は探索の終了時点の値（どちらの時点かを文で言う）。
    val used = "使った時間 ${s.usedSec} 秒・組む時間 ${s.budgetSec} 秒"
    // 必須 0 なら早く終えた理由は言わない（結果カードの見出しで足りる）。
    if (s.remainingHard == 0) return null
    // 回数固定を優先して残した必須は、種別の説明より先に言う（床・壁・証明の文は「もう減らせない」と読める）。合計は人員不足の人数も 1 件ずつ数える。
    s.pinHold?.let { h ->
        val lead = if (s.kind == V6FinalPort.StopKind.DEADLINE) "組む時間（${s.budgetSec} 秒）いっぱい探しました" else "${s.usedSec} 秒で終えました"
        val pins = h.pins.joinToString("、") { "${it.name}を ${it.needed}回（固定は ${it.fixed}回）" }
        return StopExplanation("$lead。残る必須違反 ${hard}は、${pins}にできれば、上限 0 の日に置いて" +
            (if (h.hardIf == 0) "なくせます" else "減らせます（合計 ${s.remainingHard}→${h.hardIf}）") +
            "。回数の固定を優先したので、そのままにしています。ゆるめるときは、今月タブの「くわしい診断」から。", StopNext.RELAX_PIN)
    }
    return when (s.kind) {
        V6FinalPort.StopKind.DEADLINE ->
            StopExplanation("組む時間（${s.budgetSec} 秒）いっぱい探しました（最後の改善から ${s.stalledSec} 秒）。残る必須違反は ${hard}です。",
                // 組む時間がすでに上限なら「延ばす」は勧めない。
                if (s.budgetSec < com.magi.app.v6.MAX_OPTIMIZE_SEC) StopNext.MORE_TIME else StopNext.FIND_FIX)
        V6FinalPort.StopKind.PLATEAU_FLOOR ->
            StopExplanation("${s.usedSec} 秒で終えました。残る必須違反 ${hard}は担当できる職員が足りない人員不足です。担当条件か職員を見直してください。", StopNext.REVIEW_STAFFING)
        V6FinalPort.StopKind.WISH_FLOOR ->
            StopExplanation("${s.usedSec} 秒で終えました。残る必須違反 ${hard}は同時に満たせない希望によるものです。希望の調整が必要です。", StopNext.REVIEW_WISHES)
        V6FinalPort.StopKind.HARD_FLOOR_PROVEN ->
            // 証明したのは「上限 0 の日に置かない」範囲の最少。最終段がその日に置いて減らしたら、残った件数の証明ではない（残りをもう減らせないとは言わない）。
            //   証明の件数は人員不足の人数も 1 件ずつ数えた合計＝比べる残りも同じ数え方で言い、単位ごとの内訳は括弧で添える。
            if (s.provenHard != null && s.remainingHard < s.provenHard)
                StopExplanation("${s.usedSec} 秒で終えました。上限 0 の日に置かない範囲では必須違反 ${s.provenHard} 件が最少と証明できたので、上限 0 の日に置いて ${s.remainingHard} 件まで減らしました${if (hard == "${s.remainingHard}件") "" else "（残りは ${hard}）"}。希望か、上限 0 の日の見直しが必要です。", StopNext.REVIEW_WISHES)
            else StopExplanation("${s.usedSec} 秒で終えました。残る必須違反 ${hard}は" +
                (if (s.capDays) "、上限 0 の日に置かない範囲ではこれ以上減らせないと証明済みで、上限 0 の日に置いても減らせませんでした"
                else "これ以上減らせないと証明済みです") + "（希望・必要人数・担当の組み合わせで同時に満たせない）。希望の調整が必要です。", StopNext.REVIEW_WISHES)
        V6FinalPort.StopKind.C3N_WALL_CERTIFIED ->
            StopExplanation("${s.usedSec} 秒で終えました。残る必須違反 ${hard}は希望で固定された禁止の並びです。希望の調整が必要です。", StopNext.REVIEW_WISHES)
        V6FinalPort.StopKind.C3N_WALL_EMPIRICAL ->
            StopExplanation("${s.usedSec} 秒で終えました。残る必須違反 ${hard}は禁止の並びです。1 マスの変更・玉突き・隣接日の調整では解消できませんでした。", StopNext.FIND_FIX)
        V6FinalPort.StopKind.NORMAL_STALL ->
            StopExplanation("${s.stalledSec} 秒間、改善が見られなかったため、組むのを早めに終えました（$used）。必須違反 ${hard}が残っています。", StopNext.FIND_FIX)
    }
}

/** 次の一手は直す場所（タブと節）から言う＝カードの文はボタンでないので、行き先を文で示す。 */
internal fun stopNextLabel(n: StopNext): String? = when (n) {
    StopNext.NONE -> null
    StopNext.MORE_TIME -> "設定タブの「組む時間を変える」で組む時間を延ばし、再作成する"
    StopNext.REVIEW_STAFFING -> "条件タブの「年間マスター」①で、担当できる職員を確認する"
    StopNext.REVIEW_WISHES -> "条件タブの「月次条件」で希望を見直す"
    StopNext.FIND_FIX -> "今月タブの「残っている問題」で直し方を探す"
    StopNext.RELAX_PIN -> "今月タブの「くわしい診断」で回数の固定をゆるめる"
}

/** 「止めていた回数固定」の並び: 必須違反を残している固定（[V6FinalPort.StopSummary.pinHold]）を先に、あとは止めた試行の多い順のまま。 */
internal fun orderedPinTargets(targets: List<PinTargetView>, s: V6FinalPort.StopSummary?): List<PinTargetView> =
    if (s?.pinHold == null) targets else targets.sortedByDescending { pinNeedOf(it, s) != null }

/** その行の 1 文。必須違反を残している固定は、何回にできれば減るかを言う。 */
internal fun pinTargetText(t: PinTargetView, s: V6FinalPort.StopSummary?): String = "${t.staffName} ${t.shiftKigou}：${t.pinnedCount}回に固定（" +
    (pinNeedOf(t, s)?.let { "必須違反が残っている理由です。${it.needed}回にできれば減らせます" } ?: "${t.attempts}回の試行を止めました") + "）"

private fun pinNeedOf(t: PinTargetView, s: V6FinalPort.StopSummary?) = s?.pinHold?.pins?.firstOrNull { it.staff == t.staff && it.shift == t.shift }

/**
 * 採用した勤務表の根拠の一行（3.727.72、CP-SAT の S5）。必須の件数が証明済みの最少と同じなら「これ以上減らせない」（上限 0 の日があれば「その日に置かない範囲では最少」）、重みのギャップがあれば
 * 「最良との差は多くても X%」。下限は fair を実際の値以下の近似で数える＝ギャップは実際より大きく出る（「多くても」）。言えることが無ければ null。
 */
internal fun boundLineOf(b: V6FinalPort.BoundSummary?, hard: Int): String? {
    if (b == null) return null
    val parts = ArrayList<String>(2)
    if (b.hardProven && b.hardBound == hard.toLong()) parts += if (hard == 0) "必須違反なし"
        else if (b.capDays) "必須違反 $hard 件は、上限 0 の日に置かない範囲では最少と証明済み" else "必須違反 $hard 件はこれ以上減らせないと証明済み"
    b.gap?.let { g -> parts += if (g <= 0.01) "最良との差は 1% 以下" else "最良との差は多くても ${String.format(java.util.Locale.ROOT, "%.1f", g * 100)}%" }
    return if (parts.isEmpty()) null else "根拠: " + parts.joinToString("・")
}
