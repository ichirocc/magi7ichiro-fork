package com.magi.app.ui

import com.magi.app.v6.IssueKind
import com.magi.app.v6.SettingIssue
import org.junit.Assert.assertEquals
import org.junit.Test

class MonthFlowTest {
    private fun flow(running: Boolean = false, hasResult: Boolean = true, hard: Long = 0L, issues: Int = 0, saved: Boolean = false) =
        monthFlow(running, hasResult, hard, "${hard}件", issues, if (hasResult) "自動作成済み" else "自動作成前", saved)

    @Test fun exactlyOneStepIsNow() {
        assertEquals(listOf(FlowState.DONE, FlowState.NOW, FlowState.LATER, FlowState.LATER), flow(hasResult = false).map { it.state })
        assertEquals(listOf(FlowState.DONE, FlowState.NOW, FlowState.LATER, FlowState.LATER), flow(running = true, hard = 3).map { it.state })
        assertEquals(listOf(FlowState.DONE, FlowState.DONE, FlowState.NOW, FlowState.LATER), flow(hard = 3).map { it.state })
        assertEquals(listOf(FlowState.DONE, FlowState.DONE, FlowState.DONE, FlowState.NOW), flow().map { it.state })
    }

    @Test fun openSettingIssuesAreNeverTicked() {
        for (f in listOf(flow(issues = 2, hasResult = false), flow(issues = 2, hard = 1), flow(issues = 2))) {
            assertEquals(FlowState.CHECK, f[0].state)
            assertEquals("見直し 2件", f[0].note)
        }
        assertEquals("見直しなし", flow()[0].note)
    }

    @Test fun notesSayOnlyWhatIsKnown() {
        assertEquals(listOf("見直しなし", "自動作成前", "このあと", "このあと"), flow(hasResult = false).map { it.note })
        assertEquals(listOf("見直しなし", "作成中", "このあと", "このあと"), flow(running = true, hard = 3).map { it.note })
        assertEquals("必須 3件", flow(hard = 3)[2].note)
        assertEquals("このあと", flow(hard = 3)[3].note)
        assertEquals("確認へ", flow()[3].note)
        assertEquals("保存済み", flow(saved = true)[3].note)
    }

    @Test fun badgeShowsRequiredCountOnlyAfterACheck() {
        assertEquals("作成前", boardBadgeLabel(false, 3, emptyMap()))
        assertEquals("作成前", boardBadgeLabel(true, 0, emptyMap()))
        assertEquals("必須違反 1件・2人", boardBadgeLabel(true, 3, mapOf("c3n" to 1, "covU" to 2)))
    }

    @Test fun issuesTitleCountsLikeTheFlowAndNamesZeroCapNotesApart() {
        val fix = SettingIssue(IssueKind.WISH, "a", "b", "c")
        val note = fix.copy(zeroCap = true)
        assertEquals("設定の見直し（2件）", settingIssuesTitle(listOf(fix, fix)))
        assertEquals("設定の見直し（1件・上限0の案内 2件）", settingIssuesTitle(listOf(fix, note, note)))
    }

    @Test fun barDisappearsWhenItHasNothingToOffer() {
        assertEquals(BottomBarMode.HIDDEN, bottomBarMode(true, scheduleTab = false, sheetOpen = false, busy = false, empty = true))
        assertEquals(BottomBarMode.COMMAND, bottomBarMode(true, scheduleTab = false, sheetOpen = false, busy = false))
        assertEquals(BottomBarMode.MERGED_WEEK, bottomBarMode(true, scheduleTab = true, sheetOpen = false, busy = false, empty = true))
    }
}
