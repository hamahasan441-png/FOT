package com.fot.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.fot.core.database.entity.AuditEventEntity
import com.fot.core.database.entity.CacheMetaEntity
import com.fot.core.database.entity.OutboxEntity
import com.fot.core.database.entity.PlanEntity
import com.fot.core.database.entity.WatchlistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PlanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plan: PlanEntity)

    @Query("SELECT * FROM plans ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<PlanEntity>>

    @Query("SELECT * FROM plans WHERE id = :id")
    suspend fun getById(id: String): PlanEntity?

    @Query("SELECT COUNT(*) FROM plans")
    suspend fun count(): Int

    @Query("DELETE FROM plans")
    suspend fun deleteAll()
}

@Dao
interface WatchlistDao {
    @Query("SELECT * FROM watchlist ORDER BY position ASC")
    fun observeAll(): Flow<List<WatchlistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<WatchlistEntity>)

    @Query("DELETE FROM watchlist")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM watchlist")
    suspend fun count(): Int
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: OutboxEntity): Long

    @Query("SELECT * FROM outbox WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE id = :id")
    suspend fun getById(id: String): OutboxEntity?

    @Query("SELECT * FROM outbox ORDER BY createdAtEpochMs ASC, id ASC")
    fun observeAll(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE state = :state ORDER BY createdAtEpochMs ASC, id ASC")
    fun observeByState(state: String): Flow<List<OutboxEntity>>

    @Query("SELECT COUNT(*) FROM outbox WHERE state = :state")
    suspend fun countByState(state: String): Int

    @Query("SELECT * FROM outbox WHERE state = 'PENDING' AND (nextAttemptAtEpochMs IS NULL OR nextAttemptAtEpochMs <= :now) ORDER BY createdAtEpochMs ASC, id ASC LIMIT :limit")
    suspend fun readyPending(now: Long, limit: Int): List<OutboxEntity>

    @Query("UPDATE outbox SET state = 'IN_PROGRESS', updatedAtEpochMs = :now WHERE id = :id AND state = 'PENDING'")
    suspend fun claim(id: String, now: Long): Int

    @Query("UPDATE outbox SET state = 'PENDING', updatedAtEpochMs = :now WHERE id = :id AND state = 'IN_PROGRESS'")
    suspend fun releaseClaim(id: String, now: Long): Int

    @Query("UPDATE outbox SET state = 'SUCCEEDED', updatedAtEpochMs = :now, lastErrorCode = NULL, nextAttemptAtEpochMs = NULL WHERE id = :id AND state = 'IN_PROGRESS'")
    suspend fun markSucceeded(id: String, now: Long): Int

    @Query("UPDATE outbox SET state = :state, attempts = :attempts, updatedAtEpochMs = :now, lastErrorCode = :errorCode, nextAttemptAtEpochMs = :nextAttemptAtEpochMs WHERE id = :id AND state = 'IN_PROGRESS'")
    suspend fun updateAfterFailure(id: String, state: String, attempts: Int, now: Long, errorCode: String?, nextAttemptAtEpochMs: Long?): Int

    @Query("UPDATE outbox SET state = 'CANCELLED', updatedAtEpochMs = :now, lastErrorCode = :reason WHERE id = :id AND state IN ('PENDING', 'FAILED')")
    suspend fun cancel(id: String, now: Long, reason: String): Int

    @Query("UPDATE outbox SET state = 'FAILED', lastErrorCode = 'STALE_IN_PROGRESS', updatedAtEpochMs = :now, nextAttemptAtEpochMs = NULL WHERE state = 'IN_PROGRESS' AND updatedAtEpochMs < :staleBefore AND attempts + 1 >= maxAttempts")
    suspend fun failStaleExhausted(now: Long, staleBefore: Long): Int

    @Query("UPDATE outbox SET state = 'PENDING', attempts = attempts + 1, nextAttemptAtEpochMs = :now, updatedAtEpochMs = :now WHERE state = 'IN_PROGRESS' AND updatedAtEpochMs < :staleBefore AND attempts + 1 < maxAttempts")
    suspend fun releaseStale(now: Long, staleBefore: Long): Int

    @Query("DELETE FROM outbox WHERE state IN ('SUCCEEDED', 'CANCELLED') AND updatedAtEpochMs < :before")
    suspend fun pruneCompleted(before: Long): Int

    @Query("DELETE FROM outbox")
    suspend fun deleteAll()
}

@Dao
interface AuditDao {
    @Insert
    suspend fun insert(event: AuditEventEntity): Long

    @Query("SELECT * FROM local_audit ORDER BY createdAtEpochMs DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<AuditEventEntity>>

    @Query("SELECT COUNT(*) FROM local_audit")
    suspend fun count(): Int

    @Query("DELETE FROM local_audit")
    suspend fun deleteAll()
}

@Dao
interface CacheMetaDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: CacheMetaEntity)

    @Query("SELECT * FROM cache_meta WHERE cacheKey = :key")
    suspend fun get(key: String): CacheMetaEntity?

    @Query("DELETE FROM cache_meta")
    suspend fun deleteAll()
}
