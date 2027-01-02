package io.github.ryanwang2333.rw_player

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class CrashRecord(
    val timestamp: String,
    val threadName: String,
    val appVersion: String,
    val deviceInfo: String,
    val summary: String,
    val stackTrace: String,
)

/**
 * 轻量本地崩溃日志记录器（零第三方依赖、纯本地 `filesDir/last_crash.txt`）：
 * - 在 `Application.onCreate()` 幂等安装 `UncaughtExceptionHandler`；
 * - 捕获后同步落盘（截断至 16 KB），随后原样委托给系统默认 handler，绝不吞掉崩溃；
 * - 诊断页可直接查看上次闪退摘要与堆栈，便于电视未开 ADB 时排查。
 */
object RwCrashLog {
    private const val FILE_NAME = "last_crash.txt"
    private const val MAX_STACK_CHARS = 12_000
    private val installed = AtomicBoolean(false)

    private const val KEY_TIME = "time="
    private const val KEY_THREAD = "thread="
    private const val KEY_VERSION = "version="
    private const val KEY_DEVICE = "device="
    private const val KEY_SUMMARY = "summary="
    private const val TRACE_SEPARATOR = "---TRACE---"

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                writeCrash(appContext, thread, throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun formatCrashReport(
        timestamp: String,
        threadName: String,
        appVersion: String,
        deviceInfo: String,
        summary: String,
        stackTrace: String,
    ): String {
        val cleanStack = stackTrace.take(MAX_STACK_CHARS)
        return buildString {
            appendLine("$KEY_TIME${timestamp.replace('\n', ' ')}")
            appendLine("$KEY_THREAD${threadName.replace('\n', ' ')}")
            appendLine("$KEY_VERSION${appVersion.replace('\n', ' ')}")
            appendLine("$KEY_DEVICE${deviceInfo.replace('\n', ' ')}")
            appendLine("$KEY_SUMMARY${summary.replace('\n', ' ')}")
            appendLine(TRACE_SEPARATOR)
            append(cleanStack)
        }
    }

    fun parseCrashReport(raw: String): CrashRecord? {
        if (raw.isBlank()) return null
        val sepIdx = raw.indexOf(TRACE_SEPARATOR)
        val header = if (sepIdx >= 0) raw.substring(0, sepIdx) else raw
        val trace = if (sepIdx >= 0) raw.substring(sepIdx + TRACE_SEPARATOR.length).trim() else ""
        var time = ""
        var thread = ""
        var version = ""
        var device = ""
        var summary = ""
        for (line in header.lineSequence()) {
            when {
                line.startsWith(KEY_TIME) -> time = line.removePrefix(KEY_TIME).trim()
                line.startsWith(KEY_THREAD) -> thread = line.removePrefix(KEY_THREAD).trim()
                line.startsWith(KEY_VERSION) -> version = line.removePrefix(KEY_VERSION).trim()
                line.startsWith(KEY_DEVICE) -> device = line.removePrefix(KEY_DEVICE).trim()
                line.startsWith(KEY_SUMMARY) -> summary = line.removePrefix(KEY_SUMMARY).trim()
            }
        }
        if (summary.isBlank() && trace.isBlank()) return null
        return CrashRecord(
            timestamp = time.ifBlank { "未知时间" },
            threadName = thread.ifBlank { "unknown" },
            appVersion = version.ifBlank { "unknown" },
            deviceInfo = device,
            summary = summary.ifBlank { trace.lineSequence().firstOrNull().orEmpty() },
            stackTrace = trace,
        )
    }

    private fun writeCrash(context: Context, thread: Thread, throwable: Throwable) {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version = runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName.orEmpty()} (${if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode})"
        }.getOrDefault("unknown")
        val device = "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val topFrame = throwable.stackTrace.firstOrNull()
            ?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }.orEmpty()
        val summary = "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}" +
            if (topFrame.isNotEmpty()) " @ $topFrame" else ""
        val content = formatCrashReport(
            timestamp = ts,
            threadName = thread.name,
            appVersion = version,
            deviceInfo = device,
            summary = summary,
            stackTrace = sw.toString(),
        )
        val target = File(context.filesDir, FILE_NAME)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun readLastCrash(context: Context): CrashRecord? = runCatching {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.isFile || file.length() == 0L) return null
        parseCrashReport(file.readText(Charsets.UTF_8))
    }.getOrNull()

    fun clearLastCrash(context: Context) {
        runCatching {
            File(context.filesDir, FILE_NAME).delete()
            File(context.filesDir, "$FILE_NAME.tmp").delete()
        }
    }
}
