package com.magi.app.v6

import com.magi.app.model.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** 上限 0 の日を守るせいで残る必須違反は、その日に置いて減らす。必須が減らない手は採らない。 */
class DayCapHardReliefTest {
    private fun load(name: String): MagiState = StateParser.parse(javaClass.getResource("/$name")!!.readText())!!

    /** 回数固定（下限＝上限）を外した版。見本は 10 人中 9 人の休が固定で、休を足す救済は回数固定を優先して止まる。 */
    private fun loadWithoutPins(name: String) = load(name).let { st -> st.copy(staffRange = st.staffRange.filterValues { it.lo.trim() != it.hi.trim() }) }

    private fun capRest(st: MagiState, rest: Int, days: List<Int>) = st.copy(
        needDay1 = st.needDay1 + days.associate { "$rest,$it" to "0" }, needDay2 = st.needDay2 + days.associate { "$rest,$it" to "0" })

    @Test fun placesOnACapZeroDayOnlyWhenTheHardCountDrops() {
        val st0 = loadWithoutPins("sample_state_v6.json")
        val p0 = Problem(st0)
        val rest = p0.restIdx!!
        val board = st0.schedule.toIntArray2D()
        val base = UnifiedViolationChecker.check(st0, board)
        var tried = 0
        for (cell in base.violations.filterValues { it == "vio-c3n" }.keys) {
            val (i, j) = cell.split(',').map { it.toInt() }
            if (p0.wishLocked(i, j) || p0.pinned(i, j) || board[i][j] == rest || !p0.mayPlace(i, rest)) continue
            val st = capRest(st0, rest, listOf(j))
            val before = UnifiedViolationChecker.check(st, board)
            val r = DayCapHardRelief.apply(st, board, before, Long.MAX_VALUE)
            tried++
            assertTrue("必須が増えた", r.report.hard <= before.hard)
            if (r.placed.isNotEmpty()) {
                assertTrue("置いたのに必須が減っていない", r.report.hard < before.hard)
                assertEquals(r.report.hard, UnifiedViolationChecker.check(st, r.schedule).hard)
                return
            }
        }
        assertTrue("禁止の並びの候補が無い (tried=$tried)", false)
    }

    /** 救済で必須を減らした盤面を作り直しても、必須の多い結果へ置き換えない（入口で上限 0 の日のセルを外した基準だけと比べていた、R1）。 */
    @Test fun rerunFromAReliefBoardNeverRaisesTheHardCount() = runBlocking {
        val st0 = loadWithoutPins("sample_state_v6.json")
        val p0 = Problem(st0)
        val rest = p0.restIdx!!
        val board = st0.schedule.toIntArray2D()
        val base = UnifiedViolationChecker.check(st0, board)
        for (cell in base.violations.filterValues { it == "vio-c3n" }.keys) {
            val (i, j) = cell.split(',').map { it.toInt() }
            if (p0.wishLocked(i, j) || p0.pinned(i, j) || board[i][j] == rest || !p0.mayPlace(i, rest)) continue
            val st = capRest(st0, rest, listOf(j))
            val r = DayCapHardRelief.apply(st, board, UnifiedViolationChecker.check(st, board), Long.MAX_VALUE)
            if (r.placed.isEmpty()) continue
            val (cleared, n) = HardRepairCore.clearCappedCells(st, r.schedule)
            assertTrue(n > 0)
            val clearedReport = UnifiedViolationChecker.check(st, cleared)
            assertTrue("外した基準のほうが必須が多い前提", clearedReport.hard > r.report.hard)
            assertEquals(r.report.hard, HardRepairCore.dayCapKeptBaseline(st, r.schedule, clearedReport)!!.second.hard)
            val out = V6FinalPort.handleOptimize(st, r.schedule.copy2D(), secondsRaw = 1, workers = 1,
                requestedAlgorithm = V6Algorithm.V5, allowImpossible = true, seed = 7L)
            assertTrue("必須 ${r.report.hard} → ${out.report.hard}", out.report.hard <= r.report.hard)
            return@runBlocking
        }
        assertTrue("救済の起きる盤面が無い", false)
    }

