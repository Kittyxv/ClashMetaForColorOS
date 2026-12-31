package com.github.kr328.clash.service.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import com.github.kr328.clash.service.R
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date

/**
 * 诊断日志：把 VPN 服务 / 流体云的关键事件写入 `cacheDir/logs/clash-<毫秒时间戳>.log`。
 *
 * 行格式与内核日志一致（`毫秒:级别:内容`），应用内「日志」页会把它当成一份普通日志列出，
 * 可以直接打开、导出——不需要 root / adb。只在排查问题时有价值，单个文件最大 1MB。
 */
object VpnDebugLog {
    /**
     * 诊断日志总开关：默认关闭（不创建、不写入任何日志文件）。
     * 排查问题时改成 true 重新打包即可恢复全部诊断记录。
     */
    private const val ENABLED = false

    fun isEnabled(): Boolean = ENABLED

    private const val MAX_BYTES = 1024L * 1024L

    private var writer: BufferedWriter? = null
    private var file: File? = null

    /** 每次服务启动开启一份新日志（文件名即会话开始时间） */
    @Synchronized
    fun start(context: Context) {
        if (!ENABLED) return

        try {
            val dir = File(context.cacheDir, "logs").apply { mkdirs() }
            val f = File(dir, "clash-${System.currentTimeMillis()}.log")

            closeQuietly()

            file = f
            writer = BufferedWriter(FileWriter(f, true))

            log("vpn", "===== session start =====")
            logEnvironment(context)
            logPreviousExitReasons(context)
            logGoStderr(context)
        } catch (_: Throwable) {
            // 日志本身出错不能影响服务
        }
    }

    fun log(tag: String, message: String) {
        if (!ENABLED) return

        write("${System.currentTimeMillis()}:Info:[$tag] ${sanitize(message)}")
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        if (!ENABLED) return

        val stack = throwable?.let { android.util.Log.getStackTraceString(it) } ?: ""
        write("${System.currentTimeMillis()}:Error:[$tag] ${sanitize(message)} | ${sanitize(stack)}")
    }

    @Synchronized
    private fun write(line: String) {
        val w = writer ?: return

        try {
            val f = file
            if (f != null && f.length() > MAX_BYTES) return

            w.append(line).append('\n')
            w.flush()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun closeQuietly() {
        try {
            writer?.close()
        } catch (_: Throwable) {
        }
        writer = null
    }

    private fun sanitize(text: String): String =
        text.replace('\r', ' ').replace('\n', ' ').take(2000)

    private fun logEnvironment(context: Context) {
        try {
            val pm = context.getSystemService<PowerManager>()
            val ignoringBattery = pm?.isIgnoringBatteryOptimizations(context.packageName)
            val nm = context.getSystemService<NotificationManager>()
            val notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()

            var promotedAllowed = "n/a"
            if (Build.VERSION.SDK_INT >= 36) {
                promotedAllowed = try {
                    nm?.canPostPromotedNotifications()?.toString() ?: "null"
                } catch (t: Throwable) {
                    "err:${t.javaClass.simpleName}"
                }
            }

            val liveChannelImportance = try {
                nm?.getNotificationChannel("fluid_cloud_live")?.importance?.toString() ?: "none"
            } catch (_: Throwable) {
                "n/a"
            }

            log(
                "env",
                "pkg=${context.packageName} device=${Build.MANUFACTURER} ${Build.MODEL} " +
                    "android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} " +
                    "display=${Build.DISPLAY} incremental=${Build.VERSION.INCREMENTAL} " +
                    "ignoringBatteryOptimization=$ignoringBattery notificationsEnabled=$notificationsEnabled " +
                    "canPostPromoted=$promotedAllowed fluidChannelImportance=$liveChannelImportance"
            )
        } catch (t: Throwable) {
            error("env", "logEnvironment failed", t)
        }
    }

    /**
     * 读取 Go 侧写到 `<cache>/logs/go-stderr.log` 的崩溃信息（panic / fatal error 全文 + goroutine 栈）。
     * Go 的 panic 走 fd 2，已在 native 的 coreInit 里重定向到这个文件；读完清空，避免下次重复。
     */
    private fun logGoStderr(context: Context) {
        try {
            val f = File(File(context.cacheDir, "logs"), "go-stderr.log")
            if (!f.exists() || f.length() == 0L) return

            val text = f.readText().take(20000)
            log("go-stderr", "go stderr captured (${f.length()} bytes):")
            text.lineSequence().take(400).forEach { log("go-stderr", it) }

            // 清空，保留文件（fd 2 还指着它），下次只看到新内容
            try {
                FileWriter(f, false).use { }
            } catch (_: Throwable) {
            }
        } catch (t: Throwable) {
            error("go-stderr", "read go stderr failed", t)
        }
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0

        while (total < limit) {
            val read = try {
                input.read(buffer, 0, minOf(buffer.size, limit - total))
            } catch (_: Throwable) {
                break
            }
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }

        return out.toByteArray()
    }

    /** 抽取 protobuf / 二进制里的可打印 ASCII 串（长度 >= 5），去重保序 */
    private fun extractPrintableStrings(bytes: ByteArray): List<String> {
        val result = ArrayList<String>()
        val seen = HashSet<String>()
        val current = StringBuilder()

        fun flush() {
            if (current.length >= 5) {
                val text = current.toString().trim()
                if (text.length >= 5 && seen.add(text)) result.add(text)
            }
            current.setLength(0)
        }

        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) {
                current.append(c.toChar())
            } else {
                flush()
            }
        }
        flush()

        return result
    }

