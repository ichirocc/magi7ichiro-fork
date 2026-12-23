package com.magi.app.ui

import com.magi.app.model.MagiState
import java.text.Normalizer

/** 言い直しの語（「9日休み、いや夜勤」）。「いやだ」「そういえば」「間違いなく」「間違いありません」は数えない。 */
internal const val REDO_WORDS = "いや(?![だなが])|(?<!そう)いえ(?![ばど])|やっぱり|やはり|訂正|間違(?!(い|え)(の?(な|無)|あり|ござい|は(な|あり)))"

/**
 * 利用者の文を決まった手順で読む（3.727.163、AI は使わない）: 数が日付・回数・数える幅のどれか（[days]・[dates]・[counts]・[windows]）と、複数の人を言った文で「どこが誰の話か」（[of]）。
 * AI が欄に書いた値は、その種類の数・その人の話に出てくるものだけを信じる。[resolved] は [AiInput.resolveDays] を通した文。[wish]＝希望の入口（「N日」が日付か、曜日・月から選ぶ日数かを見分ける）。
 */
internal class AiSentence(private val st: MagiState, resolved: String, private val skip: Set<Int> = emptySet(), private val wish: Boolean = false) {
    /** 照合用の文: 全角・半角・大文字・異体字を寄せて空白を除く（「、」「。」「・」は残す。改行は「。」）。 */
    val text: String
    /** 空白があった位置（[text] の添字の手前）。声で足した文の区切りになる。 */
    private val breaks = HashSet<Int>()
    /** [AiInput.resolveDaysMarked] が日の並びに開いた所（[text] の範囲と、開き方の印）。印そのものは [text] に入れない。 */
    private val openedSpans = ArrayList<Triple<Int, Int, Char>>()
    /** 期間で絞った曜日の日・並び（[AiInput.NARROWED]）の始まり。 */
    private val narrowed = HashSet<Int>()
    /** 代わる前の人（「佐藤さんの代わりに山本さんが夜勤」の佐藤）。その言い方は [text] に入れない（山本さんの夜勤だけが残る）。[takers]＝代わって入る人の名前の始まり。 */
    private val replaced = HashSet<Int>()
    private val takers = HashSet<Int>()
    /** 期間に無い月の日の言い方（[AiMonths]）の、[text] の中の始まり・終わりと、その月。 */
    private val far = ArrayList<Triple<Int, Int, Int>>()
    /** 別の月の話のあとの、どの月か決まらない日の始まり → その別の月。 */
    private val doubts = HashMap<Int, Int>()

    init {
        val sb = StringBuilder()
        val open = ArrayList<Pair<Int, Char>>()
        for (c in Normalizer.normalize(AiInput.numbered(st, resolved, wish).replace(RULED, "$1【$2】").replace(RULED_ONCE, "$1【$3】"), Normalizer.Form.NFKC).lowercase()) {
            when {
                AiInput.opening(c) -> open += sb.length to c
                c == AiInput.OPENED_END -> { if (open.isNotEmpty()) { val (from, mark) = open.removeAt(open.size - 1); if (open.isEmpty()) openedSpans += Triple(from, sb.length, mark) } }
                c == AiInput.NARROWED -> narrowed += sb.length
                AiMonths.farMonth(c) != null -> far += Triple(sb.length, sb.length, AiMonths.farMonth(c)!!)
                c == AiMonths.FAR_END -> far.lastOrNull()?.let { far[far.size - 1] = it.copy(second = sb.length) }
                AiMonths.doubtMonth(c) != null -> doubts[sb.length] = AiMonths.doubtMonth(c)!!
                c == '\n' -> sb.append('。')
                c.isWhitespace() -> breaks += sb.length
                else -> sb.append(AiInput.variant(c))
            }
        }
        fun cut(a: Int, b: Int) {
            fun moved(p: Int) = if (p >= b) p - (b - a) else minOf(p, a)
            sb.delete(a, b)
            for (set in listOf(breaks, narrowed, takers)) { val now = set.map(::moved); set.clear(); set += now }
            openedSpans.replaceAll { Triple(moved(it.first), moved(it.second), it.third) }
            far.replaceAll { Triple(moved(it.first), moved(it.second), it.third) }
            val now = doubts.mapKeys { moved(it.key) }; doubts.clear(); doubts += now
        }
        // 「直美→山本→花子の順で」の矢印は、並べた人のつなぎ（代わる前の人ではない）
        if (wish) LINED_UP.findAll(sb.toString()).forEach { m -> if (m.value.removeSuffix("の順").split('→', '⇒', '➡').all { namesIn(it, emptySet()).isNotEmpty() }) for (p in m.range) if (sb[p] in "→⇒➡") sb.setCharAt(p, '、') }
        val names = namesIn(sb.toString(), emptySet())
        fun past(p: Int) = p + (HONORIFIC.find(sb.substring(p))?.value?.length ?: 0)
        // 後ろから見る。[next]＝いまの [sb] で、すぐ後ろに残っている名前（「直美→山本→花子」は、山本さんを外したあと花子さんを見る）
        var next = names.lastOrNull()
        for (n in names.size - 2 downTo 0) {
            val a = names[n]; val b = next!!; next = a
            val from = past(a.second)
            if (a.third == b.third || from > b.first) continue
            val gap = sb.substring(from, b.first)
            val tail = sb.substring(past(b.second))
            // 「直美さんが山本さんの9日の夜勤を代わってくれます」: 後ろの名前が代わる前の人
            if (TOPIC.matches(gap) && GIVEN_UP.containsMatchIn(tail)) { replaced += b.third; takers += a.first; cut(b.first, past(b.second) + 1); continue }
            val turn = SWAP_TO.find(tail)?.value
            val to = SWAP_GAP.find(gap)?.let { from + it.groupValues[1].length } ?: if (gap in SWAP_ARROWS || SWAP_PLAN.matches(gap)) b.first else if (SWAP_OBJECT.matches(gap) && TAKES.containsMatchIn(tail)) from + 1 else if (turn == null) continue else if (gap in FROM_WORDS && !turn.contains(Regex("お願い|頼"))) b.first else if (SWAP_OBJECT.matches(gap)) from + 1 else continue
            if (turn != null) SWAP_DONE.find(sb.substring(past(b.second)))?.let { cut(past(b.second), past(b.second) + it.value.length) }
            replaced += a.third; takers += b.first
            cut(a.first, to)
            next = Triple(a.first + b.first - to, a.first + b.second - to, b.third)
        }
        text = sb.toString()
    }

    private class Num(val pos: Int, val value: Int, val kinds: Int, val month: Int? = null)
    /** 照合用の語の形（[text] と同じ寄せ方）。 */
    private fun plain(w: String) = Normalizer.normalize(w, Normalizer.Form.NFKC).lowercase().filterNot { it.isWhitespace() }.map { AiInput.variant(it) }.joinToString("")
    private val nums = ArrayList<Num>()
    /** 並べた日 [days] から [n] 日を選ぶ話（「9日か10日」「土日のうち2日」。0＝「9日と10日か、15日と16日」のように、いくつ選ぶかが決まらない）。[from]〜[to]＝[text] の中の、並びの始まりと最後の日の位置。 */
    class Pool(val days: List<Int>, val n: Int, val from: Int, val to: Int)
    /** 並べた日・範囲の後ろの「のうち」「のどちらか」に付けた日数・回数（「9日か10日のうち1日」の 1）から分かる [Pool]。 */
    private val picks = ArrayList<Pool>()
    /** シフトを指す語（記号・名前・休みと有給の言い換え、[text] の形）。 */
    private val shiftWords = (st.shifts.flatMap { listOf(it.kigou, it.name) } + AiInput.SHIFT_SYNONYMS).map(::plain).filter { it.isNotEmpty() }
    /** シフトの探し方（[AiInput.saidAlone] と同じ見方を、寄せた形で 1 回だけ作る）: [names]＝記号・名前と、先に伏せる長い名前、[synonyms]＝休みと有給の言い換え。 */
    private class Look(val names: List<Pair<String, List<String>>>, val synonyms: List<String>)
    private val looks: List<Look> by lazy {
        st.shifts.indices.map { k ->
            val others = AiInput.others(st, k).map(AiInput::fold).distinct().sortedByDescending { it.length }
            Look(listOf(st.shifts[k].kigou, st.shifts[k].name).map(AiInput::fold).filter { it.isNotEmpty() }.distinct().map { w -> w to others.filter { it.length > w.length && it.contains(w) } },
                AiInput.SHIFT_SYNONYMS.filter { AiInput.synonymShift(st, AiInput.norm(it)) == k }.map(AiInput::fold))
        }
    }
    private val shiftsOf = HashMap<String, Set<Int>>()
    /** 期間の外の日（[label]＝「1月5日」「1/5」「1月の水曜」、[days]＝その日にち、[at] から [to]＝[text] の中の位置）。 */
    inner class Outside(val label: String, val days: Set<Int>, val at: Int, val to: Int) {
        val owner: Set<Int>? get() = segs.firstOrNull { at in it.from until it.to }?.owner
        /** その日の希望として言ったか（次の日・文の終わりまでにシフトがある。「1月10日に説明会があるので12日は休み」は違う。「1月9日と12月10日は休み」は並べた日）。 */
        val wish: Boolean by lazy {
            val on = (nums.filter { it.kinds and DAY != 0 }.map { it.pos } + outside.map { it.at }).filter { it >= to }.sorted()
            val end = text.indexOfAny(SENTENCE_END, to).let { if (it < 0) text.length else it }
            var a = to; for (p in on) { if (p < end && LISTED_DAY.matches(text.substring(a, p))) a = p else break }
            shiftsSaid(text.substring(a, minOf(end, on.firstOrNull { it > a } ?: end))).isNotEmpty()
        }
    }
    val outside = ArrayList<Outside>()
    /** [text] の、名前の中の数字を「□」で伏せた形（長さは同じ）。 */
    private val masked: String

    init {
        // 職員・シフト・グループの名前の中の数字（「A4」「三上」）は数として拾わない＝同じ長さの「□」で伏せてから数を探す
        val words = (st.shifts.flatMap { listOf(it.kigou, it.name) } + st.groups.flatMap { listOf(it.kigou, it.name) } +
            st.staff.flatMap { listOf(it.name) + it.name.trim().split(Regex("[\\s　]+")) })
            .map(::plain)
            .filter { w -> w.length >= 2 && w.any(::numeral) && !w.all(::numeral) }.distinct().sortedByDescending { it.length }
        var hidden = text
        for (w in words) hidden = hidden.replace(w, "□".repeat(w.length))
        // 電話・内線・受付番号は日付ではない（「連絡は03-1234-5678へ」「内線15まで」「No.15で受付済み」）
        masked = far.fold(PHONE.replace(hidden) { "□".repeat(it.value.length) }) { t, (a, b, _) -> t.replaceRange(a, b, "□".repeat(b - a)) }
        for ((a, b, month) in far) text.substring(a, b).let { w -> outside += Outside(if (Regex("^\\d{1,2}[月/]").containsMatchIn(w)) w else if (w[0].isDigit()) "${month}月$w" else "${month}月の$w", AiMonths.daysIn(w), a, b) }
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        val period = if (start == null) emptyList() else (0 until st.dayCount).map { start.plusDays(it.toLong()) }
        // 週を言ったあとの「N日」（「第2週は10日夜勤」）が日付か: 8 日以上（週の日数にならない）か、その週（月曜始まり）の中の日
        fun weekDate(before: String, v: Int): Boolean {
            val m = WEEK_HEAD.find(before) ?: return false
            val n = valueOf(m.groupValues[1].ifEmpty { m.groupValues[2] }) ?: return false
            if (v > 7) return true
            val w = com.magi.app.v6.FreeDayRule.windows("第${n}週", st.startDate, st.dayCount)?.singleOrNull() ?: return false
            return (w[0]..w[1]).any { period.getOrNull(it)?.dayOfMonth == v }
        }
        // 並べた日のつなぎ（区切りを打たない並び「9日10日11日」は ""。希望の入口だけ）
        fun linkOf(a: Int, b: Int): String? = LIST_LINK.matchEntire(masked.substring(a, b))?.groupValues?.get(1)?.takeIf { wish || it.isNotEmpty() }
        // [from] から始まる数 [v] が、すぐ前に並べた日・範囲（「9日か10日のうち」「15日から17日のうち」「15日か16日のどちらか」）から選ぶ日数か。そうなら並べた日。
        //   並べた日の数より小さい数だけ（「9日から15日のうち12日は夜勤」の 12 は日付）。本当の幅（「7日のうち2日」）は日を並べていない＝ここでは見ない
        fun pick(from: Int, v: Int, after: String): Pool? {
            var m = nums.size - 1
            if (m < 0 || nums[m].kinds and DAY == 0 || openedSpans.any { from in it.first until it.second }) return null
            val gap = masked.substring(nums[m].pos, from)
            // 「9日から12日のうち休みを2日」「9日と10日で夜勤を1回」のように、シフトを先に言った日数も
            val lean = (if (wish && gap.last() in "をはが") shiftWords.filter { gap.dropLast(1).endsWith(it) }.maxByOrNull { it.length } else null)?.let { gap.dropLast(1).removeSuffix(it) } ?: gap
            val of = OF_HEAD.matches(lean)
            val by = wish && BY_HEAD.matches(lean)
            val tight = wish && !by && TIGHT_HEAD.matches(gap) && v < nums[m].value && shiftWords.any { after.startsWith("日$it") || after.startsWith("日お$it") } && (period.isEmpty() || period.first().monthValue == period.last().monthValue || openedSpans.any { ranged(it.third) && nums[m].pos in it.first until it.second })
            if (!of && !tight && (!(by || IN_HEAD.matches(gap)) || NOT_COUNT.containsMatchIn(after))) return null
            val listed = arrayListOf(nums[m].value); var loose = false
            while (m > 0 && nums[m - 1].kinds and DAY != 0) {
                val link = linkOf(nums[m - 1].pos, nums[m].pos) ?: break
                if (link in RANGE_LINK) listed.addAll(0, (nums[m - 1].value + 1 until nums[m].value).toList())
                if (link in RANGE_LINK || link !in PLAIN_LINK) loose = true
                listed.add(0, nums[--m].value)
            }
            loose = loose || openedSpans.any { ranged(it.third) && nums[m].pos in it.first until it.second }
            // 「夜勤は9日と10日で1日休み」「休みは9日と10日で1日は夜勤」: 先に言ったシフトの日を並べて言い終え、別のシフトの話に移った形（1日は日付）
            if (by) {
                val head = masked.lastIndexOfAny(STOPS, nums[m].pos).let { text.substring(it + 1, nums[m].pos) }; val told = after.takeWhile { it !in STOPS }
                val said = shiftWords.filter { it in head }
                if (said.isNotEmpty() && shiftWords.any { it in told } && said.none { it in told }) return null
            }
            // 「のうち」の無い形は、並びに無い数だけ: 範囲か「か」で並べた日の後ろ（「9日か10日に1日」「9日から12日で2日」）と、希望の入口の「で・から」の後ろ（「9日と10日と11日で1日」）
            //   「9日と15日で2日休み」の 2 も日数（全部の日＝選ぶ話ではない）
            if (tight) return listed.takeIf { v !in it && (v == it.size && (v > 1 || !gap.endsWith('、')) || v < it.size && loose) }?.let { Pool(it, v, nums[m].pos, from) }
            return listed.takeIf { it.size > 1 && (v < it.size || (by && v == it.size)) && (of || ((loose || by) && v !in it)) }?.let { Pool(it, if (v in it) 0 else v, nums[m].pos, from) }
        }
        // 希望の入口の「N日」が、日付ではなく選ぶ日数か: 幅・月・曜日の「のうち」の後ろ（「7日のうち2日」「今月のうち3日は休み」）と、曜日の「に」の後ろ（「平日に1日は休みがほしい」）。
        //   「水曜は4日休みたい」の「は」は、その曜日の日付ではないときだけ
        fun chosen(before: String, tail: String, v: Int): Int? {
            if (!wish || LIST_AHEAD.containsMatchIn(tail)) return null
            if (v <= 10 && SOME_DAY.containsMatchIn(before)) return COUNT
            if (v <= 10 && SPAN_IN.containsMatchIn(before) && (COUNT_LIKE.containsMatchIn(tail) || shiftWords.any { tail.startsWith(it) })) return COUNT
            if (!DATE_LIKE.containsMatchIn(tail)) {
                SPAN_POOL.find(before)?.let { m -> return if (v > when (m.groupValues[1].take(1)) { "月" -> 12; "週" -> 6; else -> 10 }) null else DAY or COUNT }
                if (OF_SPAN.containsMatchIn(before) && nums.lastOrNull()?.kinds == WINDOW) return COUNT
            }
            if (!COUNT_LIKE.containsMatchIn(tail) && shiftWords.none { tail.startsWith(it) }) return null
            // 「毎週土日に1日は休みたい」: 開いた並びのすぐ後ろの「に」
            if (openedSpans.any { !ranged(it.third) && it.second < before.length && IN_THEM.matches(before.substring(it.second)) }) return COUNT
            val w = WEEKDAY_HEAD.find(before)?.groupValues ?: return null
            val on = period.filter { it.dayOfWeek.value in if (w[1].isNotEmpty()) setOf("月火水木金土日".indexOf(w[1]) + 1) else if (w[2].isNotEmpty()) setOf(6, 7) else (1..5).toSet() }
            return COUNT.takeIf { v <= minOf(on.size, 10) && (w[4].isNotEmpty() || on.none { it.dayOfMonth == v }) }
        }
        val toks = NUM.findAll(masked).toList()
        var n = 0
        var per = -1   // 「週2〜3日休み」「月に8〜10日休み」の、日数の並びのいちばん後ろの数
        while (n < toks.size) {
            val m = toks[n]; val from = m.range.first; val end = m.range.last + 1
            val next = toks.getOrNull(n + 1)
            n++
            val v = valueOf(m.value) ?: continue
            // 月つきの日付（12/24・12月24日）: 月は数に入れない。期間に無い日付は [outside] へ
            if (next != null && next.range.first == end + 1 && (masked[end] == '/' || masked[end] == '月')) {
                val d = valueOf(next.value); val dEnd = next.range.last + 1
                val slash = masked[end] == '/' && m.value[0].isDigit() && next.value[0].isDigit()
                val written = masked[end] == '月' && masked.startsWith("日", dEnd)
                if (d != null && (slash || written)) {
                    n++
                    if (period.any { it.monthValue == v && it.dayOfMonth == d }) nums += Num(from, d, if (wish && (DUE.containsMatchIn(masked.substring(dEnd)) || onPaper(masked.substring(0, from)))) 0 else DAY, v)
                    else (if (written) dEnd + 1 else dEnd).let { outside += Outside(masked.substring(from, it), setOf(d), from, it) }
                    continue
                }
            }
            val before = masked.substring(0, from); val after = masked.substring(end)
            when {
                // 時刻（「9:30」）は数に入れない。名前の後ろのコロン（「山本:9日休み」）は時刻ではない
                before.endsWith("第") || before.endsWith("泊") || TIME_BEFORE.containsMatchIn(before) || TIME_AFTER.containsMatchIn(after) || after.startsWith("月") || OTHER_UNIT.containsMatchIn(after) -> {}
                // 「有給が2日残っているので」「残り2日の有給を」: 残りの日数。「提出日：9日」: 書いた日。どちらも希望の日ではない
                wish && after.startsWith("日") && !LIST_AHEAD.containsMatchIn(after) && ((LEAVE_LEFT.containsMatchIn(before) && LEFT_OVER.containsMatchIn(after)) || (LEFT_HEAD.containsMatchIn(before) && OF_LEAVE.containsMatchIn(after))) -> nums += Num(from, v, COUNT)
                wish && onPaper(before) -> nums += Num(from, v, 0)
                // 「週2で休み」「週2〜3休み」「月8〜10回休み」の数
                wish && (WEEK_N.containsMatchIn(before) || TIMES_RANGE.containsMatchIn(after)) -> nums += Num(from, v, COUNT)
                wish && after.startsWith("日") && nums.lastOrNull()?.takeIf { it.pos == per && it.value < v }?.let { p -> openedSpans.any { ranged(it.third) && p.pos in it.first until it.second && from in it.first until it.second } || PER_LINK.matches(masked.substring(p.pos, from)) } == true ->
                    { per = from; nums += Num(from, v, COUNT) }
                // 「9日は1日休み」の 1 日
                wish && v == 1 && after.startsWith("日") && ON_DAY.containsMatchIn(before) && shiftWords.any { after.startsWith("日$it") } -> nums += Num(from, v, COUNT)
                // 「もう1日、10日も休みに」の 1 日は日数（並べた日ではない。「あと1日、10日に」はどちらとも読める＝聞く）
                wish && v == 1 && MORE_HEAD.containsMatchIn(before) && MORE_LIST.containsMatchIn(after) -> nums += Num(from, v, COUNT)
                // 「20日までに返事します」の 20 は締め切り＝希望の日ではない（「9日か10日までに1日」は並べた日）
                wish && DUE.containsMatchIn(after) && nums.lastOrNull()?.let { it.kinds and DAY != 0 && linkOf(it.pos, from) != null } != true -> nums += Num(from, v, 0)
                // 日付を並べた（範囲で言った）すぐ後ろの「のうち」（「9日か10日のうち1日休み」）: 「のうち」の後ろの数は日数、並べた最後の数は日付（数える幅ではない）
                // 「のうち」の後ろがまた日付の並び（「3日、10日、17日のうち3日と17日は休み」）なら、選ぶ日数ではなく日付
                (after.startsWith("日") || COUNT_UNIT.containsMatchIn(after)) && !LIST_AHEAD.containsMatchIn(after) && pick(from, v, after)?.let { if (it.n < it.days.size) picks += it } != null -> nums += Num(from, v, COUNT)
                after.startsWith("日") && OF_RANGE.containsMatchIn(after.substring(1)) && nums.lastOrNull()?.let { it.kinds and DAY != 0 && linkOf(it.pos, from) != null } == true -> nums += Num(from, v, DAY)
                // 「9日と10日と11日で1回夜勤」の 11 も並びの最後の日（数える幅「11日で1回」ではない）
                wish && after.startsWith("日で") && nums.lastOrNull()?.let { it.kinds and DAY != 0 && it.value < v && linkOf(it.pos, from) != null } == true -> nums += Num(from, v, DAY)
                COUNT_UNIT.containsMatchIn(after) -> nums += Num(from, v, COUNT)
                // 数える幅のすぐ後ろの「のうちN日」（「7日のうち2日は休み」「1週間のうち2日」）の N は日数。幅より大きい数と、後ろに日付が並ぶ数（「公休8日のうち、9日と10日を希望」）は日付
                wish && after.startsWith("日") && nums.lastOrNull()?.let { it.kinds == WINDOW && v <= it.value && OF_WINDOW.matches(masked.substring(it.pos, from)) } == true && !DATES_AHEAD.containsMatchIn(after) -> nums += Num(from, v, COUNT)
                // 「休みは全部で4日、9日、10日、17日、18日です」: 並べた日の数を先に言った形
                wish && after.startsWith("日") && IN_ALL.containsMatchIn(before) && DATES_AFTER.find(after)?.let { Regex("\\d{1,2}").findAll(it.value).count() } == v -> nums += Num(from, v, COUNT)
                after.startsWith("日") && chosen(before, after.substring(1), v)?.let { nums += Num(from, v, it) } != null -> {}
                after.startsWith("週") -> nums += Num(from, v * 7, WINDOW)
                // 「2日とも」は日数（「9日10日とも」「土日とも」の最後の日は日付）
                v in 2..6 && after.startsWith("日とも") && openedSpans.none { from in it.first until it.second } && nums.lastOrNull()?.let { it.kinds and DAY != 0 && it.value < v && LIST_LINK.matches(masked.substring(it.pos, from)) } != true -> nums += Num(from, v, COUNT)
                // 「12日休み」のように日のすぐ後ろがシフトなら日付（回数としては通さない）
                after.startsWith("日") -> nums += Num(from, v, if (!COUNT_HEAD.containsMatchIn(before) && shiftWords.any { text.startsWith(it, end + 1) }) DAY else if (wish && LISTED_LAST.containsMatchIn(after.substring(1)) && nums.lastOrNull()?.let { it.kinds and DAY != 0 && it.value < v && linkOf(it.pos, from) != null } == true) DAY else dayKinds(before, after.substring(1), weekDate(before, v)))
                // 単位の無い漢数字（一緒・三上）と、記号に付いた数字（名簿に無い「A4」）は数に入れない
                !m.value[0].isDigit() || before.lastOrNull()?.let { it in 'a'..'z' } == true -> {}
                else -> nums += Num(from, v, DAY or COUNT or WINDOW)
            }
            if (wish && nums.lastOrNull()?.let { it.pos == from && it.kinds == COUNT } == true && PER_HEAD.containsMatchIn(before)) per = from
        }
        // 「2日休み希望です。9日と10日でお願いします」: 日数を言ってから、ちょうどその日数の日だけを並べた形＝先の 2 は日付ではない（「10日も」「9日と10日は出られます」は日付のまま）
        if (wish) for ((k, d) in nums.withIndex().toList()) {
            val to = d.pos + (DAYS_ASKED.find(masked.substring(d.pos))?.value?.length ?: continue)
            val end = masked.indexOf('。', to).let { if (it < 0) masked.length else it }; val told = nums.filter { it.pos in to until end }
            if (d.kinds and DAY != 0 && d.month == null && told.isNotEmpty() && told.size == d.value && told[0].pos <= to + 3 && told.all { it.kinds and DAY != 0 } && told.zipWithNext().all { (a, b) -> linkOf(a.pos, b.pos) != null } &&
                DAYS_TOLD.matches(masked.substring(told.last().pos, end))) nums[k] = Num(d.pos, d.value, COUNT)
        }
        WEEKLY.findAll(masked).forEach { nums += Num(it.range.first, 7, WINDOW) }
        val ds = nums.filter { it.kinds and DAY != 0 }.sortedBy { it.pos }
        for ((k, d) in ds.withIndex()) {
            val end = d.pos + (DATE_TOKEN.find(masked.substring(d.pos))?.value?.length ?: continue)
            val open = end + (OF_THEM.find(masked.substring(end))?.value?.length ?: continue)
            // 「1日から20日のうち休み、9日は夜勤」の 9 日は別の話
            val rest = masked.substring(open).takeWhile { c -> c !in STOPS || c == '、' }.let { r -> r.substringBefore('、').takeIf { x -> wish && shiftWords.any { it in x } } ?: r }
            var m = k; val listed = arrayListOf(d.value)
            while (m > 0) {
                val link = linkOf(ds[m - 1].pos, ds[m].pos) ?: break
                if (link in RANGE_LINK) listed.addAll(0, (ds[m - 1].value + 1 until ds[m].value).toList())
                listed.add(0, ds[--m].value)
            }
            val close = open + rest.length - 1
            if (listed.size > 1 && picks.none { ds[m].pos in it.from..it.to || it.from in ds[m].pos..end } && ds.none { it.pos in end..close && it.value in listed } && !ALL_OF.containsMatchIn(rest))
                picks += Pool(listed, if (ONE_SIDE.containsMatchIn(rest)) 1 else 0, ds[m].pos, end)
        }
    }

    /** 職員 [i] の [d] 日を、別の月の話のあとで言ったとき（どの月の日か決まらない）の、その別の月。月の決まった言い方でも言っていれば null。 */
    fun doubted(i: Int, d: Int): Int? {
        val on = nums.filter { n -> n.value == d && n.kinds and DAY != 0 && segs.firstOrNull { n.pos in it.from until it.to }?.owner?.contains(i) != false }
        val of = on.map { n -> doubts[n.pos] ?: openedSpans.firstOrNull { n.pos in it.first until it.second }?.let { doubts[it.first] } }
        return of.firstOrNull()?.takeIf { null !in of }
    }

    /** 「9日か1月10日に休み」: [d] 日が、期間の外の日と「か・または」でつながっているか。 */
    fun orOutside(d: Int): Boolean = nums.any { n -> n.value == d && n.kinds and DAY != 0 && outside.any { o -> if (o.at > n.pos) DAY_OR.matches(masked.substring(n.pos, o.at)) else o.to <= n.pos && OR_ONLY.matches(masked.substring(o.to, n.pos)) } }

    /** 日付として言った日にち（月は付けずに言ったもの）。 */
    val days: Set<Int> = nums.filter { it.kinds and DAY != 0 && it.month == null && it.value in 1..31 }.map { it.value }.toSet()
    /** 月を付けて言った日付（月 to 日、期間の中だけ）。 */
    val dates: Set<Pair<Int, Int>> = nums.filter { it.month != null && it.kinds and DAY != 0 }.map { it.month!! to it.value }.toSet()
    /** 日付とも読める数 [d] を言った節（「、」「。」で切ったところ）が、どれも [kind] の話か。 */
    fun onlyIn(d: Int, kind: (String) -> Boolean): Boolean = nums.filter { it.value == d && it.kinds and DAY != 0 }.let { ns ->
        ns.isNotEmpty() && ns.all { n -> kind(text.substring(text.lastIndexOfAny(CLAUSE_END, n.pos) + 1, text.indexOfAny(CLAUSE_END, n.pos).let { if (it < 0) text.length else it })) } }
    /** 回数・日数として言った数（「3回」「2日以上」「5連勤」）。 */
    val counts: Set<Int> = nums.filter { it.kinds and COUNT != 0 }.map { it.value }.toSet()
    /** 数える幅として言った日数（「7日の中に」「2週間に」→ 14、「毎週」→ 7）。 */
    val windows: Set<Int> = nums.filter { it.kinds and WINDOW != 0 }.map { it.value }.toSet()

    /** 「N日」が日付・回数・数える幅のどれか。言い方で決まらないときは日付と回数の両方（＝どちらの欄でも通す）。「N日目」は順番＝どれでもない。 */
    private fun dayKinds(before: String, rest: String, dated: Boolean = false): Int = when {
        rest.startsWith("目") -> 0
        rest.startsWith("間") -> if (SPAN_TAIL.containsMatchIn(rest.substring(1))) WINDOW else WINDOW or COUNT
        WINDOW_TAIL.containsMatchIn(rest) -> WINDOW
        RUN_TAIL.containsMatchIn(rest) || COUNT_TAIL.containsMatchIn(rest) -> COUNT
        dated -> DAY
        COUNT_HEAD.containsMatchIn(before) -> COUNT
        DATE_TAIL.containsMatchIn(rest) || LIST_HEAD.containsMatchIn(before) -> DAY
        else -> DAY or COUNT
    }

    private fun valueOf(tok: String): Int? = when {
        tok[0].isDigit() -> tok.takeIf { it.length <= 3 }?.toIntOrNull()
        '十' in tok -> {
            val tens = tok.substringBefore('十').let { if (it.isEmpty()) 1 else it.singleOrNull()?.let(::digit) }
            val ones = tok.substringAfter('十').let { if (it.isEmpty()) 0 else it.singleOrNull()?.let(::digit) }
            if (tens == null || ones == null) null else tens * 10 + ones
        }
        else -> tok.singleOrNull()?.let(::digit)
    }

