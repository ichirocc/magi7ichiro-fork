package com.magi.app.ui

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Range
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 端末内 AI の出力の照合と検査（[AiInput]、3.727.141）。AI の出力は信用しない＝通るのは実在する職員・シフト・日・範囲内の数だけ。 */
class AiInputTest {
    private val st = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-31",
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("夜勤", "Dﾃ", "", ""), Shift("日勤A", "Aｱ", "", "")),
        groups = listOf(Group("G", "G")),
        staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 0), Staff("佐藤 花子", 0)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1)), groupShiftApt = listOf(listOf("", "", "")),
        schedule = List(3) { List(31) { 0 } }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )

    @Test fun wishesAreMatchedAndBadLinesRejected() {
        val out = """
            山本|3|休
            山本昌幸|12/10|夜勤
            山本さん|１２月２４日|Ｄﾃ
            佐藤|5|休
            田中|5|休
            山本|32|休
            山本|11/3|休
            佐藤 直美|7|早番
            説明: 以上です
        """.trimIndent()
        val p = AiInput.parseWishes(st, out)
        assertEquals(listOf(Triple(1, 2, 0), Triple(1, 9, 1), Triple(1, 23, 1)), p.items.map { Triple(it.staff, it.day, it.shift) })
        // 「佐藤」は 2 人に当たる・田中はいない・32 日と 11 月は期間外・早番は無い（縦棒の無い行は数えない）
        assertEquals(5, p.rejected.size)
        assertTrue(p.rejected.any { it.line.startsWith("佐藤|5") && it.reason.contains("職員") })
    }

    @Test fun weekdaySuffixIsAcceptedAndOneCharacterNamesAreNot() {
        val p = AiInput.parseWishes(st, "山本|12/24(木)|休\n山|5|休")
        assertEquals(listOf(Triple(1, 23, 0)), p.items.map { Triple(it.staff, it.day, it.shift) })
        assertEquals(1, p.rejected.size)
    }

    @Test fun vocabularyHasNamesFamilyNamesAndShifts() {
        val v = AiInput.vocabulary(st)
        assertTrue(v.containsAll(listOf("佐藤 直美", "佐藤", "直美", "山本昌幸", "夜勤", "Dﾃ", "休み", "休")))
        assertEquals(v.size, v.toSet().size)
        assertTrue(v.size <= AiInput.MAX_VOCAB)
    }

    @Test fun oneCharacterKanjiSlipIsMatchedOnlyWhenUnique() {
        // 山本昌幸 を「山元昌幸」と聞き違えても 1 文字違いが 1 人だけなら拾う。佐藤 直美／佐藤 花子 に 1 文字ずつ近い「佐藤直子」は拾わない
        assertEquals(1, AiInput.matchStaff(st, "山元昌幸"))
        assertEquals(null, AiInput.matchStaff(st, "佐藤直子"))
        assertTrue(AiInput.editDistanceAtMostOne("福澤俊陽", "福沢俊陽"))
        assertTrue(!AiInput.editDistanceAtMostOne("福澤俊陽", "福沢俊洋"))
    }

    @Test fun blankSideKeepsTheCurrentRange() {
        assertEquals("3" to "3", AiInput.mergeRange(com.magi.app.model.Range("3", "5"), "", "3"))
        assertEquals("2" to "5", AiInput.mergeRange(com.magi.app.model.Range("3", "5"), "2", ""))
        assertEquals("" to "4", AiInput.mergeRange(null, "", "4"))
        // 読み取りでも今の値で埋め、埋めた結果が下限＞上限なら捨てる
        val withRange = st.copy(staffRange = mapOf("1,1" to com.magi.app.model.Range("3", "5")))
        val p = AiInput.parseRules(withRange, "回数|山本|夜勤||4\n回数|山本|夜勤||2")
        assertEquals(listOf(AiInput.RuleDraft.StaffRange(1, 1, "3", "4", "回数|山本|夜勤||4", saidLo = "", saidHi = "4")), p.items)
        assertEquals(1, p.rejected.size)
    }

    @Test fun weeksAreResolvedAndQueryParsed() {
        // 2026-12-01 は火曜＝月曜始まりで第 1 週は 12/1〜12/6、第 3 週は 12/14〜12/20
        assertEquals("12/14〜12/20で柳", AiInput.resolveWeeks(st, "第三週で柳"))
        assertEquals("12/7〜12/13", AiInput.resolveWeeks(st, "第2週"))
        val p = AiInput.parseQuery(st, "探す|全員|12/14|12/20|休、夜勤")
        assertEquals(emptyList<AiInput.Rejected>(), p.rejected)
        val q = p.items.single()
        assertEquals(listOf(0, 1, 2), q.staff)
        assertEquals(13..19, q.days)
        assertEquals(setOf(0, 1), q.exclude)
        assertTrue(AiInput.parseQuery(st, "探す|田中|12/14|12/20|休").rejected.single().reason.contains("見つかりません"))
    }

    /** 聞き返し（3.727.147）: 読めない欄ごとに 1 問、答えを入れた行は同じ読み取りで通る。 */
    @Test fun missingFieldsAreAskedOneByOneUntilTheLineParses() {
        // 日が ? → 日にちの数（12 月の中なので 1〜31）→ シフトが欠けた行 → シフトの札
        var r = AiInput.parseWishes(st, "山本|?|休").rejected.single()
        assertEquals(AiInput.Ask(1, "何日ですか？", AiInput.AskType.NUMBER, min = 1, max = 31, unit = "日", of = AiInput.NumberOf.DAY), r.ask)
        assertEquals(listOf(2), AiInput.parseWishes(st, AiInput.fill(r, "3")).items.map { it.day })
        r = AiInput.parseWishes(st, "佐藤|5").rejected.single()   // 佐藤は 2 人＝職員を聞く。佐藤の 2 人が先に並ぶ
        assertEquals(0 to AiInput.AskType.CHOICE, r.ask!!.slot to r.ask!!.type)
        assertEquals(listOf("佐藤 直美", "佐藤 花子", "山本昌幸"), r.ask!!.options.map { it.value })
        r = AiInput.parseWishes(st, AiInput.fill(r, "佐藤 花子")).rejected.single()   // 欠けていたシフトを ? で埋めて聞く
        assertEquals(2, r.ask!!.slot)
        assertEquals(listOf("休", "Dﾃ", "Aｱ"), r.ask!!.options.map { it.value })
        val w = AiInput.parseWishes(st, AiInput.fill(r, "Dﾃ")).items.single()
        assertEquals(Triple(2, 4, 1), Triple(w.staff, w.day, w.shift))
        // 同じ人・同じ日の重なりは聞き返さない
        assertEquals(null, AiInput.parseWishes(st, "山本|3|休\n山本|3|休").rejected.single().ask)
    }

    @Test fun ruleQuestionsCoverEveryKind() {
        val p = AiInput.parseRules(st, "ほか|1|2\n禁止|Dﾃ\n期間|7|休|?\n回数|山本|Dﾃ||\n以外|G|来週|休|1")
        assertEquals(5, p.rejected.size)
        val (kind, seq, period, range, free) = p.rejected
        assertEquals(listOf("禁止", "守る", "間隔", "期間", "回数", "以外", "全員"), kind.ask!!.options.map { it.value })
        assertEquals(2 to AiInput.AskType.CHOICE, seq.ask!!.slot to seq.ask!!.type)
        assertEquals(AiInput.Ask(3, "7 日の中に 休 を何回以上？", AiInput.AskType.NUMBER, min = 1, max = 7, unit = "回"), period.ask)
        assertEquals(4 to 31, range.ask!!.slot to range.ask!!.max)
        assertEquals(listOf("毎週", "第1週", "第2週", "第3週", "第4週", "第5週"), free.ask!!.options.map { it.value })
        assertEquals(AiInput.RuleDraft.Forbidden(listOf("Dﾃ", "Aｱ"), "禁止|Dテ|Aｱ"), AiInput.parseRules(st, AiInput.fill(seq, "Aｱ")).items.single())
        assertEquals(AiInput.RuleDraft.StaffRange(1, 1, "", "4", "回数|山本|Dテ||4"), AiInput.parseRules(st, AiInput.fill(range, "4")).items.single())
        assertEquals(AiInput.RuleDraft.FreeDay(0, "第3週", listOf("休"), 1, "以外|G|第3週|休|1"), AiInput.parseRules(st, AiInput.fill(free, "第3週")).items.single())
        // 種類を答えると、残りの欄を同じ形で読み直す
        assertEquals("期間", AiInput.fill(kind, "期間").substringBefore('|'))
    }

    @Test fun unreadableQueryIsAskedFromTheTarget() {
        var r = AiInput.parseQuery(st, "わかりません").rejected.single()
        assertEquals(listOf("全員", "G"), r.ask!!.options.take(2).map { it.value })
        r = AiInput.parseQuery(st, AiInput.fill(r, "G")).rejected.single()
        assertEquals(2, r.ask!!.slot)
        r = AiInput.parseQuery(st, AiInput.fill(r, "14")).rejected.single()
        r = AiInput.parseQuery(st, AiInput.fill(r, "10")).rejected.single()   // 終了が開始より前＝聞き直す
        assertTrue(r.reason.contains("前"))
        val q = AiInput.parseQuery(st, AiInput.fill(r, "20")).items.single()
        assertEquals(13..19, q.days)
        assertEquals(emptySet<Int>(), q.exclude)
    }

    @Test fun rulesAreValidated() {
        val out = """
            禁止|Dﾃ|Aｱ
            禁止|Dﾃ|早番
            期間|7|休|2
            期間|7|休|9
            回数|山本|夜勤|2|4
            回数|山本|Dﾃ|5|2
            回数|山本昌幸|Aｱ||3
            ほか|1|2
        """.trimIndent()
        val p = AiInput.parseRules(st, out)
        assertEquals(4, p.items.size)
        assertEquals(AiInput.RuleDraft.Forbidden(listOf("Dﾃ", "Aｱ"), "禁止|Dﾃ|Aｱ"), p.items[0])
        assertEquals(AiInput.RuleDraft.Period(7, "休", 2, "期間|7|休|2"), p.items[1])
        assertEquals(AiInput.RuleDraft.StaffRange(1, 1, "2", "4", "回数|山本|夜勤|2|4"), p.items[2])
        assertEquals(AiInput.RuleDraft.StaffRange(1, 2, "", "3", "回数|山本昌幸|Aｱ||3"), p.items[3])
        assertEquals(4, p.rejected.size)
    }

    @Test fun freeDayRulesAreValidated() {
        val out = """
            以外|Gグループ|第三週|休、Dﾃ|1
            以外|G|12/14 〜 12/20|夜勤|2
            以外|柳|毎週|休|1
            以外|G|来週|休|1
            以外|G|第3週|早番|1
            以外|G|第3週|休|8
        """.trimIndent()
        val p = AiInput.parseRules(st, out)
        assertEquals(listOf(
            AiInput.RuleDraft.FreeDay(0, "第3週", listOf("休", "Dﾃ"), 1, "以外|Gグループ|第三週|休、Dﾃ|1"),
            AiInput.RuleDraft.FreeDay(0, "12/14〜12/20", listOf("Dﾃ"), 2, "以外|G|12/14 〜 12/20|夜勤|2"),
        ), p.items)
        assertEquals(4, p.rejected.size)
    }

    /** 全員がそろう日（3.727.156）: 「全員」の行を読み、日数が無ければ「何日以上？」と聞き返す。 */
    @Test fun allHandsRulesAreValidated() {
        val out = """
            全員|Gグループ|第三週|休み|1
            全員|G|12/14 〜 12/20|休、Dﾃ|?
            全員|G|第3週|1
            全員|G|来週|休|1
        """.trimIndent()
        val p = AiInput.parseRules(st, out)
        assertEquals(listOf(AiInput.RuleDraft.AllHands(0, "第3週", listOf("休"), 1, "全員|Gグループ|第三週|休み|1")), p.items)
        assertEquals(3, p.rejected.size)
        val ask = p.rejected[0].ask!!
        assertEquals(AiInput.AskType.NUMBER, ask.type)
        assertEquals(4, ask.slot)
        assertEquals(7, ask.max)
        assertTrue(AiInput.rulePrompt(st, "第3週は全員出勤します").contains("全員|"))
        assertEquals("全員がそろう日（できるだけ守る）: G の全員が 第3週 に 休 以外の日を 1 日以上", AiInput.describe(st, p.items[0]))
    }

    /** AI による分析の事実（3.727.148）: 今月タブの結論と、違反が集まる職員・日。ログの行は残りの字数に足す。 */
    @Test fun analysisFactsUseTheAnalysisResults() {
        val ui = UiState(
            hasResult = true, engineRan = true, bestHard = 2, startDate = "2026-12-01",
            breakdown = emptyBreakdown + mapOf("covU" to 2, "c1" to 3),
            staffNames = listOf("佐藤 直美", "山本昌幸", "佐藤 花子"),
            violationCells = mapOf("1,2" to "c1", "1,3" to "c1", "0,3" to "c1"),
            needViolations = mapOf("1,3" to "covU", "1,4" to "covU"),
        )
        val f = AiInput.analysisFacts(ui, "[I] V6Port: shifts=10\n[W] UnifiedCheck: 合計=5 | HARD=2")
        assertTrue(f, f.contains("・必須違反: 人員不足 2"))
        assertTrue(f, f.contains("・要調整: 期間の制約 3"))
        assertTrue(f, f.contains("違反が多い職員: 山本昌幸さん 2件、佐藤 直美さん 1件"))
        assertTrue(f, f.contains("違反が多い日: 12/4(金) 3件"))
        assertTrue(f, f.trimEnd().endsWith("[W] UnifiedCheck: 合計=5 | HARD=2"))
        assertTrue(!f.contains("V6Port"))
        assertTrue(f.length <= AiInput.MAX_LOG_CHARS)
    }

    /** 思考誘導（3.727.150）: 候補は MAGI の順（必須が集まる日 → 直し方 → 見落とし → 表）、AI は番号で選ぶだけ。 */
    @Test fun nextStepsFollowMagiOrderAndAiPicksByNumber() {
        val ui = UiState(
            hasResult = true, engineRan = true, bestHard = 2, startDate = "2026-12-01",
            breakdown = emptyBreakdown + mapOf("covU" to 2),
            staffNames = listOf("佐藤 直美", "山本昌幸", "佐藤 花子"),
            needViolations = mapOf("1,3" to "vio-covU", "2,3" to "vio-covU"),
        )
        val steps = AiInput.nextSteps(ui, st, listOf(com.magi.app.v6.OversightCheck.Finding.LongRun(1, 7, 0, 1)))
        assertEquals(listOf(
            AiInput.NextAction.ShowDay(3), AiInput.NextAction.FindFix, AiInput.NextAction.ShowStaff(1, 0), AiInput.NextAction.ViewTable,
        ), steps.map { it.action })
        assertEquals(listOf("12/4(金) を勤務表で見る", "直し方を探す", "山本昌幸さんの連勤を見る", "表で全体を見る"), steps.map { it.label })
        assertEquals("必須違反のうち 2件がこの日に集まっています", steps[0].why)
        assertEquals(1 to "12/4に集まっています。\n山本さんの連勤に注意", AiInput.parseGuide("番号：２\n理由: 12/4に集まっています。\n助言: 山本さんの連勤に注意", steps.size))
        assertEquals(null, AiInput.parseGuide("番号: 9\n理由: …", steps.size))
        assertEquals(null, AiInput.parseGuide("12/4 です", steps.size))
    }

    @Test fun oversightFindingsReadAsJapanese() {
        val lines = AiInput.oversightLines(st, listOf(
            com.magi.app.v6.OversightCheck.Finding.LongRun(1, 7, 0, 1),
            com.magi.app.v6.OversightCheck.Finding.ThinDay(3, 0, 1),
            com.magi.app.v6.OversightCheck.Finding.LongRun(9, 7, 0, 1),   // いない職員は出さない
        ))
        assertEquals(listOf("最長の連勤: 山本昌幸さん 7日（12/1〜12/7）。全員の中央値は 1日", "勤務の人数が少ない日: 12/4(金) 0人（日ごとの中央値 1人）"), lines)
    }

    @Test fun summarySentencesWithUnknownNumbersOrPeopleAreDropped() {
        val facts = "・必須違反: 人員不足 2人\n・違反が多い職員: 山本昌幸さん 2件"
        val out = "必須違反が2人残りました。12/4に5人足りません。\n佐藤 花子さんを見直してください。山本昌幸さんの勤務を見直してください。"
        val (text, dropped) = AiInput.groundedSummary(out, facts, listOf("佐藤 花子", "山本昌幸"))!!
        assertEquals("必須違反が2人残りました。\n山本昌幸さんの勤務を見直してください。", text)
        assertEquals(2, dropped)
        assertEquals(null, AiInput.groundedSummary("3件です。", facts, emptyList()))
    }

    @Test fun summarySourceKeepsOnlyResultLinesWithinTheLimit() {
        val log = (listOf("状態: 10名/31日 ・ 必須=3", "[I] V6Port: shifts=10", "[W] UnifiedCheck: 合計=449 | HARD=3") +
            List(500) { "[I] 残存分析: もう直せない c3n 1件 #$it" }).joinToString("\n")
        val s = AiInput.summarySource(log)
        assertTrue(s.startsWith("状態: 10名"))
        assertTrue(!s.contains("V6Port"))
        assertTrue(s.length <= AiInput.MAX_LOG_CHARS)
    }

    @Test fun valuesNotInTheSpokenTextAreAskedBackNotTrusted() {
        // 職員の抜けを AI が全員ぶん並べた: 1 問にまとめて職員を聞く（文に名前が無いので札は名簿の順）
        val all = "佐藤 直美|12|休\n山本昌幸|12|休\n佐藤 花子|12|休"
        var p = AiInput.parseWishes(st, all, AiInput.Heard(st, "12日は休みでお願いします"))
        assertTrue(p.items.isEmpty())
        val r = p.rejected.single()
        assertEquals(0, r.ask!!.slot); assertEquals("職員が文にありません", r.reason)
        // 名前のある人の行だけ通し、同じ日・シフトに並べた他の人は聞かずに捨てる
        p = AiInput.parseWishes(st, all, AiInput.Heard(st, "山本さんは12日に休み"))
        assertEquals(listOf(1), p.items.map { it.staff })
        assertTrue(p.rejected.all { it.ask == null } && p.rejected.size == 2)
        // 日を作った: 日を聞く。文に出た日（漢数字も）を札に。2 日以上あれば「とも」の札も付ける（「か」で並べた日は 1 日ずつが先）
        val day = AiInput.parseWishes(st, "山本|12|休", AiInput.Heard(st, "山本さんは三日か4日に休み")).rejected.single().ask!!
        assertEquals(AiInput.WHOLE, day.slot); assertEquals(listOf("12/3(木)", "12/4(金)", "文の 2 日とも（3・4日）"), day.options.map { it.label })
        // 「か」で並べた日から選んだ行は「どちらか」だけ済み（選んだ日が答え＝もう一度は聞かない。打ち消しは続けて確かめる）
        assertEquals("確e|山本昌幸|12/3|休\n確e|山本昌幸|12/4|休", day.options.last().value)
        val neg = AiInput.Heard(st, "山本さんは3日か4日は夜勤以外で", check = false)
        assertEquals("希望「Dﾃ」として入れますか？", AiInput.parseWishes(st, "確e|山本昌幸|12/3|夜勤", neg).rejected.single().ask!!.question)
        val either = AiInput.Heard(st, "山本さんは3日か4日のどちらかに休み", check = false)
        assertEquals(1, AiInput.parseWishes(st, "確e|山本昌幸|12/3|休", either).items.size)
        assertEquals("どの日を希望「休」として入れますか？", AiInput.parseWishes(st, "山本昌幸|12/3|休", either).rejected.single().ask!!.question)
        // 答えを入れた行は文と照らさない（答えは文に無くてよい）
        val filled = AiInput.parseWishes(st, AiInput.fill(r, "佐藤 花子"), AiInput.Heard(st, "12日は休みでお願いします", check = false))
        assertEquals(listOf(Triple(2, 11, 0)), filled.items.map { Triple(it.staff, it.day, it.shift) })
    }

    @Test fun ruleAndQueryFieldsAreCheckedAgainstTheText() {
        // 回数を作った: 空欄に戻して上限を聞く
        val range = AiInput.parseRules(st, "回数|山本|Dﾃ|2|5", AiInput.Heard(st, "山本さんの夜勤は多くても")).rejected.single()
        assertEquals(4, range.ask!!.slot)
        // シフトを作った: 聞き返し、文に出たシフト（夜勤）を札の先頭に
        val seq = AiInput.parseRules(st, "禁止|Dﾃ|Aｱ", AiInput.Heard(st, "夜勤のあとはだめ")).rejected.single()
        assertEquals(2, seq.ask!!.slot); assertEquals("シフトが文にありません", seq.reason)
        assertEquals("Dﾃ", seq.ask!!.options.first().value); assertEquals(1, seq.ask!!.lead)
        // 文にある値はそのまま通る（2週間＝14日、異体字・敬称つきの名前）
        assertEquals(1, AiInput.parseRules(st, "期間|14|休|4", AiInput.Heard(st, "2週間の中に休みを4回以上")).items.size)
        // 対象を作った: 対象を聞く
        val q = AiInput.parseQuery(st, "探す|全員|12/14|12/20|", AiInput.Heard(st, "14日から20日に空いている日")).rejected.single()
        assertEquals(1, q.ask!!.slot)
    }

    @Test fun theDaySearchAsksWhenTheSentenceDoesNotExcludeTheShift() {
        fun ask(text: String, ai: String) = AiInput.parseQuery(st, ai, AiInput.Heard(st, text))
        fun pick(text: String, r: AiInput.Rejected, n: Int) = AiInput.parseQuery(st, AiInput.fill(r, r.ask!!.options[n].value), AiInput.Heard(st, text, check = false))
        // この入口が探すのは「○○以外にできる日」だけ＝「夜勤に入れる日」を、黙って夜勤以外の日で答えない
        for (text in listOf("山本さんが14日から20日で夜勤に入れる日", "山本さんが14日から20日で夜勤が取れる日")) for (ai in listOf("探す|山本|14|20|夜勤", "探す|山本|14|20|")) {
            val q = ask(text, ai).rejected.single()
            assertEquals(text, "Dﾃ 以外にできる日を探しますか？", q.ask!!.question)
            assertEquals(text, setOf(1), pick(text, q, 0).items.single().exclude)
            assertTrue(text, pick(text, q, 1).rejected.single().reason.contains("以外にできる日"))
        }
        for (text in listOf("山本さんが14日から20日で夜勤以外にできる日", "山本さんが夜勤じゃない日、14日から20日", "夜勤の無い日、山本さん、14日から20日", "山本さんが夜勤を除いて14日から20日で空いている日"))
            assertEquals(text, 1, ask(text, "探す|山本|14|20|夜勤").items.size)
        // 並べて言った 2 人目・2 つ目のシフトは聞く（1 枚目は文のとおり）
        "山本さんと佐藤直美さんが14日から20日で休みと夜勤以外にできる日".let { text ->
            val q = ask(text, "探す|山本|14|20|夜勤").rejected.single()
            assertEquals("どのシフト以外にできる日を探しますか？", q.ask!!.question)
            val w = pick(text, q, 0).rejected.single()
            assertEquals("誰について探しますか？" to "佐藤 直美・山本昌幸（いっしょに）", w.ask!!.question to w.ask!!.options.first().label)
            assertEquals(listOf(0, 1) to setOf(0, 1), pick(text, w, 0).items.single().let { it.staff.sorted() to it.exclude })
        }
        // 「以外」で除いた人は対象にしない。別の人の「以外」は混ぜない
        assertEquals("誰について探しますか？", ask("山本さん以外で14日から20日に夜勤以外にできる日", "探す|山本|14|20|夜勤").rejected.single().ask!!.question)
        assertEquals(1, ask("山本さんが14日から20日で夜勤以外にできる日、佐藤直美さんが1日から7日で休み以外にできる日", "探す|山本|14|20|夜勤").items.size)
    }

    @Test fun spokenNumbersAndVariantKanjiAreRecognised() {
        assertTrue(AiInput.numbersIn("十二日と二十四日、2週間、三十日").containsAll(listOf(12, 24, 2, 14, 30)))
        assertEquals(AiInput.fold("福澤俊陽"), AiInput.fold("福沢俊陽"))
    }

    @Test fun namesThatDifferOnlyByAVariantCharacterAreNotMixedUp() {
        // 名簿に異体字だけが違う 2 人: 書いた字どおりの人に当て、どちらとも取れる書き方は決めない（＝札で聞く。札の値は名簿の名前そのもの）
        val two = st.copy(staff = listOf(Staff("テスト髙", 0), Staff("テスト高", 0)), schedule = List(2) { List(31) { 0 } })
        assertEquals(1, AiInput.matchStaff(two, "テスト高さん"))
        assertEquals(0, AiInput.matchStaff(two, "テスト髙"))
        assertEquals(null, AiInput.matchStaff(two, "テスト"))
        val p = AiInput.parseWishes(two, "テスト高|3|休", AiInput.Heard(two, "テスト高さんは3日に休み"))
        assertEquals(listOf(Triple(1, 2, 0)), p.items.map { Triple(it.staff, it.day, it.shift) })
        // 1 人だけなら、音声の字（高）で名簿の字（髙）に当てる
        assertEquals(0, AiInput.matchStaff(two.copy(staff = two.staff.take(1), schedule = List(1) { List(31) { 0 } }), "テスト高"))
    }

    @Test fun theAnswerToADayQuestionNamesWhoWasSearched() {
        val found = listOf(com.magi.app.v6.DayFinder.DayResult(0, listOf(com.magi.app.v6.DayFinder.Cell(1, com.magi.app.v6.DayFinder.Kind.ALREADY, 1))))
        fun head(label: String) = AiInput.describeDays(st, AiInput.DayQuery(label, listOf(1), 0..0, setOf(0)), found).lineSequence().first()
        // 「さん」を付けるのは職員だけ（職員が 1 人だけのグループを「G グループさん」と呼ばない）
        assertEquals("山本昌幸さんを 休 以外 にできる日: 1日", head("山本昌幸"))
        assertEquals("Gグループの全員を 休 以外 にできる日: 1日", head("Gグループ"))
        assertEquals("全員を 休 以外 にできる日: 1日", head("全員"))
    }

    @Test fun spokenDayWordsAndShiftSynonymsAreResolvedBeforeTheAi() {
        assertTrue(AiInput.resolveDays(st, "福澤さんはクリスマスに休み").contains("25日"))
        assertEquals("山本さんは13日に夜勤", AiInput.resolveDays(st, "山本さんは12日、いや13日に夜勤"))
        assertTrue(AiInput.resolveDays(st, "3日から5日まで有給", expandRanges = true).contains("3日、4日、5日"))
        assertTrue(AiInput.resolveDays(st, "第3週の月曜日に休み").contains("14日"))   // 12/1 は火曜＝第 3 週は 12/14〜
        assertTrue(AiInput.resolveDays(st, "月末と大晦日").startsWith("31日と31日"))
        // 言い直す前の日は文に無いものとして扱う
        assertTrue(12 !in AiInput.Heard(st, "12日、いや13日").numbers)
        assertEquals(0, AiInput.matchShift(st, "公休"))
        assertTrue(AiInput.Heard(st, "公休をください").shift(st, 0))
        assertEquals(null, AiInput.matchShift(st, "有休"))   // 有給のシフトが無い
        assertTrue(AiInput.resolveDays(st, "2週間に1回は夜勤").startsWith("14日間に1回"))
        assertTrue(2 !in AiInput.Heard(st, "2週間に1回は夜勤").numbers)
        assertEquals(AiInput.RuleDraft.Forbidden(listOf("Dﾃ", "Aｱ"), "禁止|Dﾃ（夜勤）|Aｱ（3日の並びなら）"),
            AiInput.parseRules(st, "禁止|Dﾃ（夜勤）|Aｱ（3日の並びなら）").items.single())
    }

    @Test fun listedDaysAndMisplacedRuleCellsAreRecovered() {
        // AI が「12日と13日」の 12 日だけを書いた: 文に並んだ 13 日も同じ人・シフトで足す
        val p = AiInput.parseWishes(st, "山本|12|休", AiInput.Heard(st, "山本さんは12日と13日に休み"))
        assertEquals(listOf(11, 12), p.items.map { it.day })
        // 回数の文を「期間」で書いた: 回数として読み直す（「2から5」は下限と上限）
        assertEquals(AiInput.RuleDraft.StaffRange(1, 1, "2", "5", "期間|山本|夜勤|2から5"), AiInput.parseRules(st, "期間|山本|夜勤|2から5").items.single())
        // 日数の欄にシフト: 日数を聞く
        assertEquals(1, AiInput.parseRules(st, "期間|休み|2").rejected.single().ask!!.slot)
        // 「以外」の行を「期間」で、シフトを 2 つの欄に分けて書いた
        assertEquals(AiInput.RuleDraft.FreeDay(0, "第2週", listOf("Dﾃ", "Aｱ"), 3, "期間|G|第2週|夜勤|Aｱ|以外|3"),
            AiInput.parseRules(st, "期間|G|第2週|夜勤|Aｱ|以外|3").items.single())
        // 以外のシフトの欄に数: 最低日数とみなしシフトを聞く
        assertEquals(3, AiInput.parseRules(st, "以外|G|毎週|2").rejected.single().ask!!.slot)
    }

    @Test fun readItemsCanBeEditedFieldByField() {
        val w = AiInput.parseWishes(st, "山本|12|休").items.single()
        val e = AiInput.wishEdits(st, w)
        assertEquals(listOf("職員", "日", "シフト"), e.map { it.label })
        val fixed = AiInput.parseWishes(st, AiInput.fill(e[1].r, "15")).items.single()
        assertEquals(Triple(1, 14, 0), Triple(fixed.staff, fixed.day, fixed.shift))
        val r = AiInput.parseRules(st, "期間|7|休|2").items.single()
        val re = AiInput.ruleEdits(st, r)
        assertEquals(listOf("日数", "シフト", "最低回数"), re.map { it.label })
        assertEquals(AiInput.RuleDraft.Period(14, "休", 2, "期間|14|休|2"), AiInput.parseRules(st, AiInput.fill(re[0].r, "14")).items.single())
    }

    @Test fun namesWithParenthesesAreKeptAndEditsCarryOnlyWhatWasSaid() {
        // 括弧つきの名前（同姓を括弧で分けた職員・括弧つきのグループ）は括弧ごと照らす（札で選んだ名前が「見つかりません」に戻らない）
        val paren = st.copy(groups = listOf(Group("新人(1年目)", "NE")), staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸(A)", 0), Staff("山本昌幸(B)", 0)))
        val q = AiInput.parseWishes(paren, "山本|24|休", AiInput.Heard(paren, "山本さんは24日休み")).rejected.single()
        assertEquals(listOf("山本昌幸(A)", "山本昌幸(B)"), q.ask!!.options.take(2).map { it.label })
        assertEquals(listOf(2), AiInput.parseWishes(paren, AiInput.fill(q, "山本昌幸(B)"), AiInput.Heard(paren, "山本さんは24日休み", check = false)).items.map { it.staff })
        val g = AiInput.parseRules(paren, "以外|?|毎週|夜勤|2", AiInput.Heard(paren, "新人は毎週、夜勤以外を2日以上")).rejected.single()
        assertEquals("新人(1年目)", g.ask!!.options.first().label)
        assertEquals(1, AiInput.parseRules(paren, AiInput.fill(g, g.ask!!.options.first().value), AiInput.Heard(paren, "新人は毎週、夜勤以外を2日以上", check = false)).items.size)
        // ［直す］の行は言った側の数だけを持つ（今の設定の下限を、直した先の職員・シフトへ持ち越さない）
        val now = st.copy(staffRange = mapOf("1,1" to Range("4", "5")))
        val r = AiInput.parseRules(now, "回数|山本|夜勤||6").items.single() as AiInput.RuleDraft.StaffRange
        assertEquals("4" to "6", r.lo to r.hi)
        assertEquals(listOf("回数", "山本昌幸", "Dﾃ", "", "6"), AiInput.ruleEdits(now, r).first().r.cells)
    }

    /** 札の値は記号・名前そのもの＝押した札のシフト・人に決まる（大小・全角半角・空白だけ違う組でも、つなぎの字が入った記号でも）。 */
    @Test fun aPressedCardDecidesExactlyWhatItShows() {
        val s = st.copy(shifts = listOf(Shift("公休", "休", "", "", ShiftRole.Rest), Shift("日勤", "D", "", ""), Shift("短日勤", "d", "", ""), Shift("遅番", "／", "", ""), Shift("日夜", "日/夜", "", ""), Shift("有給", "・", "", "")),
            groupShift = listOf(List(6) { 1 }), groupShiftApt = listOf(List(6) { "" }), staff = listOf(Staff("佐藤 花子", 0), Staff("山本昌幸", 0), Staff("佐藤花子", 0)))
        for (k in s.shifts.indices) assertEquals(k, AiInput.matchShift(s, s.shifts[k].kigou))
        for (i in s.staff.indices) assertEquals(i, AiInput.matchStaff(s, s.staff[i].name))
        // どちらとも決まらない書き方（全角の Ｄ・全角の空白）は、先頭に決めずに聞く
        assertEquals(null, AiInput.matchShift(s, "Ｄ")); assertEquals(null, AiInput.matchStaff(s, "佐藤　花子"))
        // 希望: 押した札のシフトが入る
        val text = "山本さんは9日お願いします"
        val q = AiInput.parseWishes(s, "山本|9|?", AiInput.Heard(s, text)).rejected.single()
        assertEquals(s.shifts.map { it.kigou }, q.ask!!.options.map { it.value }.sortedBy { v -> s.shifts.indexOfFirst { it.kigou == v } })
        for (o in q.ask!!.options) assertEquals(o.label, listOf(o.value), AiInput.parseWishes(s, AiInput.fill(q, o.value), AiInput.Heard(s, text, check = false)).items.map { s.shifts[it.shift].kigou })
        // ルール: いくつも選ぶ札（「、」でつないで来る）も、記号の中の字では切らない
        assertEquals(listOf("／", "日/夜", "D"), AiInput.splitShifts(s, "／、日/夜、D")); assertEquals(listOf("D", "休"), AiInput.splitShifts(s, "D/休"))
        assertEquals(listOf("／", "日/夜"), (AiInput.parseRules(s, "以外|G|毎週|／、日/夜|1").items.single() as AiInput.RuleDraft.FreeDay).kigou)
        // 全角・半角だけが違う記号・名前でも、押した札のほうになる（欄の字は半角に寄せて読むので、書いたまま残す）
        val w = s.copy(shifts = listOf(Shift("公休", "休", "", "", ShiftRole.Rest), Shift("日勤", "D", "", ""), Shift("遅番", "Ｄ", "", "")), groupShift = listOf(List(3) { 1 }), groupShiftApt = listOf(List(3) { "" }),
            staff = listOf(Staff("佐藤 花子", 0), Staff("佐藤　花子", 0)))
        for (i in 0..1) for (k in 1..2) for (bar in listOf("|", "｜")) AiInput.parseWishes(w, listOf(w.staff[i].name, "9", w.shifts[k].kigou).joinToString(bar)).items.single().let { assertEquals("$i $k $bar", i to k, it.staff to it.shift) }
    }

    /** まったく同じ名前の職員は、札を押しても決められない＝聞かずに入れない（写真・CSV の取込と同じ理由）。 */
    @Test fun aNameTwoPeopleShareIsNotTakenForTheFirst() {
        val s = st.copy(staff = listOf(Staff("佐藤 花子", 0), Staff("山本昌幸", 0), Staff("佐藤 花子", 0)))
        for (ai in listOf("佐藤 花子|9|休", "佐藤|9|休", "花子さん|9|休")) AiInput.parseWishes(s, ai, AiInput.Heard(s, "佐藤花子さんは9日休み")).let { p ->
            assertEquals(ai, 0 to listOf<Pair<String, AiInput.Ask?>>(AiInput.SAME_NAME to null), p.items.size to p.rejected.map { it.reason to it.ask })
        }
        assertEquals(AiInput.SAME_NAME, AiInput.parseRules(s, "回数|佐藤 花子|夜勤||4", AiInput.Heard(s, "佐藤花子さんの夜勤は月4回まで")).rejected.single().reason)
        assertEquals(AiInput.SAME_NAME, AiInput.parseQuery(s, "探す|佐藤 花子|12/1|12/7|").rejected.single().reason)
        // ほかの人を聞く札には、選べない名前を出さない
        assertEquals(listOf("山本昌幸"), AiInput.parseWishes(s, "田中|9|休").rejected.single().ask!!.options.map { it.label })
        assertEquals(1, AiInput.parseWishes(s, "山本|9|休").items.size)
    }

    /** ［直す］の問いで登録しない札を選んだら、元の行も一覧から外す（チェックつきのまま残って登録されない）。直す先が決まらないだけなら残す。 */
    @Test fun decliningWhileEditingTakesTheOldRowAway() {
        val old = AiInput.parseRules(st, "回数|山本|夜勤|2|4").items.single()
        val text = "山本さんの夜勤は月に2回から4回"
        fun again(line: String) = AiInput.parseRules(st, line, AiInput.Heard(st, text, check = false))
        val r = AiInput.ruleEdits(st, old).first { it.label == "下限" }.r
        val q = again(AiInput.fill(r, "6")).rejected.single()
        val no = q.ask!!.options.last()
        assertEquals("決まりにしない", no.label)
        assertTrue(AiInput.dropsOld(again(AiInput.fill(q, no.value)), no.value))
        val yes = q.ask!!.options.first()
        assertTrue(AiInput.dropsOld(again(AiInput.fill(q, yes.value)), yes.value))
        assertTrue(!AiInput.dropsOld(again(AiInput.fill(r, "6")), "6") && !AiInput.dropsOld(null, no.value))
    }

    /** 生成の失敗は理由ごとに次の行動が分かる文にする（理由の分からない一律の文にしない）。 */
    @Test fun generationFailuresNameTheCause() {
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.BUSY).contains("混み合って"))
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.BATTERY_QUOTA, 90_000).contains("約 2 分"))
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.BATTERY_QUOTA, 1_500).contains("約 2 秒"))
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.BATTERY_QUOTA).contains("しばらく"))
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.BACKGROUND_BLOCKED).contains("前面"))
        assertTrue(AiInput.failMessage(AiInput.GenAiCode.REQUEST_TOO_LARGE).contains("上限"))
        assertEquals(AI_UNAVAILABLE, AiInput.failMessage(AiInput.GenAiCode.NOT_AVAILABLE))
        assertTrue(AiInput.failMessage(15).contains("コード 15"))
    }
}
