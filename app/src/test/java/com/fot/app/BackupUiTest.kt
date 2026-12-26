package com.fot.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.backup.AppBackup
import com.fot.core.p23.backup.RestoreOutcome
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.BackupController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.zip.ZipFile

/** The owner saves everything to one file, loses the app and gets it back on a new installation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class BackupUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After fun end() = LayoutStore.dropSharedInstances()

    /** One installation of the app on a phone. [start] is what Android does with it. */
    private inner class Phone(name: String) {
        val files: File = temp.newFolder(name)
        var restarts = 0
        lateinit var controller: AutonomousController
        val backups: BackupController get() = controller.backups!!

        fun start(): RestoreOutcome {
            // A restart ends the process, and with it what the process kept of the layout file.
            LayoutStore.dropSharedInstances()
            val outcome = AppBackup(files, 6, "0.4.0").finish()
            val dir = File(files, "fot")
            controller = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir), persist = true)
            controller.backups = BackupController(AppBackup(files, 6, "0.4.0"), 6, controller, outcome) { restarts++ }
            return outcome
        }
    }

    private val file by lazy { File(temp.newFolder("downloads"), "fot-backup.zip") }
    private val pickers = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                if (contract is ActivityResultContracts.CreateDocument) file.createNewFile()
                dispatchResult(requestCode, Uri.fromFile(file))
            }
        }
    }

    private var shown: AutonomousController? by mutableStateOf(null)
    private fun show(phone: Phone) {
        val first = shown == null
        shown = phone.controller
        if (first) rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) {
                FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(shown!!, startOpen = setOf(SettingsCategory.STORAGE)) } }
            }
        }
        rule.waitForIdle()
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitUntil(what: () -> Boolean) { rule.waitUntil(20_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun shows(tag: String, text: String) { rule.onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag))).assertExists() }
    private fun said(phone: Phone, text: String) {
        waitUntil { phone.backups.working == null && phone.backups.message != null }
        assertTrue(phone.backups.message, text in phone.backups.message!!)
        shows("backup_message", text)
    }

    @Test
    fun everythingComesBackOnANewInstallation() {
        val old = Phone("old").apply { start() }
        old.controller.terminal.toggleLinkSymbol()
        val linked = old.controller.terminal.state.linkedSymbol
        old.controller.importTestGold(500, seed = 1)
        val dataset = old.controller.datasetCatalog!!.list().single().datasetId
        show(old)
        click("backup_save")
        said(old, "is saved and was read back")
        assertTrue(ZipFile(file).use { z -> z.entries().asSequence().any { "datasets" in it.name } })

        val new = Phone("new").apply { start() }
        assertTrue(new.controller.datasetCatalog!!.list().isEmpty())
        show(new)
        click("backup_open")
        waitUntil { new.backups.prepared != null && new.backups.working == null }
        shows("backup_prepared", "with price history")
        assertEquals("the owner has not agreed yet", 0, new.restarts)
        click("backup_replace")
        waitUntil { new.restarts == 1 }

        assertEquals(RestoreOutcome.RESTORED, new.start())
        assertNotNull(new.backups.notice)
        assertEquals(dataset, new.controller.datasetCatalog!!.list().single().datasetId)
        assertEquals("the settings of the chart come back too", linked, new.controller.terminal.state.linkedSymbol)
        assertEquals(emptyList<String>(), new.controller.loadWarnings())

        // And back to what this installation had before.
        show(new)
        waitUntil { new.backups.earlier != null }
        click("backup_back")
        assertEquals("the first tap only asks", 1, new.restarts)
        click("backup_back")
        waitUntil { new.restarts == 2 }
        assertEquals(RestoreOutcome.RESTORED, new.start())
        assertTrue(new.controller.datasetCatalog!!.list().isEmpty())
        show(new)
        waitUntil { new.backups.earlier != null }
        click("backup_delete")
        click("backup_delete")
        said(new, "is deleted")
        waitUntil { new.backups.earlier == null }
        assertEquals(RestoreOutcome.NONE, new.start())
    }

    @Test
    fun aPasswordLocksTheFile() {
        val old = Phone("old").apply { start() }
        old.controller.terminal.toggleLinkSymbol()
        show(old)
        click("backup_lock")
        fun enabled(tag: String) = SemanticsProperties.Disabled !in rule.onNodeWithTag(tag).fetchSemanticsNode().config
        rule.onNodeWithTag("backup_password").performTextInput("ten letters")
        assertFalse("written once only", enabled("backup_save"))
        rule.onNodeWithTag("backup_password_again").performTextInput("ten letters")
        assertTrue(enabled("backup_save"))
        click("backup_save")
        said(old, "locked with your password")
        assertEquals("FOTLOCK1", String(file.readBytes().copyOf(8)))

        // Without the password in memory nothing is written, above all no open file.
        file.writeText("other")
        rule.runOnIdle { old.backups.save({ file.outputStream() }, { file.inputStream() }, priceHistory = true, lock = true) }
        said(old, "the password was not kept")
        assertEquals("other", file.readText())

        rule.runOnIdle { old.backups.keep("ten letters"); old.backups.save({ file.outputStream() }, { file.inputStream() }, priceHistory = true, lock = true) }
        said(old, "locked with your password")
        val new = Phone("new").apply { start() }
        show(new)
        click("backup_open")
        waitUntil { new.backups.locked != null && new.backups.working == null }
        rule.onNodeWithTag("backup_open_password").performTextInput("ten letterz")
        click("backup_unlock")
        said(new, "does not open the file")
        waitUntil { new.backups.locked != null }
        rule.onNodeWithTag("backup_open_password").performTextReplacement("ten letters")
        click("backup_unlock")
        waitUntil { new.backups.prepared != null && new.backups.working == null }
        rule.onNodeWithTag("backup_open_password").assertDoesNotExist()
        shows("backup_prepared", "The file is whole")
    }

    @Test
    fun aWrongFileAndACancelChangeNothing() {
        val phone = Phone("phone").apply { start() }
        phone.controller.importTestGold(500, seed = 1)
        show(phone)
        click("backup_prices")
        click("backup_save")
        said(phone, "nothing to save yet except price history")
        phone.controller.terminal.toggleLinkSymbol()
        click("backup_save")
        said(phone, "without price history")
        assertFalse(ZipFile(file).use { z -> z.entries().asSequence().any { "datasets" in it.name } })
        click("backup_open")
        waitUntil { phone.backups.prepared != null && phone.backups.working == null }
        shows("backup_prepared", "except the price history")
        click("backup_cancel")
        waitUntil { phone.backups.working == null }
        rule.onNodeWithTag("backup_prepared").assertDoesNotExist()

        file.writeBytes(file.readBytes().copyOf(200))
        click("backup_open")
        said(phone, "Nothing was changed")
        assertNull(phone.backups.prepared)
        assertEquals(0, phone.restarts)
        assertEquals(RestoreOutcome.NONE, phone.start())
        assertEquals(1, phone.controller.datasetCatalog!!.list().size)
    }

    @Test
    fun theAppTakesAnAgreedBackupBeforeItOpensItsFiles() {
        val source = temp.newFolder("source").also { File(it, "fot").mkdirs(); File(it, "fot/mark.txt").writeText("from the backup") }
        file.outputStream().use { AppBackup(source, 1, "1").write(it, true) }
        File(context.filesDir, "fot").mkdirs()
        File(context.filesDir, "fot/mark.txt").writeText("before")
        assertNotNull(appBackup(context).prepare(file.inputStream()))
        assertTrue(appBackup(context).agree())

        // What Android calls when the app starts.
        (context.applicationContext as FotApplication).onCreate()
        assertEquals("from the backup", File(context.filesDir, "fot/mark.txt").readText())
        val app = FotControllers.shared(context)
        assertNotNull("the app has the section", app.autonomous.backups)
        assertNotNull(appBackup(context).earlierBytes())
    }
}
