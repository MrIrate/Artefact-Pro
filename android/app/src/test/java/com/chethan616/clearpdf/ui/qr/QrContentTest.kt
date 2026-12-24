package com.chethan616.clearpdf.ui.qr

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QrContentTest {
    @Test fun allTypesEncodeAndEscapeTheirFields() {
        assertEquals("https://example.org/a", QrType.Link.encode(listOf("https://example.org/a")))
        assertEquals(" Hello 世界 ", QrType.Text.encode(listOf(" Hello 世界 ")))
        assertTrue(QrType.Contact.encode(listOf("Ada, Jr", "123", "", "")).contains("FN:Ada\\, Jr"))
        assertEquals("WIFI:T:WPA;S:Guest\\;2;P:p\\:q;;", QrType.Wifi.encode(listOf("Guest;2", "p:q")))
        assertEquals("WIFI:T:nopass;S:Guest;;", QrType.Wifi.encode(listOf("Guest","old"), "nopass"))
        assertEquals("mailto:a@example.org?subject=A%26B", QrType.Email.encode(listOf("a@example.org","A&B")))
        assertEquals("tel:+63123", QrType.Phone.encode(listOf("+63 123")))
        assertEquals("sms:123?body=a%20b", QrType.Sms.encode(listOf("123","a b")))
        assertEquals("geo:14.5,121.0", QrType.Location.encode(listOf("14.5","121")))
        assertTrue(QrType.Event.encode(listOf("Meet", "2026-12-10 12:00", "2026-12-10 13:00", "Room A"))
            .contains("DTSTART:20261210T120000"))
    }
    @Test fun invalidContentIsRejected() {
        assertTrue(runCatching { QrType.Link.encode(listOf("file:///tmp/file")) }.isFailure)
        assertTrue(runCatching { QrType.Location.encode(listOf("91","0")) }.isFailure)
        assertTrue(runCatching { QrType.Event.encode(listOf("Test","2026-01-01 10:00","2025-01-01 10:00","")) }.isFailure)
    }
}
