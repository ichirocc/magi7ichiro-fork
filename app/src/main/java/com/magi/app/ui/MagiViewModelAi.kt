package com.magi.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.magi.app.ai.OnDeviceAi
import com.magi.app.ai.PhotoText
import com.magi.app.model.MagiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/**
 * 端末内の生成 AI（AICore の Gemini Nano）で文から希望・ルールを読み取る／ログを要約する（3.727.141）／勤務表の画像を読む（3.727.157）。
 * 読み取りは [AiInput]・[AiImage] が照合・検査し、登録は確認画面で選んだものだけを既存の経路（希望・制約の追加、勤務表 CSV の取込）で入れる。
 */
data class AiRead<T>(val parsed: AiInput.Parsed<T>?, val error: String?)

private fun notReadyMessage(s: OnDeviceAi.State): String? = when (s) {
    OnDeviceAi.State.AVAILABLE -> null
    OnDeviceAi.State.UNAVAILABLE -> AI_UNAVAILABLE
    else -> AI_PREPARING
}

/** 生成の失敗をログに残して画面の文を返す（どの失敗かが端末のログで分かるように）。[image]＝画像の読み取り（文を短くする案内を出さない）。 */
private fun MagiViewModel.aiFailure(r: OnDeviceAi.Result, image: Boolean = false): String = when (r) {
    is OnDeviceAi.Result.Failed -> {
        logOp("W", "AI の生成に失敗: コード ${r.code}・待ち ${r.retryAfterMs ?: "-"}ms・${r.detail}")
        AiInput.failMessage(r.code, r.retryAfterMs, image)
    }
    is OnDeviceAi.Result.NoAnswer -> { logOp("W", "AI の答えが無い（終わり方 ${r.finishReason}）"); if (image) AI_IMAGE_STOPPED else AI_NO_ANSWER }
    is OnDeviceAi.Result.Ok -> AI_FAILED
}

private suspend fun MagiViewModel.aiRun(prompt: String): Pair<String?, String?> {
    notReadyMessage(OnDeviceAi.ensureReady())?.let { return null to it }
    val r = OnDeviceAi.generate(prompt)
    val out = (r as? OnDeviceAi.Result.Ok)?.text ?: return null to aiFailure(r)
    logOp("I", "AI 読み取り: ${out.lines().count { it.isNotBlank() }}行")
    return out to null
}

/** 文を読む処理 [work] に想定外の例外が出ても、アプリを落とさずに null を返す（文の形は数えきれない）。ログは例外の種類と場所だけで、文の中身は残さない。 */
private fun <R> MagiViewModel.aiGuard(work: () -> R): R? = runCatching(work).getOrElse { e ->
    logOp("W", "AI の読み取りで例外: ${e.javaClass.simpleName}（${e.stackTrace.firstOrNull { it.className.startsWith("com.magi") } ?: "場所不明"}）")
    null
}

/** 文を AI に渡し、答えの行を文に照らす。文を読む処理は、人と日が多い文では数百ミリ秒かかるので、画面のスレッドでは行わない。 */
private suspend fun <T> MagiViewModel.aiReadText(prompt: () -> String, parse: (String) -> AiInput.Parsed<T>): AiRead<T> {
    val asked = withContext(Dispatchers.Default) { aiGuard(prompt) } ?: return AiRead(null, AI_FAILED)
    val (out, err) = aiRun(asked)
    if (out == null) return AiRead(null, err)
    val parsed = withContext(Dispatchers.Default) { aiGuard { parse(out) } }
    return AiRead(parsed, if (parsed == null) AI_FAILED else null)
}

