package tv.lume.launcher

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri

/**
 * Hands a title over to an app that can show that very title. Only apps whose links are known to work are
 * here; those that merely search their own library, or ignore what they are given, stay plain tiles.
 */
object Opener {
    /** [detail] says what will happen; [intent] is null when the app needs a number this title doesn't have. */
    class Target(val pkg: String, val label: String, val detail: Int, val intent: (Title) -> Intent?)

    fun isYouTube(pkg: String) = pkg.contains("smarttube") || pkg.contains("smartyoutube") || pkg.contains("youtube") || pkg == "com.teamsmart.videomanager.tv"

    fun searchText(title: Title) = listOfNotNull(title.name, title.years?.take(4), "trailer").joinToString(" ")

    fun stremio(t: Title) = t.imdbId?.let { "stremio:///detail/${t.type.path}/$it" + if (t.type == Title.Type.MOVIE) "/$it" else "" }
    fun nuvio(t: Title) = t.imdbId?.let { "nuvio://detail/${t.type.path}/$it" }
    fun tmdb(t: Title) = t.tmdb?.let { "https://www.themoviedb.org/${if (t.type == Title.Type.MOVIE) "movie" else "tv"}/$it" }
    fun imdb(t: Title) = t.imdbId?.let { "https://www.imdb.com/title/$it/" }

    /** Installed apps that take this title, the one used last first. */
    fun targets(context: Context, title: Title): List<Target> {
        fun pages(probe: String, uri: (Title) -> String?) = handlers(context, view(probe)).map { pkg ->
            Target(pkg, label(context, pkg), R.string.opens_page) { t -> uri(t)?.let { view(it).setPackage(pkg) } }
        }
        val wholphin = handlers(context, wholphin("x")).map { pkg -> Target(pkg, label(context, pkg), R.string.opens_search) { t -> wholphin(t.name).setPackage(pkg) } }
        val last = Prefs(context).titleApp
        return (pages("stremio:///detail/movie/tt0", ::stremio) + pages("nuvio://detail/movie/tt0", ::nuvio) +
            pages("https://www.themoviedb.org/movie/1", ::tmdb) + wholphin + pages("https://www.imdb.com/title/tt0111161/", ::imdb))
            .distinctBy { it.pkg }.filter { it.intent(title) != null }.sortedBy { it.pkg != last }
    }

    /** SmartTube ahead of the stock app where both are installed: nobody sideloads it by accident. */
    fun trailer(context: Context): Target? = handlers(context, view("https://www.youtube.com/results?search_query=x")).filter(::isYouTube)
        .minByOrNull { it.contains("google") }?.let { pkg ->
            Target(pkg, label(context, pkg), R.string.trailer) { t ->
                val uri = Uri.parse("https://www.youtube.com").buildUpon()
                view((if (t.trailer != null) uri.path("watch").appendQueryParameter("v", t.trailer) else uri.path("results").appendQueryParameter("search_query", searchText(t))).toString()).setPackage(pkg)
            }
        }

    fun icon(context: Context, pkg: String): Drawable? = runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()

    private fun view(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The Jellyfin app Wholphin documents this link; it opens its search with the name filled in. */
    private fun wholphin(name: String) = Intent(Intent.ACTION_SEARCH, Uri.parse("wholphin://search").buildUpon().appendQueryParameter("query", name).build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Apps that claim the link; Android TV's stand-in "browser" and real browsers claim everything and don't count. */
    private fun handlers(context: Context, intent: Intent): List<String> =
        context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.distinct()
            .filter { it != context.packageName && !it.contains("frameworkpackagestubs") && !isBrowser(context, it) }

    private fun isBrowser(context: Context, pkg: String) =
        context.packageManager.queryIntentActivities(view("https://example.org/").setPackage(pkg), 0).isNotEmpty()

    private fun label(context: Context, pkg: String): String = runCatching {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    }.getOrDefault(pkg)
}
