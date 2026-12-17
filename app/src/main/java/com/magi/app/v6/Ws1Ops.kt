package com.magi.app.v6

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.Staff
import com.magi.app.model.nextStaffId
import java.time.LocalDate

/**
 * ws1 (初期設定) model operations: edit the problem definition — shifts, groups, staff,
 * the period (days), group×shift buckets, and the use2 flag. Operations that change a
 * dimension (S/T/K) re-dimension every index-keyed structure consistently so the result
 * stays scorable. Re-dimensioning semantics validated against the Level Zero data model
 * (see docs) and a numeric prototype (state stays consistent; fullEval remains computable).
 *
 * Each op takes the current (state, working schedule) and returns a new pair; [newSchedule]
 * always matches the returned state's dimensions. Remove operations (which require shift/
 * staff re-indexing) are intentionally deferred to a later increment.
 */
data class Ws1Result(val state: MagiState, val schedule: Array<IntArray>)

object Ws1Ops {

    private fun withSchedule(state: MagiState, sched: Array<IntArray>): MagiState =
        state.copy(schedule = sched.map { it.toList() })

    private fun copyGrid(sched: Array<IntArray>): Array<IntArray> = Array(sched.size) { sched[it].copyOf() }

    // ---- no dimension change -------------------------------------------------

    fun editShift(state: MagiState, k: Int, name: String, kigou: String, need1: String, need2: String, isRest: Boolean): MagiState {
        if (k !in state.shifts.indices) return state
        val old = state.shifts[k].kigou
        val s = state.shifts.toMutableList()
        // [3.603.0] role(ShiftRole)は記号でなく付与先そのもの＝改名でも保持する（新規Shiftで作り直さない）
        s[k] = state.shifts[k].copy(name = name, kigou = kigou, need1 = need1, need2 = need2)
        // [記号変更の伝播] 制約はシフト記号(文字列)で参照するため、記号を変えたら参照行も一括置換し
        //   旧記号の幽霊行化(評価では無視されるが表示に残る)を防ぐ。index保存(staffRange/希望/apt/勤務表)は
        //   indexで参照するため自動追従＝対象外。表示色(shiftColors)も記号キーなので同じく付け替える。
        return applyRestRole(renameShiftInConstraints(state.copy(shifts = s, shiftColors = renameColorKey(state.shiftColors, old, kigou)), old, kigou), k, isRest)
    }

    /** 表示色の記号キーを old→new へ移す。新しい記号に残っていた孤児の色は捨てる（別のシフトの色を引き継がない）。 */
    private fun renameColorKey(colors: Map<String, String>, old: String, new: String): Map<String, String> {
        if (old.isBlank() || old == new) return colors
        val c = colors[old]
        val m = colors - old - new
        return if (c != null) m + (new to c) else m
    }

    /** [3.603.0/backlog#24] shifts[target]のShiftRoleを単一選択で更新する（trueなら他は全てNoneへ）。 */
    private fun applyRestRole(state: MagiState, target: Int, isRest: Boolean): MagiState {
        val cur = state.shifts.getOrNull(target)?.role == com.magi.app.model.ShiftRole.Rest
        if (isRest == cur) return state
        val s = state.shifts.mapIndexed { i, sh ->
            sh.copy(role = if (i == target && isRest) com.magi.app.model.ShiftRole.Rest else com.magi.app.model.ShiftRole.None)
        }
        return state.copy(shifts = s)
    }

    fun editGroup(state: MagiState, g: Int, name: String, kigou: String): MagiState {
        if (g !in state.groups.indices) return state
        val old = state.groups[g].kigou
        val gl = state.groups.toMutableList()
        gl[g] = Group(name, kigou)
        // [記号変更の伝播] cons41/cons42 は群記号で参照。cons41s/cons42s(スキル群)は別系統で対象外。
        return renameGroupInConstraints(state.copy(groups = gl), old, kigou)
    }

    // [記号変更の伝播] 制約は記号(kigou)文字列で参照するため、シフト/群/スキル群の記号を変えたら
    //   参照する制約行も一括置換し、旧記号の幽霊行化を防ぐ。old空 or old==new は no-op。
    private fun renameShiftInConstraints(s: MagiState, old: String, new: String): MagiState {
        if (old.isBlank() || old == new) return s
        fun pat(p: List<String>) = p.map { if (it == old) new else it }
        return s.copy(
            cons1 = s.cons1.map { if (it.shiftKigou == old) it.copy(shiftKigou = new) else it },
            cons2 = s.cons2.map { if (it.shiftKigou == old) it.copy(shiftKigou = new) else it },
            cons3 = s.cons3.map { it.copy(pattern = pat(it.pattern)) },
            cons3n = s.cons3n.map { it.copy(pattern = pat(it.pattern)) },
            cons3m = s.cons3m.map { it.copy(pattern = pat(it.pattern)) },
            cons3mn = s.cons3mn.map { it.copy(pattern = pat(it.pattern)) },
            cons41 = s.cons41.map { if (it.shiftKigou == old) it.copy(shiftKigou = new) else it },
            cons41s = s.cons41s.map { if (it.shiftKigou == old) it.copy(shiftKigou = new) else it },
            cons42 = s.cons42.map { it.copy(s1Kigou = if (it.s1Kigou == old) new else it.s1Kigou, s2Kigou = if (it.s2Kigou == old) new else it.s2Kigou) },
            cons42s = s.cons42s.map { it.copy(s1Kigou = if (it.s1Kigou == old) new else it.s1Kigou, s2Kigou = if (it.s2Kigou == old) new else it.s2Kigou) },
            cons3w = s.cons3w.map { it.copy(wishKigou = if (it.wishKigou == old) new else it.wishKigou, prevKigou = if (it.prevKigou == old) new else it.prevKigou) },
            consGap = s.consGap.map { if (it.shiftKigou == old) it.copy(shiftKigou = new) else it },
            consFreeDay = s.consFreeDay.map { r -> r.copy(shifts = r.shifts.map { if (it == old) new else it }.distinct()) },
            consAllHands = s.consAllHands.map { r -> r.copy(shifts = r.shifts.map { if (it == old) new else it }.distinct()) },
            // 拡張希望も記号で参照する（禁止シフトの集合）。
            extWishes = s.extWishes.map { e -> e.copy(shifts = e.shifts.map { if (it == old) new else it }.distinct()) },
        )
    }

