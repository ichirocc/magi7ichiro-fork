package com.magi.app.ui

import com.magi.app.model.MagiState
import com.magi.app.model.pinAt
import com.magi.app.v6.ExtWishRules
import com.magi.app.v6.Ws1Ops
import com.magi.app.v6.Ws1Result
import com.magi.app.v6.nameMatchKey

/**
 * 写真から読めた勤務表（[PhotoRead.Photo]）を、利用者が選んだとおり（[Choice]）に今のデータへ重ねる。希望にする色・登録に無い記号・グループ・
 * 登録に無い人は、写真からは決められないので、選ばれるまで入れない。Android に依存しない。
 */
object PhotoMerge {
    /** 取り込まない（記号・職員・マス）。 */
    const val SKIP = -1
    /** 新しく登録する（記号・職員・グループ）。 */
    const val NEW = -2
    /** グループを変えない（人ごとの欄では「ユニットと同じ」にするため、選ばれていないことは鍵が無いことで表す）。 */
    const val KEEP = -3

    /**
     * 利用者の選択。鍵が無い所は [Photo] の読みのまま。[wish]・[cells] の鍵＝行 to 日、[marks]・[markNames]＝記号（[PhotoRead.Photo.marks] の番号）、
     * [staff]・[names]・[people]＝行、[units]＝表の番号。
     */
    data class Choice(
        val hues: Set<PhotoGrid.Hue> = setOf(PhotoGrid.Hue.YELLOW, PhotoGrid.Hue.GREY),
        val wish: Map<Pair<Int, Int>, Boolean> = emptyMap(), val cells: Map<Pair<Int, Int>, Int> = emptyMap(),
        val marks: Map<Int, Int> = emptyMap(), val markNames: Map<Int, String> = emptyMap(),
        val staff: Map<Int, Int> = emptyMap(), val names: Map<Int, String> = emptyMap(),
        val units: Map<Int, Int> = emptyMap(), val people: Map<Int, Int> = emptyMap(),
    )

    fun staffOf(photo: PhotoRead.Photo, c: Choice, line: Int): Int = c.staff[line] ?: photo.lines[line].staff
    fun nameOf(photo: PhotoRead.Photo, c: Choice, line: Int): String = (c.names[line] ?: photo.lines[line].name).trim()
    fun markPick(photo: PhotoRead.Photo, c: Choice, mark: Int): Int = c.marks[mark] ?: photo.marks[mark].shift
    fun markName(photo: PhotoRead.Photo, c: Choice, mark: Int): String = (c.markNames[mark] ?: photo.marks[mark].word).trim()
    fun groupPick(photo: PhotoRead.Photo, c: Choice, line: Int): Int = c.people[line] ?: c.units[photo.lines[line].block] ?: KEEP
    /** 色から決めた希望か、マスごとに選んだ希望か（記号の無いマスは [merge] が除く）。 */
    fun wishAt(photo: PhotoRead.Photo, c: Choice, line: Int, day: Int): Boolean = c.wish[line to day] ?: (photo.hues[line][day] in c.hues)
    fun unitName(photo: PhotoRead.Photo, block: Int): String =
        photo.units[block].orEmpty().ifEmpty { "ユニット${photo.units.keys.sorted().indexOf(block) + 1}" }

    /** 写真のマスに入れるもの: シフトの番号、[NEW]（新しく登録する記号）、[SKIP]（空のマスを含む）。 */
    fun shiftAt(photo: PhotoRead.Photo, c: Choice, line: Int, day: Int): Int =
        c.cells[line to day] ?: photo.cells[line][day].let { if (it < 0) SKIP else markPick(photo, c, it) }

    /** 重ねた結果: [base]＝職員・グループ・記号の追加と変更（何も変えなければ null）、[rows]＝[base]（無ければ今のデータ）の職員の番号での行、[problem]＝取り込めない理由、[changes]＝データに足すもの・変えるもの・変えないもの。 */
    class Merged(val base: Ws1Result?, val rows: List<AiImage.Row>, val problem: String?, val changes: List<String>)

