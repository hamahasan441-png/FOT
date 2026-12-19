package com.fot.core.designsystem

import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.layout.FotAdaptiveLayout
import com.fot.core.designsystem.layout.FotPaneArrangement
import com.fot.core.designsystem.theme.FotHeightClass
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.FotWindowClass
import com.fot.core.designsystem.theme.FotWindowClass.Companion.withWidthOverride
import com.fot.core.designsystem.theme.reducedMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5 D05: window class boundaries (`06 §4`), unknown metrics, override, Reduce Motion rule, scaffolds. */
class FotWindowClassTest {
    @Test
    fun widthBoundaries() {
        val cases = listOf(
            0f to FotWidthClass.COMPACT, 360f to FotWidthClass.COMPACT, 599f to FotWidthClass.COMPACT, 599.9f to FotWidthClass.COMPACT,
            600f to FotWidthClass.MEDIUM, 673f to FotWidthClass.MEDIUM, 839f to FotWidthClass.MEDIUM,
            840f to FotWidthClass.EXPANDED, 915f to FotWidthClass.EXPANDED, 1199f to FotWidthClass.EXPANDED,
            1200f to FotWidthClass.LARGE, 1280f to FotWidthClass.LARGE, 1599f to FotWidthClass.LARGE,
            1600f to FotWidthClass.EXTRA_LARGE, 1920f to FotWidthClass.EXTRA_LARGE,
        )
        cases.forEach { (w, expected) -> assertEquals("width $w", expected, FotWidthClass.forWidth(w)) }
        assertEquals(FotWidthClass.EXPANDED, FotWidthClass.forWidth(840.dp))
    }

    @Test
    fun heightBoundaries() {
        assertEquals(FotHeightClass.COMPACT, FotHeightClass.forHeight(412f))
        assertEquals(FotHeightClass.COMPACT, FotHeightClass.forHeight(479f))
        assertEquals(FotHeightClass.MEDIUM, FotHeightClass.forHeight(480f))
        assertEquals(FotHeightClass.MEDIUM, FotHeightClass.forHeight(899f))
        assertEquals(FotHeightClass.EXPANDED, FotHeightClass.forHeight(900f))
    }

    @Test
    fun unknownMetricsDefaultToCompact() {
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).forEach {
            assertEquals("width $it", FotWidthClass.COMPACT, FotWidthClass.forWidth(it))
            assertEquals("height $it", FotHeightClass.COMPACT, FotHeightClass.forHeight(it))
        }
        assertTrue(FotWindowClass.Unknown.isCompact)
        assertEquals(FotWindowClass.Unknown, FotWindowClass.fromDp(-5f, -5f))
    }

    @Test
    fun settingsOverrideChangesOnlyTheWidthClass() {
        val tablet = FotWindowClass.fromDp(1280f, 800f)
        val forced = tablet.withWidthOverride(FotWidthClass.COMPACT)
        assertTrue(forced.isCompact)
        assertEquals(1280f, forced.widthDp)
        assertEquals(FotHeightClass.MEDIUM, forced.height)
        assertEquals(tablet, tablet.withWidthOverride(null))
    }

    @Test
    fun reduceMotionIsPreferenceOrSystemScaleZero() {
        // (preference, system animator scale) → reduced
        val matrix = listOf(
            Triple(false, 1f, false),
            Triple(false, 0.5f, false),
            Triple(false, 0f, true),
            Triple(true, 1f, true),
            Triple(true, 0f, true),
        )
        matrix.forEach { (pref, scale, expected) -> assertEquals("pref=$pref scale=$scale", expected, reducedMotion(pref, scale)) }
    }

    @Test
    fun scaffoldArrangementsFollowTheClasses() {
        assertEquals(FotPaneArrangement.SINGLE, FotAdaptiveLayout.listDetail(FotWidthClass.COMPACT))
        assertEquals(FotPaneArrangement.TWO_PANE, FotAdaptiveLayout.listDetail(FotWidthClass.MEDIUM))
        assertEquals(FotPaneArrangement.SINGLE, FotAdaptiveLayout.threePane(FotWidthClass.COMPACT))
        assertEquals(FotPaneArrangement.TWO_PANE, FotAdaptiveLayout.threePane(FotWidthClass.EXPANDED))
        assertEquals(FotPaneArrangement.THREE_PANE, FotAdaptiveLayout.threePane(FotWidthClass.LARGE))
        assertEquals(FotPaneArrangement.THREE_PANE, FotAdaptiveLayout.threePane(FotWidthClass.EXTRA_LARGE))
        assertEquals(FotPaneArrangement.SINGLE, FotAdaptiveLayout.supportingPane(FotWidthClass.COMPACT))
        assertEquals(FotPaneArrangement.TWO_PANE, FotAdaptiveLayout.supportingPane(FotWidthClass.MEDIUM))
        assertEquals(280.dp, FotAdaptiveLayout.supportingPaneWidth(FotWidthClass.MEDIUM))
        assertEquals(320.dp, FotAdaptiveLayout.supportingPaneWidth(FotWidthClass.EXPANDED))
        assertEquals(248.dp, FotAdaptiveLayout.supportingPaneWidth(FotWidthClass.LARGE, 100.dp))
        assertEquals(420.dp, FotAdaptiveLayout.supportingPaneWidth(FotWidthClass.LARGE, 900.dp))
        assertFalse(FotWidthClass.MEDIUM.atLeast(FotWidthClass.EXPANDED))
        assertTrue(FotWidthClass.LARGE.atLeast(FotWidthClass.EXPANDED))
    }
}
