package com.fot.core.database.repository

import com.fot.core.database.dao.PlanDao
import com.fot.core.database.dao.WatchlistDao
import com.fot.core.database.entity.PlanEntity
import com.fot.core.database.entity.WatchlistEntity
import kotlinx.coroutines.flow.Flow

/** Repository contract for local trade-plan cache (synthetic fixtures only in Phase 2). */
interface PlanCacheRepository {
    fun observeAll(): Flow<List<PlanEntity>>
    suspend fun getById(id: String): PlanEntity?
    suspend fun save(plan: PlanEntity)
    suspend fun clear()
}

class RoomPlanCacheRepository(private val dao: PlanDao) : PlanCacheRepository {
    override fun observeAll(): Flow<List<PlanEntity>> = dao.observeAll()
    override suspend fun getById(id: String): PlanEntity? = dao.getById(id)
    override suspend fun save(plan: PlanEntity) = dao.upsert(plan)
    override suspend fun clear() = dao.deleteAll()
}

/** Repository contract for the local watchlist cache. */
interface WatchlistCacheRepository {
    fun observeAll(): Flow<List<WatchlistEntity>>
    suspend fun replaceAll(rows: List<WatchlistEntity>)
    suspend fun count(): Int
    suspend fun clear()
}

class RoomWatchlistCacheRepository(private val dao: WatchlistDao) : WatchlistCacheRepository {
    override fun observeAll(): Flow<List<WatchlistEntity>> = dao.observeAll()
    override suspend fun replaceAll(rows: List<WatchlistEntity>) {
        dao.deleteAll()
        if (rows.isNotEmpty()) dao.upsertAll(rows)
    }
    override suspend fun count(): Int = dao.count()
    override suspend fun clear() = dao.deleteAll()
}
