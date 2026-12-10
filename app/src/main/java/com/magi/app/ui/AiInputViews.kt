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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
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
internal const val AI_RULE_HINT = "例: Dﾃ の翌日に Aｱ は入れない。7日の中に休みを2回以上。古泉さんの Dﾃ は月2〜4回。第3週は柳グループの全員に有・休・Dﾃ以外を1日以上"
internal const val AI_VOICE_BUTTON = "声で入れる"
internal const val AI_VOICE_UNAVAILABLE = "この端末では音声入力を使えません"
internal const val AI_ASK_BUTTON = "言葉で日を探す（端末内 AI）"
internal const val AI_ASK_HINT = "例: 第三週で柳グループの職員が 有・休・Dﾃ 以外にできる日"
internal const val AI_ASK_NOTE = "端末内の AI が質問を条件に直し、MAGI が勤務表を調べて答えます（勤務表は変えません）。週は月曜始まりで、1 日を含む週が第 1 週です"
internal const val AI_SUMMARY_BUTTON = "AI で要約する（端末内）"
internal const val AI_NOTE = "端末内の AI（Gemini Nano）が読み取ります。登録の前に必ず確かめてください。初めて使うときは AI の準備に時間がかかることがあります（途中でやめられます）"

/**
 * 文を端末内の AI で読み取り、確認してから登録する共通の画面（3.727.141）。[read] が返した候補を選んで [apply] する。
 * 読み取れなかった行のうち聞き返せるものは 1 問ずつ聞き、答えを入れた行を [reparse] へ通し直す（3.727.147）。
 * 聞き返せない行・捨てた行は理由つきで下に出す（AI の出力は信用しない＝登録されるのは照合を通った行だけ）。
 */
