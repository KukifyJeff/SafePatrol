package com.kukifyjeff.safepatrol.ui.admin

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.appbar.MaterialToolbar
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.ui.route.RouteSelectActivity

class AdminActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_admin)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.adminRoot)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        findViewById<MaterialToolbar>(R.id.adminToolbar).setNavigationOnClickListener {
            startActivity(Intent(this, RouteSelectActivity::class.java))
            finish()
        }

        val employees = findViewById<View>(R.id.itemEmployees)
        val database = findViewById<View>(R.id.itemDbUpdate)
        setItem(employees, "人员", "人员管理", "查询、新增、修改和删除普通人员")
        setItem(database, "数据", "数据库更新", "导入、校验并替换数据库")
        employees.setOnClickListener { startActivity(Intent(this, EmployeeManagementActivity::class.java)) }
        database.setOnClickListener { startActivity(Intent(this, DBUpdateActivity::class.java)) }

        @Suppress("DEPRECATION")
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.tvVersion).text = "SafePatrol  ·  $version"
    }

    private fun setItem(view: View, icon: String, title: String, subtitle: String) {
        view.findViewById<TextView>(R.id.tvItemIcon).text = icon
        view.findViewById<TextView>(R.id.tvTitle).text = title
        view.findViewById<TextView>(R.id.tvSubtitle).text = subtitle
        view.isFocusable = true
    }
}