    private fun renameGroupInConstraints(s: MagiState, old: String, new: String): MagiState {
        if (old.isBlank() || old == new) return s
        return s.copy(
            cons41 = s.cons41.map { if (it.groupKigou == old) it.copy(groupKigou = new) else it },
            cons42 = s.cons42.map { it.copy(g1Kigou = if (it.g1Kigou == old) new else it.g1Kigou, g2Kigou = if (it.g2Kigou == old) new else it.g2Kigou) },
            consFreeDay = s.consFreeDay.map { if (it.groupKigou == old) it.copy(groupKigou = new) else it },
            consAllHands = s.consAllHands.map { if (it.groupKigou == old) it.copy(groupKigou = new) else it },
        )
    }

    fun renameSkillGroupInConstraints(s: MagiState, old: String, new: String): MagiState {
        if (old.isBlank() || old == new) return s
        return s.copy(
            cons41s = s.cons41s.map { if (it.groupKigou == old) it.copy(groupKigou = new) else it },
            cons42s = s.cons42s.map { it.copy(g1Kigou = if (it.g1Kigou == old) new else it.g1Kigou, g2Kigou = if (it.g2Kigou == old) new else it.g2Kigou) },
        )
    }

    fun editStaff(state: MagiState, i: Int, name: String, groupIdx: Int): MagiState {
        if (i !in state.staff.indices) return state
        val gi = groupIdx.coerceIn(0, (state.groups.size - 1).coerceAtLeast(0))
        val sl = state.staff.toMutableList()
        // [P1修正/レビュー指摘] 旧 Staff(name, gi) は skillIdx を既定0へ戻し、名前だけ直しても
        //   スキル区分が無言で消えて cons41s/cons42s の評価が変わっていた。既存のコピーで保持する。
        sl[i] = sl[i].copy(name = name, groupIdx = gi)
        return state.copy(staff = sl)
    }

    /**
     * 群 g × シフト k の担当可否を1セル設定。**休の列を OFF にする操作は同じ state を返す**
     * （[setGroupShiftColumn] と同じ拒否契約＝呼出側は `===` で検知して案内する）。
     * [3.484.0] 行/列一括だけが休を守り単一セルは素通しだった＝画面の「休は外せません」と食い違い、
     * 休しか担当できない群で「担当可能シフトが無い群」を作れていた（Windows 版レビュー指摘の兄弟バグ）。
     */
    fun setGroupShift(state: MagiState, g: Int, k: Int, allowed: Boolean): MagiState {
        if (g !in state.groupShift.indices) return state
        if (!allowed && k == restShiftIndex(state)) return state
        val grid = state.groupShift.map { it.toMutableList() }.toMutableList()
        if (k !in grid[g].indices) return state
        grid[g][k] = if (allowed) 1 else 0
        // 担当できるシフトが 1 つも無い群は作らない（休が無い設定でも同じ＝呼出側は === で拒否を知る）。
        if (!allowed && grid[g].none { it == 1 }) return state
        return state.copy(groupShift = grid)
    }

    /** 担当可否の変更で、担当できるシフトが残らない群ができるか（一括 OFF の拒否に使う）。 */
    fun leavesGroupWithoutShift(grid: List<List<Int>>): Boolean = grid.any { row -> row.none { it == 1 } }

    /**
     * [マトリックス一括] 群 g の全シフトを一括で担当ON/OFF（行ヘッダ＝群名のタップ）。
     * OFF のときも休([restShiftIndex])は残す＝担当可能シフトが1つも無い群は validate が拒否し
     * （「groupShift[g] に担当可能シフトがありません」）、その群の職員は行ごと groupViol(HARD) になるため
     * （3.418.0/3.442.0 と同じ理由）。
     */
    fun setGroupShiftRow(state: MagiState, g: Int, allowed: Boolean): MagiState {
        if (g !in state.groupShift.indices) return state
        val rest = restShiftIndex(state)
        val grid = state.groupShift.map { it.toMutableList() }.toMutableList()
        for (k in grid[g].indices) grid[g][k] = if (allowed || k == rest) 1 else 0
        // 休の役割が無い設定では残すものが無く全部 OFF になる＝同じ state を返して拒否（CFG-01）。
        if (!allowed && grid[g].none { it == 1 }) return state
        return state.copy(groupShift = grid)
    }

