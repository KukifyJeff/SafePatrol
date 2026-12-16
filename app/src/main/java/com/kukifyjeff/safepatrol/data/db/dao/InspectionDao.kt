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

data class FrequencyProgressSummary(
    val freqHours: Int,
    val total: Int,
    val completed1: Int,
    val completed2: Int,
    val completed3: Int,
    val completed4: Int,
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

    @Query("""
        WITH point_summary AS (
            SELECT p.pointId,
                CASE COALESCE((
                    SELECT MIN(c.freqHours)
                    FROM equipments AS e
                    INNER JOIN check_items AS c ON c.equipmentId = e.equipmentId
                    WHERE e.pointId = p.pointId
                ), 8)
                    WHEN 2 THEN 2
                    WHEN 4 THEN 4
                    WHEN 8 THEN 8
                    ELSE 8
                END AS freqHours,
                MAX(CASE WHEN r.slotIndex = 1 AND r.timestamp <= :nowMs THEN 1 ELSE 0 END) AS done1,
                MAX(CASE WHEN r.slotIndex = 2 AND r.timestamp <= :nowMs THEN 1 ELSE 0 END) AS done2,
                MAX(CASE WHEN r.slotIndex = 3 AND r.timestamp <= :nowMs THEN 1 ELSE 0 END) AS done3,
                MAX(CASE WHEN r.slotIndex = 4 AND r.timestamp <= :nowMs THEN 1 ELSE 0 END) AS done4,
                MIN(CASE WHEN r.timestamp > :nowMs THEN r.timestamp END) AS nextTimestamp
            FROM points AS p
            LEFT JOIN inspection_records AS r
                ON r.pointId = p.pointId AND r.timestamp >= :startMs AND r.timestamp < :endMs
            WHERE p.routeId = :routeId
            GROUP BY p.pointId
        )
        SELECT freqHours, COUNT(*) AS total,
            SUM(done1) AS completed1, SUM(done2) AS completed2,
            SUM(done3) AS completed3, SUM(done4) AS completed4,
            MIN(nextTimestamp) AS nextTimestamp
        FROM point_summary
        GROUP BY freqHours
    """)
    suspend fun getFrequencyProgressSummary(
        routeId: String, startMs: Long, endMs: Long, nowMs: Long
    ): List<FrequencyProgressSummary>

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

    @Query("DELETE FROM inspection_records WHERE timestamp < :cutoff")
    suspend fun deleteRecordsBefore(cutoff: Long): Int

    @Query(
        """
        DELETE FROM inspection_sessions
        WHERE startTime < :cutoff
          AND NOT EXISTS (
              SELECT 1 FROM inspection_records
              WHERE inspection_records.sessionId = inspection_sessions.sessionId
          )
        """
    )
    suspend fun deleteEmptySessionsBefore(cutoff: Long): Int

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