package com.dsu.extended.util

import android.content.Context
import com.dsu.extended.R
import com.topjohnwu.superuser.Shell
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StoredLogType(val slug: String) {
    INSTALLATION("installation"),
    AUTO_MODE("auto_mode"),
    GSI("gsi"),
    CAT("cat"),
    APP("app"),
    BOOT("boot"),
    OTHER("other");

    companion object {
        fun fromSlug(slug: String): StoredLogType {
            return entries.firstOrNull { it.slug == slug } ?: OTHER
        }
    }
}

data class StoredLogEntry(
    val filePath: String,
    val title: String,
    val type: StoredLogType,
    val createdAtMillis: Long,
    val sizeBytes: Long,
)

object LogsStore {
    private const val LOGS_DIR_NAME = "dsu_logs"
    private const val STDERR_PREFIX = "stderr:"
    private const val CMD_FAILED_PREFIX = "Command failed:"
    private val filePattern = Regex("^([a-z_]+)_([0-9]{8}_[0-9]{6})_(.+)\\.log$")
    private val timestampFileFormat = ThreadLocal.withInitial { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US) }

    private fun logsDir(context: Context): File {
        val dir = File(context.filesDir, LOGS_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    internal fun sanitizeTitle(raw: String): String {
        val safe = raw.replace("[\\\\/:*?\"<>|]".toRegex(), " ").trim()
        val compact = safe.replace("\\s+".toRegex(), "_")
        return compact.take(64).ifBlank { "log" }
    }

    fun writeLog(
        context: Context,
        type: StoredLogType,
        title: String,
        content: String,
    ): StoredLogEntry {
        val timestamp = requireNotNull(timestampFileFormat.get()).format(Date())
        val normalizedTitle = sanitizeTitle(title)
        val file = File(logsDir(context), "${type.slug}_${timestamp}_$normalizedTitle.log")
        file.writeText(content, Charsets.UTF_8)
        return parseFile(file)
    }

    fun readLog(filePath: String): String {
        return runCatching {
            File(filePath).readText(Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun deleteLog(filePath: String): Boolean {
        return runCatching { File(filePath).delete() }.getOrDefault(false)
    }

    fun renameLog(filePath: String, newTitle: String): StoredLogEntry? {
        val file = File(filePath)
        if (!file.exists()) {
            return null
        }
        val match = filePattern.matchEntire(file.name)
        val current = parseFile(file)
        val timestamp = match?.groupValues?.getOrNull(2)
            ?: requireNotNull(timestampFileFormat.get()).format(Date(current.createdAtMillis))
        val type = match?.groupValues?.getOrNull(1) ?: current.type.slug
        val renamed = File(file.parentFile, "${type}_${timestamp}_${sanitizeTitle(newTitle)}.log")
        if (renamed.absolutePath == file.absolutePath) {
            return current
        }
        val moved = runCatching { file.renameTo(renamed) }.getOrDefault(false)
        return if (moved) parseFile(renamed) else null
    }

    fun listLogs(context: Context): List<StoredLogEntry> {
        val dir = logsDir(context)
        val files = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "log" }
        return files
            .map { parseFile(it) }
            .sortedByDescending { it.createdAtMillis }
    }

    fun captureGsiLogs(context: Context): Result<StoredLogEntry> {
        return runCatching {
            val isRoot = runCatching { Shell.getShell().isRoot }.getOrDefault(false)
            val content = buildGsiSnapshotText(isRoot)
            writeLog(
                context = context,
                type = StoredLogType.GSI,
                title = context.getString(R.string.logs_title_gsi_snapshot),
                content = content,
            )
        }
    }

    private fun buildGsiSnapshotText(isRoot: Boolean): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val builder = StringBuilder()
        builder.appendLine("DSU Extended GSI Log Snapshot")
        builder.appendLine("generated_at=$now")
        builder.appendLine("filter=GSI/DSU lines only")
        builder.appendLine("root=$isRoot")
        builder.appendLine()
        builder.appendLine("=== GSI / DSU properties ===")
        listOf(
            "gsid.image_installed",
            "ro.gsid.image_running",
            "ro.boot.dynamic_partitions",
            "ro.boot.dynamic_partitions_retrofit",
            "ro.treble.enabled",
            "ro.vndk.version",
            "ro.product.cpu.abi",
            "ro.build.version.sdk",
        ).forEach { key ->
            builder.appendLine("$key=${runShell("getprop $key").trim()}")
        }

        builder.appendLine()
        builder.appendLine("=== logcat (filtered GSI/DSU lines) ===")
        val logcat = filteredOrError(
            runShell("logcat -d -b main,system,crash -v threadtime -t $MAX_LOGCAT_LINES"),
        )
        builder.appendLine(logcat.ifBlank { "(no GSI/DSU-related logcat lines)" })

        builder.appendLine()
        builder.appendLine("=== /data/gsi ===")
        if (isRoot) {
            builder.appendLine(runShell("ls -la /data/gsi 2>&1"))
            builder.appendLine(runShell("du -sh /data/gsi/* 2>&1 | tail -n 50"))
        } else {
            builder.appendLine("Root unavailable; skipped /data/gsi listing.")
        }

        builder.appendLine()
        builder.appendLine("=== dmesg (filtered, last $MAX_KERNEL_LINES lines) ===")
        if (isRoot) {
            val dmesg = filteredKernelOrError(
                runShell("dmesg -T 2>/dev/null | tail -n $MAX_KERNEL_LINES"),
            )
            builder.appendLine(dmesg.ifBlank { "(no GSI/DSU-related kernel log lines)" })
        } else {
            builder.appendLine("Root unavailable; skipped dmesg.")
        }

        builder.appendLine()
        builder.appendLine("=== /proc/last_kmsg (filtered) ===")
        if (isRoot) {
            val lastKmsg = filteredKernelOrError(
                runShell("cat /proc/last_kmsg 2>/dev/null | tail -n $MAX_KERNEL_LINES"),
            )
            builder.appendLine(lastKmsg.ifBlank { "(last_kmsg unavailable or no GSI/DSU lines)" })
        } else {
            builder.appendLine("Root unavailable; skipped last_kmsg.")
        }

        builder.appendLine()
        builder.appendLine("=== /sys/fs/pstore (filtered) ===")
        if (isRoot) {
            val pstore = filteredKernelOrError(
                runShell(
                    "if [ -d /sys/fs/pstore ]; then " +
                        "for f in /sys/fs/pstore/*; do " +
                        "[ -f \"${'$'}f\" ] && echo \"--- ${'$'}f ---\" && cat \"${'$'}f\" && echo; " +
                        "done; " +
                        "else echo \"pstore not available\"; fi",
                ),
            )
            builder.appendLine(pstore.ifBlank { "(no GSI/DSU lines in pstore)" })
        } else {
            builder.appendLine("Root unavailable; skipped pstore.")
        }

        builder.appendLine()
        builder.appendLine("=== App events (buffered) ===")
        builder.appendLine(AppLogger.dumpBufferedLogs().ifBlank { "(empty)" })
        return builder.toString()
    }

    private fun filteredOrError(raw: String): String {
        return if (raw.startsWith(STDERR_PREFIX) || raw.startsWith(CMD_FAILED_PREFIX)) {
            raw
        } else {
            GsiLogFilter.filter(raw)
        }
    }

    private fun filteredKernelOrError(raw: String): String {
        return if (raw.startsWith(STDERR_PREFIX) || raw.startsWith(CMD_FAILED_PREFIX)) {
            raw
        } else {
            GsiLogFilter.filterKernel(raw)
        }
    }

    private fun runShell(command: String): String {
        return runCatching {
            val result = Shell.cmd(command).exec()
            val out = result.out.joinToString("\n").trim()
            val err = result.err.joinToString("\n").trim()
            if (out.isNotBlank()) {
                out
            } else if (err.isNotBlank()) {
                "$STDERR_PREFIX\n$err"
            } else {
                "(empty)"
            }
        }.getOrElse {
            "$CMD_FAILED_PREFIX ${it.message}"
        }
    }

    private const val MAX_LOGCAT_LINES = 40000
    private const val MAX_KERNEL_LINES = 5000

    internal fun parseFile(file: File): StoredLogEntry {
        val match = filePattern.matchEntire(file.name)
        val parsedType = StoredLogType.fromSlug(match?.groupValues?.getOrNull(1).orEmpty())
        val parsedTitle = match?.groupValues?.getOrNull(3)?.replace('_', ' ') ?: file.nameWithoutExtension
        val parsedDate = match?.groupValues?.getOrNull(2)
        val createdAt = runCatching {
            if (parsedDate.isNullOrBlank()) {
                file.lastModified()
            } else {
                requireNotNull(timestampFileFormat.get()).parse(parsedDate)?.time ?: file.lastModified()
            }
        }.getOrDefault(file.lastModified())
        return StoredLogEntry(
            filePath = file.absolutePath,
            title = parsedTitle,
            type = parsedType,
            createdAtMillis = createdAt,
            sizeBytes = file.length(),
        )
    }
}