    /**
     * [マトリックス一括] シフト k を全群へ一括で担当ON/OFF（列ヘッダ＝シフト名のタップ）。
     * 休の列を OFF にする操作は**同じ state を返す**（全群から休が消える＝上と同じ理由）。
     * 呼出側（ViewModel）は `===` で拒否を検知して理由を案内する。
     */
    fun setGroupShiftColumn(state: MagiState, k: Int, allowed: Boolean): MagiState {
        if (state.groupShift.isEmpty()) return state
        if (!allowed && k == restShiftIndex(state)) return state
        if (k < 0 || state.groupShift.any { k >= it.size }) return state
        val grid = state.groupShift.map { it.toMutableList() }.toMutableList()
        for (row in grid) row[k] = if (allowed) 1 else 0
        if (!allowed && leavesGroupWithoutShift(grid)) return state
        return state.copy(groupShift = grid)
    }

    /**
     * グループ別シフトの「適切回数 (groupShiftApt)」を1セル設定。Web版の
     * 「グループ別 担当シフトと適切回数」エディタ相当。1人あたりの期間内目標回数（空欄＝目標なし）。
     * groupShiftApt が未初期化/不揃いでも G×K に正規化してから設定する。
     */
    fun setGroupApt(state: MagiState, g: Int, k: Int, value: String): MagiState {
        if (g !in state.groups.indices) return state
        val kCount = state.shifts.size
        if (k !in 0 until kCount) return state
        val grid = MutableList(state.groups.size) { gi ->
            val row = state.groupShiftApt.getOrNull(gi) ?: emptyList()
            MutableList(kCount) { kk -> row.getOrNull(kk) ?: "" }
        }
        grid[g][k] = value.trim()
        return state.copy(groupShiftApt = grid)
    }

    /**
     * [apt強制リセット] グループ別シフトの適切回数(groupShiftApt)を全て空欄(=目標なし)に戻す。
     * G×K に正規化したうえで全セルを "" にする。apt 由来のソフト違反は消えるが、
     * 担当ON/OFF(groupShift)・回数レンジ・勤務表・シフト/グループ定義は一切変更しない。
     */
    fun resetGroupApt(state: MagiState): MagiState {
        val grid = List(state.groups.size) { List(state.shifts.size) { "" } }
        return state.copy(groupShiftApt = grid)
    }

    fun setUse2(state: MagiState, on: Boolean): MagiState = state.copy(use2Patterns = on)

    // ---- append (low-risk dimension change, no re-indexing) ------------------

    /** Add a shift (index K). Existing schedule/wishes indices stay valid; groupShift/apt gain a column. */
    /**
     * [3.410.0/W-01・W-02] 記号がすでに他の行で使われているか。**追加と改名の入口で使う**。
     *
     * 制約（cons1/2/3系/41/42）はシフト・群を**記号の文字列**で参照するので、既存の記号へ改名すると
     * `renameShiftInConstraints` が旧記号の行を新記号へ一括置換し、**別の行のルールと合流する**。
     * しかもこの合流は改名し直しても戻らない（戻すと相手側のルールまで巻き添えで改名される）＝
     * 取り返しがつかない。検査8（3.106.0）は事後に「重複しています」と警告するが、そのときには
     * もう合流が済んでいる。3.403.0 で「下限>上限」を入力時に止めたのと同じ理由で、ここで止める。
     *
     * 比較は `trim()` 込み（P-11: `Problem.shiftIdxOf` は完全一致・CSV 照合の `firstWinsMap` は trim と
     * 揺れているので、**そもそも紛らわしい組を作らせない**方向へ倒す）。
     *
     * @param exceptIndex 改名では自分自身を除く（自分と同じ記号のままの確定を拒否しない）。
     */
    fun symbolCollides(existing: List<String>, kigou: String, exceptIndex: Int = -1): Boolean {
        val k = kigou.trim()
        if (k.isEmpty()) return false
        return existing.withIndex().any { (i, x) -> i != exceptIndex && x.trim() == k }
    }

    /**
     * [3.429.0/R-03] シフト削除の確認ダイアログへ渡す影響件数。`Problem.shiftIdxOf` と同じ厳密一致(==)で
     * 数える（trim なし＝評価時の解決と完全に同じ基準）。読取専用・カウントのみ＝評価/削除の挙動には触れない。
     * 削除後にどう振る舞うか（`_unresolvedRows` で無言除外を可視化＝3.320.0）は不変。ここは**削除する前に**
     * 何件へ影響するかを見せるだけ。
     */
    fun shiftRefCount(state: MagiState, kigou: String): Int {
        var n = 0
        n += state.cons1.count { it.shiftKigou == kigou }
        n += state.cons2.count { it.shiftKigou == kigou }
        n += (state.cons3 + state.cons3n + state.cons3m + state.cons3mn).count { row -> row.pattern.any { it == kigou } }
        n += state.cons41.count { it.shiftKigou == kigou }
        n += state.cons42.count { it.s1Kigou == kigou || it.s2Kigou == kigou }
        n += state.cons41s.count { it.shiftKigou == kigou }
        n += state.cons42s.count { it.s1Kigou == kigou || it.s2Kigou == kigou }
        n += state.cons3w.count { it.wishKigou == kigou || it.prevKigou == kigou }
        n += state.consGap.count { it.shiftKigou == kigou }
        n += state.consFreeDay.count { kigou in it.shifts }
        n += state.consAllHands.count { kigou in it.shifts }
        return n
    }