/** 聞き返しの答えを入れた行を、読み取った文 [text] に照らし直す（[aiReadText] と同じく画面のスレッドの外で。3.727.168）。文の下ごしらえは、同じ文に答える間は使い回す（[MagiViewModel.aiHeard]）。 */
private suspend fun <T> MagiViewModel.aiReread(text: String, parse: (MagiState, AiInput.Heard) -> AiInput.Parsed<T>): AiInput.Parsed<T>? {
    val st = state ?: return null
    return withContext(Dispatchers.Default) {
        aiGuard {
            val known = aiHeard?.takeIf { it.first === st && it.second == text }
            parse(st, (known ?: Triple(st, text, AiInput.Heard(st, text, check = false, today = LocalDate.now())).also { aiHeard = it }).third)
        }
    }
}
suspend fun MagiViewModel.aiRereadWishes(line: String, text: String): AiInput.Parsed<AiInput.WishDraft>? = aiReread(text) { st, h -> AiInput.parseWishes(st, line, h) }
suspend fun MagiViewModel.aiRereadRules(line: String, text: String): AiInput.Parsed<AiInput.RuleDraft>? = aiReread(text) { st, h -> AiInput.parseRules(st, line, h) }
suspend fun MagiViewModel.aiRereadQuery(line: String, text: String): AiInput.Parsed<AiInput.DayQuery>? = aiReread(text) { st, h -> AiInput.parseQuery(st, line, h) }

suspend fun MagiViewModel.aiReadWishes(text: String): AiRead<AiInput.WishDraft> {
    val st = state ?: return AiRead(null, AI_FAILED)
    return aiReadText({ AiInput.wishPrompt(st, text) }) { AiInput.parseWishes(st, it, AiInput.Heard(st, text, today = LocalDate.now())) }
}

suspend fun MagiViewModel.aiReadRules(text: String): AiRead<AiInput.RuleDraft> {
    val st = state ?: return AiRead(null, AI_FAILED)
    return aiReadText({ AiInput.rulePrompt(st, text) }) { AiInput.parseRules(st, it, AiInput.Heard(st, text)) }
}

/** 画像を開く（大きさは [aiImageTargetSize]、[longMax] を渡せば長辺だけをそれ以下に）。開けなければ理由（例外）を返す。 */
private suspend fun loadBitmap(context: Context, uri: Uri, longMax: Int? = null): Pair<Bitmap?, Throwable?> = withContext(Dispatchers.IO) {
    try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (w, h) = if (longMax != null) aiImageTargetSize(info.size.width, info.size.height, shortEdge = Int.MAX_VALUE, longMax = longMax)
                else aiImageTargetSize(info.size.width, info.size.height)
            if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
        } to null
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { null to e }
}

/** 選んだ画像 [uri] を読み始める。仕事と結果は [MagiViewModel.aiImage] が持つ＝画面を回しても続き、結果も残る（3.727.168）。やめるのは [closeAiImage]。 */
fun MagiViewModel.startAiImage(uri: Uri) {
    closeAiImage()
    aiImage.value = AiImage.Session(AiImage.progressText(AiImage.PREPARING, 0))
    aiImageJob = viewModelScope.launch {
        val (bitmap, failure) = loadBitmap(getApplication(), uri)
        if (bitmap == null) {
            logOp("W", "AI 画像: 画像を開けない（${failure?.javaClass?.simpleName}）")
            aiImage.value = AiImage.Session(null, error = AI_IMAGE_LOAD_FAILED)
            return@launch
        }
        val onProgress = { done: Int, total: Int -> aiImage.update { it?.copy(progress = AiImage.progressText(done, total)) } }
        val st = state
        val stop = if (st == null) AI_FAILED else AiImage.periodProblem(st)
        if (st == null || stop != null) { aiImage.value = AiImage.Session(null, error = stop); return@launch }
        readPhoto(bitmap, uri, st, onProgress)?.let { aiImage.value = it; return@launch }
        val (read, error) = aiReadImage(bitmap, st, onProgress)
        aiImage.value = AiImage.Session(null, read, error ?: AI_IMAGE_NOTHING.takeIf { read != null && read.rows.isEmpty() && read.bad.isEmpty() })
    }
}

