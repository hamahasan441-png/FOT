package com.fot.feature.autonomous

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.ExportManifest
import com.fot.core.p23.qx.mission.ExportResult
import com.fot.core.p23.qx.mission.MissionExport
import com.fot.core.p23.qx.mission.Rerun
import com.fot.core.p23.qx.mission.ResearchMission
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Writes one mission to a file that the owner chose. Only one file is written at a time. */
class MissionExports internal constructor(private val controller: AutonomousController, private val export: () -> MissionExport) {
    /** The mission that is written now. */
    var working: String? by mutableStateOf(null)
        private set
    var step: String by mutableStateOf("")
        private set
    /** The mission of the last file, and what came of it. */
    var end: Pair<String, String>? by mutableStateOf(null)
        private set
    private val asked = AtomicReference<Any?>(null)

    fun save(id: String, open: () -> OutputStream?) {
        if (working != null) return
        controller.researchRunning()?.let { end = id to "$it Save the file when it is finished or paused."; return }
        val token = Any()
        asked.set(token)
        working = id
        step = "Opening the file"
        end = null
        thread(name = "fot-mission-export", isDaemon = true) {
            val said = try {
                val out = open()
                if (out == null) "The file could not be opened." else when (val r = export().write(id, out, { text -> controller.publish { step = text } }) { asked.get() !== token }) {
                    is ExportResult.Done -> about(r.manifest)
                    is ExportResult.Stopped -> r.reason
                }
            } catch (e: Exception) {
                "The file could not be written: ${e.message ?: e.javaClass.simpleName}. It is not complete."
            }
            controller.publish { working = null; step = ""; end = id to said }
        }
    }

    fun stop() = asked.set(null)

    companion object {
        internal fun about(m: ExportManifest): String {
            fun rules(of: Rerun) = m.reruns.filter { it.result == of }.takeIf { it.isNotEmpty() }?.joinToString { "${it.rule}" }
            return "Saved ${m.files.size + 1} files." + (rules(Rerun.SAME)?.let { " The trades came out the same again for rule $it." } ?: "") +
                (rules(Rerun.DIFFERENT)?.let { " They came out different for rule $it, because this version of the app computes something in another way." } ?: "") +
                (rules(Rerun.NOT_COMPARED)?.let { " For rule $it there is no stored test to compare with." } ?: "") +
                m.reruns.filter { it.result == Rerun.NOT_POSSIBLE }.joinToString("") { " Rule ${it.rule} has no trades in the file: ${it.problem}" }
        }
    }
}

/** Saves everything of a mission in one ZIP file. */
@Composable
internal fun SaveMission(controller: AutonomousController, m: ResearchMission, tag: String) {
    val t = FotTheme.tokens
    val exports = controller.missionExports
    val resolver = LocalContext.current.contentResolver
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) exports.save(m.id) { resolver.openOutputStream(uri, "wt") }
    }
    val mine = exports.working == m.id
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
        QuantActionRow {
            FotButton("Save all results as a file", { create.launch(MissionExport.fileName(m)) }, enabled = exports.working == null && !controller.missionRunning, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_export")
            if (mine) FotButton("Stop", exports::stop, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_export_stop")
        }
        if (mine) FotNotice("${exports.step}. The trades are computed again, which takes a moment.", tone = t.colors.textSecondary)
        exports.end?.takeIf { it.first == m.id }?.let { FotNotice(it.second, tone = t.colors.textPrimary, testTag = "${tag}_export_end") }
    }
}
