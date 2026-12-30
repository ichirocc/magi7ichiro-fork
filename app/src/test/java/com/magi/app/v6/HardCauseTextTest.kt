package com.magi.app.v6

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HardCauseTextTest {
    @Test fun namesEveryKindAcrossDays() {
        val cores = listOf(
            HardCauses.Core(listOf(
                HardCauses.Cause(HardCauses.Kind.WISH, 0, 9, 1, -1),
                HardCauses.Cause(HardCauses.Kind.NEED, -1, 8, 2, 1),
                HardCauses.Cause(HardCauses.Kind.FORBIDDEN_SEQ, -1, -1, -1, 0),
            ), minimal = true),
            HardCauses.Core(listOf(HardCauses.Cause(HardCauses.Kind.PIN, 1, 0, 0, -1), HardCauses.Cause(HardCauses.Kind.OUTSIDE, 1, -1, -1, -1)), minimal = false),
        )
        val out = HardCauseText.lines(cores, staff = { listOf("佐藤", "山田")[it] }, shift = { listOf("休", "有", "Dﾃ")[it] },
            day = { "10/${it + 1}" }, seq = { "Dﾃ→Aｱ" })
        assertEquals(listOf(
            "#1: 希望 佐藤 10/10=有 ・ 必要人数 10/9 Dﾃ 1人 ・ 禁止の並び Dﾃ→Aｱ",
            "#2（最小か未確認）: 手動固定 山田 10/1=休 ・ 担当外・拡張希望の禁止 山田",
        ), out)
    }

    @Test fun blocksSplitTheHeadlineDayFromOtherDays() {
        val cores = listOf(
            HardCauses.Core(listOf(
                HardCauses.Cause(HardCauses.Kind.WISH, 0, 9, 1, -1),
                HardCauses.Cause(HardCauses.Kind.FORBIDDEN_SEQ, -1, -1, -1, 0),
                HardCauses.Cause(HardCauses.Kind.NEED, -1, 8, 2, 1),
                HardCauses.Cause(HardCauses.Kind.NEED, -1, 9, 0, 1),
                HardCauses.Cause(HardCauses.Kind.NEED, -1, 9, 2, 2),
            ), minimal = true),
            HardCauses.Core(listOf(HardCauses.Cause(HardCauses.Kind.WISH, 0, 0, 2, -1), HardCauses.Cause(HardCauses.Kind.WISH, 0, 1, 0, -1)), minimal = false),
            HardCauses.Core(listOf(HardCauses.Cause(HardCauses.Kind.WISH, 0, 0, 2, -1), HardCauses.Cause(HardCauses.Kind.PIN, 1, 0, 0, -1),
                HardCauses.Cause(HardCauses.Kind.OUTSIDE, 1, -1, -1, -1)), minimal = true),
        )
        val out = HardCauseText.blocks(cores, staff = { listOf("佐藤", "山田")[it] }, shift = { listOf("休", "有", "Dﾃ")[it] },
            day = { "10/${it + 1}" }, seq = { "Dﾃ→休" })
        assertEquals(listOf(
            Triple("10/10 の必要人数を満たせない", listOf(
                "希望: 佐藤 10/10=有", "必要人数: 休 1人 ・ Dﾃ 2人", "別の日の必要人数: 10/9 Dﾃ 1人", "禁止の並び: Dﾃ→休", HARD_CAUSE_CROSS_DAY_NOTE), true),
            Triple("佐藤さんの希望・固定が両立しない", listOf("希望: 佐藤 10/1=Dﾃ ・ 佐藤 10/2=休"), false),
            Triple("希望・固定が両立しない", listOf("希望: 佐藤 10/1=Dﾃ", "手動固定: 山田 10/1=休", "担当外・拡張希望の禁止: 山田"), true),
        ), out.map { Triple(it.title, it.lines, it.minimal) })
        // 1 件ずつが元の原因を持つ＝札のどの 1 件からも直す所を決められる（順は種類ごと、種類の中は元の順）。
        assertEquals(cores.map { c -> c.causes.toSet() }, out.map { b -> b.groups.flatMap { g -> g.items.map { it.cause } }.toSet() })
        assertEquals(listOf("休 1人" to cores[0].causes[3], "Dﾃ 2人" to cores[0].causes[4]), out[0].groups[1].items.map { it.text to it.cause })
    }

    @Test fun headlineDayTieGoesToTheLaterDay() {
        val core = HardCauses.Core(listOf(HardCauses.Cause(HardCauses.Kind.NEED, -1, 3, 0, 1), HardCauses.Cause(HardCauses.Kind.NEED, -1, 4, 0, 1)), minimal = true)
        val b = HardCauseText.blocks(listOf(core), staff = { "$it" }, shift = { "休" }, day = { "10/${it + 1}" }, seq = { "" }).single()
        assertEquals("10/5 の必要人数を満たせない", b.title)
        assertEquals(listOf("必要人数: 休 1人", "別の日の必要人数: 10/4 休 1人"), b.lines)
    }

    @Test fun forbiddenSeqWithAStartDayNamesTheDay() {
        val core = HardCauses.Core(listOf(HardCauses.Cause(HardCauses.Kind.FORBIDDEN_SEQ, -1, 26, -1, 0)), true)
        val args = arrayOf<(Int) -> String>({ "S$it" }, { "K$it" }, { "12/${it + 1}" }, { "Dﾃ→A4" })
        assertEquals(listOf("#1: 禁止の並び Dﾃ→A4 12/27〜"), HardCauseText.lines(listOf(core), args[0], args[1], args[2], args[3]))
        assertTrue(HardCauseText.blocks(listOf(core), args[0], args[1], args[2], args[3]).single().lines.contains("禁止の並び: Dﾃ→A4（12/27〜）"))
    }

    @Test fun dayCapCauseIsNamed() {
        val core = HardCauses.Core(listOf(HardCauses.Cause(HardCauses.Kind.DAY_CAP, -1, 28, 0, 0)), true)
        val sym = listOf("休", "A4")
        assertEquals(listOf("#1: 上限0の日 D28 休"), HardCauseText.lines(listOf(core), { "S$it" }, { sym[it] }, { "D$it" }, { "Q$it" }))
        assertTrue(HardCauseText.blocks(listOf(core), { "S$it" }, { sym[it] }, { "D$it" }, { "Q$it" }).single().lines.contains("上限0の日（置かない）: D28 休"))
    }

    @Test fun wishAdviceSaysOnlyWhatWasProven() {
        fun rung(hard: Int, vararg cells: Pair<Int, Int>, caps: Int = 0) = HardCauses.WishRung(hard, caps, cells.map { HardCauses.Cause(HardCauses.Kind.WISH, it.first, it.second, 0, -1) })
        fun advice(complete: Boolean, vararg r: HardCauses.WishRung) =
            HardCauseText.wishAdvice(HardCauses.WishLadder(r.toList(), complete), { listOf("佐藤", "山田")[it] }, { "休" }, { "10/${it + 1}" })
        val a = advice(true, rung(4), rung(2, 1 to 5), rung(0, 1 to 5, 0 to 0, caps = 1))!!
        assertEquals(listOf("1件を外すと、必須違反は 4件→2件", "2件を外すと、必須違反は 4件→0件（必要人数が 0人 の日にも置く）"), a.steps.map { it.text })
        assertEquals(listOf("佐藤 10/1=休", "山田 10/6=休"), a.steps[1].items.map { it.text })
        assertEquals(WISH_ADVICE_NOTE, a.lead)
        assertTrue(advice(true, rung(4), rung(2, 1 to 5))!!.lead.startsWith("希望をどう外しても、必須違反は 2件 残ります"))
        assertEquals(WISH_ADVICE_PARTIAL + WISH_ADVICE_NOTE, advice(false, rung(4), rung(2, 1 to 5))!!.lead)
        assertEquals(HardCauseText.WishAdvice(WISH_ADVICE_NONE, emptyList()), advice(true, rung(4)))
        assertEquals(null, advice(false, rung(4)))
    }
}
