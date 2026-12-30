package com.magi.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 今月タブの先頭の帯。段を押すとその場所へ移る（移るだけで、勤務表は変えない）。 */
@Composable
internal fun MonthFlowStrip(steps: List<FlowStep>, onStep: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (warnBg, warnFg) = magiWarnColors()
    Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        // 文字拡大では 4 つ横並びだと「つくる」が切れるため、2 つずつ 2 段にする。
        val perRow = if (rowsStack()) 2 else steps.size.coerceAtLeast(1)
        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          steps.indices.chunked(perRow).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { i ->
                val s = steps[i]
                val now = s.state == FlowState.NOW
                val done = s.state == FlowState.DONE
                val check = s.state == FlowState.CHECK
                Column(
                    Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable { onStep(i) }
                        .clearAndSetSemantics {
                            role = Role.Button
                            contentDescription = "${i + 1}、${s.label}、${s.note}" + if (now) "、いまここ" else ""
                            onClick { onStep(i); true }
                        }
                        .heightIn(min = 72.dp).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val bg = when { now -> cs.primary; done -> cs.primaryContainer; check -> warnBg; else -> Color.Transparent }
                    val fg = when { now -> cs.onPrimary; done -> cs.onPrimaryContainer; check -> warnFg; else -> cs.onSurfaceVariant }
                    Box(Modifier.size(28.dp).background(bg, CircleShape).then(if (now || done || check) Modifier else Modifier.border(1.dp, cs.outline, CircleShape)),
                        contentAlignment = Alignment.Center) {
                        Text(if (done) "✓" else if (check) "!" else "${i + 1}", style = MaterialTheme.typography.labelLarge, color = fg)
                    }
                    Text(s.label, style = MaterialTheme.typography.labelLarge, fontWeight = if (now) FontWeight.Bold else FontWeight.Medium,
                        color = if (now) cs.primary else cs.onSurface, maxLines = 1)
                    Text(s.note, style = MaterialTheme.typography.labelSmall, color = if (now) cs.primary else cs.onSurfaceVariant,
                        textAlign = TextAlign.Center, maxLines = a11yMaxLines(LocalDensity.current.fontScale, base = 2), overflow = TextOverflow.Ellipsis)
                }
            }
          } }
        }
    }
}
