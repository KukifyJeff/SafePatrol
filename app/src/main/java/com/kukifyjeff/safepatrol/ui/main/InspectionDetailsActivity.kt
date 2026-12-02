@file:Suppress("DEPRECATION")

package com.kukifyjeff.safepatrol.ui.main

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.room.withTransaction
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.BaseActivity
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.databinding.ActivityInspectionDetailsBinding
import com.kukifyjeff.safepatrol.ui.review.PointRecordActivity
import com.kukifyjeff.safepatrol.utils.ShiftUtils
import com.kukifyjeff.safepatrol.utils.SlotUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class InspectionDetailsActivity : BaseActivity() {
    private lateinit var binding: ActivityInspectionDetailsBinding
    private val db by lazy { AppDatabase.get(this) }
    private val repository by lazy { PointStatusRepository(applicationContext, db) }
    private lateinit var routeId: String
    private lateinit var adapter: PointStatusAdapter
    private var points: List<PointStatusUi> = emptyList()
    private var filter = PointFilter.ALL
    private var loadedWindowStart: Long? = null
    private var loaded = false
    private var refreshJob: Job? = null
    private var clockJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInspectionDetailsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = ContextCompat.getColor(this, R.color.surface)
        routeId = intent.getStringExtra("routeId") ?: ""
        filter = PointFilter.entries.getOrElse(savedInstanceState?.getInt("filter") ?: 0) { PointFilter.ALL }
        adapter = PointStatusAdapter(emptyList(), onClickPoint = {}, onViewRecordsClick = { point ->
            val shift = ShiftUtils.resolveCurrentShift()
            startActivity(Intent(this, PointRecordActivity::class.java).apply {
                putExtra("pointId", point.equipmentId)
                putExtra("pointName", point.name)
                putExtra("freqHours", point.freqHours)
                putExtra("shiftName", shift.name + shift.rangeText)
            })
        })
        binding.rvPoints.layoutManager = LinearLayoutManager(this)
        binding.rvPoints.adapter = adapter
        binding.detailsToolbar.setNavigationOnClickListener { finish() }
        binding.detailsToolbar.menu.add(getString(R.string.clear_inspection_data))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        binding.detailsToolbar.setOnMenuItemClickListener {
            confirmClearData()
            true
        }
        binding.btnShiftPending.setOnClickListener { toggleFilter(PointFilter.SHIFT_PENDING) }
        binding.btnRoundPending.setOnClickListener { toggleFilter(PointFilter.ROUND_PENDING) }
        renderPoints()
    }

    override fun onResume() {
        super.onResume()
        requestRefresh()
        clockJob = lifecycleScope.launch {
            var lastMinute = System.currentTimeMillis() / 60_000
            while (true) {
                delay(1_000)
                val minute = System.currentTimeMillis() / 60_000
                if (minute != lastMinute) {
                    lastMinute = minute
                    requestRefresh()
                }
            }
        }
    }

    override fun onPause() {
        clockJob?.cancel()
        refreshJob?.cancel()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("filter", filter.ordinal)
        super.onSaveInstanceState(outState)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.page_enter_from_left, R.anim.page_exit_to_right)
    }

    private fun toggleFilter(selected: PointFilter) {
        filter = if (filter == selected) PointFilter.ALL else selected
        renderPoints()
    }

    private fun renderPoints() {
        val now = System.currentTimeMillis()
        val filtered = points.filter { it.isPending(filter, SlotUtils.getSlotIndex(it.freqHours, now)) }
        adapter.submitList(filtered)
        binding.tvEmpty.visibility = if (loaded && filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmpty.setText(if (filter == PointFilter.ALL) R.string.no_points else R.string.no_pending_points)
        listOf(binding.btnShiftPending to PointFilter.SHIFT_PENDING, binding.btnRoundPending to PointFilter.ROUND_PENDING)
            .forEach { (button, value) ->
                val selected = filter == value
                button.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(
                    this, if (selected) R.color.primary_container else R.color.surface
                ))
                button.setTextColor(ContextCompat.getColor(
                    this, if (selected) R.color.on_primary_container else R.color.blue_primary
                ))
                button.isSelected = selected
            }
    }

    private fun requestRefresh() {
        refreshJob?.cancel()
        if (loadedWindowStart != ShiftUtils.currentShiftWindowMillis().startMs) {
            loaded = false
            points = emptyList()
            renderPoints()
        }
        refreshJob = lifecycleScope.launch {
            try {
                val snapshot = repository.load(routeId)
                if (snapshot.windowStart != ShiftUtils.currentShiftWindowMillis().startMs) {
                    requestRefresh()
                    return@launch
                }
                points = snapshot.points
                loadedWindowStart = snapshot.windowStart
                loaded = true
                renderPoints()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("InspectionDetails", "加载巡检状态失败", e)
                Toast.makeText(this@InspectionDetailsActivity, "加载巡检状态失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this)
            .setTitle("确认删除？")
            .setMessage("此操作将清除所有巡检会话、记录与检查项，且不可恢复。是否继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("继续") { _, _ ->
                val input = EditText(this).apply { hint = "请输入：删除" }
                AlertDialog.Builder(this)
                    .setTitle("二次确认")
                    .setMessage("为避免误操作，请输入“删除”两个字确认。")
                    .setView(input)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认") { _, _ ->
                        if (input.text.toString().trim() == "删除") clearData()
                        else Toast.makeText(this, "输入不正确，已取消", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
            .show()
    }

    private fun clearData() {
        lifecycleScope.launch {
            try {
                db.withTransaction {
                    val dao = db.inspectionDao()
                    dao.deleteAllRecordItems()
                    dao.deleteAllRecords()
                    dao.deleteAllSessions()
                }
                val docsDir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
                withContext(Dispatchers.IO) {
                    if (docsDir != null && docsDir.exists()) {
                        val files = checkNotNull(docsDir.listFiles()) { "无法读取应用文档目录" }
                        files.forEach { file ->
                            check(file.deleteRecursively()) { "无法删除文件：${file.name}" }
                        }
                    }
                }
                Toast.makeText(this@InspectionDetailsActivity, "已清除所有点检记录", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("InspectionDetails", "清除巡检数据失败", e)
                Toast.makeText(this@InspectionDetailsActivity, "清除失败：${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) requestRefresh()
            }
        }
    }
}
