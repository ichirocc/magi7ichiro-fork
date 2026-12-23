package com.magi.app.ui

import com.magi.app.model.MagiState
import com.magi.app.ui.AiMeaning.FINE
import com.magi.app.ui.AiMeaning.FIRMLY
import com.magi.app.ui.AiMeaning.GAP
import com.magi.app.ui.AiMeaning.SAME_DAY
import com.magi.app.ui.AiMeaning.SOFT
import com.magi.app.ui.AiMeaning.SOFTISH
import com.magi.app.ui.AiMeaning.SOFTLY
import com.magi.app.ui.AiMeaning.STREAK
import com.magi.app.ui.AiMeaning.ask
import com.magi.app.ui.AiMeaning.groupsIn
import com.magi.app.ui.AiMeaning.named
import com.magi.app.ui.AiMeaning.negates
import com.magi.app.ui.AiMeaning.no
import com.magi.app.ui.AiMeaning.note
import com.magi.app.ui.AiMeaning.ok
import com.magi.app.ui.AiOrders.Form
import com.magi.app.ui.AiOrders.Order
import com.magi.app.ui.AiOrders.Run

/**
 * 並び（禁止・回避・守るとよい）の行を、利用者の文の言い方と照らす（3.727.168、AI は使わない）。文で言った並びと続け方は [AiOrders] が読む。
 * 種類・強さ・順・日数は**文**で決め、AI の行は「その話が出た」手がかりにする: 文が言い切っていれば文のとおりに入れ、読みが分かれるときだけ、文に近い札から並べて聞く。入れ先の無い決まりは案内する。
 */
internal object AiSequence {
    /** 並びの行の種類（行の先頭の語）と、画面での名前。 */
    val KINDS = setOf("禁止", "回避", "守る")
    fun title(word: String) = when (word) { "回避" -> "回避の並び"; "守る" -> "守るとよい並び"; else -> "禁止の並び" }

    private const val TO_BEFORE = "「前の日」を決める決まりは入れられません（「守るとよい並び」が決めるのは、先頭のシフトの次の日だけです）。前の日に入れたくないシフトを「○○の次の日に △△ は入れない」のように言い直してください"
    private const val TO_STREAK = "「2 日続いたら」「2 回目の後」のような条件の付いた決まりは入れられません（「守るとよい並び」は、先頭のシフトを入れた日ごとに効きます）。入れたくないシフトのほうを「○○が 2 日続いた次の日に △△ は入れない」のように言い直すと入ります"
    private const val TO_FAR = "並びの決まりは、続いた日にだけ効きます（2 日後・翌々日だけは決められません）。間の日のシフトも決まっていれば「○○、休み、△△ と続けて入れない」のように言い直すと入ります"
    private const val TO_MUST = "「守るとよい並び」は、できるだけ守る決まりです。必ず守りたいときは「○○の次の日に △△ は入れない」と、入れたくないシフトのほうを言い直してください（「禁止の並び」に入ります）"
    private const val NOT_A_RULE = "文では、この並びを決まりにしてほしいとは言っていません（「してもいい」「大丈夫」や、今の様子の話のようです）"
    private const val TO_SHORT = "並びの決まりは 5 日分までです（続けてよいのは 4 日まで・続けるなら 5 日以上まで）"
    private const val TO_TERM = "並び・間隔の決まりは、期間を決めて入れられません（データの期間のどの日にも効きます）。その日だけの休み・シフトは、勤務表の下の「希望の一括操作」で希望として入れます"

    // ---- 文で言った並びを、どうしたいか ----

    /** 入れない・そうしたい・決まりにしない話（してもよい・今の様子や起きたことの報告）・言っていない。 */
    enum class Stance { BAN, WANT, FREE, NONE }

    /** いやがる言い方（「1 日だけは嫌」「2 日だけはちょっとね」）。 */
    fun dislikes(c: String): Boolean = DISLIKES.containsMatchIn(AiMeaning.masked(c))
    /** 入れない・いやがる言い方か。 */
    fun refuses(c: String): Boolean = negates(c) || REFUSED.containsMatchIn(c) || CONTRAST.containsMatchIn(c) || dislikes(c)

    /** 「入れても問題になりません」「2日続けて入れて大丈夫」と、してもよいと言っている話 [c] か。 */
    fun allows(c: String): Boolean = ALLOWS.containsMatchIn(c)

    /** 並び [o] の言い切り: 続け方の話（「…は休みね、三日はなしで」）の手前まで。「…って言う子もいますけど、入れないで」は、逆接の後ろ。 */
    private fun tail(h: AiInput.Heard, o: Order): String {
        val t = o.tail.take(h.orders.runs.filter { it.line == o.line && it.from > o.tailAt && it.from < o.to }.minOfOrNull { it.from - o.tailAt } ?: o.tail.length).let { t -> t.lastIndexOf('、').let { n -> if (n >= 0 && t.substring(n + 1).let { NEXT_RULE.matches(it) || NEXT_WHO.containsMatchIn(it) && h.raw.names(it) }) t.substring(0, n) else t } }
        return REFERS.replace(AGAINST.findAll(t).lastOrNull()?.let { t.substring(it.range.last + 1) }?.takeIf(PLACED::containsMatchIn) ?: t, "")
    }

    /** 言い切り [t] の、そのシフトの話だけ（「休みで、ほかのシフトは入れない」「休み（それ以外は不可）」の「ほかの…」は、そのシフトの話ではない）。 */
    private fun own(t: String) = OTHERS.find(t)?.let { t.substring(0, it.range.first) } ?: t
    /** 言い切り [t] で、そのシフトのほかは入れないと言っているか。 */
    private fun lonely(t: String) = OTHERS.find(t)?.let { refuses(t.substring(it.range.last + 1)) } == true

    /** 並べただけの行（「・夜勤→日勤」）の見出し: 同じ行の頭（「禁止：夜勤→日勤」）と、上の、シフトを言わないいちばん近い文。 */
    private fun headings(h: AiInput.Heard, line: Int, part: String, from: Int): List<String> {
        val lines = h.orders.lines
        val above = (line - 1 downTo 0).firstOrNull { h.raw.shiftsSaid(lines[it]).isEmpty() }?.takeIf { lines.take(line).none(h.raw::names) }
        return listOfNotNull(part.substring(0, from).takeIf { it.isNotEmpty() }, above?.let(lines::get))
    }
    private fun headings(h: AiInput.Heard, o: Order) = headings(h, o.line, o.part, h.orders.orders.first { it.line == o.line }.from)
    private fun banned(title: String) = BAN_TITLE.matches(title)
    /** 並び [ks] を、入れるとだけ言ったか（「日勤を入れる」「次の日は日勤」）。頼んではいない＝読めなかった見出しや後ろの文で、断っているかもしれない。 */
    fun bare(h: AiInput.Heard, ks: List<Int>): Boolean = h.orders.orders.filter { it.shifts == ks }.let { on -> on.isNotEmpty() && on.all { o -> own(tail(h, o)).let { JUST_ACT.matches(it) || NOTHING.matches(it) } } }
    /** 文 [part] の話を、見出し [heads] か、すぐ後ろの文（「これはやめてください」）で断っているか。 */
    private fun denied(h: AiInput.Heard, part: String, heads: List<String>) = heads.any(::banned) || h.raw.trailing { part in it }.firstOrNull()?.let(THAT_NOT::containsMatchIn) == true
    private fun wanted(title: String) = WANT_LINE.matches(title) || WANT_LEAD.containsMatchIn(title)

    /** 「X の次の日は」と、話の題として受けているか（後ろに何も言わなくても「Y にする」と読める）。「は」の無い「夜勤次の日休み」は、休みだけ。 */
    private fun topic(h: AiInput.Heard, o: Order) = FIRM_WANT.replace(USUAL.replace(o.link ?: step(h, o) ?: o.part.substring(o.open, o.from), ""), "").let { TOPIC.containsMatchIn(it) || BARE_DAY.containsMatchIn(it) && h.orders.rests(o.shifts.last()) } || o.implied || AiOrders.RESTED.containsMatchIn(o.part.substring(0, o.tailAt))

    /** 続けて言った並び（「夜勤の次の日は休み、その次の日も休み」）の、最後のつなぎ。 */
    private fun step(h: AiInput.Heard, o: Order): String? = o.part.substring(o.from, maxOf(o.from, o.tailAt)).let { s -> h.raw.shiftsAt(s).takeIf { it.size > 2 && o.form == Form.NEXT && o.day == null }?.let { ws -> s.substring(ws[ws.size - 2].to, ws.last().from) } }

    /** 頼みを言い切った後ろの、わけ・付け足し（「休みにしてください、体がきついので」「休み（きついので）」「休みにして、残業もなしで」）を外した言い切り。後ろで言い直した話（「…してください、は無しで」）は、そのまま。 */
    private fun request(h: AiInput.Heard, o: Order, t: String): String {
        val n = t.indexOfFirst { it in "、,(" }; if (n < 0) return t
        val head = t.substring(0, n); val rest = t.substring(n + 1); val off = h.orders.rests(o.shifts.last())
        if (!WANT_TAIL.matches(head) || TURNS.containsMatchIn(rest) || NEVER_MIND.containsMatchIn(rest)) return t
        return if (REQUESTED.containsMatchIn(head) || REASON.containsMatchIn(rest) && (off || head.isNotEmpty()) || off && (OWN_TALK.containsMatchIn(rest) && refuses(rest) || TIRED.containsMatchIn(rest))) head else t
    }

    fun stance(h: AiInput.Heard, o: Order): Stance {
        // 「遅番も同じ」は、前の並びと同じ
        o.like?.let { return stance(h, it) }
        // 「…なしで、まあ、できればでいいけど」「原則なしくらいでいいや」の「いい」は、強さの話
        val all = WEAK_FINE.replace(tail(h, o), "＿").let { if (o.times > 1) DAYS_OF.replace(it, "") else it }; val t = request(h, o, own(all).let { if (o.to < o.part.length) OR_ELSE.replace(it, "").removeSuffix("か") else it }); val said = if (o.to == o.part.length && t == all && h.raw.questioned(o.part)) "$t?" else t
        when (o.mark) { null -> {}; '×', '✕', '✖', '△' -> return Stance.BAN; else -> return if (negates(said)) Stance.BAN else if (OPEN.containsMatchIn(said)) Stance.FREE else Stance.WANT }
        // 「日勤以外なら…何を入れてもいい」「日勤を入れるくらいなら、遅番に」の日勤
        if (OUT.containsMatchIn(said)) return Stance.BAN
        // 「日勤以外で」「日勤以外を入れて」の日勤は入れない。「休み以外は入れない」の休みは、そうしたい話
        if (said.startsWith("以外")) return if (negates(said) || REFUSED.containsMatchIn(said)) Stance.WANT else Stance.BAN
        // 「夜勤のあと、遅番に入るまでは1日空けて」: すぐ次の日には入れない
        if (AiOrders.APART.containsMatchIn(said)) return Stance.BAN
        // その代わりに言った遅番は、いつもそうする決まりではない
        if (o.mid?.let(INSTEAD::containsMatchIn) == true) return Stance.FREE
        if (NEVER_MIND.containsMatchIn(said)) return Stance.FREE
        if (REPORT.containsMatchIn(said)) return if (h.raw.trailing { o.part in it }.any(NOT_AGAIN::containsMatchIn)) Stance.BAN else Stance.FREE
        // 「休みにならないことのないよう」「休みじゃない、というのは避けたい」
        if (TWICE_NOT.containsMatchIn(said) || KEPT.find(said)?.let { !negates(said.substring(0, it.range.first)) } == true) return Stance.WANT
        // 「休みなしで日勤はやめて」: 断っているのは、休みを抜くこと
        if (h.orders.rests(o.shifts.last()) && LEFT_OUT.matches(said) && o.part.substring(o.to).let { r -> h.raw.shiftsAt(r).firstOrNull()?.let { it.from == 0 && !r.startsWith("も", it.to) } == true && refuses(r) }) return Stance.WANT
        // 「夜勤の次の日の休みに会議を入れないで」「休みにして残業させないで」: 入れないのは、シフトではないもの
        if (OTHER_THING.containsMatchIn(said)) return Stance.NONE
        // 「入れないルールを作るか検討中です」
        if (UNDECIDED.containsMatchIn(said)) return Stance.FREE
        // 「休みにしないと困ります」「入れないようにしないといけない」
        OUGHT.find(said)?.let { return if (negates(said.substring(0, it.range.first))) Stance.BAN else Stance.WANT }
        EITHER_WAY.findAll(said).lastOrNull()?.let { if (!negates(said.substring(it.range.last + 1))) return Stance.FREE }
        // 「日勤を入れると、体を壊します」「日勤だと疲れが取れません」: 入れたときに起きる悪いことの話。良いことなら（「休みだと助かります」）そうしたい話、どちらとも言えなければ聞く
        if (HARM.containsMatchIn(said) && !ALLOWS.containsMatchIn(said)) return if (WAS.containsMatchIn(said)) Stance.NONE else Stance.BAN
        if (refuses(said)) return Stance.BAN
        if (OUTCOME.containsMatchIn(said)) return if (h.raw.trailing { o.part in it }.any(::refuses)) Stance.BAN else Stance.NONE
        // 「日勤にしません？」は誘い、「日勤を入れても問題になりません」「日勤は制限しません」は、決まりにしない話
        if (INVITED.containsMatchIn(said)) return Stance.WANT
        if (ALLOWS.containsMatchIn(said) || AiOrders.FREED.containsMatchIn(said) || LOOSELY.containsMatchIn(said) || ASKS.containsMatchIn(said)) return Stance.FREE
        // 「禁止事項」の見出しの下の「日勤を入れる」、「日勤を入れる。これはやめて」: 入れるとだけ言った話は、断っているのが見出しか次の文（「夜勤の翌日は休みとする」は、見出しの下でも休みにする話）
        if (!h.orders.rests(o.shifts.last()) && JUST_ACT.matches(said) && denied(h, o.part, headings(h, o))) return Stance.BAN
        // 「日勤を入れるのと、夜勤の3連続はやめて」: 並べた前の話も、後ろで断っている
        if (LISTED_ACT.matches(said) && !h.orders.rests(o.shifts.last())) return if (refuses(o.part.substring(o.to))) Stance.BAN else Stance.NONE
        if (NOTHING.matches(said)) return headings(h, o).let { hs -> if (hs.any(::banned)) Stance.BAN else if (hs.any(::wanted) || topic(h, o) && !o.hung) Stance.WANT else Stance.NONE }
        return if (WISHED.containsMatchIn(said)) Stance.WANT else Stance.NONE
    }