    /** 同上・グループ削除版（cons41/cons42 の groupKigou/g1Kigou/g2Kigou と consFreeDay・consAllHands のグループ＝スキル群は別分類のため対象外）。 */
    fun groupRefCount(state: MagiState, kigou: String): Int {
        var n = 0
        n += state.cons41.count { it.groupKigou == kigou }
        n += state.cons42.count { it.g1Kigou == kigou || it.g2Kigou == kigou }
        n += state.consFreeDay.count { it.groupKigou == kigou }
        n += state.consAllHands.count { it.groupKigou == kigou }
        return n
    }

    /** 同上・スキル群削除版（cons41s/cons42s の groupKigou/g1Kigou/g2Kigou）。 */
    fun skillGroupRefCount(state: MagiState, kigou: String): Int {
        var n = 0
        n += state.cons41s.count { it.groupKigou == kigou }
        n += state.cons42s.count { it.g1Kigou == kigou || it.g2Kigou == kigou }
        return n
    }

    fun addShift(state: MagiState, name: String, kigou: String, need1: String, need2: String, isRest: Boolean = false): MagiState {
        val shifts = state.shifts + Shift(name, kigou, need1, need2)
        val gs = state.groupShift.map { it + 0 }                 // new shift not allowed by default
        val apt = if (state.groupShiftApt.isEmpty()) state.groupShiftApt
        else state.groupShiftApt.map { it + "" }
        return applyRestRole(state.copy(shifts = shifts, groupShift = gs, groupShiftApt = apt), shifts.lastIndex, isRest)
    }

    /** Add a group (index G). groupShift/apt gain a row; staff group indices stay valid.
     *  [review #5] The new group is allowed the 休 (rest) shift so it passes validation
     *  (every group needs >=1 doable shift); otherwise add -> save -> reload would be rejected. */
    fun addGroup(state: MagiState, name: String, kigou: String): MagiState {
        val k = state.shifts.size
        val rest = restShiftIndex(state)
        val groups = state.groups + Group(name, kigou)
        // 休みの役割が無ければ先頭シフトを担当にする（全 OFF のグループは保存後の読み込みで拒否される）。
        val allow = rest ?: 0
        val gs = state.groupShift + listOf(List(k) { idx -> if (idx == allow) 1 else 0 })
        val apt = if (state.groupShiftApt.isEmpty()) state.groupShiftApt
        else state.groupShiftApt + listOf(List(k) { "" })
        return state.copy(groups = groups, groupShift = gs, groupShiftApt = apt)
    }

    /**
     * 空きマスを埋めるシフト index（[3.418.0] 新職員の行・伸ばした日・消したシフトのマス）。
     *
     * [3.418.0] 旧: 埋める側は一律 `restShiftIndex` で、**その職員がそのシフトを担当できるかを見て
     * いなかった**。担当可否から休を外した群（UI の担当可否チップで実際にできる操作）に職員を足す／
     * 期間を伸ばす／シフトを消すと、**埋めたマス全部が groupViol(HARD)** になった
     * （31日なら1クリックで必須違反31件）。最適化を回せば `hf67HardRepair` が正規化するが、
     * その前に画面が真っ赤になる＝利用者には理由が分からない。
     *
     * 休を担当できるならそのまま休（需要が無く「まだ決めていない」を表すのに最も無難で、実データ3件は
     * 全群が休を担当できるため**挙動は変わらない**）。できなければ、その群が担当できる先頭のシフト。
     * どちらも無い（担当可能シフトが1つも無い群）なら休へ倒す＝ここで throw すると、その不整合を
     * 直しに来た編集操作そのものがクラッシュする。この state は検査2k/2l が別途指摘する。
     *
     * [3.419.0] 判断そのものは [fillShiftIndex] が唯一の持ち場（`Problem.initialAssignment` と規則を
     * 共有する）。ここは `groupShift` の 1/0 行を担当可能 index の配列へ直すだけの入口。
     */
    /** [3.442.0/H3] CSV取込(`ScheduleCsvBridge.parseUpsert`)も同じ判断を読むため internal 化した。
     *  写すと必ず片方が取り残される（3.418.0/3.419.0 でこの規則を1箇所へ寄せたのと同じ理由）。 */
    // [3.603.0] rest は null 許容（休が無い設定）。groupShiftRow が無いときの `?: rest` は
    //   休が無いと -1 になり得るが、この経路は「担当可能シフトが1つも無い群」向けの最終手段で、
    //   その不整合は検査2k/2l が別途指摘する（上のコメント方針どおり throw しない）。
    internal fun fillShift(groupShiftRow: List<Int>?, rest: Int?): Int {
        if (groupShiftRow == null) return rest ?: -1
        val allowed = groupShiftRow.indices.filter { groupShiftRow[it] == 1 }.toIntArray()
        return fillShiftIndex(allowed, rest)
    }

    /** Add a staff (index S). The working schedule gains a row of the group's fill shift.
     *  [3.329.0/外部レビュー H-01] 旧コメントは「休/idx0」と両者を同一視していたが、**休は記号で解決する**
     *  （`restShiftIndex`）。休が先頭でないデータでは、新しい職員の空き日が丸ごと勤務シフトになっていた。 */
    fun addStaff(state: MagiState, sched: Array<IntArray>, name: String, groupIdx: Int): Ws1Result {
        val t = if (sched.isNotEmpty()) sched[0].size else state.dayCount
        val gi = groupIdx.coerceIn(0, (state.groups.size - 1).coerceAtLeast(0))
        val staff = state.staff + Staff(name, gi, id = nextStaffId(state.staff))
        val fill = fillShift(state.groupShift.getOrNull(gi), restShiftIndex(state))
        val newSched = copyGrid(sched) + IntArray(t) { fill }
        val ns = state.copy(staff = staff)
        return Ws1Result(withSchedule(ns, newSched), newSched)
    }

