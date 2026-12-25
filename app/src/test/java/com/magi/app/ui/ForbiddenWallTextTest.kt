package com.magi.app.ui

import com.magi.app.v6.ForbiddenCellEscape
import com.magi.app.v6.ForbiddenRunCell
import com.magi.app.v6.ForbiddenRunDiag
import com.magi.app.v6.ForbiddenRunDiagnosis
import com.magi.app.v6.V6PortAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 塞がっている禁止の並びの書き方。「変えないかぎり崩せない」は証明済み（全部のマスが希望か手の固定）だけで、それ以外は「試した手では」。 */
class ForbiddenWallTextTest {
    private fun run(staff: Int, vararg escapes: ForbiddenCellEscape, oneMove: Boolean? = null) = ForbiddenRunDiag(
        staffIndex = staff, staffName = "職員$staff", startDay = 0, seqLabel = "Dﾃ→Aｱ",
        cells = escapes.mapIndexed { d, e -> ForbiddenRunCell(d, "8/${d + 1}", "Dﾃ", e, "") }, hint = "", oneMove = oneMove)
    private fun diag(vararg runs: ForbiddenRunDiag) = ForbiddenRunDiagnosis(runs.size, runs.toList())
    private fun byHand(run: ForbiddenRunDiag, vararg days: Int) =
        run.copy(cells = run.cells.map { if (it.dayIndex in days) it.copy(byHand = true) else it })
    private val pinned = run(0, ForbiddenCellEscape.PINNED, ForbiddenCellEscape.PINNED)
    private val tried = run(1, ForbiddenCellEscape.PINNED, ForbiddenCellEscape.BLOCKED)
    private val free = run(2, ForbiddenCellEscape.FREE, ForbiddenCellEscape.PINNED)

    @Test fun onlyAPinnedWallIsCalledUnbreakable() {
        assertEquals("残り 1 件は全て塞がっています。希望か手の固定を変えないかぎり崩せません。", forbiddenHeadline(diag(pinned)))
        assertEquals("残り 1 件は、試した手では崩せませんでした（崩せないと決まったわけではありません）。", forbiddenHeadline(diag(tried)))
        assertEquals("残り 3 件のうち、1 件は希望か手の固定を変えないかぎり崩せません。ほかの 2 件は、試した手では崩せませんでした。",
            forbiddenHeadline(diag(pinned, tried, tried.copy(staffIndex = 3))))
        assertEquals("残り 2 件。崩す手が残っている並びがあります。", forbiddenHeadline(diag(tried, free)))
        assertTrue(forbiddenWallNote(proven = true).startsWith("希望と手の固定がこのままなら、この並びを禁止するかぎり"))
        assertTrue(forbiddenWallNote(proven = false).startsWith("試した手では"))
    }

    @Test fun analysisDetailFollowsTheSameRule() {
        fun detail(d: ForbiddenRunDiagnosis) = analysisTriage(UiState(breakdown = mapOf("c3n" to d.totalRuns), hasResult = true, engineRan = true, forbiddenDiag = d))
            .blockers.single { it.label == "禁止の並び" }.detail
        assertTrue(detail(diag(pinned)), detail(diag(pinned)).startsWith("希望か手の固定を変えないかぎり崩せません（1件すべて）。"))
        assertTrue(detail(diag(tried)), detail(diag(tried)).startsWith("試した手では崩せませんでした（1件すべて）。"))
        assertTrue(detail(diag(pinned, tried)), detail(diag(pinned, tried)).startsWith("1 件は希望か手の固定を変えないかぎり崩せません。ほかの 1 件は、試した手では崩せませんでした。"))
        assertTrue(detail(diag(tried, free)), detail(diag(tried, free)).contains("は、試した手では崩せませんでした。"))
        assertTrue(detail(diag(pinned, free)), detail(diag(pinned, free)).contains("は、希望か手の固定を変えないかぎり崩せません。"))
        // 「変更案を探す」に出ない手しか無ければ、作り直しを案内する。
        val remake = run(4, ForbiddenCellEscape.PINNED, ForbiddenCellEscape.REMAKE).copy(hint = V6PortAnalyzer.FORBIDDEN_REMAKE_HINT)
        assertEquals("崩す手が残っています。もう一度つくると直る場合があります。", detail(diag(remake)))
        assertEquals("崩す手が残っています。下の行から直し方を探せます。", detail(diag(remake, free)))
    }

