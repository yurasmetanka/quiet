package app.quiet.launcher.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import androidx.core.text.util.LocalePreferences
import app.quiet.launcher.ConfigProvider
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
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Where the weather and the sun times are for. */
data class Place(val lat: Double, val lon: Double, val city: String)

/** The weather line is hidden once the data is this old (DESIGN §10). */
const val WEATHER_MAX_AGE_MS = 3 * 3600_000L
private const val REFRESH_MS = 30 * 60_000L
private const val RETRY_MS = 5 * 60_000L

fun Weather.isFresh(now: Long): Boolean = now - fetchedAtMillis < WEATHER_MAX_AGE_MS

/** "3°", "−1°": with a real minus sign, as in the design. */
fun degrees(t: Int): String = if (t < 0) "\u2212${-t}°" else "$t°"

/**
 * Weather from Open-Meteo (free, no key). The place is, in order: `CITY` from the config, the TV's last known location
 * when the app may already read it (it never asks), the main city of the TV's time zone. Plain HttpURLConnection +
 * org.json.
 */
class WeatherRepository(private val context: Context) {
    private val _place = MutableStateFlow<Place?>(null)
    /** Null until the first successful look-up. */
    val place: StateFlow<Place?> = _place.asStateFlow()

    /** Cities already looked up, by [geocodeUrl]. */
    private val cities = HashMap<String, Place>()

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
        val p = locate()
        _place.value = p
        val fahrenheit = LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT
        parseForecast(JSONObject(get(forecastUrl(p, fahrenheit))), p.city, System.currentTimeMillis())
    }

    private fun locate(): Place {
        ConfigProvider.secret(context, "CITY")?.let { return city(it, zone = null) }
        val zone = TimeZone.getDefault().id
        return deviceLocation() ?: city(zoneCity(zone), zone)
    }

    private fun city(name: String, zone: String?): Place {
        val url = geocodeUrl(name)
        return cities.getOrPut(url) { parseCity(JSONObject(get(url)), zone) ?: throw IOException("no such city: $name") }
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
        return Place(loc.latitude, loc.longitude, cityAt(loc.latitude, loc.longitude) ?: zoneCity(TimeZone.getDefault().id))
    }

    @Suppress("DEPRECATION") // the callback version needs API 33
    private fun cityAt(lat: Double, lon: Double): String? = if (!Geocoder.isPresent()) null else runCatching {
        Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull()?.locality
    }.getOrNull()?.takeIf { it.isNotBlank() }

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

/** "America/New_York" -> "New York". */
internal fun zoneCity(zone: String): String = zone.substringAfterLast('/').replace('_', ' ')

internal fun geocodeUrl(city: String): String =
    "https://geocoding-api.open-meteo.com/v1/search?count=10&language=en&format=json&name=" + URLEncoder.encode(city, "UTF-8")

/**
 * Reads Open-Meteo's answer to [geocodeUrl]: the best match, or with a [zone] the best match in that time zone (there's
 * a Warsaw in Indiana too). Null when there is none.
 */
internal fun parseCity(json: JSONObject, zone: String?): Place? {
    val results = json.optJSONArray("results") ?: return null
    return (0 until results.length()).map { results.getJSONObject(it) }
        .firstOrNull { zone == null || it.optString("timezone") == zone }
        ?.let { Place(it.getDouble("latitude"), it.getDouble("longitude"), it.getString("name")) }
}

/** Current temperature and weather code, plus 2 days of hourly temperatures for tonight's low. Times in unix seconds. */
internal fun forecastUrl(p: Place, fahrenheit: Boolean): String = String.format(
    Locale.US,
    "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
        "&current=temperature_2m,weather_code&hourly=temperature_2m&forecast_days=2&timezone=auto&timeformat=unixtime",
    p.lat, p.lon,
) + if (fahrenheit) "&temperature_unit=fahrenheit" else ""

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
        temperature = current.getDouble("temperature_2m").roundToInt(),
        condition = wmoCondition(current.getInt("weather_code")),
        city = city,
        tonightLow = low.roundToInt(),
        fetchedAtMillis = fetchedAt,
    )
}

/**
 * Lowest of [hours] (unix seconds to degrees) during tonight, 18:00 to 08:00 local time at the place ([utcOffset] seconds):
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
