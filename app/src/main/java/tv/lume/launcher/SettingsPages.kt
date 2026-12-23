package tv.lume.launcher

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date

/** Every page of Lume's own settings. */
class SettingsPages(private val home: HomeActivity) {
    private val prefs = home.prefs
    private val panel get() = home.panel
    private fun s(id: Int, vararg args: Any) = home.getString(id, *args)

    fun root(): PanelPage = PanelPage(s(R.string.settings)) {
        listOfNotNull(
            Choice(s(R.string.home_view), s(if (home.cinema) R.string.view_cinema else R.string.view_apps)) { panel.open(view()) },
            Choice(s(R.string.appearance), "${s(prefs.style.label)}, ${wallName()}") { panel.open(appearance()) },
            if (home.cinema) Choice(s(R.string.films), if (prefs.provider == Provider.TMDB) "TMDB" else "Cinemeta") { panel.open(films()) } else null,
            Choice(s(R.string.screensaver), s(R.string.screensaver_detail)) { panel.open(screensaver()) },
            Choice(s(R.string.hidden_apps), prefs.hiddenApps.size.let { if (it == 0) s(R.string.none) else "$it" }) { panel.open(hiddenApps()) },
            Choice(s(R.string.language), languages().first { it.first == prefs.language }.second) { panel.open(language()) },
            Choice(s(R.string.home_button), HomeButton.describe(home)) { home.launchFirst(HomeButton.fix(home)) },
            Choice(s(R.string.tv_settings)) { home.launch(Intent(Settings.ACTION_SETTINGS)) },
            Choice(s(R.string.about), "Lume ${home.packageManager.getPackageInfo(home.packageName, 0).versionName}") { panel.open(about()) },
        )
    }

    /** The way to the page called [name], for a screen rebuilt while it was open. */
    fun path(name: String): List<PanelPage> = when (name) {
        STYLE -> listOf(root(), appearance(), style())
        WALL -> listOf(root(), appearance(), background())
        SIZE -> listOf(root(), appearance(), size())
        LANGUAGE -> listOf(root(), language())
        FILMS -> listOf(root(), films())
        else -> listOf(root())
    }

    private fun view() = PanelPage(s(R.string.home_view)) {
        listOf(HomeView.CINEMA to Pair(R.string.view_cinema, R.string.view_cinema_detail), HomeView.APPS to Pair(R.string.view_apps, R.string.view_apps_detail)).map { (view, text) ->
            Choice(s(text.first), s(text.second), view == prefs.homeView, oneOf = true) { if (view != prefs.homeView) { prefs.homeView = view; home.rebuild(null) } }
        }
    }

    // ---- Appearance ----

    private fun wallName() = if (prefs.background == Walls.PHOTO) s(R.string.your_photo) else s(Walls.preset(prefs.background).label)

    private fun appearance() = PanelPage(s(R.string.appearance)) {
        listOf(
            Choice(s(R.string.style), s(prefs.style.label)) { panel.open(style()) },
            Choice(s(R.string.background), wallName()) { panel.open(background()) },
            Choice(s(R.string.interface_size), s(prefs.interfaceSize.label)) { panel.open(size()) },
        )
    }

    private fun style() = PanelPage(s(R.string.style)) {
        Style.entries.map { Choice(s(it.label), s(it.detail), it == prefs.style, oneOf = true, keepOpen = true) { if (it != prefs.style) { prefs.style = it; home.rebuild(STYLE) } } }
    }

    private fun background() = PanelPage(s(R.string.background)) {
        listOf(Choice(s(R.string.your_photo), s(R.string.photo_from), prefs.background == Walls.PHOTO, oneOf = true, wide = true, picture = { view ->
            if (prefs.photo == null) view.setImageDrawable(ColorDrawable(Look.card)) else view.setImageURI(Uri.fromFile(Walls.photoFile(home)))
        }) { panel.open(photos()) }) + Preset.entries.map { p ->
            Choice(s(p.label), null, p.name == prefs.background, oneOf = true, keepOpen = true, wide = true, picture = { it.setImageDrawable(p.wall(prefs.style).picture()) }) {
                if (p.name != prefs.background) { prefs.background = p.name; home.rebuild(WALL) }
            }
        }
    }

