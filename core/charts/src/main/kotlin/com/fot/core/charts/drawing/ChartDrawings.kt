package com.fot.core.charts.drawing

import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class DrawingTool(val label: String, val requiredAnchors: Int, val category: String, val shortcutHint: String, /** A tool can take more corners than it needs. */ val maxAnchors: Int = requiredAnchors) {
    HORIZONTAL_LINE("Horizontal line", 1, "Lines", "H"),
    VERTICAL_LINE("Vertical line", 1, "Lines", "V"),
    TRENDLINE("Trendline", 2, "Lines", "T"),
    EXTENDED_LINE("Extended line", 2, "Lines", "E"),
    RAY("Ray", 2, "Lines", "R"),
    /** Lines from corner to corner, as for a triangle or for head and shoulders. */
    PATH("Path", 2, "Lines", "", maxAnchors = DrawingValidator.MAX_ANCHORS),
    PARALLEL_CHANNEL("Parallel channel", 3, "Channels", ""),
    RECTANGLE("Rectangle", 2, "Zones", ""),
    PRICE_ZONE("Price zone", 2, "Zones", ""),
    FIBONACCI_RETRACEMENT("Fibonacci retracement", 2, "Fibonacci", ""),
    FIBONACCI_EXTENSION("Fibonacci extension", 2, "Fibonacci", ""),
    FIBONACCI_FAN("Fibonacci fan", 2, "Fibonacci", ""),
    TEXT_ANNOTATION("Text annotation", 1, "Annotations", ""),
    LONG_POSITION("Long position", 3, "Risk tools", ""),
    SHORT_POSITION("Short position", 3, "Risk tools", ""),
    MEASUREMENT("Measurement", 2, "Risk tools", ""),
}

@Serializable
data class DrawingAnchor(val timeMs: Long, val price: Double)

@Serializable
data class DrawingStyle(
    val colorToken: String = "primary",
    val lineWidth: Float = 2f,
    val fillAlpha: Float = 0.12f,
    val fontSizeSp: Float = 12f,
    /** For lines that show nothing observed. */
    val dashed: Boolean = false,
)

@Serializable
data class DrawingObject(
    val id: String,
    val tool: DrawingTool,
    val anchors: List<DrawingAnchor>,
    val style: DrawingStyle = DrawingStyle(),
    val label: String = "",
    val locked: Boolean = false,
    val hidden: Boolean = false,
    val groupKey: String = "shared",
    val fibLevels: List<Double> = defaultFibLevels(tool),
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    /** V5 C03: optional link to a Run Card, experiment, hypothesis or ledger claim (schema 2; absent in schema 1). */
    val evidenceRef: EvidenceRef? = null,
    /** The only instrument that shows it. Empty for drawings of earlier versions of the app, which every instrument shows. */
    val symbol: String = "",
    /** The end of the last bar that its places are taken from. 0 for drawings of earlier versions of the app. */
    val seenUntilMs: Long = 0L,
) {
    /** False when it shows something of the time after [asOfMs]. A replay to that time leaves it out. A plan that was made by then stays, also where it reaches further. */
    fun knownAt(asOfMs: Long, barMs: Long): Boolean = (if (seenUntilMs > 0L) seenUntilMs else anchors.maxOf { it.timeMs } + barMs) <= asOfMs

    companion object {
        fun defaultFibLevels(tool: DrawingTool): List<Double> = when (tool) {
            DrawingTool.FIBONACCI_EXTENSION -> listOf(0.0, 0.618, 1.0, 1.272, 1.618, 2.0)
            else -> listOf(0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0, 1.272, 1.618)
        }
    }
}

object DrawingColorTokens {
    val allowed: Set<String> = setOf("primary", "info", "warning", "danger", "unknown", "bull", "bear", "neutralData", "textPrimary")
}

object DrawingValidator {
    const val MAX_LABEL_LENGTH = 200
    const val MAX_ANCHORS = 8

