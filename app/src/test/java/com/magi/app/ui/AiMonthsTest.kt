package com.magi.app.ui

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 月の名前を付けた日・曜日の希望（[AiMonths]）: 別の月の話を今の月の日に入れない。月をまたぐ勤務表では、言った月の日だけに入れる。 */
class AiMonthsTest {
    private fun table(from: String, to: String) = MagiState(
        startDate = from, endDate = to,
        shifts = listOf(Shift("休み", "休", "", "", ShiftRole.Rest), Shift("夜勤", "Dﾃ", "", ""), Shift("日勤", "B4", "", ""), Shift("遅番", "Cｵ", "", "")),
        groups = listOf(Group("ベテラン", "V"), Group("新人", "N")),
        staff = listOf(Staff("佐藤 直美", 0), Staff("山本昌幸", 0), Staff("佐藤 花子", 1)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1, 1), listOf(1, 0, 1, 1)), groupShiftApt = List(2) { List(4) { "" } },
        schedule = List(3) { List(31) { 0 } }, wishes = emptyMap(), staffRange = emptyMap(), needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(), cons3mn = emptyList(),
        cons41 = emptyList(), cons42 = emptyList(),
    )
    /** 1 か月の表。2026-12-01 は火曜、水曜は 2・9・16・23・30 日。 */
    private val month = table("2026-12-01", "2026-12-31")
    /** 月をまたぐ表。水曜は 12/16・23・30 と 1/6・13。 */
    private val turning = table("2026-12-16", "2027-01-15")

    /** AI の行（「直 9 休」を「/」で並べる。日は AI が書いた形のまま）。 */
    private fun rows(ai: String) = ai.split("/ ").filter { it.isNotBlank() }.joinToString("\n") { r -> r.trim().split(" ").let { (i, j, k) -> "${mapOf("直" to "佐藤 直美", "山" to "山本昌幸").getValue(i)}|${j.replace('-', '/')}|$k" } }
    /** 読み取りの結果: 聞かずに入る希望（「直 休 9,10」）、断った行・案内（✕）、問い（？）。 */
    private fun read(st: MagiState, text: String, ai: String, today: String? = null): List<String> {
        val p = AiInput.parseWishes(st, rows(ai), AiInput.Heard(st, text, today = today?.let(LocalDate::parse)))
        val d0 = LocalDate.parse(st.startDate)
        fun day(j: Int) = d0.plusDays(j.toLong()).let { if (st === month) "${it.dayOfMonth}" else "${it.monthValue}/${it.dayOfMonth}" }
        return p.items.groupBy { it.staff to it.shift }.map { (at, ws) -> "${"直山花"[at.first]} ${st.shifts[at.second].kigou} ${ws.map { it.day }.sorted().joinToString(",", transform = ::day)}" }.sorted() +
            p.rejected.map { r -> if (r.ask != null) "？${r.ask!!.question}" else "✕" + (Regex("「([^」]*)」は今のデータの期間の外です").find(r.reason)?.groupValues?.get(1) ?: r.line) }
    }

    @Test fun aNumberBeyondTwelveIsNotAMonth() {
        // 書きまちがいの「28月末」を月と読むと、後ろの日に付ける印が別の月の印と重なって落ちていた
        for (t in listOf("28月末山本は16日が休み。直美さんは8日は日勤、花子は30日(水)は夜勤", "28月末山本は16日が休み、直美さんは14日が休み、花子さんは31日が休み", "28月の希望です。山本さんは16日が休み"))
            assertEquals(t, "山 休 16", read(month, t, "山 16 休").first())
    }

    @Test fun daysOfAnotherMonthAreRefusedAndNotPutIntoThisMonth() {
        for ((text, ai, out) in listOf(
            Triple("直美さんは1月9日は休み", "直 9 休", "1月9日"), Triple("直美さんは1月の水曜は休み", "直 9 休/ 直 16 休", "1月の水曜"), Triple("直美さんは一月の水曜は休み", "直 9 休", "1月の水曜"),
            Triple("直美さんは1月から水曜は休み", "直 2 休/ 直 9 休", "1月の水曜"), Triple("直美さんは1月の第2水曜は休み", "直 9 休", "1月の第2水曜"), Triple("直美さんは1月の上旬は休み", "直 1 休/ 直 2 休", "1月の上旬"),
            Triple("直美さんは1月末は休み", "直 31 休", "1月末"), Triple("直美さんは1/9〜11休み", "直 9 休/ 直 10 休/ 直 11 休", "1/9〜11"), Triple("直美さんは1月の間は水曜は休み", "直 9 休", "1月の水曜"), Triple("直美さんは1月いっぱい休み", "直 2 休", "1月")))
            assertEquals(text, listOf("✕$out"), read(month, text, ai))
        // 月の名前は、後ろに続けて並べた日・題の下の行・次の人にも効く
        assertEquals(listOf("✕1月9日", "✕1月10日"), read(month, "1月の希望\n直美さん 9日休み\n山本さん 10日夜勤", "直 9 休/ 山 10 夜勤"))
        assertEquals(listOf("✕1月9日", "✕1月10日"), read(month, "直美さんは1月9日、山本さんは10日が休み", "直 9 休/ 山 10 休"))
        assertEquals(listOf("✕1月9日(土)と10日(日)"), read(month, "直美さんは1月9日(土)と10日(日)は休み", "直 9 休/ 直 10 休"))
    }

    @Test fun theDaysOfThisMonthBesideAnotherMonthGoIn() {
        assertEquals(listOf("直 休 28,29,30,31", "✕1月1日〜1月3日"), read(month, "直美さんは12月28日から1月3日まで休み", "直 28 休/ 直 29 休/ 直 30 休/ 直 31 休"))
        for (text in listOf("直美さんは9日休み。1月は5日休み", "直美さんは9日休み、1月は5日が休み", "12月の希望です。直美さんは9日休み。1月は5日休み")) assertEquals(text, listOf("直 休 9", "✕1月5日"), read(month, text, "直 9 休/ 直 5 休"))
        assertEquals(listOf("直 休 5,6,12,13,19,20,26,27", "✕1月の土日"), read(month, "直美さんは12月の土日は休み、1月の土日は夜勤", "直 5 休/ 直 6 休/ 直 5 夜勤"))
        assertEquals(listOf("直 休 31"), read(month, "直美さんは12月末は休み", "直 31 休"))
        // 片方の端だけが別の月なら、今の月の日はしぼらない
        for (text in listOf("直美さんは1月末まで水曜は休み", "直美さんは11月から水曜は休み", "直美さんは12月いっぱい水曜は休み", "直美さんは年内いっぱい水曜は休み", "直美さんは年内の水曜は休み")) assertEquals(text, listOf("直 休 2,9,16,23,30"), read(month, text, "直 9 休"))
        // 「1月いっぱい」は、1 月だけか 1 月末までかが決まらない
        assertEquals(listOf("？どの日を希望「休」として入れますか？（入れる日をすべて選びます）"), read(month, "直美さんは1月いっぱい水曜は休み", "直 2 休/ 直 9 休/ 直 16 休/ 直 23 休/ 直 30 休"))
    }

    @Test fun aMonthInTheReasonOrOnThePaperIsNotTheMonthOfTheDay() {
        for (text in listOf("直美さんは1月は忙しいので12日は休み", "直美さんは1月から産休に入ります。12日は休み", "直美さんは1月10日に説明会があります。12日は休み", "直美さんは6月生まれなので12日は休み", "直美さんは1月の旅行の準備で12日は休み", "提出日11月20日 直美さんは12日休み"))
            assertEquals(text, listOf("直 休 12"), read(month, text, "直 12 休"))
        assertEquals(listOf("直 休 2,9,16,23,30"), read(month, "直美さんは1月の試験のため、水曜は休み", "直 9 休"))
    }

    @Test fun aDayAfterAnotherMonthIsAskedUnlessItsWeekdayTells() {
        val ask = "？希望「Dﾃ」として入れますか？"
        for (text in listOf("直美さんは1月9日は休み、10日は夜勤", "直美さんは1月9日は休みです。10日は夜勤です")) assertEquals(text, listOf("✕1月9日", ask), read(month, text, "直 9 休/ 直 10 夜勤"))
        // 12 月 10 日は木曜、1 月 10 日は日曜
        assertEquals(listOf("直 Dﾃ 10", "✕1月9日"), read(month, "直美さんは1月9日は休み。12月10日は夜勤", "直 9 休/ 直 10 夜勤"))
        assertEquals(listOf("✕1月9日(土)"), read(month, "1月の希望です。直美さんは9日(土)休み", "直 9 休"))
        assertEquals(listOf("？希望「休」として入れますか？"), read(month, "1月の希望です。直美さんは9日(水)休み", "直 9 休"))
    }

    @Test fun nextMonthIsReadFromTheDayItIsSaid() {
        // 12 月の表を 11 月に作っていれば「来月」は 12 月。12 月に言えば 1 月＝今の月に入れない
        val text = "来月の希望です。直美さんは9日休み"
        assertEquals(listOf("直 休 9"), read(month, text, "直 9 休"))
        assertEquals(listOf("直 休 9"), read(month, text, "直 9 休", today = "2026-11-20"))
        assertTrue(read(month, text, "直 9 休", today = "2026-12-23").none { it.startsWith("直") })
    }

    @Test fun inATableOverTwoMonthsTheMonthChoosesTheDays() {
        for ((text, ai, out) in listOf(
            Triple("直美さんは1月の水曜は休み", "直 1-6 休/ 直 1-13 休", listOf("直 休 1/6,1/13")), Triple("直美さんは1月に入ったら水曜は休み", "直 1-6 休/ 直 1-13 休", listOf("直 休 1/6,1/13")),
            Triple("直美さんは12月は水曜、1月は木曜が休み", "直 12-16 休/ 直 1-7 休", listOf("直 休 12/16,12/23,12/30,1/7,1/14")), Triple("直美さんは12月20日と5日は休み", "直 12-20 休/ 直 1-5 休", listOf("直 休 12/20,1/5")),
            Triple("直美さんは12月の第3水曜は休み", "直 12-16 休", listOf("直 休 12/16")), Triple("直美さんは1月上旬の水曜は休み", "直 1-6 休", listOf("直 休 1/6")), Triple("直美さんは年明けの水曜は休み", "直 1-6 休/ 直 1-13 休", listOf("直 休 1/6,1/13")),
            Triple("直美さんは1月9日と20日は休み", "直 1-9 休/ 直 1-20 休", listOf("直 休 1/9", "✕1月20日")), Triple("直美さんは12月の5日は休み", "直 1-5 休", listOf("✕12月5日")), Triple("直美さんは2月の水曜は休み", "直 1-6 休", listOf("✕2月の水曜"))))
            assertEquals(text, out, read(turning, text, ai))
        // 「12月いっぱい」「12月の間」「年内」は 12 月だけ（1 月の水曜を足さない）
        for (text in listOf("12月いっぱい水曜は休み", "12月いっぱいは水曜休み", "12月の間は水曜休み", "12月の間、水曜は休み", "12月中は水曜は休み", "12月のうち、水曜は休み", "年内いっぱい水曜は休み", "年内は水曜休み", "12月いっぱいまで水曜は休み"))
            assertEquals(text, listOf("直 休 12/16,12/23,12/30"), read(turning, "直美さんは$text", "直 12-16 休/ 直 12-23 休/ 直 12-30 休"))
        assertEquals(listOf("？佐藤 直美 の「休」は何日ですか？"), read(turning, "直美さんは1月いっぱい水曜は休み", "直 1-6 休/ 直 1-13 休"))
        // 1 つの題（「1月の希望です」）は、期間ぜんぶの呼び名かもしれない＝月で分けない。2 つ並べた題は分ける
        assertEquals(listOf("直 休 12/16,12/23,12/30,1/6,1/13"), read(turning, "1月の希望です。直美さんは水曜休み", "直 12-16 休"))
        assertEquals(listOf("直 Dﾃ 1/6,1/13", "直 休 12/16,12/23,12/30"), read(turning, "【12月】直美さんは水曜休み\n【1月】直美さんは水曜夜勤", "直 12-16 休/ 直 1-6 夜勤"))
    }

    @Test fun monthsSaidTogetherEachTakeTheDaysAfterThem() {
        for (text in listOf("直美さんは12月と1月の水曜は休み", "直美さんは12月も1月も水曜は休み", "直美さんは12月、1月の水曜は休み", "直美さんは12、1月の水曜は休み", "12月と1月は直美さんが水曜休み", "直美さんは12月の水曜と1月の水曜は休み")) {
            assertEquals(text, listOf("直 休 2,9,16,23,30", "✕1月の水曜"), read(month, text, "直 2 休"))
            assertEquals(text, listOf("直 休 12/16,12/23,12/30,1/6,1/13"), read(turning, text, "直 12-16 休"))
        }
        assertEquals(listOf("直 休 2,9,16,23,30"), read(month, "直美さんは11月と12月の水曜は休み", "直 2 休"))
        assertEquals(listOf("直 休 9", "✕1月9日"), read(month, "直美さんは12月と1月の9日は休み", "直 9 休"))
        assertEquals(listOf("直 休 1/9", "✕12月9日"), read(turning, "直美さんは12月と1月の9日は休み", "直 1-9 休"))
        assertEquals(listOf("✕1月の水曜", "✕2月の水曜"), read(month, "直美さんは1月と2月の水曜は休み", "直 2 休/ 直 9 休"))
        // 「12月か1月」は、月をまたぐ表なら日を選んでもらう。「今月と来月」は、言った日が決まらないので聞く
        assertEquals(listOf("？どの日を希望「休」として入れますか？（入れる日をすべて選びます）"), read(turning, "直美さんは12月か1月の水曜に休みたい", "直 12-16 休/ 直 1-6 休"))
        assertEquals(listOf("？希望「休」として入れますか？"), read(month, "直美さんは今月と来月の水曜は休み", "直 2 休"))
    }
}
