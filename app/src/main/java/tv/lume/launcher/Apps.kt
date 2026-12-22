package tv.lume.launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import java.util.concurrent.Executors

/** The sections of the Apps page. */
enum class AppKind(val title: Int) {
    WATCH(R.string.section_watch), MUSIC(R.string.section_music), GAMES(R.string.section_games), TOOLS(R.string.section_tools)
}

data class AppEntry(
    val pkg: String,
    val activity: ComponentName,
    val label: String,
    val kind: AppKind,
    /** A 16:9 banner that fills the tile, or a square icon that sits in the middle of it. */
    val art: Bitmap,
    val isBanner: Boolean,
    /** Tile colour behind an icon, taken from the icon. */
    val tint: Int,
    val system: Boolean,
    /** Another home screen; listed like any app, but not offered on Home unasked. */
    val isLauncher: Boolean = false,
) {
    val launchIntent: Intent
        get() = Intent(Intent.ACTION_MAIN).setComponent(activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}

/** Which app goes in which section, and in what order. No Android in here, so it can be tested. */
object AppSort {
    private val tools = Regex("settings|file|store|market|browser|launcher|keyboard|vpn|proxy|installer|localsend|cleaner|speed ?test|terminal|remote|magisk|updater|download|настройки|файл|браузер")
    private val music = Regex("music|spotify|deezer|tidal|soundcloud|radio|podcast|музык|радио")
    private val video = Regex("video|movie|film|cinema|kino|stream|player|netflix|disney|primevideo|hbo|hulu|plex|kodi|jellyfin|wholphin|emby|stremio|nuvio|lampa|rezka|twitch|vlc|vimu|iptv|кино|видео")

    /**
     * What the app says of itself decides first, then words in its name, then whether it is made for TVs.
     * [name] is its label and package together.
     */
    fun kind(name: String, category: Int, isTv: Boolean, system: Boolean, chosen: AppKind?): AppKind {
        val text = name.lowercase()
        return chosen ?: when {
            category == ApplicationInfo.CATEGORY_GAME -> AppKind.GAMES
            category == ApplicationInfo.CATEGORY_AUDIO || music.containsMatchIn(text) -> AppKind.MUSIC
            category == ApplicationInfo.CATEGORY_VIDEO || Opener.isYouTube(text) || video.containsMatchIn(text) -> AppKind.WATCH
            tools.containsMatchIn(text) || system || !isTv -> AppKind.TOOLS
            else -> AppKind.WATCH
        }
    }

    /** What Home starts with until the user pins something: YouTube, then TV apps they installed, then the TV's own. */
    fun defaultPins(apps: List<AppEntry>): List<String> = apps.filter { it.kind != AppKind.TOOLS && !it.isLauncher }
        .sortedBy { if (Opener.isYouTube(it.pkg)) 0 else if (!it.system) 1 else 2 }.take(7).map { it.pkg }

    /** Moves [pkg] by one among [shown]; pins that aren't installed right now keep their place in [pins]. */
    fun move(pins: List<String>, shown: List<String>, pkg: String, delta: Int): List<String> {
        val neighbour = shown.getOrNull(shown.indexOf(pkg) + delta) ?: return pins
        if (pkg !in pins || neighbour !in pins) return pins
        val list = pins.toMutableList()
        list.remove(pkg)
        list.add(list.indexOf(neighbour) + if (delta > 0) 1 else 0, pkg)
        return list
    }
}

/** The installed apps, kept current as they come and go. Main thread, except for drawing icons. */
object Apps {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val listeners = LinkedHashSet<() -> Unit>()
    private lateinit var app: Context

    /** Tiles already drawn, by package, with the version they were drawn from. */
    private val drawn = HashMap<String, Pair<Long, AppEntry>>()

    var all: List<AppEntry> = emptyList()
        private set
    var loaded = false
        private set

    fun start(context: Context) {
        app = context.applicationContext
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = reload()
        }
        app.registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        app.registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_AVAILABLE)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE)
            addAction(Intent.ACTION_LOCALE_CHANGED)
        })
        reload()
    }

    fun listen(listener: () -> Unit) { listeners += listener }
    fun unlisten(listener: () -> Unit) { listeners -= listener }

    fun reload() {
        val sections = Prefs(app).sections
        io.execute {
            val apps = runCatching { read(sections) }.getOrNull() ?: return@execute
            main.post { all = apps; loaded = true; changed() }
        }
    }

    fun changed() = listeners.toList().forEach { it() }

    fun visible(context: Context): List<AppEntry> = Prefs(context).hiddenApps.let { hidden -> all.filter { it.pkg !in hidden } }

    fun pinned(context: Context): List<AppEntry> {
        val byPackage = visible(context).associateBy { it.pkg }
        return pins(context).mapNotNull { byPackage[it] }
    }

    fun pins(context: Context): List<String> = Prefs(context).pinned ?: AppSort.defaultPins(visible(context))

    private fun read(sections: Map<String, AppKind>): List<AppEntry> {
        val pm = app.packageManager
        fun query(category: String) = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        val tv = query(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val launchers = query(Intent.CATEGORY_HOME).mapTo(HashSet()) { it.activityInfo.packageName }
        val tvPackages = tv.mapTo(HashSet()) { it.activityInfo.packageName }
        val found = (tv + query(Intent.CATEGORY_LAUNCHER)).distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != app.packageName }
        return found.mapNotNull { info ->
            // One app with a broken icon must not cost the user the whole list.
            runCatching { entry(pm, info, info.activityInfo.packageName in tvPackages, sections) }
                .getOrNull()?.let { it.copy(isLauncher = it.pkg in launchers) }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    private fun entry(pm: PackageManager, info: ResolveInfo, isTv: Boolean, sections: Map<String, AppKind>): AppEntry {
        val activity = info.activityInfo
        val pkg = activity.packageName
        val flags = activity.applicationInfo
        @Suppress("DEPRECATION")
        val category = if (flags.flags and ApplicationInfo.FLAG_IS_GAME != 0) ApplicationInfo.CATEGORY_GAME else flags.category
        val system = flags.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val label = info.loadLabel(pm).toString()
        val kind = AppSort.kind("$label $pkg", category, isTv, system, sections[pkg])
        val stamp = pm.getPackageInfo(pkg, 0).lastUpdateTime
        drawn[pkg]?.takeIf { it.first == stamp }?.let { return it.second.copy(kind = kind, label = label) }

        val banner = if (isTv) activity.loadBanner(pm) ?: flags.loadBanner(pm) else null
        val tile: Bitmap
        var tint = 0
        if (banner != null) tile = render(banner, BANNER_W, BANNER_H)
        else {
            val icon = render(sharpIcon(pm, info), ICON, ICON)
            tint = tint(icon)
            tile = icon
        }
        val entry = AppEntry(
            pkg = pkg,
            activity = ComponentName(pkg, activity.name),
            label = label,
            kind = kind,
            art = tile.copy(Bitmap.Config.HARDWARE, false) ?: tile,
            isBanner = banner != null,
            tint = tint,
            system = system,
        )
        drawn[pkg] = stamp to entry
        return entry
    }

    /** The largest icon the app ships; the one for the TV's own density is blurry at tile size. */
    private fun sharpIcon(pm: PackageManager, info: ResolveInfo): Drawable {
        val res = info.activityInfo.iconResource
        val sharp = if (res == 0) null else runCatching {
            pm.getResourcesForApplication(info.activityInfo.applicationInfo).getDrawableForDensity(res, DisplayMetrics.DENSITY_XXHIGH, null)
        }.getOrNull()
        return sharp ?: info.loadIcon(pm)
    }

    /** Drawn once and kept small, so the apps' own large artwork can be let go. Keeps its proportions. */
    private fun render(drawable: Drawable, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: width
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: height
        // Banners fill the tile, trimming a sliver if their shape is slightly off; icons already fit.
        val scale = maxOf(width / w.toFloat(), height / h.toFloat())
        val dw = (w * scale).toInt(); val dh = (h * scale).toInt()
        drawable.setBounds((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    /** A dark shade of the icon's most vivid colour, so light icons still stand out on it. */
    private fun tint(icon: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(icon, 16, 16, true)
        val hsv = FloatArray(3)
        var r = 0f; var g = 0f; var b = 0f; var total = 0f
        for (y in 0 until 16) for (x in 0 until 16) {
            val c = small.getPixel(x, y)
            if (Color.alpha(c) < 128) continue
            Color.colorToHSV(c, hsv)
            val weight = hsv[1] * hsv[2] + 0.01f
            r += Color.red(c) * weight; g += Color.green(c) * weight; b += Color.blue(c) * weight; total += weight
        }
        if (total == 0f) return 0xFF232936.toInt()
        Color.colorToHSV(Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt()), hsv)
        return Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceAtMost(0.55f), 0.3f))
    }

    private const val BANNER_W = 400
    private const val BANNER_H = 225
    private const val ICON = 192
}
