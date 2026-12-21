package com.kukifyjeff.safepatrol.ui.admin

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import com.kukifyjeff.safepatrol.AppDatabase
import java.io.File

internal object ImportedDatabaseMigration {
    fun migrateIfNeeded(context: Context, file: File): Boolean {
        val version = SQLiteDatabase.openDatabase(
            file.path, null, SQLiteDatabase.OPEN_READONLY
        ).use { it.version }
        if (version != 1) return false

        val database = Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
        try {
            database.openHelper.writableDatabase
        } finally {
            database.close()
        }
        return true
    }
}
