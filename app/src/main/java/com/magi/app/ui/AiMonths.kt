package com.magi.app.ui

/**
 * 月の名前を付けた日・曜日の読み（3.727.168、「1月の水曜は休み」「1月の希望です。直美さんは9日休み」）。日と曜日は今のデータの日に開くので、別の月の話をそのまま開くと 1 月の水曜が 12 月の水曜に入る。
 * 開く前に、どの月の話かで分ける: 期間に無い月の日は [far] の印で囲んで開かない（期間の外として断る）。別の月を言ったあとの、どの月か決まらない日には [doubt] を付ける（今の月として入れるかを聞く）。
 * 月をまたぐ期間の中の月は、その月の日だけに絞る。理由の中の月（「1月は忙しいので12日は休み」）と受付日（「11/5提出」）は、日の月ではない。
 * [words]＝シフトの語、[names]＝職員・グループの呼び方（どちらも、日の言い方を含む名前は伏せ字）。
 */
internal class AiMonths(private val days: List<java.time.LocalDate>, private val label: (Int) -> String, private val hold: (String) -> String, words: List<String>, names: List<String>) {
    private enum class Kind { OF, TOPIC, TITLE, DATED, BEFORE }
    /** 効いている月: [at]＝月を言い終えた位置、[near]＝期間の中の月、[day]＝日付で言ったときの日にち、[owned]＝同じ文で先に人を言っていたか、[used]＝その月の日を実際に言ったか（「1月から産休に入ります」は言っていない）、[head]＝月の名前の始まり（日のすぐ前なら外す。0 未満なら外さない）。 */
    private class Scope(val month: Int, val kind: Kind, val at: Int, val near: Boolean, val day: Int = 0, val owned: Boolean = false, var used: Boolean = day > 0, val head: Int = -1)
    /** [from] から [to] を [text] に替える。[far]＝期間に無い月の日（0 なら違う）。 */
    private class Edit(val from: Int, val to: Int, val text: String, val far: Int = 0)

    private val months = days.map { it.monthValue }.distinct()
    private fun near(month: Int) = month in months
    private fun next(month: Int) = month % 12 + 1
    private fun at(month: Int?, day: Int) = days.indexOfFirst { it.dayOfMonth == day && (month == null || it.monthValue == month) }.takeIf { it >= 0 }
    /** 期間より前の月か（12 月のデータの 11 月）。 */
    private fun past(month: Int) = (months.first() - month + 12) % 12 < (month - months.last() + 12) % 12

    private val name = any(names) + "(?:さん|様|さま|君|くん|ちゃん|氏)?"
    private val shift = any(words)
    private val named = Regex(any(names))
    private val shifts = Regex(shift)
    private val title by lazy { re("^[ \\t　【\\[(（「『■□●○◆◇・*#＃＊-]*(?:$name\\s*(?:の|です|は|から|より|、|,|[(（\\[【「])?\\s*)?(?:(?:来年|今年|本年|\\d{4}年|令和\\s*\\d{1,2}年)\\s*の?\\s*)?(\\d{1,2})月(?!曜|\\s*\\d|日)\\s*(?:分|度)?" +
        "(?:\\s*の?\\s*(?:$shift|お?休み|休暇|出勤|勤務|シフト|希望休|希望|要望|予定|表|分|件|お願い|連絡|みんな|全員|個人|職員|スタッフ))*\\s*(?:です|でした|になります|が出ています|が出ました|について(?:です)?|を?(?:出し|提出し|送り|連絡し|伝え|お願いし|書き)(?:ます|ました)|は?\\s*(?:以下|次|下記)(?:の?(?:通り|とおり))?(?:です)?)?" +
        "\\s*[、,]?\\s*(?:よろしく|宜しく)?\\s*(?:お願い(?:します|致します|いたします))?\\s*(?:$|[】\\])）」』:：、, \\t　]+)") }
    /** 月をまるごと言った形（「1月は休み」「1月いっぱい夜勤」）。 */
    private val whole by lazy { re("^(?:中|いっぱい)?\\s*(?:は|も|、)?\\s*(?:$name\\s*(?:は|が|も|、)?\\s*)?(?:ずっと|全部|すべて|全て|まるまる|丸々|毎日)?\\s*[おご]?$shift") }
    private val step by lazy { re("$name|$shift(?:希望|シフト|勤務)?|$DAYS|\\d{1,2}(?:日|(?=\\s*(?:と|、|,|・|や)))|$FILLER|[ \\t　、,・()（）「」『』【】\\[\\]:：〜~～/-]|[\\uE000-\\uF8FF]") }
    private val token by lazy { re("(?<![\\d/第.．])(\\d{1,2})月\\s*(?:の\\s*)?月?(末|初め|はじめ|始め|頭)|" +
        "(?<![\\d/月第.．])(?:(\\d{1,2})月\\s*(\\d{1,2})(?=日|\\s*(?:と|、|,|・|や|か|から|[〜~～-])\\s*\\d{1,2}(?:日|\\s*(?:と|、|,|・|や)\\s*\\d)|\\s*$shift)|(\\d{1,2})/(\\d{1,2})(?![\\d/]))日?(?:\\s*[(（]\\s*[月火水木金土日](?:曜日?)?\\s*[)）]|\\s*の?\\s*$DOW)?|" +
        "(?<![\\d/第])(\\d{1,2})月(?!曜|\\s*\\d|日)|($DAYS)|(年内|年明け)(?!\\s*\\d)") }