    // 「X の次の日は Y にする」の言い切り（[plain]）: X のすぐ前（「2回目の夜勤の次の日は」は違う）・つなぎ（[NEXT_PLAIN]）・前の話の続き（[MID_PLAIN]。「日勤を入れないで、休みに」）・Y の後ろ（[WANT_TAIL]）。ここに無い言い方は札で確かめる
    /** 並び [o] を「そうしたい」と言い切っているか（条件・理由・報告・どちらでもいい話ではない）。「守りたい並び」の見出しの下に並べた行も。 */
    fun plain(st: MagiState, h: AiInput.Heard, o: Order): Boolean {
        if (o.lead > 1 || o.far || o.loose || o.form == Form.BEFORE || stance(h, o) != Stance.WANT || o.mid?.let(OR_ELSE::containsMatchIn) == true) return false
        // 途中で変わる並び（「夜勤、休み、日勤」）は、言い切っていても日ごとの効き方を確かめる。画面の言葉（「守るとよい並び」）の見出しの下に書いたものは、そのまま
        if (o.shifts.drop(1).distinct().size != 1 && headings(h, o).none { "守るとよい並び" in it }) return false
        fun cut(c: String) = FIRM_WANT.replace(USUAL.replace(c, ""), "").trimStart('、', ',').let { if (o.times > 1) DAYS_OF.replace(it, "") else it }
        val said = own(tail(h, o)); val first = request(h, o, said).substringBefore('、'); val later = said.substring(first.length)
        // 「休みにしてほしいのは、遅番の次の日です」「休みを夜勤の翌日に入れる」と、相手を先に言う形: 先頭のシフトのすぐ前（「2回目の」「忙しい日の」）と、日の後ろを見る
        if (o.link == null && o.day != null) {
            val at = o.part.lastIndexOf(o.day); val seg = o.part.substring(o.from, maxOf(o.from, at)); val ws = h.raw.shiftsAt(seg)
            val between = if (ws.size < 2) "" else seg.substring(ws[ws.size - 2].to, ws.last().from)
            if (!SAID_FIRST.containsMatchIn(between) || o.tailAt < at && !AFTER_DAY.matches(o.part.substring(at + o.day.length))) return false
        }
        val before = ahead(h, o.part, o.from)
        if (WANT_WHY.containsMatchIn(first) || CONDITION.containsMatchIn(USUAL.replace(before, "")) || CONDITION.containsMatchIn(USUAL.replace(said, "")) || AFTER_ALL.containsMatchIn(USUAL.replace(later, ""))) return false
        val tail = cut(if (o.link == null && o.day != null) CLEFT_END.replace(first, "") else first).trim { it in AiOrders.MARKS }
        if (o.mark != null || headings(h, o).any(::wanted)) return tail.isEmpty() || WANT_TAIL.matches(tail)
        if (o.form != Form.NEXT) return false
        val day = o.link ?: o.day
        val link = cut(day ?: o.part.substring(o.open, o.from).takeIf(BARE_NEXT::matches) ?: return false)
        val head = USUAL.replace(o.part.substring(o.open, o.from), ""); val near = head.substring(head.indexOfLast { it in "、,。" } + 1)
        return (day == null || NEXT_PLAIN.matches(link) || ARROW.matches(link) && tail.isNotEmpty()) && WANT_TAIL.matches(tail) && (tail.isNotEmpty() || TOPIC.containsMatchIn(link) || link.endsWith("日")) &&
            (o.link == null || o.mid != null && MID_PLAIN.matches(cut(o.mid)) || !ADNOMINAL.containsMatchIn(near) || named(st, h, near) || groupsIn(st, near).isNotEmpty())
    }

    // ---- 行と文を照らす材料 ----

    /** 並びの行 1 つ（[word]＝禁止・回避・守る、[ks]＝シフトの番号の並び）を、文と照らすときの材料。 */
    private class Seq(val st: MagiState, val h: AiInput.Heard, val ks: List<Int>, val word: String, val line: String, val done: String, others: List<AiMeaning.Owner> = emptyList()) {
        val sym = ks.map { st.shifts[it].kigou }
        val seq = sym.joinToString("→")
        val same = ks.distinct().size == 1
        val orders = h.orders.orders
        /** 行のとおりに言った並びと、同じシフトの続け方の話。 */
        val told = orders.filter { it.shifts == ks }
        val runs = if (same) h.orders.runs.filter { it.k == ks[0] } else emptyList()
        /** この並びのシフトを言った文と、決まりを言った所。 */
        val c = h.raw.about(shifts = ks.distinct())
        val clause = told.map { it.part.substring(it.from, it.to) }.ifEmpty { runs.map { it.part.substring(it.from) } }.ifEmpty { listOf(c) }.joinToString("。")
        // 打ち消しかどうかは、文に付けた「?」を戻して見る（[AiSentence.sentences] は文の終わりの記号を持たない。「夜勤にしません？」は問い）
        val asked = c.split('。').joinToString("。") { p -> if (h.raw.questioned(p)) "$p?" else p }
        // 誰の話かは、次の話の主語（「…入れないで、山本さんの」）と、別の行の主語（「山本さんの夜勤は月3回まで」）を除いて見る。除いて誰の話でもなくなった行は、ほかの確かめの答えを読み直すとき（別の行はもう見えない）にも聞かない＝済みの印 w を先に付ける
        private val talk = told.map { o -> o.part.substring(0, o.to).let { p -> if (o.to < o.part.length) p.removeSuffix(NEXT_OWNER.find(p)?.value?.takeIf { w -> h.raw.names(w) || groupsIn(st, w).isNotEmpty() }.orEmpty()) else p } }
            // 「山本さんの夜勤は月4回まで。夜勤は2日連続まで」の後ろの文は、手前の人の話かもしれない
            .ifEmpty { runs.map { r -> listOfNotNull(h.raw.sentences.getOrNull(r.line - 1)?.takeIf { ks[0] in h.raw.shiftsSaid(it) && !EVERYBODY.containsMatchIn(r.part) }, r.part.substring(0, r.to)).joinToString("。") } }.ifEmpty { listOf(c) }.distinct().joinToString("。")
        val who = AiMeaning.withoutOwners(st, h, talk, others) { p -> if (told.isNotEmpty() || !same) h.raw.shiftsSaid(p).containsAll(ks) else STREAK.containsMatchIn(p) || runs.any { it.text in p } }
        val lone = AiMeaning.signed(st, h)
        private val free = if (todo('w') && who != talk && !lone && !named(st, h, who) && !AiMeaning.grouped(st, who)) "w" else ""

        fun todo(mark: Char) = mark !in done
        fun row(kind: String = word, xs: List<String> = sym) = "$kind|" + xs.joinToString("|")
        fun yes(mark: String, r: String = row()) = ok(r, done + free + mark)
        fun yes(mark: Char, r: String = row()) = yes("$mark", r)
        fun arrow(p: List<Int>) = p.joinToString("→") { st.shifts[it].kigou }
        fun symbols(p: List<Int>) = p.map { st.shifts[it].kigou }

        /** 「禁止しますか」「避けますか」の頭と、札の文言。 */
        val stop = if (word == "回避") "避け" else "禁止し"
        val stopping = if (word == "回避") "避ける（$seq をできるだけ入れない）" else "禁止する（$seq を入れない）"
        /** 「この並びを入れない」「この並びにしたい」「どちらでもない」の札。 */
        private val none1 = if (told.isEmpty() && !same) "nx" else "n"
        val ban get() = if (word == "守る" && strength(st, h, ks, "禁止", line).word == "回避") avoid else AiInput.Option(stopping, yes(none1, row(if (word == "守る") "禁止" else word)))
        val avoid get() = AiInput.Option("避ける（$seq をできるだけ入れない）", yes(none1 + "s", row("回避")))
        val want get() = AiInput.Option("この並びにしたい（守るとよい並び・できるだけ守る）", yes(none1, row("守る")))
        val none get() = no("並び（$seq）")
        val dated get() = AiInput.Option("決まりにしない（日付の話）", AiMeaning.note("希望", "日付で決める希望は、月次条件の「言葉で希望を入れる」で入れます"))

        /** 取り消し・例外・尋ねる形など、そのまま入れてよいか決まらない言い方（[AiMeaning.doubt]）。例外のある禁止は、弱い決まり（回避）にもできる。 */
        fun doubt(question: String, also: String, general: Boolean = false, lean: Boolean = true) = AiMeaning.doubt(h, clause, line, row(), "並び（$seq）", question, done, also, general, on = h.raw, lean = lean,
            weaker = if (word == "禁止") AiInput.Option("できるだけ守る（回避の並び）", ok(row("回避"), done + "qs" + also)) else null)

        /** どの種類の並びにも同じ確かめの、最後の 3 つ: 同じ日の組み合わせの話か、決まった期間だけの話か、1 人・グループだけの話か。 */
        fun rest(): AiInput.Rejected? = when {
            !same && todo('d') && (if (told.isEmpty()) SAME_DAY.containsMatchIn(c) else told.any { ONE_DAY.containsMatchIn(it.part.substring(it.open, it.to)) }) -> ask(line, "文に「同じ日」などの言い方があります", "日をまたぐ並び（$seq）の決まりですか？", listOf(
                AiInput.Option("日をまたぐ並びで入れる", yes('d')), AiInput.Option("同じ日の組み合わせの話", note("同じ日の組み合わせ", AiMeaning.TO_PAIR))))
            todo('t') && termed(told.map { it.part.substring(0, it.to) }.ifEmpty { runs.map { it.part.substring(0, it.to) } }, dated = !same) -> term(line, title(word), "並び（$seq）", yes('t'))
            todo('w') -> AiMeaning.everyone(st, h, who, lone, line, title(word), seq, yes('w'))
            else -> null
        }
    }

    private val EVERYBODY = Regex("全員|全体|みんな|みなさん|皆(?:さん|様)?|誰でも|だれでも|どの(?:人|職員)も|共通")

    /** 決まった期間だけの話か（「12月24日から31日までの間、」「今月だけ、」「年末だけね、」「第3週は」）。[dated]＝片方の端の日（「15日までは」）も見る。 */
    fun termed(talks: List<String>, dated: Boolean = false): Boolean = talks.map { TERM_OWN.replace(it, "") }.any { TERM.containsMatchIn(it) || dated && TERM_DAY.containsMatchIn(it) }
    fun term(line: String, title: String, what: String, row: String) = ask(line, "文では、決まった期間だけの話をしています（${title}は、データの期間のどの日にも効きます）", "どの日にも効く決まりとして入れますか？", listOf(
        AiInput.Option("決まりにしない（その期間だけの話）", note("期間だけの決まり（$what）", TO_TERM)), AiInput.Option("どの日にも効く決まりで入れる", row)))

    // ---- 強さ ----

    /** 強さの見立て: [word]＝文で決まった種類（回避＝できるだけ守る、禁止＝必ず守る。決まらなければ null＝聞く）、[lean]＝聞くとき「できるだけ守る」を先の札にするか。 */
    class Weight(val word: String?, val lean: Boolean)

    /** 強さの語を見る所: 文 [part] の、言い始めの手前 [open]・言い始め [from]・言い切りの終わり [to]。 */
    private class Place(val part: String, val open: Int, val from: Int, val to: Int)

    /** 並び [o] の言い切り（「…を入れない」）の終わり。後ろの「、できれば」は次の決まりの頭。 */
    private fun said(o: Order): Int = AiMeaning.denial(o.tail)?.let { o.tailAt + it + 1 } ?: o.to
    private fun place(o: Order) = Place(o.part, o.open, o.from, said(o))

    /** 続け方の話 [r] を言った所（「できれば、夜勤は2連続まで」）。前の、シフトも数も言わない節から始まる。 */
    private fun place(h: AiInput.Heard, p: String, from: Int, to: Int): Place {
        var a = from
        while (a > 0) { val b = p.lastIndexOf('、', a - 2); val c = p.substring(b + 1, a).trimEnd('、'); if (h.raw.shiftsSaid(c).isNotEmpty() || AiInput.numbersIn(c).isNotEmpty() || SETTLED_TALK.containsMatchIn(c)) break; a = b + 1 }
        return Place(p, a, a, to)
    }

    /** 続け方として読めなかった話の、[cue] の語（続ける・間隔）のある節。 */
    private fun clauses(t: Seq, cue: Regex): List<Place> = t.c.split('。').flatMap { p ->
        val cuts = listOf(-1) + p.indices.filter { p[it] in "、," } + p.length
        (0 until cuts.size - 1).filter { cue.containsMatchIn(p.substring(cuts[it] + 1, cuts[it + 1])) }.map { n -> place(t.h, p, cuts[n] + 1, cuts[n + 1]) }
    }