    fun validate(obj: DrawingObject): List<String> {
        val errors = ArrayList<String>()
        if (obj.id.isBlank()) errors += "Drawing id must not be blank"
        if (obj.anchors.size < obj.tool.requiredAnchors) {
            errors += "${obj.tool.label} needs ${obj.tool.requiredAnchors} anchor(s), found ${obj.anchors.size}"
        }
        if (obj.anchors.size > MAX_ANCHORS) errors += "Too many anchors (${obj.anchors.size})"
        obj.anchors.forEachIndexed { i, a ->
            if (!a.price.isFinite() || a.price <= 0.0) errors += "Anchor $i price must be a finite positive number"
            if (a.timeMs < 0L) errors += "Anchor $i time must be non-negative UTC epoch milliseconds"
        }
        if (obj.style.colorToken !in DrawingColorTokens.allowed) errors += "Unknown colour token '${obj.style.colorToken}'"
        if (!obj.style.lineWidth.isFinite() || obj.style.lineWidth !in 0.5f..8f) errors += "lineWidth must be within 0.5..8"
        if (!obj.style.fillAlpha.isFinite() || obj.style.fillAlpha !in 0f..1f) errors += "fillAlpha must be within 0..1"
        if (!obj.style.fontSizeSp.isFinite() || obj.style.fontSizeSp !in 6f..48f) errors += "fontSizeSp must be within 6..48"
        if (obj.label.length > MAX_LABEL_LENGTH) errors += "Label exceeds $MAX_LABEL_LENGTH characters"
        obj.evidenceRef?.let { errors += EvidenceRef.validate(it) }
        if ((obj.tool == DrawingTool.FIBONACCI_RETRACEMENT || obj.tool == DrawingTool.FIBONACCI_EXTENSION || obj.tool == DrawingTool.FIBONACCI_FAN)) {
            if (obj.fibLevels.isEmpty() || obj.fibLevels.any { !it.isFinite() } || obj.fibLevels.zipWithNext().any { (a, b) -> b < a }) {
                errors += "Fibonacci levels must be finite and ascending"
            }
        }
        if (obj.tool == DrawingTool.LONG_POSITION || obj.tool == DrawingTool.SHORT_POSITION) {
            val a = obj.anchors
            if (a.size >= 3) {
                val entry = a[0].price
                val stop = a[1].price
                val target = a[2].price
                val valid = if (obj.tool == DrawingTool.LONG_POSITION) stop < entry && target > entry else stop > entry && target < entry
                if (!valid) errors += "${obj.tool.label} anchors must be ordered entry, stop, target on the correct side of entry"
            }
        }
        return errors
    }
}

/** Immutable editor state with undo/redo. Locked or hidden rules are enforced on mutation. */
data class DrawingEditorState(
    val objects: List<DrawingObject> = emptyList(),
    val selectedId: String? = null,
    val undoStack: List<List<DrawingObject>> = emptyList(),
    val redoStack: List<List<DrawingObject>> = emptyList(),
)