    fun mark(text: String): String {
        val s = spread(KANJI.replace(text) { m -> "${m.groupValues[1].let { if (it.length == 2) 10 + "一二".indexOf(it[1]) + 1 else "一二三四五六七八九十".indexOf(it) + 1 }}月" })
        val said = SAID.findAll(s).map { m -> m.groupValues.drop(1).first { it.isNotEmpty() }.toInt() }.toSet()
        // 年をまたぐ期間の「年内」「年明け」は、12 月・1 月と同じ
        val turning = months.size > 1 && 12 in months && 1 in months
        if (if (turning) said.isEmpty() && "年内" !in s && "年明け" !in s else said.isEmpty() || (months.size == 1 && said.all(::near) && !EDGE.containsMatchIn(s))) return text
        val tokens = token.findAll(s).toList(); val edits = ArrayList<Edit>()
        val ranges = generateSequence(0 to end(s, 0)) { (_, b) -> if (b >= s.length) null else b + 1 to end(s, b + 1) }.toList()
        // 月をまたぐ期間の題（「1月分の希望です」）は期間ぜんぶの呼び名かもしれない＝2 つの月の題を並べたメモのときだけ月で分ける
        val titles = ranges.mapNotNull { (a, b) -> title.find(s.substring(a, b))?.let { it.groupValues[1].toInt() } }.distinct()
        var head: Scope? = null; var last: Scope? = null
        for ((a, b) in ranges) {
            var from = a
            title.find(s.substring(a, b))?.let { t -> val m = t.groupValues[1].toInt(); head = Scope(m, Kind.TITLE, a, near(m)).takeIf { m in 1..12 && (!it.near || (months.size > 1 && titles.size > 1)) }; last = null; from = a + t.value.length }
            var scope = head ?: last?.let { Scope(it.month, Kind.BEFORE, a, it.near, it.day) }?.takeIf { !it.near || !named.containsMatchIn(s.substring(a, b)) }
            var before = -1   // 前の日の語の終わり
            for (m in tokens) {
                val p = m.range.first; val q = m.range.last + 1
                if (p < from || p >= b) continue
                val g = m.groupValues
                // 期間の外の月を端にした言い方（「1月末まで水曜は休み」「11月から水曜は休み」）は、期間の中の日をしぼらない＝外して読む
                val side = if (g[8].isEmpty() || (scope != null && !scope!!.near && p >= scope!!.at)) around(g[1].toIntOrNull() ?: (g[3] + g[5] + g[7]).toIntOrNull() ?: scope?.month ?: 0, s, q, b) else null
                if (side != null && side <= b && tokens.any { it.range.first in side until b && WEEKDAY_HEAD.containsMatchIn(it.value) } && RANGE_FROM.find(s.substring(a, p)) == null) {
                    val from0 = if (g[8].isEmpty()) p else scope!!.at.let { at -> s.lastIndexOf("${scope!!.month}月", at).coerceIn(a, p) }
                    edits.removeAll { it.from >= from0 && it.to <= side }; edits += Edit(from0, side, ""); scope = null; from = side
                }
                else if (g[2].isNotEmpty()) scope = edge(g[1].toInt(), g[2], s, p, q, edits)
                else if (g[3].isNotEmpty() || g[5].isNotEmpty()) { scope = dated((g[3] + g[5]).toInt(), (g[4] + g[6]).toInt(), s, p, q, b, edits); from = maxOf(q, scope?.at ?: q) }
                else if (g[7].isNotEmpty() || (g[9].isNotEmpty() && turning)) month(g[7].toIntOrNull() ?: if (g[9] == "年内") 12 else 1, s, a, p, q, b, tokens, edits)?.let { x -> scope = x.takeIf { it.month > 0 } }
                else if (g[8].isNotEmpty()) scope?.let { if (p >= it.at && !day(it, m.value, s, p, q, before, edits)) scope = null }
                before = maxOf(q, from)
            }
            last = scope?.takeIf { it.used && it.kind != Kind.TITLE && !(it.day > 0 && past(it.month)) && shifts.containsMatchIn(s.substring(minOf(maxOf(it.at, a), b), b)) }
        }
        return if (edits.isEmpty()) text else apply(s, edits)
    }