    private class Seg(val from: Int, val to: Int, val own: Set<Int>?, val sentence: Int) { var owner: Set<Int>? = own }
    /** 並べて言った人たち（「山本さんと直美さん」。同じ姓の 2 人のどちらか、は入れない）。 */
    private val lists = HashSet<Set<Int>>()

    /** [found] のうち、前の名前と並べた人ではなく、わけ・相手として出てきた名前の始まり（[beside]）。 */
    private val besides = HashSet<Int>()
    /** 場所・病院の名前としてだけ出てきた職員（「山本クリニックの予約」「佐藤歯科の予約」の山本・佐藤）。 */
    private val placed = HashSet<Int>()
    private val found = mentions()

    /** シフトを先に書いた見出し（「休み：」「【夜勤】」「夜勤→」「夜勤希望は山本さん」「休み 山本9日」「夜勤。」）。[named]＝すぐ後ろが人の名前。 */
    private class Head(val from: Int, val to: Int, val shifts: Set<Int>, val named: Boolean)
    private val heads: List<Head> = run {
        val name = found.minOfOrNull { it.first } ?: text.length
        val day = nums.filter { it.kinds and DAY != 0 }.minOfOrNull { it.pos } ?: text.length
        val out = ArrayList<Head>(); val rests = st.shifts.indices.filter { st.shifts[it].role == com.magi.app.model.ShiftRole.Rest }.toSet()
        var p = 0; var words = 0
        while (p < text.length) {
            // 「■休み…■出勤…」の「出勤」は、前の見出しのシフトを終わらせる見出し（シフトは無い）
            // 「休暇希望」「休む日」「オフ希望」も休みの見出し
            val off = OFF_HEAD.takeIf { text[p] in "休オo" }?.find(text.substring(p))?.value
            val w = off ?: shiftWords.filter { text.startsWith(it, p) }.maxByOrNull { it.length } ?: WORK_HEAD.takeIf { out.isNotEmpty() && text[p] == '出' }?.find(text.substring(p))?.value
            if (w == null) { p++; continue }
            words++
            // 「希望休」「希望の休み」「12月の希望休」は、頭の語も見出しのうち
            var a = if (p > 0 && text[p - 1] in "おご") p - 1 else p
            HEAD_LEAD.find(text.substring(0, a))?.let { a = it.range.first }
            val b = p + w.length + (HEAD_TAIL.find(text.substring(p + w.length))?.value?.length ?: 0).let { l -> if (text.startsWith("です。", p + w.length + l)) l + 2 else l }
            val open = text.getOrNull(a - 1)?.let { it in "【[〔《" || (it in "(「『〈<" && (a == 1 || text[a - 2] in "、,。!?/" || (a - 1 in breaks && !ENDS_IN_DAY.containsMatchIn(text.substring(0, a - 1))))) } == true
            val c = text.getOrNull(b)
            fun named(q: Int) = found.any { it.first == q }
            /** 行の頭の印（「■日勤」の「■」）を飛ばした、行の始まり。 */
            fun top(p: Int) = if (p > 0 && text[p - 1] in MARKS && (p == 1 || text[p - 2] == '。')) p - 1 else p
            val to = when {
                open -> if (c != null && c in "】]〕》)」』〉>") b + (if (text.getOrNull(b + 1) == ':') 2 else 1) else null
                !(a == 0 || a in breaks || text[a - 1] in "、,。!?/・|;】]〕》■□●○◆◇▼▽▲△★☆◎※#*" || (text[a - 1] == ':' && ENDS_IN_DAY.containsMatchIn(text.substring(0, a - 1))) || found.any { text.length - afterName(it.second).length.let { l -> if (text[a - 1] == ':') l - 1 else l } == a }) -> null
                // 「休み…9、10、17 夜勤…13、20」
                text.startsWith("...", b) -> b + text.substring(b).takeWhile { it == '.' }.length
                c != null && c in ":=→⇒➡" -> (b + 1).takeIf { q -> shiftWords.none { text.startsWith(it, q) } }
                c != null && c in "はが" && named(b + 1) -> b + 1
                // 印の無い見出しは、文がシフトから始まるときだけ（「山本さん 夜勤 佐藤さん 休み」は名前が先）
                (out.isNotEmpty() || words == 1) && p < minOf(name, day) || (out.isNotEmpty() && out[0].from < minOf(name, day)) -> b.takeIf { (b in breaks && named(b)) || ((c == null || c == '。') && top(a).let { t -> (t == 0 || text[t - 1] == '。').also { if (it) a = t } }) }
                else -> null
            }
            if (to != null) {
                if (open) a--
                val q = if (text.getOrNull(to) == '。') to + 1 else to
                // 日の後ろに付けた印（「9日【休】10日【夜】」）は見出しではない
                if (named(q) || (a < day || (out.isNotEmpty() && out[0].from < day))) out += Head(a, q, if (off != null) rests else shiftsSaid(w), named(q))
            }
            p = maxOf(b, p + w.length)
        }
        out
    }

    /** 文を区切りに分け、区切りごとに誰の話かを決める（文は「。!?」、区切りは「、」と空白と 2 人目の名前の手前）。名前の無い区切りは、同じ文の前の人 → 同じ文の後ろの人（「24日は、Aさんが…」）→ 前の文の人、の順に借りる。 */
    private val segs: List<Seg> = run {
        val ms = found
        val out = ArrayList<Seg>()
        var sentence = 0; var from = 0
        var start = 0; var heading = false   // 今の文の始まりと、その文が日だけの見出し（「9日。山本さん休み。佐藤さん夜勤。」の「9日」）で始まったか
        val slashed = shiftWords.filter { '/' in it }
        // 括弧で書いた日だけの見出し（「【9日】山本さん休み、佐藤さん夜勤【10日】花子さん休み」）は、括弧の前後が文の切れ目
        //   丸括弧・かぎ括弧・山括弧（「（9日）山本さん休み、佐藤さん夜勤（10日）花子さん休み」）は文の中でも使うので、その括弧の見出しで文を書き始めたメモのときだけ
        fun headed(r: Regex) = r.findAll(text).filter { dayOnly(it.range.first, it.range.last + 1) }.toList()
        val labels = (headed(HEAD_LABEL) + headed(SOFT_LABEL).let { l -> l.takeIf { it.firstOrNull()?.range?.first == 0 }.orEmpty() }).sortedBy { it.range.first }
        val opens = labels.map { it.range.first }.toSet(); val shuts = labels.map { it.range.last }.toSet()
        // シフトの見出し（[heads]）の手前で区切る。見出しから書き始めたメモで、手前の見出しも後ろの見出しも日を言っていれば、別の文（「休み：山本9日 夜勤：佐藤15日」）
        fun dated(a: Int, b: Int) = nums.any { it.pos in a until b && it.kinds and DAY != 0 }
        val cuts = heads.withIndex().associate { (n, h) -> h.from to (n > 0 && h.named && !dated(0, heads[0].from) && dated(heads[n - 1].to, h.from) && dated(h.to, heads.getOrNull(n + 1)?.from ?: text.length)) }
        // 日ごとに見出しを並べたメモ（「9日 休み：山本、夜勤：佐藤 10日 休み：佐藤」）と、どの日も「日・シフト・名前」の順に書いたメモ（「9日：休み 山本／夜勤 佐藤 10日：休み 佐藤」）は、日ごとに別の文
        val titled = DAY_TITLE.findAll(text).map { it.range }.filter { r -> shiftWords.any { w -> text.startsWith(w, r.last + 1) && ms.any { it.first == r.last + 1 + w.length } } }.toList()
        val blocks = heads.map { h -> DAY_LEAD.find(text.substring(0, h.from))?.range?.first }.let { l -> if (l.firstOrNull() == null) emptySet() else l.drop(1).filterNotNull().toSet() } +
            titled.map { it.first }.takeIf { l -> l.isNotEmpty() && (l[0] == 0 || text[l[0] - 1] in "。!?") && nums.all { n -> n.kinds and DAY == 0 || titled.any { n.pos in it } } }.orEmpty().drop(1)
        // 「9日は佐藤さんが休みで10日は山本さんが休み」: 日とシフトを言い切った「で」「だけど」の後ろの日は、読点が無くても次の話
        //   （「直美さんは15日休み、山本さんは夜勤で16日に」の夜勤は、15 日の話ではない＝区切らない）
        // 句読点の無い声の入力（「5日は直美さんが休み6日は山本さんが夜勤」「5日の夜勤は山本さんで6日の夜勤は直美さん」）: 名前・日・シフトを言い切った後ろに、次の日と次の名前（シフト）が続く所
        fun turned(a: Int, p: Int): Boolean {
            if (p <= a || !NEXT_DATE.containsMatchIn(text.substring(p))) return false
            val tail = TURN_TAIL.find(text.substring(a, p))?.value?.length
            val fresh = ms.any { it.first in a until p } && ms.any { it.first >= p } && ONE_DAY.find(text.substring(p))?.let { m ->
                val to = p + m.value.length; ms.any { it.first == to } || shiftWords.any { text.startsWith(it, to + (if (text.startsWith("の", to)) 1 else 0)) } } == true
            if (fresh && tail != null && ms.any { m -> m.first in a until p && text.length - afterName(m.second).length == p - tail && nums.any { it.pos in a until m.first && it.kinds and DAY != 0 } &&
                    shiftWords.any { w -> text.indexOf(w, a).let { it >= 0 && it + w.length <= m.first } } }) return true
            val q = p - (tail ?: if (fresh) 0 else return false)
            val w = shiftWords.filter { text.startsWith(it, q - it.length) }.maxOfOrNull { it.length } ?: return false
            val d = nums.filter { it.kinds and DAY != 0 && it.pos in a until q - w }.maxOfOrNull { it.pos } ?: return false
            return shiftWords.none { it in text.substring(d, q - w) }
        }
        fun shiftBefore(p: Int) = shiftWords.any { w -> text.indexOf(w).let { it >= 0 && it + w.length <= p } }
        // 名前だけの文を話の後ろに書くメモ（「16日休み。山本さん。17日休み。佐藤さん。」）: 最初の名前が、日とシフトを言った話の後ろの、名前だけの文。そのときは名前だけの文を前の話と同じ文として読む
        //   （日だけの前置きの後ろの名前は、後ろの話の見出し: 「12/20提出。山本さん。16日夜勤。17日休み。佐藤さん。18日休み。」）
        fun alone(m: Triple<Int, Int, Set<Int>>) = (m.first == 0 || text[m.first - 1] in "。!?") && afterName(m.second).let { it.isEmpty() || it[0] in "。!?" }
        val signed = ms.firstOrNull()?.let { m -> alone(m) && nums.any { it.pos < m.first && it.kinds and DAY != 0 } && shiftBefore(m.first) } == true
        // 日だけの文を話の後ろに書くメモ（「山本さん夜勤。直美さん休み。16日。花子さん有給。17日。」）: 最初の日が、名前とシフトを言った話の後ろの、日だけの文。そのときの日だけの文は見出しではない＝後ろの文をつなげない
        val trailing = nums.filter { it.kinds and DAY != 0 }.minOfOrNull { it.pos }?.let { d -> ms.any { it.first < d } && shiftBefore(d) &&
            dayOnly(text.lastIndexOfAny(SENTENCE_END, d) + 1, text.indexOfAny(SENTENCE_END, d).let { if (it < 0) text.length else it }) } == true
        // [a] から始まる文が、日だけの見出しの話の続きか: 日を言わず、名前かシフトを言う文（その手前の、どれも言わない文も）。名前もシフトも無い終わりの一言（「やっぱり全部取り消しで」）は続きではない＝別の文（[afterword]）
        fun joins(a: Int): Boolean {
            var b = a
            while (b < text.length && b !in opens) {
                val q = (b until text.length).firstOrNull { text[it] in "。!?" || (it > b && it in opens) } ?: text.length
                if (nums.any { it.pos in b until q && it.kinds and DAY != 0 }) return false
                if (ms.any { it.first in b until q } || shiftWords.any { w -> text.indexOf(w, b).let { it >= 0 && it + w.length <= q } }) return true
                b = if (q < text.length && q !in opens) q + 1 else q
            }
            return false
        }
        // 日を主題にした文（「9日：山本さんは日勤。」「9日は山本さんが休み。」）の後ろの、日を言わずに名前とシフトを言う文（「直美さんは夜勤」）は、その日の話
        fun carries(a: Int, b: Int): Boolean {
            val d = DAY_TOPIC.find(text.substring(a, b))?.value?.length ?: return false
            val q = text.indexOfAny(SENTENCE_END, b + 1).let { if (it < 0) text.length else it }
            return nums.none { it.kinds and DAY != 0 && it.pos in a + d until q } && ms.any { it.first in a until b } && ms.any { it.first == b + 1 } && shiftWords.any { w -> text.indexOf(w, b + 1).let { it >= 0 && it + w.length <= q } }
        }
        fun close(to: Int) {
            if (to <= from) return
            val inside = ms.filter { it.first in from until to }
            // 名前の手前で前の話を言い切っていれば（「(山本さんは8日、)9日は夜勤で佐藤さんは10日は休み」「9日休【佐藤さん】10日夜勤」）、名前の手前で分ける
            //   「佐藤さんが9日から11日休みなので山本さんが代わりに夜勤」の「11日休みなので」（範囲は日ごとに開いてある）は、同じ文の前の人の話
            fun hung(m: Triple<Int, Int, Set<Int>>) = out.lastOrNull { it.own != null }?.let { p -> p.sentence == sentence && p.own != m.third } == true
            inside.firstOrNull()?.let { m -> if (told(from, m.first) && (nums.any { it.pos in m.second until to && it.kinds and DAY != 0 } || ((BUT.containsMatchIn(text.substring(from, m.first)) || hung(m)) && shiftWords.any { w -> text.indexOf(w, m.second).let { it >= 0 && it + w.length <= to } }))) { out += Seg(from, m.first, null, sentence); from = m.first } }
            if (inside.size <= 1) out += Seg(from, to, inside.firstOrNull()?.third, sentence)
            else inside.forEachIndexed { n, m -> out += Seg(if (n == 0) from else m.first, inside.getOrNull(n + 1)?.first ?: to, m.third, sentence) }
        }
        for (p in text.indices) {
            if (ms.any { p > it.first && p < it.second }) continue   // 名前の中（「佐藤 直美」「佐藤さん、山本さん」）では切らない
            if (p in breaks || turned(start, p)) { close(p); from = p }
            if (p in opens && p > start) { close(p); from = p; sentence++; start = p; heading = false }
            if (p in blocks && p > start) { close(p); from = p; sentence++; start = p; heading = false }
            cuts[p]?.let { apart -> if (p > start) { close(p); from = p; if (apart) { sentence++; start = p; heading = false } } }
            val c = text[p]
            if (c in "。!?" || (p in shuts && text.getOrNull(p + 1)?.let { it in "。!?" } != true)) {
                val end = if (c in "。!?") p else p + 1
                close(end); from = p + 1
                if (!heading) heading = !trailing && dayOnly(start, end)
                // 日だけの見出しの後ろの、日を言わない文は、その見出しの日の話＝同じ文として読む
                if (!(heading && joins(p + 1)) && !carries(start, end) && !(signed && ms.any { it.first == p + 1 && alone(it) })) { sentence++; start = p + 1; heading = false }
            } else if (c in "、," || (c in "・→⇒➡;|" && ms.any { it.first == p + 1 }) ||
                // 日付の中でない「/」（「9日:山本さん休み/10日:佐藤さん休み」）と、名前の手前の「・」（「山本 9日休み・佐藤 10日休み」）
                (c == '/' && !(text.getOrNull(p - 1)?.isDigit() == true && text.getOrNull(p + 1)?.isDigit() == true) && slashed.none { w -> w.indices.any { o -> w[o] == '/' && text.startsWith(w, p - o) } })) {
                close(p); from = p + 1
                if (c == '/' && text.getOrNull(p - 1).let { it != null && it != '日' && !it.isDigit() } && nums.any { it.kinds and DAY != 0 && it.pos in start until p } && nums.any { it.kinds and DAY != 0 && it.pos == p + 1 }) { sentence++; start = p + 1; heading = false }
            }
        }
        close(text.length)
        val dated = out.filter { o -> nums.any { it.pos in o.from until o.to && it.kinds and DAY != 0 } }.map { it.sentence }.toSet()
        // 話の頭の、読点で切れた日の並び（「山本さんは有給、26、27日は佐藤さんが休み」の 26）は、その並びを受けて名前を言った人の日（前の区切りが日で終わっていれば、前の人の並びの続き）
        fun item(n: Int, m: Int) = out.getOrNull(m)?.let { it.sentence == out[n].sentence && it.own == null && dayOnly(it.from, it.to) } == true
        fun taker(n: Int): Set<Int>? {
            if (!item(n, n)) return null
            var a = n; while (item(n, a - 1)) a--
            var b = n; while (item(n, b)) b++
            if (out.getOrNull(a - 1)?.let { it.sentence == out[n].sentence && ENDS_IN_DAY.containsMatchIn(text.substring(it.from, it.to)) } != false) return null
            return out.getOrNull(b)?.takeIf { s -> s.sentence == out[n].sentence && nums.any { it.pos == s.from && it.kinds and DAY != 0 } }?.own
        }
        // 日を先に書くメモ（「9日 山本さん 夜勤、10日 佐藤さん 休み」）の、名前のすぐ前（空白だけを挟む）の日は、その名前の人の日
        fun ahead(n: Int): Set<Int>? {
            if (!item(n, n)) return null
            var b = n; while (item(n, b)) b++
            while (out.getOrNull(b)?.let { s -> s.sentence == out[n].sentence && s.own == null && heads.any { it.from == s.from && it.to >= s.to } } == true) b++
            val next = out.getOrNull(b)?.takeIf { s -> s.sentence == out[n].sentence && ms.any { it.first == s.from } && text.substring(out[b - 1].to, s.from).all { it in ":→⇒➡" } } ?: return null
            val head = out.first { it.sentence == out[n].sentence }.from
            return next.own.takeIf { nums.any { it.kinds and DAY != 0 && it.pos in head until ms.first { m -> m.first >= head }.first } }
        }
        // 見出しだけの区切り（「夜勤：」）は、後ろの名前の人の話
        //   1 行に見出しだけを書いたメモ（「【夜勤希望】。山本10日。」）は、次の見出しまでの最初の人（前の見出しの人の話にしない）
        fun titling(n: Int): Set<Int>? {
            val h = heads.firstOrNull { it.from == out[n].from && it.to >= out[n].to } ?: return null
            val rest = out.drop(n + 1)
            rest.firstOrNull { it.sentence == out[n].sentence && it.own != null }?.let { return if (h.named) it.own else null }
            return rest.takeWhile { s -> heads.none { it.from == s.from } }.firstOrNull { it.own != null }?.own
        }
        // 「山本さんか佐藤さんが9日夜勤、10日は2人とも休み」: 「2人とも」は、手前で名前を言った人みんな
        fun both(n: Int): Set<Int>? = if (!BOTH_OF.containsMatchIn(text.substring(out[n].from, out[n].to))) null else
            found.filter { it.first < out[n].from }.flatMap { it.third }.toSet().takeIf { it.size > 1 && ALL_PEOPLE.find(text.substring(out[n].from, out[n].to))?.groupValues?.get(1)?.firstOrNull()?.let { c -> digit(c) ?: c.digitToIntOrNull() }.let { k -> k == null || k == it.size } }
        for ((n, s) in out.withIndex()) if (s.own == null) s.owner = both(n) ?: taker(n) ?: ahead(n) ?: titling(n)
            ?: out.subList(0, n).lastOrNull { it.sentence == s.sentence && it.own != null }?.own
                ?: out.drop(n + 1).firstOrNull { it.sentence == s.sentence && it.own != null }?.own
                // 日だけの文を最後に書いた形（「山本さん夜勤。直美さん休み。16日。」）は、日を言っていない前の文の人みんなの日
                ?: out.subList(0, n).takeIf { dayOnly(s.from, s.to) }?.filter { it.sentence != s.sentence }?.takeLastWhile { it.sentence !in dated }?.mapNotNull { it.own }?.flatten()?.toSet()?.takeIf { it.isNotEmpty() }
                ?: out.subList(0, n).lastOrNull { it.own != null }?.own
        out
    }

    /** [a] から [b] の手前までが、日とシフトを言い切った話か（「9日は夜勤で」「9日休み」。「9日の夜勤は」「9日夜勤の」は後ろの名前に掛かる）。 */
    private fun told(a: Int, b: Int): Boolean {
        val day = nums.firstOrNull { it.pos in a until b && it.kinds and DAY != 0 }?.pos ?: return false
        val end = shiftWords.mapNotNull { w -> text.lastIndexOf(w, b - w.length).takeIf { it > day }?.plus(w.length) }.maxOrNull() ?: return false
        return end <= b && TOLD_TAIL.matches(text.substring(end, b))
    }

    /** 人たち [who] のうち [n] 人の話（「山本さんか花子さん」「3 人のうち2人」）。 */
    class People(val who: Set<Int>, val n: Int, val from: Int)
    /** 「か・または」でつないだ人たち（「山本さんか花子さん」「山本さんと花子さんのどちらか」）の、[text] の中の範囲と、その人たち。 */
    private val orStaff: List<Triple<Int, Int, People>> = run {
        val out = ArrayList<Triple<Int, Int, People>>()
        var m = 0
        while (m < found.size) {
            var e = m
            while (e + 1 < found.size && OR_GAP.matches(text.substring(found[e].second, found[e + 1].first))) e++
            val who = (m..e).flatMap { found[it].third }.toSet()
            val some = if (e == m && found[m].third in lists) ONE_OF_THEM.find(text.substring(found[m].second)) else null
            // 「山本さんか花子さんか直美さんのうち2人」は、つないだ人から選ぶ人数
            val of = some ?: if (e > m) ONE_OF_THEM.find(text.substring(found[e].second)) else null
            val n = of?.groupValues?.drop(1)?.lastOrNull { it.length == 1 && numeral(it[0]) }?.get(0)?.let { digit(it) ?: it.digitToIntOrNull() } ?: 1
            if (who.size > n && (e > m || some != null)) out += Triple(found[m].first, found[e].second, People(who, n, found[m].first))
            m = e + 1
        }
        out
    }

    /** 名前が出てくるだけの人（「佐藤さんの代わりに夜勤」「佐藤病院へ」）: どの名前も、主語の印（は・が・も・：・、）にも日・シフト・「希望」にも直に付いていない。主語の人が 1 人もいない文では決めない（空）。主語の人と「か」でつないだ人も主語。 */
    val passing: Set<Int> = found.filter { m -> m.first !in besides && !GREETED.containsMatchIn(afterName(m.second)) && (m.first in takers || subject(m) ||
        ((m.first == 0 || text[m.first - 1] in STOPS) && afterName(m.second).let { WRITER.containsMatchIn(it) && !relays(m, text.length - it.length, it) }) ||
        (sent(m) && !handed(m) && text.substring(0, m.first).let { b -> DAY_BEFORE.containsMatchIn(b) || REST_HEAD.containsMatchIn(b) || endsWithShift((if (b.isNotEmpty() && b.last() in "はをにがも→⇒➡:") b.dropLast(1) else b).removeSuffix("希望")) }) || listedOn(m)) }.flatMap { it.third }.plus(callers()).toSet().ifEmpty { found.filter { CALLED.containsMatchIn(afterName(it.second)) }.takeIf { it.isNotEmpty() }.orEmpty().let { by -> if (by.isEmpty()) by else by + found.filter { WITH.containsMatchIn(afterName(it.second)) } }.flatMap { it.third }.toSet() }.let { subjects ->
        val all = found.flatMap { it.third }.toSet()
        (if (subjects.isEmpty()) emptySet() else all - subjects - orStaff.filter { o -> o.third.who.any { it in subjects } }.flatMap { it.third.who }.toSet()) + (replaced - all) + placed
    }

    /** 連絡をくれた人のうち、自分の日とシフトを言い切った人（「佐藤さんから電話があり、9日休みたいとのことです。山本さんは11日夜勤で」の佐藤）と、その人が「と」で言った人。「山本さんから電話があり、佐藤さんは9日休み」「佐藤さんは山本さんから電話があり9日は日勤」の山本は違う。 */
    private fun callers(): List<Int> = found.filter { m -> CALLED.containsMatchIn(afterName(m.second)) && found.none { o -> o.second <= m.first && '。' !in text.substring(o.second, m.first) && !WITH.containsMatchIn(afterName(o.second)) && !spoken(o.second, m.first) } }.flatMap { m ->
        val next = found.firstOrNull { it.first > m.first && !WITH.containsMatchIn(afterName(it.second)) }
        val to = if (next == null) text.length else if (text[next.first - 1] in STOPS && TOPIC.containsMatchIn(afterName(next.second))) next.first else text.lastIndexOf('。', next.first)
        if (to <= m.second || !spoken(m.second, to)) emptyList()
        else m.third + found.filter { it.first in m.second until to }.flatMap { it.third }
    }

    /** [a] から [b] までに、日とシフトの両方を言ったか。 */
    private fun spoken(a: Int, b: Int) = nums.any { it.pos in a until b && it.kinds and DAY != 0 } && shiftsSaid(text.substring(a, b)).isNotEmpty()

    /** [m] より前に、その話の主が文頭にいるか（「佐藤さんは9日の夜勤を山本さんに代わってもらう」「直美です。16日の日勤を花子さんにお願いしたので」の山本・花子）。 */
    private fun handed(m: Triple<Int, Int, Set<Int>>) = found.any { o -> o.second < m.first && (o.first == 0 || text[o.first - 1] == '。') && HOLDER.containsMatchIn(afterName(o.second)) && ('。' !in text.substring(o.second, m.first) || (WRITER.containsMatchIn(afterName(o.second)) && EXPLAINED.containsMatchIn(afterName(m.second)))) }

    /** 名前 [m] の後ろが、その人に頼む言い切りか（[NAME_SAID]）。「に入ってもらう」は、同じ文の手前でシフトを言ったか、すぐ前の文も同じ頼み方のときだけ（「9日は直美さんに入ってもらうので、山本さんは休み」の直美は、代わりに出る人）。 */
    private fun sent(m: Triple<Int, Int, Set<Int>>): Boolean = afterName(m.second).let { r -> NAME_SAID.containsMatchIn(r) ||
        (SENT_IN.containsMatchIn(r) && text.lastIndexOfAny(SENTENCE_END, m.first - 1).let { e -> shiftsSaid(text.substring(e + 1, m.first)).isNotEmpty() ||
            e > 0 && found.any { o -> o.second <= e && o.first > text.lastIndexOfAny(SENTENCE_END, e - 1) && sent(o) } }) }

    /** 「夜勤は山本さんにお願いします」と、シフト [k] を頼む先として職員 [i] を言ったか。「11日の夜勤は山本さんに」は 11 日だけ。 */
    fun given(i: Int, dom: Int, k: Int): Boolean = namesIn(text, emptySet()).let { ms -> ms.any { m -> m.third == setOf(i) && sent(m) && text.substring(0, m.first).let { b -> b.isNotEmpty() && b.last() in "はをも" && tailWord(b.dropLast(1))?.let { k in shiftsSaid(it) } == true } &&
        maxOf(text.lastIndexOf('。', m.first), ms.lastOrNull { it.second <= m.first }?.second ?: -1).let { a -> nums.filter { it.kinds and DAY != 0 && it.pos in a until m.first } }.let { ds -> ds.isEmpty() || ds.any { it.value == dom } } } }

    /** 「佐藤さんは9日の夜勤を山本さんに代わってもらいます」: 職員 [i] の [dom] 日の [k] は、別の人に渡した話か。 */
    fun handedOver(i: Int, dom: Int, k: Int): Boolean = namesIn(text, emptySet()).let { ms -> ms.any { o -> val signed = WRITER.containsMatchIn(afterName(o.second)); o.third == setOf(i) && (signed || GIVER.containsMatchIn(afterName(o.second))) && ms.any { m ->
        m.first > o.second && m.third.size == 1 && i !in m.third && given(m.third.first(), dom, k) && text.substring(o.second, m.first).let { b -> '。' !in (if (signed) b.substringAfter('。') else b) } && nums.filter { it.kinds and DAY != 0 && it.pos in o.second until m.first }.let { ds -> ds.isNotEmpty() && ds.all { it.value == dom } } } } }

    /** 「山本さんは水曜は夜勤。9日だけは佐藤さんで」「9日から11日の夜勤は山本さん、ただし10日は佐藤さん」: 曜日・範囲から開いた職員 [i] の [dom] 日の [k] を、後ろで「だけ」「ただし」と別の人の日にしたか。 */
    //   名前から言った形（「花子さんは9日だけ休み」）は、その人の話を足しただけ
    fun takenOver(i: Int, dom: Int, k: Int): Boolean = found.any { m -> i !in m.third && afterName(m.second).let { a -> !a.startsWith("も") && shiftsSaid(a.substringBefore('。').substringBefore('、')).let { it.isEmpty() || k in it } } && ONLY_ON.find(text.substring(0, m.first))?.let { d -> d.groupValues.drop(1).first { it.isNotEmpty() }.toInt() == dom &&
        dayUnits.any { v -> v.from < d.range.first && dom in v.opened && (v.shifts.isEmpty() || k in v.shifts) && v.owner?.contains(i) != false } } == true }

    /** 日付に添えた曜日が暦と合わない日にち → 文の曜日（1＝月。「15日(月)」の 15 日が火曜）。合う曜日でも言っていれば数えない。記号が曜日の 1 字のシフト（「9日(日)」の日＝日勤）は違う。 */
    val misdated: Map<Int, Int> by lazy {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return@lazy emptyMap()
        val days = (0 until st.dayCount).map { start.plusDays(it.toLong()) }
        val said = DATED_DOW.findAll(text).mapNotNull { m ->
            val w = m.groupValues.drop(3).first { it.isNotEmpty() }; val d = m.groupValues[2].toInt(); val month = m.groupValues[1].toIntOrNull()
            val on = days.filter { it.dayOfMonth == d && (month == null || it.monthValue == month) }
            if (on.isEmpty() || (m.groupValues[3].isNotEmpty() && st.shifts.any { plain(it.kigou) == w || plain(it.name) == w })) null else Triple(d, "月火水木金土日".indexOf(w) + 1, on.any { it.dayOfWeek.value == "月火水木金土日".indexOf(w) + 1 })
        }.toList()
        said.filter { (d, _, fits) -> !fits && said.none { it.first == d && it.third } }.associate { it.first to it.second }
    }

