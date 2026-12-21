package com.magi.app.ui

import com.magi.app.ai.OnDeviceAi
import kotlinx.coroutines.flow.update

/**
 * 端末内の生成 AI（AICore の Gemini Nano）で文から希望・ルールを読み取る／ログを要約する（3.727.141）。
 * 読み取りは [AiInput] が照合・検査し、登録は確認画面で選んだものだけを既存の経路（希望・制約の追加）で入れる。
 */
data class AiRead<T>(val parsed: AiInput.Parsed<T>?, val error: String?)

private fun notReadyMessage(s: OnDeviceAi.State): String? = when (s) {
    OnDeviceAi.State.AVAILABLE -> null
    OnDeviceAi.State.UNAVAILABLE -> AI_UNAVAILABLE
    else -> AI_PREPARING
}

/** 生成の失敗をログに残して画面の文を返す（どの失敗かが端末のログで分かるように）。 */
private fun MagiViewModel.aiFailure(r: OnDeviceAi.Result): String = when (r) {
    is OnDeviceAi.Result.Failed -> {
        logOp("W", "AI の生成に失敗: コード ${r.code}・待ち ${r.retryAfterMs ?: "-"}ms・${r.detail}")
        AiInput.failMessage(r.code, r.retryAfterMs)
    }
    is OnDeviceAi.Result.NoAnswer -> { logOp("W", "AI の答えが無い（終わり方 ${r.finishReason}）"); AI_NO_ANSWER }
    is OnDeviceAi.Result.Ok -> AI_FAILED
}

private suspend fun MagiViewModel.aiRun(prompt: String): Pair<String?, String?> {
    notReadyMessage(OnDeviceAi.ensureReady())?.let { return null to it }
    val r = OnDeviceAi.generate(prompt)
    val out = (r as? OnDeviceAi.Result.Ok)?.text ?: return null to aiFailure(r)
    logOp("I", "AI 読み取り: ${out.lines().count { it.isNotBlank() }}行")
    return out to null
}

suspend fun MagiViewModel.aiReadWishes(text: String): AiRead<AiInput.WishDraft> {
    val st = state ?: return AiRead(null, AI_FAILED)
    val (out, err) = aiRun(AiInput.wishPrompt(st, text))
    return if (out == null) AiRead(null, err) else AiRead(AiInput.parseWishes(st, out, AiInput.Heard(st, text)), null)
}

suspend fun MagiViewModel.aiReadRules(text: String): AiRead<AiInput.RuleDraft> {
    val st = state ?: return AiRead(null, AI_FAILED)
    val (out, err) = aiRun(AiInput.rulePrompt(st, text))
    return if (out == null) AiRead(null, err) else AiRead(AiInput.parseRules(st, out, AiInput.Heard(st, text)), null)
}

/**
 * 勤務表の画像を職員 1 名ずつ読む（3.727.157）。1 回の答えを 1 行に収めて、端末の上限（入力＋出力で約 4,000 トークン）で切れないようにする。
 * 生成が失敗したら、そこまでに読めた行と理由を返す。
 */
suspend fun MagiViewModel.aiReadImage(image: android.graphics.Bitmap, onProgress: (Int, Int) -> Unit): Pair<AiImage.Read?, String?> {
    val st = state ?: return null to AI_FAILED
    notReadyMessage(OnDeviceAi.ensureReady())?.let { return null to it }
    val rows = ArrayList<AiImage.Row>(); val bad = ArrayList<Pair<Int, String>>()
    var absent = 0; var error: String? = null
    val month = (OnDeviceAi.generate(AiImage.monthPrompt(), image = image) as? OnDeviceAi.Result.Ok)?.let { AiImage.parseMonth(st, it.text) }
    for (i in st.staff.indices) {
        onProgress(i, st.staff.size)
        val r = OnDeviceAi.generate(AiImage.rowPrompt(st, i), image = image)
        if (r !is OnDeviceAi.Result.Ok) { error = aiFailure(r); break }
        when (val row = AiImage.parseRow(st, i, r.text)) {
            is AiImage.RowRead.Ok -> rows += row.row
            AiImage.RowRead.Absent -> absent++
            is AiImage.RowRead.Bad -> { bad += i to row.reason; logOp("W", "AI 画像: ${st.staff[i].name} は取り込まない（${row.reason}）: ${r.text.trim().take(120)}") }
        }
    }
    logOp("I", "AI 画像の読み取り: ${rows.size}/${st.staff.size}名・行なし ${absent}名・取り込まない ${bad.size}名・年月 ${month ?: "不明"}")
    return (if (rows.isEmpty() && bad.isEmpty() && error != null) null else AiImage.Read(rows, bad, absent, month)) to error
}