    /** 月を並べた言い方。[1]・[3]＝月、[2]＝つなぎ、[4]＝間で言った人、[5]＝日。 */
    private val several by lazy { re("(?<![\\d/月第.．])(?:(\\d{1,2})(?=月|・|、|,|[〜~～-])月?|[今当]月)(?:分|中)?\\s*(と|や|・|、|,|か|も|から|[〜~～-])\\s*(\\d{1,2})月(?:分|中)?\\s*(?:の|は|に|も|が|、|,)*\\s*((?:$name\\s*(?:は|が|も|の|、|,)*\\s*)?)((?:$DAYS)(?:\\s*(?:と|や|、|,|・|か(?!ら))\\s*(?:$DAYS))*)") }
    /** 「12月と1月の水曜は休み」「12月も1月も山本さんは土日」「12〜1月は水曜」を、月ごとに日を付けた形へ（そのままでは後ろの月だけの日になり、前の月の日が落ちる）。範囲は期間の中の月だけにする（「1月末まで水曜」と同じで、外の端は日をしぼらない）。 */
    private fun spread(text: String): String {
        var s = text
        repeat(4) {
            val (m, list) = several.findAll(s).firstNotNullOfOrNull { m ->
                val a = m.groupValues[1].toIntOrNull() ?: months.first(); val b = m.groupValues[3].toInt(); val bare = m.groups[1]?.let { s.getOrNull(it.range.last + 1) != '月' } == true
                if (a !in 1..12 || b !in 1..12 || a == b || bare && b != next(a) && m.groupValues[2][0] !in "〜~～-") null
                else if (m.groupValues[2][0] in "〜~～-" || m.groupValues[2] == "から") generateSequence(a, ::next).take(12).toList().let { it.subList(0, it.indexOf(b) + 1) }.filter(::near).takeIf { it.isNotEmpty() }?.let { m to it }
                else m to listOf(a, b)
            } ?: return s
            s = s.replaceRange(m.range, m.groupValues[4] + list.joinToString(if (m.groupValues[2] == "か") "か" else "と") { "${it}月の${m.groupValues[5]}" })
        }
        return s
    }

    private fun end(s: String, a: Int) = s.indexOfAny(ENDS, a).let { if (it < 0) s.length else it }

    /** 「12月末」「1月初め」。期間の中ならその日に、外なら [far]。 */
    private fun edge(month: Int, word: String, s: String, p: Int, q: Int, edits: MutableList<Edit>): Scope? {
        if (month !in 1..12) return null
        val last = word == "末"
        if (months.size == 1 && near(month)) { edits += Edit(p, q, if (last) "月末" else "月初め"); return null }
        val on = days.indices.firstOrNull { days[it].monthValue == month && days[it].dayOfMonth == if (last) days[it].lengthOfMonth() else 1 }
        edits += if (on != null) Edit(p, q, label(on)) else Edit(p, q, "", month)
        return Scope(month, Kind.OF, q, near(month)).takeIf { on != null || around(month, s, q) == null }
    }

