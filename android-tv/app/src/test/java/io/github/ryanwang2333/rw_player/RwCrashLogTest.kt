package io.github.ryanwang2333.rw_player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RwCrashLogTest {
    @Test
    fun formatAndParseRoundTrip() {
        val raw = RwCrashLog.formatCrashReport(
            timestamp = "2027-01-01 00:10:00",
            threadName = "main",
            appVersion = "0.3.8-tv (10)",
            deviceInfo = "Xiaomi TV / Android 11 (API 30)",
            summary = "OutOfMemoryError: Failed to allocate @ RwPgsSubtitleParser.parse:694",
            stackTrace = "java.lang.OutOfMemoryError: Failed to allocate\n\tat a.b.c(Source.kt:1)",
        )
        val parsed = RwCrashLog.parseCrashReport(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals("2027-01-01 00:10:00", parsed.timestamp)
        assertEquals("main", parsed.threadName)
        assertEquals("0.3.8-tv (10)", parsed.appVersion)
        assertEquals("Xiaomi TV / Android 11 (API 30)", parsed.deviceInfo)
        assertTrue(parsed.summary.contains("OutOfMemoryError"))
        assertTrue(parsed.stackTrace.contains("a.b.c(Source.kt:1)"))
    }

    @Test
    fun parseBlankReturnsNull() {
        assertNull(RwCrashLog.parseCrashReport(""))
        assertNull(RwCrashLog.parseCrashReport("   \n  "))
    }
}