    // ---- period consistency ----------------------------------------------------

    /**
     * [3.486.0] `endDate` を `startDate + 日数 - 1` に揃える（読込時の正規化）。
     * 構造検証は勤務表の行列サイズしか見ず、`endDate` が日数と食い違うファイルもそのまま通っていた
     * （エンジンは startDate + 日 index で動くので評価は変わらないが、設定画面・ログ・CSV の期間表示が矛盾する）。
     * `startDate` が日付として読めない／日数が 0 のときは触らない（検証側が別途拒否する）。
     */
    fun normalizeEndDate(state: MagiState): MagiState {
        if (state.dayCount <= 0) return state
        val expected = runCatching {
            LocalDate.parse(state.startDate).plusDays((state.dayCount - 1).toLong()).toString()
        }.getOrNull() ?: return state
        return if (state.endDate == expected) state else state.copy(endDate = expected)
    }

    /**
     * [3.488.0] `startDate` が `YYYY-MM-DD` として読めなければ理由を返す（読込検証用）。
     * 旧: 検証していなかったため、読めない日付でも読込でき、[Problem.dow0] が黙って 0（日曜）へ落ちて
     * 曜日平準化・曜日単位の修復・違反評価が実際のカレンダーと食い違っていた。
     */
    fun startDateError(state: MagiState): String? =
        if (runCatching { LocalDate.parse(state.startDate) }.isSuccess) null
        else "startDate が日付として読めません（YYYY-MM-DD 形式で指定してください: \"${state.startDate}\"）"

    /** 回数の設定（個人の下限・上限、個人の合計の目標）の上限。これを超える値は期間（最長 31 日）に対して意味がなく、
     *  30 名×12 シフトが全部この値で下限割れしても SOFT は約 4.3 億＝辞書式パックの桁（[SCORE_HARD_UNIT]）に届かない。 */
    const val COUNT_SETTING_MAX = 10_000

    /**
     * 回数の設定が [COUNT_SETTING_MAX] を超えていれば理由を返す（実行前の検証用）。超えると SOFT が HARD の桁へ繰り上がり、
     * 差分評価が必須違反の数を取り違える（2026-10-24 の外部レビューの指摘を下限 1 億で再現）。
     */
    fun countSettingError(state: MagiState): String? {
        fun big(v: String) = v.trim().toLongOrNull()?.let { it > COUNT_SETTING_MAX } == true
        state.staffRange.entries.firstOrNull { (_, r) -> big(r.lo) || big(r.hi) }?.let { (k, r) ->
            return "staffRange[$k] の回数（${r.lo}〜${r.hi}）が大きすぎます（$COUNT_SETTING_MAX 以下にしてください）"
        }
        state.cons2.firstOrNull { big(it.count) }?.let { return "cons2（${it.shiftKigou}）の回数 ${it.count} が大きすぎます（$COUNT_SETTING_MAX 以下にしてください）" }
        return null
    }

    /**
     * [3.488.0] `groupShiftApt` を G×K に揃える（読込時の正規化）。空配列・行不足は空欄＝目標なしで埋め、
     * 余分な列は落とす。列不足の行も同じ規則で埋めるが、読込経路では先に validate が拒否するため
     * 実際に通るのは空配列・行不足だけ（3.491.0 で注記）。既に G×K なら同じ state を返す。読む側（[Problem] は
     * `getOrNull`）は添字を守っているが、境界を1か所に寄せて以後の読み手が同じ穴を踏まないようにする。
     */
    fun normalizeGroupShiftApt(state: MagiState): MagiState {
        val g = state.groupCount; val k = state.shiftCount
        if (state.groupShiftApt.size == g && state.groupShiftApt.all { it.size == k }) return state
        val grid = List(g) { gi -> val row = state.groupShiftApt.getOrNull(gi); List(k) { kk -> row?.getOrNull(kk) ?: "" } }
        return state.copy(groupShiftApt = grid)
    }

    // ---- period resize -------------------------------------------------------

    /** Resize the period to [newT] days: schedule columns padded with 休 or truncated;
     *  out-of-range needDay/wishes dropped; endDate recomputed from startDate.
     *  [3.329.0/外部レビュー H-01] 追加された日も休の**記号解決**で埋める（旧: index 0 直書き）。 */
    fun resizeDays(state: MagiState, sched: Array<IntArray>, newT: Int): Ws1Result {
        val t = newT.coerceIn(1, 31)
        val rest = restShiftIndex(state)
        val newSched = Array(sched.size) { i ->
            // [3.418.0] 伸ばした日も**その職員の群が担当できる**シフトで埋める（旧: 一律 休）。
            val fill = fillShift(state.groupShift.getOrNull(state.staff.getOrNull(i)?.groupIdx ?: -1), rest)
            IntArray(t) { j -> if (j < sched[i].size) sched[i][j] else fill }
        }
        fun dayOf(key: String) = key.split(",").getOrNull(1)?.toIntOrNull() ?: -1
        val need1 = state.needDay1.filterKeys { dayOf(it) in 0 until t }
        val need2 = state.needDay2.filterKeys { dayOf(it) in 0 until t }
        val wishes = state.wishes.filterKeys { dayOf(it) in 0 until t }
        val end = runCatching { LocalDate.parse(state.startDate).plusDays((t - 1).toLong()).toString() }
            .getOrDefault(state.endDate)
        // 拡張希望の日は日付で持つ＝期間の外へ出た日を落とし、日が残らない件は消す。
        val start = runCatching { LocalDate.parse(state.startDate) }.getOrNull()
        val ext = state.extWishes.map { e -> e.copy(days = e.days.filter { d ->
            val j = start?.let { s0 -> runCatching { java.time.temporal.ChronoUnit.DAYS.between(s0, LocalDate.parse(d)).toInt() }.getOrNull() }
            j != null && j in 0 until t }) }.filter { it.days.isNotEmpty() }
        val ns = state.copy(needDay1 = need1, needDay2 = need2, wishes = wishes, endDate = end,
            manualPins = state.manualPins.filter { it.day in 0 until t }, extWishes = ext)
        return Ws1Result(withSchedule(ns, newSched), newSched)
    }