    /** 入力以外の段が上限 0 の日に置いて必須を減らしていたら、そのセルを残した版も候補に足す（外した版だけだと
     *  救済の土台が別の段へ偏り、その段の良い盤面を取りこぼす。sept2026）。上限 0 の日の無い段・入力は足さない。 */
    @Test fun dayCapKeptStagesAddsTheKeptBoardOnlyWhenItHasFewerHard() {
        val st0 = loadWithoutPins("sample_state_v6.json")
        val p0 = Problem(st0)
        val rest = p0.restIdx!!
        val board = st0.schedule.toIntArray2D()
        val base = UnifiedViolationChecker.check(st0, board)
        for (cell in base.violations.filterValues { it == "vio-c3n" }.keys) {
            val (i, j) = cell.split(',').map { it.toInt() }
            if (p0.wishLocked(i, j) || p0.pinned(i, j) || board[i][j] == rest || !p0.mayPlace(i, rest)) continue
            val st = capRest(st0, rest, listOf(j))
            val p = Problem(st)
            val r = DayCapHardRelief.apply(st, board, UnifiedViolationChecker.check(st, board), Long.MAX_VALUE)
            if (r.placed.isEmpty()) continue
            val stages = listOf(
                V6FinalPort.StageCandidate("入力", r.schedule, r.report),
                V6FinalPort.StageCandidate("探索", board, UnifiedViolationChecker.check(st, board)),
                V6FinalPort.StageCandidate("後処理", r.schedule, r.report),
            )
            val added = V6FinalPort.dayCapKeptStages(st, p, stages)
            // 入力は足さない（呼び出し側の dayCapKept が扱う）。救済した後処理の段は必ず足され、必須は救済後と同じ。
            assertTrue(added.none { it.label.startsWith("入力") })
            val kept = added.single { it.label == "後処理（上限0の日を保つ）" }
            assertEquals(r.report.hard, kept.report.hard)
            val cleared = V6FinalPort.clearedCapZeroStages(st, p, stages)
            for (a in added) {
                val c = cleared.single { it.label == a.label.replace("上限0の日を保つ", "上限0を外す") }
                assertTrue("${a.label}: 外した版より必須が少ないときだけ足す", a.report.hard < c.report.hard)
            }
            return
        }
        assertTrue("救済の起きる盤面が無い", false)
    }

    /** 救済の 1 行（[DayCapHardRelief.logLine]）: 新しく置いたセル・置かずに減った回・前から在るセル・時間切れの断り。必須が減らなければ出さない。 */
    @Test fun theLogLineTellsWhatWasPlacedAndWhatWasThereBefore() {
        val st0 = load("sample_state_v6.json")
        val p0 = Problem(st0)
        val rest = p0.restIdx!!
        val board = st0.schedule.toIntArray2D()
        fun free(i: Int, j: Int) = !p0.wishLocked(i, j) && !p0.pinned(i, j) && board[i][j] != rest
        // 同じ日に、休でない自由なマスが 2 つ以上ある日を 1 日えらぶ
        val j = (0 until p0.T).first { d -> (0 until p0.S).count { free(it, d) } >= 2 }
        val (i, i2) = (0 until p0.S).filter { free(it, j) }
        val st = capRest(st0, rest, listOf(j)); val p = Problem(st)
        fun rests(b: Array<IntArray>) = (0 until p.S).count { b[it][j] == rest && p.wish[it][j] != rest && p.pin[it][j] != rest }
        fun with(b: Array<IntArray>, who: Int, k: Int) = b.copy2D().also { it[who][j] = k }
        val there = rests(board).let { if (it > 0) "・前から上限 0 の日に在るセル $it" else "" }
        val cell = "${st.staff[i].name} ${dayLabel(st.startDate, j)}=${st.shifts[rest].kigou}"
        val placed = with(board, i, rest)
        assertEquals("必須違反を避けるため、上限 0 の日に置いた: $cell（必須 3→2・変えたセル 1$there。上限 0 の日の人員過剰として数える）", DayCapHardRelief.logLine(st, board, 3, placed, 2))
        assertTrue(DayCapHardRelief.logLine(st, board, 3, placed, 2, leastPlaced = false)!!.endsWith("。時間切れのため、置いた数は最少とは限らない）"))
        assertTrue(DayCapHardRelief.logLine(st, board, 3, placed, 2, leastPlaced = false, leastHard = false)!!.endsWith("。時間切れのため、必須も置いた数も最少とは限らない）"))
        assertTrue(DayCapHardRelief.logLine(st, board, 3, placed, 2, leastHard = false)!!.endsWith("。時間切れのため、必須は最少とは限らない）"))
        // 前の回に置いたセルが残る盤面から、置かずに減った回: 「置いていない」と言い切らず、在る数を添える
        val other = p.allowedShiftsForStaff(i2).first { it != rest && it != board[i2][j] }
        assertEquals("必須違反を減らした。上限 0 の日に新しく置いたセルは無い（必須 3→2・変えたセル 1・前から上限 0 の日に在るセル ${rests(board) + 1}）",
            DayCapHardRelief.logLine(st, placed, 3, with(placed, i2, other), 2))
        assertEquals(null, DayCapHardRelief.logLine(st, board, 3, placed, 3))
    }

