package com.kukifyjeff.safepatrol.ui.inspection

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.BaseActivity
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.data.db.entities.CheckItemEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordEntity
import com.kukifyjeff.safepatrol.data.db.entities.InspectionRecordItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


@Suppress("DEPRECATION")
class InspectionActivity : BaseActivity() {

    private var lastBackPressedTime = 0L

    private val db by lazy { AppDatabase.get(this) }

    private var freqHours: Int = 8
    private var sessionId: Long = 0L
    private lateinit var pointId: String

    private var currentSlotIdx: Int = 1

    private lateinit var rv: androidx.recyclerview.widget.RecyclerView
    private lateinit var adapter: FormAdapter
    private val rows = mutableListOf<FormRow>()

    // 已确认的数值项集合（类级别，供 onSubmit/save 等使用）
    private val confirmedNumberItemIds = mutableSetOf<String>()

    // 保存 Boolean 异常项的备注内容，key 为 itemId
    private val remarkMap = mutableMapOf<String, String>()

    private val hhmm = SimpleDateFormat("HH:mm", Locale.getDefault())

    private var runningEquipments = arrayListOf<String>()


    // 调试开关：true 使用 minValue 作为默认值
    private val useMinValueAsDefault: Boolean = false

    // 使用上次记录作为默认值（跨班次）
    private val useLastRecordAsDefault: Boolean = false

    // 调试用：Toolbar 连点次数
    private var toolbarTapCount = 0

