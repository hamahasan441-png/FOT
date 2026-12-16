package com.fot.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Local trade-plan cache. Phase 2 stores only synthetic fixture plans; no live plan or order
 * credential is persisted. Version 2 adds [revision] for optimistic concurrency.
 */
@Entity(tableName = "plans", indices = [Index("signalId")])
data class PlanEntity(
    @PrimaryKey val id: String,
    val signalId: String,
    val instrumentId: String,
    val side: String,
    val entry: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val riskPercent: Double,
    val status: String,
    val venue: String,
    val updatedAtEpochMs: Long,
    val note: String? = null,
    @ColumnInfo(defaultValue = "0") val revision: Int = 0,
)

/** Watchlist cache rows (synthetic demo instruments). */
@Entity(tableName = "watchlist")
data class WatchlistEntity(
    @PrimaryKey val instrumentId: String,
    val position: Int,
    val alertEnabled: Boolean = false,
    val addedAtEpochMs: Long = 0L,
)

/**
 * Durable outbox. Only safe, non-trading operations may be enqueued (see OutboxPolicy).
 * Orders (virtual or live) are never enqueued and never auto-execute after reconnect.
 */
@Entity(
    tableName = "outbox",
    indices = [
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["state", "nextAttemptAtEpochMs"]),
    ],
)
data class OutboxEntity(
    @PrimaryKey val id: String,
    val idempotencyKey: String,
    val operation: String,
    val payloadJson: String,
    val state: String,
    val attempts: Int = 0,
    val maxAttempts: Int = 5,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val lastErrorCode: String? = null,
    val nextAttemptAtEpochMs: Long? = null,
)

/** Local diagnostics/audit preview events. The canonical tamper-evident ledger needs the backend. */
@Entity(tableName = "local_audit")
data class AuditEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val event: String,
    val detail: String,
    val source: String,
    val createdAtEpochMs: Long,
)

/** Cache metadata: freshness timestamps and provenance class (SYNTHETIC / DEMO only in Phase 2). */
@Entity(tableName = "cache_meta")
data class CacheMetaEntity(
    @PrimaryKey val cacheKey: String,
    val etag: String? = null,
    val updatedAtEpochMs: Long,
    val dataClass: String,
)
