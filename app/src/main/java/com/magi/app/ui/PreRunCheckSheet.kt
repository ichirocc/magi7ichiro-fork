package com.magi.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.magi.app.v6.PreRunCheck
import com.magi.app.v6.POST_RESERVE_SEC
import com.magi.app.v6.CHAIN_RESERVE_SEC

/** [勤務表を作成する] 本実行の前に出す。自動で行うこと・保持するもの・時間と、行を押すとセルへ（セルを持たない行は入力箇所へ＝3.644.0）、開いたボタンと同じ語の主ボタンで始める。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PreRunCheckSheet(
    summary: PreRunCheck.Summary,
    ui: UiState,
    onOpenCell: (staff: Int, day: Int, wish: Boolean) -> Unit,
    onOpenLanding: (EditLanding) -> Unit,
    onConsult: (PreRunRow) -> Unit,
    onCancelConsult: ((ConsultItem) -> Unit)? = null,   // [3.696.0] 「相談中」の札の取り消し
    onShowWishes: (() -> Unit)?,
    onFixData: () -> Unit,
    onProceed: () -> Unit,
    onBackground: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val t = remember(summary, ui.staffNames, ui.shiftSymbols, ui.startDate) { preRunSheetText(summary, ui) }
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, dragHandle = { MagiSheetGrabber(sheetState) }) {
        // ボタンはシートの下端に固定し、節の一覧だけをスクロールする（3.704.0 R-1）。
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogHeader(PRE_RUN_TITLE, onDismiss)
            // 自動で行うこと・保持するもの・時間（設定値）を先に。担当者が判断するのは、ここと作成後の問題の対応。
            Text(preRunPlanLine(ui.startDate, ui.days, ui.staff, ui.budgetSec, POST_RESERVE_SEC + CHAIN_RESERVE_SEC), style = MaterialTheme.typography.bodyMedium)
            Text(preRunConditionLine(t.floorRows.size, t.rerunRows.size, summary.wishOverCaps.size, ui.manualPins.size), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            ui.preRunRepeatHint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            t.floorHeader?.let { h ->
                Text("■ $h", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(PRE_RUN_FLOOR_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                t.zeroCapNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                t.floorRows.forEach { PreRunRowView(it, ui, onOpenCell, onOpenLanding, onConsult, onCancelConsult) }
                if (t.hasWishRows && onShowWishes != null) {
                    MagiTextButton(onClick = onShowWishes, modifier = Modifier.heightIn(min = 48.dp)) { Text("ぶつかっている希望を見る") }
                }
            }
            t.rerunHeader?.let { h ->
                Text("■ $h", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                Text(PRE_RUN_RERUN_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                t.rerunRows.forEach { PreRunRowView(it, ui, onOpenCell, onOpenLanding) }
                t.rerunRows.firstOrNull()?.let { r ->
                    MagiTextButton(onClick = { onOpenCell(r.staff ?: 0, r.day ?: 0, false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("該当セルを見る") }
                }
            }
            t.overCapNote?.let { n ->
                Text("■ $PRE_RUN_OVERCAP_HEAD", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                Text(n, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                t.overCapRows.forEach { PreRunRowView(it, ui, onOpenCell, onOpenLanding, onConsult, onCancelConsult) }
            }
            t.wallLine?.let { w ->
                Text("■ 対象外のシフト（上限0）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                Text(w, style = MaterialTheme.typography.bodyMedium)
                t.wallLanding?.let { l ->
                    MagiTextButton(onClick = { onOpenLanding(l) }, shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 48.dp)) { Text(landingButtonLabel(l)) }
                }
            }
        }
            Button(onClick = onProceed, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp)) { Text(preRunProceedLabel(ui.hasResult)) }
            MagiOutlinedButton(onClick = onBackground, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(PRE_RUN_BACKGROUND) }
            Text(PRE_RUN_BACKGROUND_NOTE, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            MagiOutlinedButton(onClick = onFixData, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(PRE_RUN_CHECK_CONDITIONS) }
        }
    }
}

/** 行＝セルか入力箇所へ飛ぶ本文と、右端の「相談」（何度つくっても残る行だけ。再作成で外れる行には出さない＝3.645.0）。 */
@Composable
private fun PreRunRowView(row: PreRunRow, ui: UiState, onOpenCell: (Int, Int, Boolean) -> Unit, onOpenLanding: (EditLanding) -> Unit, onConsult: ((PreRunRow) -> Unit)? = null, onCancelConsult: ((ConsultItem) -> Unit)? = null) {
    val i = row.staff; val j = row.day; val l = row.landing
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (i != null && j != null) {
                MagiTextButton(onClick = { onOpenCell(i, j, row.wish) }, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(row.text, modifier = Modifier.fillMaxWidth())
                }
            } else if (l != null) {
                // セルを持たない行は、その原因の入力箇所へ（押す前に行き先を 1 行で示す）。
                MagiTextButton(onClick = { onOpenLanding(l) }, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(row.text)
                        Text("→ ${landingButtonLabel(l)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else Text(row.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp))
        }
        if (onConsult != null) {
            ConsultButton(isConsulted(ui.consults, consultPreRun(row)), label = "相談",
                onUndo = if (onCancelConsult == null) null else ({ consultMatch(ui.consults, consultPreRun(row))?.let(onCancelConsult) })) { onConsult(row) }
        }
    }
}
