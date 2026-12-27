package com.magi.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

internal const val AI_WISH_BUTTON = "言葉で希望を入れる（端末内 AI）"
internal const val AI_WISH_HINT = "例: 佐藤さん 12/3 と 12/10 は休み希望、山本さんは 24日 Dﾃ"
internal const val AI_RULE_BUTTON = "言葉でルールを入れる（端末内 AI）"
internal const val AI_RULE_HINT = "例: Dﾃ の翌日に Aｱ は入れない。できれば Dﾃ の翌日は休み。Dﾃ は次まで5日以上空ける。7日の中に休みを2回以上。佐藤さんの Dﾃ は月2〜4回。第3週は新人グループの全員に有・休・Dﾃ以外を1日以上"
internal const val AI_VOICE_BUTTON = "声で入れる"
internal const val AI_VOICE_UNAVAILABLE = "この端末では音声入力を使えません"
internal const val AI_HEARD = "聞き取った文"
internal const val AI_EDIT = "直す"
internal const val AI_EDIT_WHICH = "どこを直しますか？"
internal const val AI_NEAR = "文に出てきた候補"
internal const val AI_OTHERS = "ほか"
internal const val AI_ASK_BUTTON = "言葉で日を探す（端末内 AI）"
internal const val AI_ASK_HINT = "例: 第三週で柳グループの職員が 有・休・Dﾃ 以外にできる日"
internal const val AI_ASK_NOTE = "端末内の AI が質問を条件に直し、MAGI が勤務表を調べて答えます（勤務表は変えません）。週は月曜始まりで、1 日を含む週が第 1 週です"
internal const val AI_WISH_NOTHING = "希望として読み取れる内容がありませんでした。「山本さんは 24日 休み」のように、誰が・何日に・どのシフトかを入れてください"
internal const val AI_RULE_NOTHING = "ルールとして読み取れる内容がありませんでした。例のような言い方（入れない並び・続けたい並び・シフトの間隔・期間の回数・個人の回数・グループの日数）で入れてください"
/** 聞き返しの問いを答えずに終える押し所。直している行の問いでは元の行が残るので、語を変える。 */
internal const val AI_DROP = "この行は捨てる"
internal const val AI_DROP_EDIT = "直すのをやめる（元の行のまま）"
internal fun aiPendingHint(editing: Boolean) = "確かめたいことが残っています。答えるか［${if (editing) AI_DROP_EDIT else AI_DROP}］を押すと登録できます"
internal const val AI_VOICE_ANSWER = "声で答える"
internal fun aiVoiceUnclear(said: String) = "「${said.take(40)}」では決められませんでした。もう一度話すか、下から選んでください"
internal const val AI_VOICE_FAILED = "聞き取れませんでした。もう一度話すか、文字で入れてください"
internal const val AI_NONE_PICKED = "登録する行にチェックを付けてください"
internal const val AI_NOT_TAKEN = "登録しないもの"
internal const val AI_NOTE = "端末内の AI（Gemini Nano）が読み取ります。登録の前に必ず確かめてください。初めて使うときは AI の準備に時間がかかることがあります（途中でやめられます）"