@Composable
internal fun <T> AiTextInputRow(
    button: String, hint: String, enabled: Boolean,
    read: suspend (String) -> AiRead<T>, reparse: (String) -> AiInput.Parsed<T>?, describe: (T) -> String, apply: (List<T>) -> Unit,
    vocabulary: () -> List<String> = { emptyList() },
) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(button) }
    if (!open) return
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var read0 by remember { mutableStateOf(false) }
    val items = remember { mutableStateListOf<T>() }
    val picked = remember { mutableStateListOf<Boolean>() }
    val pending = remember { mutableStateListOf<AiInput.Rejected>() }
    val dropped = remember { mutableStateListOf<AiInput.Rejected>() }
    fun take(p: AiInput.Parsed<T>, front: Boolean) {
        p.items.forEach { items += it; picked += true }
        val (ask, no) = p.rejected.partition { it.ask != null }
        if (front) pending.addAll(0, ask) else pending.addAll(ask)
        dropped += no
    }
    val cs = MaterialTheme.colorScheme
    val listen = rememberVoiceInput(vocabulary, onText = { said -> text = (if (text.isBlank()) said else "$text $said").take(AiInput.MAX_INPUT_CHARS) }, onError = { error = it })
    MagiAlertDialog(
        onDismissRequest = { open = false },   // 読み取り中でも閉じられる（閉じると読み取りは取り消される）
        title = { Text(button) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AI_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedTextField(value = text, onValueChange = { text = it.take(AiInput.MAX_INPUT_CHARS) }, enabled = !busy,
                    placeholder = { Text(hint) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = listen, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(AI_VOICE_BUTTON) }
                OutlinedButton(
                    onClick = {
                        busy = true; error = null; read0 = false
                        items.clear(); picked.clear(); pending.clear(); dropped.clear()
                        scope.launch {
                            val r = read(text)
                            error = r.error
                            r.parsed?.let { take(it, front = false); read0 = true }
                            if (r.parsed != null && r.parsed.items.isEmpty() && r.parsed.rejected.isEmpty()) error = "読み取れる内容がありませんでした"
                            busy = false
                        }
                    },
                    enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text(if (busy) "読み取り中…" else "読み取る")
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                pending.firstOrNull()?.let { r ->
                    AiFollowUp(r, left = pending.size,
                        onAnswer = { v -> pending.removeAt(0); reparse(AiInput.fill(r, v))?.let { take(it, front = true) } },
                        onDrop = { pending.removeAt(0); dropped += r })
                }
                if (read0) {
                    items.forEachIndexed { n, item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value = picked.getOrElse(n) { false }, role = Role.Checkbox, onValueChange = { picked[n] = it }),
                        ) {
                            Checkbox(checked = picked.getOrElse(n) { false }, onCheckedChange = null)
                            Text(describe(item), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (dropped.isNotEmpty()) {
                        Text("読み取れなかった行（登録しません）", style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant)
                        dropped.forEach { Text("${it.line} — ${it.reason}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                    }
                }
            }
        },
        confirmButton = {
            val chosen = items.filterIndexed { n, _ -> picked.getOrElse(n) { false } }
            TextButton(onClick = { apply(chosen); open = false }, enabled = !busy && chosen.isNotEmpty()) { Text("選んだ ${chosen.size}件を登録") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("やめる") } },
    )
}

/** 聞き返しの 1 問（3.727.147）: 読めなかった理由と問い、札（1 つ／複数）か数の欄、［この行は捨てる］。AI は呼び直さない。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiFollowUp(r: AiInput.Rejected, left: Int, onAnswer: (String) -> Unit, onDrop: () -> Unit) {
    val ask = r.ask ?: return
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.secondaryContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (left > 1) "確かめたいことがあります（あと $left 件）" else "確かめたいことがあります",
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text("読み取り: ${r.line.replace("|", "｜")}　${r.reason}", style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer)
            Text(ask.question, style = MaterialTheme.typography.bodyMedium)
            // 問いが変わったら入力を空に戻す（同じ欄でも別の行なら別の問い）
            var number by remember(r) { mutableStateOf("") }
            val multi = remember(r) { mutableStateListOf<String>() }
            when (ask.type) {
                AiInput.AskType.CHOICE -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ask.options.forEach { o ->
                        FilterChip(shape = MagiCorners.capsule, selected = false, onClick = { onAnswer(o.value) },
                            label = { Text(o.label) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                AiInput.AskType.MULTI -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ask.options.forEach { o ->
                            val on = o.value in multi
                            FilterChip(shape = MagiCorners.capsule, selected = on, onClick = { if (on) multi.remove(o.value) else multi.add(o.value) },
                                label = { Text(o.label) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                    OutlinedButton(onClick = { onAnswer(multi.joinToString("、")) }, enabled = multi.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (multi.isEmpty()) "選んでください" else "${multi.size}つで決める") }
                }
                AiInput.AskType.NUMBER -> {
                    val n = number.toIntOrNull()?.takeIf { it in ask.min..ask.max }
                    OutlinedTextField(value = number, onValueChange = { v -> number = v.filter { it.isDigit() }.take(3) }, singleLine = true,
                        placeholder = { Text("${ask.min}〜${ask.max}") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = number.isNotEmpty() && n == null, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { n?.let { onAnswer(it.toString()) } }, enabled = n != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("次へ") }
                }
            }
            TextButton(onClick = onDrop, modifier = Modifier.heightIn(min = 48.dp)) { Text("この行は捨てる") }
        }
    }
}

/**
 * 音声入力: 端末標準の音声認識の画面を呼び、職員名・シフト記号を優先して聞き取らせる（マイクの権限はアプリに要らない）。押す関数を返す。
 * 優先語は主に端末内の認識が従うので、まず端末内だけで聞く。端末内の日本語が無い等で認識が失敗したら（利用者の取り消しは除く）、通信も使って 1 回聞き直す。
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
    button: String, hint: String, enabled: Boolean,
    read: suspend (String) -> AiRead<AiInput.DayQuery>, reparse: (String) -> AiInput.Parsed<AiInput.DayQuery>?,
    find: suspend (AiInput.DayQuery) -> String, vocabulary: () -> List<String>,
) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(button) }
    if (!open) return
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<AiInput.Rejected?>(null) }
    fun take(p: AiInput.Parsed<AiInput.DayQuery>?) {
        val q = p?.items?.firstOrNull()
        val r = p?.rejected?.firstOrNull()
        pending = r?.takeIf { it.ask != null }
        if (r != null && r.ask == null) error = r.reason
        if (q != null) { busy = true; scope.launch { answer = find(q); busy = false } }
    }
    val cs = MaterialTheme.colorScheme
    val listen = rememberVoiceInput(vocabulary, onText = { said -> text = (if (text.isBlank()) said else "$text $said").take(AiInput.MAX_INPUT_CHARS) }, onError = { error = it })
    MagiAlertDialog(
        onDismissRequest = { open = false },
        title = { Text(button) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AI_ASK_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedTextField(value = text, onValueChange = { text = it.take(AiInput.MAX_INPUT_CHARS) }, enabled = !busy,
                    placeholder = { Text(hint) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = listen, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(AI_VOICE_BUTTON) }
                OutlinedButton(
                    onClick = {
                        busy = true; error = null; answer = null; pending = null
                        scope.launch { val r = read(text); error = r.error; busy = false; take(r.parsed) }
                    },
                    enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text(if (busy) "探しています…" else "探す")
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                pending?.let { r ->
                    AiFollowUp(r, left = 1,
                        onAnswer = { v -> pending = null; take(reparse(AiInput.fill(r, v))) },
                        onDrop = { pending = null })
                }
                answer?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("閉じる") } },
    )
}

internal const val AI_ANALYSIS_TITLE = "AI による分析（端末内）"
internal const val OVERSIGHT_HEADING = "人が見落としやすい点（決まりの外）"
internal const val OVERSIGHT_NONE = "連勤・回数の差・土日の休み・1日だけの休み・人数の少ない日・スキルグループの不在に、目立つ偏りはありません"
internal const val AI_ANALYSIS_LEAD = "分析の結果・見落としやすい点・作成の記録から、結論・残った問題と理由・次にすべきこと・助言を短くまとめます。結果に無い数や人を含む文は出しません（勤務表は変えません）"

/** 分析タブの AI による分析（3.727.147 で設定＞詳細設定＞ログから移した）。勤務表が無ければ押せない。 */
@Composable
internal fun AiAnalysisCard(enabled: Boolean, oversight: List<String>?, summarize: suspend () -> Pair<String?, String?>) {
    Card(Modifier.fillMaxWidth(), colors = magiCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TileTitle(AI_ANALYSIS_TITLE)
            // 見落としやすい点は計算だけで出す（AI が使えない端末でも見える）。null＝勤務表が無い
            if (oversight != null) {
                Text(OVERSIGHT_HEADING, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                if (oversight.isEmpty()) Text(OVERSIGHT_NONE, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                oversight.forEach { Text("・$it", style = MaterialTheme.typography.bodyMedium) }
            }
            Text(AI_ANALYSIS_LEAD, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AiSummaryRow(enabled, summarize)
        }
    }
}

/** ログの要約（読むだけ。勤務表・設定は変えない）。 */
@Composable
internal fun AiSummaryRow(enabled: Boolean, summarize: suspend () -> Pair<String?, String?>) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(
            onClick = { busy = true; error = null; scope.launch { val (s, e) = summarize(); result = s; error = e; busy = false } },
            enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (busy) "要約中…" else AI_SUMMARY_BUTTON) }
        error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
        result?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