    /**
     * 读取系统记录的「上一次进程退出原因」（Android 11+）：能区分
     * 被系统杀掉（REASON_LOW_MEMORY / REASON_USER_REQUESTED / REASON_SIGNALED status=9=SIGKILL…）
     * 与崩溃（REASON_CRASH / REASON_CRASH_NATIVE / REASON_SIGNALED status=11=SIGSEGV、6=SIGABRT…）。
     * 下次连接开始时把上次的退出记录写进新日志文件。
     */
    private fun logPreviousExitReasons(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return

        try {
            val am = context.getSystemService<ActivityManager>() ?: return
            val reasons = am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            val bgProcess = context.packageName + ":background"
            val format = SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)

            for (info in reasons) {
                val process = info.processName ?: continue
                if (process != bgProcess && process != context.packageName) continue

                log(
                    "exit",
                    "process=$process pid=${info.pid} time=${format.format(Date(info.timestamp))} " +
                        "reason=${reasonName(info.reason)}(${info.reason}) status=${info.status} " +
                        "importance=${info.importance} desc=${info.description ?: ""}"
                )

                try {
                    val trace = info.traceInputStream
                    if (trace != null) {
                        trace.use { input ->
                            // 退出记录里的 trace 是 protobuf 二进制（tombstone），整段转文本没意义，
                            // 抽其中的可打印字符串：线程名、so 名、符号名、错误信息都在里面
                            val bytes = readLimited(input, 256 * 1024)
                            val strings = extractPrintableStrings(bytes)
                            log("exit-trace", "trace bytes=${bytes.size} strings=${strings.size}")
                            strings.take(160).forEach { log("exit-trace", it) }
                        }
                    }
                } catch (t: Throwable) {
                    error("exit-trace", "read trace failed", t)
                }
            }
        } catch (t: Throwable) {
            error("exit", "read exit reasons failed", t)
        }
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_UNKNOWN -> "REASON_UNKNOWN"
        ApplicationExitInfo.REASON_EXIT_SELF -> "REASON_EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "REASON_SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "REASON_LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "REASON_CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "REASON_CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "REASON_ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "REASON_INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "REASON_PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "REASON_EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "REASON_USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "REASON_USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "REASON_DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "REASON_OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "REASON_FREEZER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "REASON_PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "REASON_PACKAGE_UPDATED"
        else -> "REASON_$reason"
    }

    /** 供心跳使用：当前进程重要度 + 应用当前还挂在系统里的通知 id 列表 */
    fun processState(context: Context): String {
        return try {
            val am = context.getSystemService<ActivityManager>()
            val myPid = android.os.Process.myPid()
            val importance = am?.runningAppProcesses
                ?.firstOrNull { it.pid == myPid }
                ?.importance
                ?.toString() ?: "?"

            val nm = context.getSystemService<NotificationManager>()
            val active = try {
                nm?.activeNotifications
                    ?.joinToString(",") { it.id.toString() }
                    ?.ifEmpty { "none" } ?: "?"
            } catch (_: Throwable) {
                "?"
            }

            "importance=$importance active=[$active]"
        } catch (_: Throwable) {
            "?"
        }
    }
}