/** 画像から読んだ行を入れる: 希望（[withWishes]）は言葉の希望と同じ経路、勤務表は CSV（重ね合わせ）と同じ経路＝同じ確認を通る。 */
fun MagiViewModel.applyAiImage(read: AiImage.Read, withWishes: Boolean) {
    val st = state ?: return
    if (read.rows.isEmpty() || runBlockedByInFlight("画像の取込")) return
    if (withWishes) AiImage.wishes(read.rows).takeIf { it.isNotEmpty() }?.let { applyAiWishes(it) }
    importCsv(AiImage.csv(st, read.rows))
}

/** 言葉の質問を「日を探す」の条件に読む（3.727.145）。読めない欄は [AiInput.Rejected.ask] で聞き返す（3.727.147）。 */
suspend fun MagiViewModel.aiReadQuery(text: String): AiRead<AiInput.DayQuery> {
    val st = state ?: return AiRead(null, AI_FAILED)
    val (out, err) = aiRun(AiInput.queryPrompt(st, text))
    return if (out == null) AiRead(null, err) else AiRead(AiInput.parseQuery(st, out, AiInput.Heard(st, text)), null)
}

/** 条件 [q] で、指定の人たちを指定シフト以外にできる日を探して文で返す（読むだけ）。探すのは [com.magi.app.v6.DayFinder]。 */
suspend fun MagiViewModel.aiFindDays(q: AiInput.DayQuery): String {
    val st = state ?: return AI_FAILED
    val sched = currentSchedule?.map { it.copyOf() }?.toTypedArray() ?: Array(st.schedule.size) { st.schedule[it].toIntArray() }
    val results = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.magi.app.v6.DayFinder.find(st, sched, q.staff, q.days, q.exclude) }
    logOp("I", "AI で日を探す: ${AiInput.describe(st, q)}")
    return "条件: ${AiInput.describe(st, q)}\n" + AiInput.describeDays(st, q, results)
}

/** 人が見落としやすい点（3.727.149、分析タブ）: 今の勤務表から計算する。AI は使わない。 */
fun MagiViewModel.oversightFindings(): List<com.magi.app.v6.OversightCheck.Finding> {
    val st = state ?: return emptyList()
    val sched = currentSchedule?.map { it.copyOf() }?.toTypedArray() ?: Array(st.schedule.size) { st.schedule[it].toIntArray() }
    return com.magi.app.v6.OversightCheck.find(st, sched)
}

/** 分析タブの思考誘導（3.727.150）: 見落としやすい点の文と、次の一手の候補（MAGI の順）。 */
data class AiGuideView(val oversight: List<String>, val steps: List<AiInput.NextStep>)

fun MagiViewModel.guideView(): AiGuideView {
    val found = oversightFindings()
    val st = state
    return AiGuideView(st?.let { AiInput.oversightLines(it, found) }.orEmpty(), AiInput.nextSteps(_ui.value, st, found))
}

/** AI が選んだ次の一手（[AiGuideView.steps] の番号）と理由・助言。 */
data class AiGuide(val pick: Int, val text: String, val dropped: Int)