    /**
     * 入れない並び [ks] の強さを、文の言い方で決める: 「できれば」などがその並びに掛かっていれば 回避（できるだけ守る）、強さの語が無ければ 禁止（必ず守る）。掛かる語は、並びの言い切り・見出しと凡例・すぐ後ろの付け足しの順に見て、別の並びの語は数えない。
     * 決まらない（[Weight.word] が null）のは、「避けたい」「原則」・後ろの文の「できればでいいです」・「できれば」と「絶対」の両方・AI が「回避」と書いただけの行（[word]）。
     */
    fun strength(st: MagiState, h: AiInput.Heard, ks: List<Int>, word: String, line: String): Weight {
        val t = Seq(st, h, ks, word, line, "")
        // 行と逆の順でだけ言っていれば、その言い方で見る（順は後で聞く）。「間を1日空ける」は、続けて入れない並びになる（[AiMeaning.space]）
        val told = t.told.ifEmpty { t.orders.filter { it.shifts == ks.reversed() } }
        // 「3連続はだめ、2連続もないほうがいい」は、行の日数の話だけを見る
        val runs = t.runs.filter { r -> (settled(h, r) ?: r).cap == ks.size - 1 }.ifEmpty { t.runs }
        val at = if (t.same && t.told.isEmpty()) runs.flatMap { r -> listOf(place(h, r.part, r.from, r.to)) + listOfNotNull(r.lead?.let { Place(it, 0, 0, it.length) }) }.ifEmpty { clauses(t, STREAK) }.ifEmpty { clauses(t, GAP) } else (told + told.mapNotNull { it.like }).map(::place)
        val near = t.orders.filter { it !in told }.map(::place) + h.orders.runs.filter { !t.same || it !in runs }.map { place(h, it.part, it.from, it.to) }
        // 印の並び（「夜勤→日勤 ×」）では、凡例（「×…組まない／△…できるだけ避ける」）の語を強さに数えない
        fun legend(c: String) = told.any { it.mark != null } && c.any { it in AiOrders.MARKS }
        val heads = (told.flatMap { headings(h, it) } + runs.flatMap { headings(h, it.line, it.part, 0) }).filter(::banned)
        // 次の見出し（「回避の並び」の下に、別の並びが続く）は、この並びの付け足しではない
        fun opens(c: String) = (banned(c) || wanted(c)) && h.orders.lines.let { all -> all.indices.any { n -> all[n] == c && (h.orders.orders.any { it.line == n + 1 } || h.orders.runs.any { it.line == n + 1 }) } }
        val after = h.raw.trailing { s -> at.any { it.part in s } || (at.isEmpty() && s in t.c.split('。')) }.filterNot(::legend).filterNot(::opens)
        // 見出しではないが、上で強さを言った文（「できるだけ守りたいことです」）
        val above = told.mapNotNull { headings(h, it.line, it.part, 0).lastOrNull() }.filterNot(::banned).filterNot(::legend)
        fun weak(c: String) = SOFTLY.containsMatchIn(c) || SOFTISH.containsMatchIn(c)
        /** すぐ後ろの文の「なるべく早く」「できれば来月から」は、強さの話ではない。 */
        fun elsewhere(c: String) = !SOFTISH.containsMatchIn(c) && SOFTLY.findAll(c).all { m -> c.substring(m.range.last + 1).let { !AFTER_SOFT.containsMatchIn(it) && OTHER_TALK.containsMatchIn(it) } }
        var soft = told.any { it.mark == '△' }; var firm = told.any { it.mark != null && it.mark in "×✕✖" }
        var softish = if (at.isEmpty()) weak(t.c) else told.any { INSTEAD.containsMatchIn(it.tail) }; var agreed = false; var last = -1 to -1; var unsure = false
        // 「日勤を避け、休みとするのが望ましい」: 後ろの話の言い切りの語 [m] が、「、」で続けた手前の話 [p] にも掛かりうる
        fun chained(p: Place, m: MatchResult) = t.orders.any { o -> o.mid != null && o.part == p.part && o.open in p.from..p.to && m.range.first >= o.from && CHAINED.matches(o.mid) }
        for (p in at) {
            // 「なるべくじゃだめ」「できればじゃないな」は、必ずの話（そこまでの「できれば」は取り消し）
            val c = NOT_SOFT.replace(p.part) { "必".repeat(it.value.length) }
            val undone = NOT_SOFT.findAll(p.part).lastOrNull { it.range.first in p.open until p.to }?.range?.first ?: -1
            /** 強さの語 [m] が、この並びの話か（別の並び・続け方の話なら false、どちらとも言えなければ null）。 */
            fun mine(m: MatchResult): Boolean? {
                fun own(q: Place) = m.range.first in q.open until q.to && (m.range.first >= q.from || q.to <= q.from || SOFT_LINK.matches(c.substring(m.range.last + 1, q.from)))
                if (EVERY_ONE.containsMatchIn(c.substring(c.lastIndexOf('、', m.range.first) + 1, m.range.first)) || own(p)) return true
                val beside = near.filter { it.part == p.part }
                // 「できれば夜勤の次の日は休みにして、日勤は入れないで」の「できれば」は、同じ「次の日は」を受ける後ろの話にも掛かりうる
                if (beside.any(::own)) return if (m.range.first < p.open && told.any { it.mid != null && it.part == p.part && it.from == p.from } || chained(p, m)) null else false
                // 「なるべく早くお願いしたいのですが、夜勤は2連続まで」の「なるべく」は、別の話
                if (m.range.first < p.open && SETTLED_TALK.containsMatchIn(c.substring(c.lastIndexOf('、', m.range.first) + 1, p.open).substringBefore('、'))) return false
                if (m.range.first < p.to) return null
                val more = c.substring(m.range.last + 1).substringBefore('。')
                if (AiMeaning.SOFTLY.matches(m.value) && WEAK_FINE.find(c, m.range.first)?.range?.first != m.range.first && !AFTER_SOFT.containsMatchIn(more)) { if (!OTHER_TALK.containsMatchIn(more) && h.raw.shiftsSaid(more).isEmpty()) unsure = true; return false }
                // 言い切った後ろの「…なしで、まあ、できればでいいけど」はすぐ前の話、「…なしね、それからできれば2週間に公休4回は」はこれからの話
                if (WEAK_FINE.find(c, m.range.first)?.range?.first != m.range.first && h.raw.shiftsSaid(c.substring(m.range.last + 1)).isNotEmpty()) return false
                return beside.none { it.from >= p.to && it.from < m.range.first }
            }
            val fine = WEAK_FINE.findAll(c).any { mine(it) == true }
            for (m in SOFTLY.findAll(c)) if (m.range.first > undone) when (mine(m)) { true -> { soft = true; last = last.copy(first = m.range.first) }; null -> softish = true; false -> {} }
            for (m in SOFTISH.findAll(c)) if (mine(m).let { it == true || it == null && m.range.first >= p.open }) { if (fine) soft = true; softish = true; agreed = agreed || AGREED.matches(m.value) }
            FIRMLY.findAll(NOT_FIRM.replace(c) { "＿".repeat(it.value.length) }).lastOrNull { mine(it) == true }?.let { firm = true; last = last.copy(second = it.range.first) }
            if (undone >= 0) firm = true
        }
        val headed = heads.any { SOFTLY.containsMatchIn(it) || "回避" in it }
        return when {
            soft && firm -> Weight(null, last.first > last.second)
            soft -> Weight("回避", true)
            firm -> Weight("禁止", false)
            headed -> Weight("回避", true)
            // 「避けたい」と、AI の「回避」がそろっている
            agreed && word == "回避" -> Weight("回避", true)
            softish || (after.filterNot(::elsewhere) + above).any(::weak) || heads.any(SOFTISH::containsMatchIn) -> Weight(null, true)
            // 「入れないでください、できれば…」と、言い切った後ろの「できれば」が何の話か読めない
            unsure -> Weight(null, false)
            word != "回避" -> Weight(word, false)
            // AI が「回避」と書いただけの行: 「禁止」「不可」と言い切っているか、弱い言い方が文の別の決まりのものなら、文のとおり必ず守る。ほかは確かめる
            at.isNotEmpty() && (weak(h.raw.text) || at.any { STRICT.containsMatchIn(it.part.substring(it.from, it.to)) } || heads.any(STRICT::containsMatchIn)) -> Weight("禁止", false)
            else -> Weight(null, false)
        }
    }

    // ---- 入れない並び ----

    /** 強さの問い（[lean]＝「できるだけ守る」を先の札にする）。 */
    private fun strengthAsk(t: Seq, lean: Boolean): AiInput.Rejected {
        val cards = listOf(AiInput.Option("できるだけ守る（回避の並び）", t.yes('s', t.row("回避"))), AiInput.Option("必ず守る（禁止の並び）", t.yes('s', t.row("禁止"))))
        return ask(t.line, if (lean || SOFTLY.containsMatchIn(t.h.raw.text)) "文に「できれば」「避けたい」「原則」などの言い方があります" else "文には「できるだけ」などの言い方がありません", "どのくらい守る決まりにしますか？", if (lean) cards else cards.reversed())
    }

    /** 入れない並び [ks]（シフトの番号の並び）。確かめは 1 つずつ聞き、[done]（済んだ確かめの印）に無いものを続けて聞く（「できれば」と「前の日」の両方がある文は、強さと順の両方）。
     * [word]＝行の種類（禁止・回避。[strength] が決めた強さ）、[weigh]＝強さが文から決まらないときの見立て＝聞く。[written]＝AI が書いた行か、[taken]＝ほかの行でもう入る並び。 */
    fun forbidden(st: MagiState, h: AiInput.Heard, ks: List<Int>, line: String, done: String = "", others: List<AiMeaning.Owner> = emptyList(), written: Boolean = true, word: String = "禁止", weigh: Weight? = null, taken: Set<List<Int>> = emptySet()): AiInput.Rejected? {
        val t = Seq(st, h, ks, word, line, done, others)
        val sym = t.sym; val seq = t.seq; val c = t.c; val orders = t.orders; val told = t.told
        fun todo(mark: Char) = t.todo(mark)
        val stances = told.map { stance(h, it) }
        val out = stances.isNotEmpty() && stances.all { it == Stance.BAN }
        if (t.same) {
            // 同じシフトの連続は 1 つずれやすい（「2日連続まで」は 3 つ並べて禁止）＝文の日数どおりの行でなければ、続けてよい日数で選ぶ
            if (todo('r') && !(written && (out && t.runs.isEmpty() || asSaid(t, cap = ks.size - 1)))) return runAsk(t)
            return t.doubt("この並び（$seq）を${t.stop}ますか？", "n", general = true) ?: if (todo('n') && conditioned(t)) conditionAsk(t) else if (weigh != null && todo('s')) strengthAsk(t, weigh.lean) else t.rest()
        }
        if (out || told.isEmpty() && negates(t.asked)) t.doubt("この並び（$seq）を${t.stop}ますか？", "n")?.let { return it }
        return when {
            // 「夜勤の後2日間は日勤を入れない」: 続けて入れない並びで言えるのは、すぐ次の日だけ
            todo('x') && told.any { it.span != null } -> ask(line, "文では、${told.firstNotNullOf { it.span }} 日のどの日にも入れないと言っています（${title(word)}で入るのは、すぐ次の日だけです。その後の日は決められません）", "次の日に ${sym[1]} を入れない決まりを入れますか？", listOf(AiInput.Option("次の日の決まりで入れる", t.yes('x')), t.none))
            // 「翌々日」「2 日後」は間の日を問わない決まり＝続いた日の並びでは言えない
            ks.size == 2 && todo('x') && (if (told.isEmpty()) DAYS_ON.containsMatchIn(c) else told.all { it.far }) -> farAsk(t, "次の日に ${sym[1]} を入れない決まりにしますか？", "x")
            // 2 つの決まりのシフトを AI が入れ違えた行（どのシフトも文で言っているのに、どの 1 文もまとめては言っていない。札で選んだシフトは文に無い＝当たらない）
            todo('x') && told.isEmpty() && apart(h, ks) -> ask(line, "並びのシフトを別々の文で言っています", "この並び（$seq）を${t.stop}ますか？", asTold(t, false, taken).let { on -> if (on.isEmpty() && orders.isNotEmpty()) listOf(t.none, AiInput.Option(t.stopping, t.yes('x'))) else on + listOf(AiInput.Option(t.stopping, t.yes('x')), t.none) })
            // 行の順が文と逆（「遅番の次の日は日勤を入れない」に 日勤→遅番 の行）・どちらが先かを言っていない（「夜勤と日勤は続けて入れない」）
            ks.size == 2 && todo('o') && told.all { it.loose } && orders.any { it.shifts == ks.reversed() } -> orderAsk(t)
            // 行の並びを文は言っていない: 2 つの並びを 1 行につないだ（「遅番の次の日は日勤も夜勤もなし」に 遅番→日勤→夜勤）、別々の並びから取り合わせた、「夜勤→休み→日勤」の途中を抜いた、取り消した話（「遅番の次の日、じゃなくて夜勤の次の日」）
            todo('x') && told.isEmpty() && orders.isNotEmpty() && h.raw.shiftsSaid(h.raw.text).containsAll(ks) ->
                mismatch(t, "どの並びを${t.stop}ますか？", asTold(t, false, taken), AiInput.Option(if (ks.size > 2) "$seq と ${ks.size} 日続く並びだけ" else seq, t.yes('x')))
            // 「休み以外入れない」「日勤しか入れない」は、その並びだけにしたい話
            todo('n') && AiMeaning.only(st, h, if (told.isEmpty()) c else told.filter { stance(h, it) != Stance.BAN }.joinToString("。") { AiInput.fold(sym.last()) + tail(h, it) }) ->
                ask(line, "文に「以外」「しか」の言い方があります（その並びだけにしたい話かもしれません）", "この並び（$seq）をどうしますか？", listOf(t.want, t.ban, t.none))
            todo('n') && told.isEmpty() && !negates(t.asked) -> ask(line, "文に「入れない」「禁止」などの言い方がありません", "この並び（$seq）をどうしますか？", listOf(t.ban, t.want, t.none))
            // 「夜勤のあと、遅番に入るまでは1日空けて」
            todo('n') && told.any { AiOrders.APART.containsMatchIn(it.tail) } -> ask(line, "「1 日空ける」は、続けて入れない並びで入ります", "この並び（$seq）をどうしますか？", listOf(t.ban, t.avoid, t.none))
            // 「日勤→遅番はOK、遅番→日勤はNG」の 日勤→遅番: 打ち消しは別の並びの話。「夜勤の次の日は休みにして、日勤は入れない」の 夜勤→休み は、そうしたい並びの話
            todo('n') && told.isNotEmpty() && !out -> when {
                Stance.BAN in stances -> ask(line, "文では、この並びを「入れない」とも、そうでないとも言っています", "この並び（$seq）をどうしますか？", if (stances[0] == Stance.WANT) listOf(t.want, t.ban, t.none) else listOf(t.ban, t.want, t.none))
                Stance.WANT in stances -> ask(line, "文では、この並びを「そうしたい」と言っています", "この並び（$seq）をどうしますか？", listOf(t.want, t.none, t.ban))
                Stance.FREE in stances -> ask(line, NOT_A_RULE, "この並び（$seq）をどうしますか？", listOf(t.none, t.ban))
                told.any { it.hung } -> hungAsk(t)
                else -> ask(line, "文に「入れない」「禁止」などの言い方がありません", "この並び（$seq）をどうしますか？", listOf(t.ban, t.avoid, t.want, t.none).distinctBy { it.label })
            }
            todo('n') && conditioned(t) -> conditionAsk(t)
            todo('n') && told.isNotEmpty() && told.all(::dated) -> ask(line, "文では、日付を付けて言っています（${title(word)}は、どの日にも効きます）", "この並び（$seq）をどうしますか？", listOf(t.dated, t.ban))
            weigh != null && todo('s') -> strengthAsk(t, weigh.lean)
            todo('n') && told.isNotEmpty() && told.all { it.implied } -> ask(line, "文は「次の日」とは言っていません（${title(word)}は、すぐ次の日に効きます）", "この並び（$seq）をどうしますか？", listOf(t.ban, t.avoid, t.none).distinctBy { it.label })
            ks.size == 2 && todo('o') && told.isEmpty() && ORDER.containsMatchIn(c) -> ask(line, "文に「前」の言い方があるので、順を確かめます", "どちらの順を${t.stop}ますか？", listOf(
                AiInput.Option("${sym[0]} の次の日に ${sym[1]}", t.yes('o')), AiInput.Option("${sym[1]} の次の日に ${sym[0]}", t.yes('o', t.row(xs = sym.reversed())))))
            // 打ち消しはあるが、この並びの話かが読めない（「間に休みを入れないで夜勤、夜勤と続けるのは避けて」の 休み→夜勤）。札で選んだシフトは文に無い＝聞かない
            todo('x') && told.isEmpty() && h.orders.inLine(ks) -> ask(line, "文ではシフトを並べて書いています（この順に続けて入れない話か、どれも入れない話かは決まりません）", "この並び（$seq）を${t.stop}ますか？", listOf(AiInput.Option(t.stopping, t.yes('x')), t.none))
            todo('x') && told.isEmpty() && h.raw.shiftsSaid(h.raw.text).containsAll(ks) -> ask(line, "文に「次の日」などの、並びの言い方が見当たりません", "この並び（$seq）を${t.stop}ますか？", listOf(t.none, AiInput.Option(t.stopping, t.yes('x'))))
            else -> t.rest()
        }
    }

