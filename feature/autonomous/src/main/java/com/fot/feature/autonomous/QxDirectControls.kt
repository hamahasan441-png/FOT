package com.fot.feature.autonomous

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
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
