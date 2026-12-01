package com.dsu.extended.installer.privileged

import com.dsu.extended.model.LogSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LogcatDiagnosticTest {

    @Test
    fun parseLogLineExtractsSeverityTagAndMessage() {
        val entry = LogcatDiagnostic.parseLogLine("E/gsid: Failed to allocate partition", nowMillis = 1234L)
        assertEquals(LogSeverity.ERROR, entry.severity)
        assertEquals("gsid", entry.tag)
        assertEquals("Failed to allocate partition", entry.message)
        assertEquals("logcat", entry.source)
        assertEquals(1234L, entry.timestamp)
    }

    @Test
    fun parseLogLineFallsBackToRawForUnstructuredLines() {
        val entry = LogcatDiagnostic.parseLogLine("plain kernel message", nowMillis = 99L)
        assertEquals(LogSeverity.INFO, entry.severity)
        assertEquals("raw", entry.tag)
        assertEquals("plain kernel message", entry.message)
        assertEquals("raw", entry.source)
    }

    @Test
    fun parseProgressHandlesValidZeroAndOverflowFractions() {
        val valid = LogcatDiagnostic.parseProgress(
            "I/DynSystemInstallationService: IN_PROGRESS progress: 500/1000 partition name: system_a",
        )
        assertNotNull(valid)
        assertEquals(0.5f, valid!!.first, 0.0001f)
        assertEquals("system_a", valid.second)

        val clamped = LogcatDiagnostic.parseProgress(
            "I/DynSystemInstallationService: IN_PROGRESS progress: 1500/1000 partition name: userdata",
        )
        assertNotNull(clamped)
        assertEquals(1.0f, clamped!!.first, 0.0001f)

        val zeroTotal = LogcatDiagnostic.parseProgress(
            "I/DynSystemInstallationService: IN_PROGRESS progress: 100/0 partition name: system",
        )
        assertNull(zeroTotal)

        assertNull(LogcatDiagnostic.parseProgress("I/gsid: unrelated line"))
    }
}
