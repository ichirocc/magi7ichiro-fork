package com.magi.app.ui

import com.magi.app.v6.DayCapHardRelief.PinHold
import com.magi.app.v6.DayCapHardRelief.PinNeed
import com.magi.app.v6.V6FinalPort
import com.magi.app.v6.V6FinalPort.StopKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [3.643.0] 終わり方の一文は種別ごとに次の一手が決まり、内部名（英字）を含まない。 */
class StopExplanationTest {
    private fun s(kind: StopKind, hard: Int, early: Boolean = true) =
        V6FinalPort.StopSummary(earlyStop = early, kind = kind, usedSec = 84, budgetSec = 120, stalledSec = 45, remainingHard = hard)

    @Test fun nothingToSayWhenTheDeadlineEndedAPerfectBoard() { assertNull(stopExplanationOf(s(StopKind.DEADLINE, 0, early = false))) }

    /** [3.678.0] 必須 0 なら早く終えた理由も言わない（結果カードの見出しで足りる）。 */
    @Test fun earlyStopWithNoHardLeftSaysNothing() { assertNull(stopExplanationOf(s(StopKind.PLATEAU_FLOOR, 0))) }

    /** [3.678.0] 探索時間がすでに上限なら「延ばす」を勧めない。 */
    @Test fun deadlineAtMaxBudgetDoesNotSuggestMoreTime() {
        val atMax = V6FinalPort.StopSummary(earlyStop = false, kind = StopKind.DEADLINE, usedSec = 84, budgetSec = com.magi.app.v6.MAX_OPTIMIZE_SEC, stalledSec = 45, remainingHard = 2)
        assertEquals(StopNext.FIND_FIX, stopExplanationOf(atMax)!!.next)
    }

    @Test fun remainingHardUsesUnits() {
        val e = stopExplanationOf(s(StopKind.DEADLINE, 3, early = false), mapOf("c3n" to 1, "covU" to 2))!!
        assertTrue(e.line, e.line.contains("残る必須違反は 1件・2人です"))
        assertFalse(e.line.contains("主探索") || e.line.contains("制限時間"))
    }

    @Test fun eachKindMapsToItsNextStep() {
        assertEquals(StopNext.MORE_TIME, stopExplanationOf(s(StopKind.DEADLINE, 2, early = false))!!.next)
        assertEquals(StopNext.REVIEW_STAFFING, stopExplanationOf(s(StopKind.PLATEAU_FLOOR, 2))!!.next)
        assertEquals(StopNext.REVIEW_WISHES, stopExplanationOf(s(StopKind.WISH_FLOOR, 1))!!.next)
        assertEquals(StopNext.REVIEW_WISHES, stopExplanationOf(s(StopKind.HARD_FLOOR_PROVEN, 3))!!.next)
        assertEquals(StopNext.REVIEW_WISHES, stopExplanationOf(s(StopKind.C3N_WALL_CERTIFIED, 1))!!.next)
        assertEquals(StopNext.FIND_FIX, stopExplanationOf(s(StopKind.C3N_WALL_EMPIRICAL, 1))!!.next)
        assertEquals(StopNext.FIND_FIX, stopExplanationOf(s(StopKind.NORMAL_STALL, 3))!!.next)
    }

    /** 上限 0 の日に置かない範囲の最少を証明し、最終段がその日に置いて減らした回: 残りを「もう減らせない」とは言わない。証明の件数と残りは同じ「件」で比べ、単位ごとの内訳は括弧で添える。 */
    @Test fun aReliefBelowTheProvenFloorIsNotCalledProven() {
        fun line(left: Int, proven: Int, breakdown: Map<String, Int> = emptyMap()) = stopExplanationOf(s(StopKind.HARD_FLOOR_PROVEN, left).copy(provenHard = proven), breakdown)?.line
        assertEquals("84 秒で終えました。上限 0 の日に置かない範囲では必須違反 4 件が最少と証明できたので、上限 0 の日に置いて 2 件まで減らしました。希望か、上限 0 の日の見直しが必要です。", line(2, 4))
        assertTrue(line(4, 8, mapOf("covU" to 4))!!, line(4, 8, mapOf("covU" to 4))!!.contains("必須違反 8 件が最少と証明できたので、上限 0 の日に置いて 4 件まで減らしました（残りは 4人）。"))
        assertTrue(line(2, 5, mapOf("c3n" to 1, "covU" to 1))!!.contains("2 件まで減らしました（残りは 1件・1人）。"))
        assertTrue(line(4, 4)!!.contains("残る必須違反 4件はこれ以上減らせないと証明済みです"))
        assertNull(line(0, 3))
    }

