package com.kukifyjeff.safepatrol.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.kukifyjeff.safepatrol.data.db.entities.EmployeeEntity


@Dao
interface EmployeeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(employees: List<EmployeeEntity>)

    @Query("SELECT * FROM employees")
    suspend fun getAll(): List<EmployeeEntity>

    @Query("SELECT * FROM employees WHERE employeeId = :id LIMIT 1")
    suspend fun getById(id: String): EmployeeEntity?

    @Query("DELETE FROM employees")
    suspend fun clear()

    @Transaction
    suspend fun seedIfEmpty(employees: List<EmployeeEntity>) {
        if (getAll().isEmpty()) upsertAll(employees)
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(employee: EmployeeEntity)

    @Transaction
    suspend fun addOrdinaryEmployee(employeeId: String, employeeName: String): Boolean {
        if (getAll().any { it.employeeId.equals(employeeId, ignoreCase = true) }) return false
        insert(EmployeeEntity(employeeId, employeeName, false))
        return true
    }

    @Query("UPDATE employees SET employeeName = :name WHERE employeeId = :id AND isAdmin = 0")
    suspend fun updateOrdinaryName(id: String, name: String): Int

    @Query("DELETE FROM employees WHERE employeeId = :id AND isAdmin = 0")
    suspend fun deleteOrdinaryEmployee(id: String): Int
}