    /** 入れない並び・続け方を言い始める前に「…のときは」「…がない限り」と、条件を付けているか（「2 回目の夜勤の次の日」の「2 回目の」は、並びの日数）。 */
    private fun conditioned(t: Seq): Boolean = (t.told.map { Triple(it.part, it.from, it.lead > 1) } + (if (t.told.isEmpty()) t.runs.map { Triple(it.part, it.from, false) } else emptyList())).let { at ->
        at.isNotEmpty() && at.all { (p, n, lead) -> !lead && CONDITION.containsMatchIn(USUAL.replace(ahead(t.h, p, n), "")) } }
    /** 文 [part] の [n] より前で、ほかの並び・続け方の話を除いた残り。 */
    private fun ahead(h: AiInput.Heard, part: String, n: Int): String = (h.orders.orders.filter { it.part == part && it.tailAt <= n }.map { it.from until it.to } + h.orders.runs.filter { it.part == part && it.to <= n }.map { it.from until it.to }).let { taken ->
        part.substring(0, n).filterIndexed { i, _ -> taken.none { i in it } } }
    private fun conditionAsk(t: Seq) = ask(t.line, "文に「…のときは」などの条件があります（${title(t.word)}は、いつも効きます）", "この並び（${t.seq}）を、いつも${t.stop}ますか？", listOf(t.ban, t.none))
    private fun farAsk(t: Seq, question: String, mark: String) = ask(t.line, "文に「翌々日」「2日後」などの言い方があります（${title(t.word)}は、すぐ次の日だけに効きます）", question, listOf(t.none, AiInput.Option("次の日の決まりで入れる", t.yes(mark))))
    /** どのシフトも文で言っているのに、どの 1 文もまとめては言っていないか。 */
    private fun apart(h: AiInput.Heard, ks: List<Int>) = h.raw.sentences.size > 1 && h.raw.sentences.none { h.raw.shiftsSaid(it).containsAll(ks) } && h.raw.shiftsSaid(h.raw.text).containsAll(ks)
    /** どちらの順か。行のとおりの順も言っている（[Order.loose]＝どちらが先かを言っていない）なら、両方の札も出す。 */
    private fun orderAsk(t: Seq): AiInput.Rejected {
        val back = t.sym.reversed(); val want = t.word == "守る"
        val question = if (want) "どちらの順にしますか？" else "どちらの順を${t.stop}ますか？"
        fun card(xs: List<String>, mark: String) = AiInput.Option("${xs[0]} の次の日${if (want) "は" else "に"} ${xs[1]}", t.yes(mark, t.row(xs = xs)))
        return if (t.told.isNotEmpty()) ask(t.line, "文は、どちらが先かを言っていません", question, listOf(AiInput.Option("どちらの順も", t.yes("ox") + "\n" + t.yes("ox", t.row(xs = back))), card(t.sym, "ox"), card(back, "ox"), t.none))
        else ask(t.line, "文では「${back.joinToString("→")}」の順で言っています", question, listOf(card(back, "o"), card(t.sym, if (want) "nox" else "ox")) + listOfNotNull(t.none.takeIf { want }))
    }
    /** 「文のとおり」の札: 行のシフトに近い、文で言った並び（[want]＝そうしたい並び、でなければ入れない並び）。ほかの行でもう入る並び（[taken]）は除く。強さは、選んだ並びの言い方で決め直す。 */
    private fun asTold(t: Seq, want: Boolean, taken: Set<List<Int>>): List<AiInput.Option> {
        val on = t.orders.filter { it.shifts !in taken && (!it.far || it.span != null) && !it.loose && !(want && (it.form == Form.BEFORE || it.lead > 1)) && stance(t.h, it) == if (want) Stance.WANT else Stance.BAN }.map { it.shifts }.distinct()
        val ps = on.filter { t.ks.containsAll(it) }.ifEmpty { on }
        fun card(p: List<List<Int>>) = AiInput.Option("${p.joinToString("・", transform = t::arrow)}（文のとおり）", p.joinToString("\n") { ok(t.row(if (want) "守る" else "禁止", t.symbols(it)), (t.done + "x").replace("s", "")) })
        return if (ps.isEmpty()) emptyList() else if (!want || ps.map { it[0] }.distinct().size == ps.size) listOf(card(ps)) else ps.take(4).map { card(listOf(it)) }
    }

    /** 行の並びを文は言っていないときの問い。文の並び（[cards]）がどれもほかの行で入るなら、この行は余り＝入れない札を先に出す。 */
    private fun mismatch(t: Seq, question: String, cards: List<AiInput.Option>, own: AiInput.Option) =
        ask(t.line, "文で言っている並びと、行の並びが合いません", question, if (cards.isEmpty()) listOf(t.none, own) else cards + listOf(own, t.none))

    // ---- 守るとよい並び ----

    /** 守るとよい並び [ks]: 先頭のシフトを入れた日ごとに、続きもこの順（できるだけ守る）。言い切り（[plain]）だけをそのまま通し、ほかは「この並びにしたい・禁止する・入れない」を札で確かめる。 */
    fun wanted(st: MagiState, h: AiInput.Heard, ks: List<Int>, line: String, done: String = "", others: List<AiMeaning.Owner> = emptyList(), written: Boolean = true, taken: Set<List<Int>> = emptySet()): AiInput.Rejected? {
        val t = Seq(st, h, ks, "守る", line, done, others)
        if (t.same) return wantedRun(t, written)
        val sym = t.sym; val told = t.told
        fun todo(mark: Char) = t.todo(mark)
        val stances = told.map { stance(h, it) }
        // 「夜勤の前の日は休み」: 「休み→夜勤」の行だと、休みの次の日をいつも夜勤にする決まりになる
        if (todo('n') && todo('o') && todo('x') && told.all { it.form == Form.BEFORE } && Stance.BAN !in stances && (told.isNotEmpty() || t.orders.any { it.form == Form.BEFORE && it.shifts.toSet() == ks.toSet() } || t.orders.isEmpty() && t.c.split('。').any { ORDER.containsMatchIn(it) && h.raw.shiftsSaid(it).containsAll(ks) }))
            return AiInput.Rejected("「前の日」の決まり（${t.symbols(ks.distinct().sorted()).joinToString("・")}）", TO_BEFORE)
        // 「夜勤が2日続いたら、次の日は休み」: 夜勤→夜勤→休み の行だと、夜勤を 1 日だけ入れた所がどれも守れない
        if (ks[0] == ks[1]) return streakNote(sym)
        t.doubt("「${sym[0]} の次の日は ${sym[1]}」（守るとよい並び）を入れますか？", if (Stance.BAN in stances || ks.size > 2) "" else "n", lean = told.isEmpty() || stances.any { it != Stance.FREE })?.let { return it }
        // 先頭の次の日のシフトとして、文でいくつも言っている並び（「休みか遅番にする」）
        val rival = t.orders.filter { it.shifts.size == 2 && it.form != Form.BEFORE && !it.far && it.shifts[0] == ks[0] && stance(h, it) == Stance.WANT }.map { it.shifts }.distinct()
        fun decide(reason: String, vararg cards: AiInput.Option) = ask(line, reason, "この並び（${t.seq}）をどうしますか？", cards.toList())
        val plain = told.isNotEmpty() && told.all { plain(st, h, it) }
        return when {
            ks.size == 2 && todo('x') && (if (told.isEmpty()) DAYS_ON.containsMatchIn(t.c) else told.all { it.far }) -> farAsk(t, "${sym[0]} の次の日を ${sym[1]} にする決まりにしますか？", "nx")
            todo('x') && told.isEmpty() && apart(h, ks) -> ask(line, "並びのシフトを別々の文で言っています", "この並び（${t.seq}）にしますか？", asTold(t, true, taken) + listOf(t.none, AiInput.Option("この並びにしたい（守るとよい並び・できるだけ守る）", t.yes("nx"))))
            ks.size == 2 && todo('o') && told.all { it.loose } && t.orders.any { it.shifts == ks.reversed() } -> orderAsk(t)
            // 「夜勤と夜勤の間には、3日は別の勤務か休みをはさんで」に 夜勤→休み→休み→休み と書いた行
            todo('x') && told.isEmpty() && AiMeaning.gaps(st, h).spaces.any { it.k == ks[0] } -> ask(line, "文では、間を空ける話として言っています（間隔の決まりは、別の問いで選べます）", "この並び（${t.seq}）も入れますか？", listOf(t.none, AiInput.Option("この並びにしたい（守るとよい並び・できるだけ守る）", t.yes("lnx"))))
            todo('x') && told.isEmpty() && t.orders.isNotEmpty() && h.raw.shiftsSaid(h.raw.text).containsAll(ks) ->
                mismatch(t, "どの並びにしますか？", asTold(t, true, taken), AiInput.Option(if (ks.size > 2) "${t.seq} と ${ks.size} 日続く並び" else t.seq, t.yes(if (ks.size > 2) "x" else "nx")))
            todo('n') && Stance.BAN in stances -> if (stances[0] == Stance.WANT) decide("文では、この並びを「そうしたい」とも「入れない」とも言っています", t.want, t.ban, t.none) else decide("文では、この並びを「入れない」「じゃない」と言っています", t.ban, t.want, t.none)
            todo('n') && told.isNotEmpty() && stances.all { it == Stance.FREE } -> decide(NOT_A_RULE, t.none, t.want)
            // 「24日は夜勤、次の日は休み」: 1 回だけの話
            todo('n') && told.isNotEmpty() && told.all(::dated) -> decide("文では、日付を付けて言っています（守るとよい並びは、どの日にも効きます）", t.dated, t.want)
            ks.size == 2 && todo('k') && rival.size > 1 && ks in rival -> ask(line, "文では「${rival.joinToString("・") { st.shifts[it[1]].kigou }}」を並べて言っています（守るとよい並びは 1 行ごとに数えるので、両方を入れると、どちらかは必ず守れません）", "${sym[0]} の次の日は、どれにしますか？",
                rival.map { AiInput.Option(st.shifts[it[1]].kigou, t.yes("kn", t.row(xs = t.symbols(it)))) } + t.none)
            // 3 日以上の並びは「途中まで」も守れていないと数える: 先頭のシフトを入れた日ごとに、続きもこの順（「夜勤の後は2日休み」は言ったとおり）
            ks.size > 2 && todo('l') && !plain -> ask(line, "3 日以上の並びは、${sym[0]} を入れた日ごとに、続きもこの順にする決まりです（途中までの所は、守れていないと数えます）", "「${t.seq}」の順で入れますか？", listOf(AiInput.Option("この順で入れる（守るとよい並び・できるだけ守る）", t.yes("ln")), t.none))
            todo('n') && AiMeaning.only(st, h, if (told.isEmpty()) t.c else told.joinToString("。") { AiInput.fold(sym.last()) + tail(h, it) }) -> decide("文に「以外」「しか」の言い方があります（守るとよい並びは、できるだけ守る決まりです）", t.want, t.none, t.ban)
            todo('n') && told.any { o -> lonely(tail(h, o)) || h.raw.trailing { o.part in it }.any(::lonely) } -> decide("文に「ほかは入れない」の言い方があります（守るとよい並びは、できるだけ守る決まりです）", t.want, t.none, t.ban)
            todo('n') && told.any { it.hung && stance(h, it) == Stance.NONE } -> hungAsk(t)
            todo('n') && !plain -> decide(if (told.isEmpty()) "文に「次の日は」などの、並びの言い方がありません" else "いつも「${sym[0]} の次の日は ${sym[1]}」にする決まりかを確かめます（回数・日数・条件は付けられません）", t.want, t.none, t.ban)
            todo('n') && told.any { firm(it.part.substring(it.open, it.to)) || BANNED_WORK.containsMatchIn(it.part.substring(0, it.tailAt)) } -> firmAsk(t, "「${sym[0]} の次の日は ${sym[1]}」")
            else -> t.rest()
        }
    }