class DrawingEditor(
    initial: List<DrawingObject> = emptyList(),
    private val clock: () -> Long = { 0L },
) {
    private var counter = 0
    var state: DrawingEditorState = DrawingEditorState(objects = initial)
        private set

    private fun nextId(tool: DrawingTool): String {
        counter++
        return "dw_${tool.name.lowercase()}_${counter}_${clock()}"
    }

    private fun mutate(newObjects: List<DrawingObject>, selected: String? = state.selectedId): Boolean {
        if (newObjects == state.objects) return false
        val cappedUndo = (state.undoStack + listOf(state.objects)).takeLast(MAX_UNDO)
        state = state.copy(objects = newObjects, selectedId = selected, undoStack = cappedUndo, redoStack = emptyList())
        return true
    }

    fun add(
        tool: DrawingTool,
        anchors: List<DrawingAnchor>,
        label: String = "",
        style: DrawingStyle = DrawingStyle(),
        groupKey: String = "shared",
        symbol: String = "",
        seenUntilMs: Long = 0L,
    ): DrawingObject? {
        val now = clock()
        val obj = DrawingObject(
            id = nextId(tool),
            tool = tool,
            anchors = anchors,
            style = style,
            label = label,
            groupKey = groupKey,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            symbol = symbol,
            seenUntilMs = seenUntilMs,
        )
        if (DrawingValidator.validate(obj).isNotEmpty()) return null
        if (state.objects.any { it.id == obj.id }) return null
        mutate(state.objects + obj, selected = obj.id)
        return obj
    }

    fun addExisting(obj: DrawingObject): Boolean {
        if (DrawingValidator.validate(obj).isNotEmpty() || state.objects.any { it.id == obj.id }) return false
        mutate(state.objects + obj, selected = obj.id)
        return true
    }

    fun select(id: String?): Boolean {
        if (id != null && state.objects.none { it.id == id }) return false
        state = state.copy(selectedId = id)
        return true
    }

    fun selected(): DrawingObject? = state.objects.firstOrNull { it.id == state.selectedId }

    fun objects(includeHidden: Boolean = true): List<DrawingObject> =
        if (includeHidden) state.objects else state.objects.filter { !it.hidden }

    private fun replace(id: String, transform: (DrawingObject) -> DrawingObject): Boolean {
        val current = state.objects.firstOrNull { it.id == id } ?: return false
        if (current.locked && !isUnlockTransform(current, transform)) return false
        val updated = transform(current).copy(updatedAtEpochMs = clock())
        if (updated.locked != current.locked && !current.locked) {
            // Locking is allowed; other edits while locked are rejected.
        }
        if (DrawingValidator.validate(updated).isNotEmpty()) return false
        val list = state.objects.map { if (it.id == id) updated else it }
        return mutate(list)
    }

    private fun isUnlockTransform(current: DrawingObject, transform: (DrawingObject) -> DrawingObject): Boolean {
        // Locked objects may only be unlocked; we probe by comparing the lock flag result.
        val probe = transform(current)
        return probe.locked == false && probe.copy(locked = true) == current.copy(updatedAtEpochMs = probe.updatedAtEpochMs)
    }

    /** [seen] gives [DrawingObject.seenUntilMs] for the new places. */
    fun move(id: String, deltaTimeMs: Long, deltaPrice: Double, seen: (List<DrawingAnchor>) -> Long = { 0L }): Boolean = replace(id) { obj ->
        val moved = obj.anchors.map { DrawingAnchor(it.timeMs + deltaTimeMs, (it.price + deltaPrice).coerceAtLeast(1e-9)) }
        obj.copy(anchors = moved, seenUntilMs = seen(moved))
    }

    fun moveAnchor(id: String, anchorIndex: Int, newAnchor: DrawingAnchor, seen: (List<DrawingAnchor>) -> Long = { 0L }): Boolean {
        val current = state.objects.firstOrNull { it.id == id } ?: return false
        if (anchorIndex !in current.anchors.indices) return false
        return replace(id) { obj ->
            val moved = obj.anchors.mapIndexed { i, a -> if (i == anchorIndex) newAnchor else a }
            obj.copy(anchors = moved, seenUntilMs = seen(moved))
        }
    }

    fun editStyle(id: String, style: DrawingStyle): Boolean = replace(id) { it.copy(style = style) }
    fun setLabel(id: String, label: String): Boolean = replace(id) { it.copy(label = label.take(DrawingValidator.MAX_LABEL_LENGTH)) }
    /** V5 C03: link (or with null, unlink) a research item; validated like every other edit. */
    fun setEvidence(id: String, ref: EvidenceRef?): Boolean = replace(id) { it.copy(evidenceRef = ref) }
    fun setFibLevels(id: String, levels: List<Double>): Boolean = replace(id) { it.copy(fibLevels = levels) }
    fun toggleHidden(id: String): Boolean = replace(id) { it.copy(hidden = !it.hidden) }
    fun toggleLock(id: String): Boolean = if (state.objects.firstOrNull { it.id == id }?.locked == true) {
        unlock(id)
    } else {
        replace(id) { it.copy(locked = true) }
    }

    private fun unlock(id: String): Boolean {
        val current = state.objects.firstOrNull { it.id == id } ?: return false
        if (!current.locked) return false
        val list = state.objects.map { if (it.id == id) it.copy(locked = false, updatedAtEpochMs = clock()) else it }
        return mutate(list)
    }

    fun delete(id: String): Boolean {
        val current = state.objects.firstOrNull { it.id == id } ?: return false
        if (current.locked) return false
        val list = state.objects.filterNot { it.id == id }
        return mutate(list, selected = if (state.selectedId == id) null else state.selectedId)
    }

    fun duplicate(id: String, groupKey: String? = null): DrawingObject? {
        val current = state.objects.firstOrNull { it.id == id } ?: return null
        val copy = current.copy(
            id = nextId(current.tool),
            label = current.label,
            locked = false,
            hidden = false,
            groupKey = groupKey ?: current.groupKey,
            createdAtEpochMs = clock(),
            updatedAtEpochMs = clock(),
        )
        return if (mutate(state.objects + copy, selected = copy.id)) copy else null
    }

    fun clear(): Unit {
        mutate(emptyList(), selected = null)
    }

    fun undo(): Boolean {
        if (state.undoStack.isEmpty()) return false
        val previous = state.undoStack.last()
        state = state.copy(
            objects = previous,
            selectedId = state.selectedId?.takeIf { id -> previous.any { it.id == id } },
            undoStack = state.undoStack.dropLast(1),
            redoStack = state.redoStack + listOf(state.objects),
        )
        return true
    }

    fun redo(): Boolean {
        if (state.redoStack.isEmpty()) return false
        val next = state.redoStack.last()
        state = state.copy(
            objects = next,
            selectedId = state.selectedId?.takeIf { id -> next.any { it.id == id } },
            undoStack = state.undoStack + listOf(state.objects),
            redoStack = state.redoStack.dropLast(1),
        )
        return true
    }

    companion object {
        const val MAX_UNDO = 100
    }
}

