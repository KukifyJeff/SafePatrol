@file:Suppress("DEPRECATION")

package com.kukifyjeff.safepatrol.ui.main

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.BaseActivity
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.databinding.ActivityHomeBinding
import com.kukifyjeff.safepatrol.databinding.ItemRoundOverviewBinding
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import com.kukifyjeff.safepatrol.utils.SlotUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import android.os.Environment

class HomeActivity : BaseActivity() {

    private lateinit var binding: ActivityHomeBinding
    private var sessionId: Long = 0L
    private val db by lazy { AppDatabase.get(this) }
    private val pointStatusRepository by lazy { PointStatusRepository(applicationContext, db) }


    private lateinit var routeId: String
    private lateinit var routeName: String
    private lateinit var operatorId: String
    private lateinit var operatorName: String
    private lateinit var exportPassword: String
    private val debugExportToDownloads = true

    private var pointStatuses: List<PointStatusUi> = emptyList()
    private var refreshJob: Job? = null
    private var clockJob: Job? = null
    private var sessionWindowStart: Long? = null
    private var loadedWindowStart: Long? = null
    private var statusesLoaded = false
    private val roundCards = mutableMapOf<Int, ItemRoundOverviewBinding>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = androidx.core.content.ContextCompat.getColor(this, R.color.surface)

        exportPassword = com.kukifyjeff.safepatrol.config.ConfigLoader
            .getExportPassword(this, default = "G7v#pK9!sX2qLm4@")

        routeId = intent.getStringExtra("routeId") ?: ""
        routeName = intent.getStringExtra("routeName") ?: ""
        operatorId = intent.getStringExtra("operatorId") ?: ""
        operatorName = intent.getStringExtra("operatorName") ?: ""
        binding.btnScan.isEnabled = false
        lifecycleScope.launch {
            try {
                ensureSession()
                binding.btnScan.isEnabled = true
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("HomeActivity", "创建巡检会话失败", e)
                Toast.makeText(this@HomeActivity, "创建巡检会话失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        binding.cardRoundOverview.setOnClickListener {
            startActivity(Intent(this, InspectionDetailsActivity::class.java).putExtra("routeId", routeId))
            overridePendingTransition(R.anim.page_enter_from_right, R.anim.page_exit_to_left)
        }
        binding.cardRoundOverview.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            if (binding.roundCardContent.minimumHeight != view.width) {
                binding.roundCardContent.minimumHeight = view.width
            }
        }
        renderPoints(System.currentTimeMillis())
        binding.btnScan.setOnClickListener {
            lifecycleScope.launch {
                try {
                    ensureSession()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e("HomeActivity", "创建巡检会话失败", e)
                    Toast.makeText(this@HomeActivity, "创建巡检会话失败：${e.message}", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val dao = db.inspectionDao()

                val latestTs = withContext(Dispatchers.IO) {
                    dao.getLatestRecordTimestamp() ?: 0L
                }

                val now = System.currentTimeMillis()

                if (!developerMode && now < latestTs) {
                    AlertDialog.Builder(this@HomeActivity)
                        .setTitle("系统时间异常")
                        .setMessage(
                            "检测到当前设备系统时间(${hhmm(now)}) 早于最近一次点检记录时间(${
                                hhmm(
                                    latestTs
                                )
                            }).\n\n" +
                                    "若是因为修改了系统时间，可选择删除未来时间的点检记录，此操作会被记录。"
                        )
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除冲突点检记录") { _, _ ->
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) {
                                    // 删除 timestamp > now 的记录
                                    dao.deleteRecordsAfter(now)
                                    dao.deleteRecordItemsAfter(now)

                                    // 写入一条系统记录日志
                                    val systemRecordId = dao.insertRecord(
                                        com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordEntity(
                                            sessionId = sessionId,
                                            pointId = "-1",
                                            slotIndex = 1,
                                            timestamp = now
                                        )
                                    )

                                    dao.insertItem(
                                        com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordItemEntity(
                                            recordId = systemRecordId,
                                            equipmentId = "-1",
                                            itemId = "-1",
                                            slotIndex = 1,
                                            value = "用户删除了冲突记录",
                                            abnormal = false
                                        )
                                    )
                                }

                                Toast.makeText(
                                    this@HomeActivity,
                                    "已删除冲突记录，并记录日志。",
                                    Toast.LENGTH_LONG
                                ).show()

                                val it = Intent(
                                    this@HomeActivity,
                                    com.kukifyjeff.safepatrol.ui.inspection.NfcReaderActivity::class.java
                                ).putExtra("sessionId", sessionId)
                                startActivity(it)
                            }
                        }
                        .show()
                    return@launch
                }

