package tv.lume.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast

/**
 * The home screen: a menu along the top, the focused title's details, and one page of rows per tab.
 * Without films it is a clock and one page of apps. The colours, sizes and language are settled when it
 * is built; [rebuild] builds it again when one of them changes.
 */
class HomeActivity : Activity(), RowsPage.Listener {
    private val main = Handler(Looper.getMainLooper())
    lateinit var prefs: Prefs
        private set
    lateinit var panel: Panel
        private set
    /** Films and apps, rather than apps alone. */
    var cinema = true
        private set
    private lateinit var m: Metrics
    private lateinit var words: Words
    private lateinit var root: Root
    private lateinit var backdrop: Backdrop
    private lateinit var details: Details
    private lateinit var clock: HomeClock
    private lateinit var bar: TopBar
    private lateinit var card: TitleCard
    private lateinit var settings: SettingsPages
    private var welcome: Welcome? = null
    private var search: SearchBox? = null
    private val music: Music by lazy { Music(applicationContext) { bar.playing(music.track?.takeIf { music.playing }); if (music.playing != sounding) { sounding = music.playing; waitForQuiet() } } }
    private var sounding = false
    private val pages = HashMap<Tab, RowsPage>()
    private var tab = Tab.HOME
    private var started = false
    private var released = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Scale.apply(this, base)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        cinema = prefs.homeView != HomeView.APPS
        m = metrics()
        words = Words(getString(R.string.fact_series), getString(R.string.fact_present), getString(R.string.fact_hours), getString(R.string.fact_minutes)) { name -> GENRE_NAMES[name]?.let(::getString) ?: name }
        val wall = Walls.current(this)
        Look.use(prefs, wall)
        window.setBackgroundDrawable(wall.picture())
        Catalog.configure(prefs, language())
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        root = Root(this)
        backdrop = Backdrop(this)
        details = Details(this, words)
        clock = HomeClock(this)
        settings = SettingsPages(this)
        bar = TopBar(this, if (cinema) Tab.entries else listOf(Tab.SEARCH, Tab.HOME), ::pick, { panel.open(settings.root()) }) { ambient(false) }
        panel = Panel(this) { root.post { restoreFocus() } }
        card = TitleCard(this, words) { root.post { restoreFocus() } }
        root.addView(backdrop, FrameLayout.LayoutParams(backdrop.wide, backdrop.tall, Gravity.TOP or Gravity.END))
        root.addView(details)
        root.addView(clock, FrameLayout.LayoutParams(-1, dp(Metrics.CLOCK)).apply { leftMargin = dp(m.marginX); topMargin = dp(m.contentTop) })
        root.addView(bar, FrameLayout.LayoutParams(-1, dp(m.barHeight)).apply { topMargin = dp(m.barTop) })
        root.addView(card, match())
        root.addView(panel, match())
        details.button.setOnClickListener { featured.getOrNull(featuredAt)?.let(::open) }
        details.button.setOnFocusChangeListener { _, _ -> rotateLater() }
        details.button.setOnKeyListener { _, key, event ->
            val step = when (key) { KeyEvent.KEYCODE_DPAD_RIGHT -> 1; KeyEvent.KEYCODE_DPAD_LEFT -> -1; else -> 0 }
            if (step != 0 && event.action == KeyEvent.ACTION_DOWN) showFeatured(step)
            step != 0
        }
        setContentView(root)

