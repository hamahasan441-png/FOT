package com.fot.feature.autonomous

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.jforex.BankMarket
import com.fot.core.p23.marketdata.live.jforex.InAppBridgeTransport
import com.fot.core.p23.marketdata.live.jforex.JForexDexer
import com.fot.core.p23.marketdata.live.jforex.JForexEngine
import com.fot.core.p23.marketdata.live.jforex.JForexSdk
import dalvik.system.BaseDexClassLoader
import java.io.File
import kotlin.concurrent.thread

/**
 * The JForex SDK of Dukascopy inside FOT. The owner downloads it from the bank, the phone turns it into Android code once,
 * and the owner logs in here. The login and the password stay in memory while FOT runs and are never stored.
 */
class JForexInApp internal constructor(
    private val dir: File?,
    private val sdkTransport: () -> DownloadTransport,
    private val publish: (() -> Unit) -> Unit,
    private val hooks: Hooks = Hooks(),
) {
    /** How the SDK is loaded and started. Tests put a made-up market here, because the SDK is not part of FOT. */
    class Hooks(
        val supported: Boolean = Build.VERSION.SDK_INT >= JForexDexer.MIN_API,
        val load: (jars: List<File>, dexDir: File, progress: (Int, Int) -> Unit) -> ClassLoader = { jars, dexDir, progress ->
            JForexSdk.verify(jars)
            val dexed = JForexDexer.dex(jars, dexDir, progress)
            SdkClassLoader(dexed.joinToString(File.pathSeparator) { it.absolutePath }, JForexInApp::class.java.classLoader!!)
        },
        val start: (ClassLoader, File) -> BankMarketLogin = { loader, home -> EngineLogin(JForexEngine(loader, home, demo = true)) },
    )

    /** What the owner sees. */
    sealed interface Phase {
        data object NeedsDownload : Phase
        data class Working(val text: String) : Phase
        data object Ready : Phase
        data object LoggedIn : Phase
        data class Failed(val text: String) : Phase
    }

    /** The parts of the engine the screens use; a test puts a made-up market behind it. */
    interface BankMarketLogin {
        val market: BankMarket
        fun login(user: String, password: String)
        fun close()
    }

    internal class EngineLogin(private val engine: JForexEngine) : BankMarketLogin {
        override val market: BankMarket get() = engine
        override fun login(user: String, password: String) = engine.login(user, password)
        override fun close() = engine.close()
    }

    var phase: Phase by mutableStateOf(if (installed) Phase.Ready else Phase.NeedsDownload)
        private set
    val available: Boolean get() = hooks.supported && dir != null
    private val sdk get() = dir?.let { JForexSdk(File(it, "sdk"), sdkTransport()) }
    val installed: Boolean get() = dir != null && JForexSdk.LOCKED.all { File(dir, "sdk/${it.name}").isFile }
    @Volatile private var loader: ClassLoader? = null
    @Volatile private var engine: BankMarketLogin? = null
    private val busy: Boolean get() = phase is Phase.Working

    /** Answers the bridge questions while the owner is logged in. */
    val transport: DownloadTransport = InAppBridgeTransport { engine?.market }

    /** Downloads the SDK from the bank and checks every file. */
    fun download() {
        val sdk = sdk ?: return
        if (busy || !available || engine != null) return
        loader = null
        phase = Phase.Working("Checking the Dukascopy SDK")
        thread(name = "fot-jforex-download", isDaemon = true) {
            val failure = runCatching {
                sdk.install { done, of -> publish { phase = Phase.Working("Checking the Dukascopy SDK: $done of $of files") } }
                val stamp = File(dir, "dex/stamp")
                check(!stamp.exists() || stamp.delete()) { "Could not reset the Android SDK cache. Check free space and retry." }
            }.exceptionOrNull()
            publish { phase = if (failure == null) Phase.Ready else Phase.Failed(failure.message ?: "The download failed: ${failure.javaClass.simpleName}.") }
        }
    }

    /** Logs in to the demo account. The first time the SDK is turned into Android code first, which takes some minutes. */
    fun login(user: String, password: String, onLoggedIn: () -> Unit) {
        val sdk = sdk ?: return
        if (busy || !available) return
        if (user.isBlank() || password.isEmpty()) { phase = Phase.Failed("Enter the login and the password of the demo account."); return }
        engine?.close()
        engine = null
        phase = Phase.Working("Checking the saved JForex SDK")
        thread(name = "fot-jforex-login", isDaemon = true) {
            var stage = LoginStage.SDK
            val failure = runCatching {
                val load = loader ?: hooks.load(sdk.jars, File(dir, "dex")) { done, of ->
                    publish { phase = Phase.Working("Turning the SDK into Android code, once: $done of $of files. This takes some minutes.") }
                }.also { loader = it }
                stage = LoginStage.ENGINE
                publish { phase = Phase.Working("Starting the JForex price reader") }
                val made = hooks.start(load, File(dir, "home").apply { mkdirs() })
                stage = LoginStage.CONNECT
                publish { phase = Phase.Working("Logging in to Dukascopy. Connecting to the price server can take up to 2 minutes.") }
                try {
                    made.login(user, password)
                } catch (e: Throwable) {
                    made.close()
                    throw e
                }
                engine = made
            }.exceptionOrNull()
            publish {
                phase = if (failure == null) Phase.LoggedIn else Phase.Failed(describe(stage, failure))
                if (failure == null) onLoggedIn()
            }
        }
    }

    fun logout() {
        engine?.close()
        engine = null
        if (!busy) phase = if (installed) Phase.Ready else Phase.NeedsDownload
    }

    private enum class LoginStage(val label: String) {
        SDK("SDK preparation"), ENGINE("JForex startup"), CONNECT("Demo login and price connection")
    }

    private fun describe(stage: LoginStage, e: Throwable): String {
        // Use the step and exception type only. A server message can contain credentials.
        val causes = generateSequence(e) { it.cause }.take(8).toList()
        val advice = when {
            causes.any { it is javax.net.ssl.SSLException } ->
                "Secure connection failed. Check the phone date, time and network."
            causes.any { it is java.net.UnknownHostException } ->
                "The Dukascopy address could not be resolved. Check Wi-Fi or mobile data."
            causes.any { it is java.util.concurrent.TimeoutException || it is java.net.SocketTimeoutException } ->
                "Dukascopy did not respond in time. Check your connection and try again."
            causes.any { it is java.net.SocketException } ->
                "Could not reach Dukascopy. Check your network and try again."
            causes.any { it is LinkageError || it is ReflectiveOperationException } ->
                "This device could not load JForex. Try Repair SDK or use the Termux bridge."
            stage == LoginStage.SDK -> "Check free storage and use Repair SDK to verify the saved files."
            stage == LoginStage.ENGINE -> "The reader could not start. Use Repair SDK or the Termux bridge."
            else -> "Check the demo account login and password, then try again."
        }
        return "${stage.label} failed (${causes.last().javaClass.simpleName}). $advice"
    }
}

/**
 * Loads the SDK before the app, so that its own libraries win over older copies in Android, such as org.json. The chart
 * window of the SDK needs the desktop Java and is refused, which the SDK expects and handles.
 */
internal class SdkClassLoader(dexPath: String, parent: ClassLoader) : BaseDexClassLoader(dexPath, null, null, parent) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (name == CHARTS) throw ClassNotFoundException("FOT opens no chart window of the SDK.")
        synchronized(this) {
            findLoadedClass(name)?.let { return it }
            if (PARENT_FIRST.any { name.startsWith(it) }) return super.loadClass(name, resolve)
            return try {
                findClass(name)
            } catch (_: ClassNotFoundException) {
                super.loadClass(name, resolve)
            }
        }
    }

    private companion object {
        const val CHARTS = "com.dukascopy.charts.main.DDSChartsControllerImpl"
        val PARENT_FIRST = listOf("java.", "android.", "dalvik.", "kotlin.", "com.fot.")
    }
}
