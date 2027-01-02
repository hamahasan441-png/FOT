package com.fot.feature.autonomous

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.fot.core.common.noted
import com.fot.core.p23.omega.ai.phone.PhoneAgentModel
import com.fot.core.p23.omega.ai.phone.PhoneEngine
import com.fot.core.p23.omega.ai.phone.PhoneImport
import com.fot.core.p23.omega.ai.phone.PhoneModelFile
import com.fot.core.p23.omega.ai.phone.PhoneModelStore
import com.fot.core.p23.omega.ai.phone.PhonePrompt
import com.fot.core.p23.omega.ai.phone.PhoneReply
import com.fot.core.p23.omega.ai.phone.PhoneRequest
import com.fot.core.p23.qx.chat.ChatPrompt
import com.fot.core.p23.storage.filesBelow
import com.fot.core.phonemodel.ModelAnswer
import com.fot.core.phonemodel.ModelQuestion
import com.fot.core.phonemodel.ModelSetup
import com.fot.core.phonemodel.PhoneModelClient
import java.io.File
import java.io.InputStream
import java.math.BigDecimal
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Runs a model file. [ask] blocks until there is an answer. */
interface PhoneRuntime {
    fun ask(setup: ModelSetup, question: ModelQuestion, characters: (Int) -> Unit): ModelAnswer
    fun cancel()
    fun close()
}

/**
 * The model file of this phone: its import, a short test and the way to Master AI. There is one for the whole app, so an
 * import or an answer goes on when the owner opens another page. State changes on the main thread.
 */
