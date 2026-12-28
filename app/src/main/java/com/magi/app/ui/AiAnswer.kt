package com.magi.app.ui

import com.magi.app.model.MagiState

/**
 * 聞き返しの問いに声で答えたときの照合（調整役の一部。AI は使わない）。聞き取った文を、その問いの札か数へ当てる。
 * 札に当たる語と [FILLERS] を除いて何も残らず、答えが決まったときだけ返す。「佐藤さんじゃなくて」「夜勤か日勤」のように余りがあれば null＝もう一度聞く。
 */
object AiAnswer {
    /** 札の値（MULTI は選んだ札すべて、ほかは 1 つ）。決められなければ null。 */
    fun hear(st: MagiState, ask: AiInput.Ask, said: String): List<String>? {
        val text = AiInput.fold(said)
        if (text.isEmpty()) return null
        if (ask.type == AiInput.AskType.NUMBER) return number(st, ask, text)?.let { listOf("$it") }
        val hits = cards(st, ask, text) ?: return null
        return when {
            ask.type == AiInput.AskType.MULTI -> hits.map { ask.options[it].value }
            else -> hits.singleOrNull()?.let { listOf(ask.options[it].value) }
        }
    }

    /** 音声認識へ「優先して聞き取る語」として渡す、この問いの答え。 */
    fun words(st: MagiState, ask: AiInput.Ask): List<String> =
        ask.options.flatMap { o -> listOf(o.label) + names(st, o.label) }.map { it.trim() }.filter { it.length >= 2 }.distinct().take(AiInput.MAX_VOCAB)

    private const val DIGITS = "(\\d{1,3}|[一二三四五六七八九十]{1,3})"
    private val DATE = Regex("(?:$DIGITS(?:月|/))?$DIGITS(日|(?=$|[、,と(]))(?:の?\\(?([月火水木金土日])(?:曜日?)?\\)?)?")
    private val LABEL_DATE = Regex("^(\\d{1,2})/(\\d{1,2})\\((.)\\)$")
    private const val HIT = "、"
    private val FILLERS = listOf("でお願いします", "お願いします", "だと思います", "と思います", "えーっと", "えーと", "えっと", "ええと", "あのー", "あの", "はい", "ですね", "です",
        "さん", "くん", "ちゃん", "先生", "グループ", "のほう", "の方", "でいい", "にして", "ください").map(AiInput::fold)
    private val PARTICLES = Regex("[、。,.!のをがはにでよね]")
    private val AND = Regex("それと|あと|とか|[とや]")

    /** 札に当たる語をすべて除いて、余りが無いときの札の番号。 */
    private fun cards(st: MagiState, ask: AiInput.Ask, text: String): List<Int>? {
        val multi = ask.type == AiInput.AskType.MULTI
        val dates = ask.options.map { LABEL_DATE.find(it.label) }
        val words = HashMap<String, MutableSet<Int>>()
        ask.options.forEachIndexed { i, o -> if (dates[i] == null) (listOf(o.label) + names(st, o.label)).map(AiInput::fold).filter { it.isNotEmpty() }.forEach { words.getOrPut(it) { LinkedHashSet() } += i } }
        val hits = LinkedHashMap<Int, Int>()   // 札 → 文での位置（言った順に選ぶ）
        var rest = text
        for ((w, at) in words.entries.sortedByDescending { it.key.length }) {
            var n = rest.indexOf(w)
            while (n >= 0) {
                if (at.size > 1) return null   // 「佐藤」が 2 人
                hits.putIfAbsent(at.first(), n)
                rest = rest.replaceRange(n, n + w.length, HIT.repeat(w.length))
                n = rest.indexOf(w)
            }
        }
        if (dates.any { it != null }) for (m in DATE.findAll(rest).toList()) {
            val month = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { AiInput.numeral(it) ?: return null }
            val day = AiInput.numeral(m.groupValues[2]) ?: return null
            val i = dates.indices.singleOrNull { n ->
                dates[n]?.let { d -> d.groupValues[2].toInt() == day && (month == null || d.groupValues[1].toInt() == month) && (m.groupValues[4].isEmpty() || d.groupValues[3] == m.groupValues[4]) } == true
            } ?: return null
            hits.putIfAbsent(i, m.range.first)
            rest = rest.replaceRange(m.range, HIT.repeat(m.value.length))
        }
        if (hits.isEmpty()) return if (multi) null else near(st, ask, strip(text))?.let { listOf(it) }
        if (strip(if (multi) rest.replace(AND, "") else rest).isNotEmpty()) return null
        return hits.entries.sortedBy { it.value }.map { it.key }
    }