    fun merge(st: MagiState, sched: Array<IntArray>, photo: PhotoRead.Photo, c: Choice): Merged {
        val lines = photo.lines.indices.filter { staffOf(photo, c, it) != SKIP }
        problem(st, photo, c, lines)?.let { return Merged(null, emptyList(), it, emptyList()) }
        var state = st; var board = sched; val changes = ArrayList<String>()

        // 新しい記号（同じ字のまとまりがいくつかあっても 1 つ）
        val shiftOfMark = HashMap<Int, Int>(); val fresh = LinkedHashMap<String, Int>()
        for (m in lines.flatMap { l -> (0 until photo.days).filter { (l to it) !in c.cells }.map { photo.cells[l][it] } }.filter { it >= 0 }.distinct()) {
            val pick = markPick(photo, c, m)
            shiftOfMark[m] = if (pick != NEW) pick else fresh.getOrPut(markName(photo, c, m)) { state = Ws1Ops.addShift(state, markName(photo, c, m), markName(photo, c, m), "", ""); state.shifts.lastIndex }
        }
        if (fresh.isNotEmpty()) changes += "シフトを ${fresh.size}つ追加します（${fresh.keys.joinToString("・")}）。必要人数は空欄です"

        // 新しいグループは表の名前ごとに 1 つ。担当できるシフトは、入る人が今担当できるものと、写真で付いているもの
        val made = LinkedHashMap<String, Int>()
        val groupOf = lines.associateWith { l ->
            when (val g = groupPick(photo, c, l)) {
                NEW -> made.getOrPut(unitName(photo, photo.lines[l].block)) { val name = unitName(photo, photo.lines[l].block); state = Ws1Ops.addGroup(state, name, name); state.groups.lastIndex }
                KEEP -> st.staff.getOrNull(staffOf(photo, c, l))?.groupIdx ?: -1
                else -> g
            }
        }
        if (made.isNotEmpty()) changes += "グループを ${made.size}つ追加します（${made.values.sorted().joinToString("・") { state.groups[it].name }}）"
        fun allow(g: Int, k: Int) { state = state.copy(groupShift = state.groupShift.mapIndexed { i, row -> if (i != g) row else row.mapIndexed { j, v -> if (j == k) 1 else v } }) }

        val staffOf = HashMap<Int, Int>(); var moved = 0; val added = ArrayList<String>()
        for (l in lines) {
            val i = staffOf(photo, c, l); val g = groupOf.getValue(l)
            if (i == NEW) {
                val r = Ws1Ops.addStaff(state, board, nameOf(photo, c, l), g)
                state = r.state; board = r.schedule; staffOf[l] = state.staff.lastIndex; added += nameOf(photo, c, l)
            } else {
                staffOf[l] = i
                if (g != st.staff[i].groupIdx) { state = Ws1Ops.editStaff(state, i, st.staff[i].name, g); moved++ }
            }
        }
        if (added.isNotEmpty()) changes += "職員を ${added.size}名追加します（${added.joinToString("・")}）"
        if (moved > 0) changes += "${moved}名のグループを変えます。担当できるシフトと、グループの条件の当たり方も変わります"

        var held = 0
        val rows = lines.map { l ->
            val i = staffOf.getValue(l); var blocked = 0
            AiImage.Row(i, (0 until photo.days).map { d ->
                val m = photo.cells[l][d]
                val k = c.cells[l to d] ?: if (m < 0) SKIP else shiftOfMark.getValue(m)
                if (k >= 0 && st.pinAt(i, d)?.let { it.shift != k } == true) { held++; return@map AiImage.Cell(SKIP, false) }
                val wanted = k >= 0 && wishAt(photo, c, l, d); val wish = wanted && ExtWishRules.wishBlockedBy(state, i, d) == null
                if (wanted && !wish) blocked++
                AiImage.Cell(k, wish, if (k >= 0 || m < 0) "" else photo.marks[m].word.ifEmpty { AiImage.UNSURE })
            }, blocked)
        }
        for ((l, r) in lines.zip(rows)) {
            val g = groupOf.getValue(l); val isNew = g in made.values
            if (isNew) st.staff.getOrNull(staffOf(photo, c, l))?.let { p -> st.groupShift.getOrNull(p.groupIdx)?.forEachIndexed { k, v -> if (v == 1) allow(g, k) } }
            for (k in r.cells.map { it.shift }.filter { it >= 0 }.distinct()) if (isNew || k in fresh.values) allow(g, k)
        }
        val over = rows.sumOf { r -> r.cells.indices.count { d -> r.cells[d].wish && st.wishes["${r.staff},$d"].let { w -> w != null && w != r.cells[d].shift } } }
        val notes = listOfNotNull(if (held > 0) "手で固定した ${held}マスは変えません" else null, if (over > 0) "今の希望シフトのうち ${over}件は、写真の記号に置き換わります" else null)
        return Merged(if (changes.isEmpty()) null else Ws1Result(state, board), rows, null, changes + notes)
    }

