package com.magi.app.ui

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.ui.AiInput.Ask
import com.magi.app.ui.AiInput.AskType
import com.magi.app.ui.AiInput.Option
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 声の答えの照合（[AiAnswer]）。1 つに決まらない答えは選ばない。 */
class AiAnswerTest {
    private fun state(start: String, end: String, days: Int) = MagiState(
        startDate = start, endDate = end,
        shifts = listOf(Shift("公休", "休", "", "", ShiftRole.Rest), Shift("有給", "有", "", ""), Shift("夜勤", "Dﾃ", "", ""), Shift("日勤", "Aｱ", "", "")),
        groups = listOf(Group("柳", "柳"), Group("桐", "桐")),
        staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 0), Staff("佐藤 花子", 0), Staff("福澤 一郎", 0)),
        use2Patterns = false, groupShift = List(2) { listOf(1, 1, 1, 1) }, groupShiftApt = List(2) { List(4) { "" } },
        schedule = List(4) { List(days) { 0 } }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )
    private val st = state("2026-12-01", "2026-12-31", 31)
    private val across = state("2026-12-16", "2027-01-15", 31)
    private val shifts = st.shifts.map { Option("${it.kigou}（${it.name}）", it.kigou) }
    private val who = Ask(0, "どの職員ですか？", AskType.CHOICE, st.staff.map { Option(it.name, it.name) })
    private val shift = Ask(2, "どのシフトですか？", AskType.CHOICE, shifts)
    private val several = Ask(3, "どのシフトを除きますか？", AskType.MULTI, shifts)
    private val day = AiInput.dayAsk(st, 1, "何日ですか？")
    private val dayAcross = AiInput.dayAsk(across, 1, "何日ですか？")

    private fun one(a: Ask, said: String, s: MagiState = st) = AiAnswer.hear(s, a, said)?.single()

    @Test fun staffIsPickedByFullOrPartOfTheName() {
        for (said in listOf("佐藤花子", "佐藤 花子さんです", "花子さん", "えっと、花子さんでお願いします。")) assertEquals(said, "佐藤 花子", one(who, said))
        assertEquals("山本昌幸", one(who, "山本さん"))
        assertEquals("福澤 一郎", one(who, "福沢さん"))
        assertEquals("1 文字違い", "山本昌幸", one(who, "山元昌幸"))
    }

    @Test fun answersThatDoNotSettleOnOneCardAreNotTaken() {
        for (said in listOf("佐藤さん", "佐藤直美さんか山本さん", "山本さんじゃない", "いや、山本さん、花子さん", "田中さん", "山本さんと鈴木さん", "", "はい")) assertNull(said, AiAnswer.hear(st, who, said))
        for (said in listOf("夜勤以外", "夜勤明け", "夜勤か日勤", "早番")) assertNull(said, AiAnswer.hear(st, shift, said))
    }

    @Test fun shiftIsPickedByNameSymbolOrSynonym() {
        assertEquals(listOf("Dﾃ", "Dﾃ", "Aｱ", "休", "休", "有", "有"), listOf("夜勤です", "Dテ", "日勤", "休みで", "公休", "有給休暇", "年休").map { one(shift, it) })
    }

    @Test fun severalShiftsAreAllPickedOrNoneIs() {
        assertEquals(listOf("有", "休", "Dﾃ"), AiAnswer.hear(st, several, "有給と休みと夜勤"))
        assertEquals(listOf("有", "休"), AiAnswer.hear(st, several, "有、休"))
        assertNull(AiAnswer.hear(st, several, "有給と早番"))
        assertNull(AiAnswer.hear(st, several, "夜勤じゃなくて日勤"))
    }

    @Test fun dayIsOneNumberInThePeriod() {
        assertEquals(listOf("12", "12", "12", "20"), listOf("12日です", "十二日", "12月12日", "二十日").map { one(day, it) })
        for (said in listOf("11月12日", "32日", "12日と13日", "12日以外", "12日か", "2週間")) assertNull(said, AiAnswer.hear(st, day, said))
    }

    @Test fun dayCardsAcrossMonthsMatchByDateAndWeekday() {
        assertEquals("1/5", one(dayAcross, "1月5日", across))
        assertEquals("1/5", one(dayAcross, "5日です", across))
        assertEquals("12/24", one(dayAcross, "12月24日の木曜日", across))
        assertNull("曜日が合わない", AiAnswer.hear(across, dayAcross, "24日金曜日"))
        assertNull(AiAnswer.hear(across, dayAcross, "12月5日"))
        assertNull(AiAnswer.hear(across, dayAcross, "20日から22日"))
    }

    @Test fun countsAcceptOnlyTheWordsOfTheQuestion() {
        val min = Ask(3, "月に何回以上ですか？（下限）", AskType.NUMBER, min = 0, max = 31, unit = "回")
        assertEquals(listOf("3", "3", "3"), listOf("3回", "三回以上です", "3").map { one(min, it) })
        for (said in listOf("3回まで", "3回未満", "2、3回", "3回か4回", "40回", "3日")) assertNull(said, AiAnswer.hear(st, min, said))
        assertEquals("14", one(Ask(1, "何日の中で数えますか？", AskType.NUMBER, min = 1, max = 31, unit = "日"), "2週間"))
    }

    @Test fun otherCardsMatchByAWeekOrAPartOfTheLabel() {
        val period = Ask(1, "どの期間ごとに数えますか？", AskType.CHOICE, listOf("毎週", "第1週", "第2週", "第3週").map { Option(it, it) })
        assertEquals(listOf("第3週", "第2週", "毎週"), listOf("第三週", "2週目", "毎週です").map { one(period, it) })
        val kind = Ask(0, "どの種類のルールですか？", AskType.CHOICE, listOf(Option("並びの禁止", "禁止"), Option("続けたい並び（できるだけ守る）", "守る"), Option("シフトの間隔", "間隔")))
        assertEquals("間隔", one(kind, "間隔です"))
        assertNull(AiAnswer.hear(st, kind, "並び"))
        val days = Ask(AiInput.WHOLE, "山本昌幸 の「休」は何日ですか？", AskType.CHOICE, listOf(Option("AI が読んだ 2 日とも（12/3・12/5）", "all"), Option("12/3(木)", "a"), Option("12/5(土)", "b")))
        assertEquals(listOf("all", "a"), listOf("全部です", "3日").map { one(days, it) })
        assertNull(AiAnswer.hear(st, days, "3日とも"))
    }

    @Test fun recognitionPrefersTheWordsOfTheQuestion() {
        val w = AiAnswer.words(st, who)
        assertTrue(w.containsAll(listOf("佐藤 花子", "佐藤", "花子")))
        assertEquals(w.size, w.toSet().size)
        assertTrue(AiAnswer.words(st, day).isEmpty())
    }
}
