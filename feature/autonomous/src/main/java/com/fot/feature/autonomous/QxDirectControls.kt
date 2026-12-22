package com.fot.feature.autonomous

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.designsystem.components.*
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.*
import com.fot.core.security.QxCredentialVault
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun qxBudgetLedger(context: Context) =
    QxBudgetLedger(File(context.noBackupFilesDir, "qx-direct-reservations.v1"))

@Composable
internal fun QxDirectSettings() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    FotPanelSection("QX · Direct OpenRouter", trailing = "OPT IN") {
        FotButton(if (expanded) "Hide credentials" else "Manage personal key", onClick = {
            expanded = !expanded
        }, enabled = !busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
        if (expanded) {
            var password by remember { mutableStateOf("") }
            var reserved by remember { mutableStateOf("Checking…") }
            LaunchedEffect(context) {
                reserved = withContext(Dispatchers.IO) {
                    qxBudgetLedger(context).total()?.toPlainString() ?: "Unavailable"
                }
            }
            FotKeyValueRow("Cumulative reservations (USD)", reserved)
            FotNotice("Stored encrypted on this device with Android Keystore. Saving sends nothing. Confirm each direct request in Frozen research. Removing the key preserves reservations.", tone = colors.info)
            OutlinedTextField(value = password, onValueChange = { if (it.length <= 512) password = it },
                modifier = Modifier.fillMaxWidth().testTag("qx_private_key"), singleLine = true,
                label = { Text("Personal OpenRouter key") }, enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            fun manage(remove: Boolean) {
                if (busy) return
                busy = true
                val bytes = password.toByteArray(Charsets.UTF_8)
                password = ""
                scope.launch {
                    try {
                        message = withContext(Dispatchers.IO) {
                            val vault = QxCredentialVault(context)
                            if (remove) {
                                if (vault.clear()) "Key removed." else "Could not confirm removal."
                            } else if (vault.save(bytes)) "Saved locally. Access unverified." else "Key could not be saved."
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { message = "Credential storage unavailable." }
                    finally { bytes.fill(0); busy = false }
                }.invokeOnCompletion { bytes.fill(0) }
            }
            FotButton("Save or replace key", onClick = { manage(false) }, enabled = !busy && password.length in 16..512,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_key_save")
            FotButton("Check saved key with OpenRouter", onClick = {
                if (busy) return@FotButton
                busy = true
                message = "Checking the stored credential…"
                scope.launch {
                    try {
                        message = withContext(Dispatchers.IO) {
                            val key = QxCredentialVault(context).read()
                                ?: return@withContext "No readable key. Save your personal key first."
                            when (checkQxSavedKey(key)) {
                                QxKeyStatus.ACCEPTED -> "OpenRouter accepted the stored key. No model request was sent."
                                QxKeyStatus.DENIED -> "OpenRouter denied access for this key."
                                QxKeyStatus.RATE_LIMITED -> "OpenRouter limited the check. Try again later."
                                QxKeyStatus.UNAVAILABLE -> "Key status unavailable."
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { message = "Key status unavailable." }
                    finally { busy = false }
                }
            }, enabled = !busy && password.isEmpty(), variant = FotButtonVariant.SECONDARY,
                size = FotButtonSize.SMALL, testTag = "qx_key_check")
            FotButton("Remove stored key", onClick = { manage(true) }, enabled = !busy,
                variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "qx_key_remove")
            if (message.isNotBlank()) FotNotice(message, tone = colors.info)
        }
    }
}

@Composable
internal fun QxDirectResearch(controller: AutonomousController, selected: DatasetSource.Catalog?,
    model: String, goal: String, running: Boolean, setRunning: (Boolean) -> Unit, setDraft: (QxAiDraft?) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var cap by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<QxDirectSession?>(null) }
    var choices by remember { mutableStateOf(emptyList<QxDirectQuote>()) }
    var quote by remember { mutableStateOf<QxDirectQuote?>(null) }
    var notice by remember { mutableStateOf("") }
    var active by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { session?.cancel() } }

    fun runDirect(action: suspend () -> Unit) {
        if (running || active) return
        setRunning(true)
        active = true
        notice = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = "Direct request stopped. Check reservations before retrying." }
            finally { active = false; setRunning(false) }
        }
    }

    FotNotice("Direct OpenRouter · Set your key in Settings. Each preview reads public metadata only. The cumulative limit applies to this installation. Reservations remain after failure or cancellation. Estimates cannot guarantee the provider bill.", tone = colors.info)
    FotTextField(cap, {
        session?.cancel()
        choices = emptyList()
        quote = null
        cap = it.take(16)
        notice = ""
    }, "Lifetime reservation cap (USD)", enabled = !running)
    FotButton("Review direct endpoints", onClick = {
        val selection = selected ?: return@FotButton
        runDirect {
            choices = emptyList()
            quote = null
            session?.cancel()
            val next = QxDirectSession(qxBudgetLedger(context)) { QxCredentialVault(context).read() }
            session = next
            val limit = cap
            val result = withContext(Dispatchers.IO) {
                val idea = controller.directIdea(selection, model, goal)
                if (idea == null) QxPreview.Blocked("Choose a non-synthetic bar dataset with a declared licence.")
                else next.preview(idea, limit)
            }
            when (result) {
                is QxPreview.Blocked -> notice = result.reason
                is QxPreview.Ready -> choices = result.choices
            }
        }
    }, enabled = !running && selected != null && cap.isNotBlank() && model.isNotBlank() && goal.trim().length in 8..1000,
        variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_direct_preview")
    choices.forEach { option ->
        FotButton(option.endpoint + " · USD " + option.reservedUsd.toPlainString(), onClick = { quote = option },
            enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
    }
    quote?.let { approved ->
        FotKeyValueRow("Exact model", approved.model, mono = false)
        FotKeyValueRow("ZDR listing", approved.provider + " / " + approved.endpoint, mono = false)
        FotKeyValueRow("Reserved so far (USD)", approved.priorUsd.toPlainString())
        FotKeyValueRow("After request / cap", (approved.priorUsd + approved.reservedUsd).toPlainString() + " / " + approved.capUsd.toPlainString())
        FotNotice("This prompt goes to OpenRouter and the selected provider. Remove private details. No automatic fallback. Quote valid for two minutes.", tone = colors.warning)
        FotNotice(approved.prompt, tone = colors.info)
        FotButton("Consent and send once", onClick = {
            val current = session ?: return@FotButton
            runDirect {
                choices = emptyList()
                quote = null
                setDraft(null)
                when (val result = withContext(Dispatchers.IO) { current.send(approved, consent = true) }) {
                    is QxDiscoveryResult.Blocked -> notice = result.reason
                    is QxDiscoveryResult.Proposed -> {
                        setDraft(result.draft)
                        notice = "Direct draft received. Freeze before testing."
                    }
                }
            }
        }, enabled = !running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_direct_send")
    }
    if (active) FotButton("Cancel direct request", onClick = { session?.cancel() },
        variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_direct_cancel")
    if (notice.isNotBlank()) FotNotice(notice, tone = colors.info)
}