        Catalog.listen(onTitles)
        Apps.listen(onApps)
        Net.listen(onNet)
        bar.online(Net.online)
        show(Tab.entries.getOrNull(state?.getInt("tab") ?: -1)?.takeIf { cinema || it == Tab.SEARCH } ?: Tab.HOME)
        page().requestFocus()
        if (prefs.homeView == null) welcome = Welcome(this) { prefs.homeView = it; rebuild(null) }.also { w ->
            w.background = wall.picture()
            root.addView(w, match())
            w.ask()
        }
        reopen?.let { name -> settings.path(name).forEach { panel.open(it, still = true) } }
        reopen = null
    }

    /** Builds the screen again, with the settings page called [page] still open. */
    fun rebuild(page: String?) { reopen = page; recreate() }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab.ordinal) }

    override fun onDestroy() {
        Catalog.unlisten(onTitles)
        Apps.unlisten(onApps)
        Net.unlisten(onNet)
        search?.close()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        started = true
        main.removeCallbacks(letGo)
        if (released) { released = false; pages.values.forEach { p -> p.eachCard { card, _ -> card.retry() } }; page().focusedItem()?.let(::onFocus) }
        rotateLater()
        main.removeCallbacks(tick)
        tick.run()
        bar.playing(null)
        music.start()
    }

    override fun onResume() {
        super.onResume()
        resumed = true; waitForQuiet()
        HomeButton.restore(this)
        // Permissions and settings may have changed while away.
        panel.refresh()
        root.post { if (currentFocus == null) restoreFocus() }
    }

    override fun onPause() { resumed = false; main.removeCallbacks(byItself); super.onPause() }
    override fun onUserInteraction() { super.onUserInteraction(); waitForQuiet() }

    // ---- The picture of the music, opened by itself ----

    private var resumed = false
    private val byItself = Runnable { if (resumed && music.playing && welcome == null && !panel.isOpen && !card.isOpen && hasWindowFocus() && page().moving == null) ambient(true) }

    /** Counts from the last key, or from when the music began. */
    fun waitForQuiet() {
        main.removeCallbacks(byItself)
        val seconds = prefs.opensAfter
        if (resumed && sounding && seconds > 0) main.postDelayed(byItself, seconds * 1000L)
    }

    private fun ambient(alone: Boolean) { launch(Intent(this, AmbientActivity::class.java).putExtra(AmbientActivity.ALONE, alone)); AmbientActivity.fade(this) }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) = panel.refresh()

    override fun onStop() {
        started = false
        music.stop(); sounding = false
        main.removeCallbacks(tick)
        main.removeCallbacks(rotate)
        // Coming straight back is instant; a film that is really being watched gets the memory.
        main.postDelayed(letGo, 20_000)
        super.onStop()
    }

    private val letGo = Runnable {
        released = true
        backdrop.release()
        pages.values.forEach { p -> p.eachCard { card, _ -> card.release() } }
        Images.trim()
    }

    // ---- Keeping the rows fresh ----

    /** Once a minute while home is on screen, ask for whatever is due; [Refresh] decides what is. */
    private val tick = object : Runnable {
        override fun run() { refresh(); clock.tell(); main.postDelayed(this, 60_000) }
    }
    private val refreshSoon = Runnable { if (started) refresh() }

    fun refresh(force: Boolean = false) =
        (page().sources() + if (cinema && tab == Tab.HOME) FEATURED else emptyList()).distinct().forEach { Catalog.want(it, force) }

    private val onTitles: (Source) -> Unit = { source ->
        pages.forEach { (t, page) -> if (page.row(source.key) != null) page.submit(rows(t)) }
        val state = Catalog.state(source)
        if (source in FEATURED && onFeatured()) showFeatured() else if (page().focusedItem() == Item.Loading) onFocus(Item.Loading)
        if (state.failures > 0) {
            main.removeCallbacks(refreshSoon)
            main.postDelayed(refreshSoon, Refresh.backoff(state.failures) + 200)
        }
    }

    private val onApps: () -> Unit = { listOf(Tab.HOME, Tab.APPS).forEach { t -> pages[t]?.submit(rows(t)) }; root.post { if (currentFocus == null) restoreFocus() } }

    private val onNet: (Boolean) -> Unit = { online ->
        bar.online(online)
        if (onFeatured()) showFeatured() else if (page().focusedItem() == Item.Loading) onFocus(Item.Loading)
        if (online) {
            page().sources().forEach { source -> if (Catalog.state(source).failures > 0) Catalog.want(source, force = true) }
            pages.values.forEach { p -> p.eachCard { card, _ -> card.retry() } }
        }
    }

    // ---- Pages ----

    private fun page() = pages.getOrPut(tab) {
        RowsPage(this, this).also { p ->
            val top = if (tab == Tab.APPS) m.contentTop else if (tab == Tab.HOME && !cinema) m.appsTop else m.rowsTop
            root.addView(p, 1, FrameLayout.LayoutParams(-1, dp(m.height - top), Gravity.BOTTOM))
            p.submit(rows(tab))
        }
    }

    private fun show(next: Tab) {
        val old = pages[tab]
        tab = next
        val page = page()
        if (old !== page) old?.visibility = View.GONE
        page.visibility = View.VISIBLE
        bar.mark(next)
        if (next == Tab.SEARCH && search == null) search = SearchBox(this, prefs, cinema) { pages[Tab.SEARCH]?.submit(rows(Tab.SEARCH)); describe() }.also { root.addView(it, 2) }
        search?.visibility = if (next == Tab.SEARCH) View.VISIBLE else View.GONE
        val top = if (next == Tab.SEARCH) m.contentTop + SearchBox.HEIGHT + 6 else m.contentTop
        details.layoutParams = FrameLayout.LayoutParams(dp(m.heroWidth), dp(m.rowsTop - top - 12)).apply { leftMargin = dp(m.marginX); topMargin = dp(top) }
        details.lines(if (next == Tab.SEARCH) 2 else m.descriptionLines)
        val withClock = next == Tab.HOME && !cinema
        details.visibility = if (next == Tab.APPS || withClock) View.GONE else View.VISIBLE
        clock.visibility = if (withClock) View.VISIBLE else View.GONE
        bar.clock.visibility = if (withClock) View.GONE else View.VISIBLE
        describe()
        refresh()
    }

    /** With the focus up in the menu there is no focused title, so the page introduces itself with its first. */
    fun describe() {
        if (tab == Tab.APPS || !cinema && tab == Tab.HOME) return backdrop.show(null)
        if (tab == Tab.HOME) return showFeatured()
        val first = rows(tab).firstNotNullOfOrNull { r -> r.items.firstNotNullOfOrNull { (it as? Item.Film)?.title } }
        if (first == null) { search?.takeIf { tab == Tab.SEARCH && page().itemCount == 0 }?.nothing().let { if (it == null) details.clear() else details.note(it, "") }; backdrop.show(null) } else present(first, hint = false)
    }

    // ---- The featured title at the top of Home ----

    private var featured: List<Title> = emptyList()
    private var featuredAt = 0

    /** It has the top of the screen unless a poster is focused, whose own details go there. */
    private fun onFeatured() = cinema && tab == Tab.HOME && page().focusedItem().let { it !is Item.Film && it != Item.Loading }

    private fun showFeatured(step: Int = 0, now: Boolean = false) {
        // The lists stay in memory after films are switched off; none of their pictures may turn up behind the apps.
        if (!cinema) return backdrop.show(null)
        val current = featured.getOrNull(featuredAt)?.id
        val hidden = prefs.hiddenTitles
        featured = Lists.featured(Catalog.state(FEATURED[0]).titles.filter { it.id !in hidden }, Catalog.state(FEATURED[1]).titles.filter { it.id !in hidden })
        if (featured.isEmpty()) {
            trouble(FEATURED).let { if (it == null) details.clear() else details.note(it, getString(R.string.apps_still_work)) }
            return backdrop.show(null)
        }
        // A refreshed list may have it in another place; stay on the same title if it is still there.
        featuredAt = (featured.indexOfFirst { it.id == current }.takeIf { it >= 0 } ?: 0).plus(step).mod(featured.size)
        val title = featured[featuredAt]
        details.featured(title, getString(R.string.where_to_watch), featuredAt, featured.size, now)
        backdrop.show(title.backdrop?.takeIf { prefs.showBackdrop })
        rotateLater()
    }

    /** Turns by itself every so often, but not while the user is reading it. */
    private val rotate = Runnable { if (started && !panel.isOpen && !card.isOpen && !details.button.isFocused && onFeatured()) showFeatured(1) }
    private fun rotateLater() { main.removeCallbacks(rotate); if (started) main.postDelayed(rotate, 15_000) }

    private fun pick(next: Tab, enter: Boolean) {
        if (next != tab) show(next)
        if (!enter) return
        if (next == Tab.SEARCH) search?.focusField() else page().requestFocus()
    }

    private fun rows(tab: Tab): List<Row> = when (tab) {
        Tab.HOME -> if (cinema) listOf(pins(Item.AllApps),
            titles(R.string.popular_movies, Title.Type.MOVIE, Source.Kind.POPULAR),
            titles(R.string.popular_series, Title.Type.SERIES, Source.Kind.POPULAR),
            titles(R.string.new_movies, Title.Type.MOVIE, Source.Kind.NEW),
            titles(R.string.new_series, Title.Type.SERIES, Source.Kind.NEW),
        ) else listOf(pins(null)).filter { it.items.isNotEmpty() } + sections(Apps.pins(this))
        Tab.MOVIES -> library(Title.Type.MOVIE)
        Tab.SERIES -> library(Title.Type.SERIES)
        Tab.APPS -> sections()
        Tab.SEARCH -> search?.rows().orEmpty()
    }

    private fun pins(last: Item?) = Row(PINS, getString(R.string.your_apps), Apps.pinned(this).map { Item.App(it) } + listOfNotNull(last), hint = getString(R.string.hold_ok))

    /** All apps by kind, but for those [above] already: no app stands twice on one screen. */
    private fun sections(above: List<String> = emptyList()): List<Row> = Apps.visible(this).filter { it.pkg !in above }.let { apps ->
        AppKind.entries.flatMap { kind ->
            apps.filter { it.kind == kind }.chunked(m.columns).mapIndexed { i, line -> Row("${kind.name}-$i", getString(kind.title).takeIf { i == 0 }, line.map { Item.App(it) }, tiles = true) }
        }
    }

    private fun library(type: Title.Type) = listOf(
        titles(R.string.popular, type, Source.Kind.POPULAR),
        titles(R.string.new_releases, type, Source.Kind.NEW),
        titles(R.string.top_rated, type, Source.Kind.TOP_RATED),
    ) + GENRES.filter { prefs.provider != Provider.TMDB || it in Tmdb.genres(type) }.map { titles(GENRE_NAMES.getValue(it), type, Source.Kind.POPULAR, it) }

    private fun titles(name: Int, type: Title.Type, kind: Source.Kind, genre: String? = null): Row {
        val source = Source(type, kind, genre)
        val hidden = prefs.hiddenTitles
        val items = Catalog.state(source).titles.filter { it.id !in hidden }.map { Item.Film(it) }
        return Row(source.key, getString(name), items.ifEmpty { List(10) { Item.Loading } }, source)
    }

    // ---- What a card does ----

    override fun onNeeded(source: Source) = Catalog.want(source)

    override fun onFocus(item: Item) {
        when (item) {
            is Item.Film -> present(item.title, hint = true)
            is Item.App, Item.AllApps -> if (tab == Tab.HOME && cinema) showFeatured() else if (tab == Tab.SEARCH) { details.clear(); backdrop.show(null) }
            Item.Loading -> {
                trouble(page().sources()).let { if (it == null) details.note(getString(R.string.loading), "") else details.note(it, getString(R.string.ok_tries_again)) }
                backdrop.show(null)
            }
        }
    }

    /** Why there are no titles, if something is wrong. */
    private fun trouble(sources: List<Source>): String? = when {
        !Net.online -> getString(R.string.no_internet)
        sources.any { Catalog.state(it).run { failures > 0 && titles.isEmpty() } } -> getString(R.string.cant_load)
        else -> null
    }

    private fun present(title: Title, hint: Boolean) {
        val action = if (hint) getString(R.string.ok_where) else null
        details.film(title, action)
        backdrop.show(title.backdrop?.takeIf { prefs.showBackdrop })
        if (title.rating == null && title.description == null) Catalog.details(title) { full ->
            if ((page().focusedItem() as? Item.Film)?.title?.id == title.id) details.film(full, action)
        }
    }

    override fun onClick(item: Item) {
        when (item) {
            is Item.Film -> open(item.title)
            is Item.App -> if (page().moving != null) stopMoving() else launch(item.app.launchIntent)
            Item.AllApps -> { show(Tab.APPS); page().requestFocus() }
            Item.Loading -> refresh(force = true)
        }
    }

    override fun onLongClick(item: Item) {
        when (item) {
            is Item.Film -> open(item.title)
            is Item.App -> panel.open(appPage(item.app))
            else -> {}
        }
    }

    /** Shows what the title is and where it can be watched. */
    private fun open(title: Title) {
        card.open(title) { choices(card.title ?: title) }
        // The lists leave out things some apps go by, such as the IMDb id of a title from TMDB.
        if (title.trailer == null || title.imdbId == null || title.tmdb == null || title.description == null)
            Catalog.details(title) { full -> if (card.title?.id == title.id) card.fill(full) }
    }

    private fun choices(title: Title): TitleCard.Rows {
        val apps = Opener.targets(this, title).map { app ->
            Choice(app.label, getString(app.detail), picture = { it.setImageDrawable(Opener.icon(this, app.pkg)) }) { prefs.titleApp = app.pkg; app.intent(title)?.let(::launch) }
        }
        return TitleCard.Rows(apps, listOfNotNull(
            Opener.trailer(this)?.let { app -> Choice(getString(R.string.trailer), app.label, picture = { it.setImageDrawable(Opener.icon(this, app.pkg)) }) { app.intent(title)?.let(::launch) } },
            Opener.imdb(title)?.let { link -> Choice(getString(R.string.imdb_page), getString(R.string.on_your_phone)) { card.showCode(link) } },
            Choice(getString(R.string.hide_title), getString(R.string.hide_title_detail)) { prefs.hiddenTitles += title.id; card.close(); resubmit() },
        ))
    }

    fun launch(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { toast(getString(R.string.cant_open)) }
    }

    /** Settings screens differ between TVs: the first one that exists. */
    fun launchFirst(intents: List<Intent>) {
        if (intents.none { runCatching { startActivity(it) }.isSuccess }) toast(getString(R.string.no_such_settings))
    }

    private var toast: Toast? = null

    /** Android would show them one after another, so an answer could come seconds late. */
    fun toast(text: String) {
        toast?.cancel()
        toast = Toast.makeText(this, text, Toast.LENGTH_SHORT).also { it.show() }
    }

    // ---- An app's own menu ----

    private fun appPage(app: AppEntry) = PanelPage(app.label) {
        val pins = Apps.pins(this)
        val pinned = app.pkg in pins
        buildList {
            add(Choice(getString(R.string.open)) { launch(app.launchIntent) })
            if (pinned && tab == Tab.HOME && page().focusedRow() == PINS) add(Choice(getString(R.string.move)) { page().moving = app.pkg })
            add(if (pinned) Choice(getString(R.string.unpin)) { prefs.pinned = pins - app.pkg; Apps.changed() }
            else Choice(getString(R.string.pin)) { prefs.pinned = pins + app.pkg; Apps.changed(); toast(getString(R.string.pinned)) })
            add(Choice(getString(R.string.section), getString(app.kind.title)) { panel.open(sectionPage(app)) })
            add(Choice(getString(R.string.hide), getString(R.string.hide_detail)) { prefs.hiddenApps += app.pkg; Apps.changed() })
            add(Choice(getString(R.string.app_info)) { launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}"))) })
            if (!app.system) add(Choice(getString(R.string.uninstall)) { launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}"))) })
        }
    }

    private fun sectionPage(app: AppEntry) = PanelPage(getString(R.string.section), getString(R.string.section_note, app.label)) {
        AppKind.entries.map { kind -> Choice(getString(kind.title), checked = kind == app.kind, oneOf = true) { prefs.sections += app.pkg to kind; Apps.reload(); panel.close() } }
    }

    /** Fills the pages again after a choice changed what they show. */
    fun resubmit(redraw: Boolean = false) {
        pages.forEach { (t, page) -> page.submit(rows(t)) }
        if (redraw) pages.values.forEach { p -> p.eachCard { card, item -> if (card is PosterCard && item is Item.Film) card.bind(item.title, prefs.showRatings) } }
    }

    // ---- Moving a pinned app ----

    private fun moveBy(delta: Int) {
        val pkg = page().moving ?: return
        val shown = Apps.pinned(this).map { it.pkg }
        val next = AppSort.move(Apps.pins(this), shown, pkg, delta)
        if (next == Apps.pins(this)) return
        prefs.pinned = next
        page().submit(rows(Tab.HOME))
        page().select(PINS, shown.indexOf(pkg) + delta)
        page().moving = pkg
    }

    private fun stopMoving() { page().moving = null }

    // ---- Keys and focus ----

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (page().moving != null) {
            if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> moveBy(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> moveBy(1)
            }
            // Finish on release, so the same press doesn't go on to open the app.
            if (event.action == KeyEvent.ACTION_UP && event.keyCode in FINISH) stopMoving()
            if (event.keyCode in FINISH || event.keyCode in ARROWS) return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU && !panel.isOpen && !card.isOpen && welcome == null) {
            if (event.action == KeyEvent.ACTION_UP) page().focusedItem()?.let(::onLongClick) ?: panel.open(settings.root())
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Back steps out one level at a time: menu, start of the page, Home tab. Home itself has nowhere further back. */
    @Deprecated("The system's replacement can't be used by a home screen")
    override fun onBackPressed() {
        val page = page()
        when {
            welcome != null -> {}
            panel.isOpen -> panel.back()
            card.isOpen -> card.back()
            details.button.isFocused -> page.requestFocus()
            page.hasFocus() && !page.atTop -> { page.reset(); page.requestFocus() }
            page.hasFocus() && tab != Tab.HOME -> bar.tab(tab).requestFocus()
            else -> goHome()
        }
    }

    private fun goHome() {
        if (tab != Tab.HOME) show(Tab.HOME)
        page().reset()
        page().requestFocus()
    }

    /** Home was pressed: always the same place, the first app. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (page().moving != null) stopMoving()
        if (welcome != null) return
        panel.close()
        card.close()
        goHome()
    }

    private fun restoreFocus() {
        if (welcome != null) { welcome?.ask(); return }
        if (panel.isOpen || card.isOpen || root.findFocus() != null && root.findFocus() !== root) return
        if (!page().requestFocus()) bar.tab(tab).requestFocus()
    }

    /** Crossing between the menu and the page is decided here rather than by whatever happens to be nearest. */
    private inner class Root(context: Context) : FrameLayout(context) {
        override fun focusSearch(focused: View?, direction: Int): View? {
            focused ?: return super.focusSearch(focused, direction)
            val inBar = isIn(focused, bar)
            val field = search?.takeIf { tab == Tab.SEARCH }
            fun top(): View? = if (tab != Tab.HOME || featured.isEmpty()) null else { showFeatured(now = true); details.button }
            return when {
                focused === details.button -> when (direction) { View.FOCUS_UP -> bar.tab(tab); View.FOCUS_DOWN -> page(); else -> focused }
                inBar && direction == View.FOCUS_DOWN -> field?.field ?: top() ?: page().takeIf { it.itemCount > 0 } ?: focused
                inBar && direction == View.FOCUS_UP -> focused
                field != null && isIn(focused, field) -> when (direction) {
                    View.FOCUS_UP -> bar.tab(tab)
                    View.FOCUS_DOWN -> page().takeIf { it.itemCount > 0 } ?: focused
                    else -> focused
                }
                isIn(focused, page()) && direction == View.FOCUS_UP -> field?.field ?: top() ?: bar.tab(tab)
                inBar -> super.focusSearch(focused, direction)?.takeIf { isIn(it, bar) } ?: focused
                else -> focused
            }
        }

        private fun isIn(view: View, group: ViewGroup): Boolean {
            var v: Any? = view
            while (v is View) { if (v === group) return true; v = v.parent }
            return false
        }
    }

    private val RowsPage.itemCount get() = adapter?.itemCount ?: 0

    private fun match() = FrameLayout.LayoutParams(-1, -1)

    private companion object {
        const val PINS = "pins"
        val GENRE_NAMES = mapOf(
            "Action" to R.string.genre_action, "Comedy" to R.string.genre_comedy, "Drama" to R.string.genre_drama, "Thriller" to R.string.genre_thriller,
            "Sci-Fi" to R.string.genre_scifi, "Crime" to R.string.genre_crime, "Animation" to R.string.genre_animation, "Fantasy" to R.string.genre_fantasy,
            "Horror" to R.string.genre_horror, "Family" to R.string.genre_family, "Documentary" to R.string.genre_documentary,
            "Adventure" to R.string.genre_adventure, "Mystery" to R.string.genre_mystery, "Romance" to R.string.genre_romance, "Biography" to R.string.genre_biography,
            "History" to R.string.genre_history, "War" to R.string.genre_war, "Music" to R.string.genre_music, "Sport" to R.string.genre_sport, "Western" to R.string.genre_western,
        )
        /** The ones with a row of their own. */
        val GENRES = GENRE_NAMES.keys.take(11)
        /** The settings page to open again after [rebuild]. */
        var reopen: String? = null
        val FEATURED = Title.Type.entries.map { Source(it, Source.Kind.POPULAR) }
        val FINISH = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_NUMPAD_ENTER)
        val ARROWS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
    }
}
