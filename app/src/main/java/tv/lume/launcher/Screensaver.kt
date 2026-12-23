package tv.lume.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.service.dreams.DreamService
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.cos
import kotlin.math.sin

/** The sound and the cover of whatever is playing; a clock in a slow glow when nothing is. */
class Screensaver : DreamService() {
    private var view: Ambient? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The remote skips and pauses the music here too; any other key, and any key over the clock, still wakes the TV.
        isInteractive = true
        isFullscreen = true
        setContentView(Ambient(Scale.context(this)).also { view = it; it.unasked = true })
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (Ambient.elsewhere(event)) return super.dispatchKeyEvent(event)
        if (view?.key(event, false) != true && event.action == KeyEvent.ACTION_DOWN) wakeUp()
        return true
    }

    override fun onDreamingStarted() { super.onDreamingStarted(); view?.start() }
    override fun onDreamingStopped() { view?.stop(); super.onDreamingStopped() }
    override fun onDetachedFromWindow() { view?.stop(); view = null; super.onDetachedFromWindow() }
}

/** The same picture, opened by hand. */
class AmbientActivity : Activity() {
    private lateinit var view: Ambient
    override fun attachBaseContext(base: Context) { super.attachBaseContext(base); Scale.apply(this, base) }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val alone = intent.getBooleanExtra(ALONE, false)
        setContentView(Ambient(this).also { view = it; it.unasked = alone })
        // Only for as long as there is music: after that the TV may go to sleep as it always does.
        view.onPlaying = { on -> if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    override fun onStart() { super.onStart(); view.start(); if (!view.unasked) view.hint() }
    override fun onStop() { view.stop(); super.onStop() }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (Ambient.elsewhere(event)) return super.dispatchKeyEvent(event)
        if (!view.key(event, !intent.getBooleanExtra(ALONE, false)) && event.action == KeyEvent.ACTION_UP) finish()
        return true
    }
    override fun finish() { super.finish(); fade(this) }

    companion object {
        /** It opened by itself, not by a key. */
        const val ALONE = "alone"
        @Suppress("DEPRECATION")
        fun fade(from: Activity) = from.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
}

/** The moving picture, and the words on top of it. */
class Ambient(context: Context) : FrameLayout(context) {
    private val prefs = Prefs(context)
    private val wall = Walls.current(context)
    private val visual = VisualView(context)
    private val face = Face(context)
    private val music = Music(context.applicationContext) { update() }
    private val sound = Sound(context.applicationContext)
    var onPlaying: (Boolean) -> Unit = {}
    /** Nobody asked for this picture, so nobody is thinking of its keys: the first one only shows what they do. */
    var unasked = false
    private var swallow = 0
    private var running = false
    private var tinted: Bitmap? = null
    private var last: Track? = null
    /** The cover comes a moment after the title; until then the colours stay as they are. */
    private var bare = false
    private val uncover = Runnable { bare = false; tinted = null; cover = rests[0]; update() }
    private var song: String? = null

    /** Under the clock the silk has colours of its own. It starts from the chosen background and goes on from there. */
    private val rests = listOf(intArrayOf(wall.vivid, wall.second, Tone.mix(wall.vivid, wall.second, 0.5f))) + RESTS
    private var rest = 0
    private var cover = rests[0]
    private val onward = object : Runnable {
        override fun run() { rest = (rest + 1) % rests.size; if (song == null) dress(); postDelayed(this, EACH) }
    }

    /** A gap between two songs, or a pause made here, is not the end of the music. */
    private var until = 0L
    private var alive = false
    private var held = false
    private val settle = Runnable { update() }

    init {
        setBackgroundColor(0xFF000000.toInt())
        addView(visual, LayoutParams(-1, -1))
        addView(face, LayoutParams(-1, -1))
        visual.hear = sound::heard
        visual.deep = sound.deep; visual.ear = sound.ear
        visual.colours = rests[0]
        face.clock = prefs.clock
        face.accent(light(rests[0]), 0)
    }

