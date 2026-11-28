package com.edgedeck.app.ui.format

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun bytes() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("999 B", formatBytes(999))
        assertEquals("1.00 KB", formatBytes(1000))
        assertEquals("1.23 GB", formatBytes(1_234_567_890))
        assertEquals("12.3 GB", formatBytes(12_345_678_901))
        assertEquals("532 MB", formatBytes(532_000_000))
        assertEquals("1.00 GB", formatBytes(999_999_999))
        assertEquals("-1.50 MB", formatBytes(-1_500_000))
    }

    @Test fun kilobytesUse1024() {
        assertEquals("1.02 KB", formatKilobytes(1))
        assertEquals("1.05 MB", formatKilobytes(1024))
    }

    @Test fun millis() {
        assertEquals("0 ms", formatMs(0))
        assertEquals("850 ms", formatMs(850))
        assertEquals("1.23 s", formatMs(1234))
        assertEquals("59.99 s", formatMs(59_990))
        assertEquals("2 min 05 s", formatMs(125_000))
    }

    @Test fun seconds() {
        assertEquals("842 ms", formatSeconds(0.842))
        assertEquals("3.50 s", formatSeconds(3.5))
    }

    @Test fun tokPerSec() {
        assertEquals("12.3 tok/s", formatTokPerSec(12.345))
        assertEquals("0.5 tok/s", formatTokPerSec(0.5))
        assertEquals("1234 tok/s", formatTokPerSec(1234.4))
    }

    @Test fun misc() {
        assertEquals("1,234", formatCount(1234))
        assertEquals("36.6 °C", formatCelsius(36.56f))
        assertEquals("0.42", formatHeadroom(0.4213f))
        assertEquals("Yes", formatYesNo(true))
        assertEquals("2026-11-27 00:00:00", formatTimestamp(1_795_737_600_000, ZoneOffset.UTC))
    }

    @Test fun metricFormatAdaptersAcceptBoxedNumbers() {
        assertEquals("850 ms", MetricFormat.Millis(850L))
        assertEquals("850 ms", MetricFormat.Millis(850))
        assertEquals("1.00 KB", MetricFormat.Bytes(1000))
        assertEquals("No", MetricFormat.YesNo(false))
    }
}