/**
 * AI に次の一手を選ばせる（3.727.150）: 分析の結論・見落としやすい点・ログの結果の行を事実として渡し、候補から 1 つ選ばせる。
 * 理由・助言は事実と候補に無い数・人を含む文を除く（3.727.148 の照合）。番号が読めなければ失敗＝画面は MAGI の順のまま。
 */
suspend fun MagiViewModel.aiGuide(view: AiGuideView): Pair<AiGuide?, String?> {
    val ui = _ui.value
    val facts = AiInput.analysisFacts(ui, exportLogs().orEmpty(), view.oversight).takeIf { it.isNotBlank() } ?: return null to "分析する内容がありません"
    if (view.steps.isEmpty()) return null to "分析する内容がありません"
    notReadyMessage(OnDeviceAi.ensureReady())?.let { return null to it }
    val r = OnDeviceAi.generate(AiInput.guidePrompt(facts, view.steps), temperature = 0.2f)
    if (r !is OnDeviceAi.Result.Ok) return null to aiFailure(r)
    val out = r.text.trim().takeIf { it.isNotEmpty() } ?: return null to AI_FAILED
    val (pick, said) = AiInput.parseGuide(out, view.steps.size) ?: return null to AI_UNGROUNDED
    val known = facts + view.steps.joinToString("\n") { "${it.label} ${it.why}" }
    val (text, dropped) = AiInput.groundedSummary(said, known, ui.staffNames) ?: ("" to 0)
    logOp("I", "AI 次の一手: ${view.steps[pick].label}" + if (dropped > 0) "（事実に無い数・人を含む ${dropped}文を除いた）" else "")
    return AiGuide(pick, text, dropped) to null
}

/** 確認画面で選んだ希望をまとめて入れる（元に戻す 1 回）。拡張希望の指定日は入れない。 */
fun MagiViewModel.applyAiWishes(items: List<AiInput.WishDraft>) {
    val st = state ?: return
    val m = st.wishes.toMutableMap()
    var blocked = 0
    for (w in items) {
        if (w.staff !in st.staff.indices || w.day !in 0 until st.dayCount || w.shift !in st.shifts.indices) continue
        if (com.magi.app.v6.ExtWishRules.wishBlockedBy(st, w.staff, w.day) != null) { blocked++; continue }
        m["${w.staff},${w.day}"] = w.shift
    }
    if (m == st.wishes) {
        _ui.update { it.copy(messageIsError = blocked > 0, message = if (blocked > 0) "拡張希望の指定日なので入れられませんでした（${blocked}件）" else "希望はすでに入っています（変更なし）") }
        return
    }
    logOp("I", "AI で希望を登録: ${items.size - blocked}件" + if (blocked > 0) "（拡張希望の指定日 ${blocked}件は入れない）" else "")
    applyStructure(st.copy(wishes = m), notice = "AI で読み取った希望を ${items.size - blocked}件入れました" + if (blocked > 0) "（拡張希望の指定日の ${blocked}件は入れていません）" else "")
}

/** 確認画面で選んだルールを既存の追加の経路で入れる（重複の検査・操作ログはそれぞれの経路のまま）。 */
fun MagiViewModel.applyAiRules(items: List<AiInput.RuleDraft>) {
    for (r in items) when (r) {
        is AiInput.RuleDraft.Forbidden -> addCons3("cons3n", r.kigou)
        is AiInput.RuleDraft.Period -> addCons1(r.days.toString(), r.kigou, r.min.toString())
        is AiInput.RuleDraft.StaffRange -> setStaffRange(r.staff, r.shift, r.lo, r.hi)   // 書かなかった側は読み取りのときに今の値で埋めてある
        is AiInput.RuleDraft.FreeDay -> state?.groups?.getOrNull(r.group)?.let { addConsFreeDay(it.kigou, r.kigou, r.period, r.min.toString()) }
        is AiInput.RuleDraft.AllHands -> state?.groups?.getOrNull(r.group)?.let { addConsAllHands(it.kigou, r.kigou, r.period, r.days.toString()) }
    }
}
