package com.magi.app.v6

import com.magi.app.model.MagiState
import com.magi.app.model.StateParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** 上限 0 の日を守るせいで残る必須違反は、その日に置いて減らす。必須が減らない手は採らない。 */
class DayCapHardReliefTest {
    private fun load(name: String): MagiState = StateParser.parse(javaClass.getResource("/$name")!!.readText())!!

    private fun capRest(st: MagiState, rest: Int, days: List<Int>) = st.copy(
        needDay1 = st.needDay1 + days.associate { "$rest,$it" to "0" }, needDay2 = st.needDay2 + days.associate { "$rest,$it" to "0" })

    @Test fun placesOnACapZeroDayOnlyWhenTheHardCountDrops() {
        val st0 = load("sample_state_v6.json")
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
        val st0 = load("sample_state_v6.json")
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
        val st0 = load("sample_state_v6.json")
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

    @Test fun leavesTheBoardAloneWithoutCapZeroDays() {
        val st = load("sample_state_v6.json")
        val board = st.schedule.toIntArray2D()
        val rep = UnifiedViolationChecker.check(st, board)
        val r = DayCapHardRelief.apply(st, board, rep, Long.MAX_VALUE)
        assertTrue(r.placed.isEmpty())
        assertEquals(rep.hard, r.report.hard)
    }
}
