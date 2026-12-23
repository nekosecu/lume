package tv.lume.launcher

import android.Manifest
import android.content.ComponentName
import android.content.ContentProviderClient
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.audiofx.Visualizer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** Android shows what is playing only to apps with notification access. That is all this is for: it reads none. */
class MusicAccess : NotificationListenerService()

class Track(val title: String, val artist: String, val art: Bitmap?, val duration: Long, val unnamed: Boolean = false)

/**
 * Keeps the player running while Lume shows what it plays. An app that plays without telling Android so, as SmartTube does
 * in the background, is frozen three minutes after it leaves the screen, and the sound stops while the track seems to go on.
 * Android spares an app that one on the screen is using, so Lume holds on to one of the doors the player leaves open to
 * everyone (a content provider), and never asks anything through it. A player without such a door is left as it is.
 */
private class Awake(private val context: Context) {
    private var name: String? = null
    private var held: ContentProviderClient? = null

    @Synchronized fun hold(player: String) {
        if (player == name || player == context.packageName) return
        letGo()
        name = player
        // Not on the main thread: an app that isn't running would first be started.
        Thread {
            val got = runCatching {
                context.packageManager.getPackageInfo(player, PackageManager.GET_PROVIDERS).providers.orEmpty()
                    .firstOrNull { it.exported && it.isEnabled && it.readPermission == null && it.processName == player && it.authority != null }
                    // "Unstable": if the player crashes, Lume does not go down with it.
                    ?.let { context.contentResolver.acquireUnstableContentProviderClient(it.authority.substringBefore(';')) }
            }.getOrNull()
            synchronized(this) { if (name == player && held == null) held = got else got?.close() }
        }.start()
    }

    @Synchronized fun letGo() { name = null; held?.close(); held = null }
}

