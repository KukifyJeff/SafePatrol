package com.kukifyjeff.safepatrol.ui.admin

import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.kukifyjeff.safepatrol.AppDatabase
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.data.db.entities.EmployeeEntity
import com.kukifyjeff.safepatrol.databinding.ActivityEmployeeManagementBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class EmployeeManagementActivity : AppCompatActivity() {
    private lateinit var binding: ActivityEmployeeManagementBinding
    private val dao by lazy { AppDatabase.get(this).employeeDao() }
    private lateinit var adapter: ArrayAdapter<EmployeeEntity>
    private var employees = emptyList<EmployeeEntity>()
    private var visibleEmployees = emptyList<EmployeeEntity>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEmployeeManagementBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val paddingTop = binding.root.paddingTop
        val paddingBottom = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.updatePadding(top = paddingTop + bars.top, bottom = paddingBottom + maxOf(bars.bottom, ime.bottom))
            insets
        }

        binding.employeeToolbar.setNavigationOnClickListener { finish() }
        adapter = object : ArrayAdapter<EmployeeEntity>(this, R.layout.item_employee, mutableListOf()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: layoutInflater.inflate(R.layout.item_employee, parent, false)
                val employee = requireNotNull(getItem(position))
                row.findViewById<TextView>(R.id.employeeRowName).text = employee.employeeName
                row.findViewById<TextView>(R.id.employeeRowId).text = "工号  ${employee.employeeId}"
                row.findViewById<TextView>(R.id.employeeRowRole).text =
                    if (employee.isAdmin) "管理员 · 只读" else "普通人员"
                return row
            }
        }
        binding.employeeList.adapter = adapter
        binding.employeeList.emptyView = binding.employeeEmpty
        binding.employeeSearch.doAfterTextChanged { filterEmployees() }
        binding.addEmployee.setOnClickListener { showEditor(null) }
        binding.employeeList.setOnItemClickListener { _, _, position, _ ->
            val employee = visibleEmployees[position]
            if (employee.isAdmin) {
                toast("管理员账号不可修改或删除")
            } else {
                showEmployeeActions(employee)
            }
        }
        loadEmployees()
    }

    private fun loadEmployees() {
        lifecycleScope.launch {
            try {
                employees = dao.getAll().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.employeeId })
                filterEmployees()
            } catch (e: Exception) {
                reportError("读取人员名单失败", e)
            }
        }
    }

    private fun filterEmployees() {
        val query = binding.employeeSearch.text.toString().trim()
        visibleEmployees = employees.filter {
            it.employeeId.contains(query, ignoreCase = true) ||
                it.employeeName.contains(query, ignoreCase = true)
        }
        adapter.clear()
        adapter.addAll(visibleEmployees)
        binding.employeeCount.text = "人员名单  ·  ${visibleEmployees.size} 人"
    }

    private fun showEmployeeActions(employee: EmployeeEntity) {
        AlertDialog.Builder(this)
            .setTitle("${employee.employeeName}（${employee.employeeId}）")
            .setItems(arrayOf("修改姓名", "删除人员")) { _, which ->
                if (which == 0) showEditor(employee) else confirmDelete(employee)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showEditor(employee: EmployeeEntity?) {
        val view = layoutInflater.inflate(R.layout.dialog_employee, null)
        val id = view.findViewById<EditText>(R.id.employeeId)
        val name = view.findViewById<EditText>(R.id.employeeName)
        if (employee != null) {
            id.setText(employee.employeeId)
            id.isEnabled = false
            name.setText(employee.employeeName)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (employee == null) "新增人员" else "修改姓名")
            .setView(view)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val employeeId = id.text.toString().trim()
                val employeeName = name.text.toString().trim()
                if (employeeId.isEmpty()) {
                    id.error = "请输入工号"
                    return@setOnClickListener
                }
                if (employeeName.isEmpty()) {
                    name.error = "请输入姓名"
                    return@setOnClickListener
                }
                save.isEnabled = false
                lifecycleScope.launch {
                    try {
                        val saved = if (employee == null) {
                            dao.addOrdinaryEmployee(employeeId, employeeName)
                        } else {
                            dao.updateOrdinaryName(employee.employeeId, employeeName) == 1
                        }
                        if (saved) {
                            dialog.dismiss()
                            toast("保存成功")
                            loadEmployees()
                        } else if (employee == null) {
                            id.error = "工号已存在"
                        } else {
                            dialog.dismiss()
                            toast("人员不存在或已成为管理员，无法修改")
                            loadEmployees()
                        }
                    } catch (e: Exception) {
                        reportError("保存人员失败", e)
                    } finally {
                        save.isEnabled = true
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmDelete(employee: EmployeeEntity) {
        AlertDialog.Builder(this)
            .setTitle("删除人员")
            .setMessage("确定删除 ${employee.employeeName}（${employee.employeeId}）？已有巡检记录不会删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    try {
                        val deleted = dao.deleteOrdinaryEmployee(employee.employeeId)
                        toast(if (deleted == 1) "删除成功" else "人员不存在或已成为管理员，无法删除")
                        loadEmployees()
                    } catch (e: Exception) {
                        reportError("删除人员失败", e)
                    }
                }
            }
            .show()
    }

    private fun reportError(message: String, e: Exception) {
        if (e is CancellationException) throw e
        Log.e("EmployeeManagement", message, e)
        toast("$message：${e.localizedMessage ?: "请重试"}")
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
