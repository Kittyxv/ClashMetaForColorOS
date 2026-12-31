package com.github.kr328.clash.log

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 服务进程（`:background`）意外死亡时，把系统 logcat 里属于本应用的崩溃信息
 * （Go panic、AndroidRuntime 堆栈等）写进 `cacheDir/logs/clash-<毫秒>.log`，
 * 应用内「日志」页可直接查看、导出——即使进程是被直接杀掉的也能留下线索。
 */
object ServiceDeathLog {
    private var lastDump = 0L

    fun dump(context: Context) {
        // 诊断日志总开关关闭时不再自动落盘（开关在 VpnDebugLog.ENABLED）
        if (!com.github.kr328.clash.service.util.VpnDebugLog.isEnabled()) return

        val now = System.currentTimeMillis()

        synchronized(this) {
            if (now - lastDump < 3_000L) return
            lastDump = now
        }

        // 放到后台线程：onServiceDisconnected 在主线程上，logcat 执行可能几百毫秒
        Thread {
            try {
                val output = SystemLogcat.dumpCrash()
                val dir = File(context.cacheDir, "logs").apply { mkdirs() }
                val file = File(dir, "clash-$now.log")
                val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(now))

                BufferedWriter(FileWriter(file, true)).use { writer ->
                    writer.appendLine("$now:Error:[dead] :background process died at $time; logcat dump follows")

                    if (output.isBlank()) {
                        writer.appendLine("$now:Info:[dead] (logcat dump empty)")
                    } else {
                        output.lineSequence().take(600).forEach { line ->
                            writer.appendLine("$now:Info:[dead] ${line.replace('\n', ' ').take(1000)}")
                        }
                    }

                    writer.flush()
                }
            } catch (_: Throwable) {
            }
        }.apply { name = "service-death-log" }.start()
    }
}
