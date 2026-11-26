package com.zero.freeze

import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Shizuku UserService：由 Shizuku 以 shell 身份实例化（需无参构造函数）。
 * 实现 IShellService.Stub，客户端通过 binder 调用 exec() 执行 shell 命令。
 */
class ShellService : IShellService.Stub() {

    override fun exec(command: String): String = runShell(command)

    override fun destroy() {
        // Shizuku 销毁服务时调用（保留）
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
                    while (line != null) {
                        sb.append(line).append('\n')
                        line = r.readLine()
                    }
                }
                p.waitFor()
                sb.toString().trim()
            } catch (e: Exception) {
                "ERR: ${e.message}"
            }
        }
    }
}