    private fun photos() = PanelPage(s(R.string.your_photo), s(R.string.photo_note)) {
        if (!Photos.allowed(home)) listOf(Choice(s(R.string.photo_allow), keepOpen = true) { home.requestPermissions(arrayOf(Photos.permission), 2) })
        else Photos.list(home).map { photo ->
            Choice(photo.name.substringBeforeLast('.'), wide = true, keepOpen = true, picture = { view -> Photos.thumbnail(home, photo, view.dp(57), view.dp(32), view::setImageBitmap) }) {
                home.toast(s(R.string.photo_wait))
                Photos.use(home, photo) { ok -> if (ok) home.rebuild(WALL) else home.toast(s(R.string.photo_failed)) }
            }
        }.ifEmpty { listOf(Choice(s(R.string.photo_none)) { panel.back() }) }
    }

    private fun size() = PanelPage(s(R.string.interface_size), s(R.string.size_note)) {
        Prefs.Size.entries.map { Choice(s(it.label), null, it == prefs.interfaceSize, oneOf = true, keepOpen = true) { if (it != prefs.interfaceSize) { prefs.interfaceSize = it; home.rebuild(SIZE) } } }
    }

    private fun languages() = listOf("" to s(R.string.language_auto), "en" to "English", "ru" to "Русский")

    private fun language() = PanelPage(s(R.string.language)) {
        languages().map { (tag, name) -> Choice(name, null, tag == prefs.language, oneOf = true, keepOpen = true) { if (tag != prefs.language) { prefs.language = tag; home.rebuild(LANGUAGE) } } }
    }

    // ---- Films ----

    private fun films() = PanelPage(s(R.string.films)) {
        listOf(
            Choice(s(R.string.source), if (prefs.provider == Provider.TMDB) "TMDB" else "Cinemeta") { panel.open(source()) },
            Choice(s(R.string.ratings), checked = prefs.showRatings, keepOpen = true) { prefs.showRatings = !prefs.showRatings; home.resubmit(redraw = true) },
            Choice(s(R.string.film_pictures), checked = prefs.showBackdrop, keepOpen = true) { prefs.showBackdrop = !prefs.showBackdrop; home.describe() },
            Choice(s(R.string.hidden_titles), prefs.hiddenTitles.size.let { if (it == 0) s(R.string.none) else s(R.string.hidden_titles_some, it) }, keepOpen = true) { prefs.hiddenTitles = emptySet(); home.resubmit() },
            Choice(s(R.string.refresh), updated(), keepOpen = true) { home.refresh(force = true) },
        )
    }

    private fun updated() = Catalog.lastUpdated.let { if (it == 0L) s(R.string.never_updated) else s(R.string.updated, SimpleDateFormat("d MMM, HH:mm", home.locale()).format(Date(it))) }

    private fun source(): PanelPage = PanelPage(s(R.string.source), s(R.string.source_note)) {
        fun use(next: Provider) { if (next != prefs.provider) { prefs.provider = next; home.rebuild(FILMS) } }
        listOfNotNull(
            Choice("Cinemeta", s(R.string.source_cinemeta), prefs.provider == Provider.CINEMETA, oneOf = true, keepOpen = true) { use(Provider.CINEMETA) },
            Choice("TMDB", s(R.string.source_tmdb), prefs.provider == Provider.TMDB, oneOf = true, keepOpen = true) { if (prefs.tmdbKey == null) panel.open(key()) else use(Provider.TMDB) },
            if (prefs.tmdbKey != null) Choice(s(R.string.tmdb_change)) { panel.open(key()) } else null,
            if (prefs.tmdbKey != null) Choice(s(R.string.tmdb_forget), keepOpen = true) {
                val was = prefs.provider
                prefs.tmdbKey = null; prefs.provider = Provider.CINEMETA
                if (was == Provider.TMDB) home.rebuild(FILMS)
            } else null,
        )
    }

    private var checking = false