/** What is playing in any app right now. Main thread only. */
class Music(private val context: Context, private val onChange: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val me = ComponentName(context, MusicAccess::class.java)
    private var controller: MediaController? = null
    private var request: Images.Request? = null
    private val awake = Awake(context)

    var track: Track? = null
        private set
    /** On its way to the next song counts as playing. */
    val playing get() = controller?.playbackState?.state in BUSY
    val paused get() = controller?.playbackState?.state == PlaybackState.STATE_PAUSED

    val position: Long get() {
        val state = controller?.playbackState ?: return 0
        val since = if (state.state == PlaybackState.STATE_PLAYING) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        return state.position + since
    }

    // ---- What the remote may ask of the player. False when the player doesn't offer it. ----

    private fun ask(vararg actions: Long, order: MediaController.TransportControls.() -> Unit): Boolean {
        val c = controller ?: return false
        val offered = c.playbackState?.actions ?: 0
        if (actions.none { offered and it != 0L }) return false
        c.transportControls.order()
        return true
    }
    fun next() = ask(PlaybackState.ACTION_SKIP_TO_NEXT) { skipToNext() }
    fun previous() = ask(PlaybackState.ACTION_SKIP_TO_PREVIOUS) { skipToPrevious() }
    fun pause() = ask(PlaybackState.ACTION_PAUSE, PlaybackState.ACTION_PLAY_PAUSE) { pause() }
    fun play() = ask(PlaybackState.ACTION_PLAY, PlaybackState.ACTION_PLAY_PAUSE) { play() }
    fun seek(to: Long) = ask(PlaybackState.ACTION_SEEK_TO) { seekTo(to) }
    val seekable get() = (track?.duration ?: 0) > 0 && (controller?.playbackState?.actions ?: 0) and PlaybackState.ACTION_SEEK_TO != 0L

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { choose(it.orEmpty()) }
    private val changes = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = read()
        override fun onPlaybackStateChanged(state: PlaybackState?) { if (!playing) again() else { controller?.let { awake.hold(it.packageName) }; if (track == null) read() else onChange() } }
        override fun onSessionDestroyed() = again()
    }

    fun start() {
        if (!allowed(context)) return
        runCatching { manager.addOnActiveSessionsChangedListener(sessions, me, main); again() }
    }

    fun stop() {
        runCatching { manager.removeOnActiveSessionsChangedListener(sessions) }
        controller?.unregisterCallback(changes)
        controller = null
        waiting = false; main.removeCallbacks(unnamed)
        awake.letGo()
        request?.cancel()
    }

    private fun again() = choose(runCatching { manager.getActiveSessions(me) }.getOrDefault(emptyList()))

    private fun choose(all: List<MediaController>) {
        val next = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull { it.sessionToken == controller?.sessionToken } ?: all.firstOrNull()
        if (next?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(changes)
            controller = next
            if (track?.unnamed == true) track = null
            next?.registerCallback(changes, main)
        }
        if (playing) controller?.let { awake.hold(it.packageName) }
        read()
    }

    /** Some players leave out the name of what they play. Between two songs that lasts a moment; after that the player's own name stands in. */
    private var waiting = false
    private val unnamed = Runnable {
        waiting = false
        val player = controller?.packageName
        if (playing && track == null && player != null) {
            val name = runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(player, 0)) }.toString() }.getOrDefault(player)
            track = Track(name, "", null, 0, unnamed = true); onChange()
        }
    }

    private fun read() {
        request?.cancel()
        val data = controller?.metadata
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { k -> data?.getText(k)?.toString()?.takeIf(String::isNotBlank) }.orEmpty()
        val title = text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE)
        if (data == null || title.isEmpty()) {
            if (track?.unnamed != true) track = null
            if (playing && track == null && !waiting) { waiting = true; main.postDelayed(unnamed, 3_000) }
            return onChange()
        }
        waiting = false; main.removeCallbacks(unnamed)
        val artist = text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val length = data.getLong(MediaMetadata.METADATA_KEY_DURATION)
        // Some players publish the cover under a key of their own, which only the summary finds.
        val ready = listOf(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON).firstNotNullOfOrNull { data.getBitmap(it) }
            ?: data.description.iconBitmap
        val before = track
        val same = before != null && before.title == title && before.artist == artist
        track = Track(title, artist, ready ?: before?.art?.takeIf { same }, length)
        onChange()
        if (ready != null || track?.art != null) return
        val link = text(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            .ifEmpty { data.description.iconUri?.toString().orEmpty() }.replaceFirst("http://", "https://")
        fun got(art: Bitmap) { if (track?.title == title) { track = Track(title, artist, art, length); onChange() } }
        if (link.startsWith("https://")) request = Images.load(link, 640) { got(it) }
        else if (link.startsWith("content://")) Thread {
            val art = runCatching { context.contentResolver.openInputStream(Uri.parse(link)).use { BitmapFactory.decodeStream(it) } }.getOrNull()
            if (art != null) main.post { got(art) }
        }.start()
    }

    companion object {
        private val BUSY = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING)
        fun allowed(context: Context) = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == ComponentName(context, MusicAccess::class.java) }
    }
}

/** How loud each part of the sound is, low notes first, 0 to 1. */
object Bands {
    /** [loud]: how loud each step of pitch is, as [Spectrum] gives it. */
    fun from(loud: FloatArray, count: Int): FloatArray {
        val bins = loud.size
        // Equal steps in pitch, not in hertz, up to about 16 kHz; each band at least one bin.
        val top = bins * 0.68
        fun edge(i: Int) = maxOf(top.pow(i.toDouble() / count).toInt(), i + 1).coerceAtMost(bins - 1)
        return FloatArray(count) { i ->
            var peak = 0f
            for (k in edge(i)..maxOf(edge(i), edge(i + 1) - 1)) peak = maxOf(peak, loud[k])
            // High notes carry less energy; lifted, or the right side would lie still.
            val decibels = 20 * log10(peak.coerceAtLeast(1e-4f)) + 12f * i / count
            ((decibels + 42) / 42).coerceIn(0f, 1f)
        }
    }

    /** The rough outline of the sound in [count] points, -1 to 1: only its broad swings, so that it can be drawn as a line. */
    fun shape(data: ByteArray, count: Int): FloatArray {
        val each = (data.size / count).coerceAtLeast(1)
        var out = FloatArray(count) { i ->
            var sum = 0
            for (k in 0 until each) sum += (data[minOf(i * each + k, data.size - 1)].toInt() and 0xFF) - 128
            sum / (128f * each)
        }
        repeat(2) { val from = out; out = FloatArray(count) { i -> (from[maxOf(i - 1, 0)] + 2 * from[i] + from[minOf(i + 1, count - 1)]) / 4 } }
        val most = out.maxOf { kotlin.math.abs(it) }
        // A quiet sound has as much of a shape as a loud one.
        return if (most < 0.01f) out else FloatArray(count) { out[it] / most }
    }

