package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [3.707.0] 条件タブ① 月次条件の見出しカード（editHeaderPlan）・希望の行の数え方（人）・ぶつかっている希望の要約（W-1）。
 * 寄せたときに選んだ日が残るか（3a-4）は Composable の動きなので android-sdk.yml と実機で確かめる。
 */
class Review3707Test {
    private val ready = EditHeaderCounts(month = "2026年11月", staff = 5, shifts = 4, issues = 0)

    @Test fun monthlyHeaderKeepsOnlyTheInputCheck() {
        val p = editHeaderPlan(0, ready, panelOpen = false, ranBeforeEdit = false, running = false)
        assertEquals("月次条件（2026年11月）", p.title)
        assertEquals(listOf("入力診断 問題なし"), p.points)
        assertEquals(EditHeaderPrimary.EDIT_NEED, p.primary)
        assertNull(p.secondary)
        assertTrue(editBarSecondary(p))
    }

    @Test fun monthlyPrimaryTable() {
        fun prim(c: EditHeaderCounts = ready, panel: Boolean = false, edited: Boolean = false, running: Boolean = false) =
            editHeaderPlan(0, c, panel, edited, running).primary
        assertEquals(EditHeaderPrimary.EDIT_NEED, prim())
        assertEquals(EditHeaderPrimary.RERUN, prim(edited = true))
        assertEquals(EditHeaderPrimary.PANEL, prim(panel = true, edited = true))
        assertNull(prim(panel = true, running = true))
        assertEquals(EditHeaderPrimary.OPEN_MASTER, prim(ready.copy(shifts = 0, staff = 0)))
        assertEquals(EditHeaderPrimary.ADD_STAFF, prim(ready.copy(staff = 0)))
        // 塗りは 1 つ（Q10）: RERUN のときだけ下部バーが塗り。
        assertTrue(!editBarSecondary(editHeaderPlan(0, ready, false, true, false)))
        assertTrue(editBarSecondary(editHeaderPlan(0, ready, true, true, false)))
        assertTrue(!editBarSecondary(editHeaderPlan(0, ready, false, false, true)))
    }

    @Test fun monthlyPointsVariants() {
        val p = editHeaderPlan(0, ready.copy(month = "", issues = 3, wishConflicts = true), false, false, false)
        assertEquals("月次条件", p.title)
        assertEquals(listOf("入力診断 見直し 3件"), p.points)
        assertEquals(EditHeaderSecondary.WISH_CONFLICTS, p.secondary)
    }

    @Test fun condPicksCarryTheCounts() {
        assertEquals(listOf("希望 3人", "必要人数 例外2件"), condPicks(WishEntryCounts(3, 1, 2), needStdOk = true, needExceptions = 2))
        assertEquals(listOf("希望 0人", "必要人数 標準"), condPicks(WishEntryCounts(0, 0, 5), needStdOk = true, needExceptions = 0))
        assertEquals("必要人数 未設定", condPicks(WishEntryCounts(0, 0, 5), needStdOk = false, needExceptions = 2)[1])
    }

    @Test fun wishEntryTextCountsPeopleInNin() {
        assertEquals("入力あり 2人・未入力 1人", wishEntryText(wishEntryCounts(3, listOf("0,1", "1,2", "1,3"), emptyList())))
        assertTrue(!wishEntryText(WishEntryCounts(3, 1, 2)).contains("名"))
    }