/** 画像の札を閉じる（読んでいる途中なら読み取りも取り消す）。 */
fun MagiViewModel.closeAiImage() {
    aiImageJob?.cancel()
    aiImageJob = null
    aiImage.value = null
}

/** 写真のマスから読めたもの（AI は使わない）: [month]＝写真に書かれた年月、[turn]＝正しい向きにするために右へ回した 90 度の数。 */
private class PhotoTable(val photo: PhotoRead.Photo, val month: YearMonth?, val turn: Int)

/** 写真の罫線から升目を出し、氏名と記号を文字の読み取り（[PhotoText]）と字の形（[PhotoRead]）で決める。罫線が無い・部品が使えないときは null。 */
private suspend fun MagiViewModel.photoTable(uri: Uri, st: MagiState, skip: Set<Int>): PhotoTable? = try {
    photoTableOrThrow(uri, st, skip)
} catch (e: CancellationException) { throw e } catch (e: Throwable) {
    logOp("W", "写真のマスの読み取りを飛ばした（${e.javaClass.simpleName}）")
    null
}

/** 横向き・逆さの写真も読めるように、職員の氏名が見つかる向きを探す（そのまま、左右の横向き、逆さの順）。 */
private suspend fun MagiViewModel.photoTableOrThrow(uri: Uri, st: MagiState, skip: Set<Int>): PhotoTable? {
    val (photo, _) = loadBitmap(getApplication(), uri, longMax = PhotoGrid.FLAT_MAX)
    photo ?: return null
    val px = IntArray(photo.width * photo.height).also { photo.getPixels(it, 0, photo.width, 0, 0, photo.width, photo.height) }
    val picture = PhotoGrid.Picture(px, photo.width, photo.height)
    photo.recycle()
    return listOf(0, 1, 3, 2).firstNotNullOfOrNull { turn -> uprightTable(picture, turn, st, skip) }
}

private suspend fun MagiViewModel.uprightTable(picture: PhotoGrid.Picture, turn: Int, st: MagiState, skip: Set<Int>): PhotoTable? {
    suspend fun <T> work(block: () -> T): T? = withContext(Dispatchers.Default) { aiGuard(block) }
    val grid = work { PhotoGrid.find(PhotoGrid.turn(picture, turn)) } ?: return null
    // 今のデータの日数の表が無ければ、短い月の表として探す
    val (days, fitted) = work { (st.dayCount downTo minOf(28, st.dayCount)).firstNotNullOfOrNull { d -> PhotoGrid.fitAll(grid.blocks, d).takeIf { b -> b.any { it != null } }?.let { d to it } } } ?: return null
    suspend fun words(sheets: () -> List<PhotoCells.Sheet>): List<Map<Triple<Int, Int, Int>, String>> = work(sheets).orEmpty().map { PhotoRead.words(it, PhotoText.chars(it.pic)) }
    val seen = words { PhotoCells.names(grid, fitted) }
    if (seen.all { it.isEmpty() }) return null
    val (blocks, names) = PhotoRead.tables(fitted, seen)
    val heads = words { PhotoCells.heads(grid, blocks) }
    val plan = work { PhotoRead.plan(grid, blocks, days, st.staff.map { it.name }, skip, names, heads) } ?: return null
    val title = work { PhotoCells.title(grid, blocks) }?.let { PhotoText.lines(it) }.orEmpty()
    val samples = words { plan.sheets() }
    return work { PhotoTable(plan.read(samples, st.shifts.map { it.kigou }), PhotoRead.month(blocks, days, PhotoRead.titleLines(title), heads), turn) }
}

private fun turned(image: Bitmap, quarters: Int): Bitmap =
    if (quarters == 0) image else Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(90f * quarters) }, true)

