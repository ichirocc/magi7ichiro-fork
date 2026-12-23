package com.magi.app.ui

import com.magi.app.model.MagiState
import com.magi.app.model.ShiftRole

/**
 * 文で言った、日をまたぐ並び（[orders]）と、同じシフトの続け方（[runs]）を読む（3.727.168、AI は使わない）。[AiSentence] が分けた文の字だけを見る。
 * 並びを入れたいのか入れないのか・強さは決めない（[AiSequence] が、言い切り [Order.tail] の言い方で決める）。
 */
internal class AiOrders(private val st: MagiState, private val said: AiSentence) {
    /** 言い方の形: 次の日（「X の次の日は Y」）・前の日（「X の前の日は Y」＝Y→X）・並べた順（「X、Y、Z の並び」）。 */
    enum class Form { NEXT, BEFORE, LIST }

    /** 文で言った並び [shifts]（「X の次の日は Y と Z」は X→Y と X→Z の 2 つ、「X→Y→Z」は 1 つ、「X の後は 2 日休み」は X→休→休）と、それをどうするかを言った所 [tail]（「日勤も夜勤もなし」の日勤は、並べた終わりの「もなし」まで）。
     * [part]＝言った文（[line] 番目）。[open]〜[from]＝この並びの言い始めまで（前のシフトの後ろ、無ければ文の頭から）、[tailAt]〜[to]＝[tail] の場所。
     * [link]＝2 日の並びの「次の日は」の言い方（「の次の日は」。ほかの形は null）、[mid]＝続けて言った 2 つ目からの、前のシフトの後ろからこのシフトの手前まで（「を入れないで、」）。
     * [day]＝日の言い方（「の次の日は」。「休みにしてほしいのは、夜勤の次の日です」は「の次の日」）、[mark]＝シフトに付けた印（「×日勤」「日勤 ×」）。[hung]＝言い切りが無く、後ろの並びの「入れない」が掛かるのかもしれない（「夜勤の次の日は日勤、遅番の次の日は…を入れない」）。[lead]＝先頭のシフトが続いた後の話（「2 日続いたら、次の日は」）なら、その日数。[times]＝後ろのシフトを続ける日数。[far]＝すぐ次の日ではない話（「翌々日」）。[span]＝「後 2 日間は日勤を入れない」（どの日も入れない＝続けて 2 日の話ではない）なら、その日数。[loose]＝順か相手が言い切れていない。[like]＝「遅番も同じ」と、どうするかを前の並びに任せた、その並び。[implied]＝「夜勤に入ったら休み」と、次の日とは言っていない。 */
    class Order(val shifts: List<Int>, val tail: String, val part: String, val line: Int, val open: Int, val from: Int, val tailAt: Int, val to: Int, val link: String? = null, val mid: String? = null,
                val form: Form = Form.NEXT, val lead: Int = 1, val times: Int = 1, val far: Boolean = false, val loose: Boolean = false, val mark: Char? = null, val day: String? = link, val hung: Boolean = false, val span: Int? = null, val like: Order? = null) {
        val implied get() = link != null && !NEXT_DAY.containsMatchIn(link) && !PREVIOUS_DAY.containsMatchIn(link) && DOING.containsMatchIn(link)
        fun with(tail: String = this.tail, tailAt: Int = this.tailAt, to: Int = this.to, hung: Boolean = this.hung, like: Order? = this.like) = Order(shifts, tail, part, line, open, from, tailAt, to, link, mid, form, lead, times, far, loose, mark, day, hung, span, like)
    }

    /** 同じシフト [k] を続けてよいのは [cap] 日まで・続けるなら [floor] 日以上（言っていない側は null）。[fixed]＝「2 日続けて入れて」＝下限か、ちょうどかが決まらない。[sure]＝この読み方に要る語だけで言い切っている。
     * [bare]＝「夜勤の 3 連続」「単発の休み」と、どうするかを言わない（上の見出しで決まる）。[part] の [from]〜[to]＝言った所、[lead]＝数を言った前の文（「夜勤は 2 日まで。それ以上は続けないで」）。 */
    class Run(val k: Int, val cap: Int?, val floor: Int?, val sure: Boolean, val fixed: Boolean, val bare: Boolean, val part: String, val line: Int, val from: Int, val to: Int, val lead: String? = null) {
        val text get() = part.substring(from, to)
        fun with(cap: Int? = this.cap, floor: Int? = this.floor, fixed: Boolean = false) = Run(k, cap, floor, sure, fixed, false, part, line, from, to, lead)
    }

    val lines: List<String> = said.sentences
    val orders: List<Order> by lazy {
        val out = ArrayList<Order>()
        lines.forEachIndexed { n, part -> out += read(part, n, out.filter { it.line == n - 1 }) }
        // 「夜勤の次の日は休み、あ、逆でした。休みの次の日が夜勤です」と、後ろの文で言い直した並び
        out.filterNot { o -> spared.any { it.line == o.line && o.shifts.all { k -> k == it.k } } || BACKWARD.containsMatchIn(o.tail) && out.any { it.line > o.line && it.shifts == o.shifts.reversed() } }
    }
    /** 「夜勤の後 2 日間は夜勤を入れない」「夜勤をしたら 3 日は夜勤を入れない」: 同じシフト [k] を [days] 日空ける話（[line] 番目の文）。間隔の話として聞く（[AiMeaning.gaps]）。 */
    class Spared(val k: Int, val days: Int, val line: Int)
    val spared: List<Spared> by lazy { lines.flatMapIndexed { n, part -> words(part).zipWithNext().mapNotNull { (a, b) ->
        SPARED.matchEntire(part.substring(a.to, b.from))?.takeIf { a.k == b.k && AiMeaning.negates(part.substring(b.to)) }?.let { AiInput.numeral(it.groupValues[1]) }?.let { Spared(a.k, it, n) } } } }
    /** 文の一部 [part] だけで言っている並び。 */
    fun within(part: String): List<Order> = read(part, 0, emptyList())

    /** シフト [ks] を、文でこの順に並べて書いているか（「遅番、日勤、夜勤はやめて」）。 */
    fun inLine(ks: List<Int>): Boolean = lines.any { p -> !said.names(p) && AiMeaning.groupsIn(st, p).isEmpty() && words(p).let { ws -> ws.windowed(ks.size).any { w -> w.map { it.k } == ks && w.zipWithNext().all { (a, b) -> p.substring(a.to, b.from).let { it.isEmpty() || it != "と" && SEPARATED.matches(it) } } } } }
    /** シフト [k] は休みか。 */
    fun rests(k: Int): Boolean = st.shifts[k].role == ShiftRole.Rest
    /** 文 [c] に、続け方・並びの話の語（続ける・まとめる・次の日・並び）があるか。 */
    fun cued(c: String): Boolean = CUE.containsMatchIn(c) || NEXT_DAY.containsMatchIn(c) || PREVIOUS_DAY.containsMatchIn(c) || ORDERED.containsMatchIn(c)

    /** 文 [line] 番目で言ったシフト（「休ませて」の休みも）。 */
    fun saidIn(line: Int): Set<Int> = words(lines[line]).map { it.k }.toSet()

    /** シフトの語。「休ませて」「何も入れない」は休みの話。 */
    private fun words(part: String): List<AiSentence.Word> {
        val at = said.shiftsAt(part)
        val rest = st.shifts.indexOfFirst { it.role == ShiftRole.Rest }
        if (rest < 0) return at
        return (at + REST_SAID.findAll(part).map { AiSentence.Word(rest, it.range.first, it.range.last + 1) }.filter { w -> at.none { it.from < w.to && w.from < it.to } }).sortedBy { it.from }
    }

    /** 2 つのシフトの間 [g] で言った「次の日」「前の日」。[pre]・[post]＝その語の前と後ろ。 */
    private class Hop(val pre: String, val post: String, val next: Boolean, val before: Boolean, val far: Boolean, val twice: Boolean, val fresh: Boolean) {
        /** 次の日の話をここで言い切っている（「X の次の日に入れない」）＝相手は X より前に言ったシフト。「次の日に入れてはいけないもの：」は後ろに並べる。 */
        val closed get() = CLOSED.containsMatchIn(post) && !RELATIVE.containsMatchIn(post)
    }
    private fun hop(g: String, same: Boolean = false, anew: Boolean = false): Hop? {
        // 「夜勤明けから次の夜勤まで」「夜勤なら次の夜勤は10日以降」: 同じシフトの間隔の話
        if (same && NEXT_ONE.containsMatchIn(g)) return null
        val m = NEXT_DAY.find(g); val b = PREVIOUS_DAY.find(g)
        val first = listOfNotNull(m, b).minByOrNull { it.range.first } ?: return DOING.find(g)?.let { d -> Hop(d.value, g.substring(d.value.length), next = true, before = false, far = false, twice = false, fresh = false) }?.takeIf { DOING_TAIL.matches(it.post) }
        val last = if (m != null && b != null && maxOf(m.range.first, b.range.first) - minOf(m.range.last, b.range.last) <= 4) listOf(m, b).maxByOrNull { it.range.last }!! else first
        val pre = g.substring(0, first.range.first)
        val fresh = DENIED.containsMatchIn(pre) || (SETTLED.containsMatchIn(pre) && !first.value.startsWith("その"))
        if (pre.length > 14 || fresh && !anew) return null
        val far = FAR.find(g); val twice = TWICE.find(g)
        val end = maxOf(last.range.last, (twice ?: far)?.takeIf { it.range.first <= last.range.last }?.range?.last ?: -1) + 1
        val post = g.substring(end)
        return Hop(pre, post, m != null && (first === m || last === m) || b?.value == "前後", b != null && (first === b || last === b), far != null && twice == null, twice != null, fresh)
    }