    /** AI は「そうしたい」と書いた、最後が休みの並び [ks] を、文では「入れない」と読んだとき: どちらかが逆＝聞く。強さは文に合わせる（[line] の種類）。 */
    fun turned(st: MagiState, h: AiInput.Heard, ks: List<Int>, line: String, done: String, others: List<AiMeaning.Owner>): AiInput.Rejected = Seq(st, h, ks, line.substringBefore('|'), line, done, others).let { t ->
        ask(line, "AI の読み取り（この並びにしたい）と、文の言い方（入れない）が逆のようです", "この並び（${t.seq}）をどうしますか？", listOf(t.ban, t.want, t.none)) }

    /** [turned] の逆: AI は「入れない」と書いた並び [ks] を、文では「そうしたい」と読んだとき。 */
    fun turnedBack(st: MagiState, h: AiInput.Heard, ks: List<Int>, line: String, done: String, others: List<AiMeaning.Owner>): AiInput.Rejected = Seq(st, h, ks, "守る", line, done, others).let { t ->
        ask(line, "AI の読み取り（入れない）と、文の言い方（この並びにしたい）が逆のようです", "この並び（${t.seq}）をどうしますか？", listOf(t.ban, t.want, t.none)) }

    /** 「夜勤の次の日は日勤、遅番の次の日は夜勤を入れない」の 夜勤→日勤: 後ろの「入れない」が掛かるのかを聞く。 */
    private fun hungAsk(t: Seq) = ask(t.line, "後ろの「入れない」が、この並びの話でもあるかを確かめます", "この並び（${t.seq}）をどうしますか？", if (t.h.orders.rests(t.ks.last()) || t.word == "守る") listOf(t.want, t.ban, t.none) else listOf(t.ban, t.want, t.none))
    private fun firm(c: String) = FIRM_WANT.containsMatchIn(NOT_FIRM.replace(c, "＿"))
    private fun firmAsk(t: Seq, what: String) = ask(t.line, "文に「必ず」「絶対」「禁止」などの言い方があります（守るとよい並びは、できるだけ守る決まりです）", "${what}を、できるだけ守る決まりで入れますか？", listOf(
        AiInput.Option("できるだけ守る決まりで入れる", t.yes('n')), AiInput.Option("決まりにしない（必ず守る決まりにしたい）", note("必ず守りたい並び（${t.seq}）", TO_MUST))))

    // ---- 同じシフトの続け方 ----

    /** 続け方の話 [r] を、行にできる形にしたもの（どうするかを言わない「夜勤の三連続」は、上の見出しで決める）。決まらなければ null。 */
    private fun settled(h: AiInput.Heard, r: Run): Run? = if (!r.bare) r.takeIf { it.sure && !it.fixed }?.let { s ->
        // 「禁止事項」の見出しの下の「夜勤を3日以上続ける」は、2 日までの話
        if (s.cap == null && s.floor != null && ENDS_ACT.containsMatchIn(s.text) && denied(h, s.part, headings(h, s.line, s.part, 0))) s.with(cap = s.floor - 1, floor = null) else s
    } else headings(h, r.line, r.part, 0).let { hs ->
        if (hs.any(::banned)) (if (r.cap == 1) r.with(cap = null, floor = 2) else r.with(cap = r.cap!! - 1, floor = null)) else if (hs.any(::wanted) && r.cap != 1) r.with(cap = null) else null }
    /** 文の続け方の話が、どれも言い切りで、行（続けてよいのは [cap] 日まで・続けるなら [floor] 日以上）がそのどれかと同じか。 */
    private fun asSaid(t: Seq, cap: Int? = null, floor: Int? = null): Boolean = t.runs.map { it to settled(t.h, it) }.let { rs ->
        // 別の日数の上限は、言い切っていなくても、この行とは別の決まり（「3連続はだめ、2連続もまあないほうがいい」の 3 連続）
        rs.any { (_, r) -> r != null && (if (cap != null) r.cap == cap else r.floor == floor) } && rs.all { (o, r) -> r != null || cap != null && o.cap != null && o.cap != cap && !o.fixed } }

    /** 同じシフトの続け方の問い。1 日ずれやすい＝「○日まで」「○日以上」の札で選んでもらう（文の話に近い札から）。 */
    private fun runAsk(t: Seq): AiInput.Rejected {
        val x = t.sym[0]; val strong = if (t.word == "守る") "禁止" else t.word
        fun cap(n: Int) = AiInput.Option("${n}日まで（${n + 1}日は続けない）", t.yes('r', t.row(strong, List(n + 1) { x })))
        fun floor(n: Int) = AiInput.Option("続けるなら $n 日以上（守るとよい並び）", t.yes('r', t.row("守る", List(n) { x })))
        fun just(n: Int) = AiInput.Option("ちょうど $n 日（$n 日以上で、${n + 1}日は続けない）", t.yes('r', t.row("守る", List(n) { x })) + "\n" + t.yes('r', t.row(strong, List(n + 1) { x })))
        val runs = t.runs.map { settled(t.h, it) ?: it }
        val fixed = runs.filter { it.fixed }.mapNotNull { it.floor }.filter { it in 2..4 }.distinct()
        val floors = runs.filter { !it.fixed }.mapNotNull { it.floor }.filter { it in 2..5 }.distinct(); val caps = runs.filter { !it.fixed }.mapNotNull { it.cap }.filter { it in 1..4 }.distinct().sortedBy { it != t.ks.size - 1 }
        if (fixed.isNotEmpty() && floors.isEmpty() && caps.isEmpty()) return ask(t.line, "「続けて」が、何日以上か・何日までか・ちょうどかは、文から決まりません", "$x の続け方は、どれですか？", fixed.take(1).flatMap { n -> listOf(floor(n), cap(n), just(n)) } + t.none)
        if (floors.isEmpty() && t.word != "守る") return ((caps.ifEmpty { listOf((t.ks.size - 1).coerceIn(1, 4)) } + (1..4)).distinct().map(::cap)).let { cards ->
            val why = when {
                runs.isNotEmpty() || t.told.isNotEmpty() -> null
                // 「夜勤の3連続は禁止しない」「2日続けてもいい」「2日続いています」
                AiOrders.FREED.containsMatchIn(t.c) || AiOrders.allowed(t.c) || !negates(t.asked) && AiOrders.talks(t.c) && (REPORT.containsMatchIn(t.c) || AiOrders.happened(t.c)) -> "文では、続けてはいけないとは言っていません（「続けてもいい」や、今の様子の話のようです）"
                !AiOrders.talks(t.c) && AiInput.numbersIn(t.c).isEmpty() -> "文に「続けて」「連続」などの言い方がありません"
                else -> null
            }
            ask(t.line, why ?: "同じシフトを続ける決まりは、続けてよい日数で確かめます", "$x は何日まで続けてよいですか？", if (why != null) listOf(t.none) + cards else cards + t.none) }
        // 「3日以上、4日以内で続けて」
        val range = floors.singleOrNull()?.let { a -> caps.singleOrNull()?.takeIf { it >= a }?.let { b -> AiInput.Option("$a 日以上・${b}日まで（$a 日以上続けて、${b + 1}日は続けない）", floor(a).value + "\n" + cap(b).value) } }
        val said = listOfNotNull(range) + floors.map(::floor) + caps.map(::cap)
        val near = (floors + caps + fixed).ifEmpty { listOf(t.ks.size.coerceIn(2, 5)) }.distinct().take(2).flatMap { listOfNotNull(if (it >= 2) floor(it) else null, if (it > 4) null else cap(it)) }
        val cards = (said + near).distinctBy { it.label }.take(5)
        // 「月に1回は連休」・続ける話の無い文: 決まりにできない話かもしれない
        if (runs.isEmpty()) return ask(t.line, "文に「何日以上続ける」などの言い方が見当たりません（続け方の決まりは、いつも同じに効きます。「月に 1 回だけ連休」のようには入れられません）", "$x の続け方の決まりを入れますか？", listOf(t.none) + cards)
        return ask(t.line, "同じシフトを続ける決まりは、日数で確かめます", "$x の続け方は、どれですか？", cards + t.none)
    }

    /** 同じシフトを続けたい並び（続けるなら n 日以上）。上限の話と取り違えやすく 1 日ずれやすい＝「n 日以上」と言い切っていなければ、続け方を選んでもらう。 */
    private fun wantedRun(t: Seq, written: Boolean): AiInput.Rejected? = when {
        t.todo('r') && !(written && asSaid(t, floor = t.ks.size)) -> runAsk(t)
        else -> t.doubt("${t.sym[0]} の続け方の決まりを入れますか？", "", general = true) ?: if (t.todo('n') && t.runs.any { firm(it.text) }) firmAsk(t, "「${t.sym[0]} を続けるなら ${t.ks.size} 日以上」") else t.rest()
    }

    // ---- AI の行を、文で言った並びへ合わせる ----

    /** 並びの行 1 つ（[word]＝種類、[ks]＝シフトの番号の並び）。 */
    class Row(val word: String, val ks: List<Int>)

    /** 同じシフトを続けたい行 [r] を、文がまったく言っていないか（あいさつの「夜勤、みんな頑張ってくれて」に 守る|夜勤|夜勤）。 */
    fun baseless(h: AiInput.Heard, r: Row): Boolean = r.ks.distinct().size == 1 && h.orders.orders.none { it.shifts == r.ks } && h.orders.runs.none { it.k == r.ks[0] } &&
        h.raw.about(r.ks.distinct()).let { c -> NTH_DAY.replace(c, "").let { d -> (r.word == "守る" || d != c) && !h.orders.cued(d) && AiInput.numbersIn(d).none { it > 1 } && h.raw.shiftsAt(d).count { it.k == r.ks[0] } < 2 && !(r.ks.size == 2 && ALONE.containsMatchIn(d) && refuses(d)) } }
    private val ALONE = Regex("単独|孤立|1人で|一人で")

    /** 同じシフトの並びを言った所 [os] の言い方で決まる種類。言い切れなければ AI の書いた種類 [word] のまま。 */
    private fun kind(h: AiInput.Heard, os: List<Order>, word: String): String = os.map { stance(h, it) }.distinct().let { s -> if (s == listOf(Stance.WANT)) "守る" else if (s == listOf(Stance.BAN) && word == "守る") "禁止" else word }

    /** 続け方の話 [r] を行にしたもの（「2連休か3連休」は、2 日以上と 3 日までの 2 行）。 */
    private fun rows(h: AiInput.Heard, r: Run, word: String): List<Row> = (settled(h, r) ?: r).let { s ->
        listOfNotNull(s.cap?.takeIf { !s.fixed }?.let { Row(if (word == "守る") "禁止" else word, List(it + 1) { r.k }) }, s.floor?.let { n -> Row("守る", List(maxOf(n, 2)) { r.k }) }) }