/** 画像の年月を AI に聞く。 */
private suspend fun MagiViewModel.aiMonth(st: MagiState, image: Bitmap): AiImage.MonthRead {
    val answer = OnDeviceAi.generate(AiImage.monthPrompt(), image = image)
    return if (answer is OnDeviceAi.Result.Ok) AiImage.readMonth(st, answer.text) else { aiFailure(answer, image = true); AiImage.MonthRead(null, null) }
}

/**
 * 写真のマスから読む（[photoTable]）。字を読めなかった記号だけを、そのマスのある職員の行を AI に聞いて推定する（[PhotoMerge.guessed]）。
 * AI が使えなければ、読めなかったままにする（確認の画面で選べる）。職員の行が 1 つも見つからなければ null＝呼び出し側が AI だけで読む。
 */
private suspend fun MagiViewModel.readPhoto(image: Bitmap, uri: Uri, st: MagiState, onProgress: (Int, Int) -> Unit): AiImage.Session? {
    onProgress(AiImage.CELLS, st.staff.size)
    val table = photoTable(uri, st, AiImage.sameNamed(st)) ?: return null
    val asks = PhotoMerge.rowsForAi(table.photo)
    var month = AiImage.MonthRead(table.month, table.month); val answers = HashMap<Int, AiImage.Row>()
    if (asks.isNotEmpty() || month.month == null) {
        onProgress(AiImage.PREPARING, asks.size)
        if (notReadyMessage(OnDeviceAi.ensureReady()) == null) {
            val upright = turned(image, table.turn); var silent = 0
            if (month.month == null) { onProgress(AiImage.READING_MONTH, asks.size); month = aiMonth(st, upright) }
            for ((n, l) in asks.withIndex()) {
                onProgress(n, asks.size)
                val r = OnDeviceAi.generate(AiImage.rowPrompt(st, table.photo.lines[l].staff, table.photo.days), image = upright)
                if (r is OnDeviceAi.Result.Ok) { silent = 0; (AiImage.parseRow(st, table.photo.lines[l].staff, r.text, table.photo.days) as? AiImage.RowRead.Ok)?.let { answers[l] = it.row } }
                else { aiFailure(r, image = true); if (++silent >= AI_IMAGE_SILENT_STOP) break }
            }
        }
    }
    val photo = PhotoMerge.guessed(table.photo, answers)
    logOp("I", "画像の読み取り: 写真のマスから ${photo.lines.size}行（職員に当たった ${photo.lines.count { it.staff >= 0 }}行）・記号 ${photo.marks.size}種（そのまま決まった ${photo.marks.count { it.sure }}・推定 ${photo.marks.count { !it.sure && it.shift >= 0 }}・決められない ${photo.marks.count { it.shift < 0 }}）・AI に聞いた ${asks.size}行・向き ${table.turn * 90}度・年月 ${month.month ?: "不明"}（表記 ${month.written ?: "なし"}）・日数 ${photo.days}")
    return AiImage.Session(null, photo = photo, month = month)
}

/**
 * 勤務表の画像を AI だけで読む（3.727.157）。写真のマスから職員の行が 1 つも読めなかったとき（[readPhoto]）に使う。職員 1 名ずつ聞き、
 * AI の 1 回の答えは 1 行に収めて、端末の上限（入力＋出力で約 4,000 トークン）で切れないようにする。
 * 答えなし・方針検査は 1 人だけならその職員を飛ばして続け、[AI_IMAGE_SILENT_STOP] 人続いたら聞くのを止める。同じ名前の職員は読まない。
 */