    /** 文 [part]（[line] 番目）で言った並び。[above]＝すぐ上の文の並び。 */
    private fun read(part: String, line: Int, above: List<Order>): List<Order> {
        val all = words(part)
        // 「困るのは逆のほうです」「逆はダメ」: すぐ上の並びの逆（「あ、逆でした」は言い直し）
        if (all.isEmpty()) {
            val pairs = above.filter { it.shifts.size == 2 && it.shifts[0] != it.shifts[1] }
            // 「夜勤の次の日は日勤を入れない。その次の日も入れない」
            SECOND_HEAD.find(part)?.takeIf { it.range.first == 0 }?.let { m -> val tail = part.substring(m.value.length)
                return if (!AiSequence.refuses(tail)) emptyList() else pairs.filter { it.form == Form.NEXT && AiSequence.refuses(it.tail) }.map { Order(it.shifts, tail, part, line, 0, 0, m.value.length, part.length, far = true) } }
            return if (!TURNED.containsMatchIn(part) || BACKWARD.containsMatchIn(part)) emptyList() else pairs.map { Order(it.shifts.reversed(), part, part, line, 0, 0, 0, part.length) }
        }
        // 言い直す前の語（「日勤、あ違う違う、遅番」の日勤）は伏せる
        val gone = all.indices.filter { n -> n + 1 < all.size && TAKEN_BACK.matches(part.substring(all[n].to, all[n + 1].from)) }
        val at = all.filterIndexed { n, _ -> n !in gone }
        fun cut(a: Int, b: Int): String {
            val sb = StringBuilder(); var p = a
            for (n in gone) if (all[n].from >= a && all[n + 1].from <= b) { sb.append(part, p, all[n].from); p = all[n + 1].from }
            return sb.append(part, p, b).toString()
        }
        fun open(n: Int) = if (n == 0) 0 else at[n - 1].to
        fun end(n: Int) = at.getOrNull(n + 1)?.from ?: part.length
        // 「×日勤 ×遅番 ○休み」: 次のシフトに付いた印は、次の話。「日勤 ×、遅番 △、休み ○」は、シフトの後ろに付けた印
        val behind = part.getOrNull(at.last().to)?.let { it in MARKS } == true && part.substring(0, at[0].to).none { it in MARKS }
        fun gap(n: Int) = cut(at[n].to, end(n)).let { g -> if (n + 1 < at.size && !behind) g.trimEnd { it in MARKS } else g }
        val hops = at.indices.map { hop(gap(it), at.getOrNull(it + 1)?.k == at[it].k) }
        /** シフト [n] の話が、すぐ後ろの「、」で終わっているか（「7日に2回は休み、日勤は…」の休み）。 */
        fun shut(n: Int) = gap(n) in COMMAS && ENDS_TALK.containsMatchIn(part.substring(open(n), at[n].from))
        fun joins(n: Int) = n + 1 < at.size && JOINED.matches(gap(n)) && !shut(n)
        /** シフト [n] が、自分の「次の日」で新しい話を始めているか（「遅番、その次の日は」は、手前の並びの続き）。 */
        fun ownDay(n: Int) = hops.getOrNull(n)?.let { it.next || it.before } == true && !gap(n).trimStart('、').startsWith("その")
        /** シフト [n] と次のシフトの「次の日」を、並べて言っているか（「夜勤明けと遅番明けは日勤を入れない」＝相手はどちらも日勤）。 */
        fun twin(n: Int) = hops.getOrNull(n)?.let { (it.next || it.before) && TWIN.matches(it.post) } == true && ownDay(n + 1)
        /** シフト [n] の「次の日」の話が、次のシフトの話の前に言い終わっているか（「夜勤明けは体がきついので、遅番の次の日は」）。 */
        fun told(n: Int) = hops.getOrNull(n)?.let { h -> h.next && ALSO_SAY.replace(h.post, "、").let { p -> p.length > 3 && (p != h.post || TOLD.containsMatchIn(p)) } } == true && ownDay(n + 1)
        fun mark(n: Int) = part.getOrNull(if (behind) at[n].to else at[n].from - 1)?.takeIf { it in MARKS }
        // 言い切りの後ろで、「その」の無い日を言い直した所（「…は休みね、翌々日も」）→ その手前までの言い切り
        val anew = HashMap<Int, String>()
        /** シフト [n] の話の言い切りがある所（「日勤も夜勤もなし」の日勤は夜勤の後ろ）。次のシフトから別の「次の日は」が始まるなら、その手前まで（「夜勤の次の日休み、遅番の次の日日勤なし」）。 */
        fun close(n: Int): Int = ((n until at.size).firstOrNull { it in anew || hops[it]?.takeIf { h -> !h.closed } == null && (!OPEN_TAIL.matches(gap(it)) || hops[it] == null && hops.getOrNull(it + 1)?.closed == false) } ?: (at.size - 1))
            // 「夜勤の次の日は休み、日勤は入れない」の休みは、「、」で言い切っている（「休みと日勤は入れない」は、どちらも入れない話）
            .let { e -> if (e > n && (rests(at[n].k) || e == n + 1 && rests(at[e].k)) && gap(n) in COMMAS && (n == 0 || hops[n - 1] != null) && AiSequence.refuses(gap(e))) n else e }
        val lists = lists(part, at, ::gap)

        class Link(val a: Int, val b: Int, val listed: Boolean, val from: Int, val head: Int, val form: Form = Form.NEXT)
        val links = ArrayList<Link>(); val out = ArrayList<Pair<Int, Order>>(); var used = -1
        /** 「夜勤夜勤の次の日は」「夜勤・夜勤の次の日は」と、シフト [n] までつなげて書いた同じシフトの日数。手前の並びの相手（「夜勤の次の日は日勤・日勤の次の日は」）は数えない。 */
        fun glued(n: Int): Int { var a = n; while (a > 0 && at[a - 1].k == at[n].k && gap(a - 1).let { it.isEmpty() || it == "・" }) a--; return if (a > 0 && hops[a - 1] != null) 1 else (n - a + 1).coerceAtMost(4) }
        fun leadOf(n: Int): Int = (hops[n]?.pre?.let(CONDITION::find) ?: LEAD_CONDITION.find(part.substring(open(n), at[n].from)))?.let { m -> AiInput.numeral(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()) ?: 2 } ?: glued(n)
        fun order(path: List<Link>): Order {
            val on = listOf(path[0].a) + path.map { it.b }; val one = path.singleOrNull(); val head = path[0].head
            // 「休みにして、その休みも 2 日続けて」
            val more = on.last().takeIf { one != null && it + 1 < at.size && at[it + 1].k == at[it].k && THAT_ONE.containsMatchIn(gap(it)) }?.let { n -> RUN_DAYS.findAll(gap(n + 1)).mapNotNull { AiInput.numeral(it.groupValues[1]) }.firstOrNull { it in 2..4 } }
            val e = close(if (more != null) on.last() + 1 else on.last())
            val h = hops[path[0].from]?.takeIf { it.next }; val tail = anew[e] ?: gap(e); val listed = path.all { it.listed }
            val after = h?.let { AFTER_DAYS.matchEntire(it.post) }
            val days = if (one == null || h == null) 1 else if (more != null) more else if (h.twice) 2 else (after ?: DAYS_TAIL.find(tail))?.let { m -> AiInput.numeral(m.groupValues[1]) } ?: if (h.far && TO_THERE.containsMatchIn(h.post)) 2 else 1
            // 「後2日間は日勤を入れない」「翌日と翌々日は…」は、どの日も入れない話。「後に日勤を2日続けて入れない」は、続けて入れない並び
            val span = days.takeIf { it > 1 && more == null && AiMeaning.negates(tail) && (if (after != null) !IN_ROW.containsMatchIn(after.value) else !(DAYS_TAIL.containsMatchIn(tail) && (IN_ROW.containsMatchIn(tail) || tail.startsWith("が")))) }
            val times = if (span != null) 1 else days
            val lead = leadOf(path[0].from); val ks = on.map { at[it].k }
            // 「遅番から夜勤に移るときは2日はさんで」: 間が 2 日以上の話は、すぐ次の日の並びでは言えない
            val between = if (one == null) 0 else APART.find(tail)?.let { AiInput.numeral(it.groupValues[1]) } ?: 0
            return Order(List(lead) { ks[0] } + ks.drop(1) + List(times - 1) { ks.last() }, tail, part, line, open(head), at[head].from, at[e].to, anew[e]?.let { at[e].to + it.length } ?: end(e), one?.takeIf { h != null }?.let { gap(it.from) }, one?.takeIf { !listed }?.let { gap(head - 1) },
                path[0].form, lead, times, h?.far == true && times == 1 || between > 1 || span != null, path[0].form == Form.LIST && lists.any { !it.second && path[0].a in it.first }, mark(on.last()) ?: mark(on[0]), span = span)
        }
        /** X→Y を 2 つのシフトの番号 [x]・[y] で。[at0]＝先に言ったほう、[t]〜[to]＝言い切りの場所。 */
        fun pair(x: Int, y: Int, at0: Int, t: Int, to: Int, form: Form, far: Boolean = false, loose: Boolean = false, day: String? = null) =
            out.add(at0 to Order(listOf(at[x].k, at[y].k), cut(t, to), part, line, open(at0), at[at0].from, t, to, form = form, far = far, loose = loose, mark = mark(at0), day = day))

        for (n in at.indices) {
            val list = lists.firstOrNull { n in it.first.first until it.first.last }
            if (list != null) { links += Link(n, n + 1, true, n, list.first.first, Form.LIST); used = n + 1; continue }
            val again = links.lastOrNull { it.b == n }?.let { l -> hop(gap(n), anew = true)?.takeIf { (it.far || it.before && !it.next) && ANEW.matches(it.pre) }?.let { l.a to it } }
            // 「夜勤の次の日は休み、前の日も休み」「…、翌々日も日勤は避けて」: 「その」の無い言い直しの日は、先に言ったシフトから数える
            if (again != null && n + 1 < at.size) {
                val (x, g) = again; var b = n + 1
                anew[n] = g.pre
                while (true) {
                    val e = close(b)
                    if (g.before) pair(b, x, b, at[e].to, end(e), Form.BEFORE) else pair(x, b, b, at[e].to, end(e), Form.NEXT, far = true)
                    used = b; if (joins(b) && hops[b] == null) b++ else break
                }
                continue
            }
            val h = hops[n]
            if (h == null) {
                // 「前の日が遅番だった人には、日勤を入れない」
                if (n == 0 && at.size > 1 && LED_BEFORE.containsMatchIn(part.substring(0, at[0].from)) && WHOSE.containsMatchIn(gap(0))) links += Link(0, 1, true, 0, 0)
                // 「次の日が日勤のときは、遅番を入れない」: 後ろに言ったシフトの次の日が、先に言ったシフト
                if (n == 0 && LED_AFTER.containsMatchIn(part.substring(0, at[0].from))) {
                    var m = 0; while (joins(m)) m++
                    if (m + 1 < at.size && WHOSE.containsMatchIn(gap(m))) { var x = m + 1; while (true) { for (y in 0..m) pair(x, y, 0, at[close(x)].to, end(close(x)), Form.BEFORE); used = x; if (joins(x) && hops[x] == null) x++ else break } }
                }
                continue
            }
            val last = n == at.size - 1
            // 「日勤は夜勤の次の日に入れない」「日勤と遅番は…」: 相手を先に言う形
            if (h.closed || last) {
                var a = n; while (a - 1 > used && (AND.matches(gap(a - 1)) && !shut(a - 1) || twin(a - 1))) a--
                val day = gap(n).dropLast(h.post.length); val t = at[n].to + day.length
                val y = a - 1
                if (y > used && (if (h.closed) TOPIC.matches(gap(y)) else CLEFT.containsMatchIn(gap(y)))) {
                    var y0 = y; while (y0 - 1 > used && AND.matches(gap(y0 - 1)) && !shut(y0 - 1)) y0--
                    for (x in a..n) for (b in y0..y) {
                        if (h.next) pair(x, b, y0, if (h.closed) t else at[y].to, if (h.closed) end(n) else at[a].from, Form.NEXT, h.far, day = day)
                        if (h.before) pair(b, x, y0, if (h.closed) t else at[y].to, if (h.closed) end(n) else at[a].from, Form.BEFORE, h.far)
                    }
                    used = n; continue
                }
                // 「日勤、遅番の次の日に入れない」: 並べただけの、いちばん前が相手
                if (h.closed && last && y <= used && a < n) { for (x in a + 1..n) pair(x, a, a, t, end(n), if (h.next) Form.NEXT else Form.BEFORE, h.far, loose = true); used = n; continue }
                if (last && ANYTHING.containsMatchIn(h.post) && y > used && BUT.containsMatchIn(gap(y))) { for (x in a..n) if (h.next) pair(x, y, y, at[y].to, end(y), Form.NEXT, h.far); used = n; continue }
                if (last) {
                    // 「日勤は入れないでね、夜勤の次の日は」: 言い切りの後ろから、どの日の話かを足す形
                    if (POSTPOSED.matches(h.post) && a - 1 > used) {
                        val from = (used + 1 until a).filter { b -> SAYS.containsMatchIn(gap(close(b))) && close(b) < a }
                        for (x in a..n) for (b in from) { if (h.next) pair(x, b, b, at[close(b)].to, end(close(b)), Form.NEXT, h.far, day = day); if (h.before) pair(b, x, b, at[close(b)].to, end(close(b)), Form.BEFORE, h.far) }
                    // 「遅番の次の日も同じで」: 前の並びと同じ相手
                    } else if ((SAME_AS.containsMatchIn(h.post) || TOO.matches(h.post)) && h.next) {
                        val prior = (links.map { at[it.b].k } + above.filter { it.shifts.size == 2 }.takeIf { links.isEmpty() }.orEmpty().map { it.shifts[1] }).distinct()
                        val tail = links.lastOrNull()?.let { gap(close(it.b)) } ?: above.lastOrNull()?.tail
                        if (tail != null) for (x in a..n) for (k in prior) out += x to Order(listOf(at[x].k, k), tail, part, line, open(a), at[a].from, t, part.length, loose = !SAME_AS.matches(h.post) && !TOO.matches(h.post), like = above.lastOrNull { it.shifts.last() == k }.takeIf { links.isEmpty() })
                    }
                    continue
                }
            }
            if (twin(n) || told(n)) continue
            var a = n; while (a - 1 > used && (joins(a - 1) || twin(a - 1))) a--
            var b = n + 1; var listed = true; var head = a
            while (true) {
                for (x in a..n) {
                    if (h.next) links += Link(x, b, listed, n, head)
                    if (h.before) pair(b, x, head, at[close(b)].to, end(close(b)), Form.BEFORE, h.far)
                }
                used = b
                // 次の並びの頭、名前・数のある続き（「…入れない、佐藤さんの遅番は月3回まで」）、続け方の話（「休みは連休にして」）、言い始めのシフトに戻った話、「3 日目は」は別の話
                if (hops[b] != null || b + 1 >= at.size || hops[b + 1] != null || lists.any { b in it.first || b + 1 in it.first } || said.names(gap(b)) || NEW_RULE.containsMatchIn(gap(b).substringAfter('、', "")) || gap(b + 1).substringBefore('、').let { g -> g.any { it.isDigit() } || CUE.containsMatchIn(g) } || part.startsWith("連", maxOf(0, at[b + 1].from - 1)) ||
                    !joins(b) && ((a..n).any { at[it].k == at[b + 1].k } || "日目" in gap(b) || THAT_ONE.containsMatchIn(gap(b)) && at[b + 1].k == at[b].k)) break
                if (!joins(b)) { listed = false; head = b + 1 }
                b++
            }
        }
        fun walk(path: List<Link>): List<Order> = links.filter { it.a == path.last().b }.let { ls -> if (ls.isEmpty()) listOf(order(path)) else ls.flatMap { walk(path + it) } }
        // 「夜勤の次の日は休み、その次の日は日勤を入れない」の前半も、それだけで 1 つの話（「夜勤の次の日が休みのとき」は、前置き）
        for (l in links) links.firstOrNull { it.a == l.b && l.form == Form.NEXT && it.form == Form.NEXT }?.let { m ->
            val pre = hops[m.from]!!.pre; val link = gap(l.from)
            if (links.none { it.b == l.a } && THUS.matches(pre) && ABOUT.containsMatchIn(link) && AiSequence.refuses(gap(close(m.b)))) out += l.a to Order(listOf(at[l.a].k, at[l.b].k), pre, part, line, open(l.head), at[l.head].from, at[l.b].to, at[l.b].to + pre.length, link)
        }
        for (l in links.filter { l -> links.none { it.b == l.a } }.sortedBy { it.a }) for (o in walk(listOf(l))) out += l.a to o
        // 「夜勤と日勤は続けて入れないで」: どちらが先かは言っていない
        if (out.isEmpty() && at.size == 2 && at[0].k != at[1].k && AND.matches(gap(0)) && IN_A_ROW.containsMatchIn(gap(1)) && gap(1).none { it.isDigit() }) for ((x, y) in listOf(0 to 1, 1 to 0)) pair(x, y, 0, at[1].to, part.length, Form.LIST, loose = true)
        val own = out.sortedBy { it.first }.map { it.second }.ifEmpty { below(part, line, above, at, ::gap, ::close, ::open, ::end) }
        // 「遅番だ、遅番を入れないで」と同じ並びを言い直した頭、「…なしで、あ、逆か、日勤の次の日に…」と取り消した並び
        return shared(part, own.filterIndexed { n, o -> own.drop(n + 1).none { it.shifts == o.shifts && JUST_SAID.matches(o.tail) && word(it) == word(o) } && !(n + 1 < own.size && BACKWARD.containsMatchIn(o.tail)) }, above)
    }