    /**
     * AI の並びの行（種類 [word]、シフトの番号 [cells]。文に無い・読めない欄は null）を、文で言った並びへ直す。種類は文の言い方で決め、同じシフトの日数は文の日数にし、2 つの並びを 1 行につないだ行は分ける。
     * null＝直さない（そのまま確かめる）、空＝文が別の並びを言っているだけの行（捨てる。言った並びは [left] が聞く）。
     */
    fun align(h: AiInput.Heard, word: String, cells: List<Int?>): List<Row>? {
        val orders = h.orders.orders; val ks = cells.filterNotNull(); val whole = ks.size == cells.size && ks.isNotEmpty()
        fun each(os: List<Order>) = os.groupBy { it.shifts }.map { (xs, on) -> Row(kind(h, on, word), xs) }
        // 「夜勤の後2日間は夜勤を入れない」に 夜勤→夜勤→夜勤（間隔の問いで聞く）
        if (ks.distinct().size == 1 && h.orders.spared.any { it.k == ks[0] } && h.orders.runs.none { it.k == ks[0] }) return emptyList()
        if (ks.distinct().size == 1 && orders.none { it.shifts == ks }) h.orders.runs.filter { it.k == ks[0] }.takeIf { it.isNotEmpty() }?.let { rs -> return rs.flatMap { rows(h, it, word) }.distinctBy { it.word to it.ks } }
        orders.filter { o -> o.shifts.size == cells.size && cells.indices.all { cells[it] == null || cells[it] == o.shifts[it] } || !whole && o.shifts == ks }.takeIf { it.isNotEmpty() }?.let { return each(it) }
        if (!whole) return if (orders.none { o -> ks.any { it in o.shifts } }) null else emptyList()
        // 「夜勤のあとは休みにして、その休みも2日続けて」に 休み→休み（続けるのは、その並びの休みだけ）
        if (ks.size > 1 && ks.distinct().size == 1) orders.filter { it.times > 1 && it.shifts.last() == ks[0] }.takeIf { it.isNotEmpty() }?.let { return each(it) }
        // 「夜勤の後は2日休み」に 夜勤→休み、「夜勤が2日続いた次の日に日勤は入れない」に 夜勤→日勤 と、日数を落とした行
        orders.filter { o -> (o.times > 1 || o.lead > 1) && listOf(o.shifts.first(), o.shifts.last()) == ks }.takeIf { it.isNotEmpty() }?.let { return each(it) }
        // 「夜勤の次の日は休み、その次の日は日勤」に 夜勤→休み と 休み→日勤 と、3 日の並びを分けた・途中で切った行
        orders.filter { o -> o.shifts.size > ks.size && o.times == 1 && o.lead == 1 && o.shifts.windowed(ks.size).any { it == ks } }.takeIf { it.isNotEmpty() }?.let { return each(it) }
        // 3 日以上の逆さは AI の取り違え＝文の順。2 日なら、どちらの順かを聞く
        orders.filter { it.shifts == ks.reversed() }.takeIf { it.isNotEmpty() }?.let { return if (ks.size > 2) each(it) else listOf(Row(kind(h, it, word), ks)) }
        if (ks.size < 3) return null
        // 「夜勤の後2日間は日勤を入れない」に 夜勤→日勤→日勤
        orders.filter { it.span != null && it.shifts[0] == ks[0] && ks.drop(1).all { k -> k == it.shifts[1] } }.takeIf { it.isNotEmpty() }?.let { return each(it) }
        fun told(p: List<Int>) = orders.filter { it.shifts == p && (!it.far || it.span != null) && !it.loose }
        // 「夜勤の次の日は休み。休みは2連休以上」に 夜勤→休み→休み と、続け方の話をつないだ行
        val once = ks.filterIndexed { n, k -> n == 0 || ks[n - 1] != k }
        if (once.size in 2 until ks.size && ks.zipWithNext().any { (a, b) -> a == b && h.orders.runs.any { it.k == a } }) told(once).takeIf { it.isNotEmpty() }?.let { return each(it) }
        // 「夜勤の前の日と次の日は休み」に 休み→夜勤→休み（隣どうしが、どれも別々の並び）
        val steps = ks.zipWithNext { a, b -> listOf(a, b) }.distinct()
        if (steps.all { told(it).isNotEmpty() }) return each(steps.flatMap(::told))
        // 「遅番の次の日は日勤を入れない、夜勤の次の日は休み」に 遅番→日勤→夜勤→休み と、別々の話を 1 行につないだ行
        fun chop(n: Int): List<Row>? = if (n == ks.size) emptyList() else (ks.size downTo n + 2).firstNotNullOfOrNull { e ->
            val p = ks.subList(n, e)
            val on = told(p).takeIf { it.isNotEmpty() }?.let(::each) ?: if (p.distinct().size > 1) null else h.orders.runs.filter { it.k == p[0] }.takeIf { it.isNotEmpty() }?.flatMap { rows(h, it, word) }
            on?.let { a -> chop(e)?.let { a + it } } }
        chop(0)?.let { return it.distinctBy { r -> r.word to r.ks } }
        // 「遅番の次の日は日勤も夜勤もなし」に 遅番→日勤→夜勤（先頭か最後のシフトを分け合う、入れない並び）
        if (ks.zipWithNext().any { (a, b) -> a == b }) return null
        fun star(ps: List<List<Int>>) = ps.distinct().map(::told).takeIf { on -> on.all { os -> os.isNotEmpty() && os.all { stance(h, it) == Stance.BAN } } }?.flatten()
        return (star(ks.drop(1).map { listOf(ks[0], it) }) ?: star(ks.dropLast(1).map { listOf(it, ks.last()) }))?.let(::each)
    }

    /** 並び・続け方 [ks] を言った文（言っていなければ、そのシフトを言った文）。 */
    fun part(h: AiInput.Heard, ks: List<Int>): String = (h.orders.orders.filter { it.shifts == ks }.map { it.part }.ifEmpty { if (ks.distinct().size == 1) h.orders.runs.filter { it.k == ks[0] }.map { it.part } else emptyList() }).distinct().ifEmpty { listOf(h.raw.about(ks.distinct())) }.joinToString("。")

    /** 日数が長くて入らない並び・続け方の案内（並びは 5 日分まで）。入るなら null。 */
    fun long(st: MagiState, r: Row): AiInput.Rejected? {
        val sym = r.ks.map { st.shifts[it].kigou }
        return when {
            r.ks.size <= 5 -> null
            r.ks.distinct().size > 1 && r.word == "守る" && r.ks[0] == r.ks[1] -> streakNote(sym)
            r.ks.distinct().size > 1 -> AiInput.Rejected("並び（${sym.joinToString("→")}）", TO_SHORT)
            else -> AiInput.Rejected(if (r.word == "守る") "${sym[0]} を続けるなら ${sym.size} 日以上" else "${sym[0]} は ${sym.size - 1} 日まで続けてよい", TO_SHORT)
        }
    }
    private fun streakNote(sym: List<String>) = AiInput.Rejected("条件の付いた並び（${sym.joinToString("→")}）", TO_STREAK)

    /** 文で言ったのに、読み取った行・問いのどこにも出てこない並びと続け方の問い（AI の書き落とし）。[covered]＝その並びの行か札がもうあるか、[asked]＝そのシフトの続け方をもう聞いたか。 */
    fun left(st: MagiState, h: AiInput.Heard, others: List<AiMeaning.Owner>, covered: (List<Int>) -> Boolean, asked: (Int) -> Boolean): List<AiInput.Rejected> {
        val out = ArrayList<AiInput.Rejected>()
        fun line(word: String, ks: List<Int>) = "$word|" + ks.joinToString("|") { st.shifts[it].kigou }
        fun add(q: AiInput.Rejected) { if (out.none { it.reason == q.reason && it.line == q.line }) out += q }
        fun card(word: String, ks: List<Int>, written: Boolean = true): AiInput.Rejected? {
            if (word == "守る") return wanted(st, h, ks, line(word, ks), others = others, written = written)
            val by = strength(st, h, ks, word, line(word, ks)); val kind = by.word ?: word
            return forbidden(st, h, ks, line(kind, ks), if (by.word == null) "" else "s", others, written, kind, by.takeIf { it.word == null })
        }
        val seen = HashSet<List<Int>>()
        for (o in h.orders.orders) {
            val ks = o.shifts; val way = stance(h, o)
            // 「夜勤の次の日は日勤を入れない。その次の日も入れない」: 次の日の決まりは入っても、2 日後は入らない
            if (o.far && o.span == null && h.orders.orders.any { it.shifts == ks && !it.far } && (way == Stance.BAN || way == Stance.WANT)) { add(farNote(st, ks)); continue }
            if (ks.size > 5 && (way == Stance.BAN || way == Stance.WANT) && !dated(o)) { long(st, Row(if (way == Stance.BAN) "禁止" else "守る", ks))?.let(::add); continue }
            if (ks.size !in 2..5 || o.loose && ks.reversed() in seen || !seen.add(ks) || covered(ks) || dated(o) || AiMeaning.removes(h, ks.distinct())) continue
            if (way == Stance.NONE && o.hung) { add(hungAsk(Seq(st, h, ks, "禁止", line("禁止", ks), "", others))); continue }
            val word = when (way) { Stance.BAN -> "禁止"; Stance.WANT -> "守る"; else -> continue }
            if (o.far && o.span == null) { add(farNote(st, ks)); continue }
            // 並べて言った「休みか遅番」は、1 つの問いの札になる
            if (out.any { r -> r.ask?.options?.any { v -> v.value.lines().any { it.endsWith(line("", ks)) } } == true }) continue
            add(card(word, ks) ?: (if (word == "禁止") strength(st, h, ks, word, line(word, ks)).word ?: word else word).let { w -> Seq(st, h, ks, w, line(w, ks), "", others) }.let { t ->
                ask(t.line, "「${t.seq}」は、AI の読み取りに出てきませんでした", "この並び（${t.seq}）をどうしますか？", if (word == "守る") listOf(t.want, t.none, t.ban) else listOf(t.ban, t.none, t.want)) })
        }
        for (k in h.orders.runs.map { it.k }.distinct()) if (!asked(k) && !AiMeaning.removes(h, listOf(k))) for (r in h.orders.runs.filter { it.k == k }.flatMap { rows(h, it, "禁止") }.distinctBy { it.word to it.ks }) if (!covered(r.ks)) (long(st, r) ?: card(r.word, r.ks, written = false))?.let(::add)
        return out.distinctBy { r -> r.ask?.let { a -> a.question to a.options.map { v -> v.label to v.value.lines().filterNot { it.startsWith("案内") }.map { it.substringAfter('|') } } } ?: (r.line to r.reason) }
    }
    private fun farNote(st: MagiState, ks: List<Int>) = AiInput.Rejected("2 日後の決まり（${ks.joinToString("・") { st.shifts[it].kigou }}）", TO_FAR)
    /** 日付で言った 1 回だけの話（「24日は夜勤、次の日は休み」）か。 */
    private fun dated(o: Order) = o.part.substring(0, o.from).let { p -> val n = p.lastIndexOf('、'); DATED.containsMatchIn(p.substring(n + 1)) || n >= 0 && n == p.length - 1 && ONLY_DATE.containsMatchIn(p.substring(0, n)) }

    // ---- 言い方 ----

