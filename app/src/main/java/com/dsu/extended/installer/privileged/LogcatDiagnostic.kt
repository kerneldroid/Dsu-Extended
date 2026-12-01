package com.dsu.extended.installer.privileged

import android.os.Build
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import com.dsu.extended.model.DiagnosticReport
import com.dsu.extended.model.ErrorAnalysis
import com.dsu.extended.model.ErrorSeverity
import com.dsu.extended.model.GsiInfo
import com.dsu.extended.model.InstallationInfo
import com.dsu.extended.model.LogEntry
import com.dsu.extended.model.LogSeverity
import com.dsu.extended.preparation.InstallationStep
import com.dsu.extended.util.CmdRunner
import com.dsu.extended.util.GsiLogFilter

class LogcatDiagnostic(
    private val onInstallationError: (error: InstallationStep, errorInfo: String) -> Unit,
    private val onStepUpdate: (step: InstallationStep) -> Unit,
    private val onInstallationProgressUpdate: (progress: Float, partition: String) -> Unit,
    private val onInstallationSuccess: () -> Unit,
    private val onLogLineReceived: () -> Unit,
    private val onDiagnosticReportGenerated: ((DiagnosticReport) -> Unit)? = null,
) {

    private val tag = this.javaClass.simpleName
    private val lock = Any()
    private val logChunks = ArrayDeque<String>()
    val logs: String
        get() = synchronized(lock) { logChunks.joinToString(separator = "") }
    val isLogging = AtomicBoolean(false)
    @Volatile
    var shouldLogEverything = false

    // Enhanced logging features
    private val logEntries = mutableListOf<LogEntry>()
    @Volatile
    private var currentGsiInfo: GsiInfo? = null
    @Volatile
    private var installationStartTime: Long = 0
    @Volatile
    private var lastErrorAnalysis: ErrorAnalysis? = null

    internal companion object {
        const val MAX_RETAINED_LOG_CHUNKS = 2000
        const val MAX_RETAINED_LOG_ENTRIES = 5000
        val LOGCAT_PATTERN = Regex("^([VDIWEF])/([^:]+):\\s*(.+)$")
        val PROGRESS_PATTERN = Regex("(progress: )([\\d+/]+)")
        val PARTITION_PATTERN = Regex("(partition name: ([a-z+_]+))")
        private val dateFormat =
            ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

        fun parseLogLine(line: String, nowMillis: Long = System.currentTimeMillis()): LogEntry {
            val match = LOGCAT_PATTERN.find(line)
            return if (match != null) {
                val (severityStr, logTag, message) = match.destructured
                val severity = when (severityStr) {
                    "V" -> LogSeverity.VERBOSE
                    "D" -> LogSeverity.DEBUG
                    "I" -> LogSeverity.INFO
                    "W" -> LogSeverity.WARNING
                    "E" -> LogSeverity.ERROR
                    "F" -> LogSeverity.FATAL
                    else -> LogSeverity.INFO
                }
                LogEntry(
                    timestamp = nowMillis,
                    severity = severity,
                    tag = logTag.trim(),
                    message = message,
                    source = "logcat",
                )
            } else {
                LogEntry(
                    timestamp = nowMillis,
                    severity = LogSeverity.INFO,
                    tag = "raw",
                    message = line,
                    source = "raw",
                )
            }
        }

        fun parseProgress(line: String): Pair<Float, String>? {
            val progressMatch = PROGRESS_PATTERN.find(line) ?: return null
            val partitionMatch = PARTITION_PATTERN.find(line) ?: return null
            val parts = progressMatch.groupValues[2].split("/")
            if (parts.size != 2) return null
            val done = parts[0].toFloatOrNull() ?: return null
            val total = parts[1].toFloatOrNull() ?: return null
            if (total <= 0f) return null
            return (done / total).coerceIn(0f, 1f) to partitionMatch.groupValues[2]
        }
    }

    fun setGsiInfo(gsiInfo: GsiInfo) {
        currentGsiInfo = gsiInfo
    }

    fun startLogging(prependString: String) {
        if (isLogging.get()) {
            destroy()
        }
        synchronized(lock) {
            logChunks.clear()
            logEntries.clear()
        }
        isLogging.set(true)
        installationStartTime = System.currentTimeMillis()

        Log.d(tag, "startLogging(), logEverything: $shouldLogEverything, isLogging: ${isLogging.get()}")
        CmdRunner.run("logcat -b main,system,crash -c")

        val logCmd =
            if (shouldLogEverything) {
                "logcat -b all"
            } else {
                "logcat -b main,system,crash -v tag " +
                    "gsid:V *:S " +
                    "DynamicSystemService:V *:S " +
                    "DynamicSystemInstallationService:V *:S " +
                    "DynSystemInstallationService:V *:S " +
                    "init:V *:S vold:V *:S"
            }

        CmdRunner.runReadEachLine(logCmd) { line ->
            if (!shouldLogEverything && !GsiLogFilter.shouldInclude(line)) {
                return@runReadEachLine
            }

            if (!isLogging.get()) {
                return@runReadEachLine
            }

            val logEntry = parseLogLine(line)
            val formattedLine = formatLogLine(logEntry)
            synchronized(lock) {
                if (logChunks.isEmpty()) {
                    logChunks.addLast(buildEnhancedHeader(prependString))
                }
                logEntries.add(logEntry)
                logChunks.addLast("$formattedLine\n")
                while (logChunks.size > MAX_RETAINED_LOG_CHUNKS) {
                    logChunks.removeFirst()
                }
                if (logEntries.size > MAX_RETAINED_LOG_ENTRIES) {
                    logEntries.subList(0, logEntries.size - MAX_RETAINED_LOG_ENTRIES).clear()
                }
            }
            onLogLineReceived()

            // Check for installation start
            if (line.contains("DynamicSystemService") && line.contains("startInstallation")) {
                onStepUpdate(InstallationStep.INSTALLING)
                onInstallationProgressUpdate(0F, "userdata")
                addInfoLog("Installation started", "DynamicSystemService")
            }

            // Enhanced error detection with detailed diagnostics
            processLogLine(line)
        }
    }

    private fun buildEnhancedHeader(prependString: String): String {
        val formatter = requireNotNull(dateFormat.get())
        return buildString {
            appendLine("===============================================================")
            appendLine("  DSU EXTENDED GSI INSTALLATION LOG v4.1")
            appendLine("===============================================================")
            appendLine()
            appendLine("Start time: ${formatter.format(Date(installationStartTime))}")
            appendLine("Filter: ${if (shouldLogEverything) "Unfiltered logcat" else "GSI/DSU tags only"}")
            appendLine()
            appendLine(prependString)
            appendLine()
            appendLine("===============================================================")
            appendLine(if (shouldLogEverything) "LIVE LOGCAT (UNFILTERED)" else "LIVE GSI LOGS")
            appendLine("===============================================================")
            appendLine()
        }
    }

    private fun formatLogLine(entry: LogEntry): String {
        val time = requireNotNull(dateFormat.get()).format(Date(entry.timestamp))
        return "${entry.severity.emoji} [$time] ${entry.tag}: ${entry.message}"
    }

    private fun appendChunk(chunk: String) {
        synchronized(lock) {
            logChunks.addLast(chunk)
            while (logChunks.size > MAX_RETAINED_LOG_CHUNKS) {
                logChunks.removeFirst()
            }
        }
    }

    private fun addInfoLog(message: String, source: String) {
        val entry = LogEntry(
            timestamp = System.currentTimeMillis(),
            severity = LogSeverity.INFO,
            tag = "DsuExtended",
            message = message,
            source = source,
        )
        synchronized(lock) {
            logEntries.add(entry)
            logChunks.addLast("${formatLogLine(entry)}\n")
        }
    }

    internal fun processLogLine(line: String) {
        // Already running DSU check
        if (line.contains("We are already running in DynamicSystem")) {
            handleError(
                InstallationStep.ERROR_ALREADY_RUNNING_DYN_OS,
                "Cannot install DSU while already running in DynamicSystem",
                ErrorSeverity.ERROR,
            )
            return
        }

        // External SD card allocation error (SELinux denial)
        if (line.contains("realpath failed") && line.contains("Permission denied")) {
            handleError(
                InstallationStep.ERROR_EXTERNAL_SDCARD_ALLOC,
                line,
                ErrorSeverity.ERROR,
                listOf(
                    "SELinux is blocking access to the SD card",
                    "gsid cannot allocate space on external storage",
                ),
                listOf(
                    "Enable the \"Unmount SD card\" option and retry",
                    "Install a Magisk module with sepolicy fixes",
                ),
            )
            return
        }

        // Storage threshold error
        if (line.contains("is below the minimum threshold of")) {
            handleError(
                InstallationStep.ERROR_NO_AVAIL_STORAGE,
                line,
                ErrorSeverity.ERROR,
                listOf("Not enough free storage space for DSU allocation"),
                listOf(
                    "Free up internal storage space",
                    "Remove unused apps and large files",
                ),
            )
            return
        }

        // F2FS path error
        if (line.contains("read failed") &&
            line.contains("No such file or directory") &&
            line.contains("f2fs")
        ) {
            handleError(
                InstallationStep.ERROR_F2FS_WRONG_PATH,
                line,
                ErrorSeverity.ERROR,
                listOf("Kernel registers f2fs as f2fs_dev instead of f2fs"),
                listOf(
                    if (Build.VERSION.SDK_INT >= 35) {
                        "Use a custom gsid build with the A15/A16 f2fs_dev fallback patch"
                    } else {
                        "Install a Magisk module providing a patched gsid binary"
                    },
                    "Use a kernel that registers f2fs under the standard sysfs path",
                ),
            )
            return
        }

        // SELinux block device error
        if (line.contains("Failed to get stat for block device") &&
            line.contains("Permission denied")
        ) {
            handleError(
                InstallationStep.ERROR_SELINUX,
                line,
                ErrorSeverity.ERROR,
                listOf("SELinux denied access to the block device"),
                listOf(
                    "Run: setenforce 0 (requires Root)",
                    "Install a Magisk module with sepolicy fixes",
                ),
            )
            return
        }

        // Extents fragmentation error (Android 10)
        if (line.contains("File is too fragmented") && line.contains("512")) {
            handleError(
                InstallationStep.ERROR_EXTENTS,
                line,
                ErrorSeverity.ERROR,
                listOf("Storage is too fragmented for DSU allocation"),
                listOf(
                    "Install a Magisk module that raises the extent limit",
                    "Free up space, reboot, and retry",
                ),
            )
            return
        }

        // Installation cancelled
        if (line.contains("NOT_STARTED")) {
            if (line.contains("INSTALL_CANCELLED")) {
                handleError(InstallationStep.ERROR_CANCELED, line, ErrorSeverity.WARNING)
            } else {
                handleError(InstallationStep.ERROR, line, ErrorSeverity.ERROR)
            }
            return
        }

        // AVB verification errors
        if (line.contains("avb_slot_verify") ||
            line.contains("dm-verity") ||
            (line.contains("Verification") && line.contains("failed"))
        ) {
            handleError(
                InstallationStep.ERROR_AVB_VERIFICATION,
                line,
                ErrorSeverity.CRITICAL,
                listOf(
                    "AVB (Android Verified Boot) verification failed",
                    "dm-verity is preventing the GSI from booting",
                ),
                listOf(
                    "Flash a vbmeta image with verification disabled",
                    "Run: fastboot flash vbmeta vbmeta_disabled.img --disable-verity --disable-verification",
                    "See: https://developer.android.com/topic/generic-system-image#flash-gsi",
                ),
            )
            return
        }

        // Kernel panic detection
        if (line.contains("kernel panic", ignoreCase = true) ||
            line.contains("Unable to handle kernel", ignoreCase = true)
        ) {
            handleError(
                InstallationStep.ERROR_KERNEL_MISMATCH,
                line,
                ErrorSeverity.CRITICAL,
                listOf(
                    "Kernel panic detected — the GSI may be incompatible",
                    "The GSI does not match the device kernel version",
                ),
                listOf(
                    "Try a different GSI build targeting your kernel version",
                    "Check GSI compatibility for your device",
                ),
            )
            return
        }

        // Vendor mismatch
        if (line.contains("vendor") &&
            (line.contains("mismatch") || line.contains("incompatible") || line.contains("failed"))
        ) {
            handleError(
                InstallationStep.ERROR_VENDOR_MISMATCH,
                line,
                ErrorSeverity.ERROR,
                listOf("Vendor partition is incompatible with this GSI"),
                listOf(
                    "Verify the GSI matches your vendor VNDK version",
                    "Try a GSI built for your device's Android version",
                ),
            )
            return
        }

        // Super partition errors
        if (line.contains("super") &&
            (line.contains("failed") || line.contains("error") || line.contains("cannot"))
        ) {
            handleError(
                InstallationStep.ERROR_SUPER_PARTITION,
                line,
                ErrorSeverity.ERROR,
                listOf("Super partition operation failed"),
                listOf(
                    "The device may not properly support dynamic partitions",
                    "Retry with more free internal storage",
                ),
            )
            return
        }

        // System server crash
        if (line.contains("system_server") &&
            (line.contains("crash") || line.contains("died") || line.contains("killed"))
        ) {
            handleError(
                InstallationStep.ERROR_SYSTEM_SERVER_CRASH,
                line,
                ErrorSeverity.ERROR,
                listOf("system_server crashed during boot"),
                listOf(
                    "This GSI may have compatibility issues with your device",
                    "Try a more stable GSI build",
                ),
            )
            return
        }

        // VNDK mismatch
        if (line.contains("VNDK") &&
            (line.contains("mismatch") || line.contains("version") || line.contains("incompatible"))
        ) {
            handleError(
                InstallationStep.ERROR_VNDK_MISMATCH,
                line,
                ErrorSeverity.ERROR,
                listOf("VNDK version mismatch detected"),
                listOf(
                    "Check your device VNDK version: getprop ro.vndk.version",
                    "Use a GSI matching your device's VNDK version",
                ),
            )
            return
        }

        // Progress tracking
        if (line.contains("IN_PROGRESS")) {
            val parsed = parseProgress(line)
            if (parsed != null) {
                onInstallationProgressUpdate(parsed.first, parsed.second)
            } else {
                onStepUpdate(InstallationStep.PROCESSING_LOG_READABLE)
            }
        }

        // Success detection
        if (line.contains("READY") && line.contains("INSTALL_COMPLETED")) {
            addInfoLog("Installation completed successfully", "DynamicSystemService")
            generateFinalDiagnosticReport(true)
            onInstallationSuccess()
            destroy()
            return
        }

        // Android 10 specific handling
        if (line.contains("ACTION_CANCEL_INSTALL")) {
            handleError(InstallationStep.ERROR_CANCELED, line, ErrorSeverity.WARNING)
            return
        }

        if (line.contains("postStatus(): statusCode=2")) {
            onStepUpdate(InstallationStep.PROCESSING_LOG_READABLE)
        }

        if (line.contains("postStatus(): statusCode=3")) {
            addInfoLog("Installation completed successfully", "DynSystemInstallationService")
            generateFinalDiagnosticReport(true)
            onInstallationSuccess()
            destroy()
            return
        }

        if (line.contains("postStatus(): statusCode=1")) {
            handleError(InstallationStep.ERROR, line, ErrorSeverity.ERROR)
            return
        }
    }

    private fun handleError(
        step: InstallationStep,
        errorInfo: String,
        severity: ErrorSeverity,
        possibleCauses: List<String> = emptyList(),
        suggestions: List<String> = emptyList(),
    ) {
        val errorEntry = LogEntry(
            timestamp = System.currentTimeMillis(),
            severity = LogSeverity.ERROR,
            tag = "DsuExtended",
            message = "Error: ${step.name}",
            source = "error_handler",
        )
        synchronized(lock) {
            logEntries.add(errorEntry)
            logChunks.addLast("\n${formatLogLine(errorEntry)}\n")

            if (possibleCauses.isNotEmpty()) {
                logChunks.addLast("Possible causes:\n")
                possibleCauses.forEach { cause ->
                    logChunks.addLast("  - $cause\n")
                }
            }

            if (suggestions.isNotEmpty()) {
                logChunks.addLast("Suggestions:\n")
                suggestions.forEach { suggestion ->
                    logChunks.addLast("  - $suggestion\n")
                }
            }
        }

        lastErrorAnalysis = ErrorAnalysis(
            errorType = step.name,
            errorMessage = errorInfo,
            severity = severity,
            possibleCauses = possibleCauses,
        )

        generateFinalDiagnosticReport(false)
        onInstallationError(step, errorInfo)
        destroy()
    }

    private fun generateFinalDiagnosticReport(wasSuccessful: Boolean) {
        val installationInfo = InstallationInfo(
            startTime = installationStartTime,
            endTime = System.currentTimeMillis(),
            wasSuccessful = wasSuccessful,
        )

        val entriesSnapshot = synchronized(lock) { logEntries.toList() }
        val report = DiagnosticReport(
            gsiInfo = currentGsiInfo,
            installationInfo = installationInfo,
            logs = entriesSnapshot,
        )

        onDiagnosticReportGenerated?.invoke(report)

        val summary = buildString {
            appendLine()
            appendLine("===============================================================")
            appendLine("DIAGNOSTIC SUMMARY")
            appendLine("===============================================================")
            appendLine("Status: ${if (wasSuccessful) "SUCCESS" else "FAILED"}")
            appendLine("Duration: ${(System.currentTimeMillis() - installationStartTime) / 1000}s")
            if (!wasSuccessful && report.errorAnalysis != null) {
                appendLine("Error type: ${report.errorAnalysis.errorType}")
                appendLine("Severity: ${report.errorAnalysis.severity.name}")
            }
            if (report.suggestions.isNotEmpty()) {
                appendLine()
                appendLine("Suggestions:")
                report.suggestions.forEachIndexed { index, suggestion ->
                    appendLine("${index + 1}. $suggestion")
                }
            }
        }
        appendChunk(summary)
    }

    fun destroy() {
        CmdRunner.destroy()
        isLogging.set(false)
        Log.d(tag, "destroy(), isLogging: ${isLogging.get()}")
    }
}