    @Test fun wishCardTexts() {
        assertEquals("佐藤さん：希望 3件・拡張希望 1件", wishStaffSummary("佐藤", 3, 1))
        assertEquals("11/24(火)のぶつかる希望を見る", wishConflictLinkText("11/24(火)"))
        assertEquals("3日を夜の希望にする", wishApplyButton(3, "夜"))
        assertEquals("2日を選んだシフト以外にする", extWishApplyButton(2))
        assertEquals("すべてのシフトをそろえる", groupEqualizeConfirmText(10, 10))
        assertEquals("選んだ 2種類をそろえる", groupEqualizeConfirmText(2, 10))
        // 結果の文の左の数字は押す前の合計。入れ替え 0 件でも組み直しで変われば同じ形。
        fun rep(hard: Int, vararg by: Pair<String, Int>) = com.magi.app.v6.ViolationReport(emptyMap(), emptyMap(), emptyMap(), breakdown = mapOf(*by), total = hard + 1, hard = hard, soft = 1, weightedScore = 0.0)
        val was = rep(0, "c1" to 3, "high" to 2, "fair" to 12); val now = rep(0, "c1" to 2, "high" to 1, "fair" to 9)
        assertEquals("回数をそろえて組み直しました: 入れ替え 3件・要調整 3件・2回・12pt→2件・1回・9pt（元に戻せます）", groupEqualizeResolveText(3, was, now, resolved = true))
        assertEquals("回数をそろえて組み直しました: 入れ替え 0件・要調整 3件・2回・12pt→0件（元に戻せます）", groupEqualizeResolveText(0, was, rep(0), resolved = true))
        // 必須は前後のどちらかにあるときだけ言う（単位の違う数は足さない）
        assertEquals("回数をそろえて組み直しました: 入れ替え 3件・必須 1件・2人→0件・要調整 0件→0件（元に戻せます）", groupEqualizeResolveText(3, rep(3, "c3n" to 1, "covU" to 2), rep(0), resolved = true))
        assertEquals("グループ内の回数をそろえました: 入れ替え 3件（この端末では組み直しを使えません）", groupEqualizeResolveText(3, was, now, resolved = false))
        // 入れ替えは当たったが組み直しを走らせなかった（固定する回数が無い）ときは「組み直しました」とも「使えません」とも言わない。
        assertEquals("グループ内の回数をそろえました: 入れ替え 3件（空きマスのある人がいるため、組み直しはしていません）", groupEqualizeSkippedResolveText(3))
        // 勤務表が変わらなかったとき: 対象なしは専用の文、組み直しを走らせていなければ「組み直しましたが」と言わない。
        assertEquals(GROUP_EQUALIZE_NO_TARGET, groupEqualizeUnchangedText(noTarget = true, resolved = true))
        assertEquals(GROUP_EQUALIZE_NO_TARGET, groupEqualizeUnchangedText(noTarget = true, resolved = false))
        assertEquals(GROUP_EQUALIZE_NONE, groupEqualizeUnchangedText(noTarget = false, resolved = false))
        assertEquals(GROUP_EQUALIZE_RESOLVE_UNCHANGED, groupEqualizeUnchangedText(noTarget = false, resolved = true))
        assertTrue(!GROUP_EQUALIZE_NONE.contains("組み直し") && !GROUP_EQUALIZE_NO_TARGET.contains("組み直し"))
        // 空きマスがあって回数を固定しなかった人がいるときだけ、組み直しを走らせた結果の文の後ろに一言（0 人なら今までと同じ文）。
        assertEquals(groupEqualizeResolveText(3, was, now, resolved = true), groupEqualizeResolveText(3, was, now, resolved = true, unfixedStaff = 0))
        assertTrue(groupEqualizeResolveText(3, was, now, resolved = true, unfixedStaff = 2).endsWith("（元に戻せます）。空きマスのある 2人は回数を固定していません"))
        // 組み直しは空きマスを必ず埋める＝埋めた数も言う
        assertTrue(groupEqualizeResolveText(3, was, now, resolved = true, unfixedStaff = 2, filled = 5).endsWith("（元に戻せます）。空きマス 5個も埋めました。空きマスのある 2人は回数を固定していません"))
        assertEquals(groupEqualizeResolveText(3, was, now, resolved = false), groupEqualizeResolveText(3, was, now, resolved = false, unfixedStaff = 2))
        assertEquals(GROUP_EQUALIZE_RESOLVE_UNCHANGED + "。空きマスのある 1人は回数を固定していません", groupEqualizeUnchangedText(noTarget = false, resolved = true, unfixedStaff = 1))
        assertEquals(GROUP_EQUALIZE_NONE, groupEqualizeUnchangedText(noTarget = false, resolved = false, unfixedStaff = 1))
        assertEquals(GROUP_EQUALIZE_NO_TARGET, groupEqualizeUnchangedText(noTarget = true, resolved = true, unfixedStaff = 1))
        assertEquals(null, extWishRemainText(listOf("休", "日", "夜"), emptySet()))
        assertEquals("この日に入れるのは 日 だけ（×のシフトは入りません）", extWishRemainText(listOf("休", "日", "夜"), setOf(0, 2)))
        assertEquals("すべて選ぶと、この日に入れるシフトがなくなります", extWishRemainText(listOf("休", "日"), setOf(0, 1)))
        assertEquals("4日に適用する", needApplyButton(4))
        assertEquals("⚠「夜」は佐藤さんの担当外です。希望は登録できますが、配置すると必須違反になります。", wishOutOfScopeNote("夜", "佐藤"))
        assertEquals("拡張希望を登録できませんでした。希望のある日だけです。日かシフトを選び直して、もう一度登録してください。", extWishFailedText("希望のある日だけです。"))
    }

    @Test fun editReturnBandPutsProblemFirstInTwoLines() {
        val r = EditReturn("なおし方", EditReturn.GUIDED, problem = "11/24(火) の A4 が 1人 足りません")
        assertEquals(listOf("11/24(火) の A4 が 1人 足りません", "直したら「なおし方」へ戻れます。"), editReturnLines(r))
        assertEquals(listOf(editReturnLine(r.copy(problem = null))), editReturnLines(r.copy(problem = null)))
        assertNull(editReturnProblem(emptyList(), 0, 3))
        assertNull(editReturnProblem(emptyList(), null, null))
    }
}