    /** 直す場所は壁の中身に合わせる。希望と手の固定だけの壁に「担当を見直す」と言わず、手の固定を本人の希望と呼ばない。 */
    @Test fun theFixAndTheCellTagFollowWhatHoldsTheWall() {
        fun detail(d: ForbiddenRunDiagnosis) = analysisTriage(UiState(breakdown = mapOf("c3n" to d.totalRuns), hasResult = true, engineRan = true, forbiddenDiag = d))
            .blockers.single { it.label == "禁止の並び" }.detail
        assertTrue(detail(diag(pinned)), detail(diag(pinned)).endsWith("崩せません（1件すべて）。希望（条件タブ＞月次条件）を調整してください。"))
        assertTrue(detail(diag(byHand(pinned, 0, 1))).endsWith("崩せません（1件すべて）。勤務表で手の固定を外してください。"))
        assertTrue(detail(diag(byHand(pinned, 1))).endsWith("崩せません（1件すべて）。希望（条件タブ＞月次条件）を調整するか、勤務表で手の固定を外してください。"))
        // 希望と手の固定が同じマスに重なっていたら、片方だけでは動かない。
        val both = pinned.copy(cells = pinned.cells.map { it.copy(byHand = true, alsoWish = true) })
        assertTrue(detail(diag(both)), detail(diag(both)).endsWith("崩せません（1件すべて）。勤務表で手の固定を外し、希望（条件タブ＞月次条件）も調整してください。"))
        assertEquals("希望と手で固定", forbiddenCellTag(both.cells[0]))
        // 直し方の違う並びが混ざったら、全部に効く直し方を言う。
        val hand = byHand(pinned, 0, 1); val either = byHand(pinned, 1)
        fun fix(vararg runs: ForbiddenRunDiag) = detail(diag(*runs)).substringAfter("件すべて）。")
        assertEquals("希望（条件タブ＞月次条件）を調整してください。", fix(pinned, either))
        assertEquals("勤務表で手の固定を外してください。", fix(either, hand))
        for (other in listOf(pinned, hand, either)) assertEquals("勤務表で手の固定を外し、希望（条件タブ＞月次条件）も調整してください。", fix(other, both))
        assertEquals("勤務表で手の固定を外し、希望（条件タブ＞月次条件）も調整してください。", fix(pinned, hand))
        assertTrue(detail(diag(pinned, tried)), "担当（条件タブ＞年間マスター①）" in detail(diag(pinned, tried)))
        // 1 か所外すだけでは崩せない並びは担当も案内する。希望の無い並びに「希望を見直す」とは言わない。
        fun stuck(run: ForbiddenRunDiag) = run.copy(cells = run.cells.map { it.copy(stuck = true) })
        assertEquals("希望（条件タブ＞月次条件）か担当（条件タブ＞年間マスター①）を見直してください。", fix(stuck(pinned)))
        assertEquals("手の固定（勤務表）か担当（条件タブ＞年間マスター①）を見直してください。", fix(stuck(hand)))
        assertEquals("希望（条件タブ＞月次条件）か手の固定（勤務表）か担当（条件タブ＞年間マスター①）を見直してください。", fix(stuck(either)))
        assertEquals(listOf("手で固定", "本人の希望"), byHand(pinned, 0).cells.map { forbiddenCellTag(it) })
        assertEquals("塞がり", forbiddenCellTag(tried.cells[1]))
        assertEquals("「Dﾃ→Aｱ」の禁止を全員について外します（崩す手が見つからない並び 2件）。元に戻せます。", forbiddenRelaxText("Dﾃ→Aｱ", 2))
    }

    @Test fun checkLineCountsOnlyTheWallsThatWereAsked() {
        val a = run(3, ForbiddenCellEscape.BLOCKED); val b = run(4, ForbiddenCellEscape.BLOCKED); val c = run(5, ForbiddenCellEscape.BLOCKED)
        val before = diag(pinned, a, b, c, free)
        val after = diag(pinned, a.copy(oneMove = true), b.copy(oneMove = false), c, free)
        val line = forbiddenWallCheckLine(before, after, 1_240L)
        assertEquals("崩す手を探した禁止の並び 3件: 変更案で崩せる 1件・見つからず 1件・時間切れ 1件（1.2秒）", line)
        assertFalse("内部の語を出さない", Regex("[A-Za-z]").containsMatchIn(line))
    }
}
