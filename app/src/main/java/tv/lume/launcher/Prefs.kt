package tv.lume.launcher

import android.content.Context

/** Films and apps, or apps alone. */
enum class HomeView { CINEMA, APPS }

/** Where titles come from. */
enum class Provider { CINEMETA, TMDB }

enum class Clock(val label: Int) { STACKED(R.string.clock_stacked), LINE(R.string.clock_line) }

enum class Visual(val label: Int) { NEON(R.string.visual_neon), MOON(R.string.visual_moon), ALCHEMY(R.string.visual_ribbons), AURORA(R.string.visual_lights), OFF(R.string.visual_off) }

/** What moves behind the clock. */
enum class Behind(val label: Int) { SILK(R.string.visual_ribbons), LIGHTS(R.string.visual_lights) }

/** Everything the user has chosen. Stored on the device only. */
class Prefs(context: Context) {
    /** [AUTO] follows the text size set in the TV's own settings. */
    enum class Size(val label: Int, val factor: Float?) { AUTO(R.string.size_auto, null), SMALL(R.string.size_small, 0.88f), NORMAL(R.string.size_normal, 1f), LARGE(R.string.size_large, 1.15f) }

    private val store = context.getSharedPreferences("lume", Context.MODE_PRIVATE)

    private inline fun <reified T : Enum<T>> read(key: String) = store.getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } }

    /** Written at once: the screen is often rebuilt right after and reads it back. */
    private fun write(key: String, value: String?) { store.edit().putString(key, value).commit() }

    /** Null until chosen on the first start. */
    var homeView: HomeView?
        get() = read<HomeView>("home_view")
        set(value) = write("home_view", value?.name)

    var style: Style
        get() = read<Style>("style") ?: Style.FLAT
        set(value) = write("style", value.name)

    /** A [Preset]'s name, or [Walls.PHOTO]. */
    var background: String
        get() = store.getString("background", null) ?: Preset.INK.name
        set(value) = write("background", value)

    /** The four colours worked out from the user's photo. */
    var photo: IntArray?
        get() = store.getString("photo", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }?.toIntArray()
        set(value) = write("photo", value?.joinToString(","))

    /** "en", "ru", or empty to follow the TV. */
    var language: String
        get() = store.getString("interface_language", null).orEmpty()
        set(value) = write("interface_language", value)

    var interfaceSize: Size
        get() = read<Size>("size") ?: Size.AUTO
        set(value) = write("size", value.name)

    var provider: Provider
        get() = if (tmdbKey == null) Provider.CINEMETA else read<Provider>("provider") ?: Provider.CINEMETA
        set(value) = write("provider", value.name)

    /** Kept only once TMDB has accepted it. */
    var tmdbKey: String?
        get() = store.getString("tmdb_key", null)
        set(value) = write("tmdb_key", value)

    var clock: Clock
        get() = read<Clock>("clock") ?: Clock.STACKED
        set(value) = write("clock", value.name)

    var ground: Behind
        get() = read<Behind>("ground") ?: Behind.SILK
        set(value) = write("ground", value.name)

    var visual: Visual
        get() = read<Visual>("visual") ?: Visual.NEON
        set(value) = write("visual", value.name)

    /** Seconds without a key on Home, while music plays, until its picture opens by itself. 0: never. */
    var opensAfter: Int
        get() = store.getString("opens_after", null)?.toIntOrNull() ?: 30
        set(value) = write("opens_after", "$value")

    var showRatings: Boolean
        get() = store.getBoolean("ratings", true)
        set(value) = store.edit().putBoolean("ratings", value).apply()

    var showBackdrop: Boolean
        get() = store.getBoolean("backdrop", true)
        set(value) = store.edit().putBoolean("backdrop", value).apply()

    /** The app a title was last opened in: the first to be offered next time. */
    var titleApp: String?
        get() = store.getString("title_app", null)
        set(value) = store.edit().putString("title_app", value).apply()

    /** Pinned packages in order; null until the user first changes them. */
    var pinned: List<String>?
        get() = store.getString("pinned", null)?.split(',')?.filter { it.isNotBlank() }
        set(value) = store.edit().putString("pinned", value?.joinToString(",")).apply()

    var hiddenApps: Set<String>
        get() = store.getStringSet("hidden_apps", emptySet()).orEmpty()
        set(value) = store.edit().putStringSet("hidden_apps", value).apply()

    var hiddenTitles: Set<String>
        get() = store.getStringSet("hidden_titles", emptySet()).orEmpty()
        set(value) = store.edit().putStringSet("hidden_titles", value).apply()

    /** Apps the user moved to another section: "package=KIND". */
    var sections: Map<String, AppKind>
        get() = store.getStringSet("sections", emptySet()).orEmpty().mapNotNull { line ->
            val (pkg, kind) = line.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            AppKind.entries.firstOrNull { it.name == kind }?.let { pkg to it }
        }.toMap()
        set(value) = store.edit().putStringSet("sections", value.map { "${it.key}=${it.value.name}" }.toSet()).apply()

    /** True while the Home button service should be on; cleared when the user switches it off. */
    var homeServiceWanted: Boolean
        get() = store.getBoolean("home_service", false)
        set(value) = store.edit().putBoolean("home_service", value).apply()
}
