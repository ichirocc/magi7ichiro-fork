package com.magi.app.ui

import com.magi.app.model.C3Row
import com.magi.app.model.GapRow
import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 並び・続け方・間隔の言い方（[AiOrders]・[AiSequence]）: 文が言い切っていれば AI の行の種類・日数によらず文のとおりに入れ、読みが分かれるときだけ文に近い札から聞き、入れ先の無い話は案内する。 */
class AiSequenceTest {
    // 2026-12-01 は火曜
    private val st = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-31",
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("夜勤", "Dﾃ", "", ""), Shift("日勤", "B4", "", ""), Shift("遅番", "Cｵ", "", "")),
        groups = listOf(Group("ベテラン", "V"), Group("新人", "N")),
        staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 0), Staff("佐藤 花子", 1)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1, 1), listOf(1, 0, 1, 1)), groupShiftApt = List(2) { List(4) { "" } },
        schedule = List(3) { List(31) { 0 } }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    private fun rules(text: String, ai: String) = AiInput.parseRules(st, ai, AiInput.Heard(st, text))
    /** 問い [r] の札 [n] を押したあとの読み直し。 */
    private fun pick(text: String, r: AiInput.Rejected, n: Int) = AiInput.parseRules(st, AiInput.fill(r, r.ask!!.options[n].value), AiInput.Heard(st, text, check = false))
    /** 入る決まり（「禁止 Dﾃ→B4」「回避 …」「守る …」「間隔 Dﾃ 4」「期間 7 休 2」）。 */
    private fun AiInput.Parsed<AiInput.RuleDraft>.taken() = items.map {
        when (it) {
            is AiInput.RuleDraft.Forbidden -> (if (it.weak) "回避 " else "禁止 ") + it.kigou.joinToString("→")
            is AiInput.RuleDraft.Wanted -> "守る " + it.kigou.joinToString("→")
            is AiInput.RuleDraft.Gap -> "間隔 ${it.kigou} ${it.days}"
            is AiInput.RuleDraft.Period -> "期間 ${it.days} ${it.kigou} ${it.min}"
            else -> it.line
        }
    }
    /** 何も聞かずに入る決まり。 */
    private fun silent(text: String, ai: String): List<String> = rules(text, ai).let { p -> assertEquals("$text / $ai", emptyList<String>(), p.rejected.map { it.ask?.question ?: it.reason }); p.taken() }
    /** ただ 1 つの問い: 問いの文と札。何も入れていないことも確かめる。 */
    private fun asked(text: String, ai: String): AiInput.Rejected = rules(text, ai).let { p -> assertEquals("$text / $ai", emptyList<String>(), p.taken()); assertEquals("$text / $ai", 1, p.rejected.size); p.rejected[0].also { assertTrue("$text / ${it.reason}", it.ask != null) } }
    private fun labels(r: AiInput.Rejected) = r.ask!!.options.map { it.label }
    /** どの問いも 1 枚目の札（文にいちばん近い読み）で答えたときに入る決まり。 */
    private fun firsts(text: String, ai: String): List<String> {
        val p = rules(text, ai); val out = ArrayList(p.taken()); var todo = p.rejected.filter { it.ask != null }
        repeat(6) { todo = todo.flatMap { r -> pick(text, r, 0).let { a -> out += a.taken(); a.rejected.filter { it.ask != null } } } }
        assertTrue(text, todo.isEmpty())
        return out
    }
    /** AI の行を 3 種類とも試す（種類は文で決まる）。 */
    private val kinds = listOf("禁止", "回避", "守る")

    // ---- 入れない並び ----

    @Test fun theStrengthFollowsTheWordsOfTheSentence() {
        // 弱い言い方は「できるだけ守る（回避の並び）」、言い切りは「必ず守る（禁止の並び）」
        for (soft in listOf("できれば", "なるべく", "できるだけ", "極力", "可能な限り", "可能なら"))
            for (ai in kinds) assertEquals(listOf("回避 Dﾃ→B4"), silent("${soft}夜勤の次の日に日勤は入れない", "$ai|夜勤|日勤"))
        for (text in listOf("夜勤の次の日に日勤は入れない", "夜勤の翌日は日勤なし", "夜勤→日勤は禁止", "夜勤明けの日勤は絶対だめ", "日勤は夜勤の次の日に入れないで", "夜勤の次の日は日勤を避けて"))
            assertEquals(text, listOf("禁止 Dﾃ→B4"), silent(text, "禁止|夜勤|日勤"))
        // 後ろの文で弱めた・見出しで弱めた話も、その並びの強さ
        assertEquals(listOf("回避 Dﾃ→B4"), silent("夜勤の次の日は日勤を入れない、できればでいいです", "禁止|夜勤|日勤"))
        assertEquals(listOf("回避 Dﾃ→B4", "回避 Cｵ→B4"), silent("回避の並び\n・夜勤→日勤\n・遅番→日勤", "禁止|夜勤|日勤\n禁止|遅番|日勤"))
        // 別の並びに付けた「できれば」は混ぜない
        assertEquals(listOf("禁止 Dﾃ→B4", "回避 Cｵ→B4"), silent("夜勤の次の日に日勤は入れない。できれば遅番の次の日も日勤は入れない", "禁止|夜勤|日勤\n禁止|遅番|日勤"))
    }

    @Test fun aStrengthThatCanBeReadBothWaysIsAsked() {
        val weak = listOf("できるだけ守る（回避の並び）", "必ず守る（禁止の並び）")
        for (text in listOf("夜勤の次の日に日勤は避けたい", "原則として夜勤の次の日に日勤は入れない", "夜勤の次の日に日勤は入れないほうがいい", "夜勤の次の日に日勤は望ましくない")) {
            val q = asked(text, "禁止|夜勤|日勤")
            assertEquals(text, "どのくらい守る決まりにしますか？" to weak, q.ask!!.question to labels(q))
            assertEquals(listOf(listOf("回避 Dﾃ→B4"), listOf("禁止 Dﾃ→B4")), listOf(0, 1).map { pick(text, q, it).taken() })
        }
        // AI が「回避」と書いただけなら、文の言い切りのほう（必ず守る）を先の札にする
        assertEquals(weak.reversed(), labels(asked("夜勤の次の日に日勤は入れない", "回避|夜勤|日勤")))
        // AI の「回避」と「避けたい」がそろえば聞かない
        assertEquals(listOf("回避 Dﾃ→B4"), silent("夜勤の次の日に日勤は避けたい", "回避|夜勤|日勤"))
    }

    @Test fun severalPairsInOneSentenceAreSeparated() {
        val two = listOf("禁止 Dﾃ→B4", "禁止 Dﾃ→Cｵ")
        for (ai in listOf("禁止|夜勤|日勤|遅番", "禁止|夜勤|日勤\n禁止|夜勤|遅番"))
            for (text in listOf("夜勤の次の日は日勤も遅番も入れない", "夜勤の次の日に日勤と遅番は入れない", "夜勤の翌日は日勤・遅番なし")) assertEquals("$text / $ai", two, silent(text, ai))
        assertEquals(listOf("禁止 Dﾃ→B4", "禁止 Cｵ→B4"), silent("夜勤と遅番の次の日は日勤を入れない", "禁止|夜勤|日勤\n禁止|遅番|日勤"))
        // 1 つの文で、入れない並びとそうしたい並び
        assertEquals(listOf("禁止 Cｵ→B4", "守る Dﾃ→休"), silent("遅番の次の日は日勤を入れない、夜勤の次の日は休み", "禁止|遅番|日勤\n禁止|夜勤|休"))
        // 3 日続く並び
        assertEquals(listOf("禁止 Dﾃ→休→B4"), silent("夜勤、休み、日勤の並びは禁止", "禁止|夜勤|休|日勤"))
    }

    @Test fun permissionsReportsAndQuestionsAreNotRules() {
        for (text in listOf("夜勤の次の日に日勤を入れてもいい", "夜勤の次の日に日勤を入れても問題になりません", "夜勤の次の日に日勤を入れても文句は来ません", "夜勤の次の日の日勤は制限できません", "夜勤の次の日に日勤を入れてもらって構いません",
            "夜勤の次の日に日勤を入れていただいて結構です", "夜勤の次の日の日勤はありです", "夜勤の次の日は日勤でも平気", "夜勤の次の日に日勤を入れることは可能です", "夜勤の次の日の日勤を認めます",
            "先月は夜勤の次の日に日勤が入っていました", "夜勤の次の日に日勤が入っています", "夜勤の次の日は日勤が多いです", "夜勤の次の日は日勤ですか", "夜勤の次の日の日勤について相談です")) {
            // AI が決まりとして書いても、「入れない」を先の札にする。何も書かなければ、何も聞かない
            for (ai in kinds) assertEquals("$text / $ai", "決まりにしない", labels(asked(text, "$ai|夜勤|日勤")).first())
            assertEquals(text, emptyList<String>(), rules(text, "").rejected.map { it.line })
        }
        // 頼みの形の問いは、決まりの頼み
        for (text in listOf("夜勤の次の日は休みにできますか", "夜勤の次の日は休みにしてもらえませんか", "夜勤の次の日は休みにしません？")) assertEquals(text, listOf("守る Dﾃ→休"), firsts(text, "守る|夜勤|休み"))
    }

    @Test fun refusalsInOtherWordsAreRead() {
        for (text in listOf("夜勤の次の日に日勤を持ってこない", "夜勤の次の日に日勤が来ないように", "夜勤の次の日に日勤が続かないように", "夜勤の次の日の日勤は勘弁して", "夜勤の次の日は日勤以外で", "夜勤の次の日に日勤はありえない")) {
            assertEquals(text, listOf("禁止 Dﾃ→B4"), firsts(text, "禁止|夜勤|日勤").map { it.replace("回避", "禁止") })
            assertEquals(text, listOf("禁止 Dﾃ→B4"), firsts(text, "").map { it.replace("回避", "禁止") })
        }
        // 「休み以外は入れない」は、休みにしたい話
        assertEquals("この並びにしたい（守るとよい並び・できるだけ守る）", labels(asked("夜勤の次の日は休み以外は入れない", "禁止|夜勤|休み")).first())
    }

    // ---- 守るとよい並び ----

    @Test fun aSequenceSaidAsWantedIsTakenAsWantedWhateverTheRowSays() {
        for (text in listOf("夜勤の次の日は休みにする", "夜勤の次の日は休みにしてください", "夜勤の翌日は休み", "夜勤の次の日は休ませて", "できれば夜勤の次の日は休みがいい", "夜勤明けは休みでお願いします", "夜勤の次の日は、休みをあげて"))
            for (ai in kinds) assertEquals("$text / $ai", listOf("守る Dﾃ→休"), silent(text, "$ai|夜勤|休み"))
        // 日数を落とした行・足した行も、文の日数で入れる
        for (ai in listOf("守る|夜勤|休み", "守る|夜勤|休み|休み", "禁止|夜勤|休み")) assertEquals(ai, listOf("守る Dﾃ→休→休"), silent("夜勤の後は2日休みにして", ai))
        assertEquals(listOf("守る Dﾃ→休→B4"), silent("守るとよい並び\n・夜勤→休み→日勤", "守る|夜勤|休み|日勤"))
        // 途中で変わる 3 日の並びは、効き方（先頭のシフトを入れた日ごと）を確かめる
        assertEquals("「Dﾃ→休→B4」の順で入れますか？", asked("夜勤、休み、日勤の順で組んで", "守る|夜勤|休み|日勤").ask!!.question)
    }

    @Test fun aWantedSequenceCannotBeKeptWithoutFail() {
        // 「必ず」の入れ先は無い（守るとよい並びは、できるだけ守る決まり）＝弱くして入れるか、言い直すかを選ぶ
        val text = "夜勤の次の日は必ず休みにする"
        val q = asked(text, "守る|夜勤|休み")
        assertEquals("「Dﾃ の次の日は 休」を、できるだけ守る決まりで入れますか？" to listOf("できるだけ守る決まりで入れる", "決まりにしない（必ず守る決まりにしたい）"), q.ask!!.question to labels(q))
        assertEquals(listOf("守る Dﾃ→休"), pick(text, q, 0).taken())
        assertTrue(pick(text, q, 1).rejected.single().reason.contains("入れたくないシフトのほうを言い直してください"))
    }

    @Test fun twoWantedFollowersAreChosenOneByOne() {
        // 「休みか遅番」を 2 行とも入れると、どちらかは必ず守れない
        val text = "夜勤の次の日は休みか遅番にして"
        val q = asked(text, "守る|夜勤|休み\n守る|夜勤|遅番")
        assertEquals("Dﾃ の次の日は、どれにしますか？" to listOf("休", "Cｵ", "決まりにしない"), q.ask!!.question to labels(q))
        assertEquals(listOf("守る Dﾃ→Cｵ"), pick(text, q, 1).taken())
    }

    @Test fun theDayBeforeIsGuidedWhenWantedAndTurnedWhenForbidden() {
        // 「前の日は休み」を 休→夜勤 で入れると、休みの次の日をいつも夜勤にする決まりになる
        for (ai in listOf("守る|休み|夜勤", "守る|夜勤|休み")) {
            val p = rules("夜勤の前の日は休みにして", ai)
            assertEquals(ai, emptyList<String>() to listOf("「前の日」の決まり（休・Dﾃ）"), p.taken() to p.rejected.map { it.line })
        }
        // 入れない話は、日の順へ直して入る
        assertEquals(listOf("禁止 B4→Dﾃ"), silent("夜勤の前の日に日勤は入れない", "禁止|日勤|夜勤"))
        assertEquals("どちらの順を禁止しますか？" to "B4 の次の日に Dﾃ", asked("夜勤の前の日に日勤は入れない", "禁止|夜勤|日勤").let { it.ask!!.question to labels(it).first() })
    }

    @Test fun conditionsAndDaysAfterTheNextAreGuided() {
        // 「2日続いたら次の日は休み」は、どの夜勤にも効く並びにはできない
        val p = rules("夜勤が2日続いたら次の日は休み", "守る|夜勤|夜勤|休み")
        assertEquals(emptyList<String>() to listOf<AiInput.Ask?>(null), p.taken() to p.rejected.map { it.ask })
        assertTrue(p.rejected[0].line, p.rejected[0].line.startsWith("条件の付いた並び"))
        // 入れない話なら、3 日の並びで入る
        assertEquals(listOf("禁止 Dﾃ→Dﾃ→B4"), silent("夜勤が2日続いた次の日に日勤は入れない", "禁止|夜勤|夜勤|日勤"))
        // 「2日後」はすぐ次の日ではない＝「入れない」が先の札
        assertEquals("決まりにしない", labels(asked("夜勤の2日後に日勤は入れない", "禁止|夜勤|日勤")).first())
        // 「後2日間は日勤を入れない」は、次の日の決まりだけが入る
        val text = "夜勤の後2日間は日勤を入れない"
        for (ai in listOf("禁止|夜勤|日勤", "禁止|夜勤|日勤|日勤", "")) assertEquals(ai, listOf("禁止 Dﾃ→B4"), firsts(text, ai))
        assertTrue(rules(text, "禁止|夜勤|日勤").rejected.single().reason.contains("その後の日は決められません"))
        // 「後に日勤を2日続けて入れない」は、3 日の並び
        assertEquals(listOf("禁止 Dﾃ→B4→B4"), silent("夜勤の後に日勤を2日続けて入れない", "禁止|夜勤|日勤|日勤"))
    }

    @Test fun aLimitedTermAndOnePersonAreAskedBeforeARuleForEveryone() {
        for (text in listOf("今月だけ、夜勤の次の日は休みにして", "年末年始は夜勤の次の日を休みにして", "12月24日から31日までは、夜勤の次の日は休みにして", "第3週は夜勤の次の日は休み", "来週は夜勤の次の日を休みにする", "月末は夜勤の次の日を休みにして",
            "15日までは夜勤の次の日を休みにして")) {
            val q = asked(text, "守る|夜勤|休み")
            assertEquals(text, "どの日にも効く決まりとして入れますか？" to "決まりにしない（その期間だけの話）", q.ask!!.question to labels(q).first())
            assertEquals(text, listOf("守る Dﾃ→休"), pick(text, q, 1).taken())
        }
        assertEquals("どの日にも効く決まりとして入れますか？", asked("第3週は夜勤の次の日に日勤を入れない", "禁止|夜勤|日勤").ask!!.question)
        // 「今月は」は、作る月のどの日にも効く話
        assertEquals(listOf("守る Dﾃ→休"), silent("今月は夜勤の次の日を休みにする", "守る|夜勤|休み"))
        // 「第3週」の 3 週は、空ける日数ではない
        assertEquals(listOf("間に 4 日空ける（1日の次は 6日から）", "間に 3 日空ける（1日の次は 5日から）", "決まりにしない"), labels(asked("第3週は夜勤を4日空ける", "間隔|夜勤|4")))
        for (text in listOf("山本さんは夜勤の次の日は休みにして", "新人は夜勤の次の日に日勤を入れない"))
            assertEquals(text, "全員の決まりとして入れますか？", rules(text, if ("休み" in text) "守る|夜勤|休み" else "禁止|夜勤|日勤").rejected.single().ask!!.question)
    }

    // ---- 同じシフトの続け方 ----

    @Test fun aRunIsTakenByTheDaysOfTheSentence() {
        // 「2日まで」は 3 つ並べて禁止。AI の行の日数が違っても、文の日数で入れる
        val three = listOf("禁止 Dﾃ→Dﾃ→Dﾃ")
        for (text in listOf("夜勤は2日連続まで", "夜勤の3連続は禁止", "夜勤は3日以上続けないでください", "夜勤は2日まで。それ以上は続けないで", "夜勤は2日まで、それ以上は続けない", "夜勤は最大2日連続まで", "夜勤は2日連続までで3連続はなし",
            "夜勤は2日を超えて続けない", "夜勤は4連続も3連続もだめ", "夜勤が3日続いたらだめ", "夜勤は2連続でストップ"))
            for (n in 2..4) assertEquals("$text / $n", three, silent(text, "禁止" + "|夜勤".repeat(n)))
        assertEquals(listOf("回避 Dﾃ→Dﾃ→Dﾃ"), silent("なるべく夜勤は2日まで。それ以上は続けないで", "禁止|夜勤|夜勤|夜勤"))
        assertEquals(listOf("禁止 Dﾃ→Dﾃ"), silent("夜勤は続けて入れない", "禁止|夜勤|夜勤"))
        // 続けるなら何日以上
        assertEquals(listOf("守る 休→休"), silent("休みは2日以上続けて", "守る|休み|休み"))
        assertEquals(listOf("守る 休→休→休"), silent("連休は3日以上にして", "守る|休み|休み"))
        assertEquals(listOf("守る 休→休"), silent("単発の休みは避けて", "禁止|休み|休み"))
    }

    @Test fun aRunWithTwoReadingsIsAskedFromTheNearest() {
        // 「3連続までは入れない」は、3 日までか 2 日までか決まらない。「3日連続、4日連続はなし」は 2 日まで
        for ((text, first) in listOf("夜勤は3連続までは入れない" to "3日まで（4日は続けない）", "夜勤は3日連続、4日連続はなし" to "2日まで（3日は続けない）", "夜勤は3日続いてもいいけど4日は続けないで" to "3日まで（4日は続けない）")) {
            val q = asked(text, "")
            assertEquals(text, "Dﾃ は何日まで続けてよいですか？" to first, q.ask!!.question to labels(q).first())
        }
        // 下限と上限の両方: AI の行があれば文のとおりの 2 行、無ければ両方を 1 枚の札で
        val text = "夜勤は2日以上、3日以内で続けて"
        assertEquals(listOf("禁止 Dﾃ→Dﾃ→Dﾃ→Dﾃ", "守る Dﾃ→Dﾃ"), silent(text, "守る|夜勤|夜勤"))
        val q = asked(text, "")
        assertEquals("2 日以上・3日まで（2 日以上続けて、4日は続けない）", labels(q).first())
        assertEquals(listOf("守る Dﾃ→Dﾃ", "禁止 Dﾃ→Dﾃ→Dﾃ→Dﾃ"), pick(text, q, 0).taken())
        // 「2日続けて入れて」は、何日以上か・何日までか・ちょうどかが決まらない
        assertEquals(listOf("続けるなら 2 日以上（守るとよい並び）", "2日まで（3日は続けない）", "ちょうど 2 日（2 日以上で、3日は続けない）", "決まりにしない"), labels(asked("夜勤は2日続けて入れて", "守る|夜勤|夜勤")))
        // 続けてもいい・続いているという話は、決まりにしない
        for (t in listOf("夜勤は2日続けてもいい", "夜勤が2日続いています", "夜勤を2日続けて入れても問題ありません", "夜勤の3連続は禁止しない")) {
            assertEquals(t, "決まりにしない", labels(asked(t, "禁止|夜勤|夜勤|夜勤")).first())
            assertEquals(t, emptyList<String>(), rules(t, "").rejected.map { it.line })
        }
        // 並びは 5 日分まで
        assertEquals(emptyList<String>() to listOf("Dﾃ は 5 日まで続けてよい"), rules("夜勤は6日続けないで", "禁止|夜勤|夜勤|夜勤|夜勤|夜勤").let { p -> p.taken() to p.rejected.map { it.line } })
    }

    // ---- シフトの間隔 ----

    @Test fun aGapIsChosenByTheDate() {
        // 「3日空ける」は間の日数、アプリの決まりは次に入れるまでの日数＝1 日ずれるので、AI の日数によらず日付で選ぶ
        val ask = "Dﾃ を入れたら、次の Dﾃ はいつから入れてよいですか？"
        for (text in listOf("夜勤と夜勤の間は3日空けて", "夜勤は間を3日空けて", "夜勤は中3日で", "夜勤は3日空けて入れて", "夜勤の間に3日以上の間を空ける")) for (ai in listOf("間隔|夜勤|3", "間隔|夜勤|4", "期間|3|夜勤|1", "")) {
            val q = asked(text, ai)
            assertEquals("$text / $ai", ask to "間に 3 日空ける（1日の次は 5日から）", q.ask!!.question to labels(q).first())
            assertEquals("$text / $ai", listOf("間隔 Dﾃ 4"), pick(text, q, 0).taken())
        }
        // 「次まで4日」は、次に入れるまでの日数が先
        assertEquals("間に 3 日空ける（1日の次は 5日から）", labels(asked("夜勤は次の夜勤まで4日空けて", "間隔|夜勤|4")).let { it.first { l -> "3 日空ける" in l } })
        // 間が 1 日なら、続けて入れない決まり
        assertEquals(listOf("禁止 Dﾃ→Dﾃ"), firsts("夜勤と夜勤の間は1日空けて", "間隔|夜勤|1"))
        // 日付の例があれば、聞かずに決まる
        for (text in listOf("夜勤の間は3日空けて。9日に入った人は次は13日から", "夜勤は次まで4日以上空ける（間に3日空く）")) assertEquals(text, listOf("間隔 Dﾃ 4"), silent(text, "間隔|夜勤|3"))
    }

    @Test fun daysWithoutTheSameShiftForbidTheNextDayToo() {
        // 間隔の決まりは、続けて入れた日をひとかたまりに数える＝「後2日間は夜勤を入れない」には、続けて入れない決まりも要る
        for (text in listOf("夜勤の後2日間は夜勤を入れない", "夜勤をしたら2日は夜勤を入れない")) for (ai in listOf("間隔|夜勤|2", "禁止|夜勤|夜勤|夜勤", "")) {
            val q = asked(text, ai)
            assertEquals("$text / $ai", "間に 2 日空ける（1日の次は 4日から。続けて入れるのもなし）", labels(q).first())
            assertEquals("$text / $ai", listOf("間隔 Dﾃ 3", "禁止 Dﾃ→Dﾃ"), pick(text, q, 0).taken())
        }
    }

    @Test fun aGapNotToBeTooWideBecomesAPeriod() {
        val text = "夜勤の間は4日より空けないで"
        val q = asked(text, "間隔|夜勤|4")
        assertEquals("Dﾃ の間は、どこまで空いてよいですか？" to "間は 4 日まで（どの 5 日間にも Dﾃ を 1 回以上）", q.ask!!.question to labels(q).first())
        assertEquals(listOf("期間 5 Dﾃ 1"), pick(text, q, 0).taken())
        // 間隔を決めない話は、聞かない
        assertEquals(emptyList<String>(), rules("夜勤の間隔はばらばらでかまいません", "").rejected.map { it.line })
    }

    // ---- すぐそばの別の話と混ぜない ----

    @Test fun aDayOffBeforeABannedShiftStaysWanted() {
        // 「休み、日勤は入れない」の「入れない」は、日勤だけの話
        for (text in listOf("夜勤の次の日は休み、日勤は入れない", "夜勤の次の日は休み。日勤は入れない", "夜勤の次の日は休みにして、日勤は入れないで")) for (ai in kinds)
            assertEquals("$text / $ai", setOf("守る Dﾃ→休", "禁止 Dﾃ→B4"), silent(text, "$ai|夜勤|休み\n禁止|夜勤|日勤").toSet())
        // 「休みも日勤も」「休みと日勤は」は、両方の話
        for (text in listOf("夜勤の次の日は休みも日勤も入れない", "夜勤の次の日は休みと日勤は入れない")) assertEquals(text, listOf("禁止 Dﾃ→休", "禁止 Dﾃ→B4"), silent(text, "禁止|夜勤|休み\n禁止|夜勤|日勤"))
        // 続きの文だけで言ったシフトを AI が落としたら、札で
        for (text in listOf("夜勤の次の日は休み。日勤は入れない", "夜勤の次の日は休みです。日勤は組まないでください")) {
            val p = rules(text, "守る|夜勤|休み")
            assertEquals(text, listOf("守る Dﾃ→休"), p.taken())
            assertEquals(text, "禁止する（Dﾃ→B4 を入れない）", labels(p.rejected.single()).first())
        }
        // 後ろの文が、人・曜日・回数の話なら、この並びの続きではない
        for (text in listOf("夜勤の次の日は休み。新人は遅番を入れない", "夜勤の次の日は休み。土日は日勤を入れない")) assertEquals(text, listOf("守る Dﾃ→休"), silent(text, "守る|夜勤|休み"))
    }

    @Test fun nothingButTheDayOffIsAskedAsAWantedSequence() {
        // 「それ以外は入れない」は、できるだけ守る決まりでよいかを確かめる（禁止|夜勤|休み と書いた行でも、1 枚目は「この並びにしたい」）
        for (text in listOf("夜勤の次の日は休み、それ以外は入れない", "夜勤の次の日は休み。ほかのシフトは入れないで", "夜勤の次の日は休みだけにして、ほかは入れない", "夜勤の翌日は休み（それ以外は不可）", "夜勤の次の日は休み、勤務は禁止"))
            for (ai in listOf("禁止", "守る")) assertEquals("$text / $ai", listOf("守る Dﾃ→休"), firsts(text, "$ai|夜勤|休み"))
        // 休みを 2 つの言い方で言って食い違う文は、黙って決めない
        assertEquals("この並びにしたい（守るとよい並び・できるだけ守る）", labels(asked("夜勤の次の日は休み、公休は入れない", "守る|夜勤|休み")).first())
    }

    @Test fun aLimitOfWorkingDaysIsNotTheRunOfTheShiftBesideIt() {
        // 「連勤」がすべての勤務の話なら、そばのシフト・「6日目は休み」・「1日は休み」に引かれない
        for ((text, n) in listOf("連勤は5日まで。6日目は休み" to 5, "連勤は5日まで（夜勤を含む）" to 5, "夜勤入りから数えて5連勤まで" to 5, "5日連続で働いたら1日は休みにする" to 5, "連続勤務はしない" to 1)) {
            val q = asked(text, "")
            assertEquals(text, "何連勤までにしますか？" to "${n}連勤まで（${n + 1}連勤にしない）", q.ask!!.question to labels(q).first())
            assertEquals(text, listOf("期間 ${n + 1} 休 1"), pick(text, q, 0).taken())
        }
        // シフトに掛かる「連勤」は、そのシフトの続け方
        for (text in listOf("夜勤は、3連勤まで", "夜勤の連勤は3日まで", "夜勤について。連続勤務は3日まで")) {
            val q = asked(text, "")
            assertEquals(text, "Dﾃ は何日まで続けてよいですか？" to "3日まで（4日は続けない）", q.ask!!.question to labels(q).first())
        }
        // 両方を言った文は、それぞれの数で
        assertEquals(listOf("2日まで（3日は続けない）", "5連勤まで（6連勤にしない）"), rules("夜勤は2連続までで連勤は5日まで", "").rejected.map { labels(it).first() })
    }

    @Test fun aGapSaidWithTwoNumbersKeepsBothEnds() {
        // 「3日から5日あけて」は、短いほうが空ける日数。「3日以上5日以内」は、空けすぎない話も
        for (text in listOf("夜勤は3日から5日間あけて入れる", "夜勤は3〜5日あけて入れる")) assertEquals(text, "間に 3 日空ける（1日の次は 5日から）", labels(asked(text, "間隔|夜勤|3")).first())
        assertEquals(listOf("間に 3 日空ける（1日の次は 5日から）", "間は 5 日まで（どの 6 日間にも Dﾃ を 1 回以上）"), rules("夜勤の間は3日以上5日以内", "").rejected.map { labels(it).first() })
        // 休みの「3日おき」は、空けすぎない話
        assertEquals("間は 3 日まで（どの 4 日間にも 休 を 1 回以上）", labels(asked("休みは3日おきに入れて", "間隔|休み|3")).first())
    }

    @Test fun theSameWordsWithKaraAreASequence() {
        for (text in listOf("日勤からの夜勤は禁止", "日勤から夜勤は禁止")) assertEquals(text, listOf("禁止 B4→Dﾃ"), silent(text, "禁止|日勤|夜勤"))
        // 後ろの「入れない」がどこまで掛かるか決まらない並びは、聞く
        val p = rules("夜勤の次の日は日勤、遅番の次の日は夜勤を入れない", "禁止|遅番|夜勤")
        assertEquals(listOf("禁止 Cｵ→Dﾃ") to listOf("この並び（Dﾃ→B4）をどうしますか？"), p.taken() to p.rejected.map { it.ask!!.question })
    }

    // ---- 勤務全体の連勤と、シフトごとの続け方 ----

    private fun run(sym: String, n: Int) = "禁止 " + List(n + 1) { sym }.joinToString("→")
    /** 1 枚目の札で答えたときに入る決まり（順は見ない）。[lines]＝入れ先の無い話の案内。 */
    private fun expect(text: String, vararg taken: String, ai: String = "", lines: List<String> = emptyList()) {
        assertEquals("$text / $ai", taken.toSet(), firsts(text, ai).toSet())
        assertEquals("$text / $ai", lines, rules(text, ai).rejected.filter { it.ask == null }.map { it.line })
    }

    @Test fun eachShiftKeepsItsOwnDaysUnderTheHeadingOfRuns() {
        // 「連勤は、日勤は4日まで、夜勤は2日まで」は、シフトごとの日数だけ（勤務全体の連勤は聞かない）
        for (text in listOf("連勤は、日勤は4日まで、夜勤は2日まで", "連勤は日勤が4日まで。夜勤は2日まで", "日勤の連勤は4日まで。夜勤は2日まで", "連勤の上限は日勤4日・夜勤2日", "連勤の上限：日勤4、夜勤2", "連続勤務は、日勤なら4日、夜勤なら2日まで",
            "連勤の上限 夜勤は2日まで、日勤は4日まで", "【連勤】夜勤2日まで、日勤4日まで", "連勤：夜勤2日、日勤4日", "連勤について。夜勤は2日まで。日勤は4日まで", "連勤の上限。夜勤は2日まで。日勤は4日まで")) expect(text, run("B4", 4), run("Dﾃ", 2))
        expect("連勤の上限：日勤4日、夜勤2日、遅番3日", run("B4", 4), run("Dﾃ", 2), run("Cｵ", 3))
        for (text in listOf("夜勤だけの連勤は2日まで", "夜勤ばかりの連勤は2日まで", "連勤は、夜勤は2日までにしてください")) expect(text, run("Dﾃ", 2))
        expect("夜勤のみの連勤は3日まで", run("Dﾃ", 3))
        // 5 日まで続けてよい決まりは、並び（5 日分まで）に入らない
        for (text in listOf("連勤は日勤なら5日、夜勤なら2日まで", "夜勤の3連勤はなし、日勤は5連勤まで")) expect(text, run("Dﾃ", 2), lines = listOf("B4 は 5 日まで続けてよい"))
    }

    @Test fun theLimitOfAllWorkAndOfOneShiftAreBothKept() {
        for (text in listOf("連勤は5日まで。夜勤は2日まで", "5連勤まで。夜勤は2日まで", "全体で5連勤まで。夜勤は2日まで", "連勤は、多くても5日まで、夜勤は2日まで")) expect(text, run("Dﾃ", 2), "期間 6 休 1")
        for (text in listOf("連勤の上限は5日。夜勤は3日", "連勤の上限を5日にして。夜勤は3日")) expect(text, run("Dﾃ", 3), "期間 6 休 1")
        expect("連勤は最長5日。夜勤は2日。遅番は3日", run("Dﾃ", 2), run("Cｵ", 3), "期間 6 休 1")
        for (text in listOf("夜勤は3連勤まで、連勤は6日まで", "夜勤は3連勤まで、全体で6連勤まで")) expect(text, run("Dﾃ", 3), "期間 7 休 1")
        for (text in listOf("連勤の上限は5日にしてください", "連勤は5日にして")) expect(text, "期間 6 休 1")
        expect("夜勤を含む連勤は4日まで", "期間 5 休 1")
        // 隣の回数・人数は、続け方ではない
        for (tail in listOf("夜勤は8日まで", "夜勤は2回まで", "夜勤は月8回まで", "休みは2日まで")) expect("連勤は5日まで。$tail", "期間 6 休 1")
        // 「夜勤は月8回まで、3連勤まで」の 3 連勤は夜勤の話＝同じことを二度聞かない。文を分けたときと、並びに入らない 5 連勤からは、勤務全体の話かも聞く
        for (text in listOf("夜勤は月8回まで、3連勤まで", "夜勤は1日2人まで、3連勤まで")) assertEquals(text, listOf("Dﾃ は何日まで続けてよいですか？"), rules(text, "").rejected.mapNotNull { it.ask?.question })
        expect("夜勤は月8回まで。3連勤まで", run("Dﾃ", 3), "期間 4 休 1")
        expect("夜勤は月4回まで、5連勤まで", "期間 6 休 1", lines = listOf("Dﾃ は 5 日まで続けてよい"))
        // 休み・並びのすぐ後の「連勤」は、勤務全体の話
        expect("休みは月9回、5連勤まで", "期間 6 休 1")
        assertEquals(listOf("守る Dﾃ→休", "期間 6 休 1"), firsts("夜勤の次の日は休み、5連勤まで", ""))
        assertEquals(listOf("守る Dﾃ→休", "期間 5 休 1"), firsts("夜勤の次の日は休み、4連勤まで", "守る|夜勤|休み"))
    }

    @Test fun alsoGivesTheSameRuleToAnotherShift() {
        val two = arrayOf(run("Dﾃ", 2), run("B4", 2))
        for (tail in listOf("。日勤も", "。日勤も同じ", "。日勤も同様に", "、日勤も")) expect("夜勤は続けて2日まで$tail", *two)
        for (tail in listOf("日勤と遅番も", "日勤も遅番も")) expect("夜勤は続けて2日まで。$tail", *two, run("Cｵ", 2))
        expect("できれば夜勤は続けて2日まで。日勤も", *two.map { it.replace("禁止", "回避") }.toTypedArray())
        expect("夜勤は続けて2日まで。日勤は4日まで", run("Dﾃ", 2), run("B4", 4))
        // 人・休み・別の決まりの「も」、回数・人数の話は、この続け方ではない
        for (tail in listOf("佐藤 直美さんも", "休みも", "日勤も入れない", "日勤は月に4日まで", "日勤は4人まで", "日勤は3日以上", "休みは3日まで", "日勤は4回まで")) assertEquals(tail, listOf("Dﾃ は何日まで続けてよいですか？"), rules("夜勤は続けて2日まで。$tail", "").rejected.mapNotNull { it.ask?.question })
        expect("夜勤は続けるなら2日以上。日勤も", "守る Dﾃ→Dﾃ", "守る B4→B4")
        expect("夜勤は続けるなら2日以上、3日まで。日勤も", "守る Dﾃ→Dﾃ", run("Dﾃ", 3), "守る B4→B4", run("B4", 3))
        // 並びの「も」
        for (tail in listOf("。遅番も", "。遅番もです", "、遅番も", "。遅番も同じ")) {
            val p = rules("夜勤の次の日に日勤は入れない$tail", "禁止|夜勤|日勤")
            assertEquals(tail, listOf("禁止 Dﾃ→B4") to "この並び（Dﾃ→Cｵ）をどうしますか？", p.taken() to p.rejected.single().ask!!.question)
            assertEquals(tail, "禁止する（Dﾃ→Cｵ を入れない）", labels(p.rejected.single()).first())
        }
        expect("できれば夜勤の次の日に日勤は入れない。遅番も同様", "回避 Dﾃ→B4", "回避 Dﾃ→Cｵ", ai = "回避|夜勤|日勤")
        for (tail in listOf("遅番の次の日も", "遅番の次の日も同じ", "遅番の次の日も休み")) expect("夜勤の次の日は休み。$tail", "守る Dﾃ→休", "守る Cｵ→休", ai = "守る|夜勤|休み")
        expect("夜勤の次の日に日勤は入れない。遅番の次の日も", "禁止 Dﾃ→B4", "禁止 Cｵ→B4", ai = "禁止|夜勤|日勤")
    }

    @Test fun aRefusalAfterADayOffIsAboutTheNextDay() {
        // 「夜勤の次の日は休み。日勤は入れない」の後ろの文も、夜勤の次の日の話
        for (tail in listOf("日勤は入れない", "日勤は入れないので、よろしくお願いします", "日勤は入れないでね", "日勤は入れない方向で", "日勤はなし", "日勤禁止")) expect("夜勤の次の日は休み。$tail", "守る Dﾃ→休", "禁止 Dﾃ→B4", ai = "守る|夜勤|休み")
        expect("夜勤の次の日は休み。夜勤は入れない", "守る Dﾃ→休", "禁止 Dﾃ→Dﾃ", ai = "守る|夜勤|休み")
        expect("夜勤の次の日は休み。日勤は入れない、難しければいいです", "守る Dﾃ→休", "回避 Dﾃ→B4", ai = "守る|夜勤|休み")
        expect("夜勤の次の日は休み。日勤は続けて入れない", "守る Dﾃ→休", run("B4", 1), ai = "守る|夜勤|休み")
        expect("夜勤の次の日は休み。日勤は3日連続で入れない", "守る Dﾃ→休", run("B4", 2), ai = "守る|夜勤|休み")
        for (tail in listOf("日勤は多めに", "日勤は入れてもいい", "日勤は12日に入れない", "遅番はいい", "遅番は入れて")) assertEquals(tail, listOf("守る Dﾃ→休"), rules("夜勤の次の日は休み。$tail", "守る|夜勤|休み").let { p -> assertTrue(tail, p.rejected.none { it.ask != null }); p.taken() })
    }

    @Test fun theDayAfterTheNextIsAThreeDaySequenceOrGuided() {
        expect("夜勤の次の日は日勤を入れない。その次の日も入れない", "禁止 Dﾃ→B4", ai = "禁止|夜勤|日勤", lines = listOf("2 日後の決まり（Dﾃ・B4）"))
        expect("夜勤の次の日は日勤を入れない。その次の日は休み", "禁止 Dﾃ→B4", ai = "禁止|夜勤|日勤", lines = listOf("2 日後の決まり（Dﾃ・休）"))
        val three = "夜勤の次の日は休み、その次の日は日勤を入れない"
        assertEquals(setOf("守る Dﾃ→休", "禁止 Dﾃ→休→B4"), silent(three, "守る|夜勤|休み\n禁止|夜勤|休み|日勤").toSet())
        expect(three, "守る Dﾃ→休", "禁止 Dﾃ→休→B4")
        assertEquals(listOf("禁止 Dﾃ→休→B4"), silent("夜勤の次の日が休みなら、その次の日は日勤を入れない", "禁止|夜勤|休み|日勤"))
        for ((text, seq) in listOf("夜勤の次の日は休み、その次の日も休み" to "Dﾃ→休→休", "夜勤の次の日は休み、その次の日は日勤" to "Dﾃ→休→B4")) {
            assertEquals(text, listOf("「$seq」の順で入れますか？"), rules(text, "").rejected.map { it.ask?.question })
            expect(text, "守る $seq")
        }
        assertEquals(listOf("守る Dﾃ→休→休"), silent("夜勤の次の日は休み、その次の日も休みにする", "守る|夜勤|休み|休み"))
    }

    @Test fun onlyTheShiftRightBeforeTheRefusalIsForbiddenSilently() {
        // 「日勤、休みは入れない」の「入れない」が日勤にも掛かるかは決まらない（禁止の行が 2 つとも出ても、日勤のほうは聞く）
        val text = "夜勤の次の日は日勤、休みは入れない"
        for ((ai, first) in listOf("禁止|夜勤|日勤\n禁止|夜勤|休み" to "禁止する（Dﾃ→B4 を入れない）", "守る|夜勤|日勤\n禁止|夜勤|休み" to "この並びにしたい（守るとよい並び・できるだけ守る）")) {
            val p = rules(text, ai)
            assertEquals(ai, listOf("禁止 Dﾃ→休") to "この並び（Dﾃ→B4）をどうしますか？", p.taken() to p.rejected.single().ask!!.question)
            assertEquals(ai, first, labels(p.rejected.single()).first())
        }
        for ((words, ks) in listOf("日勤、遅番" to listOf("日勤" to "B4", "遅番" to "Cｵ"), "日勤、遅番、休み" to listOf("日勤" to "B4", "遅番" to "Cｵ", "休み" to "休"), "日勤と休み" to listOf("日勤" to "B4", "休み" to "休")))
            assertEquals(words, ks.map { "禁止 Dﾃ→${it.second}" }, silent("夜勤の次の日は${words}は入れない", ks.joinToString("\n") { "禁止|夜勤|${it.first}" }))
    }

    @Test fun afterDoingAShiftIsAskedAsTheNextDay() {
        // 「夜勤に入ったら休み」は、次の日とは言っていない＝文に近い札から聞く
        for (text in listOf("夜勤に入ったら休みにして", "夜勤をしたら休ませて", "夜勤をやったら必ず休み", "夜勤が終わったら休み")) for (ai in listOf("", "守る|夜勤|休み")) assertEquals("$text / $ai", listOf("守る Dﾃ→休"), asked(text, ai).let { pick(text, it, 0).taken() })
        for (text in listOf("夜勤に入ったら日勤は入れない", "夜勤に入った人は日勤に入れない")) for (ai in listOf("", "禁止|夜勤|日勤").filter { "人は" !in text || it != "" }) {
            val q = asked(text, ai)
            assertEquals("$text / $ai", listOf("禁止する（Dﾃ→B4 を入れない）", "避ける（Dﾃ→B4 をできるだけ入れない）", "決まりにしない"), labels(q))
            assertTrue(q.reason, "すぐ次の日に効きます" in q.reason)
        }
        assertEquals("避ける（Dﾃ→B4 をできるだけ入れない）", labels(asked("できれば夜勤に入ったら日勤は入れないで", "")).first())
        // 「次は」と言っていれば、次の日の話
        assertEquals(listOf("守る Dﾃ→休"), silent("夜勤に入ったら次は休み", "守る|夜勤|休み"))
        // 続いた後の話: 休みは条件の付いた並び（入れ先が無い）、入れない話は並びで入る
        for (text in listOf("夜勤が2日続いたら休み", "夜勤を2回やったら休み", "夜勤を2回続けたら休みにして", "夜勤2連続のあとは休み", "夜勤が続いたら休みにして", "2連続で夜勤をしたら休みを入れる")) for (ai in listOf("", "守る|夜勤|夜勤|休み", "守る|夜勤|休み"))
            assertEquals("$text / $ai", emptyList<String>() to listOf("条件の付いた並び（Dﾃ→Dﾃ→休）" to true), rules(text, ai).let { p -> p.taken() to p.rejected.map { it.line to (it.ask == null) } })
        expect("夜勤が2日続いたら日勤は入れない", "禁止 Dﾃ→Dﾃ→B4")
        // 報告・問い・許しは、決まりではない
        for (text in listOf("夜勤に入ったら日勤が入っていました", "夜勤をしたら休みが少ないです", "夜勤に入ったら休みは取れますか", "夜勤に入ったら日勤も入れてもいい")) assertEquals(text, emptyList<String>(), rules(text, "").rejected.map { it.line })
        // 6 日分からの並びは入らない
        for (ai in listOf("", "禁止|日勤|日勤|日勤|日勤|日勤|遅番")) expect("日勤が5日続いた次の日に遅番は入れない", ai = ai, lines = listOf("並び（B4→B4→B4→B4→B4→Cｵ）"))
        for (ai in listOf("", "守る|日勤|日勤|日勤|日勤|日勤|休み")) expect("日勤が5日続いたら休みを入れて", ai = ai, lines = listOf("条件の付いた並び（B4→B4→B4→B4→B4→休）"))
    }

    @Test fun aRuleWithRestMeIsNotAlsoGuidedAsAWish() {
        // 「休ませて」は決まりの中の言い方＝聞いた・案内したその文に、希望の入口の案内を足さない
        for (text in listOf("夜勤の次の日は休ませて", "夜勤が2回続いたら休ませて", "5連勤したら休ませて", "連勤は5日まで。6日目は休ませて")) assertTrue(text, rules(text, "").rejected.let { r -> r.isNotEmpty() && r.none { it.line == "希望" } })
        for (text in listOf("夜勤の次の日は日勤を入れない。9日は休みたいです", "夜勤が2日続いたら休ませて。直美さんは9日休みたい", "3日目は休みたい")) assertTrue(text, rules(text, "").rejected.any { it.line == "希望" })
    }

    @Test fun periodsInPairsAreTakenAsSaid() {
        // 「7日に2回、14日に4回」は、組のとおりの 2 行だけを聞かずに入れる
        val seven = "期間|7|休み|2\n期間|14|休み|4"
        for (text in listOf("休みを7日に2回、14日に4回", "週に2日、2週間に4日は休みを入れて")) assertEquals(text, listOf("期間 7 休 2", "期間 14 休 4"), silent(text, seven))
        for (text in listOf("休みは5日の中に1回以上、14日の中に4回以上", "5日に1回、14日に4回は休みを入れて")) assertEquals(text, listOf("期間 5 休 1", "期間 14 休 4"), silent(text, "期間|5|休み|1\n期間|14|休み|4"))
        assertEquals(listOf("期間 7 休 2", "期間 14 休 5"), silent("休みは週2日以上、2週間で5日以上", "期間|7|休み|2\n期間|14|休み|5"))
        assertEquals(listOf("期間 7 休 1", "期間 14 休 3"), silent("7日間で最低1日、14日間で最低3日の休みを確保", "期間|7|休み|1\n期間|14|休み|3"))
        // 入れ違えた行は、文の組から
        val p = rules("休みを7日に2回、14日に4回", "期間|7|休み|4\n期間|14|休み|2")
        assertEquals(emptyList<String>() to listOf("7 日の中に 2 回以上（文の組）", "14 日の中に 4 回以上（文の組）"), p.taken() to p.rejected.map { labels(it).first() })
    }

    @Test fun bothEndsOfAGapAreAskedSeparately() {
        assertEquals(listOf("間に 2 日空ける（1日の次は 4日から）", "間は 6 日まで（どの 7 日間にも Dﾃ を 1 回以上）"), rules("夜勤の間隔は最低3日、最大7日", "").rejected.map { labels(it).first() })
        assertEquals(listOf("間に 3 日空ける（1日の次は 5日から）", "間は 5 日まで（どの 6 日間にも Dﾃ を 1 回以上）"), rules("夜勤は3日空けて、5日以内", "").rejected.map { labels(it).first() })
    }

    @Test fun theDaysOfAGapAreNotTheCountOfAPerson() {
        for (t in listOf("直美さんは夜勤なし。夜勤の間は3日空ける", "夜勤は中3日で。直美さんは夜勤なし", "直美さんは夜勤なし、夜勤の間は3日空ける"))
            for (zero in listOf("|0", "0|0")) rules(t, "回数|直美|夜勤|$zero\n間隔|夜勤|3").let { p ->
                assertEquals(t, listOf("0" to "0"), p.items.filterIsInstance<AiInput.RuleDraft.StaffRange>().map { it.lo to it.hi })
                assertEquals(t, listOf("間に 3 日空ける（1日の次は 5日から）"), p.rejected.map { labels(it).first() })
            }
        assertEquals(listOf("0" to "0"), rules("直美さんは夜勤なし。夜勤は1日2人", "回数|直美|夜勤||0").items.filterIsInstance<AiInput.RuleDraft.StaffRange>().map { it.lo to it.hi })
        // 日を言った話は、月ずっとの「なし」ではない
        assertEquals(0, rules("直美さんは3日は夜勤なし。夜勤の間は3日空ける", "回数|直美|夜勤||0").items.size)
    }

    // ---- AI が書かなかった決まり ----

    @Test fun whatTheRowsLeftOutIsProposedByCards() {
        for ((text, taken) in listOf("できれば夜勤の次の日に日勤は入れない" to "回避 Dﾃ→B4", "夜勤の次の日は休みにして" to "守る Dﾃ→休", "夜勤は2日連続まで" to "禁止 Dﾃ→Dﾃ→Dﾃ", "夜勤と夜勤の間は3日空けて" to "間隔 Dﾃ 4")) {
            val q = asked(text, "")
            assertEquals(text, listOf(taken), pick(text, q, 0).taken())
            assertTrue(text, "決まりにしない" in labels(q))
        }
        // ほかの行だけがあっても、残りを聞く
        val p = rules("夜勤の次の日は休みにして。遅番の次の日に日勤は入れない", "守る|夜勤|休み")
        assertEquals(listOf("守る Dﾃ→休") to listOf("この並び（Cｵ→B4）をどうしますか？"), p.taken() to p.rejected.map { it.ask!!.question })
        // あいさつの「夜勤、みんな頑張ってくれて」に書いた行は、捨てる
        assertEquals(listOf("禁止 Cｵ→B4"), silent("夜勤、みんな頑張ってくれてありがとう。遅番の次の日に日勤は入れない", "守る|夜勤|夜勤\n禁止|遅番|日勤"))
    }

    /** 入口の例文（`AI_RULE_HINT`）は、正しく読んだ行なら、間隔の日数を日付で確かめるだけで全部入る。 */
    @Test fun theExampleOnTheScreenGoesIn() {
        val now = st.copy(shifts = st.shifts + listOf(Shift("早番", "Aｱ", "", ""), Shift("有給", "有", "", "")), groups = listOf(Group("ベテラン", "V"), Group("新人グループ", "N")),
            staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 1)), groupShift = List(2) { List(6) { 1 } }, groupShiftApt = List(2) { List(6) { "" } }, schedule = List(2) { List(31) { 0 } })
        val text = "Dﾃ の翌日に Aｱ は入れない。できれば Dﾃ の翌日は休み。Dﾃ は次まで5日以上空ける。7日の中に休みを2回以上。佐藤さんの Dﾃ は月2〜4回。第3週は新人グループの全員に有・休・Dﾃ以外を1日以上"
        val p = AiInput.parseRules(now, "禁止|Dﾃ|Aｱ\n守る|Dﾃ|休み\n間隔|Dﾃ|5\n期間|7|休み|2\n回数|佐藤|Dﾃ|2|4\n以外|新人グループ|第3週|有・休・Dﾃ|1", AiInput.Heard(now, text))
        assertEquals(listOf("禁止の並び", "守るとよい並び", "期間の制約"), p.items.take(3).map { AiInput.describe(now, it).substringBefore('（') })
        val q = p.rejected.single()
        assertEquals(listOf("間に 4 日空ける（1日の次は 6日から）", "間に 5 日空ける（1日の次は 7日から）", "決まりにしない"), q.ask!!.options.map { it.label })
        val gap = AiInput.parseRules(now, AiInput.fill(q, q.ask!!.options[0].value), AiInput.Heard(now, text, check = false)).items
        assertEquals(6, AiInput.applyRules(now, p.items + gap).let { a -> assertEquals(listOf(GapRow("Dﾃ", "5")), a.state.consGap); a.added })
    }

    // ---- 前後に付いた別の話 ----

    @Test fun whatIsAddedAroundTheRequestDoesNotTurnIt() {
        for (t in listOf("夜勤のあとは休みにしてください、会議も入れないで", "夜勤のあとは休みにしてください、残業もなしで", "夜勤明けはなるべく休みにしてほしいです、体がつらいので", "夜勤明けは休みにしてほしい、無理はさせないで"))
            for (ai in kinds) assertEquals("$t / $ai", listOf("守る Dﾃ→休"), silent(t, "$ai|夜勤|休み"))
        assertEquals(listOf("守る Dﾃ→Cｵ"), silent("夜勤の次の日は遅番でお願いします、朝はつらいので", "守る|夜勤|遅番"))
        // 入れたときに起きる悪いことを言うのは、入れない話。前にあったことだけなら聞く
        for (t in listOf("夜勤の次の日に日勤を入れると、苦情が来ます", "夜勤の次の日が日勤だと、体がもちません", "夜勤のあとに日勤にすると、体を壊します"))
            assertEquals(t, listOf("禁止 Dﾃ→B4"), silent(t, "禁止|夜勤|日勤"))
        assertEquals("禁止 Dﾃ→B4", "先月は夜勤の次の日に日勤が入っていて大変でした".let { t -> pick(t, asked(t, "禁止|夜勤|日勤"), 0).taken().single() })
        // 休みが「無いと」困る話は、休みにしたい話
        for (t in listOf("夜勤の次の日が休みじゃないとつらいです", "夜勤の次の日に休みがないのは困ります", "夜勤の後に休みなしはダメ"))
            assertEquals(t, listOf("守る Dﾃ→休"), firsts(t, "守る|夜勤|休み"))
        // 「〜しないと」の後ろが悪いことなら、そうしたい話。後ろが決まり・伝えた話なら、入れない話
        for (t in listOf("夜勤の次の日は休みにしないと、みんなから不満が出ます", "夜勤の次の日は休みにしないと苦情が来ます"))
            assertEquals(t, listOf("守る Dﾃ→休"), firsts(t, "守る|夜勤|休み"))
        for (t in listOf("夜勤の次の日は日勤にしないという決まりです", "夜勤の次の日は日勤にしないとのことです"))
            assertEquals(t, listOf("禁止 Dﾃ→B4"), silent(t, "禁止|夜勤|日勤"))
        assertEquals(listOf("守る 休→休"), silent("休みは2日続かないとダメです", "守る|休み|休み"))
        // 後ろの「なるべく」「できれば」は、足した話の強さ
        for (t in listOf("夜勤の次の日に日勤は入れないでください、できるだけ公平に", "夜勤の次の日の日勤は禁止です。なるべく早くお願いします"))
            assertEquals(t, listOf("禁止 Dﾃ→B4"), silent(t, "禁止|夜勤|日勤"))
        assertEquals(listOf("禁止 Dﾃ→Dﾃ→Dﾃ"), silent("なるべく早くお願いしたいのですが、夜勤は2連続までにしてください", "禁止|夜勤|夜勤|夜勤"))
        // 「日勤を入れて、続けるのはやめて」は 2 つの話。続け方は日数で聞く
        rules("夜勤の次の日は日勤を入れて、続けるのはやめて", "守る|夜勤|日勤").let { p -> assertEquals(listOf("守る Dﾃ→B4") to listOf("Dﾃ は何日まで続けてよいですか？"), p.taken() to p.rejected.map { it.ask?.question }) }
    }

    @Test fun aRunNamedWithTheShiftIsPartOfTheOrder() {
        for (t in listOf("連続夜勤の次の日は日勤を入れないで", "連続夜勤明けの日勤は禁止", "夜勤連続のあとは日勤にしないで")) assertEquals(t, listOf("禁止 Dﾃ→Dﾃ→B4"), silent(t, "禁止|夜勤|日勤"))
        for (t in listOf("夜勤の後は2連休にして", "夜勤の次の日から2日間は休みにしてください", "夜勤のあとは2日休みにしてください、体がきついので"))
            assertEquals(t, listOf("守る Dﾃ→休→休"), silent(t, "守る|夜勤|休み|休み"))
        for ((t, ai, want) in listOf(Triple("夜勤、休み、日勤は禁止", "禁止|夜勤|休み|日勤", "禁止 Dﾃ→休→B4"), Triple("夜勤、休み、夜勤はなし", "禁止|夜勤|休み|夜勤", "禁止 Dﾃ→休→Dﾃ"), Triple("夜勤～日勤は禁止", "禁止|夜勤|日勤", "禁止 Dﾃ→B4")))
            assertEquals(t, listOf(want), silent(t, ai))
        for (t in listOf("次の日が日勤のときは夜勤を入れないで", "翌日が日勤の人は夜勤にしないで", "日勤前の夜勤はやめてください")) assertEquals(t, listOf("禁止 Dﾃ→B4"), silent(t, "禁止|夜勤|日勤"))
    }

    @Test fun aRuleSaidBeforeAnotherKeepsToItself() {
        // 言い終えた回数の「休み」「夜勤」は、後ろの並びに入れない
        assertEquals(listOf("期間 7 休 2", "禁止 Dﾃ→休→B4"), silent("7日に2回は休み、夜勤、休み、日勤の並びは禁止", "期間|7|休み|2\n禁止|夜勤|休み|日勤"))
        assertEquals(listOf("期間 10 Dﾃ 1", "禁止 Cｵ→B4"), silent("10日に1回は夜勤、遅番、日勤の並びは禁止", "期間|10|夜勤|1\n禁止|遅番|日勤"))
        assertEquals(listOf("期間 7 休 2", "禁止 Dﾃ→B4"), silent("7日に2回は休み、日勤は夜勤の次の日に入れない", "期間|7|休み|2\n禁止|夜勤|日勤"))
        // 期間を言って言い終えた話も、後ろの並びには掛からない。題として言った期間（「第3週は、…」）は掛かる
        assertEquals(listOf("全員の決まりとして入れますか？"), rules("ベテランは第3週に休み以外を3日以上で、夜勤の後は日勤にしない", "以外|ベテラン|第3週|休み|3\n禁止|夜勤|日勤").rejected.map { it.ask?.question })
        assertEquals("決まりにしない（その期間だけの話）", labels(asked("第3週は、夜勤の後は日勤にしない", "禁止|夜勤|日勤")).first())
        // 日付を付けて言った並びは、希望の話
        assertEquals("決まりにしない（日付の話）", labels(asked("10日の夜勤の次の日は休みにして", "守る|夜勤|休み")).first())
    }

    @Test fun aRuleToBeRemovedIsGuidedEvenWithoutARow() {
        for (ai in listOf("", "禁止|夜勤|日勤")) rules("夜勤の次の日の日勤禁止は消してください", ai).let { p -> assertEquals(ai, emptyList<String>() to listOf("決まりを消す・変える"), p.taken() to p.rejected.map { it.line }) }
        assertEquals(listOf("決まりを消す・変える"), rules("夜勤の3連続禁止は消して", "").rejected.map { it.line })
    }

    @Test fun aRowTurnedAgainstTheTextIsAskedWithTheStrengthOfTheText() {
        // AI が「そうしたい」と逆に書いた行: 「できるだけ」の文に、必ず守るほうの札だけを出さない
        for ((text, first, rule) in listOf(
            Triple("できれば日勤の次の日に休みは入れないで", "避ける（B4→休 をできるだけ入れない）", "回避 B4→休"),
            Triple("日勤の次の日に休みは入れないで", "禁止する（B4→休 を入れない）", "禁止 B4→休"))) {
            val q = asked(text, "守る|日勤|休み")
            assertEquals(text, first, labels(q).first())
            assertEquals(text, listOf(rule), pick(text, q, 0).taken())
        }
    }

    @Test fun aRuleThatWasDecidedIsARuleNotAReport() {
        for (t in listOf("入れないことになりました", "入れないことにしました", "入れないと決めました", "入れないと決まりました", "入れないでと頼まれました", "入れないと言われました"))
            assertEquals(t, listOf("禁止 Dﾃ→B4"), silent("夜勤の次の日は日勤を$t", "禁止|夜勤|日勤"))
        for (t in listOf("日勤禁止になりました", "日勤禁止と決まりました")) assertEquals(t, listOf("禁止 Dﾃ→B4"), silent("夜勤の次の日は$t", "禁止|夜勤|日勤"))
        assertEquals("3日まで（4日は続けない）", labels(asked("夜勤は3連続までと決めました", "禁止|夜勤|夜勤|夜勤|夜勤")).first())
        // 起きたことの話は、決まりにしない
        for (t in listOf("夜勤の次の日に日勤を入れました", "昨日、夜勤の次の日に日勤が入っていました", "夜勤の次の日に日勤になりました"))
            assertEquals(t, "決まりにしない", labels(asked(t, "禁止|夜勤|日勤")).first())
    }

    // ---- 登録 ----

    @Test fun eachRuleGoesToItsOwnFamilyAndIsDescribed() {
        val items = rules("できれば夜勤の次の日に日勤は入れない。夜勤の次の日は休みにして。夜勤の間は3日空けて。9日に入った人は次は13日から。遅番の次の日に日勤は入れない", "回避|夜勤|日勤\n守る|夜勤|休み\n間隔|夜勤|4\n禁止|遅番|日勤").let { p -> assertEquals(emptyList<String>(), p.rejected.map { it.reason }); p.items }
        assertEquals(listOf("回避の並び（できるだけ守る）: Dﾃ の次の日に B4 を入れない", "守るとよい並び（できるだけ守る）: Dﾃ の次の日は 休", "禁止の並び（必ず守る）: Cｵ の次の日に B4 を入れない", "シフトの間隔（できるだけ守る）: Dﾃ は次まで 4 日以上空ける（間に 3 日空ける（1日の次は 5日から）。続けて入れた日は、ひとかたまり）"),
            items.map { AiInput.describe(st, it) })
        assertTrue(items.all { AiInput.preselect(st, it) })
        val a = AiInput.applyRules(st, items)
        assertEquals(listOf(C3Row(listOf("Dﾃ", "B4"))) to listOf(C3Row(listOf("Dﾃ", "休"))), a.state.cons3mn to a.state.cons3)
        assertEquals(listOf(GapRow("Dﾃ", "4")) to listOf(C3Row(listOf("Cｵ", "B4"))), a.state.consGap to a.state.cons3n)
        assertEquals("AI で読み取ったルールを 4件入れました（年間マスターの⑤に 4件）", a.notice())
        // もう一度入れても増えない。確認画面のチェックも外れている
        assertEquals(4 to 0, AiInput.applyRules(a.state, items).let { it.skipped to it.added })
        assertTrue(items.none { AiInput.preselect(a.state, it) })
    }

    @Test fun aRuleThatCannotStandWithTheCurrentOnesIsNoted() {
        val now = st.copy(cons3 = listOf(C3Row(listOf("Dﾃ", "休", "B4"))), cons3n = listOf(C3Row(listOf("Cｵ", "休"))), consGap = listOf(GapRow("Dﾃ", "3")))
        fun note(r: AiInput.RuleDraft) = AiInput.describe(now, r).let { it.substring(it.lastIndexOf('（')) }
        // 先頭のシフトが同じで続きの違う守るとよい並び・禁止の並びを含む並び・守るとよい並びの途中の禁止・同じシフトの別の間隔
        assertEquals("（今ある Dﾃ→休→B4 と、どちらかは守れません）", note(AiInput.RuleDraft.Wanted(listOf("Dﾃ", "Cｵ"), "")))
        assertEquals("（「禁止の並び」の Cｵ→休 と両立しません）", note(AiInput.RuleDraft.Wanted(listOf("B4", "Cｵ", "休"), "")))
        for (weak in listOf(false, true)) assertEquals("（今ある「守るとよい並び」の Dﾃ→休→B4 と両立しません）", note(AiInput.RuleDraft.Forbidden(listOf("Dﾃ", "休"), "", weak)))
        assertEquals("（今ある「次まで 3 日以上」も残ります。長いほうが効きます）", note(AiInput.RuleDraft.Gap("Dﾃ", 4, "")))
        // 同じ並びが別の種類にあるとき
        assertEquals("（「禁止の並び」に同じ並びがあります）", note(AiInput.RuleDraft.Wanted(listOf("Cｵ", "休"), "")))
    }

    // ---- 3.727.170: 机上検証で見つけた読み違い（黙って違う決まりが入る・行が消える） ----

    private fun questions(p: AiInput.Parsed<AiInput.RuleDraft>) = p.rejected.map { it.ask?.question ?: it.line }

    @Test fun anActThatIsOnlyNamedFollowsTheRefusalAroundIt() {
        // 「入れる」とだけ書いた行は、見出し・次の文・並べた相手が断っていれば禁止（守るとよい並びに裏返さない）
        for (text in listOf("禁止事項\n夜勤の翌日に日勤を入れる", "NG：夜勤明けに日勤を組む", "夜勤の次の日に日勤を入れる。これはやめてください。"))
            assertEquals(text, listOf("禁止 Dﾃ→B4"), silent(text, "禁止|夜勤|日勤"))
        for (text in listOf("夜勤の次の日に日勤を入れるのと、遅番の次の日に日勤を入れるのはやめて", "夜勤の次の日を日勤にするのと、遅番の次の日に日勤が来るのは禁止",
            "やめてほしいのは、夜勤の翌日に日勤を入れることと、遅番の翌日に日勤を入れることです", "禁止事項\n・夜勤の翌日に日勤を入れる\n・遅番の翌日に日勤を入れる"))
            assertEquals(text, listOf("禁止 Dﾃ→B4", "禁止 Cｵ→B4"), silent(text, "禁止|夜勤|日勤\n禁止|遅番|日勤"))
        assertEquals(listOf("禁止 Dﾃ→B4", "禁止 Dﾃ→Dﾃ→Dﾃ"), silent("夜勤の次の日に日勤を入れるのと、夜勤の3連続はやめて", "禁止|夜勤|日勤\n禁止|夜勤|夜勤|夜勤"))
        // 休みにする話は、禁止の見出しの下でも休みにする話
        assertEquals(listOf("禁止 Dﾃ→B4", "守る Dﾃ→休"), silent("■禁止する並び\n・夜勤→日勤\n・夜勤の翌日は休みとすること", "禁止|夜勤|日勤\n禁止|夜勤|休み"))
        // 読めない見出しなら、AI の種類と逆のまま入れずに聞く（1 枚目は AI の読み取り）
        val q = asked("やめてほしいこと\n・夜勤の翌日に日勤を入れる", "禁止|夜勤|日勤")
        assertEquals("この並び（Dﾃ→B4）をどうしますか？" to "禁止する（Dﾃ→B4 を入れない）", q.ask!!.question to labels(q)[0])
        assertEquals(listOf("禁止 Dﾃ→B4"), pick("やめてほしいこと\n・夜勤の翌日に日勤を入れる", q, 0).taken())
    }

    @Test fun twoShiftsBeforeTheSameNextDayAreTwoPairsNotThreeDays() {
        for (text in listOf("夜勤明けと遅番明けは日勤を入れないで", "夜勤の翌日と遅番の翌日は日勤を入れないで"))
            assertEquals(text, listOf("禁止 Dﾃ→B4", "禁止 Cｵ→B4"), silent(text, "禁止|夜勤|日勤\n禁止|遅番|日勤"))
        assertEquals(listOf("禁止 Cｵ→B4"), silent("夜勤明けは体がきついので、遅番の次の日に日勤は入れないで", "禁止|遅番|日勤"))
        for ((text, taken) in listOf("夜勤は次まで5日以上空けて、遅番の次の日に日勤は入れないで" to "禁止 Cｵ→B4", "夜勤は次に入れるまで5日空けて、遅番の翌日は休み" to "守る Cｵ→休")) {
            val p = rules(text, if (taken.startsWith("禁止")) "間隔|夜勤|5\n禁止|遅番|日勤" else "間隔|夜勤|5\n守る|遅番|休み")
            assertEquals(text, listOf(taken) to listOf("Dﾃ を入れたら、次の Dﾃ はいつから入れてよいですか？"), p.taken() to questions(p))
        }
    }

    @Test fun aRowWithANameTheAppDoesNotKnowIsAskedNotDropped() {
        // ほかの行が入っても、知らないシフト・人の行は消さずに聞く
        val unknown = rules("夜勤の次の日に準夜は入れないで。遅番の次の日に日勤は入れないで", "禁止|夜勤|準夜\n禁止|遅番|日勤")
        assertEquals(listOf("禁止 Cｵ→B4") to listOf("並びの 2 日目のシフトは？"), unknown.taken() to questions(unknown))
        val part = rules("パートさんは夜勤なしで。遅番の次の日に日勤は入れないで", "回数|パート|夜勤||0\n禁止|遅番|日勤")
        assertEquals(listOf("禁止 Cｵ→B4") to listOf("どの職員ですか？"), part.taken() to questions(part))
        // 勤務そのものの日数は、入れ先が無いと言う
        val days = rules("勤務は月20日まで。遅番の次の日に日勤は入れないで", "期間|31|休み|11\n禁止|遅番|日勤")
        assertEquals(listOf("禁止 Cｵ→B4") to listOf("勤務日数の上限"), days.taken() to questions(days))
        // 欄に「全員」「次の日」が混ざっただけの行は、聞かずに文のとおり
        assertEquals(listOf("禁止 Dﾃ→B4"), silent("スタッフ全員に共通で、夜勤の次の日の日勤は禁止にします。", "禁止|全員|夜勤|日勤"))
        assertEquals(listOf("禁止 Cｵ→Dﾃ"), silent("遅番の次の日、夜勤はつけない", "禁止|遅番|次の日|夜勤"))
    }

    @Test fun aShiftWrittenSeveralTimesCountsItsDays() {
        for (text in listOf("夜勤、夜勤、夜勤と続けないで", "夜勤と夜勤と夜勤を続けて入れないで", "夜勤夜勤夜勤はダメ")) assertEquals(text, listOf("禁止 Dﾃ→Dﾃ→Dﾃ"), silent(text, "禁止|夜勤|夜勤|夜勤"))
        for (text in listOf("夜勤夜勤はダメ", "夜勤は連日にならないようにして", "連日の夜勤は避けてください", "夜勤の連日勤務はなしで", "夜勤は単発だけにして")) assertEquals(text, listOf("禁止 Dﾃ→Dﾃ"), silent(text, "禁止|夜勤|夜勤"))
        for (text in listOf("夜勤夜勤の次の日は日勤にしないで", "夜勤夜勤日勤はやめて")) assertEquals(text, listOf("禁止 Dﾃ→Dﾃ→B4"), silent(text, "禁止|夜勤|夜勤|日勤"))
        assertEquals(listOf("禁止 休→休→Dﾃ"), silent("連休明けは夜勤にしないで", "禁止|休み|夜勤"))
        // 並べて言った別の並びは、続きの日数に数えない
        assertEquals(listOf("禁止 Dﾃ→B4", "禁止 B4→Dﾃ"), silent("夜勤から日勤、日勤から夜勤への流れは避けて", "禁止|夜勤|日勤\n禁止|日勤|夜勤"))
        // 続けてもよいと言ったあとの、名前の無い断り（落ちていた）
        assertEquals("Dﾃ は何日まで続けてよいですか？", asked("夜勤は続けてもいいけど1人に続けて入れるのはやめて", "禁止|夜勤|夜勤").ask!!.question)
        // 「連日勤務」の中の「日勤」は、シフトの名前ではない
        assertEquals(emptyList<String>(), rules("連日勤務は避けて", "禁止|日勤|日勤").taken())
    }

    @Test fun refusingAMissingDayOffDoesNotForbidTheDayOff() {
        for (text in listOf("夜勤明けに休みがないシフトは組まないでください", "夜勤の次の日が休みじゃないシフトは組まないで", "夜勤の次の日に休みが無いのは困る", "夜勤の次の日は休み以外ありえません")) for (ai in listOf("禁止", "守る")) {
            val q = asked(text, "$ai|夜勤|休み")
            assertTrue("$text / ${labels(q)}", !labels(q)[0].startsWith("禁止"))
        }
        // 断っているのが休みを抜くことなら、休みは禁止しない
        val p = rules("夜勤のあと休みなしで日勤はやめてください", "禁止|夜勤|日勤")
        assertEquals(listOf("禁止 Dﾃ→B4") to "この並びにしたい（守るとよい並び・できるだけ守る）", p.taken() to labels(p.rejected.single())[0])
    }

    @Test fun conditionsPartsOfTheStaffAndWeeksAreAskedBeforeARuleForEveryone() {
        for ((text, question) in listOf("人が足りているときは、夜勤の次の日に日勤を入れないで" to "この並び（Dﾃ→B4）を、いつも禁止しますか？",
            "パートさんは夜勤の次の日に日勤を入れないで" to "全員の決まりとして入れますか？", "3週目は夜勤の次の日に日勤を入れないで" to "どの日にも効く決まりとして入れますか？")) {
            val q = asked(text, "禁止|夜勤|日勤")
            assertEquals(text, question, q.ask!!.question)
            assertTrue("$text / ${labels(q)}", labels(q).any { it.startsWith("決まりにしない") })
        }
        // 「〜ように」は条件ではない・「全員」と言えば聞かない
        for (text in listOf("負担にならないように、夜勤の次の日に日勤は入れない", "パートも含めて全員、夜勤の次の日に日勤は入れない")) assertEquals(text, listOf("禁止 Dﾃ→B4"), silent(text, "禁止|夜勤|日勤"))
    }

    @Test fun wordsThatWereReadTheOtherWayRound() {
        for (text in listOf("夜勤の次の日に日勤を入れてほしくないです", "夜勤→日勤はしてほしくない")) assertEquals(text, listOf("禁止 Dﾃ→B4"), silent(text, "禁止|夜勤|日勤"))
        assertEquals(listOf("禁止 Dﾃ→B4", "守る Dﾃ→休"), silent("夜勤の次の日は日勤にしてほしくない、休みにしてほしい", "禁止|夜勤|日勤\n守る|夜勤|休み"))
        for (text in listOf("夜勤の次の日に日勤はできるかぎり入れないで", "夜勤の次の日に日勤はあまり入れないで")) assertEquals(text, listOf("回避 Dﾃ→B4"), silent(text, "禁止|夜勤|日勤"))
        for (text in listOf("夜勤の次の日に日勤は入れないでもらえると助かります", "夜勤の次の日に日勤を入れないように努力してください"))
            assertEquals(text, "どのくらい守る決まりにしますか？", asked(text, "禁止|夜勤|日勤").ask!!.question)
        // 決めていない話は、1 枚目が「決まりにしない」
        assertEquals("決まりにしない", labels(asked("夜勤の次の日に日勤を入れないルールを作るか検討中です", "禁止|夜勤|日勤"))[0])
    }

    @Test fun theDaysSaidForOneShiftAreNotTakenForAnother() {
        for (text in listOf("夜勤は連日にならないようにして、休みは7日に1回以上", "夜勤は連日にならないようにして。7日の中に休みを1回以上入れて", "夜勤は単発で。休みは7日に1回以上"))
            assertEquals(text, listOf("禁止 Dﾃ→Dﾃ", "期間 7 休 1"), silent(text, "禁止|夜勤|夜勤\n期間|7|休み|1"))
    }
}