/**
 * 文を端末内の AI で読み取り、確認してから登録する共通の画面（3.727.141）。[read] が返した候補を選んで [apply] する。
 * 読み取れなかった行のうち聞き返せるものは 1 問ずつ聞き、答えを入れた行を [reparse] へ通し直す（3.727.147）。
 * 聞き返せない行・捨てた行・この入口で入らない話の案内は理由つきで下に出す（AI の出力は信用しない＝登録されるのは照合を通った行だけ）。
 * 読み取った行は［直す］で欄を選び、聞き返しと同じ札・数で手で直せる（[edits]、3.727.154）。
 * 入れても変わらない行・担当外の行は最初のチェックを外しておき（[preselect]）、問いが残っている間は登録を押せない（答え忘れた行が黙って消えない）。
 * 答えの照らし直し（[reparse]）は長い文では秒単位でかかるので画面のスレッドの外で行い、その間は札・［読み取る］・登録を止める（続けて押すと、まだ見ていない次の問いが消えた。3.727.168）。
 * 書いた・話した文は画面を回しても残す（声の入力の画面から戻る間に回しても消えない）。
 * 文か読み取った行があるまま閉じようとしたら、ほかの入力の画面と同じ破棄の確認を挟む。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> AiTextInputRow(
    button: String, hint: String, enabled: Boolean, asRow: Boolean = false,
    read: suspend (String) -> AiRead<T>, reparse: suspend (String, String) -> AiInput.Parsed<T>?, describe: (T) -> String, apply: (List<T>) -> Unit,
    vocabulary: () -> List<String>, answers: VoiceAnswers,
    edits: (T) -> List<AiInput.Edit> = { emptyList() },
    preselect: (T) -> Boolean = { true },
    nothingRead: String = "読み取れる内容がありませんでした",
) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (asRow) MagiGroupRow(button, enabled = enabled) { open = true }
    else MagiOutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(button) }
    if (!open) return
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var read0 by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }   // 読み取りに渡した文（聞き返しの間に欄を書き換えても、照らすのはこの文）
    val items = remember { mutableStateListOf<T>() }
    val picked = remember { mutableStateListOf<Boolean>() }
    val pending = remember { mutableStateListOf<AiInput.Rejected>() }
    val dropped = remember { mutableStateListOf<AiInput.Rejected>() }
    // 手で直している行（3.727.154）: 問い → 元の行。答えが通ったら元の行と置き換え、「決まりにしない」を選んだら元の行も外し、直すのをやめたら元の行を残す
    val replacing = remember { mutableStateMapOf<AiInput.Rejected, T>() }
    var editing by remember { mutableStateOf(-1) }
    fun take(p: AiInput.Parsed<T>, front: Boolean) {
        p.items.forEach { items += it; picked += preselect(it) }
        val (ask, no) = p.rejected.partition { it.ask != null }
        if (front) pending.addAll(0, ask) else pending.addAll(ask)
        dropped += no
    }
    val cs = MaterialTheme.colorScheme
    val listen = rememberVoiceInput(vocabulary, onText = { said -> text = (if (text.isBlank()) said else "$text $said").take(AiInput.MAX_INPUT_CHARS) }, onError = { error = it })
    var confirmDiscard by remember { mutableStateOf(false) }
    val requestClose: () -> Unit = { if (text.isNotBlank() || items.isNotEmpty() || pending.isNotEmpty()) confirmDiscard = true else open = false }
    MagiAlertDialog(
        onDismissRequest = requestClose,   // 読み取り中でも閉じられる（閉じると読み取りは取り消される）
        title = { Text(button) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AI_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedTextField(value = text, onValueChange = { text = it.take(AiInput.MAX_INPUT_CHARS) }, enabled = !busy,
                    placeholder = { Text(hint) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                MagiOutlinedButton(onClick = listen, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(AI_VOICE_BUTTON) }
                MagiOutlinedButton(
                    onClick = {
                        busy = true; error = null; read0 = false; heard = text
                        items.clear(); picked.clear(); pending.clear(); dropped.clear()
                        scope.launch {
                            val r = read(text)
                            error = r.error
                            r.parsed?.let { take(it, front = false); read0 = true }
                            if (r.parsed != null && r.parsed.items.isEmpty() && r.parsed.rejected.isEmpty()) error = nothingRead
                            busy = false
                        }
                    },
                    enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text(if (busy) "読み取り中…" else "読み取る")
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                pending.firstOrNull()?.let { r ->
                    AiFollowUp(r, left = pending.size, heard = heard, enabled = !busy, answers = answers, drop = if (r in replacing) AI_DROP_EDIT else AI_DROP,
                        onAnswer = { v -> if (!busy) {
                            busy = true
                            scope.launch {
                                val p = reparse(AiInput.fill(r, v), heard)
                                pending.remove(r)
                                if (p == null) { error = AI_FAILED; if (r !in replacing) dropped += r }   // 答えた行を黙って消さない
                                replacing.remove(r)?.let { old ->
                                    // 通れば元の行と置き換え、登録しない札（案内）なら元の行も外し、まだ問いが続くなら次の問いへ引き継ぐ。同じ中身の行が 2 つあっても、直した行そのものを外す
                                    if (AiInput.dropsOld(p, v)) items.indexOfFirst { it === old }.takeIf { it >= 0 }?.let { items.removeAt(it); picked.removeAt(it) }
                                    else p?.rejected?.firstOrNull { it.ask != null }?.let { replacing[it] = old }
                                }
                                p?.let { take(it, front = true) }
                                busy = false
                            }
                        } },
                        onDrop = { if (!busy && pending.remove(r) && replacing.remove(r) == null) dropped += r })
                }
                if (read0) {
                    items.forEachIndexed { n, item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value = picked.getOrElse(n) { false }, role = Role.Checkbox, onValueChange = { picked[n] = it }),
                        ) {
                            Checkbox(checked = picked.getOrElse(n) { false }, onCheckedChange = null)
                            Text(describe(item), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            val fields = edits(item)
                            // 問いに答えている間は直せない（同じ行を 2 か所続けて直すと、直す前の行から 2 行できる）
                            if (fields.isNotEmpty()) TextButton(onClick = { editing = if (editing == n) -1 else n }, enabled = pending.isEmpty(), modifier = Modifier.heightIn(min = 48.dp)) { Text(AI_EDIT) }
                        }
                        if (editing == n) {
                            Text(AI_EDIT_WHICH, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                edits(item).forEach { e ->
                                    MagiFilterChip(selected = false, modifier = Modifier.heightIn(min = 48.dp), label = { Text(e.label) },
                                        onClick = { editing = -1; replacing[e.r] = item; pending.add(0, e.r) })
                                }
                            }
                        }
                    }
                    if (dropped.isNotEmpty()) {
                        Text(AI_NOT_TAKEN, style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
                        dropped.forEach { Text("${it.line} — ${it.reason}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                    }
                    if (items.isNotEmpty() && !busy) {
                        if (pending.isNotEmpty()) DisabledReason(aiPendingHint(pending[0] in replacing)) else if (picked.none { it }) DisabledReason(AI_NONE_PICKED)
                    }
                }
            }
        },
        confirmButton = {
            val chosen = items.filterIndexed { n, _ -> picked.getOrElse(n) { false } }
            TextButton(onClick = { apply(chosen); open = false }, enabled = !busy && chosen.isNotEmpty() && pending.isEmpty()) { Text("選んだ ${chosen.size}件を登録") }
        },
        dismissButton = { TextButton(onClick = requestClose) { Text("やめる") } },
    )
    if (confirmDiscard) DiscardConfirmDialog(onDiscard = { confirmDiscard = false; open = false }, onContinue = { confirmDiscard = false })
}

/** 声の答えを問いの札・数へ当てる処理（[AiAnswer]）。[words]＝聞き取りで優先する語。 */
internal class VoiceAnswers(val words: (AiInput.Ask) -> List<String>, val hear: (AiInput.Ask, String) -> List<String>?)

