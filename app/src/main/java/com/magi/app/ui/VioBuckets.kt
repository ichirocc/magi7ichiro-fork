package com.magi.app.ui

import com.magi.app.v6.IssueKind

/**
 * [E7] 違反 種別フィルタの分類表（勤務表タブ全面で共有・コース6分類）。
 *
 * 主軸=制約種別。**場所を持つ族**を作成者の語彙で6バケツに束ね、勤務表タブの全面（グリッドセル/日ヘッダ/
 * Tally職員・日/カレンダー）を1つの共有フィルタで絞る。複数トグル・初期全ON（見たくないノイズを引き算）。
 * 件数付きチップで「まずどの種類を潰すか」の種別トリアージを兼ねる。
 * **表示のみ・スコアリング不変**（どの違反が存在するかは不変、表示するかだけを制御）。
 *
 * [3.382.0] `MagiScheduleViews.kt` から**この分類だけ**を切り出した（Compose に一切依存しないため）。
 * 目的は下の不変条件を**ユニットテストで固定できるようにする**こと＝以前は UI ファイルにあり
 * ホストでも CI の JVM テストでも安全に触れなかった。ロジックは1文字も変えていない。
 */
internal data class VioBucket(val key: String, val label: String, val families: Set<String>)

internal val vioBuckets: List<VioBucket> = listOf(
    VioBucket("need", "人員", setOf("covU", "covO")),
    VioBucket("pref", "希望", setOf("pref", "extWish")),
    VioBucket("seq", "並び", setOf("c3", "c3n", "c3m", "c3mn", "c3w")),
    VioBucket("count", "回数", com.magi.app.v6.ConstraintCatalog.countKeys),
    VioBucket("group", "グループルール", setOf("groupViol", "c41", "c42", "c41s", "c42s")),
    VioBucket("window", "期間の制約", setOf("c1")),
    VioBucket("gap", "シフトの間隔", setOf("gap")),
    VioBucket("freeDay", "指定シフト以外の日", setOf("freeDay")),
    VioBucket("allHands", "全員がそろう日", setOf("allHands")),
)

/**
 * バケツに入れない族＝**セル/日の場所マップを持たない**ため絞り込みの対象にできないもの。
 *
 * 公平(fair)は「群×シフトの平均からの偏り」、曜日(weekly)は「職員×シフトの曜日偏り」で、どちらも
 * 特定のセルに紐づかない（3.149.0 で内訳パネル用の `distLocations` は持たせたが、グリッドには出さない）。
 *
 * **ここと `vioBuckets` の和が `MirrorKeys.all` と一致していなければならない**。族を追加して
 * どちらにも入れ忘れると `bucketOfFamily` が null を返し、E7 フィルタで**常に表示**へ静かに落ちる
 * （例外も警告も出ない）。`VioBucketsTest` がこの一致を両方向で固定する。
 */
internal val vioBucketlessFamilies: Set<String> = com.magi.app.v6.ConstraintCatalog.distKeys

/** vio-class（"vio-covU"/"vio-aptLow" 等）→ 族キー。aptLow/aptHigh は apt に畳む。 */
internal fun familyOfVioClass(cls: String): String =
    when (val f = cls.removePrefix("vio-")) { "aptLow", "aptHigh" -> "apt"; "high0" -> "high"; "covO0" -> "covO"; "c410" -> "c41"; "c41s0" -> "c41s"; "apt0" -> "apt"; else -> f }

/** 族キー → バケツキー（対象外＝null）。 */
internal fun bucketOfFamily(fam: String): String? = vioBuckets.firstOrNull { fam in it.families }?.key

/** この違反クラスが現在のフィルタ(enabled=表示中バケツ集合)で表示されるか。バケツ対象外の族は常に表示。 */
internal fun vioVisible(cls: String?, enabled: Set<String>): Boolean {
    if (cls == null) return false
    val b = bucketOfFamily(familyOfVioClass(cls)) ?: return true
    return b in enabled
}

internal val allVioBucketKeys: Set<String> = vioBuckets.map { it.key }.toSet()

/** [UI-S2] いつも並べる 3 つ（人員・希望・回数）。ほかは「その他 ▸」の中。 */
internal val commonVioBucketKeys: Set<String> = setOf("need", "pref", "count")

/** 並べる札。「その他」を開いていれば全部、閉じていれば 3 つ＋外している札（絞り込みの状態を隠さない）。 */
internal fun visibleVioBuckets(moreOpen: Boolean, enabled: Set<String>): List<VioBucket> =
    vioBuckets.filter { moreOpen || it.key in commonVioBucketKeys || it.key !in enabled }

internal const val VIO_BUCKETS_MORE = "その他"
internal const val VIO_FILTER_LABEL = "絞り込み"

// [UX監査#4] 設定の見直し（ホーム・分析タブ）の誘導を年間マスターの節（CollapsibleSectionのstateKey）まで
//   着地させるための対応表。希望は月次条件にあるので null（呼出側が月次条件を開く）。
internal fun yearSectionForIssueKind(kind: IssueKind?): String? = when (kind) {
    IssueKind.RANGE -> "yr_count"
    IssueKind.CONSTRAINT -> "yr_cons"
    IssueKind.DEMAND, IssueKind.WISH, null -> null   // 必要人数・希望は月次条件（旧: 必要人数が④のグループの人数へ行っていた）
}
