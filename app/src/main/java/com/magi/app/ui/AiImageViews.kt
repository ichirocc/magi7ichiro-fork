package com.magi.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 画像を開く（大きさは [aiImageTargetSize]）。開けなければ理由（例外）を返す。 */
private suspend fun loadBitmap(context: Context, uri: Uri): Pair<Bitmap?, Throwable?> = withContext(Dispatchers.IO) {
    try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (w, h) = aiImageTargetSize(info.size.width, info.size.height)
            if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
        } to null
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { null to e }
}

/**
 * 勤務表の画像を選び、端末内の AI で読み取って確かめてから取り込む（3.727.157）。[read] は職員 1 名ずつ読み、進み具合（[AiImage.progressText]）を返す。
 * [apply] の先で勤務表 CSV（重ね合わせ）と同じ確認が出て、勤務表も希望もそこで［取り込む］を押すまで入らない。閉じると読み取りは取り消される。
 * 読み取りの間は画面を消さない（AI は前面にいる間だけ使える）。
 */
@Composable
internal fun AiImageImportRow(
    enabled: Boolean,
    read: suspend (Bitmap, (Int, Int) -> Unit) -> Pair<AiImage.Read?, String?>,
    summary: (AiImage.Read) -> AiImage.Summary?, apply: (AiImage.Read, Boolean) -> Unit,
    loadFailed: (Throwable) -> Unit,
) {
    var uri by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri = it }
    MagiOutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth()) { Text(AI_IMAGE_BUTTON) }
    val picked = uri ?: return
    val context = LocalContext.current
    var busy by remember(picked) { mutableStateOf(true) }
    var progress by remember(picked) { mutableStateOf(AiImage.progressText(AiImage.PREPARING, 0)) }
    var error by remember(picked) { mutableStateOf<String?>(null) }
    var result by remember(picked) { mutableStateOf<AiImage.Read?>(null) }
    var withWishes by remember(picked) { mutableStateOf(true) }
    LaunchedEffect(picked) {
        val (bitmap, failure) = loadBitmap(context, picked)
        if (bitmap == null) { failure?.let(loadFailed); error = AI_IMAGE_LOAD_FAILED }
        else {
            val (r, e) = read(bitmap) { done, total -> progress = AiImage.progressText(done, total) }
            result = r; error = e ?: AI_IMAGE_NOTHING.takeIf { r != null && r.rows.isEmpty() && r.bad.isEmpty() }
        }
        busy = false
    }
    val view = LocalView.current
    DisposableEffect(busy) {
        val before = view.keepScreenOn
        if (busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    val cs = MaterialTheme.colorScheme
    val wishCount = result?.let { AiImage.wishes(it.rows).size } ?: 0
    val parts = remember(result) { result?.let(summary) }
    MagiAlertDialog(
        onDismissRequest = { uri = null },
        title = { Text(AI_IMAGE_BUTTON) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AI_IMAGE_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text("読み取り中… $progress", style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                parts?.let { p ->
                    p.main.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (wishCount > 0) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = withWishes, role = Role.Checkbox, onValueChange = { withWishes = it }),
                    ) {
                        Checkbox(checked = withWishes, onCheckedChange = null)
                        Text("$AI_IMAGE_WISH（${wishCount}件）", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                    if (withWishes) p.wishes.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    p.notTaken.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (!busy && error == null && result?.rows?.isEmpty() == true) DisabledReason(AI_IMAGE_NONE_TAKEN)
            }
        },
        confirmButton = {
            val r = result
            TextButton(onClick = { r?.let { apply(it, withWishes) }; uri = null }, enabled = !busy && r != null && r.rows.isNotEmpty()) { Text(AI_IMAGE_NEXT) }
        },
        dismissButton = { TextButton(onClick = { uri = null }) { Text("やめる") } },
    )
}
