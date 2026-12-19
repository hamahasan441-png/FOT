package com.fot.core.designsystem.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp

/*
 * V5 D05 adaptive layout foundation (`fot-v5/06 §4`). One set of window size classes, computed from
 * WINDOW metrics (never `Configuration.screenWidthDp`), and one Reduce Motion signal (`06 §8`).
 */

/** Width classes (`06 §4`): Compact < 600 ≤ Medium < 840 ≤ Expanded < 1200 ≤ Large < 1600 ≤ Extra-large. */
enum class FotWidthClass(val minDp: Int, val label: String) {
    COMPACT(0, "Compact"),
    MEDIUM(600, "Medium"),
    EXPANDED(840, "Expanded"),
    LARGE(1200, "Large"),
    EXTRA_LARGE(1600, "Extra-large"),
    ;

    fun atLeast(other: FotWidthClass): Boolean = ordinal >= other.ordinal

    companion object {
        /** Unknown, zero, negative or non-finite metrics fall back to [COMPACT] (prompt §14). */
        fun forWidth(widthDp: Float): FotWidthClass {
            if (!widthDp.isFinite() || widthDp <= 0f) return COMPACT
            return entries.last { widthDp >= it.minDp }
        }

        fun forWidth(width: Dp): FotWidthClass = forWidth(width.value)
    }
}

/** Height classes: Compact < 480 (phone landscape) ≤ Medium < 900 ≤ Expanded. */
enum class FotHeightClass(val minDp: Int) {
    COMPACT(0),
    MEDIUM(480),
    EXPANDED(900),
    ;

    companion object {
        fun forHeight(heightDp: Float): FotHeightClass {
            if (!heightDp.isFinite() || heightDp <= 0f) return COMPACT
            return entries.last { heightDp >= it.minDp }
        }
    }
}

/** The window's size classes plus the measured window size in dp (0 when unknown). */
@Immutable
data class FotWindowClass(
    val width: FotWidthClass,
    val height: FotHeightClass,
    val widthDp: Float,
    val heightDp: Float,
) {
    /** Compact phone layout: bottom bar and bottom sheets. */
    val isCompact: Boolean get() = width == FotWidthClass.COMPACT

    companion object {
        val Unknown = FotWindowClass(FotWidthClass.COMPACT, FotHeightClass.COMPACT, 0f, 0f)

        fun fromDp(widthDp: Float, heightDp: Float): FotWindowClass =
            FotWindowClass(FotWidthClass.forWidth(widthDp), FotHeightClass.forHeight(heightDp), widthDp.coerceAtLeast(0f), heightDp.coerceAtLeast(0f))

        /**
         * Maps the D13-13 Settings override onto a window class. `null` keeps the measured class;
         * the override changes only the width class, never the measured size.
         */
        fun FotWindowClass.withWidthOverride(override: FotWidthClass?): FotWindowClass = if (override == null) this else copy(width = override)
    }
}

/**
 * The window class provided at the activity root. `null` when no provider is installed (screens
 * composed directly in tests); [currentFotWindowClass] then measures the window itself.
 */
val LocalFotWindowClass: ProvidableCompositionLocal<FotWindowClass?> = compositionLocalOf { null }

/**
 * Reduce Motion (`06 §8`): the app preference OR the system animator scale at 0. `null` when no
 * provider is installed; [fotReducedMotion] then reads the system setting alone.
 */
val LocalReducedMotion: ProvidableCompositionLocal<Boolean?> = compositionLocalOf { null }

/** The window class measured from the current window's container size (window metrics). */
@Composable
fun measuredFotWindowClass(): FotWindowClass {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    if (size.width <= 0 || size.height <= 0 || density <= 0f) return FotWindowClass.Unknown
    return FotWindowClass.fromDp(size.width / density, size.height / density)
}

/** The window class for layout decisions: the provided one, or the measured window. */
@Composable
fun currentFotWindowClass(): FotWindowClass = LocalFotWindowClass.current ?: measuredFotWindowClass()

/** True when animations must be off: the provided signal, or the system animator scale alone. */
@Composable
fun fotReducedMotion(): Boolean {
    LocalReducedMotion.current?.let { return it }
    val context = LocalContext.current
    return remember(context) { systemAnimationsDisabled(context) }
}

/** A motion duration for the current Reduce Motion state: [baseMs], or 0 when motion is reduced. */
@Composable
fun FotMotionTokens.durationMs(baseMs: Int): Int = effective(baseMs, animationsEnabled = !fotReducedMotion())

/** Reduce Motion rule (`06 §8`): preference OR system animator scale 0. Pure, for tests. */
fun reducedMotion(preference: Boolean, systemAnimatorScale: Float): Boolean = preference || systemAnimatorScale <= 0.05f

/** System "Remove animations" / animator duration scale 0. Unreadable settings count as enabled. */
fun systemAnimatorScale(context: Context): Float =
    runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)

fun systemAnimationsDisabled(context: Context): Boolean = reducedMotion(preference = false, systemAnimatorScale = systemAnimatorScale(context))

/**
 * Root provider: measures the window (re-measured on every resize, so a freeform window crosses
 * classes live), applies the optional width override and provides Reduce Motion.
 */
@Composable
fun FotWindowClassProvider(
    reduceMotionPreference: Boolean,
    widthOverride: FotWidthClass? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val measured = measuredFotWindowClass()
    val windowClass = with(FotWindowClass) { measured.withWidthOverride(widthOverride) }
    val systemOff = remember(context) { systemAnimationsDisabled(context) }
    CompositionLocalProvider(
        LocalFotWindowClass provides windowClass,
        LocalReducedMotion provides reducedMotion(reduceMotionPreference, if (systemOff) 0f else 1f),
        content = content,
    )
}
