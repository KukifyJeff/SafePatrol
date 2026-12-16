package com.kukifyjeff.safepatrol.data.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.data.db.entities.EmployeeEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionSessionEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EmployeeManagementTest {
    @Test
    fun managesOrdinaryEmployeesWithoutChangingAdminsOrHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.employeeDao()
            val admin = EmployeeEntity("Admin", "管理员", true)
            dao.seedIfEmpty(listOf(admin))
            assertFalse(dao.addOrdinaryEmployee("admin", "重复工号"))
            assertTrue(dao.addOrdinaryEmployee("123", "原姓名"))
            assertFalse(dao.addOrdinaryEmployee("123", "重复工号"))
            assertEquals(1, dao.updateOrdinaryName("123", "新姓名"))
            assertEquals("新姓名", dao.getById("123")?.employeeName)
            assertEquals(0, dao.updateOrdinaryName("Admin", "不能修改"))
            assertEquals(0, dao.deleteOrdinaryEmployee("Admin"))
            assertEquals(admin, dao.getById("Admin"))

            val sessionId = db.inspectionDao().insertSession(
                InspectionSessionEntity(routeId = "r", routeName = "路线", operatorId = "123", shiftId = "s")
            )
            assertEquals(1, dao.deleteOrdinaryEmployee("123"))
            assertNull(dao.getById("123"))
            assertNotNull(db.inspectionDao().getSessionById(sessionId))

            dao.seedIfEmpty(listOf(admin, EmployeeEntity("123", "原姓名")))
            assertEquals(listOf(admin), dao.getAll())
        } finally {
            db.close()
        }
    }
}
