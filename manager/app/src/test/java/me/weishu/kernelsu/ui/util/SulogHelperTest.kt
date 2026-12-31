package me.weishu.kernelsu.ui.util

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class SulogHelperTest {
    @Test
    fun parsesUnixAndLegacyTimestampsTogether() {
        val unix = parseSulogLine(
            "ts_ns=1767225600000000000 type=dropped clock=realtime",
            zoneId = ZoneOffset.UTC,
        )
        val legacy = parseSulogLine(
            "ts_ns=2000000000 type=sucompat",
            currentTimeMillis = 1767225603000L,
            uptimeMillis = 5000L,
            zoneId = ZoneOffset.UTC,
        )

        assertEquals("2026-01-01 00:00:00", unix.timestampText)
        assertEquals(unix.timestampText, legacy.timestampText)
    }
}
