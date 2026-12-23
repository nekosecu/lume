package tv.lume.launcher

import android.content.Context
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The moving picture of the screensaver, drawn entirely by the graphics chip at 540 lines and enlarged by
 * the display hardware, so that it costs the processor next to nothing.
 *
 * There are two pictures, silk and northern lights; [scene] says which, and a change of mind is faded into. Silk feeds each picture
 * back into the next one, carried on a little and faded: that is where its trails come from. [Mode.CALM] is silk at rest, the
 * ground for the clock: slower, dimmer, deaf, and drawn softly by [Resting]. [Mode.GLOW] is three soft lights, for those who want no visualisation.
 */
class VisualView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer, Choreographer.FrameCallback {
    enum class Mode { MUSIC, CALM, GLOW }
    enum class Scene { SILK, LIGHTS, NEON }

    @Volatile var mode = Mode.GLOW
        set(value) { if (field != value) { field = value; pace() } }
    /** What is drawn, behind the clock or with the music. */
    @Volatile var scene = Scene.SILK
    /** Whether the neon is in moonlight instead of the colours of the cover. */
    @Volatile var moon = false
    /** Three colours; a change is faded into. */
    @Volatile var colours = intArrayOf(0xFFFF9A3D.toInt(), 0xFF6A4BE0.toInt(), 0xFFD5456A.toInt())
    /** Asked for every frame: the bands, or null when there is no sound to be had. */
    @Volatile var hear: () -> Sound.Heard? = { null }
    @Volatile var deep: Deep? = null
    @Volatile var ear: Ear? = null
    private val blows = FloatArray(3)

    /** Set from outside to go on to another figure at once. */

    @Volatile private var turned = false
    /** Another song has begun, or is about to. */
    fun song() { turned = true }

