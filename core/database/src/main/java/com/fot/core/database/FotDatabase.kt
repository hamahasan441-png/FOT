package com.fot.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.fot.core.database.dao.AuditDao
import com.fot.core.database.dao.CacheMetaDao
import com.fot.core.database.dao.OutboxDao
import com.fot.core.database.dao.PlanDao
import com.fot.core.database.dao.WatchlistDao
import com.fot.core.database.entity.AuditEventEntity
import com.fot.core.database.entity.CacheMetaEntity
import com.fot.core.database.entity.OutboxEntity
import com.fot.core.database.entity.PlanEntity
import com.fot.core.database.entity.WatchlistEntity

/**
 * FOT local Room database (schema version 2).
 *
 * Version 2 adds `plans.revision` and the `plans(signalId)` index to exercise the real migration
 * path. No credentials, tokens or Keystore material are ever stored in Room. All Phase 2 rows are
 * synthetic demo data; Room is excluded from cloud backup by the app's backup rules.
 */
@Database(
    entities = [
        PlanEntity::class,
        WatchlistEntity::class,
        OutboxEntity::class,
        AuditEventEntity::class,
        CacheMetaEntity::class,
    ],
    version = FotDatabase.VERSION,
    exportSchema = true,
)
abstract class FotDatabase : RoomDatabase() {
    abstract fun planDao(): PlanDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun outboxDao(): OutboxDao
    abstract fun auditDao(): AuditDao
    abstract fun cacheMetaDao(): CacheMetaDao

    companion object {
        const val NAME = "fot.db"
        const val VERSION = 2

        fun build(
            context: Context,
            name: String = NAME,
            migrations: Array<out Migration> = ALL_MIGRATIONS,
            allowMainThreadQueries: Boolean = false,
        ): FotDatabase = Room.databaseBuilder(context.applicationContext, FotDatabase::class.java, name)
            .addMigrations(*migrations)
            .apply { if (allowMainThreadQueries) allowMainThreadQueries() }
            .build()

        fun inMemory(context: Context): FotDatabase = Room.inMemoryDatabaseBuilder(context, FotDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        /** Explicit, tested migrations. Never use destructive fallback on migration failure. */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(FotMigrations.MIGRATION_1_2)
    }
}

object FotMigrations {
    /** Version 1 → 2: add optimistic-concurrency revision and signal lookup index on plans. */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE plans ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_plans_signalId ON plans(signalId)")
        }
    }

    /**
     * Baseline v1 schema DDL used by the migration test harness to build a genuine v1 database.
     * Kept in sync with the v1 entity definitions; Room validates the migrated result against v2.
     */
    val V1_BASELINE_SQL: List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS plans (" +
            "id TEXT NOT NULL PRIMARY KEY, signalId TEXT NOT NULL, instrumentId TEXT NOT NULL, side TEXT NOT NULL, " +
            "entry REAL NOT NULL, stopLoss REAL NOT NULL, takeProfit1 REAL NOT NULL, takeProfit2 REAL NOT NULL, " +
            "riskPercent REAL NOT NULL, status TEXT NOT NULL, venue TEXT NOT NULL, updatedAtEpochMs INTEGER NOT NULL, note TEXT)",
        "CREATE TABLE IF NOT EXISTS watchlist (instrumentId TEXT NOT NULL PRIMARY KEY, position INTEGER NOT NULL, alertEnabled INTEGER NOT NULL, addedAtEpochMs INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS outbox (id TEXT NOT NULL PRIMARY KEY, idempotencyKey TEXT NOT NULL, operation TEXT NOT NULL, payloadJson TEXT NOT NULL, state TEXT NOT NULL, attempts INTEGER NOT NULL, maxAttempts INTEGER NOT NULL, createdAtEpochMs INTEGER NOT NULL, updatedAtEpochMs INTEGER NOT NULL, lastErrorCode TEXT, nextAttemptAtEpochMs INTEGER)",
        "CREATE UNIQUE INDEX IF NOT EXISTS index_outbox_idempotencyKey ON outbox(idempotencyKey)",
        "CREATE INDEX IF NOT EXISTS index_outbox_state_nextAttemptAtEpochMs ON outbox(state, nextAttemptAtEpochMs)",
        "CREATE TABLE IF NOT EXISTS local_audit (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, event TEXT NOT NULL, detail TEXT NOT NULL, source TEXT NOT NULL, createdAtEpochMs INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS cache_meta (cacheKey TEXT NOT NULL PRIMARY KEY, etag TEXT, updatedAtEpochMs INTEGER NOT NULL, dataClass TEXT NOT NULL)",
    )
}
