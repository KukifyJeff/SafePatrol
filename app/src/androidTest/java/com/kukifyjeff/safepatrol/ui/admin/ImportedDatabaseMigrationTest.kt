package com.kukifyjeff.safepatrol.ui.admin

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kukifyjeff.safepatrol.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ImportedDatabaseMigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "import-migration-test.db"
    private val file: File get() = context.getDatabasePath(name)

    @Before
    fun createDatabase() {
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
        try {
            database.openHelper.writableDatabase.execSQL(
                "INSERT INTO routes (routeId, routeName, description) VALUES ('route-1', 'test route', NULL)"
            )
        } finally {
            database.close()
        }
    }

    @After
    fun cleanup() {
        context.deleteDatabase(name)
    }

    private fun makeVersionOne(breakSchema: Boolean = false) {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP INDEX index_inspection_records_pointId_timestamp")
            it.execSQL("UPDATE room_master_table SET identity_hash = 'f132a2ab5f77f7b78f95c57befe6b15e' WHERE id = 42")
            if (breakSchema) it.execSQL("DROP TABLE employees")
            it.version = 1
        }
    }

    @Test
    fun upgradesVersionOneAndPreservesData() {
        makeVersionOne()

        assertTrue(ImportedDatabaseMigration.migrateIfNeeded(context, file))
        assertFalse(ImportedDatabaseMigration.migrateIfNeeded(context, file))
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(2, db.version)
            db.rawQuery("SELECT routeName FROM routes WHERE routeId = 'route-1'", null).use {
                assertTrue(it.moveToFirst())
                assertEquals("test route", it.getString(0))
            }
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='index' AND name='index_inspection_records_pointId_timestamp'",
                null
            ).use { assertTrue(it.moveToFirst()) }
            db.rawQuery("SELECT identity_hash FROM room_master_table WHERE id=42", null).use {
                assertTrue(it.moveToFirst())
                assertNotEquals("f132a2ab5f77f7b78f95c57befe6b15e", it.getString(0))
            }
        }

        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath).build()
        try {
            assertTrue(migrated.openHelper.readableDatabase.isOpen)
        } finally {
            migrated.close()
        }
    }

    @Test
    fun rejectsInvalidVersionOneWithoutCommittingMigration() {
        makeVersionOne(breakSchema = true)

        assertThrows(IllegalStateException::class.java) {
            ImportedDatabaseMigration.migrateIfNeeded(context, file)
        }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(1, db.version)
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='index' AND name='index_inspection_records_pointId_timestamp'",
                null
            ).use { assertFalse(it.moveToFirst()) }
            db.rawQuery("SELECT count(*) FROM routes WHERE routeId='route-1'", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        }
    }

    @Test
    fun leavesOtherVersionsUnchanged() {
        assertFalse(ImportedDatabaseMigration.migrateIfNeeded(context, file))
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 3 }
        assertFalse(ImportedDatabaseMigration.migrateIfNeeded(context, file))
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use {
            assertEquals(3, it.version)
        }
    }

    @Test
    fun upgradesProvidedVersionOneDatabase() {
        val fixturePath = InstrumentationRegistry.getArguments().getString("migrationFixture")
        assumeTrue(fixturePath != null)
        File(requireNotNull(fixturePath)).copyTo(file, overwrite = true)

        fun counts(): List<Int> = SQLiteDatabase.openDatabase(
            file.path, null, SQLiteDatabase.OPEN_READONLY
        ).use { db ->
            listOf("routes", "points", "equipments", "check_items", "inspection_records").map { table ->
                db.rawQuery("SELECT count(*) FROM $table", null).use {
                    assertTrue(it.moveToFirst())
                    it.getInt(0)
                }
            }
        }

        val before = counts()
        AppDatabase.get(context).openHelper.writableDatabase
        ActivityScenario.launch(DBUpdateActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val validate = DBUpdateActivity::class.java.getDeclaredMethod("validateDatabase", File::class.java)
                validate.isAccessible = true
                assertTrue(validate.invoke(activity, file) as Boolean)
            }
        }
        assertEquals(before, counts())
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath).build()
        try {
            assertEquals(2, migrated.openHelper.readableDatabase.version)
        } finally {
            migrated.close()
        }
    }
}
