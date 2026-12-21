package com.fot.core.p23.qx

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.math.BigDecimal

class QxBudgetLedgerTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun persistsAndRejectsDuplicateAndOverspend() {
        val file = folder.newFile()
        val cap = BigDecimal("1.00")
        assertTrue(QxBudgetLedger(file).reserve("a", BigDecimal("0.60"), cap) is QxBudgetLedger.Result.Reserved)
        assertTrue(QxBudgetLedger(file).reserve("a", BigDecimal("0.10"), cap) is QxBudgetLedger.Result.Blocked)
        assertTrue(QxBudgetLedger(file).reserve("b", BigDecimal("0.50"), cap) is QxBudgetLedger.Result.Blocked)
        assertTrue(QxBudgetLedger(file).reserve("c", BigDecimal("0.40"), cap) is QxBudgetLedger.Result.Reserved)
    }
    @Test fun incompleteLedgerFailsClosed() {
        val file = folder.newFile()
        file.writeText("a|0.10")
        assertTrue(QxBudgetLedger(file).reserve("b", BigDecimal("0.10"), BigDecimal.ONE) is QxBudgetLedger.Result.Blocked)
    }
}
