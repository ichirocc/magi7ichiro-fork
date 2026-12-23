package com.magi.app.ui

import com.magi.app.model.FreeDayRow
import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Range
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 聞き取った文の言い方と AI の行を照らす確かめ（[AiMeaning]・[AiSentence]）: 文から決まらないことは札で選んでもらい、この入口で入らない話は行き先を案内する。 */
class AiMeaningTest {
    // 2026-12-01 は火曜。水曜は 2・9・16・23・30 日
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

    private fun wishes(text: String, ai: String) = AiInput.parseWishes(st, ai, AiInput.Heard(st, text))
    private fun rules(text: String, ai: String) = AiInput.parseRules(st, ai, AiInput.Heard(st, text))
    /** 札 [n] を押したあとの読み直し（画面と同じ: 答えを入れた行を、確かめを繰り返さずに読む）。 */
    private fun pickWish(text: String, r: AiInput.Rejected, n: Int) =
        AiInput.parseWishes(st, AiInput.fill(r, r.ask!!.options[n].value), AiInput.Heard(st, text, check = false))
    private fun pickRule(text: String, r: AiInput.Rejected, n: Int) =
        AiInput.parseRules(st, AiInput.fill(r, r.ask!!.options[n].value), AiInput.Heard(st, text, check = false))
    private fun AiInput.Parsed<AiInput.WishDraft>.cells() = items.map { Triple(it.staff, it.day, it.shift) }
    /** この入口で入らない話: 候補も問いも出さず、行き先の案内 1 行だけになる。 */
    private fun <T> AiInput.Parsed<T>.note(): AiInput.Rejected {
        assertTrue(items.isEmpty())
        return rejected.single().also { assertEquals(null, it.ask) }
    }

    @Test fun weekdaysSaidInARuleAreAskedAndNotOpenedIntoDates() {
        // 決まりに曜日は入らない＝曜日を落として入れるかを先に聞く（黙って「7 日の中に 1 回」にしない）
        val text = "毎週水曜に1回は休みを入れる"
        val q = rules(text, "期間|7|休|1").rejected.single()
        assertEquals("曜日を決めずに入れますか？", q.ask!!.question)
        assertEquals(listOf("7 日の中に 休 を 1 回以上（＝6 連勤まで）"), pickRule(text, q, 0).items.map { AiInput.describe(st, it).substringAfter(": ") })
        assertTrue(pickRule(text, q, 1).note().reason.contains("希望の一括操作"))
        // 曜日の確かめに答えても、残りの確かめ（「原則」の強さ）は続けて聞く
        val soft = "平日は、原則として夜勤の次の日に日勤を入れない"
        assertEquals("どのくらい守る決まりにしますか？", pickRule(soft, rules(soft, "禁止|夜勤|日勤").rejected.single(), 0).rejected.single().ask!!.question)
        // 別の文で言った曜日・曜日を言っていない文は聞かない
        assertEquals(1, rules("7日の中に休みを1回以上入れる。土日の話はまた今度", "期間|7|休|1").items.size)
        // 曜日・週の言い方は日ごとに開かない（開くと、AI が書いた日付の範囲・日数が「文にある数」で通る）
        assertEquals("どの期間ごとに数えますか？", rules("ベテランは土日に夜勤以外を1日以上", "以外|ベテラン|12/5〜12/6|夜勤|1").rejected.single().ask!!.question)
        assertEquals("どの期間ごとに数えますか？", rules("ベテランは第2週に夜勤以外を3日以上", "以外|ベテラン|12/8〜12/10|夜勤|3").rejected.single().ask!!.question)
        assertEquals("何日の中で数えますか？", rules("第2週に2回以上休みを入れる", "期間|13|休|2").rejected.single().ask!!.question)
        val find = AiInput.parseQuery(st, "探す|全員|12/4|12/25|休", AiInput.Heard(st, "金曜日に全員が休以外にできる日は"))
        assertEquals("いつから探しますか？", find.rejected.single().ask!!.question)
        // 週の言い方どおりの範囲は、週の決まりとして入る
        assertEquals("第2週", (rules("ベテランは第2週に夜勤以外を3日以上", "以外|ベテラン|12/7〜12/13|夜勤|3").items.single() as AiInput.RuleDraft.FreeDay).period)
    }

    @Test fun numbersAreTypedByTheWordsAroundThem() {
        val s = AiInput.Heard(st, "山本さんは12月24日と5日に夜勤。夜勤は月3回まで、7日の中に休みを2回以上").said
        assertEquals(setOf(12 to 24), s.dates)
        assertEquals(setOf(5), s.days)
        assertEquals(setOf(3, 2), s.counts)
        assertEquals(setOf(7), s.windows)
    }

    @Test fun eachPersonOwnsTheirPartOfTheSentence() {
        val s = AiInput.Heard(st, "直美さんは3日休み、山本さんは10日夜勤").said
        assertEquals(setOf(3) to setOf(0), s.of(0)!!.let { it.days to it.shifts })
        assertEquals(setOf(10) to setOf(1), s.of(1)!!.let { it.days to it.shifts })
        // 1 人だけの文は区切らない（文の全体で照らす）
        assertEquals(null, AiInput.Heard(st, "山本さんは3日休み").said.of(1))
    }

    @Test fun aRowCarryingAnotherPersonsDayAsksForThatPersonsOwnDay() {
        val text = "直美さんは3日休み、山本さんは10日夜勤"
        val p = wishes(text, "直美|10|夜勤\n山本|3|休")
        assertTrue(p.items.isEmpty())
        assertEquals(listOf("日「10」は別の人の話の日です", "日「3」は別の人の話の日です"), p.rejected.map { it.reason })
        assertEquals(listOf(listOf("3日"), listOf("10日")), p.rejected.map { r -> r.ask!!.options.map { it.label } })
        // シフトはその人の話のシフトにしてある＝札を 1 回押せば入る
        assertEquals(listOf(Triple(1, 9, 1)), pickWish(text, p.rejected[1], 0).cells())
    }

    @Test fun peopleNamedTogetherGetTheSameWish() {
        val p = wishes("山本さんと花子さんは24日休み", "山本|24|休")
        assertEquals(listOf(Triple(1, 23, 0), Triple(2, 23, 0)), p.cells())
        assertTrue(AiInput.describe(st, p.items[1]).endsWith("（文から補った人）"))
        // 並べていない人には足さない
        assertEquals(listOf(Triple(1, 23, 0)), wishes("山本さんは24日休み。花子さんは25日夜勤", "山本|24|休").cells())
    }

    @Test fun weekdayWordsAndDayRangesBecomeDates() {
        // AI が日を書かなかった: 文の曜日を今月の日付にして、まとめて選べるようにする
        val text = "山本さんは毎週水曜は休み"
        val q = wishes(text, "山本|?|休").rejected.single()
        assertEquals(AiInput.WHOLE, q.ask!!.slot)
        assertEquals("文の 5 日とも（2・9・16・23・30日）", q.ask!!.options.first().label)
        assertEquals(listOf(1, 8, 15, 22, 29), pickWish(text, q, 0).items.map { it.day })
        assertEquals(listOf(8), pickWish(text, q, 2).items.map { it.day })
        // AI が日の欄に範囲を書いた行は 1 日ずつに開く
        assertEquals(listOf(14, 15, 16), wishes("山本さんは15日から17日まで休み", "山本|12/15〜12/17|休").items.map { it.day })
        assertEquals(listOf(28, 29, 30), wishes("山本さんは月末の3日間は休み", "山本|29|休\n山本|30|休\n山本|31|休").items.map { it.day })
    }

