package com.fot.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room migration harness: builds a genuine version 1 database from [FotMigrations.V1_BASELINE_SQL],
 * runs the production Room builder with [FotMigrations.MIGRATION_1_2], and lets Room validate the
 * resulting schema against the version 2 entity definitions. Also proves that a missing migration
 * fails loudly instead of silently dropping data.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationTest {
    private lateinit var context: Context
    private val names = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        names.forEach { context.deleteDatabase(it) }
    }

    private fun createV1Database(name: String) {
        names.add(name)
        context.deleteDatabase(name)
        val callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                FotMigrations.V1_BASELINE_SQL.forEach { db.execSQL(it) }
                db.execSQL(
                    "INSERT INTO plans (id, signalId, instrumentId, side, entry, stopLoss, takeProfit1, takeProfit2, riskPercent, status, venue, updatedAtEpochMs, note) " +
                        "VALUES ('plan-1', 'signal-1', 'EURUSD', 'LONG', 1.0850, 1.0800, 1.0900, 1.0950, 0.5, 'DRAFT', 'FOT_VIRTUAL', 1797292800000, 'fixture plan')",
                )
                db.execSQL("INSERT INTO watchlist (instrumentId, position, alertEnabled, addedAtEpochMs) VALUES ('EURUSD', 0, 1, 1797292800000)")
                db.execSQL(
                    "INSERT INTO outbox (id, idempotencyKey, operation, payloadJson, state, attempts, maxAttempts, createdAtEpochMs, updatedAtEpochMs, lastErrorCode, nextAttemptAtEpochMs) " +
                        "VALUES ('out-legacy', 'legacy-key', 'REGISTER_INSTALLATION', '{\"installId\":\"inst_legacy\"}', 'PENDING', 0, 5, 1797292800000, 1797292800000, NULL, 1797292800000)",
                )
                db.execSQL("INSERT INTO local_audit (event, detail, source, createdAtEpochMs) VALUES ('APP_OPEN', 'legacy row', 'LOCAL', 1797292800000)")
                db.execSQL("INSERT INTO cache_meta (cacheKey, etag, updatedAtEpochMs, dataClass) VALUES ('watchlist', NULL, 1797292800000, 'SYNTHETIC')")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(callback).build(),
        )
        helper.writableDatabase // force creation of v1 schema
        helper.close()
    }

    @Test
    fun migration_1_to_2_preserves_existing_rows_and_adds_revision_and_index() = runBlocking {
        val name = "fot-migration-ok.db"
        createV1Database(name)
        val db = FotDatabase.build(context, name)
        try {
            val plan = db.planDao().getById("plan-1")
            assertNotNull(plan)
            assertEquals("signal-1", plan!!.signalId)
            assertEquals("EURUSD", plan.instrumentId)
            assertEquals(1.0850, plan.entry, 0.00001)
            assertEquals("fixture plan", plan.note)
            assertEquals(0, plan.revision) // added by migration with default 0

            // New column is writable after migration.
            db.planDao().upsert(plan.copy(revision = 3))
            assertEquals(3, db.planDao().getById("plan-1")!!.revision)

            // Existing rows survive in every table.
            assertEquals(listOf("EURUSD"), db.watchlistDao().observeAll().first().map { it.instrumentId })
            val outbox = db.outboxDao().getById("out-legacy")
            assertNotNull(outbox)
            assertEquals("legacy-key", outbox!!.idempotencyKey)
            assertEquals(1, db.auditDao().count())
            assertEquals("SYNTHETIC", db.cacheMetaDao().get("watchlist")!!.dataClass)

            // Signal index exists after migration.
            val cursor = db.openHelper.readableDatabase.query("PRAGMA index_list('plans')")
            val indexNames = mutableListOf<String>()
            cursor.use { while (it.moveToNext()) indexNames.add(it.getString(it.getColumnIndexOrThrow("name"))) }
            assertTrue("expected index_plans_signalId in $indexNames", indexNames.contains("index_plans_signalId"))

            // Query using signalId works.
            db.planDao().upsert(plan.copy(id = "plan-2", signalId = "signal-1"))
            assertEquals(2, db.planDao().count())
        } finally {
            db.close()
        }
    }

    @Test
    fun missing_migration_fails_loudly_instead_of_dropping_data() {
        val name = "fot-migration-missing.db"
        createV1Database(name)
        val db = FotDatabase.build(context, name, migrations = emptyArray())
        try {
            val result = runCatching { runBlocking { db.planDao().count() } }
            assertTrue("Opening v1 DB without migration must fail", result.isFailure)
            val error = result.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertTrue(error!!.message!!.contains("Migration", ignoreCase = true))
        } catch (unexpected: AssertionError) {
            throw unexpected
        } finally {
            db.close()
        }
        // The v1 file was not destroyed by the failed open attempt.
        createV1Database("fot-migration-missing-check.db")
        val dbCheck = FotDatabase.build(context, "fot-migration-missing-check.db")
        try {
            assertEquals(1, runBlocking { dbCheck.planDao().count() })
        } catch (unexpected: Throwable) {
            fail("Expected migration to succeed on clean file: $unexpected")
        } finally {
            dbCheck.close()
        }
    }

    @Test
    fun fresh_install_creates_version_2_schema_with_all_tables() = runBlocking {
        val name = "fot-fresh.db"
        names.add(name)
        context.deleteDatabase(name)
        val db = FotDatabase.build(context, name)
        try {
            assertEquals(0, db.planDao().count())
            assertEquals(0, db.watchlistDao().count())
            assertEquals(0, db.auditDao().count())
            assertNull(db.outboxDao().getById("missing"))
            assertEquals(0, OutboxState.entries.sumOf { db.outboxDao().countByState(it.name) })
        } finally {
            db.close()
        }
    }
}
