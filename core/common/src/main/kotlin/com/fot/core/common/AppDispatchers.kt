package com.fot.core.common

import kotlinx.coroutines.CoroutineDispatcher

/** Injectable dispatchers so repositories, outbox and workers are testable without Android. */
interface AppDispatchers {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

fun interface FotClock {
    fun nowEpochMs(): Long
}

/** Deterministic clock for tests and screenshot fixtures. */
object FixedClock : FotClock {
    override fun nowEpochMs(): Long = 1_797_292_800_000L // 2026-12-15T00:00:00Z
}

object SystemClock : FotClock {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
}
