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
    /** Pinned favourites, in order. Empty = show the first 5 apps (DESIGN §10). */
    val favourites: List<String> = emptyList(),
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
        favourites = sp.getString("favourites", "")!!.split(',').filter { it.isNotBlank() },
        lastCategory = sp.getString("category", null),
    )

    fun update(f: (Settings) -> Settings) {
        val s = f(_settings.value)
        _settings.value = s
        sp.edit()
            .putString("theme", s.theme.name)
            .putBoolean("glow", s.colourFromWhatsOn)
            .putInt("dim", s.dimAfterMinutes)
            .putString("favourites", s.favourites.joinToString(","))
            .putString("category", s.lastCategory)
            .apply()
    }

    fun toggleFavourite(pkg: String): Boolean {
        var added = false
        update { s ->
            if (pkg in s.favourites) s.copy(favourites = s.favourites - pkg)
            else { added = true; s.copy(favourites = s.favourites + pkg) }
        }
        return added
    }
}
