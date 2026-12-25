package com.fot.feature.autonomous

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Debug
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.common.HandledErrors
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.perf.FotFrames
import com.fot.core.designsystem.perf.FrameMeter
import com.fot.core.designsystem.perf.FrameTimes
import com.fot.core.designsystem.perf.FrameWork
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.PhoneState
import kotlinx.coroutines.delay
import java.util.Locale

/** What this phone really did, as measured. Nothing here is an estimate, and nothing leaves the phone. */
internal object Measured {
    private fun ms(v: Double) = String.format(Locale.ROOT, "%.1f ms", v)
    private fun share(n: Int, of: Int) = String.format(Locale.ROOT, "%.1f %%", 100.0 * n / of)

    fun frames(t: FrameTimes): List<Pair<String, String>> = listOf(
        "Frames measured" to "${t.frames}",
        "Half were ready in" to ms(t.p50Ms),
        "95 % were ready in" to ms(t.p95Ms),
        "99 % were ready in" to ms(t.p99Ms),
        "Slowest" to ms(t.worstMs),
        "Too late for the screen" to "${t.late} (${share(t.late, t.frames)})",
        "Clearly late" to "${t.jank} (${share(t.jank, t.frames)})",
    )

    fun screen(meter: FrameMeter): List<Pair<String, String>> = listOfNotNull(
        meter.screenHz?.let { "Screen now" to String.format(Locale.ROOT, "%.0f Hz, %.2f ms for a frame", it, 1_000 / it) },
        meter.startMs?.let { "Start until the first picture" to "$it ms" },
    )

    fun memory(): List<Pair<String, String>> = Runtime.getRuntime().let { r ->
        listOf("Memory of the app" to "${storageSize(r.totalMemory() - r.freeMemory())} of ${storageSize(r.maxMemory())}", "Memory outside of it" to storageSize(Debug.getNativeHeapAllocatedSize()))
    }

    /** Everything as text, for whoever helps the owner. It holds the kind of phone and nothing about the owner. */
    fun report(meter: FrameMeter, phone: PhoneState?, profile: String): String = buildString {
        appendLine("FOT measurements")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("Profile: $profile")
        phone?.let { p -> appendLine("State: ${p.heat.label}${p.batteryPercent?.let { ", battery $it %" }.orEmpty()}${if (p.charging) ", charging" else ""}") }
        (screen(meter) + memory()).forEach { (k, v) -> appendLine("$k: $v") }
        FrameWork.entries.forEach { w -> appendLine().appendLine(w.label); meter.times(w)?.let { t -> frames(t).forEach { (k, v) -> appendLine("$k: $v") } } ?: appendLine("Not measured") }
        appendLine().appendLine("Errors that FOT handled")
        errors().ifEmpty { listOf("None" to "") }.forEach { (k, v) -> appendLine(if (v.isEmpty()) k else "$k: $v") }
    }

    /** What did not work since FOT was opened, the newest first. */
    fun errors(): List<Pair<String, String>> = HandledErrors.all().map { e -> e.place to "${e.kind}${if (e.text.isEmpty()) "" else ", ${e.text}"}${if (e.times > 1) " (${e.times} times)" else ""}" }
}

/** Frame times, start and memory of this phone. */
@Composable
internal fun DiagnosticsSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val meter = FotFrames.meter
    val context = LocalContext.current
    var cleared by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    var look by remember { mutableIntStateOf(0) }
    LaunchedEffect(cleared) { while (true) { delay(LOOK_MS); look++ } }
    val times = remember(look, cleared) { FrameWork.entries.map { it to meter.times(it) } }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Measured on this phone", testTag = "diagnostics",
        subtitle = "Every frame since FOT was opened. Move the chart for a while and look again. Nothing of this is sent.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            remember(look) { Measured.screen(meter) + Measured.memory() }.forEach { (k, v) -> FotKeyValueRow(k, v) }
            times.forEach { (work, measured) ->
                FotText(work.label, style = t.type.label)
                if (measured == null) FotText("Not measured yet", style = t.type.caption, color = t.colors.textSecondary)
                else Measured.frames(measured).forEach { (k, v) -> FotKeyValueRow(k, v) }
            }
            FotText("Errors that FOT handled", style = t.type.label)
            val errors = remember(look, cleared) { Measured.errors() }
            if (errors.isEmpty()) FotText("None since FOT was opened", Modifier.testTag("diagnostics_no_errors"), style = t.type.caption, color = t.colors.textSecondary)
            errors.forEach { (place, what) -> FotKeyValueRow(place, what, mono = false) }
            QuantActionRow {
                FotButton("Measure again", { meter.clear(); HandledErrors.clear(); cleared++; copied = false }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "diagnostics_clear")
                FotButton(if (copied) "Copied" else "Copy as text", {
                    val text = Measured.report(meter, controller.power.look(), controller.power.rules.profile.label)
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("FOT measurements", text))
                    copied = true
                }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "diagnostics_copy")
            }
        }
    }
}

private const val LOOK_MS = 2_000L
