package app.quiet.launcher

import app.quiet.launcher.data.Place
import app.quiet.launcher.data.WEATHER_MAX_AGE_MS
import app.quiet.launcher.data.Weather
import app.quiet.launcher.data.degrees
import app.quiet.launcher.data.forecastUrl
import app.quiet.launcher.data.geocodeUrl
import app.quiet.launcher.data.isFresh
import app.quiet.launcher.data.parseCity
import app.quiet.launcher.data.parseForecast
import app.quiet.launcher.data.tonightLow
import app.quiet.launcher.data.wmoCondition
import app.quiet.launcher.data.zoneCity
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** Weather line data (DESIGN §6.1, §10). Robolectric only for the platform's org.json. */
@RunWith(RobolectricTestRunner::class)
class WeatherTest {
    private val cet = 3600
    /** 2026-12-18 00:00 in Warsaw, the first hour Open-Meteo returns for that day. */
    private val midnight = 1797548400L
    private fun at(hour: Int, minute: Int = 0) = midnight + hour * 3600L + minute * 60L

    /** 48 hourly temperatures from [midnight], 2 °C unless overridden (index = hours since midnight). */
    private fun hours(vararg overrides: Pair<Int, Double>): List<Pair<Long, Double>> {
        val o = overrides.toMap()
        return (0 until 48).map { at(it) to (o[it] ?: 2.0) }
    }

    @Test fun wmoCodesAsShortWords() {
        assertEquals("Clear", wmoCondition(0))
        assertEquals("Partly cloudy", wmoCondition(2))
        assertEquals("Overcast", wmoCondition(3))
        assertEquals("Fog", wmoCondition(45))
        assertEquals("Light drizzle", wmoCondition(51))
        assertEquals("Rain", wmoCondition(63))
        assertEquals("Freezing rain", wmoCondition(67))
        assertEquals("Light snow", wmoCondition(71))
        assertEquals("Heavy snow", wmoCondition(75))
        assertEquals("Showers", wmoCondition(81))
        assertEquals("Snow showers", wmoCondition(85))
        assertEquals("Thunderstorm", wmoCondition(95))
        assertEquals("Thunderstorm with hail", wmoCondition(99))
        assertEquals("", wmoCondition(42)) // not a code Open-Meteo uses: the weather line leaves it out
    }

    @Test fun degreesUseARealMinusSign() {
        assertEquals("3°", degrees(3))
        assertEquals("0°", degrees(0))
        assertEquals("\u22121°", degrees(-1))
    }

    @Test fun hiddenOnceThreeHoursOld() {
        val w = Weather(3, "Light snow", "Warsaw", -1, fetchedAtMillis = 1_000_000)
        assertTrue(w.isFresh(1_000_000))
        assertTrue(w.isFresh(1_000_000 + WEATHER_MAX_AGE_MS - 1))
        assertFalse(w.isFresh(1_000_000 + WEATHER_MAX_AGE_MS))
        assertEquals(3 * 3600_000L, WEATHER_MAX_AGE_MS)
    }

    @Test fun tonightDuringTheDayIsTheComingNight() {
        // 05:00 today is colder but already past; 20:00 tomorrow is colder but another night.
        val h = hours(5 to -5.0, 17 to -4.0, 19 to 0.5, 28 to -1.2, 33 to -3.0, 44 to -8.0)
        assertEquals(-1.2, tonightLow(h, at(14), cet)!!, 0.0)
    }

    @Test fun afterMidnightTonightIsTheNightWeAreIn() {
        val h = hours(5 to -5.0, 9 to -6.0, 28 to -9.0)
        assertEquals(-5.0, tonightLow(h, at(2, 30), cet)!!, 0.0)
    }

    @Test fun lateEveningSkipsHoursAlreadyPast() {
        val h = hours(19 to -7.0, 23 to -1.0, 30 to -2.0)
        assertEquals(-2.0, tonightLow(h, at(22, 30), cet)!!, 0.0)
    }

    @Test fun noHoursForTonight() {
        assertEquals(null, tonightLow(emptyList(), at(14), cet))
    }

    @Test fun parsesOpenMeteo() {
        val h = hours(28 to -0.6)
        val json = JSONObject()
            .put("utc_offset_seconds", cet)
            .put("timezone", "Europe/Warsaw")
            .put("current", JSONObject().put("time", at(4, 15)).put("interval", 900).put("temperature_2m", 0.3).put("weather_code", 71))
            .put(
                "hourly",
                JSONObject()
                    .put("time", JSONArray(h.map { it.first }))
                    .put("temperature_2m", JSONArray(h.map { it.second }).put(6, JSONObject.NULL)),
            )
        assertEquals(
            Weather(temperature = 0, condition = "Light snow", city = "Warsaw", tonightLow = 2, fetchedAtMillis = 42),
            parseForecast(json, "Warsaw", 42),
        )
        // During the day the low is the coming night's.
        json.getJSONObject("current").put("time", at(13))
        assertEquals(-1, parseForecast(json, "Warsaw", 42).tonightLow)
    }

    @Test(expected = JSONException::class) fun incompleteAnswerFails() {
        parseForecast(JSONObject().put("current", JSONObject()), "Warsaw", 0)
    }

    @Test fun urlUsesDotDecimalsWhateverTheLocale() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("pl-PL"))
            val url = forecastUrl(Place(52.23, 21.01, "Warsaw"), fahrenheit = false)
            assertTrue(url, url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=52.23&longitude=21.01&"))
            assertTrue(url, "current=temperature_2m,weather_code" in url && "timeformat=unixtime" in url)
            assertFalse(url, "temperature_unit" in url)
            assertTrue("temperature_unit=fahrenheit" in forecastUrl(Place(52.23, 21.01, "Warsaw"), fahrenheit = true))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun placeFromTheTimeZone() {
        assertEquals("Warsaw", zoneCity("Europe/Warsaw"))
        assertEquals("New York", zoneCity("America/New_York"))
        assertEquals("Buenos Aires", zoneCity("America/Argentina/Buenos_Aires"))
        assertTrue(geocodeUrl("Kraków & co"), geocodeUrl("Kraków & co").endsWith("&name=Krak%C3%B3w+%26+co"))
        fun city(zone: String, lat: Double) = JSONObject().put("name", "Warsaw").put("latitude", lat).put("longitude", 21.0).put("timezone", zone)
        val answer = JSONObject().put("results", JSONArray().put(city("America/Indiana/Indianapolis", 41.2)).put(city("Europe/Warsaw", 52.2)))
        assertEquals(Place(52.2, 21.0, "Warsaw"), parseCity(answer, "Europe/Warsaw"))
        assertEquals(Place(41.2, 21.0, "Warsaw"), parseCity(answer, null)) // a CITY from the config: the best match
        assertEquals(null, parseCity(answer, "Asia/Tokyo"))
        assertEquals(null, parseCity(JSONObject(), "Etc/UTC")) // nothing found: no weather line
    }
}
