package com.dsu.extended.core

import android.content.Context
import android.os.PowerManager
import com.dsu.extended.IPrivilegedService
import com.dsu.extended.service.PrivilegedProvider
import com.dsu.extended.util.AppLogger
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object DsuRebootManager {
    private const val TAG = "DsuRebootManager"

    enum class Result {
        REQUESTED,
        STICKY,
        UNKNOWN,
        FAILED,
    }

    suspend fun rebootToDsu(context: Context, riskConfirmed: Boolean = false): Result =
        withContext(Dispatchers.IO) {
            val service = PrivilegedProvider.connection.SERVICE
            val root = runCatching { Shell.getShell().isRoot }.getOrDefault(false)
            if (service == null && !root) return@withContext Result.FAILED

            if (!riskConfirmed) {
                readBootMode(service, root).warning()?.let { return@withContext it }
            }

            ensureActive()
            val armedByService = runCatching { service?.setEnable(true, true) == true }.getOrDefault(false)
            if (!armedByService && (!root || !rootCommand("gsi_tool enable -s"))) {
                return@withContext Result.FAILED
            }

            var rebootRequested = false
            try {
                val armedMode = readBootMode(service, root)
                if (armedMode == DsuBootMode.DISABLED) return@withContext Result.FAILED
                if (!riskConfirmed) armedMode.warning()?.let { return@withContext it }

                ensureActive()
                rebootRequested = requestReboot(context, root)
                if (rebootRequested) Result.REQUESTED else Result.FAILED
            } finally {
                if (!rebootRequested) {
                    val disabled = armedByService &&
                        runCatching { service?.setEnable(false, true) == true }.getOrDefault(false)
                    if (!disabled && !(root && rootCommand("gsi_tool disable"))) {
                        AppLogger.w(TAG, "Could not disarm the DSU after an aborted reboot request")
                    }
                }
            }
        }

    private fun DsuBootMode.warning(): Result? = when (this) {
        DsuBootMode.STICKY -> Result.STICKY
        DsuBootMode.UNKNOWN -> Result.UNKNOWN
        DsuBootMode.DISABLED, DsuBootMode.ONE_SHOT -> null
    }

    private fun readBootMode(service: IPrivilegedService?, root: Boolean): DsuBootMode {
        val mode = DsuBootMode.readMetadata()
        if (mode != DsuBootMode.UNKNOWN) return mode

        val privilegedMode = runCatching {
            service?.dsuBootMode?.let(DsuBootMode::valueOf)
        }.getOrNull()
        if (privilegedMode != null && privilegedMode != DsuBootMode.UNKNOWN) return privilegedMode
        if (!root) return DsuBootMode.UNKNOWN

        return runCatching {
            val directory = DsuBootMode.METADATA_DIRECTORY
            val result = Shell.cmd("cat $directory/install_status && printf '\\n' && ls -1a $directory").exec()
            if (!result.isSuccess) return DsuBootMode.UNKNOWN
            DsuBootMode.fromMetadata(result.out.firstOrNull().orEmpty(), result.out.drop(1))
        }.getOrDefault(DsuBootMode.UNKNOWN)
    }

    private fun requestReboot(context: Context, root: Boolean): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        if (power != null && runCatching { power.reboot("dsu") }.isSuccess) return true
        return root && rootCommand("svc power reboot || reboot")
    }

    private fun rootCommand(command: String): Boolean = runCatching {
        val shell = Shell.getShell()
        shell.isRoot && shell.newJob().add(command).exec().isSuccess
    }.getOrDefault(false)
}