sealed interface DrawingHit {
    data class Handle(val objectId: String, val anchorIndex: Int) : DrawingHit
    data class Body(val objectId: String) : DrawingHit
}

/** Screen-space hit testing using the time/price mapper (drawings stay pinned to time/price anchors). */
object DrawingHitTester {
    const val TOLERANCE_PX = 14f

    fun hitTest(
        objects: List<DrawingObject>,
        mapper: ChartTimePriceMapper,
        x: Float,
        y: Float,
        tolerancePx: Float = TOLERANCE_PX,
        plot: ChartPlot? = null,
    ): DrawingHit? {
        val visible = objects.filter { !it.hidden }
        // Handles of the selected/topmost objects take priority (resize).
        for (obj in visible.asReversed()) {
            obj.anchors.forEachIndexed { index, anchor ->
                val p = screen(mapper, anchor)
                if (hypot((p.first - x).toDouble(), (p.second - y).toDouble()) <= tolerancePx) {
                    return DrawingHit.Handle(obj.id, index)
                }
            }
        }
        for (obj in visible.asReversed()) {
            if (hitsBody(obj, mapper, x, y, tolerancePx, plot)) return DrawingHit.Body(obj.id)
        }
        return null
    }

    private fun screen(mapper: ChartTimePriceMapper, anchor: DrawingAnchor): Pair<Float, Float> =
        mapper.xForAnchor(anchor.timeMs) to mapper.yForPrice(anchor.price)