    /** 選び直さないと取り込めない理由。 */
    private fun problem(st: MagiState, photo: PhotoRead.Photo, c: Choice, lines: List<Int>): String? {
        if (lines.isEmpty()) return "取り込む職員がいません。「職員」で、写真の行に当てる人を選んでください"
        val twice = lines.map { staffOf(photo, c, it) }.filter { it >= 0 }.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }
        if (twice != null) return "${st.staff[twice.key].name}さんに写真の行を ${twice.value}つ当てています。「職員」で選び直してください"
        val seen = st.staff.map { nameMatchKey(it.name) }.toHashSet()
        for (l in lines.filter { staffOf(photo, c, it) == NEW }) {
            val name = nameOf(photo, c, l)
            if (name.isEmpty()) return "追加する職員の名前を入れてください"
            if (!seen.add(nameMatchKey(name))) return "「$name」は同じ名前の職員がいます。「職員」で、その人を選ぶか名前を変えてください"
            if (groupPick(photo, c, l) == KEEP) return "追加する「$name」のグループを選んでください"
        }
        for (b in lines.filter { groupPick(photo, c, it) == NEW }.map { photo.lines[it].block }.distinct())
            if (st.groups.any { it.name.trim() == unitName(photo, b) || it.kigou.trim() == unitName(photo, b) }) return "グループ「${unitName(photo, b)}」はもうあります。そのグループを選んでください"
        for (m in photo.marks.indices.filter { markPick(photo, c, it) == NEW }) {
            val name = markName(photo, c, m)
            if (name.isEmpty()) return "新しく登録する記号を入れてください"
            if (st.shifts.any { it.kigou.trim() == name }) return "記号「$name」はもう登録されています。その記号を選んでください"
        }
        return null
    }

    /** AI の答えを使ってよいと見る、写真で決まったマスとの一致の割合（日がずれた答え・別の人の行を使わない）。 */
    private const val AGREE = 0.8

    /** 字を読めなかった記号（[PhotoRead.Mark.word] が空）を、AI の答え [answers]（行 → 答え）の多数で推定する。はっきり読めた字は、登録に無くても AI の答えで変えない。線で消したマスは、AI が消した記号を答えうるので推定しない。 */
    fun guessed(photo: PhotoRead.Photo, answers: Map<Int, AiImage.Row>): PhotoRead.Photo {
        val votes = HashMap<Int, ArrayList<Int>>()
        for ((l, row) in answers) {
            val sure = photo.cells[l].indices.filter { d -> photo.cells[l][d].let { it >= 0 && photo.marks[it].sure } }
            fun ai(d: Int) = row.cells.getOrNull(d)?.shift ?: -1
            if (sure.isEmpty() || sure.count { ai(it) == photo.marks[photo.cells[l][it]].shift } < AGREE * sure.size) continue
            for (d in photo.cells[l].indices) { val m = photo.cells[l][d]; if (m >= 0 && needsAi(photo.marks[m]) && ai(d) >= 0) votes.getOrPut(m) { ArrayList() } += ai(d) }
        }
        return PhotoRead.Photo(photo.lines, photo.marks.mapIndexed { m, k ->
            val v = votes[m].orEmpty(); val best = v.groupingBy { it }.eachCount().maxByOrNull { it.value }
            if (best == null || best.value * 2 <= v.size) k else PhotoRead.Mark(best.key, false, k.word, k.picture, k.cells)
        }, photo.cells, photo.hues, photo.units, photo.days, photo.dated)
    }

    private fun needsAi(m: PhotoRead.Mark) = m.shift < 0 && m.word.isEmpty() && !m.struck
    /** AI に聞く行: 当てた職員がいて、字を読めなかったマスがあるもの。 */
    fun rowsForAi(photo: PhotoRead.Photo): List<Int> = photo.lines.indices.filter { l -> photo.lines[l].staff >= 0 && photo.cells[l].any { it >= 0 && needsAi(photo.marks[it]) } }

    /** 確かめてほしい記号: 登録に無い・読めなかった・推定したもの（マスの多い順）。 */
    fun toCheck(photo: PhotoRead.Photo): List<Int> = photo.marks.indices.filter { !photo.marks[it].sure }.sortedByDescending { photo.marks[it].cells }
}