    private fun key() = PanelPage(s(R.string.tmdb_key), s(R.string.tmdb_key_note), Field(s(R.string.tmdb_enter)) { typed ->
        if (checking) return@Field
        checking = true
        panel.say(s(R.string.tmdb_checking), strong = false)
        Thread {
            val answer = runCatching { Tmdb.accepts(typed) }
            Handler(Looper.getMainLooper()).post {
                checking = false
                if (answer.getOrNull() == true) {
                    prefs.tmdbKey = typed; prefs.provider = Provider.TMDB
                    home.toast(s(R.string.tmdb_ok))
                    if (!home.isDestroyed) home.rebuild(FILMS)
                } else panel.say(s(if (answer.isSuccess) R.string.tmdb_refused else R.string.tmdb_offline), strong = true)
            }
        }.start()
    }) { listOf(Choice(s(R.string.back), keepOpen = true) { panel.back() }) }

    // ---- Screensaver ----

    private fun screensaver() = PanelPage(s(R.string.screensaver), s(R.string.screensaver_note)) {
        listOf(
            Choice(s(R.string.preview), s(R.string.preview_detail), keepOpen = true) { home.launch(Intent(home, AmbientActivity::class.java)) },
            Choice(s(R.string.opens_itself), after(prefs.opensAfter)) { panel.open(PanelPage(s(R.string.opens_itself), s(R.string.opens_itself_note)) { AFTER.map { Choice(after(it), null, it == prefs.opensAfter, oneOf = true, keepOpen = true) { prefs.opensAfter = it } } }) },
            Choice(s(R.string.clock), s(prefs.clock.label)) { panel.open(PanelPage(s(R.string.clock)) { Clock.entries.map { Choice(s(it.label), null, it == prefs.clock, oneOf = true, keepOpen = true) { prefs.clock = it } } }) },
            Choice(s(R.string.ground), s(prefs.ground.label)) { panel.open(PanelPage(s(R.string.ground)) { Behind.entries.map { Choice(s(it.label), null, it == prefs.ground, oneOf = true, keepOpen = true) { prefs.ground = it } } }) },
            Choice(s(R.string.visual), s(prefs.visual.label)) { panel.open(PanelPage(s(R.string.visual)) { Visual.entries.map { Choice(s(it.label), null, it == prefs.visual, oneOf = true, keepOpen = true) { prefs.visual = it } } }) },
            Choice(s(R.string.show_playing), checked = Music.allowed(home), keepOpen = true) { home.launchFirst(listOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), Intent(Settings.ACTION_SETTINGS))) },
            Choice(s(R.string.move_with_sound), checked = Sound.allowed(home), keepOpen = true) {
                if (!Sound.allowed(home)) home.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
                else home.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${home.packageName}")))
            },
            Choice(s(R.string.use_screensaver), checked = Settings.Secure.getString(home.contentResolver, "screensaver_components").orEmpty().startsWith("${home.packageName}/"), keepOpen = true) {
                home.launchFirst(listOf(Intent(Settings.ACTION_DREAM_SETTINGS), Intent(Settings.ACTION_DISPLAY_SETTINGS), Intent(Settings.ACTION_SETTINGS)))
            },
        )
    }

    private fun after(seconds: Int) = when { seconds == 0 -> s(R.string.opens_never); seconds < 60 -> s(R.string.opens_seconds, seconds); else -> s(R.string.opens_minutes, seconds / 60) }

    // ---- The rest ----

    private fun hiddenApps() = PanelPage(s(R.string.hidden_apps), s(if (prefs.hiddenApps.isEmpty()) R.string.hidden_apps_none else R.string.hidden_apps_note)) {
        Apps.all.filter { it.pkg in prefs.hiddenApps }.map { app -> Choice(app.label, keepOpen = true) { prefs.hiddenApps -= app.pkg; Apps.changed() } }
            .ifEmpty { listOf(Choice(s(R.string.back), keepOpen = true) { panel.back() }) }
    }

    private fun about() = PanelPage(s(R.string.about), listOf(
        s(R.string.about_text), s(if (!home.cinema) R.string.about_apps else if (prefs.provider == Provider.TMDB) R.string.about_tmdb else R.string.about_cinemeta), s(R.string.about_covers),
    ).joinToString("\n\n")) { listOf(Choice(s(R.string.back), keepOpen = true) { panel.back() }) }

    private companion object { val AFTER = listOf(15, 30, 60, 180, 0); const val STYLE = "style"; const val WALL = "wall"; const val SIZE = "size"; const val LANGUAGE = "language"; const val FILMS = "films" }
}