    // ---- remove (re-indexing; verified against a numeric prototype) ----------

    /** Remap a "a,b"-keyed map after removing index [removed] from axis 0 (a) or axis 1 (b):
     *  drop keys whose axis index == removed, decrement those greater. */
    private fun <V> reindexKeys(m: Map<String, V>, axis: Int, removed: Int): Map<String, V> {
        val out = LinkedHashMap<String, V>()
        for ((key, v) in m) {
            val parts = key.split(",")
            val a = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val b = parts.getOrNull(1)?.toIntOrNull() ?: continue
            var idx = if (axis == 0) a else b
            if (idx == removed) continue
            if (idx > removed) idx -= 1
            out[if (axis == 0) "$idx,$b" else "$a,$idx"] = v
        }
        return out
    }

    // [3.392.0] `canRemoveGroup` を削除した。**呼出0のうえ [removeGroup] の実挙動と矛盾**していた
    //   （「所属者がいたら削除不可」と返すが、removeGroup は所属者を先頭グループへ移して削除する）。
    //   実際の可否判定は UI が使う `MagiViewModel.ws1CanRemoveGroup`（2グループ以上あれば可）。
    //   名前が「削除できるか」なので、将来この関数を信じた呼出側は逆の答えを受け取る＝
    //   このリポジトリが繰り返し踏んだ「写した側だけ取り残される」型の地雷だった。

    /** Remove shift [k]: drop the shift; schedule cells ==k -> the post-deletion default shift
     *  (削除後一覧の「休」があればそれ、無ければ担当可能な先頭シフトへ＝[fillShift]), >k decremented;
     *  wish values ==k dropped, >k decremented; groupShift/apt lose column k; needDay (axis k) and
     *  staffRange (axis k) re-indexed. Constraints referencing the removed kigou simply stop
     *  resolving (kept verbatim). No-op only if it's the last remaining shift（[3.416.0/方針「休は通常の
     *  シフト定義」] 旧: 休シフト自体の削除も禁止していたが撤廃済み）. */
    /** シフト [k] を消すと担当できるシフトが無くなるグループの index（無ければ null）。 */
    fun groupLeftWithoutShift(state: MagiState, k: Int): Int? =
        state.groupShift.indexOfFirst { row -> row.filterIndexed { i, _ -> i != k }.none { it == 1 } }.takeIf { it >= 0 }

    fun removeShift(state: MagiState, sched: Array<IntArray>, k: Int): Ws1Result {
        if (k !in state.shifts.indices || state.shifts.size <= 1) return Ws1Result(state, sched)
        // 唯一の担当シフトを消すと、そのグループの職員は担当ゼロ＝読み込みで拒否される状態になる。
        if (groupLeftWithoutShift(state, k) != null) return Ws1Result(state, sched)
        val shifts = state.shifts.filterIndexed { i, _ -> i != k }
        // [3.416.0/方針「休は通常のシフト定義」] 旧: 休シフト自体の削除を no-op で禁止（3.106.0）していたが
        //   撤廃＝休も他シフトと同じ編集規則。削除セルの行き先は**削除後の一覧**で解決した既定シフト
        //   （「休」があればそれ、無ければ先頭）。k が休以外なら旧 newRest（削除後の休index追従＝3.106.0 の
        //   本体であるハードコード0バグの修正）と厳密に一致し、k が休自身でも範囲内の正しい既定へ落ちる
        //   （旧式 `rest>k ? rest-1 : rest` は k==rest のとき削除済みindexを指し、末尾削除では範囲外だった）。
        //   [P10] 記号比較は `restShiftIndex` の唯一の持ち場に委譲（削除後の一覧を渡すだけ）。
        val newRest = restShiftIndex(state.copy(shifts = shifts))
        val gs = state.groupShift.map { row -> row.filterIndexed { i, _ -> i != k } }
        val apt = if (state.groupShiftApt.isEmpty()) state.groupShiftApt
        else state.groupShiftApt.map { row -> row.filterIndexed { i, _ -> i != k } }
        val newSched = Array(sched.size) { r ->
            // [3.418.0] 消したシフトのマスも**その職員の群が担当できる**シフトへ（旧: 一律 休）。
            //   担当可否は列を消したあとの `gs` で見る（index がずれているため）。
            val fill = fillShift(gs.getOrNull(state.staff.getOrNull(r)?.groupIdx ?: -1), newRest)
            IntArray(sched[r].size) { j -> val v = sched[r][j]; if (v == k) fill else if (v > k) v - 1 else v }
        }
        val wishes = LinkedHashMap<String, Int>()
        for ((key, v) in state.wishes) { if (v == k) continue; wishes[key] = if (v > k) v - 1 else v }
        // [#41] 消したシフトの手動固定は外す（マスは上の埋めシフトへ変わる）。
        val pins = state.manualPins.filter { it.shift != k }.map { if (it.shift > k) it.copy(shift = it.shift - 1) else it }
        // 拡張希望: 消したシフトの記号を禁止集合から外し、禁止が残らない件は消す。
        val ext = state.extWishes.map { e -> e.copy(shifts = e.shifts.filter { it != state.shifts[k].kigou }) }.filter { it.shifts.isNotEmpty() }
        val ns = state.copy(
            shifts = shifts, groupShift = gs, groupShiftApt = apt, wishes = wishes, manualPins = pins, extWishes = ext,
            // 消したシフトの表示色は残さない（同じ記号で作り直したシフトが黙って引き継がないように）。
            shiftColors = state.shiftColors - state.shifts[k].kigou,
            needDay1 = reindexKeys(state.needDay1, 0, k),
            needDay2 = reindexKeys(state.needDay2, 0, k),
            staffRange = reindexKeys(state.staffRange, 1, k),
        )
        return Ws1Result(withSchedule(ns, newSched), newSched)
    }