    private fun hitsBody(obj: DrawingObject, mapper: ChartTimePriceMapper, x: Float, y: Float, tol: Float, plot: ChartPlot?): Boolean {
        if (obj.anchors.isEmpty()) return false
        val pts = obj.anchors.map { screen(mapper, it) }
        val width = plot?.width ?: 10_000f
        val plotLeft = plot?.left ?: 0f
        val plotRight = plot?.right ?: 10_000f
        return when (obj.tool) {
            DrawingTool.HORIZONTAL_LINE -> abs(y - pts[0].second) <= tol
            DrawingTool.VERTICAL_LINE -> abs(x - pts[0].first) <= tol
            DrawingTool.TEXT_ANNOTATION -> hypot((pts[0].first - x).toDouble(), (pts[0].second - y).toDouble()) <= max(tol, 36f)
            DrawingTool.LONG_POSITION, DrawingTool.SHORT_POSITION -> {
                if (pts.size < 3) false else {
                    val entry = pts[0]; val stop = pts[1]; val target = pts[2]
                    val top = minOf(entry.second, stop.second, target.second) - tol
                    val bottom = maxOf(entry.second, stop.second, target.second) + tol
                    val left = minOf(entry.first, target.first, stop.first) - 40f
                    val right = maxOf(entry.first, target.first, stop.first) + 40f
                    x in left..right && y in top..bottom
                }
            }
            DrawingTool.RECTANGLE, DrawingTool.PRICE_ZONE -> inRect(pts[0], pts[1], x, y, tol)
            DrawingTool.PARALLEL_CHANNEL -> {
                if (pts.size < 3) false else {
                    val dx = pts[1].first - pts[0].first
                    val dy = pts[1].second - pts[0].second
                    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.001f)
                    val nx = -dy / len
                    val ny = dx / len
                    val offset = (pts[2].first - pts[0].first) * nx + (pts[2].second - pts[0].second) * ny
                    val d1 = abs((x - pts[0].first) * nx + (y - pts[0].second) * ny)
                    val d2 = abs((x - pts[0].first) * nx + (y - pts[0].second) * ny - offset)
                    val minX = minOf(pts[0].first, pts[1].first) - tol
                    val maxX = maxOf(pts[0].first, pts[1].first) + tol
                    x in minX..maxX && (d1 <= tol || d2 <= tol || (d1 > tol && d2 > tol && ((x - pts[0].first) * nx + (y - pts[0].second) * ny) * offset > 0 && abs(offset) > d1 && abs(offset) > d2))
                }
            }
            DrawingTool.FIBONACCI_RETRACEMENT, DrawingTool.FIBONACCI_EXTENSION -> {
                if (pts.size < 2) false else inRect(pts[0], pts[1], x, y, tol)
            }
            DrawingTool.FIBONACCI_FAN -> {
                if (pts.size < 2) false else {
                    val a = pts[0]; val b = pts[1]
                    val dx = b.first - a.first
                    val dy = b.second - a.second
                    val length = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
                    // Rays at base angle ± fib fractions: approximate by testing distance to the base segment and fan sector.
                    val endManhattan = hypot((x - a.first).toDouble(), (y - a.second).toDouble()).toFloat()
                    val baseAngle = kotlin.math.atan2(dy.toDouble(), dx.toDouble())
                    val angle = kotlin.math.atan2((y - a.second).toDouble(), (x - a.first).toDouble())
                    val delta = abs(normalizeAngle(angle - baseAngle))
                    endManhattan <= length * 1.6f && (delta <= 1.05 || distToSegment(pts[0], pts[1], x, y) <= tol)
                }
            }
            DrawingTool.EXTENDED_LINE, DrawingTool.RAY, DrawingTool.MEASUREMENT -> distToSegment(pts[0], pts[1], x, y, extend = obj.tool != DrawingTool.MEASUREMENT) <= tol
            DrawingTool.TRENDLINE, DrawingTool.PATH -> pts.zipWithNext().any { (a, b) -> distToSegment(a, b, x, y) <= tol }
        }
    }

    private fun normalizeAngle(a: Double): Double {
        var angle = a
        while (angle > Math.PI) angle -= 2 * Math.PI
        while (angle < -Math.PI) angle += 2 * Math.PI
        return angle
    }

    private fun inRect(a: Pair<Float, Float>, b: Pair<Float, Float>, x: Float, y: Float, tol: Float): Boolean {
        val left = min(a.first, b.first) - tol
        val right = max(a.first, b.first) + tol
        val top = min(a.second, b.second) - tol
        val bottom = max(a.second, b.second) + tol
        return x in left..right && y in top..bottom
    }

    private fun distToSegment(a: Pair<Float, Float>, b: Pair<Float, Float>, x: Float, y: Float, extend: Boolean = false): Float {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val lengthSq = dx * dx + dy * dy
        if (lengthSq <= 1e-6f) return hypot((x - a.first).toDouble(), (y - a.second).toDouble()).toFloat()
        var t = ((x - a.first) * dx + (y - a.second) * dy) / lengthSq
        if (!extend) t = t.coerceIn(0f, 1f)
        val px = a.first + t * dx
        val py = a.second + t * dy
        return hypot((x - px).toDouble(), (y - py).toDouble()).toFloat()
    }
}