                val it = Intent(
                    this@HomeActivity,
                    com.kukifyjeff.safepatrol.ui.inspection.NfcReaderActivity::class.java
                ).putExtra("sessionId", sessionId)
                startActivity(it)
            }
        }
        binding.btnExport.setOnClickListener {
            val progressLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(50, 50, 50, 50)
                gravity = Gravity.CENTER
                addView(ProgressBar(context).apply { isIndeterminate = true })
                val tv = TextView(context).apply {
                    text = "正在导出中，请稍后"
                    setPadding(0, 30, 0, 0)
                    textSize = 16f
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                addView(tv)
            }
            val progressDialog = AlertDialog.Builder(this)
                .setView(progressLayout)
                .setCancelable(false)
                .create()
            progressDialog.setCanceledOnTouchOutside(false)
            // 禁止窗口触摸
            window.setFlags(
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            )
            progressDialog.show()

            lifecycleScope.launch {
                try {
                    // === 导出数据库并压缩为加密 zip ===
                    // 通过 Room 打开数据库，获取真实路径（避免 getDatabasePath 找不到）
                    val roomDb = AppDatabase.get(this@HomeActivity).openHelper.writableDatabase
                    val dbPath = roomDb.path
                    val dbFile = java.io.File(dbPath)
                    if (!dbFile.exists()) throw RuntimeException("数据库文件不存在: $dbPath")

                    // 可能存在 WAL 模式文件
                    val walFile = java.io.File(dbPath + "-wal")
                    val shmFile = java.io.File(dbPath + "-shm")

                    val timeStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                        .format(java.util.Date())

                    val safeRoute = routeName.replace(Regex("[/:*?\"<>|]"), "_")

                    val outDir = if (debugExportToDownloads) {
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    } else {
                        getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
                    } ?: throw RuntimeException("无法获取导出目录")

                    // 确保 WAL 内容写回主库，避免导出空库
                    // 正确执行 wal_checkpoint（该 PRAGMA 会返回结果，不能用 execSQL）
                    roomDb.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
                        // 可选：打印返回值用于调试
                        if (cursor.moveToFirst()) {
                            Log.d("FuckExport", "wal_checkpoint result = ${cursor.getInt(0)}, ${cursor.getInt(1)}, ${cursor.getInt(2)}")
                        }
                    }

                    val exportedDb = java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db")
                    dbFile.inputStream().use { input ->
                        exportedDb.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    // 如果存在 WAL/SHM，也一并拷贝（便于完整恢复）
                    if (walFile.exists()) {
                        java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db-wal").also { out ->
                            walFile.inputStream().use { input -> out.outputStream().use { input.copyTo(it) } }
                        }
                    }
                    if (shmFile.exists()) {
                        java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db-shm").also { out ->
                            shmFile.inputStream().use { input -> out.outputStream().use { input.copyTo(it) } }
                        }
                    }

                    // 使用 zip4j 进行带密码压缩
                    val zipFile = java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.zip")
                    val zip = net.lingala.zip4j.ZipFile(zipFile, exportPassword.toCharArray())
                    val params = net.lingala.zip4j.model.ZipParameters().apply {
                        isEncryptFiles = true
                        encryptionMethod = net.lingala.zip4j.model.enums.EncryptionMethod.AES
                    }
                    zip.addFile(exportedDb, params)
                    val outWal = java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db-wal")
                    val outShm = java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db-shm")
                    if (outWal.exists()) zip.addFile(outWal, params)
                    if (outShm.exists()) zip.addFile(outShm, params)

                    // 删除明文 db，只保留 zip
                    exportedDb.delete()
                    java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db-wal").delete()
                    java.io.File(outDir, "safepatrol_${safeRoute}_$timeStr.db-shm").delete()

                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@HomeActivity,
                        "${applicationContext.packageName}.fileprovider",
                        zipFile
                    )

                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }

                    // 关闭加载对话框并恢复窗口交互
                    progressDialog.dismiss()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

                    startActivity(Intent.createChooser(share, "分享数据库备份(zip)"))
                } catch (t: Throwable) {
                    Log.e("FuckExport", "导出失败", t)

                    // 关闭加载对话框并恢复窗口交互
                    try {
                        progressDialog.dismiss()
                    } catch (_: Throwable) {
                    }
                    window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

                    val msg = t.message ?: t.javaClass.simpleName
                    Toast.makeText(this@HomeActivity, "导出失败：$msg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requestRefresh()
        clockJob = lifecycleScope.launch {
            var lastMinute = Long.MIN_VALUE
            while (true) {
                val now = System.currentTimeMillis()
                updateTime(now)
                val minute = now / 60_000
                if (lastMinute != Long.MIN_VALUE && minute != lastMinute) requestRefresh()
                lastMinute = minute
                delay(1_000)
            }
        }
    }

    override fun onPause() {
        clockJob?.cancel()
        refreshJob?.cancel()
        super.onPause()
    }

    private suspend fun ensureSession() {
        val now = java.time.ZonedDateTime.now()
        val windowStart = ShiftUtils.currentShiftWindowMillis(now).startMs
        if (sessionId != 0L && sessionWindowStart == windowStart &&
            db.inspectionDao().getSessionById(sessionId) != null
        ) return
        val shift = ShiftUtils.resolveCurrentShift(now.toLocalTime())
        sessionId = db.inspectionDao().insertSession(
            com.kukifyjeff.safepatrol.data.db.entities.InspectionSessionEntity(
                routeId = routeId,
                routeName = routeName,
                operatorId = operatorId,
                shiftId = shift.id
            )
        )
        sessionWindowStart = windowStart
    }

    private fun updateTime(now: Long) {
        val zoned = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val shift = ShiftUtils.resolveCurrentShift(zoned.toLocalTime())
        binding.tvHeader.text = getString(
            R.string.homepage_header, routeName, operatorName,
            zoned.toLocalDate().toString(), ShiftUtils.currentShiftValue(zoned),
            shift.name, shift.rangeText
        )
        binding.tvCurrentTime.text = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            .format(java.util.Date(now))
        updateRoundCards(now)
    }

    private fun setRoundFrequencies(frequencies: List<Int>) {
        binding.roundsContainer.removeAllViews()
        roundCards.clear()
        val spacing = (8 * resources.displayMetrics.density + 0.5f).toInt()
        frequencies.forEachIndexed { index, frequency ->
            val card = ItemRoundOverviewBinding.inflate(layoutInflater, binding.roundsContainer, false)
            card.tvFrequency.text = getString(R.string.round_frequency_format, frequency)
            val params = card.root.layoutParams as LinearLayout.LayoutParams
            if (index > 0) params.marginStart = spacing
            binding.roundsContainer.addView(card.root)
            roundCards[frequency] = card
        }
        binding.tvRoundsEmpty.visibility = if (frequencies.isEmpty()) View.VISIBLE else View.GONE
        binding.tvRoundsEmpty.setText(
            if (statusesLoaded) R.string.no_round_frequencies else R.string.loading_rounds
        )
        updateRoundCards(System.currentTimeMillis())
    }

    private fun updateRoundCards(now: Long) {
        roundCards.forEach { (frequency, card) ->
            val total = 8 / frequency
            val current = SlotUtils.getSlotIndex(frequency, now)
            card.tvRound.text = getString(R.string.round_number_format, current, total)
            card.roundIndicator.max = total
            card.roundIndicator.progress = current
        }
    }

    private fun requestRefresh() {
        refreshJob?.cancel()
        val windowStart = ShiftUtils.currentShiftWindowMillis().startMs
        if (loadedWindowStart != windowStart) {
            pointStatuses = emptyList()
            statusesLoaded = false
            setRoundFrequencies(emptyList())
            renderPoints(System.currentTimeMillis())
        }
        refreshJob = lifecycleScope.launch {
            try {
                refreshPointStatuses()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("HomeActivity", "加载巡检状态失败", e)
                Toast.makeText(this@HomeActivity, "加载巡检状态失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderPoints(now: Long) {
        val progress = currentRoundProgress(pointStatuses) { SlotUtils.getSlotIndex(it, now) }
        binding.tvProgress.text = if (statusesLoaded) {
            getString(R.string.round_progress_format, progress.completed, progress.total, progress.percentage)
        } else {
            getString(R.string.loading_inspection_status)
        }
        binding.progressRound.progress = progress.percentage
    }

    private suspend fun refreshPointStatuses() {
        val snapshot = pointStatusRepository.load(routeId)
        if (ShiftUtils.currentShiftWindowMillis().startMs != snapshot.windowStart) {
            requestRefresh()
            return
        }
        pointStatuses = snapshot.points
        loadedWindowStart = snapshot.windowStart
        statusesLoaded = true
        if (roundCards.keys.toList() != snapshot.frequencies) setRoundFrequencies(snapshot.frequencies)
        else binding.tvRoundsEmpty.setText(R.string.no_round_frequencies)
        renderPoints(System.currentTimeMillis())
    }

    // 将时间戳格式化为 HH:mm
    private fun hhmm(ts: Long): String = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
        .format(java.util.Date(ts))

}