    fun start() { if (running) return; running = true; music.start(); sound.start(); visual.start(); face.start(); update(); postDelayed(onward, EACH) }
    fun stop() { if (!running) return; running = false; removeCallbacks(onward); removeCallbacks(settle); removeCallbacks(uncover); bare = false; face.stop(); visual.stop(); music.stop(); sound.stop() }

    private fun light(colours: IntArray) = Tone.lift(colours[0], 0xFF1A1A1A.toInt())
    private fun dress() { visual.colours = rests[rest]; face.accent(light(rests[rest]), 14_000) }

    private fun update() {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        if (music.playing) held = false
        if (music.playing && music.track != null) alive = true
        else if (alive) { alive = false; until = maxOf(until, now + 3_000) }
        if (!alive && !held && now < until) { removeCallbacks(settle); postDelayed(settle, until - now + 20) }
        onPlaying(music.playing)
        // Between two songs some players have no title for a moment: that is not the end of the music either.
        val track = music.track?.takeIf { music.playing || (held && music.paused) || now < until } ?: last?.takeIf { !held && now < until }
        last = track
        if (track?.title != song) { if (song != null && track != null) visual.song(); song = track?.title; target = -1 }
        val art = track?.art
        if (art != null) { removeCallbacks(uncover); bare = false; if (art !== tinted) { tinted = art; cover = Colours.of(art) } }
        else if (track != null && tinted != null && !bare) { bare = true; postDelayed(uncover, 4_000) }
        face.calm = prefs.visual == Visual.OFF
        face.paused = track != null && held
        face.show(track, cover[0]) { if (target >= 0) target else music.position }
        if (track == null) dress() else visual.colours = cover
        visual.moon = prefs.visual == Visual.MOON
        visual.scene = when {
            track == null -> if (prefs.ground == Behind.LIGHTS) VisualView.Scene.LIGHTS else VisualView.Scene.SILK
            prefs.visual == Visual.NEON || prefs.visual == Visual.MOON -> VisualView.Scene.NEON
            prefs.visual == Visual.AURORA -> VisualView.Scene.LIGHTS
            else -> VisualView.Scene.SILK
        }
        visual.mode = if (track == null) VisualView.Mode.CALM else if (prefs.visual == Visual.OFF) VisualView.Mode.GLOW else VisualView.Mode.MUSIC
    }

    // ---- The remote ----

    /** Where a held key has got to, or -1. */
    private var target = -1L
    private var heldSince = 0L
    private var lastStep = 0L
    private var pressed = 0
    private val landed = Runnable { target = -1; face.seeking = false; face.invalidate() }

    fun hint() = face.say(context.getString(if (music.track == null || !music.playing) R.string.clock_hint else if (prefs.visual == Visual.OFF) R.string.music_hint_plain else R.string.music_hint), 4_000)

    /** Left and right change the song, held they wind through it, OK pauses, up and down go through the effects. False: not ours. */
    fun key(event: KeyEvent, clocks: Boolean): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val way = when (event.keyCode) { KeyEvent.KEYCODE_DPAD_RIGHT -> 1; KeyEvent.KEYCODE_DPAD_LEFT -> -1; else -> 0 }
        val first = down && event.repeatCount == 0
        if (event.keyCode == swallow) { if (!down) swallow = 0; return true }
        if (unasked && song != null && first && event.keyCode in OURS) { unasked = false; swallow = event.keyCode; hint(); return true }
        if (song == null) {
            val other = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            if (!clocks || (way == 0 && !other)) return false
            if (first && other) {
                prefs.ground = Behind.entries[(prefs.ground.ordinal + 1) % Behind.entries.size]
                face.say(context.getString(prefs.ground.label))
                update()
                return true
            }
            if (first) {
                prefs.clock = Clock.entries[(prefs.clock.ordinal + way).mod(Clock.entries.size)]
                face.clock = prefs.clock
                face.say("◀   ${context.getString(prefs.clock.label)}   ▶")
            }
            return true
        }
        when {
            way != 0 && first -> { pressed = way; heldSince = event.eventTime }
            way != 0 && down -> if (pressed == way) wind(way, event.eventTime)
            way != 0 -> { if (pressed == way) release(way); pressed = 0 }
            event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER -> if (first) toggle()
            event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_UP -> if (first && prefs.visual != Visual.OFF) {
                // The cover alone is a matter for the settings: whoever chose it wants no effects, and the others don't come across it.
                val shown = Visual.entries - Visual.OFF
                prefs.visual = shown[(shown.indexOf(prefs.visual) + if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1).mod(shown.size)]
                face.say("▲   ${context.getString(prefs.visual.label)}   ▼")
                update()
            }
            else -> return false
        }
        return true
    }

