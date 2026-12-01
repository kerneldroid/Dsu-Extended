package com.dsu.extended.service

import com.dsu.extended.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.dsu.extended.IPrivilegedService

object PrivilegedProvider {

    private val tag = this.javaClass.simpleName

    var connection = Connection()

    suspend fun run(
        onFail: () -> Unit = {},
        onConnected: suspend IPrivilegedService.() -> Unit,
    ) {
        if (isConnected()) {
            val initialService = connection.SERVICE
            if (initialService != null) {
                onConnected(initialService)
                return
            }
        }
        var timeout = 0
        while (!isConnected()) {
            timeout += 1000
            if (timeout > 20000) {
                AppLogger.e(tag, "Privileged service unavailable", null, "timeoutMs" to timeout)
                onFail()
                return
            }
            delay(1000)
            AppLogger.d(tag, "Waiting privileged service", "elapsedSeconds" to (timeout / 1000))
        }

        val connectedService = connection.SERVICE
        if (connectedService == null) {
            AppLogger.e(tag, "Privileged service disconnected before use")
            onFail()
            return
        }
        AppLogger.i(tag, "Privileged service connected", "uid" to connectedService.uid)
        onConnected(connectedService)
    }

    // Blocking
    fun getService(): IPrivilegedService {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            "getService() must not be called from the main thread"
        }
        var timeout = 0
        while (!isConnected()) {
            timeout += 500
            if (timeout > 20000) {
                throw IllegalStateException("Privileged service unavailable after ${timeout / 1000}s")
            }
            Thread.sleep(500)
        }
        return this.connection.SERVICE
            ?: throw IllegalStateException("Privileged service is no longer available")
    }

    // Blocking
    fun isRoot(): Boolean {
        return this.getService().uid == 0
    }

    fun isConnected(): Boolean {
        val service = this.connection.SERVICE ?: return false
        return runCatching { service.asBinder()?.isBinderAlive == true }.getOrDefault(false)
    }
}
