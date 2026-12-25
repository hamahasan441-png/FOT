package com.fot.feature.autonomous

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/** Languages that the owner can choose for speech. The speech app of the phone decides whether it knows them. */
internal val SPEECH_LANGUAGES = listOf("" to "Phone language", "en-US" to "English", "ckb-IQ" to "کوردی (سۆرانی)", "ar-IQ" to "العربية")

internal fun speechIntent(language: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    .apply { if (language.isNotEmpty()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, language) }

/**
 * Starts the speech app of the phone and gives back what it understood. That app holds the microphone,
 * so FOT needs no permission for it and gets no sound.
 */
@Composable
internal fun rememberSpeechInput(language: () -> String, onText: (String) -> Unit, onProblem: (String) -> Unit): () -> Unit {
    val text by rememberUpdatedState(onText)
    val problem by rememberUpdatedState(onProblem)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (heard.isNotEmpty()) text(heard) else if (result.resultCode == Activity.RESULT_OK) problem("Nothing was understood.")
    }
    return {
        try { launcher.launch(speechIntent(language())) } catch (_: ActivityNotFoundException) { problem("This phone has no app that understands speech. Install one, or write the question.") }
    }
}

/**
 * Lets the owner speak from any screen. What the speech app understood opens Master AI ([onOpen]) as a text to check, and
 * nothing is sent before the owner sends it. Without such an app Master AI opens as well, says so and takes text.
 */
@Composable
fun rememberVoiceCommand(controller: AutonomousController, onOpen: () -> Unit): () -> Unit = rememberSpeechInput(
    { controller.chat.settings.speechLanguage },
    onText = { controller.chat.heard = MasterAiChat.Heard(it, understood = true); onOpen() },
    onProblem = { controller.chat.heard = MasterAiChat.Heard(it, understood = false); onOpen() },
)

/** Reads text aloud with the speech service of the phone. */
internal class Speaker(private val context: Context) {
    var speaking: Boolean by mutableStateOf(false)
        private set
    var problem: String? by mutableStateOf(null)
        private set
    private var engine: TextToSpeech? = null
    private var ready = false
    private var waiting: Pair<String, String>? = null

    fun speak(text: String, language: String) {
        problem = null
        if (ready) return say(text, language)
        waiting = text to language
        if (engine == null) engine = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            val next = waiting
            waiting = null
            engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { speaking = false }
                @Deprecated("Replaced by onError with a code", ReplaceWith("Unit"))
                override fun onError(id: String?) { speaking = false }
            })
            if (!ready) { problem = "This phone has no service that reads text aloud."; engine?.shutdown(); engine = null } else if (next != null) say(next.first, next.second)
        }
    }

    private fun say(text: String, language: String) {
        val e = engine ?: return
        val locale = if (language.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(language)
        if (e.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) { problem = "The speech service of this phone does not know ${locale.getDisplayLanguage(Locale.ENGLISH)}."; return }
        speaking = e.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, null, "fot-answer") == TextToSpeech.SUCCESS
    }

    fun stop() { engine?.stop(); speaking = false }

    fun release() { waiting = null; engine?.shutdown(); engine = null; ready = false; speaking = false }
}

@Composable
internal fun rememberSpeaker(): Speaker {
    val context = LocalContext.current.applicationContext
    val speaker = remember(context) { Speaker(context) }
    DisposableEffect(speaker) { onDispose { speaker.release() } }
    return speaker
}

/** The language of [text] for reading aloud: Sorani is recognised by its letters; otherwise the choice of the owner. */
internal fun speechLanguageOf(text: String, chosen: String): String = when {
    com.fot.core.p23.qx.chat.ChatLanguage.of(text) == com.fot.core.p23.qx.chat.ChatLanguage.KURDISH -> if (chosen.startsWith("ar")) chosen else "ckb-IQ"
    chosen.startsWith("ckb") || chosen.startsWith("ar") -> "en-US"
    else -> chosen
}
