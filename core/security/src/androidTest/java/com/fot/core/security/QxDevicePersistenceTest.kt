package com.fot.core.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fot.core.p23.qx.QxBudgetLedger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal

/** Runs in a disposable library-test application with its own UID and Keystore. */
@RunWith(AndroidJUnit4::class)
class QxDevicePersistenceTest {
    @Test fun credentialAndBudgetSurviveRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext.applicationContext
        assertEquals("com.fot.qx.devicecheck", context.packageName)
        val vault = QxCredentialVault(context)
        val sealed = File(context.noBackupFilesDir, "qx-openrouter.sealed")
        val ledger = QxBudgetLedger(File(context.noBackupFilesDir, "qx-direct-reservations.v1"))
        val fixture = "qx-local-instrumentation-fixture"
        val cost = BigDecimal("0.007")
        val cap = BigDecimal("0.01")

        fun prepare() {
            assertNull(vault.read())
            assertEquals(0, ledger.total()!!.signum())
            val bytes = fixture.toByteArray()
            assertTrue(vault.save(bytes))
            assertTrue(bytes.all { it.toInt() == 0 })
            assertTrue(sealed.isFile)
            assertFalse(sealed.readText().contains(fixture))
            assertTrue(ledger.reserve("first", cost, cap) is QxBudgetLedger.Result.Reserved)
        }

        fun verify() {
            val recovered = vault.read()
            try { assertArrayEquals(fixture.toByteArray(), recovered) }
            finally { recovered?.fill(0) }
            assertEquals(cost, ledger.total())
            assertTrue(ledger.reserve("first", cost, cap) is QxBudgetLedger.Result.Blocked)
            assertTrue(ledger.reserve("second", cost, cap) is QxBudgetLedger.Result.Blocked)
            val replacement = "replacement-local-test-only".toByteArray()
            assertTrue(vault.save(replacement))
            assertTrue(replacement.all { it.toInt() == 0 })
            val reopened = QxCredentialVault(context)
            val updated = reopened.read()
            try { assertArrayEquals("replacement-local-test-only".toByteArray(), updated) }
            finally { updated?.fill(0) }
            assertTrue(reopened.clear())
            assertFalse(sealed.exists())
            assertNull(vault.read())
            assertEquals(cost, ledger.total())
        }

        when (InstrumentationRegistry.getArguments().getString("phase")) {
            "prepare" -> prepare()
            "verify" -> verify()
            null -> {
                // A regular connectedAndroidTest invocation can also run the suite repeatedly.
                vault.clear()
                val journal = File(context.noBackupFilesDir, "qx-direct-reservations.v1")
                if (journal.exists()) check(journal.delete())
                prepare()
                verify()
            }
            else -> error("Unknown instrumentation phase")
        }
    }
}
