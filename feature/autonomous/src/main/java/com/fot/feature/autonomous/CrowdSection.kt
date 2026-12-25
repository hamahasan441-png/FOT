package com.fot.feature.autonomous

import android.content.Context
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.fot.core.common.format.TimeFormatter
import com.fot.core.common.noted
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.events.SentimentSnapshot
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.sentiment.MyfxbookOutlook
import com.fot.core.p23.marketdata.sentiment.SessionKeeper
import com.fot.core.security.CredentialSlot
import com.fot.core.security.QxCredentialVault
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/** Holds the session until the app ends. */
class SessionInMemory : SessionKeeper {
    @Volatile private var session: String? = null
    override fun read(): String? = session
    override fun save(session: String): Boolean { this.session = session; return true }
    override fun clear(): Boolean { session = null; return true }
}

/** Holds the session encrypted on this phone, outside of every backup. */
class SessionInVault(context: Context) : SessionKeeper {
    private val vault = QxCredentialVault(context, CredentialSlot.MYFXBOOK)
    override fun read(): String? = vault.read()?.let { bytes -> String(bytes, Charsets.UTF_8).also { bytes.fill(0) } }
    override fun save(session: String): Boolean = vault.save(session.toByteArray(Charsets.UTF_8))
    override fun clear(): Boolean = vault.clear()
}

/** Asks the site for the owner, in the background and never more often than its free plan allows. */
class CrowdController internal constructor(file: File?, transport: () -> DownloadTransport, keeper: SessionKeeper, nowMs: () -> Long, private val publish: (() -> Unit) -> Unit) {
    private val source = MyfxbookOutlook(file, transport, keeper, nowMs)
    private val work by lazy { Executors.newSingleThreadExecutor { Thread(it, "fot-crowd").apply { isDaemon = true } } }

    /** Null until the phone has looked. */
    var signedIn: Boolean? by mutableStateOf(null)
        private set
    var busy: Boolean by mutableStateOf(false)
        private set
    var message: String? by mutableStateOf(null)
        private set
    private var changes: Int by mutableStateOf(0)

    fun look() { if (signedIn == null) act { null } }
    fun signIn(email: String, password: String, symbol: String) = act { source.signIn(email, password) ?: source.load(symbol) }
    fun signOut() = act { source.signOut() }
    fun forget() = act { if (source.forget()) null else "The numbers could not be deleted." }
    fun load(symbol: String) = act { source.load(symbol) }

    /** What the phone knows now. While the owner is signed in, new numbers are asked for when they are due. */
    fun known(symbol: String): List<SentimentSnapshot> {
        if (signedIn == null) look() else if (signedIn == true && !busy && source.wants(symbol)) load(symbol)
        return stored(symbol)
    }

    /** The same without a request. */
    fun stored(symbol: String): List<SentimentSnapshot> { changes; return source.known(symbol) }

    private fun act(job: () -> String?) {
        if (busy) return
        busy = true
        message = null
        work.execute {
            val said = runCatching(job).noted("Positions of small traders").getOrElse { "It did not work: ${it.javaClass.simpleName}." }
            val inside = source.signedIn
            publish { busy = false; signedIn = inside; message = said; changes++ }
        }
    }
}

@Composable
internal fun CrowdSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val crowd = controller.crowd
    val symbol = controller.terminal.symbolOf(controller.terminal.state.activePane())
    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Positions of small traders",
        subtitle = "Myfxbook counts how its members stand in each market. It needs your own free account there. The members of one site are not the market, and nobody has shown that the numbers help.",
    ) {
        Column(Modifier.fillMaxWidth().testTag("crowd"), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            if (crowd.signedIn == true) {
                val known = crowd.stored(symbol)
                val now = known.lastOrNull()
                if (now == null) FotNotice("Nothing newer than ${MyfxbookOutlook.OLD_MS / 3_600_000} hours is known for $symbol.")
                else {
                    fun percent(x: Double) = String.format(Locale.ROOT, "%.1f %%", x)
                    FotKeyValueRow("Long / short in $symbol", "${percent(now.longPct)} / ${percent(now.shortPct)} of the lots")
                    now.positions?.let { FotKeyValueRow("Open positions", "$it") }
                    FotKeyValueRow("Asked at", TimeFormatter.Utc.record(now.knownMs))
                }
                QuantActionRow {
                    FotButton("Load for $symbol", onClick = { crowd.load(symbol) }, enabled = !crowd.busy, size = FotButtonSize.SMALL, testTag = "crowd_load")
                    FotButton("Sign out", onClick = { crowd.signOut() }, enabled = !crowd.busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "crowd_out")
                    if (known.isNotEmpty()) FotButton("Delete the numbers", onClick = { crowd.forget() }, enabled = !crowd.busy, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "crowd_forget")
                }
            } else {
                // The password is never saved, also not for a turned phone.
                var email by remember { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                FotTextField(email, { email = it.take(120) }, label = "Email of your Myfxbook account", testTag = "crowd_email")
                OutlinedTextField(
                    value = password, onValueChange = { if (it.length <= 128) password = it }, modifier = Modifier.fillMaxWidth().testTag("crowd_password"),
                    singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
                FotNotice("The site wants the password inside the address of the encrypted request, so it could stand in the records of the site. Use a password that you use nowhere else. FOT sends it once and does not keep it.")
                FotButton("Sign in", onClick = { crowd.signIn(email.trim(), password, symbol); password = "" }, enabled = !crowd.busy && email.isNotBlank() && password.isNotEmpty(), size = FotButtonSize.SMALL, testTag = "crowd_in")
            }
            if (crowd.busy && crowd.signedIn != null) FotInlineLoading(label = "Asking Myfxbook", modifier = Modifier.testTag("crowd_busy"))
            crowd.message?.let { FotNotice(it, testTag = "crowd_message") }
        }
    }
    LaunchedEffect(Unit) { crowd.look() }
}
