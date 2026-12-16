package com.kukifyjeff.safepatrol.data.db

import com.kukifyjeff.safepatrol.AppDatabase
import androidx.room.withTransaction
import java.util.concurrent.TimeUnit

object InspectionRetention {
    private val retentionMillis = TimeUnit.DAYS.toMillis(180)

    suspend fun deleteExpiredRecords(db: AppDatabase, nowMillis: Long): Int {
        val cutoff = nowMillis - retentionMillis
        return db.withTransaction {
            val dao = db.inspectionDao()
            val deletedRecords = dao.deleteRecordsBefore(cutoff)
            dao.deleteEmptySessionsBefore(cutoff)
            deletedRecords
        }
    }
}
