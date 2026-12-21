package com.kukifyjeff.safepatrol.ui.admin

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DBUpdateActivity : AppCompatActivity() {

    private var selectedUri: Uri? = null
    private var tempDbFile: File? = null
    private var lastBackupFile: File? = null

    private lateinit var tvFilePath: TextView
    private lateinit var svStatus: ScrollView
    private lateinit var tvStatus: TextView

    private val PICK_DB_FILE = 1001
    private val DB_NAME = "safe_patrol.db"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_db_update)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.dbUpdateRoot)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        findViewById<MaterialToolbar>(R.id.dbUpdateToolbar).setNavigationOnClickListener { finish() }

        tvFilePath = findViewById(R.id.tvFilePath)
        svStatus = findViewById(R.id.svStatus)
        tvStatus = findViewById(R.id.tvStatus)

        val btnSelectDb = findViewById<Button>(R.id.btnSelectDb)
        val btnValidate = findViewById<Button>(R.id.btnValidate)
        val btnImport = findViewById<Button>(R.id.btnImport)

        btnSelectDb.setOnClickListener {
            pickDatabaseFile()
        }

        btnValidate.setOnClickListener {
            val file = tempDbFile
            if (file == null) {
                toast("请先选择数据库文件")
                return@setOnClickListener
            }
            btnValidate.isEnabled = false
            btnImport.isEnabled = false
            btnSelectDb.isEnabled = false
            lifecycleScope.launch {
                try {
                    val ok = withContext(Dispatchers.IO) { validateDatabase(file) }
                    appendStatus(if (ok) "✅ 校验通过" else "❌ 校验失败")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    appendStatus("❌ 校验失败：${e.message}")
                } finally {
                    btnValidate.isEnabled = true
                    btnImport.isEnabled = true
                    btnSelectDb.isEnabled = true
                }
            }
        }

        btnImport.setOnClickListener {
            val file = tempDbFile
            if (file == null) {
                toast("请先选择数据库文件")
                return@setOnClickListener
            }

            btnImport.isEnabled = false
            btnValidate.isEnabled = false
            btnSelectDb.isEnabled = false
            lifecycleScope.launch {
                try {
                    val valid = withContext(Dispatchers.IO) { validateDatabase(file) }
                    if (!valid) {
                        appendStatus("❌ 导入失败：数据库校验未通过")
                        return@launch
                    }
                    withContext(Dispatchers.IO) {
                        appendStatus("🔄 正在关闭数据库连接...")
                        AppDatabase.destroyInstance()
                        appendStatus("💾 创建备份...")
                        createBackup()
                        appendStatus("📦 替换数据库文件...")
                        replaceDatabaseSafe(file)
                    }
                    appendStatus("♻️ 正在重启应用以应用新数据库...")
                    toast("导入成功，正在重启应用")
                    restartApp()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    appendStatus("❌ 替换失败: ${e.message}")
                    val restored = withContext(Dispatchers.IO) { rollbackDatabase() }
                    if (restored) toast("已回滚数据库")
                } finally {
                    btnImport.isEnabled = true
                    btnValidate.isEnabled = true
                    btnSelectDb.isEnabled = true
                }
            }
        }
    }

    private fun pickDatabaseFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, PICK_DB_FILE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == PICK_DB_FILE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            selectedUri = uri
            tempDbFile = null
            val btnSelectDb = findViewById<Button>(R.id.btnSelectDb)
            val btnValidate = findViewById<Button>(R.id.btnValidate)
            val btnImport = findViewById<Button>(R.id.btnImport)
            btnSelectDb.isEnabled = false
            btnValidate.isEnabled = false
            btnImport.isEnabled = false
            lifecycleScope.launch {
                try {
                    val (name, tempFile) = withContext(Dispatchers.IO) {
                        val fileName = getFileName(uri)
                        val target = File(cacheDir, "import.db")
                        val input = contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("无法读取所选文件")
                        input.use { source ->
                            FileOutputStream(target).use { output -> source.copyTo(output) }
                        }
                        fileName to target
                    }
                    tvFilePath.text = name ?: "已选择文件"
                    tempDbFile = tempFile
                    appendStatus("📦 文件已加载")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    tempDbFile = null
                    appendStatus("❌ 文件加载失败：${e.message}")
                } finally {
                    btnSelectDb.isEnabled = true
                    btnValidate.isEnabled = true
                    btnImport.isEnabled = true
                }
            }
        }
    }

    private fun getFileName(uri: Uri): String? {
        val cursor = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (it.moveToFirst() && nameIndex >= 0) {
                return it.getString(nameIndex)
            }
        }
        return null
    }

    private fun appendStatus(msg: String) {
        runOnUiThread {
            tvStatus.append("\n$msg")

            svStatus.post {
                svStatus.fullScroll(ScrollView.FOCUS_DOWN)
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun getSchema(db: android.database.sqlite.SQLiteDatabase): Map<String, List<String>> {
        val tables = mutableListOf<String>()

        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%' AND name NOT LIKE 'sqlite_%'",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tables.add(cursor.getString(0))
            }
        }

        val result = mutableMapOf<String, List<String>>()

        for (table in tables) {
            val cols = mutableListOf<String>()

            db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                while (cursor.moveToNext()) {
                    cols.add(cursor.getString(1))
                }
            }

            result[table] = cols
        }

        return result
    }

    // =========================
    // 🔥 Stage 4: Backup System
    // =========================

    private fun createBackup() {
        val dbFile = getDatabasePath(DB_NAME)
        if (!dbFile.exists()) {
            appendStatus("⚠️ 无旧数据库，跳过备份")
            return
        }

        val time = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val backup = File(dbFile.parentFile, "backup_${time}.db")

        dbFile.copyTo(backup, overwrite = true)
        lastBackupFile = backup

        appendStatus("💾 已备份数据库: ${backup.name}")
    }

    private fun rollbackDatabase(): Boolean {
        val backup = lastBackupFile
        if (backup == null || !backup.exists()) {
            appendStatus("❌ 无可用备份，无法回滚")
            return false
        }

        val dbFile = getDatabasePath(DB_NAME)
        backup.copyTo(dbFile, overwrite = true)

        appendStatus("🔄 已回滚到备份: ${backup.name}")
        return true
    }

    // =========================
    // 🔥 Safe Replace (Stage 4)
    // =========================

    private fun replaceDatabaseSafe(newDb: File) {
        val dbFile = getDatabasePath(DB_NAME)

        val parent = dbFile.parentFile
        if (parent?.exists() == false) parent.mkdirs()

        val tempTarget = File(parent, "temp_$DB_NAME")

        // 先写入临时文件
        newDb.copyTo(tempTarget, overwrite = true)

        // 删除旧库
        if (dbFile.exists()) {
            dbFile.delete()
        }

        // 原子替换
        val renamed = tempTarget.renameTo(dbFile)
        if (!renamed) {
            throw RuntimeException("数据库替换失败（rename失败）")
        }
    }

    // =========================
    // Validation (unchanged core logic)
    // =========================

    private fun validateDatabase(file: File): Boolean {
        return try {
            if (!file.isFile) {
                appendStatus("❌ 所选文件不存在或不是普通文件")
                return false
            }
            if (ImportedDatabaseMigration.migrateIfNeeded(applicationContext, file)) {
                appendStatus("✅ 导入数据库已从版本 1 升级到版本 2")
            }
            val importedDb = android.database.sqlite.SQLiteDatabase.openDatabase(
                file.path,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )
            importedDb.use { db ->
                appendStatus("📊 === SCHEMA DIFF START ===")
                val importSchema = getSchema(db)
                val appDbFile = getDatabasePath(DB_NAME)
                if (!appDbFile.isFile) {
                    appendStatus("❌ 当前应用数据库不可用，无法比较结构")
                    return false
                }
                val appDb = android.database.sqlite.SQLiteDatabase.openDatabase(
                    appDbFile.path,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY
                )
                val (appSchema, appVersion) = appDb.use { currentDb ->
                    getSchema(currentDb) to currentDb.version
                }
                var compatible = true
                for (table in (importSchema.keys + appSchema.keys).toSortedSet()) {
                    val importedColumns = importSchema[table]
                    val expectedColumns = appSchema[table]
                    if (importedColumns == null || expectedColumns == null) {
                        appendStatus("❌ 数据表不匹配：$table")
                        compatible = false
                        continue
                    }
                    val missing = expectedColumns - importedColumns.toSet()
                    val extra = importedColumns - expectedColumns.toSet()
                    if (missing.isNotEmpty() || extra.isNotEmpty()) {
                        appendStatus("❌ $table 表字段不匹配")
                        if (missing.isNotEmpty()) appendStatus("   - 缺少字段: ${missing.joinToString()}")
                        if (extra.isNotEmpty()) appendStatus("   - 多余字段: ${extra.joinToString()}")
                        compatible = false
                    }
                }
                appendStatus("📊 === SCHEMA DIFF END ===")
                if (!compatible) return false
                if (db.version != appVersion) {
                    appendStatus("❌ 数据库版本与当前应用不匹配")
                    return false
                }
                val integrityOk = db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0) == "ok"
                }
                if (!integrityOk) {
                    appendStatus("❌ 数据库完整性检查失败")
                    return false
                }
                val foreignKeyViolation = db.rawQuery("PRAGMA foreign_key_check", null).use { it.moveToFirst() }
                if (foreignKeyViolation) {
                    appendStatus("❌ 数据库存在外键关联错误")
                    return false
                }
                val invalidFrequencies = db.rawQuery(
                    "SELECT COUNT(*) FROM check_items WHERE freqHours NOT IN (2, 4, 8)", null
                ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) > 0 }
                if (invalidFrequencies) {
                    appendStatus("❌ 检查项频次只允许 2、4 或 8 小时")
                    return false
                }
                val checks = listOf(
                    "SELECT COUNT(*) FROM points p LEFT JOIN routes r ON p.routeId = r.routeId WHERE r.routeId IS NULL",
                    "SELECT COUNT(*) FROM equipments e LEFT JOIN points p ON e.pointId = p.pointId WHERE p.pointId IS NULL",
                    "SELECT COUNT(*) FROM check_items c LEFT JOIN equipments e ON c.equipmentId = e.equipmentId WHERE e.equipmentId IS NULL"
                )
                for (sql in checks) {
                    val invalidReferences = db.rawQuery(sql, null).use {
                        it.moveToFirst() && it.getInt(0) > 0
                    }
                    if (invalidReferences) {
                        appendStatus("❌ 数据库包含无效的路线、点位或设备关联")
                        return false
                    }
                }
                true
            }
        } catch (e: Exception) {
            appendStatus("❌ validateDatabase exception: ${e.message}")
            android.util.Log.e("DBUpdateActivity", "数据库校验失败", e)
            false
        }
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        intent?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        finish()
        exitProcess(0)
    }
}