    /** 月 [month] の日を端にした言い方が、期間の中の日をしぼらない形（12 月のデータの「1月9日まで」「11月から」、月をまたぐ期間の「12月から」「1月まで」）なら、その言い方の終わり（[q]＝月・日の語の後ろ）。 */
    private fun around(month: Int, s: String, q: Int, b: Int = s.length): Int? {
        val m = if (month in 1..12) SIDE.find(s.substring(q, b)) else null
        val since = m != null && m.groupValues[1].isNotEmpty()
        return m?.takeIf { if (near(month)) months.size > 1 && s[q - 1] == '月' && month == (if (since) months.first() else months.last()) else since == past(month) }?.let { q + it.value.length }
    }
    /** 期間の外の [month] 月 [day] 日の曜日（「10日(日)」がどの月の日かを決める）。 */
    private fun dowOf(month: Int, day: Int): Int? {
        val f = days.first(); val l = days.last()
        val year = if (past(month)) f.year - (if (month > f.monthValue) 1 else 0) else l.year + (if (month < l.monthValue) 1 else 0)
        return runCatching { java.time.LocalDate.of(year, month, day).dayOfWeek.value }.getOrNull()
    }

    /** 月つきの日付。続けて並べた日も同じ月の日（「1月9日と10日」）。日にちが小さくなる所は、その月に無ければ次の月（「11月30日と1日」「11月28日から3日まで」）。 */
    private fun dated(month: Int, day: Int, s: String, p: Int, q: Int, b: Int, edits: MutableList<Edit>): Scope? {
        val on = at(month, day)
        if (month !in 1..12 || day !in 1..31 || (on != null && months.size == 1) || PAPER.containsMatchIn(s.substring(0, p)) || PAPER_TAIL.containsMatchIn(s.substring(q, b))) return null
        // 片方の端が期間の中の範囲（「12月28日から1月3日まで」「11月29日から2日まで」）は、またぐ範囲として開く（[AiInput.resolveDaysMarked]）＝隠さない
        if (on == null) {
            if (RANGE_FROM.find(s.substring(0, p))?.let { at(it.groupValues[1].toIntOrNull(), it.groupValues[2].toInt()) } != null) return null
            RANGE_TO.matchAt(s, q)?.let { m -> val d = m.groupValues[2].toInt(); val given = m.groupValues[1].toIntOrNull(); val end = given ?: if (d < day) next(month) else month
                if (at(end, d) != null) { if (given == null) edits += (m.groups[2]!!.range.first).let { Edit(it, it, "${end}月") }; return null } }
        }
        val items = ArrayList<MatchResult>(); var to = q
        while (true) { val m = TAIL.matchAt(s, to)?.takeIf { it.range.last < b && (it.groupValues[2].isEmpty() || (on == null && it.groupValues[2].toInt() == month)) } ?: break; items += m; to = m.range.last + 1 }
        // 終わりが「日」でもシフトでもない数の並び（「1月9日、2」）は日にちではない
        while (items.isNotEmpty() && '日' !in items.last().value && '/' !in items.last().value && s[p + "$month".length] != '/' && !shifts.matchesAt(s, items.last().range.last + 1)) items.removeAt(items.size - 1)
        var now = day; var of = month
        if (on == null) edits += Edit(p, q, "", month)
        for (m in items) {
            val d = m.groupValues[3].toInt(); val start = (m.groups[2] ?: m.groups[3])!!.range.first
            if (d < now && at(of, d) == null && at(next(of), d) != null) of = next(of)
            now = d
            val j = at(of, d)
            if (j == null) edits += Edit(start, m.range.last + 1, "", of) else if (j != at(null, d)) edits += Edit(start, start, "${of}月")
        }
        return Scope(of, Kind.DATED, items.lastOrNull()?.let { it.range.last + 1 } ?: q, near(of), now).takeIf { on != null || items.isNotEmpty() || around(month, s, q) == null }
    }