    /** 回数固定を優先して残した必須は、どの終わり方でも「もう減らせない」と言わず、だれの何を何回にできれば減るかを言う（3.727.170）。 */
    @Test fun aHardViolationHeldByAFixedCountSaysWhichCount() {
        val hold = PinHold(1, "A 12/30(水)=休", listOf(PinNeed(0, 0, "Aさんの休", 9, 10)))
        for (k in StopKind.values()) {
            val e = stopExplanationOf(s(k, 2, early = k != StopKind.DEADLINE).copy(provenHard = 2, pinHold = hold, capDays = true))!!
            assertEquals((if (k == StopKind.DEADLINE) "組む時間（120 秒）いっぱい探しました" else "84 秒で終えました") +
                "。残る必須違反 2件は、Aさんの休を 10回（固定は 9回）にできれば、上限 0 の日に置いて減らせます（合計 2→1）。回数の固定を優先したので、そのままにしています。ゆるめるときは、今月タブの「くわしい診断」から。", e.line)
            assertEquals(StopNext.RELAX_PIN, e.next)
        }
        val two = PinHold(0, "A 12/30(水)=休・B 12/30(水)=日", listOf(PinNeed(0, 0, "Aさんの休", 9, 10), PinNeed(1, 0, "Bさんの休", 8, 7)))
        val line = stopExplanationOf(s(StopKind.NORMAL_STALL, 3).copy(pinHold = two), mapOf("covU" to 3))!!.line
        assertTrue(line, line.contains("残る必須違反 3人は、Aさんの休を 10回（固定は 9回）、Bさんの休を 7回（固定は 8回）にできれば、上限 0 の日に置いてなくせます。"))
        assertNull(stopExplanationOf(s(StopKind.NORMAL_STALL, 0).copy(pinHold = two)))
    }

    /** 上限 0 の日があるデータの証明は「その日に置かない範囲」のもの＝その範囲を言う。 */
    @Test fun theProofNamesItsRangeWhenThereAreCapZeroDays() {
        assertEquals("84 秒で終えました。残る必須違反 4件は、上限 0 の日に置かない範囲ではこれ以上減らせないと証明済みで、上限 0 の日に置いても減らせませんでした（希望・必要人数・担当の組み合わせで同時に満たせない）。希望の調整が必要です。",
            stopExplanationOf(s(StopKind.HARD_FLOOR_PROVEN, 4).copy(provenHard = 4, capDays = true))!!.line)
    }

    /** 「止めていた回数固定」の一覧: 必須違反を残している固定が先頭に来て、何回にできれば減るかを言う。ほかは多い順のまま。 */
    @Test fun thePinListPutsTheOneHoldingAHardViolationFirst() {
        fun t(staff: Int, shift: Int, n: Int) = PinTargetView(staff, shift, "職員$staff", "シ$shift", 5, n)
        val all = listOf(t(3, 1, 90), t(1, 2, 40), t(0, 0, 1))
        val stop = s(StopKind.NORMAL_STALL, 1).copy(pinHold = PinHold(0, "", listOf(PinNeed(0, 0, "職員0さんのシ0", 5, 6))))
        assertEquals(listOf(0, 3, 1), orderedPinTargets(all, stop).map { it.staff })
        assertEquals(all, orderedPinTargets(all, null))
        assertEquals("職員0 シ0：5回に固定（必須違反が残っている理由です。6回にできれば減らせます）", pinTargetText(all[2], stop))
        assertEquals("職員3 シ1：5回に固定（90回の試行を止めました）", pinTargetText(all[0], stop))
    }

    /** 種別の順（[V6FinalPort.stopKindOf]）: 発火なし → 救済が減らした回 → 人員不足の床 → 希望の床 → 証明 → 壁 → 通常。 */
    @Test fun stopKindOrder() {
        fun kind(fired: Boolean = true, relief: Boolean = false, proven: Boolean = false, covU: Boolean = false, wish: Boolean = false, wall: Boolean = false, certified: Boolean = false) =
            V6FinalPort.stopKindOf(fired, relief, proven, covU, wish, wall) { certified }
        assertEquals(StopKind.DEADLINE, kind(fired = false, relief = true, proven = true, covU = true, wish = true, wall = true))
        // 救済が必須を減らした回は、床も壁も残りの説明にしない。証明だけは「置かない範囲の最少」として言う
        assertEquals(StopKind.NORMAL_STALL, kind(relief = true, covU = true, wish = true, wall = true, certified = true))
        assertEquals(StopKind.HARD_FLOOR_PROVEN, kind(relief = true, proven = true, covU = true, wish = true))
        assertEquals(StopKind.PLATEAU_FLOOR, kind(covU = true, wish = true, proven = true, wall = true))
        assertEquals(StopKind.WISH_FLOOR, kind(wish = true, proven = true, wall = true))
        assertEquals(StopKind.HARD_FLOOR_PROVEN, kind(proven = true, wall = true))
        assertEquals(StopKind.C3N_WALL_CERTIFIED, kind(wall = true, certified = true))
        assertEquals(StopKind.C3N_WALL_EMPIRICAL, kind(wall = true))
        assertEquals(StopKind.NORMAL_STALL, kind())
    }

    @Test fun linesCarryTheNumbersAndNoInternalNames() {
        for (k in StopKind.values()) {
            val e = stopExplanationOf(s(k, 1))!!
            assertFalse("内部名（英字）を画面に出さない: ${e.line}", Regex("[A-Za-z]").containsMatchIn(e.line))
            assertTrue(e.line, e.line.contains("1件"))
        }
        assertTrue(stopExplanationOf(s(StopKind.NORMAL_STALL, 3))!!.line.contains("45 秒"))
        assertNull(stopNextLabel(StopNext.NONE))
    }
}
