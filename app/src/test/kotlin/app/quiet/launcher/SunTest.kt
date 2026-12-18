package app.quiet.launcher

import app.quiet.launcher.data.isDaytime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Automatic theme: light from sunrise to sunset (DESIGN §9.7). Reference times for Warsaw (52.23, 21.01) from
 * Open-Meteo's archive, matching timeanddate.com: 21 Jun 2025 sunrise 04:14, sunset 21:01 CEST;
 * 21 Dec 2025 sunrise 07:43, sunset 15:25 CET. Checked 3 minutes either side.
 */
class SunTest {
    private fun warsaw(utc: String) = isDaytime(Instant.parse(utc).toEpochMilli(), 52.23, 21.01)

    @Test fun warsawMidsummer() {
        assertFalse(warsaw("2025-06-21T02:11:00Z"))
        assertTrue(warsaw("2025-06-21T02:17:00Z"))
        assertTrue(warsaw("2025-06-21T18:58:00Z"))
        assertFalse(warsaw("2025-06-21T19:04:00Z"))
    }

    @Test fun warsawMidwinter() {
        assertFalse(warsaw("2025-12-21T06:40:00Z"))
        assertTrue(warsaw("2025-12-21T06:46:00Z"))
        assertTrue(warsaw("2025-12-21T14:22:00Z"))
        assertFalse(warsaw("2025-12-21T14:28:00Z"))
    }

    @Test fun noonAndMidnight() {
        assertTrue(warsaw("2026-12-18T10:40:00Z"))
        assertFalse(warsaw("2026-12-18T23:00:00Z"))
    }

    @Test fun polarNightAndMidnightSun() {
        val (lat, lon) = 78.22 to 15.65 // Longyearbyen
        assertFalse(isDaytime(Instant.parse("2025-12-21T11:00:00Z").toEpochMilli(), lat, lon))
        assertTrue(isDaytime(Instant.parse("2025-06-21T23:00:00Z").toEpochMilli(), lat, lon))
    }
}
