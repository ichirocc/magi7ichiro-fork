package com.magi.app.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.magi.app.model.MagiState

/**
 * 勤務表の画像を選び、端末内の AI で読み取って確かめてから取り込む（3.727.157）。選ぶと [start] が職員 1 名ずつ読み始め、進み具合と結果は [now] に届く（ViewModel が持つ＝画面を回しても消えない）。
 * [apply] の先で勤務表 CSV（重ね合わせ）と同じ確認が出て、勤務表も希望もそこで［取り込む］を押すまで入らない。閉じる（[close]）と読み取りは取り消される。
 * 写真のマスから読めたときは、[choose] で希望にする色・記号・グループ・職員を選んでから [applyPhoto] へ進む。
 * 読み取りの間は画面を消さない（AI は前面にいる間だけ使える。設定する所は `MagiApp` の 1 か所）。
 */
@Composable
internal fun AiImageImportRow(
    asRow: Boolean = false, enabled: Boolean, now: AiImage.Session?, start: (Uri) -> Unit, close: () -> Unit,
    summary: (AiImage.Read) -> AiImage.Summary?, apply: (AiImage.Read, Boolean) -> Unit,
    st: MagiState?, photoSummary: (AiImage.Session) -> AiImage.PhotoSummary?, choose: (PhotoMerge.Choice) -> Unit, applyPhoto: (PhotoRead.Photo, PhotoMerge.Choice) -> Unit,
) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(start) }
    val open = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    if (asRow) MagiGroupRow(AI_IMAGE_BUTTON, enabled = enabled, onClick = open)
    else MagiOutlinedButton(onClick = open, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(AI_IMAGE_BUTTON) }
    val session = now?.takeIf { !it.asking } ?: return
    val busy = session.progress != null
    val error = session.error
    val result = session.read
    var withWishes by rememberSaveable { mutableStateOf(true) }
    val cs = MaterialTheme.colorScheme
    val wishCount = result?.let { AiImage.wishes(it.rows).size } ?: 0
    val parts = remember(result) { result?.let(summary) }
    val photo = session.photo
    val seen = remember(photo, session.choice, st) { if (photo == null) null else photoSummary(session) }
    MagiAlertDialog(
        onDismissRequest = close,
        keepOpen = photo != null,
        title = { Text(AI_IMAGE_BUTTON) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (photo == null) Text(AI_IMAGE_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text("読み取り中… ${session.progress}", style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                if (photo != null && st != null) PhotoImportChoices(st, photo, session.choice, seen?.lines.orEmpty(), choose)
                seen?.problem?.let { DisabledReason(it) }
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
            TextButton(onClick = { if (photo != null) applyPhoto(photo, session.choice) else { result?.let { apply(it, withWishes) }; close() } },
                enabled = !busy && (result?.rows?.isNotEmpty() == true || seen != null && seen.problem == null)) { Text(AI_IMAGE_NEXT) }
        },
        dismissButton = { TextButton(onClick = close) { Text("やめる") } },
    )
}