    /** 並び [o] の最後のシフトの言い方（「休み、有休は入れない」の 2 つは、同じ相手の言い直しではない）。 */
    private fun word(o: Order): String? = words(o.part).firstOrNull { it.to == o.tailAt }?.let { o.part.substring(it.from, it.to) }

    /** 「X の次の日」を上で言って、相手だけを並べた文（「夜勤の次の日。日勤はダメ。遅番は避ける」「夜勤の次の日は日勤なし。遅番もなしで」「夜勤の組み方。翌日は休み」）。 */
    private fun below(part: String, line: Int, above: List<Order>, at: List<AiSentence.Word>, gap: (Int) -> String, close: (Int) -> Int, open: (Int) -> Int, end: (Int) -> Int): List<Order> {
        fun each(x: Int, from: Int, loose: Boolean) = at.indices.filter { it >= from }.map { b -> close(b).let { e -> Order(listOf(x, at[b].k), gap(e), part, line, open(b), at[b].from, at[e].to, end(e), form = Form.NEXT, loose = loose, mark = (part.getOrNull(at[b].from - 1)?.takeIf { it in MARKS } ?: part.getOrNull(at[b].to)?.takeIf { it in MARKS && b == at.size - 1 })) } }
        val lead = part.substring(0, at[0].from)
        // 「夜勤の次の日は休み。その次の日は日勤を入れない」: 上で言い切った並びの、もう 1 日先
        val on = above.lastOrNull()?.takeIf { SECOND_HEAD.matches(lead) && it.form == Form.NEXT && !it.loose && !it.far && it.shifts.size in 2..4 }
        if (on != null) return at.indices.map { b -> close(b).let { e -> Order(if (AiSequence.refuses(on.tail)) listOf(on.shifts[0], at[b].k) else on.shifts + at[b].k, gap(e), part, line, open(b), at[b].from, at[e].to, end(e), far = AiSequence.refuses(on.tail)) } }
        // 「・翌日は休み」: 上の見出し・文のシフト（出勤のシフト 1 つ）の次の日
        if (NEXT_HEAD.matches(lead)) {
            val x = above.map { it.shifts[0] }.distinct().singleOrNull() ?: (line - 1 downTo 0).map { words(lines[it]).map { w -> w.k }.distinct().filter { k -> st.shifts[k].role != ShiftRole.Rest } }.firstOrNull { it.isNotEmpty() }?.singleOrNull() ?: return emptyList()
            return each(x, 0, loose = false)
        }
        if (part.any { it.isDigit() } || CUE.containsMatchIn(part)) return emptyList()
        // 「夜勤の次の日」とだけ言った見出しの下
        val top = (line - 1 downTo 0).firstOrNull { n -> words(lines[n]).let { ws -> ws.size == 1 && hop(lines[n].substring(ws[0].to))?.let { it.next && !it.closed && NEXT_ONLY.matches(it.post) } == true } }
        if (top != null && (top + 1 until line).all { n -> orders(n).all { it.shifts[0] == words(lines[top])[0].k } && words(lines[n]).isNotEmpty() }) return each(words(lines[top])[0].k, 0, loose = false)
        // 「夜勤の次の日は日勤なし。できれば遅番もなしで」
        val x = above.filter { it.shifts.size == 2 && it.form == Form.NEXT }.map { it.shifts[0] }.distinct().singleOrNull() ?: return emptyList()
        if (at.map { it.k }.distinct().size == 1 && at[0].k != x && ALSO.containsMatchIn(gap(0))) return each(x, 0, loose = false)
        // 「夜勤の次の日は休み。日勤は入れない」「…日勤を入れないで。休みにしてください」: その文だけで、ほかの話（人・日・条件）が無い
        val tail = gap(at.size - 1)
        val going = MOREOVER.matches(lead) && (0 until at.size - 1).all { JOINED.matches(gap(it)) } && (JUST_NOT.matches(tail) && AiSequence.refuses(tail) || rests(at.last().k) && JUST_OFF.matches(tail) && !AiSequence.refuses(tail))
        return if (going) each(x, 0, loose = false) else emptyList()
    }
    private val read = HashMap<Int, List<Order>>()
    private fun orders(n: Int): List<Order> = read.getOrPut(n) { read(lines[n], n, if (n == 0) emptyList() else orders(n - 1)) }

    /** 言い切りを隣と分け合う並び（「夜勤→日勤、夜勤→遅番 は不可」の 1 つ目、「遅番→日勤 同上」）と、前に言う形（「避けたいのは、遅番の次の日の夜勤です」）。 */
    private fun shared(part: String, own: List<Order>, above: List<Order>): List<Order> {
        val out = own.toMutableList()
        // 「夜勤の次の日は休み、遅番の次の日は日勤なし」の「休み」は、そこで言い切っている＝分け合うのは「→」「から」「の次の日の」と、並べる語でつないだときだけ
        fun open(o: Order) = o.form == Form.LIST || o.link == null || LISTING.containsMatchIn(o.link) || o.tail.any { it in "とやも" }
        for (n in out.indices.reversed()) if (n + 1 < out.size && BLANK.matches(out[n].tail) && !BLANK.matches(out[n + 1].tail) && out[n].form != Form.BEFORE && open(out[n])) out[n] = out[n + 1].let { next -> out[n].with(next.tail, next.tailAt, next.to) }
        // 「日勤を入れるのと、遅番の次の日に日勤を入れるのはやめて」: 入れるとだけ言って並べた話は、後ろで断っている
        for (n in out.indices.reversed()) if (n + 1 < out.size && AiSequence.LISTED_ACT.matches(out[n].tail) && !rests(out[n].shifts.last())) out[n + 1].let { next -> if (AiSequence.NAMED_ACT.containsMatchIn(next.tail) && AiSequence.refuses(next.tail)) out[n] = out[n].with(next.tail, next.tailAt, next.to) }
        for (n in out.indices) if (n + 1 < out.size && BLANK.matches(out[n].tail) && !BLANK.matches(out[n + 1].tail) && out[n].shifts.last().let { k -> !rests(k) || out[n + 1].shifts.let { it[0] == out[n].shifts[0] && it.last() != k && rests(it.last()) } }) out[n] = out[n].with(hung = true)
        for (n in out.indices) if (DITTO.matches(out[n].tail)) (out.getOrNull(n - 1) ?: above.lastOrNull())?.let { out[n] = out[n].with(tail = it.tail, like = it.like ?: it) }
        val first = out.firstOrNull() ?: return out
        val lead = part.substring(first.open, first.from)
        if ((out.map { it.tail }.distinct().size == 1 && NOTHING_SAID.matches(first.tail) || out.all { AiSequence.LISTED_ACT.matches(it.tail) || AiSequence.JUST_ACT.matches(it.tail) }) && FORESAID.containsMatchIn(lead)) return out.map { it.with(tail = lead, tailAt = first.open, to = part.length) }
        return out
    }