    /** どの札の語も出てこないとき: 札の一部だけを言った（「間隔」→「シフトの間隔」）か、職員名の 1 文字違いが 1 枚だけなら、その札。 */
    private fun near(st: MagiState, ask: AiInput.Ask, q: String): Int? {
        if (q.length < 2 || q.any { it.isDigit() }) return null
        val labels = ask.options.map { AiInput.fold(it.label) }
        labels.indices.filter { labels[it].contains(q) }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        if (q.length < 3) return null
        val staff = st.staff.map { AiInput.fold(it.name) }.toSet()
        return labels.indices.filter { labels[it] in staff && labels[it].length >= 3 && AiInput.editDistanceAtMostOne(labels[it], q) }.singleOrNull()
    }

    /** 札 [label] の言い方: 姓・名、シフトの記号・名前・休みと有給の言い換え、週（第二週・二週目）、日をまとめた札（全部）。 */
    private fun names(st: MagiState, label: String): List<String> {
        val out = ArrayList<String>()
        if (st.staff.any { it.name.trim() == label.trim() }) out += label.trim().split(Regex("[\\s　]+")).filter { it.length >= 2 }
        st.shifts.indices.filter { AiInput.shiftLabel(st.shifts[it]) == label }.forEach { k ->
            out += st.shifts[k].kigou
            if (st.shifts[k].name.isNotBlank()) out += st.shifts[k].name
            out += AiInput.SHIFT_SYNONYMS.filter { w -> AiInput.synonymShift(st, AiInput.norm(w)) == k }
        }
        Regex("^第(\\d)週$").find(label)?.let { m ->
            val n = m.groupValues[1].toInt(); val kanji = "一二三四五六".getOrNull(n - 1)
            for (d in listOfNotNull("$n", kanji?.toString())) out += listOf("第${d}週", "第${d}週目", "${d}週目")
        }
        if ("日とも（" in label) out += listOf("全部の日", "全部", "ぜんぶ", "すべて")
        return out
    }

    /** 数の答え: 数が 1 つだけで [AiInput.Ask.min]〜[AiInput.Ask.max] に入り、余りが単位と、問いに出てくる「以上・まで」だけのとき。 */
    private fun number(st: MagiState, ask: AiInput.Ask, text: String): Int? {
        val day = ask.of == AiInput.NumberOf.DAY
        val m = Regex("(?:$DIGITS(?:月|/))?$DIGITS(週間)?").findAll(text).toList().singleOrNull() ?: return null
        val week = m.groupValues[3].isNotEmpty()
        val n = (AiInput.numeral(m.groupValues[2]) ?: return null) * if (week) 7 else 1
        if (week && (day || ask.unit != "日")) return null
        if (n !in ask.min..ask.max) return null
        if (m.groupValues[1].isNotEmpty() && (!day || AiInput.matchDay(st, "${AiInput.numeral(m.groupValues[1])}/$n") == null)) return null
        var rest = text.replaceRange(m.range, HIT).removePrefix("月$HIT")
        for (w in listOf(ask.unit, "以上", "以内", "まで")) if (w.isNotEmpty() && (w == ask.unit || w in ask.question)) rest = rest.replace(w, "")
        return n.takeIf { strip(rest).isEmpty() }
    }

    private fun strip(s: String): String {
        var t = s
        for (f in FILLERS) t = t.replace(f, "")
        return t.replace(PARTICLES, "")
    }
}
