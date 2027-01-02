package com.fot.feature.autonomous

import com.fot.core.p23.storage.filesBelow
import java.io.File

/**
 * How much the files in [folder] take, without the parts of [leftOut] that have a limit of their own. A search asks after
 * every try, so the files are counted again only after [restMs].
 */
internal class StoredBytes(private val folder: File, private val leftOut: Set<String> = emptySet(), private val restMs: Long = 5_000L, private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var counted = -1L
    private var at = 0L

    @Synchronized fun bytes(): Long {
        val now = clockMs()
        if (counted < 0 || now - at >= restMs) {
            counted = folder.listFiles().orEmpty().filter { it.name !in leftOut }.sumOf { f -> f.filesBelow().sumOf(File::length) }
            at = now
        }
        return counted
    }
}
