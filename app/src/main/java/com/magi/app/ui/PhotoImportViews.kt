package com.magi.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.magi.app.model.MagiState

/**
 * 写真から読めた勤務表の確認（[PhotoMerge]）: 希望にする色・確かめてほしい記号・グループ・職員とそのマスを選ぶ。
 * 選んだ中身は [choose] で ViewModel へ渡す。勤務表に入るのは、次の確認で［取り込む］を押してから。
 */
@Composable
internal fun PhotoImportChoices(st: MagiState, photo: PhotoRead.Photo, choice: PhotoMerge.Choice, summary: List<String>, choose: (PhotoMerge.Choice) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (summary.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { summary.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
        HueChoice(photo, choice, choose)
        val check = remember(photo) { PhotoMerge.toCheck(photo) }
        if (check.isNotEmpty()) Section("記号を確かめる", "登録に無い記号・読めなかった字・推定した字です") { check.forEach { MarkRow(st, photo, choice, it, choose) } }
        Section("グループを選ぶ", "選ばなければ、今のグループのままです") {
            photo.units.keys.sorted().forEach { b ->
                Pick(PhotoMerge.unitName(photo, b) + "の表の全員", groupLabel(st, photo, b, choice.units[b] ?: PhotoMerge.KEEP), groupOptions(st, photo, b)) { choose(choice.copy(units = choice.units + (b to it))) }
            }
        }
        Section("職員とマスを確かめる", "違う所は、選び直すか、マスを押して直せます") { photo.lines.indices.forEach { LineRow(st, photo, choice, it, choose) } }
    }
}

@Composable
private fun Section(title: String, note: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(note, style = MaterialTheme.typography.bodySmall)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HueChoice(photo: PhotoRead.Photo, choice: PhotoMerge.Choice, choose: (PhotoMerge.Choice) -> Unit) {
    // 字のあるマスだけを数える（空のマスは希望にならない）
    val count = remember(photo) { photo.hues.flatMapIndexed { l, row -> row.filterIndexed { d, _ -> photo.cells[l][d] >= 0 } }.filterNotNull().groupingBy { it }.eachCount() }
    if (count.isEmpty()) return
    Section("希望シフトにする色を選ぶ", "影や照明で色を見分け違えた所は、下でマスごとに直せます") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PhotoGrid.Hue.entries.filter { it in count }.forEach { h ->
                val on = h in choice.hues
                MagiFilterChip(selected = on, onClick = { choose(choice.copy(hues = if (on) choice.hues - h else choice.hues + h)) },
                    label = { Text("${h.label}（${count[h]}マス）") }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
    }
}

@Composable
private fun MarkRow(st: MagiState, photo: PhotoRead.Photo, choice: PhotoMerge.Choice, m: Int, choose: (PhotoMerge.Choice) -> Unit) {
    val mark = photo.marks[m]; val pick = PhotoMerge.markPick(photo, choice, m)
    val read = if (mark.struck) "線で消したマス" else if (mark.word.isEmpty()) "読めない字" else "「${mark.word}」"
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Picture(mark.picture, 48.dp, "写真の字 $read")
            Box(Modifier.weight(1f)) {
                Pick("$read ${mark.cells}マス" + if (mark.shift >= 0 && m !in choice.marks) "（推定）" else "", shiftLabel(st, pick, "取り込まない"),
                    listOf(PhotoMerge.SKIP to "取り込まない", PhotoMerge.NEW to "新しく登録する") + st.shifts.indices.map { it to "「${st.shifts[it].kigou}」として入れる" }) { choose(choice.copy(marks = choice.marks + (m to it))) }
            }
        }
        if (pick == PhotoMerge.NEW) Entry("登録する記号", choice.markNames[m] ?: mark.word) { choose(choice.copy(markNames = choice.markNames + (m to it))) }
    }
}

@Composable
private fun LineRow(st: MagiState, photo: PhotoRead.Photo, choice: PhotoMerge.Choice, l: Int, choose: (PhotoMerge.Choice) -> Unit) {
    val line = photo.lines[l]; val staff = PhotoMerge.staffOf(photo, choice, l)
    var open by rememberSaveable(l) { mutableStateOf(false) }
    val sameNamed = remember(st) { AiImage.sameNamed(st) }
    // 氏名がデータと同じ人は、欄を畳んでおく（人数ぶんの欄が並ぶと、確かめる所が埋もれる）
    val picks = open || !line.exact || l in choice.staff || l in choice.people
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Picture(line.picture, 40.dp, "写真の氏名 ${line.name}")
        if (picks) {
            val note = when { l in choice.staff -> ""; staff < 0 -> "（登録に見つかりません）"; !line.exact -> "（推定）"; else -> "" }
            Pick("職員$note", when (staff) { PhotoMerge.SKIP -> "取り込まない"; PhotoMerge.NEW -> "新しく追加する"; else -> st.staff[staff].name },
                listOf(PhotoMerge.SKIP to "取り込まない", PhotoMerge.NEW to "新しく追加する") + st.staff.indices.filter { it !in sameNamed }.map { it to st.staff[it].name }) { choose(choice.copy(staff = choice.staff + (l to it))) }
            if (staff == PhotoMerge.SKIP) return@Column
            if (staff == PhotoMerge.NEW) Entry("追加する職員の名前", choice.names[l] ?: line.name) { choose(choice.copy(names = choice.names + (l to it))) }
            val own = choice.people[l]
            Pick("グループ", if (own == null) "表の全員と同じ" else groupLabel(st, photo, line.block, own), listOf(ASUNIT to "表の全員と同じ") + groupOptions(st, photo, line.block)) {
                choose(choice.copy(people = if (it == ASUNIT) choice.people - l else choice.people + (l to it)))
            }
        }
        val who = if (staff >= 0) st.staff[staff].name else PhotoMerge.nameOf(photo, choice, l)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (picks) "日ごとのマス" else who, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            MagiTextButton(onClick = { open = !open }) { Text(if (open) "閉じる" else "見る・直す", modifier = Modifier.semantics { contentDescription = if (open) "${who}を閉じる" else "${who}を見る・直す" }) }
        }
        if (open) Days(st, photo, choice, l, choose)
    }
}