private suspend fun MagiViewModel.aiReadImage(image: Bitmap, st: MagiState, onProgress: (Int, Int) -> Unit): Pair<AiImage.Read?, String?> {
    val sameNamed = AiImage.sameNamed(st)
    onProgress(AiImage.PREPARING, st.staff.size)
    // 写真のマスからも読めなかった後なので、AI が無いことより撮り直しを伝える
    notReadyMessage(OnDeviceAi.ensureReady())?.let { logOp("W", "AI 画像: $it"); return null to AI_IMAGE_NOTHING }
    val rows = ArrayList<AiImage.Row>(); val bad = ArrayList<Pair<Int, String>>(); val absent = ArrayList<Int>()
    onProgress(AiImage.READING_MONTH, st.staff.size)
    val month = aiMonth(st, image)
    val days = AiImage.askDays(st, month.month)
    var stopped: String? = null; var silent = 0
    for (i in st.staff.indices) {
        onProgress(i, st.staff.size)
        if (i in sameNamed) { bad += i to AI_IMAGE_SAME_NAME; continue }
        if (stopped != null) continue
        val r = OnDeviceAi.generate(AiImage.rowPrompt(st, i, days), image = image)
        if (r !is OnDeviceAi.Result.Ok) {
            val reason = aiFailure(r, image = true)
            val onlyThisStaff = r is OnDeviceAi.Result.NoAnswer || (r is OnDeviceAi.Result.Failed && AiInput.failsThisInputOnly(r.code))
            // 止めるときも、聞いて答えが無かったこの職員は「取り込まない」に入れる（入れないと、読む前に止まった人数に数えられる）
            if (onlyThisStaff) bad += i to AI_IMAGE_NO_ANSWER
            if (!onlyThisStaff || ++silent >= AI_IMAGE_SILENT_STOP) stopped = reason
            continue
        }
        silent = 0
        when (val row = AiImage.parseRow(st, i, r.text, days)) {
            is AiImage.RowRead.Ok -> rows += row.row
            is AiImage.RowRead.Bad -> { bad += i to row.reason; logOp("W", "AI 画像: ${st.staff[i].name} は取り込まない（${row.reason}）: ${r.text.trim().take(120)}") }
            AiImage.RowRead.Absent -> absent += i
        }
    }
    logOp("I", "画像の読み取り: AI だけで ${rows.size}/${st.staff.size}名・行なし ${absent.size}名・取り込まない ${bad.size}名・年月 ${month.month ?: "不明"}（表記 ${month.written ?: "なし"}）・読む日数 $days")
    // 止まった理由は、読めていない職員が残ったときだけ出す
    val error = stopped.takeIf { rows.size + bad.size + absent.size < st.staff.size }
    return (if (rows.isEmpty() && bad.isEmpty() && error != null) null else AiImage.Read(rows, bad, absent, month.month, month.written)) to error
}

/** 選んだとおりに重ねたときの、読めた量・変わるもの・取り込めない理由。 */
internal fun MagiViewModel.photoSummary(now: AiImage.Session): AiImage.PhotoSummary? =
    state?.let { st -> currentSchedule?.let { AiImage.photoSummary(st, it, now) } }

/** 確認の画面での選択を変える（画面を回しても残るよう、読み取りの今に持つ）。 */
fun MagiViewModel.chooseAiImage(choice: PhotoMerge.Choice) = aiImage.update { it?.copy(choice = choice) }

/** 写真から読めた勤務表を、選んだとおりに入れる。職員・グループ・記号の追加も、勤務表・希望と同じ確認・同じ元に戻すの段に入る。 */
fun MagiViewModel.applyPhoto(photo: PhotoRead.Photo, choice: PhotoMerge.Choice) {
    if (runBlockedByInFlight(importWord(true))) return
    val st = state ?: return
    val sched = currentSchedule ?: return
    val m = PhotoMerge.merge(st, sched, photo, choice)
    if (m.problem != null) return
    aiImage.update { it?.copy(asking = true, error = null) }
    val base = m.base?.state ?: st; val board = m.base?.schedule ?: sched
    runCsvImport(st, sched, image = ImageImport(AiImage.wishes(m.rows).associate { "${it.staff},${it.day}" to it.shift }, m.base, m.changes)) { parseCsv(base, board, AiImage.csv(base, m.rows)) }
}