    /** 月の名前。日に掛からない形（「1月に手術」「1月まで」「1月は忙しいので」）は null、今のデータの月ならそこで月の話が替わる（[Scope.month] 0）。 */
    private fun month(month: Int, s: String, a: Int, p: Int, q: Int, b: Int, tokens: List<MatchResult>, edits: MutableList<Edit>): Scope? {
        val rest = s.substring(q, b); val full = q + (FULL.find(rest)?.value?.length ?: 0)
        val of = LINK_OF.find(rest); val topic = if (of == null) LINK_TOPIC.find(rest) else null
        val all = !near(month) && whole.containsMatchIn(rest)
        if (month !in 1..12 || (of == null && topic == null && !all && !(near(month) && SIDE.containsMatchIn(rest)) && tokens.none { it.range.first == full }) || REASON.containsMatchIn(rest) || around(month, s, full, b) != null) return null
        if (near(month) && (months.size == 1 || of?.groupValues?.get(1)?.isNotEmpty() == true || topic?.groupValues?.get(1)?.isNotEmpty() == true)) return Scope(0, Kind.OF, q, true)
        if (all) edits += Edit(p, q, "", month)
        // 期間の途中から・期間の外の「1月いっぱい」は、1 月だけの話か 1 月末までの話かが決まらない＝日を聞く
        val until = rest.startsWith("いっぱい") && month != months.first()
        return Scope(month, if (topic != null || until && near(month)) Kind.TOPIC else Kind.OF, if (until) q else full, near(month), owned = named.containsMatchIn(s.substring(a, p)), used = all, head = if (near(month)) p else -1)
    }

    /** 月 [sc] の後ろの日・曜日 [word]。月の話がここで終われば false。 */
    private fun day(sc: Scope, word: String, s: String, p: Int, q: Int, before: Int, edits: MutableList<Edit>): Boolean {
        val gap = s.substring(sc.at, p); val d = BARE.find(word)?.groupValues?.get(1)?.toInt()
        // 日付の後ろの、その月に無い小さい日にちは次の月（「11/20提出 直美さん 9日休み」）
        if (sc.day > 0 && d != null && d < sc.day && at(sc.month, d) == null && at(next(sc.month), d) != null) return true
        val told = shifts.find(gap); val plain = plain(gap)
        // 「1月の連休に合わせて、27日と28日は休み」の 1 月は、連休の月
        if (sc.kind == Kind.OF && !plain) return true
        sc.used = true
        val sure = when (sc.kind) {
            Kind.TITLE -> true; Kind.BEFORE -> false; Kind.DATED -> plain && told == null
            Kind.TOPIC -> plain && !(told != null && sc.owned && named.containsMatchIn(gap))
            Kind.OF -> told == null || !AT_DAY.containsMatchIn(gap.substring(0, told.range.first))
        }
        if (sc.near && sure && sc.head >= 0 && PARTICLES.matches(gap)) edits += Edit(sc.head, p, "")
        // 「12日から14日は」の 14 日は、12 日と 1 つの範囲
        val ranged = before >= 0 && TO.matches(s.substring(before, p))
        if (!sc.near) {
            // 添えた曜日が、どちらかの月の日とだけ合えばその月（「1月9日(土)…、10日(日)…」の 10 日は 1 月）
            val on = if (d != null) DOW_AFTER.matchAt(s, q) else null
            val dow = on?.let { "月火水木金土日".indexOf(it.groupValues[1]) + 1 }
            val there = dow != null && dowOf(sc.month, d!!) == dow; val here = dow != null && at(null, d!!)?.let { days[it].dayOfWeek.value } == dow
            if (if (there != here) there else sure) { edits += Edit(p, on?.let { it.range.last + 1 } ?: q, "", sc.month); return around(sc.month, s, q) == null }
            if (!ranged && !(here && !sure) && !(sc.kind == Kind.DATED && past(sc.month))) edits += Edit(p, p, "${doubt(sc.month)}")
        } else if (d != null) {
            val on = at(sc.month, d)
            if (on == null && !ranged) edits += if (sure) Edit(p, q, "", sc.month) else Edit(p, p, "${doubt(sc.month)}")
            else if (sure && on != null && on != at(null, d)) edits += Edit(p, p, "${sc.month}月")
        } else if (sc.day == 0) {
            val turn = NTH.find(word); val part = PART_OF.find(word)
            if (!sure) edits += Edit(p, q, hold(word))
            else if (turn != null) turnOf(sc.month, turn.groupValues[1], turn.groupValues[2][0]).let { j -> edits += if (j == null) Edit(p, q, "", sc.month) else Edit(p, q, label(j)) }
            else if (part != null) inPart(sc.month, part.value).let { js -> edits += if (js.isEmpty()) Edit(p, q, "", sc.month) else Edit(p, p + part.value.length, listed(js)) }
            else if (WEEKDAY_HEAD.containsMatchIn(word) && !SIDE.containsMatchIn(s.substring(q))) edits += Edit(p, p, listed(days.indices.filter { days[it].monthValue == sc.month }) + "の")
        }
        return true
    }

