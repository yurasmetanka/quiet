package app.quiet.launcher.data

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * True while the sun is up at [lat], [lon] (degrees, east positive): NOAA's solar position equations
 * (gml.noaa.gov/grad/solcalc/solareqns.PDF), within a minute or two of published sunrise and sunset times.
 * Drives the Automatic theme (DESIGN §9.7). Works offline and handles polar day and night.
 */
fun isDaytime(epochMillis: Long, lat: Double, lon: Double): Boolean {
    val t = Instant.ofEpochMilli(epochMillis).atOffset(ZoneOffset.UTC)
    val hours = t.hour + t.minute / 60.0 + t.second / 3600.0
    val daysInYear = if (t.toLocalDate().isLeapYear) 366 else 365
    val g = 2 * PI / daysInYear * (t.dayOfYear - 1 + (hours - 12) / 24) // fractional year, radians
    val eqTimeMin = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
    val declination = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) +
        0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
    val hourAngle = Math.toRadians((hours * 60 + eqTimeMin + 4 * lon) / 4 - 180)
    val phi = Math.toRadians(lat)
    val cosZenith = sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)
    // 90.833°: the sun's upper edge on the horizon, with atmospheric refraction (NOAA's sunrise/sunset zenith).
    return cosZenith > cos(Math.toRadians(90.833))
}