    /** 順を言って並べたシフト（「夜勤、休み、日勤の並び」「夜勤から遅番への流れ」）の、[at] の番号の範囲と、その順だと言い切れるか（「日勤と夜勤の並び」は言い切れない）。 */
    private fun lists(part: String, at: List<AiSentence.Word>, gap: (Int) -> String): List<Pair<IntRange, Boolean>> {
        val out = ArrayList<Pair<IntRange, Boolean>>(); var f = 0; val nobody = !said.names(part) && AiMeaning.groupsIn(st, part).isEmpty()
        while (f < at.size) {
            var l = f; while (l + 1 < at.size && SEPARATED.matches(gap(l))) l++
            // 「夜勤日勤の並びは禁止」「遅番-日勤は禁止」
            if (l == f) { while (l + 1 < at.size && gap(l).isEmpty()) l++
                if (l > f && ((f..l).map { at[it].k }.distinct().size == 1 || !(LISTED.containsMatchIn(gap(l)) || GOES_ON.containsMatchIn(gap(l)) || nobody && AiSequence.refuses(gap(l))))) l = f }
            else if (l - f > 1 && gap(f) in COMMAS && part.substring(if (f == 0) 0 else at[f - 1].to, at[f].from).let { ENDS_TALK.containsMatchIn(it) || ENDS_NEXT.containsMatchIn(it) && AiSequence.refuses(gap(l)) }) f++
            val seps = (f until l).map(gap)
            // 「夜勤、休み、夜勤は禁止」: 同じシフトに戻る・途中が休みの並べ書きは、順の話（「遅番、日勤、夜勤はやめて」は、どれも入れない話かもしれない）
            val round = l - f > 1 && nobody && AiSequence.refuses(gap(l)) && ((f..l).map { at[it].k }.let { it.distinct().size < it.size } || (f + 1 until l).any { rests(at[it].k) })
            val titled = LIST_TITLE.containsMatchIn(part.substring(if (f == 0) 0 else at[f - 1].to, at[f].from))
            if (l > f && (titled && f == 0 && l == at.size - 1 && NOTHING_SAID.matches(gap(l)) || (f..l).map { at[it].k }.distinct().size > 1) && (LISTED.containsMatchIn(gap(l)) || GOES_ON.containsMatchIn(gap(l)) || round || seps.all { it.isEmpty() } || titled && at.size == l + 1 || "から" in seps && Regex("並び|流れ|順|パターン").containsMatchIn(part)) && (seps.size > 1 || !Regex("、|,").matches(seps[0]) || !titled)) {
                // 「遅番から日勤、夜勤から日勤」は 2 つの並び
                var a = f
                if ("から" in seps) for (n in f..l) if (n == l || seps[n - f] != "から") { if (n > a) out += a..n to true; a = n + 1 }
                if ("から" !in seps) out += f..l to (seps.none { it == "と" } || seps.size > 1)
            }
            f = l + 1
        }
        return out
    }

    // ---- 同じシフトの続け方 ----

    val runs: List<Run> by lazy {
        val out = ArrayList<Run>()
        var topic = emptyList<Int>()   // 前の文・節で話していたシフト（「休みが1日だけなのは避けて。2日は続けて」）
        var titled = false             // それが「夜勤は、」「夜勤について。」と、シフトを題に出しただけの節か
        var stepped = false            // それが、並びの話（「夜勤の次の日は休み、4連勤まで」）か
        var talked = false             // すぐ前の節が、そのシフトの続け方の話か（「夜勤は二日続けていいけど、三日はなし」）
        var under = 0                  // すぐ上の文が連勤の上限（「連勤は5日まで。夜勤は2日まで」）なら、その日数
        var listing: Boolean           // この文で、続けてよい日数をシフトごとに言ったか（「連勤は日勤が4日まで。夜勤は2日まで」「夜勤は続けて2日まで。日勤は4日まで」）
        lines.forEachIndexed { n, part ->
            // 「一日だけぽつんと休み、っていうのはなくして」「3日以上、4日以内で続けて」は 1 つの節
            val cuts = listOf(-1) + part.indices.filter { part[it] in "、," && !QUOTED.containsMatchIn(part.substring(it + 1)) && !halved(part, it) && !resulting(part, it) } + part.length
            listing = false
            val opening = said.shiftsAt(part).firstOrNull()?.let { part.substring(0, it.from) }.orEmpty()   // 文の頭（最初のシフトの手前）
            for (c in 0 until cuts.size - 1) {
                val clause = part.substring(cuts[c] + 1, cuts[c + 1])
                val at = said.shiftsAt(clause); if (at.isNotEmpty()) stepped = false
                // 「夜勤夜勤夜勤はダメ」: つなげて書いた日数だけ続くのが、だめ
                if (at.size in 2..5 && at.zipWithNext().all { (x, y) -> x.k == y.k && x.to == y.from } && !CUE.containsMatchIn(clause) && AiSequence.refuses(clause.substring(at.last().to))) {
                    out += Run(at[0].k, at.size - 1, null, true, false, false, part, n, cuts[c] + 1 + at[0].from, cuts[c + 1]); own += clause; topic = listOf(at[0].k); talked = true
                    continue
                }
                // 1 つの節で 2 つの続け方を言う（「日勤続くのは四日までで夜勤続くのは二日まで」）: シフトの語の手前で切る。シフトの前に付けた日数（「3日続けて夜勤」「2連休」）は後ろの話、「2連休か3連休」は 1 つの話
                val heads = at.indices.filter { it == 0 || clause.substring(at[it - 1].to, at[it].from).let { g -> !JOINED.matches(g) && !OR_RUN.matches(g) } }
                val starts = heads.map { h -> if (h == 0) 0 else clause.substring(at[h - 1].to, at[h].from).let { g -> at[h].from - (FRONT_DAYS.find(g)?.value?.length ?: 0) } } + clause.length
                val pieces = if (heads.isEmpty()) listOf(Triple(0, clause.length, topic)) else heads.indices.map { i ->
                    Triple(starts[i], starts[i + 1], (heads[i] until (heads.getOrNull(i + 1) ?: at.size)).map { at[it].k }.distinct()) }
                for ((n0, piece) in pieces.withIndex()) {
                    val (a, b, ks) = piece
                    if (ks.isEmpty()) { talked = false; continue }
                    val text = clause.substring(a, b)
                    val cued = CUE.containsMatchIn(text)
                    // 「夜勤は二日続けていいけど、続いたら次は休みね」の休みは、夜勤の話の続き
                    if (n0 > 0 && !cued && hop(clause.substring(at[heads[n0] - 1].to, at[heads[n0]].from)) != null) { stepped = true; continue }
                    // 「夜勤は続けて2日まで。日勤も」「…、日勤も同じ」: すぐ前に言った続け方と同じ
                    val told = if (heads.isEmpty() || !talked || ks.any(::rests) || said.nameAt(clause) != null) null else out.lastOrNull()?.takeIf { it.line == (if (c == 0 && n0 == 0) n - 1 else n) }
                    if (told != null && clause.substring(at.last { it.to <= b }.to, b).let { TOO.matches(it) || SAME_AS.matches(it) }) {
                        val lead = listOfNotNull(told.lead, told.part.substring(0, told.to)).joinToString("、")
                        for (r in out.filter { it.line == told.line && it.k == told.k }) for (k in ks) out += Run(k, r.cap, r.floor, r.sure, r.fixed, false, part, n, cuts[c] + 1 + a, cuts[c] + 1 + b, lead)
                        own += clause; topic = ks; listing = told.cap != null
                        continue
                    }
                    // 「連勤は日勤なら5日、夜勤なら2日まで」「連勤は最長5日、夜勤は最長2日」「連勤は5日まで。夜勤は2日まで」: 連勤の話の中で、シフトごとに言った日数
                    val title = if (heads.isEmpty()) null else opening
                    val each = if (heads.isNotEmpty() && ks.none(::rests) && title != null && (RUN_TITLED.containsMatchIn(title) || under > 0 && !cued && said.nameAt(clause) == null)) EACH_CAP.matchEntire(clause.substring(at.last { it.to <= b }.to, b))?.let { AiInput.numeral(it.groupValues[1]) }?.takeIf { RUN_TITLED.containsMatchIn(title) || it <= under } else null
                    if (each != null) {
                        for (k in ks) out += Run(k, each, null, false, false, false, part, n, cuts[c] + 1 + a, cuts[c] + 1 + b)
                        own += clause; topic = ks; talked = true; listing = true
                        // 「連勤は、日勤は4日まで、夜勤は2日まで」の「連勤は」は、見出し
                        if (c > 0 && AiInput.numbersIn(opening).isEmpty()) titles += part.substring(0, cuts[1])
                        continue
                    }
                    // 前の節の続き（「三日はなしで」）
                    val on = heads.isEmpty() && talked && !cued && ONLY_DAYS.containsMatchIn(text)
                    if (on || cued && (ks.size == 1 || text.any { it.isDigit() } || text.any { it in "一二三四五六七八九" })) {
                        // 別の話（連勤・次に言う人）の手前まで
                        val talk = text.substring(0, listOfNotNull(text.indexOf("連勤").takeIf { heads.isNotEmpty() && it > 0 && ks.none { k -> AiMeaning.linked(said, text, k) } }?.let { WORK_TALK.find(text)?.range?.first }, said.nameAt(text)?.takeIf { it > 0 && CUE.containsMatchIn(text.substring(0, it)) }).minOrNull() ?: text.length)
                        val whole = at.filter { it.from >= a && it.to <= b }.sortedByDescending { it.from }.fold(talk.padEnd(b - a)) { t, w -> if (t.startsWith("連", maxOf(0, w.from - a - 1)) && w.from > a) t else t.replaceRange(w.from - a, w.to - a, "S".padEnd(w.to - w.from)) }.replace(" ", "").replace(TITLED, "")
                        val alone = c == 0 && cuts.size == 2 && b == clause.length && (a == 0 || n0 == 1 && at[0].from == 0 && at[0].k in ks && HEAD_ONLY.matches(clause.substring(at[0].to, a)))
                        // 「夜勤も含めて連勤は5日まで」の、連勤の手前には続け方の語が無い
                        // 前の節から借りたシフトが休み・並びなら、「連勤」は勤務全体の話（「休みは月9回、5連勤まで」）
                        val apart = heads.isEmpty() && AiMeaning.works(talk) && (stepped || ks.any(::rests))
                        if (on || !apart && CUE.containsMatchIn(whole) && !(if (heads.isEmpty()) !titled && AiMeaning.allWork(said, talk, emptyList()) else AiMeaning.allWork(said, talk, ks))) (run(whole, alone) ?: beyond(n, whole))?.let { r ->
                            // 「夜勤は2日まで。3日目は入れない」: 前の文と同じ話
                            val before = r.lead ?: lines.getOrNull(n - 1)?.takeIf { p -> c == 0 && r.cap != null && CAP_SAID.find(p)?.let { AiInput.numeral(it.groupValues[1]) } == r.cap && said.shiftsSaid(p).containsAll(ks) }
                            if (r.cap != null) listing = true
                            // 「夜勤、夜勤、夜勤と続けないで」の日数は、並べた数
                            val listed = if (r.cap == 1 && r.floor == null && AiInput.numbersIn(text).isEmpty()) said.shiftsAt(part).let { ws -> ws.indexOfLast { it.k == ks[0] && it.to <= cuts[c] + 1 + b }.let { if (it < 0) 0 else inRow(part, ws, it) } } else 0
                            if (listed > 2) { out += Run(ks[0], listed - 1, null, r.sure, false, false, part, n, cuts[c] + 1 + a, cuts[c] + 1 + a + talk.length); return@let }
                            for (k in ks) out += Run(k, r.cap, r.floor, r.sure && RUN_WORDS.replace(whole, "").isEmpty(), r.fixed, alone && BARE.matches(whole), part, n, cuts[c] + 1 + a, cuts[c] + 1 + a + talk.length, before)
                            // 「夜勤は月8回まで、3連勤まで」は夜勤の話。5 連勤からは並びの決まりに入らない＝勤務全体の話かも聞く
                            if (AiMeaning.works(talk) && (heads.isNotEmpty() || titled || c > 0 && r.cap != null && r.cap < 5)) own += talk }
                    }
                    if (heads.isNotEmpty()) titled = at.size == 1 && at[0].from == 0 && HEAD_ONLY.matches(clause.substring(at[0].to))
                    topic = ks; talked = cued || on
                }
            }
            under = RUN_CAP.find(part)?.takeIf { said.shiftsSaid(part).isEmpty() }?.let { m -> AiInput.numeral(m.groupValues.drop(1).first(String::isNotEmpty)) } ?: if (listing || RUN_HEAD.matches(part)) maxOf(under, LONG_RUN) else 0
            if (RUN_HEAD.matches(part) && lines.getOrNull(n + 1)?.let { said.shiftsSaid(it).any { k -> !rests(k) } } == true) headings += part.trimEnd('、', ',')
        }
        settle(out.filterNot(::sequel))
    }