    /** そうでないと困る・だめな言い方と、その前に挟む語（「休みじゃないと、体がもちません」「…ないと、さすがに無理」）。 */
    private const val HARD = "だめ|ダメ|駄目|困|こま|きつ|つら|辛|しんど|無理|嫌|いや(?!、)|も(?:たな|ちませ|たん|たず)|持(?:たな|ちませ|たず)|大変|疲れ|取れ(?:な|ま)|回(?:らな|りませ)|倒れ|許(?:さ|せ)|不満|不平|文句|苦情|クレーム|怒ら|事故|ミス"
    private const val AND_SO = "(?:体が|からだが|身体が|体力(?:が|的に)|疲れが|さすがに|ちょっと|本当に|とても|絶対(?:に)?|(?:みんな|皆|周り|現場|家族)(?:さん)?(?:が|も|から|に)?|、)*"
    private val DISLIKES = Regex("(?:避け|控え)たい|たくない|嫌|(?<=[はがもの])いや(?!、|い)|いや(?:です|だ|な(?:ん|の))|困る|困り|ちょっと(?:ね|な|…|$)|きつい|しんどい|つらい")
    // 逆接の後ろで言い切り直す話
    private val AGAINST = Regex("(?:けれども?|けど|ものの|(?<=[すだ])が)、")
    private val PLACED = Regex("(?:入れ|いれ|組[みま]|し|続け)(?:ない|ません|ず)|避け|やめ|控え|禁止|だめ|ダメ|駄目|なし|不可|ng|に(?:して|する)")
    // [AiMeaning] の打ち消しのほかの、入れない言い方（「禁ずる」「入れんといて」「行わない」）
    // そのシフトのほかの話（「…は休みで、ほかのシフトは入れない」「（それ以外は不可）」）
    private val OTHERS = Regex("[、,(]?(?:(?:それ|これ)以外|その(?:ほか|他)|(?<=^|[^\\p{L}\\p{N}]|[でにてしはがねよくも])(?:ほか|他|別))(?:の(?:シフト|勤務|もの|仕事))?に?(?:は|を|も|が)")
    // 「勤務は禁止」（休みを、必ずの言い方で言った）
    private val BANNED_WORK = Regex("(?:禁止|不可|ng|だめ|ダメ|駄目)$")
    // 「連勤は5日まで。6日目は休み」の日
    private val NTH_DAY = Regex("(?:[0-9]{1,2}|[一二三四五六七八九十])日目")
    private val REFUSED = Regex("(?:に|と|は|を|も)せず(?<!気にせず)|ない(?:ほう|方)が|(?:ほし|欲し)く(?:な[いく]|ありません)|禁ず|んといて|へん(?:で|よう)|行わ(?:ない|ず)|行いません|組まれない|あり(?:え|得)(?:ない|ません)|考えられ(?:ない|ません)|^(?:が|は|を|に|も|、)*(?:持って|入って)?(?:こない|来ない|きません|来ません)|持ち込(?:まない|みません)|続か(?:ない|ず|せ(?:ない|ず))|続きません|(?:望ま|好ま)しく(?:な|あり)|(?:よ|良|よろし)く(?:な[いく]|ありません)|勘弁")
    // 「日勤以外なら…何を入れてもいい」「日勤を入れるくらいなら、遅番に」「日勤を入れるよりは」
    private val OUT = Regex("^以外(?:なら|は|だったら|であれば|でしたら)、?$|(?:くらい|ぐらい)なら、?$|(?:入れる|する)よりは?、?$")
    private val INSTEAD = Regex("(?:くらい|ぐらい)なら、?$|(?:入れる|する)よりは?、?$")
    // 「…は休みで、やっぱりそれはいいや、」
    private val NEVER_MIND = Regex("とは?(?:まで(?:は|も)?)?(?:言い|いい|言わ|いわ|思い|思わ)(?:ません|ない)|(?:やっぱ(?:り)?|今の|さっきの|それ)(?:は|も)?、?(?:それ|今の|これ)?(?:は)?、?(?:いい(?:や|です|わ)|なし(?:で)?|やめ|忘れ|取り消|無視)")
    // 起きたことの報告（「先月は…入れられませんでした」「今の表だと…になっています」）。「ということになっています」は決まりの言い方
    private val REPORT = Regex("(?:${AiOrders.DID}|ませんでした|(?<!こと|決まり|きまり|ルール|よう|約束)に(?:なって|なり)い?(?:ます|る|た)|ちゃって(?:い)?(?:ます|る))(?:ね|よ|が|けど|ので|から|、)*$")
    private val NOT_AGAIN = Regex("(?:そう|それ|これ|同じ(?:こと)?|その(?:よう|並び))[^。]*(?:ない|ません|ず)|(?:それ|これ|そういうの)[^。]*(?:避け|やめ|なくし|防)")
    private val TWICE_NOT = Regex("(?:ない|なく|ません|無い|無く)、?(?:という|っていう|って)?(?:こと|の|日|状態|(?:シフト|勤務)表?|並び方?|組み方|入れ方|組み?合わせ|人|ところ|パターン)?(?:が|は|の|も|を)?(?:い?ないよう|無いよう|避け|やめ|だめ|ダメ|駄目|禁止|ng|なくし|(?:組ま|作ら|つくら|出さ)(?:ない|ず)|(?:組み|作り|つくり|出し)ません|困|嫌|まず(?:い|く)|つら|よくな|良くな|わけには(?:いか|いき))" +
        "|(?:ない|なく)(?:(?:シフト|勤務)表?|並び方?|組み方|パターン|日)に(?:し|なら)(?:ない|ず)" +
        "|(?:ない|ません)(?:という|っていう|って)?(?:こと|の|日|状態|まま)(?:が|は|の|も|だと|では)?、?$AND_SO(?:$HARD)|(?:なし|無し)(?:は|が|も|だと|では|とか)、?$AND_SO(?:$HARD|避け|やめ|禁止|ng|不可)|しか、?(?:$HARD|ng|不可|考えられ|あり得|ありえ)")
    // 「休みを抜かないで」「休みは省略しないで」と、「休みなしで（日勤はやめて）」
    private val KEPT = Regex("以外(?:は|に)?(?:あり|有り)(?:えない|得ない|えません|得ません)|(?:省略し|カットし|無視し|省か|抜か|飛ばさ|削ら|なくさ|無くさ|なくなら|無くなら|忘れ|外さ|潰さ|つぶさ|奪わ)(?:ない|ず|ません)|(?:抜き|飛ばし|削り|なくし|無くし|外し|潰し|つぶし)ません")
    private val LEFT_OUT = Regex("(?:も|を|は)?(?:なし|無し|入れず|挟まず|はさまず|取らず|とらず|置かず)(?:に|で)?の?、?")
    private val OTHER_THING = Regex("^(?:の(?:日|人|間))?(?:に(?:は|も|して|し)?|は|中(?:に|は)?|なのに|だから|(?:です|なの)(?:から|で))、?(?:会議|研修|用事|予定|行事|委員会|残業|連絡|電話|呼び出し?|仕事)")
    private val UNDECIDED = Regex("(?:か(?:どうか)?|べきか)(?:を|は|で)?、?(?:いま|今|まだ)?(?:検討|考え(?:中|て)|迷|悩|相談(?:中|して)|思案)")
    // 「日勤を入れる」「日勤にすること」と、入れるとだけ言った話と、それを次の文で断る言い方
    private const val DO = "(?:する|入れる|いれる|入る|なる|組む|組み込む|つける|付ける|置く|来る|くる|続ける|続く|つなげる|やる|配置する|割り?当てる|並べる)"
    private const val THING = "(?:こと|の|ケース|場合|パターン|並び|シフト|勤務|もの)"
    private const val ACT = "$DO$THING?"
    val JUST_ACT = Regex("(?:に|を|は|が|で|も|と|へ)*(?:$ACT)(?:です|、)*")
    // 「日勤を入れるのと、遅番の次の日に日勤を入れるのはやめて」の、並べた前の話と、後ろの話
    val LISTED_ACT = Regex("(?:に|を|は|が|で|も|と|へ)*$DO$THING(?:と|や|も|とか|、)+")
    val NAMED_ACT = Regex("^(?:に|を|は|が|で|も|と|へ)*$DO$THING")
    private val ENDS_ACT = Regex("(?:$ACT|連続|連勤)(?:です|、)*$")
    private val THAT_NOT = Regex("^[^\\p{L}\\p{N}]*(?:(?:こ(?:れ|の(?:並び方?|順番?|組み方|パターン|入れ方))|そ(?:れ|の(?:並び方?|順番?|組み方|パターン|入れ方))|(?:こう|そう)いう(?:の|並び|組み方)|どれも|どちらも|どっちも|両方(?:とも)?|以上|上記)(?:ら)?)?(?:は|を|が|も|って)?、?(?:絶対(?:に)?|必ず|なるべく|できれば|できるだけ|全部|すべて|一切|、)*(?:避け|やめ|なくし|防|禁止|だめ|ダメ|駄目|ng|不可|なし(?:で|に|$)|無しで?|(?:し|入れ|組ま)ない)")
    // 強さだけを緩める「いい」（「できればでいいけど」「なしくらいでいいや」「できれば避ける、程度でよい」）と、そうしないと困る話（「休みにしないと困ります」）
    private val WEAK_FINE = Regex("(?:(?:$SOFT)[」』]?(?:程度|くらい|ぐらい)?|程度|くらい|ぐらい)で(?:も)?、?$FINE")
    private val OUGHT = Regex("(?:ないと|なければ|なくては|なきゃ|なくちゃ)、?$AND_SO(?:いけ|なら|まず|$HARD)|ねばなら")
    /** 「休みじゃないとダメ」「続けないときつい」「休みなしは困る」と、二重に打ち消して、そうしたいと言っている話か。 */
    fun insists(c: String): Boolean = OUGHT.find(c)?.let { !negates(c.substring(0, it.range.first)) } ?: TWICE_NOT.containsMatchIn(c)
    // 頼みの言い切り・わけの終わり・別の物の話（「残業もなしで」）・体の話、と、頼みを言い直す話の頭（[request]）
    private val REQUESTED = Regex("(?:ください|下さい|ほしい|欲しい|お願い(?:します|したい|いたします|致します)?|たい|(?:もらえ|いただけ|頂け|くれ)(?:ますか|ませんか|ると|たら))(?:です)?(?:ね|よ|な)*$")
    private val REASON = Regex("(?:ので|から|ため|んで|もので|のです|んです)(?:です)?(?:ね|よ|、|[)]|よろしく|宜しく|お願い(?:します|いたします)?)*$")
    private val OWN_TALK = Regex("^(?!それ|これ|そう|こう|この|その|ここ|そこ|あれ|絶対|必ず|(?:$SOFT))[^、。はもをが]{1,10}(?:も|は|を|が)")
    private val TIRED = Regex("^(?:とても|かなり|さすがに|本当に|すごく)?(?:体|からだ|身体|疲れ|疲労|眠|しんど|つら|辛|きつ)")
    private val TURNS = Regex("^(?:は|と(?!て|に)|って|なんて|とか|という|けど|けれど|でも|しかし|ただ)|じゃな|では?な(?:い|く)|逆|違|やっぱ|取り消|^やめ(?:て|る|ます)?(?:ください|下さい)?$")
    // 入れたときに起きる悪いこと（「日勤を入れると、体を壊します」）と、良いとも悪いとも言えない話（「日勤だと、朝が早いです」）
    // 「先月は…入っていて大変でした」: 前にあったことの話
    private val WAS = Regex("(?:でした|かった(?:です)?)(?:ね|よ|が|けど|ので|から|、)*$")
    private val HARM = Regex("壊(?:す|し|れ)|(?:も|持)(?:たない|ちません|たず)|取れ(?:ない|ません|ず)|不満|苦情|クレーム|ミス|事故|怒ら|疲れ(?:る|ます|て(?!い(?:る|ます)人)|が(?!取れ(?:る|ます|て)))|大変|倒れ|(?:回|まわ)(?:らな|りません)|ひど|眠(?:い|く)|負担|無茶|危な|危険|(?:体|身体)に悪|しんど|きつ|つら(?!い)|つらい|辛い")
    private val OUTCOME = Regex("(?:入れる|いれる|入る|する|なる|組む|続ける|続く|置く|つける|付ける|だ)と(?!(?:いう|いっ|いい|良|よい|嬉|うれ|助か|ありが|楽|幸|喜|決|きめ|定|し(?:て|ます|た)|する|のこと|の事|お願|おねが|思|おも|考|言|なっ|な[るり]|理想|ベスト|安心|ね|よ))、?(?!(?:いい|良|よい|嬉|うれ|助か|ありが|楽|幸|喜|理想|ベスト|安心|みんな(?:が|も)?(?:助か|楽|喜)))[^、。]")
    // 「休み、難しければ遅番」「休みか、だめなら遅番」: 後ろのシフトは、できないときの代わり
    private val OR_ELSE = Regex("、?(?:それ(?:が|も)|もし|どうしても)?、?(?:(?:難し|むずかし|厳し)ければ|(?:無理|だめ|ダメ|駄目)(?:なら|だったら|であれば|な(?:とき|時|場合|日)(?:は|に)?)|(?:(?:でき|取れ|とれ|入れ)な|な|無)ければ|(?:(?:でき|取れ|とれ|入れ)?ない|できません)(?:とき|時|場合|日)(?:は|に)?)、?$")
    // 次の決まりの頭（「…は休み、週に2日は」「…は休み、連勤は5日まで」「…、山本さんは」）
    private val NEXT_RULE = Regex("(?:毎?週|月)に?(?:[0-9]{1,2}|[一二三四五六七八九十]+)[日回](?:以上|くらい|ぐらい)?(?:は|を|に|も)?|(?:毎週|毎月)(?:は|に)?|(?:[0-9]{1,2}|[一二三四五六七八九十]+)日(?:間)?(?:に|で|の(?:中|うち|間)(?:に|で)?)(?:[0-9]{1,2}|[一二三四五六七八九十]+)[回日](?:以上|くらい|ぐらい)?(?:は|を|も)?|(?:連勤|連続勤務)[^、。]*|(?:[0-9]{1,2}|[一二三四五六七八九十]+)連勤[^、。]*")
    private val NEXT_WHO = Regex("^[^、。]{1,14}(?:は|も|の|には|だけは|について(?:は)?)$")
    private val CONTRAST = Regex("^(?:は|が|を)?(?:じゃ|では)な(?:く|い)")
    private val NOTHING = Regex("(?:と|や|も|および|及び|など|等|の|は|[^\\p{L}\\p{N}]|を?(?:追加|登録|設定|新設)(?:のこと|する(?:こと)?|します|して(?:ください|下さい)|(?:を)?お願いします)?)*")
    // 「夜勤→休み→日勤、この順番を基本に」の、並びを受ける語
    private val REFERS = Regex("^(?:、|と|って|の)*(?:この|その|という|っていう|の)(?:順番?|並び方?|流れ|パターン|組み方|回し方)")
    private val BARE_DAY = Regex("(?:次の日|翌日)$")
    private val ARROW = Regex("[^\\p{L}\\p{N}]*(?:[→⇒➡]|[-=]>)[^\\p{L}\\p{N}]*")
    // 相手を先に言う形の、相手から先頭のシフトまで（「休みを夜勤の翌日に」「休みにしてほしいのは、夜勤の次の日」）と、日の後ろ
    private val SAID_FIRST = Regex("^(?:を|は|が|も)?$|、$|(?:の|こと)(?:は|が)$")
    private val CLEFT_END = Regex("(?:の|こと)(?:は|が)$")
    private val AFTER_DAY = Regex("(?:に|は|には|も|です|だ|ね|よ|な|さ|、|[?]|の(?:話|こと))*")
    private val TOPIC = Regex("[はも]、?$")
    private val OPEN = Regex("$FINE|(?<!不)可(?!能)|入れて(?!も)|入っても")
    private val WISHED = Regex("^、?(?:に|を|は|が|で|と|って)?(?:必ず|なるべく|できるだけ|できれば|なんとか|ちゃんと|一番|いちばん|優先(?:的に)?|、)*(?:の?(?:ほう|方)が(?:いい|良い|よい|嬉し|うれし|助か|ありがた)|し(?:て|、|たい|ます|ましょ|よう|とい|とく)|する(?!の(?:も|は))|なる|なって|入れ(?:る|て|た|ます|、|よう)|いれ|つけ|付け|取|と(?:る|って)|組|もら|お願|必要|確保|ほしい|欲しい|いい|良い|よい|理想|望まし|基本|原則|優先|固定|決ま|です|だ|ませ|ん[でだ]|で(?:あげて|ほしい|ください|もら|お願|、|$)|と[しす]|という|推奨|ベスト|必須|マスト|あげ[てるたまよ]|でき(?:ます|ません|る|ない)|続け|つづけ|回し|回す|くる|来る|ね|よ|$)")

