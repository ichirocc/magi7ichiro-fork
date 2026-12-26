package com.magi.app.ui

import com.magi.app.v6.C1PlateauDiagnosis
import com.magi.app.v6.CoverageDiagnosis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「直せない理由」のカードに並ぶ種類（[unfixableRows]）。 */
class UnfixableRowsTest {
    @Test fun emptyWhenNothingIsStuck() {
        assertTrue(unfixableRows(UiState()).isEmpty())
        assertTrue(unfixableRows(UiState(coverageDiag = CoverageDiagnosis(0, 0, 0, emptyList()), c1Plateau = C1PlateauDiagnosis(0, emptyList()))).isEmpty())
    }

    @Test fun onlyKindsWithContentHardFirst() {
        val rows = unfixableRows(UiState(
            coverageDiag = CoverageDiagnosis(0, 0, 0, emptyList(), totalSurplus = 2),
            c1Plateau = C1PlateauDiagnosis(3, emptyList()),
            observedPinBlockedAttempts = 7,
        ))
        assertEquals(listOf(UnfixableKind.COVERAGE, UnfixableKind.C1, UnfixableKind.PIN), rows.map { it.kind })
        assertEquals(listOf("人員過剰", "期間の制約", "回数の固定"), rows.map { it.title })
        assertEquals(listOf("過剰 2人", "残り 3件（原因は未確定）", "見送った手 7回以上"), rows.map { it.sub })
        assertTrue(rows.none { it.hard })
    }
}
