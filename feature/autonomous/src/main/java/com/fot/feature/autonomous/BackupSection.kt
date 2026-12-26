package com.fot.feature.autonomous

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.backup.AppBackup
import com.fot.core.p23.backup.BackupManifest
import com.fot.core.p23.backup.BackupResult
import com.fot.core.p23.backup.RestoreOutcome
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

/**
 * Saves what FOT stored to a file of the owner and takes it back. [restart] ends the app and opens it again;
 * [outcome] is what the start of the app did with a restore.
 */
class BackupController(private val backup: AppBackup, val versionCode: Int, private val controller: AutonomousController, outcome: RestoreOutcome, private val restart: () -> Unit) {
    /** What runs now, or null. */
    var working: String? by mutableStateOf(null)
        private set
    var message: String? by mutableStateOf(null)
        private set
    /** A checked backup that waits for the owner's yes. */
    var prepared: BackupManifest? by mutableStateOf(null)
        private set
    /** Bytes of the data and of the price history, once they are counted. */
    var sizes: Pair<Long, Long>? by mutableStateOf(null)
        private set
    /** Bytes of the data from before the last restore, or null. */
    var earlier: Long? by mutableStateOf(null)
        private set
    /** Opens the chosen file again, which waits for its password, or null. */
    var locked: (() -> InputStream?)? by mutableStateOf(null)
        private set
    /** The password of the backup that is saved next. It stays only in the memory of the process. */
    private var password: CharArray? = null
    /** Said once after the start that finished a restore. */
    var notice: String? by mutableStateOf(
        when (outcome) {
            RestoreOutcome.NONE -> null
            RestoreOutcome.RESTORED -> "The restore is done. The data from before it is kept in Settings > Storage and integrity."
            RestoreOutcome.FAILED -> "The restore did not work. FOT still has the data from before it."
        },
    )
        private set

    fun noticeShown() { notice = null }

    /** Counts the stored bytes. */
    fun look() {
        thread(name = "fot-backup-size", isDaemon = true) {
            val all = runCatching { backup.sizes() to backup.earlierBytes() }.getOrNull() ?: return@thread
            controller.publish { sizes = all.first; earlier = all.second }
        }
    }

    /** One job at a time, and none while research writes its records. [work] gives the text for the owner. */
    private fun run(what: String, work: () -> String?) {
        if (working != null) return
        (controller.researchRunning() ?: "The paper desk is taking in new candles.".takeIf { controller.desk.busy })?.let { message = "$it Try again when it is finished or paused."; return }
        working = what
        message = null
        thread(name = "fot-backup", isDaemon = true) {
            val said = runCatching(work).getOrElse { "It did not work: ${it.javaClass.simpleName}." }
            controller.publish { working = null; message = said; look() }
        }
    }

    /** Keeps the password while the owner chooses a place for the file. */
    fun keep(password: String?) { this.password = password?.toCharArray() }

    /** Writes the backup and reads it again from the file, because only that shows that it arrived whole. [lock]ed it is never written without its password. */
    fun save(write: () -> OutputStream?, read: () -> InputStream?, priceHistory: Boolean, lock: Boolean = false) = run("Saving the backup") {
        val secret = if (lock) password ?: return@run "Android closed FOT while you chose a place, and the password was not kept. Nothing was written. Write the password again." else null
        password = null
        val out = write() ?: return@run "The file could not be opened."
        val made = backup.write(out, priceHistory, secret)
        when (made) {
            is BackupResult.Refused -> made.message
            is BackupResult.Locked -> null
            is BackupResult.Done -> {
                val found = read()?.let { backup.check(it, secret) }
                val left = if (made.leftOut.isEmpty()) "" else " Left out, because a text like an AI key is in it: ${made.leftOut.joinToString { it.substringAfterLast('/') }}."
                if ((found as? BackupResult.Done)?.manifest == made.manifest) "The backup is saved${if (secret == null) "" else ", locked with your password,"} and was read back: ${about(made.manifest)}.$left"
                else "The file was written but could not be read back whole. ${(found as? BackupResult.Refused)?.message.orEmpty()} Do not rely on it; save the backup again to another place.".replace("  ", " ")
            }
        }
    }

    /** Checks a file and unpacks it next to the data. Nothing is replaced yet. */
    fun open(read: () -> InputStream?) = open(read, null)

    fun open(read: () -> InputStream?, password: String?) {
        if (working == null) { prepared = null; locked = null }
        run("Checking the file") {
            when (val r = read()?.let { backup.prepare(it, password?.toCharArray()) }) {
                null -> "The file could not be opened."
                is BackupResult.Locked -> { controller.publish { locked = read }; if (r.wrong) "This password does not open the file, or the start of the file is damaged. Nothing was changed." else null }
                is BackupResult.Refused -> r.message + " Nothing was changed."
                is BackupResult.Done -> { controller.publish { prepared = r.manifest }; null }
            }
        }
    }

    fun cancel() {
        if (working != null) return
        prepared = null
        locked = null
        run("Removing the unpacked file") { backup.cancel(); null }
    }

    /** The owner agreed to take the prepared backup. */
    fun replace() = run("Replacing the data") { if (backup.agree()) { again(); null } else "The backup is not ready any more. Choose the file again." }

    fun goBack() = run("Going back") { if (backup.goBack()) { again(); null } else "There is no earlier data any more." }