class PhoneModels(private val store: PhoneModelStore, private val cache: File, private val runtime: PhoneRuntime,
    /** The library exists for 64-bit ARM phones only. */ val supported: Boolean,
    /** All memory of this phone. */ private val memory: Long, private val main: (() -> Unit) -> Unit) {
    /** What the last test showed. */
    class Trial(val good: Boolean, val text: String, val times: String)

    var file: PhoneModelFile? by mutableStateOf(null)
        private set
    /** Bytes that the import copied until now, or null when none runs. */
    var copied: Long? by mutableStateOf(null)
        private set
    var expected: Long? by mutableStateOf(null)
        private set
    /** True after an import, until the page has offered the new model to Master AI. */
    internal var fresh: Boolean by mutableStateOf(false)
    var notice: String? by mutableStateOf(null)
        private set
    var trial: Trial? by mutableStateOf(null)
        private set
    /** The model answers something now. */
    var working: Boolean by mutableStateOf(false)
        private set
    /** The page has read what is stored. */
    var ready: Boolean by mutableStateOf(false)
        private set

    private val worker by lazy { Executors.newSingleThreadExecutor { job -> Thread(job, "fot-phone-model").apply { isDaemon = true } } }
    private var loaded = false
    @Volatile private var stopImport = false

    fun load() {
        if (loaded) return
        loaded = true
        worker.execute { store.clean(); show(store.file()) }
    }

    private fun show(f: PhoneModelFile?) = main { file = f; ready = true }

    val smallMemory: Boolean get() = memory in 1 until LEAST_MEMORY
    /** Bytes of the model and of what the library prepared for it. Reads the storage. */
    fun bytes(): Long = store.bytes + cache.filesBelow().sumOf(File::length)

    fun import(name: String, size: Long?, open: () -> InputStream?) {
        if (copied != null) return
        copied = 0
        expected = size
        notice = null
        stopImport = false
        worker.execute {
            var shown = 0L
            val r = runCatching { store.import(name, size, open, { stopImport }) { n -> if (n - shown >= SHOWN_STEP) { shown = n; main { if (copied != null) copied = n } } } }
                .noted("Import of a model file").getOrElse { PhoneImport.Refused("The import stopped at an unexpected error.") }
            if (r is PhoneImport.Done) { runtime.close(); clearCache() }
            main {
                copied = null
                when (r) {
                    is PhoneImport.Refused -> notice = r.reason
                    is PhoneImport.Done -> { file = r.file; fresh = true; trial = null }
                }
            }
        }
    }

    fun stopImport() { stopImport = true }

    fun delete() {
        if (working || copied != null) return
        trial = null
        worker.execute {
            runtime.close()
            val gone = store.delete()
            clearCache()
            show(store.file())
            main { notice = if (gone) null else "The file could not be deleted." }
        }
    }

    private fun clearCache() { cache.listFiles().orEmpty().forEach { it.deleteRecursively() } }

    /** Lets the graphics chip try once more. */
    fun tryGpuAgain() = worker.execute { show(store.gpuProblem("")) }

    /** Asks one short question, so the owner sees whether the model works here, on what, and how fast. */
    fun test() {
        val f = file ?: return
        if (working) return
        trial = null
        notice = null
        val engine = engine(f.id)
        worker.execute {
            val r = engine.run(PhoneRequest("Answer in one short sentence.", "What does a moving average show on a price chart?", output = 80))
            val a = engine.last
            val place = if (store.file()?.gpuProblem.isNullOrEmpty()) "Graphics chip" else "Processor"
            main {
                trial = when (r) {
                    is PhoneReply.Failed -> Trial(false, r.reason, "")
                    is PhoneReply.Text -> Trial(r.text.isNotBlank(), PhonePrompt.plain(r.text).ifEmpty { "The model wrote nothing." },
                        a?.let { "$place: ready after ${seconds(it.loadMs)}, answer after ${seconds(it.answerMs)}" }.orEmpty())
                }
            }
        }
    }

    fun stopTest() = runtime.cancel()

    // ------------------------------------------------------------------ the way to Master AI

    /** One question at a time: two engines would need twice the memory. */
    private val turn = ReentrantLock(true)
    @Volatile private var active: Engine? = null

    fun engine(id: String): Engine = Engine(id)

    /** [id] names the file that the owner chose. When another one took its place, it does not answer in its name. */
    inner class Engine internal constructor(private val id: String) : PhoneEngine {
        override val context: Int = store.file()?.context ?: 4_096
        internal var last: ModelAnswer? = null
        @Volatile private var stopped = false

        override fun cancel() { stopped = true; if (active === this) runtime.cancel() }

        override fun run(request: PhoneRequest, characters: (Int) -> Unit): PhoneReply {
            stopped = false
            if (!supported) return PhoneReply.Failed(UNSUPPORTED)
            while (!turn.tryLock(TURN_MS, TimeUnit.MILLISECONDS)) if (stopped) return PhoneReply.Failed(STOPPED)
            try {
                active = this
                main { working = true }
                val f = store.file() ?: return PhoneReply.Failed("There is no model file on this phone. Import it in Settings.")
                if (f.id != id) return PhoneReply.Failed("The model file of this phone is another one now. Choose it in Settings.")
                return answer(f, ModelQuestion(request.system, request.user, request.tools, request.turns, request.then, request.output, request.more), characters)
            } finally {
                active = null
                main { working = false }
                turn.unlock()
            }
        }

        private fun ask(f: PhoneModelFile, gpu: Boolean, q: ModelQuestion, characters: (Int) -> Unit) =
            runtime.ask(ModelSetup(store.path(f).path, cache.path, gpu), q, characters).also { last = it }

        private fun answer(f: PhoneModelFile, q: ModelQuestion, characters: (Int) -> Unit): PhoneReply {
            val gpu = f.gpuProblem.isEmpty()
            var a = ask(f, gpu, q, characters)
            // Android can end the process when it needs memory for something else. That says nothing about the graphics chip.
            if (a.state == ModelAnswer.State.DIED && !stopped) a = ask(f, gpu, q, characters)
            if (gpu && a.state in BROKEN && !stopped) {
                val why = words(a)
                a = ask(f, false, q, characters)
                // Only when the processor can do the same work, the graphics chip was the reason.
                if (a.state == ModelAnswer.State.DONE) show(store.gpuProblem(why))
            }
            return when (a.state) {
                ModelAnswer.State.DONE -> PhoneReply.Text(a.text, a.tokens)
                ModelAnswer.State.TOO_LONG -> PhoneReply.Failed(words(a), tooLong = true)
                else -> PhoneReply.Failed(words(a))
            }
        }
    }

    private fun words(a: ModelAnswer): String = when (a.state) {
        ModelAnswer.State.DONE -> ""
        ModelAnswer.State.TOO_LONG -> "The question is too long for the model on this phone."
        ModelAnswer.State.DIED -> "The process of the model ended, most often because the phone had too little free memory. Close other apps and try again."
        ModelAnswer.State.SILENT -> "The model gave no sign of life for minutes and was stopped."
        ModelAnswer.State.STOPPED -> STOPPED
        else -> "The model could not work: ${a.text.take(200)}"
    }

    internal fun agentOffer(model: String, id: String, requests: Int): AgentPrice = refusal(id)?.let { AgentPrice.None(it) }
        ?: AgentPrice.Offer(model, "This phone", requests, BigDecimal.ZERO, nativeCalls = true) { PhoneAgentModel(engine(id), it) }

    internal fun answerOffer(question: ChatPrompt, id: String): AiPrice = refusal(id)?.let { AiPrice.None(it) }
        ?: AiPrice.Offer(question.model, "This phone", BigDecimal.ZERO, question.text()) { PhoneAgentModel.answer(engine(id), question, it) }

    private fun refusal(id: String): String? = when {
        !supported -> UNSUPPORTED
        store.file()?.id != id -> "The model file that you chose is not on this phone any more. Import it in Settings."
        else -> null
    }

    companion object {
        internal const val UNSUPPORTED = "This phone cannot run a model: the library of Google needs a 64-bit ARM processor."
        private const val STOPPED = "The model was stopped."
        private const val TURN_MS = 200L
        private const val SHOWN_STEP = 8_000_000L
        /** Phones with less end the model often. */
        private const val LEAST_MEMORY = 5_500_000_000L
        private val BROKEN = setOf(ModelAnswer.State.FAILED, ModelAnswer.State.DIED, ModelAnswer.State.SILENT)

        private fun seconds(ms: Long) = "%.1f s".format(java.util.Locale.ROOT, ms / 1_000.0)

        /** Tests put their own here, and null afterwards. */
        @Volatile var shared: PhoneModels? = null

        fun of(context: Context): PhoneModels = shared ?: synchronized(this) { shared ?: make(context.applicationContext).also { shared = it } }

        private fun make(app: Context): PhoneModels {
            val client = PhoneModelClient(app)
            val memory = ActivityManager.MemoryInfo().also { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem
            val handler = Handler(Looper.getMainLooper())
            // Not in a backup of Android: the file is large, and its owner has it.
            return PhoneModels(PhoneModelStore(File(app.noBackupFilesDir, FOLDER), System::currentTimeMillis), File(app.cacheDir, FOLDER), object : PhoneRuntime {
                override fun ask(setup: ModelSetup, question: ModelQuestion, characters: (Int) -> Unit) = client.ask(setup, question) { characters(it) }
                override fun cancel() = client.cancel()
                override fun close() = client.close()
            }, PhoneModelClient.supported(), memory) { handler.post(it) }
        }

        private const val FOLDER = "phone_model"
    }
}

/** A phone that sleeps stops the model in the middle of an answer. The app shows this once, on every page. */
@Composable
fun PhoneModelKeepsScreenOn() {
    val phone = PhoneModels.of(LocalContext.current)
    val view = LocalView.current
    val on = phone.working || phone.copied != null
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