    /** 日ごとに名前を並べた終わり（「9日山本、10日直美、11日花子で休み希望です」の花子）か。1 人だけの「12日は（地名と同じ名前）で法事」は違う。 */
    private fun listedOn(m: Triple<Int, Int, Set<Int>>): Boolean {
        fun dated(o: Triple<Int, Int, Set<Int>>) = DAY_BEFORE.containsMatchIn(text.substring(0, o.first))
        return dated(m) && afterName(m.second).let { it.startsWith("で") && startsWithShift(it.drop(1).trimStart('お', 'ご')) } && found.any { it.first != m.first && dated(it) }
    }

    /** [a] から [b] の手前までが、日だけ（「9日」「12/9(火)」「9日・10日」）か。 */
    private fun dayOnly(a: Int, b: Int) = nums.any { it.pos in a until b && it.kinds and DAY != 0 } && DAY_HEAD.matches(text.substring(a, b))

    /** 名前の終わり [p] の後ろ（敬称は飛ばす）。 */
    private fun afterName(p: Int): String = text.substring(p).let { r -> HONORIFIC.find(r)?.let { r.substring(it.range.last + 1) } ?: r }

    /** 名前 [m] のすぐ後ろ（敬称は飛ばす）が、主語の印か、空白か、日・シフト（「の・に・を」を挟んでもよい）か、文の終わりか。わけを挟んで日とシフトを言い切った区切り（「山本さん歯医者で9日休み」）の、最初の名前も。 */
    private fun subject(m: Triple<Int, Int, Set<Int>>): Boolean {
        val rest = afterName(m.second); val p = text.length - rest.length
        if (relays(m, p, rest)) return false
        if (rest.isEmpty() || rest[0] in "。!?/" || SUBJECT_MARK.containsMatchIn(rest) || SUBJECT_NOUN.containsMatchIn(rest) || nums.any { it.pos == p && it.kinds and DAY != 0 } ||
            rest.trimStart('の', 'に', 'を').let { r -> rest.length - r.length <= 1 && shiftWords.any { r.startsWith(it) } }) return true
        // 「山本「9日、11日は休みがいいです」」は、その人の言葉
        if (rest[0] in "「『" && rest.indexOfAny(charArrayOf('」', '』')).let { e -> nums.any { it.kinds and DAY != 0 && it.pos in p until p + (if (e < 0) rest.length else e) } }) return true
        if (MENTIONED.find(rest)?.let { p !in breaks || it.value[0] !in "宅家方出病市駅県港行" } == true || (p == m.second && rest[0] == 'で')) return false
        if (p in breaks) return true
        if (p == m.second) return false
        val a = text.lastIndexOfAny(STOPS, m.first - 1) + 1
        val b = minOf((p until text.length).firstOrNull { q -> text[q] in STOPS && openedSpans.none { q >= it.first && q < it.second } } ?: text.length, found.firstOrNull { it.first >= p }?.first ?: text.length)
        return found.none { it.first in a until m.first } && nums.any { it.pos in a until b && it.kinds and DAY != 0 } && shiftsSaid(text.substring(p, b)).isNotEmpty()
    }

    /** 名前 [m]（後ろの始まり [p]、その後ろ [rest]）が、ほかの人の話を伝えた人か（「直美さんから、山本さんが9日休みたいと聞きました」「山本さんが、直美さんは9日休みだと言っていました」）。 */
    private fun relays(m: Triple<Int, Int, Set<Int>>, p: Int, rest: String): Boolean {
        val next = found.firstOrNull { it.first >= p }?.takeIf { it.third != m.third } ?: return false
        val gap = text.substring(p, next.first)
        return (RELAY_FROM.matches(gap) || (RELAY_SAID.matches(gap) && HEARD.containsMatchIn(rest.substringBefore('。')))) && OWN_TALK.containsMatchIn(afterName(next.second))
    }

    /** 2 組以上の人（または人の並び）を言った文か。そのときだけ「誰の話か」で照らす（1 人の文は全体がその人の話）。 */
    val manyPeople: Boolean = segs.mapNotNull { it.own }.distinct().size >= 2

    /** 名前の出てくる所（始まり・終わり・その人たち）。名前の 2 文字の連なりを拾い（[AiInput.Heard.near] と同じ見方）、重なりは長く合うほうの人（同じ長さなら両方）。敬称と「と・、」だけを挟んで並ぶ名前は 1 組にする。 */
    private fun mentions(): List<Triple<Int, Int, Set<Int>>> {
        val all = namesIn(text, skip)
        // 名前が場所の言い方だけの文は、決めない（人の名前かもしれない）
        val places = all.filter { m -> m.second !in breaks && PLACE.containsMatchIn(text.substring(m.second)) }.takeIf { it.size < all.size }.orEmpty()
        val found = all - places.toSet()
        placed += places.flatMap { it.third }.toSet() - found.flatMap { it.third }.toSet()
        /** [at] 番目から「と」でつないだ名前の、最後の名前の後ろの言葉。 */
        fun after(at: Int): String { var e = at; while (e + 1 < found.size && STRONG_GAP.matches(text.substring(found[e].second, found[e + 1].first))) e++; return afterName(found[e].second) }
        /** [p] より前の文で、文頭の人が名乗っているか（「山本です。」）。 */
        fun written(p: Int) = found.any { w -> w.second < p && (w.first == 0 || text[w.first - 1] in STOPS) && WRITER.containsMatchIn(afterName(w.second)) && text.indexOfAny(STOPS, w.second) in 0 until p }
        val out = ArrayList<Triple<Int, Int, Set<Int>>>()
        val single = ArrayList<Boolean>()   // その組が、1 人に決まる名前だけの並びか
        for ((at, m) in found.withIndex()) {
            val last = out.lastOrNull()
            val gap = if (last == null) "" else text.substring(last.second, m.first)
            // 「24日は佐藤さん、山本さんは25日休み」: 読点の前後にそれぞれ日があれば、並べた 2 人ではなく 2 つの話。
            // 後ろの日は、名前のすぐ後ろ（言い切ったシフト・次の名前・句読点の手前）だけ（「佐藤さん、山本さんが休みで10日は花子さん」の 10 日は 2 人の日ではない。
            // 「山本さんは休みを25日に」はシフトを先に言っただけ＝ 25 日は山本の日）
            fun dayIn(a: Int, b: Int) = nums.any { it.pos in a until b && it.kinds and DAY != 0 }
            val stop = (shiftWords.map { w -> text.indexOf(w, m.second).takeIf { it >= 0 && closes(it + w.length) } ?: -1 } + text.indexOfAny(STOPS, m.second) + (found.getOrNull(at + 1)?.first ?: -1))
                .filter { it >= 0 }.minOrNull() ?: text.length
            val twoTalks = last != null && gap.any { it == '、' || it == ',' } && dayIn(text.lastIndexOfAny(STOPS, last.first - 1) + 1, last.first) && dayIn(m.second, stop)
            // 「山本さん、佐藤さんの結婚式に出るので9日休み」: 読点・空白だけで並んだ後ろの名前が、わけや相手の話なら、並べた 2 人ではない
            val apart = last != null && WEAK_GAP.matches(gap) && after(at).let { r -> if (beside(r, '・' in gap)) besides.add(m.first) else FROM_WORDS.any { r.startsWith(it) } }
            if (!apart && written(m.first) && beside(after(at), dotted = false)) besides.add(m.first)
            // 「山本さんも佐藤さんも」も並べた 2 人
            if (last != null && (LIST_GAP.matches(gap) || (BOTH_GAP.matches(gap) && afterName(m.second).startsWith("も"))) && !twoTalks && !apart) {
                out[out.size - 1] = Triple(last.first, m.second, last.third + m.third)
                // 「佐藤勇輝」のように間に何も無い 2 つの名前は、並べた 2 人ではない（1 人の名前の言い違い）
                single[single.size - 1] = single.last() && m.third.size == 1 && (gap.isNotEmpty() || m.first in breaks)
            } else { out += m; single += m.third.size == 1 }
        }
        out.forEachIndexed { n, m -> if (single[n] && m.third.size >= 2) lists += m.third }
        return out
    }

    /** [t] の中の名前（始まり・終わり・その人たち）。[skip] の人は拾わない。 */
    private fun namesIn(t: String, skip: Set<Int>): List<Triple<Int, Int, Set<Int>>> {
        val runs = ArrayList<Triple<Int, Int, Int>>()
        st.staff.forEachIndexed { i, s ->
            val name = AiInput.fold(s.name)
            var p = 0
            while (name.length >= 2 && p <= t.length - 2) {
                if (!name.contains(t.substring(p, p + 2))) { p++; continue }
                var q = p + 1
                while (q <= t.length - 2 && name.contains(t.substring(q, q + 2))) q++
                runs += Triple(p, q + 1, i); p = q + 1
            }
        }
        val out = ArrayList<Triple<Int, Int, Set<Int>>>()
        var group = ArrayList<Triple<Int, Int, Int>>()
        fun flush() {
            if (group.isEmpty()) return
            val len = group.maxOf { it.second - it.first }
            val best = group.filter { it.second - it.first == len }
            val who = best.map { it.third }.toSet() - skip
            if (who.isNotEmpty()) out += Triple(best.minOf { it.first }, best.maxOf { it.second }, who)
            group = ArrayList()
        }
        for (r in runs.sortedBy { it.first }) {
            if (group.isNotEmpty() && r.first >= group.maxOf { it.second }) flush()
            group += r
        }
        flush()
        return out
    }

    /** 名前の後ろの言葉 [r] が、その人の話ではなく、わけ・相手として名前を出した形か（「の結婚式に」「と旅行に」「には伝えました」「が休みなので」。「の9日の休み」「の希望」は違う）。 */
    private fun beside(r: String, dotted: Boolean): Boolean = if (!r.startsWith("の")) BESIDE.containsMatchIn(r) && !(r.startsWith("には") && startsWithShift(LEADING_DAYS.replace(r.drop(2), ""))) || companion(r, dotted) else
        r.drop(1).trimStart('お', 'ご').let { t -> !OWN_NOUN.containsMatchIn(t) && shiftWords.none { t.startsWith(it) } }

    /** [r] が、わけの中の相手か: 「を空港に迎えに行くので」「への引き継ぎがあるので」「と9日に会うので」と、本人とは別の日・別のシフトを言うわけ（「は9日お休みなので日勤で」「も休みなので9日は夜勤で」）。 */
    //   「山本さん・佐藤さんは8日が夜勤なので9日は休み」（[dotted]＝「・」で並べた）・「は8日が夜勤なので9日は休み」（別の日の別のシフト＝夜勤の次の日は休み）は、並べた 2 人のわけ
    private fun companion(r: String, dotted: Boolean): Boolean {
        COMPANION.find(r)?.let { if (shiftsSaid(it.value).isEmpty()) return true }
        val m = THEIR_SHIFT.find(r)?.takeUnless { dotted } ?: return false
        val why = m.groupValues[1]; val rest = m.groupValues[2].substringBefore('。')
        if (!endsWithShift(why)) return false
        val own = numbersIn(why); val dated = own.isNotEmpty() || OTHER_DAY.containsMatchIn(why); val later = (numbersIn(rest) - own).isNotEmpty()
        return if ((shiftsSaid(rest) - shiftsSaid(why)).isNotEmpty()) !(dated && later) else shiftsSaid(rest).isNotEmpty() && dated && later
    }
    private fun numbersIn(t: String): Set<String> = Regex("\\d{1,2}(?=日)").findAll(t).map { it.value }.toSet()

    /** [p] がシフトの語のすぐ後ろで、そこで言い切っているか（「休みで」「夜勤だ」「休みなので」）。 */
    private fun closes(p: Int) = p < text.length && text[p] in "でだな"

    private fun daysIn(s: Seg): Set<Int> = nums.filter { it.pos in s.from until s.to && it.kinds and DAY != 0 }.map { it.value }.toSet()
    private fun countsIn(s: Seg): Set<Int> = nums.filter { it.pos in s.from until s.to && it.kinds and COUNT != 0 }.map { it.value }.toSet()
    private fun windowsIn(s: Seg): Set<Int> = nums.filter { it.pos in s.from until s.to && it.kinds and WINDOW != 0 }.map { it.value }.toSet()
    private fun shiftsIn(s: Seg): Set<Int> = shiftsSaid(text.substring(s.from, s.to))

    /** 文の一部 [part] に出てくるシフト（記号・名前・休みと有給の言い換え）。ほかのシフトの長い名前の一部としてだけ出る名前は数えない。 */
    fun shiftsSaid(part: String): Set<Int> = shiftsOf.getOrPut(part) {
        val f = AiInput.fold(part).let { if (wish) it else it.replace(AiInput.WORK_DAYS, "＿勤務") }
        looks.withIndex().filter { (_, l) -> l.synonyms.any { it in f } || l.names.any { (w, longer) -> longer.fold(f) { t, o -> t.replace(o, "□".repeat(o.length)) }.contains(w) } }.map { it.index }.toSet()
    }


    /** 区切り [n] に無ければ同じ文の隣から借りる（[backFirst]＝前を先に。「Aさんは3日、Bさんは5日に休み」の A は後ろのシフトを借りる。[who] を渡せばその人たちの区切りからだけ）。 */
    private fun borrow(n: Int, pick: (Seg) -> Set<Int>, backFirst: Boolean, who: Set<Int>? = null): Set<Int> {
        pick(segs[n]).takeIf { it.isNotEmpty() }?.let { return it }
        fun same(m: Int) = segs[m].sentence == segs[n].sentence && (who == null || segs[m].owner == who)
        val before = (n - 1 downTo 0).takeWhile(::same).firstNotNullOfOrNull { m -> pick(segs[m]).takeIf { it.isNotEmpty() } }
        val after = (n + 1 until segs.size).takeWhile(::same).firstNotNullOfOrNull { m -> pick(segs[m]).takeIf { it.isNotEmpty() } }
        return (if (backFirst) before ?: after else after ?: before).orEmpty()
    }

    class Said(val days: Set<Int>, val shifts: Set<Int>, val counts: Set<Int>)

    /** 職員 [i] の話に出てくるもの。複数の人を言った文でない、または [i] の話が無ければ null（＝文の全体で照らす）。 */
    fun of(i: Int): Said? {
        if (!manyPeople) return null
        val mine = segs.indices.filter { segs[it].owner?.contains(i) == true }
        if (mine.isEmpty()) return null
        return Said(mine.flatMap { restDays(it).ifEmpty { (if (headed(it)) emptySet() else borrow(it, ::daysIn, backFirst = true) + listed(it)) + lead(it) + referred(it) } }.toSet(), (mine.flatMap { borrow(it, ::shiftsIn, backFirst = false) } + dayUnits.filter { it.owner?.contains(i) == true }.flatMap { u -> heads.lastOrNull { it.to <= u.from }?.shifts?.takeIf { it == u.shifts }.orEmpty() }).toSet(),
            mine.flatMap { borrow(it, ::countsIn, backFirst = false) }.toSet())
    }

    /** 日を言わない区切り [n] が前の区切りから借りる日が、読点で分かれた並びの終わりのとき、その並びの前の日（「9日から11日は直美さんが休みで山本さんが夜勤」の 9日・10日。範囲は日ごとに開いてある）。別の人の日はつながない。 */
    private fun listed(n: Int): Set<Int> {
        if (daysIn(segs[n]).isNotEmpty()) return emptySet()
        var m = (n - 1 downTo 0).takeWhile { segs[it].sentence == segs[n].sentence }.firstOrNull { daysIn(segs[it]).isNotEmpty() } ?: return emptySet()
        val last = segs[m].own; val out = LinkedHashSet<Int>()
        while (m > 0 && nums.any { it.pos == segs[m].from && it.kinds and DAY != 0 } && segs[m - 1].let { it.sentence == segs[n].sentence && (it.own == null || last == null) && shiftsIn(it).isEmpty() && ENDS_IN_DAY.containsMatchIn(text.substring(it.from, it.to)) }) out += daysIn(segs[--m])
        return out
    }

    /** 「ほかは佐藤さん」と言った区切り [n] の日: 同じ文で開いた並びのうち、日付として言い直した日を除いた残り（「水曜の夜勤は山本さんが10日、ほかは佐藤さん」の 10日のほか）。 */
    private fun restDays(n: Int): Set<Int> {
        val s = segs[n]
        if (s.own == null || daysIn(s).isNotEmpty() || !OTHERS.matches(nameless(s.from, s.to))) return emptySet()
        val span = openedSpans.lastOrNull { it.second <= s.from && text.substring(it.second, s.from).none { c -> c in "。!?" } } ?: return emptySet()
        val (listed, retold) = nums.filter { it.kinds and DAY != 0 && it.pos in span.first until s.from }.partition { it.pos < span.second }
        return if (retold.isEmpty() || !listed.map { it.value }.containsAll(retold.map { it.value })) emptySet() else (listed.map { it.value } - retold.map { it.value }.toSet()).toSet()
    }

    /** 区切り [n] が、名前だけの区切りから始まる話（「夜勤：山本さん 10日、佐藤さん 23日」の「佐藤さん」「23日」）の、最初の日の手前か。前の人の日は借りない。 */
    private fun headed(n: Int): Boolean {
        if (daysIn(segs[n]).isNotEmpty()) return false
        fun same(m: Int) = segs[m].sentence == segs[n].sentence && segs[m].owner == segs[n].owner
        val head = (n downTo 0).takeWhile(::same).firstOrNull { segs[it].own != null } ?: return false
        return daysIn(segs[head]).isEmpty() && shiftsIn(segs[head]).isEmpty() && (n until segs.size).takeWhile(::same).any { daysIn(segs[it]).isNotEmpty() }
    }

    /** 区切り [n] が、日より先にシフトを言い切っているとき（「佐藤さんが夜勤、山本さんは休みで25日は…」の山本）の、同じ文の前の区切りの日。 */
    private fun lead(n: Int): Set<Int> {
        val s = segs[n]
        val first = nums.filter { it.pos in s.from until s.to && it.kinds and DAY != 0 }.minOfOrNull { it.pos } ?: return emptySet()
        if (shiftWords.none { w -> text.indexOf(w, s.from).let { p -> p >= 0 && p + w.length <= first && closes(p + w.length) && nums.none { it.pos in s.from until p && it.kinds and DAY == 0 } } }) return emptySet()
        return (n - 1 downTo 0).takeWhile { segs[it].sentence == s.sentence }.firstNotNullOfOrNull { m -> daysIn(segs[m]).takeIf { it.isNotEmpty() } }.orEmpty()
    }

    /** 区切り [n] が日を言わずに「同じ日に」「その日は」と受けたときの、すぐ前の人の話の日（別の文でも。「佐藤さんは9日休み、10日は夜勤。山本さんも同じ日に」は 9・10）。 */
    private fun referred(n: Int): Set<Int> {
        val s = segs[n]
        if (daysIn(s).isNotEmpty()) return emptySet()
        val m = (n - 1 downTo 0).firstOrNull { daysIn(segs[it]).isNotEmpty() } ?: return emptySet()
        // 「15日は佐藤さん休み、16日は花子さん休み、山本さんは2日とも日勤」: 手前で言った日をその数だけ（誰の日でも）
        BOTH_DAYS.find(text.substring(s.from, s.to))?.let { b ->
            val want = b.groupValues[1].firstOrNull()?.let { digit(it) ?: it.digitToIntOrNull() } ?: 2
            return nums.filter { it.kinds and DAY != 0 && it.pos < s.from }.sortedByDescending { it.pos }.map { it.value }.distinct().take(want).takeIf { it.size == want }?.toSet() ?: emptySet()
        }
        fun same(k: Int) = segs[k].owner == segs[m].owner
        // 「佐藤さんも休みです」: 数を言わずに「〜さんも」と、すぐ前の人と同じシフトを言った形も、その人の日（「山本さんも一緒に夜勤に」のように別のシフトなら受けない）
        val also = s.own != null && nums.none { it.pos in s.from until s.to } && found.any { it.first in s.from until s.to && afterName(it.second).startsWith("も") } &&
            ((m downTo 0).takeWhile(::same) + (m + 1 until n).takeWhile(::same)).flatMap { shiftsIn(segs[it]) }.containsAll(shiftsIn(s))
        if (!(also || SAME_REF.containsMatchIn(text.substring(s.from, s.to)))) return emptySet()
        return (m downTo 0).takeWhile(::same).flatMap { daysIn(segs[it]) }.toSet()
    }

    /** 並べた人の組 [m] の、最後の名前の後ろが、日・シフトを言う前に別の話を挟むか（「佐藤さん、山本課長の指示で12日は日勤」）。「と」「・」で並べた組・「も」「2人とも」は違う。 */
    private fun loose(m: Triple<Int, Int, Set<Int>>): Boolean {
        val names = text.substring(m.first, m.second); val rest = afterName(m.second); val p = text.length - rest.length
        if (LISTED_FIRMLY.containsMatchIn(names)) return false
        if (shiftWords.any { text.substring(0, m.first).endsWith("${it}は") } && Regex("^[はが]").containsMatchIn(rest)) return true
        val to = (nums.filter { it.pos >= p && it.kinds and DAY != 0 }.map { it.pos - p } + shiftWords.map { rest.indexOf(it) }).filter { it >= 0 }.minOrNull() ?: rest.length
        return !BARE_LEAD.matches(rest.substring(0, to))
    }

    /** 並べた人たち [who] の中の一部の人だけを、すぐ後ろで言った日（「直美さんと山本さんの休み：24日が直美さん、25日が山本さん」の 24・25。[but]＝その人の日は除く）。 */
    private fun splitDays(who: Set<Int>, but: Int? = null): Set<Int> = found.filter { it.third.size < who.size && who.containsAll(it.third) && (but == null || but !in it.third) && !afterName(it.second).let { r -> r.startsWith("の") && beside(r, dotted = false) || r.takeWhile { c -> c !in "、。!?" }.let { c -> (ERRAND.containsMatchIn(c) || PRIVATE.containsMatchIn(c)) && shiftsSaid(c).isEmpty() } } }
        .flatMap { f -> SPLIT_DAYS.find(text.substring(0, f.first))?.let { m -> Regex("\\d{1,2}").findAll(m.value).map { it.value.toInt() }.toList() }.orEmpty() }.toSet()
    /** 区切り [n] が題で、同じ文の後ろの日を言わない区切りが、並べた人みんなを 1 人ずつ言い直すか（「24日の休みと25日の夜勤で、休みが直美さん、夜勤が山本さん」）。 */
    private fun brokenDown(n: Int): Boolean { val who = segs[n].owner!!
        return segs.indices.filter { it > n && segs[it].sentence == segs[n].sentence }.filter { m -> segs[m].own.let { it != null && it.size < who.size && who.containsAll(it) } && daysIn(segs[m]).isEmpty() }.flatMap { segs[it].own!! }.toSet() == who }

    /** 並べて言った人たちの話（区切りごと）: その人たち・日・シフト。AI が 1 人ぶんだけ書いた行を、並べたほかの人にも足すのに使う。
     * 日を分ける話（「交代で」・[splitDays]・[brokenDown]）と、中の 1 人だけの話で言い直した日（「土日は山本さんと佐藤さんで、13日が山本さん」の 13日）は入れない。 */
    val together: List<Triple<Set<Int>, Set<Int>, Set<Int>>> by lazy { segs.indices.filter { n -> segs[n].owner in lists && !brokenDown(n) && !DEALT.containsMatchIn(sameTalk(n)) && found.none { it.third == segs[n].owner && loose(it) } }.map { n ->
        val who = segs[n].owner!!; val split = splitDays(who)
        fun apart(d: Int) = dayUnits.any { u -> (d in u.typed && u.owner?.let { it.isNotEmpty() && it.size < who.size && who.containsAll(it) } == true) || (d in u.days && u.title?.let { it.isEmpty() || it.containsAll(who) } == true) }
        Triple(who, borrow(n, ::daysIn, backFirst = true, who).filterNot { apart(it) || it in split }.toSet(), borrow(n, ::shiftsIn, backFirst = false, who))
    } }

    /** 区切りごとの中身: 文の番号・その文字・日付として言った日・シフト・名前のある人（無ければ null）・その人を「〜以外」と言ったか・日で終わるか（並べた日の途中）。全員・グループの話（[AiInput] の集まり）を区切りごとに見るのに使う。 */
    class Part(val sentence: Int, val text: String, val days: Set<Int>, val shifts: Set<Int>, val own: Set<Int>?, val except: Boolean, val open: Boolean)
    val parts: List<Part> get() = segs.indices.map { n -> val s = segs[n]
        Part(s.sentence, text.substring(s.from, s.to), daysIn(s), shiftsIn(s), s.own, found.any { it.first in s.from until s.to && excepts(it) }, endsInDay(n)) }

    private fun excepts(m: Triple<Int, Int, Set<Int>>) = afterName(m.second).startsWith("以外")

    /** 人の集まりを言う「〜以外」（「ベテラン以外」「山本さん以外」）のうち、[i] のシフト [k] の打ち消しではないものの文字: [i] を「以外」なしで言った区切りが [k] を言うか（「山本さん以外は出勤、山本さんは休み」）、[i] が除かれる側でないときだけ。 */
    fun apart(i: Int, k: Int): List<String> {
        val mine = found.filter { i in it.third && !excepts(it) }
        if (mine.isNotEmpty() && mine.none { m -> segs.any { s -> m.first in s.from until s.to && k in shiftsIn(s) } }) return emptyList()
        val people = found.filter { excepts(it) && (mine.isNotEmpty() || i !in it.third) }.map { text.substring(it.first, text.indexOf("以外", it.second) + 2) }
        val groups = st.groups.indices.filter { mine.isNotEmpty() || st.staff[i].groupIdx != it }.flatMap { listOf(st.groups[it].name, st.groups[it].kigou) }.map(::plain).filter { it.length >= 2 }
            .flatMap { w -> Regex(Regex.escape(w) + "(グループ|の(人|方|メンバー)(たち|達)?)?以外").findAll(text).map { it.value }.toList() }
        return (people + groups).distinct()
    }

    /** 「12日と13日」のように並べた日の組と、それが誰の話か（複数の人を言った文でなければ null＝誰にでも当てはめる）。 */
    val dayLists: List<Pair<List<Int>, Set<Int>?>> = DAY_LIST.findAll(masked).map { m ->
        fun owner(p: Int) = segs.firstOrNull { p in it.from until it.to }?.owner
        // 並びの途中で話す人が替わる（「佐藤さんは3日、5日は山本さんが休み」）なら、誰にも足さない
        // 並べた日から選ぶ日数（「9日か10日、1日だけ休み」の 1。[picks]）は、並べた日ではない
        Regex("\\d{1,2}").findAll(m.value).filter { d -> picks.none { it.to == m.range.first + d.range.first } && nums.none { it.pos == m.range.first + d.range.first && it.kinds and DAY == 0 } }.map { it.value.toInt() }.toList() to
            (if (!manyPeople) null else owner(m.range.first).takeIf { it == owner(m.range.last) } ?: emptySet())
    }.toList()

    /** 日のまとまり: [dayLists] の 1 組と、1 つだけ言った日。前後ともシフトを言った並び（「夜勤は12日と19日、土日は休み」）は最後の読点で分ける。[typed]＝利用者が打った日、[opened]＝曜日・週・範囲から開いた日、
     * [shifts]＝その話が言うシフト（空＝決まらない）、[owner]＝誰の話か、[also]＝「も」で受けた（「24日も」）、[pool]＝「のうち」で受けた、選ぶ元の並び（ほかの日を補わない）、[rest]＝後ろの言葉（次の日か文の終わりまで、人の名前を除く）、[from]＝[text] の中の始まり、
     * [title]＝内訳を後ろに言った題（「土日休み希望です。13日と14日でお願いします」の土日。ほかの日を補わない）なら、内訳の人（空＝みんな）。
     * [was]＝その日の話に出てくるが、希望ではないシフト（「9日は夜勤ですが、お休みをください」の夜勤、「9日は花子さんが休みで残りは日勤」の日勤）、[work]＝シフトを言わずに出勤の日とした（「休みは9日、出勤は10日です」の 10 日）。 */
    data class DayUnit(val days: List<Int>, val typed: Set<Int>, val opened: Set<Int>, val shifts: Set<Int>, val owner: Set<Int>?, val also: Boolean, val pool: Boolean, val rest: String, val from: Int, val title: Set<Int>? = null, val was: Set<Int> = emptySet(), val work: Boolean = false)

