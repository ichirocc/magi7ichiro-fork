package com.magi.app.ui

import com.magi.app.v6.ConstraintMus
import com.magi.app.v6.CoverageShortfall
import com.magi.app.v6.CoverageVerdict
import com.magi.app.v6.HardCauses

/**
 * [UX監査 中4] 診断の原因に対応する設定の着地先（値で持つ）。null＝原因が分からない＝条件タブの先頭（従来どおり）。
 * 3.644.0: 「つくる前の確認」のセルを持たない行からも使う＝必要人数のシフト（月次条件）と回数のマス（③ 職員×シフト）と
 * ボタンの文言の上書きを足した（UX-02: 推奨に出した対象を遷移先へ引き継ぐ）。
 */
internal data class EditLanding(
    val scope: Int, val section: String?, val wishStaff: Int? = null,
    val needShift: Int? = null, val countCell: Pair<Int, Int>? = null, val label: String? = null,
    /** 診断が指した日（希望の職員・必要人数のシフトと一緒に渡し、カレンダーでその日を選んだ状態で着地する。3.646.0 L01）。 */
    val day: Int? = null,
)

internal fun landingFor(s: CoverageShortfall): EditLanding = when {
    s.wishPinned.isNotEmpty() -> EditLanding(scope = 0, section = null, wishStaff = s.wishPinned.first(), day = s.dayIndex)   // 希望で固定された本人（月次条件）
    s.verdict == CoverageVerdict.INFEASIBLE -> EditLanding(scope = 2, section = "yr_ws1")                  // 担当・必要人数（①）
    s.blockedNow && s.forbidCount > 0 -> EditLanding(scope = 2, section = "yr_cons")                       // 移すと禁止の並び（⑤）
    else -> EditLanding(scope = 0, section = null, needShift = s.shiftIndex, day = s.dayIndex)              // 原因が特定できない不足＝その日のそのシフトの必要人数（旧 null＝条件タブを開くだけ）
}

/**
 * 条件タブへ着地したあと「元の確認へ戻る」ための呼出元（3.646.0 L03）。[label] は見出し、[origin] は戻り先、[cell] はセルから来たとき。
 * [problem] は着地の理由の 1 文（3.707.0、帯の 1 行目）。画面の状態＝保存しない。利用者が自分でタブを替えたら消える。
 */
internal data class EditReturn(val label: String, val origin: Int, val cell: Pair<Int, Int>? = null, val problem: String? = null) {
    companion object {
        const val PRE_RUN = 0     // つくる前の確認（今のデータで作り直して出す）
        const val GUIDED = 1      // なおし方（人員不足の案内）
        const val ANALYSIS = 2    // 今月タブの一覧
        const val CELL = 3        // 勤務表のセルのシート
    }
}

internal fun editReturnLine(r: EditReturn): String = "「${r.label}」から来ました。直したら元の確認へ戻れます。"
/** [3.707.0 3a-6] 固定の帯の行（2 行まで）。理由があれば先に言い、2 行目は戻り先だけ。 */
internal fun editReturnLines(r: EditReturn): List<String> =
    r.problem?.let { listOf(it, "直したら「${r.label}」へ戻れます。") } ?: listOf(editReturnLine(r))
internal const val EDIT_RETURN_BUTTON = "元の確認へ戻る"

internal fun landingButtonLabel(l: EditLanding?): String = when {
    l?.label != null -> l.label
    l?.wishStaff != null -> "希望を見直す"
    l?.needShift != null -> "必要人数を見直す"
    l?.section == "yr_count" -> "回数の下限・上限を見直す"
    l?.section == "yr_cons" -> "禁止の並びを見直す"
    l?.section == "yr_ws1" -> "担当を見直す"
    else -> "データを見直す"
}

/** [3.714.0] 人員不足の詳しい画面の文字ボタン: その日の希望（希望で固定した人がいればその人）と、担当（年間マスター①）。 */
internal const val SHORTAGE_WISH_BUTTON = "希望を見る"
internal const val SHORTAGE_SKILL_BUTTON = "担当を編集"
internal fun shortageWishLanding(s: CoverageShortfall): EditLanding =
    EditLanding(scope = 0, section = null, wishStaff = s.wishPinned.firstOrNull(), day = s.dayIndex)
internal fun shortageSkillLanding(): EditLanding = EditLanding(scope = 2, section = "yr_ws1")

/**
 * 「必須違反の原因」の 1 件を直す所。手動固定だけは設定でなく勤務表のそのセルで外す＝null。
 * 「担当外・拡張希望の禁止」の原因は人だけを指すので、拡張希望に当たる日 [extWishDay]（[extWishDayOf]）があればその日の希望へ、無ければ担当（①）へ。
 */
