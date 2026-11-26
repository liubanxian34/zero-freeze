package com.zero.freeze

import android.app.AlertDialog
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private data class AppItem(val label: String, val pkg: String, var frozen: Boolean)

    private val apps = mutableListOf<AppItem>()
    private lateinit var adapter: AppAdapter
    private lateinit var tvStatus: TextView
    private var shellService: IShellService? = null

    private val permissionCode = 100

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(this, ShellService::class.java.name)
    )
        .daemon(false)
        .version(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            shellService = IShellService.Stub.asInterface(service)
            runOnUiThread { reload() }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            shellService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUI())

        adapter = AppAdapter()
        findViewById<ListView>(android.R.id.list).adapter = adapter
        findViewById<View>(R.id.btn_freeze_all).setOnClickListener { batch(true) }
        findViewById<View>(R.id.btn_unfreeze_all).setOnClickListener { batch(false) }
        findViewById<View>(R.id.btn_refresh).setOnClickListener { reload() }

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        checkPermission()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread {
            tvStatus.text = "Shizuku 未运行：请先安装并启动 Shizuku（通过无线调试授权）"
        }
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == permissionCode) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                runOnUiThread { bindShell() }
            } else {
                runOnUiThread { tvStatus.text = "未获得 Shizuku 授权" }
            }
        }
    }

    private fun checkPermission() {
        runOnUiThread {
            when {
                !Shizuku.pingBinder() -> tvStatus.text = "Shizuku 未运行：请安装并启动 Shizuku（无线调试授权）"
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> {
                    tvStatus.text = "需要授权，请点击授权"
                    Shizuku.requestPermission(permissionCode)
                }
                else -> bindShell()
            }
        }
    }

    private fun bindShell() {
        tvStatus.text = "正在连接…"
        try {
            if (shellService == null) {
                Shizuku.bindUserService(userServiceArgs, connection)
            } else {
                reload()
            }
        } catch (e: Exception) {
            tvStatus.text = "连接失败：${e.message}"
        }
    }

    private fun shizukuReady(): Boolean =
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    private fun exec(vararg cmds: String): String {
        if (!shizukuReady()) return "ERR: Shizuku 未就绪"
        val svc = shellService ?: return "ERR: 服务未连接"
        return try {
            svc.exec(cmds.joinToString("\n") + "\nexit\n")
        } catch (e: Exception) {
            "ERR: ${e.message}"
        }
    }

    private fun frozenSet(): Set<String> {
        val out = exec("pm list packages -d")
        return out.lineSequence()
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:") }
            .toHashSet()
    }

    private fun reload() {
        if (!shizukuReady()) { checkPermission(); return }
        Thread {
            val pm = packageManager
            val frozen = frozenSet()
            val self = packageName
            val items = pm.getInstalledApplications(0)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                .filterNot { it.packageName == self }
                .map {
                    AppItem(
                        label = pm.getApplicationLabel(it).toString(),
                        pkg = it.packageName,
                        frozen = it.packageName in frozen
                    )
                }
                .sortedBy { it.label }
            runOnUiThread {
                apps.clear()
                apps.addAll(items)
                adapter.notifyDataSetChanged()
                val f = items.count { it.frozen }
                tvStatus.text = "共 ${items.size} 个应用，已冻结 $f 个"
            }
        }.start()
    }

    private fun batch(freeze: Boolean) {
        if (!shizukuReady()) { checkPermission(); return }
        AlertDialog.Builder(this)
            .setTitle(if (freeze) "一键冻结" else "一键解冻")
            .setMessage("确定要${if (freeze) "冻结" else "解冻"}全部 ${apps.size} 个应用吗？")
            .setPositiveButton("确定") { _, _ ->
                Thread {
                    val cmds = apps.map {
                        if (freeze) "pm disable-user --user 0 ${it.pkg}"
                        else "pm enable ${it.pkg}"
                    }
                    exec(*cmds.toTypedArray())
                    runOnUiThread { reload() }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toggle(item: AppItem) {
        if (!shizukuReady()) { checkPermission(); return }
        Thread {
            if (item.frozen) exec("pm enable ${item.pkg}")
            else exec("pm disable-user --user 0 ${item.pkg}")
            runOnUiThread { reload() }
        }.start()
    }

    private fun showActions(item: AppItem) {
        val options = arrayOf(
            if (item.frozen) "解冻" else "冻结",
            "停止运行",
            "限制后台自启",
            "取消"
        )
        AlertDialog.Builder(this)
            .setTitle(item.label)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> toggle(item)
                    1 -> Thread {
                        exec("am force-stop ${item.pkg}")
                        runOnUiThread { toast("已停止 ${item.label}") }
                    }.start()
                    2 -> Thread {
                        exec("cmd appops set ${item.pkg} RUN_IN_BACKGROUND ignore")
                        runOnUiThread { toast("已限制后台：${item.label}") }
                    }.start()
                }
            }
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = apps.size
        override fun getItem(position: Int) = apps[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = apps[position]
            val row = convertView ?: run {
                val l = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                }
                val name = TextView(this@MainActivity).apply {
                    textSize = 16f
                    setTextColor(0xFF111111.toInt())
                }
                val pkg = TextView(this@MainActivity).apply {
                    textSize = 12f
                    setTextColor(0xFF888888.toInt())
                }
                val badge = TextView(this@MainActivity).apply { textSize = 12f }
                l.addView(name)
                l.addView(pkg)
                l.addView(badge)
                l.tag = Triple(name, pkg, badge)
                l
            }
            @Suppress("UNCHECKED_CAST")
            val (name, pkg, badge) = row.tag as Triple<TextView, TextView, TextView>
            name.text = item.label
            pkg.text = item.pkg
            if (item.frozen) {
                badge.text = "❄ 已冻结"
                badge.setTextColor(0xFF1976D2.toInt())
            } else {
                badge.text = "运行中"
                badge.setTextColor(0xFF2E7D32.toInt())
            }
            row.setOnClickListener { showActions(item) }
            return row
        }
    }

    private fun buildUI(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvStatus = TextView(this).apply {
            text = "正在连接 Shizuku…"
            setPadding(dp(16), dp(12), dp(16), dp(4))
            textSize = 13f
            setTextColor(0xFF555555.toInt())
            id = R.id.tv_status
        }
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        fun makeBtn(txt: String, id: Int): Button = Button(this).apply {
            text = txt
            this.id = id
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btns.addView(makeBtn("全冻结", R.id.btn_freeze_all))
        btns.addView(makeBtn("全解冻", R.id.btn_unfreeze_all))
        btns.addView(makeBtn("刷新", R.id.btn_refresh))
        val list = ListView(this).apply { id = android.R.id.list }
        root.addView(tvStatus)
        root.addView(btns)
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        try { Shizuku.unbindUserService(userServiceArgs, connection, true) } catch (_: Exception) {}
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        super.onDestroy()
    }
}