    private var running = false
    /** 2 on a device that can't keep up: an even thirty pictures a second look calmer than an uneven sixty. */
    @Volatile private var every = 1
    private var usual = 0.017f

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 0, 0, 0)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h > LINES) holder.setFixedSize(LINES * w / h, LINES)
    }

    fun start() { if (running) return; running = true; onResume(); pace() }
    fun stop() { if (!running) return; running = false; Choreographer.getInstance().removeFrameCallback(this); onPause() }

    /** At full speed the drawing thread keeps time by itself; the main thread has to wake only for the slower paces. */
    private fun pace() {
        Choreographer.getInstance().removeFrameCallback(this)
        if (!running) return
        val full = mode == Mode.MUSIC && every == 1
        renderMode = if (full) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY
        if (!full) Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(time: Long) {
        if (!running) return
        requestRender()
        // The glow hardly moves: ten pictures a second are plenty. Silk at rest is slow enough for thirty.
        // The next one falls on the first tick of the screen after this many milliseconds.
        Choreographer.getInstance().postFrameCallbackDelayed(this, if (mode == Mode.GLOW) 92 else 25)
    }

    // ---- From here on, the drawing thread ----

    /** A program and where its inputs are: looked up once, not at every frame. */
    private class Paint(val id: Int) {
        private fun at(name: String) = glGetUniformLocation(id, name)
        val last = at("last"); val data = at("data"); val time = at("time"); val aspect = at("aspect"); val bass = at("bass"); val pace = at("pace")
        val c1 = at("c1"); val c2 = at("c2"); val c3 = at("c3"); val flow = at("flow")
        val shape = at("shape"); val weave = at("weave"); val effect = at("effect"); val sound = at("sound"); val punch = at("punch"); val flash = at("flash"); val peel = at("peel"); val curve = at("curve"); val flare = IntArray(2) { at("flare$it") }; val clock = at("clock"); val pulse = at("pulse"); val air = at("air"); val own = at("kind"); val was = at("was"); val echo = at("echo"); val crisp = at("crisp"); val dim = at("dim")
        val share = at("share"); val sky = at("sky"); val amount = at("amount"); val k = at("k"); val strand = at("strand"); val tint = at("tint"); val tall = at("tall")
        val where = IntArray(3) { at("where$it") }; val blow = IntArray(3) { at("blow$it") }
    }

    private var trails: Paint? = null
    private var glow: Paint? = null
    private var aurora: Paint? = null
    /** How much there is of each [Scene]. */
    private val amount = FloatArray(3)
    private val neon = Neon { fragment, vertex -> link(fragment, vertex) }
    /** The lights are soft and slow: half the lines and every other picture are enough. */
    private var sky = 0
    private var skyBuffer = 0
    private var skip = false
    private var copy: Paint? = null
    private val alchemy = Alchemy()
    private var thread: Paint? = null
    private var light: Paint? = null
    private var restThread: Paint? = null
    private var restLight: Paint? = null
    /** 1 while the silk rests behind the clock, 0 while it plays; in between both are drawn, one giving way to the other. */
    private var resting = -1f
    private val sparks = ByteBuffer.allocateDirect(Alchemy.LIGHTS * Alchemy.EACH * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val beat = Beat()
    private val gain = Gain()
    private var louder = 1f
    private var before: Sound.Heard? = null
    private var since = 0f
    private var strip = 0
    private val line = ByteBuffer.allocateDirect((STEPS + 1) * 16).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        for (i in 0..STEPS) { put(i / STEPS.toFloat()); put(-1f); put(i / STEPS.toFloat()); put(1f) }
        position(0)
    }
    private var texture = 0
    private val canvases = IntArray(2)
    private val buffers = IntArray(2)
    private var turn = 0
    private var w = 1
    private var h = 1
    private var startedAt = 0L
    private var lastAt = 0L
    private val bands = FloatArray(BANDS)
    private val shown = FloatArray(9)
    private val row = ByteArray(POINTS)
    private val data = ByteBuffer.allocateDirect(POINTS)
    private val square = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // The strip never changes, so the graphics chip keeps it instead of being handed it for every line.
        val name = IntArray(1); glGenBuffers(1, name, 0); strip = name[0]
        glBindBuffer(GL_ARRAY_BUFFER, strip); line.position(0); glBufferData(GL_ARRAY_BUFFER, line.capacity() * 4, line, GL_STATIC_DRAW); glBindBuffer(GL_ARRAY_BUFFER, 0)
        trails = program(SHARED + FLOW); glow = program(SHARED + GLOW); aurora = program(AURORA)
        copy = program(SHARED + COPY)
        thread = program(SHARED + THREAD, SPIN)
        light = program(SHARED + GLIMMER, SILK + LIGHT)
        restThread = program(SHARED + Resting.THREAD, Resting.SPIN); restLight = program(SHARED + GLIMMER, Resting.SILK + LIGHT)
        neon.create()
        texture = IntArray(1).also { glGenTextures(1, it, 0) }[0]
        glBindTexture(GL_TEXTURE_2D, texture)
        smooth()
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_LUMINANCE, POINTS, 1, 0, GL_LUMINANCE, GL_UNSIGNED_BYTE, null)
        startedAt = SystemClock.elapsedRealtime(); lastAt = startedAt
        aim(1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        w = width; h = height
        if (buffers[0] != 0) { glDeleteFramebuffers(2, buffers, 0); glDeleteTextures(2, canvases, 0); glDeleteFramebuffers(1, intArrayOf(skyBuffer), 0); glDeleteTextures(1, intArrayOf(sky), 0) }
        glGenTextures(2, canvases, 0); glGenFramebuffers(2, buffers, 0)
        for (i in 0..1) canvas(canvases[i], buffers[i], w, h)
        val one = IntArray(1)
        glGenTextures(1, one, 0); sky = one[0]
        glGenFramebuffers(1, one, 0); skyBuffer = one[0]
        canvas(sky, skyBuffer, w / 2, h / 2)
    }

    private fun canvas(texture: Int, buffer: Int, w: Int, h: Int) {
        glBindTexture(GL_TEXTURE_2D, texture)
        smooth()
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glBindFramebuffer(GL_FRAMEBUFFER, buffer)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.elapsedRealtime()
        val step = ((now - lastAt) / 1000f).coerceIn(0.001f, 0.1f); lastAt = now
        val seconds = (now - startedAt) / 1000f
        if (this.mode == Mode.GLOW || this.mode == Mode.CALM || seconds < 3) usual = 0.017f else { usual += (step - usual) * 0.01f; if (every == 1 && usual > 0.0195f) { every = 2; post { pace() } } }
        val mode = mode
        listen(seconds, step, mode == Mode.CALM)
        if (turned) { turned = false; alchemy.song() }
        aim(step * if (mode == Mode.CALM) 0.12f else 0.9f)
        if (mode == Mode.GLOW) { onto(0, w, h); return paint(glow, 0, seconds, step) }

        val bass = deep.takeIf { mode != Mode.CALM && before != null }
        beat.deep = bass?.take() ?: 0f; beat.bass = bass?.level ?: -1f
        if (bass != null) ear?.let { it.take(blows); beat.strike(blows) }
        // A chip that can't add up light finely enough gets the silk instead.
        val scene = scene.let { if (it == Scene.NEON && !neon.able) Scene.SILK else it }
        if (scene != Scene.NEON || amount[0] > 0f || amount[1] > 0f) alchemy.step(step, beat, mode == Mode.CALM, before?.shape)
        val neons = scene == Scene.NEON || amount[2] > 0f
        if (neons) neon.score.step(step, beat, bands)
        for (s in Scene.entries) turnTo(s.ordinal, s == scene, step)
        val calm = mode == Mode.CALM
        resting = if (resting < 0f) { if (calm) 1f else 0f } else (resting + if (calm) step / 2.5f else -step / 1.4f).coerceIn(0f, 1f)
        val threads = amount[0] > 0f
        val lively = 1f - resting
        // At rest there are only thirty pictures a second to begin with.
        skip = !skip && !calm
        val far = aurora
        if (amount[1] > 0f && !skip && far != null) { onto(skyBuffer, w / 2, h / 2); silk(far); paint(far, 0, seconds, step) }
        if (threads) { onto(buffers[turn], w, h); paint(trails, canvases[1 - turn], seconds, step); if (resting > 0f) restThread?.let { rest(it, resting) }; if (lively > 0f) thread?.let { spin(it, lively) } }
        if (neons) neon.draw(w, h, step, shown, moon, square)
        onto(0, w, h)
        if (threads || amount[1] > 0f) paint(copy, canvases[turn], seconds, step) else { glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT) }
        if (threads) { if (resting > 0f) restLight?.let { scatter(it, resting) }; if (lively > 0f) light?.let { scatter(it, lively) }; turn = 1 - turn }
        if (neons && neon.able) neon.show(amount[2].let { it * it * (3 - 2 * it) }, square)
    }

    private fun turnTo(i: Int, on: Boolean, step: Float) { val by = step / 1.4f; amount[i] = (amount[i] + if (on) by else -by).coerceIn(0f, 1f) }
    private fun onto(buffer: Int, w: Int, h: Int) { glBindFramebuffer(GL_FRAMEBUFFER, buffer); glViewport(0, 0, w, h) }

    private fun bass() = (bands[0] + bands[1] + bands[2] + bands[3] + bands[4]) / 5

    private fun paint(p: Paint?, last: Int, seconds: Float, step: Float) {
        if (p == null) { glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT); return }
        glUseProgram(p.id)
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, last); glUniform1i(p.last, 0)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, texture); glUniform1i(p.data, 1)
        if (p.sky >= 0) { glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, sky); glUniform1i(p.sky, 2); glUniform2fv(p.amount, 1, amount, 0); glUniform3fv(p.air, 1, alchemy.air, 0) }
        // Long sessions would wear out the shaders' arithmetic; every motion repeats well before this.
        glUniform1f(p.time, seconds % 3600f)
        glUniform1f(p.aspect, w.toFloat() / h)
        glUniform1f(p.bass, bass())
        glUniform1f(p.pace, step * 60)
        glUniform3fv(p.c1, 1, shown, 0); glUniform3fv(p.c2, 1, shown, 3); glUniform3fv(p.c3, 1, shown, 6)
        glUniform4fv(p.flow, 1, alchemy.flow, 0); glUniform1f(p.dim, 1f - 0.32f * alchemy.rest); glUniform1f(p.crisp, 1f - resting.coerceAtLeast(0f))
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, square)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun silk(p: Paint, from: Alchemy.Print = alchemy.live) {
        glUseProgram(p.id)
        glUniform1f(p.aspect, w.toFloat() / h); glUniform1f(p.tint, alchemy.tint)
        glUniform3fv(p.c1, 1, shown, 0); glUniform3fv(p.c2, 1, shown, 3); glUniform3fv(p.c3, 1, shown, 6)
        glUniform4fv(p.shape, 1, alchemy.now, 0); glUniform4fv(p.weave, 1, alchemy.now, 4); glUniform4fv(p.effect, 1, alchemy.now, 8)
        glUniform4fv(p.own, 1, OWN, 0); glUniform4f(p.echo, 0f, 0f, 1f, 1f)
        stand(p, from)
    }

    /** Puts the silk where it is, or where it was when a print was taken. */
    private fun stand(p: Paint, from: Alchemy.Print) {
        if (p.was >= 0) return glUniform4fv(p.was, 16, from.packed, 0)
        glUniform1f(p.clock, from.clock)
        glUniform3fv(p.sound, 1, from.sound, 0); glUniform3fv(p.punch, 1, from.punch, 0); glUniform3fv(p.flash, 1, from.flash, 0)
        glUniform3fv(p.pulse, 1, from.pulse, 0); glUniform3fv(p.air, 1, from.air, 0)
        for (k in 0..2) { glUniform4fv(p.where[k], 1, from.places, k * 4); glUniform4fv(p.blow[k], 1, from.blows, k * 4) }
    }

    /** The three threads, laid over the trails like wet paint. */
    private fun rest(p: Paint, much: Float) {
        silk(p)
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnableVertexAttribArray(0)
        glBindBuffer(GL_ARRAY_BUFFER, strip); glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
        for (k in 0..2) for (layer in Resting.LAYERS[k]) {
            // The middle strand is the thread, the others are its finer company.
            glUniform1f(p.k, k.toFloat()); glUniform1f(p.strand, layer); glUniform1f(p.share, much * if (layer == 0f) 1f else alchemy.fine)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, (STEPS + 1) * 2)
        }
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glDisable(GL_BLEND)
    }

    private fun spin(p: Paint, much: Float) {
        silk(p)
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnableVertexAttribArray(0)
        glBindBuffer(GL_ARRAY_BUFFER, strip); glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
        for (i in 0..1) glUniform4fv(p.flare[i], 1, alchemy.flares, i * 4)
        // First what has come off, so that it lies behind the silk.
        for (line in alchemy.peels) if (line.alive) {
            glUniform1f(p.k, line.thread.toFloat()); glUniform1f(p.strand, 0f); glUniform1f(p.share, line.light * much)
            glUniform4f(p.peel, line.off, line.swing, line.place, 1f); glUniform1fv(p.curve, SHAPE, line.shape, 0)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, (STEPS + 1) * 2)
        }
        glUniform4f(p.peel, 0f, 0f, 0f, 0f)
        // The prints first, the oldest and farthest at the very back.
        for (n in Alchemy.PRINTS - 1 downTo 0) {
            val print = alchemy.print(n) ?: continue
            val age = print.age / Alchemy.STAY
            if (age >= 1f) continue
            stand(p, print)
            glUniform1f(p.strand, 0f); glUniform1f(p.share, much)
            for (k in 0..2) {
                // Every blow leaves a brighter line, which can be watched going away.
                val light = (0.62f + 0.75f * print.flash[k]) * (1 - age * age) * (1 - 0.35f * age) * (print.age / 0.05f).coerceAtMost(1f)
                glUniform1f(p.k, k.toFloat()); glUniform4f(p.own, (0.50f + 0.35f * print.flash[k]) * SHEET[k], light, k.toFloat(), 1f)
                glUniform4f(p.echo, print.age, if (k == 1) -1f else 1f, 0f, 0f)
                glDrawArrays(GL_TRIANGLE_STRIP, 0, (STEPS + 1) * 2)
            }
        }
        stand(p, alchemy.live); glUniform4f(p.echo, 0f, 0f, 0f, 0f)
        glUniform1f(p.strand, 0f); glUniform1f(p.share, much); glUniform4fv(p.own, 1, OWN, 0)
        for (k in 0..2) { glUniform1f(p.k, k.toFloat()); glDrawArrays(GL_TRIANGLE_STRIP, 0, (STEPS + 1) * 2) }
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glDisable(GL_BLEND)
    }

    private val still = FloatArray(64)
    private fun scatter(p: Paint, much: Float) {
        val count = alchemy.lights(sparks)
        if (count == 0) return
        silk(p)
        // The lights go with the silk, but a blow that runs along a thread passes under it.
        alchemy.live.packed.copyInto(still); still.fill(0f, 52); glUniform4fv(p.was, 16, still, 0)
        glUniform1f(p.tall, h.toFloat()); glUniform1f(p.share, amount[0] * much)
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE)
        glEnableVertexAttribArray(0); glEnableVertexAttribArray(1)
        sparks.position(0); glVertexAttribPointer(0, 2, GL_FLOAT, false, Alchemy.EACH * 4, sparks)
        sparks.position(2); glVertexAttribPointer(1, 4, GL_FLOAT, false, Alchemy.EACH * 4, sparks)
        glDrawArrays(GL_POINTS, 0, count)
        glDisableVertexAttribArray(1); glDisable(GL_BLEND)
    }

    /** Rises at once with the sound and sinks slowly, then goes to the chip as a tiny picture. */
    private fun listen(seconds: Float, step: Float, deaf: Boolean) {
        val heard = if (deaf) null else hear()
        val target = heard?.bands ?: Bands.calm(seconds, BANDS)
        since += step
        if (heard == null) { beat.forget(step); since = 0f }
        else if (heard !== before) { louder = gain.next(heard.bands, since); beat.hear(heard.bands, since); since = 0f }
        else beat.quiet()
        before = heard
        if (heard == null) louder += (1f - louder) * (step * 2f).coerceAtMost(1f)
        val up = (step * 24f).coerceAtMost(1f); val down = (step * 6f).coerceAtMost(1f)
        for (i in 0 until BANDS) { val to = (target[i] * louder).coerceAtMost(1f); bands[i] += (to - bands[i]) * if (to > bands[i]) up else down }
        for (i in 0 until POINTS) {
            val x = ((i + 0.5f) / POINTS * BANDS - 0.5f).coerceIn(0f, BANDS - 1f)
            val a = x.toInt(); val b = (a + 1).coerceAtMost(BANDS - 1)
            row[i] = ((bands[a] + (bands[b] - bands[a]) * (x - a)) * 255).toInt().coerceIn(0, 255).toByte()
        }
        data.position(0); data.put(row); data.position(0)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, texture)
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, POINTS, 1, GL_LUMINANCE, GL_UNSIGNED_BYTE, data)
    }

    private fun aim(share: Float) {
        val to = colours
        val part = share.coerceAtMost(1f)
        for (i in 0..2) for (k in 0..2) shown[i * 3 + k] += (((to[i] shr (16 - 8 * k)) and 0xFF) / 255f - shown[i * 3 + k]) * part
    }

    private fun smooth() {
        for ((what, how) in listOf(GL_TEXTURE_MIN_FILTER to GL_LINEAR, GL_TEXTURE_MAG_FILTER to GL_LINEAR, GL_TEXTURE_WRAP_S to GL_CLAMP_TO_EDGE, GL_TEXTURE_WRAP_T to GL_CLAMP_TO_EDGE)) glTexParameteri(GL_TEXTURE_2D, what, how)
    }

    private fun program(fragment: String, vertex: String = VERTEX) = link(fragment, vertex)?.let { Paint(it) }

    private fun link(fragment: String, vertex: String): Int? {
        val out = glCreateProgram()
        for ((kind, code) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val shader = glCreateShader(kind)
            glShaderSource(shader, code); glCompileShader(shader)
            val ok = IntArray(1).also { glGetShaderiv(shader, GL_COMPILE_STATUS, it, 0) }[0]
            if (ok == 0) { Log.w("Lume", "Visual: ${glGetShaderInfoLog(shader)}"); return null }
            glAttachShader(out, shader)
        }
        glBindAttribLocation(out, 0, "corner"); glBindAttribLocation(out, 1, "drift")
        glLinkProgram(out)
        return if (IntArray(1).also { glGetProgramiv(out, GL_LINK_STATUS, it, 0) }[0] == 0) { Log.w("Lume", "Visual: ${glGetProgramInfoLog(out)}"); null } else out
    }

    companion object {
        /** How thick the lines of each sheet are: cloth, threads, hairs. */
        private val SHEET = floatArrayOf(1.05f, 0.95f, 0.80f)
        const val BANDS = 64
        const val POINTS = 256
        const val SHAPE = 16
        private val OWN = floatArrayOf(1f, 1f, 0f, 0f)
        private const val LINES = 540
        /** Pieces a thread is made of. */
        private const val STEPS = 160

        private const val VERTEX = "attribute vec2 corner; varying vec2 uv; void main() { uv = corner * 0.5 + 0.5; gl_Position = vec4(corner, 0.0, 1.0); }"

        private const val SHARED = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 uv;
uniform sampler2D last, data;
uniform float time, aspect, bass, pace;
uniform vec3 c1, c2, c3;
float band(float x) { return texture2D(data, vec2(x, 0.5)).r; }
vec3 hue(float t) { t = fract(t) * 3.0; return t < 1.0 ? mix(c1, c2, t) : t < 2.0 ? mix(c2, c3, t - 1.0) : mix(c3, c1, t - 2.0); }
// A grain finer than one step of colour hides the steps of dark gradients.
float grain(vec2 p) { return (fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0; }
"""

        /** What the threads leave behind: carried outward from one fixed point, a little darker every time. */
        private const val FLOW = """
uniform float crisp;    // 0 at rest, when the trails are the picture
uniform vec4 flow;      // outward from the middle, twist, and a wind across the whole screen
void main() {
  vec2 p = (uv - vec2(0.5, 0.54)) * vec2(aspect, 1.0);
  float r = length(p);
  float spin = flow.y * (0.45 - r) * pace;
  vec2 q = mat2(cos(spin), -sin(spin), sin(spin), cos(spin)) * p * (1.0 - flow.x * pace) - flow.zw * pace;
  q += 0.0011 * pace * vec2(sin(p.y * 7.0 + time * 0.5), cos(p.x * 6.0 - time * 0.4));
  vec2 from = q / vec2(aspect, 1.0) + vec2(0.5, 0.54);
  // What blows in from beyond the screen repeats its edge, and dies away quickly, or it would draw streaks.
  vec2 beyond = 1.0 - step(vec2(0.0), from) * step(from, vec2(1.0));
  vec3 old = texture2D(last, from).rgb * (1.0 - 0.07 * beyond.x) * (1.0 - 0.16 * beyond.y);
  // A line that has moved on goes at once; only the faint mist of it stays. Otherwise neighbours would melt into one.
  float bright = smoothstep(0.05, 0.45, max(old.r, max(old.g, old.b)));
  gl_FragColor = vec4(max(old * pow(mix(0.971, 0.84, bright * crisp), pace) - 0.0028 * pace, 0.0), 1.0);
}"""

        /**
         * Silk: long waves from beyond one edge of the screen to beyond the other. Along a thread x only ever grows, so
         * a thread cannot loop, crease or close around a hole, whatever its mood. Each thread is three strands, which
         * lie on one another in some places and part in others.
         */
        internal const val HEAD = """
precision highp float;
uniform vec4 shape;     // height of the long wave, height of the short one, how close the waves are, depth
uniform vec4 weave;     // how far the strands part, how far the threads fan out, how much they wind round each other, sway
uniform vec4 effect;    // glint, fireflies, blur of what is far, shimmer
// Where the threads stand, or stood, in one bundle: it is sent for every print, and one piece travels faster than fifteen.
uniform vec4 was[16];
#define clock was[0].x
#define nod was[0].y      // from one side to the other with every beat
#define voice was[0].z    // a long note being sung
#define tune was[0].w     // and whether it is a high one
#define sound was[1].xyz   // the held notes: low, middle, high
#define spread was[1].w    // how far everything is spread, 1 for the usual
#define awake was[2].w     // 0 while only the clock is shown
#define punch was[2].xyz   // how far the last blows have pushed, in the same three
#define flash was[3].xyz   // and how brightly: light is quick, cloth is not
#define pulse was[4].xyz   // a clock for each thread
#define air was[5].xyz     // the held notes darker or brighter, how much they change, the rattle up high
uniform vec4 kind;       // this line itself: thickness, brightness, whom it listens to, 1 for the company of a thread
uniform vec4 echo;       // a print of the thread: seconds since it was taken, which way it drifts
// was[6] to was[9]: how loud each part of the sound is, five to a thread
uniform float aspect;
// The threads are three players, not one: k 0 is the bass, broad and heavy; 1 the melody; 2 the hats, light and quick.
float mine(vec3 v, float k) { return k < 0.5 ? v.x : k < 1.5 ? v.y : v.z; }
// four blows running along each thread: where, and how high
#define where0 was[10]
#define where1 was[11]
#define where2 was[12]
#define blow0 was[13]
#define blow1 was[14]
#define blow2 was[15]
vec4 blows(float s, float k) {
  vec4 d = s - (k < 0.5 ? where0 : k < 1.5 ? where1 : where2);
  return exp(-d * d * mine(vec3(26.0, 60.0, 120.0), k)) * (k < 0.5 ? blow0 : k < 1.5 ? blow1 : blow2);
}
// The sound itself draws the line: each part of it bends the thread in a curve of its own, deep parts in wide ones.
float drawn(float s, float k, float o) {
  float a = 0.0, b = 0.0, c = 0.0, d = 0.0, e = 0.0;
  if (k < 0.5) { a = was[6].x; b = was[6].y; c = was[6].z; d = was[6].w; e = was[7].x; }
  else if (k < 1.5) { a = was[7].y; b = was[7].z; c = was[7].w; d = was[8].x; e = was[8].y; }
  else { a = was[8].z; b = was[8].w; c = was[9].x; d = was[9].y; e = was[9].z; }
  float q = k * 1.7;
  return a * 0.150 * sin(s * 1.5 + o * 0.50 + q) + b * 0.125 * sin(s * 2.4 - o * 0.62 + q * 2.0 + 1.3)
       + c * 0.095 * sin(s * 3.5 + o * 0.75 + q * 3.0 + 2.9) + d * 0.065 * sin(s * 4.9 - o * 0.90 + q + 4.1) + e * 0.044 * sin(s * 6.6 + o * 1.10 + q * 2.0 + 5.2);
}
"""
        private const val SILK = HEAD + """
vec2 at(float s, float k, float strand, out float depth) {
  float t = clock * 0.33;
  float o = mine(pulse, k) * 0.33;
  float held = mine(sound, k), hit = mine(punch, k);
  // The held notes raise and lower the long waves, slowly.
  float swell = 0.66 + 0.62 * held + 0.20 * hit;
  float close = shape.z * mine(vec3(0.80, 1.0, 1.22), k);
  float own = shape.x * mine(vec3(1.25, 1.0, 0.72), k) * sin(s * close + o + k * 1.9) * swell * 0.72
            + shape.y * mine(vec3(0.40, 1.0, 1.40), k) * sin(s * close * 1.76 - o * 1.31 + k * 1.1) * (0.6 + 0.8 * held);
  if (k > 1.5) {
    // The third is a climber: for a while it winds round the second instead of going its own way, then lets go again.
    float o1 = pulse.y * 0.33;
    float stem = shape.x * sin(s * shape.z + o1 + 1.9) * (0.66 + 0.62 * sound.y) * 0.72 - 0.17;
    own = mix(own, stem + 0.135 * sin(s * 5.2 - o * 1.1), 0.75 * smoothstep(-0.35, 0.55, sin(t * 0.37 + 1.0)));
  }
  // Wound round one another they share a step, and each still leans ahead or behind it.
  float turn = s * shape.z * 1.25 + t * 1.2 + k * 2.0944 + 0.35 * sin(o * 0.7 + k * 2.0);
  float y = mix(own, shape.x * 1.15 * sin(turn) * swell * (0.70 + 0.30 * sin(s * 1.3 - t * 0.5)), weave.z);
  depth = mix(sin(s * 2.2 - o * 0.8 + k * 1.4), cos(turn), weave.z) * shape.w;
  // Each has a height of its own to come back to, so they meet and part instead of lying on one another.
  y += (k - 1.0) * 0.17 * (0.35 + 0.65 * spread) * (1.0 - 0.8 * weave.z);
  // When the harmony moves, the melody bends with it, and the bass a little the other way.
  y += air.x * mine(vec3(-0.035, 0.085, 0.045), k) * cos(s * 1.2 + k * 1.3 - t * 0.6);
  // The beat rocks them all, the bass against the other two.
  y += nod * mine(vec3(-0.080, 0.105, 0.070), k) * cos(s * 1.1 + k * 1.3 - t * 0.6);
  // A held voice lifts the melody in one long arch, higher for a high note, and the other two give way a little.
  y += voice * (k > 0.5 && k < 1.5 ? 0.150 + 0.060 * tune : -0.030) * cos(s * 1.4 - t * 0.5);
  // A kick heaves the bass in one wide curve; a snare throws the strands of the melody apart.
  float top = s - 0.30 * sin(t * 0.55 + k);
  y += hit * mine(vec3(0.250, 0.070, 0.0), k) * (1.35 * exp(-top * top * 3.2) - 0.35);
  // The bass is one solid band, the melody lies in open layers, the hats are a few loose hairs.
  float apart = (weave.x + 0.028) * mine(vec3(0.75, 1.75, 1.25), k) + hit * mine(vec3(0.014, 0.060, 0.026), k) ;
  // The strands swing apart and back together, each place at its own time.
  // Each a step after its neighbour, so they never close into one line but wind past one another like a net in the wind.
  float bend = s * 1.9 + o * 0.7 + k * 2.3 + strand * 0.75;
  float part = sin(bend);
  y += strand * apart * part * (0.8 + 0.7 * held) + strand * strand * apart * 0.35 * sin(s * 3.1 - o * 0.9 + k);
  depth += strand * (apart * 1.6 + 0.10) * cos(bend);
  // A blow plucks the thread, and the wave runs along it.
  y += mine(vec3(0.034, 0.024, 0.014), k) * dot(blows(s, k), vec4(1.0)) * (1.0 + 0.25 * strand);
  y += drawn(s, k, o) * mine(vec3(1.15, 1.10, 1.0), k);
  // A print sinks away behind the thread and turns a little as it goes, so a row of them is a sheet in space.
  // Each makes a sheet of another kind, and full music opens them.
  float before = y;
  if (k < 0.5) {
    // The bass a broad heavy cloth that hangs in one fold,
    y += echo.x * echo.y * (0.085 + 0.13 * sin(s * 1.3 + o * 0.45));
    depth -= echo.x * 0.42;
  } else if (k < 1.5) {
    // the melody a fan: all its lines go through one place, which wanders, and open to both sides of it,
    float open = s - 0.42 * sin(t * 0.41 + 0.8);
    y += echo.x * echo.y * (0.44 * open * (0.75 + 0.45 * voice) + 0.03);
    depth -= echo.x * 0.30;
  } else {
    // the third a ribbon twisted along its length, now its face to the eye, now its edge.
    float twist = s * 3.7 - o * 0.55;
    y += echo.x * echo.y * 0.20 * sin(twist);
    depth -= echo.x * (0.16 + 0.42 * cos(twist));
  }
  y = before + (y - before) * spread;
  // A deep blow brings the whole of it a little nearer.
  vec2 p = vec2(s * 1.55, y) * (1.0 + 0.055 * punch.x) / (1.0 - 0.30 * depth);
  // All of them sway as one, and the fan stays narrow: threads meet at a gentle angle, never as a cross.
  float lean = (k - 1.0) * weave.y * (0.75 + 0.25 * sin(t * 0.43)) + weave.w * sin(t * 0.37);
  p = mat2(cos(lean), sin(lean), -sin(lean), cos(lean)) * p;
  return p + vec2(0.24 * sin(o * 0.29 + k * 2.1), 0.09 * cos(o * 0.41 + k * 2.6)) * (1.0 - 0.7 * weave.z);
}
vec4 place(vec2 p) { return vec4(p.x * 2.0 / aspect, p.y * 2.0 + 0.08, 0.0, 1.0); }
"""

        private const val SPIN = SILK + """
attribute vec2 corner;  // how far along, and which edge
uniform float k, strand;
uniform vec4 peel;      // a line that has come off: how far, how much of the sound's shape it shows, where; 1 if it is one
uniform float curve[16];
// Where thread j is at the same place across the screen, roughly: enough to tell where two of them cross.
float beside(vec2 p, float s, float j) {
  float d; vec2 q = at(s, j, 0.0, d);
  q = at(s + (p.x - q.x) / 1.55, j, 0.0, d);
  float off = (p.y - q.y);
  return exp(-off * off * 130.0);
}
uniform vec4 flare0, flare1;   // a flash of the thread itself: where, which thread, how far the light has run, how bright
float flares(vec4 f, float s) {
  if (abs(k - f.y) > 0.5) return 0.0;
  float d = abs(s - f.x), ring = d - f.z;
  return f.w * (exp(-d * d * 70.0) + 0.75 * exp(-ring * ring * 110.0));
}
float knot(float i) { return curve[int(clamp(i, 0.0, 15.0))]; }
// The sound as it was when the line came off, drawn as one smooth curve through sixteen points.
float shown(float x) {
  x = clamp(x, 0.0, 1.0) * 15.0;
  float i = floor(x), f = x - i;
  float a = knot(i - 1.0), b = knot(i), c = knot(i + 1.0), d = knot(i + 2.0);
  return b + 0.5 * f * (c - a + f * (2.0 * a - 5.0 * b + 4.0 * c - d + f * (3.0 * (b - c) + d - a)));
}
vec2 line(float s, out float depth) {
  vec2 p = at(s, k, strand, depth);
  float near = exp(-(s - peel.z) * (s - peel.z) * 5.0);
  p.y += (peel.x * (0.35 + 0.65 * near) + peel.y * shown((s - peel.z) * 0.7 + 0.5) * near) * peel.w;
  return p;
}
varying vec4 v;         // distance from the middle, light, blur, half the width
varying vec2 shine;     // hue, whiteness
void main() {
  float s = corner.x * 2.0 - 1.0;
  float depth, skip;
  vec2 p = line(s, depth);
  vec2 way = normalize(line(s + 0.004, skip) - line(s - 0.004, skip));
  float blur = 0.40 * effect.z * (1.0 - smoothstep(-0.45, 0.25, depth));
  float wide = 0.022 * (1.0 + 1.3 * blur);
  // The bass is the thickest, the hats the finest.
  float thick = mix(mix(mine(vec3(2.1, 1.0, 0.70), k), mine(vec3(1.10, 0.85, 0.70), k) * kind.x, kind.w), 0.42, peel.w);
  // What is near is thicker, what is far is finer: that is most of what makes a line stand in space.
  thick *= mix(1.0, clamp(1.0 + 0.62 * depth, 0.55, 1.6), 1.0 - peel.w);
  float lit = (flares(flare0, s) + flares(flare1, s)) * (1.0 - peel.w);
  lit *= 1.0 - 0.6 * abs(strand);
  thick *= 1.0 + 0.15 * lit + (k < 0.5 ? 0.75 * punch.x * (1.0 - peel.w) : 0.0);
  p += vec2(-way.y, way.x) * corner.y * wide * thick;
  // A gleam wanders along each strand at its own pace, and every blow carries a light of its own.
  float along = fract(s * 0.42 - clock * (0.050 + 0.011 * k) + k * 0.37 + strand * 0.21) - 0.5;
  float gleam = exp(-along * along * 260.0) * effect.x + min(dot(abs(blows(s, k)), vec4(1.0)), 1.0) * (1.0 - 0.45 * abs(strand));
  gleam += 0.65 * lit;
  // Where two threads cross, each takes on a little of the other's colour. No glow: that looked like a weld.
  float blend = 0.0;
  if (kind.w + peel.w < 0.5) {
    vec2 here = line(s, skip);
    float one = mod(k + 1.0, 3.0), two = mod(k + 2.0, 3.0);
    float a = beside(here, s, one), b = beside(here, s, two);
    blend = 0.06 * (a * (one - k) + b * (two - k));
  }
  float ripple = 0.86 + 0.40 * lit + 0.30 * mine(sound, k) + (k < 0.5 ? 0.95 : 0.50) * mine(flash, kind.w > 0.5 ? kind.z : k) + 0.30 * effect.w * sin(s * 17.0 - clock * 1.1 + k * 2.0) * sin(s * 6.0 + clock * 0.5);
  v = vec4(corner.y * wide, (0.30 + 0.70 * smoothstep(-0.7, 0.5, depth)) * mix(ripple, exp(-(s - peel.z) * (s - peel.z) * 4.0), peel.w), blur, wide);
  v.y *= mix(kind.y, 1.0, peel.w);
  // The sheets are satin: a broad gloss lies where the cloth turns to the light, and wanders over it from line to line.
  float gloss = 0.5 + 0.5 * sin(s * 2.7 + echo.x * 3.6 * echo.y - clock * 0.42 + k * 2.1);
  v.y *= mix(1.0, 0.50 + 1.05 * gloss * gloss * gloss, kind.w);
  // The picture has edges the light doesn't reach, and it keeps down where the title stands.
  vec4 seen = place(p);
  v.y *= 1.0 - 0.60 * smoothstep(0.62, 1.05, abs(seen.x));
  v.y *= 1.0 - 0.60 * awake * smoothstep(0.15, -0.25, seen.x) * smoothstep(-0.38, -0.62, seen.y);
  // Held notes that change play over the silk as a change of colour, travelling along it.
  // The third shimmers through more colours than the others, as a twisted thing does.
  shine = vec2(blend + (k > 1.5 ? 0.10 * sin(s * 3.7 - pulse.z * 0.18) : 0.0) + 0.16 * echo.x + 0.09 * s + 0.07 * air.x + air.y * 0.11 * sin(s * 3.4 - clock * 0.8 + k * 1.3) + effect.w * 0.13 * sin(s * 7.0 + clock * 0.6 + k * 1.7), gleam);
  gl_Position = seen;
}"""

        private const val THREAD = """
varying vec4 v;
varying vec2 shine;
uniform float tint, k, share;
uniform vec4 kind;
void main() {
  float d = abs(v.x);
  float soft = 1.0 / (1.0 + 3.0 * v.z);
  float core = exp(-d * d * 70000.0 * soft * soft);
  float light = v.y * share;
  float glow = max(exp(-d * 120.0 * soft) - exp(-v.w * 120.0 * soft), 0.0);
  float a = min((core * 0.92 * soft + (0.105 + 0.15 * shine.y) * glow) * light * (1.0 + 0.5 * shine.y), 1.0);
  vec3 c = mix(hue(shine.x + k * 0.33 + tint + 6.0 * v.x * shine.y), vec3(1.0), core * (k < 0.5 ? 0.6 : 1.0) * (0.30 + 0.45 * min(shine.y, 1.0)) * light * soft);
  // What lies in front keeps a dark rim, so that two threads crossing stay two.
  float rim = 0.50 * (1.0 - kind.w) * exp(-d * d * 9000.0) * share * (1.0 - v.z * 0.6);
  gl_FragColor = vec4(c * a, max(a, rim));
}"""

        /** Fireflies and sparks. They are drawn over the finished picture, so the trails of the silk don't smear them. */
        private const val LIGHT = """
attribute vec2 corner;  // where on the thread, and which thread
attribute vec4 drift;   // how far away by now, light, radius
uniform float tall;
varying vec2 v;         // light, colour
void main() {
  float depth;
  vec2 p = at(corner.x, corner.y, 0.0, depth) + drift.xy;
  v = vec2(drift.z * (0.60 + 0.40 * smoothstep(-0.7, 0.5, depth)), 0.09 * corner.x + corner.y * 0.33);
  gl_PointSize = tall * 2.0 * drift.w;
  gl_Position = place(p);
}"""

        private const val GLIMMER = """
varying vec2 v;
uniform float tint, share;
void main() {
  vec2 q = gl_PointCoord * 2.0 - 1.0;
  float r = dot(q, q);
  float heart = exp(-r * 34.0);
  float halo = max(exp(-r * 4.2) - 0.015, 0.0);
  // Warm, whatever the album's colours are, with a breath of the thread it belongs to.
  vec3 warm = mix(vec3(1.0, 0.70, 0.30), hue(v.y + tint), 0.30);
  gl_FragColor = vec4((mix(warm, vec3(1.0, 0.97, 0.88), 0.80) * heart + warm * (halo * 0.34 + exp(-r * 12.0) * 0.22)) * v.x * share, 0.0);
}"""

        /**
         * Northern lights: three curtains, one behind another, for the same three players as the threads. A curtain is a
         * sheet with folds in it. Where a fold turns towards the eye, more of the sheet lies in one place and it shines;
         * that alone gives it depth. Rays stand in it, as tall as the notes that belong there are loud.
         */
        private const val AURORA = SHARED + """
uniform vec4 shape, weave, effect;
uniform vec3 sound, punch, flash, pulse, air;
uniform vec4 where0, where1, where2, blow0, blow1, blow2;
uniform float clock, tint;
float hash(float n) { return fract(sin(mod(n, 311.0) * 12.9898) * 43758.5453); }
float noise(float x) { float i = floor(x), f = x - i; return mix(hash(i), hash(i + 1.0), f * f * (3.0 - 2.0 * f)); }
// Laid over one another, soft colours turn to mud; these start out purer than the album they come from.
vec3 pure(vec3 c) { float least = min(c.r, min(c.g, c.b)); return max((c - 0.75 * least) * 1.15, 0.0); }
vec3 curtain(float k, float o, float held, float hit, float lit, vec4 at, vec4 blow, float foot, float far) {
  float s = uv.x * 2.0 - 1.0;
  float x = s * 1.55 * far + k * 4.3;
  float a = x * (0.9 + 0.35 * shape.z) + o * 0.30 + k * 2.1, b = x * 4.3 - o * 0.23 + k;
  // How much of the sheet lies in this place.
  float turned = 1.0 + 0.62 * cos(a) + 0.38 * cos(b);
  float fold = x + 0.62 * sin(a) / (0.9 + 0.35 * shape.z) + 0.088 * sin(b);
  float press = 0.50 / (0.30 + abs(turned));
  vec4 d4 = s - at;
  float wave = dot(exp(-d4 * d4 * 14.0) * abs(blow), vec4(1.0));
  float y0 = foot + (0.35 + shape.x) * (0.16 * sin(x * 0.95 + o * 0.21 + k) + 0.07 * sin(x * 2.1 - o * 0.17)) + 0.05 * hit * sin(x * 1.4 + k) + 0.035 * wave
           + 0.030 * sin(a) + 0.012 * cos(b);
  float d = uv.y - y0;
  float ray = 0.60 * noise(fold * 9.0 + o * 0.12) + 0.40 * noise(fold * 27.0 - o * 0.35);
  ray = 0.22 + 1.05 * ray * ray + (0.25 * effect.w + 0.35 * air.z * step(1.5, k)) * (noise(fold * 41.0 + clock * 1.9) - 0.4);
  float note = band(0.06 + 0.28 * k + 0.13 * (1.0 + sin(x * 1.1 + k * 2.0)));
  float tall = (0.085 + 0.10 * held + 0.16 * note + 0.07 * hit + 0.08 * wave) * (0.45 + ray);
  // A ray ends: it thins out quickly above its own height, and the sky over it stays black.
  float rise = max(d, 0.0) / max(tall * 1.5, 0.03);
  float up = exp(-rise * (0.55 + 0.45 * rise));
  float hem = smoothstep(-0.045, 0.012, d);
  float power = 1.75 * (0.34 + 0.42 * held + 0.55 * lit + 0.9 * wave) * press * hem;
  float h = clamp(d / 0.42, 0.0, 1.0);
  vec3 low = pure(hue(k * 0.33 + tint + 0.06 * x + 0.10 * air.x)), top = pure(hue(k * 0.33 + tint + 0.36));
  vec3 c = mix(low, top, smoothstep(0.05, 0.75, h)) * up * ray;
  // The lower edge burns brightest and nearly white.
  c += mix(low, vec3(1.0), 0.22) * exp(-abs(d - 0.012) * 42.0) * (0.16 + 0.50 * ray) * (0.6 + 0.8 * lit);
  return c * power;
}
void main() {
  vec3 col = curtain(2.0, pulse.z, sound.z, punch.z, flash.z, where2, blow2, 0.62, 1.25) * 0.55
           + curtain(1.0, pulse.y, sound.y, punch.y, flash.y, where1, blow1, 0.52, 1.0) * 0.85
           + curtain(0.0, pulse.x, sound.x, punch.x, flash.x, where0, blow0, 0.43, 0.80);
  // Air glows a little by itself, so that the hills have something to stand out against.
  col += pure(c2) * 0.05 * exp(-abs(uv.y - 0.32) * 3.5) * (0.8 + 0.5 * bass);
  col = 1.0 - exp(-col * 1.35);
  gl_FragColor = vec4(col + grain(gl_FragCoord.xy + fract(time)), 1.0);
}"""

        /** Three soft lights passing slowly behind one another. */
        private const val GLOW = """
vec3 light(vec3 c, vec2 at, float size) { vec2 d = (uv - at) * vec2(aspect, 1.0); return c * exp(-dot(d, d) * size); }
void main() {
  float t = time * 0.045;
  vec3 col = light(c1, vec2(0.5 + 0.46 * sin(t), 0.18 + 0.34 * cos(t * 0.8)), 2.6) * 0.30
           + light(c2, vec2(0.5 + 0.48 * sin(t * 0.9 + 2.2), 0.62 + 0.40 * cos(t * 0.7 + 1.0)), 2.2) * 0.30
           + light(c3, vec2(0.5 + 0.44 * sin(t * 1.1 + 4.1), 0.40 + 0.46 * cos(t * 0.6 + 3.0)), 3.0) * 0.22;
  gl_FragColor = vec4(col * col * 1.4 + col * 0.35 + 0.012 + grain(gl_FragCoord.xy + fract(time)), 1.0);
}"""

/** Puts the picture together: the silk, or the lights with stars, hills and water. */
        private const val COPY = """
uniform float dim;
uniform sampler2D sky;
uniform vec2 amount;    // silk, northern lights: both only while one gives way to the other
uniform vec3 air;
float hash2(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float ridge(float x) { return 0.262 + 0.030 * sin(x * 5.3 + 1.0) + 0.017 * sin(x * 12.7 + 0.4) + 0.006 * sin(x * 37.0) + 0.003 * sin(x * 83.0); }
vec3 stars(vec2 p) {
  vec2 grid = p * vec2(aspect, 1.0) * 26.0, cell = floor(grid);
  float n = hash2(cell);
  vec2 d = fract(grid) - 0.2 - 0.6 * vec2(hash2(cell + 7.0), hash2(cell + 19.0));
  float shine = step(0.72, n) * exp(-dot(d, d) * 900.0) * (0.45 + 0.55 * sin(time * (0.6 + n) + n * 60.0) + 0.8 * air.z * step(0.9, n));
  return vec3(0.85, 0.92, 1.0) * max(shine, 0.0);
}
vec3 view() {
  float shore = 0.235;
  float under = step(uv.y, shore), deep = max(shore - uv.y, 0.0);
  // Water lies flat: ripples crowd towards the shore, and the music stirs them.
  float z = 1.0 / (deep + 0.045);
  float ripple = (sin(z * 5.0 + time * 1.3) + 0.6 * sin(z * 11.0 - time * 1.9 + uv.x * 9.0)) * under;
  vec2 q = vec2(uv.x + ripple * (0.0016 + 0.010 * deep) * (1.0 + 2.2 * bass), mix(uv.y, shore + deep * 2.6 + 0.012 * ripple * deep * 8.0, under));
  float land = smoothstep(ridge(q.x) + 0.0015, ridge(q.x) - 0.0015, q.y);
  vec3 c = texture2D(sky, q).rgb;
  c += stars(q) * (1.0 - min(dot(c, vec3(0.8)), 1.0)) * (1.0 - under);
  c *= 1.0 - land * 0.985;
  c *= mix(1.0, 0.62 * exp(-deep * 2.2), under);
  // A thread of light where the water ends.
  c += c2 * 0.16 * exp(-abs(uv.y - shore) * 420.0);
  return c;
}
void main() {
  vec3 back = vec3(0.0);
  if (amount.y > 0.0) back = view() * amount.y * (1.0 + 1.7 * (1.0 - dim));   // behind the clock nothing stirs them, so they glow by themselves
  vec3 c = vec3(0.0);
  if (amount.x > 0.0) {
    c = texture2D(last, uv).rgb;
    // Light from the upper left on what is taken for hills: brighter is higher.
    vec3 behind = texture2D(last, uv + vec2(-0.0022 / aspect, 0.0022)).rgb;
    float rise = dot(c - behind, vec3(0.35, 0.45, 0.20));
    c *= clamp(1.0 + rise * 2.4, 0.6, 1.5);
    c = mix(c, c * c * 1.65, 0.72) * dim * amount.x;   // folds sink into the dark, crests stay bright
    back *= 1.0 - 0.75 * min(max(c.r, max(c.g, c.b)) * 1.6, 1.0);
  }
  vec2 d = uv - 0.5;
  gl_FragColor = vec4((back + c) * (1.0 - 0.75 * dot(d, d)) + grain(gl_FragCoord.xy + fract(time)), 1.0);
}"""
    }
}

/**
 * Silk, and nothing but silk.
 *
 * Three threads drift over the screen around no centre at all. What holds the eye is motion slow enough to foresee and
 * a line that never breaks; so there are no figures here, only moods: broad and calm, parted into fine strands, wound
 * round one another in the depths. A mood is a handful of numbers, and one becomes the next so slowly that nobody can
 * say when it happened.
 */
class Alchemy(private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    /** Long wave, short wave, closeness, depth; parting, fan, winding, sway; glint, fireflies, blur, shimmer; the two winds. */
    private val moods = listOf(
        floatArrayOf(0.16f, 0.04f, 2.3f, 0.40f, 0.012f, 0.18f, 0f, 0.20f, 0.9f, 0.3f, 0.3f, 0.2f, 0.0012f, 0.0042f),    // broad and calm, a gleam wandering over it
        floatArrayOf(0.13f, 0.05f, 2.8f, 0.45f, 0.085f, 0.13f, 0f, 0.20f, 0.5f, 1.0f, 0.2f, 0.3f, 0.0020f, 0.0022f),    // fine strands among fireflies
        floatArrayOf(0.17f, 0.04f, 2.7f, 0.62f, 0.018f, 0.00f, 1f, 0.26f, 0.6f, 0.2f, 1.0f, 0.1f, 0.0010f, 0.0030f),    // a loose braid, blurred where it is far
        floatArrayOf(0.09f, 0.03f, 1.7f, 0.55f, 0.055f, 0.24f, 0f, 0.26f, 0.3f, 0.4f, 0.6f, 1.0f, 0.0034f, 0.0034f),    // across the whole screen, shimmering
        floatArrayOf(0.17f, 0.05f, 2.8f, 0.50f, 0.030f, 0.10f, 0.25f, 0.20f, 0.7f, 0.6f, 0.4f, 0.6f, 0.0006f, 0.0050f), // high waves, side by side
    )
    val count get() = moods.size

    var mood = random.nextInt(moods.size); private set
    /** What is on screen: the first eight numbers go to the shader as they are. */
    val now = moods[mood].copyOf()
    private val from = moods[mood].copyOf()
    private var way = 1f
    private var age = 0f
    private var length = CHANGE

    /** Nothing outward, nothing twisted: only a wind, which carries the light off the threads as veils. */
    val flow = FloatArray(4); val sound = FloatArray(3)
    /** How much is seen of the finer strands, at rest. */
    val fine get() = 0.30f + 0.35f * (now[4] / 0.085f).coerceAtMost(1f)
    val punch = FloatArray(3); val flash = FloatArray(3); private val aim = FloatArray(3); private val glint = FloatArray(3); private val speed = FloatArray(3)
    /** Each thread keeps its own time: the bass slow and pushed on by kicks, the melody by the harmony, the third by the hats. */
    val pulse = FloatArray(3) { random.nextFloat() * 500f }
    /** Darker or brighter, how much the harmony is changing, the rattle. */
    val air = FloatArray(3)
    var clock = random.nextFloat() * 500f; private set
    var tint = random.nextFloat(); private set
    private var kick = 0f
    /** How much the blows have moved the cloth of late, and how strong one must be to move it at all. */
    private var spent = SPEND; private var least = 0.35f
    private var thump = 0f
    private var vigour = 0.5f
    /** From -1 to 1 and back over two beats, 0 when there is no beat to follow. */
    var nod = 0f; private set
    /** A long note being sung, and whether it is a high one: the middle thread rises with it. */
    var voice = 0f; private set
    private var tune = 0f
    /** How far everything is spread: drawn together in a quiet verse, thrown open when the music comes in, then easing back. */
    var wide = 1f; private set
    private var lately = 0.5f
    /** 1 in the middle of a song. When one ends the silk comes to rest, and as the next begins it wakes over some seconds. */
    private var within = 0f
    private var parting = false
    private var broken = 0f
    /** Another song: a new pattern, and a breath before it. */
    fun song() { turnTo((mood + 1) % count, CHANGE * 0.6f); parting = true }
    private var breath = 0f
    private var rush = 0f

    /** Four blows can run along each thread at once: where they are, and how high. */
    val places = FloatArray(12); val blows = FloatArray(12)
    private val power = FloatArray(12); private val going = FloatArray(12); private val since = FloatArray(12)

    // A light: place, thread, way off sideways and up, its speeds, age, life, radius, brightness, its own rhythm, 1 for a spark.
    private val lights = Array(LIGHTS) { FloatArray(12) }
    private var idle = 0f
    private var patience = 4f

    /** 1 when there is no music: slower and dimmer, and it takes a few seconds to wake or to settle. */
    var rest = 0f; private set

    /** Where everything stood at one moment: enough to draw the threads as they were then. */
    class Print {
        var clock = 0f; var nod = 0f; var voice = 0f; var tune = 0f; var wide = 1f; var awake = 0f; var age = 9f; var number = 0
        val sound = FloatArray(3); val punch = FloatArray(3); val flash = FloatArray(3); val pulse = FloatArray(3); val air = FloatArray(3)
        val tones = FloatArray(Beat.TONES); val places = FloatArray(12); val blows = FloatArray(12)
        /** All of it in the order the shader reads it. */
        val packed = FloatArray(64)
        internal fun pack() {
            packed[0] = clock; packed[1] = nod; packed[2] = voice; packed[3] = tune; packed[7] = wide; packed[11] = awake
            sound.copyInto(packed, 4); punch.copyInto(packed, 8); flash.copyInto(packed, 12); pulse.copyInto(packed, 16); air.copyInto(packed, 20)
            tones.copyInto(packed, 24); places.copyInto(packed, 40); blows.copyInto(packed, 52)
        }
    }
    val live = Print()
    private val prints = Array(PRINTS) { Print() }; private var newest = 0; private var sinceLast = 0f; private var taken = 0
    /** The [n]th youngest print, if it has been taken. */
    fun print(n: Int): Print? = prints[(newest - n + PRINTS) % PRINTS].takeIf { it.age < STAY }
    private val tones = FloatArray(Beat.TONES)

    private fun take(into: Print) {
        into.clock = clock; into.nod = nod; into.voice = voice; into.tune = tune; into.wide = wide; into.awake = 1f - rest; into.age = 0f
        sound.copyInto(into.sound); punch.copyInto(into.punch); flash.copyInto(into.flash); pulse.copyInto(into.pulse); air.copyInto(into.air)
        tones.copyInto(into.tones); places.copyInto(into.places); blows.copyInto(into.blows); into.pack()
    }

    private fun printed(seconds: Float) {
        for (p in prints) p.age += seconds
        take(live)
        sinceLast += seconds
        if (sinceLast >= STAY / PRINTS) { sinceLast %= STAY / PRINTS; newest = (newest + 1) % PRINTS; taken++; take(prints[newest]); prints[newest].number = taken }
    }

    fun step(time: Float, beat: Beat, calm: Boolean = false, shape: FloatArray? = null) {
        rest += ((if (calm) 1f else 0f) - rest) * (time * 0.7f).coerceAtMost(1f)
        val seconds = time * (1f - 0.45f * rest)
        rush += (beat.rush - rush) * (seconds * 0.8f).coerceAtMost(1f)
        // Cloth has weight. A blow doesn't put it somewhere else, it sets it moving, and it swings out and back without a
        // jerk; only the light on it is quick. In fast music the pushes run together into one long swing.
        val let = (seconds * (4.0f + 3f * rush)).coerceAtMost(1f)
        // The beat itself, the way a head nods to it: down on every beat, and from one side to the other with each. It is
        // counted, not waited for, so the cloth gets there together with the drum.
        beat.pulse.step(time)
        if (beat.silence > PAUSE || parting) { within -= within * (time * 2.2f).coerceAtMost(1f); if (within < 0.35f) parting = false }
        else within = (within + time / 4f).coerceAtMost(1f)
        // After a break the music owes nothing to the beat counted before it: a drop may fall anywhere.
        broken = if (beat.silence > 0.25f) 4f else broken - time
        // Slow to start and slow to arrive.
        val woken = within * within * (3 - 2 * within)
        vigour += ((if (calm) 0.5f else 0.42f + (beat.vigour - 0.42f) * woken) - vigour) * (seconds * 1.2f).coerceAtMost(1f)
        val held = beat.pulse.steady * (beat.struck * 2.5f).coerceAtMost(1f) * (1 - rest) * (0.45f + 0.75f * vigour) * woken
        val down = (0.5f + 0.5f * cos(6.2831855f * beat.pulse.turn)).let { it * it } * held
        // From side to side over two beats, or over four when they are quick: cloth this size does not hurry.
        val quick = ((0.62f - beat.pulse.period) / 0.16f).coerceIn(0f, 1f)
        nod = (cos(3.1415927f * beat.pulse.turn) * (1 - quick) + cos(1.5707964f * beat.pulse.turn) * quick) * held
        lately += (vigour - lately) * (seconds * (0.22f + 3f * (1 - woken))).coerceAtMost(1f)
        val opened = 0.66f + 0.50f * vigour + 1.1f * (vigour - lately).coerceIn(-0.25f, 0.5f)
        wide += ((if (calm) 1f else opened.coerceIn(0.5f, 1.6f)) - wide) * (seconds * if (opened > wide) 0.35f + 2.05f * woken else 0.7f).coerceAtMost(1f)
        // As long as a voice holds its note the thread keeps rising, and sinks back when it lets go: slowly, like a breath.
        val sung = beat.voice * (1 - rest)
        voice += (sung - voice) * (seconds * if (sung > voice) 2.6f else 1.1f).coerceAtMost(1f)
        tune += (beat.tune - tune) * (seconds * 1.8f).coerceAtMost(1f)
        // In a crowded piece only the strong blows move the cloth, and as far as ever; the lesser ones are left to the light. In
        // a sparse one the lesser move it too. So neither fidgets nor lies dead, and it finds that measure within seconds.
        spent -= spent * (seconds / 5f).coerceAtMost(1f)
        least = (least + (spent / SPEND - 1f).coerceIn(-1f, 1.5f) * seconds * 0.06f).coerceIn(0.18f, 0.66f)
        val even = 0.80f + 0.40f * vigour
        for (g in 0..2) {
            val hit = beat.hit[g]
            // Only a clear beat moves the cloth. The small quick notes between are left to the light: they run along the lines
            // as gleams, or a calm piece with a busy melody would fidget.
            val near = beat.pulse.turn % 1f; val on = 1f - 2f * minOf(near, 1f - near)
            val accent = (0.18f + 0.82f * woken) * ((hit - least) / (0.92f - least)).coerceIn(0f, 1f) * (if (broken > 0f) 1f else 1f - 0.5f * beat.pulse.steady * (1f - on * on))
            val push = accent * accent * even
            spent += accent * accent
            glint[g] = maxOf(glint[g] - glint[g] * (seconds * 7f).coerceAtMost(1f), 0.65f * hit * (0.45f + 0.55f * woken))
            // What is strong should look much stronger, not a little, or a busy piece is one long tremble.
            // Where nothing is struck, the cloth rises and falls with the swells of the held notes instead.
            aim[g] = maxOf(aim[g] - aim[g] * let, push, BEAT[g] * down, SWELL * beat.bed[g] * (1 - beat.struck) * (1 - rest) * woken)
            // The broad thread answers the bass itself: every deep blow heaves it up, a long bass note holds it halfway, and
            // when the bass breaks off it falls. A kick no louder than the bass around it is still told by its click.
            if (g == 0 && beat.bass >= 0f) {
                thump = maxOf(thump - thump * (seconds * 5.5f).coerceAtMost(1f), (0.18f + 0.82f * woken) * beat.deep * beat.deep.let { 0.5f + 0.5f * it } * even, 0.9f * push)
                aim[0] = maxOf(thump, 0.24f * beat.bass * woken, 0.25f * down) * (1 - rest)
            }
            flash[g] += (maxOf(aim[g], glint[g], if (g == 1) 0.80f * voice else 0f) - flash[g]) * (seconds * 20f).coerceAtMost(1f)
            val stiff = if (g == 0 && beat.bass >= 0f) 19f else STIFF[g]
            // In small steps: over one long picture, as at the start or when a cover is loading, the sum would run away and
            // throw the threads off the screen.
            val parts = kotlin.math.ceil(seconds * 120f).toInt().coerceAtLeast(1); val part = seconds / parts
            repeat(parts) {
                speed[g] += (stiff * stiff * (aim[g] - punch[g]) - 2 * stiff * speed[g]) * part
                punch[g] += speed[g] * part
            }
        }
        kick = punch[0]
        val soft = (seconds * 3f).coerceAtMost(1f)
        for (i in 0..2) sound[i] += (maxOf(beat.bed[i] * (0.55f + 0.75f * vigour) * woken, 0.35f * rest, 0.26f * (1 - woken)) - sound[i]) * soft
        air[0] += (beat.drift - air[0]) * soft; air[1] += (beat.glide - air[1]) * soft
        air[2] += (beat.rattle - air[2]) * (seconds * 12f).coerceAtMost(1f)
        // Fuller music travels faster.
        val go = 0.55f + 0.9f * vigour
        pulse[0] += seconds * (0.65f * go + 0.35f * sound[0] + 0.9f * punch[0])
        pulse[1] += seconds * (0.85f * go + 0.90f * air[1] + 0.7f * punch[1])
        pulse[2] += seconds * (1.25f * go + 0.30f * air[2] + 0.5f * punch[2])
        // The form follows the phrase, not every note; without music a faint swell remains.
        for (t in tones.indices) {
            val to = beat.tones[t].let { it * (0.35f + 0.65f * it) } * (0.65f + 0.6f * vigour) * (1 - rest) * woken + 0.22f * maxOf(rest, 1 - woken)
            tones[t] += (to - tones[t]) * (seconds * if (to > tones[t]) 5.5f else 2.0f).coerceAtMost(1f)
        }
        for (g in 0..2) if (beat.hit[g] > 0f) pluck(g, beat.hit[g] * (0.35f + 0.65f * woken))
        glow(seconds)
        run(seconds)
        shed(seconds, beat, shape)

        age += seconds
        if (way == 1f && age > HOLD - 17f * rush) turnTo((mood + 1 + random.nextInt(count - 1)) % count, CHANGE - 6f * rush)
        way = (way + seconds / length).coerceAtMost(1f)
        val e = way * way * way * (way * (way * 6 - 15) + 10)
        val to = moods[mood]
        for (i in now.indices) now[i] = from[i] + (to[i] - from[i]) * e

        clock += seconds * (go + 0.35f * kick + 0.5f * air[1] + 0.5f * rush)
        tint += seconds * (0.011f + 0.030f * air[1] + 0.008f * rush)
        // Six breaths a minute, the pace of rest.
        breath = (breath + seconds * 0.6283f) % 6.2831855f
        val wind = 1f + 0.20f * sin(breath) + 1.0f * kick + 0.3f * rush
        flow[2] = now[12] * wind * sin(clock * 0.047f); flow[3] = now[13] * wind * cos(clock * 0.061f)
        printed(time)
    }

    /** Low notes have the first thread, middle ones the second, high ones the third. */
    private fun pluck(thread: Int, strength: Float) {
        var free = -1
        for (i in thread * 4 until thread * 4 + 4) if (power[i] < 0.03f) free = i
        val ahead = random.nextBoolean()
        val s = -0.55f + 1.1f * random.nextFloat()
        // When all four are still running, a new blow leaves it alone: taking one away would make the thread jump.
        if (free >= 0) {
            power[free] = 0.25f + 0.75f * strength; since[free] = 0f; places[free] = s
            going[free] = (PACE[thread] + 0.5f * rush) * if (ahead) 1f else -1f
            up = -up; sign[free] = up
        }
        if (strength > 0.8f && patience <= 0f) burst(s, thread)
    }
    private var up = 1f
    private val sign = FloatArray(12)

    private fun run(seconds: Float) {
        for (i in blows.indices) {
            since[i] += seconds
            power[i] -= power[i] * (seconds * (1.4f + 3.2f * rush)).coerceAtMost(1f)
            places[i] += going[i] * seconds
            blows[i] = power[i] * (since[i] / 0.17f).coerceAtMost(1f).let { it * it * (3 - 2 * it) } * sign[i]
        }
        patience -= seconds
        // Fireflies come by themselves, a few at a time, and care for no beat.
        idle += seconds * (0.7f + 0.9f * now[9])
        if (idle > 1f) { idle = 0f; firefly() }
        for (p in lights) if (p[6] < p[7]) {
            p[6] += seconds
            p[2] += p[4] * seconds; p[3] += p[5] * seconds
            if (p[11] == 0f) {
                // It wanders in loose loops and never quite repeats one.
                val a = p[6] * 0.9f + p[10]
                p[4] += (0.045f * sin(a) + 0.025f * sin(a * 1.7f + p[10]) - p[4]) * (seconds * 1.4f).coerceAtMost(1f)
                p[5] += (0.040f * cos(a * 0.8f) + 0.008f - p[5]) * (seconds * 1.4f).coerceAtMost(1f)
            } else {
                // The air stops a spark quickly; then it sinks a little.
                val drag = (seconds * 1.9f).coerceAtMost(1f)
                p[4] -= p[4] * drag; p[5] += (-0.030f - p[5]) * drag
            }
        }
    }

    /** A thin line that has come off a thread and drifts away with the shape the sound had at that moment. */
    class Peel { var thread = 0; var place = 0f; var off = 0f; var swing = 0f; var light = 0f; val shape = FloatArray(VisualView.SHAPE)
        internal var age = 9f; internal var way = 1f; internal var far = 0f; internal var bright = 0f; val alive get() = age < LIFE }
    /** Two flashes: the one that throws sparks, and a faint one where a line comes off. Place, thread, reach, light. */
    val flares = FloatArray(8)
    private val flareAge = FloatArray(2) { 9f }; private val flareTop = FloatArray(2)
    private fun flare(slot: Int, s: Float, thread: Int, strength: Float) {
        if (flareAge[slot] < 1.2f) return
        flares[slot * 4] = s; flares[slot * 4 + 1] = thread.toFloat(); flareAge[slot] = 0f; flareTop[slot] = strength
    }
    private fun glow(seconds: Float) {
        for (i in 0..1) {
            flareAge[i] += seconds
            val t = flareAge[i]
            flares[i * 4 + 2] = 0.60f * t
            flares[i * 4 + 3] = if (t > 1.2f) 0f else flareTop[i] * (t / 0.09f).coerceAtMost(1f) * (1 - t / 1.2f).let { it * it }
        }
    }

    val peels = Array(6) { Peel() }
    private var wait = 0f

    /** Hats, shakers and a restless top loosen lines from the two finer threads, now from one side, now from the other. */
    private fun shed(seconds: Float, beat: Beat, shape: FloatArray?) {
        wait -= seconds
        val drum = maxOf(beat.hit[2], beat.hit[1] * 0.8f)
        if (shape != null && wait <= 0f && (drum > 0.45f || beat.rattle > 0.75f)) peels.firstOrNull { !it.alive }?.let { p ->
            up = -up
            p.thread = if (beat.hit[1] > beat.hit[2]) 1 else 2; p.place = -0.45f + 0.9f * random.nextFloat()
            p.way = up; p.far = 0.10f + 0.10f * random.nextFloat(); p.bright = 0.45f + 0.35f * maxOf(drum, beat.rattle); p.age = 0f
            shape.copyInto(p.shape)
            flare(1, p.place, p.thread, 0.35f)
            wait = 0.42f
        }
        for (p in peels) if (p.alive) {
            p.age += seconds
            val life = (p.age / LIFE).coerceAtMost(1f); val gone = 1 - (1 - life) * (1 - life)
            // It starts on the thread itself, unseen, and lets go of it slowly.
            p.off = p.way * p.far * gone * (life * 3f).coerceAtMost(1f)
            p.swing = 0.045f * (life * 2.2f).coerceAtMost(1f).let { it * it * (3 - 2 * it) }
            p.light = p.bright * (p.age / 0.35f).coerceAtMost(1f) * (1 - life) * (1 - life)
        }
    }

    private fun free() = lights.firstOrNull { it[6] >= it[7] }

    private fun firefly() {
        val p = free() ?: return
        p[0] = -0.6f + 1.2f * random.nextFloat(); p[1] = random.nextInt(3).toFloat()
        p[2] = 0f; p[3] = 0.16f * (random.nextFloat() - 0.4f); p[4] = 0f; p[5] = 0f
        p[6] = 0f; p[7] = 6f + 5f * random.nextFloat()
        p[8] = 0.020f + 0.016f * random.nextFloat(); p[9] = 0.7f + 0.3f * random.nextFloat()
        p[10] = 6.28f * random.nextFloat(); p[11] = 0f
    }

    /** A rare moment: a strong blow throws a handful of sparks, and then none for a good while, however fast the music. */
    private fun burst(s: Float, thread: Int) {
        patience = 7f + 6f * random.nextFloat()
        flare(0, s, thread, 1f)
        // The breath of light around the place they leave from.
        free()?.let { p ->
            p.fill(0f); p[0] = s; p[1] = thread.toFloat(); p[7] = 0.9f; p[8] = 0.13f; p[9] = 0.42f; p[11] = 1f
        }
        repeat(7 + random.nextInt(6)) {
            val p = free() ?: return
            val angle = 6.2831855f * random.nextFloat(); val speed = 0.10f + 0.34f * random.nextFloat()
            p[0] = s + 0.05f * (random.nextFloat() - 0.5f); p[1] = thread.toFloat(); p[2] = 0f; p[3] = 0f
            // More of them up than down.
            p[4] = speed * cos(angle); p[5] = speed * (sin(angle) * 0.8f + 0.35f)
            p[6] = 0f; p[7] = 1.2f + 1.6f * random.nextFloat()
            p[8] = 0.011f + 0.010f * random.nextFloat(); p[9] = 0.75f + 0.25f * random.nextFloat()
            p[10] = 6.28f * random.nextFloat(); p[11] = 1f
        }
    }

    /** Writes the lights in the air for the graphics chip and says how many there are. */
    fun lights(out: java.nio.FloatBuffer): Int {
        var n = 0
        out.position(0)
        for (p in lights) if (p[6] < p[7]) {
            val life = p[6] / p[7]
            val light = if (p[11] == 0f) {
                // Kindles, dims, kindles again: a firefly is as often dark as lit.
                val glow = 0.5f + 0.5f * sin(p[6] * 1.5f - 1.57f + 0.4f * sin(p[10]))
                sin(3.14159f * life).coerceAtLeast(0f) * (0.10f + 0.90f * glow * glow)
            } else (p[6] * 14f).coerceAtMost(1f) * (1 - life) * (1 - life) * (0.85f + 0.15f * sin(p[6] * 9f + p[10]))
            out.put(p[0]).put(p[1]).put(p[2]).put(p[3]).put(light * p[9]).put(p[8])
            n++
        }
        out.position(0)
        return n
    }

    /** Asks for another mood: it sets off at once from wherever the silk is, a little quicker than by itself. */
    fun move(by: Int) = turnTo((mood + by).mod(count), CHANGE * 0.5f)

    private fun turnTo(next: Int, seconds: Float) {
        now.copyInto(from); mood = next; way = 0f; age = 0f; length = seconds
    }

    companion object { const val LIGHTS = 40; const val EACH = 6; const val HOLD = 45f; const val CHANGE = 16f; const val LIFE = 2.8f
        /** How many prints there are at once, and for how long each is seen. */
        const val PRINTS = 16; const val STAY = 1.2f
        /** Longer than the held breath before a drop. */
        private const val PAUSE = 1.3f
        private const val SWELL = 0.42f
        /** What the blows of five seconds come to in music of middling liveliness. */
        private const val SPEND = 6f
        /** How deep each thread goes with the beat: the bass carries it. */
        private val BEAT = floatArrayOf(0.90f, 0.55f, 0.28f)
        private val PACE = floatArrayOf(0.40f, 0.70f, 1.00f)
        /** How readily each thread follows: the bass is heavy. */
        private val STIFF = floatArrayOf(11f, 13f, 15f)
    }
}