internal fun landingForHardCause(c: HardCauses.Cause, extWishDay: Int?): EditLanding? = when (c.kind) {
    HardCauses.Kind.WISH -> EditLanding(scope = 0, section = null, wishStaff = c.staff, day = c.day)
    HardCauses.Kind.NEED, HardCauses.Kind.DAY_CAP -> EditLanding(scope = 0, section = null, needShift = c.shift, day = c.day)
    HardCauses.Kind.FORBIDDEN_SEQ -> EditLanding(scope = 2, section = "yr_cons")
    HardCauses.Kind.OUTSIDE ->
        if (extWishDay != null) EditLanding(scope = 0, section = null, wishStaff = c.staff, day = extWishDay) else EditLanding(scope = 2, section = "yr_ws1")
    HardCauses.Kind.PIN -> null
}

/** 勤務表 [schedule] のその人の行で、拡張希望（この日はこのシフト以外）に当たるシフトが置かれた最初の日。 */
internal fun extWishDayOf(staff: Int, schedule: List<List<Int>>, extBanned: Map<String, Set<Int>>): Int? =
    schedule.getOrNull(staff)?.let { row -> row.indices.firstOrNull { j -> row[j] in extBanned[VioKey.cell(staff, j)].orEmpty() } }

/** 札の 1 件の読み上げに添える行き先。 */
internal fun hardCauseActionLabel(l: EditLanding?): String = if (l == null) "勤務表のセルを開く" else landingButtonLabel(l)

internal const val LANDING_ZERO_CAP = "入れない指定を見直す"
internal const val LANDING_WINDOW = "期間の制約を見直す"

/**
 * 証明つきの矛盾（コア）のうち希望を含まないものの着地先。上限0が原因とされた行は上限0のマスへ、
 * そうでなければ必要人数（月次条件）→ 回数のマス → 期間の制約の順。どれも無ければ null（行は文だけ）。
 */
internal fun landingForProofCore(core: List<ConstraintMus.Item>, zeroCap: Boolean): EditLanding? {
    val zero = core.firstNotNullOfOrNull { (it as? ConstraintMus.RangeCap)?.takeIf { c -> c.hi == 0 } }
    if (zeroCap && zero != null) return EditLanding(2, "yr_count", countCell = zero.staff to zero.shift, label = LANDING_ZERO_CAP)
    core.firstNotNullOfOrNull { it as? ConstraintMus.DayNeed }?.let { return EditLanding(0, null, needShift = it.shift, day = it.day) }
    core.firstNotNullOfOrNull { it as? ConstraintMus.RangeCap }?.let { return EditLanding(2, "yr_count", countCell = it.staff to it.shift) }
    core.firstNotNullOfOrNull { it as? ConstraintMus.RangeFloor }?.let { return EditLanding(2, "yr_count", countCell = it.staff to it.shift) }
    if (core.any { it is ConstraintMus.WindowRule }) return EditLanding(2, "yr_cons", label = LANDING_WINDOW)
    return null
}

/**
 * [3.650.0/外部レビュー] 条件タブの入力途中の選択（希望の職員と日／必要人数のシフトと日）。タブを離れても残す（3.646.0 U02）が、
 * 対象が変わったら持ち越さない。職員・シフトは位置 [index] と名前（記号）[key] で持ち、並び替えのあとは名前で引き直す。
 * 名前が今の一覧に無い・同じ名前が複数あって名簿 [roster] も変わったときは先頭へ戻して日を消す。期間 [period] が変われば日を消す。
 */
data class EditPick(val index: Int = 0, val key: String? = null, val days: Set<Int> = emptySet(), val period: String = "", val roster: Int = 0)

internal fun editPeriod(startDate: String, days: Int): String = "$startDate/$days"

/** 今の一覧 [keys] と期間で選択を引き直す（描画はいつもこの値を使う）。 */
internal fun resolvePick(pick: EditPick, keys: List<String>, period: String): EditPick {
    if (keys.isEmpty()) return EditPick(period = period)
    val roster = keys.hashCode()
    val key = pick.key
    val idx = when {
        key == null -> pick.index.coerceIn(0, keys.size - 1)
        keys.count { it == key } > 1 -> pick.index.takeIf { pick.roster == roster && keys.getOrNull(it) == key } ?: -1
        keys.getOrNull(pick.index) == key -> pick.index
        else -> keys.indexOf(key)
    }
    if (idx < 0) return EditPick(0, keys[0], emptySet(), period, roster)
    return EditPick(idx, keys[idx], if (pick.period == period) pick.days else emptySet(), period, roster)
}

/** 位置 [index] を選んだ（日の選択は呼び出し側が [pickDays] で決める）。 */
internal fun pickAt(pick: EditPick, keys: List<String>, period: String, index: Int): EditPick =
    resolvePick(pick, keys, period).copy(index = index, key = keys.getOrNull(index))

internal fun pickDays(pick: EditPick, keys: List<String>, period: String, days: Set<Int>): EditPick =
    resolvePick(pick, keys, period).copy(days = days)
