package com.magi.app.v6

import com.magi.app.model.Group
import com.magi.app.model.MagiState
import com.magi.app.model.Shift
import com.magi.app.model.ShiftRole
import com.magi.app.model.Staff
import com.magi.app.model.StateParser
import com.magi.app.ui.REST_CAP_UNSETTLED
import com.magi.app.ui.WishConsultView
import com.magi.app.ui.wishConsultGroups
import com.magi.app.ui.wishConsultHead
import com.magi.app.ui.wishConsultIntro
import com.magi.app.ui.wishConsultPeople
import com.magi.app.ui.wishConsultSeconds
import com.magi.app.ui.wishConsultSummary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 希望を 1 件ずつ外して試す計算と文。CP-SAT は差し替えて確かめる。 */
class WishConsultTest {
    /** A は 1 日 1 人まで。2 日目に 2 人とも A を希望している。 */
    private fun state() = MagiState(
        startDate = "2026-01-01", endDate = "2026-01-04",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("A", "A", "0", "1")),
        groups = listOf(Group("G", "G"), Group("H", "H")), staff = listOf(Staff("s0", 0), Staff("s1", 1)),
        use2Patterns = true, groupShift = listOf(listOf(1, 1), listOf(1, 1)), groupShiftApt = emptyList(),
        schedule = listOf(listOf(0, 1, 0, 0), listOf(0, 1, 0, 0)), wishes = mapOf("0,1" to 1, "1,1" to 1, "0,3" to 0), staffRange = emptyMap(),
        needDay1 = emptyMap(), needDay2 = emptyMap(),
        cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(), cons3n = emptyList(), cons3m = emptyList(),
        cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
    )

    /** 希望の外れた 1 マスを休に変えてみる解き手。 */
    private val restIfFree = WishConsult.Solver { st, p, b, before, days ->
        var best = b; var rep = before
        for (i in 0 until p.S) for (j in days) if (!p.wishLocked(i, j)) {
            val c = b.copy2D().also { it[i][j] = 0 }
            val r = UnifiedViolationChecker.check(st, c)
            if (betterReport(r, rep)) { best = c; rep = r }
        }
        best
    }

    private fun row(staff: Int, day: Int, drop: Double, shift: Int = 1, hard: Int = 0, hardControl: Int = 0) =
        WishConsult.Row(WishConsult.Cell(staff, day, shift), hardControl, hard, drop)

    @Test fun cellsAreTheFixedWishesOnRealData() {
        val st = StateParser.parse(javaClass.classLoader!!.getResourceAsStream("sept2026_state.json")!!.bufferedReader().readText())!!
        val p = Problem(st)
        val cells = WishConsult.cells(st)
        assertTrue(cells.size > 50)
        for (c in cells) {
            assertEquals(c.shift, p.wish[c.staff][c.day])
            assertFalse(Problem(WishConsult.without(st, c)).wishFixed(c.staff, c.day))
        }
    }

    @Test fun releasingOneOfTwoOverCapWishesHelpsAndTheInputStays() = runBlocking {
        val st = state()
        val board = st.schedule.toIntArray2D()
        val seen = ArrayList<Int>()
        val out = WishConsult.run(st, board, WishConsult.cells(st), 2, restIfFree, { false }) { synchronized(seen) { seen += it.size } }!!
        assertFalse(out.unsettled)
        assertEquals(listOf(1, 2, 3), seen.sorted())
        val by = out.rows.associateBy { it.cell.staff to it.cell.day }
        assertTrue(by.getValue(0 to 1).drop > 0.0)
        assertTrue(by.getValue(1 to 1).drop > 0.0)
        assertEquals("休の希望を外しても変わらない", 0.0, by.getValue(0 to 3).drop, 1e-9)
        assertEquals(3, st.wishes.size)
        assertEquals(1, board[0][1])
    }

    @Test fun aBoardThatStillImprovesIsNotCompared() = runBlocking {
        val st = state().copy(wishes = mapOf("0,3" to 0))
        val out = WishConsult.run(st, st.schedule.toIntArray2D(), listOf(WishConsult.Cell(0, 3, 0)), 1, restIfFree, { false })!!
        assertTrue(out.unsettled)
        assertTrue(out.rows.isEmpty())
    }

    @Test fun aSolverThatFailsGivesNoAnswerAndAStopKeepsWhatWasDone() = runBlocking {
        val st = state(); val b = st.schedule.toIntArray2D(); val cells = WishConsult.cells(st)
        assertNull(WishConsult.run(st, b, cells, 2, { _, _, _, _, _ -> null }, { false }))
        var done = 0
        val out = WishConsult.run(st, b, cells, 1, restIfFree, { done >= 1 }) { done = it.size }!!
        assertEquals(1, out.rows.size)
    }

    /** 採れない盤面（ほかの人の希望を崩す）は、良くなったことにしない。 */
    @Test fun aBoardThatBreaksAnotherWishIsIgnored() = runBlocking {
        val st = state(); val b = st.schedule.toIntArray2D()
        val breaks = WishConsult.Solver { _, _, x, _, _ -> x.copy2D().also { it[0][1] = 0; it[1][1] = 0 } }
        val out = WishConsult.run(st, b, listOf(WishConsult.Cell(0, 1, 1)), 1, breaks, { false })!!
        assertEquals(0.0, out.rows.single().drop, 1e-9)
    }

    @Test fun texts() {
        val sy = listOf("休", "A"); val nm = listOf("山田", "鈴木", "佐藤"); val d0 = "2026-01-01"
        assertEquals(108, wishConsultSeconds(81, 21, 4))
        assertEquals("希望 81件を1件ずつ外して前後3日を組み直し、勤務表が良くなるかを調べます（長くて約108秒）。", wishConsultIntro(81, 108))
        val rows = listOf(row(2, 2, 0.12), row(0, 1, 0.22), row(1, 1, 0.24), row(0, 3, 0.05))
        val g = wishConsultGroups(rows)
        assertEquals(listOf(1, 2), g.map { it.day })
        assertEquals("1/2(金)：要調整の重みが約24%減る", wishConsultHead(g[0], d0))
        assertEquals("どれか1件を相談：鈴木さん「A」 24%・山田さん「A」 22%", wishConsultPeople(g[0], nm, sy))
        assertEquals("相談する希望：佐藤さん「A」", wishConsultPeople(g[1], nm, sy))
        assertTrue("必須が増える希望は出さない", wishConsultGroups(listOf(row(0, 1, 0.4, hard = 1))).isEmpty())
        fun view(total: Int, r: List<WishConsult.Row>, running: Boolean = false) = WishConsultView(r, total, running, stale = false, failed = false)
        assertNull(wishConsultSummary(view(4, rows)))
        assertNull(wishConsultSummary(view(4, rows, running = true)))
        assertEquals("途中で止めました（9件のうち 4件を試しました）。", wishConsultSummary(view(9, rows)))
        assertEquals("どの希望も、1件外すだけでははっきりとは良くなりませんでした。", wishConsultSummary(view(1, listOf(row(0, 3, 0.05)))))
        assertEquals("ほかに2日あります。効き目の大きい順に5日を出しています。", wishConsultSummary(view(7, (0 until 7).map { row(0, it, 0.2) })))
        assertEquals(REST_CAP_UNSETTLED, wishConsultSummary(view(3, emptyList()).copy(unsettled = true)))
        assertEquals("止めました。まだどの希望も試していません。", wishConsultSummary(view(3, emptyList())))
    }
}