    /** The longer the key is held, the faster: ten seconds a second at first, then thirty, then a minute and a half. */
    private fun wind(way: Int, time: Long) {
        if (!music.seekable) { if (pressed != 0) refuse(); pressed = 0; return }
        val length = music.track?.duration ?: return
        if (!face.seeking) { removeCallbacks(landed); if (target < 0) target = music.position; face.from = target; face.seeking = true; lastStep = time }
        face.way = way
        val held = time - heldSince
        val speed = if (held < 2_500) 10 else if (held < 6_000) 30 else 90
        target = (target + way * speed * (time - lastStep)).coerceIn(0, (length - 1_000).coerceAtLeast(0))
        lastStep = time
        face.invalidate()
    }

    private fun release(way: Int) {
        if (face.seeking) {
            if (!music.seek(target)) refuse()
            // The player needs a moment to say where it is now.
            removeCallbacks(landed); postDelayed(landed, 1_200)
        } else {
            until = SystemClock.uptimeMillis() + 8_000
            if (if (way > 0) music.next() else music.previous()) face.flash(if (way > 0) Mark.NEXT else Mark.PREVIOUS) else refuse()
        }
    }

    private fun toggle() {
        if (held || music.paused) { if (music.play()) { held = false; until = SystemClock.uptimeMillis() + 8_000; face.paused = false; face.flash(Mark.PLAY) } else refuse() }
        else if (music.pause()) { held = true; face.paused = true; face.flash(Mark.PAUSE) } else refuse()
    }

    private fun refuse() = face.say(context.getString(R.string.music_refused), 2_500)

    companion object {
        /** Keys for volume and playback go where they always do. */
        fun elsewhere(event: KeyEvent) = KeyEvent.isMediaSessionKey(event.keyCode) || event.keyCode in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)

        private val OURS = listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)
        private const val EACH = 100_000L
        /** Dusk, lagoon, ember, forest, orchid. */
        private val RESTS = listOf(
            intArrayOf(0xFF7C6CF2.toInt(), 0xFFE07AA8.toInt(), 0xFF3E7BD6.toInt()),
            intArrayOf(0xFF35B8C4.toInt(), 0xFF3A6FE0.toInt(), 0xFF7FD8B0.toInt()),
            intArrayOf(0xFFF08A4B.toInt(), 0xFFC9465E.toInt(), 0xFFE8B95A.toInt()),
            intArrayOf(0xFF5DBB7A.toInt(), 0xFF2E8C8C.toInt(), 0xFFC4CF6A.toInt()),
            intArrayOf(0xFFC07AE8.toInt(), 0xFF5A5FD8.toInt(), 0xFFEE8FA0.toInt()),
        )
    }
}

private enum class Mark { NEXT, PREVIOUS, PLAY, PAUSE }

/** The clock, or the card of the current track. Drawn again once a second, not once a frame. */
private class Face(context: Context) : View(context) {
    var clock = Clock.STACKED
    private var accent = -1
    private var accentFrom = -1; private var accentTo = -1; private var accentAt = 0L; private var accentFor = 1
    /** A key is held: the bar shows where it will land. */
    var seeking = false
    var from = 0L
    var way = 1
    var paused = false
        set(value) { if (field != value) { field = value; invalidate() } }
    private var flashed: Mark? = null
    private var flash = 0f
    private var flashing: ValueAnimator? = null
    private val shape = android.graphics.Path()
    /** Without a visualisation the cover is large and has the screen to itself. */
    var calm = false

