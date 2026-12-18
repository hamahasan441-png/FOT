package com.fot.core.designsystem.perf

/**
 * V5 G02 trace points around the chart draw, chart layer build and replay step.
 *
 * Disabled by default. The app sets [enabled] from BuildConfig.FOT_PERF_TRACING: true in debug
 * and benchmark builds, false in release builds. When disabled the inline function calls the
 * block directly and never calls androidx.tracing, so release emits no trace section (the
 * build-type check is BuildConfig.FOT_PERF_TRACING = false in release).
 */
object FotPerfTrace {
    @JvmField
    @Volatile
    var enabled: Boolean = false

    inline fun <T> trace(section: String, crossinline block: () -> T): T {
        if (!enabled) return block()
        return androidx.tracing.trace(section) { block() }
    }
}