    /** シフト [n] までに、同じシフトを続けて並べた数（「夜勤、夜勤、夜勤と」は 3）。 */
    private fun inRow(part: String, at: List<AiSentence.Word>, n: Int): Int { var a = n; while (a > 0 && at[a - 1].k == at[n].k && CHAIN.matches(part.substring(at[a - 1].to, at[a].from))) a--; return n - a + 1 }

    private val own = ArrayList<String>()
    private val titles = HashSet<String>()
    private val headings = HashSet<String>()   // 下に出勤のシフトの話が続く、連勤の見出しだけの文
    /** 連勤の語のある節 [clause] を、そこで言ったシフトの続け方として読んだか（「夜勤は、3連勤まで」「夜勤も日勤も3連勤まで」）。 */
    fun owns(clause: String): Boolean = runs.isNotEmpty() && (clause in titles || own.any { it in clause || clause in it }) || clause in headings

    /** 続け方の話に見えるが、並びの一部（「夜勤の後は2日続けて休み」「夜勤、休み、夜勤っていう飛び石」「夜勤のうしろに日勤をくっつけない」）。 */
    private fun sequel(r: Run) = orders.any { o -> o.line == r.line && r.k in o.shifts && o.shifts.distinct().size > 1 && o.from < r.to && r.from < o.to && (o.times > 1 && r.k == o.shifts.last() || o.form == Form.LIST || r.from in o.from..o.tailAt && CUE.containsMatchIn(o.tail)) }

    /** 文 [part] の [at] の「、」が、1 つの話の途中か（「3日以上、4日以内で続けて」「3日連続、4日連続はなし」「2日まで、それ以上は続けない」）。 */
    private fun halved(part: String, at: Int): Boolean = part.substring(maxOf(part.lastIndexOf('、', at - 1), part.lastIndexOf(',', at - 1)) + 1, at).let { a -> part.substring(at + 1).let { b -> HALVES.any { (x, y) -> x.containsMatchIn(a) && y.containsMatchIn(b) } } }
    /** 文 [part] の [at] の「、」が、「続けて入れると、体を壊します」の途中か。 */
    private fun resulting(part: String, at: Int): Boolean = RESULT_HEAD.containsMatchIn(part.substring(0, at)) && part.substring(at + 1).split('、', ',')[0].let { said.shiftsAt(it).isEmpty() && RESULT_END.containsMatchIn(it) }
    /** 「夜勤は2日まで。それ以上は続けないで」の後ろの文 [t]（[n] 番目の文の節）: 数はすぐ前の文。 */
    private fun beyond(n: Int, t: String): Reading? = if (!MORE.containsMatchIn(t) || !AiMeaning.negates(t) || DAYS.containsMatchIn(t)) null else
        lines.getOrNull(n - 1)?.takeIf { !CUE.containsMatchIn(it) }?.let { p -> CAP_SAID.find(p)?.let { AiInput.numeral(it.groupValues[1]) }?.let { Reading(it, null, lead = p) } }

    /** 続け方の節の読み（欄は [Run] と同じ）。[sure]＝数の読み方が 1 つに決まる。 */
    private class Reading(val cap: Int?, val floor: Int?, val fixed: Boolean = false, val sure: Boolean = true, val lead: String? = null)

    /** 続け方の節 [t]（シフトは S。[alone]＝文がこの節だけ）を読む。続け方の決まりでなければ null。 */
    private fun run(t0: String, alone: Boolean): Reading? {
        // 「きついので2連休にして」のわけは、続け方の話ではない
        val t = WHY.replace(t0, "")
        // 「夜勤に続けて、日勤を…」は、並びの話
        if (AFTER_THIS.matches(t)) return null
        // 「3日続けたら、そこで終わり」「2連続でストップ」「3日続いたらだめ」
        ENDED.find(t)?.let { m -> return m.groupValues.drop(1).firstNotNullOfOrNull(AiInput::numeral)?.let { Reading(it, null) } }
        BAD_IF.find(t)?.let { m -> return AiInput.numeral(m.groupValues[1])?.takeIf { it > 1 }?.let { Reading(it - 1, null) } }
        if (GAP_WORDS.containsMatchIn(t) || WINDOW.containsMatchIn(t) || OFTEN.containsMatchIn(t) || IF_RUN.containsMatchIn(t) || HAPPENED.containsMatchIn(t) || OTHERWISE.containsMatchIn(t)) return null
        // 日付（「24日と25日は続けて休みたい」「9日・10日と続けて入った人」）
        if (DATED.findAll(t).any { m -> m.groupValues.drop(1).any { (AiInput.numeral(it) ?: 0) > 7 } }) return null
        val now = CHANGED.find(t)?.let { t.substring(it.range.last + 1) } ?: t
        val at = DAYS.findAll(now).mapNotNull { m -> AiInput.numeral(m.groupValues[1])?.let { m.range.first to it } }.toList()
        val ns = at.map { it.second }; val big = ns.filter { it >= 2 }.distinct(); val n = big.minOrNull()
        /** [cue] の語に付けて言った数（「2日まで」「最大2日」）。 */
        fun by(cue: Regex): Int? = cue.find(now)?.let { m ->
            val ahead = at.lastOrNull { it.first < m.range.first }?.second; val behind = at.firstOrNull { it.first >= m.range.first }?.second
            if (LEADS.containsMatchIn(m.value)) behind ?: ahead else ahead ?: behind }
        val least = by(LEAST_WORD)
        val refused = AiMeaning.negates(now) || REFUSED.containsMatchIn(now)
        val single = SINGLE.containsMatchIn(now)
        // 「2連休じゃないとダメ」「続けて休めないときつい」
        val ought = AiSequence.insists(now)
        return when {
            // 「3連続は禁止しない」
            FREED.containsMatchIn(now) -> null
            // 「それ以上は続けないで」: 数は前の文
            ns.isEmpty() && MORE.containsMatchIn(now) -> null
            ns.isNotEmpty() && OVER.containsMatchIn(now) && refused -> Reading(by(OVER), null, sure = ns.distinct().size == 1)
            // 「2日以上4日以内」は両方、「2日連続までで3連続はなし」は同じ話。「3連続までは入れない」は、3 日までか 2 日までか決まらない
            CAPPED.containsMatchIn(now) && ns.isNotEmpty() -> by(CAPPED)!!.let { cap ->
                val low = least?.takeIf { it in 2 until cap }; val rest = ns.filter { it != cap && it != low }
                Reading(cap, low, sure = if (rest.isEmpty()) !AiMeaning.negates(now) || MORE.containsMatchIn(now) else refused && rest.all { it == cap + 1 }) }
            // 「休みは2連休じゃないと困る」は 2 日以上、「夜勤は単発じゃないとダメ」は 1 日まで
            ought -> if (single) Reading(1, null, sure = ns.all { it == 1 }) else Reading(null, n ?: 2, sure = big.size < 2)
            // 「3日続いてもいいけど4日は続けないで」は、後ろの話
            allowed(now) -> HOWEVER.find(now)?.let { m -> run(now.substring(m.range.last + 1), false)?.let { r -> Reading(r.cap, r.floor, r.fixed, r.sure && r.cap == ns.firstOrNull()) } }
            // 「1日だけはやめて2日以上に」「1日だけとか2日だけとかは嫌」
            // 「飛び石連休は避けて」は、間の日のシフトを言う並びかもしれない
            single && (refused || AiSequence.dislikes(now)) -> Reading(null, LEAST.find(now)?.let { AiInput.numeral(it.groupValues[1]) } ?: ONLY_DAY.findAll(now).mapNotNull { AiInput.numeral(it.groupValues[1]) }.maxOrNull()?.takeIf { it > 1 }?.plus(1) ?: n ?: 2, sure = "飛び石連休" !in now)
            NTH.containsMatchIn(now) && refused && n != null -> Reading(n - 1, null, sure = big.size == 1)
            refused || AiSequence.dislikes(now) -> if (ns.isEmpty()) Reading(1, null) else if (n != null) Reading(n - 1, null, sure = big.size == 1 || NEITHER.containsMatchIn(now)) else null
            NTH.containsMatchIn(now) -> null
            ONE_EACH.containsMatchIn(now) && big.isEmpty() -> Reading(1, null)
            // 「2連休か3連休」
            big.size == 2 && EITHER.containsMatchIn(now) -> Reading(big.max(), n)
            n != null && AT_LEAST.containsMatchIn(now) -> Reading(null, least?.takeIf { it >= 2 } ?: n, sure = big.size == 1)
            n != null && (alone || WISHED.containsMatchIn(now)) -> Reading(n, n, fixed = true)
            alone && single && BARE.matches(now) -> Reading(1, 1, fixed = true)
            ns.isEmpty() && !single && WISHED.containsMatchIn(now) -> Reading(null, 2)
            else -> null
        }
    }

    /** 同じシフトの話をまとめる: 「単発を避けて、3日以上まとめて」は 3 日以上。「原則2連続で組む。3連続は不可」の 2 連続は、上限も言っているので下限。 */
    private fun settle(all: List<Run>): List<Run> = all.map { r ->
        if (r.fixed && all.any { it.k == r.k && !it.fixed && it.cap == r.cap }) r.with(cap = null) else r
    }.let { rs -> rs.filterNot { r -> r.floor != null && r.cap == null && rs.any { it !== r && it.k == r.k && !it.fixed && it.floor != null && it.floor > r.floor } } }

