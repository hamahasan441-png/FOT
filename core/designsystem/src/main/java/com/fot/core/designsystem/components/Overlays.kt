package com.fot.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.fot.core.designsystem.fx.fotArrive
import com.fot.core.designsystem.fx.fotEdgeLight
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.fx.rememberFxOnce
import com.fot.core.designsystem.theme.FotTheme

/** Which modal surface encloses the current composition (`06 §5`: no dialog over a sheet). */
enum class FotOverlayLayer { NONE, SHEET, DIALOG }

val LocalFotOverlayLayer = compositionLocalOf { FotOverlayLayer.NONE }

/** Thrown when a dialog is opened inside a sheet; the caller must close the sheet first. */
class FotOverlayStackingException(message: String) : IllegalStateException(message)

private fun requireNotOverSheet(layer: FotOverlayLayer, what: String) {
    if (layer == FotOverlayLayer.SHEET) {
        throw FotOverlayStackingException("$what must not open over a FotSheet (06 §5): close the sheet first")
    }
}

/**
 * Standard dialog: accent title, scrollable body, a close action and an optional confirm slot.
 * Opening it inside a [FotSheet] throws [FotOverlayStackingException].
 */
@Composable
fun FotDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissLabel: String? = "CLOSE",
    confirm: (@Composable () -> Unit)? = null,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    requireNotOverSheet(LocalFotOverlayLayer.current, "FotDialog")
    val tokens = FotTheme.tokens
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = (if (testTag != null) modifier.testTag(testTag) else modifier).fotArrive().fotGlass(tokens.radius.sheet, raised = true, edge = tokens.fx.gold.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(tokens.radius.sheet),
        containerColor = Color.Transparent,
        titleContentColor = tokens.colors.textPrimary,
        textContentColor = tokens.colors.textPrimary,
        title = { FotText(title, style = tokens.type.section, color = tokens.colors.accent) },
        confirmButton = confirm ?: dismissLabel?.let { label -> { TextButton(onClick = onDismiss) { FotText(label, color = tokens.colors.accent, style = tokens.type.label) } } } ?: {},
        dismissButton = if (confirm != null && dismissLabel != null) {
            { TextButton(onClick = onDismiss) { FotText(dismissLabel, color = tokens.colors.textSecondary, style = tokens.type.label) } }
        } else {
            null
        },
        text = {
            CompositionLocalProvider(LocalFotOverlayLayer provides FotOverlayLayer.DIALOG) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = tokens.layout.intelligencePanelWidth + tokens.space.space9 + tokens.space.space6).verticalScroll(rememberScrollState()),
                    content = content,
                )
            }
        },
    )
}

/** Typed-phrase rule for [FotConfirmDialog]: exact and case-sensitive (`06 §5`, D03 §10). */
object FotConfirmPhrase {
    fun matches(input: String, requiredPhrase: String?): Boolean = requiredPhrase == null || input == requiredPhrase
}

/**
 * Confirmation body: message, optional typed phrase and the cancel/confirm actions. With
 * [requiredPhrase] the confirm button stays disabled until the typed text equals the phrase
 * exactly (case-sensitive, no trimming), as the promotion and restore flows require. Usable inline
 * (a sheet or a card) or through [FotConfirmDialog].
 */
@Composable
fun FotConfirmPanel(
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    requiredPhrase: String? = null,
    destructive: Boolean = false,
    testTag: String? = null,
) {
    var typed by remember(requiredPhrase) { mutableStateOf("") }
    val ok = FotConfirmPhrase.matches(typed, requiredPhrase)
    val tokens = FotTheme.tokens
    Column(modifier.fillMaxWidth().then(if (testTag != null) Modifier.testTag(testTag) else Modifier)) {
        FotText(message, color = tokens.colors.textSecondary, style = tokens.type.body)
        if (requiredPhrase != null) {
            FotTextField(
                value = typed,
                onValueChange = { typed = it },
                label = "Type \"$requiredPhrase\" to confirm",
                modifier = Modifier.padding(top = tokens.space.space3),
                testTag = testTag?.let { "${it}_phrase" },
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = tokens.space.space4),
            horizontalArrangement = Arrangement.spacedBy(tokens.space.space2, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FotButton(
                text = "CANCEL",
                onClick = onDismiss,
                variant = FotButtonVariant.GHOST,
                testTag = testTag?.let { "${it}_cancel" },
            )
            FotButton(
                text = confirmLabel,
                onClick = onConfirm,
                variant = if (destructive) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.PRIMARY,
                enabled = ok,
                testTag = testTag?.let { "${it}_confirm" },
            )
        }
    }
}

/** Confirmation dialog: [FotConfirmPanel] in a [FotDialog]. Tags: [testTag], `_phrase`, `_cancel`, `_confirm`. */
@Composable
fun FotConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    requiredPhrase: String? = null,
    destructive: Boolean = false,
    testTag: String? = null,
) {
    FotDialog(title = title, onDismiss = onDismiss, modifier = modifier, dismissLabel = null) {
        FotConfirmPanel(message, confirmLabel, onConfirm, onDismiss, requiredPhrase = requiredPhrase, destructive = destructive, testTag = testTag)
    }
}