/** Derives extra geometry for fib/measurement/position tools (pure math, testable). */
object DrawingMath {
    fun fibLevelPrice(anchorA: Double, anchorB: Double, level: Double): Double = anchorA + (anchorB - anchorA) * level

    fun measurement(anchorA: DrawingAnchor, anchorB: DrawingAnchor): DrawingMeasurement {
        val delta = anchorB.price - anchorA.price
        val pct = if (anchorA.price != 0.0) delta / anchorA.price * 100.0 else 0.0
        val durationMs = anchorB.timeMs - anchorA.timeMs
        return DrawingMeasurement(deltaPrice = delta, changePercent = pct, durationMs = durationMs, bars = null)
    }

    /** Long/short position tool: risk/reward from entry, stop and target anchors. */
    fun positionRiskReward(tool: DrawingTool, entry: Double, stop: Double, target: Double): PositionRiskReward? {
        if (entry <= 0.0 || stop <= 0.0 || target <= 0.0) return null
        val isLong = tool == DrawingTool.LONG_POSITION
        if (isLong && !(stop < entry && target > entry)) return null
        if (!isLong && !(stop > entry && target < entry)) return null
        val risk = abs(entry - stop)
        val reward = abs(target - entry)
        if (risk <= 0.0) return null
        return PositionRiskReward(riskPerUnit = risk, rewardPerUnit = reward, riskRewardRatio = reward / risk)
    }
}

data class DrawingMeasurement(val deltaPrice: Double, val changePercent: Double, val durationMs: Long, val bars: Int?)
data class PositionRiskReward(val riskPerUnit: Double, val rewardPerUnit: Double, val riskRewardRatio: Double)

/**
 * Drawings file. Schema 2 (V5 C03) adds the optional [DrawingObject.evidenceRef]. Schema 1 files load
 * unchanged (the field defaults to null); the first write after loading one keeps a copy of the
 * schema-1 file as `<name>.v1-bak` and writes schema 2.
 */
@Serializable
data class DrawingFile(
    val schemaVersion: Int = SCHEMA_VERSION,
    val groups: Map<String, List<DrawingObject>> = emptyMap(),
) {
    companion object {
        const val SCHEMA_VERSION = 2
        val READABLE_VERSIONS: IntRange = 1..SCHEMA_VERSION
    }
}

sealed interface DrawingImportResult {
    data class Ok(val objects: List<DrawingObject>) : DrawingImportResult
    data class Error(val messages: List<String>) : DrawingImportResult
}