    companion object {
        private const val NUM = "([0-9]{1,2}|[一二三四五六七八九十])"
        // 「日勤勤務は入れない」「連続勤務はしない」「ほかの勤務は不可」の勤務は、休みの話ではない
        private val REST_SAID = Regex("(?:何も|なにも|(?<=^|[^\\p{L}\\p{N}]|[はにもを日後けら]|[日後け]の)(?:仕事|勤務|出勤|予定)(?:を|は|も|に)?)(?:(?:入れ|いれ|付け|つけ|組ま|させ|し)(?:ない|ず|ません)|な(?:し|く)|無し|禁止|不可|ng|だめ|ダメ|駄目)|(?:働|はたら)か(?:せ)?(?:ない|ず|ません)|休(?=ませ|ん[でだ]|む|め[るた])")
        /** 「何も入れない」「勤務は禁止」と、休みの話を言い切った終わり。 */
        val RESTED = Regex("(?:ない|ず|ません|な[しく]|無し|禁止|不可|ng|だめ|ダメ|駄目)$")
        private val COMMAS = setOf("、", ",")
        // 「次の日」の言い方（「の次の日は」「明けの」「→」）と、逆向きの「前の日」。「、あと」はつなぎの語、「今後・最後」は日の話ではない
        private val NEXT_DAY = Regex("[→⇒➡]|[-=]>|^[-‐−–ー〜~]$|翌々日|翌翌日|次の次(?:の日)?|その(?:次の日|翌日|次|あと|後)|次の日|つぎの日|翌日|翌朝|翌(?=は|に|の|も)|(?:あくる|明くる)[日朝]|直後|次(?![回第週月々])|^あと|(?<=[のただ])あと|(?<![前以今午最])後(?!半|者)|うしろ|明け(?!(?:の|な)(?:ため|ので)|だから)|^(?:からの?|に続(?:けて|く|いて|き)|のまま)$" +
            "|^(?:を)?(?:して|やって|入って)(?=、?[1一]日だけ$)|^[んしっめ]?[でて]、?(?:すぐに?|また|いきなり|そのまま)$")
        private val PREVIOUS_DAY = Regex("前の日|前日|直前|前後|の前(?=[はがにもの])|前の(?=[2-9]日)|^前(?=[のはに])")
        // 「夜勤に入ったら休み」「夜勤が2日続いたら、日勤は入れない」: 日を言わない「次の日」
        private val DOING = Regex("^(?:が|を|に|は|も)*(?:$NUM(?:日|回|連続|連勤|夜)(?:間)?(?:も|で|の|を|に|は)*)?(?:続けて|連続(?:で|して)?|、)*(?:入れ|入っ|し|やっ|こなし|勤め|つい|就い|続い|続け|連続し|終わっ|終え)た(?:ら|人(?:は|には)|(?:とき|時|場合)(?:は|に|には)?)、?")
        private val DOING_TAIL = Regex("(?:もう|必ず|絶対(?:に)?|最低(?:でも)?|${AiMeaning.SOFT}|${NUM}日(?:間)?(?:続けて|連続で?|は|の|も)?|、)*")
        private val FAR = Regex("翌々日|翌翌日|次の次|[2-9二三四五六七八九]日(?:後|あと)|明けの(?:次の日|翌日|次)")
        private val TWICE = Regex("(?:翌日|次の日|明け(?:の日)?)(?:と|、|・|も)、?(?:その)?(?:翌々日|次の日|翌日|次)")
        private val TO_THERE = Regex("^まで")
        private val NEXT_ONE = Regex("(?:次|つぎ)の$")
        // 「その」の無い日の言い直し（「…は休みね、翌々日も」）、「その休みも2日続けて」
        private val ANEW = Regex("(?:(?!その).)*、")
        private val THAT_ONE = Regex("その$")
        private val RUN_DAYS = Regex("$NUM(?:日|連|回)")
        // 逆の並びの話（「困るのは逆のほうです」）と、言い間違いの取り消し（「あ、逆でした」「違う、」）、同じ相手の言い直し（「遅番だ、遅番を」）
        private val TURNED = Regex("逆(?:のほう|の方|の並び|の順番?|向き|パターン)?(?:は|が|も|です|だと|に|なら)")
        private val BACKWARD = Regex("(?:^|、)(?:あ+|え|ん|いや|いえ|ごめん(?:なさい)?|すみません|、)*(?:逆(?:か|だ(?!と)|でし|です)|違(?:う|った|い)|ちが[うっ]|間違)")
        private val JUST_SAID = Regex("(?:だ|です|だね|だよ|でした)?、")
        private val IN_A_ROW = Regex("^(?:は|を|も)?(?:続けて|連続(?:で|して)?|並べて|つなげて)")
        // 「夜勤のあと、遅番に入るまでは1日空けて」「遅番から夜勤に移るときは2日はさんで」の日数
        val APART = Regex("^(?:に|を|が)?[^、。0-9]{0,6}(?:まで|とき|時|場合|なら)(?:に|は|には)?、?(?:必ず|最低(?:でも)?|少なくとも|できれば|なるべく|中|間を?|、)*${NUM}日(?:間|以上)*(?:は|を|も)?(?:間を?)?(?:空け|あけ|開け|空い|はさ|挟|お[いく])")
        private val ORDERED = Regex("並び|順番|流れ|パターン|ローテ")
        private val LISTING = Regex("[→⇒➡]|[-=]>|^から$|の$")
        const val MARKS = "×✕✖△○◯〇◎"
        // 「日勤以外なら、夜勤の次の日に何を入れても構いません」
        private val ANYTHING = Regex("^(?:に|は|には)?(?:何|なに|どの(?:シフト|勤務)|どれ)(?:を|が|に)?[^、。]{0,6}(?:て|で)も")
        private val BUT = Regex("^以外(?:なら|は|だったら|であれば|でしたら)")
        // ここまでで言い切った語（「日勤を入れないで、その次も休み」の「次」は、新しい話の頭）
        private val DENIED = Regex("ない|ません|なし|無し|禁止|だめ|ダメ|駄目|ng|不可")
        private val SETTLED = Regex("ください|下さい|して、")
        private const val ADVERB = "(?:絶対(?:に)?|必ず|なるべく|できれば|できるだけ|出来るだけ|極力|決して|すぐ(?:に)?|いきなり|続けて|そのまま|もう|、)*"
        // 「夜勤明けと遅番明けは」「夜勤の次の日も遅番の次の日も」と、「次の日」を並べる語
        private val TWIN = Regex("(?:の(?:人|日|とき|場合))?(?:に)?(?:と|や|も|か|でも|または|又は|および|及び|並びに|・|、|/|はもちろん|だけ(?:で|じゃ)なく|に限らず)(?:同様に?|同じ(?:く|ように)?)?(?:に)?、?")
        private val ALSO_SAY = Regex("、(?:あと|それと|それから|それに|また|さらに|ついでに|なお|ちなみに)、?$")
        private val TOLD = Regex("(?:ので|から|けど|けれど(?:も)?|ため|として|[てでしが]|です|ます)、$")
        private val CLOSED = Regex("^(?:に|は|には|も|にも|から|で)?$ADVERB(?:入れ|いれ|入っ|入ら|入る|組|置|付け|つけ|付く|つく|来|き[てた]|配置|割り?当|当て|持っ|持た|し[なてたま]|する|やら|やめ|避け|控え|なし|無し|ng|だめ|ダメ|禁止|不可|ok|可|外)")
        private val RELATIVE = Regex("(?:もの|シフト|勤務|のは|のが)(?:は|が|:|=|、)*$")
        // 言い直し（「日勤、あ違う違う、遅番」「遅番の次の日、じゃなくて夜勤の次の日」）。「日勤じゃなくて休みに」は言い直しではなく、入れないシフトの話
        private val TAKEN_BACK = Regex("(?:(?:の|を(?:し|やっ|入れ)た)?(?:次の日|翌日|あと|後)(?:に|は|の)?、?|、)(?:あ|え|ん|えー?と|えっと|いや|ごめん(?:なさい)?|すみません|、)*(?:(?:違う|違った|違います|ちがう|ちがった|間違え(?:た|ました)|間違い(?:です|でした)?|いや|じゃな(?:くて|く|かった)|ではなく(?:て)?)(?:、|です|だ|ね|わ)*)+(?:正しくは|本当は)?")
        // 並べる語だけ（「日勤と遅番」「日勤も夜勤も」「夜勤に限らず遅番」）と、まだ言い切っていない助詞だけの続き（「日勤が、」）
        private val JOINED = Regex("(?:と|や|も|か|(?<!、)でも|・|、|,|/|&|または|又は|及び|および|とか|どころか|に限らず|だけ(?:で|じゃ)なく)+")
        private val AND = Regex("(?:と|や|か|・|、|,|/|&|または|又は|及び|および|とか)+")
        private val OPEN_TAIL = Regex("(?:と|や|も|か|(?<!、)でも|が|は|を|に|・|、|,|/|&|または|又は|及び|および|とか|どころか)*")
        // 「日勤は（朝が早いので）、遅番の翌日には入れない」の、相手のすぐ後ろ。言い切った語が続けば、もう済んだ話
        private val TOPIC = Regex("(?:を|は|が|も|って|に(?:ついて|関して)は)(?:(?!入れ|組[まむみん]|し[なてた]|避け|やめ|なし|ng|だめ|ダメ|禁止|不可|ok|ください).)*")
        private val CLEFT = Regex("(?:の|こと)(?:は|が)、?$")
        private val POSTPOSED = Regex("(?:に|は|には|も|にも|の(?:話|こと)?)?(?:ね|な|よ|です|だ|さ)*、?")
        private val SAYS = Regex("ない|ません|なし|だめ|ダメ|禁止|避け|やめ|ng|不可|して|したい|お願い|ほしい|入れて|休ませ")
        private val SAME_AS = Regex("^(?:も|は|の(?:場合|とき)も?)?、?(?:同じ|同様|同上|おなじ|以下同文)(?:に|で|です|とする|とします|にして(?:ください)?|お願いします|、)*")
        private val THUS = Regex("(?:(?:に|と)(?:して|する|します|し)|です|で|だ)?、")
        private val ABOUT = Regex("(?:は|には)、?$")
        private val TOO = Regex("も(?:です|だ|ね|よ|お願いします|、)*")
        private val LED_BEFORE = Regex("前の?日(?:が|に|は)$")
        private val LED_AFTER = Regex("(?<!その)(?:次の日|翌日)(?:が|に|は|も|の)?$")
        private val WHOSE = Regex("^(?:だっ|の|に入っ|を(?:し|やっ)|な)?(?:た|だ)?(?:人|場合|とき|日|ら)")
        // 「夜勤が2日続いたら（次の日は）」「夜勤2回の後」と、「2回目の夜勤」「続いた夜勤」
        private val CONDITION = Regex("$NUM(?:日|回|連続|連勤|夜)(?:間)?(?:も)?(?:続|連続|し[たて]|の$|やっ|入っ)|続い(?:た|て)|(?<!に)続け(?:た|て)|連続し|^の?連続(?:の)?$")
        private val CHAIN = Regex("(?:と|、|,|・|/|→|⇒|➡|-)?")
        private val LEAD_CONDITION = Regex("$NUM(?:回|日|夜)目の$|${NUM}連$|(?<![0-9一二三四五六七八九十])連$|$NUM(?:日|回)?(?:連続|続けて|続い)(?:の|した|た|で)?$|(?:最後の|続いた|続けて|連続(?:の|で|した)?)$")
        private val AFTER_DAYS = Regex("(?:は|に|を|の|も|から)*(?:必ず|最低(?:でも)?|なるべく|できれば|できるだけ|、)*([2-4二三四])(?:日(?:間)?(?:続けて|連続で?|とも|は|も|の|、)*|連)")
        private val IN_ROW = Regex("続け|連続|連$")
        private val SPARED = Regex("(?:の|を?(?:し|やっ|入れ)た|に(?:入っ|つい)た)?(?:ら|あと|後|日から)(?:の|は|に)?、?(?:最低(?:でも)?|少なくとも|せめて|、)*${NUM}日(?:間)?(?:は|も|、)*")
        private val DAYS_TAIL = Regex("^(?:を|は|が)?(?:必ず|最低(?:でも)?)?([2-4二三四])日(?:間)?(?:続け|連続|以上|つけ|付け|入れ|と[っる]|取|確保|は|に|、|お願|くだ|ほし|$)")
        private val NEXT_HEAD = Regex("[^\\p{L}\\p{N}]*(?:次の日|翌日)(?:は|に|の|も|には)?、?")
        private val SECOND_HEAD = Regex("[^\\p{L}\\p{N}]*(?:その|さらに|更に)(?:次の日|翌日|次|翌)(?:は|に|の|も|には)?、?")
        private val NEXT_ONLY = Regex("(?:は|に|には|の)?(?:以下(?:の(?:とおり|通り))?|次の(?:とおり|通り))?[^\\p{L}\\p{N}]*")
        private val ALSO = Regex("^(?:も|だけは)")
        private val MOREOVER = Regex("[^\\p{L}\\p{N}]*(?:(?:また|あと|それと|それから|それに|なので|だから|つまり|特に|とくに|${AiMeaning.SOFT}|絶対(?:に)?|必ず|、)、?)*")
        private val JUST_NOT = Regex("(?:など|とか|なんか|なんて)?(?:の(?:シフト|勤務)|勤務|シフト)?(?:に|は|を|も|が)*(?:${AiMeaning.SOFT}|絶対(?:に)?|必ず|決して|、)*(?:入れ|いれ|組[まみむ]|つけ|付け|し(?=ない|ません)|避け|やめ|控え|な(?=し)|無し|禁止|不可|ng|だめ|ダメ|駄目)[^、。]{0,14}(?:(?<=けど|けれど|ので|から|が)、[^。]{0,20}|、(?:${AiMeaning.SOFT}|よろしく|宜しく|お願い)[^、。]{0,14})?")
        private val JUST_OFF = Regex("(?:に|で|を)?(?:して|する|します|したい|しとい?て|入れて|取って|とって|取らせて|とらせて|お願い)[^、。]{0,12}(?:、(?:${AiMeaning.SOFT}|よろしく|宜しく|お願い)[^、。]{0,14})?")
        private val BLANK = Regex("(?:と|や|、|,|・|/|(?<!、)でも|も|および|及び|[^\\p{L}\\p{N}×✕✖△○◎])*")
        private val DITTO = Regex("[^\\p{L}\\p{N}]*(?:(?:も)?(?:同上|同じ|同様)|も)(?:で|に|とする|とします|です|に(?:する|します|して)|お願いします|ください|ね)*[^\\p{L}\\p{N}]*")
        private val NOTHING_SAID = Regex("(?:って|という|っていう|の)?(?:の|こと|並び|流れ|パターン)?(?:は|です|だ|ね|よ|、|[^\\p{L}\\p{N}×✕✖△○◎])*")
        private val FORESAID = Regex("(?:の|こと)(?:は|が)、?$|(?:避け|やめ|入れ(?=な|ま|ず)|禁止)[^、。]{0,8}、$")
        private val NEW_RULE = Regex("(?:[0-9]{1,2}|[一二三四五六七八九十]+)(?:日(?:間)?(?:に|で|の(?:中|うち|間))|回)|(?:毎?週|月)(?:に|は)?(?:[0-9一二三四五六七八九十]|$)|毎週|毎月|毎日|[0-9一二三四五六七八九十]人|(?:[月火水木金土日]曜|土日|平日|週末)")
        private val SEPARATED = Regex("、|,|・|/|と|から")
        // 並べたシフトを続ける言い方（「と続けて入れない」）
        private val GOES_ON = Regex("^(?:と|って)、?(?:続|つづ|連続|つなが|つなげ|来る|くる)")
        // 並べた頭のシフトが、前の節の終わり（「週に2日は休み、夜勤、日勤の並びは禁止」の休み）
        private val ENDS_TALK = Regex("(?:[0-9]{1,2}|[一二三四五六七八九十]+)(?:日|回)(?:以上|まで|くらい|ぐらい)?(?:は|を|の|も)?(?:必ず|最低)?、?$")
        private val ENDS_NEXT = Regex("(?:次の日|翌日|明け|後|あと)(?:の日)?(?:は|も|に|には)、?$")
        private val LIST_TITLE = Regex("(?:並び|順番?|パターン)(?:は|に|へ|:|=|、)*$")
        private val LISTED = Regex("^(?:と|の|って|という|っていう|へ|に|、)*[^、。]{0,16}?(?:順|並[びぶ]|流れ|パターン|入れ方|組み方|回し方|飛び石|ローテ|サイクル)|^の連続")

        // 休みがまとまらない言い方（「飛び飛びにならないように」「分けないで」「単独の休みは避けて」。S＝読む節の中のシフト）
        private const val SCATTERED = "飛び飛び|とびとび|分け(?:ない|ず)|(?:分散|ばらけ)(?:さ?せ|し)?(?:な[いく]|ず)|単独(?=の?(?:休|S))|[1一]日(?:ずつ|(?=休|S))(?=[^、。]{0,8}(?:避け|やめ|な[くし]|だめ|ダメ|駄目|嫌|禁止|入れない|しない|ならない))"
        private val HEAD_ONLY = Regex("(?:は|の|も|だけは|に(?:ついて|関して)(?:は)?)?")
        private val CUE = Regex("連続|連勤|連休|連(?:チャン|ちゃん)|(?<!引き)(?<![引手])続[けくきい]|続か|続いて|つづ[けくかい]|つなげ|(?<!に)つなが|くっつけ|くっつい|まとめ|固め|かため[てる]|セット|単発|飛び石|細切れ|こま切れ|(?:ばら|バラ){2}|(?:ぽつ|ポツ)[んン]|[1一]日(?:だけ|きり|のみ|で終)|日目|連日|[1一]日ずつ|$SCATTERED")
        // 「夜勤は単発だけにして」「一日ずつにして」: 続けるのは 1 日まで
        private val ONE_EACH = Regex("[1一]日ずつ|単発(?:だけ|のみ|で(?!は)|に(?:して|する|し))")
        // 「連勤は」「連勤の上限：」「連勤の上限 夜勤は2日まで」（空白は詰めてある）「【連勤】」
        private const val RUN_NAMED = "^[^\\p{L}\\p{N}]*(?:連勤|連続勤務|連続出勤)(?:日数)?(?:の?(?:上限|限度|最大|日数|決まり|ルール|制限))?(?:について|に関して)?"
        private val RUN_TITLED = Regex(RUN_NAMED + "(?:は|[^\\p{L}\\p{N}]|$)")
        /** 連勤の決まりをシフトごとに並べる前の、見出しだけの文（「連勤の上限」「■連勤について」）。 */
        val RUN_HEAD = Regex(RUN_NAMED + "(?:は|です|[^\\p{L}\\p{N}])*$")
        private val EACH_CAP = Regex("(?:なら|だと|の(?:場合|とき)(?:は)?|は|が|も|で|だけ|のみ|:|=|、)*(?:最[大長](?:で)?|(?:多|長)くても?)?${NUM}日?(?:間)?(?:連勤|連続)?(?:まで|以内|が?上限|が?限度)?(?:です|で|に(?:する|します|して)?|と(?:する|します)|ください|お願いします|ね|[・、/])*")
        private const val LONG_RUN = 6
        private val RUN_CAP = Regex("^[^\\p{L}\\p{N}]*(?:(?:全体|合計|全員|みんな)(?:の|で|で?は)?)?(?:(?:連勤|連続勤務|連続出勤)(?:日数)?(?:の?(?:上限|限度|最大|日数|決まり|ルール|制限))?(?:は|が|を|:|=|、)*(?:最[大長](?:で)?|(?:多|長)くても?|上限|限度)?${NUM}日?|${NUM}(?=連勤))")
        private val WORK_TALK = Regex("(?:と|で|、|し)?連勤(?:は|が|も)")
        private val QUOTED = Regex("^(?:って|という|とか|みたいな)")
        private val OR_RUN = Regex("(?:か|〜|~|から|・|もしくは|または|又は|とか)$NUM(?:日)?連")
        private val ONLY_DAYS = Regex("^$NUM(?:日|回|夜)(?:以上)?(?:目)?(?:は|も|だけは|までは|まで|以上)")
        private val DATED = Regex("([0-9]{1,2})日(?:と|・|から|〜|~|や|、)([0-9]{1,2})日")
        private val OTHERWISE = Regex("(?:無理|だめ|ダメ|駄目|できない|できなかった|難しい|厳しい)(?:なら|場合|とき|ときは|時)")
        private val MORE = Regex("(?:それ|これ)以上")
        private const val STOPS = "(?:そこで|それで|もう|いったん)*(?:終わり|おわり|おしまい|止め|ストップ|打ち止め|打ち切)"
        private const val RUN_OF = "${NUM}日?(?:連続?|連休|連勤)"
        // 月・週の回数ではない数
        private const val PLAIN = "(?<![月週年0-9])$NUM"
        private const val AT_MOST = "(?:以内|以下|まで|が?限度|が?上限)"
        private val HALVES = listOf(
            Regex("(?:最低(?:でも)?|少なくとも|せめて)$NUM(?:日|連続?)$|$PLAIN(?:日|連続?|連休)以上$") to Regex("^(?:最[大長]|(?:多|長)くても?)?$NUM(?:日|連続?|連休)$AT_MOST"),
            Regex("(?:最[大長]|(?:多|長)くても?)$NUM(?:日|連続?)$|$PLAIN(?:日|連続?|連休)$AT_MOST$") to Regex("^(?:最低(?:でも)?|少なくとも|せめて)?$NUM(?:日|連続?|連休)以上"),
            Regex("$RUN_OF$") to Regex("^$RUN_OF"),
            Regex("$PLAIN(?:日|回|夜|連続?)?$AT_MOST$") to Regex("^(?:それ|これ)以上"),
            Regex("${NUM}日?(?:連続で?)?続[けい]たら$") to Regex("^$STOPS"))
        private val CAP_SAID = Regex("$PLAIN(?:日|回|夜|連続?)?$AT_MOST[^、。]{0,4}$")
        private val ENDED = Regex("${NUM}日?(?:連続で?)?続[けい]たら、?$STOPS|${RUN_OF}で、?$STOPS")
        private val BAD_IF = Regex("${NUM}日?(?:連続で?)?続[けい]たら、?(?:もう|絶対(?:に)?|それは)*(?:だめ|ダメ|駄目|ng|アウト|禁止|不可|困|いけ(?:ない|ません)|きつい|しんどい|つらい|辛い|(?:体|身体)(?:が|を)?(?:$HARMED))")
        private val RESULT_HEAD = Regex("(?:続け|続い|つづけ|連続)[^、。]{0,8}(?:る|く|だ)と$|(?:続け|続い|連続し)(?:たら|ては|ちゃ)$|(?:じゃ|では?|続か|続け)ないと$")
        private val RESULT_END = Regex("^[^、。]{0,8}(?:$HARMED)|^(?:とても|すごく|さすがに)?(?:だめ|ダメ|駄目|困|きつ|つら|しんど|無理|疲れ)")
        private val AFTER_THIS = Regex(".*Sに(?:続け|続い|つづけ|つなげ)て、?")
        // 「続けたい並び：夜勤→日勤」の見出し
        private val TITLED = Regex("^[^S]{0,16}(?:並び方?|パターン|順番?|流れ)[はのに:=、]*(?=S)")
        /** 続けてもよいと言っている話か（「2日続けてもいい」「続けて入れても問題ありません」）。 */
        fun allowed(c: String): Boolean = PERMITTED.containsMatchIn(c) || AiSequence.allows(c)
        /** 続いた・続いているという、今の様子の話か（「2日続いています」）。 */
        fun happened(c: String): Boolean = HAPPENED.containsMatchIn(c)
        /** 続け方の話か（「続けて」「連続」「2連休」）。 */
        fun talks(c: String): Boolean = CUE.containsMatchIn(c)
        private val HOWEVER = Regex("(?:けれども?|けど|(?<=[いすだる])が)(?=[^、。]*$NUM)")
        private val NEITHER = Regex("${RUN_OF}も、?${RUN_OF}も")
        private val LEAST = Regex("$NUM(?:日|回|連休|連続|連|夜)(?:間)?(?:以上|は(?:続|連|ほしい|欲しい|最低))")
        private val ONLY_DAY = Regex("$NUM(?:日|回|連休|連続|夜)?(?:だけ|きり|のみ)")
        // どうするかを言わない言い方（「夜勤の三連続」「単発の休み」）
        private val BARE = Regex("[^\\p{L}\\p{N}S]*(?:[(]?[0-9]{1,2}[).:]|[^\\p{L}\\p{N}S])*(?:S(?:の|が|を)?$NUM(?:日|回|夜)?(?:以上)?の?(?:連続|連勤|連(?:チャン|ちゃん)|続き)(?:以上)?|$NUM(?:日|回|夜)?(?:以上)?(?:連続|続き)の?S|$NUM(?:日)?(?:以上)?の?連S|${NUM}連続?以上のS|(?:単発|飛び石|細切れ|こま切れ|[1一]日(?:だけ|きり|のみ))の?S|Sの(?:単発|飛び石|[1一]日(?:だけ|きり|のみ)))(?:以上)?[^\\p{L}\\p{N}]*")
        private val FRONT_DAYS = Regex("(?:(?:${AiMeaning.SOFT})、?)?(?:$NUM(?:日|回)?(?:以上)?(?:続けて|連続(?:の|で)?|連)?|連)$")
        private val GAP_WORDS = Regex("空け|空[いき]|開け|間隔|おき|(?<![\\p{N}日週時])間[はをに]|(?<![の日間月週休])中$NUM|まで(?:に)?$NUM")
        private val WINDOW = Regex("連続$NUM{1,2}日間?(?:に|の|で|を)|日間|週間?に|日(?:の中|のうち|に[1一])")
        private val OFTEN = Regex("月に|月[1-9一二]回|年に|週に|(?<![今来先])月(?:の|[1一]度)|[1一]度は")
        private val IF_RUN = Regex("続い(?:た(?!り)|て(?:い)?た)(?:ら|場合|とき|時|あと|後|次|人|の)?|続けた(?:ら|場合|とき|あと|後|次)|(?:続けて|連続(?:で|して)?)[^、。]{0,8}た(?:ら|人|場合|とき)")
        /** 起きたことの「…ました」（「…と決まりました」「…ことになりました」「…と言われました」は、今からの決まりを伝える言い方）。 */
        const val DID = "(?<!お願いし|決め|決まり|決定し|約束し|ことにし|ことになり|禁止にし|禁止になり|なしになり|言われ|頼まれ)ました"
        private val HAPPENED = Regex("こと(?:が|も)ある|続[いけ]て(?:い)?(?:る|ます)|ていた|$DID|ていて")
        private val CHANGED = Regex("$NUM(?:日|回|連続)?(?:まで)?(?:→|から|を|だったのを、?)(?=$NUM(?:日|回|連続)?(?:まで)?(?:に|へ)?(?:変|減|増|し))")
        private val DAYS = Regex("$NUM(?=日|回|夜|連|つ|勤)")
        private val SINGLE = Regex("$SCATTERED|単発|飛び石|細切れ|こま切れ|(?:ばら|バラ){2}|(?:ぽつ|ポツ)[んン]|[1一]日(?:だけ|きり|のみ|で(?:終|は|切))|[1一]連")
        private const val HARMED = "壊(?:す|し|れ)|(?:も|持)(?:たない|ちません|たず)|取れ(?:ない|ません)|不満|苦情|クレーム|ミス|事故|倒れ|大変"
        private val WHY = Regex("(?<=^|[Sはが、])(?:(?:とても|すごく|かなり|さすがに)?(?:体|からだ|身体|疲れ)(?:が|は|に|も)?)?(?:とても|すごく|かなり|さすがに)?(?:きつい|つらい|辛い|しんどい|疲れる|大変な?|困る|(?:も|持)たない|(?:も|持)ちません|取れない|取れません)(?:です)?(?:の?で(?!す)|から|ため)、?")
        private val REFUSED = Regex("$HARMED|分け(?:ない|ず)|(?:じゃ|では)な(?:く|い)|せず|なく(?:し|す|て)|きつい|つらい|かわいそう|続か(?:ない|ず|せ(?:ない|ず))|続きません|終わら(?:せ)?(?:ない|ず|ません)|つなが(?:らない|りません)|止め(?:て|る|たい)|(?<!ま)とめ(?:て|る|たい)|ない(?:ほう|方)が|はなし|ちょっと(?:ね|な|…|$)")
        private val OVER = Regex("超え|こえ|越え|上回|より(?:多|長)")
        private val CAPPED = Regex("まで(?!に(?:は|、)?休)|以内|以下|限度|限界|上限|最大|最長|最高|(?:多|長)くても?、?$NUM|しか[^、。]{0,8}(?:ない|ません|だめ|ダメ|駄目|無理|ng)")
        private val PERMITTED = Regex("(?:(?<!が)いい(?!な|か|ね|よね|と)|平気|大丈夫|ok|構わ|構い|かまわ|かまい|問題な)")
        val FREED = Regex("(?:禁止|制限|規制)(?:は|も)?(?:し(?:ない|ません|なくて)|では?(?:ない|ありません|なく)|じゃ(?:ない|ありません|なく)|不要)|解禁")
        private val NTH = Regex("$NUM(?:日|回)目")
        private val EITHER = Regex("か|〜|~|から|、|・")
        private val LEAST_WORD = Regex("以上|最低|少なくとも|せめて")
        // 数の前に言う語（「最大2日」「最低3日」）
        private val LEADS = Regex("最[大長高低]|(?:多|長)くて|少なくとも|せめて")
        private val AT_LEAST = Regex("以上|最低|少なくとも|せめて|(?:日|回)は(?:続|連)")
        private val WISHED = Regex("たい|ほしい|欲しい|して|せて|とって|取って|お願い|ように|望まし|のが|なるべく|できるだけ|けて|めて|いて|げて|にする|とする|組む|こと")
        // 続け方の言い切りに使う語（これだけでできた節なら、読み違えていない）
        private val RUN_WORDS = Regex("第[0-9一二三四五六七八九十]+[条項]|^[(]?[アイウエオ](?:[)、.]|(?=S))|代わりに|かわりに|止め(?:て|る|たい)|なんだけど|なんですけど|ですけど|ですが|だけど|けど|${AiMeaning.SOFT}|基本(?:的に)?|原則(?:として)?|必ず|絶対(?:に)?|認め(?:ない|ません|る)|変更|改定|いくら|来月分|今月分|平気|大丈夫|ok|可(?!能)|構いません|構わない|どっちも|どちらも|の?話|回し方" +
            "|[^\\p{L}\\p{N}]+|S|[0-9一二三四五六七八九十]+|日(?:間|数)?|回|夜|連続(?:する|した|して)?|連勤|連休|連(?:チャン|ちゃん)|続(?:ける|けて|けない|けず|けません|けられ|く|かない|かず|きません|き|け)|つづ(?:ける|けて|けない|く|かない)|つなげ(?:て|る|たい)?|くっつけ(?:て|る|たい)?|まとめ(?:て|る)?|(?:固|かた)め(?:て|る)?" +
            "|連日|ずつ|単発|飛び石|細切れ|こま切れ|(?:ばら|バラ){2}|(?:ぽつ|ポツ)[んン](?:と)?|だけ|きり|のみ|以上|以内|以下|まで|超え(?:る|て|ない)?|より(?:も)?(?:多く|長く)|最低(?:でも)?|最大|最長|少なくとも|せめて|多くても?|長くても?|上限|限度|しか|目" +
            "|入れ(?:る|ない|ず|て|たい|ません|ます)?|組(?:む|まない|まず|んで|みたい|みません)|つけ(?:る|ない|て)?|取(?:る|って|りたい|らせ(?:る|て|たい)?)|と(?:って|れる|りたい|らせ(?:る|て|たい)?)|さ(?:せない|せず|せる|せて|せたい)|作(?:らない|る|って)|つくらない|割り?当て(?:ない|る)?|なら(?:ない|ず)|な(?:る|って)|終わ(?:る|り|らせない|らせず)|おわり|おしまい|ストップ|打ち止め|打ち切(?:り|る)|そこで|それで|(?:続い|続け)たら" +
            "|し(?:ない|て|たい|ます|ません|とい?て|ましょう)|せず|する|なし|無し|禁止|厳禁|だめ|ダメ|駄目|不可|ng|避け(?:る|て|たい|ること)?|やめ(?:て|る|たい)|控え(?:る|て)?|なく(?:して|す|し|てす)|じゃな(?:くて|く|い)|では?なく(?:て)?|とする|とします|とか|って(?:いう)?|という" +
            "|あと|それと|それから|それに|(?:それ|これ)(?=以上)|また|なお|来月|今月|今後|今回|これから|から|次の?勤務" +
            "|ください|下さい|ほしい(?:です)?|欲しい(?:です)?|お願い(?:します|したい(?:です)?|ね)?|もらえ(?:ると|ますか|ませんか|たら)|くれ(?:ると|ますか|ませんか)|いただけ(?:ますか|ませんか|ると)|助かり(?:ます|る)|助かる|嬉しい(?:です)?|うれしい(?:です)?|ありがたい(?:です)?|いいです|いいな|いいの|いい|がいい|よい|望ましい|の?ほうが|のは" +
            "|抑え(?:る|て|たい)|留め(?:る|て)|とどめ(?:る|て)|です|ます|でした|でしょう|よう|こと|もの|とき|勤務|シフト|場合|なら|さすがに|そんなに|に|は|が|を|も|の|で|と|や|か|へ|だ|ね|よ|な|し|ん|わ")
    }
}
