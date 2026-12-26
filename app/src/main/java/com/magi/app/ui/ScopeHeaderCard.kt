package com.magi.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 年間マスターの見出しカード（題・副題・点・注意）。中身は [editHeaderPlan]（純関数）。 */
@Composable
internal fun ScopeHeaderCard(plan: EditHeaderPlan, inner: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), colors = magiCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(plan.title, style = MaterialTheme.typography.titleMedium)
            Text(plan.subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            plan.points.forEach { Text("・$it", style = MaterialTheme.typography.bodyMedium) }
            plan.notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.error) }
            inner?.invoke()
        }
    }
}

/** 担当できる人数が 1 日に要る最大の人数に届かないシフトの数（[StaffingRealityCard] と同じ数え方）。 */
internal fun shortShiftCount(ui: UiState, cv: ConditionsView): Int {
    if (!ui.loaded) return 0
    val canDo = IntArray(ui.shiftSymbols.size)
    for (i in ui.staffNames.indices) cv.allowedShiftsFor(i).forEach { k -> if (k in canDo.indices) canDo[k]++ }
    return ui.shiftSymbols.indices.count { k ->
        var mx = 0
        for (j in 0 until ui.days) { val lo = cv.needCellLimits(k, j)?.first ?: 0; if (lo > mx) mx = lo }
        mx > 0 && canDo[k] < mx
    }
}
