package com.kukifyjeff.safepatrol.ui.inspection

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.BaseActivity
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.data.db.entities.EquipmentEntity
import com.kukifyjeff.safepatrol.data.db.entities.EquipmentStatusEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EquipmentStatusActivity : BaseActivity() {

    private lateinit var llEquipmentList: LinearLayout
    private lateinit var btnConfirm: Button
    private var sessionId: Long = 0L
    private var freqHours: Int = 8

    // 用于存储用户选择的设备状态
    private val selectedStatuses = mutableMapOf<String, String>()

    private var allEquipments: List<EquipmentEntity> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_equipment_status)

        llEquipmentList = findViewById(R.id.llEquipmentList)
        btnConfirm = findViewById(R.id.btnConfirm)

        val pointId = intent.getStringExtra("pointId") ?: return
        val pointName = intent.getStringExtra("pointName") ?: "未知点位"
        freqHours = intent.getIntExtra("freqHours", 8)
        sessionId = intent.getLongExtra("sessionId", 0L)

        findViewById<TextView>(R.id.tvPointName).text = "点位：$pointName ($pointId)"

        lifecycleScope.launch {
            loadEquipments(pointId)
        }

        btnConfirm.setOnClickListener {
            lifecycleScope.launch {
                saveStatuses()
            }
        }
    }

    private suspend fun loadEquipments(pointId: String) {
        val db = AppDatabase.Companion.get(this)
        val equipments = withContext(Dispatchers.IO) {
            db.equipmentDao().getByPoint(pointId)
        }

        allEquipments = equipments

        if (equipments.isEmpty()) {
            Toast.makeText(this, "该点位下没有需要设置状态的设备", Toast.LENGTH_LONG).show()
            return
        }

        withContext(Dispatchers.Main) {
            val blueColor =
                ContextCompat.getColor(this@EquipmentStatusActivity, R.color.blue_primary)
            val colorRun = ColorStateList.valueOf(
                ContextCompat.getColor(this@EquipmentStatusActivity, R.color.primary)
            )
            val colorMaint = ColorStateList.valueOf(
                ContextCompat.getColor(this@EquipmentStatusActivity, R.color.error)
            )
            val colorStandby = ColorStateList.valueOf(
                ContextCompat.getColor(this@EquipmentStatusActivity, R.color.tertiary)
            )
            val colorBlue = ColorStateList.valueOf(blueColor)
            val transparent = ColorStateList.valueOf(Color.TRANSPARENT)

            equipments.filter { it.statusRequired }.forEach { eq ->
                val itemView =
                    layoutInflater.inflate(R.layout.item_equipment_status, llEquipmentList, false)

                val tvName = itemView.findViewById<TextView>(R.id.tvEquipmentName)
                val tvStatusHint = itemView.findViewById<TextView>(R.id.tvStatusHint)
                val btnRun = itemView.findViewById<MaterialButton>(R.id.btnRunning)
                val btnMaint = itemView.findViewById<MaterialButton>(R.id.btnMaintenance)
                val btnStandby = itemView.findViewById<MaterialButton>(R.id.btnStandby)
                val buttons = listOf(btnRun, btnMaint, btnStandby)
                val defaultTextColors = buttons.map { it.textColors }

                tvName.text = eq.equipmentName

                // Show equipment ID below name
                val tvEquipId = TextView(this@EquipmentStatusActivity).apply {
                    text = "设备ID：${eq.equipmentId}"
                    setPadding(5, 0, 0, 10)
                }
                // Insert the tvEquipId below tvName in the itemView layout
                val parent = tvName.parent as LinearLayout
                val index = parent.indexOfChild(tvName)
                parent.addView(tvEquipId, index + 1)

                // Keep unselected options outlined, matching the industrial boolean controls.
                buttons.forEach { button ->
                    button.backgroundTintList = transparent
                    button.strokeColor = colorBlue
                }

                // Buttons enabled
                btnRun.isEnabled = true
                btnMaint.isEnabled = true
                btnStandby.isEnabled = true

                val updateStatus = { status: String ->
                    selectedStatuses[eq.equipmentId] = status
                    btnConfirm.isEnabled =
                        selectedStatuses.size == equipments.count { it.statusRequired }

                    buttons.zip(defaultTextColors).forEach { (button, textColors) ->
                        button.setTextColor(textColors)
                    }
                    btnRun.backgroundTintList = transparent
                    btnMaint.backgroundTintList = transparent
                    btnStandby.backgroundTintList = transparent
                    btnRun.strokeColor = colorBlue
                    btnMaint.strokeColor = colorBlue
                    btnStandby.strokeColor = colorBlue
                    // Update button tint colors dynamically
                    when (status) {
                        "运行" -> {
                            btnRun.backgroundTintList = colorRun
                            btnRun.strokeColor = colorRun
                            btnRun.setTextColor(Color.WHITE)
                            tvStatusHint.text = "当前：运行"
                            tvStatusHint.setTextColor(ContextCompat.getColor(this@EquipmentStatusActivity, R.color.primary))
                        }

                        "检修" -> {
                            btnMaint.backgroundTintList = colorMaint
                            btnMaint.strokeColor = colorMaint
                            btnMaint.setTextColor(Color.WHITE)
                            tvStatusHint.text = "当前：检修"
                            tvStatusHint.setTextColor(ContextCompat.getColor(this@EquipmentStatusActivity, R.color.error))
                        }

                        "备用" -> {
                            btnStandby.backgroundTintList = colorStandby
                            btnStandby.strokeColor = colorStandby
                            btnStandby.setTextColor(Color.WHITE)
                            tvStatusHint.text = "当前：备用"
                            tvStatusHint.setTextColor(ContextCompat.getColor(this@EquipmentStatusActivity, R.color.tertiary))
                        }
                    }
                }

                val lastStatusEntity: EquipmentStatusEntity? = withContext(Dispatchers.IO) {
                    db.equipmentStatusDao().getByEquipmentId(eq.equipmentId)
                }
                val currentStatus = when (lastStatusEntity?.status) {
                    "RUNNING" -> "运行"
                    "MAINTENANCE" -> "检修"
                    "STANDBY" -> "备用"
                    else -> "运行"
                }
                selectedStatuses[eq.equipmentId] = currentStatus
                updateStatus(currentStatus)

                btnRun.setOnClickListener { updateStatus("运行") }
                btnMaint.setOnClickListener { updateStatus("检修") }
                btnStandby.setOnClickListener { updateStatus("备用") }

                llEquipmentList.addView(itemView)
            }
        }
    }

    private suspend fun saveStatuses() {
        val db = AppDatabase.Companion.get(this)
        val runningEquipments = mutableListOf<String>()
        // 至少需要一个运行中的设备，才能进入点检
        val hasRunning = selectedStatuses.values.any { it == "运行" }
        if (!hasRunning) {
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@EquipmentStatusActivity)
                    .setTitle("无法进入点检")
                    .setMessage("至少需要一个设备处于运行状态，才能进行点检。")
                    .setPositiveButton("知道了", null)
                    .show()
            }
            return
        }

        withContext(Dispatchers.IO) {
            selectedStatuses.forEach { (equipId, status) ->
                val mappedStatus = when (status) {
                    "运行" -> "RUNNING"
                    "备用" -> "STANDBY"
                    "检修" -> "MAINTENANCE"
                    else -> status
                }
                db.equipmentStatusDao().upsertStatus(
                    EquipmentStatusEntity(
                        equipmentId = equipId,
                        status = mappedStatus,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                if (mappedStatus == "RUNNING") {
                    runningEquipments.add(equipId)
                }
            }

            // ✅ 自动加入不需要输入状态的设备
            allEquipments.filter { !it.statusRequired }.forEach { eq ->
                if (!runningEquipments.contains(eq.equipmentId)) {
                    runningEquipments.add(eq.equipmentId)
                }

            }
        }

        // ✅ 保存成功后跳转
        withContext(Dispatchers.Main) {
            Toast.makeText(this@EquipmentStatusActivity, "设备状态已保存", Toast.LENGTH_SHORT)
                .show()

            val pointName = intent.getStringExtra("pointName") ?: return@withContext
            val pointId = intent.getStringExtra("pointId") ?: return@withContext

            val intent =
                Intent(this@EquipmentStatusActivity, InspectionActivity::class.java).apply {
                    putExtra("pointId", pointId)
                    putExtra("sessionId", sessionId)
                    putExtra("pointName", pointName)
                    putExtra("freqHours", freqHours)
                    putStringArrayListExtra("runningEquipments", ArrayList(runningEquipments))
                    putStringArrayListExtra(
                        "maintenanceEquipments",
                        ArrayList(selectedStatuses.filter { it.value == "检修" }.keys)
                    )
                    putStringArrayListExtra(
                        "standbyEquipments",
                        ArrayList(selectedStatuses.filter { it.value == "备用" }.keys)
                    )
                }
            startActivity(intent)
            finish()
        }
    }
}