    fun deleteEarlier() = run("Deleting the earlier data") { backup.deleteEarlier(); "The data from before the last restore is deleted." }

    private fun again() = controller.publish { restart() }

    companion object {
        fun about(m: BackupManifest): String =
            "${fmtTime(m.createdAtMs)}, FOT ${m.versionName}, ${m.files.size} files, ${storageSize(m.bytes)}, ${if (m.priceHistory) "with" else "without"} price history"
    }
}

/** The backup of the app: save it, take it back, or return to what was there before. */
@Composable
internal fun BackupSection(backups: BackupController) {
    val t = FotTheme.tokens
    val resolver = LocalContext.current.contentResolver
    // Kept, because Android can make the screen again while the file picker is open.
    var prices by rememberSaveable { mutableStateOf(true) }
    var lock by rememberSaveable { mutableStateOf(false) }
    // Never in the saved state of the screen, which Android writes to a file.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) backups.save({ resolver.openOutputStream(uri, "wt") }, { resolver.openInputStream(uri) }, prices)
    }
    // Other bytes than a ZIP file, so another kind of file.
    val createLocked = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) backups.save({ resolver.openOutputStream(uri, "wt") }, { resolver.openInputStream(uri) }, prices, lock = true)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) backups.open { resolver.openInputStream(uri) }
    }
    LaunchedEffect(backups) { backups.look() }
    val idle = backups.working == null

    FotPanelSection(title = "Backup", style = FotPanelStyle.CARD, testTag = "backup",
        subtitle = "One file with your research, paper trades, drawings, chats and settings. Without it they are lost when FOT is removed from this phone.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            backups.sizes?.let { (data, history) -> FotKeyValueRow("Stored now", "${storageSize(data)} and ${storageSize(history)} of price history") }
            QuantActionRow {
                FotFilterChip("With price history", prices, { prices = !prices }, testTag = "backup_prices")
                FotFilterChip("Lock with a password", lock, { lock = !lock }, testTag = "backup_lock")
            }
            if (lock) {
                PasswordField("Password, at least $MIN_PASSWORD characters", password, "backup_password") { password = it }
                PasswordField("The same password again", again, "backup_password_again") { again = it }
            }
            FotNotice(
                "AI keys are never in the file. " + if (lock) "Write the password down: without it nobody can open the file, not even FOT." else "Without a password, whoever has the file can read your research and chats.",
                tone = t.colors.textSecondary,
            )
            QuantActionRow {
                FotButton("Save a backup", {
                    val name = "fot-backup-${fmtTime(System.currentTimeMillis()).take(10)}"
                    if (lock) { backups.keep(password); password = ""; again = ""; createLocked.launch("$name.fotlock") } else create.launch("$name.zip")
                }, enabled = idle && (!lock || password.length >= MIN_PASSWORD && password == again), size = FotButtonSize.SMALL, testTag = "backup_save")
                FotButton("Restore from a file", { open.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }, enabled = idle,
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "backup_open")
            }
            backups.working?.let { FotNotice("$it…", tone = t.colors.textSecondary, testTag = "backup_working") }
            backups.message?.let { FotNotice(it, tone = t.colors.textPrimary, testTag = "backup_message") }
            backups.locked?.let { read ->
                var word by remember(read) { mutableStateOf("") }
                PasswordField("The password of this file", word, "backup_open_password") { word = it }
                QuantActionRow {
                    FotButton("Open it", { backups.open(read, word) }, enabled = idle && word.isNotEmpty(), size = FotButtonSize.SMALL, testTag = "backup_unlock")
                    FotButton("Cancel", backups::cancel, enabled = idle, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "backup_unlock_cancel")
                }
            }
            backups.prepared?.let { m ->
                FotNotice(
                    "The file is whole: ${BackupController.about(m)}. It replaces what FOT holds now" + (if (m.priceHistory) "" else ", except the price history") + ", and FOT starts again. " +
                        "What it replaces stays on this phone until you delete it." + if (m.versionCode > backups.versionCode) " A newer FOT made it, so this version may not show all of it." else "",
                    tone = t.colors.warning, testTag = "backup_prepared",
                )
                QuantActionRow {
                    FotButton("Replace and restart", backups::replace, enabled = idle, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "backup_replace")
                    FotButton("Cancel", backups::cancel, enabled = idle, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "backup_cancel")
                }
            }
            backups.earlier?.let { bytes ->
                FotKeyValueRow("Data from before the last restore", storageSize(bytes))
                QuantActionRow {
                    AskTwice("Go back to it", "Yes, go back and restart", "backup_back", idle, backups::goBack)
                    AskTwice("Delete it", "Yes, delete it for good", "backup_delete", idle, backups::deleteEarlier)
                }
            }
        }
    }
}

private const val MIN_PASSWORD = 10

@Composable
private fun PasswordField(label: String, value: String, tag: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, modifier = Modifier.fillMaxWidth().testTag(tag), singleLine = true, label = { Text(label) },
    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
)

/** The first tap only asks. */
@Composable
private fun AskTwice(label: String, sure: String, tag: String, enabled: Boolean, act: () -> Unit) {
    var asked by remember { mutableStateOf(false) }
    FotButton(if (asked) sure else label, { if (asked) act(); asked = !asked }, enabled = enabled,
        variant = if (asked) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = tag)
}
