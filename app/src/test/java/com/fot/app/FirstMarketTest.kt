package com.fot.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.FirstMarket
import com.fot.feature.autonomous.FirstMarketScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException

/** What a new phone opens with: no made-up price before the owner asks for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class FirstMarketTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val now = 1_797_292_800_000L + 1_800_000L
    private var online = true
    private val exchange = DownloadTransport { r -> if (online) binanceAnswers { now }.execute(r) else throw IOException("offline") }

    private inner class Phone(dir: File, newInstall: Boolean) {
        val store = LayoutStore.shared(LayoutStore.fileIn(dir))
        val terminal = TerminalController(filesDir = dir, layoutStore = store, wallClockMs = { now })
        val controller = AutonomousController(filesDir = dir, terminal = terminal, liveTransport = { exchange })
        val first = FirstMarket(store, terminal, controller.live, newInstall)
    }

    @After fun dropStores() = LayoutStore.dropSharedInstances()

    private fun settle(until: () -> Boolean) = rule.waitUntil(20_000) { ShadowLooper.idleMainLooper(); until() }

    @Test fun `a new phone opens a real market after the terms are accepted`() {
        val p = Phone(temp.root, newInstall = true)
        assertTrue(p.first.needed)
        assertFalse("nothing is accepted for the owner", p.controller.live.settings.termsAccepted)
        rule.setContent { FotTheme { FirstMarketScreen(p.first, p.controller.live) {} } }
        rule.onNodeWithTag("first_market_live").performScrollTo().performClick()
        settle { !p.first.needed }
        assertEquals("BTCUSDT", p.terminal.state.activePane().instrumentId)
        assertTrue(p.controller.live.settings.active)
        assertFalse(p.terminal.snapshotFor(p.terminal.state.activePane()).isSynthetic)
    }

    @Test fun `without a network it says so and shows no price`() {
        online = false
        val p = Phone(temp.root, newInstall = true)
        rule.setContent { FotTheme { FirstMarketScreen(p.first, p.controller.live) {} } }
        rule.onNodeWithTag("first_market_live").performScrollTo().performClick()
        settle { p.first.problem != null }
        rule.onNodeWithTag("first_market_problem").performScrollTo().assertIsDisplayed()
        assertTrue(p.first.needed)
        online = true
        rule.onNodeWithTag("first_market_live").performScrollTo().performClick()
        settle { !p.first.needed }
    }

    @Test fun `the choice of made-up prices is kept, and an earlier install is not asked`() {
        val dir = temp.newFolder("a")
        val p = Phone(dir, newInstall = true)
        assertNotNull(p.store.section(FirstMarket.SECTION))
        LayoutStore.dropSharedInstances()
        assertTrue("the question is still open at the next start", Phone(dir, newInstall = false).first.needed)
        LayoutStore.dropSharedInstances()
        Phone(dir, newInstall = false).first.useDemo()
        LayoutStore.dropSharedInstances()
        assertFalse(Phone(dir, newInstall = false).first.needed)
        LayoutStore.dropSharedInstances()
        assertFalse(Phone(temp.newFolder("b"), newInstall = false).first.needed)
    }
}