/** Modal bottom sheet. A [FotDialog] inside it throws; close the sheet first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FotSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    requireNotOverSheet(LocalFotOverlayLayer.current, "FotSheet")
    val tokens = FotTheme.tokens
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        modifier = if (testTag != null) modifier.testTag(testTag) else modifier,
        containerColor = tokens.fx.glassTop,
        contentColor = tokens.colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = tokens.fx.gold) },
    ) {
        CompositionLocalProvider(LocalFotOverlayLayer provides FotOverlayLayer.SHEET) {
            Column(Modifier.fillMaxWidth().padding(horizontal = tokens.space.space4).padding(bottom = tokens.space.space6)) {
                if (title != null) FotText(title.uppercase(), color = tokens.colors.accent, style = tokens.type.section)
                content()
            }
        }
    }
}

/**
 * Tooltip: long-press (or the accessibility long-click action, labelled with [text]) shows [text]
 * in a popup; a tap dismisses it. The anchor keeps its own semantics.
 */
@Composable
fun FotTooltip(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    val tokens = FotTheme.tokens
    Box(
        modifier
            .pointerInput(text) { detectTapGestures(onLongPress = { shown = true }, onTap = { shown = false }) }
            .semantics { onLongClick(label = text) { shown = true; true } },
    ) {
        content()
        if (shown) {
            Popup(alignment = Alignment.TopCenter, onDismissRequest = { shown = false }) {
                Surface(
                    color = tokens.colors.surfaceOverlay,
                    border = BorderStroke(1.dp, tokens.colors.borderStrong),
                    shape = RoundedCornerShape(tokens.radius.control),
                    modifier = Modifier.testTag("fot_tooltip"),
                ) {
                    FotText(text, style = tokens.type.label, modifier = Modifier.padding(horizontal = tokens.space.space3, vertical = tokens.space.space2))
                }
            }
        }
    }
}

/** A toast. [risk] toasts never auto-dismiss and are never dropped on overflow. */
data class FotToastMessage(
    val id: Long,
    val text: String,
    val tone: FotTone = FotTone.NEUTRAL,
    val risk: Boolean = false,
    val durationMs: Long = 4_000L,
)

/**
 * Toast queue: one toast visible, up to [maxQueued] waiting. On overflow the oldest waiting
 * non-risk toast is dropped; risk toasts are never dropped and never time out.
 */
@Stable
class FotToastQueue(val maxQueued: Int = 3) {
    private val items = mutableStateListOf<FotToastMessage>()
    private var nextId = 1L

    /** The toast on screen, or null. */
    val visible: FotToastMessage? get() = items.firstOrNull()

    /** Waiting toasts, oldest first (excludes [visible]). */
    val waiting: List<FotToastMessage> get() = items.drop(1)

    /** Number of toasts dropped because the queue overflowed. */
    var dropped: Int = 0
        private set

    fun show(text: String, tone: FotTone = FotTone.NEUTRAL, risk: Boolean = false, durationMs: Long = 4_000L): FotToastMessage {
        val msg = FotToastMessage(nextId++, text, tone, risk, durationMs)
        items.add(msg)
        while (items.size - 1 > maxQueued) {
            val victim = items.drop(1).firstOrNull { !it.risk } ?: break
            items.remove(victim)
            dropped++
        }
        return msg
    }

    /** User dismissal: always allowed. */
    fun dismiss(id: Long) {
        items.removeAll { it.id == id }
    }

    /** Timer expiry: ignored for risk toasts. Returns true when the toast was removed. */
    fun timeout(id: Long): Boolean {
        val msg = items.firstOrNull { it.id == id } ?: return false
        if (msg.risk) return false
        items.remove(msg)
        return true
    }
}

/** Renders [queue]'s visible toast; non-risk toasts time out, risk toasts need the close button. */
@Composable
fun FotToastHost(queue: FotToastQueue, modifier: Modifier = Modifier) {
    val msg = queue.visible ?: return
    val tokens = FotTheme.tokens
    if (!msg.risk) {
        LaunchedEffect(msg.id) {
            kotlinx.coroutines.delay(msg.durationMs)
            queue.timeout(msg.id)
        }
    }
    val tint = msg.tone.color()
    val edge = rememberFxOnce(msg.id, tokens.fx.time.revealMs, atStart = true)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(tokens.space.space3)
            .testTag("fot_toast")
            .semantics { liveRegion = if (msg.risk) LiveRegionMode.Assertive else LiveRegionMode.Polite }
            .graphicsLayer { translationY = (1f - edge.value) * size.height; alpha = edge.value.coerceIn(0f, 1f) },
        color = tokens.colors.surfaceOverlay,
        contentColor = tokens.colors.textPrimary,
        shape = RoundedCornerShape(tokens.radius.panel),
    ) {
        Row(
            Modifier.fotGlass(tokens.radius.panel, raised = true, edge = tint.copy(alpha = 0.7f))
                .fotEdgeLight(edge, { if (edge.value < 1f) 1f - edge.value else 0f }, tokens.radius.panel, first = tint, second = tint)
                .padding(start = tokens.space.space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FotText(msg.text, color = tint, style = tokens.type.body, modifier = Modifier.weight(1f))
            FotIconButton(Icons.Filled.Close, contentDescription = "Dismiss notification", onClick = { queue.dismiss(msg.id) }, testTag = "fot_toast_dismiss")
        }
    }
}