    /** "a,b" キーの片方の軸で index [x] と [y] を入れ替える（[reindexKeys] の並び替え版）。 */
    private fun <V> swapKeys(m: Map<String, V>, axis: Int, x: Int, y: Int): Map<String, V> {
        val out = LinkedHashMap<String, V>()
        for ((key, v) in m) {
            val parts = key.split(",")
            val a = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val b = parts.getOrNull(1)?.toIntOrNull() ?: continue
            val idx = swapIdx(if (axis == 0) a else b, x, y)
            out[if (axis == 0) "$idx,$b" else "$a,$idx"] = v
        }
        return out
    }

    private fun swapIdx(v: Int, x: Int, y: Int): Int = when (v) { x -> y; y -> x; else -> v }

    /** [3.515.3] 職員 [i] を隣（[i]+[dir]）と入れ替える。勤務行・希望・個人の回数（軸 i）が追従。
     *  範囲外は同じ state を返す（呼出側は === で no-op を検知）。 */
    fun moveStaff(state: MagiState, sched: Array<IntArray>, i: Int, dir: Int): Ws1Result {
        val j = i + dir
        if (i !in state.staff.indices || j !in state.staff.indices || i == j) return Ws1Result(state, sched)
        val staff = state.staff.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
        val arr = copyGrid(sched).also { if (i < it.size && j < it.size) { val t = it[i]; it[i] = it[j]; it[j] = t } }
        val ns = state.copy(
            staff = staff,
            wishes = swapKeys(state.wishes, 0, i, j),
            staffRange = swapKeys(state.staffRange, 0, i, j),
            manualPins = state.manualPins.map { it.copy(staff = swapIdx(it.staff, i, j)) },
            extWishes = state.extWishes.map { it.copy(staff = swapIdx(it.staff, i, j)) },
        )
        return Ws1Result(withSchedule(ns, arr), arr)
    }

    /** [3.515.3] シフト [k] を隣（[k]+[dir]）と入れ替える。担当可否・群目標の列、勤務表/希望の値、
     *  個人の回数（軸 k）、日別必要人数（軸 k）が追従。記号で参照するもの（制約行・表示色・休の解決）は不変。 */
    fun moveShift(state: MagiState, sched: Array<IntArray>, k: Int, dir: Int): Ws1Result {
        val k2 = k + dir
        if (k !in state.shifts.indices || k2 !in state.shifts.indices || k == k2) return Ws1Result(state, sched)
        val shifts = state.shifts.toMutableList().also { val t = it[k]; it[k] = it[k2]; it[k2] = t }
        fun <T> swapCols(rows: List<List<T>>): List<List<T>> = rows.map { row ->
            if (k < row.size && k2 < row.size) row.toMutableList().also { val t = it[k]; it[k] = it[k2]; it[k2] = t } else row
        }
        val arr = Array(sched.size) { r -> IntArray(sched[r].size) { c -> swapIdx(sched[r][c], k, k2) } }
        val wishes = LinkedHashMap<String, Int>()
        for ((key, v) in state.wishes) wishes[key] = swapIdx(v, k, k2)
        val ns = state.copy(
            shifts = shifts, groupShift = swapCols(state.groupShift), groupShiftApt = swapCols(state.groupShiftApt),
            wishes = wishes,
            manualPins = state.manualPins.map { it.copy(shift = swapIdx(it.shift, k, k2)) },
            needDay1 = swapKeys(state.needDay1, 0, k, k2),
            needDay2 = swapKeys(state.needDay2, 0, k, k2),
            staffRange = swapKeys(state.staffRange, 1, k, k2),
        )
        return Ws1Result(withSchedule(ns, arr), arr)
    }