    val dayUnits: List<DayUnit> by lazy {
        class Tok(val from: Int, val to: Int, val day: Int, val span: Int)   // span＝開いた並びの番号（打った日付は -1）
        fun spanAt(p: Int) = openedSpans.indexOfFirst { p >= it.first && p < it.second }
        // 日の終わり。「15日勤」（シフト「日勤」）の「日」はシフトの字
        fun ends(p: Int) = if (!masked.startsWith("日", p) || shiftWords.any { it.length > 1 && it[0] == '日' && text.startsWith(it, p) && !text.startsWith(it + "務", p) }) p else p + 1
        val listed = DAY_LIST.findAll(masked).toList()
        val groups = ArrayList<List<Tok>>()
        for (m in listed) groups += Regex("\\d{1,2}日?").findAll(m.value).map { t ->
            val from = m.range.first + t.range.first
            t.value.removeSuffix("日").let { Tok(from, ends(from + it.length), it.toInt(), spanAt(from)) }
        }.filter { t -> nums.none { it.pos == t.from && it.kinds and DAY == 0 } }.toList()
        groups.removeAll { it.isEmpty() }
        // 並びに入らない 1 つだけの日（月つきの日付は日にちの所）
        for (n in nums) {
            if (n.kinds and DAY == 0 || n.value !in 1..31) continue
            val p = if (n.month == null) n.pos else NUM.find(masked, masked.indexOfAny(charArrayOf('月', '/'), n.pos) + 1)?.range?.first ?: continue
            if (listed.any { p in it.range }) continue
            val t = NUM.find(masked, p)?.takeIf { it.range.first == p } ?: continue
            val to = t.range.last + 1
            groups += listOf(Tok(p, ends(to), n.value, spanAt(p)))
        }
        groups.sortBy { it.first().from }
        for (k in groups.size - 1 downTo 1) if (text.substring(groups[k - 1].last().to, groups[k].first().from).let { OR_LINK.matches(it) || MONTH_LINK.matches(it) || (wish && groups[k - 1].last().span < 0 && groups[k].first().span < 0 && (if (it == "も") text.startsWith("も", groups[k].last().to) else LISTED_LINK.matches(it) && shiftsSaid(it).isEmpty() && !DUTY.containsMatchIn(it) && !(it in "、,・" && FEW_DAYS.containsMatchIn(text.substring(groups[k - 1].last().from)) && groups[k - 1].last().day + 1 == groups[k].first().day))) }) { groups[k - 1] = groups[k - 1] + groups[k]; groups.removeAt(k) }
        val toks = groups.flatten().sortedBy { it.from }
        val ends = charArrayOf('。', '!', '?')
        /** [from] の日の手前が、シフトを先に言った形か: シフト・手前の語の長さ・助詞つき（「夜勤は」「休みを」）か。助詞の無い形（「休み9日」）は、どの日のシフトかが決まらない（「9日休み11日夜勤」）。 */
        fun lead(from: Int): Triple<Set<Int>, Int, Boolean>? {
            val prev = toks.lastOrNull { it.to <= from }?.to ?: 0
            val at = MONTH_HEAD.find(text.substring(0, from))?.range?.first ?: from
            heads.firstOrNull { it.to == at }?.let { return Triple(it.shifts, from - it.from, true) }
            val a = maxOf(text.lastIndexOfAny(STOPS, at - 1) + 1, prev)
            val pre = text.substring(a, maxOf(a, at))
            val strong = pre.isNotEmpty() && pre.last() in "はをがも"
            val body = (if (strong) pre.dropLast(1) else pre.removeSuffix("の")).let { ASKED_HEAD.replace(it, "") }
            val w = shiftWords.filter { body.endsWith(it) }.maxByOrNull { it.length } ?: return null
            // 前の日のすぐ後ろのシフト（「9日休み11日夜勤」の「休み」、「9日は休みを11日は…」の「休みを」）は、前の日の話
            if (a == prev && prev > 0 && Regex("[はがもにのをで]?").matches(body.dropLast(w.length))) return null
            val said = shiftsSaid(w).takeIf { it.isNotEmpty() } ?: return null
            return Triple(said, from - at + pre.length - (body.length - w.length), strong)
        }
        /** まとまり [g] の話の終わり: 次の別の日か文の終わりの手前（次の日のシフトを先に言っていれば、その手前）。どの日のシフトかが決まらない形なら null。 */
        fun stop(g: List<Tok>): Int? {
            val mine = g.map { it.day }.toSet()
            val p = g.last().to
            // 期間の外の日付も、そこから次の話（「12月9日は休み、1月9日は夜勤」。「12月9日と1月9日は休み」は並べた日）
            val end = text.indexOfAny(ends, p).let { if (it < 0) text.length else it }.let { e -> outside.map { it.at }.filter { it in p until e && shiftsSaid(text.substring(p, it)).isNotEmpty() }.minOrNull() ?: e }
            // その並びの日を「も」で受け直した所（「水曜は17日も含めて全部夜勤」の 17日）は読み飛ばす
            val next = toks.firstOrNull { it.from >= p && it.from < end && !(it.day in mine && text.startsWith("も", it.to)) }
            val hs = heads.filter { it.from >= p && it.from < (next?.from ?: end) }
            if (hs.isNotEmpty()) {
                // 見出しの後ろの日は、次の見出しの手前まで。日を先に書いて見出しを並べた形（「9日 休み：山本さん 夜勤：佐藤さん」）は決まらない
                if (heads.any { it.to <= g.first().from } || (next != null && !hs[0].named)) return hs[0].from
                if (hs.size > 1) return null
            }
            if (next == null) return end
            val (_, len, strong) = lead(next.from) ?: return next.from
            return if (strong) maxOf(p, next.from - len) else null
        }
        val was = HashMap<List<Tok>, Set<Int>>()   // [DayUnit.was]
        /** まとまり [g] の後ろの話が言うシフト（[stop] まで。読点の後ろで別のシフトや曜日の話を始めた所「、夜勤は3回まで」より前）。決まらない形なら null。 */
        fun after(g: List<Tok>): Set<Int>? {
            val p = g.last().to
            val stop = stop(g) ?: return null
            val out = HashSet<Int>()
            val names = found.filter { it.first in p until stop }.sortedBy { it.first }
            // 「山本さんは9日出勤になっていますが、直美さんは休みです」: 出勤と言い切った後ろの、ほかの人の話のシフトではない
            segs.firstOrNull { p - 1 in it.from until it.to }?.own?.let { own -> names.firstOrNull { it.third != own && AT_WORK.containsMatchIn(text.substring(p, it.first)) } }?.let { return shiftsSaid(text.substring(p, it.first)) }
            // 「9日は花子さんが休みで残りは日勤」: 「残りは」の後ろは、ほかの人たちのシフト
            val said = text.substring(p, stop).let { s -> OTHER_PEOPLE.find(s)?.let { m -> val a = shiftsSaid(s.substring(0, m.range.first)); val b = shiftsSaid(s.substring(m.range.last + 1))
                if (a.isEmpty() || b.isEmpty()) null else { was[g] = b - a; s.substring(0, m.range.first) } } ?: s }
            val chunks = said.split('、', ',')
            for ((n, chunk) in chunks.withIndex()) {
                val asked = n > 0 && headWord(chunk)?.let { ASKED_FOR.containsMatchIn(chunk.substring(it.length)) } == true
                if (n > 0 && ((!asked && shiftWords.any { w -> chunk.startsWith(w) && chunk.length > w.length && chunk[w.length] in "はをがも" }) || WEEKDAY.find(chunk)?.range?.first == 0)) break
                val ks = shiftsSaid(chunk)
                // 「9日は夜勤ですが、お休みをください」: 夜勤は今の予定、希望は休み
                if (asked && out.isNotEmpty() && out.none { it in ks } && AS_NOW.containsMatchIn(chunks[n - 1])) { was[g] = out.toSet(); out.clear() }
                out += ks
            }
            val other = names.firstOrNull { m -> m.third != names.first().third && shiftsSaid(text.substring(names.first().second, m.first)).isNotEmpty() }
            if (other != null) return shiftsSaid(text.substring(p, other.first))
            return out
        }
        fun unit(g: List<Tok>, shifts: Set<Int>): DayUnit {
            fun owner(p: Int) = segs.firstOrNull { p in it.from until it.to }?.owner
            return DayUnit(g.map { it.day }, g.filter { it.span < 0 }.map { it.day }.toSet(), g.filter { it.span >= 0 }.map { it.day }.toSet(), shifts,
                if (!manyPeople) null else owner(g.first().from).takeIf { it == owner(g.last().to - 1) } ?: emptySet(),
                text.startsWith("も", g.last().to), OF_TAIL.containsMatchIn(text.substring(g.last().to)), nameless(g.last().to, stop(g) ?: g.last().to), g.first().from, was = was[g].orEmpty())
        }
        // 「山本さん 夜勤 11日、18日 休み 20日」: 文の最初の日の手前が（助詞の無い）シフトで、最後の日で言い終えた形は、どの並びも手前のシフトの日
        val ahead = HashMap<List<Tok>, Set<Int>>(); val atWork = HashSet<List<Tok>>()
        for (gs in groups.groupBy { g -> text.substring(0, g.first().from).count { it in ends } }.values) {
            val stop = text.indexOfAny(ends, gs.last().last().to).let { if (it < 0) text.length else it }
            var now = lead(gs.first().first().from)?.takeIf { !it.third && (TOLD_END.matches(text.substring(gs.last().last().to, stop)) || nameless(gs.last().last().to, stop).isEmpty()) }?.first ?: continue
            for ((n, g) in gs.withIndex()) {
                // 「休み9日、出勤10日、11日」「休み9日 出勤10日」の 10日・11日は出勤の日
                if (n > 0) text.substring(gs[n - 1].last().to, g.first().from).let { s -> shiftsSaid(s).let { if (it.isNotEmpty()) now = it else if (WORK_TOPIC.containsMatchIn(s) || WORK_BARE.matches(s)) now = emptySet() } }
                ahead[g] = now; if (now.isEmpty()) atWork += g
            }
        }
        val units = groups.flatMap { g ->
            val head = lead(g.first().from)
            val tail = after(g)
            when {
                g in ahead -> listOf(unit(g, ahead.getValue(g)).copy(work = g in atWork))
                tail == null || head?.third == false -> listOf(unit(g, emptySet()))
                head == null -> listOf(unit(g, tail))
                tail.isEmpty() || tail == head.first -> listOf(unit(g, head.first))
                else -> {
                    // 前にも後ろにもシフトを言った並び: 開いた並びの外の、最後の読点で分ける（前＝先に言ったシフト、後ろ＝後ろのシフト）
                    val at = (g.size - 2 downTo 0).firstOrNull { n -> text.substring(g[n].to, g[n + 1].from).any { it == '、' || it == ',' } && !(g[n].span >= 0 && g[n].span == g[n + 1].span) }
                    if (at == null) listOf(unit(g, head.first + tail)) else listOf(unit(g.subList(0, at + 1), head.first), unit(g.subList(at + 1, g.size), tail))
                }
            }.map { g to it }
        }.toMutableList()
        // 見出しのシフトは、後ろの日のシフト（「休み：山本さん 9日、佐藤さん 12日」）
        //   「休み9日、出勤10日」の 10 日と、それに続けて並べた日は、前の見出しの続きではない
        var off: DayUnit? = null
        for (n in units.indices) units[n].let { (g, u) ->
            if (n > 0 && WORK_TOPIC.containsMatchIn(nameless(units[n - 1].first.last().to, u.from))) off = u
            if (u.shifts.isEmpty() && ITEM.matches(u.rest.trimStart(*MARKED))) heads.lastOrNull { it.to <= u.from }?.let { h ->
                val work = off?.let { o -> h.to <= o.from && o.owner == u.owner && text.substring(o.from, u.from).none { it in ends } } == true
                units[n] = g to u.copy(shifts = if (work) emptySet() else h.shifts, work = work || h.shifts.isEmpty())
            }
        }
        // 「夜勤は9日山本さん、10日佐藤さん」: 「は」で先に言ったシフトは、同じ文の後ろの日（後ろが人の名前だけ）にも掛かる
        var over: Set<Int>? = null; var topic: DayUnit? = null
        for (n in units.indices) units[n].let { (g, u) ->
            if (n > 0 && text.substring(units[n - 1].second.from, u.from).any { it in ends }) over = null
            // 「休みは9日、出勤は10日です」の 10 日は、前に言ったシフトの続きではない
            if (u.work || (u.shifts.isEmpty() && WORK_TOPIC.containsMatchIn(nameless(if (n > 0) units[n - 1].first.last().to else 0, u.from)))) { over = null; units[n] = g to u.copy(work = true) }
            else if (u.shifts.isNotEmpty()) { topic = u.takeIf { wish && shiftWords.any { w -> u.rest.startsWith("の${w}は") } }; over = u.shifts.takeIf { topic != null || lead(g.first().from)?.third == true } }
            else over?.let { if (!u.pool && ITEM.matches(u.rest.trimStart(*MARKED)) && topic?.days?.containsAll(u.days) != true) units[n] = g to u.copy(shifts = it) }
        }
        for (n in 1 until units.size) {
            val (g, u) = units[n]; val v = units[n - 1].second
            if (u.also && u.shifts.isEmpty() && v.shifts.size == 1 && u.owner == v.owner && ALSO_TAIL.matches(text.substring(g.last().to).takeWhile { it !in "。!?" }))
                units[n] = g to u.copy(shifts = v.shifts)
        }
        // 「直美さん9日。山本さん11日。以上、休み希望です」: 最後の文で言ったシフトは、日だけを並べた話みんなのシフト
        if (wish) text.trimEnd('。').let { t -> t.substring(t.lastIndexOf('。') + 1) }.takeIf { IN_SUM.containsMatchIn(it) }?.let(::shiftsSaid)?.takeIf { it.size == 1 }?.let { ks ->
            if (units.all { (_, u) -> u.shifts.isEmpty() && !u.work && !u.pool && ITEM.matches(u.rest) }) units.replaceAll { (g, u) -> g to u.copy(shifts = ks) } }
        // 「土曜は山本さん、木曜は佐藤さんがお休みです」: 後ろが人の名前だけの並びは、次の並びのシフトを受ける
        for (n in units.size - 2 downTo 0) {
            val (g, u) = units[n]; val (next, v) = units[n + 1]
            val from = g.last().to
            if (u.shifts.isEmpty() && !u.work && next !== g && v.shifts.isNotEmpty() && found.any { m -> m.first >= from && m.second <= next.first().from && BARE_GAP.matches(text.substring(from, m.first)) && NAME_GAP.matches(text.substring(m.second, next.first().from)) })
                units[n] = g to u.copy(shifts = v.shifts)
        }
        // 内訳を後ろに言った題（「土日休み希望です。13日と14日でお願いします」「第2週の夜勤は9日が山本さん、10日が佐藤さん」）: 頼んだのは内訳の日だけ。内訳は題のシフトを受ける
        for (n in units.indices) {
            val (g, u) = units[n]
            if (u.shifts.isEmpty() || u.pool || u.days.size < 2) continue
            val items = (n + 1 until units.size).filter { m -> units[m].second.let { o -> !o.also && o.days.size < u.days.size && u.days.containsAll(o.days) && !ITEM_HEAD.containsMatchIn(text.substring(0, o.from)) &&
                if (o.shifts.isEmpty()) !o.work && ITEM.matches(o.rest) else o.shifts == u.shifts && (ONLY.containsMatchIn(o.rest) || REST_NEXT.containsMatchIn(o.rest)) } }
            for (m in items) units[m] = units[m].first to units[m].second.copy(shifts = u.shifts)
            val of = items.map { units[it].second.owner }.filter { it == null || u.owner == null || (it.isNotEmpty() && u.owner.containsAll(it)) }
            if (of.isNotEmpty()) units[n] = g to u.copy(title = if (of.any { it == null }) emptySet() else of.flatMap { it!! }.toSet())
        }
        // 「水曜の夜勤は山本さんが10日、ほかは佐藤さん」: 並びの残りの日は「ほかは」で言った人の日
        val rests = segs.indices.mapNotNull { n -> restDays(n).takeIf { it.isNotEmpty() }?.let { ds -> units.lastOrNull { (_, u) -> u.from < segs[n].from && u.opened.containsAll(ds) }?.second?.let { u ->
            DayUnit(ds.sorted(), emptySet(), ds, u.shifts, segs[n].own, false, false, "", segs[n].from) } } }
        units.map { it.second } + rests
    }

    /** [text] の [a] から [b] の手前までの、人の名前と敬称を除いた言葉（区切りの後ろの名前＝次の人の話の手前まで）。 */
    private fun nameless(a: Int, b: Int): String {
        val out = StringBuilder(); var p = a
        while (p < b) {
            val m = found.firstOrNull { it.first == p && it.second <= b }
            if (m == null) { out.append(text[p++]); continue }
            if (p > a && (p in breaks || text[p - 1] in "、,・/")) break
            p = m.second + (HONORIFIC.find(text.substring(m.second, b))?.value?.length ?: 0)
        }
        return out.toString().replace("()", "")
    }

    /** 開いた並びの中の日を、もう一度日付として言ったか（「水曜は休み希望だけど、今月は10日だけ」の 10）。 */
    fun retyped(d: Int): Boolean = dayUnits.any { d in it.opened } && dayUnits.any { d in it.typed }

    /** 職員 [i] の話のまとまりか。 */
    private fun mine(u: DayUnit, i: Int) = u.owner == null || i in u.owner
    /** [o] が、開いた並び [u] の中に収まる狭いほうの並びか（「平日は日勤、ただし水曜は除く」の水曜）。 */
    private fun inside(o: DayUnit, u: DayUnit) = !o.pool && o.days.toSet().size < u.days.toSet().size && u.days.containsAll(o.days)
    /** [u] の後ろの [o] が、同じ日のシフトを言い直した話か（「9日、10日、11日休み。10日は夜勤で」。「無理なら10日は日勤で」は違う）。 */
    private fun revised(u: DayUnit, o: DayUnit) = o.from > u.from && u.days.size > o.days.size && u.shifts.isNotEmpty() && o.shifts.isNotEmpty() && o.shifts.none { it in u.shifts } &&
        !FELL_BACK.containsMatchIn(text.substring(0, o.from)) && stoutly(segs.indexOfFirst { o.from in it.from until it.to })
    /** [u] の中の [d] 日を、[u] の外でも言ったまとまり（その人の話のもの）: 日付として打ったもの（[u] でも打った日なら、後ろでシフトを言い直したものだけ）と、[u] の中に収まる曜日・週。 */
    private fun typedElsewhere(u: DayUnit, i: Int, d: Int): List<DayUnit> =
        dayUnits.filter { it !== u && mine(it, i) && if (d in u.typed) d in it.typed && revised(u, it) else d in it.typed || (d in it.opened && inside(it, u)) }

    /** 職員 [i] の [d] 日・シフト [k] の行を、並び [u] のほかの日へ補う種にしてよいか: [u] の話が言うシフトの行だけ。別の所で同じシフトを言い切った日の行は種にしない（「24日は休み。水曜は研修があるためです」。「24日も水曜も休み」の「も」は種）。
     * シフトを言わずに用事だけを言った並び（「水曜は会議、金曜は休み」の水曜）も、そのシフトを別の日の話が言っていれば種にしない。 */
    fun seeds(u: DayUnit, i: Int, d: Int, k: Int): Boolean {
        if (titled(u, i)) return false
        val others = typedElsewhere(u, i, d)
        if (u.shifts.isNotEmpty()) return k in u.shifts && (others.isEmpty() || others.any { it.also } || others.none { k in it.shifts })
        val elsewhere = dayUnits.filter { it !== u && k in it.shifts && mine(it, i) }
        return others.isEmpty() && elsewhere.none { d in it.days } && (elsewhere.isEmpty() || ITEM.matches(u.rest) || LINK_REST.matches(u.rest))
    }

    private fun titled(u: DayUnit, i: Int) = u.title != null && (u.title.isEmpty() || i in u.title)

    /** 並びの日に、その並びのシフトを補うか: [FILL]＝文が言っている、[ASK]＝文からは決まらない（聞く）、[NO]＝その日を外した・別の話。 */
    enum class Reach { FILL, ASK, NO }
    /** 並び [u] の [d] 日へ、職員 [i] のシフト [k]（null＝問いの答え）を補うか。別の所で日付として打った日（「水曜は休み、17日だけ夜勤」の 17日）は、その日の話しだい（[retold]）。 */
    fun reach(u: DayUnit, i: Int, d: Int, k: Int?): Reach {
        if (titled(u, i) || (k != null && restful(k) && comes(i, d))) return Reach.NO
        if (dealt(u)) return (k?.let { stepped(u, it) } ?: inOrder(u)?.let { it[i].orEmpty() } ?: return if (allotted(u, i)) Reach.NO else Reach.ASK).let { if (d in it) Reach.FILL else Reach.NO }
        // 「8日から9日にかけての夜勤」: 終わりの日は、夜勤の明ける日かもしれない
        if (k != null && d == u.days.last() && ACROSS.containsMatchIn(u.rest) && "夜" in wordsOf(k).joinToString("")) return Reach.ASK
        val own = typedElsewhere(u, i, d)
        val kept = when {
            own.isEmpty() || own.any { it.also || (k != null && k in it.shifts) } -> Reach.FILL
            k == null || own.any { it.shifts.isNotEmpty() } -> Reach.NO
            else -> own.maxOf { if (STRESS_HEAD.containsMatchIn(text.substring(0, it.from))) Reach.FILL else retold(it.rest, k) }
        }
        if (u.shifts.isNotEmpty()) telling(i, d).let { us -> if (us.isNotEmpty() && (torn(i, d) != null || (u !in us && (k == null || us.none { k in it.shifts })))) return Reach.NO }
        return maxOf(kept, taken(u, i, d, k), if (d in numbered || d in counted) Reach.ASK else Reach.FILL)
    }
    /** 箇条書きの番号とも読める日（「1、9日は休み 2、10日は夜勤」の 1 と 2）: シフトまで言い切った話ごとに、日の並びの頭で 1 から順に出てくる数。 */
    private val numbered: Set<Int> by lazy {
        val heads = nums.filter { n -> n.kinds and DAY != 0 && n.month == null && (n.pos == 0 || n.pos in breaks || text[n.pos - 1] in STOPS) && NUMBER_HEAD.containsMatchIn(text.substring(n.pos)) }
        val run = heads.withIndex().takeWhile { (at, n) -> n.value == at + 1 && (at == 0 || shiftsSaid(text.substring(heads[at - 1].pos, n.pos)).isNotEmpty()) }.map { it.value }
        if (run.size < 2) emptySet() else daysOnly { it in run }
    }
    /** 日数とも読める日（「希望休は3日、9日と10日と17日です」の 3、「残り有給5日、9日と10日に休み」の 5）: 並びの頭で、シフトの後ろにあって後ろに並べた日の数と同じか、残りの日数の後ろの数。 */
    private val counted: Set<Int> by lazy {
        val on = dayUnits.filter { u -> u.days.size > 1 && u.days[0] > 1 && u.days[0] in u.typed && text.startsWith("${u.days[0]}日、", u.from) && text.substring(0, u.from).let { b -> LEAVE_STOCK.containsMatchIn(b) || (u.days[0] == u.days.size - 1 && b.trimEnd('は', 'が', 'も', 'を', ':').let { t -> shiftWords.any { w -> t.endsWith(w) } || t.endsWith("希望") }) } }.map { it.from }
        if (on.isEmpty()) emptySet() else daysOnly { it.pos in on }
    }
    fun fillable(u: DayUnit, i: Int, d: Int, k: Int?): Boolean = reach(u, i, d, k) == Reach.FILL

    /** 並びの中の日を、シフトを言わずにもう一度言った話 [rest]（「10日は結婚式です」「12日は出られます」）は、並びのシフト [k] のままか。 */
    private fun retold(rest: String, k: Int): Reach = when {
        ITEM.matches(rest) || (restful(k) && CANT_COME.containsMatchIn(rest)) -> Reach.FILL
        (if (restful(k)) COMES else DAY_OFF).containsMatchIn(rest) -> Reach.NO
        STRESSED.containsMatchIn(rest) || (if (restful(k)) ERRAND else DUTY).containsMatchIn(rest) -> Reach.FILL
        else -> Reach.ASK
    }
    /** 休み・有給のシフトか。 */
    fun restful(k: Int) = st.shifts[k].role == com.magi.app.model.ShiftRole.Rest || AiInput.synonymShift(st, AiInput.norm("有給")) == k

    /** 開いた並び [u] の [d] 日を、[i] ではない人の日として言い直しているか（「水曜の夜勤は山本さん、10日だけ佐藤さん」）。「も」「と一緒」で足した人、別のシフトの話、休みの話は、[i] の日を動かさない。 */
    private fun taken(u: DayUnit, i: Int, d: Int, k: Int?): Reach {
        if (u.owner == null || d in u.typed) return Reach.FILL
        // 曜日で言い直した形は、名前を後ろに言ったときだけ（「平日の日勤は直美さん、水曜は山本さん」。「直美さんは平日日勤、山本さんは水曜日勤」は別々の話）
        fun handed(o: DayUnit) = d in o.typed || (d in o.opened && inside(o, u) && segs.firstOrNull { o.from in it.from until it.to }?.let { s -> found.none { it.first in s.from until o.from } } == true)
        val them = dayUnits.filter { o -> o !== u && handed(o) && !o.also && o.owner?.let { it.isNotEmpty() && i !in it } == true && (o.shifts.isEmpty() && (k == null || TAKES_OVER.containsMatchIn(o.rest)) || (k != null && k in o.shifts)) &&
            segs.first { o.from in it.from until it.to }.let { s -> found.none { it.first in s.from until s.to && WITH_THEM.containsMatchIn(afterName(it.second)) } } }
        fun however(o: DayUnit) = HOWEVER.containsMatchIn(text.substring(0, o.from))
        val rest = k != null && restful(k)
        // 休みは、ほかの人が同じ日を言っても減らない（「佐藤さんは土日休み、山本さんは13日だけ休み」）
        fun apart(o: DayUnit) = rest && k!! in shiftsSaid(o.rest)
        return when {
            them.isEmpty() -> Reach.FILL
            them.any { TAKES_OVER.containsMatchIn(it.rest) || ((ONLY.containsMatchIn(it.rest) || however(it)) && !apart(it)) } -> Reach.NO
            rest && them.none(::however) -> Reach.FILL
            else -> Reach.ASK
        }
    }

    /** 区切り [n] と同じ文の、同じ人の話。 */
    private fun sameTalk(n: Int): String = segs.filter { it.sentence == segs[n].sentence && it.owner == segs[n].owner }.joinToString("、") { text.substring(it.from, it.to) }
    /** 並び [u] の話で言った人たち（1 組だけを言った文では、その人たち）。 */
    private fun peopleOf(u: DayUnit): Set<Int>? = u.owner ?: found.map { it.third }.distinct().singleOrNull()
    /** 日を分ける言い方（並べた人たちの「交代で」「1日ずつ」「それぞれ」、1 人の「1日おき」「交互に」）の並びか: 誰がどの日かは文から決まらない。 */
    private fun dealt(u: DayUnit): Boolean = u.days.size > 1 && !u.pool && orDays.none { p -> u.days.any { it in p.days } } && sameTalk(segs.indexOfFirst { u.from in it.from until it.to }).let { t -> (if (peopleOf(u) in lists) DEALT else EVERY_OTHER).containsMatchIn(t) || (u.typed.isEmpty() && HALVES.containsMatchIn(bySentence.getValue(segs.first { u.from in it.from until it.to }.sentence))) }
    /** 分けた並び [u] の中の、職員 [i] ひとりの日を、文がほかの所で言ったか（「9日と11日に休みを分けて、山本さんが9日」）。 */
    private fun allotted(u: DayUnit, i: Int) = dayUnits.any { it !== u && it.owner == setOf(i) && it.typed.any { d -> d in u.days } }
    /** 「直美さん、山本さんの順に9日、10日」: 並べた人の数と日の数が同じなら、その順の日（職員 → 日）。決まらなければ null。 */
    private fun inOrder(u: DayUnit): Map<Int, Set<Int>>? {
        val n = segs.indexOfFirst { u.from in it.from until it.to }
        if (!IN_ORDER.containsMatchIn(sameTalk(n))) return null
        val names = namesIn(text, skip).filter { m -> segs.any { it.sentence == segs[n].sentence && m.first in it.from until it.to } }.map { it.third.singleOrNull() ?: return null }
        return if (names.size != u.days.size) null else names.zip(u.days).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }
    /** 「1日おきに夜勤」「夜勤と休みを交互に」で、シフト [k] に当たる日（続く日の始まりから、決まった間ごと）。その言い方でなければ null。 */
    private fun stepped(u: DayUnit, k: Int): Set<Int>? {
        if (peopleOf(u) in lists || u.days.zipWithNext().any { (a, b) -> b != a + 1 }) return null
        val t = sameTalk(segs.indexOfFirst { u.from in it.from until it.to })
        val turns = "交互" in t && u.shifts.size == 2
        val step = if (turns || "隔日" in t) 2 else EVERY_N.find(t)?.groupValues?.get(1)?.get(0)?.let { digit(it) ?: it.digitToIntOrNull() }?.plus(1) ?: return null
        val first = if (turns) u.shifts.sortedBy { s -> wordsOf(s).map(t::indexOf).filter { it >= 0 }.minOrNull() ?: t.length }.indexOf(k) else 0
        return u.days.filterIndexed { n, _ -> n % step == first }.toSet()
    }

    /** 職員 [i] の [d] 日のシフトを言う話: 打った日付の話、無ければ中に収まる狭いほうの並び（「平日は日勤、15日から18日は夜勤」の 16日は夜勤）。互いに収まらない並び（「水曜は休み、9日から15日は夜勤」）はどちらも＝[torn]。 */
    private fun telling(i: Int, d: Int): List<DayUnit> {
        val us = dayUnits.filter { d in it.days && it.shifts.isNotEmpty() && !it.pool && mine(it, i) && !titled(it, i) }
        return us.filter { d in it.typed }.let { ts -> ts.filter { u -> ts.none { d in it.typed && revised(u, it) } } }.ifEmpty { us.filter { u -> us.none { o -> o.days.toSet().size < u.days.toSet().size && u.days.containsAll(o.days) } } }
    }
    /** 文が職員 [i] の [d] 日に言うシフトが 1 つに決まれば、そのシフト。 */
    fun toldShift(i: Int, d: Int): Int? = telling(i, d).map { it.shifts }.distinct().singleOrNull()?.singleOrNull()
    /** 職員 [i] の [d] 日に、文が別のシフトを 2 つ言っていれば、そのシフト。 */
    fun torn(i: Int, d: Int): Set<Int>? = telling(i, d).takeIf { us -> us.size > 1 && us.none { d in it.typed } && us.map { it.shifts }.reduce { a, b -> a intersect b }.isEmpty() }?.flatMap { it.shifts }?.toSet()

    /** 日を言わずに職員 [i] のシフトを言い切った話（「全員27日は日勤でお願いします。ただし山本さんは夜勤です」の後ろ）のうち、すぐ手前で言った日が [d] のもののシフト。 */
    fun excepted(i: Int, d: Int): Set<Int> = segs.indices.filter { n -> surely(segs[n].own, i) && shiftsIn(segs[n]).size == 1 && daysIn(segs[n]).isEmpty() && stoutly(n) &&
        d in (n - 1 downTo 0).firstOrNull { daysIn(segs[it]).isNotEmpty() }?.let { daysIn(segs[it]) }.orEmpty() }.flatMap { shiftsIn(segs[it]) }.toSet()
    /** 職員 [i] の [d] 日は出ると、シフトを言わずに言った話があるか（「水曜は休み、ただし9日は出勤」「27日は全員休み、山本さんは出ます」）。 */
    fun comes(i: Int, d: Int): Boolean = dayUnits.any { u -> (d in u.typed || (d in u.opened && dayUnits.any { d in it.days && inside(u, it) })) && !u.pool && (u.work || (if (u.shifts.isEmpty()) AT_WORK else NO_REST).let { it.containsMatchIn(u.rest) || (u.shifts.isEmpty() && it.containsMatchIn(WHY_AT_WORK.replace(u.rest, ""))) }) && u.shifts.all(::restful) && (segs.firstOrNull { u.from in it.from until it.to }?.own?.let { surely(it, i) } ?: mine(u, i)) } ||
        segs.indices.any { n -> surely(segs[n].own, i) && shiftsIn(segs[n]).isEmpty() && found.any { it.first in segs[n].from until segs[n].to && AT_WORK.containsMatchIn(afterName(it.second)) } && !restsAfter(n) &&
            d in daysIn(segs[n]).ifEmpty { ((n - 1 downTo 0) + (n + 1 until segs.size).takeWhile { segs[it].sentence == segs[n].sentence }).firstOrNull { daysIn(segs[it]).isNotEmpty() }?.let { daysIn(segs[it]) }.orEmpty() } }
    /** 区切り [n] の後ろで、同じ人の話のまま、日を替えずに休みを言うか（「山本さんは仕事ですが、休みをいただきたいそうです」）。 */
    private fun restsAfter(n: Int): Boolean = (n + 1 until segs.size).takeWhile { segs[it].sentence == segs[n].sentence && segs[it].own == null && daysIn(segs[it]).isEmpty() }.any { m -> shiftsIn(segs[m]).any(::restful) }
    /** 区切り [n] が、シフトで言い切って終わるか（「夜勤です」「夜勤でお願いします」。「夜勤が苦手です」は違う）。 */
    private fun stoutly(n: Int): Boolean { val s = text.substring(segs[n].from, segs[n].to)
        return shiftWords.maxOfOrNull { w -> s.lastIndexOf(w).let { if (it < 0) -1 else it + w.length } }?.takeIf { it > 0 }?.let { SAID_OUT.matches(s.substring(it)) } == true }