    private fun listed(js: List<Int>) = if (js.size == 1) label(js[0]) else AiInput.OPENED_R + js.joinToString("、", transform = label) + AiInput.OPENED_END

    /** [month] 月の [n] 回目（最初・最後も）の [dow] 曜日。期間に無ければ null。 */
    private fun turnOf(month: Int, n: String, dow: Char): Int? {
        val k = "一二三四五六".indexOf(n.last()).let { if (it >= 0) it + 1 else n.last().digitToIntOrNull() }
        return days.indices.filter { days[it].monthValue == month && "月火水木金土日"[days[it].dayOfWeek.value - 1] == dow }
            .firstOrNull { j -> val turn = (days[j].dayOfMonth - 1) / 7 + 1; if (k != null) turn == k else if (n.startsWith("最初") || '初' in n || "はじめ" in n) turn == 1 else days[j].dayOfMonth + 7 > days[j].lengthOfMonth() }
    }

    /** [month] 月の「第2週」（月曜始まり、1 日を含む週＝1）・「上旬」の日のうち、期間の中の日。 */
    private fun inPart(month: Int, part: String): List<Int> = days.indices.filter { days[it].monthValue == month }.filter { j ->
        val d = days[j]
        when (part) {
            "上旬", "初旬" -> d.dayOfMonth <= 10; "中旬" -> d.dayOfMonth in 11..20; "下旬" -> d.dayOfMonth > 20
            else -> (d.dayOfMonth - 1 + d.withDayOfMonth(1).dayOfWeek.value - 1) / 7 + 1 in Regex("[1-6一二三四五六]").findAll(part).map { m -> "一二三四五六".indexOf(m.value).let { if (it >= 0) it + 1 else m.value.toInt() } }.toSet()
        }
    }

    /** 名前・シフト・日・助詞だけか（ほかの話をはさんでいれば、その日の月は決めない）。 */
    private fun plain(x: String): Boolean { var p = 0; while (p < x.length) p = (step.matchAt(x, p)?.takeIf { it.value.isNotEmpty() } ?: return false).range.last + 1; return true }

    /** 書き替えを当てる。つなぎだけをはさんで続く [Edit.far] は 1 つにまとめる（「1月の水曜と金曜」）。 */
    private fun apply(s: String, edits: List<Edit>): String {
        val out = ArrayList<Edit>()
        for (e in edits.sortedBy { it.from }) {
            val l = out.lastOrNull()
            if (l != null && l.far > 0 && l.far == e.far && GLUE.matches(s.substring(l.to, e.from))) out[out.size - 1] = Edit(l.from, e.to, "", l.far) else out += e
        }
        val sb = StringBuilder(); var p = 0
        for (e in out) { sb.append(s, p, e.from).append(if (e.far > 0) hold("${far(e.far)}${s.substring(e.from, e.to)}$FAR_END") else e.text); p = e.to }
        return sb.append(s, p, s.length).toString()
    }