    /** [3.515.6] グループ [g] を隣（[g]+[dir]）と入れ替える。担当可否・群目標の行（軸 g）、職員の所属
     *  (`groupIdx`) が追従。勤務表・希望は無変化＝[moveStaff]/[moveShift] と違い MagiState を返す（[removeGroup] と同形）。 */
    fun moveGroup(state: MagiState, g: Int, dir: Int): MagiState {
        val g2 = g + dir
        if (g !in state.groups.indices || g2 !in state.groups.indices || g == g2) return state
        val groups = state.groups.toMutableList().also { val t = it[g]; it[g] = it[g2]; it[g2] = t }
        val groupShift = state.groupShift.toMutableList().also {
            if (g < it.size && g2 < it.size) { val t = it[g]; it[g] = it[g2]; it[g2] = t }
        }
        val groupShiftApt = if (state.groupShiftApt.isEmpty()) state.groupShiftApt
        else state.groupShiftApt.toMutableList().also {
            if (g < it.size && g2 < it.size) { val t = it[g]; it[g] = it[g2]; it[g2] = t }
        }
        val staff = state.staff.map { s ->
            when (s.groupIdx) { g -> s.copy(groupIdx = g2); g2 -> s.copy(groupIdx = g); else -> s }
        }
        return state.copy(groups = groups, groupShift = groupShift, groupShiftApt = groupShiftApt, staff = staff)
    }

    /** Remove staff [i]: drop the staff and its schedule row; wishes/staffRange (axis i)
     *  re-indexed. No-op if only one staff remains. */
    fun removeStaff(state: MagiState, sched: Array<IntArray>, i: Int): Ws1Result {
        if (i !in state.staff.indices || state.staff.size <= 1) return Ws1Result(state, sched)
        val staff = state.staff.filterIndexed { idx, _ -> idx != i }
        val newSched = ArrayList<IntArray>(sched.size - 1)
        for (r in sched.indices) if (r != i) newSched.add(sched[r].copyOf())
        val arr = newSched.toTypedArray()
        val ns = state.copy(
            staff = staff,
            wishes = reindexKeys(state.wishes, 0, i),
            staffRange = reindexKeys(state.staffRange, 0, i),
            manualPins = state.manualPins.filter { it.staff != i }.map { if (it.staff > i) it.copy(staff = it.staff - 1) else it },
            extWishes = state.extWishes.filter { it.staff != i }.map { if (it.staff > i) it.copy(staff = it.staff - 1) else it },
        )
        return Ws1Result(withSchedule(ns, arr), arr)
    }

    /** Remove group [g]: allowed whenever 2+ groups exist. groupShift/apt lose the row; staff in
     *  the removed group are reassigned to the first remaining group (new index 0); staff group
     *  indices > g are decremented (skillIdx preserved). Constraints referencing the removed
     *  group kigou simply stop resolving. */
    fun removeGroup(state: MagiState, g: Int): MagiState {
        if (g !in state.groups.indices || state.groups.size <= 1) return state
        val groups = state.groups.filterIndexed { idx, _ -> idx != g }
        val gs = state.groupShift.filterIndexed { idx, _ -> idx != g }
        val apt = if (state.groupShiftApt.isEmpty()) state.groupShiftApt
        else state.groupShiftApt.filterIndexed { idx, _ -> idx != g }
        val staff = state.staff.map { s ->
            val ni = when {
                s.groupIdx == g -> 0          // 所属者は先頭グループへ移動
                s.groupIdx > g -> s.groupIdx - 1
                else -> s.groupIdx
            }
            if (ni == s.groupIdx) s else s.copy(groupIdx = ni)
        }
        return state.copy(groups = groups, groupShift = gs, groupShiftApt = apt, staff = staff)
    }

    /**
     * [backlog#38] スキル群を末尾に足す。**0 件から最初の 1 群を作るときだけ先に全員を `-1`（未所属）にする**＝群が 0 件の間の
     * `skillIdx` は採点に効かず、既定 0 の頃に保存された 0 は「先頭を選んだ」と区別できない（そのまま足すと全員が所属した扱い）。
     * 群が 1 件以上あるときの値は明示の割当として触らない。
     */
    fun addSkillGroup(state: MagiState, name: String, kigou: String): MagiState {
        val staff = if (state.skillGroups.isEmpty()) state.staff.map { it.copy(skillIdx = -1) } else state.staff
        return state.copy(skillGroups = state.skillGroups + Group(name, kigou), staff = staff)
    }

    /**
     * [3.330.0/外部レビュー] スキル群 [g] を削除する。担当グループの [removeGroup] と対になる操作で、
     * これまで ViewModel 側に手書きされていた（Android 依存＝テストできなかった）ので同じ置き場へ移す。
     *
     * **所属者は `-1`（未所属）へ**。3.328.0 まで `0`（先頭の群）へ寄せており、
     *  - 無関係な先頭の群の制約が黙って掛かる
     *  - 最後の1群を消すと全員 0 になり、あとで群を1つ足すと全員がそこに所属した扱いになる
     * という2つの取り違えを起こしていた（3.70.0 が「(なし)=-1」を正規の値として用意済み）。
     * 後ろの群は1つ詰める。残った `cons41s`/`cons42s` の参照外れは `Problem` 解決時に無視される。
     */
    fun removeSkillGroup(state: MagiState, g: Int): MagiState {
        if (g !in state.skillGroups.indices) return state
        val skillGroups = state.skillGroups.filterIndexed { idx, _ -> idx != g }
        val staff = state.staff.map { s ->
            val ni = when {
                s.skillIdx == g -> -1          // 所属していた群が無くなった＝未所属
                s.skillIdx > g -> s.skillIdx - 1
                else -> s.skillIdx
            }
            if (ni == s.skillIdx) s else s.copy(skillIdx = ni)
        }
        return state.copy(skillGroups = skillGroups, staff = staff)
    }
}