/** 1 名ぶんのマス（7 日ずつ）。希望は太い枠。押すと、希望にするかと入れる記号を選べる。 */
@Composable
private fun Days(st: MagiState, photo: PhotoRead.Photo, choice: PhotoMerge.Choice, l: Int, choose: (PhotoMerge.Choice) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var at by remember { mutableStateOf(-1) }
    val first = remember(st.startDate) { runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() }
    fun week1(d: Int) = first?.let { "月火水木金土日"[it.plusDays(d.toLong()).dayOfWeek.value - 1].toString() }.orEmpty()
    Column {
        (0 until photo.days).chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { d ->
                    val k = PhotoMerge.shiftAt(photo, choice, l, d); val m = photo.cells[l][d]
                    val sym = when { k >= 0 -> st.shifts[k].kigou; k == PhotoMerge.NEW -> PhotoMerge.markName(photo, choice, m); m >= 0 && (l to d) !in choice.cells -> "？"; else -> "" }
                    val wish = k != PhotoMerge.SKIP && PhotoMerge.wishAt(photo, choice, l, d)
                    Box(Modifier.weight(1f)) {
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).border(if (wish) 2.dp else 1.dp, if (wish) cs.primary else cs.outlineVariant)
                                .clickable(role = Role.Button) { at = d }
                                .semantics(mergeDescendants = true) { contentDescription = "${d + 1}日${week1(d)} ${sym.ifEmpty { "空き" }}" + if (wish) " 希望" else "" }.padding(2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("${d + 1}${week1(d)}", style = MaterialTheme.typography.labelSmall)
                            Text(sym, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 1, textAlign = TextAlign.Center)
                        }
                        DropdownMenu(expanded = at == d, onDismissRequest = { at = -1 }) {
                            if (k != PhotoMerge.SKIP) MagiMenuItem("希望にする", { choose(choice.copy(wish = choice.wish + ((l to d) to !wish))); at = -1 }, selected = wish)
                            fun set(v: Int) { choose(choice.copy(cells = choice.cells + ((l to d) to v))); at = -1 }
                            MagiMenuItem("取り込まない", { set(PhotoMerge.SKIP) }, selected = k == PhotoMerge.SKIP)
                            st.shifts.indices.forEach { s -> MagiMenuItem(st.shifts[s].kigou, { set(s) }, selected = k == s) }
                        }
                    }
                }
                repeat(7 - week.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

private const val ASUNIT = -4

private fun shiftLabel(st: MagiState, pick: Int, none: String) = when (pick) { PhotoMerge.SKIP -> none; PhotoMerge.NEW -> "新しく登録する"; else -> st.shifts[pick].kigou }
private fun groupLabel(st: MagiState, photo: PhotoRead.Photo, block: Int, pick: Int) = when (pick) { PhotoMerge.KEEP -> "今のまま"; PhotoMerge.NEW -> "新しいグループ「${PhotoMerge.unitName(photo, block)}」"; else -> st.groups[pick].name }
private fun groupOptions(st: MagiState, photo: PhotoRead.Photo, block: Int): List<Pair<Int, String>> =
    listOf(PhotoMerge.KEEP, PhotoMerge.NEW).map { it to groupLabel(st, photo, block, it) } + st.groups.indices.map { it to st.groups[it].name }

/** 見出しと、いま選んでいる値の札。押すとメニューが開く。 */
@Composable
private fun Pick(label: String, value: String, options: List<Pair<Int, String>>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Box {
            MagiMenuButton(value, onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "$label $value" })
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (v, text) -> MagiMenuItem(text, { open = false; onPick(v) }, selected = text == value) }
            }
        }
    }
}

@Composable
private fun Entry(label: String, value: String, onChange: (String) -> Unit) {
    // 打っている間の文字は画面が持つ（ViewModel から戻る値で打つと、変換の途中が切れる）
    var text by rememberSaveable { mutableStateOf(value) }
    OutlinedTextField(value = text, onValueChange = { text = it; onChange(it) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Picture(p: PhotoGrid.Picture, height: Dp, label: String) {
    val image = remember(p) { Bitmap.createBitmap(p.px, p.w, p.h, Bitmap.Config.ARGB_8888).asImageBitmap() }
    Image(image, contentDescription = label, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart, modifier = Modifier.heightIn(min = height, max = height).widthIn(max = 240.dp))
}
