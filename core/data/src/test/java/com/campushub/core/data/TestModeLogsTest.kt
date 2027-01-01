package com.campushub.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TestModeLogsTest {
    @Test
    fun formatSizeKeepsBytesUnderOneKilobyte() {
        assertEquals("0 B", TestModeLogs.formatSize(0L))
        assertEquals("1023 B", TestModeLogs.formatSize(1023L))
    }

    @Test
    fun formatSizeUsesKilobytesAndMegabytes() {
        assertEquals("1.0 KB", TestModeLogs.formatSize(1024L))
        assertEquals("1.00 MB", TestModeLogs.formatSize(1024L * 1024L))
    }
}
