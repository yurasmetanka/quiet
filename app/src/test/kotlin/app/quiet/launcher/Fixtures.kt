package app.quiet.launcher

import android.content.ComponentName
import android.graphics.Bitmap
import app.quiet.launcher.data.AppEntry
import app.quiet.launcher.data.ContinueItem
import app.quiet.launcher.data.HaEntity
import app.quiet.launcher.data.InputStatus
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.data.NowPlaying
import app.quiet.launcher.data.Room
import app.quiet.launcher.data.TvChoice
import app.quiet.launcher.data.TvInput
import app.quiet.launcher.data.TvOption
import app.quiet.launcher.data.TvSetting
import app.quiet.launcher.data.Weather

/** The placeholder content of the design mocks (docs/design/screens). */
object Fixtures {
    val appNames = listOf(
        "Apple TV", "BBC iPlayer", "Chrome", "Crunchyroll", "Disney+", "Files", "Google Play Store", "HBO Max",
        "Jellyfin", "Kodi", "Max", "MUBI", "Netflix", "Plex", "Prime Video", "Settings", "SkyShowtime", "Spotify",
        "Steam Link", "TIDAL", "Twitch", "VLC", "YouTube", "YouTube Music",
    )
    val apps = appNames.map { AppEntry("pkg.${it.lowercase().filter(Char::isLetter)}", it, ComponentName("pkg", "A")) }
    val favourites = listOf("Netflix", "YouTube", "Plex", "Spotify", "Prime Video", "Max").map { n -> apps.first { it.label == n }.packageName }

    val weather = Weather(3, "Light snow", "Warsaw", -1, System.currentTimeMillis())
    val cont = listOf(
        ContinueItem("The Long Winter", "23 min left · Netflix · S2 E4", 0.6f, "pkg.netflix", null),
        ContinueItem("Northern Line", "38 min left · Max · S1 E7", 0.35f, "pkg.max", null),
        ContinueItem("Salt & Iron", "21 min left · Prime Video · Film", 0.8f, "pkg.primevideo", null),
        ContinueItem("Halcyon", "48 min left · Plex · S3 E1", 0.15f, "pkg.plex", null),
    )
    val playing = NowPlaying("Spotify", "Ashen Light", "Vesper Hall", true, 108_000, 252_000)

    private fun options(vararg labels: String) = labels.map { TvOption(it, emptyList()) }
    val tv = mapOf(
        TvSetting.SoundOutput to TvChoice("Soundbar", options("TV speakers", "Soundbar", "Headphones"), 1),
        TvSetting.PictureMode to TvChoice(
            "Filmmaker",
            options("AI", "Personal", "Vivid", "Natural", "Standard", "Movie", "Filmmaker", "Game", "Monitor", "ISF day", "ISF night"),
            6,
        ),
        TvSetting.Ambilight to TvChoice("Follow video", options("Off", "Follow video", "Follow audio", "Lounge light"), 1),
        TvSetting.SleepTimer to TvChoice("Off", options("Off", "15 min", "30 min", "60 min", "90 min"), 0),
    )
    val inputs = listOf(
        TvInput("hdmi1", "PlayStation 5", "HDMI 1", InputStatus.Ready),
        TvInput("hdmi2", "Desk PC", "HDMI 2", InputStatus.NoSignal),
        TvInput("hdmi3", "HDMI 3", "HDMI 3", InputStatus.Empty),
    )

    /** The mock's Living room: a dimmable light at 40%, an on/off lamp, a heater at 21°, three scenes. */
    val room = Room(
        listOf(
            HaEntity("light.ceiling", "Ceiling lights", "on", brightness = 102, dimmable = true),
            HaEntity("light.desk_lamp", "Desk lamp", "on"),
            HaEntity("climate.heater", "Heater", "heat", target = 21.0, current = 21.2, min = 7.0, max = 30.0),
            HaEntity("scene.movie_night", "Movie night", "unknown"),
            HaEntity("scene.evening", "Evening", "unknown"),
            HaEntity("scene.all_off", "All off", "unknown"),
        ),
        insideC = 21.2,
    )

    /** Colour from what's on: banners and the album in the mock's colours (tokens.json → glow → dark examples). */
    val bannerColours = mapOf(
        "pkg.netflix" to 0xFFA02028.toInt(), // netflixRed
        "pkg.plex" to 0xFFCC8C28.toInt(), // plexAmber
        "pkg.youtube" to 0xFFD02424.toInt(),
        "pkg.spotify" to 0xFF1DB954.toInt(),
        "pkg.primevideo" to 0xFF1A98FF.toInt(),
        "pkg.max" to 0xFF4A2CF5.toInt(),
    )
    const val ALBUM_VIOLET = 0xFF7048A0.toInt() // albumViolet

    /** A small bitmap of one colour, as art. */
    fun art(rgb: Int): Bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(rgb) }

    fun fill(m: LauncherModel) {
        m.apps.setApps(apps)
        m.prefs.update { it.copy(favourites = favourites) }
        m.weather.value = weather
        m.continueWatching.value = cont
        m.nowPlaying.value = playing
        m.tv.value = tv
        m.inputs.value = inputs
        m.wifi.value = "Home_5G"
        m.livingRoom.value = LivingRoom.Ready(room)
    }
}
