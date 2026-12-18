package app.quiet.launcher.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Where the weather and the sun times are for. */
data class Place(val lat: Double, val lon: Double, val city: String) {
    companion object {
        /** your city, used when the TV has no location (CONTEXT.md). */
        val Warsaw = Place(52.23, 21.01, "Warsaw")
    }
}

/** The weather line is hidden once the data is this old (DESIGN §10). */
const val WEATHER_MAX_AGE_MS = 3 * 3600_000L
private const val REFRESH_MS = 30 * 60_000L
private const val RETRY_MS = 5 * 60_000L

fun Weather.isFresh(now: Long): Boolean = now - fetchedAtMillis < WEATHER_MAX_AGE_MS

/** "3°", "−1°": with a real minus sign, as in the design. */
fun degrees(c: Int): String = if (c < 0) "\u2212${-c}°" else "$c°"

/**
 * Weather from Open-Meteo (free, no key) for the TV's last known location when the app may already read it (it never
 * asks), else Warsaw. Plain HttpURLConnection + org.json.
 */
class WeatherRepository(private val context: Context) {
    private val _place = MutableStateFlow(Place.Warsaw)
    val place: StateFlow<Place> = _place.asStateFlow()

    /** Keeps [into] fresh until cancelled: every 30 min, retrying sooner after a failure (no network yet after boot). */
    suspend fun keepFresh(into: MutableStateFlow<Weather?>) {
        while (true) {
            val age = into.value?.let { System.currentTimeMillis() - it.fetchedAtMillis }
            if (age != null && age in 0 until REFRESH_MS) {
                delay(REFRESH_MS - age)
                continue
            }
            val w = try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // keep the old value; HomeScreen hides it once it's 3 h old
            }
            if (w != null) into.value = w else delay(RETRY_MS)
        }
    }

    private suspend fun fetch(): Weather = withContext(Dispatchers.IO) {
        val p = deviceLocation() ?: Place.Warsaw
        _place.value = p
        parseForecast(JSONObject(get(forecastUrl(p))), p.city, System.currentTimeMillis())
    }

    /** The TV's last known location, only if location is already allowed for this app. Null on most TVs. */
    @SuppressLint("MissingPermission")
    private fun deviceLocation(): Place? {
        val granted = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (granted != PackageManager.PERMISSION_GRANTED) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val loc = lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time } ?: return null
        return Place(loc.latitude, loc.longitude, cityAt(loc.latitude, loc.longitude) ?: timeZoneCity())
    }

    @Suppress("DEPRECATION") // the callback version needs API 33
    private fun cityAt(lat: Double, lon: Double): String? = if (!Geocoder.isPresent()) null else runCatching {
        Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull()?.locality
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** "Europe/Warsaw" -> "Warsaw". */
    private fun timeZoneCity() = TimeZone.getDefault().id.substringAfterLast('/').replace('_', ' ')

    private fun get(url: String): String {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            if (c.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** Current temperature and weather code, plus 2 days of hourly temperatures for tonight's low. Times in unix seconds. */
internal fun forecastUrl(p: Place): String = String.format(
    Locale.US,
    "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
        "&current=temperature_2m,weather_code&hourly=temperature_2m&forecast_days=2&timezone=auto&timeformat=unixtime",
    p.lat, p.lon,
)

/** Reads Open-Meteo's answer to [forecastUrl]. Throws when something the weather line shows is missing. */
internal fun parseForecast(json: JSONObject, city: String, fetchedAt: Long): Weather {
    val current = json.getJSONObject("current")
    val hourly = json.getJSONObject("hourly")
    val times = hourly.getJSONArray("time")
    val temps = hourly.getJSONArray("temperature_2m")
    val hours = (0 until minOf(times.length(), temps.length()))
        .map { times.getLong(it) to temps.optDouble(it) }
        .filter { !it.second.isNaN() }
    val low = tonightLow(hours, current.getLong("time"), json.getInt("utc_offset_seconds"))
        ?: throw JSONException("no hourly temperatures for tonight")
    return Weather(
        temperatureC = current.getDouble("temperature_2m").roundToInt(),
        condition = wmoCondition(current.getInt("weather_code")),
        city = city,
        tonightLowC = low.roundToInt(),
        fetchedAtMillis = fetchedAt,
    )
}

/**
 * Lowest of [hours] (unix seconds to °C) during tonight, 18:00 to 08:00 local time at the place ([utcOffset] seconds):
 * the night we're in, or the coming one during the day. Hours already past don't count.
 */
internal fun tonightLow(hours: List<Pair<Long, Double>>, now: Long, utcOffset: Int): Double? {
    val offset = ZoneOffset.ofTotalSeconds(utcOffset)
    val local = LocalDateTime.ofEpochSecond(now, 0, offset)
    val evening = (if (local.hour < 8) local.toLocalDate().minusDays(1) else local.toLocalDate()).atTime(18, 0)
    val from = maxOf(evening.toEpochSecond(offset), now - 3600)
    val to = evening.plusHours(14).toEpochSecond(offset)
    return hours.filter { it.first in from..to }.minOfOrNull { it.second }
}

/** WMO weather code (Open-Meteo's `weather_code`) in a few words, as on the weather line. "" when unknown. */
fun wmoCondition(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45 -> "Fog"
    48 -> "Freezing fog"
    51 -> "Light drizzle"
    53 -> "Drizzle"
    55 -> "Heavy drizzle"
    56, 57 -> "Freezing drizzle"
    61 -> "Light rain"
    63 -> "Rain"
    65 -> "Heavy rain"
    66, 67 -> "Freezing rain"
    71 -> "Light snow"
    73 -> "Snow"
    75 -> "Heavy snow"
    77 -> "Snow grains"
    80 -> "Light showers"
    81 -> "Showers"
    82 -> "Heavy showers"
    85 -> "Snow showers"
    86 -> "Heavy snow showers"
    95 -> "Thunderstorm"
    96, 99 -> "Thunderstorm with hail"
    else -> ""
}