    @Test fun ordinalWeekdaysAndRangesBecomeTheDaysThatWereSaid() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 「第1・第3水曜」は 2 日とも。今月に無い「第5金曜」は日にしない（別の日に読み替えない）
        assertEquals(setOf(2, 16), days("山本さんは第1・第3水曜は休み"))
        assertEquals(setOf(9, 23), days("山本さんは第2・4水曜は休み"))
        assertTrue(days("山本さんは第5金曜は休み").isEmpty())
        // 曜日の範囲・月を付けた日の範囲は、間の日を全部開く（2026-12 の平日は 23 日）
        assertEquals(23, days("山本さんは月曜から金曜まで日勤").size)
        assertEquals(setOf(9, 10, 11), days("山本さんは12月9日から12月11日まで休み"))
        assertEquals(setOf(9, 10, 11), days("山本さんは12/9〜12/11は休み"))
        // 日にできない言い方（祝日）は残して日を聞く。「夜勤の次の日」は、その夜勤の日を言っていなければ日にしない
        assertEquals("日「23」が文にありません", wishes("山本さんは9日と祝日は休み", "山本|9|休\n山本|23|休").rejected.single().reason)
        assertEquals(setOf(10), days("山本さんは10日休み、夜勤の次の日は休みにして"))
        assertEquals(setOf(10, 11), days("山本さんは10日は夜勤なので、次の日は休み"))
        // シフトの名前の中の「土日」は日にしない。記号が「土日」でも、「土日は休み」は日に開く
        val odd = st.copy(shifts = st.shifts + Shift("土日勤", "土日", "", ""), groupShift = listOf(listOf(1, 1, 1, 1, 1), listOf(1, 0, 1, 1, 1)), groupShiftApt = List(2) { List(5) { "" } })
        assertEquals(setOf(24), AiInput.Heard(odd, "山本さんは24日は土日勤").said.days)
        assertEquals(setOf(5, 6, 12, 13, 19, 20, 26, 27), AiInput.Heard(odd, "山本さんは土日は休み").said.days)
    }

    @Test fun softAndCancelWordsCoverEveryDayOfTheTalk() {
        // 「できれば」は並べた日の全部にかかる＝1 問でまとめて聞く
        val text = "山本さんはできれば9日、10日、11日は休み"
        val q = wishes(text, "山本|9|休\n山本|10|休\n山本|11|休")
        assertTrue(q.items.isEmpty())
        assertEquals("このまま入れる（3件）", q.rejected.single().ask!!.options.first().label)
        assertEquals(listOf(8, 9, 10), pickWish(text, q.rejected.single(), 0).items.map { it.day })
        // 次の文の取り消し・同じ文の言い直しも、その人の話として確かめる
        assertEquals("文に取り消し・変更の言い方があります", wishes("山本さんは10日休み。やっぱり取り消し", "山本|10|休").rejected.single().reason)
        val redo = wishes("山本さんは9日休み、いや夜勤", "山本|9|休").rejected.single()
        assertEquals(listOf("Dﾃ（夜勤）", "休（休み）", "入れない"), redo.ask!!.options.map { it.label })
    }

    @Test fun aDaySaidOnlyForAnotherPersonIsNotBorrowed() {
        // 日を言ったのは直美さんだけ: 山本さんの打ち消し・弱い言い方は、その日の行として確かめる（黙って通さない）
        val no = wishes("9日は直美さんが休み、山本さんは夜勤以外で", "直美|9|休\n山本|9|夜勤")
        assertEquals(listOf(Triple(0, 8, 0)), no.cells())
        assertTrue(no.rejected.single().reason.contains("打ち消し"))
        assertTrue(wishes("直美さんは9日休み、山本さんはできれば休み", "直美|9|休\n山本|9|休").rejected.single().reason.contains("できれば"))
        // 日を言っていない人の行は日を聞く（別の文の日を借りない）。「同じ日に」と言えば借りる
        assertEquals("日「3」は別の人の話の日です", wishes("直美さんは3日休み。山本さんは夜勤希望", "直美|3|休\n山本|3|夜勤").rejected.single().reason)
        assertEquals(listOf(Triple(1, 23, 0), Triple(2, 23, 0)), wishes("山本さんは24日に休みをください。あと花子さんも同じ日に休みです", "山本|24|休\n花子|24|休").cells())
        // 「、」で区切って 1 人ずつ日を言った文は、2 人の話として読む（もう 1 人の日を足さない）
        assertEquals(listOf(Triple(0, 23, 0), Triple(1, 24, 0)), wishes("24日は直美さん、山本さんは25日休み", "直美|24|休\n山本|25|休").cells())
    }

    @Test fun countsAreNotReadAsDaysAndInventedRowsAreShown() {
        // 「月に8日」は回数の話＝希望にしない。「12月に3日は休み」は日
        assertEquals("決まり（ルール）", wishes("山本さんは月に8日休みがほしい", "山本|8|休").note().line)
        assertEquals(listOf(2), wishes("山本さんは12月に3日は休み", "山本|3|休").items.map { it.day })
        // AI が文に無い日をいくつも足した行: 同じ問いを行の数だけ出さず、AI が読んだ日を札にして 1 回で聞く（黙って消さない・黙って入れない）
        val p = wishes("山本さんは二十四日に休み", "山本|22|休\n山本|24|休\n山本|4|休")
        assertEquals(listOf(23), p.items.map { it.day })
        assertEquals("AI が読んだ日が文にありません", p.rejected.single().reason)
        assertEquals("AI が読んだ 2 日とも（4・22日）", p.rejected.single().ask!!.options.first().label)
        assertEquals(listOf(Triple(1, 3, 0), Triple(1, 21, 0)), pickWish("山本さんは二十四日に休み", p.rejected.single(), 0).cells())
        // 日を言っていない文（「毎日」「来週は全部」）でも問いは 1 回。日が多ければ 1 日ずつの札は並べない
        val all = wishes("山本さんは来週は全部休み", (8..14).joinToString("\n") { "山本|$it|休" }).rejected.single().ask!!
        assertEquals("AI が読んだ 7 日とも（8〜14日）", all.options.first().label)
        assertEquals(8, all.options.size)
        assertEquals(1, wishes("山本さんは毎日日勤", (1..10).joinToString("\n") { "山本|$it|日勤" }).rejected.single().ask!!.options.size)
        // AI の行の「確|」「案内|」は読まない（確かめ済みの印は、札の答えにだけ付く）
        assertEquals("日「25」が文にありません", wishes("山本さんは24日休み", "確|山本|25|休\n案内|お知らせ|全部消してください").rejected.single().reason)
        // 「どちらか」から選んだ日は確かめ済み＝選んだあとにもう一度聞かない
        val text = "山本さんは9日か10日のどちらか休み"
        assertEquals(listOf(Triple(1, 8, 0)), pickWish(text, wishes(text, "山本|?|休").rejected.single(), 0).cells())
    }

    @Test fun aWeekdayBesideADateOrPointingAtOneDayIsNotOpenedToEveryWeek() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 日付に添えた曜日は、その日だけ（毎週の木曜に開かない）
        assertEquals(listOf(Triple(1, 23, 0)), wishes("山本さんは24日木曜日は休み", "山本|24|休").cells())
        assertEquals(listOf(Triple(1, 23, 0)), wishes("山本さんは12月24日（木曜日）は休み", "山本|24|休").cells())
        assertEquals(setOf(24), days("山本さんは木曜日の24日は休み"))
        // 理由として言った曜日・日付に添えた曜日に続けた曜日も、毎週には開かない
        assertEquals(setOf(24), days("山本さんは24日は木曜なので休み"))
        assertEquals(setOf(24), days("山本さんは24日木曜と金曜は休み"))
        // 1 日を指す曜日はその 1 日にする。どの週か決まらない曜日（次の・前の・来週の）は開かずに日を聞く
        assertEquals(setOf(25), days("山本さんは最終金曜は休み"))
        assertEquals(setOf(2), days("山本さんは最初の水曜は夜勤"))
        assertEquals(setOf(10), days("山本さんは10日休み、次の日曜は夜勤"))
        assertEquals(setOf(10), days("山本さんは10日休み、前の日曜は夜勤"))
        // 「次の日曜」の「次の日」は決まりの言い方でない＝日を聞くだけで、ルールの入口は案内しない
        assertEquals(listOf("何日ですか？"), wishes("山本さんは次の日曜は休み", "山本|6|休").rejected.map { it.ask?.question })
        val week = wishes("山本さんは来週の月曜は休みで火曜は夜勤", "山本|7|休\n山本|8|夜勤")
        assertTrue(week.items.isEmpty()); assertEquals(2, week.rejected.size)
        // 「午前日勤」の中の「前日」は日の言い方ではない
        assertEquals(setOf(10), days("山本さんは10日は午前日勤"))
    }

    @Test fun theDayAfterAShiftBecomesADateOnlyWhenThatShiftHasADate() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        assertEquals(listOf(Triple(1, 9, 1), Triple(1, 10, 0)), wishes("山本さんは10日の夜勤の次の日は休み", "山本|10|夜勤\n山本|11|休").cells())
        assertEquals(setOf(10, 11), days("山本さんは10日夜勤の翌日は休み"))
        assertEquals(setOf(10, 11), days("山本さんは10日は休みで、夜勤は次の日に"))
        // 決まりの言い方（どの夜勤の後も）と、10 日がその「次の日」だと言う文は日付にしない
        assertEquals(setOf(10), days("山本さんは10日休み、夜勤をした次の日は休みにして"))
        assertEquals(setOf(10), days("山本さんは10日は夜勤の次の日だから休み"))
        assertEquals(setOf(10), days("山本さんは10日、夜勤の次の日は休み"))
    }

    /** 候補を「記号=日,日」の形に（1 人だけの文の確かめ用）。 */
    private fun got(text: String, ai: String) = wishes(text, ai).cells().also { c -> assertTrue(text, c.all { it.first == 1 }) }
        .groupBy({ st.shifts[it.third].kigou }, { it.second + 1 }).map { (k, v) -> "$k=${v.sorted().joinToString(",")}" }.sorted().joinToString(" ")

    /** 1 件も候補にせず、聞き返し 1 つだけになる文の、その問い。 */
    private fun asked(text: String, ai: String): AiInput.Rejected = wishes(text, ai).let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single() }
    private fun AiInput.Rejected.labels() = ask!!.options.map { it.label }

    @Test fun daysPeopleOrShiftsJoinedByOrAreChosenByCard() {
        // 日: AI が片方だけ書いても、つないだ日をどれも札にする。日ごとにシフトを言っても、「それか」でつないでも同じ
        for ((text, ai) in listOf("山本さんは9日か10日に休み" to "山本|9|休", "山本さんは9日または10日を休みにしてください" to "山本|9|休\n山本|10|休",
            "山本さんは9日休みか10日休み" to "山本|9|休\n山本|10|休", "山本さんは9日は休み、それか10日は休み" to "山本|9|休\n山本|10|休")) {
            val q = asked(text, ai)
            assertEquals(text, listOf("12/9(水) だけ", "12/10(木) だけ", "2 日とも入れる", "入れない（どちらでもよい日）"), q.labels())
            assertEquals(text, listOf(Triple(1, 9, 0)), pickWish(text, q, 1).let { a -> assertEquals(text, 0, a.rejected.size); a.cells() })
        }
        // 日ごとに違うシフトなら、1 日ずつ入れるかを聞く
        assertEquals(listOf("希望「休」として入れますか？", "希望「Dﾃ」として入れますか？"), wishes("山本さんは9日休みか10日夜勤", "山本|9|休\n山本|10|夜勤").let { p -> assertTrue(p.items.isEmpty()); p.rejected.map { it.ask!!.question } })
        // 人: 「か」でも「と…のどちらか」でも、AI が 1 人ぶんだけ書いても、誰の希望かを聞く
        for (text in listOf("9日の夜勤は山本さんか花子さんで", "山本さんか花子さんが9日は夜勤", "山本さんと花子さんのどちらかが9日は夜勤")) for (ai in listOf("山本|9|夜勤\n花子|9|夜勤", "花子|9|夜勤")) {
            val q = asked(text, ai)
            assertEquals(text, "誰の希望「Dﾃ」として入れますか？", q.ask!!.question)
            assertEquals(text, listOf("山本昌幸 だけ", "佐藤 花子 だけ", "2 人とも入れる", "入れない（どちらの人でもよい）"), q.labels())
            assertEquals(text, listOf(Triple(1, 8, 1)), pickWish(text, q, 0).cells())
        }
        // シフト: AI が片方だけ書いても、どのシフトかを聞く（2 行で書いたときの重なりの問いに答えた行も、もう一度は聞かない）
        val shift = "山本さんは24日は夜勤か遅番"
        assertEquals(listOf("Dﾃ（夜勤）", "Cｵ（遅番）", "入れない（どちらのシフトでもよい）"), asked(shift, "山本|24|夜勤").labels())
        assertEquals(listOf(Triple(1, 23, 3)), pickWish(shift, asked(shift, "山本|24|夜勤"), 1).cells())
        pickWish(shift, asked(shift, "山本|24|夜勤\n山本|24|遅番"), 0).let { a -> assertEquals(0, a.rejected.size); assertEquals(listOf(Triple(1, 23, 1)), a.cells()) }
        // つなぎではない「か」、別の日・別の人の話、範囲は聞かない
        assertEquals("休=9", got("山本さんは9日休みでいいですか", "山本|9|休"))
        assertEquals("休=10", got("山本さんは9日何かあるか10日休み", "山本|10|休"))
        assertEquals("休=9,10", got("山本さんは9日から10日まで休み", "山本|9|休\n山本|10|休"))
        assertEquals(listOf(Triple(1, 9, 1)), wishes("9日の夜勤は佐藤さんか花子さんで。山本さんは10日夜勤", "山本|10|夜勤").cells())
    }

    @Test fun aNumberOfDaysOutOfAWeekdayIsChosenByCard() {
        // 「土日のうち1日」「土日に1日は」: その月の土日から 1 日。AI が日数を日の欄に書いた行も、日を書かなかった行も、12/1 に入れずに土日の札で聞く
        val weekend = listOf("12/5(土)", "12/6(日)", "12/12(土)", "12/13(日)", "12/19(土)", "12/20(日)", "12/26(土)", "12/27(日)")
        for (text in listOf("山本さんは土日のうち1日は休み", "山本さんは土日に1日は休みがほしい", "山本さんは土日のどれか1日は休み")) {
            assertEquals(text, weekend.map { "$it だけ" }, asked(text, "山本|5|休").labels().take(8))
            for (day in listOf("1", "?")) assertEquals("$text $day", weekend, asked(text, "山本|$day|休").labels().take(8))
        }
        // 「のうち2日」は日を 2 つ選んで決める（画面は選んだ札を「、」でつないで答える）
        val text = "山本さんは水曜のうち2日は休み"
        for (ai in listOf("山本|2|休\n山本|9|休", "山本|?|休")) {
            val q = asked(text, ai)
            assertEquals(ai, AiInput.AskType.MULTI, q.ask!!.type)
            assertEquals(ai, listOf("12/2(水)", "12/9(水)", "12/16(水)", "12/23(水)", "12/30(水)"), q.labels())
            val both = AiInput.fill(q, listOf(1, 3).joinToString("、") { q.ask!!.options[it].value })
            AiInput.parseWishes(st, both, AiInput.Heard(st, text, check = false)).let { a -> assertEquals(ai, 0, a.rejected.size); assertEquals(ai, listOf(Triple(1, 8, 0), Triple(1, 22, 0)), a.cells()) }
        }
        // 週・範囲・月末から選ぶ日数も同じ（「3日」を 12/3 に入れない）
        assertEquals(7, asked("山本さんは第2週のうち3日は休み", "山本|3|休").labels().size)
        assertEquals(listOf("12/29(火) だけ", "12/30(水) だけ", "12/31(木) だけ"), asked("山本さんは月末の3日間のうち1日は休み", "山本|29|休").labels().take(3))
        // 日を並べない「のうち」と、平日・毎週は、日付にしない
        for (t in listOf("山本さんは今月のうち3日は休み", "山本さんは7日のうち3日は休み", "山本さんは平日に3日は休みがほしい", "山本さんは毎週土日に1日は休みたい"))
            assertTrue(t, wishes(t, "山本|3|休\n山本|1|休").items.isEmpty())
        // 並びの日付をもう一度言った形は日付（ほかの日は補わない）
        assertEquals("休=9", got("山本さんは9日と10日のうち9日は休み", "山本|9|休"))
        assertEquals("休=16", got("山本さんは水曜のうち16日は休み", "山本|16|休"))
        assertEquals("休=6", got("山本さんは土日は6日休み", "山本|6|休"))
        // ルールの入口の数の読みは変えない
        assertEquals("7 日の中に Dﾃ を 2 回「以上」で入れますか？", rules("7日のうち2日は夜勤に入れない", "期間|7|夜勤|2").rejected.single().ask!!.question)
    }

    @Test fun aWeekdayInsideAPeriodOpensOnlyInThatPeriod() {
        for ((text, days) in listOf("15日までの水曜は休み" to "2,9", "15日以降の土日は休み" to "19,20,26,27", "上旬の水曜は休み" to "2,9", "9日から15日の平日は休み" to "9,10,11,14,15",
            "第2週のうち水曜は休み" to "9", "第2週は水曜が休み" to "9", "第2週と第3週の水曜は休み" to "9,16", "平日は9日から15日まで休み" to "9,10,11,14,15"))
            assertEquals(text, "休=$days", got("山本さんは$text", "山本|${days.substringBefore(',')}|休"))
        // 範囲そのもの・日付の説明・足す話の曜日は今までどおり
        assertEquals("休=9,10,11,12,13,14,15", got("山本さんは9日から15日は休み", "山本|9|休"))
        assertEquals("休=16", got("山本さんは16日の水曜は休み", "山本|16|休"))
        assertEquals("休=2,9,10,11,16,23,30", got("山本さんは9日から11日と水曜は休み", "山本|9|休\n山本|2|休"))
    }

    @Test fun aWeekdayWithAPeriodLeftInTheTextIsChosenByCard() {
        val wednesdays = listOf("12/2(水)", "12/9(水)", "12/16(水)", "12/23(水)", "12/30(水)")
        fun pick(text: String, q: AiInput.Rejected, vararg n: Int) =
            AiInput.parseWishes(st, AiInput.fill(q, n.joinToString("、") { q.ask!!.options[it].value }), AiInput.Heard(st, text, check = false)).also { assertEquals(text, 0, it.rejected.size) }.cells()
        // 曜日のほかに期間の言い方が残る文は、毎週に入れず、入れる日を選んでもらう
        for (t in listOf("水曜は休み、ただし15日まで", "水曜は休み。15日以降でお願いします", "来週から毎週水曜は休み", "中旬まで水曜は休み", "冬休みの間、水曜は休み", "水曜は上旬だけ休み", "毎週水曜は休みです。15日まででお願いします", "水曜は休み。15日から18日は旅行です", "水曜休み 15日迄", "水曜は休み、最終週は除く")) {
            val q = asked("山本さんは$t", "山本|2|休\n山本|9|休")
            assertEquals(t, AiInput.AskType.MULTI, q.ask!!.type)
            assertEquals(t, wednesdays, q.labels())
            assertEquals(t, listOf(Triple(1, 1, 0), Triple(1, 8, 0)), pick(t, q, 0, 1))
        }
        // 期間で絞った曜日の後ろの曜日も、その期間のことかが決まらない
        wishes("山本さんは第2週は水曜が休み、木曜が夜勤", "山本|9|休\n山本|10|夜勤").let { p ->
            assertEquals(listOf(Triple(1, 8, 0)), p.cells())
            assertEquals(listOf("12/3(木)", "12/10(木)", "12/17(木)", "12/24(木)", "12/31(木)"), p.rejected.single().labels())
        }
        // みんなに掛かる期間（文の頭・見出し・「どちらも」）は、一人ひとりに聞く
        for (t in listOf("15日まで、山本さんは水曜休み、直美さんは木曜休み", "山本さんは水曜休み、直美さんは木曜休み。どちらも15日まで", "【15日まで】\n山本さんは水曜休み、直美さんは木曜休み"))
            wishes(t, "山本|2|休\n直美|3|休").let { p -> assertEquals(t, 0, p.items.size); assertEquals(t, listOf(AiInput.AskType.MULTI, AiInput.AskType.MULTI), p.rejected.map { it.ask!!.type }) }
        assertEquals(5, wishes("山本さんは水曜は8時半から17時半まで日勤", "山本|2|日勤").let { p -> assertEquals(0, p.rejected.size); p.items.size })
        // 札が多すぎる平日は、文が言う日付の前か後かで聞く
        assertEquals(listOf("12/15 まで（11 日）", "12/15 から（13 日）", "23 日とも入れる", "入れない（期間を付けて言い直す）"), asked("山本さんは平日は日勤、ただし15日まで", "山本|1|日勤").labels())
        // その人の話だけを見る
        wishes("山本さんは水曜は休み、ただし15日まで。花子さんは水曜は夜勤", "山本|2|休\n花子|2|夜勤").let { p ->
            assertEquals(listOf(1, 8, 15, 22, 29).map { Triple(2, it, 1) }, p.cells()); assertEquals(wednesdays, p.rejected.single().labels())
        }
        // 期間を絞る話ではない言い方は聞かない
        for (t in listOf("以前から水曜は休み", "今月は水曜は休み", "水曜は休み、12日までにお返事ください", "水曜は休み、来週は夜勤をお願いします", "来週は研修です。水曜は休み", "水曜は休み、10日に面談があります", "今月中は水曜は休み", "水曜は休み。よろしくお願いします"))
            assertEquals(t, "休=2,9,16,23,30", got("山本さんは$t", "山本|2|休"))
    }

    @Test fun whatTheAiLeftOutIsAskedButCountsOfDaysAreNot() {
        // 文が言い切ったのに AI が行にしなかった日は、入れるかを聞く（黙って落とさない）
        val text = "山本さんは9日は休み、10日は夜勤"
        val p = wishes(text, "山本|9|休")
        assertEquals(listOf(Triple(1, 8, 0)), p.cells())
        assertEquals("希望「Dﾃ」も入れますか？", p.rejected.single().ask!!.question)
        assertEquals(listOf(Triple(1, 9, 1)), pickWish(text, p.rejected.single(), 0).cells())
        assertTrue(pickWish(text, p.rejected.single(), 1).note().line.startsWith("AI が読まなかった希望"))
        // 日数とも読める「1日」、シフトを言わない日は、書き落としに数えない
        for (t in listOf("9日は1日休み", "9日は丸1日休み", "9日は休み。旅行は5日から8日です")) assertEquals(t, "休=9", got("山本さんは$t", "山本|9|休"))
        assertEquals("休=9,10,11,12", got("山本さんは9日から12日は休み、うち1日は夜勤", "山本|9|休"))
        // 「以外」で外した日は、日を選ぶ札に出さない
        assertEquals(listOf("AI が読んだ 2 日とも（9・11日）", "12/9(水)", "12/11(金)"), asked("山本さんは10日と12日以外は休み", "山本|9|休\n山本|11|休").labels())
    }

    @Test fun someDaysOutOfAListOrARangeAreChosenByCard() {
        // 「のうち」を言わなくても、並べた日・範囲から選ぶ日数は札で聞く。日数を日付（12/1・12/2）と読まない
        for ((text, days) in listOf("9日か10日、1日休みください" to "9,10", "9日(または10日)に休み" to "9,10", "9日と10日のうちどこか1日休み" to "9,10", "9日〜12日に1日休み" to "9,10,11,12"))
            assertEquals(text, days, asked("山本さんは$text", "山本|9|休").let { q -> q.ask!!.options.mapNotNull { Regex("12/(\\d+)\\(.\\) だけ").find(it.label)?.groupValues?.get(1) }.joinToString(",") })
        asked("山本さんは9日から12日で2日休み", "山本|9|休\n山本|10|休").let { q -> assertEquals(AiInput.AskType.MULTI, q.ask!!.type); assertEquals(4, q.labels().size); assertTrue(q.ask!!.question.contains("2 日を選びます")) }
        // 曜日の「どこかで」「毎週土日に1日は」も札。「毎週日曜は1日休み」は終日の休み
        assertEquals(10, asked("山本さんは土日はどこかで休みたい", "山本|5|休").labels().size)
        assertEquals(AiInput.AskType.MULTI, asked("山本さんは毎週土日に1日は休み", "山本|5|休").ask!!.type)
        assertEquals("何日ですか？", asked("山本さんは平日のどこかで1日休み", "山本|1|休").ask!!.question)
        for (t in listOf("毎週日曜は1日休み", "日曜は一日休み")) assertEquals(t, "休=6,13,20,27", got("山本さんは$t", "山本|6|休"))
        // 選ぶ話ではない日・どこかへ行く話はそのまま
        for (t in listOf("来週のうち9日は休み", "9日どこか行くので休み")) assertEquals(t, "休=9", got("山本さんは$t", "山本|9|休"))
    }

    @Test fun peopleJoinedByOrAreAskedEvenWhenOneOfThemHasAnotherWish() {
        for (ai in listOf("山本|9|休\n山本|10|夜勤", "山本|9|休\n直美|10|夜勤")) wishes("山本さんは9日休みで10日は直美さんか山本さんが夜勤", ai).let { p ->
            assertEquals(ai, listOf(Triple(1, 8, 0)), p.cells())
            assertEquals(ai, listOf("佐藤 直美 だけ", "山本昌幸 だけ", "2 人とも入れる", "入れない（どちらの人でもよい）"), p.rejected.single().labels())
        }
        assertEquals("誰の希望「Dﾃ」として入れますか？", asked("9日は山本さん、直美さんの中から1人夜勤", "山本|9|夜勤\n直美|9|夜勤").ask!!.question)
        // 「2人とも」は、前に言った人の全員
        assertEquals(setOf(0 to 8, 0 to 9, 1 to 8, 1 to 9), wishes("山本さんと直美さんは9日休み、10日は2人とも休み", "山本|9|休\n直美|9|休\n山本|10|休").items.map { it.staff to it.day }.toSet())
    }

    @Test fun theOtherChecksGoOnAfterAChoice() {
        // 人・シフトを選んだあとも、どの期間の話かを聞く（日を選べば聞かない）
        val limited = "山本さんは水曜は休みか夜勤、ただし15日まで"
        val shift = asked(limited, "山本|2|休")
        assertEquals("どのシフトの希望ですか？", shift.ask!!.question)
        val days = pickWish(limited, shift, 1).let { p -> assertEquals(0, p.items.size); p.rejected.single() }
        assertEquals(AiInput.AskType.MULTI, days.ask!!.type)
        assertEquals(listOf(Triple(1, 1, 1)), pickWish(limited, days, 0).cells())
        // 日を選んだあとも、半日の話かを聞く
        val half = "山本さんは9日か10日は午前だけ休み"
        val confirm = pickWish(half, asked(half, "山本|9|休"), 1).let { p -> assertEquals(0, p.items.size); p.rejected.single() }
        assertEquals("希望「休」として入れますか？", confirm.ask!!.question)
        assertEquals(listOf(Triple(1, 9, 0)), pickWish(half, confirm, 0).cells())
        for (t in listOf("9日は昼から休み", "9日は休みにしないで")) assertEquals(t, "希望「休」として入れますか？", asked("山本さんは$t", "山本|9|休").ask!!.question)
        assertEquals("休=9", got("山本さんは9日は午前も午後も休み", "山本|9|休"))
    }

    @Test fun memosWithSlashesAndSpacesAreReadAsLists() {
        assertEquals(listOf(Triple(1, 8, 1), Triple(0, 9, 1)), wishes("9日 山本 夜勤 / 10日 直美 夜勤", "山本|9|夜勤\n直美|10|夜勤").let { p -> assertEquals(0, p.rejected.size); p.cells() })
        assertEquals("休=5,6,7", got("山本 5 6 7 休み", "山本|5|休\n山本|6|休\n山本|7|休"))
        assertEquals("休=5,6", got("山本 12/5 12/6 休み", "山本|5|休\n山本|6|休"))
        // 「9日／10日 どちらか」の「/」は並べる記号
        assertEquals(4, asked("山本さん 9日／10日 どちらか休み", "山本|9|休\n山本|10|休").labels().size)
    }

    @Test fun theNarrowerOfTwoOverlappingListsDecidesTheShift() {
        fun cells(text: String, ai: String) = wishes("山本さんは$text", ai).let { p -> assertEquals(text, 0, p.rejected.size); p.cells().groupBy({ st.shifts[it.third].kigou }, { it.second + 1 }).mapValues { it.value.joinToString(",") } }
        // 広い話の中に収まる話は例外（言う順によらない）
        val weekdays = "平日は日勤、15日から18日は夜勤"
        assertEquals(mapOf("B4" to "1,2,3,4,7,8,9,10,11,14,21,22,23,24,25,28,29,30,31", "Dﾃ" to "15,16,17,18"), cells(weekdays, "山本|1|日勤\n山本|15|夜勤"))
        assertEquals(cells(weekdays, "山本|1|日勤\n山本|15|夜勤"), cells("15日から18日は夜勤、平日は日勤", "山本|1|日勤\n山本|15|夜勤"))
        assertEquals("2,9,16,23,30", cells("平日は日勤、水曜は夜勤", "山本|1|日勤\n山本|2|夜勤")["Dﾃ"])
        // AI が 1 日に 2 つの行を書いても、文がその日のシフトを 1 つに決めていれば聞かない
        assertEquals("2,9,16,23,30", cells("平日は日勤、水曜は休み", "山本|1|日勤\n山本|2|日勤\n山本|2|休")["休"])
        // AI が例外の日に広い話のシフトを書いた行は、文のシフトを 1 枚目にして聞く
        wishes("山本さんは$weekdays", "山本|15|日勤\n山本|1|日勤").rejected.single().let { q -> assertEquals("Dﾃ（夜勤）", q.labels().first()); assertEquals(4, pickWish(weekdays, q, 0).items.size) }
        // 互いに収まらない話が重なる日は、どちらのシフトかを組ごとに 1 問で聞く
        for ((text, ai) in listOf("水曜は休み、9日から15日は夜勤" to "山本|2|休\n山本|10|夜勤", "水曜は休み、9日から15日は夜勤" to "山本|2|休\n山本|9|夜勤")) {
            val p = wishes("山本さんは$text", ai); val q = p.rejected.single()
            assertEquals(listOf("休（休み）", "Dﾃ（夜勤）"), q.labels())
            assertEquals(setOf(1, 15, 22, 29), p.items.filter { it.shift == 0 }.map { it.day }.toSet()); assertEquals((9..14).toSet(), p.items.filter { it.shift == 1 }.map { it.day }.toSet())
            assertEquals(listOf(Triple(1, 8, 1)), pickWish(text, q, 1).cells())
        }
        assertEquals(5, wishes("山本さんは平日は日勤で、第2週は夜勤", "山本|1|日勤\n山本|8|夜勤").rejected.single().let { q -> pickWish("", q, 0).items.size })
    }

    @Test fun daysPeopleAndShiftsAreAlsoChosenWhenSaidInGroups() {
        // 「9日と10日か、15日と16日」「9日から15日のどこかで2日」は日をいくつか選ぶ
        for ((text, n) in listOf("9日と10日か、15日と16日は休み" to 4, "9・10日か15・16日に休み" to 4, "9日から15日のどこかで2日休み" to 7)) {
            val q = asked("山本さんは$text", "山本|9|休\n山本|10|休")
            assertEquals(text, AiInput.AskType.MULTI, q.ask!!.type); assertEquals(text, n, q.labels().size)
        }
        // 「3人のうち2人」は人をいくつか選ぶ
        asked("9日は山本さん、花子さん、直美さんのうち2人が夜勤", "山本|9|夜勤").let { q -> assertEquals(AiInput.AskType.MULTI, q.ask!!.type); assertEquals(3, q.labels().size) }
        for (text in listOf("9日は日勤でも遅番でもいい", "9日は日勤でも、遅番でも大丈夫", "9日は日勤か、もしくは遅番", "9日は日勤か、遅番")) assertEquals(text, "どのシフトの希望ですか？", asked("山本さんは$text", "山本|9|日勤").ask!!.question)
        // 半日・時間帯の休みは、その日いっぱいの休みとして入れてよいかを聞く
        for (text in listOf("9日の午後は休み", "9日の夕方から休み", "9日は13時から休み")) assertEquals(text, "希望「休」として入れますか？", asked("山本さんは$text", "山本|9|休").ask!!.question)
    }

    @Test fun aWeekdayThatOnlyExplainsADateOrCountsIsNotOpenedIntoEveryWeek() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 自分のシフトを言う話の主題の曜日は、今までどおり毎週に開く（「毎週」付き・日付と並べた形も）
        assertEquals("休=2,9,16,23,30", got("山本さんは水曜は休み", "山本|2|休"))
        assertEquals("休=2,3,9,16,23,30", got("山本さんは3日と水曜は休み", "山本|3|休"))
        assertEquals("休=2,9,16,23,30", got("山本さんは23日も水曜も休み", "山本|23|休"))
        assertEquals("休=2,9,16,23,30", got("山本さんは毎週水曜は休み、夜勤は3回まで", "山本|2|休"))
        // (a) 同じ文にその曜日の日付がはっきり書いてあれば、曜日はその日付の説明・理由＝書いた日付だけ
        assertEquals("休=2,16", got("山本さんは水曜は2日と16日だけ休み", "山本|2|休\n山本|16|休"))
        assertEquals("休=2,16", got("山本さんは水曜は2日と16日だけ休み", "山本|2|休"))
        assertEquals("休=12,13", got("山本さんは12日と13日の土日は休み", "山本|12|休\n山本|13|休"))
        assertEquals(setOf(9), days("山本さんは9日は水曜ですが夜勤"))
        assertEquals(setOf(14), days("山本さんは月曜会議があるので14日は日勤"))
        assertEquals(setOf(9), days("山本さんは第2週の9日は夜勤"))
        // 後ろにシフトの無い曜日（前の文の日付の説明）も開かない
        assertEquals("休=12", got("山本さんは12日は休み。土曜は学校行事です", "山本|12|休"))
        // (b) 回数の話の曜日は開かない＝決まりの言い方は決まりの入口へ
        assertTrue(wishes("山本さんは水曜の夜勤は2回まで", "山本|2|夜勤").items.isEmpty())
        // (c) 「か」でつないだ曜日はどちらかの話
        assertEquals(listOf("どの日を希望「Dﾃ」として入れますか？（入れる日をすべて選びます）"), questions("山本さんは水曜か金曜は夜勤", "山本|2|夜勤"))
        wishes("山本さんは水曜か金曜は夜勤、9日は休み", "山本|2|夜勤\n山本|9|休").let { p -> assertEquals(listOf(Triple(1, 8, 0)), p.cells()); assertEquals(1, p.rejected.size) }
        // 「どちらか」と言い添えた形は今までどおり開く＝どの日にするかを日の札で聞く
        wishes("山本さんは土日のどちらかは休み", "山本|5|休").let { p ->
            assertTrue(p.items.isEmpty()); assertEquals(listOf("どの日を希望「休」として入れますか？"), p.rejected.map { it.ask?.question })
        }
        // (d) 片方が日付の範囲は、その日付から次のその曜日まで（毎週の月〜金に開かない）
        assertEquals("B4=14,15,16,17,18", got("山本さんは14日月曜から金曜まで日勤", "山本|14|日勤"))
        assertEquals(setOf(14, 15, 16, 17, 18), days("山本さんは14日から金曜まで日勤"))
        assertEquals(setOf(15, 16, 17, 18), days("山本さんは火曜から18日まで日勤"))
        // (e) 「最後の／最初の」土日・平日は、その 1 組・その 1 日
        assertEquals(setOf(26, 27), days("山本さんは最後の土日は夜勤"))
        assertEquals("Dﾃ=26,27", got("山本さんは最後の土日は夜勤", "山本|26|夜勤"))
        assertEquals(setOf(5, 6), days("山本さんは最初の土日は休み"))
        assertEquals(setOf(31), days("山本さんは最後の平日は休み"))
        // (f) 前の文が「来週の…」なら、次の文の曜日もその週の話（「毎週」と言えば開く）
        wishes("山本さんは来週の月曜は休み。火曜は夜勤", "山本|7|休\n山本|8|夜勤").let { p -> assertTrue(p.items.isEmpty()); assertEquals(2, p.rejected.size) }
        assertEquals("Dﾃ=1,8,15,22,29", got("山本さんは来週の月曜は休み。毎週火曜は夜勤", "山本|7|休\n山本|8|夜勤"))
    }

    @Test fun rowsOfAnotherShiftNeitherSeedNorPassOnDaysOpenedFromTheSentence() {
        // 打った日付の並びと、曜日から開いた並びは別のまとまり: それぞれの話のシフトの行だけを種にして補う
        assertEquals("Dﾃ=11,18 休=5,6,12,13,19,20,26,27", got("山本さんは夜勤は11日と18日、土日は休み", "山本|11|夜勤\n山本|18|夜勤\n山本|5|休"))
        assertEquals("Dﾃ=26 休=5,6,12,13,19,20,27", got("山本さんは26日は夜勤。土日は休み", "山本|26|夜勤\n山本|5|休"))
        assertEquals("Dﾃ=16 休=2,9,23,30", got("山本さんは水曜は休み、16日だけ夜勤", "山本|2|休\n山本|16|夜勤"))
        assertEquals("Dﾃ=12 休=9,10", got("山本さんは休みは9日と10日、夜勤は12日", "山本|9|休\n山本|12|夜勤"))
        // 別に日付で打った日の行は、開いた並びの種にしない。その日へも補わない
        assertEquals("Dﾃ=19", got("山本さんは土日は休み、19日だけ夜勤", "山本|19|夜勤"))
        assertEquals("Dﾃ=4", got("山本さんは4日は夜勤。金曜の夜勤は久しぶりです", "山本|4|夜勤"))
        assertEquals("休=2,9,23,30", got("山本さんは水曜は休み、16日を除く", "山本|2|休"))
        // その日の話がシフトを言っていない行（水曜の話のシフト）は種にする
        assertEquals("B4=2,9,16,23,30", got("山本さんは水曜は日勤、2日は早めに帰ります", "山本|2|日勤"))
        // 開いた並びの日に、その話と違うシフトの行（取り違え）は ☑ にせず、どのシフトかを聞く（文のシフトが 1 枚目・並びの日をまとめて 1 問）
        val text = "山本さんは水曜は休み、金曜は夜勤"
        assertEquals("Dﾃ=4,11,18,25 休=2,9,16,23,30", got(text, "山本|2|休\n山本|4|夜勤"))
        wishes(text, "山本|2|夜勤\n山本|4|休").let { p ->
            assertTrue(p.items.isEmpty())
            assertEquals(listOf("どのシフトですか？（12/2・12/9・12/16・12/23・12/30）", "どのシフトですか？（12/4・12/11・12/18・12/25）"), p.rejected.map { it.ask?.question })
            assertEquals(listOf("休（休み）", "Dﾃ（夜勤）"), p.rejected.map { it.ask!!.options[0].label })
            assertEquals(listOf(1, 8, 15, 22, 29).map { Triple(1, it, 0) }, pickWish(text, p.rejected[0], 0).cells())
        }
        // 合っている行は候補のまま、違う行の日だけ聞く
        wishes(text, "山本|2|休\n山本|9|夜勤\n山本|4|夜勤").let { p ->
            assertEquals(listOf(2, 16, 23, 30).map { Triple(1, it - 1, 0) } + listOf(4, 11, 18, 25).map { Triple(1, it - 1, 1) }, p.cells().sortedWith(compareBy({ it.third }, { it.second })))
            assertEquals(listOf("どのシフトですか？（12/9）"), p.rejected.map { it.ask?.question })
        }
        // 回数の話のシフトを曜日の日に書いた行も聞く（「夜勤は3回まで」の夜勤を水曜に入れない）
        assertEquals("休（休み）", wishes("山本さんは毎週水曜は休み、夜勤は3回まで", "山本|2|夜勤").let { p -> assertTrue(p.items.isEmpty()); p.rejected.first().ask!!.options[0].label })
        // 日付として打った日は、シフトを取り違えた形（そのシフトを別の日の話が言っている）のときだけ聞く
        wishes("山本さんは9日は休みで11日は夜勤", "山本|9|夜勤\n山本|11|休").let { p ->
            assertTrue(p.items.isEmpty())
            assertEquals(listOf("どのシフトですか？（12/9）", "どのシフトですか？（12/11）"), p.rejected.map { it.ask?.question })
            assertEquals(listOf("休（休み）", "Dﾃ（夜勤）"), p.rejected.map { it.ask!!.options[0].label })
        }
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 10, 1)), wishes("山本さんは9日は休みで11日は夜勤", "山本|9|休\n山本|11|夜勤").cells())
        assertEquals(listOf("どのシフトですか？（12/15・12/16・12/17）", "希望「Dﾃ」も入れますか？"), wishes("山本さんは15日から17日は休み、19日は夜勤", "山本|15|夜勤").rejected.map { it.ask!!.question })
        // 助詞の無い言い方（どの日のシフトかが決まらない）は今までどおり
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 10, 1)), wishes("山本さんは休み9日、夜勤11日", "山本|9|休\n山本|11|夜勤").cells())
        // 同じ日にシフトの違う行が 2 つあれば文の言うシフトの行を採り、文から決まらなければその 2 つから選んでもらう
        assertEquals(setOf(Triple(1, 8, 0), Triple(1, 10, 1)), wishes("山本さんは9日は休み、11日は夜勤", "山本|9|夜勤\n山本|9|休\n山本|11|夜勤").let { p -> assertEquals(0, p.rejected.size); p.cells().toSet() })
        wishes("山本さんは9日は休みと夜勤、11日は夜勤", "山本|9|夜勤\n山本|9|休\n山本|11|夜勤").let { p ->
            assertEquals(listOf(Triple(1, 10, 1)), p.cells())
            assertEquals(listOf("Dﾃ（夜勤）", "休（休み）"), p.rejected.single().ask!!.options.map { it.label })
        }
    }

    @Test fun theDayBeforeOrAfterSaidAsAReasonIsNotADateAndAnIntervalIsNotARun() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 「前日／翌日」がその日の理由・説明（前日が〜なので・〜の前日なので）なら日付に書き換えない＝ AI が書いた前の日・次の日は聞く
        assertEquals(setOf(9), days("山本さんは9日、前日が夜勤なので休み"))
        assertEquals("休=9", got("山本さんは9日、前日が夜勤なので休み", "山本|9|休"))
        assertEquals(setOf(10), days("山本さんは10日は試験の前日なので休み"))
        wishes("山本さんは10日は試験の前日なので休み", "山本|9|休").let { p ->
            assertTrue(p.items.isEmpty()); assertEquals(listOf("何日ですか？"), p.rejected.map { it.ask?.question })
        }
        wishes("山本さんは10日は出張の翌日なので休み", "山本|10|休\n山本|11|休").let { p ->
            assertEquals(listOf(Triple(1, 9, 0)), p.cells()); assertEquals(listOf("何日ですか？"), p.rejected.map { it.ask?.question })
        }
        // 前日／翌日そのものにシフトを言う形は、今までどおり日付にする
        assertEquals(setOf(16, 17), days("山本さんは16日は休み、翌日は日勤"))
        assertEquals(setOf(16, 17), days("山本さんは17日は研修なので前日は休み"))
        assertEquals(setOf(17, 18), days("山本さんは17日とその翌日は休み"))
        // 「N日間隔」は「N日間」ではない
        assertEquals(setOf(15), days("山本さんは15日から3日間隔で夜勤"))
        assertEquals("Dﾃ=15", got("山本さんは15日から3日間隔で夜勤", "山本|15|夜勤"))
        assertEquals("Dﾃ=15,16,17", got("山本さんは15日から3日間夜勤", "山本|15|夜勤"))
        assertEquals(setOf(8, 9, 10), days("山本さんは8日から3連休"))
    }

    /** 候補が無く、問いだけになる文の問い。 */
    private fun questions(text: String, ai: String) = wishes(text, ai).let { p -> assertTrue(text, p.items.isEmpty()); p.rejected.map { it.ask?.question } }

    @Test fun aStartOrEndDaySaidWithAWeekdayOpensOnlyTheDaysInsideAndABareFromIsAsked() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 始まり・終わりの日を付けた曜日は、その日から・その日までの曜日だけ（期間の全部に開かない）。始まりの日そのものは希望の日ではない
        assertEquals("休=16,23,30", got("山本さんは14日以降の水曜は休み", "山本|16|休"))
        assertEquals(setOf(16, 23, 30), days("山本さんは14日以降の水曜は休み"))
        assertEquals("休=16,23,30", got("山本さんは16日以降の水曜は休み", "山本|16|休"))
        assertEquals("休=16,23,30", got("山本さんは14日から毎週水曜は休み", "山本|16|休"))
        assertEquals("休=16,23,30", got("山本さんは12/14以降の水曜は休み", "山本|16|休"))
        assertEquals("休=19,20,26,27", got("山本さんは14日以降の土日は休み", "山本|19|休"))
        assertEquals("休=2,9", got("山本さんは14日までの水曜は休み", "山本|2|休"))
        // 外の日を書いた行は ☑ にしない
        assertEquals(listOf(null, "希望「休」も入れますか？"), questions("山本さんは14日以降の水曜は休み", "山本|2|休"))
        wishes("山本さんは14日以降の水曜は休み", "山本|2|休\n山本|16|休").let { p -> assertEquals(listOf(15, 22, 29), p.cells().map { it.second }); assertEquals("文では 16・23・30日だけを言っています（AI が補った行）", p.rejected.single().reason) }
        // 「は」で言った始まりの日は、同じ文の後ろの曜日にも掛かる。「の」で付けた形は、その曜日と、並べた曜日だけ
        assertEquals("Dﾃ=18,25 休=16,23,30", got("山本さんは14日からは水曜は休み、金曜は夜勤", "山本|16|休\n山本|18|夜勤"))
        wishes("山本さんは14日以降の水曜は休み、金曜は夜勤", "山本|16|休\n山本|4|夜勤").let { p ->   // 金曜も 14 日からかは決まらない＝日の札で聞く
            assertEquals(listOf(15, 22, 29), p.cells().map { it.second }); assertEquals(listOf("12/4(金)", "12/11(金)", "12/18(金)", "12/25(金)"), p.rejected.single().ask!!.options.map { it.label })
        }
        assertEquals("休=16,19,20,23,26,27,30", got("山本さんは14日以降の水曜、土日は休み", "山本|16|休\n山本|19|休"))
        // 先に言ったシフトの話を言い切った日（「夜勤は14日まで、」）と日数の言い方（「月3日まで」）は、読点の後ろで自分のシフトを言う曜日に掛からない
        wishes("山本さんは夜勤は14日まで、水曜は休み", "山本|14|夜勤\n山本|2|休").let { p ->   // 14 日までの夜勤と重なる水曜・夜勤の始まり・14 日より後の水曜を、それぞれ聞く
            assertTrue(p.items.isEmpty())
            assertEquals(listOf("山本昌幸 の 12/2・9日 はどのシフトの希望ですか？", "希望「Dﾃ」は、どの日に入れますか？", "どの日を希望「休」として入れますか？（入れる日をすべて選びます）"), p.rejected.map { it.ask!!.question })
            assertEquals(listOf("12/16(水)", "12/23(水)", "12/30(水)"), p.rejected.last().labels())
        }
        assertEquals("休=2,9,16,23,30", got("山本さんは夜勤は月3日まで、水曜は休み", "山本|2|休"))
        assertEquals("休=16,23,30", got("山本さんは休みは14日以降、水曜でお願いします", "山本|16|休"))
        // 間に名前のある別の人の曜日にも掛からない
        assertEquals(setOf(4, 11, 16, 18, 23, 25, 30), days("山本さんは14日以降は水曜は休み、佐藤 花子さんは金曜は休み"))
        // 「それ以降は」「その後は」で受けた曜日は、どの日からかをここでは決めない＝開かずに日を聞く。話をつなぐだけの「それから」は今までどおり開く
        assertEquals(setOf(2, 9), days("山本さんは14日までは水曜は休み、それ以降は金曜が休み"))
        assertEquals(setOf(14), days("山本さんは14日は夜勤、それ以降は水曜と金曜が休み"))
        assertEquals(setOf(14), days("山本さんは14日は休み、その後は水曜が休み"))
        assertEquals(setOf(2, 9, 14, 16, 23, 30), days("山本さんは14日は休み。それから水曜は夜勤"))
        // 曜日から離れた言い方・曜日の後ろに言った形は、どこに掛かるかが決まらない＝開かずに日を聞く
        assertEquals(listOf("何日ですか？"), questions("山本さんは14日以降ずっと水曜は休み", "山本|16|休"))
        assertEquals(listOf("何日ですか？"), questions("山本さんは毎週水曜は14日以降休み", "山本|16|休"))
        // 「から」だけの形は「14日から水曜まで」とも「14日からの毎週水曜」とも読める＝範囲にも毎週にも開かずに日を聞く
        assertEquals(setOf(14), days("山本さんは14日から水曜は休み"))
        assertEquals(listOf("何日ですか？"), questions("山本さんは14日から水曜は休み", "山本|16|休"))
        wishes("山本さんは14日から金曜は夜勤", "山本|14|夜勤\n山本|15|夜勤\n山本|16|夜勤\n山本|17|夜勤\n山本|18|夜勤").let { p ->
            assertEquals(listOf(Triple(1, 13, 1)), p.cells()); assertEquals(listOf("山本昌幸 の「Dﾃ」は何日ですか？"), p.rejected.map { it.ask?.question })
        }
        // 終わりを言った形（〜・にかけて）と、曜日を添えた日付からの形は、今までどおり範囲
        assertEquals(setOf(14, 15, 16, 17, 18), days("山本さんは14日月曜から金曜は日勤"))
        assertEquals(setOf(14, 15, 16, 17, 18), days("山本さんは14日〜金曜は日勤"))
        assertEquals(setOf(14, 15, 16, 17, 18), days("山本さんは14日から金曜にかけて日勤"))
    }

    @Test fun aWeekdayIsNotOpenedByAllOrEveryWhenItExplainsDatesIsOneOfTwoOrFollowsADatedReason() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 「両方」「2日とも」「全部」と言っても、前に書いた日付の説明の曜日は開かない（書いた日付だけ）
        assertEquals("休=12,13", got("山本さんは12日と13日の土日は両方とも休み", "山本|12|休\n山本|13|休"))
        assertEquals("休=12,13", got("山本さんは12日と13日の土日は2日とも休み", "山本|12|休"))
        assertEquals("B4=7,8,9,10,11", got("山本さんは7日から11日の平日は全部日勤", "山本|7|日勤"))
        // 曜日が主題の「全部」「N日とも」「N日間とも」と、後ろの日付を「も」で受けた形は、今までどおり全部に開く
        assertEquals("休=2,9,16,23,30", got("山本さんは水曜は全部休み、16日も休み", "山本|2|休"))
        assertEquals("Dﾃ=2,9,16,23,30", got("山本さんは水曜は16日も含めて全部夜勤", "山本|2|夜勤"))
        assertEquals("休=5,6,12,13,19,20,26,27", got("山本さんは土日は2日とも休み", "山本|5|休"))
        assertEquals("休=5,6,12,13,19,20,26,27", got("山本さんは土日は2日間とも休み", "山本|5|休"))
        // 「か・または」でつないだ曜日は、「毎週」を付けても、つなぎの前に読点を打っても、どちらかの話＝日の札で選んでもらう
        assertEquals(listOf("どの日を希望「休」として入れますか？（入れる日をすべて選びます）"), questions("山本さんは毎週水曜か金曜は休み", "山本|2|休"))
        assertEquals(listOf("どの日を希望「Dﾃ」として入れますか？（入れる日をすべて選びます）"), questions("山本さんは水曜、または金曜は夜勤", "山本|2|夜勤"))
        assertEquals(listOf("どの日を希望「休」として入れますか？（入れる日をすべて選びます）"), questions("山本さんは水曜か金曜のどちらかは休み", "山本|2|休"))
        // 曜日の日に無い日付の理由に続けた曜日（「12日が出勤なので月曜は代休」）は、次のその曜日 1 日の話かもしれない＝開かずに日を聞く
        assertEquals(setOf(12), days("山本さんは12日の土曜が出勤なので月曜は代休をください"))
        assertEquals(listOf("何日ですか？"), questions("山本さんは12日の土曜が出勤なので月曜は代休をください", "山本|14|休"))
        assertEquals(listOf("何日ですか？"), questions("山本さんは13日の日曜に出勤するので、翌月曜は休み", "山本|14|休"))
        // 「毎週」を付けた曜日と、日付が自分のシフトを言い切った後ろの曜日は開く
        assertEquals("休=7,14,21,28", got("山本さんは12日が出勤なので毎週月曜は休み", "山本|7|休"))
        assertEquals("Dﾃ=4,11,18,25 休=9", got("山本さんは9日は通院なので休み、金曜は夜勤", "山本|9|休\n山本|4|夜勤"))
    }

    @Test fun aDateListedAfterAWeekdayAndACountInsideAReasonDoNotStopTheWeekdayFromOpening() {
        // 並べた形の「あと N日」は日付を足す言い方＝曜日は開き、その日も入る
        assertEquals("休=2,9,16,17,23,30", got("山本さんは水曜とあと17日は休み", "山本|2|休\n山本|17|休"))
        assertEquals("休=5,6,12,13,19,20,24,26,27", got("山本さんは土日、あと24日も休み", "山本|5|休\n山本|24|休"))
        // 曜日を受けた「あと N日」は日数＝今までどおり開かずに日を聞く
        assertEquals(listOf("何日ですか？"), questions("山本さんは水曜はあと3日休みたい", "山本|2|休"))
        assertEquals(listOf("何日ですか？"), questions("山本さんは土日はあと1日休みがほしい", "山本|5|休"))
        // 理由の節の中の回数（習い事が週2回・月1回の通院）は希望の回数ではない＝曜日は開く
        assertEquals("休=5,6,12,13,19,20,26,27", got("山本さんは土日は子どもの習い事が週2回あるので休み", "山本|5|休"))
        assertEquals("休=2,9,16,23,30", got("山本さんは水曜は月1回の通院なので休み", "山本|2|休"))
    }

    @Test fun theDayAfterAWishedDayIsADateEvenInAReasonShapeButAReasonAddedAfterTheWishIsNot() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 読点の前で日付が自分のシフトを言い切り、後ろにもシフトがあれば、「翌日」は理由の形（翌日に通院があるので）でもその次の日
        assertEquals(setOf(10, 11), days("山本さんは10日は夜勤、翌日に通院があるので休み"))
        assertEquals(listOf(Triple(1, 9, 1), Triple(1, 10, 0)), wishes("山本さんは10日は夜勤、翌日に通院があるので休み", "山本|10|夜勤\n山本|11|休").cells())
        // 日付がシフトを言い切っていない形（その日の理由）は、今までどおり書き換えない
        assertEquals(setOf(16), days("山本さんは16日は前日が夜勤なので休み"))
        // 希望を言い切った後ろに足した理由（後ろにシフトが無い）は書き換えない＝ AI が書いた前の日・次の日は聞く
        assertEquals(setOf(10), days("山本さんは10日は休み、前日が夜勤なので"))
        assertEquals(setOf(10), days("山本さんは10日は休みたいです、翌日から旅行なので"))
        assertEquals(setOf(10), days("山本さんは10日は休み（前日が夜勤のため）"))
        assertEquals(setOf(10), days("山本さんは10日は休み、理由は前日が夜勤のため"))
        assertEquals(setOf(10), days("山本さんは10日は休み、試験の前日なので"))
        wishes("山本さんは10日は休み、前日が夜勤なので", "山本|10|休\n山本|9|夜勤").let { p ->
            assertEquals(listOf(Triple(1, 9, 0)), p.cells()); assertEquals(listOf("何日ですか？"), p.rejected.map { it.ask?.question })
        }
        // 理由の形でも、その日のシフトを頼んでいれば日付にする
        assertEquals(setOf(10, 11), days("山本さんは10日は休みで翌日に夜勤をお願いしたいので"))
    }

    @Test fun daysPerWeekOrMonthAreNotDates() {
        // 「に」の無い回数（月8日・週2日）と、名前の無い回数の話は、決まりの入口を案内する
        for ((text, ai) in listOf("山本さんは月8日休みたい" to "山本|8|休", "山本さんは週2日休み" to "山本|2|休", "夜勤は月4日まで" to "山本|4|夜勤"))
            assertEquals(text, "決まり（ルール）", wishes(text, ai).note().line)
        // その週だけの日数（第2週3日）はどちらの入口にも入れ先が無い＝ルールの入口へ回さない（希望の入口へ戻されるだけ）
        assertEquals("その週だけの日数", wishes("山本さんは第2週3日は休み", "山本|8|休").note().line)
        assertTrue(AiInput.Heard(st, "山本さんは第2週は3日休みたい").said.days.isEmpty())
        // 週を言ったあとでも、8 日以上（週の日数にならない）とその週の中の日は日付。その週の中の 7 日以下は、日付とも日数とも読める＝聞く
        assertEquals(listOf(9), wishes("山本さんは第2週は10日夜勤", "山本|10|夜勤").items.map { it.day })
        assertEquals(listOf("このまま入れる", "入れない（日数の話）"), wishes("山本さんは第1週は3日夜勤", "山本|3|夜勤").rejected.single().ask!!.options.map { it.label })
        assertEquals(listOf(7), wishes("山本さんは当月8日は休み", "山本|8|休").items.map { it.day })
        // 「来週は3日」は日付とも日数とも読める＝聞く。「来週の3日」は日付
        val span = "山本さんは来週は3日休みたい"
        val q = wishes(span, "山本|3|休").rejected.single()
        assertEquals(listOf("このまま入れる", "入れない（日数の話）"), q.ask!!.options.map { it.label })
        assertTrue(pickWish(span, q, 1).note().reason.startsWith("その週だけの日数は入れられません"))
        val month = "山本さんは今月は9日休みがほしい"
        assertTrue(pickWish(month, wishes(month, "山本|9|休").rejected.single(), 1).note().reason.startsWith("月の回数の決まりは"))
        assertEquals(listOf(2), wishes("山本さんは来週の3日は休み", "山本|3|休").items.map { it.day })
    }

    @Test fun wordsThatOnlyLookLikeCountsTimesOrOtherPeopleDoNotDropADay() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        val both = listOf(Triple(1, 8, 0), Triple(1, 9, 1))
        // 名前の後ろのコロンは時刻ではない
        assertEquals(both, cells("山本：9日休み、10日夜勤", "山本|9|休\n山本|10|夜勤"))
        assertEquals(both, cells("山本さんの希望： 9日 休み 10日 夜勤", "山本|9|休\n山本|10|夜勤"))
        assertTrue(AiInput.Heard(st, "山本さんは9日の16:30から夜勤").said.days == setOf(9))
        // 理由の「〜につき」「さしあたり」「必要な〜」は回数の言い方ではない
        for (text in listOf("山本さんは私用につき9日は休みます", "山本さんはさしあたり9日は休みでお願いします", "山本さんは9日は必要な手続きがあるので休み", "山本さんは9日は必要があり休みます"))
            assertEquals(text, listOf(Triple(1, 8, 0)), cells(text, "山本|9|休"))
        assertEquals(setOf(2), AiInput.Heard(st, "夜勤は1人につき2日まで").said.counts)
        assertEquals(setOf(8), AiInput.Heard(st, "山本さんは休みが8日は必要なので").said.counts)
        // 文に名前が出てくるだけの人（AI がその人の行を書いていない）では、話を区切らない
        assertEquals(both, cells("山本さんは9日は休み、10日は直美さんの代わりに夜勤", "山本|9|休\n山本|10|夜勤"))
        assertEquals(listOf(Triple(1, 8, 1), Triple(1, 9, 0)), cells("山本さんは直美さんと交代で9日は夜勤、10日は休み", "山本|9|夜勤\n山本|10|休"))
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0), Triple(1, 10, 0)), cells("山本さんは9日から11日まで直美さんに引き継いで休み", "山本|9|休"))
        // AI がその人の行まで書いたら、山本の行は候補のまま、その人の行は本人の希望かを聞く
        wishes("山本さんは9日は休み、10日は直美さんの代わりに夜勤", "山本|9|休\n山本|10|夜勤\n直美|10|休").let { p ->
            assertEquals(both, p.cells())
            assertEquals(listOf("このまま入れる", "入れない（本人の希望ではない）"), p.rejected.single().ask!!.options.map { it.label })
        }
        // 主語の印が無い書き方だけの文（「【山本】9日休み」）では、だれも外さない
        assertEquals(listOf(Triple(1, 8, 0), Triple(0, 9, 1)), cells("【山本】9日休み【直美】10日夜勤", "山本|9|休\n直美|10|夜勤"))
        // 主語として言った人（「直美さんは」）の日は、AI が山本の行に書いても入れない
        assertEquals(listOf(Triple(1, 8, 0)), wishes("山本さんは9日休み、直美さんは10日夜勤", "山本|9|休\n山本|10|夜勤").cells())
        assertEquals(listOf(Triple(1, 8, 0)), wishes("山本さんは9日休み、直美さんの10日は夜勤", "山本|9|休\n山本|10|夜勤").cells())
    }

    @Test fun listsWrittenWithSlashesBulletsOrDayHeadingsKeepEachPersonsDay() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 名前の後ろに空白を入れて「／」「・」で並べた書き方
        for (text in listOf("山本 9日休み／直美 10日夜勤／花子 11日休み", "山本 9日休み・直美 10日夜勤・花子 11日休み", "・山本 9日休み\n・直美 10日夜勤\n・花子 11日休み"))
            assertEquals(text, listOf(Triple(1, 8, 0), Triple(0, 9, 1), Triple(2, 10, 0)), cells(text, "山本|9|休\n直美|10|夜勤\n花子|11|休"))
        // 日の見出しの下に人を並べた書き方
        for (text in listOf("9日\n山本さん 休み\n直美さん 夜勤\n10日\n花子さん 休み", "9日。山本さん休み。直美さん夜勤。10日。花子さん休み。", "9日：山本さん休み、直美さん夜勤／10日：花子さん休み"))
            assertEquals(text, listOf(Triple(1, 8, 0), Triple(0, 8, 1), Triple(2, 9, 0)), cells(text, "山本|9|休\n直美|9|夜勤\n花子|10|休"))
        // 別の人・別の見出しの日を付けた行は通さない
        assertEquals(listOf(Triple(1, 8, 0)), wishes("山本 9日休み・直美 10日夜勤", "山本|9|休\n山本|10|休").cells())
        assertEquals(listOf(Triple(1, 8, 0)), wishes("9日\n山本さん 休み\n10日\n花子さん 休み", "山本|9|休\n花子|9|休").cells())
        // 「〜さんも」と同じシフトを言った人と「代わりに」は、すぐ前の人の日。回数の話をした人は受けない
        assertEquals(listOf(Triple(1, 8, 0), Triple(0, 8, 0)), cells("山本さんは9日休みです。直美さんも休みです。", "山本|9|休\n直美|9|休"))
        assertEquals(listOf(Triple(1, 8, 0), Triple(0, 8, 1)), cells("山本さんは9日休み。代わりに直美さんが夜勤に入ります。", "山本|9|休\n直美|9|夜勤"))
        assertEquals(listOf(Triple(1, 8, 0)), wishes("山本さんは9日休み。直美さんも夜勤は月4回まで", "山本|9|休\n直美|9|夜勤").cells())
        // 日付に添えた「第2水曜」は、その日の説明（「第2」を日の数に付けない）
        assertEquals(listOf(Triple(1, 8, 0)), cells("山本さんは第2水曜の9日は休み", "山本|9|休"))
    }

    @Test fun politeRequestsAndKindsOfLeaveAreNotAskedAbout() {
        for (text in listOf("山本さんは9日は休みでお願いできませんか", "山本さんは9日を休みにできないでしょうか", "山本さんは9日は休み希望です。ご無理をお願いして申し訳ありません。",
            "山本さんは無理を言いますが9日は休みでお願いします", "山本さんは9日は休みでお願いします。それ以外はお任せします。", "山本さんは9日休みでお願いします。変更があればまた連絡します。",
            "山本さんは9日は絶対に休み。変更不可です。", "山本さんは9日は休みでお願いします。返信不要です。", "山本さんは9日は振替休日で休みです", "山本さんは週明けの9日は休み",
            "山本さんは9日は休みです。お間違えのないようお願いします。", "山本さんは9日は休日出勤の代休で休み", "山本さんは9日休み、訂正はありません", "山本さんは9日休み。訂正はありません"))
            assertEquals(text, listOf(Triple(1, 8, 0)), wishes(text, "山本|9|休").let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
        // 打ち消し・取り消し・明け・言い直しは、これまでどおり確かめる
        for (text in listOf("山本さんは9日は休みにできません", "山本さんは9日の休みを10日に変更してください", "山本さんは9日の休みは不要です", "山本さんは9日は夜勤明けなので休み",
            "山本さんは9日は休日出勤なので休み", "山本さんは9日の休みを振り替えてください", "山本さんは9日は休み、間違えました", "山本さんは9日は休み希望ですが無理は言いません"))
            assertEquals(text, listOf("このまま入れる"), wishes(text, "山本|9|休").let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single().ask!!.options.map { it.label }.take(1) })
    }

    @Test fun wordsAddedInTheNextSentenceAreAskedWhateverThatSentenceStartsWith() {
        fun asked(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.map { it.reason } }
        // 後ろの文で足した取り消し・打ち消し・「できれば」は、受ける語の決まった始め方でなくても確かめる（取り消した希望を黙って入れない）
        for (text in listOf("山本さんは9日は休み。この件は取り消してください", "山本さんは9日は休み。一旦キャンセルでお願いします", "山本さんは9日は休み。至急取り消しをお願いします",
            "山本さんは9日は休み。取り消し願います", "山本さんは9日は休み。取り消しでOKです", "山本さんは9日は休み。前言撤回します", "山本さんは9日は休み。私は取り消しを希望します"))
            assertEquals(text, listOf("文に取り消し・変更の言い方があります"), asked(text, "山本|9|休"))
        for (text in listOf("山本さんは9日は夜勤。正直無理です", "山本さんは9日は夜勤。多分無理です", "山本さんは9日は夜勤。やっぱり無理なので"))
            assertTrue(text, asked(text, "山本|9|夜勤").single().contains("打ち消し"))
        assertEquals(listOf("文に取り消し・変更の言い方があります"), asked("山本さんは9日は夜勤。ほかに方法がないので取り消してください", "山本|9|夜勤"))
        assertTrue(asked("山本さんは9日は休み。上の希望はできればで", "山本|9|休").single().contains("できれば"))
        // どの日の話かを言わない取り消しは、その人の行をどれも確かめる
        assertEquals(2, asked("山本さんは9日は休み、10日は夜勤。後者は取り消しで", "山本|9|休\n山本|10|夜勤").size)
        // 取り消し・弱めではない一言（仮定・返事や連絡の頼み・できないことの話・結びの一言・別の用事の話）は、これまでどおり聞かない
        for (text in listOf("山本さんは9日は休み。取り消す場合は連絡します", "山本さんは9日は休みで、できたら早めに教えてください", "山本さんは9日は休み。できれば早めに返事をください",
            "山本さんは9日は休み。無理なら連絡ください", "山本さんは9日は休み。キャンセルはできません", "山本さんは9日は休み。変更の際はご連絡ください", "山本さんは9日は休み。変更になったら連絡します",
            "山本さんは9日は休み。無理な場合は連絡ください", "山本さんは9日は休み。無理そうなら教えてください", "山本さんは9日は休み。不可能でしたら連絡ください", "山本さんは9日は休み。調整が無理なら相談させてください",
            "山本さんは9日は休み。特に支障なしです", "山本さんは9日は休み。前回からの変更点はありません", "山本さんは9日は休み。残業はできません"))
            assertEquals(text, listOf(Triple(1, 8, 0)), wishes(text, "山本|9|休").let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
        // 仮定の形でも、連絡の頼みで結ばないもの・そのシフトへ変える話は確かめる
        assertTrue(asked("山本さんは9日は夜勤。無理な場合があります", "山本|9|夜勤").single().contains("打ち消し"))
        for (text in listOf("山本さんは9日は休みに変更になったら連絡します", "山本さんは9日は休み。支障があれば取り消してください"))
            assertEquals(text, listOf("文に取り消し・変更の言い方があります"), asked(text, "山本|9|休"))
    }

    @Test fun onlyNamedErrandsAndRequestsThatEndTheSentenceAreSetAside() {
        fun asked(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single().reason }
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 「なし」「変更になり」を別の話として伏せるのは、用事の名前を挙げたものだけ: 副詞・量の語・シフトの言い方に付いたものは、その希望の取り消しのまま
        for ((text, ai) in listOf("山本さんは9日の休みは今回なしでお願いします" to "山本|9|休", "山本さんは9日は休暇なしで" to "山本|9|休", "山本さんは9日は日勤で夜勤は絶対なしで" to "山本|9|夜勤",
            "山本さんは9日の夜勤は予定なしになりました" to "山本|9|夜勤", "山本さんは9日の夜勤シフトは変更になりました" to "山本|9|夜勤"))
            assertEquals(text, "文に取り消し・変更の言い方があります", asked(text, ai))
        assertEquals(listOf(Triple(1, 8, 0)), cells("山本さんは9日は会議なしなら休み", "山本|9|休"))
        assertEquals(listOf(Triple(1, 8, 1)), cells("山本さんは9日の予定が変更になり夜勤に入れます", "山本|9|夜勤"))
        // 「〜ないか」は、そこで言い終える頼む形だけを伏せる: 推し量り・心配（「入れないかもしれません」）と、避けたい頼み（「避けられませんか」）は打ち消しのまま
        for ((text, ai) in listOf("山本さんは9日は夜勤に入れないかもしれません" to "山本|9|夜勤", "山本さんは9日は夜勤に入れないかと思います" to "山本|9|夜勤", "山本さんは9日は日勤に入れないか心配です" to "山本|9|日勤",
            "山本さんは9日の夜勤は避けられませんか" to "山本|9|夜勤", "山本さんは9日は夜勤を避けられないでしょうか" to "山本|9|夜勤"))
            assertTrue(text, asked(text, ai).contains("打ち消し"))
        assertEquals(listOf(Triple(1, 8, 1)), cells("山本さんは9日は夜勤に入れませんかね", "山本|9|夜勤"))
    }

    @Test fun memosWithADatedPreambleOtherBracketsOrSeveralDaysWrittenLastKeepEachPersonsDay() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 日付つきの前置き（提出日・締切・件名）の後ろの名前は、後ろの話の見出し（前の話に付けた名前ではない＝人が 1 つずれない）
        assertEquals(listOf(Triple(1, 15, 1), Triple(1, 16, 0), Triple(2, 17, 0)), cells("12/20提出。山本さん。16日夜勤。17日休み。花子さん。18日休み。", "山本|16|夜勤\n山本|17|休\n花子|18|休"))
        assertEquals(listOf(Triple(1, 8, 0), Triple(0, 9, 1)), cells("20日締切。山本さん。9日休み。直美さん。10日夜勤。", "山本|9|休\n直美|10|夜勤"))
        assertEquals(listOf(Triple(1, 23, 0), Triple(0, 23, 1)), cells("24日の件。山本さん。休み。直美さん。夜勤。", "山本|24|休\n直美|24|夜勤"))
        // 丸括弧・かぎ括弧・山括弧で書いた日の見出し
        for (text in listOf("（9日）山本さん休み、直美さん夜勤（10日）花子さん休み", "「9日」山本さん休み、直美さん夜勤「10日」花子さん休み"))
            assertEquals(text, listOf(Triple(1, 8, 0), Triple(0, 8, 1), Triple(2, 9, 0)), cells(text, "山本|9|休\n直美|9|夜勤\n花子|10|休"))
        assertEquals(listOf(Triple(1, 15, 1), Triple(2, 15, 0), Triple(0, 16, 2)), cells("〈16日〉山本さん夜勤、花子さん休み〈17日〉直美さん日勤", "山本|16|夜勤\n花子|16|休\n直美|17|日勤"))
        // 日を最後に書いた形が 2 日ぶん続くメモ、「以上16日。」と結んだメモ
        assertEquals(listOf(Triple(1, 15, 1), Triple(2, 15, 0), Triple(0, 16, 2)), cells("山本さん夜勤。花子さん休み。16日。直美さん日勤。17日。", "山本|16|夜勤\n花子|16|休\n直美|17|日勤"))
        assertEquals(listOf(Triple(1, 15, 1), Triple(2, 15, 0)), cells("山本さん夜勤。花子さん休み。以上16日。", "山本|16|夜勤\n花子|16|休"))
    }

    @Test fun aLoneNumberAfterAWeekWordIsAskedUnlessAShiftFollowsItsParticle() {
        // 今週・来週の後ろの 1 つの数は、「まで」「に」「が」が付いても日数とも読める（「2日まで」「2日がやっと」「2日に分けて」「今週のうち2日」）
        for ((text, ai) in listOf("山本さんは来週は2日まで夜勤できます" to "山本|2|夜勤", "山本さんは来週は2日がやっとなので夜勤は減らして" to "山本|2|夜勤", "山本さんは来週は2日に分けて休みたい" to "山本|2|休",
            "山本さんは今週のうち2日休み" to "山本|2|休"))
            assertTrue(text, wishes(text, ai).let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single().reason }.contains("日数"))
        // 「に」「が」のすぐ後ろでシフトを言った数は日付
        assertEquals(listOf(Triple(1, 1, 0)), wishes("山本さんは来週は2日が希望休です", "山本|2|休").let { p -> assertEquals(emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
    }

    @Test fun aDayThatOnlySaysCannotWorkIsAskedEvenWhenAnotherDaySaysAShift() {
        // 「9日は出勤できません、10日は夜勤」の夜勤は 10 日の話: 9 日の行は案内 1 行で落とさず、どのシフトかを聞く（10 日の行はそのまま入る）
        val text = "山本さんは9日は出勤できません、10日は夜勤"
        val p = wishes(text, "山本|9|休\n山本|10|夜勤")
        assertEquals(listOf(Triple(1, 9, 1)), p.cells())
        val q = p.rejected.single()
        assertEquals("どのシフトですか？", q.ask!!.question)
        // 休みを選べばそのまま入る。働くシフトを選んだら、打ち消しを確かめる
        pickWish(text, q, q.ask!!.options.indexOfFirst { it.label == "休（休み）" }).let { a -> assertEquals(emptyList<String>(), a.rejected.map { it.reason }); assertEquals(listOf(Triple(1, 8, 0)), a.cells()) }
        assertTrue(pickWish(text, q, q.ask!!.options.indexOfFirst { it.label == "Dﾃ（夜勤）" }).rejected.single().reason.contains("打ち消し"))
        // その日にシフトを言って打ち消した話は、これまでどおり拡張希望の案内
        wishes("山本さんは9日は夜勤できません、10日は休み", "山本|9|?\n山本|10|休").let { a -> assertEquals(listOf(Triple(1, 9, 0)), a.cells()); assertTrue(a.rejected.single().let { it.ask == null && it.reason.contains("拡張希望") }) }
    }

    @Test fun groupsSaidOneAfterAnotherWithoutACommaAreAskedSeparately() {
        fun asks(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.map { it.ask!!.question } }
        val each = listOf("ベテラン の 2 人ぶんの希望「Dﾃ」として入れますか？", "新人 の 1 人ぶんの希望「休」として入れますか？")
        // 読点を打たずに「で」「ですが」でつないだグループの話、日を先に言った形も、グループごとの問い（まとめた人数で聞かない）
        for (text in listOf("ベテランは9日は夜勤で新人は10日に休み", "ベテランは9日は夜勤ですが新人は10日は休みです", "9日はベテランが夜勤で10日は新人が休み")) assertEquals(text, each, asks(text, "ベテラン|9|夜勤\n新人|10|休"))
        // 日だけ・シフトだけを言った後ろのグループの話も、そのグループのぶん
        assertEquals(listOf(each[0], "新人 の 1 人ぶんの希望「Dﾃ」として入れますか？"), asks("ベテランは9日は夜勤、新人は10日", "ベテラン|9|夜勤\n新人|10|夜勤"))
        assertEquals(each, asks("ベテランは9日は夜勤。新人は休み", "ベテラン|9|夜勤\n新人|9|休"))
        // AI が日・シフトを取り違えた行は、行のグループのぶんとして聞く（文で言ったグループをまとめた人数にしない）
        assertEquals(listOf("ベテラン の 2 人ぶんの希望「休」として入れますか？", "新人 の 1 人ぶんの希望「Dﾃ」として入れますか？"), asks("ベテランは9日は夜勤、新人は10日は休み", "ベテラン|9|休\n新人|10|夜勤"))
        // 用事の中に出てくるグループの名前（「新人の指導」）で話を分けても、言っていないグループの問いは出ない
        assertEquals(listOf(each[0]), asks("ベテランは9日は夜勤で新人の指導", "ベテラン|9|夜勤"))
        // 読点・「も」で並べたグループは 1 つの話＝まとめて 1 問
        for (text in listOf("ベテラン、新人は9日は休み", "ベテランも新人も9日は休み")) assertEquals(text, listOf("ベテラン・新人 の 3 人ぶんの希望「休」として入れますか？"), asks(text, "ベテラン|9|休\n新人|9|休"))
        // 職員のいないグループの話は、ほかのグループとまとめず、行ごとに職員を聞く
        val more = st.copy(groups = st.groups + Group("応援", "O"), groupShift = st.groupShift + listOf(listOf(1, 1, 1, 1)), groupShiftApt = List(3) { List(4) { "" } })
        assertEquals(listOf("どの職員ですか？", each[0]),
            AiInput.parseWishes(more, "ベテラン|9|夜勤\n応援|10|休", AiInput.Heard(more, "ベテランは9日は夜勤、応援は10日は休み")).let { a -> assertTrue(a.items.isEmpty()); a.rejected.map { it.ask!!.question } })
    }

    @Test fun aCountSaidRightAfterDaysListedWithOrIsNotADate() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        val cards = listOf("12/9(水) だけ", "12/10(木) だけ", "2 日とも入れる", "入れない（どちらでもよい日）")
        // 「のうち、どちらか1日」「曜日を添えた日」、「か」で並べた日のすぐ後ろの「1日だけ」「に1日」: その 1 は日数（札にも、文から補う日にもしない）
        for (text in listOf("山本さんは9日か10日のうちどちらか1日は休みたいです", "山本さんは9日と10日のうち、どちらか1日は休みたい", "山本さんは9日（水）か10日（木）のうち1日休み",
            "山本さんは9日か10日、1日だけ休み", "山本さんは9日か10日に1日休み", "山本さんは9日か10日の中から1日休み")) {
            assertEquals(text, setOf(9, 10), days(text))
            val q = wishes(text, "山本|9|休\n山本|10|休").let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single() }
            assertEquals(text, cards, q.ask!!.options.map { it.label })
            pickWish(text, q, 0).let { a -> assertEquals(text, emptyList<String>(), a.rejected.map { it.reason }); assertEquals(text, listOf(Triple(1, 8, 0)), a.cells()) }
        }
        // AI がその日数を日付の行にしても入れない
        wishes("山本さんは9日か10日、1日だけ休み", "山本|9|休\n山本|10|休\n山本|1|休").let { p ->
            assertEquals(emptyList<Triple<Int, Int, Int>>(), p.cells())
            assertEquals(listOf(cards), p.rejected.mapNotNull { r -> r.ask?.options?.map { it.label } })
            assertEquals(listOf("山本|1|休"), p.rejected.filter { it.ask == null }.map { it.line })
        }
        // 数える幅の後ろの「のうちN日」も日数（日付ではない）: 日付の希望にせず、決まりの入口を案内する
        for (text in listOf("山本さんは7日のうち2日は休み", "山本さんは1週間のうち2日は休み")) {
            AiInput.Heard(st, text).said.let { s -> assertEquals(text, emptySet<Int>(), s.days); assertEquals(text, setOf(2), s.counts); assertEquals(text, setOf(7), s.windows) }
            assertTrue(text, wishes(text, "山本|2|休").note().reason.contains("言葉でルールを入れる"))
        }
        // 「か」で並べていない日の後ろの数、「ずつ」の付いた数は、これまでどおり（日付・日ごとの話）
        assertEquals(setOf(1, 9, 10), days("山本さんは9日、10日、1日は休み"))
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0), Triple(1, 0, 0)),
            wishes("山本さんは9日、10日、1日は休み", "山本|9|休\n山本|10|休\n山本|1|休").let { p -> assertEquals(emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0)), wishes("山本さんは9日と10日に1日ずつ休み", "山本|9|休\n山本|10|休").let { p -> assertEquals(emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
    }

    @Test fun disclaimersAboutPossibleMistakesAreNotARephrasing() {
        // 仮定・頼み・打ち消しで言った「間違い」「訂正」（「間違えていたらすみません」「訂正等あればご連絡ください」「訂正は不要です」）は言い直しではない
        for (text in listOf("山本さんは9日は夜勤。間違えていたらすみません", "山本さんは9日は夜勤。間違いでしたらすみません", "山本さんは9日は夜勤。訂正等あればご連絡ください",
            "山本さんは9日は夜勤。間違っていたら訂正してください", "山本さんは9日は夜勤。間違っていたら訂正します", "山本さんは9日は夜勤。訂正は不要です"))
            assertEquals(text, listOf(Triple(1, 8, 1)), wishes(text, "山本|9|夜勤").let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
        // 言い直したと言い切った文は、これまでどおり確かめる
        assertEquals("文に言い直しの言い方があります", wishes("山本さんは9日は夜勤。間違えました", "山本|9|夜勤").let { p -> assertTrue(p.items.isEmpty()); p.rejected.single().reason })
        assertEquals("どのシフトの希望ですか？", wishes("山本さんは9日は夜勤。訂正します。休みです", "山本|9|夜勤").let { p -> assertTrue(p.items.isEmpty()); p.rejected.single().ask!!.question })
    }

    @Test fun cannotWorkWithoutAShiftAsksWhichShiftWithRestFirst() {
        // 「出勤できません」とだけ言った日の行は、案内 1 行で落とさず、どのシフトかを聞く（休みが 1 枚目）。答えた行は重ねて聞かない
        val text = "山本さんは9日は出勤できません"
        val q = wishes(text, "山本|9|休").let { p -> assertEquals(emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single() }
        assertEquals("どのシフトですか？", q.ask!!.question)
        assertEquals("休（休み）", q.ask!!.options.first().label)
        pickWish(text, q, 0).let { a -> assertEquals(emptyList<String>(), a.rejected.map { it.reason }); assertEquals(listOf(Triple(1, 8, 0)), a.cells()) }
        // 休み以外を選んだら、打ち消しを確かめる（黙って入れない）
        pickWish(text, q, 1).let { a -> assertEquals(emptyList<Triple<Int, Int, Int>>(), a.cells()); assertTrue(a.rejected.single().reason.contains("打ち消し")) }
        // 並べた日は 1 問で、答えは日の数だけ入る
        val two = "山本さんは9日と10日は出勤できません"
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0)), pickWish(two, wishes(two, "山本|9|休\n山本|10|休").rejected.single(), 0).cells())
        // シフトを言って打ち消した日は、これまでどおり拡張希望の案内
        assertTrue(wishes("山本さんは9日は夜勤できません", "山本|9|?").note().reason.contains("拡張希望"))
    }

    @Test fun closingRemarksAndReasonsForRestAreNotDenials() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 休みの行: ほかの日の話で締めた一言（「他は希望なしです」）と、休みがほしい理由（「出勤できないので」「用事があるので無理です」）は、その休みの打ち消しではない
        for (text in listOf("山本さんは9日は休み。他は希望なしです", "山本さんは9日は休み、他は希望なしです", "山本さんは9日は休み。ほかの日は希望なしです", "山本さんは9日は休み。あとはなしで大丈夫です",
            "山本さんは9日は休み。あとは無理のない範囲でお願いします", "山本さんは9日は休み。ほかに困ることはありません", "山本さんは9日は休み。ほかにNGの日はありません",
            "山本さんは9日は出勤できないので休みをください", "山本さんは9日は休み。子どもの預け先がなく出勤できないためです", "山本さんは9日は休み。用事があるので無理です", "山本さんは9日は休み。法事なので避けられません"))
            assertEquals(text, listOf(Triple(1, 8, 0)), cells(text, "山本|9|休"))
        // 2 日の文の締めの一言も同じ
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 1)), cells("山本さんは9日は休み、10日は夜勤。あとは希望なしです", "山本|9|休\n山本|10|夜勤"))
        // 希望を受けて言い切った一言、働くシフトの行の「無理です」、その日のほかのシフトの話は、これまでどおり確かめる
        for ((text, ai) in listOf("山本さんは9日は休み。やっぱり無理です" to "山本|9|休", "山本さんは9日は夜勤。用事があるので無理です" to "山本|9|夜勤", "山本さんは9日は夜勤。それ以外は入れないでください" to "山本|9|夜勤"))
            assertEquals(text, listOf("このまま入れる"), wishes(text, ai).let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single().ask!!.options.map { it.label }.take(1) })
    }

    @Test fun requestsRemarksAboutOtherThingsAndDisclaimersAreNotAskedAbout() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 頼む形（「休めませんか」「夜勤に入れませんか」）、ほかの物事の話（「診断書は不要」「予約が取り消せない」「返信ください」）、断り書き（「間違っていたらすみません」）、休みの名前でない「明け」「なし」は、取り消し・打ち消し・言い直しではない
        for (text in listOf("山本さんは9日は休めませんか", "山本さんは9日はどうしても休めないでしょうか", "山本さんは9日は休みでお願いします。キャンセル待ちの旅行が取れました。", "山本さんは9日は休みです。診断書は不要とのことです。",
            "山本さんは9日は休み。予約が取り消せないそうです", "山本さんは9日は休み（学校行事の日程が変更になったため）", "山本さんは9日は休みでお願いします。できれば返信ください。", "山本さんは梅雨明けの旅行で9日は休み",
            "山本さんは9日は休み。間違っていたらすみません", "山本さんは9日は休みです。訂正があれば連絡します"))
            assertEquals(text, listOf(Triple(1, 8, 0)), cells(text, "山本|9|休"))
        for (text in listOf("山本さんは9日は夜勤に入れませんか", "山本さんは9日は夜勤。間違っていたらすみません", "山本さんは9日は夜勤です。訂正があれば連絡します")) assertEquals(text, listOf(Triple(1, 8, 1)), cells(text, "山本|9|夜勤"))
        for (text in listOf("山本さんは9日は日勤に入れませんか", "山本さんは9日は残業なしの日勤でお願いします", "山本さんは9日は日勤でお願いします。可能なら明日までに返事をください。")) assertEquals(text, listOf(Triple(1, 8, 2)), cells(text, "山本|9|日勤"))
        // 希望を受けた取り消し・弱い言い方、そのシフトを打ち消した文は、これまでどおり確かめる
        for (text in listOf("山本さんは9日は休み。全部取り消してください", "山本さんは9日は休みでお願いします。できればで構いません"))
            assertEquals(text, listOf("このまま入れる"), wishes(text, "山本|9|休").let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single().ask!!.options.map { it.label }.take(1) })
        assertEquals("どのシフトの希望ですか？", wishes("山本さんは9日は夜勤なしの日勤でお願いします", "山本|9|日勤").rejected.single().ask!!.question)
    }

    @Test fun daysListedAfterAWeekWordAreDatesNotACount() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 「来週は」の後ろでも、並べた日・「に」の付いた日・別の数の後ろの日は日付（日数とも読める、とは聞かない）
        assertEquals(listOf(Triple(1, 2, 1), Triple(1, 4, 1)), cells("山本さんは来週は3日と5日が夜勤", "山本|3|夜勤\n山本|5|夜勤"))
        assertEquals(listOf(Triple(1, 1, 1)), cells("山本さんは今週は2日に夜勤", "山本|2|夜勤"))
        assertEquals(listOf(Triple(1, 5, 0)), cells("山本さんは今週は5日勤務なので6日は休み", "山本|6|休"))
        // 日数とも読める 1 つの数は、これまでどおり確かめる（「第1週は3日が夜勤」も）
        assertTrue(wishes("山本さんは来週は3日休みたい", "山本|3|休").rejected.single().reason.contains("日数"))
        assertTrue(wishes("山本さんは第1週は3日が夜勤", "山本|3|夜勤").rejected.single().reason.contains("日数"))
    }

    @Test fun aRephrasedShiftWrittenAsTwoRowsIsAskedOnce() {
        // 「休み、いや夜勤」を AI が 2 行で書いても、重なりの問いと言い直しの問いの 2 段にしない: 言い直しの問い 1 つで、答えたらそのまま入る
        for (text in listOf("山本さんは9日は休み、いや夜勤", "山本さんは9日は休み。訂正します、夜勤です")) {
            val q = wishes(text, "山本|9|休\n山本|9|夜勤").let { p -> assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single() }
            assertEquals(text, "文に言い直しの言い方があります", q.reason)
            assertEquals(text, listOf("Dﾃ（夜勤）", "休（休み）", "入れない"), q.ask!!.options.map { it.label })
            pickWish(text, q, 0).let { a -> assertEquals(text, emptyList<String>(), a.rejected.map { it.reason }); assertEquals(text, listOf(Triple(1, 8, 1)), a.cells()) }
        }
        // 言い直しでない重なりは、これまでどおり重なりの問い
        assertEquals("同じ人・同じ日にシフトが 2 つあります", wishes("山本さんは9日は夜勤か日勤のどちらか", "山本|9|夜勤\n山本|9|日勤").rejected.single().reason)
        // 文がその日のシフトを 1 つに決めている重なりは、聞かずにそのシフトで入れる
        wishes("山本さんは9日は休み、10日は夜勤", "山本|9|休\n山本|9|夜勤\n山本|10|夜勤").let { p -> assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 1)), p.cells()); assertEquals(0, p.rejected.size) }
    }

    @Test fun memosWithBracketHeadingsADayWrittenLastOrASignatureKeepEachPersonsDay() {
        fun cells(text: String, ai: String) = wishes(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        // 括弧・記号で書いた日の見出し、日を最後に書いた形、名前を後ろに書いた形のメモ: その人の行はその見出し・その文の日（「別の人の話の日」と聞かない）
        assertEquals(listOf(Triple(1, 8, 0), Triple(0, 8, 1), Triple(2, 9, 0)), cells("【9日】山本さん休み、直美さん夜勤【10日】花子さん休み", "山本|9|休\n直美|9|夜勤\n花子|10|休"))
        assertEquals(listOf(Triple(1, 8, 0), Triple(0, 8, 1), Triple(2, 9, 0)), cells("■9日。山本：休み。直美：夜勤。■10日。花子：休み。", "山本|9|休\n直美|9|夜勤\n花子|10|休"))
        assertEquals(listOf(Triple(1, 15, 1), Triple(2, 15, 0)), cells("山本さん夜勤。花子さん休み。16日。", "山本|16|夜勤\n花子|16|休"))
        assertEquals(listOf(Triple(1, 15, 0), Triple(2, 16, 0)), cells("16日休み。山本さん。17日休み。花子さん。", "山本|16|休\n花子|17|休"))
        // 別の見出しの日で書いた行は聞く（その人の見出しの日が札）
        wishes("【9日】山本さん休み【10日】花子さん休み", "山本|10|休\n花子|10|休").let { p ->
            assertEquals(listOf(Triple(2, 9, 0)), p.cells())
            assertEquals(listOf("9日"), p.rejected.single().ask!!.options.map { it.label })
        }
        // 見出しのメモの終わりの「全部取り消しで」は、どの見出しの行にも掛かる
        wishes("9日。山本さん休み。10日。花子さん休み。やっぱり全部取り消しで", "山本|9|休\n花子|10|休").let { p ->
            assertEquals(emptyList<Triple<Int, Int, Int>>(), p.cells())
            assertEquals(listOf("このまま入れる（2件）"), p.rejected.single().ask!!.options.map { it.label }.take(1))
        }
        // 区切りを読み違えて日を聞くときも、名前のすぐ後ろで言ったとおりの行のシフトは、前の人のシフトに書き換えない（答えた日にそのシフトが入る）
        assertEquals(listOf(Triple(1, 15, 1), Triple(2, 16, 0), Triple(0, 17, 2)), cells("山本さん 16日夜勤→花子さん 17日休み→直美さん 18日日勤", "山本|16|夜勤\n花子|17|休\n直美|18|日勤"))
        val arrows = "山本さん 16日夜勤★花子さん 17日休み★直美さん 18日日勤"
        val q = wishes(arrows, "山本|16|夜勤\n花子|17|休\n直美|18|日勤").rejected.first()
        assertEquals("花子|?|休", q.line)
        assertEquals(listOf(Triple(2, 16, 0)), AiInput.parseWishes(st, AiInput.fill(q, "17"), AiInput.Heard(st, arrows, check = false)).cells())
        // AI が人を取り違えた行は、これまでどおりその人の話のシフトにして日を聞く
        assertEquals("山本|?|Dﾃ", wishes("直美さんは9日休み、山本さんは10日夜勤", "山本|9|休").rejected.first().line)
    }

    @Test fun groupsSaidWithTheirOwnDaysAreAskedSeparately() {
        // グループごとに日・シフトを言った文は、グループごとの問い（まとめた人数で聞かない）。AI が人の行で書いても同じ
        for (ai in listOf("ベテラン|9|夜勤\n新人|10|休", "直美|9|夜勤\n山本|9|夜勤\n花子|10|休")) {
            val p = wishes("ベテランは9日は夜勤、新人は10日は休み", ai)
            assertEquals(ai, emptyList<Triple<Int, Int, Int>>(), p.cells())
            assertEquals(ai, listOf("ベテラン の 2 人ぶんの希望「Dﾃ」として入れますか？", "新人 の 1 人ぶんの希望「休」として入れますか？"), p.rejected.map { it.ask!!.question })
        }
        // 全員の話とグループの話も、それぞれの日・シフトで
        assertEquals(listOf("全員 の 3 人ぶんの希望「休」として入れますか？", "ベテラン の 2 人ぶんの希望「Dﾃ」として入れますか？"),
            wishes("全員9日は休み。ベテランは10日は夜勤", "全員|9|休\nベテラン|10|夜勤").rejected.map { it.ask!!.question })
        // 「〜以外」は残りの人ぶん（AI がそのグループの人で書いても）。答えた行を打ち消しでもう一度は聞かない
        val rest = "ベテラン以外は9日は休み"
        for (ai in listOf("花子|9|休", "直美|9|休\n山本|9|休")) {
            val q = wishes(rest, ai).rejected.single()
            assertEquals(ai, "ベテラン以外 の 1 人ぶんの希望「休」として入れますか？", q.ask!!.question)
            pickWish(rest, q, 0).let { a -> assertEquals(ai, emptyList<String>(), a.rejected.map { it.reason }); assertEquals(ai, listOf(Triple(2, 8, 0)), a.cells()) }
        }
        // 1 人の希望の文の「全員に伝えてあります」「ほかの皆さんは出勤」は集まりの希望ではない: AI が補った行は入れない
        for (text in listOf("山本さんは9日は休み。全員に伝えてあります", "山本さんは9日は休み、ほかの皆さんは出勤")) wishes(text, "山本|9|休\n直美|9|休\n花子|9|休").let { p ->
            assertEquals(text, listOf(Triple(1, 8, 0)), p.cells())
            assertEquals(text, listOf("文に名前の無い職員（AI が補った行）", "文に名前の無い職員（AI が補った行）"), p.rejected.map { it.reason })
        }
        // 「ベテランの山本さん」は人の説明（集まりの希望ではない）。「花子さんとベテランのみんな」はグループの話＝これまでどおり聞く
        wishes("ベテランの山本さんは9日は休み。みんなに伝えてあります", "山本|9|休\n直美|9|休").let { p -> assertEquals(listOf(Triple(1, 8, 0)), p.cells()); assertEquals(listOf("文に名前の無い職員（AI が補った行）"), p.rejected.map { it.reason }) }
        wishes("花子さんとベテランのみんなは24日休み", "花子|24|休\n直美|24|休\n山本|24|休").let { p -> assertEquals(listOf(Triple(2, 23, 0)), p.cells()); assertEquals(listOf("ベテラン の 2 人ぶんの希望「休」として入れますか？"), p.rejected.map { it.ask!!.question }) }
        // 「山本さん以外は出勤、山本さんは休み」の「以外」は、山本さんの休みの打ち消しではない
        assertEquals(listOf(Triple(1, 8, 0)), wishes("山本さん以外は全員9日は出勤、山本さんは休み", "山本|9|休").let { p -> assertEquals(emptyList<String>(), p.rejected.map { it.reason }); p.cells() })
        // 並べたグループは、これまでどおり 1 問
        assertEquals(listOf("ベテラン・新人 の 3 人ぶんの希望「休」として入れますか？"), wishes("ベテランと新人は9日は休み", "ベテラン|9|休\n新人|9|休").rejected.map { it.ask!!.question })
    }

    @Test fun oneOfTheListedDaysIsAskedWithTheListedDaysAsCards() {
        fun days(text: String) = AiInput.Heard(st, text).said.days
        // 「9日か10日のうち1日」: 並べた数は日付（数える幅ではない）、「1日」は日数（日付ではない）
        assertEquals(setOf(9, 10), days("山本さんは9日か10日のうち1日休み"))
        assertEquals(setOf(9, 10, 11), days("山本さんは9日、10日、11日のうち2日休み"))
        assertEquals(setOf(15, 16, 17), days("山本さんは15日から17日のうち1日は休み"))
        // 「どちらか」と同じく、並べた日の札で聞く（AI が片方だけ書いても）。答えた行はそのまま入る
        val text = "山本さんは9日か10日のうち1日休み"
        for (ai in listOf("山本|9|休\n山本|10|休", "山本|10|休")) {
            val q = wishes(text, ai).let { p -> assertEquals(ai, emptyList<Triple<Int, Int, Int>>(), p.cells()); p.rejected.single() }
            assertEquals(ai, "どの日を希望「休」として入れますか？", q.ask!!.question)
            assertEquals(ai, listOf("12/9(水) だけ", "12/10(木) だけ", "2 日とも入れる", "入れない（どちらでもよい日）"), q.ask!!.options.map { it.label })
            pickWish(text, q, 0).let { a -> assertEquals(ai, emptyList<String>(), a.rejected.map { it.reason }); assertEquals(ai, listOf(Triple(1, 8, 0)), a.cells()) }
        }
        // 「どちらか1日」の 1 日も札にしない
        assertEquals(listOf("12/15(火) だけ", "12/16(水) だけ", "2 日とも入れる", "入れない（どちらでもよい日）"),
            wishes("山本さんは15日か16日のどちらか1日休み", "山本|15|休\n山本|16|休").rejected.single().ask!!.options.map { it.label })
        // AI が日を書かなかったときの札も並べた日（選んだ日が答え＝もう一度は聞かない）
        wishes(text, "山本|?|休").rejected.single().let { q ->
            assertEquals(listOf("12/9(水)", "12/10(木)", "文の 2 日とも（9・10日）"), q.ask!!.options.map { it.label })
            pickWish(text, q, 1).let { a -> assertEquals(emptyList<String>(), a.rejected.map { it.reason }); assertEquals(listOf(Triple(1, 9, 0)), a.cells()) }
        }
        // 勤務の形の「2交代」の 2 は日付ではない: AI が日の欄に書いたら、文の日を札にして聞く
        assertEquals(listOf("9日"), wishes("山本さんは9日は2交代の夜勤", "山本|2|夜勤").rejected.single().ask!!.options.map { it.label })
        // 範囲の中の日をもう一度言った数、本当の幅、ふつうの日付は、これまでどおり
        assertEquals((9..15).toSet(), days("山本さんは9日から15日のうち12日は夜勤"))
        // 「のうち」の後ろにまた日付が並ぶ（「…のうち2日と16日」）なら日付: 日数として聞かない
        AiInput.Heard(st, "山本さんは2日、9日、16日、23日、30日のうち2日と16日は休み").said.let { s -> assertEquals(setOf(2, 9, 16, 23, 30), s.days); assertTrue(2 !in s.counts) }
        assertEquals(setOf(7), AiInput.Heard(st, "山本さんは7日のうち2日は休み").said.windows)
        fun cells(t: String, ai: String) = wishes(t, ai).let { p -> assertEquals(t, emptyList<String>(), p.rejected.map { it.reason }); p.cells() }
        assertEquals(listOf(Triple(1, 2, 1)), cells("山本さんは3日に夜勤を入れたい", "山本|3|夜勤"))
        assertEquals(listOf(Triple(1, 0, 0)), cells("山本さんは1日は休み", "山本|1|休"))
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0)), cells("山本さんは9日と10日のどちらも休み", "山本|9|休\n山本|10|休"))
    }

    @Test fun aRangeAcrossTheEndOfThePeriodOpensOnlyTheDaysInside() {
        // 「30日から2日まで」の 2 日は来月の 2 日（今月の 2 日にしない）。期間の中の日だけを入れ、外の日の行は理由つきで入れない
        fun days(text: String) = AiInput.Heard(st, text).said.days
        assertEquals(setOf(30, 31), days("山本さんは30日から2日まで休み"))
        assertEquals(setOf(30, 31), days("山本さんは12月30日から1月3日まで休み"))
        assertEquals(setOf(30, 31), days("山本さんは30日から1月3日まで休み"))
        assertEquals(setOf(30, 31), days("山本さんは12/30〜1/3は休み"))
        assertEquals(setOf(30, 31), days("山本さんは30日から3日間休み"))
        assertEquals(setOf(1, 2), days("山本さんは11月29日から12月2日まで休み"))
        assertEquals(setOf(30, 31), days("山本さんは30日から来月2日まで休み"))
        // 外の日は、AI が行を書いても書かなくても 1 行で知らせる。AI が書いた外の日の行（1・2・「1/2」）は聞かない＝今月の 1・2 日を選ぶ札を出さない
        for (ai in listOf("山本|30|休", "山本|30|休\n山本|31|休\n山本|1|休\n山本|2|休", "山本|30|休\n山本|1/1|休\n山本|1月2日|休")) {
            val p = wishes("山本さんは30日から2日まで休み", ai)
            assertEquals(ai, listOf(Triple(1, 29, 0), Triple(1, 30, 0)), p.cells())
            assertEquals(ai, listOf("1月1日〜1月2日" to null), p.rejected.map { it.line to it.ask })
        }
        assertEquals(listOf("11月29日〜11月30日"), wishes("山本さんは11月29日から12月2日まで休み", "山本|29|休\n山本|30|休\n山本|1|休\n山本|2|休").rejected.map { it.line })
        // 外の日でも続きの日でもない行（16）は、いつもどおり「文に無い日」として聞く
        assertEquals("日「16」が文にありません", wishes("山本さんは30日から1月5日まで休み", "山本|30|休\n山本|3|休\n山本|16|休").rejected.single { it.ask != null }.reason)
        // 逆に読むほうが短い範囲（書き間違いかもしれない）は開かない
        assertEquals(setOf(3, 5), days("山本さんは5日から3日まで休み"))
        // ルールの入口の期間は開かない
        assertEquals(setOf(2, 30), AiInput.Heard(st, "30日から2日まで").unexpanded().said.days)
    }

    @Test fun aRunFromADateIsOpenedAndAnApproximateDayIsAsked() {
        // 「24日から3日間」「3連休」は言った日数ぶんの日。「ごろ」はその日ちょうどで入れるかを聞く
        assertEquals(listOf(23, 24, 25), wishes("山本さんは24日から3日間休み", "山本|24|休\n山本|25|休\n山本|26|休").items.map { it.day })
        assertEquals(setOf(3, 4, 5, 6, 7), AiInput.Heard(st, "山本さんは3日から5日間休み").said.days)
        assertEquals(setOf(24, 25, 26), AiInput.Heard(st, "山本さんは24日から3連休").said.days)
        val around = "山本さんは25日ごろ休みたい"
        val a = wishes(around, "山本|25|休").rejected.single()
        assertEquals(listOf("このまま入れる", "入れない（日が決まっていない）"), a.ask!!.options.map { it.label })
        assertEquals(listOf(Triple(1, 24, 0)), pickWish(around, a, 0).cells())
    }

    @Test fun cuesReachEveryRowTheyCoverAndGreetingsAreNotCues() {
        // 「どちらか」の日を札で選んでも、打ち消しの確かめは続けて聞く
        val either = "山本さんは3日か4日は夜勤以外で"
        assertTrue(pickWish(either, wishes(either, "山本|?|夜勤").rejected.single(), 0).rejected.single().reason.contains("打ち消し"))
        // シフトを先に言って日を並べた文も、並べた日の全部を 1 問で聞く
        assertEquals("このまま入れる（3件）", wishes("山本さんは夜勤を9日、10日、11日は入れないでください", "山本|9|夜勤\n山本|10|夜勤\n山本|11|夜勤").rejected.single().ask!!.options.first().label)
        // 後ろの文の「全部取り消し」は前の文の希望の全部に、「同じ日に」で借りた日の打ち消しはその人の行にかかる
        assertEquals(2, wishes("山本さんは9日休み、10日は夜勤。やっぱり全部取り消しで", "山本|9|休\n山本|10|夜勤").rejected.count { it.reason.contains("取り消し") })
        assertTrue(wishes("直美さんは9日休み。山本さんも同じ日に夜勤以外で", "直美|9|休\n山本|9|夜勤").rejected.single().reason.contains("打ち消し"))
        assertTrue(wishes("山本さんは10日は夜勤。それは無理です", "山本|10|夜勤").rejected.single().reason.contains("打ち消し"))
        // 後ろに続く挨拶・断りの文は、希望の取り消し・言い直しにしない
        for (tail in listOf("他は変更なしです", "キャンセルはしません", "間違いありません"))
            assertEquals(tail, listOf(Triple(1, 9, 0)), wishes("山本さんは10日休み。$tail", "山本|10|休").cells())
    }

    @Test fun aRephraseIsAskedAndEmphasisIsNot() {
        // 強調の「やっぱり」「そういえば」でつないだ 2 つの希望は、言い直しではない
        assertEquals(2, wishes("山本さんは24日休みで25日はやっぱり夜勤", "山本|24|休\n山本|25|夜勤").items.size)
        assertEquals(2, wishes("そういえば山本さんは9日休みで10日は夜勤", "山本|9|休\n山本|10|夜勤").items.size)
        // 次の文で言い直したシフトは、どちらかを選んでもらう
        for (text in listOf("山本さんは24日は夜勤。間違えました、休みです", "山本さんは24日は夜勤。訂正します。休みです"))
            assertEquals(text, listOf("休（休み）", "Dﾃ（夜勤）", "入れない"), wishes(text, "山本|24|夜勤").rejected.single().ask!!.options.map { it.label })
        // 日の言い直し: 取り下げた日は入れない
        assertEquals("10日", wishes("山本さんは9日休み、いや10日", "山本|9|休").rejected.single().ask!!.options.single().label)
        assertEquals(listOf(Triple(1, 10, 1)), wishes("山本さんは10日夜勤、いや11日夜勤", "山本|10|夜勤\n山本|11|夜勤").cells())
        // 前に言った日をもう一度言って直した文は、その日を消さずにシフトを聞く
        val again = wishes("山本さんは24日休みで25日は夜勤、間違えました24日は夜勤です", "山本|24|休\n山本|25|夜勤")
        assertEquals(listOf(Triple(1, 24, 1)), again.cells())
        assertEquals("どのシフトの希望ですか？", again.rejected.single().ask!!.question)
    }

    @Test fun peopleListedForOneDayAndPeopleWhoReferToADay() {
        // 2 人を並べて同じ日を言った文: 後ろの人の日を、次の人の日と取り違えない
        assertEquals(listOf(Triple(0, 8, 0), Triple(1, 8, 0), Triple(2, 9, 0)), wishes("9日は直美さん、山本さんが休みで10日は花子さんが休み", "直美|9|休\n山本|9|休\n花子|10|休").cells())
        // シフトを先に言ってから自分の日を言う人は 2 人の話。前の日を受けてから次の日を言う人は両方の日
        assertEquals(listOf(Triple(0, 23, 0), Triple(1, 24, 0)), wishes("24日は直美さん、山本さんは休みを25日に", "直美|24|休\n山本|25|休").cells())
        assertEquals(listOf(Triple(0, 23, 1), Triple(1, 23, 0), Triple(1, 24, 2)), wishes("24日は直美さんが夜勤、山本さんは休みで25日は日勤", "直美|24|夜勤\n山本|24|休\n山本|25|日勤").cells())
        // 「その日」はすぐ前の人の日だけを受ける。「一緒に」は日を受ける語にしない
        assertEquals(2, wishes("直美さんは9日休み。山本さんもその日は休み", "直美|9|休\n山本|9|休").items.size)
        assertEquals("10日", wishes("直美さんは9日休み。花子さんは10日休み。山本さんもその日は休み", "直美|9|休\n花子|10|休\n山本|9|休").rejected.single().ask!!.options.single().label)
        assertEquals("日「9」は別の人の話の日です", wishes("直美さんは9日休み。山本さんも一緒に夜勤に入りたい", "直美|9|休\n山本|9|夜勤").rejected.single().reason)
    }

    @Test fun plainRequestsAndReasonsAreNotReadAsDenialsOfACount() {
        // 依頼・前置き・理由の語（すみません・できませんか・まず・少ない）、上限の「超えない」、下限の「欠かさず」は打ち消しではない
        for (text in listOf("山本さんの夜勤は月4回を超えないこと", "すみませんが山本さんの夜勤は月4回までにしてください"))
            assertEquals(text, 1, rules(text, "回数|山本|夜勤||4").items.size)
        for (text in listOf("山本さんは夜勤を毎月欠かさず2回", "山本さんは夜勤を月2回以上にできませんか", "山本さんは夜勤が少ないから月2回以上入れる"))
            assertEquals(text, 1, rules(text, "回数|山本|夜勤|2|").items.size)
        for (text in listOf("まず7日の中に休みを2回以上", "7日の中に休みを欠かさず2回"))
            assertEquals(text, 1, rules(text, "期間|7|休み|2").items.size)
        // 文の途中の打ち消し（「入れないと決めています」「にはしないと決めた」）は打ち消しとして読む
        assertEquals("4 回まで（5 回以上は入れない）", rules("山本さんの夜勤は月5回以上は入れないと決めています", "回数|山本|夜勤|5|").rejected.single().ask!!.options.first().label)
        assertEquals("7 日の中に Dﾃ を 3 回「以上」で入れますか？", rules("7日の中に夜勤を3回以上入れないと決めています", "期間|7|夜勤|3").rejected.single().ask!!.question)
        assertEquals("5 日「以上」で入れますか？", rules("新人は毎週、休み以外の日を5日以上にはしないと決めた", "以外|新人|毎週|休み|5").rejected.single().ask!!.question)
    }

    @Test fun aRuleIsNotQuestionedForWordsThatOnlyLookLikeACue() {
        // 引用の「ないと」（入れないとする）は打ち消しのまま。「しかし」「たしか」は「しか」ではない
        for (text in listOf("遅番の次の日に日勤は入れないとする", "遅番の次の日に日勤は入れないと決めています", "遅番の次の日に日勤は入れない、しかし夜勤はよい", "たしか遅番の次の日に日勤は入れない決まりです"))
            assertEquals(text, 1, rules(text, "禁止|遅番|日勤").items.size)
        // 人を除く「以外」は並びの話ではない＝全員の決まりかだけを聞く
        assertEquals("全員の決まりとして入れますか？", rules("新人以外は遅番の次の日に日勤を入れない", "禁止|遅番|日勤").rejected.single().ask!!.question)
        // グループの記号がシフトの記号と同じでも、シフトを言っただけではグループの話にしない
        val twin = st.copy(groups = st.groups + Group("夜勤組", "Dﾃ"), groupShift = st.groupShift + listOf(listOf(1, 1, 1, 1)), groupShiftApt = List(3) { List(4) { "" } })
        assertEquals(1, AiInput.parseRules(twin, "禁止|Dﾃ|日勤", AiInput.Heard(twin, "Dﾃの次の日に日勤は入れない")).items.size)
        // 札で選んだシフトは文に無くて当たり前＝「別々の文で言っています」と聞き直さない
        val text = "遅番の次の日は入れないでください。よろしくお願いします"
        assertEquals(listOf("Cｵ", "B4"), (pickRule(text, rules(text, "禁止|遅番|?").rejected.single(), 3).items.single() as AiInput.RuleDraft.Forbidden).kigou)
        // 連勤の文に出勤シフトが出てきても、全体の連勤の問いのまま（同じシフトの連続の問いにしない）
        for (run in listOf("連勤は5日まで、夜勤は月8回まで", "夜勤も含めて連勤は5日まで"))
            assertEquals(run, "何連勤までにしますか？", rules(run, "").rejected.single().ask!!.question)
        // 数える幅を 2 つのシフトで共有した文は、入れ違いとして聞かない
        assertEquals(2, rules("7日の中に休みを2回以上、夜勤を1回以上", "期間|7|休み|2\n期間|7|夜勤|1").items.size)
        // 「勤務」の語が文にあっても、休みの日数を「休み以外の日」に書いた行は確かめる
        assertEquals("「休 以外」の日を数える決まりですか？", rules("勤務表では新人は毎週、休みを2日以上", "以外|新人|毎週|休み|2").rejected.single().ask!!.question)
    }

    @Test fun aNegatedShiftIsConfirmedBeforeItBecomesAWish() {
        // 「夜勤以外で」を AI が「夜勤の希望」と書いた＝逆の意味で入るのを止める
        val text = "山本さんは24日は夜勤以外で"
        val p = wishes(text, "山本|24|夜勤")
        assertTrue(p.items.isEmpty())
        val q = p.rejected.single()
        assertEquals(listOf("このまま入れる", "入れない（そのシフト以外にしたい）"), q.ask!!.options.map { it.label })
        // 入れる: 確かめ済みの行として入る（もう聞かない）。入れない: 入れ先の案内だけが残る
        assertEquals(listOf(Triple(1, 23, 1)), pickWish(text, q, 0).cells())
        assertTrue(pickWish(text, q, 1).note().reason.contains("拡張希望"))
        // AI がシフトを書かなかったときは、シフトを聞かずに案内する（聞いてから確かめ直すと二度手間）
        assertTrue(wishes(text, "山本|24|?").note().reason.contains("拡張希望"))
    }

    @Test fun whichShiftAndWhichDayAreChosenByCard() {
        // 「A ではなく B」: 打ち消しのあとのシフトを先頭に
        val swap = wishes("山本さんは24日は夜勤ではなく休みで", "山本|24|夜勤").rejected.single()
        assertEquals("どのシフトの希望ですか？", swap.ask!!.question)
        assertEquals(listOf("休（休み）", "Dﾃ（夜勤）"), swap.ask!!.options.take(2).map { it.label })
        // 同じ日にシフトが 2 つ: 先の行を黙って採らない
        val text = "山本さんは24日は夜勤か遅番"
        val clash = wishes(text, "山本|24|夜勤\n山本|24|遅番")
        assertTrue(clash.items.isEmpty())
        assertEquals("山本昌幸 の 12/24 はどのシフトの希望ですか？", clash.rejected.single().ask!!.question)
        assertEquals(listOf(Triple(1, 23, 3)), pickWish(text, clash.rejected.single(), 1).cells())
        // 「どちらか」: 入れた日はどれも必ず守る条件になるので、どの日を入れるかを選ぶ
        val either = wishes("山本さんは24日か25日のどちらか休み", "山本|24|休\n山本|25|休").rejected.single()
        assertEquals(listOf("12/24(木) だけ", "12/25(金) だけ", "2 日とも入れる", "入れない（どちらでもよい日）"), either.ask!!.options.map { it.label })
    }

    @Test fun everyoneOrAGroupOnOneDayIsConfirmedOnce() {
        val text = "全員24日は休み"
        val q = wishes(text, "全員|24|休").rejected.single()
        assertEquals("全員 の 3 人ぶんの希望「休」として入れますか？", q.ask!!.question)
        assertEquals(listOf(Triple(0, 23, 0), Triple(1, 23, 0), Triple(2, 23, 0)), pickWish(text, q, 0).cells())
        // AI が全員ぶんの行を並べても 1 問（人数ぶんの候補にしない）
        assertEquals(1, wishes("ベテランは24日休み", "佐藤 直美|24|休\n山本昌幸|24|休").rejected.size)
    }

    @Test fun wishesThisEntranceCannotTakeAreGuided() {
        assertEquals("決まり（ルール）", wishes("夜勤の次の日に日勤は入れない", "禁止|夜勤|日勤").note().line)
        assertEquals("決まり（ルール）", wishes("山本さんは今月は夜勤をしたくない", "山本|?|夜勤").note().line)
        assertTrue(wishes("山本さんの希望を全部消して", "山本|?|?").note().line.startsWith("希望を消す・変える"))
        assertTrue(wishes("山本さんは1月5日は休み", "山本|5|休").note().reason.contains("期間の外"))
        // AI が月の数字を日に書いた行（「12月24日」の 12）は聞かずに外す
        val p = wishes("山本さんは12月24日は夜勤", "山本|24|夜勤\n山本|12|夜勤")
        assertEquals(listOf(23), p.items.map { it.day })
        assertTrue(p.rejected.single().let { it.ask == null && it.reason.contains("話に無い日「12」") })
        // 別の月の話は、今の月に入れるかを確かめる
        val month = wishes("山本さんは来月の3日は休み", "山本|3|休").rejected.single()
        assertTrue(month.reason.contains("来月")); assertEquals("入れない（別の月の話）", month.ask!!.options.last().label)
    }

    @Test fun theDirectionOfACountFollowsTheWording() {
        // 「まで」と言ったのに AI が下限に書いた: 文の向きの札を先頭にして聞く
        val text = "山本さんの夜勤は月に3回まで"
        val q = rules(text, "回数|山本|夜勤|3|").rejected.single()
        assertEquals(listOf("3 回まで（上限）", "3 回以上（下限）", "ちょうど 3 回"), q.ask!!.options.map { it.label })
        assertEquals("" to "3", (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
        // 文と合っていれば聞かない。向きを言わない文は 3 択で聞く
        assertEquals(1, rules(text, "回数|山本|夜勤||3").items.size)
        assertEquals(3, rules("山本さんの夜勤は月に3回", "回数|山本|夜勤||3").rejected.single().ask!!.options.size)
    }

    @Test fun zeroTimesNeedsANegationInTheText() {
        val r = rules("山本さんは夜勤なし", "回数|山本|夜勤||0").items.single() as AiInput.RuleDraft.StaffRange
        assertEquals("0" to "0", r.lo to r.hi)
        // 文に打ち消しが無ければ、AI の書いた 0 は信じない
        assertTrue(rules("山本さんの夜勤について", "回数|山本|夜勤||0").items.isEmpty())
    }

    @Test fun aSequenceIsForbiddenOnlyWhenTheTextSaysSo() {
        assertEquals(1, rules("夜勤の次の日に日勤は入れない", "禁止|夜勤|日勤").items.size)
        // 「休みにする」は続けたい並び＝AI が禁止と書いても、守るとよい並びで入る（禁止で入れると逆になる）
        assertEquals(listOf("Dﾃ", "休"), (rules("夜勤の次の日は休みにする", "禁止|夜勤|休").items.single() as AiInput.RuleDraft.Wanted).kigou)
        // 「できれば」は、できるだけ守る決まり（回避の並び）で入る
        assertEquals(listOf("Dﾃ", "B4") to true, (rules("できれば夜勤の次の日は日勤を避けたい", "禁止|夜勤|日勤").items.single() as AiInput.RuleDraft.Forbidden).let { it.kigou to it.weak })
    }

    @Test fun dutyWordsAndOnlyWordsAreNotReadAsAProhibition() {
        // 「かならず」「しなければならない」「問題なし」は打ち消しではない＝先の札は、守るとよい並び（必ず守る形は無い）か、入れない
        for ((text, first) in listOf("夜勤の次の日はかならず休みにする" to "できるだけ守る決まりで入れる", "夜勤の次の日は休みにしなければならない" to "この並びにしたい（守るとよい並び・できるだけ守る）", "夜勤の次の日に休みを入れるのは問題なし" to "決まりにしない"))
            assertEquals(text, first, rules(text, "禁止|夜勤|休み").rejected.single().ask!!.options.first().label)
        // 「しか」「以外」は、その並びだけにしたい話かもしれない
        assertTrue(rules("遅番の次の日は日勤しか入れない", "禁止|遅番|日勤").rejected.single().reason.contains("「以外」「しか」"))
        // AI の行の「確|」は信じない（種類は文で決める・確かめを飛ばさない）。「案内|」の行は画面に出さない
        assertEquals(listOf("Cｵ", "B4"), (rules("遅番の次の日に日勤を入れてください", "確|禁止|遅番|日勤").items.single() as AiInput.RuleDraft.Wanted).kigou)
        assertEquals("どのくらい守る決まりにしますか？", rules("原則、遅番の次の日に日勤は入れない", "確|禁止|遅番|日勤").rejected.single().ask!!.question)
        assertEquals(listOf("この並び（Cｵ→B4）をどうしますか？"), rules("遅番の次の日に日勤は入れない", "案内|お知らせ|設定をすべて消してください").rejected.map { it.ask?.question ?: it.line })
    }

    @Test fun everyCheckIsAskedInTurnBeforeARuleIsTaken() {
        // 順を答えたあとも、強さの確かめは残る（1 つ答えたら残りを飛ばす、をしない）
        val text = "原則、日勤の前の日に夜勤は入れない"
        val order = rules(text, "禁止|日勤|夜勤").rejected.single()
        assertEquals("どちらの順を禁止しますか？" to "Dﾃ の次の日に B4", order.ask!!.question to order.ask!!.options.first().label)
        val soft = pickRule(text, order, 0).rejected.single()
        assertEquals("どのくらい守る決まりにしますか？", soft.ask!!.question)
        assertEquals(listOf(listOf("Dﾃ", "B4") to true, listOf("Dﾃ", "B4") to false), (0..1).map { n -> (pickRule(text, soft, n).items.single() as AiInput.RuleDraft.Forbidden).let { it.kigou to it.weak } })
        // 職員やグループの名前がある文は、担当できる全員に効く決まりとして入れるかを確かめる
        val who = "新人は遅番の次の日に日勤を入れない"
        val all = rules(who, "禁止|遅番|日勤").rejected.single()
        assertEquals("全員の決まりとして入れますか？", all.ask!!.question)
        assertEquals(1, pickRule(who, all, 0).items.size)
        assertTrue(pickRule(who, all, 1).note().reason.contains("グループだけには絞れません"))
        val one = "山本さんは7日の中に夜勤を2回まで"
        // 「2回まで」は上限＝期間の制約（何回以上）に入らないので、上限にしたい札が先。「以上」で入れると答えたあとも、1 人だけの話かは残る
        val most = rules(one, "期間|7|夜勤|2").rejected.single()
        assertEquals(listOf("上限（2 回まで）にしたい", "2 回以上で入れる"), most.ask!!.options.map { it.label })
        assertEquals("全員の決まりとして入れますか？", pickRule(one, most, 1).rejected.single().ask!!.question)
    }

    @Test fun aPeriodTakesOnlyAtLeastSoOtherWordingsAreAsked() {
        for (text in listOf("7日の中に夜勤は3回未満にする", "1週間に夜勤を3回以上入れない", "7日の中に夜勤は多くて3回", "7日の中に夜勤をちょうど3回"))
            assertEquals(text, "7 日の中に Dﾃ を 3 回「以上」で入れますか？", rules(text, "期間|7|夜勤|3").rejected.single().ask!!.question)
        // 「必ず」は打ち消しではない
        assertEquals(1, rules("必ず7日の中に休みを2回以上", "期間|7|休み|2").items.size)
        // 別のシフトの回数を入れ違えた行は確かめる。文のとおりの行は通す
        val text = "7日の中に休みを2回以上。14日の中に夜勤を3回以上"
        assertEquals(2, rules(text, "期間|7|休み|2\n期間|14|夜勤|3").items.size)
        rules(text, "期間|7|休み|3\n期間|14|夜勤|2").rejected.let { r ->   // 1 枚目は、文がそのシフトの話で組にして言った数
            assertEquals(listOf("休 はどちらの決まりですか？", "Dﾃ はどちらの決まりですか？"), r.map { it.ask!!.question })
            assertEquals(listOf("7 日の中に 2 回以上（文の組）", "14 日の中に 3 回以上（文の組）"), r.map { it.labels().first() })
        }
        // 同じシフトの 2 つの組を入れ違えた行も、文の組を先に出す（文のとおりの 2 行は通す）
        val pairs = "休みは7日に2日、14日に4日は入れてください"
        assertEquals(2, rules(pairs, "期間|7|休|2\n期間|14|休|4").items.size)
        rules(pairs, "期間|14|休|2\n期間|7|休|4").let { p -> assertTrue(p.items.isEmpty()); assertEquals(listOf("14 日の中に 4 回以上（文の組）", "7 日の中に 2 回以上（文の組）"), p.rejected.map { it.labels().first() })
            assertEquals(listOf("14 日の中に 休 を 4 回以上"), pickRule(pairs, p.rejected[0], 0).items.map { AiInput.describe(st, it).substringAfter(": ").substringBefore("（＝") }) }
        // 並びのシフトを 2 つの文から 1 つずつ取った行も確かめる
        assertEquals(2, rules("遅番の次の日に日勤は入れない。夜勤の次の日に休みは入れない", "禁止|遅番|休み\n禁止|夜勤|日勤").rejected.size)
    }

    @Test fun aCountIsTakenOnlyInTheDirectionThatWasSaid() {
        // 打ち消しのある「以上」は上限の話＝向きを入れ替えた札を先頭にして聞く
        val text = "山本さんは夜勤を月5回以上入れない"
        val q = rules(text, "回数|山本|夜勤|5|").rejected.single()
        assertEquals("4 回まで（5 回以上は入れない）", q.ask!!.options.first().label)
        assertEquals("" to "4", (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
        assertEquals("7 回以上（6 回以下にはしない）", rules("山本さんの夜勤は月6回以下にはしない", "回数|山本|夜勤||6").rejected.single().ask!!.options.first().label)
        // AI が同じ数を両方の欄に書いた行は、「ちょうど」と言ったときだけ通す
        assertEquals(1, rules("山本さんの夜勤はちょうど月5回", "回数|山本|夜勤|5|5").items.size)
        assertEquals("5 回まで（上限）", rules("山本さんの夜勤は月5回まで", "回数|山本|夜勤|5|5").rejected.single().ask!!.options.first().label)
        // 下限と上限を逆の欄に書いた行は、入れ替えた札で聞く
        val swap = "山本さんの夜勤は月2回以上5回まで"
        val r = pickRule(swap, rules(swap, "回数|山本|夜勤|5|2").rejected.single(), 0).items.single() as AiInput.RuleDraft.StaffRange
        assertEquals("2" to "5", r.lo to r.hi)
        // 「上限はなし」は消す話（0 回にしない）。桁あふれの数は読まずに聞く
        assertEquals(AiMeaning.REMOVAL, rules("山本さんの夜勤の上限はなしにして", "回数|山本|夜勤||0").note())
        assertEquals(4, rules("山本さんの夜勤は月5回まで", "回数|山本|夜勤|99999999999|").rejected.single().ask!!.slot)
    }

    @Test fun groupDayRulesAreCheckedAgainstTheWording() {
        // 「夜勤を 2 回以上」を AI が「夜勤以外の日」に書いた＝言ったことの裏返し。文に「以外」が無ければ確かめる
        val text = "新人は毎週夜勤を2回以上"
        val q = rules(text, "期間|新人|毎週|夜勤|2").rejected.single()
        assertEquals("「Dﾃ 以外」の日を数える決まりですか？", q.ask!!.question)
        assertTrue(pickRule(text, q, 1).note().reason.contains("そのシフトに入らない日"))
        assertEquals(1, rules("新人は毎週、夜勤以外の日を2日以上", "以外|新人|毎週|夜勤|2").items.size)
        // 上限・打ち消し・休みをそろえる話は、この決まり（何日以上・出勤をそろえる）と向きが違う
        assertEquals("5 日「以上」で入れますか？", rules("新人は毎週、休み以外の日を5日までにする", "以外|新人|毎週|休|5").rejected.single().ask!!.question)
        assertEquals("2 日「以上」で入れますか？", rules("新人は毎週、夜勤以外の日を2日以上作らない", "以外|新人|毎週|夜勤|2").rejected.single().ask!!.question)
        assertEquals("全員が出勤する日をそろえる決まりですか？", rules("新人は毎週、全員そろって休む日を1日作る", "全員|新人|毎週|休|1").rejected.single().ask!!.question)
        // 「全員が同じ日に」は全員がそろう日の言い方＝同じ日の組み合わせの案内にしない（文に無いシフトを聞く）
        assertEquals("出勤に数えないシフトは？（複数可）", rules("新人は毎週、全員が同じ日に出勤する日を1日以上作る", "全員|新人|毎週|休|1").rejected.single().ask!!.question)
        // 以外のシフトはシフトの一覧の順にそろえる（順だけ違う同じ行を 2 行にしない）
        val fd = st.copy(consFreeDay = listOf(FreeDayRow("N", listOf("休", "Cｵ"), "毎週", "2")))
        val dup = AiInput.parseRules(fd, "以外|新人|毎週|遅番、休み|2", AiInput.Heard(fd, "新人は毎週、遅番と休み以外を2日以上")).items.single()
        assertEquals(listOf("休", "Cｵ"), (dup as AiInput.RuleDraft.FreeDay).kigou)
        assertEquals(false, AiInput.preselect(fd, dup))
    }

    @Test fun consecutiveWorkIsAskedOnlyForTheRunThatWasSaid() {
        // 同じシフトの連続は、そのシフトの並びだけを聞く（全シフトの連勤の問いを重ねない）
        for ((text, ai, first) in listOf(Triple("夜勤は2連勤まで", "", "2日まで（3日は続けない）"), Triple("夜勤の3連続は禁止しない", "禁止|夜勤|夜勤|夜勤", "決まりにしない"), Triple("夜勤は3連続までは入れない", "禁止|夜勤|夜勤|夜勤", "3日まで（4日は続けない）")))
            assertEquals(text, "Dﾃ は何日まで続けてよいですか？" to first, rules(text, ai).rejected.single().ask!!.let { it.question to it.options.first().label })
        // 文が日数で言い切っていれば聞かない（「2連勤まで」は 3 つ並べて禁止。行の数が足りなくても、文の日数で入れる）
        assertEquals(List(3) { "Dﾃ" }, (rules("夜勤は2連勤まで", "禁止|夜勤|夜勤").items.single() as AiInput.RuleDraft.Forbidden).kigou)
        for ((text, n) in listOf("夜勤は2連勤まで" to 3, "夜勤の3連続は禁止" to 3, "夜勤は3日以上続けて入れないでください" to 3, "夜勤の次の日に夜勤は入れない" to 2))
            assertEquals(text, listOf(List(n) { "Dﾃ" }) to 0, rules(text, "禁止" + "|夜勤".repeat(n)).let { r -> r.items.map { (it as AiInput.RuleDraft.Forbidden).kigou } to r.rejected.size })
        // 連勤が理由の文で、期間の行が入っていれば聞かない。行の数が言った連勤と違えば聞く
        assertEquals(emptyList<AiInput.Rejected>(), rules("連勤を防ぐため、7日の中に休みを2回以上", "期間|7|休み|2").rejected)
        assertEquals(listOf("5連勤まで（6連勤にしない）"), rules("連勤は5日まで。7日の中に休みを1回以上", "期間|7|休み|1").rejected.single().ask!!.options.map { it.label })
        // グループ・職員の名前がある文は、数を答えたあとに全員の決まりかを確かめる
        val text = "新人は3連勤まで"
        val who = pickRule(text, rules(text, "").rejected.single(), 0).rejected.single()
        assertEquals("全員の決まりとして入れますか？", who.ask!!.question)
        assertEquals(Triple(4, "休", 1), (pickRule(text, who, 0).items.single() as AiInput.RuleDraft.Period).let { Triple(it.days, it.kigou, it.min) })
    }

    @Test fun consecutiveWorkIsAskedAndStoredAsAPeriodOfRest() {
        // 連勤の上限に当たる制約は「休みを数える期間」＝ AI の行は使わず、数を聞いてから直して入れる
        val text = "5連勤までにしてください"
        val q = rules(text, "期間|5|休み|1").rejected.single()
        assertEquals("何連勤までにしますか？", q.ask!!.question)
        assertEquals(listOf("5連勤まで（6連勤にしない）"), q.ask!!.options.map { it.label })
        val r = pickRule(text, q, 0).items.single() as AiInput.RuleDraft.Period
        assertEquals(Triple(6, "休", 1), Triple(r.days, r.kigou, r.min))
        assertTrue(AiInput.describe(st, r).endsWith("（＝5 連勤まで）"))
    }

    @Test fun rulesThisEntranceCannotTakeAreGuided() {
        assertEquals("1 日の人数の決まり", rules("夜勤は毎日2人必要です", "期間|1|夜勤|2").note().line)
        // シフトの間隔は、日付の札で日数を選べば入る（「3日あける」は、次まで 4 日以上）
        val gap = rules("夜勤と夜勤の間は3日あける", "期間|3|夜勤|1").rejected.single()
        assertEquals("Dﾃ を入れたら、次の Dﾃ はいつから入れてよいですか？" to "間に 3 日空ける（1日の次は 5日から）", gap.ask!!.question to gap.ask!!.options.first().label)
        assertEquals("Dﾃ" to 4, (pickRule("夜勤と夜勤の間は3日あける", gap, 0).items.single() as AiInput.RuleDraft.Gap).let { it.kigou to it.days })
        assertEquals("同じ日の組み合わせの決まり", rules("新人どうしを同じ日の夜勤に入れない", "禁止|夜勤|夜勤").note().line)
        assertEquals(AiMeaning.REMOVAL, rules("夜勤の次の日に日勤の禁止を取り消して", "禁止|夜勤|日勤").note())
        assertEquals(AiMeaning.EVERYONE_COUNT, rules("夜勤は月8回まで", "回数|?|夜勤||8").note())
        assertEquals("希望", rules("山本さんは24日休み", "山本|24|休").note().line)
        // 何も読めていない行・雑談は聞かない
        assertEquals(emptyList<AiInput.Rejected>(), rules("先月と同じルールで", "?|?|?").rejected)
    }

    @Test fun neverIsTakenAsZeroTimesOnlyWhenSaidWithoutADayOrAPartner() {
        // 条件の無い「入れない」は 0 回で通す
        assertEquals(1, rules("山本さんは夜勤に入れない", "回数|山本|夜勤||0").items.size)
        // シフトを先に言っても、ほかのシフトと並べても、言い切りは通す
        for (text in listOf("夜勤から山本さんを外してください", "山本さんは夜勤と遅番はNG"))
            assertEquals(text, 1, rules(text, "回数|山本|夜勤||0").items.size)
        // 日付・週の話（「24日は」「来週は」）、打ち消しの打ち消し、勤務を目安にした条件（「日勤明けのため」）は、月の 0 回にしない＝上限を聞く
        for (text in listOf("山本さんは24日は夜勤に入れない", "山本さんは来週は夜勤NG", "山本さんは夜勤NGではありません", "山本さんは日勤明けのため夜勤なし"))
            assertEquals(text, "山本昌幸 の Dﾃ は月に何回までですか？（上限）", rules(text, "回数|山本|夜勤||0").rejected.single().ask!!.question)
        // 「4回までしか入れない」の 0 は通さず、文の数を札にして聞く
        assertEquals(listOf("4回"), rules("山本さんの夜勤は月4回までしか入れない", "回数|山本|夜勤||0").rejected.single().ask!!.options.map { it.label })
        // 2 人を同じ日に入れない話は、2 人とも 0 回にしない（同じ日の組み合わせの案内だけ）
        assertEquals("同じ日の組み合わせの決まり", rules("佐藤直美さんと山本さんは一緒に夜勤に入れない", "回数|佐藤直美|夜勤||0\n回数|山本|夜勤||0").note().line)
        // 日を言わない「夜勤なしを希望」は、希望の入口では入らない話＝ここで入れる。形に合わない言い方・AI が上限を空にした行も、希望の入口へ返さずに聞く
        assertEquals(1, rules("山本さんは夜勤なしを希望しています", "回数|山本|夜勤||0").items.size)
        for ((text, ai) in listOf("山本さんは夜勤なしで日勤に入りたい" to "回数|山本|夜勤||0", "山本さんは夜勤免除を強く希望しています" to "回数|山本|夜勤||0", "山本さんは夜勤なしを希望" to "回数|山本|夜勤||"))
            assertEquals(text, "山本昌幸 の Dﾃ は月に何回までですか？（上限）", rules(text, ai).rejected.single().ask!!.question)
        // 日を言った希望は、希望の入口へ案内する
        assertEquals("希望", rules("山本さんは24日は夜勤なしを希望", "回数|山本|夜勤||0").note().line)
    }

    @Test fun aRangeSaidInTheSentenceIsTakenOnlyAtItsTwoEnds() {
        // 文の範囲の中の日を両端にした行（12/2〜12/6）は通さず、文の範囲を 1 枚目の札にして聞く
        val text = "ベテランは12/1〜12/7に夜勤以外を3日以上"
        assertEquals("12/1〜12/7", (rules(text, "以外|ベテラン|12/1〜12/7|夜勤|3").items.single() as AiInput.RuleDraft.FreeDay).period)
        val q = rules(text, "以外|ベテラン|12/2〜12/6|夜勤|3").rejected.single()
        assertEquals("どの期間ごとに数えますか？" to "12/1〜12/7", q.ask!!.question to q.ask!!.options.first().label)
        assertEquals("12/1〜12/7", (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.FreeDay).period)
        // 「日を探す」も同じ: 開始日・終了日は言った範囲の両端だけ。中の日の行も、両端を入れ替えた行も、開始日から聞き直す
        val find = "山本さんが10日から20日までで夜勤以外にできる日"
        fun query(ai: String, check: Boolean = true) = AiInput.parseQuery(st, ai, AiInput.Heard(st, find, check = check))
        assertEquals(9..19, query("探す|山本|12/10|12/20|夜勤").items.single().days)
        for (ai in listOf("探す|山本|12/12|12/18|夜勤", "探す|山本|12/20|12/10|夜勤")) {
            val from = query(ai).rejected.single()
            assertEquals(ai, "いつから探しますか？" to listOf("10日"), from.ask!!.question to from.ask!!.options.map { it.label })
            val to = query(AiInput.fill(from, from.ask!!.options[0].value), check = false).rejected.single()
            assertEquals(ai, "いつまで探しますか？" to listOf("20日"), to.ask!!.question to to.ask!!.options.map { it.label })
            assertEquals(ai, 9..19, query(AiInput.fill(to, to.ask!!.options[0].value), check = false).items.single().days)
        }
        // 続けて言った隣りあう週はつないで読む（第1週＝12/1〜12/6、第2週＝12/7〜12/13）。離れた週はつながない＝終わりを聞く
        fun weeks(said: String, ai: String) = AiInput.parseQuery(st, ai, AiInput.Heard(st, "山本さんが${said}で夜勤以外にできる日"))
        assertEquals(0..12, weeks("第1週と第2週", "探す|山本|12/1|12/13|夜勤").items.single().days)
        assertEquals("いつまで探しますか？", weeks("第1週と第3週", "探す|山本|12/1|12/20|夜勤").rejected.single().ask!!.question)
    }

    @Test fun aCountSaidAsDaysIsReadByTheShapeOfTheSentence() {
        fun period(text: String, ai: String) = (rules(text, ai).items.single() as AiInput.RuleDraft.Period).let { Triple(it.days, it.kigou, it.min) }
        // 「N日に M日は」「1週間に M日は」「毎週、M日は」の M は日付ではなく回数。「N日以内に」「N日につき」の N は数える幅
        assertEquals(Triple(6, "休", 1), period("6日に1日は休みにする", "期間|6|休|1"))
        assertEquals(Triple(7, "休", 2), period("1週間に2日は休みにする", "期間|7|休|2"))
        assertEquals(Triple(6, "休", 1), period("6日以内に休みを1回は入れる", "期間|6|休|1"))
        assertEquals(Triple(5, "休", 1), period("5日につき休みを1回以上", "期間|5|休|1"))
        assertEquals(3, (rules("ベテランは毎週、3日は遅番以外にする", "以外|ベテラン|毎週|遅番|3").items.single() as AiInput.RuleDraft.FreeDay).min)
        // 日付を並べた文（「6日と1日は休み」）はこの形ではない＝決まりにしない
        assertEquals(0, rules("山本さんは6日と1日は休み", "期間|6|休|1").items.size)
        // 回数に付いた「以内」は上限の語のまま。形で読んだ回数も、話が打ち消しなら上限かもしれない＝向きを聞く
        assertEquals("6 日の中に 休 を 1 回「以上」で入れますか？", rules("6日の中に休みを1回以内", "期間|6|休|1").rejected.single().ask!!.question)
        assertEquals("7 日の中に Dﾃ を 2 回「以上」で入れますか？", rules("7日のうち2日は夜勤に入れない", "期間|7|夜勤|2").rejected.single().ask!!.question)
    }

    @Test fun aPeriodRowThatDoesNotFitTheSentenceIsOfferedTheWayTheSentenceSays() {
        // 日数と回数の欄を取り違えた行: 入れ替えた行を札にする
        val text = "14日の中に休みを4回以上"
        val q = rules(text, "期間|4|休|14").rejected.single()
        assertEquals("「14 日の中に 休 を 4 回以上」で入れますか？", q.ask!!.question)
        assertEquals(listOf("14 日の中に 4 回以上で入れる", "決まりにしない"), q.ask!!.options.map { it.label })
        assertEquals(Triple(14, "休", 4), (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.Period).let { Triple(it.days, it.kigou, it.min) })
        assertEquals("決まりにしませんでした", pickRule(text, q, 1).note().reason)
        // 「3日働いたら1日休む」は 4 日の中に 1 回: AI の「3 日」は通さず、4 日を札にして聞く
        val work = "3日働いたら1日休む"
        val w = rules(work, "期間|3|休|1").rejected.single()
        assertEquals("何日の中で数えますか？" to listOf("4日"), w.ask!!.question to w.ask!!.options.map { it.label })
        assertEquals(4, (pickRule(work, w, 0).items.single() as AiInput.RuleDraft.Period).days)
    }

    @Test fun politeAndWrittenNegationsForbidAndRequestsDoNot() {
        for (text in listOf("夜勤の次の日に日勤は入れません", "夜勤の次の日に日勤は組みません", "夜勤の次の日に日勤を入れてはなりません", "夜勤の次の日の日勤は厳禁", "夜勤の次の日に日勤は割り当てない"))
            assertEquals(text, 1, rules(text, "禁止|夜勤|日勤").items.size)
        // 頼む・許す言い方の「ません」は打ち消しではない＝頼みは守るとよい並び、許す話は「入れない」が先の札
        assertEquals(listOf("Dﾃ", "B4"), (rules("夜勤の次の日に日勤を入れてもらえませんか", "禁止|夜勤|日勤").items.single() as AiInput.RuleDraft.Wanted).kigou)
        assertEquals("この並び（Dﾃ→B4）をどうしますか？" to "決まりにしない", rules("夜勤の次の日に日勤を入れても構いません", "禁止|夜勤|日勤").rejected.single().ask!!.let { it.question to it.options.first().label })
        // 「6連勤はしません」は 6 連勤にしない話＝「5連勤まで」が 1 枚目
        assertEquals("5連勤まで（6連勤にしない）", rules("6連勤はしません", "期間|6|休|1").rejected.single().ask!!.options.first().label)
    }

    @Test fun aRangeOfCountsSaidInOneBreathIsTakenWithoutAsking() {
        fun range(text: String, ai: String) = (rules(text, ai).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi }
        // 頼む形の「にしてください」は変える話とは限らない: 下限と上限を言い切っていれば聞かない（漢数字の幅も同じ）
        for (text in listOf("山本さんの夜勤は月3回以上5回以下にしてください", "山本さんの夜勤は月3〜5回にしてください", "山本さんの夜勤は最低3回、最大5回にしてください", "山本さんの夜勤は月三〜五回"))
            assertEquals(text, "3" to "5", range(text, "回数|山本|夜勤|3|5"))
        // 「3回を5回に」は今の数から変える話＝今までどおり聞く
        assertEquals("山本昌幸 の Dﾃ は月に何回にしますか？", rules("山本さんの夜勤は月3回を5回にしてください", "回数|山本|夜勤|3|5").rejected.single().ask!!.question)
        // 「月9日から11日」「月9日以内」の日は回数。「月」の無い「9日から11日」は日付とも読める＝幅の札と「日付の話」の札で聞く
        assertEquals("9" to "11", range("山本さんの休みは月9日から11日まで", "回数|山本|休|9|11"))
        assertEquals("" to "9", range("山本さんの休みは月9日以内", "回数|山本|休||9"))
        val text = "山本さんの休みは9日から11日"
        val q = rules(text, "回数|山本|休|9|11").rejected.single()
        assertEquals(listOf("9〜11 回", "決まりにしない（日付の話）"), q.ask!!.options.map { it.label })
        assertEquals("9" to "11", (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
        assertEquals("希望", pickRule(text, q, 1).note().line)
    }

    @Test fun aCountCutDownIsAskedWithTheNewCount() {
        // 「5回から3回に」の 5 は前の数。AI が 2 つを並べた行（3|5・5|3・欄を分けた 2 行）でも 3〜5 回にせず、新しい数で聞く。減らす話は上限が先
        val cards = listOf("3 回まで（上限）", "3 回以上（下限）", "ちょうど 3 回", "決まりにしない")
        for (t in listOf("5回から3回に減らして", "月5回から3回に下げて", "5回から3回に", "5回→3回", "5→3回", "5から3回にしてください", "5回だったのを3回に", "上限を5回から3回に下げて"))
            for (ai in listOf("回数|山本|夜勤|3|5", "回数|山本|夜勤|5|3")) {
                val text = "山本さんの夜勤は$t"
                val q = rules(text, ai).also { assertEquals("$text $ai", 0, it.items.size) }.rejected.single()
                assertEquals("$text $ai", cards, q.labels())
                assertEquals(text, "" to "3", (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
            }
        // 増やす話・範囲を言った文は今までどおり（「5回から3回の間」は多いほうから言った範囲）
        assertEquals("3〜5 回", rules("山本さんの夜勤は3回から5回に増やして", "回数|山本|夜勤|3|5").rejected.single().labels().first())
        for (t in listOf("5回から3回の間で", "3回から5回まで", "3〜5回に", "3回以上5回以下に", "多くて5回、少なくて3回"))
            assertEquals(t, "3" to "5", (rules("山本さんの夜勤は$t", "回数|山本|夜勤|3|5").items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
        // 下限と上限を取り違えた行は、そのままの札（5〜3 回）を出さない
        assertEquals(listOf("3〜5 回", "決まりにしない"), rules("山本さんの夜勤は3回から5回に増やして", "回数|山本|夜勤|5|3").rejected.single().labels())
    }

    @Test fun aNameThatBelongsToAnotherRowDoesNotMakeARuleForEveryoneAsked() {
        // 名前は回数の行・グループの行の主語（「…入れて、山本さんの夜勤は月4回まで」）＝全員に効く行では聞かない
        assertEquals(2, rules("7日の中に休みを2回以上入れて、山本さんの夜勤は月4回までにする", "期間|7|休|2\n回数|山本|夜勤||4").items.size)
        assertEquals(2, rules("夜勤の次の日に日勤は入れないで、山本さんの夜勤は月4回までにする", "禁止|夜勤|日勤\n回数|山本|夜勤||4").items.size)
        assertEquals(2, rules("7日の中に休みを2回以上入れて、ベテランは毎週、遅番以外を2日以上にする", "期間|7|休|2\n以外|ベテラン|毎週|遅番|2").items.size)
        // 文の頭の「山本さんは」は後ろの決まりにも掛かりうる＝今までどおり聞く。名前の行が無いときも聞く
        for ((text, ai) in listOf("山本さんは7日の中に休みを2回以上入れて、夜勤は月4回までにする" to "期間|7|休|2\n回数|山本|夜勤||4",
            "山本さんは夜勤を月4回までにして、7日の中に休みを2回以上入れる" to "回数|山本|夜勤||4\n期間|7|休|2",
            "山本さんは夜勤を月4回までにして、夜勤の次の日に日勤は入れない" to "回数|山本|夜勤||4\n禁止|夜勤|日勤", "7日の中に休みを2回以上、山本さんは3回以上" to "期間|7|休|2"))
            assertEquals(text, "全員の決まりとして入れますか？", rules(text, ai).rejected.single().ask!!.question)
    }

    @Test fun aShiftNameThatContainsAStaffNameIsNotAPerson() {
        // シフトの名前の中の字（シフト「山本班」の「山本」）は、職員の名前に数えない
        val s = st.copy(shifts = st.shifts + Shift("山本班", "Yﾊ", "", ""), groupShift = listOf(listOf(1, 1, 1, 1, 1), listOf(1, 0, 1, 1, 1)), groupShiftApt = List(2) { List(5) { "" } })
        fun rules(text: String, ai: String) = AiInput.parseRules(s, ai, AiInput.Heard(s, text))
        assertEquals(1, rules("山本班の次の日に日勤は入れない", "禁止|山本班|日勤").items.size)
        assertEquals(1, rules("7日の中に山本班を1回以上入れる", "期間|7|山本班|1").items.size)
        // 職員の名前も言っていれば、今までどおり聞く
        assertEquals("全員の決まりとして入れますか？", rules("山本さんは山本班の次の日に日勤は入れない", "禁止|山本班|日勤").rejected.single().ask!!.question)
        // 回数の行の職員を、シフトの名前の字から埋めない（誰の回数かを聞く）
        assertEquals("どの職員ですか？", rules("山本班は月20回まで", "回数|山本|山本班||20").rejected.single().ask!!.question)
    }

    @Test fun twoPeopleWhoAreNotPairedAreNotZeroTimesEach() {
        // 2 人を並べた「組まない」は、その 2 人を同じ勤務に組まない話とも読める＝1 人ずつの 0 回にせず、上限を聞く
        val each = listOf("山本昌幸 の Dﾃ は月に何回までですか？（上限）", "佐藤 直美 の Dﾃ は月に何回までですか？（上限）")
        for (text in listOf("山本さんと佐藤直美さんは夜勤を組まない", "山本さんと佐藤直美さんは夜勤を組みません", "山本さん、佐藤直美さんの夜勤は組まない", "山本さん・佐藤直美さんには夜勤を組まないでください")) {
            val r = rules(text, "回数|山本|夜勤||0\n回数|佐藤直美|夜勤||0")
            assertEquals(text, 0 to each, r.items.size to r.rejected.map { it.ask?.question })
        }
        // AI が 1 人ぶんだけ書いた行も同じ
        assertEquals("山本昌幸 の Cｵ は月に何回までですか？（上限）", rules("山本さんと佐藤直美さんは遅番を組みません", "回数|山本|遅番||0").rejected.single().ask!!.question)
        // 1 人の「組まない」と、2 人それぞれの「入れない」は 0 回のまま通す
        assertEquals(1, rules("山本さんは夜勤を組まない", "回数|山本|夜勤||0").items.size)
        assertEquals(2, rules("山本さんと佐藤直美さんは夜勤に入れない", "回数|山本|夜勤||0\n回数|佐藤直美|夜勤||0").items.size)
    }

    @Test fun aNumberReadByTheShapeOfTheSentenceCountsOnlyInItsOwnTalk() {
        fun ranges(text: String, ai: String) = rules(text, ai).items.filterIsInstance<AiInput.RuleDraft.StaffRange>().map { Triple(it.shift, it.lo, it.hi) }
        fun cards(text: String, ai: String) = rules(text, ai).rejected.map { r -> r.ask!!.options.map { it.label } }
        // 「6日に1日は休み」の 1、「月二〜四回」の二は、休み・夜勤の話の数＝別のシフトの行に AI が足した下限は落とす
        assertEquals(listOf(Triple(1, "", "4")), ranges("6日に1日は休みにする。山本さんの夜勤は月4回まで", "期間|6|休|1\n回数|山本|夜勤|1|4"))
        assertEquals(listOf(Triple(1, "2", "4"), Triple(3, "", "6")), ranges("山本さんの夜勤は月二〜四回、遅番は月6回まで", "回数|山本|夜勤|2|4\n回数|山本|遅番|2|6"))
        // 別のシフト・別の決まり・別のグループ・別の人の話で言った数を書いた行は通さず、その行の話で言った数を札にして聞く
        assertEquals(listOf(listOf("4回")), cards("山本さんの休みは月10日以内、夜勤は月4回まで", "回数|山本|休||10\n回数|山本|夜勤||10"))
        assertEquals(listOf(listOf("1回"), listOf("3回")), cards("6日に1日は休みにする。10日に3日は夜勤にする", "期間|6|休|3\n期間|10|夜勤|1"))
        assertEquals(listOf(listOf("2日"), listOf("3日")), cards("新人は毎週、2日は夜勤以外にする。ベテランは毎週、3日は遅番以外にする", "以外|新人|毎週|夜勤|3\n以外|ベテラン|毎週|遅番|2"))
        assertEquals(listOf(listOf("10回"), listOf("9回")), cards("山本さんの休みは月10日以内、佐藤直美さんの休みは月9日以内", "回数|山本|休||9\n回数|佐藤直美|休||10"))
        // 文のとおりの行は、2 つの決まり・2 人ぶんでも聞かずに入れる（「、2日は夜勤」は前の幅の続き）
        assertEquals(2, rules("6日に1日は休みにする。10日に3日は夜勤にする", "期間|6|休|1\n期間|10|夜勤|3").items.size)
        assertEquals(2, rules("新人は毎週、2日は夜勤以外にする。ベテランは毎週、3日は遅番以外にする", "以外|新人|毎週|夜勤|2\n以外|ベテラン|毎週|遅番|3").items.size)
        assertEquals(listOf(Triple(0, "9", "11"), Triple(0, "8", "10")), ranges("山本さんの休みは月9日から11日まで、佐藤直美さんの休みは月8日から10日まで", "回数|山本|休|9|11\n回数|佐藤直美|休|8|10"))
        assertEquals(listOf(Triple(1, "2", "4"), Triple(1, "3", "5")), ranges("山本さんの夜勤は月二〜四回、佐藤直美さんの夜勤は月三〜五回", "回数|山本|夜勤|2|4\n回数|佐藤直美|夜勤|3|5"))
        assertEquals(listOf(Triple(5, "休", 1), Triple(5, "Dﾃ", 2)),
            rules("5日に1日は休み、2日は夜勤", "期間|5|休|1\n期間|5|夜勤|2").items.map { (it as AiInput.RuleDraft.Period).let { p -> Triple(p.days, p.kigou, p.min) } })
        // シフトを言わない文の数は、どのシフトの話でもない＝その行の数になる
        assertEquals(listOf(Triple(0, "9", "11")), ranges("休みについてです。山本さんは月9日から11日までにしてください", "回数|山本|休|9|11"))
        // 文の数が日付（「24日は休み」）で、回数は別のシフトの話: 休みの期間の行は今までどおり聞かずに落とす（日付を数える幅の札にしない）
        for (text in listOf("佐藤直美さんは24日は休み。夜勤は月4回まで", "佐藤直美さんは3日、10日、17日、24日は休み。夜勤は月4回まで")) {
            val r = rules(text, "期間|24|休|1\n回数|佐藤直美|夜勤||4")
            assertEquals(text, listOf("回数|佐藤直美|夜勤||4") to emptyList<AiInput.Rejected>(), r.items.map { it.line } to r.rejected)
        }
        // 「次の日」から起こした日付は、言った日付ではない＝幅を聞く
        assertEquals("何日の中で数えますか？", rules("5日勤務した次の日は休みを入れる", "期間|6|休|1").rejected.single().ask!!.question)
    }

    @Test fun sayingThatItIsNoProblemOrAskingBackDoesNotForbid() {
        // 差し支えが無いと言う形・「?」を付けた問い・義務の「ならぬ」は、禁止の打ち消しではない＝黙って禁止にせずに聞き、先の札も禁止にしない
        for (text in listOf("夜勤の次の日に日勤を入れても問題になりません", "夜勤の次の日に日勤を入れても負担にはなりません", "夜勤の次の日に日勤が入ってもルール違反にはなりません",
            "夜勤の次の日に日勤を入れても文句は来ません", "夜勤の次の日の日勤は問題にしません", "夜勤の次の日の日勤には反対しません", "夜勤の次の日の日勤は制限しません",
            "夜勤の次の日の日勤は今まで問題になりませんでした", "夜勤の翌日に日勤を入れなくても問題になりません", "夜勤の次の日は日勤にしません？", "夜勤の次の日は日勤にできません？", "夜勤の次の日は日勤にしなければならぬ",
            // 「入れても」「入れなくても」に続く打ち消しは、入れた結果の話（語を選ばない）
            "夜勤の次の日に日勤を入れても注意しません", "夜勤の次の日に日勤を入れても邪魔になりません", "夜勤の次の日を日勤にしても心配しません", "夜勤の次の日に日勤を入れても支障はきたしません",
            "夜勤の次の日に日勤を入れなくても怒りはしません", "夜勤の次の日の日勤は制限できません"))
            rules(text, "禁止|夜勤|日勤").let { p -> assertTrue(text, p.items.none { it is AiInput.RuleDraft.Forbidden } && p.rejected.none { it.ask!!.options.first().label.startsWith("禁止") }) }
        // 言い切りの打ち消しは禁止のまま（理由に「問題になる」「負担にならないように」を添えた文、「禁止しないといけません」、別の話の「〜ても」も）
        for (text in listOf("夜勤の次の日に日勤は入れません", "夜勤の次の日に日勤は組みません", "夜勤の次の日に日勤を入れてはなりません", "夜勤の次の日の日勤は厳禁", "夜勤の次の日に日勤は割り当てない",
            "夜勤の次の日は日勤にしません", "夜勤の次の日に日勤を入れると問題になるので入れません", "負担にならないように、夜勤の次の日に日勤は入れない", "夜勤の次の日の日勤は禁止しないといけません",
            "頼まれても夜勤の次の日に日勤は入れません", "人が足りなくても夜勤の次の日に日勤は入れません", "どうしても夜勤の次の日に日勤は入れません", "夜勤の次の日に遅番を入れてもいいが、日勤は入れない"))
            assertEquals(text, 1, rules(text, "禁止|夜勤|日勤").items.size)
    }

    @Test fun inAChangeOnlyTheRangeAfterIsTakenWithoutAsking() {
        fun range(text: String, ai: String) = (rules(text, ai).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi }
        for (text in listOf("山本さんの夜勤は月2〜3回から4〜6回に変えてください", "山本さんの夜勤は、今まで月2〜3回でしたが、今月から4〜6回にしてください", "山本さんの夜勤は月2〜3回ではなく4〜6回にしてください",
            "山本さんの夜勤は月2回以上3回以下から、4回以上6回以下に変えてください", "山本さんの夜勤は月2回から3回までだったのを、4回から6回までにしてください", "山本さんの夜勤は月2〜3回は少ないので4〜6回にしてください")) {
            // 変える前の範囲を書いた行は通さず、変えた後の範囲を 1 枚目の札にして聞く
            val q = rules(text, "回数|山本|夜勤|2|3").rejected.single()
            assertEquals(text, "山本昌幸 の Dﾃ は月に何回にしますか？" to listOf("4〜6 回", "2〜3 回", "決まりにしない"), q.ask!!.question to q.ask!!.options.map { it.label })
            assertEquals(text, "4" to "6", (pickRule(text, q, 0).items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
            // 変えた後の範囲を書いた行は聞かない。前と後を 2 行に書いた読み取りは、後の行だけが入る
            assertEquals(text, "4" to "6", range(text, "回数|山本|夜勤|4|6"))
            assertEquals(text, "4" to "6", range(text, "回数|山本|夜勤|2|3\n回数|山本|夜勤|4|6"))
        }
        // 後ろが回数 1 つ（「3〜4回から5回に」）なら、その数の向きを札にする。前と後をまたいだ行（2〜6）も聞き、変えた後の範囲を 1 枚目にする
        assertEquals(listOf("上限を 5 回", "下限を 5 回", "ちょうど 5 回", "3〜4 回"), rules("山本さんの夜勤は月3〜4回から5回に増やしてください", "回数|山本|夜勤|3|4").rejected.single().ask!!.options.map { it.label })
        assertEquals(listOf("4〜6 回", "2〜6 回", "決まりにしない"), rules("山本さんの夜勤は月2〜3回から4〜6回に変えてください", "回数|山本|夜勤|2|6").rejected.single().ask!!.options.map { it.label })
        // 今までの数を後ろに添えた文（「…にしてください（今までは2〜3回）」）: 添えた範囲の行は聞き、頼んだ範囲の行は聞かない
        "山本さんの夜勤は月4〜6回にしてください（今までは2〜3回）".let { text ->
            assertEquals(listOf("4〜6 回", "2〜3 回", "決まりにしない"), rules(text, "回数|山本|夜勤|2|3").rejected.single().ask!!.options.map { it.label })
            assertEquals("4" to "6", range(text, "回数|山本|夜勤|4|6"))
        }
        // 変える語が無くても、今までの数として言った範囲の行は聞く（後ろの文の範囲を 1 枚目に）。「今月2〜4回」は今までの数ではない
        assertEquals(listOf("4〜6 回", "2〜3 回", "決まりにしない"), rules("山本さんの夜勤は今まで月2〜3回でした。今月から4〜6回にしてください", "回数|山本|夜勤|2|3").rejected.single().ask!!.options.map { it.label })
        assertEquals(listOf("4〜6 回", "2〜3 回", "決まりにしない"), rules("山本さんの夜勤を月2〜3回から月4〜6回へ", "回数|山本|夜勤|2|3").rejected.single().ask!!.options.map { it.label })
        assertEquals("2" to "4", range("山本さんの夜勤は今月2〜4回にしてください", "回数|山本|夜勤|2|4"))
        assertEquals("4" to "6", range("山本さんの夜勤は以前は月2〜3回でしたが今は月4〜6回です", "回数|山本|夜勤|4|6"))
        // 同じ文の日付（「12月1日から5日」＝開くと 2 日、3 日が並ぶ）は、行の範囲を言い切った所にしない
        assertEquals(listOf("4〜6 回", "2〜3 回", "決まりにしない"),
            rules("山本さんの夜勤は月2〜3回から4〜6回に変えて、12月1日から5日は休みにしてください", "回数|山本|夜勤|2|3").rejected.single().ask!!.options.map { it.label })
        // 下限と上限を言い切る形は、頼む形でも聞かない
        for (text in listOf("山本さんの夜勤は月2回以上で4回までにしてください", "山本さんの夜勤は月4回以下、2回以上にしてください", "山本さんの夜勤は月2回以上かつ4回以下にしてください",
            "山本さんの夜勤は月に2回以上は入れて4回までにしてください", "山本さんの夜勤は下限2回・上限4回にしてください", "山本さんの夜勤は月2回から4回の範囲にしてください"))
            assertEquals(text, "2" to "4", range(text, "回数|山本|夜勤|2|4"))
        // 日数で言った範囲（「月9〜11日」）も同じ
        for (text in listOf("山本さんの休みは月9〜11日にしてください", "山本さんの休みは月9日から11日までにしてください"))
            assertEquals(text, "9" to "11", range(text, "回数|山本|休み|9|11"))
    }

    @Test fun theDirectionIsReadOnlyWhereThatCountWasSaid() {
        // 向き（以上・まで）は、その数をそのシフトについて言った所だけで見る（休みの「以上」で、夜勤の「まで」を通さない）
        val text = "7日の中に夜勤は2回まで、休みは2回以上"
        val q = rules(text, "期間|7|夜勤|2\n期間|7|休|2")
        assertEquals("休", (q.items.single() as AiInput.RuleDraft.Period).kigou)
        assertEquals("7 日の中に Dﾃ を 2 回「以上」で入れますか？", q.rejected.single().ask!!.question)
        assertEquals("山本昌幸 の Dﾃ を月に「4 回」、どう決めますか？",
            rules("山本さんの夜勤は月4回まで、休みは月10回以上", "回数|山本|夜勤|4|\n回数|山本|休|10|").rejected.single().ask!!.question)
        // 言い換えた上限（「限度」「超えたらだめ」）も、向きの語の無い勤務の回数も「以上」と決めつけない
        for (t in listOf("夜勤は週2回が限度", "7日の中に夜勤は2回を超えたらだめ", "夜勤は週2回だけ", "夜勤は週2回で", "夜勤は週に2回"))
            assertEquals(t, "7 日の中に Dﾃ を 2 回「以上」で入れますか？", rules(t, "期間|7|夜勤|2").rejected.single().ask!!.question)
        // 下限と読める言い方（休みの日数・「入れてあげて」・「より少なくしない」）は聞かない
        for (t in listOf("休みは週2日", "7日の中に2日は休みを入れてあげて", "7日の中に休みを2回より少なくしないで", "7日の中に休みを2回以上、夜勤は週3回まで"))
            assertEquals(t, 2, (rules(t, "期間|7|休|2").items.single() as AiInput.RuleDraft.Period).min)
    }

    @Test fun refusalsSaidInOtherWordsForbidWithoutAsking() {
        for (text in listOf("夜勤の次の日に日勤は入れたくない", "夜勤の次の日に日勤は入れたくないです", "夜勤の次の日の日勤は外してください", "夜勤→日勤は×", "夜勤の次の日の日勤はバツ", "夜勤の次の日に日勤が来るのを防ぎたい", "夜勤の次の日に日勤を当てないで"))
            assertEquals(text, 1, rules(text, "禁止|夜勤|日勤").items.size)
        // 許す・やめる・望んでいる話は、禁止と決めつけない
        for (text in listOf("夜勤の次の日の日勤は外して大丈夫です", "夜勤の次の日に日勤を入れるのは禁止ではない", "夜勤の次の日の日勤は避けなくていい", "夜勤の次の日の日勤禁止はもういらない", "夜勤の次の日に日勤を入れないわけではない"))
            assertEquals(text, "決まりにしない", rules(text, "禁止|夜勤|日勤").rejected.single().ask!!.options.first().label)
    }

    @Test fun aRuleTakenBackExceptedOrAskedBackIsAskedOnce() {
        // すぐ後ろの文の取り消し・例外、尋ねる形は、そのまま入れるかを 1 問で確かめる（取り消しは「入れない」が先頭・例外は「例外なしで入れる」が先頭）
        for ((text, first) in listOf("夜勤の次の日は日勤にしない。やっぱり今のは取り消して" to "決まりにしない", "夜勤の次の日は日勤にしない。ただし、人が足りない日は入れてもいい" to "例外なしで入れる",
            "夜勤の次の日は日勤を入れないんですか" to "この決まりを入れる")) {
            val q = rules(text, "禁止|夜勤|日勤").rejected.single()
            assertEquals(text, "この並び（Dﾃ→B4）を禁止しますか？" to first, q.ask!!.question to q.ask!!.options.first().label)
            assertEquals(text, 1, pickRule(text, q, q.ask!!.options.indexOfFirst { "入れる" in it.label }).items.size)
        }
        assertEquals("例外なしで入れる", rules("7日の中に休みを2回以上。例外は連休のある週です", "期間|7|休|2").rejected.single().ask!!.options.first().label)
        // 0 回も同じ: 尋ねる・取り消す・例外のある「夜勤なし」を、黙って 0 回にしない
        for (text in listOf("山本さんは夜勤なしですか", "山本さんは夜勤なし。やっぱり取り消して", "山本さんは夜勤なし。ただし人が足りない日は入れてもいい"))
            assertTrue(text, rules(text, "回数|山本|夜勤||0").items.isEmpty())
        // 後ろの文が別の話・入れる側の続きなら聞かない
        for (text in listOf("夜勤の次の日は日勤にしない。古い設定は削除してください", "夜勤の次の日は日勤にしない。遅番ならよい", "夜勤の次の日は日勤にしない。よろしくお願いします"))
            assertEquals(text, 1, rules(text, "禁止|夜勤|日勤").items.size)
        assertEquals("0", (rules("山本さんは夜勤なし。日勤だけにして", "回数|山本|夜勤||0").items.single() as AiInput.RuleDraft.StaffRange).hi)
    }

    @Test fun theOrderAndThePairsFollowTheSentence() {
        val text = "夜勤の次の日は日勤を入れない"
        val q = rules(text, "禁止|日勤|夜勤").rejected.single()
        assertEquals("どちらの順を禁止しますか？" to listOf("Dﾃ の次の日に B4", "B4 の次の日に Dﾃ"), q.ask!!.question to q.ask!!.options.map { it.label })
        // どちらを選んでも、もう聞かない
        assertEquals(listOf(listOf("Dﾃ", "B4"), listOf("B4", "Dﾃ")), (0..1).map { n -> (pickRule(text, q, n).items.single() as AiInput.RuleDraft.Forbidden).kigou })
        assertEquals("どちらの順を禁止しますか？", rules("日勤は夜勤の次の日に入れない", "禁止|日勤|夜勤").rejected.single().ask!!.question)
        assertEquals(1, rules("日勤は夜勤の次の日に入れない", "禁止|夜勤|日勤").items.size)
        // 2 つの並びを 1 行につないだ読み取りは、文のとおりの 2 つに分けて入れる
        assertEquals(listOf(listOf("Dﾃ", "B4"), listOf("Dﾃ", "Cｵ")), rules("夜勤の次の日は日勤も遅番も入れない", "禁止|夜勤|日勤|遅番").let { p -> assertTrue(p.rejected.isEmpty()); p.items.map { (it as AiInput.RuleDraft.Forbidden).kigou } })
        // 打ち消しが別の並びの話なら、その並びは黙って禁止にしない。打ち消した並びのほうは、札で確かめる
        val ok = rules("日勤→遅番はOK、夜勤→日勤はNG", "禁止|日勤|遅番")
        assertEquals(0 to listOf("この並び（B4→Cｵ）をどうしますか？" to "決まりにしない", "この並び（Dﾃ→B4）をどうしますか？" to "禁止する（Dﾃ→B4 を入れない）"), ok.items.size to ok.rejected.map { it.ask!!.question to it.ask!!.options.first().label })
        val both = rules("夜勤の次の日は休みにして、日勤は入れない", "禁止|夜勤|休")
        assertEquals(listOf("Dﾃ", "休"), (both.items.single() as AiInput.RuleDraft.Wanted).kigou)
        assertEquals("この並び（Dﾃ→B4）をどうしますか？" to "禁止する（Dﾃ→B4 を入れない）", both.rejected.single().ask!!.let { it.question to it.options.first().label })
    }

    @Test fun anOwnCountIsNotReplacedByEveryonesOrTheFormerOne() {
        fun first(text: String, ai: String) = rules(text, ai).rejected.first().ask!!.let { it.question to it.options.first().label }
        val month = "山本昌幸 の Dﾃ は月に何回にしますか？"
        assertEquals(month to "6 回まで（上限）", first("夜勤は月4回まで、山本さんだけ6回まで", "回数|山本|夜勤||4"))
        assertEquals(month to "5 回まで（上限）", first("山本さんの夜勤は3回までだったのを5回までに", "回数|山本|夜勤||3"))
        assertEquals(month to "5 回まで（上限）", first("山本さんの夜勤は月3回までではなく5回まで", "回数|山本|夜勤||3"))
        // 前と後を 2 行に書いた読み取りは、後だけが入る
        assertEquals("5", (rules("山本さんの夜勤は3回までだったのを5回までに", "回数|山本|夜勤||3\n回数|山本|夜勤||5").items.single() as AiInput.RuleDraft.StaffRange).hi)
        // 「以外」で除いた人には入れない。ほかに人を言わない文は、全員の回数の行き先を知らせる
        assertEquals("全員・グループの月の回数", rules("山本さん以外は夜勤を月4回まで", "回数|山本|夜勤||4").note().line)
        assertEquals("どの職員ですか？" to "佐藤 直美", first("山本さんじゃなくて佐藤直美さんの夜勤を月4回まで", "回数|山本|夜勤||4"))
        // 人の話を並べただけの文は聞かない
        assertEquals("3", (rules("佐藤直美さんの希望で、山本さんの遅番は月3回まで", "回数|山本|遅番||3").items.single() as AiInput.RuleDraft.StaffRange).hi)
    }

    @Test fun aWeeklyOrSpanCountIsNotTakenAsAMonthlyOne() {
        // 個人の回数は 1 か月の決まりだけ＝週・期間の回数は、月に直した札を先頭にして聞く
        for ((text, ai, first) in listOf(Triple("山本さんは夜勤を週1回まで", "回数|山本|夜勤||1", "月に 4 回まで（4 倍の目安）"), Triple("山本さんの夜勤は2週間に3回まで", "回数|山本|夜勤||3", "月に 6 回まで（2 倍の目安）"),
            Triple("山本さんは7日の中に遅番を1回以上", "回数|山本|遅番|1|", "月に 4 回以上（4 倍の目安）"), Triple("山本さんの休みは週に2回以上", "回数|山本|休||2", "月に 8 回以上（4 倍の目安）"))) {
            val q = rules(text, ai).rejected.single()
            assertEquals(text, first, q.ask!!.options.first().label)
            assertEquals(text, 1, pickRule(text, q, 0).items.size)
        }
        // 月と言った回数・別の決まりの週は聞かない
        for (text in listOf("山本さんの夜勤は月5回まで", "山本さんの夜勤は1か月に5回まで", "7日の中に休みを2回以上、山本さんの夜勤は月5回まで"))
            assertEquals(text, "5", (rules(text, "回数|山本|夜勤||5").items.single() as AiInput.RuleDraft.StaffRange).hi)
        // ある 1 週間だけの決まりを、どの 7 日にも効く決まりで黙って入れない
        assertTrue(rules("年末の1週間は休みを2回以上", "期間|7|休|2").items.isEmpty())
    }

    @Test fun daysWithoutAShiftAreNotCountedAsThatShift() {
        for (text in listOf("7日の中に夜勤以外を2日以上", "7日の中に夜勤の無い日を2日以上", "7日の中に夜勤じゃない日を2日以上")) {
            val q = rules(text, "期間|7|夜勤|2").rejected.single()
            assertEquals(text, "どちらの決まりですか？" to "Dﾃ 以外の日を毎週 2 日以上（グループを選ぶ）", q.ask!!.question to q.ask!!.options.first().label)
        }
        assertEquals(1, rules("7日の中に夜勤を2日以上。夜勤以外は決めない", "期間|7|夜勤|2").items.size)
    }

    @Test fun whatTheReadingLeftOutIsToldInOneLine() {
        // 並びが読み取りの行に無いときは、その並びの札を出す（1 枚目が文のとおり＝入れない並びか、守るとよい並びか）
        for ((lost, wanted) in listOf("夜勤の次の日は日勤も遅番もなし" to false, "夜勤の次の日は日勤にしないで遅番にして" to true)) {
            val left = rules(lost, "禁止|夜勤|日勤").also { assertEquals(lost, 1, it.items.size) }.rejected.single()
            assertEquals(lost, "この並び（Dﾃ→Cｵ）をどうしますか？", left.ask!!.question)
            assertEquals(lost, listOf("Dﾃ", "Cｵ") to wanted, (pickRule(lost, left, 0).items.single() as AiInput.RuleDraft.Sequence).let { it.kigou to (it is AiInput.RuleDraft.Wanted) })
        }
        // ほかの決まりは、登録しない 1 行で知らせる（聞き返しは増やさない）
        for ((text, ai, line) in listOf(Triple("山本さんは夜勤も遅番もなし", "回数|山本|夜勤||0", "文の「山本昌幸 の Cｵ」の決まり"),
            Triple("山本さんの夜勤は月4回まで、遅番は月3回まで", "回数|山本|夜勤||4", "文の「山本昌幸 の Cｵ」の決まり"), Triple("山本さんと佐藤直美さんの夜勤は月4回まで", "回数|山本|夜勤||4", "文の「佐藤 直美 の Dﾃ」の決まり"),
            Triple("ベテランと新人は毎週、夜勤以外を2日以上", "以外|ベテラン|毎週|夜勤|2", "文の「新人グループ」の決まり"))) {
            val p = rules(text, ai)
            assertEquals(text, 1, p.items.size)
            assertEquals(text, line to null, p.rejected.single().let { it.line to it.ask })
        }
        // 決まりの相手ではない名前・続きの言い方・別の種類の話では出さない
        for ((text, ai) in listOf("佐藤直美さんの希望で、山本さんの遅番は月3回まで" to "回数|山本|遅番||3", "佐藤直美さんが休みなので、山本さんの夜勤は月4回まで" to "回数|山本|夜勤||4", "夜勤の次の日は日勤にしない。遅番ならよい" to "禁止|夜勤|日勤",
            "山本さんは夜勤なし、日勤のみ" to "回数|山本|夜勤||0", "7日の中に休みを2回以上入れて、山本さんの休みは月10回以上にする" to "期間|7|休|2\n回数|山本|休|10|"))
            assertEquals(text, emptyList<String>(), rules(text, ai).rejected.map { it.line })
    }

    @Test fun aWeekStaysAWeekForRulesAndBecomesDatesForWishes() {
        // 2026-12 の第 3 週は 12/14〜12/20。ルールは毎月その週に効くよう「第3週」のまま入れる
        val r = rules("第3週はベテランの全員に休以外を1日以上", "以外|ベテラン|12/14〜12/20|休|1").items.single() as AiInput.RuleDraft.FreeDay
        assertEquals("第3週", r.period)
        val text = "山本さんは第3週は休み"
        val q = wishes(text, "山本|?|休").rejected.single()
        assertEquals("文の 7 日とも（14・15・16・17・18・19・20日）", q.ask!!.options.first().label)
    }

    @Test fun selectedRulesAreAddedInOneStepWithANotice() {
        val items = listOf(
            AiInput.RuleDraft.Forbidden(listOf("Dﾃ", "B4"), "禁止|夜勤|日勤"),
            AiInput.RuleDraft.Period(7, "休", 2, "期間|7|休|2"),
            AiInput.RuleDraft.StaffRange(1, 1, "", "4", "回数|山本|夜勤||4", "", "4"),
        )
        assertTrue(items.all { AiInput.preselect(st, it) })
        val a = AiInput.applyRules(st, items)
        assertEquals("AI で読み取ったルールを 3件入れました（年間マスターの⑤に 2件・③に 1件）", a.notice())
        assertEquals(listOf("Dﾃ", "B4"), a.state.cons3n.single().pattern)
        assertEquals(Range("", "4"), a.state.staffRange["1,1"])
        assertEquals(3, a.log.size)
        // 同じ行をもう一度選んでも増えない（理由を知らせる・最初のチェックも外れる）
        val again = AiInput.applyRules(a.state, items)
        assertEquals(a.state, again.state)
        assertEquals("入れられるルールがありませんでした（同じ行がすでにある 3件）", again.notice())
        assertTrue(items.none { AiInput.preselect(a.state, it) })
        // 言わなかった側は今の設定を残す。下限が上限を超える行は入れずに知らせる
        val over = AiInput.applyRules(a.state, listOf(AiInput.RuleDraft.StaffRange(1, 1, "6", "4", "回数|山本|夜勤|6|", "6", "")))
        assertEquals(1, over.conflicts); assertEquals(Range("", "4"), over.state.staffRange["1,1"])
    }

    @Test fun selectedWishesReportWhatWasReplaced() {
        val base = st.copy(wishes = mapOf("1,2" to 1, "1,3" to 0))
        val picked = listOf(AiInput.WishDraft(1, 2, 0, ""), AiInput.WishDraft(1, 3, 0, ""), AiInput.WishDraft(1, 4, 0, ""))
        val a = AiInput.applyWishes(base, picked)
        assertEquals("AI で読み取った希望を 2件入れました（うち 1件は今の希望を置き換え）。すでに入っている 1件は入れていません", a.notice())
        assertEquals(mapOf("1,2" to 0, "1,3" to 0, "1,4" to 0), a.state.wishes)
        assertTrue(AiInput.describe(base, picked[0]).contains("（今の希望 Dﾃ を置き換えます）"))
        // すでに同じ希望・担当外のシフト（新人は夜勤に入れない）は、最初のチェックを外しておく
        assertEquals(listOf(true, false, true), picked.map { AiInput.preselect(base, it) })
        assertEquals(false, AiInput.preselect(base, AiInput.WishDraft(2, 5, 1, "")))
        assertEquals("入れられる希望がありませんでした（すでに入っている 3件）", AiInput.applyWishes(a.state, picked).notice())
        // 同じ人・同じ日が 2 行あれば後の行（問いに答えて足した行）だけを入れる
        val twice = AiInput.applyWishes(st, listOf(AiInput.WishDraft(1, 8, 0, ""), AiInput.WishDraft(1, 8, 1, "")))
        assertEquals(mapOf("1,8" to 1), twice.state.wishes)
        assertEquals("AI で読み取った希望を 1件入れました。同じ人・同じ日で重なった前の 1件は入れていません", twice.notice())
    }

    /** 期間と曜日を両方言った文は、どちらの順でも、その期間のその曜日だけ（2026-12 の 9 日は水曜）。 */
    @Test fun aWeekdaySaidWithAPeriodOpensOnlyInsideThePeriod() {
        fun days(text: String, shift: String = "休", first: Int = 9) = wishes(text, "佐藤 直美|$first|$shift").let { p -> assertTrue(text, p.rejected.isEmpty()); p.cells().map { it.second + 1 } }
        val weekdays = listOf(9, 10, 11, 14, 15, 16, 17, 18)
        assertEquals(weekdays, days("直美さんは月曜から金曜は9日から20日まで日勤", "日勤"))
        assertEquals(weekdays, days("直美さんは9日から20日まで日勤（土日除く）", "日勤"))
        assertEquals(weekdays, days("直美さんは土日を除いて9日から20日まで日勤", "日勤"))
        assertEquals(listOf(9), days("直美さんは水曜は第2週だけ休み"))
        assertEquals(listOf(2, 9), days("直美さんは12/15までの水曜は休み", first = 2))
        assertEquals(listOf(9, 16), days("直美さんは12/9-12/20 水曜休み"))
        assertEquals(listOf(20), days("直美さんは12/20 日曜休み", first = 20))
        assertEquals(listOf(12, 13, 26, 27), days("直美さんは第2・第4週は土日が休み", first = 12))
        assertEquals(listOf(7, 8, 9, 10, 11, 14, 15, 16, 17, 18), days("直美さんは第2週と第3週の月曜から金曜は日勤", "日勤", 7))
        assertEquals((9..15).toList(), days("直美さんは9日から15日は土日も休み"))   // 「も」はその期間のぜんぶ
        assertEquals(listOf(2, 9, 23, 30), days("直美さんは水曜は休み、16日は除く", first = 2))
    }

    @Test fun aWeekdayInAPeriodWithACountOrAnOrIsChosenByCard() {
        fun labels(text: String, day: Int) = asked(text, "佐藤 直美|$day|休").labels().dropLast(2)
        assertEquals(listOf("12/9(水) だけ", "12/10(木) だけ", "12/11(金) だけ", "12/14(月) だけ", "12/15(火) だけ"), labels("直美さんは9日から15日の平日に1日休み", 9))
        assertEquals(listOf("12/7(月) だけ", "12/8(火) だけ", "12/9(水) だけ", "12/10(木) だけ", "12/11(金) だけ"), labels("直美さんは第2週の平日に1日休み", 7))
        assertEquals(listOf("12/9(水) だけ", "12/10(木) だけ"), labels("直美さんは第2週の水曜か木曜は休み", 9))
    }

    @Test fun aWeekdayExceptedAfterARangeStaysInsideTheRange() {
        val p = wishes("直美さんは9日から20日は日勤、ただし土日は休み", "佐藤 直美|9|日勤\n佐藤 直美|12|休")
        assertTrue(p.rejected.isEmpty())
        assertEquals(listOf(12, 13, 19, 20), p.cells().filter { it.third == 0 }.map { it.second + 1 })
        assertEquals(listOf(9, 10, 11, 14, 15, 16, 17, 18), p.cells().filter { it.third == 2 }.map { it.second + 1 })
    }

    /** もう片方の端の日を言わない範囲は、端の日だけを黙って入れない（2026-12-31 まで）。 */
    @Test fun anOpenEndedRangeIsChosenAsAllTheDaysOrOne() {
        for (ai in listOf("山本|28|休", "山本|28|休\n山本|29|休\n山本|30|休\n山本|31|休")) for (text in listOf("山本さんは28日以降は休み", "山本さんは28日から休み", "山本さんは12/28〜休み", "山本さんは休みは28日以降でお願いします")) {
            val q = asked(text, ai)
            assertEquals(text, listOf("12/28〜12/31 の 4 日とも", "12/28(月) だけ", "12/29(火) だけ", "12/30(水) だけ", "12/31(木) だけ", "入れない（日を言い直す）"), q.labels())
            assertEquals(text, listOf(27, 28, 29, 30), pickWish(text, q, 0).let { a -> assertEquals(0, a.rejected.size); a.cells().map { it.second } })
            assertEquals(text, listOf(Triple(1, 27, 0)), pickWish(text, q, 1).cells())
        }
        assertEquals("12/1〜12/3 の 3 日とも", asked("山本さんは3日まで休み", "山本|3|休").labels().first())
        // 次の境の手前まで
        assertEquals(listOf("12/1〜12/5 の 5 日とも", "12/6〜12/31 の 26 日とも"), wishes("山本さんは5日まで日勤、6日から夜勤", "山本|5|日勤\n山本|6|夜勤").rejected.map { it.labels().first() })
        // 続く日の頼みではない言い方・最後の日は、書いた日のまま
        assertEquals("休=18", got("山本さんは17日まで夜勤なので18日は休み", "山本|18|休"))
        assertEquals("休=31", got("山本さんは31日から休み", "山本|31|休"))
        assertEquals("休=9,10,11", got("山本さんは9日から11日まで休み", "山本|9|休"))
    }

    @Test fun aChoiceTheAiLeftOutIsAskedByCard() {
        fun left(rest: String) = wishes("直美さんは15日休み、$rest", "直美|15|休").let { p -> assertEquals(rest, listOf(Triple(0, 14, 0)), p.cells()); p.rejected.single().ask!!.question }
        assertEquals("どの日を希望「休」として入れますか？", left("山本さんは9日か10日に休み"))
        assertEquals("どのシフトの希望ですか？", left("山本さんは9日は休みか日勤"))
        assertEquals("誰の希望「Dﾃ」として入れますか？", left("9日は山本さんか花子さんが夜勤"))
        assertEquals("希望「休」は、どの日に入れますか？", left("山本さんは28日以降は休み"))
    }

    @Test fun datesWithWeekdaysAndOtherRangeMarksReadTheSame() {
        assertEquals("B4=14,15,16,17,18", got("山本さんは14日（月）から18日（金）まで日勤", "山本|14|日勤"))
        assertEquals("休=9,10,11", got("山本さんは12/9(水)〜12/11(金)は休み", "山本|9|休"))
        assertEquals(listOf("12/16(水)", "12/17(木)", "12/23(水)", "12/24(木)", "12/30(水)", "12/31(木)"), asked("山本さんは15日以降の水曜か木曜に休み", "山本|16|休").labels())
        // 「夜勤は20日まで」は夜勤の話＝後ろの水曜を 20 日で切らない（読点が無くても）
        assertEquals(listOf("12/23(水)", "12/30(水)"), wishes("山本さんは夜勤は20日まで水曜は休み", "山本|2|休").let { p -> assertTrue(p.items.isEmpty()); p.rejected.first { it.ask!!.type == AiInput.AskType.MULTI }.labels() })
        // 「12/11」と書いた日の翌日
        wishes("山本さんは12/11夜勤、翌日は日勤", "山本|11|夜勤\n山本|12|日勤").let { p -> assertTrue(p.rejected.isEmpty()); assertEquals(listOf(Triple(1, 10, 1), Triple(1, 11, 2)), p.cells()) }
    }

    /** 札も知らせも無しに候補になった希望（職員・日・シフト）を、人と日の順に。 */
    private fun said(text: String, ai: String) = wishes(text, ai).let { p -> assertTrue(text, p.rejected.isEmpty()); p.cells().map { (i, d, k) -> Triple(i, d + 1, k) }.sortedWith(compareBy({ it.first }, { it.second })) }

    /** 「水曜の夜勤は9日と23日」の「水曜の」、「第2週の休みは…」の「第2週の」は題（見出し）＝後ろに打った日だけが希望。 */
    @Test fun daysTypedAfterAWeekdayTitleAreTheOnlyDays() {
        assertEquals("Dﾃ=9,23", got("水曜の夜勤は山本さんが9日と23日", "山本|9|夜勤"))
        assertEquals("休=9,23", got("水曜の休みは9日と23日が山本さん", "山本|9|休\n山本|23|休"))
        assertEquals(listOf(Triple(0, 10, 0), Triple(1, 9, 0)), said("第2週の休みは山本さんが9日、佐藤直美さんが10日", "山本|9|休\n佐藤 直美|10|休"))
        assertEquals((11..13).map { Triple(0, it, 1) } + (7..10).map { Triple(1, it, 1) }, said("第2週の夜勤は7日から10日が山本さん、11日から13日が佐藤直美さん", "山本|7|夜勤\n佐藤 直美|11|夜勤"))
        // 日を言わない人がいる・別のシフトの日は、題ではない＝その曜日・週へ開く
        assertTrue(said("第2週の夜勤は山本さん、10日だけ佐藤直美さん", "山本|7|夜勤\n佐藤 直美|10|夜勤").containsAll(listOf(7, 8, 9, 11, 12, 13).map { Triple(1, it, 1) } + Triple(0, 10, 1)))
        assertEquals("Dﾃ=17 休=2,9,16,23,30", got("山本さん、水曜は休み、17日だけ夜勤", "山本|2|休\n山本|17|夜勤"))
    }

    @Test fun aCountAfterListedDaysIsChosenByCardHoweverItIsJoined() {
        for (text in listOf("山本さん9日10日11日のうち1日休み", "山本さんは9日10日11日から1日休み", "山本さんは9、10、11日で1日休み", "山本さんは9日と10日と11日で休みを1日", "山本さんは9日と10日と11日の中から1日休み"))
            assertEquals(text, listOf("12/9(水) だけ", "12/10(木) だけ", "12/11(金) だけ"), asked(text, "山本|9|休").labels().take(3))
        // 並べた日の数と同じ日数・「1回ずつ」・日数の無い形は、並べた日のぜんぶ
        assertEquals("休=9,15", got("山本さんは9日と15日で2日休み", "山本|9|休"))
        assertEquals("Dﾃ=9,10", got("山本さんは9日と10日で1回ずつ夜勤", "山本|9|夜勤"))
        assertEquals("休=9,10", got("山本さん9日10日は休み", "山本|9|休"))
    }

    @Test fun bulletNumbersAreNotJoinedToTheDatesAfterThem() {
        for (text in listOf("① 山本さん9日休み ② 山本さん11日夜勤", "1、山本さん9日休み 2、山本さん11日夜勤", "山本さん 1.12/9休み 2.12/11夜勤")) assertEquals(text, "Dﾃ=11 休=9", got(text, "山本|9|休\n山本|11|夜勤"))
        for (text in listOf("① 遅番の次の日は日勤を入れない ② 5日の中に休みを2回以上", "1、遅番の次の日は日勤を入れない。2、5日の中に休みを2回以上", "1 遅番の次の日は日勤を入れない 2 5日の中に休みを2回以上")) {
            val p = rules(text, "禁止|遅番|日勤\n期間|5|休|2")
            assertTrue(text, p.rejected.isEmpty())
            assertEquals(text, 5, (p.items[1] as AiInput.RuleDraft.Period).days)
        }
        assertEquals("休=1,2", got("山本さんは1、2日は休み", "山本|1|休"))   // 番号ではなく日付の並び
        assertEquals("Dﾃ=2 休=1,10", got("1 休み 2 夜勤 10 休み 山本さん", "山本|1|休\n山本|2|夜勤\n山本|10|休"))
    }

    @Test fun aCountSaidBeforeListedDaysIsNotADate() {
        val p = wishes("山本さん2日休み希望です。9日と10日でお願いします", "山本|2|休\n山本|9|休\n山本|10|休")
        assertEquals(listOf(9, 10), p.cells().map { it.second + 1 })
        assertEquals(listOf<AiInput.Ask?>(null), p.rejected.map { it.ask })
        // 並べた日の数と合わない・出られる日の話なら、先の数は今までどおり日付
        assertEquals("Dﾃ=9,10,11 休=2", got("山本さんは2日休みです。9日と10日と11日は夜勤でお願いします", "山本|2|休\n山本|9|夜勤"))
        assertEquals("休=2", got("山本さんは2日休みお願いします。9日と10日は出られます", "山本|2|休"))
    }

    @Test fun anOpenEndIsAskedEvenWithWordsBetweenOrSaidAsFromThenOn() {
        for (text in listOf("山本さんは28日以降はできれば休み", "28日以降、山本さんは休み")) assertEquals(text, "12/28〜12/31 の 4 日とも", asked(text, "山本|28|休").labels().first())
        for (both in listOf("28日以降は佐藤直美さんと山本さんが休み", "28日以降は直美さん山本さん休み")) assertEquals(both, 8, pickWish(both, asked(both, "佐藤 直美|28|休\n山本|28|休"), 0).cells().size)
        // 人ごとに端の日を言う形・シフトを題に言った形
        for ((text, ai) in listOf("夜勤は直美さんが3日まで、山本さんが28日から" to "佐藤 直美|3|夜勤\n山本|28|夜勤", "休み希望：直美さん3日まで、山本さん28日以降" to "佐藤 直美|3|休\n山本|28|休"))
            assertEquals(text, listOf("12/1〜12/3 の 3 日とも", "12/28〜12/31 の 4 日とも"), wishes(text, ai).let { p -> assertTrue(text, p.items.isEmpty()); p.rejected.map { it.labels().first() } })
        for ((text, ai) in listOf("山本さんは27日まで日勤、それ以降は夜勤" to "山本|27|日勤\n山本|28|夜勤", "山本さん、日勤は27日までその後は夜勤で" to "山本|27|日勤"))
            assertEquals(text, listOf("12/1〜12/27 の 27 日とも", "12/28〜12/31 の 4 日とも"), wishes(text, ai).let { p -> assertTrue(text, p.items.isEmpty()); p.rejected.map { it.labels().first() } })
        // 頼みの形にならない端の日・名前だけに付けた端の日も、その 1 日だけを黙って入れずに聞く
        for ((text, ai) in listOf("山本さんは28日以降は休みでもいいです" to "山本|28|休", "休み希望です。山本さん28日以降でお願いします" to "山本|28|休"))
            assertEquals(text, "12/28〜12/31 の 4 日とも", asked(text, ai).labels().first())
        assertEquals("休=31", got("山本さんは31日以降は休み", "山本|31|休"))   // 残りが 1 日なら聞かない
    }

    @Test fun listedOrRangedWeekNumbersOpenOnlyThoseWeeks() {
        assertEquals("休=9,16", got("山本さんは2〜3週目の水曜は休み", "山本|9|休"))
        assertEquals("休=9,23", got("山本さんは2週目と4週目の水曜は休み", "山本|9|休"))
        assertEquals("Dﾃ=7,8,9,10,11,12,13", got("山本さんは2週目は夜勤", "山本|7|夜勤"))
        assertEquals("何日ですか？", asked("山本さんは3週目に休み", "山本|14|休").ask!!.question)   // その週のどこかで 1 日
    }

    @Test fun listsOfDatesWithWeekdaysOrBareNumbersKeepEveryDay() {
        assertEquals("休=9,10,11", got("山本さん 9日(水)、10日(木)、11日(金) 休み", "山本|9|休"))
        assertEquals("休=2,5,12", got("山本さん 希望休 12/2(水) 12/5(土) 12/12(土)", "山本|2|休"))
        assertEquals("休=9,12,15", got("山本さん 9、12、15休み", "山本|9|休"))
        assertEquals("休=9,12,15", got("山本さん 9.12.15 休み希望", "山本|9|休"))
        assertEquals("休=2,9,10,16,23,30", got("山本さんは毎週水曜と、あと10日も休みで", "山本|10|休"))
        assertEquals(listOf(Triple(0, 15, 1), Triple(1, 9, 0), Triple(1, 12, 0)), said("山本 9、12休み　佐藤直美 15夜勤", "山本|9|休\n山本|12|休\n佐藤 直美|15|夜勤"))
        // 「2、3休みたい」は 2〜3 日間とも読める＝黙って足さない
        assertEquals(listOf(Triple(1, 1, 0)), wishes("山本さん2、3休みたい", "山本|2|休").cells())
    }

    @Test fun aDeadlineIsNotAWishForThatDay() {
        for ((text, ai) in listOf("山本さん20日までに1日休みをください" to "山本|20|休", "山本さん20日までに休みを入れて" to "山本|20|休", "山本さん20日までに2日休みたい" to "山本|2|休"))
            assertEquals(text, "何日ですか？", asked(text, ai).ask!!.question)
        assertEquals(listOf("12/1(火)", "12/2(水)", "12/3(木)", "12/4(金)", "12/5(土)"), asked("山本さん5日までに夜勤を1回", "山本|5|夜勤").labels())
        assertEquals("休=9", got("山本さんは20日までに返事します、9日は休み", "山本|9|休"))
        assertEquals("休=9,10", got("山本さんは9日と10日までに休み", "山本|9|休"))   // 並べた日は、その日の希望
    }

    @Test fun theFirstAfterTheMonthEndIsNextMonth() {
        val p = wishes("山本さん 30日、31日、1日と休みです", "山本|30|休\n山本|31|休\n山本|1|休")
        assertEquals(listOf(30, 31), p.cells().map { it.second + 1 })
        assertEquals("1月1日" to null, p.rejected.single().let { it.line to it.ask })
        assertEquals("休=3,15", got("山本さん 15日、3日と休みです", "山本|15|休\n山本|3|休"))   // 順番が前後しただけ
    }

    // ── 人と話の組み合わせ（誰の・どの日の・どのシフトの話か） ──

    /** 「の結婚式に」「の代わりに」「から連絡」で名前を出しただけの人・前置きで並べただけの人には、希望を足さない。 */
    @Test fun peopleOnlyMentionedGetNoWish() {
        for ((text, ai, want) in listOf(
            Triple("佐藤直美さん、山本さんの結婚式に出るので12日は休みでお願いします", "佐藤 直美|12|休", Triple(0, 12, 0)),
            Triple("花子さん、山本さんの代わりに9日日勤", "花子|9|日勤", Triple(2, 9, 2)),
            Triple("山本さん、佐藤直美さんから9日休みたいと連絡ありました", "佐藤 直美|9|休", Triple(0, 9, 0)),
            Triple("お疲れ様です。山本です。佐藤直美さんと交代したので9日は夜勤でお願いします", "山本|9|夜勤", Triple(1, 9, 1)),
            Triple("師長さん、山本です。佐藤直美さんの送別会なので12日は日勤にしてください", "山本|12|日勤", Triple(1, 12, 2)),   // 外した名前の「佐藤」を、花子と読まない
            Triple("山本さんと佐藤直美さんは希望が重なったので、9日は山本さんを休みにしてください", "山本|9|休", Triple(1, 9, 0)),
        )) assertEquals(text, listOf(want), said(text, ai))
        assertEquals(listOf(Triple(0, 11, 0), Triple(1, 9, 0)), said("山本さんと佐藤直美さんですが、9日は山本さん休み、11日は佐藤直美さん休みでお願いします", "山本|9|休\n佐藤 直美|11|休"))
        // 「さんには」で受けても、シフトを割り振った人は並べた人
        assertEquals(listOf(Triple(0, 9, 0), Triple(1, 9, 0)), said("山本さん・佐藤直美さんには9日休みを入れてください", "山本|9|休\n佐藤 直美|9|休"))
    }

    @Test fun aSwapIsAWishOnlyForThePersonWhoTakesOver() {
        assertEquals(listOf(Triple(0, 9, 1), Triple(1, 10, 0)), said("9日は山本さんの代わりに佐藤直美さんが夜勤、山本さんは10日休み", "佐藤 直美|9|夜勤\n山本|10|休"))
        assertEquals(listOf(Triple(0, 9, 1)), said("9日の夜勤は山本さんから佐藤直美さんに変更", "佐藤 直美|9|夜勤"))
        // AI が代わる前の人で書いた行は ☑ にせず、入る人も聞く
        for (text in listOf("9日の夜勤、山本さんから佐藤直美さんに代えてください", "9日の夜勤、山本さんじゃなくて佐藤直美さんで")) {
            val p = wishes(text, "山本|9|夜勤")
            assertEquals(text, emptyList<Triple<Int, Int, Int>>(), p.cells())
            assertEquals(text, listOf("希望「Dﾃ」として入れますか？", "希望「Dﾃ」も入れますか？"), p.rejected.map { it.ask!!.question })
        }
        // 「交代してください」は入れ替えの頼み、「交代して休みに」は本人の休み
        assertEquals("希望「Dﾃ」として入れますか？", asked("9日の夜勤を佐藤直美さんと交代してください。山本", "山本|9|夜勤").ask!!.question)
        assertEquals("休=9", got("山本さんは9日の夜勤を佐藤直美さんと交代して休みにしてください", "山本|9|休"))
    }

    @Test fun listsAndMemosKeepEachDayPersonAndShift() {
        assertEquals("Dﾃ=9,10 休=12,13", got("山本さん 夜勤：9日、10日　休み：12日、13日", "山本|9|夜勤\n山本|12|休"))
        val three = listOf(Triple(0, 12, 0), Triple(1, 9, 0), Triple(2, 15, 2)); val rows = "山本|9|休\n佐藤 直美|12|休\n花子|15|日勤"
        for (text in listOf("【休み】山本さん 9日、佐藤直美さん 12日【日勤】花子さん 15日", "休み：山本9日、佐藤直美12日　日勤：花子15日", "山本9休、佐藤直美12休、花子15日勤")) assertEquals(text, three, said(text, rows))
        for (text in listOf("9日：休み 山本／夜勤 佐藤直美　10日：休み 佐藤直美", "9日 休み 山本 夜勤 佐藤直美 10日 休み 佐藤直美"))
            assertEquals(text, listOf(Triple(0, 9, 1), Triple(0, 10, 0), Triple(1, 9, 0)), said(text, "山本|9|休\n佐藤 直美|9|夜勤\n佐藤 直美|10|休"))
        // ほかの人の「なし」は、その人の話ではない
        for (text in listOf("佐藤直美さん なし／山本さん 9日休み／花子さん なし", "佐藤直美 なし、山本 9日休み、花子 なし")) assertEquals(text, "休=9", got(text, "山本|9|休"))
        // 箇条書きの番号とも読める日は、入れるかを聞く
        val p = wishes("山本さん 1、9日は休み 2、10日は夜勤", "山本|9|休\n山本|10|夜勤")
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 1)), p.cells())
        assertEquals(listOf("希望「休」も入れますか？", "希望「Dﾃ」も入れますか？"), p.rejected.map { it.ask!!.question })
    }

    @Test fun theRestOfTheTitledDaysGoToThePersonSaidAsTheRest() {
        for (text in listOf("水曜の夜勤は山本さんが9日、ほかは佐藤直美さん", "水曜の夜勤は山本さんが9日、あとは佐藤直美さんでお願いします"))
            assertEquals(text, listOf(2, 16, 23, 30).map { Triple(0, it, 1) } + Triple(1, 9, 1), said(text, "山本|9|夜勤\n佐藤 直美|2|夜勤"))
        for (text in listOf("水曜の夜勤は山本さんですが、9日は佐藤直美さんです", "水曜の夜勤は山本さん、9日だけ佐藤直美さん"))
            assertEquals(text, listOf(Triple(0, 9, 1)) + listOf(2, 16, 23, 30).map { Triple(1, it, 1) }, said(text, "山本|2|夜勤\n佐藤 直美|9|夜勤"))
        // 日を分ける話は、どの日が誰かを言っていない＝日を選んでもらう
        for (text in listOf("土日は山本さんと佐藤直美さんが交代で休み", "9日と10日は山本さんと佐藤直美さんが交代で休み")) wishes(text, "山本|9|休\n佐藤 直美|10|休".let { if (text[0] == '土') "山本|5|休\n佐藤 直美|6|休" else it }).let { p ->
            assertTrue(text, p.items.isEmpty()); assertEquals(text, listOf(AiInput.AskType.MULTI, AiInput.AskType.MULTI), p.rejected.map { it.ask!!.type }) }
        assertEquals("Dﾃ=15,17,19,21", got("山本さんは15日から21日まで1日おきに夜勤", "山本|15|夜勤\n山本|17|夜勤\n山本|19|夜勤\n山本|21|夜勤"))
    }

    // ── AI の行と文の食い違い ──

    @Test fun aDayTheSentenceUsesForSomethingElseIsAsked() {
        // その日は別の用事・出られる日・電話番号の数
        for ((text, ai, day) in listOf(Triple("山本さんは水曜は会議、金曜は休み", "山本|2|休\n山本|4|休", 2), Triple("山本さん、9日は子どもの参観日なので10日に休みたいです", "山本|9|休\n山本|10|休", 9))) {
            val p = wishes(text, ai)
            assertTrue(text, p.cells().none { it.second == day - 1 })
            assertEquals(text, "入れない（別の話の日）", p.rejected.single().labels().last())
        }
        // 出ると言った日の休みは、聞かずに登録しないものへ
        wishes("山本さんは9日は出られます、12日は休みです", "山本|9|休\n山本|12|休").let { p -> assertEquals(listOf(11), p.cells().map { it.second }); assertEquals("文では、この日は出勤の話です", p.rejected.single().reason) }
        assertEquals(listOf(8), wishes("山本さんは9日休み。問い合わせは0120-12-3456", "山本|9|休\n山本|12|休").cells().map { it.second })
        // わけに言った曜日・言い直した日は、その日だけ
        assertEquals("休=10", got("山本さん、毎週水曜は保育園が休みなので10日は休みにしてください", "山本|10|休"))
        assertEquals("休=9", got("山本さん、毎週水曜は休み希望だけど今月は9日だけでいいそうです", "山本|9|休"))
        assertEquals("休=9", got("山本さん 水曜休み希望です。9日でお願いします", "山本|9|休"))
        // 日数の「1日」は、別の日の話ではない
        assertEquals("休=9", got("山本さんは9日は丸1日休み", "山本|9|休"))
        // 用事の言葉があっても、その日の休み・日勤の話
        for ((text, ai) in listOf("山本さん 9日ははやめに上がりたいので日勤で" to "山本|9|日勤", "山本さん、9日は午後から用事があるので休みにしてください" to "山本|9|休"))
            assertEquals(text, ai.substringAfterLast('|').let { if (it == "休") "休=9" else "B4=9" }, got(text, ai))
    }

    @Test fun aRowWithAnotherShiftThanTheSentenceAsksWhichShift() {
        for ((text, ai, first) in listOf(
            Triple("山本さんは9日夜勤、次の日は休み。佐藤直美さんは12日休み", "山本|9|夜勤\n山本|10|夜勤\n佐藤 直美|12|休", "休（休み）"),
            Triple("山本さんは水曜休み、23日だけ夜勤。佐藤直美さんは10日休み", "山本|2|休\n山本|9|休\n山本|16|休\n山本|23|休\n山本|30|休\n佐藤 直美|10|休", "Dﾃ（夜勤）"),
            Triple("9日はみんな日勤、山本さんだけ休み", "山本|9|日勤", "休（休み）"), Triple("9日は日勤ですが、山本さんは休みです", "山本|9|日勤", "休（休み）"))) {
            val q = wishes(text, ai).rejected.single()
            assertTrue(text, q.ask!!.question.startsWith("どのシフトですか？"))
            assertEquals(text, first, q.labels().first())
        }
    }

    // ── AI が書き落とした話 ──

    @Test fun peopleAndDaysTheAiLeftOutAreAsked() {
        for ((text, ai) in listOf("佐藤直美さんは9日休み。山本さんも" to "佐藤 直美|9|休", "休み希望：佐藤直美さん12日、山本さん9日" to "佐藤 直美|12|休", "山本さん9日、佐藤直美さん12日休みでお願いします" to "佐藤 直美|12|休")) {
            val q = wishes(text, ai).also { assertEquals(text, 1, it.items.size) }.rejected.single()
            assertEquals(text, "希望「休」も入れますか？", q.ask!!.question)
            assertEquals(text, listOf(Triple(1, 8, 0)), pickWish(text, q, 0).cells())
        }
        // 選ぶ話の書き落としは、並べた日をまとめて、その人たちだけに聞く
        val text = "11日と12日の夜勤は山本さんか佐藤直美さん、9日は花子さん休み"
        val q = wishes(text, "花子|9|休").rejected.single()
        assertEquals("誰の希望「Dﾃ」として入れますか？", q.ask!!.question)
        assertEquals(listOf(Triple(1, 10, 1), Triple(1, 11, 1)), pickWish(text, q, 1).cells())
    }

    @Test fun groupsTakeEverySaidDayAndSomeoneOfAGroupIsChosen() {
        fun all(text: String, ai: String) = asked(text, ai).let { q -> pickWish(text, q, 0).cells().map { it.first to it.second + 1 } }
        assertEquals((0..2).flatMap { i -> listOf(5, 6, 12, 13, 19, 20, 26, 27).map { i to it } }.toSet(), all("全員土日は休み", "全員|5|休").toSet())
        assertEquals(listOf(2 to 9, 2 to 10), all("新人は9日と10日は日勤", "新人|9|日勤"))
        assertEquals(6, all("ベテランは9日から11日まで夜勤", "ベテラン|9|夜勤").size)
        for (text in listOf("ベテランのうち1人が9日夜勤", "ベテランの誰かが9日夜勤", "ベテランから1人、9日夜勤"))
            assertEquals(text, listOf("佐藤 直美 だけ", "山本昌幸 だけ", "入れない（どの人でもよい）"), asked(text, "ベテラン|9|夜勤").labels())
        // グループの日を、ほかの人の書き落としとして勧めない
        val p = wishes("ベテランは9日夜勤、花子さんは12日休み", "ベテラン|9|夜勤\n花子|12|休")
        assertEquals(listOf(Triple(2, 11, 0)), p.cells()); assertEquals(1, p.rejected.size)
    }

    // ── 札のあと・代わりの日・端の日 ──

    @Test fun theDayIsStillAskedAfterThePersonOrShiftIsChosen() {
        val days = listOf("12/9(水) だけ", "12/10(木) だけ", "2 日とも入れる", "入れない（どちらでもよい日）")
        for ((text, ai) in listOf("9日か10日は山本さんか佐藤直美さんが夜勤で" to "山本|9|夜勤\n佐藤 直美|10|夜勤", "山本さんか佐藤直美さんが9日か10日に夜勤" to "山本|9|夜勤", "山本さん9日か10日に休みか日勤" to "山本|9|休\n山本|10|休")) for (n in 0..1)
            assertEquals(text, days, pickWish(text, asked(text, ai), n).let { p -> assertTrue(text, p.items.isEmpty()); p.rejected.single().labels() })
        val text = "山本さんか佐藤直美さんが15日から17日のうち1日夜勤"
        for (n in 0..1) assertEquals(listOf("12/15(火) だけ", "12/16(水) だけ", "12/17(木) だけ"), pickWish(text, asked(text, "山本|15|夜勤"), n).rejected.single().labels().take(3))
    }

    @Test fun aFallbackDayIsChosenByCard() {
        for (text in listOf("山本さん9日休み、ダメなら10日で", "山本さん9日休み、もし無理だったら10日に休み", "山本さん9日に休み希望、それがダメなら10日でお願いします"))
            assertEquals(text, listOf("12/9(水) だけ", "12/10(木) だけ"), asked(text, "山本|9|休\n山本|10|休").labels().take(2))
        assertEquals("休=10", got("山本さんは9日が無理なので10日休み", "山本|10|休"))
    }

    @Test fun openEndsFromThenOnAndTheTwoDaysAfter() {
        assertEquals("Dﾃ=9 休=10,11", got("山本さんは9日夜勤、翌日と翌々日は休み", "山本|9|夜勤\n山本|10|休"))
        assertEquals(setOf("12/1〜12/8 の 8 日とも", "12/9〜12/31 の 23 日とも"), wishes("山本さんは9日以降は休み、それまでは日勤で", "山本|9|休\n山本|8|日勤").let { p -> assertTrue(p.items.isEmpty()); p.rejected.map { it.labels().first() }.toSet() })
        // 「2〜3週間」の 2 は日付ではない
        assertTrue(wishes("山本さんは2〜3週間休み", "山本|2|休").items.isEmpty())
        // 打った日と同じ期間を 2 度言っても、別の話の日にしない
        assertEquals("休=9,10,11", got("山本さんは9日から11日まで休み。10日は結婚式です", "山本|9|休"))
        assertEquals("休=9,11", got("山本さんは9日から11日まで休み。10日は出られます", "山本|9|休"))
    }

    @Test fun wordsThatOnlyLookLikeANameAreNotPeople() {
        // 用事・場所の名前の中の「山本」「直美」は人ではない
        assertEquals(listOf(Triple(0, 9, 0), Triple(0, 10, 2)), said("佐藤直美さんは9日は休み、10日は山本線の工事なので日勤", "佐藤 直美|9|休\n佐藤 直美|10|日勤"))
        assertEquals(listOf(Triple(1, 9, 0), Triple(1, 10, 2)), said("山本さんは9日は休み、10日は佐藤病院の研修なので日勤", "山本|9|休\n山本|10|日勤"))
        // 「さんには」のあとが頼みでなければ、話しかけただけの人
        assertEquals(listOf(Triple(0, 12, 0)), said("佐藤直美さん、山本さんには内緒ですが12日は休みで", "佐藤 直美|12|休"))
    }

    @Test fun cannotComeIsAReasonForTheRestThatWasSaid() {
        for (text in listOf("山本さんは9日は出勤できません。10日は休み", "山本さんは9日は無理です。10日は休み", "山本さんは9日はNGです。10日は休み"))
            assertEquals(text, "休=9,10", got(text, "山本|9|休\n山本|10|休"))
        assertEquals("休=9", got("山本さんは9日は夜勤を入れたくないので休みにしてください", "山本|9|休"))
        assertEquals("休=9", got("山本さんは9日は出勤が難しいので休みで", "山本|9|休"))
    }

    @Test fun aShiftSaidAsUnwantedIsAskedAndNotTaken() {
        for (tail in listOf("を入れたくないです", "×です", "バツで", "はちょっと…", "は難しいです", "はきついです", "は遠慮したいです")) {
            val text = "山本さんは9日は夜勤$tail"
            assertEquals(text, "入れない（そのシフト以外にしたい）", asked(text, "山本|9|夜勤").labels().last())
        }
        assertEquals("入れない（そのシフト以外にしたい）", asked("山本さんは9日は休みたくないです", "山本|9|休").labels().last())
        assertEquals("Dﾃ=9", got("山本さんは9日は夜勤で大丈夫です", "山本|9|夜勤"))
    }

    @Test fun datesWithAWeekdayInFrontOrInKanjiNumeralsAreThoseDates() {
        assertEquals("休=12,13", got("山本さんは土曜12日と日曜13日は休み", "山本|12|休\n山本|13|休"))
        assertEquals("休=9", got("山本さんは第2水曜9日は休み", "山本|9|休"))
        assertEquals("休=9,10,11", got("山本さんは九日から十一日まで休み", "山本|9|休\n山本|10|休\n山本|11|休"))
    }

    @Test fun memosOnSeveralLinesAreReadLineByLine() {
        assertEquals("休=9,10,24", got("お疲れさまです。山本です。\n12月の休み希望です。\n9日、10日、24日\nよろしくお願いします。", "山本|9|休\n山本|10|休\n山本|24|休"))
        assertEquals("Dﾃ=10 休=9", got("山本さん\n・9日 休み\n・10日 夜勤", "山本|9|休\n山本|10|夜勤"))
        assertEquals(listOf(Triple(0, 12, 0), Triple(1, 9, 0), Triple(1, 10, 0)), said("【希望休】\n山本 9、10\n佐藤直美 12", "山本|9|休\n山本|10|休\n佐藤 直美|12|休"))
        assertEquals(listOf(Triple(0, 11, 0), Triple(1, 9, 0)), said("山本さん\n9日 休み\n佐藤直美さん\n11日 休み", "山本|9|休\n佐藤 直美|11|休"))
        assertEquals(listOf(Triple(0, 9, 1), Triple(1, 9, 0), Triple(1, 10, 1)), said("9日\n山本さん 休み\n佐藤直美さん 夜勤\n10日\n山本さん 夜勤", "山本|9|休\n佐藤 直美|9|夜勤\n山本|10|夜勤"))
    }

    @Test fun twoDaysLaterIsNotTheNextDay() {
        for (text in listOf("夜勤の翌々日に日勤は入れない", "夜勤の2日後は日勤を入れない", "夜勤の次の次の日は日勤を入れない")) {
            val p = rules(text, "禁止|夜勤|日勤")
            assertTrue(text, p.items.isEmpty())
            assertEquals(text, "次の日に B4 を入れない決まりにしますか？", p.rejected.single().ask!!.question)
            assertEquals(text, 1, pickRule(text, p.rejected.single(), 1).items.size)
        }
        assertEquals(1, rules("夜勤の次の日に日勤は入れない", "禁止|夜勤|日勤").items.size)
    }

    @Test fun daysInBetweenAreTheWidthOfTheWindow() {
        for (text in listOf("7日の間に2回は休みたい", "7日の間に2回は休みを入れて", "7日のあいだに休みを2回以上", "休みは7日の間に2回以上取れるようにして")) {
            val p = rules(text, "期間|7|休|2")
            assertEquals(text, emptyList<String>(), p.rejected.map { it.reason })
            assertEquals(text, Triple(7, "休", 2), (p.items.single() as AiInput.RuleDraft.Period).let { Triple(it.days, it.kigou, it.min) })
        }
        // 範囲の「間」は日付のまま
        assertEquals("休=9,10,11", got("山本さんは9日から11日の間は休み", "山本|9|休\n山本|10|休\n山本|11|休"))
    }

    @Test fun aRunSaidInDaysIsTakenAsSaidEvenBesideAnotherRule() {
        fun runs(text: String, ai: String) = rules(text, ai).let { p -> assertEquals(text, emptyList<String>(), p.rejected.map { it.reason }); p.items.filterIsInstance<AiInput.RuleDraft.Forbidden>().map { it.kigou.joinToString("→") } }
        val nights = "禁止|夜勤|夜勤|夜勤"
        for (text in listOf("夜勤は最大2日連続まで", "夜勤が3日連続にならないようにして", "3日連続の夜勤はだめ", "夜勤は3日以上続けないでください", "夜勤は2日続きまで", "夜勤は2日連続が限度です"))
            assertEquals(text, listOf("Dﾃ→Dﾃ→Dﾃ"), runs(text, nights))
        assertEquals(listOf("Dﾃ→B4", "Dﾃ→Dﾃ→Dﾃ"), runs("夜勤の次の日は日勤を入れない。夜勤は2日連続まで", "禁止|夜勤|日勤\n$nights"))
        for (text in listOf("連休は3日までにして", "連休は最大3日まで")) assertEquals(text, listOf("休→休→休→休"), runs(text, "禁止|休|休|休|休"))
        // 後ろの文の主語は、手前の決まりの主語ではない（手前で言った名前は、どちらの話か分からない＝聞く）
        assertEquals(listOf("Dﾃ→Dﾃ→Dﾃ"), runs("夜勤は2日連続まで。山本さんの夜勤は月4回まで", "$nights\n回数|山本|夜勤||4"))
        assertEquals("全員の決まりとして入れますか？", rules("山本さんの夜勤は月4回まで。夜勤は2日連続まで", "$nights\n回数|山本|夜勤||4").rejected.single().ask!!.question)
        assertEquals(2, rules("7日の中に休みを2回以上。山本さんの休みは月10回まで", "期間|7|休|2\n回数|山本|休||10").let { p -> assertTrue(p.rejected.isEmpty()); p.items.size })
        // 日数の合わない行は、文の日数で入れる
        assertEquals(listOf("Dﾃ→Dﾃ→Dﾃ"), runs("夜勤は3日以上続けないでください", "禁止|夜勤|夜勤"))
    }

    @Test fun aHeadingCoversEveryLineBelowIt() {
        for (text in listOf("【禁止】\n夜勤→日勤\n遅番→日勤", "入れてはいけない並び\n・夜勤→日勤\n・遅番→日勤")) {
            val p = rules(text, "禁止|夜勤|日勤\n禁止|遅番|日勤")
            assertEquals(text, 0 to 2, p.rejected.size to p.items.size)
        }
        assertEquals("この並び（Dﾃ→B4）をどうしますか？", rules("夜勤→日勤\n遅番→日勤", "禁止|夜勤|日勤").rejected.first().ask!!.question)
        for (text in listOf("夜勤の上限\n山本 4回\n直美 5回", "【夜勤の上限】\n・山本：4回\n・直美：5回")) {
            val p = rules(text, "回数|山本|夜勤||4\n回数|直美|夜勤||5")
            assertEquals(text, emptyList<String>(), p.rejected.map { it.reason })
            assertEquals(text, listOf(1 to "4", 0 to "5"), p.items.map { (it as AiInput.RuleDraft.StaffRange).let { r -> r.staff to r.hi } })
        }
        val twice = listOf(Triple(0, 8, 0), Triple(0, 11, 1), Triple(1, 7, 0), Triple(1, 10, 1))
        for (text in listOf("【休み希望】\n山本 7日\n直美 8日\n【夜勤希望】\n山本 10日\n直美 11日", "休み希望です。\n・山本：7日\n・直美：8日\n夜勤希望です。\n・山本：10日\n・直美：11日"))
            assertEquals(text, twice, said(text, "山本|7|休\n直美|8|休\n山本|10|夜勤\n直美|11|夜勤"))
        val swapped = "【夜勤】\n9日：山本\n10日：直美\n【休み】\n9日：直美\n10日：山本"
        assertEquals(listOf(Triple(0, 9, 0), Triple(0, 10, 1), Triple(1, 9, 1), Triple(1, 10, 0)), said(swapped, "山本|9|夜勤\n直美|10|夜勤\n直美|9|休\n山本|10|休"))
        // 見出しを取り違えた行は入れずに聞く
        assertEquals(listOf(Triple(0, 8, 0), Triple(1, 8, 1)), wishes(swapped, "山本|9|夜勤\n直美|10|休\n直美|9|休\n山本|10|夜勤").let { p -> assertEquals(2, p.rejected.size); p.cells().sortedBy { it.first } })
    }

    @Test fun everyDayWithItsPersonTakesTheShiftAtTheEnd() {
        for (mark in listOf("", "は", "→", "：")) {
            val text = "9日${mark}山本、10日${mark}直美、11日${mark}花子でお休みお願いします"
            assertEquals(text, listOf(Triple(0, 10, 0), Triple(1, 9, 0), Triple(2, 11, 0)), said(text, "山本|9|休\n直美|10|休\n花子|11|休"))
            assertEquals(text, 1, wishes(text, "山本|9|休").rejected.size)   // AI が落とした 2 人は 1 問で聞く
        }
        for (text in listOf("山本です。12日（子どもの行事）と13日、お休み希望です", "山本です。休み希望は12日（通院）と13日（子どもの参観日）です", "山本さん：12日（通院）、13日 休み希望"))
            assertEquals(text, "休=12,13", got(text, "山本|12|休\n山本|13|休"))
        // 仕事の用事の添え書きは、休みたい日かどうかを聞く
        assertEquals("休=13", got("山本さんは12日（会議）、13日休み", "山本|12|休\n山本|13|休"))
        assertEquals("休=9,15", got("山本さんは9日と娘の誕生日の15日は休み", "山本|9|休\n山本|15|休"))
    }

    @Test fun aNameInAPlaceOrInTheReasonIsNotAnotherPerson() {
        for (text in listOf("山本さん、佐藤病院の受診があるので9日は休み", "山本さん 佐藤歯科の予約のため9日休み", "山本さん、直美さんを空港に迎えに行くので9日は休み",
            "山本さんから電話がありました。佐藤病院に行くので9日は休みたいそうです")) assertEquals(text, "休=9", got(text, "山本|9|休").also { assertEquals(text, 0, wishes(text, "山本|9|休").rejected.size) })
        assertEquals(listOf(Triple(0, 9, 0), Triple(1, 9, 0)), said("山本さん、直美さんは9日は旅行に行くので休み", "山本|9|休\n直美|9|休"))
    }

    @Test fun daysLeftAndTheDateOfThePaperAreNotWishedDays() {
        for ((text, wrong) in listOf("山本さんは休みが2日残っているので、9日と10日に休みたい" to 2, "山本さんは残り2日の休みを9日と10日に使いたい" to 2,
            "提出日：12/1\n氏名：山本昌幸\n希望休：12/9、12/10\n理由：私用" to 1, "記入日 12月1日\n山本昌幸\n休み希望 9日・10日" to 1)) {
            assertEquals(text, "休=9,10", got(text, "山本|9|休\n山本|10|休"))
            assertEquals(text, "休=9,10", got(text, "山本|$wrong|休\n山本|9|休\n山本|10|休"))
        }
    }

    @Test fun theReasonForAWorkShiftIsNotItsRefusal() {
        for ((text, shift) in listOf("山本さんはお迎えが難しいので9日は日勤で" to "日勤", "山本さんは早起きがしんどいので9日は遅番に" to "遅番", "山本さんは9日は夜勤は難しいので日勤に" to "日勤",
            "山本さんは9日は日勤しかできません" to "日勤", "山本さんは9日は遅番しか入れません" to "遅番", "山本さんは9日の夜勤に入れなくなったので休みに" to "休"))
            assertEquals(text, 9 to 0, wishes(text, "山本|9|$shift").let { p -> p.cells().single().second + 1 to p.rejected.size })
        for (text in listOf("山本さんは9日は夜勤は難しいので日勤に", "山本さんは9日の夜勤に入れなくなったので休みに", "山本さんは9日の夜勤に入れなくなりました", "山本さんは9日 夜勤→日勤で", "山本さんは9日の夜勤を日勤にしてほしいです"))
            assertTrue(text, asked(text, "山本|9|夜勤").ask != null)
        assertEquals("B4=9", got("山本さんは9日 夜勤→日勤で", "山本|9|日勤"))
    }

    @Test fun movingARestIsAskedForTheDaysSaidOnly() {
        for (text in listOf("山本さんの休みを10日から13日に移してください", "山本さんの休みを10日から13日に変更してください")) {
            val q = asked(text, "山本|10|休\n山本|13|休")
            assertEquals(text, "文に取り消し・変更の言い方があります", q.reason)
            assertEquals(text, listOf("12/10(木) だけ", "12/13(日) だけ", "2 日とも入れる"), q.labels().take(3))
            assertEquals(text, listOf(12), pickWish(text, q, 1).cells().map { it.second })
        }
        assertEquals("休=10,11,12,13", got("山本さんは10日から13日まで休み", "山本|10|休\n山本|11|休\n山本|12|休\n山本|13|休"))
    }

    @Test fun aSurnameSharedByTwoIsAskedEvenIfTheAiChoseOne() {
        for (ai in listOf("佐藤 直美|24|休", "佐藤 花子|24|休", "佐藤 直美|24|休\n佐藤 花子|24|休")) {
            val q = asked("佐藤さんは24日休み", ai)
            assertEquals(ai, listOf("佐藤 直美", "佐藤 花子"), q.labels().take(2))
            assertEquals(ai, listOf(Triple(2, 23, 0)), pickWish("佐藤さんは24日休み", q, 1).cells())
        }
        val both = asked("佐藤さんは24日と25日休み", "佐藤 直美|24|休")
        assertEquals(listOf(Triple(2, 23, 0), Triple(2, 24, 0)), pickWish("佐藤さんは24日と25日休み", both, 1).cells())
        // 名前まで言えば 1 人に決まる。「2人とも」はどちらも
        for (text in listOf("直美さんは24日休み", "佐藤直美さんは24日休み")) assertEquals(text, listOf(Triple(0, 24, 0)), said(text, "佐藤 直美|24|休"))
        assertEquals(listOf(Triple(0, 24, 0), Triple(2, 24, 0)), said("佐藤さんは2人とも24日休み", "佐藤 直美|24|休\n佐藤 花子|24|休"))
        val rule = rules("佐藤さんの夜勤は月4回まで", "回数|佐藤 直美|夜勤||4").rejected.single()
        assertEquals(listOf("佐藤 直美", "佐藤 花子"), rule.labels().take(2))
    }

    @Test fun whoToSearchForIsAskedWhenTheTextSaysEitherOrExcept() {
        fun query(text: String, who: String) = AiInput.parseQuery(st, "探す|$who|12/22|12/26|夜勤", AiInput.Heard(st, text))
        val days = "が22日から26日で夜勤以外にできる日"
        for (who in listOf("山本さんか直美さんのどちらか", "山本さんまたは直美さん", "山本さんと直美さんのうち1人でも"))
            assertEquals(who, listOf("山本昌幸 だけ", "佐藤 直美 だけ", "山本昌幸・佐藤 直美（いっしょに）"), query(who + days, "山本、直美").rejected.single().labels())
        assertEquals(1, query("山本さんと直美さん$days", "山本、直美").items.size)
        assertEquals("山本昌幸 以外の 2 人", query("山本さん以外の全員$days", "全員").rejected.single().labels().first())
        assertEquals(1, query("全員$days", "全員").items.size)
        assertEquals(listOf("佐藤 直美 だけ", "佐藤 花子 だけ"), query("佐藤さん$days", "佐藤 直美").rejected.single().labels())
    }

    @Test fun theNumberOfNowAndSummedNumbersAreNotTakenAsTheLimit() {
        for (text in listOf("山本さんの夜勤4回まで（今は5回）", "山本さんの夜勤はいま5回だけど4回まで", "山本さんの夜勤5回は多いので4回まで"))
            assertEquals(text, "山本昌幸 の Dﾃ は月に何回にしますか？", rules(text, "回数|山本|夜勤||5").rejected.single().ask!!.question)
        for ((text, ai) in listOf("山本さんと直美さんの夜勤は2人合わせて8回まで" to "回数|山本|夜勤||8\n回数|直美|夜勤||8", "山本さんは夜勤と遅番を合わせて10回まで" to "回数|山本|夜勤||10\n回数|山本|遅番||10")) {
            val p = rules(text, ai)
            assertEquals(text, 0 to 2, p.items.size to p.rejected.size)
            assertEquals(text, "決まりにしない", p.rejected.first().labels().first())
        }
        assertEquals(1, rules("山本さんの夜勤は合計4回まで", "回数|山本|夜勤||4").items.size)
        // 並べて除いたシフトの 1 つしか無い行は、文のとおりを先頭の札にする
        assertEquals("Dﾃ・Cｵ 以外", rules("ベテランは毎週、夜勤と遅番以外を2日以上", "以外|ベテラン|毎週|夜勤|2").rejected.single().labels().first())
        // みんなの並びの決まりは、その人の「夜勤なし」を崩さない
        assertEquals(listOf("0"), rules("夜勤の次の日は日勤を入れない。山本さんは夜勤なし", "禁止|夜勤|日勤\n回数|山本|夜勤||0").items.filterIsInstance<AiInput.RuleDraft.StaffRange>().map { it.hi })
    }

    @Test fun theOneWhoTakesTheShiftGoesInAndTheOneWhoGivesItIsAsked() {
        for (text in listOf("直美さんは9日の夜勤を山本さんに代わってもらいます", "直美さんはお迎えが難しいので9日の夜勤は山本さんにお願いします", "直美さんの9日の夜勤を山本さんでお願いします")) {
            assertEquals(text, listOf(Triple(1, 8, 1)), wishes(text, "山本|9|夜勤").cells())
            assertEquals(text, listOf(Triple(1, 8, 1)), wishes(text, "直美|9|夜勤\n山本|9|夜勤").cells())
            assertTrue(text, asked(text, "直美|9|夜勤").ask != null)
        }
        // 電話をかけてきた人ではなく、頼まれた人の日
        val call = "山本さんから電話があり、9日の夜勤は直美さんにお願いしたいそうです"
        assertEquals(listOf(Triple(0, 9, 1)), said(call, "直美|9|夜勤"))
        assertEquals(emptyList<Triple<Int, Int, Int>>(), wishes(call, "山本|9|夜勤").cells())
        assertEquals(listOf(Triple(1, 9, 1)), said("山本です。直美さんが来られないので9日は夜勤に入ります", "山本|9|夜勤"))
    }

    @Test fun decoratedHeadingsAndPrivateNotesKeepTheirLines() {
        for ((a, b) in listOf("---休み希望---" to "---夜勤希望---", "===休み===" to "===夜勤==="))
            assertEquals(a, listOf(Triple(0, 10, 0), Triple(1, 9, 0), Triple(2, 11, 1)), said("$a\n山本 9日\n直美 10日\n$b\n花子 11日", "山本|9|休\n直美|10|休\n花子|11|夜勤"))
        assertEquals("休=9,15", got("山本さんは9日（三者面談）、15日（通院）休みでお願いします", "山本|9|休\n山本|15|休"))
    }

    @Test fun theDateOfTheApplicationIsTheWishedDayOnlyWhenNoOtherDayIsSaid() {
        assertEquals("休=9,11", got("【休暇申請】\n氏名：山本昌幸\n申請日：9日、11日", "山本|9|休\n山本|11|休").also { assertEquals(0, wishes("【休暇申請】\n氏名：山本昌幸\n申請日：9日、11日", "山本|9|休\n山本|11|休").rejected.size) })
        assertEquals("休=11", got("申請日：12/9\n山本さん、12/11休み希望", "山本|9|休\n山本|11|休"))
    }

    @Test fun anExceptionBesideARuleForEveryoneIsToldFirst() {
        val nights = "禁止|夜勤|夜勤|夜勤"
        for ((text, ai) in listOf("夜勤は2日連続まで。ただし山本さんは1日まで" to nights, "夜勤は2日連続まで。山本さんの夜勤は1日まで" to nights, "連休は3日まで。年末は5日までOK" to "禁止|休|休|休|休")) {
            val r = rules(text, ai).let { p -> assertEquals(text, 0, p.items.size); p.rejected.first() }
            assertTrue(text + r.reason, "例外" in r.reason)
            assertEquals(text, 1, pickRule(text, r, 0).items.size)
        }
        // 「1日まで」は続けてよい日数の話＝月の回数にしない
        assertEquals("山本昌幸 の Dﾃ を、月の回数として入れますか？", rules("夜勤は2日連続まで。山本さんの夜勤は1日まで", "回数|山本|夜勤||1").rejected.first { it.ask != null }.ask!!.question)
        assertEquals(2, rules("夜勤は2日連続まで、連休は3日まで", "$nights\n禁止|休|休|休|休").let { p -> assertEquals(0, p.rejected.size); p.items.size })
    }

    @Test fun aRuleAskedByOnePersonIsNotMadeForEveryoneSilently() {
        for ((text, ai) in listOf("山本です。連休は3日までにしてください" to "禁止|休|休|休|休", "山本さんの夜勤は月4回まで、夜勤の連続は2日まで" to "禁止|夜勤|夜勤|夜勤", "山本さんの希望です。7日間に2回は休みを入れてください" to "期間|7|休|2"))
            assertEquals(text, "全員の決まりとして入れますか？", rules(text, ai).let { p -> assertEquals(text, 0, p.items.size); p.rejected.first { it.ask != null }.ask!!.question })
        assertEquals("どのくらい守る決まりにしますか？" to "できるだけ守る（回避の並び）", rules("【避けたい並び】\n夜勤→遅番", "禁止|夜勤|遅番").rejected.single().ask!!.let { it.question to it.options.first().label })
        assertEquals(1, rules("【禁止事項】\n・遅番→日勤", "禁止|遅番|日勤").items.size)
    }

    @Test fun pastAndSharedNumbersAreAskedAndALostRunIsReported() {
        assertEquals("山本昌幸 の Dﾃ は月に何回にしますか？", rules("山本さんは今月夜勤が6回もあるので4回までにして", "回数|山本|夜勤||6").rejected.single().ask!!.question)
        val last = rules("夜勤の上限\n山本 4回\n直美は先月6回", "回数|山本|夜勤||4\n回数|直美|夜勤||6")
        assertEquals(listOf(1), last.items.map { (it as AiInput.RuleDraft.StaffRange).staff })
        assertEquals(1, last.rejected.size)
        val rows = "回数|山本|夜勤||8\n回数|直美|夜勤||8"
        assertEquals(0 to 2, rules("山本さんと直美さんの夜勤は2人で8回まで", rows).let { it.items.size to it.rejected.size })
        assertEquals(2 to 0, rules("山本さんと直美さんの夜勤はそれぞれ8回まで", rows).let { it.items.size to it.rejected.size })
        val lost = rules("夜勤の次の日は日勤を入れない。夜勤は2日連続まで", "禁止|夜勤|日勤")
        assertEquals(1, lost.items.size)
        assertEquals("Dﾃ は何日まで続けてよいですか？" to "2日まで（3日は続けない）", lost.rejected.single().ask!!.let { it.question to it.options.first().label })
    }

    @Test fun aCallerWhoAlsoHasAWishIsReadWithTheOtherPeople() {
        val text = "山本さんから電話があり、9日は休みたいとのことです。直美さんは11日夜勤でお願いします"
        assertEquals(listOf(Triple(0, 11, 1), Triple(1, 9, 0)), said(text, "山本|9|休\n直美|11|夜勤"))
        // 2 人の行を取り違えた答えは、どちらも黙って入れない
        assertEquals(emptyList<Triple<Int, Int, Int>>(), wishes(text, "直美|9|休\n山本|11|夜勤").cells())
        // 主語が別にいれば、連絡をくれただけの人
        assertEquals(listOf(Triple(0, 10, 1)), said("直美さんは山本さんから電話があり10日は夜勤になりました", "直美|10|夜勤"))
        assertEquals(listOf(Triple(0, 12, 0), Triple(1, 9, 0)), said("山本さんは9日休みで、直美さんから電話があり、12日は休みたいとのことです", "山本|9|休\n直美|12|休"))
        // 「直美さんより、山本さん9日休み」の直美は、書いた人ではなく伝えた人。「直美より」だけなら書いた人
        assertEquals(emptyList<Triple<Int, Int, Int>>(), wishes("直美さんより、山本さん9日休み希望とのこと", "直美|9|休").cells())
        assertEquals(listOf(Triple(1, 9, 0)), said("直美さんより、山本さん9日休み希望とのこと", "山本|9|休"))
        assertEquals(listOf(Triple(0, 9, 0)), said("9日は休みでお願いします。直美より", "直美|9|休"))
        // 「休み9日、出勤10日」の 10 日は、前の「休み」の続きではない
        for (t in listOf("山本：休み9日、出勤10日", "山本さん 休み：9日、出勤10日", "山本 休み9日 出勤10日"))
            wishes(t, "山本|9|休\n山本|10|休").let { p -> assertEquals(t, listOf(Triple(1, 8, 0)) to listOf("文では、この日は出勤の話です"), p.cells() to p.rejected.map { it.reason }) }
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0), Triple(1, 11, 1)), wishes("山本：休み9日、10日、出勤11日、夜勤12日", "山本|9|休\n山本|10|休\n山本|11|休\n山本|12|夜勤").cells().sortedBy { it.second })
        assertEquals(listOf(Triple(1, 10, 0)), said("山本さんは9日出勤、10日休み", "山本|10|休"))
    }

    @Test fun aChainOfPeopleEndsAtTheLastOne() {
        // 3 人を矢印でつないだ文。真ん中の人の名前が長いと、外したあとの位置がずれて落ちていた
        for (t in listOf("9日の夜勤は直美→山本昌幸→花子", "9日の夜勤は山本昌幸→直美→花子", "9日夜勤 直美→山本昌幸→花子に変更"))
            assertEquals(t, listOf(Triple(2, 8, 1)), wishes(t, "花子|9|夜勤").cells())
        assertEquals(listOf(Triple(1, 8, 1)), wishes("9日の夜勤は直美→花子→山本昌幸", "山本|9|夜勤").cells())
        // 間の人は入らない
        assertEquals(listOf(Triple(2, 8, 1)), wishes("9日の夜勤は直美→山本昌幸→花子", "直美|9|夜勤\n山本|9|夜勤\n花子|9|夜勤").cells())
    }

    @Test fun beingAskedOrRefusedIsNotTakingTheShift() {
        for (text in listOf("直美さんは9日の夜勤を山本さんにお願いされました", "直美さんは9日の夜勤を山本さんに代わってもらえませんでした"))
            assertEquals(text, emptyList<Triple<Int, Int, Int>>(), wishes(text, "山本|9|夜勤").cells())
        assertEquals(listOf(Triple(1, 8, 1)), wishes("直美です。9日は法事で出られないため、夜勤は山本さんに頼みました", "直美|9|夜勤\n山本|9|夜勤").cells())
    }

    @Test fun whatWasSaidBeforeACorrectionIsNotTaken() {
        for (text in listOf("山本さんの休み、9日と言いましたが11日の間違いでした", "山本さんは9日休みとお伝えしましたが、11日に変更でお願いします", "山本さんは9日休みと言いましたが、間違いで11日です", "山本さん 12/9休み→11日休みに変更")) {
            assertEquals(text, listOf(Triple(1, 10, 0)), wishes(text, "山本|9|休\n山本|11|休").cells())
            assertEquals(text, emptyList<Triple<Int, Int, Int>>(), wishes(text, "山本|9|休").cells())
        }
        for ((text, ai) in listOf("山本さんは21日日勤と言っていましたが、お休みになりました" to "山本|21|日勤", "山本さんは9日は夜勤の予定でしたが休みにしてください" to "山本|9|夜勤", "山本さんは9日は夜勤だったのを休みで" to "山本|9|夜勤"))
            assertEquals(text, "文に取り消し・変更の言い方があります", asked(text, ai).reason)
        assertEquals("Dﾃ=11", wishes("山本さんは9日休みと言いましたが、11日の夜勤に変更してください", "山本|9|休\n山本|11|夜勤").let { p -> assertEquals(1, p.rejected.size); "Dﾃ=" + p.cells().joinToString(",") { "${it.second + 1}" } })
        assertEquals("休=12", wishes("山本さんは23日の休みが取れなくなったので、12日を休みにしてください", "山本|12|休\n山本|23|休").let { p -> assertEquals(1, p.rejected.size); "休=" + p.cells().joinToString(",") { "${it.second + 1}" } })
        // 前に言った希望も生きている文は、そのまま入る
        assertEquals("休=9,11", got("山本さんは9日休みとお伝えしましたが、11日も休みたいです", "山本|9|休\n山本|11|休"))
    }

    @Test fun theDayToKeepIsChosenWhenBothEndsOfAMoveAreRead() {
        val one = asked("山本さんの9日の休みを11日に変更してください", "山本|9|休\n山本|11|休")
        assertEquals(listOf("12/9(水) だけ", "12/11(金) だけ", "2 日とも入れる"), one.labels().take(3))
        for (text in listOf("山本さんの4日の休み、9日に変更してください", "山本さんの4日の休みなんですが、9日に変更できますか", "山本さん 4日休み、9日に変更"))
            assertEquals(text, listOf("12/4(金) だけ", "12/9(水) だけ", "2 日とも入れる"), asked(text, "山本|4|休\n山本|9|休").labels().take(3))
        assertEquals(0, wishes("山本さん 4日休み、9日へ移してください", "山本|4|休\n山本|9|休").items.size)
        assertEquals("休=4", got("山本さんの4日の休み、9日に変更はありません", "山本|4|休"))
        val four = asked("山本さんの9日と10日の休みを、16日と17日に変更してください", "山本|9|休\n山本|10|休\n山本|16|休\n山本|17|休")
        assertEquals(AiInput.AskType.MULTI to 4, four.ask!!.type to four.labels().size)
        val two = wishes("山本さんの9日の休みを11日に変更してください。直美さんの10日の休みは12日に変更", "山本|9|休\n山本|11|休\n直美|10|休\n直美|12|休")
        assertEquals(emptyList<Triple<Int, Int, Int>>(), two.cells())
        assertEquals(listOf("山本昌幸 12/9・12/11 休", "佐藤 直美 12/10・12/12 休"), two.rejected.map { it.line })
        // 後ろの一言が 2 人の話に掛かる形と、掛からない形
        assertEquals(0, wishes("山本さんの9日の休みと直美さんの10日の休みはキャンセルです", "山本|9|休\n直美|10|休").items.size)
        assertEquals(2, wishes("山本さんの9日の休みと直美さんの10日の夜勤をお願いします。変更はありません", "山本|9|休\n直美|10|夜勤").items.size)
    }

    @Test fun headingsWithASingleMarkAreHeadings() {
        for (m in "＊〜～―－~-") {
            val text = "${m}休み${m}\n山本 9日\n直美 10日\n${m}夜勤${m}\n花子 11日"
            assertEquals(text, listOf(Triple(0, 10, 0), Triple(1, 9, 0), Triple(2, 11, 1)), said(text, "山本|9|休\n直美|10|休\n花子|11|夜勤"))
        }
        assertEquals(listOf(Triple(0, 10, 1), Triple(1, 9, 0)), said("＊山本さん 9日休み＊\n＊直美さん 10日夜勤＊", "山本|9|休\n直美|10|夜勤"))
    }

    /** 文はどんな形でも来る（途中で切れた文・期間に無い日・行をまたぐ記号）: 例外を出さない。 */
    @Test fun noTextMakesTheReadingThrow() {
        for (text in listOf("山本さん 21日\n〜夜勤〜\n直美 10日", "山本さんは33以降は休み", "山本さんは319以降休み。9日は夜勤", "/9日休み、山本さん", "/", "→9日", "〜", "9日〜", "。、・", "山本さんは0日休み", "99日から3日まで休み", "9日（", "山本さんの夜勤は20日まで\n毎週水曜は休み", "山本さんは土曜と\n水曜は休み", "山本さんは12月\n15日以降は休み", "山本さんは12月\n20日までに1日休み", "山本さん\n\n9日\n〜", ""))
            for (ai in listOf("", "|||", "山本|9|休", "山本|33|休\n直美|0|夜勤", "山本|21|夜勤\n直美|10|夜勤")) {
                wishes(text, ai); rules(text, "禁止|夜勤|日勤\n回数|山本|夜勤||3\n期間|7|休|2"); AiInput.parseQuery(st, "人|山本\n日|9\n除く|夜勤", AiInput.Heard(st, text))
                AiInput.wishPrompt(st, text); AiInput.rulePrompt(st, text); AiInput.queryPrompt(st, text)
            }
    }

    /** 敬称なしの名前のすぐ後ろのかぎかっこは、その人の言葉。 */
    @Test fun aQuoteRightAfterANameIsThatPersonsWish() {
        assertEquals(listOf(Triple(1, 9, 0), Triple(1, 11, 3)), said("山本「9日休み、11日遅番がいいです」", "山本|9|休\n山本|11|遅番"))
        assertEquals(0, wishes("直美さん 「10日は夜勤希望です」\n山本「11日遅番がいいです」", "山本|10|夜勤\n直美|11|遅番").items.size)
    }

    /** 文の途中で行を変えても、1 行で書いたときと同じに読む。 */
    @Test fun aLineBreakInsideASentenceChangesNothing() {
        for (text in listOf("山本さんは\n9日と\n11日は休みで、\n12日は夜勤です", "山本さんは9日と11日は\n休みで\n12日は\n夜勤です", "山本さんは9日、\n11日は休みですが\n12日は夜勤です"))
            assertEquals(text, "Dﾃ=12 休=9,11", got(text, "山本|9|休\n山本|11|休\n山本|12|夜勤"))
        for (text in listOf("山本さんは9日から\n11日まで休み", "山本さんは9日\nから11日まで休み", "山本さんは9日〜11日\nまで休み"))
            assertEquals(text, "休=9,10,11", got(text, "山本|9|休\n山本|10|休\n山本|11|休"))
        // 日付に添えた曜日が次の行にあっても、毎週の曜日に開かない
        for (text in listOf("山本さんは9日\n水曜日は休み", "9日\n水曜\n山本さん 休み", "9日\n（水）\n山本さん 休み", "山本さんは9日\nの水曜が休み"))
            assertEquals(text, "休=9", got(text, "山本|9|休"))
        assertEquals("休=16", got("第3\n水曜は山本さんが休み", "山本|16|休"))
        assertEquals("13 日は日曜＝次の行の水曜は毎週の話", "Dﾃ=2,9,16,23,30 休=13", got("山本さん 休みは13日\n水曜日は夜勤", "山本|13|休\n山本|2|夜勤"))
        assertEquals(listOf(Triple(0, 10, 1), Triple(1, 9, 0)), said("〜12/9〜\n山本 休み\n〜12/10〜\n直美 夜勤", "山本|9|休\n直美|10|夜勤"))
        assertEquals("休=9,10", got("山本さんは9日休みたいそうです。10日\n木曜もお休みです", "山本|9|休\n山本|10|休"))
        for (text in listOf("夜勤希望は、直美\n6日と8日、山本12/9です", "夜勤希望 直美さん\n6日、8日、山本さん 9日"))
            assertEquals(text, listOf(Triple(0, 6, 1), Triple(0, 8, 1), Triple(1, 9, 1)), said(text, "直美|6|夜勤\n直美|8|夜勤\n山本|9|夜勤"))
        assertEquals(listOf(Triple(0, 8, 0), Triple(1, 6, 0)), said("休みは6日 山本\n8日 直美\n9日 花子", "山本|6|休\n直美|8|休"))
        assertEquals("前のシフトは入れない", 0, wishes("山本さん 9日 休み\n→日勤", "山本|9|休").items.size)
        assertEquals("休=9 Dﾃ=10", got("夜勤\n→山本 10日\n休み\n→山本 9日", "山本|10|夜勤\n山本|9|休").split(' ').sortedDescending().joinToString(" "))
        assertEquals("休=9 Dﾃ=4,11,18,25", got("山本さんの休みは9日\n金曜は夜勤", "山本|9|休\n山本|4|夜勤").split(' ').sortedDescending().joinToString(" "))
        assertEquals("どちらの日かは札で聞く", 0, wishes("山本さんは9日か\n10日に休みたいです", "山本|9|休\n山本|10|休").items.size)
        assertEquals(listOf(Triple(0, 9, 0), Triple(1, 9, 0)), said("山本さんも\n直美さんも9日は休みです", "山本|9|休\n直美|9|休"))
        // AI が 2 人を取り違えた行は、どこで改行しても入れない
        for (text in listOf("9日の夜勤は山本さんに\n11日の日勤は直美さんにお願いします", "山本さんは9日が\n夜勤で\n直美さんは11日が\n日勤です", "山本さんから電話で\n9日は夜勤です\n直美さんは11日は日勤です"))
            assertEquals(text, 0, wishes(text, "直美|9|夜勤\n山本|11|日勤").items.size)
        assertTrue(AiInput.wishPrompt(st, "山本さんは9日と\n11日は休み").contains("山本さんは9日と11日は休み"))
        assertTrue(AiInput.rulePrompt(st, "夜勤の次の日は\n日勤を入れない").contains("夜勤の次の日は日勤を入れない"))
    }

    /** 行ごとに書いたメモ: 日だけの行は並べた日、日の見出しは下の行の日、言い切った行はつながない。 */
    @Test fun memosWrittenOneItemPerLine() {
        for (text in listOf("山本さん 休み希望\n9日\n11日", "山本さん\n9日\n11日\n休み希望です", "山本さん 休み希望\n・9日\n・11日", "山本さんは9日\n11日は休みです"))
            assertEquals(text, "休=9,11", got(text, "山本|9|休"))
        assertEquals("休=9", got("12月1日\n9日は休み希望です。山本", "山本|9|休"))
        for (text in listOf("9日水曜\n山本さんは遅番\n直美さんは夜勤", "9日：山本さんは遅番\n直美さんは夜勤", "9日は山本さんが遅番です。直美さんは夜勤です", "9日\n山本 遅番\n直美 夜勤"))
            assertEquals(text, listOf(Triple(0, 9, 1), Triple(1, 9, 3)), said(text, "山本|9|遅番\n直美|9|夜勤"))
        assertEquals(listOf(Triple(0, 11, 0), Triple(1, 9, 0)), said("休みは\n山本 9日\n直美 11日", "山本|9|休\n直美|11|休"))
        assertEquals("直美さんの日が文に無ければ聞く", 1, wishes("山本さんは9日が遅番です\n直美さんは夜勤です", "山本|9|遅番\n直美|9|夜勤").items.size)
        assertEquals("山本さんの夜勤は20日まで\n毎週水曜は休み", AiInput.joinLines(st, "山本さんの夜勤は20日まで\n毎週水曜は休み"))
    }

    @Test fun aDayToldAsWorkIsTakenOutOfTheRest() {
        val wednesdays = "直美|2|休\n直美|9|休\n直美|16|休\n直美|23|休\n直美|30|休"
        for (tail in listOf("9日は出勤", "ただし9日は出られます", "9日は出勤できます", "9日は休まなくていいです", "9日は休みません", "9日は休みはいりません")) {
            val p = wishes("直美さんは水曜は休み。$tail", wednesdays)
            assertEquals(tail, listOf(1, 15, 22, 29), p.cells().map { it.second })
            assertEquals(tail, "文では、この日は出勤の話です", p.rejected.single().reason)
        }
        assertEquals(listOf(8, 9, 11, 12), wishes("直美さんは9日から13日まで休み。11日は出勤", (9..13).joinToString("\n") { "直美|$it|休" }).cells().map { it.second })
        // 「休まないといけない」は休みの話
        for (tail in listOf("休まないといけません", "休まなくてはいけません", "休まなければなりません"))
            assertEquals(tail, listOf(Triple(0, 8, 0)), wishes("直美さんは9日は$tail", "直美|9|休").cells())
        // 同じ日に別のシフトを言っていれば、そのシフトとして入る・聞く
        assertEquals(listOf(Triple(0, 1, 0), Triple(0, 8, 1), Triple(0, 15, 0), Triple(0, 22, 0), Triple(0, 29, 0)),
            wishes("直美さんは水曜は休み。ただし9日は夜勤", "直美|2|休\n直美|9|夜勤\n直美|16|休\n直美|23|休\n直美|30|休").cells().sortedBy { it.second })
        assertEquals("どのシフトですか？（12/9）", wishes("直美さんは水曜は休み。ただし9日は夜勤", wednesdays).rejected.single().ask!!.question)
        // 言い方の確かめ（できれば・入れない）は、その日の話だけに掛かる
        val nights = "直美|2|夜勤\n直美|9|夜勤\n直美|16|夜勤\n直美|23|夜勤\n直美|30|夜勤"
        val no = wishes("直美さんは水曜は夜勤。9日は夜勤に入れません", nights)
        assertEquals(listOf(1, 15, 22, 29), no.cells().map { it.second })
        assertEquals("佐藤 直美 12/9 Dﾃ", no.rejected.single().line)
        assertEquals(listOf(Triple(0, 8, 1)), wishes("直美さんは水曜は夜勤以外で、9日は夜勤", "直美|9|夜勤").cells())
        val sure = wishes("直美さんは土日はできれば休み、13日は必ず休み", "直美|13|休\n直美|12|休")
        assertEquals(listOf(Triple(0, 12, 0)), sure.cells())
        assertEquals("このまま入れる（7件）", sure.rejected.single().ask!!.options[0].label)
    }

    @Test fun theOnePersonExceptedFromEveryoneIsLeftOut() {
        val all = "直美|27|休\n山本|27|休\n花子|27|休"
        for (text in listOf("27日は全員休み。ただし山本さんは出勤", "27日は全員休み。山本さんだけ出勤", "27日は全員休み、山本さんは出ます", "27日は全員休み、山本さんは出勤してもらいます", "27日はみんな休み。山本さんは勤務")) {
            val p = wishes(text, all)
            assertTrue(text, p.cells().isEmpty())
            val q = p.rejected.single { it.ask != null }
            assertEquals(text, "全員 の 2 人ぶんの希望「休」として入れますか？", q.ask!!.question)
            assertEquals(text, setOf(Triple(0, 26, 0), Triple(2, 26, 0)), pickWish(text, q, 0).cells().toSet())
            assertEquals(text, "文では、この日は出勤の話です", p.rejected.single { it.ask == null }.reason)
        }
        val but = "27日は山本さん以外は休み"
        val q = wishes(but, all).rejected.single()
        assertEquals("山本昌幸以外 の 2 人ぶんの希望「休」として入れますか？", q.ask!!.question)
        assertEquals(setOf(Triple(0, 26, 0), Triple(2, 26, 0)), pickWish(but, q, 0).cells().toSet())
        // 2 日のうち 1 日だけ出勤なら、もう 1 日は休み
        assertEquals(listOf(Triple(1, 27, 0)), wishes("27日と28日は全員休み。山本さんは27日出勤", "$all\n直美|28|休\n山本|28|休\n花子|28|休").cells())
    }

    @Test fun aWeekdayAfterOrBeforeADateOpensOnlyThoseDays() {
        val after = "直美|16|休\n直美|23|休\n直美|30|休"
        for (word in listOf("10日過ぎの水曜", "15日を過ぎたら水曜", "15日過ぎてから水曜", "15日すぎの水曜", "15日より後の水曜", "15日になったら水曜", "16日以降の水曜"))
            for (ai in listOf(after, "直美|2|休\n直美|9|休\n$after"))
                assertEquals(word, listOf(15, 22, 29), wishes("直美さんは${word}は休み", ai).cells().map { it.second })
        assertEquals(listOf(22, 29), wishes("直美さんは16日過ぎは水曜休み", after).cells().map { it.second })
        assertEquals(listOf(1, 8), wishes("直美さんは15日より前の水曜は休み", "直美|2|休\n直美|9|休").cells().map { it.second })
        // 後ろの文で絞る言い方（「ただし15日まで」）は、日を選んでもらう
        for (tail in listOf("、ただし15日まで", "。15日以降でお願いします", "は上旬だけ")) {
            val text = "山本さんは水曜は休み$tail".replace("休みは上旬だけ", "上旬だけ休み")
            assertEquals(text, "どの日を希望「休」として入れますか？（入れる日をすべて選びます）", wishes(text, "山本|2|休\n山本|9|休\n山本|16|休").rejected.first { it.ask != null }.ask!!.question)
        }
    }

    @Test fun aWeekOrRangeTakenOutOfAWeekdayLeavesTheRest() {
        val rest = listOf(2, 9, 23, 30); val ai = rest.joinToString("\n") { "山本|$it|休" }
        for (t in listOf("水曜は休み、ただし第3週は除く", "水曜は休み（第3週を除く）", "水曜は第3週以外休み", "第3週以外の水曜は休み", "第3週を除く毎週水曜は休み", "水曜は休み。ただし14日から20日は除きます", "毎週水曜は休み、第3週は除く"))
            assertEquals(t, rest.map { Triple(1, it, 0) }, said("山本さんは$t", ai))
        // 除いた週の行は入れない
        wishes("山本さんは水曜は休み、ただし第3週は除く", "$ai\n山本|16|休").let { p -> assertEquals(rest.map { it - 1 }, p.cells().map { it.second }); assertEquals(1, p.rejected.size) }
        // 週だけを言い直した形は、その週の水曜だけ（週まるごとの夜勤にしない）
        for (t in listOf("水曜は休み、ただし第3週は夜勤", "水曜は休みですが、第3週は夜勤"))
            assertEquals(t, (rest.map { Triple(1, it, 0) } + Triple(1, 16, 1)).sortedBy { it.second }, said("山本さんは$t", "$ai\n山本|16|夜勤"))
    }

    @Test fun weekdaysWrittenWithOneLetterReadTheSame() {
        for (t in listOf("水・金は休み", "水、金は休み", "水金は休み", "水と金は休み", "水・金曜日は休み", "水曜と金は休み", "12月水・金は休み"))
            assertEquals(t, "休=2,4,9,11,16,18,23,25,30", got("山本さんは$t", "山本|2|休\n山本|4|休"))
        assertEquals("休=9,11", got("山本さんは9日から15日の水・金は休み", "山本|9|休\n山本|11|休"))
        assertEquals("休=12,13", got("山本さんは9日から15日の土・日は休み", "山本|12|休"))
        assertEquals("日=9,10,11,14,15,16,17,18", got("山本さんは9日から20日の月〜金は日勤", "山本|9|日勤").replace("B4", "日"))
        // 曜日ではない字（「月日」「土木」・日付の「日」・名前の中）はそのまま
        for (t in listOf("月日は未定", "9日、水は不要", "土木の用事", "10日の日、月末まで", "12日・日勤")) assertEquals(t, AiInput.joinLines(st, t))
        assertEquals("水木さんは休み", AiInput.joinLines(st.copy(staff = st.staff + com.magi.app.model.Staff("水木 花子", 0)), "水木さんは休み"))
        // ルールの入口でも、曜日の付いた決まりと読む
        assertEquals(listOf("曜日を決めずに入れる", "決まりにしない（曜日ごとの話）"), rules("土・日は夜勤の次の日を休みにする", "守る|夜勤|休").rejected.single().labels())
    }

    @Test fun aNumberOfDaysThatReadsAsADateIsAsked() {
        for (t in listOf("あと3日休みがほしい", "今月3日休みたい", "連続で3日休みたい", "続けて3日休みたい", "年末に3日休みたい", "休みを3日入れてください", "休みを3日お願いします"))
            assertEquals(t, listOf("このまま入れる", "入れない（日数の話）"), asked("山本さんは$t", "山本|3|休").labels())
        // 日付としか読めない言い方は聞かない
        for (t in listOf("3日に休みたい", "3日は休みたい", "休みを3日に入れてください", "3日休みたい", "休みを3日と9日お願いします")) assertTrue(t, (1 to 0) in wishes("山本さんは$t", "山本|3|休").let { p -> assertTrue(t, p.rejected.none { it.reason.contains("日数") }); p.cells().map { it.first to it.third } })
        // 期間の中の日数（「15日から17日の内1日」）も「のうち」と同じ
        assertEquals(listOf("12/15(火) だけ", "12/16(水) だけ", "12/17(木) だけ"), asked("山本さんは15日から17日の内1日休み", "山本|15|休").labels().take(3))
        // 書類の日付は、休む日ではない
        for (t in listOf("提出：1日", "締切は1日", "〆切：1日")) assertEquals(t, "休=9", wishes("山本さんは9日休み。$t", "山本|9|休\n山本|1|休").cells().let { c -> "休=" + c.joinToString(",") { "${it.second + 1}" } })
    }

    @Test fun aDateWhoseWeekdayIsNotOfThisCalendarIsAsked() {
        // 15 日は火曜
        for (t in listOf("15日（月）", "15日(月曜)", "12/15(月)", "15日月曜")) {
            val q = asked("山本さんは${t}は休み", "山本|15|休")
            assertEquals(t, listOf("12/15(火)", "12/14(月)", "12/21(月)", "入れない（日を言い直す）"), q.labels())
            assertEquals(t, listOf(Triple(1, 13, 0)), pickWish("山本さんは${t}は休み", q, 1).cells())
        }
        // 2 つの日とも合わなければ、1 日ずつ聞く。合う曜日・シフトの書き添えは聞かない
        assertEquals(2, wishes("山本さんは15日（月）、16日（火）は休み", "山本|15|休\n山本|16|休").rejected.size)
        for (t in listOf("15日（火）", "12/15(火)", "15日火曜", "15日")) assertEquals(t, "休=15", got("山本さんは${t}は休み", "山本|15|休"))
    }

    @Test fun aRangeThatEndsBeforeItStartsIsAsked() {
        val days = listOf("12/3〜12/5 の 3 日とも", "12/3(木) だけ", "12/4(金) だけ", "12/5(土) だけ", "入れない（日を言い直す）")
        for (t in listOf("5日から3日まで休み", "5日〜3日休み")) for (ai in listOf("山本|5|休\n山本|3|休", "山本|5|休")) {
            val q = asked("山本さんは$t", ai)
            assertEquals(t, days, q.labels()); assertEquals(t, "文の範囲は、終わりの日が始まりの日より前です", q.reason)
            assertEquals(t, listOf(2, 3, 4), pickWish("山本さんは$t", q, 0).cells().map { it.second })
        }
        // ほかの人の日・ほかの所でも言った日は、そのまま
        assertEquals(listOf(Triple(0, 3, 1)), wishes("山本さんは5日から3日まで休み。直美さんは4日夜勤", "山本|5|休\n直美|4|夜勤").cells())
        assertEquals(listOf(Triple(1, 3, 1)), wishes("山本さんは5日から3日まで休み、4日は夜勤", "山本|5|休\n山本|4|夜勤").cells())
        // 来月へまたぐ範囲は、今までどおり期間の中の日だけ
        assertEquals("休=30,31", wishes("山本さんは30日から2日まで休み", "山本|30|休").cells().let { c -> "休=" + c.joinToString(",") { "${it.second + 1}" } })
    }

    @Test fun fromIsReadInItsFormalForm() {
        for (t in listOf("9日より11日まで休み", "12月9日より12月11日まで休み", "9日より3日間休み", "9日から3日休み", "9日から3日お休みします")) assertEquals(t, "休=9,10,11", got("山本さんは$t", "山本|9|休"))
        // 端を言わない形は、「9日から休み」と同じ問い
        assertEquals("12/9〜12/31 の 23 日とも", asked("山本さんは9日より休み", "山本|9|休").labels().first())
        assertEquals("12/1〜12/9 の 9 日とも", asked("山本さんは9日より前に休みがほしい", "山本|9|休").labels().first())
        // 比べる話・並べた日から選ぶ日数は違う
        assertEquals("休=11", got("山本さんは9日より11日が休みとしていい", "山本|11|休"))
        assertEquals(3, asked("山本さんは9日10日11日から1日休み", "山本|9|休\n山本|10|休\n山本|11|休").labels().count { it.endsWith("だけ") })
    }

    @Test fun aRangeWrittenWithoutTheWordForDayIsOpened() {
        for (t in listOf("9から11まで休み", "9〜11休み", "9日朝から11日まで休み", "12/9から3日間休み", "12月9日から3日間休み", "9日から3日ほど休み", "9日から3日続けて休み", "9日から11日まで3日休み", "１２／９〜１２／１１休み"))
            assertEquals(t, "休=9,10,11", got("山本さんは$t", "山本|9|休"))
        // 日数・回数は、日付の範囲ではない
        for (t in listOf("9日は14〜16時に研修で休み", "9日休み。休みは月8〜10回")) assertEquals(t, "休=9", got("山本さんは$t", "山本|9|休"))
        assertEquals("休=16", got("山本さんは第3水曜は休み", "山本|16|休"))
        assertEquals("休=2,16", got("山本さんは第1・第3水曜は休み", "山本|2|休\n山本|16|休"))
    }

    @Test fun aDayMovedToAnotherDayIsNotTakenSilently() {
        // 「9日休みを10日休みに変更」の 9 日は、消す・変える話
        wishes("山本さんは9日休みを10日休みに変更してください", "山本|9|休\n山本|10|休").let { p ->
            assertEquals(listOf(9), p.cells().map { it.second })
            assertEquals("入れない（消す・変える話）", p.rejected.single().labels().last())
        }
        assertTrue(wishes("山本さんの9日の休みを10日に変更してください", "山本|9|休\n山本|10|休").cells().none { it.second == 8 })
    }

    @Test fun aLongWeekendIsNotOpenedToEveryWeek() {
        assertEquals("AI が読んだ 4 日とも（4〜7日）", asked("山本さんは金曜から月曜まで休み", "山本|4|休\n山本|5|休\n山本|6|休\n山本|7|休").labels().first())
        assertEquals("休=5,6,7,12,13,14,19,20,21,26,27,28", got("山本さんは毎週土曜から月曜まで休み", "山本|5|休"))
        assertEquals("日=1,2,3,4,7,8,9,10,11,14,15,16,17,18,21,22,23,24,25,28,29,30,31", got("山本さんは月曜から金曜まで日勤", "山本|1|日勤").replace("B4", "日"))
    }

    @Test fun theDayOfAnotherPersonIsNotTakenSilently() {
        // 頼んだ相手の日
        for (t in listOf("12日の夜勤は直美さんに入ってもらいます", "12日の夜勤は直美さんに出てもらいます", "12日の夜勤は直美さんにお願いします"))
            wishes("$t。山本さんは13日休み", "山本|12|夜勤\n山本|13|休").let { p -> assertEquals(t, listOf(Triple(1, 12, 0)), p.cells()); assertEquals(t, "希望「Dﾃ」も入れますか？", p.rejected.last().ask!!.question) }
        // 名前から言った形は、その人の話を足しただけ
        assertEquals(listOf(Triple(1, 8, 0), Triple(1, 9, 0), Triple(1, 10, 0), Triple(2, 9, 0)), said("山本さんは8日から10日まで休みで、花子さんは9日だけ休みです", "山本|8|休\n花子|9|休"))
        // 曜日で言った日のうち、後ろで別の人の日にした日
        wishes("山本さんは水曜は夜勤。9日だけは直美さんで", "山本|2|夜勤\n山本|9|夜勤").let { p ->
            assertEquals(listOf(1, 15, 22, 29), p.cells().filter { it.first == 1 }.map { it.second })
            assertTrue(p.rejected.any { it.line == "山本昌幸 12/9 Dﾃ" && it.labels() == listOf("このまま入れる", "入れない（消す・変える話）") })
        }
        // 「だけ」と言わない例外。「直美さんも」は足した話、「直美さんが休み」は別のシフトの話
        val ai = "山本|9|夜勤\n山本|10|夜勤\n山本|11|夜勤"
        for (t in listOf("夜勤は山本さんが9日から11日、ただし10日は直美さん", "9日から11日の夜勤は山本さん。ただし、10日は直美さんで", "9日から11日の夜勤は山本さん、ただし10日は直美さん。花子さんは12日休み"))
            wishes(t, "$ai\n直美|10|夜勤\n花子|12|休").let { p -> assertEquals(t, listOf(1 to 8, 1 to 10, 0 to 9).toSet(), p.cells().filter { it.first != 2 }.map { it.first to it.second }.toSet()); assertEquals(t, "山本昌幸 12/10 Dﾃ", p.rejected.first { it.line.startsWith("山本") }.line) }
        assertEquals(emptyList<String>(), wishes("9日から11日の夜勤は山本さん、ただし10日は直美さんも", "$ai\n直美|10|夜勤").rejected.map { it.line })
        assertEquals(emptyList<String>(), wishes("9日から11日の夜勤は山本さん、ただし10日は直美さんが休み", "$ai\n直美|10|休").rejected.map { it.line })
    }

    @Test fun aRangeOfCountsIsNotARangeOfDates() {
        // 「週2〜3日」「月に8〜10日」は日数＝決まりの入口へ案内する（3日・9日・10日の希望にしない）
        for ((t, ai) in listOf("山本さんは週2〜3日休み" to "山本|2|休\n山本|3|休", "山本さんは週に2日から3日休み" to "山本|2|休\n山本|3|休", "山本さんは月に8〜10日休み" to "山本|8|休\n山本|9|休\n山本|10|休"))
            wishes(t, ai).let { p -> assertEquals(t, emptyList<Triple<Int, Int, Int>>(), p.cells()); assertEquals(t, listOf("決まり（ルール）"), p.rejected.map { it.line }) }
        // 日付の範囲はそのまま
        for (t in listOf("山本さんは今月8〜10日休み", "山本さんは8〜10日休み", "山本さんは12月8〜10日休み", "山本さんは月に2回、8〜10日休み"))
            assertEquals(t, listOf(7, 8, 9), wishes(t, "山本|8|休\n山本|9|休\n山本|10|休").cells().map { it.second })
    }

    @Test fun twoPeopleInOneBreathShareTheWholeRange() {
        val ai = "直美|9|休\n直美|10|休\n直美|11|休\n山本|9|夜勤\n山本|10|夜勤\n山本|11|夜勤"; val all = (8..10).map { Triple(0, it, 0) } + (8..10).map { Triple(1, it, 1) }
        for (t in listOf("直美さんが9日から11日休みなので山本さんが代わりに夜勤", "直美さんが9日から11日休みで山本さんが夜勤", "9日から11日は直美さんが休みで山本さんが夜勤", "直美さんは9日、10日、11日休み、山本さんは夜勤"))
            wishes(t, ai).let { p -> assertEquals(t, all.toSet() to emptyList<String>(), p.cells().toSet() to p.rejected.map { it.line }) }
        // 別の人に掛けた日は受けない
        assertEquals(listOf(Triple(1, 8, 0), Triple(2, 9, 0), Triple(0, 9, 1)), wishes("山本さんは9日、花子さんは10日休みで直美さんが夜勤", "山本|9|休\n花子|10|休\n直美|10|夜勤").cells())
    }

    @Test fun everyRuleRowThatLacksTheSameCellIsAsked() {
        assertEquals(listOf("ベテラン", "新人"), rules("ベテランは夜勤と遅番以外を2日以上、新人は遅番以外を1日以上", "以外|ベテラン|?|夜勤|2\n以外|新人|?|遅番|1").rejected.filter { it.ask?.question == "どの期間ごとに数えますか？" }.map { it.cells!![1] })
        // 並べた 2 つのグループに掛かる「以外」のシフトを、AI が 1 つしか書かなかった
        for ((t, n) in listOf("ベテランと新人は毎週、夜勤と遅番以外を2日" to 2, "ベテランは毎週、夜勤と遅番以外を2日。新人は毎週、夜勤以外を1日" to 1))
            assertEquals(t, n, rules(t, "以外|ベテラン|毎週|夜勤|2\n以外|新人|毎週|夜勤|$n").rejected.count { it.ask?.question == "どのシフト以外の日を数えますか？" })
        assertEquals(2, rules("佐藤さんは夜勤を5回以上、日勤を6回以上", "回数|佐藤|夜勤|5|\n回数|佐藤|日勤|6|").rejected.count { it.ask?.question == "どの職員ですか？" })
    }

    @Test fun aRuleThatVanishesIsAlwaysTold() {
        // 全員・グループの「夜勤なし」は、入れ先を案内する
        for (t in listOf("みんな夜勤なしで", "新人は夜勤なし", "山本さん以外は夜勤なし", "夜勤はなしで"))
            assertEquals(t, "全員・グループの月の回数", rules(t, "回数|?|夜勤||0").rejected.single().line)
        // 別の人で書いた行を捨てたら、言った人の決まりが入っていないと知らせる
        assertEquals("文の「山本昌幸 の Dﾃ」の決まり", rules("山本さんは夜勤なし", "回数|花子|夜勤||0").rejected.single().line)
        // 並べたシフトの 1 つしか無い行
        for (t in listOf("山本さんは夜勤と遅番をそれぞれ5回まで", "山本さんは夜勤も遅番も5回まで")) rules(t, "回数|山本|夜勤||5").let { p -> assertEquals(t, 1, p.items.size); assertEquals(t, "文の「山本昌幸 の Cｵ」の決まり", p.rejected.single().line) }
        assertEquals(0, rules("山本さんは夜勤と遅番をそれぞれ5回まで", "回数|山本|夜勤||5\n回数|山本|遅番||5").rejected.size)
        // 日・曜日の「なし」と、尋ねる話は、全員の回数の話ではない
        for (t in listOf("9日は夜勤なし", "土日は夜勤なし", "夜勤なし？")) assertTrue(t, rules(t, "回数|?|夜勤||0").rejected.none { it.line == "全員・グループの月の回数" })
    }

    @Test fun aRaisedOrLoweredCountOffersTheCountAfter() {
        fun first(text: String, ai: String) = rules(text, ai).rejected.single().ask!!.options.map { it.label }
        for (ai in listOf("回数|山本|夜勤||8", "回数|山本|夜勤|8|", "回数|山本|夜勤|6|6", "回数|山本|夜勤|6|8"))
            assertTrue(ai, first("山本さんの夜勤を月6回から8回に増やして", ai).any { it.startsWith("8 回以上") || it == "下限を 8 回" })
        assertEquals("8 回以上（下限）", first("山本さんの夜勤を月6回から8回に増やして", "回数|山本|夜勤|6|6")[0])
        assertEquals("6 回まで（上限）", first("山本さんの夜勤を月8回から6回に減らして", "回数|山本|夜勤|8|8")[0])
        // 「2、3回」は 2〜3 回。逆さに書いた行は、文の順を 1 枚目に聞く
        assertEquals("2" to "3", (rules("山本さんの夜勤は月に2、3回にしてください", "回数|山本|夜勤|2|3").items.single() as AiInput.RuleDraft.StaffRange).let { it.lo to it.hi })
        assertEquals("2〜3 回", first("山本さんの夜勤は月に2、3回にしてください", "回数|山本|夜勤|3|2")[0])
    }

    /** [3.727.170] 「7日に2回まで」「半月で2回まで」は月の回数ではない＝月の回数として入れてよいかを聞く。「月に2回まで」は聞かない。 */
    @Test fun timesInAFewDaysAreNotTakenAsTimesInAMonth() {
        for (text in listOf("山本さんの遅番は7日に2回まで", "山本さんの遅番は10日で2回まで", "山本さんの遅番は半月で2回まで", "山本さんの遅番は半月に2回まで", "山本さんの遅番は2か月に2回まで", "山本さんの遅番は14日ごとに2回まで")) {
            val p = rules(text, "回数|山本|遅番||2")
            assertEquals(text, "山本昌幸 の Cｵ を、月の回数として入れますか？", p.rejected.single().ask!!.question)
            assertTrue(text, p.items.isEmpty())
        }
        for (text in listOf("山本さんの遅番は月に2回まで", "山本さんの遅番は1か月に2回まで", "山本さんの遅番は1ヶ月に2回まで"))
            assertEquals(text, listOf("" to "2"), rules(text, "回数|山本|遅番||2").items.map { (it as AiInput.RuleDraft.StaffRange).let { r -> r.lo to r.hi } })
    }

    /** [3.727.171] 「12、13の土日」「12/9〜20の土日」の数は日付・期間＝ほかの週の土日へ開かない。 */
    @Test fun theDatesNamedBeforeAWeekdayAreTheOnlyDays() {
        assertEquals("休=12,13", got("山本さん 12、13の土日は休み", "山本|12|休\n山本|13|休"))
        for (range in listOf("12/9〜20", "12/9〜12/20", "12/9-20", "12/9から12/20", "9〜20")) assertEquals(range, "休=12,13,19,20", got("山本さん ${range}の土日は休み", "山本|12|休"))
        assertEquals("休=9,23", got("山本さん 水曜は9と23が休み", "山本|23|休"))
        assertEquals("休=9,10", got("山本さん 12/9 水曜日・12/10 木曜日 休み", "山本|10|休"))
        // 「2、3休みたい」は 2〜3 日間とも読める＝黙って足さない
        assertEquals("希望「休」も入れますか？", wishes("山本さん2、3休みたい", "山本|2|休").rejected.single().ask!!.question)
    }

    /** [3.727.171] 曜日の並びから外した日・出勤と言った日は、足さない。 */
    @Test fun daysTakenOutOfAWeekdayListStayOut() {
        val noWed = (1..31).filter { d -> (d + 1) % 7 in 1..5 && d % 7 != 2 }.joinToString(",")
        for (text in listOf("山本さん 平日は日勤、ただし水曜は除く", "山本さん 水曜以外の平日は日勤")) assertEquals(text, "B4=$noWed", got(text, "山本|1|日勤\n山本|3|日勤"))
        assertEquals("休=5,12,19,26", got("山本さん 土日は休み。日曜は出られます", "山本|5|休"))
        assertEquals("休=2,16,23,30", got("山本さん 水曜は休みですが、9日は会議があるので出勤します", "山本|2|休\n山本|9|休"))
        assertEquals("どのシフトですか？", asked("山本さん 9日は会議があるので出勤します", "山本|9|休").ask!!.question)
    }

    /** [3.727.171] 「順に」で並べた人は、並べた日を 1 日ずつ。 */
    @Test fun peopleInOrderTakeOneDayEach() {
        val three = listOf(Triple(0, 9, 0), Triple(1, 10, 0), Triple(2, 11, 0)); val rows = "直美|9|休\n山本|10|休\n花子|11|休"
        for (text in listOf("直美さん、山本さん、花子さんの順に9日、10日、11日休み", "直美→山本→花子の順で9日から11日まで1人ずつ休み")) assertEquals(text, three, said(text, rows))
        assertEquals("AI が 1 人ぶんしか返さないときは、残りの人を聞く", 1, wishes("直美さんと山本さんは順番に9日と10日休み", "直美|9|休").rejected.size)
    }

    /** [3.727.171] 並べた日の 1 つを後ろで言い直したら、その日だけ聞く。謝ってから言い直した日は、後の日。 */
    @Test fun oneOfTheListedDaysSaidAgainIsAsked() {
        wishes("山本さん 9日、10日、11日休み。10日は夜勤でお願いします", "山本|9|休\n山本|10|休\n山本|11|休").let { p ->
            assertEquals(listOf(Triple(1, 8, 0), Triple(1, 10, 0)), p.cells().sortedBy { it.second })
            assertEquals("Dﾃ（夜勤）", p.rejected.single().labels()[0])
        }
        assertEquals("休=10", got("山本さん 9日休み。ごめんなさい、10日でした。", "山本|9|休\n山本|10|休"))
        assertEquals("休=9,10", got("山本さん 9日休み。すみません、10日もです", "山本|9|休\n山本|10|休"))
        // 「8日から9日にかけての夜勤」は 1 回の夜勤かもしれない
        assertEquals("希望「Dﾃ」も入れますか？", wishes("山本さん 8日から9日にかけての夜勤をお願いします", "山本|8|夜勤").rejected.single().ask!!.question)
    }

    /** [3.727.171] 日数の数は日付にしない。見出し「希望休」「休み…」はシフトの見出し。 */
    @Test fun countsAreNotDatesAndRestTitlesAreTitles() {
        assertEquals("休=9,10", got("山本さん 公休8日のうち、9日と10日を希望", "山本|9|休\n山本|10|休"))
        assertEquals("休=9,10,17,18", got("山本さんの休みは全部で4日、9日、10日、17日、18日です", "山本|9|休\n山本|10|休\n山本|17|休\n山本|18|休"))
        assertEquals(listOf(Triple(0, 9, 0), Triple(0, 11, 1), Triple(1, 10, 0), Triple(1, 12, 1)),
            said("希望休 9日直美、10日山本。夜勤 11日直美、12日山本", "直美|9|休\n山本|10|休\n直美|11|夜勤\n山本|12|夜勤"))
        // 見出しと違うシフトの行は、入れずに聞く
        assertEquals(listOf(Triple(1, 9, 0)), wishes("希望休 9日直美、10日山本。夜勤 11日直美、12日山本", "直美|9|夜勤\n山本|10|休").let { p -> assertTrue(p.rejected.isNotEmpty()); p.cells() })
    }
}
