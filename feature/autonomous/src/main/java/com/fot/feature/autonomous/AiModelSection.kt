package com.fot.feature.autonomous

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.fot.core.designsystem.components.*
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.omega.ai.AiKeyCheck
import com.fot.core.p23.omega.ai.AiModelPrice
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.omega.ai.AiProvider
import com.fot.core.p23.omega.ai.AiSession
import com.fot.core.p23.qx.QxKeyStatus
import com.fot.core.p23.qx.QxPublicModelCatalog
import com.fot.core.p23.qx.chat.MasterAiSettings
import com.fot.core.p23.qx.checkQxSavedKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one AI model that works for Master AI: its provider, the key of the owner, the exact name, its price and the limit of all costs. */
@Composable
internal fun AiModelSection(chat: MasterAiChat) {
    val t = FotTheme.tokens
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val s = chat.settings
    var provider by remember { mutableStateOf(AiModelRef.provider(s.model)) }
    // A model that the owner takes back leaves the page at its provider.
    LaunchedEffect(s.model) { if (s.model.isNotBlank()) provider = AiModelRef.provider(s.model) }
    var id by remember(s.model) { mutableStateOf(AiModelRef.parse(s.model)?.id ?: s.model) }
    val ref = AiModelRef.of(provider, id)
    val known = ref?.let(s::price)
    var input by remember(ref?.text) { mutableStateOf(known?.inputUsd.orEmpty()) }
    var output by remember(ref?.text) { mutableStateOf(known?.outputUsd.orEmpty()) }
    var limit by remember { mutableStateOf(s.limitUsd) }
    var key by remember(provider) { mutableStateOf("") }
    var stored by remember(provider) { mutableStateOf<Boolean?>(null) }
    var names by remember(provider) { mutableStateOf(emptyList<String>()) }
    var message by remember(provider) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var reserved by remember { mutableStateOf("…") }
    LaunchedEffect(provider) { if (!provider.local) stored = withContext(Dispatchers.IO) { provider.vault(context).holds() } }
    LaunchedEffect(context) { reserved = withContext(Dispatchers.IO) { qxBudgetLedger(context).total()?.toPlainString() ?: "cannot be read" } }

    /** Runs [job] off the main thread and shows what it says. A change of another provider in the meantime leaves the page as it is. */
    fun work(job: () -> Work) {
        if (busy) return
        busy = true
        val asked = provider
        scope.launch {
            try {
                val (done, holds) = withContext(Dispatchers.IO) { job() to asked.vault(context).holds() }
                if (asked == provider) { message = done.text; stored = holds; done.apply() }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { message = "The key store of this phone cannot be used." } finally { busy = false }
        }
    }

    FotPanelSection(title = "AI model", style = FotPanelStyle.CARD, testTag = "ai_model", trailing = "OPT IN",
        subtitle = "One provider and one model work at a time. FOT never changes to another one by itself.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            QuantActionRow { AiProvider.entries.forEach { p -> FotFilterChip(p.label, p == provider, { if (p != provider) { provider = p; id = AiModelRef.parse(s.model)?.takeIf { it.provider == p }?.id.orEmpty() } }, testTag = "ai_provider_${p.name}") } }
            FotNotice(provider.privacy + if (provider.local) "" else " FOT sends the key only to ${provider.host}.", tone = t.colors.info, testTag = "ai_provider_privacy")
            if (provider.local) { PhoneModelPart(chat); return@Column }

            Text(when (stored) { null -> "Looks for a key"; true -> "A key of ${provider.label} is stored on this phone, encrypted with the Android Keystore."; false -> "No key of ${provider.label} is stored." },
                Modifier.testTag("ai_key_state"), style = t.type.caption, color = t.colors.textMuted)
            OutlinedTextField(value = key, onValueChange = { if (it.length <= 512) key = it }, modifier = Modifier.fillMaxWidth().testTag("ai_key"), singleLine = true,
                label = { Text("Your key of ${provider.label}") }, enabled = !busy, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            QuantActionRow {
                FotButton("Save key", onClick = {
                    val bytes = key.trim().toByteArray(Charsets.UTF_8)
                    key = ""
                    // The vault wipes the bytes in every case.
                    provider.let { p -> work { Work(if (p.vault(context).save(bytes)) "The key is stored. Nothing was sent." else "The key could not be stored.") } }
                }, enabled = !busy && key.trim().length in 16..512, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "ai_key_save")
                FotButton(if (provider.checked) "Check key" else "Check key and list models", onClick = {
                    provider.let { p -> work { if (p.checked) Work(routerKey(p.vault(context).read())) else when (val r = AiSession(qxBudgetLedger(context), { null }, { it.vault(context).read() }).check(p)) {
                        is AiKeyCheck.Failed -> Work(r.reason)
                        is AiKeyCheck.Works -> Work("${p.label} accepted the key and lists ${r.models.size} models. No question was sent.") { names = r.models }
                    } } }
                }, enabled = !busy && stored == true && key.isEmpty(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "ai_key_check")
                FotButton("Remove key", onClick = { provider.let { p -> work { Work(if (p.vault(context).clear()) "The key is removed. The record of costs stays." else "FOT cannot confirm that the key is gone.") } } },
                    enabled = !busy && stored == true, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "ai_key_remove")
            }
            if (message.isNotEmpty()) FotNotice(message, tone = t.colors.info, testTag = "ai_key_message")

            FotTextField(id, { id = it.take(200) }, "Exact model", testTag = "master_ai_model", placeholder = if (provider.checked) "vendor/model" else "The name in the list of ${provider.label}",
                errorText = if (id.isBlank() || ref != null) null else if (provider.checked) "Write it as vendor/model." else "Write the exact name. A name that ends with latest can mean another model tomorrow.")
            if (names.isNotEmpty()) FotDropdown("Models of this key", ref?.id ?: "Choose", names, { i -> names.getOrNull(i)?.let { id = it } }, testTag = "ai_models")
            if (!provider.checked) {
                Text("${provider.label} does not tell its prices to an app. Enter what you pay in USD for a million tokens, so FOT can keep your limit.", style = t.type.caption, color = t.colors.textMuted)
                FotTextField(input, { input = it.take(12) }, "Price of a million tokens that the model reads", testTag = "ai_price_input", errorText = priceError(input))
                FotTextField(output, { output = it.take(12) }, "Price of a million tokens that the model writes", testTag = "ai_price_output", errorText = priceError(output))
                FotButton("Look the price up", onClick = {
                    ref?.let { r -> work { when (val list = QxPublicModelCatalog().fetch()) {
                        is RemoteCallResult.Failure -> Work("The public price list cannot be read.")
                        is RemoteCallResult.Success -> r.listed(list.value.models)?.let { p ->
                            Work("The public list of OpenRouter names USD ${p.inputUsd} and ${p.outputUsd}. Compare it with the price page of ${r.provider.label}; long questions can cost more.") {
                                if (r == AiModelRef.of(provider, id)) { input = p.inputUsd; output = p.outputUsd }
                            }
                        } ?: Work("The public list of OpenRouter does not name this model. Read the price at ${r.provider.label}.")
                    } } }
                }, enabled = !busy && ref != null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "ai_price_find")
            }
            FotTextField(limit, { limit = it.take(12) }, "Limit for all AI requests of this phone, in USD", testTag = "master_ai_limit",
                errorText = if (limit.isBlank() || MasterAiSettings(limitUsd = limit.trim()).limit != null) null else "Write a number such as 2.50.")
            FotKeyValueRow("Reserved until now", "USD $reserved")
            val price = ref?.takeIf { !provider.checked }?.let { AiModelPrice(it.text, input.trim(), output.trim()) }
            val next = if (id.isBlank()) s.with("", limit) else ref?.takeIf { price == null || price.valid }?.let { s.with(it.text, limit, price) }
            FotButton("Save model and limit", onClick = { next?.let(chat::changeSettings) }, enabled = next != null && next != s, size = FotButtonSize.SMALL, testTag = "master_ai_save")
        }
    }
}

/** What a job says, and what it changes on the page. */
private class Work(val text: String, val apply: () -> Unit = {})

private fun priceError(text: String) = if (text.isBlank() || AiModelPrice.readable(text)) null else "Write a number such as 2.50."

private fun routerKey(key: ByteArray?): String = when (key?.let(::checkQxSavedKey)) {
    null -> "The stored key cannot be read. Save it again."
    QxKeyStatus.ACCEPTED -> "OpenRouter accepted the key. No question was sent."
    QxKeyStatus.DENIED -> "OpenRouter did not accept the key."
    QxKeyStatus.RATE_LIMITED -> "OpenRouter limited the check. Try again later."
    QxKeyStatus.UNAVAILABLE -> "OpenRouter cannot be reached."
}
