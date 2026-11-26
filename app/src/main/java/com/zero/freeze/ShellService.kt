package com.zero.freeze

import android.content.Intent
import android.os.IBinder
import rikka.shizuku.ShizukuUserService
import java.io.BufferedReader
import java.io.InputStreamReader

class ShellService : ShizukuUserService() {

    private val binder = object : IShellService.Stub() {
        override fun exec(command: String): String {
            return runShell(command)
        }

        override fun destroy() {
            // Shizuku 要求实现 destroy，用于服务销毁
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
    }

    companion object {
        fun runShell(cmd: String): String {
            return try {
                val p = ProcessBuilder("sh", "-c", cmd)
                    .redirectErrorStream(true)
                    .start()
                val sb = StringBuilder()
                BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                    var line: String? = r.readLine()
                    while (line != null) { sb.append(line).append('\n'); line = r.readLine() }
                }
                p.waitFor()
                sb.toString().trim()
            } catch (e: Exception) {
                "ERR: ${e.message}"
            }
        }
    }
}