    companion object {
        /** [far] の終わりの印（私用領域の字。[AiInput.unmarked] が外す）。 */
        const val FAR_END = '\uF8F6'
        /** 期間に無い [month] 月の日の始まりの印。 */
        fun far(month: Int): Char = '\uF8E0' + month
        /** [month] 月の話のあとの、どの月か決まらない日の手前の印。 */
        fun doubt(month: Int): Char = '\uF8D0' + month
        /** 印 [c] の月（[far]・[doubt] の印でなければ null）。 */
        fun farMonth(c: Char): Int? = (c - '\uF8E0').takeIf { it in 1..12 }
        fun doubtMonth(c: Char): Int? = (c - '\uF8D0').takeIf { it in 1..12 }
        /** 期間の外の日の言い方 [x] の日にち（「1月9日から11日」は 9〜11。「1月の第2水曜」は無し）。 */
        fun daysIn(x: String): Set<Int> {
            if (NO_DAY.containsMatchIn(x)) return emptySet()
            val on = ON.findAll(x).toList(); val ds = on.map { it.groupValues[1].toInt() }
            return ds.toSet() + ds.zipWithNext().withIndex().filter { (n, _) -> TO.matches(x.substring(on[n].range.last + 1, on[n + 1].range.first)) }.flatMap { (_, d) -> d.first..d.second }
        }

        /** 「\\s」は行をまたがない空白（[AiInput.resolveDaysMarked] と同じ。端末の正規表現の \\s は全角空白も含む）。 */
        private fun re(pattern: String) = Regex(pattern.replace("\\s", "[ \\t　]"))
        private fun any(words: List<String>) = if (words.isEmpty()) "(?!)" else words.distinct().sortedByDescending { it.length }.joinToString("|", "(?:", ")") { Regex.escape(it) }
        private val ENDS = charArrayOf('。', '！', '？', '!', '?', '\n')
        private const val DOW = "[月火水木金土日]曜(?:日(?!勤))?"
        private const val NUM = "[1-6一二三四五六]"
        private const val NTHS = "第\\s*$NUM(?:\\s*(?:・|と|、|,|や)\\s*第?\\s*$NUM(?=\\s*(?:・|と|、|,|や|の|週|[月火水木金土日]曜)))*"
        private const val DOWS = "(?:毎週\\s*の?\\s*|毎)?(?:$DOW\\s*(?:から|[〜~～-])\\s*$DOW(?:まで)?|$DOW(?:\\s*(?:か(?!ら)|または|もしくは|あるいは)\\s*$DOW)*|土日祝?|(?<![今来])週末|平日|祝日)"
        /** 日・曜日・週・旬の言い方。 */
        private const val DAYS = "(?:$NTHS|最終|最後の?|最初の?|月末の?|月初め?の?|月はじめの?)\\s*の?\\s*(?:$DOW|土日|週末|平日)|(?:$NTHS\\s*週目?|$NUM\\s*週目|[上初中下]旬)(?:\\s*の?\\s*$DOWS)?|$DOWS|" +
            "月末|月初め?|月はじめ|前半|後半|三が日|連休|(?<![\\d/月週第.．])\\d{1,2}日(?!間|目|以上|以内|以下|未満|連続|連休|連勤|ごと|おき|ほど|くらい|ぐらい|ずつ|分|前|後|勤)"
        private const val FILLER = "に(?:入|な)(?:ったら|って)(?:から)?|までの?|から|以降|以後|以前|それと|それから|あと|また|または|もしくは|あるいは|以外|希望|シフト|勤務|お願い(?:します|致します|いたします)?|いたします|致します|(?:に|と)?して(?:ください|下さい|ほしい(?:です)?|欲しい(?:です)?)?|します|ください|下さい|したい(?:です)?|たい(?:です)?|ほしい(?:です)?|欲しい(?:です)?|" +
            "入れて|取りたい|です|でした|ます|全部|すべて|全て|ずっと|毎週|毎日|両方|とも|だけ|のみ|(?:でき|出来)れば|なるべく|絶対|必ず|みんな|全員|皆さん|[おごとやもはがにをのでかへ]"
        private val KANJI = re("(?<![一二三四五六七八九十第何今来先毎\\d])(十[一二]?|[一二三四五六七八九])月(?=\\s*(?:の(?!間)|は|分|度|から|末|初め|[、。】\\]:：]|$))")
        private val SAID = re("(?<![\\d/第.．])(\\d{1,2})月(?!曜)|(?<![\\d/])(\\d{1,2})/\\d{1,2}(?![\\d/])")
        private val EDGE = re("\\d月\\s*(?:の\\s*)?月?(?:末|初め|はじめ|始め|頭)")
        private val LINK_OF = re("^\\s*(分|度)?中?\\s*の(?!間|あいだ|うち|途中)")
        private val LINK_TOPIC = re("^\\s*(分|度)?(?:中|頃|ごろ|いっぱい|の(?:間|あいだ|うち))?\\s*(?:は|には|では|が|も|から|以降|以後|に(?:入|な)(?:ったら|って)|なら|だと|[、,:： \\t　]|$)")
        private val REASON = re("^[^、。,\\d]*?(?:[なるたいう]ので|のため|だから|[るたい]から)")
        private val PAPER = re("(?:提出|受付|受理|記入|作成|記載|送信|発行|更新|届出|届け出)(?:年月日|日付?)?\\s*[:：]?\\s*$")
        private val PAPER_TAIL = re("^\\s*(?:に|の|付けで?)?\\s*(?:提出|受付|受理|記入|作成|記載|送信|発行|更新|届出|届け出|現在|付け|まで(?:に|の))")
        /** 月つきの日付に続けて並べた日（「1月9日と10日」「1/9〜11」の後ろ）。 */
        private val TAIL = re("\\s*(と|、|,|・|や|か(?!ら)|から|[〜~～-])\\s*(?:(\\d{1,2})(?:/|月\\s*))?(\\d{1,2})(?![\\d/月]|\\s*(?:回|人|名|時|件|週|か月|ヶ月|連|泊|度|個|つ|分))日?(?!間|目|以上|以内|以下|連続|ごと|おき)(?:\\s*[(（]\\s*[月火水木金土日](?:曜日?)?\\s*[)）])?")
        private val RANGE_FROM = re("(?:(?<!\\d)(\\d{1,2})(?:月\\s*|/))?(?<!\\d)(\\d{1,2})日?(?:\\s*[(（][^)）]*[)）])?\\s*(?:から|[〜~～-])\\s*$")
        private val RANGE_TO = re("\\s*(?:から|[〜~～-])\\s*(?:(\\d{1,2})(?:月\\s*|/))?(\\d{1,2})(?!\\d|月|/|日?間|\\s*回)")
        private val BARE = Regex("^(\\d{1,2})日")
        private val ON = Regex("(?:(?<!\\d)\\d{1,2}[月/])?(?<![\\d第.．])(\\d{1,2})日?(?![\\d月/週])(?:[(（][^)）]*[)）])?(?!曜)")
        private val NTH = re("^(?:第\\s*)?($NUM|最初の?|最終|最後の?|月末の?|月初め?の?|月はじめの?)\\s*の?\\s*([月火水木金土日])曜")
        private val PART_OF = re("^(?:$NTHS\\s*週目?|$NUM\\s*週目|[上初中下]旬(?=\\s*の?\\s*$DOWS))")
        private val WEEKDAY_HEAD = re("^(?:毎週\\s*の?\\s*|毎)?(?:[月火水木金土日]曜|土日|週末|平日)")
        /** 片方の端だけの曜日（「水曜から」「水曜まで」）はどの週かが決まらない＝開かずに日を聞く。 */
        private val SIDE = re("^(?:いっぱい|中|末|分)?\\s*(?:(から|以降|以後)|まで(?!に)|以前)")
        private val FULL = re("^(?:いっぱい|中|の(?:間|あいだ|うち))(?:、|\\s)*")
        /** 日付のほかに曜日・週を言った形（「1月9日から水曜」。「1月9日の土曜」は日付の説明）。 */
        private val NO_DAY = re("(?<!日)(?<!日の)[月火水木金土日]曜|土日|平日|週|旬|連休")
        private val DOW_AFTER = re("\\s*[(（]\\s*([月火水木金土日])(?:曜日?)?\\s*[)）]")
        private val AT_DAY = re(DAYS)
        private val PARTICLES = re("(?:の|に|は|が|も|、|,|\\s)*")
        private val TO = re("\\s*(?:から|[〜~～-])\\s*")
        private val GLUE = re("\\s*(?:と|や|の|も|・|、|,|か|または|から|[〜~～-])?\\s*")
    }
}