    private var track: Track? = null
    private var tint = -1
    private var position: () -> Long = { 0 }
    private var enter = 1f
    private var entering: ValueAnimator? = null
    private var said = ""
    private var saidUntil = 0L

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint(Paint.DITHER_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val heavy = resources.getFont(R.font.clock_hours)
    private val thin = resources.getFont(R.font.clock_minutes)
    private val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val box = RectF()
    private val matrix = Matrix()

    private val second = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 1000 - System.currentTimeMillis() % 1000) }
    }

    fun start() { removeCallbacks(second); second.run() }
    fun stop() { removeCallbacks(second); entering?.cancel(); flashing?.cancel(); flashed = null }

    fun show(next: Track?, colour: Int, at: () -> Long) {
        position = at; tint = colour
        val changed = next?.title != track?.title || next?.artist != track?.artist
        track = next
        if (changed) {
            entering?.cancel()
            entering = ValueAnimator.ofFloat(0f, 1f).apply { duration = 700; interpolator = android.view.animation.DecelerateInterpolator(2f); addUpdateListener { enter = it.animatedValue as Float; invalidate() }; start() }
        }
        invalidate()
    }

    fun say(what: String, millis: Long = 1_800) { said = what; saidUntil = SystemClock.uptimeMillis() + millis; postDelayed({ invalidate() }, millis + 50); invalidate() }
    /** What a key has just done, large in the middle of the screen for a moment, the way players show it. */
    fun flash(next: Mark) {
        flashed = next
        flashing?.cancel()
        flashing = ValueAnimator.ofFloat(0f, 1f).apply { duration = 950; interpolator = null; addUpdateListener { flash = it.animatedValue as Float; invalidate() }; start() }
    }
    fun accent(colour: Int, millis: Int) {
        if (colour == accentTo) return
        accentFrom = if (millis == 0) colour else accentNow(); accentTo = colour; accentAt = SystemClock.uptimeMillis(); accentFor = millis.coerceAtLeast(1)
    }
    private fun accentNow() = Tone.mix(accentFrom, accentTo, ((SystemClock.uptimeMillis() - accentAt).toFloat() / accentFor).coerceIn(0f, 1f))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Dark only where the words are, so that the picture keeps the rest of the lower edge.
        shade.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0xE0000000.toInt(), 0xB8000000.toInt(), 0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            .apply { setLocalMatrix(Matrix().apply { setScale(w * 0.60f, h * 0.46f); postTranslate(w * 0.10f, h * 1.02f) }) }
    }

    override fun onDraw(canvas: Canvas) {
        val seconds = SystemClock.elapsedRealtime() / 1000f
        accent = accentNow()
        canvas.save()
        // Nothing stays on the same pixels: the whole picture wanders slowly.
        val track = track
        val reach = if (track == null) 26 else 9
        canvas.translate(dp(reach) * sin(seconds / 97f), dp(reach) * 0.6f * cos(seconds / 71f))
        if (track == null) when (clock) { Clock.STACKED -> stacked(canvas); Clock.LINE -> line(canvas) }
        else {
            if (!calm) { canvas.drawRect(-width * 0.1f, height * 0.55f, width * 1.1f, height * 1.1f, shade) }
            if (calm) large(canvas, track) else card(canvas, track)
            write(canvas, time(), width * 0.94f, height * 0.10f, 20f, -1, 0.85f, Look.medium, Paint.Align.RIGHT)
        }
        canvas.restore()
        if (seeking && track != null) wound(canvas)
        flashed?.let { if (flash < 1f) badge(canvas, it, (flash / 0.12f).coerceAtMost(1f) * ((1 - flash) / 0.35f).coerceAtMost(1f), 0.92f + 0.12f * flash) else flashed = null }
        // The cover carries the sign while the music waits; without a cover it stays here.
        if (paused && flashed == null && !seeking && track != null && track.art == null) badge(canvas, Mark.PAUSE, 1f, 1f)
        if (SystemClock.uptimeMillis() < saidUntil) {
            // On a dark strip, or a bright thread passing behind would cross the words out.
            val half = measure(said, 17f, Look.medium) / 2 + dp(18); val y = height * 0.10f
            paint.style = Paint.Style.FILL; paint.color = 0xFF000000.toInt(); paint.alpha = 0x99
            canvas.drawRoundRect(width / 2f - half, y - dp(23), width / 2f + half, y + dp(12), dp(18).toFloat(), dp(18).toFloat(), paint)
            write(canvas, said, width / 2f, y, 17f, -1, 1f, Look.medium, Paint.Align.CENTER)
        }
    }

    // ---- Music ----

    private fun card(canvas: Canvas, t: Track) {
        val left = width * 0.06f; val bottom = height * 0.925f + (1 - enter) * dp(14); val side = if (t.art == null) 0f else dp(92).toFloat()
        cover(canvas, t, left, bottom - dp(92), side, dp(12))
        words(canvas, t, left + if (side > 0) side + dp(20) else 0f, bottom - dp(46), width * 0.58f, 25f, 16f)
    }

    private fun large(canvas: Canvas, t: Track) {
        val side = if (t.art == null) 0f else height * 0.46f
        val gap = if (side > 0) dp(44).toFloat() else 0f
        val room = minOf(width * 0.86f - side - gap, dp(430).toFloat())
        val left = (width - side - gap - room) / 2
        cover(canvas, t, left, (height - side) / 2 + (1 - enter) * dp(14), side, dp(18))
        words(canvas, t, left + side + gap, height / 2f + (1 - enter) * dp(14), room, 32f, 19f)
    }

    private fun cover(canvas: Canvas, t: Track, x: Float, y: Float, side: Float, round: Int) {
        val art = t.art ?: return
        box.set(x, y, x + side, y + side)
        val scale = maxOf(side / art.width, side / art.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate(box.centerX() - art.width * scale / 2, box.centerY() - art.height * scale / 2)
        picture.shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        picture.alpha = (enter * 255).toInt()
        canvas.drawRoundRect(box, round.toFloat(), round.toFloat(), picture)
        if (!paused) return
        paint.style = Paint.Style.FILL; paint.color = 0xFF000000.toInt(); paint.alpha = 0x8C
        canvas.drawRoundRect(box, round.toFloat(), round.toFloat(), paint)
        sign(canvas, Mark.PAUSE, box.centerX(), box.centerY(), minOf(side * 0.17f, dp(24).toFloat()), 1f)
    }

    /** Name, artist and how far along it is, centred on [middle]. */
    private fun words(canvas: Canvas, t: Track, x: Float, middle: Float, room: Float, big: Float, small: Float) {
        if (calm) {
            // Room for a second line, growing upwards from the same place.
            text.typeface = bold; text.textSize = dp(big).toFloat(); text.letterSpacing = 0f; text.textAlign = Paint.Align.LEFT; text.color = -1; text.alpha = (enter * 255).toInt()
            val lines = StaticLayout.Builder.obtain(t.title, 0, t.title.length, text, room.toInt()).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()
            canvas.save(); canvas.translate(x, middle - lines.height - dp(4)); lines.draw(canvas); canvas.restore()
        } else write(canvas, t.title, x, middle - dp(big * 0.36f), big, -1, enter, bold, Paint.Align.LEFT, room)
        write(canvas, t.artist, x, middle + dp(small * 0.95f), small, -1, 0.72f * enter, Look.medium, Paint.Align.LEFT, room)
        val y = middle + dp(small * 0.95f + 22)
        if (t.duration <= 0) return
        val r = dp(if (seeking) 3.5f else 1.75f).toFloat(); val span = minOf(room, dp(280).toFloat())
        paint.style = Paint.Style.FILL
        paint.color = -1; paint.alpha = (0x38 * enter).toInt()
        canvas.drawRoundRect(x, y - r, x + span, y + r, r, r, paint)
        paint.color = tint; paint.alpha = (255 * enter).toInt()
        canvas.drawRoundRect(x, y - r, x + span * (position().toFloat() / t.duration).coerceIn(0.012f, 1f), y + r, r, r, paint)
        if (seeking) { paint.color = -1; paint.alpha = 255; canvas.drawCircle(x + span * (position().toFloat() / t.duration).coerceIn(0f, 1f), y, dp(7).toFloat(), paint) }
        if (seeking) write(canvas, "${clock(position())} / ${clock(t.duration)}", x + span + dp(14), y + dp(5.5f), 16f, -1, 0.95f, Look.medium, Paint.Align.LEFT)
    }

    private fun clock(millis: Long): String {
        val s = millis.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** While a key is held: which way, how far from where it began, and where that is. */
    private fun wound(canvas: Canvas) {
        val at = position(); val gone = at - from
        val far = "${if (gone < 0) "−" else "+"}${clock(kotlin.math.abs(gone))}"
        val cx = width / 2f; val cy = height / 2f; val u = dp(11).toFloat()
        val wide = measure(far, 34f, bold); val gap = dp(16); val sign = u * 2.1f
        val half = maxOf((wide + gap + sign) / 2, measure(clock(at), 18f, Look.medium) / 2) + dp(30)
        paint.style = Paint.Style.FILL; paint.color = 0xFF000000.toInt(); paint.alpha = 0x99
        canvas.drawRoundRect(cx - half, cy - dp(50), cx + half, cy + dp(50), dp(26).toFloat(), dp(26).toFloat(), paint)
        // The arrows stand on the side they point to.
        val left = cx - (wide + gap + sign) / 2; val line = cy - dp(12)
        val arrows = if (way < 0) left else left + wide + gap
        shape.reset()
        for (i in 0..1) { val a = arrows + u * (1.05f * i + if (way < 0) 1.05f else 0f); shape.moveTo(a, line - u); shape.lineTo(a + u * 1.05f * way, line); shape.lineTo(a, line + u); shape.close() }
        paint.color = -1; paint.alpha = 255; canvas.drawPath(shape, paint)
        write(canvas, far, if (way < 0) left + sign + gap else left, line + dp(12), 34f, -1, 1f, bold, Paint.Align.LEFT)
        write(canvas, clock(at), cx, cy + dp(32), 18f, -1, 0.8f, Look.medium, Paint.Align.CENTER)
    }

    private fun badge(canvas: Canvas, what: Mark, seen: Float, grow: Float) {
        val cx = width / 2f; val cy = height / 2f
        paint.style = Paint.Style.FILL; paint.color = 0xFF000000.toInt(); paint.alpha = (0x99 * seen).toInt()
        canvas.drawCircle(cx, cy, dp(46) * grow, paint)
        sign(canvas, what, cx, cy, dp(17) * grow, seen)
    }

    /** The usual signs of a player, [u] being half their height. */
    private fun sign(canvas: Canvas, what: Mark, cx: Float, cy: Float, u: Float, seen: Float) {
        shape.reset()
        fun bar(at: Float, wide: Float) = shape.addRoundRect(cx + u * at, cy - u, cx + u * (at + wide), cy + u, u * 0.12f, u * 0.12f, android.graphics.Path.Direction.CW)
        fun wedge(from: Float, to: Float) { shape.moveTo(cx + u * from, cy - u); shape.lineTo(cx + u * to, cy); shape.lineTo(cx + u * from, cy + u); shape.close() }
        when (what) {
            Mark.PAUSE -> { bar(-0.75f, 0.5f); bar(0.25f, 0.5f) }
            // A triangle looks centred when its weight is, not its edges.
            Mark.PLAY -> wedge(-0.58f, 1.12f)
            Mark.NEXT -> { wedge(-0.95f, 0.6f); bar(0.68f, 0.3f) }
            Mark.PREVIOUS -> { wedge(0.95f, -0.6f); bar(-0.98f, 0.3f) }
        }
        paint.style = Paint.Style.FILL; paint.color = -1; paint.alpha = (255 * seen).toInt()
        canvas.drawPath(shape, paint)
    }

    // ---- Clocks ----

    private fun stacked(canvas: Canvas) {
        val size = height * 0.44f; val cap = size * 0.727f
        val (hour, minute) = digits()
        text.typeface = heavy; text.textSize = size; text.fontFeatureSettings = "tnum"; text.letterSpacing = -0.045f; text.textAlign = Paint.Align.LEFT
        val wide = text.measureText("00")
        val gap = dp(30)
        val (day, date) = day()
        val side = maxOf(measure(day, 30f, bold), measure(date, 20f, Look.medium))
        val left = (width - wide - gap - side) / 2
        val top = (height - cap * 2 - height * 0.05f) / 2 + cap; val low = top + cap + height * 0.05f
        fun number(value: String, y: Float, colour: Int) {
            text.typeface = heavy; text.textSize = size; text.fontFeatureSettings = "tnum"; text.letterSpacing = -0.045f; text.textAlign = Paint.Align.RIGHT
            text.color = colour; text.alpha = (enter * 255).toInt()
            canvas.drawText(value, left + wide, y, text)
        }
        number(hour, top, -1)
        number(minute, low, accent)
        text.letterSpacing = 0f
        write(canvas, day, left + wide + gap, low - dp(27), 30f, -1, enter, bold, Paint.Align.LEFT)
        write(canvas, date, left + wide + gap, low, 20f, -1, 0.75f * enter, Look.medium, Paint.Align.LEFT)
    }

    private fun line(canvas: Canvas) {
        val size = height * 0.34f
        val (hour, minute) = digits()
        val y = height * 0.52f
        text.typeface = thin; text.textSize = size; text.fontFeatureSettings = "tnum"; text.letterSpacing = -0.03f; text.color = -1; text.alpha = (enter * 255).toInt(); text.textAlign = Paint.Align.LEFT
        val gap = size * 0.13f; val h = text.measureText(hour); val whole = h + text.measureText(minute) + gap * 2
        val left = (width - whole) / 2
        canvas.drawText(hour, left, y, text)
        canvas.drawText(minute, left + h + gap * 2, y, text)
        paint.style = Paint.Style.FILL; paint.color = -1; paint.alpha = (enter * 255).toInt()
        for (up in listOf(0.19f, 0.50f)) canvas.drawCircle(left + h + gap, y - size * up, size * 0.026f, paint)
        text.letterSpacing = 0f
        val span = width * 0.36f; val x = (width - span) / 2; val at = y + height * 0.10f; val r = dp(2).toFloat()
        paint.alpha = (0x33 * enter).toInt()
        canvas.drawRoundRect(x, at - r, x + span, at + r, r, r, paint)
        paint.color = accent; paint.alpha = (enter * 255).toInt()
        canvas.drawRoundRect(x, at - r, x + (span * Calendar.getInstance().get(Calendar.SECOND) / 59f).coerceAtLeast(r * 2), at + r, r, r, paint)
        val (day, date) = day()
        write(canvas, "$day, $date", width / 2f, at + dp(42), 20f, -1, 0.75f * enter, Look.medium, Paint.Align.CENTER)
    }

    // ---- Words ----

    private fun time() = SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", context.locale()).format(Date())
    private fun digits() = time().split(':').let { it[0] to it[1] }

    /** "Tuesday" and "22 December", in the order and with the capitals that stand well on their own. */
    private fun day(): Pair<String, String> = context.locale().let { l ->
        SimpleDateFormat("EEEE", l).format(Date()).replaceFirstChar { it.titlecase(l) } to SimpleDateFormat("d MMMM", l).format(Date())
    }

    private fun measure(value: String, size: Float, face: Typeface): Float { text.typeface = face; text.textSize = dp(size).toFloat(); text.letterSpacing = 0f; return text.measureText(value) }

    private fun write(canvas: Canvas, value: String, x: Float, y: Float, size: Float, colour: Int, alpha: Float, face: Typeface, align: Paint.Align, room: Float = 0f) {
        text.typeface = face; text.textSize = dp(size).toFloat(); text.letterSpacing = 0f; text.fontFeatureSettings = null
        text.color = colour; text.alpha = (alpha * 255).toInt().coerceIn(0, 255); text.textAlign = align
        canvas.drawText(if (room > 0) TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END).toString() else value, x, y, text)
    }
}