    /** 区切り [n] の名前が「〜だけ」で受けた人か。 */
    private fun onlyMe(n: Int) = found.any { it.first in segs[n].from until segs[n].to && ONLY.containsMatchIn(afterName(it.second)) }
    /** 職員 [i] の [d] 日にシフト [k] を書いた行が文の話と合わないとき、文がその日に言ったシフト（合う・決まらないなら null）。開いた並びの日は並びの話のシフトと違うとき、打った日付は [k] を別の日の話が言っているときだけ、合わないとみる。 */
    fun otherShift(i: Int, d: Int, k: Int): Set<Int>? {
        /** 名前の区切り [n] と、それに続く名前の無い区切りが言うシフト（「9日(水)」の下の「直美 休み」）。 */
        fun toldBy(n: Int) = shiftsIn(segs[n]).ifEmpty { if ((n - 1 downTo 0).takeWhile { segs[it].own == null && segs[it].sentence == segs[n].sentence }.any { shiftsIn(segs[it]).isNotEmpty() }) emptySet() else (n + 1 until segs.size).takeWhile { segs[it].own == null && segs[it].sentence == segs[n].sentence && daysIn(segs[it]).isEmpty() }.firstNotNullOfOrNull { m -> shiftsIn(segs[m]).takeIf { it.isNotEmpty() } }.orEmpty() }
        // 「31日は全員休み、山本さんだけ夜勤」: 手前で言った日を受けて、その人のシフトを言った話が先
        val named = segs.indices.filter { n -> surely(segs[n].own, i) && toldBy(n).size == 1 && daysIn(segs[n]).isEmpty() && d in (n - 1 downTo 0).takeWhile { segs[it].sentence == segs[n].sentence || onlyMe(n) }.firstOrNull { daysIn(segs[it]).isNotEmpty() }?.let { daysIn(segs[it]) }.orEmpty() }.flatMap { toldBy(it) }.toSet() + excepted(i, d)
        if (named.isNotEmpty() && k !in named && orStaff.none { i in it.third.who } && segs.none { s -> surely(s.own, i) && d in daysIn(s) && found.none { it.first in s.from until s.to && afterName(it.second).startsWith("以外") } }) return named
        val us = dayUnits.filter { d in it.days && mine(it, i) }
        if (us.isEmpty() || us.any { it.shifts.isEmpty() }) return null
        val near = telling(i, d).ifEmpty { us }
        val told = near.flatMap { it.shifts }.toSet()
        if (k in told) return null
        if (near.any { k in it.was }) return told
        val typed = near.any { d in it.typed }
        // 「夜勤は月4回まで、9日と16日は休み」の夜勤のように、日を言わずに出てくるシフトの行は、その日のシフトを言い切っていれば合わない
        fun outright(u: DayUnit) = u.shifts.size == 1 && (ITEM.matches(u.rest) || shiftWords.maxOfOrNull { w -> u.rest.lastIndexOf(w).let { if (it < 0) -1 else it + w.length } }?.takeIf { it > 0 }?.let { SAID_OUT.matches(u.rest.substring(it)) } == true)
        if (typed && ((manyPeople && near.none { surely(it.owner, i) }) || (dayUnits.none { u -> u !in near && k in u.shifts && mine(u, i) } && !near.all(::outright)))) return null
        if (!typed && us.none { it.days.size >= 2 }) return null
        return told
    }

    /** 職員 [i] の [d] 日の話が、シフト [k] の話ではないか: その日は会議・用事など別のことだけを言い、[k] は別の日の話が言っている（「水曜は会議、金曜は休み」「9日は子どもの行事なので10日に休み」）。 */
    fun unrelated(i: Int, d: Int, k: Int): Boolean {
        val us = dayUnits.filter { d in it.days && mine(it, i) }
        // 「9日と10日休み希望でしたが、10日だけでいいそうです」の 9 日: 後ろで言い直した日に入っていない
        if (us.isNotEmpty() && us.all { titled(it, i) }) return true
        val told = dayUnits.filter { u -> u !in us && !u.also && k in u.shifts && mine(u, i) && !loose.containsAll(u.days) }
        val off = restful(k) && us.any { CANT_COME.containsMatchIn(it.rest) || CANT_THEN.containsMatchIn(it.rest) }
        // 日の後ろがつなぐ語か、括弧の添え書きだけで、並びの次（同じ形の続きをたどった先）か、並びの前がこのシフトを言う
        fun noted(u: DayUnit) = restful(k) && NOTED.matches(u.rest) && PRIVATE.containsMatchIn(u.rest) && !COMES.containsMatchIn(u.rest) && !DUTY.containsMatchIn(FAMILY_DAY.replace(u.rest, ""))
        fun leads(u: DayUnit): Boolean = (AND_NEXT.containsMatchIn(u.rest) || noted(u)) &&
            dayUnits.filter { it.from > u.from }.minByOrNull { it.from }?.let { o -> o in told || (o.shifts.isEmpty() && leads(o)) } == true
        fun trails(u: DayUnit): Boolean = noted(u) && dayUnits.filter { it.from < u.from }.maxByOrNull { it.from }?.let { o -> o in told || (o.shifts.isEmpty() && trails(o)) } == true
        return !off && us.isNotEmpty() && told.isNotEmpty() && us.all { u -> u.shifts.isEmpty() && !u.pool && !NO_TOPIC.matches(u.rest) && !leads(u) && !trails(u) &&
            // 並べた用事の最後に言ったシフトは、前の用事の日のシフトでもある（「9日は歯医者、10日は法事で休み」）
            !(ERRAND.containsMatchIn(u.rest) && !BECAUSE.containsMatchIn(u.rest) && dayUnits.filter { it.from > u.from }.minByOrNull { it.from }.let { o -> o in told && !NO_TOPIC.matches(shiftWords.map(o!!.rest::indexOf).filter { it >= 0 }.minOrNull()?.let { o.rest.substring(0, it) }.orEmpty()) }) }
    }

    /** [dom] 日が、並べた日から選ぶ話（「9日か10日」「9日から12日のうち1日」）の日か。 */
    fun choosing(dom: Int) = (picks + orDays).any { dom in it.days }

