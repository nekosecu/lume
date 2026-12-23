package tv.lume.launcher

import android.app.Activity
import android.graphics.*
import android.media.*
import android.media.session.*
import android.os.Bundle
import kotlin.math.PI
import kotlin.math.sin

class TryItActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (intent.getBooleanExtra("stop", false)) { session?.release(); track?.release(); session = null; track = null }
        if (intent.getBooleanExtra("play", false) && track == null) { play(intent.getBooleanExtra("art", true)); track?.setVolume(intent.getFloatExtra("volume", 1f)) }
        // Writes down how crowded the picture on screen thinks the music is.
        if (intent.getBooleanExtra("listen", false)) application.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                if (a !is AmbientActivity) return
                fun find(v: android.view.View): VisualView? = v as? VisualView ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
                var last: Sound.Heard? = null; var flash = false
                fun look() {
                    val v = find(a.window.decorView)
                    if (v != null) {
                        fun field(name: String) = VisualView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(v)
                        val heard = field("before") as? Sound.Heard; val beat = field("beat") as Beat
                        val lit = (field("alchemy") as Alchemy).flares[3] > 0f
                        if (lit && !flash) android.util.Log.w("LumeFlash", "${System.currentTimeMillis()}"); flash = lit
                        if (heard !== last) for (g in 0..2) if (beat.hit[g] > 0f) android.util.Log.w("LumeHit", "$g ${beat.hit[g]}")
                        if (heard !== last) { last = heard; heard?.let { h -> android.util.Log.w("LumeBeat", "${android.os.SystemClock.elapsedRealtime()};${"%.2f".format(java.util.Locale.ROOT, beat.rush)};${(beat.level.toList() + beat.bed.toList() + listOf(beat.drift, beat.glide, beat.rattle)).joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it) }};${h.bands.joinToString("") { "%02x".format((it * 255).toInt()) }}") } }
                    }
                    if (!a.isDestroyed) a.window.decorView.postDelayed(::look, 8)
                }
                look()
                // A key held on the remote, for as long as asked.
                intent.getIntExtra("hold", 0).takeIf { it != 0 }?.let { code ->
                    val view = a.window.decorView; val from = android.os.SystemClock.uptimeMillis() + 4000; val long = intent.getIntExtra("ms", 3000)
                    var n = 0
                    fun send(action: Int) = a.dispatchKeyEvent(android.view.KeyEvent(from, android.os.SystemClock.uptimeMillis(), action, code, if (action == 0) n++ else 0))
                    fun next() { if (android.os.SystemClock.uptimeMillis() - from < long) { send(0); view.postDelayed(::next, if (n == 1) 400 else 50) } else send(1) }
                    view.postDelayed(::next, 4000)
                }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {} ; override fun onActivityStarted(a: Activity) {} ; override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {} ; override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {} ; override fun onActivityDestroyed(a: Activity) {}
        })
        if (intent.getBooleanExtra("ambient", false)) window.decorView.postDelayed({ startActivity(android.content.Intent(this, AmbientActivity::class.java)); finish() }, 300)
    }

    private fun play(withArt: Boolean) {
        val art = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        Canvas(art).run {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 600f, 600f, intent.getStringExtra("tones")?.split(",")?.map { android.graphics.Color.parseColor("#$it") }?.toIntArray() ?: if (intent.getBooleanExtra("cold", false)) intArrayOf(0xFF0B3B5A.toInt(), 0xFF1FC98B.toInt(), 0xFF7A5CF0.toInt()) else intArrayOf(0xFF2B1055.toInt(), 0xFFD53A9D.toInt(), 0xFFFFB347.toInt()), null, Shader.TileMode.CLAMP) })
            if (!intent.hasExtra("tones")) drawCircle(300f, 330f, 150f, Paint(1).apply { color = 0xFFFFE9C9.toInt() })
        }
        session = MediaSession(this, "try").apply {
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Slow Light").putString(MediaMetadata.METADATA_KEY_ARTIST, "Test track")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 240_000).apply { if (withArt) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art) }.build())
            fun state(now: Int, at: Long) = setPlaybackState(PlaybackState.Builder().setState(now, at, if (now == PlaybackState.STATE_PLAYING) 1f else 0f)
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SEEK_TO).build())
            setCallback(object : MediaSession.Callback() {
                private fun note(what: String) { android.util.Log.w("LumeAsked", what) }
                override fun onPause() { note("pause"); state(PlaybackState.STATE_PAUSED, 61_000) }
                override fun onPlay() { note("play"); state(PlaybackState.STATE_PLAYING, 61_000) }
                override fun onSkipToNext() = note("next")
                override fun onSeekTo(pos: Long) { note("seek $pos"); state(PlaybackState.STATE_PLAYING, pos) }
            })
            state(PlaybackState.STATE_PLAYING, 61_000); isActive = true
        }
        val rate = 48000
        // Two seconds, over and over: "fast" is broken drums at 180, "slow" one blow a second, otherwise a hum.
        val drums = intent.getStringExtra("drums")
        val noise = java.util.Random(4)
        fun burst(steps: List<Double>, t: Double, fade: Double) = steps.filter { it <= t }.maxOrNull()?.let { kotlin.math.exp(-(t - it) * fade) } ?: 0.0
        val sixteenth = 1 / 12.0
        val kicks = if (drums == "fast") listOf(0, 2, 10, 11, 16, 18, 22).map { it * sixteenth } else listOf(0.0, 1.0)
        val snares = if (drums == "fast") listOf(4, 7, 9, 12, 15, 20, 21, 23).map { it * sixteenth } else listOf(0.5, 1.5)
        val hats = if (drums == "fast") (0..11).map { it * 2 * sixteenth } else listOf(0.25, 0.75, 1.25, 1.75)
        var smooth = 0.0
        val data = ShortArray(rate * 2) { i ->
            val t = i.toDouble() / rate
            if (drums == null) (listOf(70.0, 220.0, 660.0, 2100.0, 6000.0).mapIndexed { k, f -> sin(2 * PI * f * t) * (0.5 + 0.5 * sin(2 * PI * t * (k + 1))) / (k + 2) }.sum() * 9000).toInt().toShort()
            else {
                val n = noise.nextGaussian(); smooth += (n - smooth) * 0.25
                ((sin(2 * PI * 60 * t) * burst(kicks, t, 18.0) * 0.8 + smooth * burst(snares, t, 25.0) * 0.8 + (n - smooth) * burst(hats, t, 45.0) * 0.15 + sin(2 * PI * 330 * t) * 0.05) * 14000).toInt().coerceIn(-32000, 32000).toShort()
            }
        }
        track = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(data.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build().apply { write(data, 0, data.size); setLoopPoints(0, data.size, -1); play() }
    }
    private companion object { var track: AudioTrack? = null; var session: MediaSession? = null }
}
