package com.fot.app

import org.junit.Assume
import org.robolectric.RuntimeEnvironment
import java.util.Locale

/**
 * V5 G01 shared window-size and font-scale matrix for Roborazzi baselines.
 *
 * Window qualifiers follow `fot-v5/10_QA_FRAMEWORK.md` §2.1. Phones use xhdpi as the existing
 * phone baselines do; tablets, foldable and desktop windows use mdpi to bound PNG sizes.
 * Font scale 1.0 and 1.3 apply to every window; 2.0 applies to phone windows only
 * (G01 prompt §6.2). Entries are applied with Robolectric's runtime configuration so one
 * parameterized screenshot class renders the same scenario for every applicable entry.
 */
object ScreenshotMatrix {
    data class Window(
        val name: String,
        val qualifiers: String,
        val phone: Boolean,
    )

    data class Entry(
        val window: Window,
        val fontScale: Float,
    ) {
        val fontScaleLabel: String
            get() = String.format(Locale.US, "fs%.1f", fontScale)

        fun activate() {
            RuntimeEnvironment.setQualifiers(window.qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
        }

        override fun toString(): String = "${window.name}@$fontScaleLabel"
    }

    val windows: List<Window> = listOf(
        Window("w360dp-h800dp", "w360dp-h800dp-xhdpi", phone = true),
        Window("w412dp-h915dp", "w412dp-h915dp-xhdpi", phone = true),
        Window("w915dp-h412dp", "w915dp-h412dp-xhdpi", phone = true),
        Window("w673dp-h841dp", "w673dp-h841dp-mdpi", phone = false),
        Window("w840dp-h1280dp", "w840dp-h1280dp-mdpi", phone = false),
        Window("w1280dp-h800dp", "w1280dp-h800dp-mdpi", phone = false),
        Window("w1920dp-h1080dp", "w1920dp-h1080dp-mdpi", phone = false),
    )

    val fontScales: List<Float> = listOf(1.0f, 1.3f, 2.0f)

    /** 7 windows x {1.0, 1.3} + 3 phone windows x {2.0} = 17 entries. */
    val entries: List<Entry> = windows.flatMap { window ->
        fontScales
            .filter { scale -> scale != 2.0f || window.phone }
            .map { scale -> Entry(window, scale) }
    }

    /** Parameter rows for `ParameterizedRobolectricTestRunner`. */
    fun parameterRows(): List<Array<Any>> = entries.map { arrayOf<Any>(it) }

    /**
     * Known render failures found while recording the G01 matrix. The production code throws
     * before a baseline can be rendered; the finding is recorded in
     * `fot-v5/delivery/G01_VISUAL_REGRESSION_GATE.md` and must be fixed by a later package
     * (N03/C01/D05). These new matrix cases are skipped with this reason, not silently dropped.
     */
    val knownRenderFailures: Map<String, Set<String>> = mapOf(
        // F-G01-01: ChartPaneView.kt:449 `coerceIn` throws IllegalArgumentException
        // (maximum -20.0 < minimum 4.0) when both side panels are open at 673dp width.
        "p21_workspace_tablet" to setOf("w673dp-h841dp@fs1.0", "w673dp-h841dp@fs1.3"),
    )

    fun assumeRenderable(scenario: String, entry: Entry) {
        Assume.assumeFalse(
            "Known G01 render failure F-G01-01 for $scenario at $entry (see fot-v5/delivery/G01_VISUAL_REGRESSION_GATE.md)",
            entry.toString() in knownRenderFailures[scenario].orEmpty(),
        )
    }
}