/**
 * 聞き返しの 1 問（3.727.147）: 読めなかった理由と問い、札（1 つ／複数）か数の欄、答えずに終える［[drop]］。AI は呼び直さない。
 * 思考誘導（3.727.151）: 聞き取った文をそのまま見せ、文に近い札を「文に出てきた候補」として先に、残りを「ほか」に分ける。数の問いは文に出た数を札に。
 * ［声で答える］は押したときだけ聞き取り、1 つに決まらなければ選ばずに言い直してもらう（3.727.189）。複数を選ぶ問いは札を選ぶところまで＝決めるのは下のボタン。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiFollowUp(r: AiInput.Rejected, left: Int, heard: String, enabled: Boolean, answers: VoiceAnswers, onAnswer: (String) -> Unit, onDrop: () -> Unit, drop: String = AI_DROP) {
    val ask = r.ask ?: return
    val cs = MaterialTheme.colorScheme
    @Composable fun chips(options: List<AiInput.Option>, selected: (AiInput.Option) -> Boolean, onClick: (AiInput.Option) -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> MagiFilterChip(selected = selected(o), onClick = { onClick(o) }, enabled = enabled, label = { Text(o.label) }, modifier = Modifier.heightIn(min = 48.dp)) }
        }
    Surface(color = cs.secondaryContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (left > 1) "確かめたいことがあります（あと $left 件）" else "確かめたいことがあります",
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            if (heard.isNotBlank()) Text("$AI_HEARD「${heard.trim().take(80)}${if (heard.trim().length > 80) "…" else ""}」", style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer)
            Text("${r.reason}（読み取り: ${r.line.replace("|", "｜")}）", style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer)
            Text(ask.question, style = MaterialTheme.typography.bodyMedium)
            // 問いが変わったら入力を空に戻す（同じ欄でも別の行なら別の問い）
            var number by remember(r) { mutableStateOf("") }
            val multi = remember(r) { mutableStateListOf<String>() }
            var unclear by remember(r) { mutableStateOf<String?>(null) }
            val listen = rememberVoiceInput({ answers.words(ask) }, onError = { unclear = it }, onText = { said ->
                val v = answers.hear(ask, said)
                unclear = if (v == null) aiVoiceUnclear(said) else null
                if (v != null) { if (ask.type == AiInput.AskType.MULTI) { multi.clear(); multi.addAll(v) } else onAnswer(v.single()) }
            })
            MagiOutlinedButton(onClick = listen, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(AI_VOICE_ANSWER) }
            unclear?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            val near = ask.options.take(ask.lead); val rest = ask.options.drop(ask.lead)
            @Composable fun split(selected: (AiInput.Option) -> Boolean, onClick: (AiInput.Option) -> Unit) {
                if (near.isNotEmpty()) {
                    Text(AI_NEAR, style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer)
                    chips(near, selected, onClick)
                    if (rest.isNotEmpty()) Text(AI_OTHERS, style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer)
                }
                if (rest.isNotEmpty()) chips(rest, selected, onClick)
            }
            when (ask.type) {
                AiInput.AskType.CHOICE -> split({ false }) { onAnswer(it.value) }
                AiInput.AskType.MULTI -> {
                    split({ it.value in multi }) { o -> if (o.value in multi) multi.remove(o.value) else multi.add(o.value) }
                    MagiOutlinedButton(onClick = { onAnswer(multi.joinToString("、")) }, enabled = enabled && multi.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()) { Text(if (multi.isEmpty()) "選んでください" else "${multi.size}つで決める") }
                }
                AiInput.AskType.NUMBER -> {
                    if (ask.options.isNotEmpty()) {
                        Text(AI_NEAR, style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer)
                        chips(ask.options, { false }) { onAnswer(it.value) }
                    }
                    val n = number.toIntOrNull()?.takeIf { it in ask.min..ask.max }
                    OutlinedTextField(value = number, onValueChange = { v -> number = v.filter { it.isDigit() }.take(3) }, singleLine = true,
                        placeholder = { Text("${ask.min}〜${ask.max}${ask.unit}") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = number.isNotEmpty() && n == null, modifier = Modifier.fillMaxWidth())
                    MagiOutlinedButton(onClick = { n?.let { onAnswer(it.toString()) } }, enabled = enabled && n != null,
                        modifier = Modifier.fillMaxWidth()) { Text("次へ") }
                }
            }
            TextButton(onClick = onDrop, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(drop) }
        }
    }
}

/**
 * 音声入力: 端末標準の音声認識の画面を呼び、職員名・シフト記号を優先して聞き取らせる（マイクの権限はアプリに要らない）。押す関数を返す。
 * 優先語は主に端末内の認識が従うので、まず端末内だけで聞く。端末内の日本語が無い等で認識が失敗したら（利用者の取り消しは除く）、通信も使って 1 回聞き直す。それも聞き取れなければ知らせる。
 */