/** JSON persistence for drawing objects, keyed by group (e.g. symbol|timeframe|shared). */
class FileDrawingStore(private val file: File) {
    companion object {
        const val LEGACY_BACKUP_SUFFIX = ".v1-bak"
    }

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true; prettyPrint = false }
    var lastLoadWarning: String? = null
        private set

    private fun readFile(): DrawingFile {
        if (!file.exists()) return DrawingFile()
        return runCatching {
            val decoded = json.decodeFromString(DrawingFile.serializer(), file.readText())
            if (decoded.schemaVersion !in DrawingFile.READABLE_VERSIONS) throw IllegalArgumentException("Unsupported drawing schema version ${decoded.schemaVersion}")
            decoded
        }.getOrElse { error ->
            lastLoadWarning = "Drawing store unreadable (${error.javaClass.simpleName}); no drawings loaded."
            DrawingFile()
        }
    }

    private fun writeFile(data: DrawingFile): Boolean = runCatching {
        file.parentFile?.mkdirs()
        keepLegacyCopy()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.encodeToString(DrawingFile.serializer(), data.copy(schemaVersion = DrawingFile.SCHEMA_VERSION)))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
        true
    }.getOrDefault(false)

    /** V5 C03 migration: before the first schema-2 write over a schema-1 file, keep the original as `.v1-bak`. */
    private fun keepLegacyCopy() {
        if (!file.exists()) return
        val version = runCatching { json.decodeFromString(DrawingFile.serializer(), file.readText()).schemaVersion }.getOrNull() ?: return
        if (version >= DrawingFile.SCHEMA_VERSION) return
        val backup = File(file.parentFile, file.name + LEGACY_BACKUP_SUFFIX)
        if (!backup.exists()) file.copyTo(backup)
    }

    /** Schema version of the file on disk, or null when there is no readable file. */
    fun storedSchemaVersion(): Int? = if (!file.exists()) null else runCatching { json.decodeFromString(DrawingFile.serializer(), file.readText()).schemaVersion }.getOrNull()

    fun loadGroups(): Map<String, List<DrawingObject>> = readFile().groups
    fun loadGroup(groupKey: String): List<DrawingObject> = readFile().groups[groupKey].orEmpty()

    fun saveGroup(groupKey: String, objects: List<DrawingObject>): Boolean {
        val invalid = objects.flatMap { DrawingValidator.validate(it) }
        if (invalid.isNotEmpty()) return false
        val current = readFile()
        return writeFile(current.copy(groups = current.groups + (groupKey to objects)))
    }

    fun clearGroup(groupKey: String): Boolean {
        val current = readFile()
        return writeFile(current.copy(groups = current.groups - groupKey))
    }

    fun exportGroup(groupKey: String): String = json.encodeToString(
        DrawingFile.serializer(),
        DrawingFile(groups = mapOf(groupKey to loadGroup(groupKey))),
    )

    fun importGroup(groupKey: String, jsonText: String): DrawingImportResult {
        val decoded = runCatching { json.decodeFromString(DrawingFile.serializer(), jsonText) }
            .getOrElse { return DrawingImportResult.Error(listOf("Invalid drawing JSON: ${it.message?.take(160) ?: it.javaClass.simpleName}")) }
        if (decoded.schemaVersion !in DrawingFile.READABLE_VERSIONS) return DrawingImportResult.Error(listOf("Unsupported drawing schema version ${decoded.schemaVersion}"))
        val objects = decoded.groups[groupKey] ?: decoded.groups.values.flatten()
        val errors = objects.flatMap { DrawingValidator.validate(it) }
        if (objects.map { it.id }.distinct().size != objects.size) return DrawingImportResult.Error(errors + "Duplicate drawing ids")
        if (errors.isNotEmpty()) return DrawingImportResult.Error(errors)
        return if (saveGroup(groupKey, objects)) DrawingImportResult.Ok(objects) else DrawingImportResult.Error(listOf("Could not persist drawings"))
    }
}
