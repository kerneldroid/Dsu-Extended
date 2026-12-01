package com.dsu.extended.util

import com.topjohnwu.superuser.Shell
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

object CmdRunner {

    private val activeProcesses = Collections.newSetFromMap(ConcurrentHashMap<Process, Boolean>())

    fun run(cmd: String): String {
        return if (runCatching { Shell.getShell().isRoot }.getOrDefault(false)) {
            Shell.cmd(cmd).exec().out.joinToString("\n")
        } else {
            runCommandSync(cmd)
        }
    }

    fun runReadEachLine(cmd: String, onReceive: (String) -> Unit) {
        val useRoot = runCatching { Shell.getShell().isRoot }.getOrDefault(false)
        Thread(
            {
                runCommandStreaming(cmd, useRoot, onReceive)
            },
            "dsu-cmd-stream",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun runCommandStreaming(cmd: String, useRoot: Boolean, onReceive: (String) -> Unit) {
        var process: Process? = null
        try {
            val argv = if (useRoot) {
                arrayOf("su", "-c", cmd)
            } else {
                arrayOf("/system/bin/sh", "-c", cmd)
            }
            process = ProcessBuilder(*argv)
                .redirectErrorStream(true)
                .start()
            activeProcesses.add(process)
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val value = line ?: continue
                    if (value.isNotEmpty()) {
                        onReceive(value)
                    }
                }
            }
            process.waitFor()
        } catch (e: Exception) {
            AppLogger.e("CmdRunner", "Error running command: $cmd", e)
        } finally {
            process?.let { p ->
                activeProcesses.remove(p)
                runCatching { p.destroy() }
            }
        }
    }

    private fun runCommandSync(cmd: String): String {
        val output = StringBuilder()
        var process: Process? = null
        try {
            process = ProcessBuilder("/system/bin/sh", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    line?.let { output.append(it).append('\n') }
                }
            }
            process.waitFor()
        } catch (e: Exception) {
            AppLogger.e("CmdRunner", "Error running sync command: $cmd", e)
        } finally {
            process?.let { runCatching { it.destroy() } }
        }
        return output.toString()
    }

    fun destroy() {
        val iterator = activeProcesses.iterator()
        while (iterator.hasNext()) {
            val process = iterator.next()
            runCatching { process.destroy() }
            iterator.remove()
        }
    }
}