    /** A calm swell for when the real sound can't be had. */
    fun calm(seconds: Float, count: Int) = FloatArray(count) { i ->
        val x = i.toFloat() / count
        (0.30f + 0.16f * sin(seconds * 1.3f + x * 7f) + 0.12f * sin(seconds * 2.1f - x * 13f) + 0.06f * sin(seconds * 3.7f + x * 29f)).coerceIn(0.04f, 1f)
    }
}

/** Listens to the TV's own output, not to a microphone. Nothing is kept. */
class Sound(private val context: Context) {
    class Heard(val bands: FloatArray, val shape: FloatArray)

    @Volatile private var tap: Visualizer? = null
    private var heardAt = 0L
    @Volatile private var latest = Heard(FloatArray(VisualView.BANDS), FloatArray(VisualView.SHAPE))

    fun start() {
        if (!allowed(context) || tap != null) return
        tap = runCatching {
            Visualizer(0).apply {
                captureSize = 1024.coerceIn(Visualizer.getCaptureSizeRange()[0], Visualizer.getCaptureSizeRange()[1])
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer, data: ByteArray, rate: Int) {
                        val lift = ceiling.of(data, 1f / 20)
                        if (ceiling.peak > 1) heardAt = SystemClock.elapsedRealtime()
                        latest = Heard(Bands.from(spectrum.of(data, lift), VisualView.BANDS), Bands.shape(data, VisualView.SHAPE))
                        scale(v)
                    }
                    override fun onFftDataCapture(v: Visualizer, data: ByteArray, rate: Int) = Unit
                }, Visualizer.getMaxCaptureRate(), true, false)
                measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
                scalingMode = Visualizer.SCALING_MODE_AS_PLAYED; asPlayed = true; faint = 0; ceiling.forget()
                enabled = true
            }
        }.getOrNull()?.also { tap = it; follow(it) }
    }

    val deep = Deep()
    val ear = Ear()
    /** Looks at the bass in between the pictures of the spectrum. */
    private fun follow(v: Visualizer) = kotlin.concurrent.thread(name = "bass", isDaemon = true) {
        val wave = ByteArray(1024); var last = SystemClock.elapsedRealtime()
        runCatching { while (tap === v) {
            SystemClock.sleep(18)
            val now = SystemClock.elapsedRealtime()
            if (v.captureSize == wave.size && v.getWaveForm(wave) == Visualizer.SUCCESS) ((now - last) / 1000f).let { deep.hear(wave, it); ear.hear(wave, it) }
            last = now
        } }
        deep.forget(); ear.forget()
    }

    private val spectrum = Spectrum()
    private val ceiling = Ceiling()
    private val measured = Visualizer.MeasurementPeakRms()
    private var asPlayed = true
    private var faint = 0

    /**
     * By default Android raises every scrap of sound to about the same height, and the drums drown in it. So the sound is
     * taken as it is played; only when the TV is turned down so far that eight bits hold next to nothing is Android's
     * raising the lesser evil.
     */
    private fun scale(v: Visualizer) {
        if (asPlayed) { faint = if (ceiling.peak < 8) faint + 1 else 0; if (faint < 80) return }
        else { if (++faint < 20) return; faint = 0; if (v.getMeasurementPeakRms(measured) != Visualizer.SUCCESS || measured.mPeak < -2000) return }
        asPlayed = !asPlayed; faint = 0; ceiling.forget()
        runCatching { v.scalingMode = if (asPlayed) Visualizer.SCALING_MODE_AS_PLAYED else Visualizer.SCALING_MODE_NORMALIZED }
    }

    fun stop() { val old = tap; tap = null; heardAt = 0; runCatching { old?.enabled = false; old?.release() } }

    /** Null when nothing has come through for a while. */
    fun heard(): Heard? = if (SystemClock.elapsedRealtime() - heardAt < 2_500) latest else null

    companion object {
        fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}