    private const val TITLE_END = "(?:です|は(?:以下|次|下)(?:の(?:とおり|通り))?(?:です)?|(?:へ|に)、?(?:以下|次|下記?)(?:の(?:もの|並び|とおり|通り))?を?(?:登録|追加|設定)(?:のこと|する(?:こと)?|します|して(?:ください|下さい))?)?"
    private val BAN_TITLE = Regex("[^\\p{L}\\p{N}]*(?:(?:次|以下|下)の)?(?:$SOFT|基本|原則|絶対(?:に)?)?(?:(?:並び|順番?|シフト|組み?合わせ|勤務)(?:の|は|で|を)?)?(?:禁止|厳禁|ng|不可|だめ|ダメ|駄目|(?:入れ|並べ|続け|し)(?:ない|ては?(?:いけない|だめ|ダメ|ならない))|(?:入れ|並べ)たくない|避け(?:る|たい|てほしい)|回避|なし|無し)な?(?:の|する|にする)?" +
        "(?:シフトの?|勤務の?)?(?:並び方?|順番?|組み?合わせ|パターン|もの|シフト|こと|事項|ルール|決まり)?$TITLE_END[^\\p{L}\\p{N}]*(?:[(][^)]*[)])?[^\\p{L}\\p{N}]*")
    private const val WANT_TITLE = "(?:(?:次|以下|下)の)?(?:$SOFT)?(?:守るとよい|守りたい|守ってほしい|守(?:る|って)|続けたい|推奨(?:する|の)?|望ましい|理想の|こうしたい|そうしたい|希望の|お願いしたい)(?:シフトの?|勤務の?)?(?:並び方?|順番?|パターン|こと|もの|決まり|ルール)$TITLE_END"
    private val WANT_LINE = Regex("[^\\p{L}\\p{N}]*$WANT_TITLE[^\\p{L}\\p{N}]*")
    private val WANT_LEAD = Regex("$WANT_TITLE[^\\p{L}\\p{N}]*$")
    // シフトに掛かる語（「2回目の夜勤」「忙しい日の夜勤」「続いた夜勤」）
    private val ADNOMINAL = Regex("(?:(?<!あと)の|[たるいな]|目|曜|時|とき|日|場合)$")
    private const val DAY_WORD = "(?:次の日|翌日|翌朝|(?:あくる|明くる)[日朝]|あと|後|次|翌)"
    private const val WHEN = "(?:ら|人(?:は|には|に)?|とき(?:は|に)?|時(?:は|に)?|場合(?:は|に)?|日の|、)"
    private const val NUM = "([2-4二三四])"
    private val NEXT_PLAIN = Regex("(?:の|を?(?:入れ|し|やっ|やらせ)た$WHEN*|に(?:入っ|つい|就い)た$WHEN*|が?(?:入っ|終わっ)た$WHEN*|を?(?:入れる|する|やる|組む)(?:なら|と|とき(?:は)?|場合(?:は)?|人(?:は|には)?)|の?人(?:は|には)、?)?、?(?:$DAY_WORD(?:の日)?(?:と(?:その)?(?:次の日|翌日|翌々日|次))?|の?明け(?:の日|た日)?(?:と、?(?:その)?(?:次の日|翌日|次))?|(?:の?明けの)(?:次の日|翌日)まで)(?:の(?=$NUM))?(?:(?:に|は|を|も|から)?${NUM}(?:日(?:間)?(?:続けて|連続で?|とも)?|連))?(?:に|は|には|も|にも|を|って|、)*")
    private val BARE_NEXT = Regex("[^\\p{L}\\p{N}]*(?:次の日|翌日)(?:は|も|には)?、?|[^\\p{L}\\p{N}]*")
    private val MID_PLAIN = Regex("(?:を|は|も|に)?(?:(?:入れ|し)(?:ない(?:で|ように)|ず(?:に)?)|(?:じゃ|では)なく(?:て)?|避け(?:て)?|やめて|なしで)、?|(?:だ|です)?、")
    // 「休みを2日つける」の日数
    private val DAYS_OF = Regex("^(?:を|は|が)?(?:続けて)?${NUM}日(?:間)?(?:続けて|連続で?|とも|ぶん|分)?")
    private const val WANT_END = "(?:て|で|ください|下さい|ほしい|欲しい|もらいたい|もらって|もらう|もらいます|いただく|いただいて|望ましい|理想|もらえ(?:ますか|ませんか|ると|たら)|いただけ(?:ますか|ませんか|ると)|いただきたい|くれ(?:ますか|ませんか|ると)|あげ(?:て|たい|る)|やって|ようにして|お願い|ねがい|いたします|し(?:ます|たい)|です|ます|だ|と|思い?(?:ます|う)|いい|良い|よい|助かります|助かる|嬉しい|うれしい|ありがたい|ね|よ|な|ん|こと|の|が|ように|に|、)*"
    private val WANT_TAIL = Regex("(?:(?:に|を|は|が|で|と|って)?(?:する|します|し(?:て|たい|ときたい|とい?て|ておいて|てあげて|ましょう|よう|とく|$)|した(?:ほう|方)が(?=いい|良い|よい)|あげ(?:る|ます|て|たい|よう|$)|なる(?:ように)?|入れ(?:る|ます|て|たい|といて|ておいて|ましょう|よう|$)|いれ(?:る|ます|て|たい)" +
        "|つけ(?:る|ます|て|たい)|付け(?:る|ます|て|たい)|取(?:る|って|りたい|らせて|らせたい|らせる)|とら(?:せて|せる|せたい)|組(?:む|んで|みたい)|確保(?:する|します|して|したい)?|お願い|ほしい|欲しい|(?<=が)(?:いい|良い|よい|理想|望ましい|基本|原則|一番いい|ベスト)|(?:の)?(?:ほう|方)が(?:いい|良い|よい|嬉しい|助かる)|(?:を)?(?:基本|原則|推奨|理想)(?:とする|とします|とし|にする|にし(?:て|ます|たい)|です|で)?|(?:の|こと)が(?:望ましい|理想)|です|だ|という(?:こと|決まり|ルール)(?:に|で|です)(?:なって(?:い)?ます|して(?:い)?ます|お願い)?)$WANT_END" +
        "|ませ(?:て|る|ます|たい|よう|$)$WANT_END|ん(?:で|だ)$WANT_END|(?:に|で)?(?:ね|よ|な)*、?|で(?:あげて|ほしい|ください|もらい?|お願い)$WANT_END)")
    private val WANT_WHY = Regex("ので|(?<!組)(?<!^休)(?<!^)んで(?![すいほくもあ])|から|ため|のに|けど|(?<=[すだい])が、?$")
    // 「必ず」の言い方（「守るとよい並び」は、できるだけ守る決まり）
    private val FIRM_WANT = Regex("(?:絶対|ぜったい|必ず|かならず|決して|徹底(?:して)?|必須|マスト|厳守)(?:に|で)?|(?:が|は)?必要")
    private val USUAL = Regex("$SOFT|基本(?:的に)?(?:は)?(?!と)|原則(?:として)?(?:は)?|(?:みんな|全員|皆)(?:は|が|も)?|なんとか|ちゃんと|まず(?:は)?|ま[あぁ]")
    private val CONDITION = Regex("(?<![しっれ])たら|場合|とき(?!どき)|時(?:は|に|だけ)|(?<!な)なら(?!な[いかくけ]|[ぬずんべび])|れば|限り|(?:回|日|つ)目|最後の|最初の|単発の")
    // 言い切った後ろの、中身を変える話（「…は休みで、佐藤さんだけ例外に」「…休み、それが無理なら」）
    private val AFTER_ALL = Regex("例外|だけ|除|以外|別|やっぱ|違|逆|それはいい|いらない|取り消|場合|とき|なら|れば|(?:て|で)も、?$FINE")
    // 「日勤でもいい」「遅番は構わない」: 決まりにしない話（「休みがいい」は、そうしたい話）
    private val EITHER_WAY = Regex("(?:て|で)も、?$FINE|(?:は|なら|でも?)、?(?:$FINE|可(?!能))|なくて(?:も)?、?$FINE|(?<!不)可(?!能)|(?:必要|こと)(?:は|が)?(?:ない|ありません)")
    private val INVITED = Regex("(?:し|入れ|いれ|でき)(?:ません|ない)[?]$")
    private val ALLOWS = Regex("(?:入れ|いれ|入っ|はいっ|組ん|つけ|付け|並べ|置い|当て|し|なっ|来)(?:なく)?(?:て|で)も(?!ら|う)|(?:問題|負担|支障|違反|迷惑|邪魔|文句|苦情|不満|反対|制限|注意|指摘|心配)[^、。]{0,6}(?:ません|ない|なかった|なし)|(?:入れ|いれ|入っ|組ん|し|外し|なくし|やめ)て、?$FINE|(?:もらって|いただいて|頂いて)も?、?$FINE(?!(?:です|でしょう)?か)|^[^、。]{0,10}(?:(?:決め|定め)(?:な[いく]|ません)|こだわ(?:らな|りませ)|気にし(?:な[いく]|ません)|自由|任せ|まかせ)")
    // 許す・相談する・今の様子を言うだけの話（「日勤はありです」「日勤が入っています」「日勤が多いです」）と、尋ねる話（「日勤は入りますか」。「日勤にできますか」は頼み）
    private val LOOSELY = Regex("^[^、。]{0,8}(?:可能(?!な(?:限|範)|なら|であれば)|あり(?:です|だ|で|$)|平気|認め(?:る|ます)|許可(?:する|します|$))|について|入って(?:い)?(?:る|ます)$|(?:多|少な)い(?:です|ね|よ|な|の|ん|だ|、)*$")
    private val ASKS = Regex("(?<!いい)(?<!よろしい)(?<!大丈夫)(?:です|でした|ました|(?<!でき)(?<!もらえ)(?<!いただけ)(?<!頂け)(?<!くれ)(?<!願え)ます|の|る)か[?]?$")
    private val NEXT_OWNER = Regex("[^、。]{1,14}?(?:の|は|も|には|だけは?)$")

    // 「できれば」から、その並びの言い始めまでに挟まってよいもの（「できればなんですが、」「できれば来月から」）
    private val SOFT_LINK = Regex("(?:なんですが|なんですけど|なんだけど|で(?:いい|良い|よい)(?:です)?(?:が|けど|から|ので)?|は|で|[、,])*[^、,]{0,12}")
    // 言い切った後ろの「できれば」が、その並びの強さの話になる続き（「できればでいいです」「できればお願いします」「なるべく避けて」）と、別の話（「できれば1回で」「なるべく早く」）
    private val AFTER_SOFT = Regex("^(?:[」』)]|(?:で|なら|は|の話|程度|くらい|ぐらい|なん(?:です|だ)?けど|ですけど|ですが|だけど|、)*(?:も)?、?(?:$FINE|お願い|おねがい|頼み|よろし|宜し|です|だ(?!め)|ね|よ|な(?!し|く|い)|$)|(?:で|に|は|そう|そのように|、)*(?:(?:入れ|組[みま]|続け|し|つけ|付け|置[かき])(?:ない|たくない|ません|ず)|避け|やめ|控え|な[しく]|無し|守|そうし|そのように|そう(?:いう|お|で|し)))")
    private val OTHER_TALK = Regex("^[^。]{0,14}?(?:[0-9一二三四五六七八九十]+(?:日|回|月|人|名|時)|早|すぐ|公平|平等|均等|同じ|来月|今月|来週|翌|次の|間を|空け|から|みんな|全員|ずつ|多|少な|長|短|確認|相談|返事|連絡|教え)")
    // 「なるべくじゃだめ」「できればではなく」は、必ずの話。「絶対とは言いませんが」は、必ずではない話
    private val NOT_SOFT = Regex("(?:$SOFT)(?:(?:じゃ|では)(?:だめ|ダメ|駄目|なく|ない)|、?(?:いや|いえ)、)")
    // 「全部できるだけでいいから」「どっちもできればの話ね」
    private val EVERY_ONE = Regex("全部|ぜんぶ|全て|すべて|どれも|どちらも|どっちも|両方|いずれも|2つとも|二つとも")
    // 「なるべく早くお願いしたいのですが、」「残業はなくしてください、」: 続け方の話の前の、言い切った別の話
    private val SETTLED_TALK = Regex("(?:早|すぐ|確認|相談|返事|連絡)[^、。]{0,6}(?:お願い|ほしい|欲しい|たい|くだ|下さ)|(?:ください|下さい|ないで|お願いします)$")
    // 「避けたい」「ないほうがいい」「努める」（「基本」「原則」は、例外のある決まりとも読める＝入れない）と、必ずと同じに読める言い切り
    private val CHAINED = Regex("(?:を|は|も|に)?(?:避け(?:て)?|控え(?:て)?|やめ(?:て)?|(?:入れ|し|組ま|置か|付け|つけ)(?:ず(?:に)?|ないで)|なし(?:で|に(?:し(?:て)?)?)?|なく(?:し(?:て)?)?)、?")
    private val AGREED = Regex("(?:避け|控え)(?:たい|られ)|(?:ほう|方)が.+|望ましい|努め|心がけ|心掛け|配慮|目標|理想|あげたい")
    private val STRICT = Regex("禁止|禁ず|厳禁|不可|認め(?:ない|ません|られ(?:ない|ません))|許(?:さない|しません|可しない)")
    private val NOT_FIRM = Regex("(?:絶対|必ず)[^、。]{0,8}?、?(?:って|と)(?:言|い)いたい(?:ところ|とこ|けど|けれど|が)|(?:絶対|必ず)(?:に)?(?:と(?:は|まで)(?:言|い[いわ])(?:いません|わない|いませんが|わないけど)|(?:で|じゃ)(?:は)?な(?:い|く))")
    private val ORDER = Regex("前の日|前日|の前に|の前は|の前の|前には")
    private val DAYS_ON = Regex("翌々日|翌翌日|次の次の|[2-9二三四五六七八九]日(?:後|あと)|明けの(?:次の日|翌日|次)")
    private val ONE_DAY = Regex("同じ日|同日|一緒|同時|ペア")
    private const val DATE = "(?:(?:[0-9]{1,2}月)?[0-9]{1,2}日|[0-9]{1,2}/[0-9]{1,2})"
    private val TERM = Regex("$DATE(?:から|〜|~|-)$DATE?(?:まで)?(?:の(?:間|あいだ|期間))?(?:だけ|のみ|に限り|限定)?(?:で|は|に|も|ね|、)|(?:今月|来月|今週|来週|今回|年末|年始|年末年始|お盆|正月|連休中|第[1-6一二三四五六]週|前半|後半|月末|月初め?)(?:の(?:間|あいだ))?(?:だけ|のみ|限定|に限)|(?:年末年始|お盆|正月|連休中|夏休み(?:中)?|冬休み(?:中)?)(?:の間)?(?:は|に|も)|" +
        // 「第3週は」「来週の夜勤は」。「今月は」「来月は」は、作る月のどの日にも効く話（期間の一部ではない）
        "(?:今週|来週|再来週|第[1-6一二三四五六]週|[1-6一二三四五六]週目|最(?:終|初の)週|当面|当分|しばらく|前半|後半|上旬|中旬|下旬|月末|月初め?)(?:の(?:間|あいだ))?(?:は|に|も|の|、)")
    // 「15日までは夜勤の次の日を休みにして」（同じシフトの続け方では、「夜勤は4日まで」と日数の話になる＝見ない）
    private val TERM_DAY = Regex("(?:^|[、。])$DATE(?:まで|以降|以後|以前)(?:の(?:間|あいだ|期間))?(?:だけ|のみ)?(?:は|も|の|、)")
    // 「第3週に休み以外を3日以上で、夜勤の次の日は…」の第3週は、そこで言い終えた回数の話
    private val TERM_OWN = Regex("(?:週|半|旬|末|初め?|中|正月|盆|年始)(?:の(?:間|あいだ))?に[^、。]*[0-9一二三四五六七八九十]+[回日人](?:以上|以下|まで|ずつ)?(?:(?:入れ|いれ|とっ|取っ|し)て|にして|に|で)?、")
    private val ONLY_DATE = Regex("(?:^|、)(?:[0-9]{1,2}月)?[0-9]{1,2}日(?:は|に|も|から)?$")
    private val DATED = Regex("(?<![0-9])(?<!週)(?<!週に)(?<!月に)(?<!最低)(?<!連勤は)(?<!連勤の上限は)(?:[0-9]{1,2}月)?[0-9]{1,2}日(?:は|の(?!中|うち|間)|に(?![0-9一二三四五六七八九十]+[回日])|も|が(?!限度|上限|最大|最長)|と|、)|[0-9]{1,2}/[0-9]{1,2}")
}