    /** 「[label] のうち1人」「[label]の誰か」「[label]から2人」と言った人数（言っていなければ null）。 */
    fun someOf(label: String): Int? = Regex(Regex.escape(plain(label)) + "(?:グループ|の(?:人|方|メンバー)(?:たち|達)?)?(?:[\\d一二三四五六七八九]人)?(?:(?:の|から|より|で|は)?(?:うち|中)?(?:の|から|で|、)?(?:誰か|だれか|どなたか)(?:([\\d一二三四五六七八九])人)?|(?:のうち|の中|から|より|は|が)(?:の|から|で|、)?([\\d一二三四五六七八九])人)")
        .find(text)?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.first()?.let { digit(it) ?: it.digitToIntOrNull() } ?: 1 }

    /** 話の持ち主 [who] が、1 人に決まる（または並べて言った人たち）なら [i] を含むか（同じ姓の 2 人のどちらか、は含まない）。 */
    private fun surely(who: Set<Int>?, i: Int) = who != null && i in who && (who.size == 1 || who in lists)

    private fun daysOnly(test: (Num) -> Boolean): Set<Int> = nums.filter { it.kinds and DAY != 0 }.groupBy { it.value }.filterValues { it.all(test) }.keys
    /** 「以外」「除く」で外した日（「10日と12日以外は休み」）。 */
    val excluded: Set<Int> by lazy { nums.filter { n -> n.kinds and DAY != 0 && openedSpans.none { n.pos in it.first until it.second } }.groupBy { it.value }.filterValues { ns -> ns.all { EXCLUDED.containsMatchIn(text.substring(it.pos)) } }.keys }
    /** 日数とも読める「N日」（「9日は1日休み」「有給を2日使いたい」「うち1日は有給」）でしか出てこない日。 */
    val loose: Set<Int> by lazy { daysOnly { n ->
        val before = text.substring(0, n.pos)
        n.value <= 7 && (before.endsWith("日の") || LOOSE_HEAD.containsMatchIn(before) || (before.endsWith("を") && !LISTED_ON.containsMatchIn(text.substring(n.pos))))
    } }

    /** 文が職員 [i] の話として言い切っている（日にち, シフト）＝AI が書かなかった話を聞くのに使う: 話のシフトが 1 つの [dayUnits] と、日を受けた名前の区切り（「24日は山本さんが休み、佐藤さんが夜勤」の佐藤）。1 日に 2 つのシフトは数えない。 */
    fun stated(i: Int): List<Pair<Int, Int>> {
        /** 頼みとして言い切っていない話: 次の日を言う前置き（「10日の夜勤の次の日は」）・条件（「9日が夜勤なら」）・できる話（「17日は夜勤でも大丈夫」）・人でないものの話（「水曜は保育園がお休み」）・終わりの日（「夜勤は20日まで」）。 */
        fun aside(d: Int, k: Int): Boolean {
            val seen = nums.filter { it.kinds and DAY != 0 && it.value == d }.mapNotNull { n ->
                val rest = text.substring(n.pos)
                if (END_EDGE.containsMatchIn(rest)) return@mapNotNull true
                val (a, b) = shiftWords.mapNotNull { w -> rest.indexOf(w).takeIf { it >= 0 }?.let { it to it + w.length } }.minWithOrNull(compareBy({ it.first }, { -it.second })) ?: return@mapNotNull null
                if (k !in shiftsSaid(rest.substring(a, b))) return@mapNotNull null
                val head = rest.substring(0, a).trimEnd('お', 'ご')
                // 「山本さんは直美さんが休む9日に夜勤に入ります」の直美は、日の説明の中の人
                if (found.any { f -> i in f.third && f.second <= n.pos && (text.length - afterName(f.second).length).let { p -> p <= n.pos && text.substring(p, n.pos).let { RELATIVE.matches(it) && k !in shiftsSaid(it) } } }) return@mapNotNull true
                NOT_ASKED.containsMatchIn(rest.substring(b)) ||
                    (head.endsWith("が") && !PERSON_END.containsMatchIn(head.dropLast(1)) && found.none { it.second == n.pos + head.length - 1 })
            }
            return seen.isNotEmpty() && seen.all { it }
        }
        val only = if (manyPeople) null else found.map { it.third }.distinct().singleOrNull()
        val units = dayUnits.filter { it.shifts.isNotEmpty() && !it.pool && surely(it.owner ?: only, i) }
        val a = units.filter { it.shifts.size == 1 }.flatMap { u -> u.days.filter { reach(u, i, it, u.shifts.first()) != Reach.NO }.map { it to u.shifts.first() } }
        val b = segs.indices.filter { n -> surely(segs[n].own, i) && shiftsIn(segs[n]).size == 1 && daysIn(segs[n]).size <= 1 }.flatMap { n ->
            val from = segs[n].sentence.let { s -> (n - 1 downTo 0).takeWhile { segs[it].sentence == s }.dropWhile { daysIn(segs[it]).isEmpty() } }
            // 並べた日を受ける（「18日、29日は山本さんが休み、佐藤さんが夜勤」の佐藤は 18・29）
            val listed = from.firstOrNull()?.let { m -> daysIn(segs[m]) + from.drop(1).takeWhile(::listItem).flatMap { daysIn(segs[it]) } }.orEmpty()
            (daysIn(segs[n]) + referred(n)).ifEmpty { listed.ifEmpty { borrow(n, ::daysIn, backFirst = false, segs[n].owner.takeIf { it in lists }) } }.map { it to shiftsIn(segs[n]).first() }
        }.filter { (d, _) -> units.none { d in it.days && it.shifts.size == 1 } }
        // 「佐藤さんも」「佐藤さんも同じです」はすぐ前の話の日とシフト、「山本さん9日、佐藤さん12日休み」の山本は後ろのシフト
        fun plainly(u: DayUnit?) = u != null && u.shifts.size == 1 && !u.pool && (picks + orDays).none { p -> u.days.any { it in p.days } }
        val c = segs.filter { s -> surely(s.own, i) && shiftsIn(s).isEmpty() && daysIn(s).isEmpty() && found.any { it.first in s.from until s.to && ME_TOO.containsMatchIn(afterName(it.second)) } }
            .mapNotNull { s -> dayUnits.filter { it.from < s.from }.maxByOrNull { it.from }?.takeIf { it.shifts.size == 1 && !it.pool } }.flatMap { u -> u.days.map { it to u.shifts.first() } } +
            dayUnits.filter { it.shifts.isEmpty() && !it.also && !it.pool && surely(it.owner, i) && ITEM.matches(it.rest) }.mapNotNull { u ->
                dayUnits.filter { it.from > u.from }.sortedBy { it.from }.let { us -> us.firstOrNull { !(it.shifts.isEmpty() && !it.pool && !it.also && ITEM.matches(it.rest)) } }?.takeIf { plainly(it) && it.owner != u.owner && it.days.none { d -> d in u.days } && text.substring(u.from, it.from).none { c -> c in "。!?" } }?.let { v -> u.days.map { it to v.shifts.first() } } }.flatten()
        // 題に並べた人たちの日のうち、後ろで別の 1 人の日と言った日（「直美さんと山本さんの休み：24日が直美さん、25日が山本さん」の 24 日は山本の話ではない）
        val others = lists.filter { i in it }.flatMap { splitDays(it, but = i) }.toSet()
        fun titleOnly(d: Int) = segs.indices.any { n -> segs[n].owner in lists && i in segs[n].owner!! && d in daysIn(segs[n]) && brokenDown(n) }
        return (a + b + c).distinct().filter { (d, k) -> !aside(d, k) && d !in others && !titleOnly(d) && !(restful(k) && comes(i, d)) }.let { all -> all.filter { (d, _) -> d !in excluded && d !in loose && all.count { it.first == d } == 1 } }
    }

    /** 日のまとまりごとの（人たち, 日にち, シフト）。日・シフト・人を「か」でつないだ話は、並べた全部を 1 つに持つ（「9日か10日に休み」の 9・10 日、「9日は山本さんか花子さんが夜勤」の 2 人）。人かシフトの決まらない話は入れない。 */
    fun offered(): List<Triple<List<Int>, List<Int>, Int>> = dayUnits.filter { it.shifts.isNotEmpty() }.mapNotNull { u ->
        val people = u.days.firstNotNullOfOrNull { eitherPeople(it) }?.who?.takeIf { w -> u.owner == null || u.owner.any { it in w } }?.sorted()
        val who = people ?: (u.owner ?: found.map { it.third }.distinct().singleOrNull())?.singleOrNull()?.let(::listOf) ?: return@mapNotNull null
        Triple(who, (picks + orDays).firstOrNull { p -> u.days.any { it in p.days } }?.days ?: u.days, u.shifts.first())
    }.distinct()

    /** [before] の後ろの日が、書類に書いた日か（「提出日：9日」）。申請・届出の日は、ほかにも日を言っているときだけ（「申請日12日 休み」は休む日）。 */
    private fun onPaper(before: String) = PAPER_DATE.find(before)?.let { m -> !APPLIED.containsMatchIn(m.value) || ANY_DATE.containsMatchIn(APPLIED_DAYS.replace(text, "＿")) } == true

    /** 職員 [i] の [dom] 日の話。[text]＝その日を言った区切りと前後（言い方の「できれば」「以外」を見る範囲）、[days]＝そこで言った日の数、[redo]＝途中の区切りが言い直しの語で始まる（「9日休み、いや夜勤」）、[after]＝後ろの文で名前も日もシフトも言わずに足した一言（「やっぱり全部取り消しで」）、[own]＝その日だけの話（同じ区切りの、次の日の手前まで）、[pool]＝その日が、「のうち1日」「9日か10日」と言って並べた日の 1 つなら、その並び（[picks]・[orDays]。無ければ null）。 */
    //   [title]＝上の見出しの行（「■夜勤できない日」「■できれば休みたい日」。[titleOf]）
    //   [on]＝そこで日付として言った日（日数とも読める数は入れない）、[at]＝話の終わりの位置（別の所で言った同じ形の話を 1 問に混ぜない）、[next]＝すぐ後ろの、名前も日も言わない区切り（「9日の夜勤に入れなくなりました。休みで」の「休みで」）
    class Talk(val text: String, val days: Int, val redo: Boolean, val after: String, val own: String = "", val pool: Pool? = null, val on: List<Int> = emptyList(), val at: Int = 0, val next: String = "", val title: String = "")

    /** [Talk] の範囲: その日を言った区切りに、同じ文の日もシフトも無い前後の区切り・並べた日の残り・シフトが出るまでの後ろの区切り・シフトの言い直しを足す。その日が文に無ければ、その人の日を言っていない区切り（それも無ければ null）。 */
    fun talk(i: Int, dom: Int, shift: Int? = null): Talk? {
        fun mine(m: Int) = !manyPeople || segs[m].owner?.contains(i) == true
        fun part(m: Int) = text.substring(segs[m].from, segs[m].to)
        fun pooled(m: Int) = (picks + orDays).any { dom in it.days && it.from < segs[m].to && it.to >= segs[m].from }
        // 「山本さんか花子さんが15日から17日のうち1日夜勤」の日は、「か」でつないだどちらの人の話でもある
        val said = segs.indices.filter { mine(it) && dom in daysIn(segs[it]) }.ifEmpty { segs.indices.filter { m -> dom in daysIn(segs[m]) && orStaff.any { (_, _, them) -> i in them.who && segs[m].owner?.any { it in them.who } == true } } }
        // 選ぶ並び（「水曜か金曜は夜勤、9日は休み」の水曜）と別に、その日をそのシフトで言い切った区切りがあれば、そちらの話
        //   曜日・範囲から開いた並びと別に、その日を打ってそのシフトを言った区切り（「水曜は夜勤。9日は夜勤に入れません」の 9日）も、そちらの話
        fun spread(m: Int) = nums.filter { it.value == dom && it.kinds and DAY != 0 && it.pos in segs[m].from until segs[m].to }.let { ns -> ns.isNotEmpty() && ns.all { n -> openedSpans.any { n.pos in it.first until it.second } } }
        val typed = if (shift == null || said.none(::spread)) null else said.firstOrNull { !spread(it) && shift in shiftsIn(segs[it]) }
        val n = typed ?: said.firstOrNull()?.let { f -> if (shift == null || shift in shiftsIn(segs[f]) || !(pooled(f) || Regex("(?<!\\d)${dom}日?以外").containsMatchIn(part(f)))) f else said.firstOrNull { shiftsIn(segs[it]) == setOf(shift) && !pooled(it) } ?: f }
        if (n == null) {
            // その人の区切りに日が無い: 日を隣から借りた区切り（「9日は佐藤さんが休み、山本さんは夜勤以外で」の山本）
            //   → 日を言っていない区切り（別の文の日を受けた「山本さんも同じ日に夜勤以外で」、問いに答えた日の「来週の月曜は夜勤以外で」）
            val at = segs.indices.filter { manyPeople && mine(it) && dom in borrow(it, ::daysIn, backFirst = true) }.ifEmpty { segs.indices.filter { mine(it) && daysIn(segs[it]).isEmpty() } }
            return at.takeIf { it.isNotEmpty() }?.let { Talk(it.joinToString("。", transform = ::part), 0, false, afterword(segs[it.last()].sentence)) }
        }
        fun same(m: Int) = m in segs.indices && segs[m].sentence == segs[n].sentence
        fun bare(m: Int) = daysIn(segs[m]).isEmpty() && shiftsIn(segs[m]).isEmpty()
        fun redo(m: Int) = REDO.containsMatchIn(part(m))
        var a: Int = n; var b: Int = n
        // 前へ: 日もシフトも無い区切りと、並べた日の途中（「できれば9日、10日、11日は休み」「夜勤を9日、10日、11日は入れないで」の 9 日・10 日）
        //   （ほかの人の名前のすぐ後ろの一言「佐藤さん なし／山本さん 9日休み」の「なし」は、その人の話）
        fun others(m: Int) = segs[m].own == null && same(m - 1) && bare(m - 1) && segs[m - 1].own != null && !mine(m - 1)
        while (same(a - 1) && ((bare(a - 1) && (segs[a - 1].own == null || mine(a - 1)) && !others(a - 1)) || (mine(a - 1) && (listItem(a - 1) || (endsInDay(a - 1) && startsWithDay(a) && shiftsIn(segs[a]).isEmpty()))))) a--
        if (shiftsIn(segs[b]).isEmpty()) while (shiftsIn(segs[b]).isEmpty() && same(b + 1)) b++
        // シフトを先に言って日を並べた形は、並びの終わりの区切りまで
        else while (endsInDay(b) && same(b + 1) && mine(b + 1) && startsWithDay(b + 1) && shiftsIn(segs[b + 1]).isEmpty()) b++
        // 後ろへ: 名前も日も無い区切りのうち、同じ文のシフトも無いもの（別の文のものは [Talk.after]）と、シフトの言い直し（「9日休み、いや夜勤」「9日は夜勤、訂正します、休みです」）
        while (b + 1 in segs.indices && (segs[b + 1].own == null || (segs[b].own == null && same(b + 1) && segs[b + 1].own == segs[b].owner)) && daysIn(segs[b + 1]).isEmpty() &&
            (if (shiftsIn(segs[b + 1]).isEmpty()) same(b + 1) else redo(b + 1) || (b > n && bare(b) && redo(b)))) b++
        // 同じ日を、言い直しの語で始まる後ろの区切りでもう一度言った形（「25日夜勤、やっぱり25日も休み」）はそこまで
        val again = (b + 1 until segs.size).firstOrNull { same(it) && mine(it) && redo(it) && dom in daysIn(segs[it]) }
        if (again != null) b = again
        val at = nums.filter { it.pos in segs[n].from until segs[n].to && it.kinds and DAY != 0 }.sortedBy { it.pos }
        val from = at.firstOrNull { it.value == dom }?.pos ?: segs[n].from
        var tail = n
        while (same(tail + 1) && segs[tail + 1].own == null && daysIn(segs[tail + 1]).isEmpty() && (OR_LEAD.containsMatchIn(part(tail + 1)) || shiftWords.any { part(tail + 1).startsWith(it) && EITHER_TAIL.containsMatchIn(part(tail + 1).substring(it.length)) } || (OR_END.containsMatchIn(part(tail)) && shiftWords.any { part(tail + 1).startsWith(it) }))) tail++
        val own = text.substring(from, at.firstOrNull { it.pos > from && it.value != dom }?.pos ?: segs[tail].to)
        return Talk(text.substring(segs[a].from, segs[b].to), (a..b).flatMap { daysIn(segs[it]) }.distinct().size, (a + 1..b).any(::redo), afterword(segs[n].sentence), own,
            (picks + orDays).firstOrNull { dom in it.days && it.from < segs[b].to && it.to >= segs[a].from },
            nums.filter { it.kinds and DAY != 0 && it.kinds and COUNT == 0 && it.pos in segs[a].from until segs[b].to }.map { it.value }.distinct(), segs[b].to,
            (b + 1 until segs.size).takeWhile { segs[it].own == null && daysIn(segs[it]).isEmpty() && segs[it].sentence <= segs[b].sentence + 1 }.joinToString("、", transform = ::part), titleOf(segs[n].sentence))
    }

    /** 文 [sentence] が、名前も日も言わない、下の行に掛かる見出し（「■夜勤できない日」「■休み取り消し」「第2希望」）か。 */
    private fun titles(sentence: Int): Boolean = segs.filter { it.sentence == sentence }.all { it.own == null && daysIn(it).isEmpty() } && TITLE_LINE.matches(bySentence.getValue(sentence)) &&
        segs.firstOrNull { it.sentence > sentence }?.let { s -> segs.any { it.sentence == s.sentence && daysIn(it).isNotEmpty() } } == true
    /** 文 [sentence] の上の見出し（[titles]）。見出しとの間は、日を言う行だけ。 */
    private fun titleOf(sentence: Int): String = segs.map { it.sentence }.distinct().filter { it < sentence }.asReversed().firstOrNull { s -> segs.none { it.sentence == s && daysIn(it).isNotEmpty() } }?.takeIf(::titles)?.let(bySentence::getValue).orEmpty()

    fun around(i: Int, dom: Int): String? = talk(i, dom)?.text

    /** [from] から、その文の終わりまで。 */
    fun restOf(from: Int): String = text.substring(from.coerceIn(0, text.length)).substringBefore('。')

    /** データの期間を全部ふくむ言い方（「今月中」「12月中」、12 月のデータの「年内」）＝期間で絞る語ではない。 */
    private val wholeMonth: Regex by lazy {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        val m = start?.monthValue ?: 0
        Regex("(?:今月|当月|この月|$m\\月)(?:中|いっぱい|の間)(?:は|に)?" + if (m == 12) "|年内(?:いっぱい|中)?(?:は|に)?" else "")
    }
    /** 続く日に開いた並びか（範囲・もう片方の端の日を言わない範囲）。 */
    private fun ranged(mark: Char) = mark == AiInput.OPENED_R || openEnd(mark)
    private fun openEnd(mark: Char) = mark == AiInput.OPENED_ON || mark == AiInput.OPENED_TO

    /** 入れる日を選んでもらう並び [days] と、文が言う日付の境 [edge]。[open]＝もう片方の端の日を言わない範囲（「28日以降は休み」）、[dealt]＝日を分ける話（「土日は交代で休み」）、違えば期間の決まらない曜日。 */
    class Limit(val days: List<Int>, val edge: Int? = null, val open: Boolean = false, val dealt: Boolean = false)

    /** 「水曜」「土日」「平日」とだけ言って、月の全部のその曜日に開いた並び。 */
    private val everyWeek: List<Triple<Int, Int, Char>> by lazy {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return@lazy emptyList()
        val all = (0 until st.dayCount).map { start.plusDays(it.toLong()) }
        openedSpans.filter { o ->
            val on = nums.filter { it.pos in o.first until o.second }.mapNotNull { n -> all.firstOrNull { it.dayOfMonth == n.value && (n.month == null || it.monthValue == n.month) } }.toSet()
            val dows = on.map { it.dayOfWeek }.toSet()
            !ranged(o.third) && o.first !in narrowed && on.size > 1 && dows.size < 7 && on.size == all.count { it.dayOfWeek in dows }
        }
    }

    /** [on] の日にちが、どれも期間で絞った曜日（「16日以降の水曜」「来週の土日」）から開いた日か。 */
    fun narrowedTo(on: Collection<Int>): Boolean = on.isNotEmpty() && on.all { d -> dayUnits.none { d in it.typed } && openedSpans.any { o -> o.first in narrowed && nums.any { it.pos in o.first until o.second && it.value == d } } && everyWeek.none { o -> nums.any { it.pos in o.first until o.second && it.value == d } } }

    /** [dom] 日が、開いていない端の日（「28日以降は午後だけ休み」の 28）の先の日なら、その端の日。 */
    fun edgeOf(dom: Int): Int? = edgeDays.entries.singleOrNull { dom in it.value && it.key != dom }?.key.takeIf { nums.none { it.kinds and DAY != 0 && it.value == dom } }
    /** 開いていない端の日（「28日以降」の 28）→ その端から先の日。「16日から旅行で18日まで」の 18 は、始まりの日を言った範囲の終わり＝違う。 */
    private val edgeDays: Map<Int, List<Int>> by lazy {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return@lazy emptyMap()
        val month = (0 until st.dayCount).map { start.plusDays(it.toLong()).dayOfMonth }
        fun only(r: Regex) = daysOnly { n -> !text.substring(0, n.pos).trimEnd('は', 'に', 'の', '、').endsWith('週') && r.containsMatchIn(text.substring(n.pos)) && openedSpans.none { n.pos in it.first until it.second } }
        (only(SINCE).filter { it in month }.associateWith { month.drop(month.indexOf(it)) } + only(UNTIL).filter { d -> nums.none { n -> n.value == d && n.kinds and DAY != 0 && STARTED.containsMatchIn(text.substring(text.lastIndexOfAny(SENTENCE_END, n.pos) + 1, n.pos)) } }.associateWith { month.take(month.indexOf(it) + 1) }).filterValues { it.size > 1 }
    }

    /** 終わりの日が始まりの日より前で、開けなかった範囲（「5日から3日まで」）の、文での位置と、逆に読んだ日の並び。 */
    private val backward: List<Pair<IntRange, List<Int>>> by lazy {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return@lazy emptyList()
        val month = (0 until st.dayCount).map { start.plusDays(it.toLong()).dayOfMonth }
        BACKWARD.findAll(text).mapNotNull { m -> val (a, b) = m.destructured; val i = month.indexOf(a.toInt()); val j = month.indexOf(b.toInt()); if (j in 0 until i) m.range to month.subList(j, i + 1) else null }.toList()
    }

    /**
     * 職員 [i] の [dom] 日が、どの期間の話かが決まらない曜日から開いた日なら、その並びと、文が言う日付の境（1 つのときだけ）。[k]＝その行のシフト。月の全部に開いた並び（[everyWeek]）で、次が残るもの:
     *  期間の語・日付の境（「水曜は休み、ただし15日まで」「水曜は来週だけ休み」。見出し・前置き・「どちらも15日まで」も見る）、
     *  前に言った、期間で絞った曜日（「第2週は水曜が休み、木曜が夜勤」）・その曜日を含む範囲（「9日から15日は夜勤で、水曜は休み」。「も」「毎週」は別の話）、
     *  後ろに足した、シフトを言わない範囲・週（「土日は休み、ただし第2週は除く」）。
     */
    fun limited(i: Int, dom: Int, k: Int): Limit? {
        dayUnits.firstOrNull { u -> dom in u.days && mine(u, i) && (u.shifts.isEmpty() || k in u.shifts) && dealt(u) && stepped(u, k) == null && !allotted(u, i) && inOrder(u)?.get(i)?.contains(dom) != true }?.let { return Limit(it.days, dealt = true) }
        val mine = segs.filter { !manyPeople || it.owner?.contains(i) == true }
        fun seg(p: Int) = mine.firstOrNull { p in it.from until it.to }
        fun values(o: Triple<Int, Int, Char>) = nums.filter { it.pos in o.first until o.second }.map { it.value }
        // もう片方の端の日を言わない範囲（「28日以降は休み」「3日まで休み」）
        openedSpans.firstOrNull { o -> openEnd(o.third) && seg(o.first) != null && dom in values(o) && dayUnits.none { u -> u.shifts.isNotEmpty() && k !in u.shifts && mine(u, i) && u.opened == values(o).toSet() } }?.let { o ->
            val on = values(o); val unit = dayUnits.firstOrNull { it.opened == on.toSet() && mine(it, i) }
            return Limit(on.filter { unit == null || reach(unit, i, it, k) != Reach.NO }, if (o.third == AiInput.OPENED_ON) on.first() else on.last(), true)
        }
        // 終わりの日が始まりより前の範囲（「5日から3日まで」）は、逆に読んだ日を札にする（[Limit.edge] は無し）
        backward.firstOrNull { (at, on) -> dom in on && seg(at.first) != null && nums.none { it.kinds and DAY != 0 && it.value == dom && it.pos !in at } }?.let { return Limit(it.second, null, true) }
        // 範囲として開けなかった形（「休み希望です。山本さん28日以降でお願いします」）: 端としてしか言っていない日も同じ問いにする
        edgeDays[dom]?.let { return Limit(it, dom, true) }
        val list = everyWeek.firstOrNull { o -> seg(o.first) != null && dom in values(o) && dayUnits.none { u -> u.shifts.isNotEmpty() && k !in u.shifts && mine(u, i) && u.opened == values(o).toSet() } } ?: return null
        val every7 = values(list)
        val unit = dayUnits.firstOrNull { it.opened == every7.toSet() && mine(it, i) }
        val here = seg(list.first)!!.sentence
        val names = found.map { it.first }
        fun said(s: Seg) = text.substring(s.from, s.to)
        val opening = segs.first { it.sentence == here }.from
        // 期間の語を見る所（始まり to 終わり）
        val spans = segs.filter { s ->
            val own = !manyPeople || s.owner?.contains(i) == true
            val nameless = segs.none { o -> o.sentence == s.sentence && names.any { it in o.from until o.to } }
            when {
                s.sentence < here -> nameless && PERIOD_ONLY.matches(said(s).filterIndexed { p, _ -> openedSpans.none { s.from + p in it.first until it.second } })
                s.sentence == here && s.from < list.second -> own
                else -> shiftsIn(s).isEmpty() && (own || nameless || TOGETHER.containsMatchIn(said(s)))
            }
        }.map { it.from to it.to } + (names.filter { p -> segs.any { it.sentence == here && p in it.from until it.to } }.minOrNull()?.let { listOf(opening to it) }.orEmpty())
        fun seen(p: Int) = seg(p) != null || spans.any { p in it.first until it.second }
        val typed = nums.filter { n -> n.kinds and DAY != 0 && seen(n.pos) && openedSpans.none { n.pos in it.first until it.second } }
        fun other(n: Num) = text.substring(0, n.pos).let { p -> p.lastOrNull().let { it == 'は' || it == 'を' || it == 'が' } && shiftWords.filter { p.dropLast(1).endsWith(it) }.maxByOrNull { it.length }?.let { k !in shiftsSaid(it) } == true }
        val edges = typed.filter { (EDGE.containsMatchIn(text.substring(it.pos)) || EDGE_HEAD.containsMatchIn(text.substring(0, it.pos))) && !other(it) }
        val days = every7.filter { d -> unit == null || edges.any { it.value == d } || reach(unit, i, d, k) != Reach.NO }
        if (typed.any { it.value == dom && it !in edges }) return null
        val every = list.third == AiInput.OPENED_ALL
        if (edges.isNotEmpty()) return Limit(days, edges.map { it.value }.distinct().singleOrNull())
        val others = typed.filter(::other).flatMap { n -> EDGE.find(text.substring(n.pos))?.let { (n.pos..n.pos + it.range.last).toList() }.orEmpty() }.toSet()
        // 期間の語は、同じ文の並びの手前・並びと同じ区切りと、後ろでシフトを言わずに言い足した区切りだけ（「来週は研修です。土日は休み」「水曜は休み、来週の金曜は夜勤」の来週は、その曜日の話ではない）
        if (spans.any { (a, b) -> LIMIT_WORD.containsMatchIn(wholeMonth.replace((a until b).filter { p -> p !in others && openedSpans.none { p in it.first until it.second } }.map { text[it] }.joinToString(""), "")) }) return Limit(days)
        return Limit(days).takeIf { (!every && narrowed.any { it < list.first }) || openedSpans.any { o ->
            val run = values(o)
            if (!seen(o.first) || o == list || (every && o.second <= list.first && seg(o.first) != null) || run.size < 2 || (!ranged(o.third) && run.zipWithNext().any { (a, b) -> b != a + 1 })) false
            else if (o.second <= list.first) run.any { it in every7 } && !every7.containsAll(run) && !ADDED.matches(text.substring(o.second, list.first)) &&
                !(text.startsWith("も", list.second) && shiftsSaid(text.substring(list.second).takeWhile { it !in "、,。" }).isNotEmpty())
            else shiftsSaid(text.substring(list.second, o.first)).isNotEmpty() && !text.startsWith("も", o.second) &&
                shiftsSaid(text.substring(o.second, text.indexOfAny(charArrayOf('。', '!', '?'), o.second).let { if (it < 0) text.length else it })).isEmpty()
        } }
    }

    /** 「か・または」でつないだ日（「9日か10日」「9日休みか10日休み」「9日、10日か11日」）。日ごとに違うシフトを言った形（「9日休みか10日夜勤」）は、1 日ずつに分ける。 */
    private val orDays: List<Pool> by lazy {
        val ds = nums.filter { it.kinds and DAY != 0 && it.value in 1..31 }.sortedBy { it.pos }
        fun bare(rest: String) = rest.trimStart('の', 'は', 'に', 'が', 'を')
        /** 日付の後ろの [rest]（助詞は除く）が言うシフト。空なら空集合、シフトの語でなければ null。 */
        fun shift(rest: String): Set<Int>? = ASKED.replace(bare(rest).trim('(', ')'), "").removeSuffix("希望").let { w -> if (w.isEmpty()) emptySet() else if (w in shiftWords) shiftsSaid(w) else null }
        fun rest(n: Num, to: Int) = text.substring(n.pos, to).let { it.removePrefix(DATE_TOKEN.find(it)?.value.orEmpty()) }
        val out = ArrayList<Pool>()
        var m = 0
        while (m < ds.size) {
            var e = m; var or = false; var group = false; var demo = false; val shifts = ArrayList<Set<Int>>(); val commas = ArrayList<Int>()
            while (e + 1 < ds.size) {
                val gap = rest(ds[e], ds[e + 1].pos)
                val link = OR_END.find(gap)
                if (link != null) { shifts += shift(gap.substring(0, link.range.first)) ?: break; or = true; if (link.value.startsWith("でも")) demo = true }
                else if (gap in ALSO || (gap in LISTED && openedSpans.any { ds[e].pos in it.first until it.second && ds[e + 1].pos in it.first until it.second })) group = true
                else if (gap !in LISTED) break
                else {
                    // 「か」の後ろの「、」: その先が自分の話を持つ日（「9日か10日、11日は夜勤」）か、また「か」の並び（「2日か3日、9日か10日」）なら、そこで切る
                    val far = rest(ds[e + 1], ds.getOrNull(e + 2)?.pos ?: text.length)
                    if (or && (far.startsWith("は") || far.startsWith("も") || (bare(far).let { f -> shiftWords.any { f.startsWith(it) } } && endsWithShift(text.substring(0, ds[m].pos).trimEnd('は', 'を', 'が'))) || OR_END.containsMatchIn(far))) break
                    commas += e
                }
                e++
            }
            // 「20日、9日か10日に休み」: 「か」の手前の、後ろの日より大きい日は別の話
            val cut = commas.lastOrNull { c -> or && ds[c].value > ds[c + 1].value }
            if (cut != null) { m = cut + 1; commas.removeAll { it <= cut } }
            // 「9日でも10日でもいい」は、終わりも「でも」で受けた形だけ
            if (or && (!demo || rest(ds[e], text.length).startsWith("でも"))) {
                val tail = bare(rest(ds[e], text.length).trimStart(')'))
                shiftWords.filter { tail.startsWith(it) }.maxByOrNull { it.length }?.let { shifts += shiftsSaid(it) }
                val days = (m..e).map { ds[it].value }.distinct()
                for (js in if (shifts.filter { it.isNotEmpty() }.distinct().size <= 1) listOf(days) else days.map(::listOf)) out += Pool(js, if ((group || commas.isNotEmpty()) && js.size > 1) 0 else 1, ds[m].pos, ds[e].pos)
            }
            m = e + 1
        }
        out
    }

    /** 職員 [i] の [dom] 日の話が「山本さんか花子さん」のどちらかの話なら、その人たち。[i] だけの話でもその日を言っていれば null。 */
    fun eitherStaff(i: Int, dom: Int): People? = orStaff.firstOrNull { (a, b, them) ->
        fun linked(s: Seg) = found.any { it.first in s.from until s.to && it.first in a until b }
        val k = segs.firstOrNull { a in it.from until it.to }?.sentence
        val topic = Regex("(?<!\\d)${dom}日?[はにのも、]*$").containsMatchIn(text.substring(0, a))
        i in them.who && segs.filter { it.sentence == k }.flatMap(::daysIn).let { it.isEmpty() || dom in it } && segs.none { dom in daysIn(it) && ((it.own?.contains(i) == true && !linked(it) && !topic) || BOTH_OF.containsMatchIn(text.substring(it.from, it.to))) }
    }?.third

    /** [dom] 日（日を言わない文ならどの日でも）の話で「か」でつないだ人たち。 */
    fun eitherPeople(dom: Int): People? = orStaff.firstOrNull { (a, _, _) -> segs.firstOrNull { a in it.from until it.to }?.sentence.let { k -> segs.filter { it.sentence == k }.flatMap(::daysIn).let { it.isEmpty() || dom in it } } }?.third

    /** [part] で「か・または」でつないだシフト（「休みか遅番」）。言った順、無ければ空。 */
    fun orShifts(part: String): Set<Int> {
        val out = LinkedHashSet<Int>()
        // 1 文字の記号は、漢字の続きの中の字（「連休か」の休）を数えない
        fun han(c: Char?) = c != null && c in '\u4E00'..'\u9FFF'
        for (m in OR_WORD.findAll(part) + EITHER_WAY.findAll(part) + SIDE_BY_SIDE.findAll(part)) {
            val pre = part.substring(0, m.range.first).removeSuffix("希望"); val post = part.substring(m.range.last + 1)
            val l = shiftWords.filter { w -> pre.endsWith(w) && (w.length > 1 || !han(pre.getOrNull(pre.length - 2))) }.maxByOrNull { it.length } ?: continue
            val r = shiftWords.filter { w -> post.startsWith(w) && (w.length > 1 || !han(post.getOrNull(1))) }.maxByOrNull { it.length } ?: continue
            if (m.value.startsWith("でも") && !post.startsWith("でも", r.length)) continue
            if (SIDE_BY_SIDE.matches(m.value) && m.value != "/" && !EITHER_TAIL.containsMatchIn(post.substring(r.length))) continue
            out += shiftsSaid(l); out += shiftsSaid(r)
        }
        return out
    }

    /** 職員 [i] の話にある、並べた日から選ぶ言い方（「9日か10日のうち1日」「9日か10日」）。無ければ null。 */
    fun pool(i: Int): Pool? = (picks + orDays).firstOrNull { p -> segs.any { s -> (!manyPeople || s.owner?.contains(i) == true) && p.from < s.to && p.to >= s.from } }

    /** 文 [sentence] のすぐ後ろに続く、名前も日もシフトも言わない文（「やっぱり取り消しで」）と、もっと後ろの「全部」と言ったそういう文。言い直しの語で始めた続きは、シフトを言っていてもよい（「間違えました、休みです」「訂正します。休みです」）。 */
    private fun afterword(sentence: Int): String {
        var next = true; var redo = false
        return segs.filter { it.sentence > sentence }.groupBy { it.sentence }.entries.filter { (k, ss) ->
            val s = bySentence.getValue(k)
            val free = ss.all { it.own == null && daysIn(it).isEmpty() } && !titles(k)
            val loose = free && ss.all { shiftsIn(it).isEmpty() }
            ((loose && (next || ALL.containsMatchIn(s))) || (next && free && (redo || REDO.containsMatchIn(s)))).also { next = next && loose; redo = it && loose && REDO.containsMatchIn(s) }
        }.joinToString("。") { bySentence.getValue(it.key) }
    }

    /** 区切り [m] が日で終わるか（並べた日の途中: 「できれば9日」「10日と」「夜勤を9日」）。 */
    private fun endsInDay(m: Int): Boolean {
        val s = segs[m]
        val last = nums.filter { it.pos in s.from until s.to && it.kinds and DAY != 0 }.maxByOrNull { it.pos } ?: return false
        return LIST_ITEM.matches(text.substring(last.pos, s.to))
    }

    private fun startsWithDay(m: Int) = nums.any { it.pos == segs[m].from && it.kinds and DAY != 0 }

    /** [dom] 日とシフト [k] をいっしょに言った区切りで、その日のすぐ前の名前が [i] か（文の並びは行のとおり＝区切りの読み違いで、文どおりの行を別の人のシフトに書き換えないため）。 */
    fun follows(i: Int, dom: Int, k: Int): Boolean = segs.any { s -> k in shiftsIn(s) &&
        nums.any { n -> n.pos in s.from until s.to && n.value == dom && n.kinds and DAY != 0 && found.lastOrNull { it.first < n.pos }?.third?.contains(i) == true } }

    /** 区切り [m] が、並べた日の途中で、シフトを言っていないか。 */
    private fun listItem(m: Int): Boolean = shiftsIn(segs[m]).isEmpty() && endsInDay(m)

    /** [dom] 日を言ったのが [i] 以外の人の話の中だけか。誰の話でもない区切り（「24日の件です。」）で言った日と、[i] が「同じ日に」「その日は」と受けた日（すぐ前の話の日）は、[i] の日でもある。 */
    fun onlyOthers(i: Int, dom: Int): Boolean = segs.filter { dom in daysIn(it) }.let { at -> at.isNotEmpty() && at.all { it.owner?.contains(i) == false } } &&
        segs.indices.none { segs[it].owner?.contains(i) == true && dom in referred(it) }

    private val bySentence: Map<Int, String> = segs.groupBy { it.sentence }.mapValues { (_, ss) -> text.substring(ss.first().from, ss.last().to) }
    /** 文（「。!?」区切り）ごとの中身。 */
    val sentences: List<String> = bySentence.values.toList()

    private fun has(s: Seg, n: Int, kind: Int) = nums.any { it.pos in s.from until s.to && it.value == n && it.kinds and kind != 0 }

    /** 回数 [n] を言った文。 */
    fun sentencesWith(n: Int): List<String> = segs.filter { has(it, n, COUNT) }.map { it.sentence }.distinct().map { bySentence.getValue(it) }

    /** 回数 [n] を言った区切りが、どれもシフトを言っているのに [k] を言っていないか（2 つの決まりの数を AI が入れ違えた行）。[staff] を渡せばその人の話の中だけ。 */
    fun strays(n: Int, k: Int, staff: Int? = null): Boolean =
        segs.indices.filter { mine(it, staff) && has(segs[it], n, COUNT) }.let { at -> at.isNotEmpty() && at.all { s -> shiftsIn(segs[s]).let { it.isNotEmpty() && k !in it } } }

    /** 幅 [days] と回数 [min] を、シフト [k] の話として 1 つの区切りで組にして言ったか（「休みを7日に2回、14日に4回」の 14 と 4）。シフトを言わない区切りは、同じ文の前（無ければ後ろ）のシフトの話。 */
    fun paired(days: Int, min: Int, k: Int): Boolean =
        segs.indices.any { n -> has(segs[n], min, COUNT) && days in windowsIn(segs[n]) && k in borrow(n, ::shiftsIn, backFirst = true) }

    /** 文で言った数える幅 [days] が、シフト [k] を言った区切り（無ければ同じ文の前 → 後ろ）の幅とどれも違うか（2 つの決まりの幅を AI が入れ違えた行）。幅を 1 回言って 2 つのシフトで分けた文（「7日の中に休みを2回、夜勤を1回」）と、文に無い幅（問いに答えた数）は違わない。 */
    fun strayWindow(days: Int, k: Int): Boolean =
        days in windows && segs.indices.filter { k in shiftsIn(segs[it]) }.map { borrow(it, ::windowsIn, backFirst = true) }.let { ws -> ws.isNotEmpty() && ws.all { it.isNotEmpty() && days !in it } }

    /** [cue] の語のある所: 「、」で切った節 [clause]、その節と後ろに続くシフトを言わない区切り [talk]（「連勤は、最大5日」）、文の頭からその節まで [upTo]、[talk] で言った回数 [counts]。 */
    class Cue(val clause: String, val talk: String, val upTo: String, val counts: Set<Int>)

    fun cued(cue: Regex): List<Cue> = segs.indices.mapNotNull { n ->
        val at = cue.find(text.substring(segs[n].from, segs[n].to))?.let { segs[n].from + it.range.first } ?: return@mapNotNull null
        var b = n
        while (b + 1 in segs.indices && segs[b + 1].sentence == segs[n].sentence && shiftsIn(segs[b + 1]).isEmpty()) b++
        val from = text.lastIndexOfAny(STOPS, at) + 1
        val end = text.indexOfAny(STOPS, at).let { if (it < 0) text.length else it }
        Cue(text.substring(from, end), text.substring(from, maxOf(end, segs[b].to)), text.substring(segs.first { it.sentence == segs[n].sentence }.from, end), (n..b).flatMap { countsIn(segs[it]) }.toSet())
    }

    /** シフト [k] を指す語（記号・名前・言い換え、[text] の形）。 */
    fun wordsOf(k: Int): List<String> = (listOf(st.shifts[k].kigou, st.shifts[k].name) + AiInput.SHIFT_SYNONYMS.filter { AiInput.synonymShift(st, AiInput.norm(it)) == k })
        .map(::plain).filter { it.isNotEmpty() }.distinct()

    /** [part] がシフトの語で終わるか（「休み以外」の「以外」がシフトに掛かるかを見る）。 */
    fun endsWithShift(part: String): Boolean = shiftWords.any { part.endsWith(it) }
    /** [part] の終わりのシフトの語（いちばん長いもの。「有休」は「休」ではない）。 */
    fun tailWord(part: String): String? = shiftWords.filter { part.endsWith(it) }.maxByOrNull { it.length }

    /** [part] がシフトの語で始まるか（「今週は6日に夜勤」の「に」のすぐ後ろ）。 */
    fun startsWithShift(part: String): Boolean = shiftWords.any { part.startsWith(it) }
    /** [part] の頭のシフトの語（いちばん長いもの。無ければ null）。 */
    fun headWord(part: String): String? = shiftWords.filter { part.startsWith(it) }.maxByOrNull { it.length }

    /** [shifts] をすべて言い、[staff] を言っている文。無ければ文の全体。ルールの言い方（「まで」「できれば」）を見る範囲。 */
    fun about(shifts: List<Int> = emptyList(), staff: Int? = null): String =
        sentences.filter { p -> shiftsSaid(p).containsAll(shifts) && (staff == null || names(p, staff)) }.ifEmpty { listOf(text) }.joinToString("。")

    private fun mine(n: Int, staff: Int?) = staff == null || !manyPeople || segs[n].owner?.contains(staff) == true

    /** 職員 [i] の話（複数の人を言った文でなければ、文の全体）。 */
    fun talkOf(i: Int): String = if (!manyPeople) text else segs.filter { it.owner?.contains(i) == true }.joinToString("。") { text.substring(it.from, it.to) }.ifEmpty { text }

    /** シフト [k] の話: [k] を言った区切りに、同じ文の、ほかのシフトを言わない前後の区切りを足したもの（「夜勤は、月に4回まで」）。[staff] を渡せばその人の話の中だけ。無ければ [about]。 */
    fun aroundShift(k: Int, staff: Int? = null): String {
        val hit = segs.indices.filter { mine(it, staff) && k in shiftsIn(segs[it]) }
        if (hit.isEmpty()) return about(listOf(k), staff)
        fun free(m: Int, n: Int) = m in segs.indices && segs[m].sentence == segs[n].sentence && mine(m, staff) && shiftsIn(segs[m]).all { it == k }
        return hit.joinToString("。") { n ->
            var a = n; var b = n
            while (free(a - 1, n)) a--
            while (free(b + 1, n)) b++
            text.substring(segs[a].from, segs[b].to)
        }
    }

    /** 数を言った所の向きを見る切り方: 区切りを、1 つの決まり（シフトと回数）を言い終えた後の別のシフトの手前（「遅番は3回まで・休みは2回以上」「夜勤は2回まで休みは2回以上」）でさらに分けたもの。[seg]＝区切りの番号。 */
    private class Piece(val from: Int, val to: Int, val seg: Int)
    private val pieces: List<Piece> by lazy {
        fun counted(a: Int, b: Int) = nums.any { it.pos in a until b && it.kinds and COUNT != 0 }
        segs.indices.flatMap { n ->
            val s = segs[n]; val out = ArrayList<Piece>(); var from = s.from; var p = s.from
            while (p < s.to) {
                val w = shiftWords.filter { text.startsWith(it, p) && p + it.length <= s.to }.maxOfOrNull { it.length } ?: 0
                if (w > 0 && p > from && counted(from, p) && counted(p, s.to) && shiftsSaid(text.substring(from, p)).let { it.isNotEmpty() && shiftsSaid(text.substring(p, p + w)).none(it::contains) }) { out += Piece(from, p, n); from = p }
                p += maxOf(w, 1)
            }
            out + Piece(from, s.to, n)
        }
    }

    private fun saidIn(p: Piece, n: Int) = nums.filter { it.pos in p.from until p.to && it.value == n && it.kinds and COUNT != 0 }

    /** 回数 [n] を言った所（[staff] を渡せばその人の話の中だけ）。[on]（その所の文字が、いま見ている決まりの話か。シフトもグループも言っていなければ null）が合うものだけ: 言っていない所は、同じ文の前 → 後ろ → 前の文に合わせる。
     * 「夜勤は週2回まで、休みは週2回以上」の夜勤の向きを、休みの「以上」で見ない。どこも合わなければ（「夜勤、遅番はそれぞれ週2回まで」の夜勤）全部。 */
    private fun counting(n: Int, staff: Int?, on: (String) -> Boolean?): List<Piece> {
        val all = pieces.indices.filter { mine(pieces[it].seg, staff) && saidIn(pieces[it], n).isNotEmpty() }
        if (all.size < 2) return all.map { pieces[it] }
        val said = pieces.map { on(text.substring(it.from, it.to)) }
        fun same(a: Int, b: Int) = segs[pieces[a].seg].sentence == segs[pieces[b].seg].sentence
        // その人を名指しした文で言っていれば、そこだけを見る（箇条書きの「夜勤は3日続けない」の 3 は、「花子さんの夜勤は月3回まで」の 3 ではない）
        fun named(q: Int) = staff != null && segs.any { it.sentence == segs[pieces[q].seg].sentence && it.own?.contains(staff) == true }
        fun talk(q: Int) = said[q] ?: (q - 1 downTo 0).takeWhile { same(it, q) }.firstNotNullOfOrNull { said[it] }
            ?: (q + 1 until pieces.size).takeWhile { same(it, q) }.firstNotNullOfOrNull { said[it] } ?: (q - 1 downTo 0).firstNotNullOfOrNull { said[it] }
        return all.filter { talk(it) == true }.ifEmpty { all }.let { on -> on.filter(::named).ifEmpty { on } }.map { pieces[it] }
    }

    /** 所 [p] の終わり。「夜勤を2回、休みを1回以上」のように「を…回」で並べた数は、後ろの向きの語も受ける＝並びの終わりまで。 */
    private fun listEnd(p: Piece): Int {
        var q = pieces.indexOfFirst { it.from == p.from && it.to == p.to }
        while (q + 1 < pieces.size && segs[pieces[q + 1].seg].sentence == segs[p.seg].sentence && LISTED_COUNT.containsMatchIn(text.substring(pieces[q].from, pieces[q].to)) &&
            nums.any { it.pos in pieces[q + 1].from until pieces[q + 1].to && it.kinds and COUNT != 0 }) q++
        return pieces[q].to
    }

    /** シフト [k] の話か（[aroundCount] の on）。 */
    fun onShift(k: Int): (String) -> Boolean? = { part -> shiftsSaid(part).let { if (it.isEmpty()) null else k in it } }

    /** 回数 [n] を言った所の文字（[counting]）。「10回以上。15回まで」の 10 と 15 を別々に見る。無ければ null。 */
    fun aroundCount(n: Int, staff: Int? = null, on: (String) -> Boolean?): String? =
        counting(n, staff, on).takeIf { it.isNotEmpty() }?.joinToString("。") { text.substring(it.from, listEnd(it)) }

    /** 回数 [n] を言った所の、その数から後ろ（打ち消しは打ち消す数の後ろに来る: 「5回以上は入れない」）。「は」で切れた区切り（「5回以上は、入れない」）は次の区切りまで。無ければ null。 */
    fun afterCount(n: Int, staff: Int? = null, on: (String) -> Boolean?): String? = counting(n, staff, on).flatMap { p ->
        val s = p.seg
        val open = p.to == segs[s].to && s + 1 in segs.indices && segs[s + 1].sentence == segs[s].sentence && text.substring(segs[s].from, segs[s].to).endsWith("は")
        saidIn(p, n).map { text.substring(it.pos, if (open) segs[s + 1].to else listEnd(p)) }
    }.takeIf { it.isNotEmpty() }?.joinToString("。")

    /** 回数 [n] を言った [staff] の話の見出し: 同じ文の、最初の名前より手前（「夜勤の上限は佐藤6回、山本7回」の「夜勤の上限は」）。数を言っていれば別の決まり＝見出しではない。文の頭が名前なら、すぐ前の、名前も数も言わない文（「夜勤の上限。」）。 */
    fun heading(n: Int, staff: Int, on: (String) -> Boolean?): String = counting(n, staff, on).map { segs[it.seg].sentence }.distinct().joinToString("。") { at ->
        fun start(sentence: Int) = segs.first { it.sentence == sentence }.from
        val from = start(at); val to = found.firstOrNull { it.first >= from }?.first ?: from
        val head = text.substring(from, to)
        when {
            nums.any { it.pos in from until to } -> ""
            head.isNotEmpty() || at == 0 || segs.none { it.sentence == at - 1 } -> head
            else -> {
                fun named(b: Int) = segs.any { s -> s.sentence == b && found.any { it.first in s.from until s.to } }
                fun numbered(b: Int) = segs.any { s -> s.sentence == b && nums.any { it.pos in s.from until s.to } }
                // 見出しの下に 1 行ずつ書いた人（「夜勤の上限。山本4回。佐藤5回」）は、その上の行も見出しの下の行なら、さらに上へ
                var b = at - 1
                while (b - 1 in bySentence && named(b) && numbered(b)) b--
                bySentence.getValue(b).takeIf { !named(b) && !numbered(b) }.orEmpty()
            }
        }
    }

    /** 回数 [n] を言った所（[counting]）の、その数から後ろに、同じ文の、名前もシフトも数も言わない続き（「休みは週2日以上、という決まりはなくなりました」）を足したもの。言い切ったか（取り消し・尋ねる形ではないか）を見る。[lead] なら、すぐ前の同じ形の区切り（「第1週は、」）も足す。 */
    fun countTail(n: Int, staff: Int?, on: (String) -> Boolean?, lead: Boolean = false): String = counting(n, staff, on).joinToString("。") { p ->
        fun bare(m: Int) = m in segs.indices && segs[m].let { it.sentence == segs[p.seg].sentence && shiftsIn(it).isEmpty() && countsIn(it).isEmpty() }
        var a = p.seg; if (lead && p.from == segs[a].from) while (bare(a - 1)) a--
        var m = p.seg
        if (p.to == segs[m].to) while (bare(m + 1) && segs[m + 1].own == null) m++
        text.substring(if (a == p.seg) p.from else segs[a].from, if (m == p.seg) p.to else segs[m].to)
    }

    /** 回数 [n] を言った所の文字（[aroundCount] と違い、誰の話・どのシフトの話かは問わない）。 */
    fun countPlaces(n: Int): List<String> = pieces.filter { saidIn(it, n).isNotEmpty() }.map { text.substring(it.from, it.to) }

    /** 期間の決まりの [days]（幅）と [min]（回数）を、シフト [k] の話の別々の所で言っているか（「7日間に休み1回以上、14日間に休み3回以上」の 7 と 3）: [min] を言った所の幅（無ければ同じ文の前・後ろの幅）が、どれも [days] ではない。 */
    fun strayPair(days: Int, min: Int, k: Int): Boolean = days in windows && counting(min, null, onShift(k)).map { p -> borrow(p.seg, ::windowsIn, backFirst = true) }.let { ws -> ws.isNotEmpty() && ws.all { it.isNotEmpty() && days !in it } }

    /** 職員 [i] を名指しした所で言った、シフト [k] の回数（「夜勤は月4回まで、佐藤さんだけ6回まで」の佐藤の 6）。[n] をそこより前の、誰の名前も無い所だけで言っていなければ空。 */
    fun ownCounts(i: Int, k: Int, n: Int): Set<Int> {
        val own = pieces.filter { segs[it.seg].own?.contains(i) == true && onShift(k)(text.substring(it.from, it.to)) != false && nums.any { m -> m.pos in it.from until it.to && m.kinds and COUNT != 0 } }
        val at = pieces.filter { saidIn(it, n).isNotEmpty() }
        if (own.isEmpty() || at.isEmpty() || at.any { p -> segs[p.seg].own != null || p.from > own[0].from }) return emptySet()
        return own.flatMap { p -> nums.filter { it.pos in p.from until p.to && it.kinds and COUNT != 0 }.map { it.value } }.toSet()
    }

    /** 職員 [i] を、文で除いているか: 名前がどれも「〜以外」「〜じゃなくて」「〜を除く」の形で出てくる（「佐藤さんと山本さん以外」のように並べた名前も）。 */
    fun excluded(i: Int): Boolean = i in replaced || found.indices.filter { i in found[it].third }.let { at -> at.isNotEmpty() && at.all { n ->
        var m = n
        while (m + 1 < found.size && afterName(found[m].second).let { r -> NAME_LINK.find(r)?.let { text.length - r.length + it.value.length == found[m + 1].first } } == true) m++
        NOT_THEM.containsMatchIn(afterName(found[m].second)) } }

    /** [excluded] のうち、代わる前の人（「山本さんの代わりに佐藤さんが夜勤、山本さんは10日休み」の山本）ではない人。 */
    fun shutOut(i: Int): Boolean = i !in replaced && excluded(i)

    /** [s] のシフトの語 [at] のうち、「〜以外」「〜じゃない日」「〜を入れない日」の形で除くと言ったものの番号（「夜勤と遅番以外」「夜勤でも休みでもない」は両方）。 */
    private fun offAt(s: String, at: List<Word>): List<Int> = at.indices.filter { n ->
        var b = n; while (b + 1 < at.size && OFF_LINK.matches(s.substring(at[b].to, at[b + 1].from))) b++
        OUTSIDE.containsMatchIn(s.substring(at[b].to)) }

    /** 文で（[staff] を渡せばその人の話の中だけで）、除くと言ったシフト（[offAt]）。 */
    fun off(staff: Int?): Set<Int> = (if (staff == null || !manyPeople) sentences else spans(staff).ifEmpty { sentences }).flatMap { s -> shiftsAt(s).let { at -> offAt(s, at).map { at[it].k } } }.toSet()

    /** 職員 [i] の話を、続いた区切りはつないだまま（「夜勤、遅番以外」を切らない）。 */
    private fun spans(i: Int): List<String> {
        val own = segs.indices.filter { segs[it].owner?.contains(i) == true }
        val heads = own.filter { n -> n - 1 !in own || segs[n - 1].sentence != segs[n].sentence }
        return heads.map { a -> text.substring(segs[a].from, segs[own.last { b -> heads.none { it in a + 1..b } }].to) }
    }

    /** 期間の決まりのシフト [k] を、回数 [min] を言った文でどれも除くと言っているか（＝そのシフトの無い日を数える話）。そのとき、その文で除いたシフト。違えば空。 */
    fun outside(k: Int, min: Int, on: (String) -> Boolean = { true }): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (s in sentencesWith(min).ifEmpty { sentences }.filter(on)) {
            val at = shiftsAt(s); val off = offAt(s, at)
            if (at.indices.any { at[it].k == k && it !in off }) return emptySet()
            if (off.any { at[it].k == k }) off.forEach { out += at[it].k }
        }
        return out
    }

    /** 名前がどれも除いた人か（「佐藤さん以外は遅番を月3回まで」）。 */
    fun allExcluded(): Boolean = found.isNotEmpty() && found.flatMap { it.third }.all(::excluded)

    /** 回数を言った所ごとの、名前で言った人（同じ文の前の名前を受ける。無ければ空）・シフト・文字。同じ姓の 2 人のどちらかの話は入れない（ルールの書き落としを見る [AiMeaning.missed]）。 */
    class Count(val staff: Set<Int>, val shifts: Set<Int>, val text: String)
    fun counted(): List<Count> = pieces.filter { p -> nums.any { it.pos in p.from until p.to && it.kinds and COUNT != 0 } }.mapNotNull { p ->
        val own = (segs[p.seg].own ?: segs.subList(0, p.seg).lastOrNull { it.sentence == segs[p.seg].sentence && it.own != null }?.own).orEmpty()
        if (own.size > 1 && own !in lists) null else Count(own, shiftsSaid(text.substring(p.from, p.to)), text.substring(p.from, listEnd(p))) }

    /** 名前で言った人（同じ姓の 2 人のどちらか・除いた人は入れない）。 */
    fun people(): Set<Int> = found.map { it.third }.filter { it.size == 1 || it in lists }.flatten().toSet().filterNot(::excluded).toSet()

    /** 職員 [i] と並べて言った人たち（「佐藤さんと山本さん」「佐藤さんか山本さん」）。 */
    fun beside(i: Int): Set<Int> = (lists.filter { i in it } + orStaff.map { it.third.who }.filter { i in it }).flatten().toSet()

    /** 「か・または」でつないだ人たちが、どれも [who] に入っているか。 */
    fun orListed(who: Set<Int>): Boolean = orStaff.any { who.containsAll(it.third.who) }

    /** 文の名前が [i] 1 人に決まらないとき（名簿に佐藤さんが 2 人いて「佐藤さんは24日休み」）、当てはまる人たち。[i] に決まる名前を言っていれば空。 */
    fun namesakes(i: Int): Set<Int> = if (EVERY_ONE.containsMatchIn(text)) emptySet() else
        namesIn(text, skip).filter { i in it.third }.let { at -> if (at.isEmpty() || at.any { it.third.size == 1 }) emptySet() else at.flatMap { it.third }.toSet() }

    /** 職員 [i] の名前の字が、文では別の人の名前（「佐藤直美です」の佐藤は、佐藤花子ではない）の中にしか出てこないか。 */
    fun onlyInOthers(i: Int): Boolean {
        val name = AiInput.fold(st.staff[i].name)
        val at = (0..name.length - 2).map { name.substring(it, it + 2) }.distinct().flatMap { w -> generateSequence(text.indexOf(w).takeIf { it >= 0 }) { p -> text.indexOf(w, p + 1).takeIf { it >= 0 } }.toList() }
        return at.isNotEmpty() && at.all { p -> found.any { p >= it.first && p + 2 <= it.second && i !in it.third } }
    }

    /** [part]（[text] の一部）のすぐ後ろが「?」か（[sentences] は文の終わりの記号を持たない）。 */
    fun questioned(part: String): Boolean = part.isNotEmpty() && text.indexOf(part).let { it >= 0 && text.getOrNull(it + part.length) == '?' }

    /** 決まりを言った最後の文（[holds]）のすぐ後ろに続く、シフトも、人の回数も言わない文（「やっぱり今のは取り消して」「ただし、人が足りない日は入れてもいい」）＝直前の決まりの続き。 */
    fun trailing(holds: (String) -> Boolean): List<String> = sentences.indexOfLast(holds).let { at ->
        if (at < 0) emptyList() else sentences.drop(at + 1).takeWhile { s -> shiftsSaid(s.replace("連休", "□□")).isEmpty() && !(names(s) && COUNTED.containsMatchIn(s)) } }

    class Word(val k: Int, val from: Int, val to: Int)
    /** [part] に出てくるシフトの語（長い語から）。 */
    fun shiftsAt(part: String): List<Word> {
        val out = ArrayList<Word>(); var p = 0
        while (p < part.length) {
            val w = if (!wish && p > 0 && AiInput.WORK_DAYS.find(part, p - 1)?.range?.first == p) null else shiftWords.filter { part.startsWith(it, p) }.maxByOrNull { it.length }
            if (w != null) shiftsSaid(w).singleOrNull()?.let { out += Word(it, p, p + w.length) }
            p += w?.length ?: 1
        }
        return out
    }

    private val dayNames = (st.shifts.flatMap { listOf(it.kigou, it.name) } + st.groups.flatMap { listOf(it.kigou, it.name) } + st.staff.map { it.name })
        .map(::plain).filter { WEEKDAY.containsMatchIn(it) }.distinct().sortedByDescending { it.length }

    /** [part]（[text] の一部）で曜日を言っているか。シフト・グループ・職員の名前の中の語（「平日日勤」）は数えない。 */
    fun weekday(part: String): Boolean = WEEKDAY.containsMatchIn(dayNames.fold(part) { t, w -> t.replace(w, "□") })

    /** [part] に職員の名前（2 文字の連なり）が出てくるか。[i] を渡せばその人だけを見る。 */
    fun names(part: String, i: Int? = null): Boolean = st.staff.indices.any { s ->
        (i == null || s == i) && AiInput.fold(st.staff[s].name).let { n -> n.length >= 2 && (0..n.length - 2).any { part.contains(n.substring(it, it + 2)) } }
    }
    /** [part] の中で、職員の名前（2 文字の連なり）が最初に出てくる所。 */
    fun nameAt(part: String): Int? = st.staff.flatMap { p -> AiInput.fold(p.name).let { n -> (0..n.length - 2).map { part.indexOf(n.substring(it, it + 2)) } } }.filter { it >= 0 }.minOrNull()

    private companion object {
        const val DAY = 1
        const val COUNT = 2
        const val WINDOW = 4
        const val KANJI = "一二三四五六七八九"
        fun numeral(c: Char) = c.isDigit() || c in KANJI || c == '十'
        fun digit(c: Char): Int? = (KANJI.indexOf(c) + 1).takeIf { it > 0 }
        val NUM = Regex("\\d+|[一二三四五六七八九十]+")
        val WEEKDAY = Regex("[月火水木金土日]曜|土日|(?<![今来先])週末|平日")
        // 「2交代の夜勤」の 2 は勤務の形の名前（日付でも回数でもない）
        val OTHER_UNIT = Regex("^(人|名|泊|時|分|年|歳|才|階|番|号|%|割|倍|円|点|位|枚|個|件|班|組|病棟|棟|課|係|部|チーム|か月|ヶ月|ヵ月|カ月|ケ月|か所|ヶ所|交代|交替|[〜~、,-]\\d{1,2}日間)")
        val COUNT_UNIT = Regex("^(回|度|連勤|連休|連続|つ|コマ)")
        val SPAN_TAIL = Regex("^(に|で|の中|のなか|のうち|の間|のあいだ|の内|以内|ごと|毎|おき|あたり|当たり)")
        // 「7日あたり2回」は数える幅。「25日あたり休みたい」（そのころの日）は幅ではない＝後ろに数があるときだけ
        // 「7日の間に2回」も幅。「9日から15日の間に1日」の 15 は日付（[OF_RANGE] で先に見る）
        val WINDOW_TAIL = Regex("^(の中|のなか|のうち|以内|ごと|毎|おき|(の間|のあいだ|の内)(?=(?:に|で|は|には|では)?、?[^。、]*[\\d一二三四五六七八九十]+(回|度|日))|(あたり|当たり)(?=[^。、]*[\\d一二三四五六七八九十]+(回|度|人|日|つ))|[にで][\\d一二三四五六七八九十]+(回|度))")
        val LISTED_LAST = Regex("^(?:連続|続け|連休|ほど|くらい|ぐらい|程度|ずっと)")
        val RUN_TAIL = Regex("^(連続|続け|連勤|連休)")
        val TIME_BEFORE = Regex("\\d:$")
        val TIME_AFTER = Regex("^:\\d")
        val HONORIFIC = Regex("^(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)")
        val SUBJECT_MARK = Regex("^(は|が|も|って|:|=|→|、|,|には|にも|では|とも|[】\\])〕>]|です(が|けど)|なんです(が|けど)|だけど|について|に関して|の件|(?:から|より)(?=、|連絡|の(希望|連絡|依頼|申し出)|\\d(?!日?間?(?:早|遅|前|後|多|少|長|短))))")
        // 伝えた人（[relays]）: 名前と次の名前の間、文の終わりの「と聞きました」、次の人の話の頭
        val RELAY_FROM = Regex("(?:から|より)[、,]?")
        val RELAY_SAID = Regex("(?:が|は|も)[、,]")
        val HEARD = Regex("と(?:言|いっ|聞|申|伝|のこと)|そうです|だそう")
        val OWN_TALK = Regex("^(?:は|が|も|\\d|の?お?休み|の?希望)")
        val CALLED = Regex("^(?:から|より)も?(?:お|ご)?(?:電話|連絡|相談|メール|line|伝言|話|申請|要望|依頼|希望)(?:が|で|を|も|は)?(?:あり|あっ|来|きま|きて|もら|いただ|頂|受けま|受けて|です|でした|。|、|:|$)")
        // 名前の後ろが、その人の話ではない形（[subject]・[beside]）: [MENTIONED]＝場所・相手（「佐藤病院へ」「山本さん宅へ」「佐藤さんの代わりに」）、[BESIDE]＝わけ・相手、[OWN_NOUN]＝「の」の後ろでも本人の話
        val MENTIONED = Regex("^(?:[のにをへと宅家]|から|より|方面|まで|出身|病院|市|駅|県|港|行き)")
        val BESIDE = Regex("^(?:と(?!\\d)|には|に(?:代わ|替わ|かわ|頼|聞|確認|伝え|連絡|教わ|言わ)|が[^、。\\d]*?(?:ので|ため|だから|の\\d)|は[^、。\\d]*?(?:です|ます|だ|た)(?:が|けど|けれど))")
        // [BESIDE] のほかの、わけの中の相手（[companion]）と、場所・病院の名前（[placed]。敬称の無い名前だけ）
        val COMPANION = Regex("^(?:(?:[をへ]|に(?=会|付き添|付添|頼|言われ|誘|呼ば|渡|教え|確認|相談|引き?継|申し?送|送|届|迎え|同行|代わ|替わ|かわ|借り|返))(?!お?願い)[^、。\\d]*?|と\\d{1,2}日に[^、。]*?)(?:ので|ため|だから|ますから|ですから)")
        val OTHER_DAY = Regex("前日|前の日|前夜|前の晩|翌日|次の日|連続|曜")
        val THEIR_SHIFT = Regex("^(?:は|も|が)([^、。]*?)(?:なので|のため|だから|ですから)(.*)")
        val PLACE = Regex("^(?:総合|中央|記念)?(?:病院|医院|クリニック|診療所|内科|外科|眼科|歯科|整形|皮膚科|耳鼻科|小児科|産婦人科|薬局|大学|高校|駅|市|県|町|空港|港|ホテル|温泉|旅行|出張|観光|方面|行き)" +
            "|^(?:に|へ|まで)(?:行(?!って(?:もら|いただ|頂|くだ|下さ))|帰|旅行|出張|遊び|住|引っ?越|向か|滞在|泊|観光)|^で(?:法事|葬|結婚式|試験|学会|検査|受診|手術)")
        val OWN_NOUN = Regex("^(?:[\\d一二三四五六七八九十]|日|数|希望|分(?![のもを])|シフト|予定|勤務|件|うち|中[かでの]|誰|だれ|どちら|どっち|いずれ|どれ|両|全員|みんな|皆|ひとり|順(?:番|[でにはと、]|$))")
        val LISTED_FIRMLY = Regex("(?:さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)(?:と|や|及び|および|&|・|/|も)|[・/&]")
        val BARE_LEAD = Regex("(?:[はがにのもをへ、,:。()「『【\\[ ]|の?(?:[0-9二三四五]人|両名|両方|皆|みんな)(?:とも)?|とも|それぞれ|どちら|ともに|共に|一緒|いっしょ|(?:今|来)(?:月|週)|(?:次|今度)の|毎週|毎月|(?:お|ご)?希望|→|⇒|➡)*")
        val STRONG_GAP = Regex("(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?(と|や|及び|および|&)")
        val WEAK_GAP = Regex("(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?[、,・]?")
        // 代わる言い方（[replaced]）: 名前と名前の間（「の代わりに」「じゃなくて」と、間の日付）、「Aから B に変更」「A の9日の夜勤を B に変更」
        val FROM_WORDS = setOf("から", "より")
        val SWAP_GAP = Regex("^((?:の(?:代わり|替わり|代り|かわり)(?:に|で)?|[にと](?:代わって|替わって|代わり|かわって)|(?:じゃ|では)(?:な|無)(?:くて|く)|で(?:な|無)くて?)[、,]?)(?:(?:\\d{1,2}[月/])?\\d{1,2}日?(?:は|に|の)?[、,]?)?$")
        val SWAP_OBJECT = Regex("^の[^、。]*を$")
        //   「夜勤は山本さんの予定でしたが、直美さんにお願いしました」「山本→直美」と、代わって入る人が主語の形（「山本さんの夜勤を直美さんが代わります」「直美さんが山本さんの夜勤を代わります」）
        val SWAP_PLAN = Regex("^の予定(?:です|でした|だった|だ)(?:が|けど|けれども?)[、,]?$")
        val SWAP_ARROWS = setOf("→", "⇒", "➡", "->", "=>")
        val TAKES = Regex("^(?:が|も|で)(?:代わ|替わ|かわ|引き受け)(?!って(?:ほし|欲し|くだ|下さ))")
        val GIVEN_UP = Regex("^の[^、。]*?を(?:代わ|替わ|かわ|引き受け)(?!って(?:ほし|欲し|くだ|下さ))")
        val SWAP_TO = Regex("^[にへ](?:変更|変え|代え|替え|かえ|交代|交替|振り|回し|お願い|頼)")
        val SWAP_DONE = Regex("^[にへ](?:変更|変えて|代えて|替えて|かえて|交代|交替)(?:します|しました|いたします|して|になりました|になります|です|で|を)*(?:お願い(?:します|いたします|致します|したいです)?|ください|下さい|ほしいです|欲しいです)?(?=$|[、。])")
        // 見出しのすぐ手前の日（「9日：休み 山本」）
        // 下の行に掛かる見出しの行（[titles]）
        val TITLE_LINE = Regex("[■□●○◆◇▼▽▲△★☆◎※#*・【\\[〔《(〈<=~-]*[^、。]{1,16}?(?:日|者|人|方|分|希望|ng|不可|無理|×|取り?消し?|キャンセル|なし|一覧|リスト)[:】\\]〕》)〉>=~-]*")
        val DAY_LEAD = Regex("(?:\\d{1,2}[月/])?\\d{1,2}日?(?:\\([月火水木金土日]\\))?[はの:]?[、,]?$")
        // 見出しのシフトの後ろ（「休み希望者：」「夜勤の人→」）
        val RULED = Regex("(^|[\\n。])[ \\t　]*[=~_*ー─━―—－＝～〜＊\\-]{2,}[ \\t　]*([^\\n。=~_*─━―—－＝～〜＊\\-]{1,16}?)[ \\t　]*[=~_*ー─━―—－＝～〜＊\\-]{2,}[ \\t　]*(?=$|[\\n。])")
        val RULED_ONCE = Regex("(^|[\\n。])[ \\t　]*([=~_*ー─━―—－＝～〜＊\\-])[ \\t　]*((?!\\d)[^\\n。=~_*─━―—－＝～〜＊\\-]{1,16}?)[ \\t　]*\\2[ \\t　]*(?=$|[\\n。])")
        val WORK_HEAD = Regex("^(?:出勤|出社)(?=(?:希望)?(?:者|の?方|の?人|の?日|一覧|リスト)?(?:[:→⇒➡。】\\]〕》)」』〉>]|は))")
        val HEAD_TAIL = Regex("^(?:の?ご?希望|の?お願い|の?予定|し?たい(?=日|人|方))?(?:者|の?方|の?人|の?日|一覧|リスト)?")
        val OFF_HEAD = Regex("^(?:休暇|休む(?=日|人|方)|オフ|off)(?=(?:の?ご?希望)?(?:者|の?方|の?人|の?日|一覧|リスト)?(?:[:=→⇒➡。】\\]〕》)」』〉>]|$))")
        val HEAD_LEAD = Regex("(?:(?:(?:\\d{1,2}|今|来)月分?の?)?ご?希望の?|(?:\\d{1,2}|今|来)月分?の?)$")
        val SUBJECT_NOUN = Regex("^[のにを]?(希望|分の|予定|シフト|勤務|[\\d一二三四五六七八九十]+(?:日?(?:と|、|,|・|や|から|〜|~|-)[\\d一二三四五六七八九十]+)*(日|/|月))")
        // 日で言い終えた文の終わり（「11日、18日です」「…でお願いします」）と、日と日の間が人の名前だけの形（「は山本さん、」）の、名前の手前・後ろ
        val TOLD_END = Regex("[)\\]]*(?:希望)?(?:です|でした)?(?:で|を)?(?:お願い.*|よろしく.*|希望.*)?")
        val BARE_GAP = Regex("(?:は|が|に|[:→⇒➡])?")
        val MARKED = charArrayOf(':', '→', '⇒', '➡')
        val NAME_GAP = Regex("(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?(?:が|で|は|と)?[、,・]")
        val MONTH_HEAD = Regex("\\d{1,2}[月/]$")
        /** 日の見出し（「9日」「9日(火):」「12/9」）。 */
        val DAY_TOPIC = Regex("^(?:(?:(?:\\d{1,2}月)?\\d{1,2}日|\\d{1,2}/\\d{1,2}(?!\\d))(?:\\([月火水木金土日]\\)|[月火水木金土日]曜日?)?[と、・]?)+[は:]")
        val DAY_TITLE = Regex("(?<![\\d/月第])(?:(?:\\d{1,2}月)?\\d{1,2}日|\\d{1,2}/\\d{1,2}(?!\\d))(?:\\([月火水木金土日]\\))?:?")
        val LEADING_DAYS = Regex("^(?:(?:\\d{1,2}[月/])?\\d{1,2}日?(?:\\([月火水木金土日]\\))?(?:から|まで|[はにのと、・〜~])*)+")
        val NUMBER_HEAD = Regex("^\\d[、,・.]\\d{1,2}日")
        val ENDS_IN_DAY = Regex("(\\d日?|\\))$")
        val TOLD_TAIL = Regex("(希望)?(です|でお願いします|で|だ|なので|(?:です?|だ)?(?:が|けど|けれども?|し))?[・【\\[〔《(]*")
        // 日のすぐ後ろで名前を言い切った形（「夜勤は24日が山本さん、25日が佐藤さんです」）: [DAY_BEFORE]＝名前の手前、[NAME_SAID]＝名前の後ろ
        val END_EDGE = Regex("^\\d{1,2}日?(?:\\([月火水木金土日]\\))?(?:まで|以前|以[降後](?=[、。]|$))")
        val NOT_ASKED = Regex("^(?:の(?:\\d|次|翌|前)|の?(?:代わり|替わり|代り|かわり)|[がを](?:取れ|とれ)(?:ない|ません|なく)|なら|だったら|の場合|(?:に|で)?も(?:大丈夫|いい|良い|よい|可|ok|構|かまい|でき|入れ))")
        val PERSON_END = Regex("(?:\\d日?|曜日?|[)\\]]|さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長|全員|みんな|人|両方|希望)$")
        // 日とシフトを言い切って、次の話へ続ける終わり
        /** 日付 1 つと、その助詞（「6日は」「6日(日)」）。 */
        val ONE_DAY = Regex("^(?:\\d{1,2}[月/])?\\d{1,2}日?(?:\\([月火水木金土日]\\))?[はがに]?")
        /** 名前のすぐ手前の、並べた日（「24日が」「5日、6日(」）。 */
        val SPLIT_DAYS = Regex("\\d{1,2}日?(?:\\([月火水木金土日]\\))?(?:[と、,・や]\\d{1,2}日?(?:\\([月火水木金土日]\\))?)*[はがにの:(→]?$")
        /** 名前の後ろから日までの、日を説明する言い方（「直美さんが休む9日」「山本さんの夜勤の日(9日」。「山本さんが希望する9日」は本人の希望）。 */
        val RELATIVE = Regex("^(?:が|の)(?![^、。,]*希望)[^、。,]*?(?:[うくすつぬふむゆるぐずづぶ]|ない|の日\\()$")
        /** 範囲の始まり（「16日から旅行で」「16日より」「16から」）。 */
        val STARTED = Regex("\\d{1,2}(?:日[^。、,\\d]{0,12}?)?(?:から|より)")
        // [DayUnit.was]・[DayUnit.work]: 今の予定として言って「〜が、」で受けた形、後ろのシフトを頼む形、「残りは」、「出勤は10日」の手前
        val AS_NOW = Regex("(?:です|でした|だった|だ|[にと]なって[いお](?:ます|る|ります)|[がにと]?(?:入って|組まれて|ついて)[いお](?:ます|る|ります)|の?予定(?:です|でした)?)(?:が|けど|けれども?|のに)$")
        val ASKED_FOR = Regex("^(?:を(?:ください|下さい|いただ|頂|もら|お?願|取(?!り?消|り?やめ|り?下げ)|と[らりれっ]|ご?希望|ほし|欲し|入れて|つけて|付けて)|が(?:ほし|欲し|いい|良い|よい|希望)|に(?:して(?:くだ|下さ|もら|いただ|頂|ほし|欲し)|したい|なりたい)|たい|でお?願い|ご?希望)")
        val OTHER_PEOPLE = Regex("(?:残り|のこり|ほか|他|あと)(?:の(?:人|方|メンバー|職員|スタッフ|みんな|皆|全員|[\\d一二三四五六七八九]人)(?:たち|達)?)?(?:は|も)")
        val WORK_TOPIC = Regex("(?:^|[^一-龥ぁ-んァ-ヶーa-z0-9])(?:出勤|出社|勤務|仕事)(?:可能|できる|出来る|希望)?の?日?[はが:→]$|[、,。/;:](?:出勤|出社)日?$")
        val WORK_BARE = Regex("(?:出勤|出社)日?")
        val SAID_OUT = Regex("^(?:希望|シフト|勤務)?(?:です|で|に|を|が(?:いい|良い|よい)です?|に?して|と|でお願いします|をお願いします|お願いします|にしてください|でお願いいたします|お願いいたします|入ります|に入ります|入って(?:もらい|頂き|いただき)ます|とします|にします|希望です|です(?:ので|から))?[、,]?$")
        val TURN_TAIL = Regex("(?:希望)?(?:で|なので|(?:です|だ|なんです|なんだ)?(?:けど|けれども?)|(?:です|だ|なんです|なんだ)(?:が|し))$")
        val BUT = Regex("(?:です|だ)(?:が|けど|けれども?)$|けど$")
        val PHONE = Regex("(?<!\\d)\\d{2,4}-\\d{2,4}-\\d{3,4}(?!\\d)|(?:内線|電話|tel|fax|(?<![a-z])no\\.?|番号)[:.はの]*\\d+(?:-\\d+)*(?![\\d日/月-])")
        val NEXT_DATE = Regex("^(?:\\d{1,2}/\\d{1,2}日?|(?:\\d{1,2}月)?\\d{1,2}日)(?!間|まで|から|以|目)")
        val DAY_BEFORE = Regex("(\\d日?|曜日?|\\))(?:だけ|のみ)?(が|は|に|:|→|⇒|➡)?$")
        // 名乗り（「山本です。」「山本と申します」）と、呼びかけ（「佐藤さん、お疲れ様です」）
        val HOLDER = Regex("^(?:は|も|、|,|です|でございます|と申します|と言います|といいます|$)")
        val GIVER = Regex("^(?:は|の|、)")
        val TOPIC = Regex("^(?:は|も|が)")
        // 「代わってもらえませんでした」（「もらえませんか」は頼む形）
        const val DECLINED = "[えけ](?:な(?!い(?:です|でしょう)?か)|ませ(?!んか|んでしょう)|ず)"
        const val ASKED_TO = "[^、。]*?(?:(?:もら|いただ|頂)(?!$DECLINED)|くれ(?!な(?!い(?:です|でしょう)?か)|ませ(?!んか|んでしょう)))"
        // 頼んだわけ・済んだ話（「16日の日勤を花子さんにお願いしたので」）。「11日の休みは山本さんにお願いします」は違う
        val EXPLAINED = Regex("^[^。]*?(?:ので|ため|から(?=、|$|。)|ました|した(?=$|[。、])|んだ(?=$|[。、])|て(?:あり|い|お)(?:ま|る))")
        val WITH = Regex("^と(?!言|いう|いっ|思|の(?!2人|二人))")
        val WRITER = Regex("^(?:です|でございます|と申します|と言います|といいます|より)(?=$|[。!?、,])")
        val GREETED = Regex("^[、,。!]?(?:いつも|お疲れ|おつかれ|お世話|こんにち[はわ]|こんばん[はわ]|おはよう|すみません|すいません|失礼(?:し|いた)|夜分)")
        val NAME_SAID = Regex("^((です|でした|で|だ|に)(?=$|[、。!?])|[にで]?お願い(?!され|しな|しませ)|に頼(?=み|ん|む)|になり|となり|に(?:代わ|替わ|かわ|変わ|交代)$ASKED_TO)")
        val SENT_IN = Regex("^に(?:入っ|はいっ|出て|担当し|勤務し|つい|就い)$ASKED_TO")
        val WEEK_HEAD = Regex("(?:第([1-6一二三四五六])週目?|([1-6一二三四五六])週目)(?:は|に|で|も)?$")
        // 「月8日休みたい」「週2日休み」の月・週も回数の頭（「12月8日」「今月8日」「来週3日」は日付）
        val COUNT_HEAD = Regex("((?<![\\d一二三四五六七八九十])月に|(?<![\\d一二三四五六七八九十今来先翌同前毎当])(?<!次の)月|毎月|毎週|週に|(?<![\\d一二三四五六七八九十今来先翌同隔毎第])週|第[1-6一二三四五六]週目?(は|に|で|も)?|[1-6一二三四五六]週目(は|に|で|も)?|(?<=[人名週月日回度間])(ごとに|あたり|当たり|につき)|合計|最大|最長|最高|最低|最少|少なくとも|多くても?|連勤[はがをも]|週休)$")
        val COUNT_TAIL = Regex("^(以上|以下|未満|ほど|くらい|ぐらい|分|ずつ|交代|交替|ほしい|欲しい|は?必要(?!な(?!の[でに]|んで)|が|書類|事項)|確保|取得|取りたい|とりたい|は欲しい|はほしい|は確保)")
        val DATE_TAIL = Regex("^(は|に|と|、|,|・|や|から|より|以降|以前|\\()")
        // 並べた日の最後（「12日と13日の夜勤」の 13）も日付
        val LIST_HEAD = Regex("\\d日(と|、|,|・|や)$")
        // 日付を並べた・範囲で言った後ろの「のうち」「のどちらか」（[pick]）: [LIST_LINK]＝並べた日とその後ろのつなぎ（[RANGE_LINK] は範囲）、[OF_TAIL]＝最後の日の後ろ、[OF_HEAD]＝最後の日から、選ぶ日数の手前まで、[LIST_AHEAD]＝後ろにまた日付が並ぶ（選ぶ日数ではない）
        val LIST_LINK = Regex("(?:[\\d一二三四五六七八九十]{1,3}[月/])?[\\d一二三四五六七八九十]{1,3}(?:日?(?:\\([月火水木金土日]\\))?(と|、|,|・|や|か|または|もしくは|から|〜|~)|日(?:\\([月火水木金土日]\\))?|\\([月火水木金土日]\\))")
        val RANGE_LINK = setOf("から", "〜", "~")
        val EITHER_LINK = setOf("か", "または", "もしくは")
        val LIST_AHEAD = Regex("^日?(と|、|,|・|や|か|または|もしくは|から|〜|~)[\\d一二三四五六七八九十]")
        val DATES_AHEAD = Regex("^日(?:と|・|や)\\d{1,2}日")
        val OF_TAIL = Regex("^(まで)?の(うち|中|なか)")
        val OF_RANGE = Regex("^(まで)?の(うち|中|なか|間|あいだ|内)")
        val OF_HEAD = Regex("(?:[\\d一二三四五六七八九十]{1,3}[月/])?[\\d一二三四五六七八九十]{1,3}日?(?:\\([月火水木金土日]\\))?(まで)?(の(うち|中|なか|間)(の|で|に|は|から)?、?(どちらか|どっちか|いずれか|どれか|どこか)?|(の|、)?(どちらか|どっちか|いずれか|どれか|どこか))(の|で|に|、)?")
        val IN_HEAD = Regex("(?:[\\d一二三四五六七八九十]{1,3}[月/])?[\\d一二三四五六七八九十]{1,3}日?(?:\\([月火水木金土日]\\))?(まで)?(で|に|、|の範囲で|までに)")
        val DUE = Regex("^日?までに(?!し|す|お願い)")
        // 残りの休みの日数（「有給が2日残っている」「残り2日の有給」）と、書類の日付（「提出日：12/1」）
        val LEAVE_LEFT = Regex("(?:有給|有休|年休|休暇|代休|振休|公休|休み)(?:が|は|も)?(?:あと|まだ|残り)*$")
        val LEFT_OVER = Regex("^日(?:分|間)?(?:も|しか|ほど|だけ)?(?:残っ|残り(?!は|の日|も|\\d|お?任せ|おまかせ|全部|すべて|出勤|勤務)|残る|余っ|余り|あまっ|溜まっ|貯まっ)")
        val LEFT_HEAD = Regex("(?:残り|のこり|残った|余った)$")
        val OF_LEAVE = Regex("^日(?:分|間)?の?お?(?:有給|有休|年休|休暇|代休|休み)")
        val PAPER_DATE = Regex("(?:提出|受付|受理|記入|作成|記載|送信|発行|(?<!有給|有休|休み|休暇|年休|代休|振休|公休)(?:申請|届出|届け出))(?:年月日|日付?):?$|(?:提出|受付|受理|記入|作成|記載|送信|発行|締め?切り?|〆切?り?|期限):$|(?:締め?切り?|〆切?り?|期限)日?は?$")
        val ONLY_ON = Regex("(?:(?<![0-9])([0-9]{1,2})日(?:だけ|のみ)(?:は|が|を|に)?|(?:ただし|但し|でも|だけど|けど)、?([0-9]{1,2})日(?:は|が|を|に)?)、?$")
        val DATED_DOW = Regex("(?<![0-9/月])(?:([0-9]{1,2})[/月])?([0-9]{1,2})日?(?:\\(([月火水木金土日])(?:曜日?)?\\)|(?<=日)の?([月火水木金土日])曜)")
        val APPLIED = Regex("申請|届")
        val APPLIED_DAYS = Regex("(?:申請|届出|届け出)(?:年月日|日付?):?(?:(?:[0-9]{1,2}[/月])?[0-9]{1,2}日?(?:\\([月火水木金土日祝]+\\))?(?:[、,・と〜~]|から|まで)*)+")
        val ANY_DATE = Regex("[0-9]{1,2}(?:日|/[0-9]{1,2})")
        val BY_HEAD = Regex("(?:[\\d一二三四五六七八九十]{1,3}[月/])?[\\d一二三四五六七八九十]{1,3}日?(?:\\([月火水木金土日]\\))?(で|から)")
        // 「のうち」を言わない形で、日数に見えて日数ではない「N日」の続き
        val TIGHT_HEAD = Regex("(?:\\d{1,2}/\\d{1,2}|(?:[\\d一二三四五六七八九十]{1,3}[月/])?[\\d一二三四五六七八九十]{1,3}日)(?:\\([月火水木金土日]\\))?(?:まで)?、?")
        val NOT_COUNT = Regex("^日(?:目|ずつ|中|おき|前|後|早|遅|まで|以[降後前]|[\\d一二三四五六七八九十])|^[回度](?:目|ずつ)")
        val PLAIN_LINK = setOf("と", "、", ",", "・", "や", "")
        // 「2日休み希望です。」（日数を頼む形）と、その後ろで日を並べ終えた「…10日でお願いします」
        val DAYS_ASKED = Regex("^[\\d一二三四五六七八九十]+日(?![はにもと、。])[^\\d。、]*(?:希望|お願い|くださ|下さ|ほし|欲し|たい)[^\\d。、]*[。、]")
        val DAYS_TOLD = Regex("[\\d一二三四五六七八九十]{1,3}日?(?:\\([月火水木金土日]\\))?(?:[でがを](?:お願い|希望|いい|良い|よい|ほし|欲し|頼み|たのみ)[^。、]*|(?:です|でした|を?希望|お願い)[^。、]*|で)?")
        val OF_THEM = Regex("^(まで)?の(うち|中|なか)(で|に|の|から)?")
        val ALL_OF = Regex("^[^、]*?(全部|すべて|全て|両方|どちらも|どれも|毎日|日とも|以外)")
        val ONE_SIDE = Regex("片方|一方|どちらか|どっちか")
        /** 日付と次の日付の間が、日の語とつなぎだけ（「9日と」「9日(土)、」）。 */
        val LISTED_DAY = Regex("(?:\\d{1,2}[月/])?(?:\\d{1,2}日?)?(?:\\([月火水木金土日]\\))?(?:と|、|,|・|や|も|か|または)?")
        val DAY_OR = Regex("(?:\\d{1,2}[月/])?\\d{1,2}日?(?:\\([月火水木金土日]\\))?(?:か|または|もしくは|あるいは)")
        val OR_ONLY = Regex("(?:か|または|もしくは|あるいは)")
        val EVERY_ONE = Regex("[2-9二三四五六七八九]人とも|両方|両名|全員|みんな|それぞれ")
        val BOTH_OF = Regex("[2-9二三四五六七八九]人とも|両名")
        val ALL_PEOPLE = Regex("([2-9二三四五六七八九])人とも")
        /** 「か・または」のつなぎ（どれか 1 つの話）。 */
        const val OR = "(?:(?:か|or|ないし)?[、,。]?(?:または|又は|もしくは|若しくは|あるいは|或いは|それか|それとも)|か|or|ないし)[、,]?"
        // 代わりを言う形（「9日がダメなら10日に休み」「9日、取れなければ10日」）
        const val FALLBACK = "[、,]?(?:もし|それが|その日が|が|は|も)?(?:(?:だめ|ダメ|駄目|無理|ng|難しい|厳しい)(?:なら|だったら|でしたら|であれば|な?場合は?|ようなら)|(?:難し|厳し)(?:ければ|かったら)|(?:取れ|とれ|でき|出来|休め|入れ)(?:な(?:ければ|かったら|い(?:なら|場合は?|ようなら))))[、,]?"
        val OR_WORD = Regex(OR)
        val ASKED = Regex("(?:たい)?(?:です)?(?:を?お願いします|ください|で|だ)?[、,。]?$")
        val OR_END = Regex("(?:$OR|でも[、,]?|$FALLBACK)$")
        val OR_LINK = Regex("$OR|$FALLBACK")
        val FEW_DAYS = Regex("^[1-6][、,・][2-7](?!\\d|日)")   // 「2、3休みたい」は 2〜3 日間とも読める
        val LISTED_LINK = Regex("(?:\\([^()\\d]{1,12}\\))?(?:と|、|,|・|や|、?翌|\\.(?=$))")
        val IN_SUM = Regex("^(?:以上|いずれも|すべて|全て|全部|どれも|どちらも|全員|みんな|みな)")
        val MONTH_LINK = Regex("(?:(?:\\([月火水木金土日]\\))?(?:と|、|,|・|や)|\\([月火水木金土日]\\))\\d{1,2}[月/]")
        /** 「20日も」で言い終えた形（前の並びのシフトを受ける）。 */
        val ALSO_TAIL = Regex("^も、?(?:できれば|可能なら)?(?:追加(?:で|して(?:ください|下さい|ほしい.*)?)?|足して(?:ください|下さい)?|加えて(?:ください|下さい)?)?(?:同じ(?:く|です)?|同様(?:に|です)?|です)?(?:で)?(?:お願い.*|希望.*)?$")
        val LISTED = setOf("、", ",")
        val ALSO = setOf("と", "と、", "や", "や、", "・")
        // シフトを言った区切りの後ろに、「または」で足した区切り（「9日は夜勤、または日勤」）
        val OR_LEAD = Regex("^(?:または|又は|もしくは|若しくは|あるいは|或いは|それか|それとも|or(?![a-z]))")
        val EITHER_WAY = Regex("でも、?")
        // 並べて書いたシフト（「日勤／遅番」「日勤・遅番どちらか」）と、並べた後ろの「どちらか」
        val SIDE_BY_SIDE = Regex("[、,/・]")
        val EITHER_TAIL = Regex("^(?:希望)?(?:の|、)?(?:どちら|どっち|いずれ|どれ)(?:か|でも)")
        val OR_GAP = Regex("(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?(?:$OR|$FALLBACK)")
        val ONE_OF_THEM = Regex("^(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?(の[2-9二三四五六七八九]人)?(の|、)?((うち)?の?(どちらか|どっちか|いずれか|誰か|だれか)|(?:うち|中の?|なかの?)(?:から)?、?(?:誰か|だれか)?(?:([1-9一二三四五六七八九])人|ひとり)|から、?(?:誰か|だれか)?([1-9一二三四五六七八九])人)")
        val DATE_TOKEN = Regex("^(?:[\\d一二三四五六七八九十]{1,3}[月/])?[\\d一二三四五六七八九十]{1,3}日?(?:\\([月火水木金土日]\\))?")
        // 曜日をどの期間まで入れるかを言い足す言い方（[limited]）: 日付の境（「15日まで」「20日から」。「15日までに返事します」は締め切り）と、期間の語（時刻・回数・今までの「まで」は数えない）
        val SINCE = Regex(DATE_TOKEN.pattern + "(?:以[降後]|よりも?(?:後(?!ろ)|あと)|から(?=[、。!?]|$))")
        val UNTIL = Regex(DATE_TOKEN.pattern + "(?:以前|よりも?(?:前|まえ)|まで(?!に))")
        val BACKWARD = Regex("(?<![0-9/月])([0-9]{1,2})日?(?:\\([月火水木金土日]\\))?(?:から(?=[0-9]{1,2}日(?:\\([月火水木金土日]\\))?まで)|[-‐–−ー〜~])([0-9]{1,2})日(?!間|目|以|連|分)")
        val EDGE = Regex(DATE_TOKEN.pattern + "(?:まで(?!に(?!し|す))|以降|以後|以前|から|より(?:も)?(?:前|後|あと)|[をが]?(?:過ぎ|すぎ)|の(?:後|あと)(?![ろの]?(?:ろ|日))|になっ(?:たら|て)|前後|ごろ|頃|あたり|[〜~](?![\\d(]))")
        val EDGE_HEAD = Regex("(?<![\\d日)])[〜~](?:\\d{1,2}[月/])?$")
        /** 期間だけを言った見出し（「15日まで」「■第2週」「上旬は」）と、みんなに掛かる添え書き（「どちらも15日まで」「期間は15日までです」）。 */
        val PERIOD_ONLY = Regex("[■□●○◆◇▼▽▲△★☆◎※#*【\\[〔《(]*(?:期間は?|対象は?)?(?:(?:\\d{1,2}[月/])?\\d{1,2}日?|[月火水木金土日]曜?|から|まで|以降|以前|〜|~|-|の|と|、|は|間|来週|今週|翌週|再来週|最終週|第[\\d一二三四五六]週目?|\\d{1,2}月|[上中下初]旬|前半|後半|年末|年始|連休|[春夏秋冬]休み|分|希望|だけ|のみ|いっぱい|中)*[】\\]〕》)]*(?:です|の希望|について)?")
        val TOGETHER = Regex("^[※(（・]*(?:どちらも|いずれも|二人とも|[2-9]人とも|両方|両名|ともに|共に|みんな|全員|全て|すべて|期間|ただし|但し|以上)")
        val LIMIT_WORD = Regex("(?<![時分半回度人名個朝昼夜晩方今日勤\\d]|いま|これ|それ|最後|遅く)まで(?!に|も)|(?<![時分])以[降後]|来週|今週|翌週|先週|次の週|週明け|[上中下初]旬|前半|後半|半ば|途中|月中|年末|年始|年内|年明け|正月|お盆|gw|連休|期間|休暇中|[春夏秋冬]休み" +
            "|\\d(?:週間|日間)(?!とも)|当面|当分|しばらく|最終週|最後の週|週目|第[\\d一二三四五六]週|\\d{1,2}月(?:から|まで|いっぱい|中|以降|の間)|いっぱい|の(?:間|あいだ)|(?:明日|明後日|あさって)から")
        // 範囲と曜日を足すつなぎ（「9日から15日と水曜は休み」）
        val ADDED = Regex("[、,]?(?:と|や|も|・|及び|および|&|それと|それに|あと|さらに)[、,]?")
        // 日を並べずに幅だけを言った「のうち」（「今月のうち3日」「7日のうち2日」）と、曜日のすぐ後ろ（「平日に1日は」。4 つ目の組＝「に・のうち」）。後ろが日付の言い方（[DATE_LIKE]）か、日数の言い方（[COUNT_LIKE]）か
        val SPAN_POOL = Regex("(月|前半|後半|連休|期間|週間?|年末年始|日間)の(?:(?:うち|中|なか)(?:の|で|に)?|どこか(?:で|に)?)、?$")
        val SPAN_IN = Regex("(?:前半|後半|[上中下初]旬|連休中?|期間中?|年末年始)(?:に|で|には|では)、?$")
        val SOME_DAY = Regex("(?:月|前半|後半|連休|期間|週間?|週末|年末年始|日間|平日|土日|曜日?|旬)(?:の(?:うち|中|なか|間))?の?、?どこか(?:で|に)?、?$")
        val MORE_HEAD = Regex("もう$")
        val WEEK_N = Regex("(?<![今来先翌毎当隔第\\d一二三四五六])週(?:\\d{1,2}[〜~-])?$")
        val TIMES_RANGE = Regex("^[〜~-]\\d{1,2}(?:回|度)")
        val PER_HEAD = Regex("(?:(?<![\\d一二三四五六七八九十])月に|(?<![\\d一二三四五六七八九十今来先翌同前毎当])(?<!次の)月|毎月|毎週|週に|(?<![\\d一二三四五六七八九十今来先翌同隔毎第])週)$")
        val PER_LINK = Regex("[\\d一二三四五六七八九十]{1,2}(?:日?(?:〜|~|-|から|か|または|もしくは)|[、,・])")
        val ON_DAY = Regex("\\d日(?:\\([月火水木金土日]\\))?は$")
        val MORE_LIST = Regex("^日[、,]\\d{1,2}日")
        val LOOSE_HEAD = Regex("(?:うち|内|丸|まる|必ず|最低|少なくとも|好きな|[いよ]い|どこか|あと|もう|合計|計|[日曜]は|(?:うち|を|日に|日で)\\d{1,2}日?[、・〜~か-])$")
        val LISTED_ON = Regex("^\\d{1,2}日?(?:に|と|、|・|や|は|の|から|まで|〜|~)")
        val EXCLUDED = Regex("^(?:\\d{1,2}[月/])?\\d{1,2}日?(?:(?:と|、|・|や|か)(?:\\d{1,2}[月/])?\\d{1,2}日?)*(?:以外|[をは]?除|抜き)")
        val OF_WINDOW = Regex("[\\d一二三四五六七八九十]{1,3}(日間?|週間?)の(うち|中|なか|間|あいだ|内)(で|に|は|、)?")
        val OF_SPAN = Regex("日の(?:うち|中|なか|間|あいだ|内)(?:の|で|に)?、?$")
        val WEEKDAY_HEAD = Regex("(?:([月火水木金土日])曜日?|(土日|(?<![今来先])週末)|(平日))(?:(に|で|には|では|の(?:うち|中|なか)(?:の|で|に)?)|は|も)$")
        val IN_THEM = Regex("に|で|には|では")
        val DATE_LIKE = Regex("^(?:に|の|から|まで|より|以降|以前|目)")
        val COUNT_LIKE = Regex("^(?:は|だけ|くらい|ぐらい|ほど|お休|休|ほし|欲し|もら|取|とり|とる)")
        val WEEKLY = Regex("毎週|週に|週ごと|週休|週[\\d一二三四五六七八九十]+(回|日)")
        val LIST_GAP = Regex("(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?(と|、|,|・|や|及び|および|&|/)?")
        val BOTH_GAP = Regex("(さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?も、?")
        val NAME_LINK = Regex("^(?:と|や|・|、|及び|および|&)")
        // 名前のすぐ後ろで、その人を除く言い方（「夜勤から佐藤さんを外して」は、その人の話）
        val NOT_THEM = Regex("^(?:以外|じゃな(?:い|く)|では?な(?:い|く)|を除(?:く|き|いた|いて(?!くだ|下さ|ほし|欲し|$))|抜き)")
        // シフトのすぐ後ろで、そのシフトの無い日を言う形。「夜勤以外の人」は人を絞る言い方
        val OUTSIDE = Regex("^(?:(?:の|が|は)?(?:日)?(?:以外(?!の(?:人|方|職員|スタッフ|メンバー|グループ))|じゃな(?:い|く)|で(?:は|も)?な(?:い|く))|(?:の|が|も)?(?:な(?:い|し)|無(?:い|し))の?日|(?:を|に|が|は)?(?:入れ|いれ|入ら|し|つけ|付け)ない日|を除|を抜|抜きの?日)")
        val COUNTED = Regex("(?:[0-9]|[一二三四五六七八九十])(?:回|日|度)")
        val OFF_LINK = Regex("(?:と|や|も|か|でも|・|、|,|/|&|または|又は|及び|および|とか)+")
        // 「夜勤を週に2回」で切れた並びの途中（後ろの「休みを1回以上」の「以上」を受ける）
        val LISTED_COUNT = Regex("を[^、。を]{0,6}?(?:[0-9]{1,2}|[一二三四五六七八九十]{1,3})(?:回|日|度)(?:と|、|,)?$")
        val REDO = Regex("^($REDO_WORDS)")
        const val MARKS = "■□●○◆◇▼▽▲△★☆◎※#*・"
        val STOPS = charArrayOf('、', ',', '。', '!', '?')
        val SENTENCE_END = charArrayOf('。', '!', '?')
        private val CLAUSE_END = charArrayOf('。', '!', '?', '、', ',')
        val BOTH_DAYS = Regex("両日|([2-9二三四五六])日とも")
        val SAME_REF = Regex("同じ日|同日|同じく|同様|同じで|その日|同じ(です|だ)?$|(代|替|か)わりに")
        // 「ほかは佐藤さん」「残りの日は佐藤さん」: 並びの残りの日（[restDays]）
        const val REST_OF = "(?:(?:その)?(?:ほか|他|あと|残り|のこり)|それ以外)(?:の(?:日|[月火水木金土日]曜日?|土日|週末|平日))?[はがを]"
        val REST_NEXT = Regex("[、,](?:$REST_OF)")
        val REST_HEAD = Regex("(?:^|[、,。])(?:$REST_OF)$")
        val OTHERS = Regex("$REST_OF[と、,・]*(?:です|で|に)?(?:お?願い.*|よろしく.*)?")
        // 並びの中の日をもう一度言った話（[DayUnit.rest]）: [ITEM]＝日だけ、[ONLY]＝その日だけに絞る（「10日だけは必ず」は絞らない）、[ITEM_HEAD]＝内訳ではない（足した日・強調）
        val ITEM = Regex("[)\\]】〕]*(?:[はがをにでと]|だけ|のみ)*(?:です|でした|だ|になります)?(?:お願い.*|よろしく.*|希望.*)?[、,。・/(\\[【〔]*(?:$REST_OF.*)?|(?:だけ|のみ)[でがは]?(?:大丈夫|いい|良い|よい|ok|結構|可).*")
        val ONLY = Regex("^(?:だけ|のみ)(?!は|でも)")
        val ME_TOO = Regex("^も、?(?:同じ(?:く|です|で)?|同様(?:に|です|で)?|です|で)?(?:お願い[^、。]*)?(?=$|[、。!?])")
        // 並びの後ろが、つなぐ語・選ぶ語だけ（「毎週水曜と、あと9日も休み」「9日10日どちらか1日休み」）
        val LINK_REST = Regex("(?:と|も|や|の|で|から|うち|中|どれか|どちらか|どっちか|いずれか|どこか|あと|それと|それから|および|及び|加えて|プラス|または|もしくは|[、,・])*")
        val STRESS_HEAD = Regex("(?:特に|とくに|必ず|絶対に?|どうしても|中でも|なかでも)(?:\\d{1,2}[月/])?$")
        val ITEM_HEAD = Regex("(?:それと|あと|それから|および|及び|加えて|プラス)[、,]?(?:\\d{1,2}[月/])?$|" + STRESS_HEAD.pattern)
        // 同じく、休み・有給の並びの日: [CANT_COME]・[ERRAND]＝休みたいわけ、[COMES]＝その日は出る・外す。働くシフトの並びの日: [DUTY]＝その日の用務、[DAY_OFF]＝外す
        val CANT_THEN = Regex("^(?:は|も|が)?(?:無理|だめ|ダメ|駄目|ng|不可)(?:です|だ)?(?:[。、!]|$)")
        /** 日・名前のすぐ後ろの、出ると言い切る言い方（「9日は出勤」「9日だけ仕事です」「山本さんは出られます」「直美さんに入ってもらう」）。「出勤できません」「出勤したら」「勤務表」「仕事の都合で」「出勤が続いて」は違う。 */
        val AT_WORK = Regex("^[はもがをに、,(（]*(?:だけ|のみ|のほう|の方)?[はもがに、,]*(?:通常|普段|いつも|普通)?(?:通り|どおり|の)?[にで]?(?:必ず|絶対に?)?(?:" +
            "(?:出勤|出社|勤務|仕事)日?(?:(?:予定|希望|扱い)?(?:$|[、。,!?)）\\]】]|です|でした|だ|で(?:$|[、。,!?)）\\]】])|でお?願い|な(?:ので|んで)|のため)|[でにをはもが]?(?:いい|良い|よい|ok|可(?!能性)|大丈夫|平気|結構|構|かま|(?:でき|出来)(?=ます|る|て)|お?願い|します|する|して|した|しま|なり|なって|なる|あり(?=ます)|ある(?=ので|ため|から|$|[、。])))" +
            "|働(?:き(?=ます|たい)|く|け(?=ます|る)|いて)|出(?:ます|る|られ|れ(?=ます|る)|て(?!い))|入って(?=もら|いただ|頂|くれ))" +
            "(?![^、。,!?]*?(?:(?<!構わ|かまわ)ない|(?<!構い|かまい)ません|無理|難し|不可|だめ|ダメ|駄目|困|なし|無し|せず|免除|たら|なら|場合|とき|時|前|後|明け|終わ|帰|まで|か(?:$|[、。,!?])|の(?:次|翌|人|方|予定が決)))")
        /** 出勤の手前に挟んだわけ（「9日は会議があるので出勤します」の「は会議があるので」）。 */
        val WHY_AT_WORK = Regex("^[^。!?\\d]{1,30}(?:ので|ため|から|で(?=出勤|出社))[、,]?(?=出|働|勤務|仕事|入って)")
        val ACROSS = Regex("^にかけて")
        val FELL_BACK = Regex("$FALLBACK$")
        val LINED_UP = Regex("[^。、,\\d→⇒➡]{1,10}(?:[→⇒➡][^。、,\\d→⇒➡]{1,10}?)+の順")
        val IN_ALL = Regex("(?:全部で|合計で?|合わせて|あわせて|トータルで?)$")
        val DATES_AFTER = Regex("^日[、。:](?:\\d{1,2}日?(?:\\([月火水木金土日]\\))?[と、・や]?)+")
        val LEAVE_STOCK = Regex("(?:残り|のこり|残っ(?:た|てる|ている)|余っ(?:た|てる|ている))の?(?:有給|有休|年休|代休|振休|公休|休み|休暇)(?:が|は|も)?$|(?:有給|有休|年休|代休|振休|公休|休み|休暇)の?(?:残り|のこり)(?:が|は|も)?$")
        val IN_ORDER = Regex("の順(?:[でにはと、]|$)|は順に|順に\\d|順番[にで]")
        /** 日のすぐ後ろの、休みを要らないと言い切る言い方（「9日は休まなくていいです」「9日は休みはいりません」）。「休まないといけません」「休みませんか」は違う。 */
        val NO_REST = Regex("^[はもがをに、,(（]*(?:だけ|のみ)?[はもがに、,]*お?休(?:まなくて(?:も)?(?:いい|良い|よい|大丈夫|結構|構|かま|ok)|みません(?!か|と|で)|まない(?=$|[、。,.!)]|です|予定)|まず(?=に?(?:出|働|仕事|$|[、。]))|み(?:は|も|を)?(?:いりません|要りません|いらな|要らな|不要|必要(?:な|あ)|なし(?:で|$|[、。])|(?:で|じゃ|では)なくて(?:も)?(?:いい|良い|よい|大丈夫|結構|構|かま|ok)))")
        val CANT_COME = Regex("(?:出勤|出社|勤務|仕事|出られ|出れ|働け|入れ|来られ|来れ|行け)[はがにも]*(?:でき|出来|来られ|来れ|行け)?(?:ない|ません|無理)")
        val COMES = Regex("除|以外|抜き|出勤|出社|勤務|仕事|出られ|出れ|出ます|働|大丈夫|空い|空き|いりません|要りません|いらな|要らな|不要|なし|無し|入れます|可能|ok|平気|結構|構い|構わ|かまわ|やめ|取り消|取消|キャンセル")
        val DAY_OFF = Regex("除|以外|抜き|休|いりません|要りません|いらな|要らな|不要|なし|無し|無理|でき(?:ない|ません)|出られ|出れ|入れ(?:ない|ません)|外し|はずし|やめ|取り消|取消|キャンセル")
        val STRESSED = Regex("必ず|絶対|特に|とくに|どうしても|確実|ぜひ|是非|(?:外|はず)せ(?:ない|ません)")
        val ERRAND = Regex("結婚|葬|通夜|告別|法事|法要|命日|通院|受診|診察|病院|歯医者|歯科|検査|検診|健診|手術|入院|退院|旅行|帰省|帰国|実家|飛行機|新幹線|フライト|卒業|卒園|入学|入園|参観|運動会|発表会|試合|大会|行事|誕生|記念|予約|予定|用事|所用|用が|引っ越|引越|免許|試験|受験|面接|コンサート|ライブ|クリスマス|祭|子供|子ども|息子|娘|孫|母|父|夫|妻|家族|介護|役所|手続|私用|都合")
        // 日の後ろに、話の中身が無い（つなぐ語・頼み・助詞だけの）形と、わけの言い方（[unrelated]）
        val NO_TOPIC = Regex("(?:できれば|出来れば|なるべく|可能なら|もし|あと|それと|それから|および|及び|加えて|プラス|または|もしくは|それか|どちらか?|どっちか?|いずれか?|どれか?|どこか|うち|中|分|件|だけ|のみ|ごろ|頃|あたり|くらい|から|まで|以降|以前|には|では|とも|でも|です|でした|ます|だ|いいから|良いから|[とやもはがにのでをかへ]" +
            "|第?[\\d一二三]希望|(?:第?\\d)?週|週末|平日|土日|祝日?|連休|\\d{1,2}[月/]|(?:だめ|ダメ|駄目|無理)(?:なら|だったら|な場合)|(?:取れ|でき|出来|休め)な(?:ければ|かったら|いなら|い場合)" +
            "|お?願い.*|よろしく.*|希望(?:です|します)?|ください|(?:いただ|頂|もら|ほし|欲し|取(?!り?消)|入れて|付けて|つけて|追加|大丈夫).*|\\([月火水木金土日]\\)|[-〜~→⇒➡、,。・./():;|#*\\[\\]【】〔〕])*")
        val AND_NEXT = Regex("^(?:と|や(?!っぱ|はり)|および|及び|・)、?(?![^、。]*(?:まし|ます|して|した|ので|ため|けど))[^、。]{0,16}の$")
        val FAMILY_DAY = Regex("(?:子供|子ども|こども|息子|娘|孫|学校|幼稚園|保育園|園|家族|親戚|地域|町内会?)の?行事|(?:三者|保護者|進路|学校の)面談")
        val PRIVATE = Regex("通院|受診|検診|健診|三者面談|保護者|進路面談|歯|病院|検査|手術|入院|退院|リハビリ|法事|葬|通夜|忌|墓|結婚|披露宴|誕生|記念日|旅行|帰省|里帰り|実家|家族|家庭|家の|家事|子|孫|娘|親|母|父|妻|夫|兄|弟|姉|妹|参観|懇談|運動会|発表会|入園|入学|卒園|卒業|式|私用|私事|用事|所用|都合|引っ?越|免許|役所|手続|銀行|車検|点検|工事|来客|試験|受験|祭|行事|pta|町内|自治会|介護|看病|ライブ|コンサート|試合|大会|美容院|予約|同窓会|迎え")
        val NOTED = Regex("[(\\[][^()\\[\\]]*[)\\]](?:[、,と・/や。]|です|でした|で|になります|お願い.*|よろしく.*)*")
        val BECAUSE = Regex("ので|ため|から|けど|(?:です|ます|だ|た)が")
        val DUTY = Regex("会議|研修|委員会|勉強会|面談|当番|リーダー|担当|早め|早退|早く|遅れ|遅刻|遅く|申し送り|オンコール|待機|実習|指導|見学|行事|大丈夫|可能|ok")
        // 並びの日を、ほかの人の日として言い直した話（[taken]）: 代わる言い方・手前の打ち消し・いっしょに入る人
        val TAKES_OVER = Regex("代わ|替わ|かわって|交代|交替")
        val HOWEVER = Regex("(?:ただし|但し|しかし|(?:です|ます|だ|た)(?:が|けど|けれども?))[、,]?$|(?:^|[。、])(?:ただ|でも)[、,]?$")
        val WITH_THEM = Regex("^(?:も|と(?:一緒|いっしょ|同じ|ともに|共に|ペア|で)?)")
        // 日を分ける言い方: 並べた人たち・1 人（[EVERY_N]＝「N日おき」）
        val DEALT = Regex("交代で|交替で|交互|順番|の順[でにはと、]|の順$|は順に|順に\\d|順繰り|それぞれ|[\\d一二三四五六七八九][日人回]ずつ|半分|半々|分けて|分担|手分け")
        val ASKED_HEAD = Regex("(?:の?希望(?:日|なの)?|[にを]?お?願い(?:したい|する)の?日?)$")
        val HALVES = Regex("前半|後半")
        val EVERY_OTHER = Regex("隔日|隔週|交互|[1-6一二三四五六]日(?:おき|置き)")
        val EVERY_N = Regex("([1-6一二三四五六])日(?:おき|置き)")
        val DAY_HEAD = Regex("(以上)?[■□●○◆◇▼▽▲△★☆◎※#*【\\[〔《「『〈<]*[\\d月日/()火水木金土曜・、,とや〜~:\\-]+(は|の分|分)?[】\\]〕》」』〉>]*")
        val HEAD_LABEL = Regex("[【\\[〔《][^【\\[〔《】\\]〕》。!?]{1,12}[】\\]〕》]")
        val SOFT_LABEL = Regex("[(「『〈<][^(「『〈<)」』〉>。!?]{1,12}[)」』〉>]")
        val ALL = Regex("全部|すべて|全て|どれも|両方|どちらも|全員|みんな|皆")
        val LIST_ITEM = Regex("(?:[\\d一二三四五六七八九十]+[月/])?[\\d一二三四五六七八九十]+日?(?:と|や|か|及び|および)?")
        // 並べた日: 「12日と13日」「12、13、14日」「12日13日14日」（最後の数に「日」。記号の数字は伏せた文で探すので拾わない）
        // 添えた曜日（「9日(火)、10日(水)」）は並びを切らない
        val DAY_LIST = "(?:\\([月火水木金土日]\\))".let { on -> Regex("(?<![\\d第])\\d{1,2}日?$on?(?:(?:と|、|,|・|や|(?<=[日)]))\\d{1,2}日?$on?)*(?:と|、|,|・|や|(?<=[日)]))\\d{1,2}(?:日|$on)") }
    }
}