    /** 置けるシフトがどれも上限 0 の日（逃げ先が無い）のマスへ置いた分も、置いたと書く。 */
    @Test fun aCellWithNoWayOutIsStillLoggedAsPlaced() {
        val st0 = load("sample_state_v6.json")
        val p0 = Problem(st0)
        val board = st0.schedule.toIntArray2D()
        val j = 0
        val all = (0 until p0.K).associate { "$it,$j" to "0" }
        val st = st0.copy(needDay1 = st0.needDay1 + all, needDay2 = st0.needDay2 + all); val p = Problem(st)
        val i = (0 until p.S).first { !p.wishLocked(it, j) && !p.pinned(it, j) }
        val k = p.allowedShiftsForStaff(i).first { it != board[i][j] }
        assertTrue("前提: 逃げ先が無い", !p.dayCapBanned(i, j, k))
        val line = DayCapHardRelief.logLine(st, board, 3, board.copy2D().also { it[i][j] = k }, 2)!!
        assertTrue(line, line.startsWith("必須違反を避けるため、上限 0 の日に置いた: "))
    }

    /** A の 2 日だけが自由（ほかは希望で固定）。夜の次の日は休しか置けないのに、2 日の休は上限 0。[rest]＝A の休の回数の下限・上限（いまは 2 回）。 */
    private fun nightThenCap(rest: Range?) = MagiState(
        startDate = "2026-12-01", endDate = "2026-12-05",
        shifts = listOf(Shift("休", "休", "", "", ShiftRole.Rest), Shift("日", "日", "", ""), Shift("夜", "夜", "", "")),
        groups = listOf(Group("G0", "G0")), staff = listOf(Staff("A", 0, 0), Staff("B", 0, 0)),
        use2Patterns = false, groupShift = listOf(listOf(1, 1, 1)), groupShiftApt = listOf(listOf("", "", "")),
        schedule = listOf(listOf(2, 1, 0, 1, 0), listOf(1, 1, 0, 1, 0)),
        wishes = mapOf("0,0" to 2, "0,2" to 0, "0,3" to 1, "0,4" to 0, "1,0" to 1, "1,1" to 1, "1,2" to 0, "1,3" to 1, "1,4" to 0),
        staffRange = if (rest == null) emptyMap() else mapOf("0,0" to rest),
        needDay1 = mapOf("0,1" to "0"), needDay2 = emptyMap(), cons1 = emptyList(), cons2 = emptyList(), cons3 = emptyList(),
        cons3n = listOf(C3Row(listOf("夜", "日")), C3Row(listOf("夜", "夜"))), cons3m = emptyList(), cons3mn = emptyList(), cons41 = emptyList(), cons42 = emptyList(),
    )

    /** 回数固定は必須より優先する（3.727.170）: 固定が崩れる手は採らず、止めた固定と「何回にできれば減るか」を返す。ゆるめれば採る。 */
    @Test fun aFixedCountWinsOverTheHardViolation() {
        fun run(rest: Range?): DayCapHardRelief.Result {
            val st = nightThenCap(rest); val b = st.schedule.toIntArray2D()
            return DayCapHardRelief.apply(st, b, UnifiedViolationChecker.check(st, b), Long.MAX_VALUE)
        }
        val held = run(Range("2", "2"))
        assertEquals(1, held.report.hard)
        assertTrue(held.placed.isEmpty())
        assertArrayEquals(nightThenCap(null).schedule.toIntArray2D(), held.schedule)
        val h = held.pinHold!!
        assertEquals(DayCapHardRelief.PinHold(0, "A 12/2(水)=休", listOf(DayCapHardRelief.PinNeed(0, 0, "Aさんの休", 2, 3))), h)
        assertEquals("回数固定（下限＝上限）を優先して置かなかった: A 12/2(水)=休 なら必須 1→0 だが、Aさんの休が 3回（固定 2回）になる。必須を減らすなら、この固定をゆるめる",
            DayCapHardRelief.pinHoldLine(1, h))
        assertEquals(listOf(Triple(0, 0, 1)), held.pinBlocks!!.byTarget())
        for (loose in listOf(null, Range("2", "3"), Range("3", "3"))) {
            val r = run(loose)
            assertEquals("$loose", 0, r.report.hard)
            assertEquals(listOf(Triple(0, 1, 0)), r.placed)
            assertNull(r.pinHold)
            assertNull(r.pinBlocks)
        }
    }