    // 计算当前时间在班次窗口中的槽位：8h->1; 4h->2; 2h->4

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_inspection)
        val toolbar = findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
        toolbar.setOnClickListener {
            toolbarTapCount++
            if (toolbarTapCount >= 5) {
                toolbarTapCount = 0
                Toast.makeText(this, "已加载上次记录到所有数值项（调试）", Toast.LENGTH_SHORT).show()
                loadLastRecordValuesForAllNumbers()
            }
        }
        window.statusBarColor = ContextCompat.getColor(this, R.color.surface)
        toolbar.setNavigationOnClickListener { confirmReturn() }
        runningEquipments = intent.getStringArrayListExtra("runningEquipments") ?: arrayListOf()
        val standbyEquipments = intent.getStringArrayListExtra("standbyEquipments") ?: arrayListOf()
        val maintenanceEquipments =
            intent.getStringArrayListExtra("maintenanceEquipments") ?: arrayListOf()
        Log.d(
            "FuckInspectionActivity",
            "Fucking runningEquipments.size=${runningEquipments.size}  内容=${runningEquipments.joinToString()}"
        )


        pointId = intent.getStringExtra("pointId").toString()
        val pointName = intent.getStringExtra("pointName")
        freqHours = intent.getIntExtra("freqHours", 8)
        sessionId = intent.getLongExtra("sessionId", 0L)

        // ===== 同一班次同一槽位防重复点检 =====
        val nSlotsForFreq = when (freqHours) {
            2 -> 4; 4 -> 2; 8 -> 1; else -> 1
        }
        val passedSlot = intent.getIntExtra("slotIndex", 0)
        currentSlotIdx = if (passedSlot in 1..nSlotsForFreq) {
            passedSlot
        } else {
            com.kukifyjeff.safepatrol.utils.SlotUtils.getSlotIndex(
                freqHours,
                System.currentTimeMillis()
            )
        }

        lifecycleScope.launch {
            val existed = withContext(Dispatchers.IO) {
                val window = com.kukifyjeff.safepatrol.utils.ShiftUtils.currentShiftWindowMillis()
                val checkSlot = com.kukifyjeff.safepatrol.utils.SlotUtils.getSlotIndex(
                    freqHours,
                    System.currentTimeMillis()
                )
                db.inspectionDao().hasRecordForPointSlotInWindow(
                    equipId = pointId,
                    slotIndex = checkSlot,
                    startMs = window.startMs,
                    endMs = window.endMs
                )
            }
            if (existed) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@InspectionActivity,
                        "该点位本时段已点检，无需重复。",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                }
                return@launch
            }
        }

        findViewById<TextView>(R.id.tvHeader).text =
            pointName?.takeIf { it.isNotBlank() } ?: getString(R.string.inspection_details)
        findViewById<TextView>(R.id.tvLast).text =
            getString(R.string.inspection_point_summary, pointId, "-")

        rv = findViewById(R.id.rvForm)

        rv.layoutManager = LinearLayoutManager(this)

        // 显示上次提交时间
        lifecycleScope.launch {
            val lastText = withContext(Dispatchers.IO) {
                val window = com.kukifyjeff.safepatrol.utils.ShiftUtils.currentShiftWindowMillis()
                val nSlots = when (freqHours) {
                    2 -> 4; 4 -> 2; 8 -> 1; else -> 1
                }
                val all = mutableListOf<InspectionRecordEntity>()
                for (idx in 1..nSlots) {
                    all += db.inspectionDao().getRecordsForPointSlotInWindow(
                        pointId = pointId,
                        slotIndex = idx,
                        startMs = window.startMs,
                        endMs = window.endMs
                    )
                }
                val latest = all.maxByOrNull { it.timestamp }
                latest?.let { hhmm.format(Date(it.timestamp)) } ?: "-"
            }
            findViewById<TextView>(R.id.tvLast).text =
                getString(R.string.inspection_point_summary, pointId, lastText)
        }

        // 加载检查项并渲染为工业化表单（多设备支持）
        lifecycleScope.launch {
            val rowsAll = mutableListOf<FormRow>()
            withContext(Dispatchers.IO) {
                val activeFreqs =
                    com.kukifyjeff.safepatrol.utils.SlotUtils.getActiveFrequenciesForCurrentSlot(
                        freqHours
                    )
                Log.d("FuckInspectionActivity", "当前活动频率: $activeFreqs")
                // 收集所有相关设备（运行、备用、维修）
                val allEquipIds = mutableSetOf<String>()
                allEquipIds.addAll(runningEquipments)
                allEquipIds.addAll(standbyEquipments)
                allEquipIds.addAll(maintenanceEquipments)
                Log.d("FuckInspectionActivity", "allEquipIds: $allEquipIds")
                for (equipId in allEquipIds) {
                    val state =
                        when {
                            maintenanceEquipments.contains(equipId) -> "maintenance"
                            standbyEquipments.contains(equipId) -> "standby"
                            runningEquipments.contains(equipId) -> "running"
                            else -> "unknown"
                        }
                    Log.d("FuckInspectionActivity", "开始处理设备: $equipId, 状态: $state")
                    // 获取设备名称
                    val equipEntity = db.equipmentDao().getById(equipId)
                    Log.d("FuckInspectionActivity", "设备 $equipId 查找结果=${equipEntity != null}")
                    val equipName = equipEntity?.equipmentName ?: equipId
                    // 跳过维修设备
                    if (state == "maintenance") {
                        Log.d("FuckInspectionActivity", "设备 $equipId 处于维修状态，跳过所有检查项")
                        continue
                    }
                    val items = db.checkItemDao().getByEquipment(equipId)
                    Log.d("FuckInspectionActivity", "设备 $equipId 检查项数量=${items.size}")
                    val filteredItems = when (state) {
                        "standby" -> {
                            // 备用设备，仅加载 requiredInStandby == true
                            val fi =
                                items.filter { it.freqHours in activeFreqs && it.requiredInStandby }
                            Log.d(
                                "FuckInspectionActivity",
                                "设备 $equipId 备用，仅加载 requiredInStandby==true，筛选后数量=${fi.size}"
                            )
                            fi
                        }

                        "running" -> {
                            // 运行设备，加载全部
                            val fi = items.filter { it.freqHours in activeFreqs }
                            Log.d(
                                "FuckInspectionActivity",
                                "设备 $equipId 运行，筛选后数量=${fi.size}"
                            )
                            fi
                        }

                        else -> {
                            // 其他状态（理论不会进来），可以忽略
                            emptyList()
                        }
                    }
                    rowsAll.addAll(filteredItems.map {
                        it.copy(itemName = "$equipName - ${it.itemName}（${it.freqHours}h/次）")
                            .toRow()
                    })
                }
            }
            withContext(Dispatchers.Main) {
                rows.clear()
                rows.addAll(rowsAll)
                adapter = FormAdapter(rows)
                rv.adapter = adapter
                // ===== 加载跨班次最后一次记录的数值作为默认值 =====
                if (useLastRecordAsDefault) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val itemHistoryMap = mutableMapOf<String, Double>()
                        rows.forEach { row ->
                            if (row is FormRow.Number) {
                                val lastItem =
                                    db.inspectionDao().getLastRecordItemForItem(row.item.itemId)
                                val v = lastItem?.value?.toDoubleOrNull()
                                if (v != null) {
                                    itemHistoryMap[row.item.itemId] = v
                                }
                            }
                        }
                        withContext(Dispatchers.Main) {
                            rows.forEach { row ->
                                if (row is FormRow.Number) {
                                    val v = itemHistoryMap[row.item.itemId]
                                    if (v != null) {
                                        row.value = v
                                    } else if (useMinValueAsDefault && row.item.minValue != null) {
                                        row.value = row.item.minValue
                                    }
                                }
                            }
                            adapter.notifyDataSetChanged()
                        }
                    }
                }
                // 为每个已附加的子项设置行内确认按钮行为（对没有直接修改 Adapter 的项目进行增强）
                rv.addOnChildAttachStateChangeListener(object :
                    androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
                    @SuppressLint("DefaultLocale", "SetTextI18n")
                    override fun onChildViewAttachedToWindow(view: View) {
                        try {
                            val pos = rv.getChildAdapterPosition(view)
                            if (pos == androidx.recyclerview.widget.RecyclerView.NO_POSITION) return
                            val row = rows.getOrNull(pos) ?: return
                            // --- Boolean 行异常备注逻辑 ---
                            if (row is FormRow.Bool) {
                                val btnOk = view.findViewById<Button>(R.id.btnOk)
                                val btnNg = view.findViewById<Button>(R.id.btnNg)
                                val llRemark = view.findViewById<LinearLayout?>(R.id.llRemark)
                                llRemark?.removeAllViews()
                                // 先移除所有监听，避免重复
                                btnNg?.setOnClickListener(null)
                                btnOk?.setOnClickListener(null)

                                // --- 恢复确认状态（按钮样式，但允许再次点击修改） ---
                                when (row.ok) {
                                    true -> {
                                        btnOk.isEnabled = true
                                        btnNg.isEnabled = true
                                        btnOk.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#2E7D32".toColorInt())
                                        btnNg.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#EEEEEE".toColorInt())
                                        btnOk.setTextColor(Color.WHITE)
                                        btnNg.setTextColor(Color.BLACK)
                                    }

                                    false -> {
                                        btnOk.isEnabled = true
                                        btnNg.isEnabled = true
                                        btnNg.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#C62828".toColorInt())
                                        btnOk.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#EEEEEE".toColorInt())
                                        btnNg.setTextColor(Color.WHITE)
                                        btnOk.setTextColor(Color.BLACK)
                                    }

                                    else -> {
                                        btnOk.isEnabled = true
                                        btnNg.isEnabled = true
                                        val neutralBg = "#EEEEEE".toColorInt()
                                        btnOk.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf(neutralBg)
                                        btnNg.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf(neutralBg)
                                        btnOk.setTextColor(Color.BLACK)
                                        btnNg.setTextColor(Color.BLACK)
                                    }
                                }

                                // “异常”按钮点击弹出输入框
                                btnNg?.setOnClickListener {
                                    val builder = AlertDialog.Builder(this@InspectionActivity)
                                    builder.setTitle("请输入异常备注")
                                    val input = EditText(this@InspectionActivity)
                                    input.setText(remarkMap[row.item.itemId] ?: "")
                                    builder.setView(input)
                                    builder.setPositiveButton("确定") { _, _ ->
                                        val remark = input.text.toString().trim()
                                        remarkMap[row.item.itemId] = remark
                                        row.ok = false

                                        btnNg.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#C62828".toColorInt())
                                        btnOk.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#EEEEEE".toColorInt())
                                        btnNg.setTextColor(Color.WHITE)
                                        btnOk.setTextColor(Color.BLACK)

                                        adapter.notifyItemChanged(pos)
                                    }
                                    builder.setNegativeButton("取消", null)
                                    builder.show()
                                }
                                // “正常”按钮点击时移除备注
                                btnOk?.setOnClickListener {
                                    remarkMap.remove(row.item.itemId)
                                    row.ok = true

                                    btnOk.backgroundTintList =
                                        android.content.res.ColorStateList.valueOf("#2E7D32".toColorInt())
                                    btnNg.backgroundTintList =
                                        android.content.res.ColorStateList.valueOf("#EEEEEE".toColorInt())
                                    btnOk.setTextColor(Color.WHITE)
                                    btnNg.setTextColor(Color.BLACK)

                                    adapter.notifyItemChanged(pos)
                                }
                                if (row.ok == false) {
                                    val et = EditText(this@InspectionActivity)
                                    et.hint = "请输入异常备注"
                                    et.setText(remarkMap[row.item.itemId] ?: "")
                                    et.layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    )
                                    llRemark?.addView(et)
                                    et.addTextChangedListener(object : TextWatcher {
                                        override fun beforeTextChanged(
                                            s: CharSequence?,
                                            start: Int,
                                            count: Int,
                                            after: Int
                                        ) {
                                        }

                                        override fun onTextChanged(
                                            s: CharSequence?,
                                            start: Int,
                                            before: Int,
                                            count: Int
                                        ) {
                                        }

                                        override fun afterTextChanged(s: Editable?) {
                                            remarkMap[row.item.itemId] = s?.toString()?.trim() ?: ""
                                        }
                                    })
                                    llRemark?.visibility = View.VISIBLE
                                } else {
                                    llRemark?.visibility = View.GONE
                                }
                                // 不处理数值逻辑
                                return
                            }
                            // --- 数值项原有逻辑 ---
                            if (row !is FormRow.Number) return

                            val et = view.findViewById<EditText>(R.id.etValue)
                            et.inputType =
                                android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                            // if row.value already populated (from last record or min fallback), set it
                            if (row is FormRow.Number && row.value != null && et.text.isNullOrBlank()) {
                                et.setText(row.value.toString())
                            } else if (!useLastRecordAsDefault && useMinValueAsDefault && row is FormRow.Number && row.item.minValue != null && et.text.isNullOrBlank()) {
                                et.setText(row.item.minValue.toString())
                            }
                            // ====== 基础加减按钮（adjustValue） ======
//                            val btnMinus = view.findViewById<Button>(R.id.btnMinus)
//                            val btnPlus = view.findViewById<Button>(R.id.btnPlus)
//                            val adjust = row.item.adjustValue ?: 0.0
//                            // 同步按钮显示文本
//                            btnMinus?.text = if (adjust > 0) "-$adjust" else "-"
//                            btnPlus?.text = if (adjust > 0) "+$adjust" else "+"
//                            // 先清空旧监听，防止 RecyclerView 复用导致多次叠加
//                            btnMinus?.setOnClickListener(null)
//                            btnPlus?.setOnClickListener(null)
//                            btnMinus?.setOnClickListener {
//                                val current = et.text.toString().toDoubleOrNull() ?: 0.0
//                                val newValue = current - adjust
//                                et.setText(String.format("%.3f", newValue))
//                            }
//                            btnPlus?.setOnClickListener {
//                                val current = et.text.toString().toDoubleOrNull() ?: 0.0
//                                val newValue = current + adjust
//                                et.setText(String.format("%.3f", newValue))
//                            }
                            val btn = view.findViewById<Button>(R.id.btnConfirmNumber)
                            val tvStatus = view.findViewById<TextView>(R.id.tvStatus)
                            if (et == null || btn == null || tvStatus == null) return

                            // ====== 自适应快捷按钮调节 ======
                            val min = row.item.minValue ?: 0.0
                            val max = row.item.maxValue ?: 100.0

//                            val btnQuick0 = view.findViewById<Button>(R.id.btnQuick0)
//                            val btnQuick1 = view.findViewById<Button>(R.id.btnQuick1)
//                            val btnQuick5 = view.findViewById<Button>(R.id.btnQuick5)
//                            val btnQuick10 = view.findViewById<Button>(R.id.btnQuick10)
//                            val adj = row.item.adjustValue ?: 0.0
//                            val f1 = row.item.fastAdjust1 ?: adj
//                            val f2 = row.item.fastAdjust2 ?: adj
//
//
//                            btnQuick0?.text = "-${f2}"
//                            btnQuick1?.text = "-${f1}"
//                            btnQuick5?.text = "+${f1}"
//                            btnQuick10?.text = "+${f2}"
//
//                            btnQuick0?.setOnClickListener {
//                                val current = et.text.toString().toDoubleOrNull() ?: 0.0
//                                et.setText(String.format("%.3f", current - f2))
//                            }
//
//                            btnQuick1?.setOnClickListener {
//                                val current = et.text.toString().toDoubleOrNull() ?: 0.0
//                                et.setText(String.format("%.3f", current - f1))
//                            }
//
//                            btnQuick5?.setOnClickListener {
//                                val current = et.text.toString().toDoubleOrNull() ?: 0.0
//                                et.setText(String.format("%.3f", current + f1))
//                            }
//
//                            btnQuick10?.setOnClickListener {
//                                val current = et.text.toString().toDoubleOrNull() ?: 0.0
//                                et.setText(String.format("%.3f", current + f2))
//                            }

                            // 更新 tvRange 显示范围
                            view.findViewById<TextView>(R.id.tvRange)?.text = "范围：$min ~ $max"

                            val green = "#2E7D32".toColorInt()
                            val red = "#C62828".toColorInt()

                            // 初始按钮样式：灰色（不可确认）或可点击
                            fun setBtnGray() {
                                btn.isEnabled = !(et.text.isNullOrBlank())
                                btn.backgroundTintList =
                                    android.content.res.ColorStateList.valueOf("#EEEEEE".toColorInt())
                                btn.setTextColor(Color.BLACK)
                                tvStatus.text =
                                    if (confirmedNumberItemIds.contains(row.item.itemId)) "已确认" else "状态：--"
                            }

                            fun markConfirmed(isNormal: Boolean) {
                                confirmedNumberItemIds.add(row.item.itemId)
                                btn.isEnabled = false
                                btn.setTextColor(Color.WHITE)
                                btn.backgroundTintList =
                                    android.content.res.ColorStateList.valueOf(if (isNormal) green else red)
                                tvStatus.text = if (isNormal) "已确认（正常）" else "已确认（异常）"
                            }

                            // 绑定按钮点击：校验数值是否正常，标记颜色
                            btn.setOnClickListener {
                                val text = et.text?.toString()?.trim()
                                if (text.isNullOrEmpty()) {
                                    Toast.makeText(
                                        this@InspectionActivity,
                                        "请先输入数值再确认",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@setOnClickListener
                                }
                                val v = try {
                                    text.toDouble()
                                } catch (_: Exception) {
                                    null
                                }
                                if (v == null) {
                                    Toast.makeText(
                                        this@InspectionActivity,
                                        "请输入有效的数字",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@setOnClickListener
                                }

                                // 更新当前行的值，防止 onSubmit 判断 value == null
                                row.value = v

                                val low = row.item.minValue?.let { v < it } ?: false
                                val high = row.item.maxValue?.let { v > it } ?: false
                                val normal = !(low || high)
                                markConfirmed(normal)
                            }

                            // 编辑框变动时，取消已确认状态并恢复灰色/可点击
                            val existingTag = et.getTag(R.id.etValue)
                            if (existingTag is TextWatcher) {
                                et.removeTextChangedListener(existingTag)
                            }
                            val watcher = object : TextWatcher {
                                override fun beforeTextChanged(
                                    s: CharSequence?,
                                    start: Int,
                                    count: Int,
                                    after: Int
                                ) {
                                }

                                override fun onTextChanged(
                                    s: CharSequence?,
                                    start: Int,
                                    before: Int,
                                    count: Int
                                ) {
                                }

                                override fun afterTextChanged(s: Editable?) {
                                    // 用户手动修改时，取消确认
                                    if (confirmedNumberItemIds.remove(row.item.itemId)) {
                                        // 恢复按钮可点并置灰
                                        btn.isEnabled = !(et.text.isNullOrBlank())
                                        btn.backgroundTintList =
                                            android.content.res.ColorStateList.valueOf("#EEEEEE".toColorInt())
                                        tvStatus.text = "状态：--"
                                    } else {
                                        // 保持按钮启用/禁用状态
                                        btn.isEnabled = !(et.text.isNullOrBlank())
                                    }
                                }
                            }
                            et.addTextChangedListener(watcher)
                            et.setTag(R.id.etValue, watcher)

                            // 最后根据当前值与已确认集合设置初始样式
                            if (confirmedNumberItemIds.contains(row.item.itemId)) {
                                // 如果已确认，显示绿色或红色需根据是否异常重新判定
                                val currentText = et.text?.toString()?.trim()
                                val vcur = try {
                                    currentText?.toDouble()
                                } catch (_: Exception) {
                                    null
                                }
                                val low =
                                    vcur?.let { row.item.minValue?.let { vv -> it < vv } } ?: false
                                val high =
                                    vcur?.let { row.item.maxValue?.let { vv -> it > vv } } ?: false
                                val normal = !(low || high)
                                btn.backgroundTintList =
                                    android.content.res.ColorStateList.valueOf(if (normal) green else red)
                                btn.isEnabled = false
                                tvStatus.text = if (normal) "已确认（正常）" else "已确认（异常）"
                            } else {
                                setBtnGray()
                            }

                        } catch (t: Throwable) {
                            // 忽略单行绑定中的异常，避免整个页面崩溃
                            Log.w("InspectionActivity", "bind confirm button failed: ${t.message}")
                        }
                    }

                    override fun onChildViewDetachedFromWindow(view: View) {
                        // 清理 TextWatcher（避免内存泄漏）
                        try {
                            val et = view.findViewById<EditText>(R.id.etValue)
                            val tag = et?.getTag(R.id.etValue)
                            if (tag is TextWatcher) {
                                et.removeTextChangedListener(tag)
                                et.setTag(R.id.etValue, null)
                            }
                        } catch (_: Throwable) {
                        }
                    }
                })
                // 当表单加载完成后，禁用提交按钮直到必要的数值项被确认
                // 若存在数值项，提交前需要确认：初始不禁用，让 onSubmit 做二次校验。
            }
        }

        findViewById<Button>(R.id.btnSubmit).setOnClickListener { onSubmit() }

    }

    private fun confirmReturn() {
        AlertDialog.Builder(this)
            .setTitle("确认返回")
            .setMessage("确定要返回到主界面吗？未保存的数据将丢失。")
            .setCancelable(false)
            .setPositiveButton("确定") { _, _ -> finish() }
            .setNegativeButton("取消") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun CheckItemEntity.toRow(): FormRow {
        return when (type.uppercase()) {
            "BOOLEAN" -> FormRow.Bool(this, null)   // 默认未选择，避免误触
            "NUMBER" -> FormRow.Number(this, null)
            else -> FormRow.Text(this, "")
        }
    }

    private fun onSubmit() {
        // ===== 新增：校验是否所有检查项都已完成点检 =====
        // Boolean：必须选择 正常 / 异常（ok != null）
        // Number：必须已确认（value != null 且在 confirmedNumberItemIds 中）
        val unfinishedRow = rows.firstOrNull { row ->
            when (row) {
                is FormRow.Bool -> row.ok == null
                is FormRow.Number -> row.value == null || !confirmedNumberItemIds.contains(row.item.itemId)
                else -> false
            }
        }

        if (unfinishedRow != null) {
            val targetIndex = rows.indexOf(unfinishedRow)
            if (targetIndex >= 0) {
                rv.scrollToPosition(targetIndex)
            }
            Toast.makeText(
                this,
                "存在未完成点检的项目，请逐项完成后再提交",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        // 新增：校验异常项备注
        if (!validateRemarks()) return
        // 校验：所有已输入的数值项必须先被确认
        val unconfirmed = rows.filterIsInstance<FormRow.Number>()
            .filter { it.value != null && !confirmedNumberItemIds.contains(it.item.itemId) }
        if (unconfirmed.isNotEmpty()) {
            // 滚动到第一个未确认项
            val firstUnconfirmedId = unconfirmed.first().item.itemId
            val targetIndex = rows.indexOfFirst { it.item.itemId == firstUnconfirmedId }
            if (targetIndex >= 0) rv.scrollToPosition(targetIndex)
            Toast.makeText(
                this,
                "${unconfirmed.joinToString("、") { it.item.itemName }}项数值未确认",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val values = mutableListOf<InspectionRecordItemEntity>()
        val abnormalList = mutableListOf<String>()
        val missingList = mutableListOf<String>()

        rows.forEach { row ->
            when (row) {
                is FormRow.Bool -> {
                    if (row.ok == null && row.item.required) {
                        missingList.add(row.item.itemName)
                    }
                    val abnormal = (row.ok == false)  // 不合格为异常
                    if (abnormal) abnormalList.add("${row.item.itemName}：存在异常")
                    values.add(
                        InspectionRecordItemEntity(
                            recordId = 0,
                            equipmentId = row.item.equipmentId,
                            itemId = row.item.itemId,
                            value = when (row.ok) {
                                true -> "TRUE"
                                false -> remarkMap[row.item.itemId] ?: "FALSE"
                                null -> ""
                            },
                            abnormal = abnormal,
                            slotIndex = currentSlotIdx,
                        )
                    )
                }

                is FormRow.Number -> {
                    val v = row.value
                    if (v == null) {
                        if (row.item.required) missingList.add(row.item.itemName)
                        values.add(
                            InspectionRecordItemEntity(
                                recordId = 0,
                                equipmentId = row.item.equipmentId,
                                itemId = row.item.itemId,
                                value = "",
                                abnormal = row.item.required,
                                slotIndex = currentSlotIdx
                            )
                        )
                    } else {
                        val low = row.item.minValue?.let { v < it } ?: false
                        val high = row.item.maxValue?.let { v > it } ?: false
                        val ab = low || high
                        if (ab) {
                            val unitStr = row.item.unit?.takeIf { it.isNotBlank() } ?: ""
                            abnormalList.add("${row.item.itemName}=$v$unitStr")
                        }
                        values.add(
                            InspectionRecordItemEntity(
                                recordId = 0,
                                equipmentId = row.item.equipmentId,
                                itemId = row.item.itemId,
                                value = v.toString(),
                                abnormal = ab,
                                slotIndex = currentSlotIdx
                            )
                        )
                    }
                }

                is FormRow.Text -> {
                    values.add(
                        InspectionRecordItemEntity(
                            recordId = 0,
                            equipmentId = row.item.equipmentId,
                            itemId = row.item.itemId,
                            value = row.text.trim(),
                            abnormal = false,
                            slotIndex = currentSlotIdx
                        )
                    )
                }
            }
        }

        if (missingList.isNotEmpty()) {
            // 滚动到第一个未填项
            val firstMissingId =
                rows.firstOrNull { it.item.itemName == missingList.first() }?.item?.itemId
            if (firstMissingId != null) {
                val targetIndex = rows.indexOfFirst { it.item.itemId == firstMissingId }
                if (targetIndex >= 0) rv.scrollToPosition(targetIndex)
            }
            Toast.makeText(this, "必填未填：${missingList.joinToString()}", Toast.LENGTH_LONG).show()
            return
        }

        if (abnormalList.isNotEmpty()) {
            val abnormalText =
                abnormalList.mapIndexed { index, s -> "${index + 1}. $s" }.joinToString("\n")
            AlertDialog.Builder(this)
                .setTitle("异常确认")
                .setMessage("发现异常项：\n$abnormalText\n\n确认提交？")
                .setPositiveButton("确认") { _, _ -> save(values) }
                .setNegativeButton("取消", null)
                .show()
        } else {
            save(values)
        }
    }

    // 检查所有异常的 Boolean 项是否填写了备注
    private fun validateRemarks(): Boolean {
        val missingRemarks = rows.filterIsInstance<FormRow.Bool>()
            .filter { it.ok == false && remarkMap[it.item.itemId].isNullOrBlank() }
        if (missingRemarks.isNotEmpty()) {
            Toast.makeText(
                this,
                "异常项必须填写备注：${missingRemarks.joinToString { it.item.itemName }}",
                Toast.LENGTH_LONG
            ).show()
            return false
        }
        return true
    }

    private fun save(items: List<InspectionRecordItemEntity>) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val recordId = db.inspectionDao().insertRecord(
                    InspectionRecordEntity(
                        sessionId = sessionId,
                        pointId = pointId,
                        slotIndex = currentSlotIdx,
                        timestamp = System.currentTimeMillis()
                    )
                )

                // make a mutable copy of incoming items and assign recordId
                val finalItems = items.map { it.copy(recordId = recordId) }.toMutableList()

                // read maintenance / standby lists from intent and add corresponding records
                val maintenanceEquipments =
                    intent.getStringArrayListExtra("maintenanceEquipments") ?: arrayListOf<String>()
                val standbyEquipments =
                    intent.getStringArrayListExtra("standbyEquipments") ?: arrayListOf<String>()
                Log.d(
                    "FuckInspectionActivity",
                    "Maintenance Equipments: $maintenanceEquipments, Standby Equipments: $standbyEquipments"
                )
                for (equipId in maintenanceEquipments) {
                    finalItems.add(
                        InspectionRecordItemEntity(
                            recordId = recordId,
                            equipmentId = equipId,
                            itemId = "",
                            value = "维修",
                            abnormal = false,
                            slotIndex = currentSlotIdx
                        )
                    )
                }
                for (equipId in standbyEquipments) {
                    finalItems.add(
                        InspectionRecordItemEntity(
                            recordId = recordId,
                            equipmentId = equipId,
                            itemId = "",
                            value = "备用",
                            abnormal = false,
                            slotIndex = currentSlotIdx
                        )
                    )
                }

                // finally insert all items
                db.inspectionDao().insertItems(finalItems)
                recordId
            }
            Toast.makeText(this@InspectionActivity, "已提交", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
            confirmedNumberItemIds.clear()
        }
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastBackPressedTime < 2000) {
            super.onBackPressed()
        } else {
            Toast.makeText(this, "请再次按返回以返回上一级", Toast.LENGTH_SHORT).show()
            lastBackPressedTime = currentTime
        }
    }


    private fun loadLastRecordValuesForAllNumbers() {
        lifecycleScope.launch(Dispatchers.IO) {
            val itemHistoryMap = mutableMapOf<String, Double>()
            rows.forEach { row ->
                if (row is FormRow.Number) {
                    val lastItem = db.inspectionDao().getLastRecordItemForItem(row.item.itemId)
                    val v = lastItem?.value?.toDoubleOrNull()
                    if (v != null) {
                        itemHistoryMap[row.item.itemId] = v
                    }
                }
            }
            withContext(Dispatchers.Main) {
                rows.forEach { row ->
                    when (row) {
                        is FormRow.Number -> {
                            val v = itemHistoryMap[row.item.itemId]
                            if (v != null) {
                                row.value = v
                                confirmedNumberItemIds.add(row.item.itemId)
                            }
                        }
                        is FormRow.Bool -> {
                            row.ok = true
                            remarkMap.remove(row.item.itemId)
                        }
                        else -> {}
                    }
                }
                adapter.notifyDataSetChanged()
            }
        }
    }
}