@Composable
internal fun rememberVoiceInput(vocabulary: () -> List<String>, onText: (String) -> Unit, onError: (String) -> Unit): () -> Unit {
    fun speechIntent(offline: Boolean) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline)
        .putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(vocabulary()))
    var triedOnline by remember { mutableStateOf(false) }
    lateinit var voice: androidx.activity.compose.ManagedActivityResultLauncher<Intent, androidx.activity.result.ActivityResult>
    voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }
        when {
            said != null -> onText(said)
            r.resultCode != android.app.Activity.RESULT_CANCELED && !triedOnline -> {
                triedOnline = true
                try { voice.launch(speechIntent(offline = false)) } catch (_: ActivityNotFoundException) { onError(AI_VOICE_UNAVAILABLE) }
            }
            r.resultCode != android.app.Activity.RESULT_CANCELED -> onError(AI_VOICE_FAILED)
        }
    }
    return {
        triedOnline = false
        try { voice.launch(speechIntent(offline = true)) } catch (_: ActivityNotFoundException) { onError(AI_VOICE_UNAVAILABLE) }
    }
}

/** 言葉で尋ねて、文で答えを返す画面（読むだけ。勤務表・設定は変えない、3.727.145）。読めない欄は 1 問ずつ聞き返す（3.727.147）。 */
@Composable
internal fun AiAskRow(
    button: String, hint: String, enabled: Boolean, asRow: Boolean = false,
    read: suspend (String) -> AiRead<AiInput.DayQuery>, reparse: suspend (String, String) -> AiInput.Parsed<AiInput.DayQuery>?,
    find: suspend (AiInput.DayQuery) -> String, vocabulary: () -> List<String>, answers: VoiceAnswers,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (asRow) MagiGroupRow(button, enabled = enabled, divider = false) { open = true }
    else MagiOutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(button) }
    if (!open) return
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<AiInput.Rejected?>(null) }
    var heard by remember { mutableStateOf("") }
    fun take(p: AiInput.Parsed<AiInput.DayQuery>?) {
        val q = p?.items?.firstOrNull()
        val r = p?.rejected?.firstOrNull()
        pending = r?.takeIf { it.ask != null }
        if (r != null && r.ask == null) error = r.reason
        if (q != null) { busy = true; scope.launch { answer = find(q); busy = false } }
    }
    val cs = MaterialTheme.colorScheme
    val listen = rememberVoiceInput(vocabulary, onText = { said -> text = (if (text.isBlank()) said else "$text $said").take(AiInput.MAX_INPUT_CHARS) }, onError = { error = it })
    // まだ探していない文か、答えていない問いがあるときだけ確かめる（答えを読み終えたら、そのまま閉じる）
    var confirmDiscard by remember { mutableStateOf(false) }
    val requestClose: () -> Unit = { if (pending != null || (text.isNotBlank() && text != heard)) confirmDiscard = true else open = false }
    MagiAlertDialog(
        onDismissRequest = requestClose,
        title = { Text(button) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AI_ASK_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedTextField(value = text, onValueChange = { text = it.take(AiInput.MAX_INPUT_CHARS) }, enabled = !busy,
                    placeholder = { Text(hint) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                MagiOutlinedButton(onClick = listen, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(AI_VOICE_BUTTON) }
                MagiOutlinedButton(
                    onClick = {
                        busy = true; error = null; answer = null; pending = null; heard = text
                        scope.launch { val r = read(text); error = r.error; busy = false; take(r.parsed) }
                    },
                    enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text(if (busy) "探しています…" else "探す")
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                pending?.let { r ->
                    AiFollowUp(r, left = 1, heard = heard, enabled = !busy, answers = answers,
                        onAnswer = { v -> if (!busy) { busy = true; scope.launch { val p = reparse(AiInput.fill(r, v), heard); busy = false; if (p == null) error = AI_FAILED; take(p) } } },
                        onDrop = { pending = null })
                }
                answer?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton(onClick = requestClose) { Text("閉じる") } },
    )
    if (confirmDiscard) DiscardConfirmDialog(onDiscard = { confirmDiscard = false; open = false }, onContinue = { confirmDiscard = false })
}

internal const val OVERSIGHT_HEADING = "人が見落としやすい点（決まりの外）"
internal const val OVERSIGHT_NONE = "連勤・回数の差・土日の休み・1日だけの休み・人数の少ない日・スキルグループの不在に、目立つ偏りはありません"
internal const val GUIDE_AI_BUTTON = "AI に次の一手を選んでもらう（端末内）"
internal const val GUIDE_AI_NOTE = "MAGI が挙げた候補から、分析の結果と見落としやすい点を読んで AI が 1 つ選び、理由を添えます。結果に無い数や人を含む文は出しません"
internal const val GUIDE_OTHERS = "ほかの候補"
internal const val GUIDE_PICKED_TAG = "AI のおすすめ"

/**
 * 主カードの「ほかの候補」: MAGI が作った次の一手（[AiInput.nextSteps]）を畳んで置き、行を押すとその場所へ。AI は候補から 1 つ選んで理由を言うだけ。
 * 「表で全体を見る」は同じカードの補助ボタンにあるので除く。[view] が null＝勤務表が無い。
 */
@Composable
internal fun HomeGuideList(view: AiGuideView?, fg: Color, ask: suspend (AiGuideView) -> Pair<AiGuide?, String?>, go: (AiInput.NextAction) -> Unit) {
    val list = remember(view) { view?.let { v -> v.copy(steps = v.steps.filter { it.action != AiInput.NextAction.ViewTable }) } }
    if (list == null || list.steps.isEmpty()) return
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    var busy by remember(list) { mutableStateOf(false) }
    var error by remember(list) { mutableStateOf<String?>(null) }
    var guide by remember(list) { mutableStateOf<AiGuide?>(null) }
    val small = MaterialTheme.typography.bodySmall
    val picked = guide?.pick?.takeIf { it in list.steps.indices }
    MagiTextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = 48.dp)) { DisclosureText("$GUIDE_OTHERS（${list.steps.size}件）", open, color = fg) }
    if (!open) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        guide?.let { g ->
            if (g.text.isNotBlank()) Text("AI: " + g.text, style = MaterialTheme.typography.bodyMedium, color = fg)
            if (g.dropped > 0) Text("（事実と合わない ${g.dropped}文を除きました）", style = small, color = fg)
        }
        Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            Column {
                list.steps.withIndex().sortedByDescending { it.index == picked }.forEachIndexed { n, (i, s) ->
                    ProblemItemRow(s.label, s.why, if (i == picked) GUIDE_PICKED_TAG else null, MaterialTheme.colorScheme.primary, divider = n < list.steps.lastIndex) { go(s.action) }
                }
            }
        }
        if (list.steps.size > 1) {
            MagiOutlinedButton(
                onClick = { busy = true; error = null; scope.launch { val (g, e) = ask(list); guide = g ?: guide; error = e; busy = false } },
                enabled = !busy, modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                Text(if (busy) "AI が考えています…" else GUIDE_AI_BUTTON)
            }
            Text(GUIDE_AI_NOTE, style = small, color = fg)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = small) }
    }
}

/** 人が見落としやすい点（決まりの外の偏り、[com.magi.app.v6.OversightCheck]、計算だけ）。今月タブ②の段（3.727.152）。 */
@Composable
internal fun OversightCard(view: AiGuideView?) {
    if (view == null) return
    val cs = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), colors = magiCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TileTitle(OVERSIGHT_HEADING)
            if (view.oversight.isEmpty()) Text(OVERSIGHT_NONE, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            view.oversight.forEach { Text("・$it", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
