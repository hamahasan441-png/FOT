package com.fot.feature.autonomous

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.ai.phone.KnownPhoneModel
import com.fot.core.p23.omega.ai.phone.PhoneModelStore

/** The model file of this phone: where it comes from, its import, a test, and the choice for Master AI. It has no key, price or limit. */
@Composable
internal fun PhoneModelPart(chat: MasterAiChat) {
    val t = FotTheme.tokens
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val phone = PhoneModels.of(context)
    val s = chat.settings
    val file = phone.file
    val known = KnownPhoneModel.LFM3
    var sure by remember(file?.id) { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }
    LaunchedEffect(phone) { phone.load() }
    LaunchedEffect(phone.fresh, file) {
        // The first model, or the next one after a model of this phone, works for Master AI at once. Another choice of the owner stays.
        if (phone.fresh && file != null) { phone.fresh = false; if (chat.settings.model.isBlank() || chat.settings.local) chat.changeSettings(chat.settings.with(file.ref.text)) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { val app = context.applicationContext; val (name, size) = described(app, uri); phone.import(name, size) { app.contentResolver.openInputStream(uri) } }
    }

    if (!phone.supported) { FotNotice(PhoneModels.UNSUPPORTED, tone = t.colors.warning, testTag = "phone_model_unsupported"); return }
    phone.notice?.let { FotNotice(it, tone = t.colors.warning, testTag = "phone_model_notice") }
    if (phone.smallMemory) FotNotice("This phone has little memory for a model. Android may end it in the middle of an answer. FOT itself goes on.", tone = t.colors.warning, testTag = "phone_model_memory")

    val copied = phone.copied
    if (copied != null) {
        val all = phone.expected
        Text("Copies the file into FOT and checks it: ${PhoneModelStore.gigabytes(copied)}${all?.let { " of ${PhoneModelStore.gigabytes(it)}" }.orEmpty()} GB", Modifier.testTag("phone_model_copying"), style = t.type.caption, color = t.colors.textSecondary)
        if (all != null && all > 0) FotMeter((copied.toFloat() / all).coerceIn(0f, 1f))
        FotButton("Stop the import", onClick = phone::stopImport, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_import_stop")
        return
    }
    if (!phone.ready) { Text("Looks for a model file", style = t.type.caption, color = t.colors.textMuted); return }

    if (file == null) {
        Text("FOT brings no model with it. Load the file ${known.file} (${PhoneModelStore.gigabytes(known.bytes)} GB) from ${known.page} with your browser, best over Wi-Fi. Then import it here. Afterwards you can delete the download, because FOT keeps its own copy.",
            Modifier.testTag("phone_model_none"), style = t.type.caption, color = t.colors.textSecondary)
        Text("${known.name} of Liquid AI, ${known.licence}: free for people, and for companies under USD 10 million a year. It knows no Kurdish, so ask it in English.", style = t.type.caption, color = t.colors.textMuted)
    } else {
        FotKeyValueRow("Model", file.known?.name ?: file.id, mono = false)
        FotKeyValueRow("File", "${file.fileName}, ${PhoneModelStore.gigabytes(file.bytes)} GB", mono = false)
        FotKeyValueRow("Works on", if (file.gpuProblem.isEmpty()) "the graphics chip" else "the processor, slower", mono = false)
        FotNotice(when {
            file.known != null -> "The content is exactly that of the file FOT was built for."
            file.changed -> "The file has the name of ${known.name}, but not the content that FOT knows. It can be a newer version, or it was damaged on the way. Test it."
            else -> "FOT does not know this model. The exam of the AI model shows whether it can work with the tools."
        }, tone = if (file.known != null) t.colors.info else t.colors.warning, testTag = "phone_model_known")
        if (file.gpuProblem.isNotEmpty()) FotNotice("The graphics chip did not run this model: ${file.gpuProblem}", tone = t.colors.warning, testTag = "phone_model_gpu")
        QuantActionRow {
            if (s.model == file.ref.text) FotButton("Stop using it for Master AI", onClick = { chat.changeSettings(s.with("")) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_unuse")
            else FotButton("Use it for Master AI", onClick = { chat.changeSettings(s.with(file.ref.text)) }, size = FotButtonSize.SMALL, testTag = "phone_model_use")
            if (phone.working) FotButton("Stop the model", onClick = phone::stopTest, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_stop")
            else FotButton("Test it", onClick = phone::test, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_test")
            if (file.gpuProblem.isNotEmpty()) FotButton("Try the graphics chip again", onClick = { phone.tryGpuAgain() }, enabled = !phone.working, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_gpu_again")
        }
        if (phone.working) Text("The model works. The first time takes up to a minute, because the phone prepares it.", Modifier.testTag("phone_model_working"), style = t.type.caption, color = t.colors.warning)
        phone.trial?.let {
            FotNotice(it.text, tone = if (it.good) t.colors.info else t.colors.warning, testTag = "phone_model_trial")
            if (it.times.isNotEmpty()) FotKeyValueRow("Speed", it.times, mono = false)
        }
    }
    QuantActionRow {
        FotButton(if (file == null) "Import the model file" else "Import another file", onClick = { picker.launch(arrayOf("*/*")) }, enabled = !phone.working, variant = if (file == null) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_import")
        if (file == null) FotButton("Open the page of the file", onClick = { linkFailed = runCatching { links.openUri("https://${known.page}/tree/main") }.isFailure }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_page")
        else FotButton(if (sure) "Yes, delete it" else "Delete the model", onClick = { if (sure) { if (s.model == file.ref.text) chat.changeSettings(s.with("")); phone.delete() } else sure = true }, enabled = !phone.working,
            variant = if (sure) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "phone_model_delete")
    }
    if (linkFailed) FotNotice("No browser opened. The address is ${known.page}", tone = t.colors.warning)
}

/** Name and size of a picked file, as far as its app tells them. */
private fun described(context: Context, uri: Uri): Pair<String, Long?> = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (!c.moveToFirst()) null else c.getString(0) to if (c.isNull(1)) null else c.getLong(1)
    }
}.getOrNull()?.let { (name, size) -> (name ?: uri.lastPathSegment.orEmpty()) to size } ?: (uri.lastPathSegment.orEmpty() to null)