/** AI だけで読んだ行を入れる: 勤務表は CSV（重ね合わせ）と同じ経路＝同じ確認を通る。希望（[withWishes]）はその確認で［取り込む］を押したときに勤務表と同じ段で入る（先に入れると、確認でやめても希望だけが残る）。 */
fun MagiViewModel.applyAiImage(read: AiImage.Read, withWishes: Boolean) {
    if (read.rows.isEmpty() || runBlockedByInFlight(importWord(true))) return
    val st = state ?: return
    val sched = currentSchedule ?: return
    val wishes = if (withWishes) AiImage.wishes(read.rows).associate { "${it.staff},${it.day}" to it.shift } else emptyMap()
    runCsvImport(st, sched, image = ImageImport(wishes)) { parseCsv(st, sched, AiImage.csv(st, read.rows)) }
}

/** 言葉の質問を「日を探す」の条件に読む（3.727.145）。読めない欄は [AiInput.Rejected.ask] で聞き返す（3.727.147）。 */
suspend fun MagiViewModel.aiReadQuery(text: String): AiRead<AiInput.DayQuery> {
    val st = state ?: return AiRead(null, AI_FAILED)
    return aiReadText({ AiInput.queryPrompt(st, text) }) { AiInput.parseQuery(st, it, AiInput.Heard(st, text)) }
}

/** 条件 [q] で、指定の人たちを指定シフト以外にできる日を探して文で返す（読むだけ）。探すのは [com.magi.app.v6.DayFinder]。 */
suspend fun MagiViewModel.aiFindDays(q: AiInput.DayQuery): String {
    val st = state ?: return AI_FAILED
    val sched = currentSchedule?.map { it.copyOf() }?.toTypedArray() ?: Array(st.schedule.size) { st.schedule[it].toIntArray() }
    val results = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.magi.app.v6.DayFinder.find(st, sched, q.staff, q.days, q.exclude) }
    logOp("I", "AI で日を探す: ${AiInput.describe(st, q)}")
    return "条件: ${AiInput.describe(st, q)}\n" + AiInput.describeDays(st, q, results)
}

/** 人が見落としやすい点（3.727.149、今月タブ）: 今の勤務表から計算する。AI は使わない。 */
fun MagiViewModel.oversightFindings(): List<com.magi.app.v6.OversightCheck.Finding> {
    val st = state ?: return emptyList()
    val sched = currentSchedule?.map { it.copyOf() }?.toTypedArray() ?: Array(st.schedule.size) { st.schedule[it].toIntArray() }
    return com.magi.app.v6.OversightCheck.find(st, sched)
}

/** 今月タブの思考誘導（3.727.150）: 見落としやすい点の文と、次の一手の候補（MAGI の順）。 */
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

/** 確認画面で選んだ希望をまとめて入れる（元に戻す 1 回）。何件入れたか・置き換えたか・入れなかった理由を知らせる（[AiInput.applyWishes]）。 */
fun MagiViewModel.applyAiWishes(items: List<AiInput.WishDraft>) {
    val st = state ?: return
    val a = AiInput.applyWishes(st, items)
    if (a.added + a.replaced == 0) { _ui.update { it.copy(messageIsError = a.blocked > 0, message = a.notice()) }; return }
    applyStructure(a.state, notice = a.notice())
    if (state === a.state) logOp("I", a.notice())   // 実行中で入らなかったときは、ログに「入れました」と残さない
}

/** 確認画面で選んだルールをまとめて入れる（元に戻す 1 回）。同じ行の検査は手で足すときと同じ見方（[AiInput.applyRules]）。 */
fun MagiViewModel.applyAiRules(items: List<AiInput.RuleDraft>) {
    val st = state ?: return
    val a = AiInput.applyRules(st, items)
    if (a.added == 0) { _ui.update { it.copy(messageIsError = a.conflicts > 0, message = a.notice()) }; return }
    if (applyRuleSet(a.state, constraints = a.seq + a.head > 0, structure = a.count > 0, notice = a.notice())) a.log.forEach { logOp("I", it) }
}