    /** 最適化の全体でも: 必須が残り、終わり方・ログ・固定の影響の札が同じ固定を指す。固定が無ければ上限 0 の日に置いて 0 件。 */
    @Test fun theWholeRunKeepsTheFixedCountAndSaysWhy() = runBlocking {
        suspend fun run(rest: Range?): V6FinalPort.ActionResult {
            val st = nightThenCap(rest)
            return V6FinalPort.handleOptimize(st, st.schedule.toIntArray2D(), secondsRaw = 1, workers = 1, requestedAlgorithm = V6Algorithm.V5, allowImpossible = true, seed = 7L)
        }
        val out = run(Range("2", "2"))
        assertEquals(1, out.report.hard)
        assertEquals(2, out.schedule[0].count { it == 0 })
        assertEquals(listOf(DayCapHardRelief.PinNeed(0, 0, "Aさんの休", 2, 3)), out.stop!!.pinHold!!.pins)
        assertTrue(out.stop!!.capDays)
        assertTrue(out.pinBlocks!!.byTarget().any { it.first == 0 && it.second == 0 })
        assertEquals(1, out.logs.count { it.level == "W" && it.tag == "上限0の日" && it.message.startsWith("回数固定（下限＝上限）を優先して置かなかった: A 12/2(水)=休") })
        val free = run(null)
        assertEquals(0, free.report.hard)
        assertNull(free.stop!!.pinHold)
    }

    /** 実データの形: 全員の全シフトの回数を今の回数に固定すると、固定なしなら減る盤面でも動かさない。知らせた固定を知らせた回数にすれば、知らせた件数まで減る。 */
    @Test fun looseningTheReportedPinsReallyReducesTheHardCount() {
        val st0 = load("sample_state_v6.json")
        val p0 = Problem(st0)
        val rest = p0.restIdx!!
        val board = st0.schedule.toIntArray2D()
        val base = UnifiedViolationChecker.check(st0, board)
        var held = 0
        for (cell in base.violations.filterValues { it == "vio-c3n" }.keys) {
            val (i, j) = cell.split(',').map { it.toInt() }
            if (p0.wishLocked(i, j) || p0.pinned(i, j) || board[i][j] == rest || !p0.mayPlace(i, rest)) continue
            val st = capRest(st0, rest, listOf(j)).copy(staffRange = (0 until p0.S).flatMap { s -> p0.allowedShiftsForStaff(s).map { k ->
                "$s,$k" to board[s].count { it == k }.toString().let { Range(it, it) } } }.toMap())
            val before = UnifiedViolationChecker.check(st, board)
            val r = DayCapHardRelief.apply(st, board, before, Long.MAX_VALUE)
            assertArrayEquals("回数を固定した人が動いた", board, r.schedule)
            val h = r.pinHold ?: continue
            assertTrue(h.hardIf < before.hard)
            val loose = st.copy(staffRange = st.staffRange + h.pins.associate { "${it.staff},${it.shift}" to Range(minOf(it.fixed, it.needed).toString(), maxOf(it.fixed, it.needed).toString()) })
            assertTrue(DayCapHardRelief.apply(loose, board, UnifiedViolationChecker.check(loose, board), Long.MAX_VALUE).report.hard <= h.hardIf)
            held++
        }
        assertTrue("固定で止まる盤面が無い", held > 0)
    }

    @Test fun leavesTheBoardAloneWithoutCapZeroDays() {
        val st = load("sample_state_v6.json")
        val board = st.schedule.toIntArray2D()
        val rep = UnifiedViolationChecker.check(st, board)
        val r = DayCapHardRelief.apply(st, board, rep, Long.MAX_VALUE)
        assertTrue(r.placed.isEmpty())
        assertEquals(rep.hard, r.report.hard)
    }
}
