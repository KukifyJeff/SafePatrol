package com.kukifyjeff.safepatrol.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordItemEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionSessionEntity

data class PointSlotTimestamps(
    val pointId: String,
    val slotIndex: Int,
    val latestTimestamp: Long?,
    val nextTimestamp: Long?
)

@Dao
interface InspectionDao {
    // Session
    @Insert
    suspend fun insertSession(session: InspectionSessionEntity): Long

    @Query("SELECT * FROM inspection_sessions ORDER BY startTime DESC LIMIT 1")
    suspend fun getLatestSession(): InspectionSessionEntity?

    // Record
    @Insert
    suspend fun insertRecord(record: InspectionRecordEntity): Long

    @Query("SELECT * FROM inspection_records WHERE sessionId = :sessionId AND pointId = :pointId")
    suspend fun getRecordsForPoint(sessionId: Long, pointId: String): List<InspectionRecordEntity>

    @Query(
        """
    SELECT iri.* FROM inspection_record_items AS iri
    INNER JOIN inspection_records AS ir
        ON iri.recordId = ir.recordId
    WHERE iri.itemId = :checkItemId
      AND ir.timestamp BETWEEN :startMs AND :endMs
    ORDER BY ir.timestamp DESC
    LIMIT 1
"""
    )
    suspend fun getLatestRecordForCheckItemInWindow(
        checkItemId: String,
        startMs: Long,
        endMs: Long
    ): InspectionRecordItemEntity?


    @Query("SELECT * FROM inspection_sessions WHERE sessionId = :id LIMIT 1")
    suspend fun getSessionById(id: Long): InspectionSessionEntity?

    // Record items
    @Insert
    suspend fun insertItems(items: List<InspectionRecordItemEntity>)

    @Insert
    suspend fun insertItem(item: InspectionRecordItemEntity)


    @Query(
        """
        SELECT * FROM inspection_record_items
        WHERE itemId = :itemId
          AND value NOT IN ('维修', '备用', '用户删除了冲突记录')
        ORDER BY id DESC
        LIMIT 1
    """
    )
    suspend fun getLastRecordItemForItem(itemId: String): InspectionRecordItemEntity?


    // 1) 某点位在班次时间窗内，某槽位是否已点检（用于去重 & 首页打勾）
    @Query(
        """
    SELECT EXISTS(
      SELECT 1 FROM inspection_records
      WHERE pointId = :equipId
        AND slotIndex = :slotIndex
        AND timestamp BETWEEN :startMs AND :endMs
      LIMIT 1
    )
"""
    )
    suspend fun hasRecordForPointSlotInWindow(
        equipId: String,
        slotIndex: Int,
        startMs: Long,
        endMs: Long
    ): Boolean

    // 2) 班次时间窗内的所有记录（用于导出汇总，不看 session/operator）
    @Query(
        """
    SELECT * FROM inspection_records
    WHERE timestamp BETWEEN :startMs AND :endMs
"""
    )
    suspend fun getRecordsInWindow(
        startMs: Long,
        endMs: Long
    ): List<InspectionRecordEntity>

    @Query("""
        SELECT r.pointId, r.slotIndex,
            MAX(CASE WHEN r.timestamp <= :nowMs THEN r.timestamp END) AS latestTimestamp,
            MIN(CASE WHEN r.timestamp > :nowMs THEN r.timestamp END) AS nextTimestamp
        FROM points AS p
        INNER JOIN inspection_records AS r ON r.pointId = p.pointId
        WHERE p.routeId = :routeId AND r.timestamp >= :startMs AND r.timestamp < :endMs
        GROUP BY r.pointId, r.slotIndex
    """)
    suspend fun getPointSlotTimestamps(
        routeId: String, startMs: Long, endMs: Long, nowMs: Long
    ): List<PointSlotTimestamps>

    // 3) 为导出批量取 item（避免 N 次查询）
    @Query(
        """
    SELECT * FROM inspection_record_items
    WHERE recordId IN (:recordIds)
"""
    )
    suspend fun getItemsForRecordIds(recordIds: List<Long>): List<InspectionRecordItemEntity>

    @Query(
        """
        SELECT ir.* 
        FROM inspection_records AS ir
        INNER JOIN inspection_record_items AS iri
            ON ir.recordId = iri.recordId
        WHERE iri.itemId = :checkItemId
          AND ir.timestamp BETWEEN :startMs AND :endMs
        ORDER BY ir.timestamp ASC
        """
    )
    suspend fun getInspectionRecordsForCheckItemInWindow(
        checkItemId: String,
        startMs: Long,
        endMs: Long
    ): List<InspectionRecordEntity>

    @Query(
        "SELECT * FROM inspection_records WHERE pointId = :pointId AND slotIndex = :slotIndex AND timestamp BETWEEN :startMs AND :endMs"
    )
    suspend fun getRecordsForPointSlotInWindow(
        pointId: String,
        slotIndex: Int,
        startMs: Long,
        endMs: Long
    ): List<InspectionRecordEntity>

    /** 批量获取会话（用于导出时按记录还原当时操作员/班次） */
    @Query("SELECT * FROM inspection_sessions WHERE sessionId IN (:ids)")
    suspend fun getSessionsByIds(ids: List<Long>): List<InspectionSessionEntity>

    @Query("DELETE FROM inspection_record_items")
    suspend fun deleteAllRecordItems()

    @Query("DELETE FROM inspection_records")
    suspend fun deleteAllRecords()

    @Query("DELETE FROM inspection_sessions")
    suspend fun deleteAllSessions()

    @Query("SELECT MAX(timestamp) FROM inspection_records")
    suspend fun getLatestRecordTimestamp(): Long?

    @Query("DELETE FROM inspection_records WHERE timestamp > :now")
    suspend fun deleteRecordsAfter(now: Long)

    @Query(
        """
    DELETE FROM inspection_record_items 
    WHERE recordId IN (
        SELECT recordId FROM inspection_records WHERE timestamp > :now
    )
"""
    )
    suspend fun deleteRecordItemsAfter(now: Long)

    @Update
    suspend fun updateRecordItem(item: InspectionRecordItemEntity)
}