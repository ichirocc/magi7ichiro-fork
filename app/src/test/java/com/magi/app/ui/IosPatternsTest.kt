package com.magi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2026-10-27: iOS のリマインダー（配布前の確認の並び）・天気（日ごとの印）・時計（作成の輪）の純粋な部分。 */
class IosPatternsTest {
    @Test fun progressRingUsesTheSameFrameAsTheRemainingTime() {
        // 予算 60 秒＋後処理 10＋玉突き 10＝80 秒の枠。
        assertEquals(0f, runProgressFraction(60, 0L), 1e-6f)
        assertEquals(0.5f, runProgressFraction(60, 40_000L), 1e-6f)
        assertEquals(1f, runProgressFraction(60, 999_000L), 1e-6f)
    }

    @Test fun equalizeRunShowsItsOwnHeadFrameAndElapsedOnly() {
        // 作成中は従来の文字列のまま（見出し・違反・残り＝組む時間＋仕上げの枠）。
        val build = UiState(running = true, budgetSec = 300, elapsedMs = 12_000L, bestHard = 2, breakdown = mapOf("covU" to 2), initHard = 5, initBreakdown = mapOf("covU" to 5))
        assertEquals("勤務表を組んでいます ・ ${progressSummary(build)}", progressLine(build))
        assertEquals("必須違反 残り2人（開始5人）  ・  残り 5:08", progressSummary(build))
        assertEquals(runProgressFraction(300, 12_000L), runProgressFraction(build), 0f)
        assertEquals("組んでいます 必須2人", runningBadgeLabel(build.breakdown, build.bestHard, build.equalizing))
        assertEquals("組んでいます", scheduleStateLine(true, true, 2, "2人", "なし", null, build.equalizing).text)
        // ［そろえて組み直す］の実行中: 見出しは既存の文、数字は経過だけ（作成の枠の「残り」も前の作成の「開始」も出さない）。
        val eq = build.copy(equalizing = true)
        assertEquals("$GROUP_EQUALIZE_RESOLVING ・ 経過 0:12", progressLine(eq))
        assertEquals("経過 1:05", progressSummary(eq.copy(elapsedMs = 65_999L)))
        assertEquals(0.2f, runProgressFraction(eq), 1e-6f)   // 12 秒／組み直しの 60 秒
        assertEquals(1f, runProgressFraction(eq.copy(elapsedMs = 90_000L)), 0f)
        assertEquals(EQUALIZE_RUNNING_WORD, runningBadgeLabel(eq.breakdown, eq.bestHard, eq.equalizing))
        assertEquals(EQUALIZE_RUNNING_WORD, scheduleStateLine(true, true, 2, "2人", "なし", null, eq.equalizing).text)
        assertEquals(capStateLine(EQUALIZE_RUNNING_WORD), EQUALIZE_RUNNING_WORD)   // 状態の 1 行の字数に収まる
        // 走っていないときは印が残っていても状態の 1 行は変わらない。
        assertEquals(scheduleStateLine(true, false, 0, "0件", "なし", null).text, scheduleStateLine(true, false, 0, "0件", "なし", null, equalizing = true).text)
    }

    @Test fun dayMarksShowShortageAndHardCellsPerDay() {
        val ui = UiState(days = 3, startDate = "2026-10-01",
            needViolations = mapOf("2,1" to "vio-covU", "3,2" to "vio-covO"),
            violationCellFamilies = mapOf("0,2" to listOf("vio-c3w"), "4,2" to listOf("vio-c1")))
        val m = dayStripMarks(ui)
        assertEquals(listOf(false, true, false), m.map { it.short })
        assertEquals(listOf(0, 0, 1), m.map { it.hardCells })   // c1（要調整）は数えない・人員過剰は不足ではない
        assertEquals("1", m[0].dom); assertEquals("木", m[0].dow)
        assertEquals("問題なし 1日 ・ 見ておく日 2日（押すとその日へ）\n$DAY_STRIP_LEGEND", dayStripSummary(m))
        assertEquals("2日 金曜 人員不足", dayMarkSpoken(m[1]))
        assertEquals("3日すべて 問題なし", dayStripSummary(dayStripMarks(UiState(days = 3, startDate = "2026-10-01"))))
    }

    @Test fun preDistributionPutsOpenItemsFirst() {
        val rows = listOf(PreDistRow("評価", "済", true), PreDistRow("必須", "2件", false), PreDistRow("相談", "未", null), PreDistRow("保存", "済", true))
        assertEquals(listOf("必須", "相談", "評価", "保存"), preDistributionOrder(rows).map { it.label })
    }

    @Test fun highlightSaysBeforeAndAfterByUnit() {
        assertEquals("必須違反 1件・3人 → 1件 ・ 要調整 30件 → 27件", runDeltaText(mapOf("c3w" to 1, "covU" to 3, "c1" to 30), mapOf("c3w" to 1, "c1" to 27)))
        assertEquals(null, runDeltaText(mapOf("c1" to 3), mapOf("c1" to 3)))
    }
}
