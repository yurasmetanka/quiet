package app.quiet.launcher.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { Automatic, Light, Dark }

/** User settings. Defaults are the spec's first-launch values (DESIGN §10). */
data class Settings(
    val theme: ThemeMode = ThemeMode.Automatic,
    val colourFromWhatsOn: Boolean = false,
    /** Minutes; 0 = off. Options: 0, 1, 2, 5, 10. */
    val dimAfterMinutes: Int = 2,
    /** Pinned favourites, in order. Null = none pinned yet: show the first 5 apps; empty = all removed (DESIGN §10). */
    val favourites: List<String>? = null,
    /** Last Controls category id, remembered across restarts (DESIGN §3). */
    val lastCategory: String? = null,
)

/** SharedPreferences-backed settings, exposed as a StateFlow. Small on purpose. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("quiet", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun read() = Settings(
        theme = runCatching { ThemeMode.valueOf(sp.getString("theme", null)!!) }.getOrDefault(ThemeMode.Automatic),
        colourFromWhatsOn = sp.getBoolean("glow", false),
        dimAfterMinutes = sp.getInt("dim", 2),
        // Every name ends with a comma, so "," is "all removed"; "" is "none pinned yet", as older versions stored it.
        favourites = sp.getString("favourites", null)?.ifEmpty { null }?.split(',')?.filter { it.isNotBlank() },
        lastCategory = sp.getString("category", null),
    )

    fun update(f: (Settings) -> Settings) {
        val s = f(_settings.value)
        _settings.value = s
        sp.edit()
            .putString("theme", s.theme.name)
            .putBoolean("glow", s.colourFromWhatsOn)
            .putInt("dim", s.dimAfterMinutes)
            .putString("favourites", s.favourites?.joinToString(",", postfix = ","))
            .putString("category", s.lastCategory)
            .apply()
    }

    fun toggleFavourite(pkg: String): Boolean {
        var added = false
        update { s ->
            val favs = s.favourites.orEmpty()
            added = pkg !in favs
            s.copy(favourites = if (added) favs + pkg else favs - pkg)
        }
        return added
    }
}
