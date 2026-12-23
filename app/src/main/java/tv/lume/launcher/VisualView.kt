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
 * There are two pictures, silk and northern lights; [Mode.MUSIC] shows the one that [lights] asks for, and a change of
 * mind is faded into. Silk feeds each picture
 * back into the next one, carried on a little and faded: that is where its trails come from. [Mode.CALM] is silk at rest, the
 * ground for the clock: slower, dimmer and deaf. [Mode.GLOW] is three soft lights, for those who want no visualisation.
 */
class VisualView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer, Choreographer.FrameCallback {
    enum class Mode { MUSIC, CALM, GLOW }

    @Volatile var mode = Mode.GLOW
        set(value) { if (field != value) { field = value; pace() } }
    @Volatile var lights = false
    /** Three colours; a change is faded into. */
    @Volatile var colours = intArrayOf(0xFFFF9A3D.toInt(), 0xFF6A4BE0.toInt(), 0xFFD5456A.toInt())
    /** Asked for every frame: the bands, or null when there is no sound to be had. */
    @Volatile var hear: () -> Sound.Heard? = { null }

    /** Set from outside to go on to another figure at once. */
    @Volatile private var wanted = 0
    fun change(step: Int = 1) { wanted += step }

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
        val shape = at("shape"); val weave = at("weave"); val effect = at("effect"); val sound = at("sound"); val punch = at("punch"); val flash = at("flash"); val peel = at("peel"); val curve = at("curve"); val flare = IntArray(2) { at("flare$it") }; val clock = at("clock"); val pulse = at("pulse"); val air = at("air"); val dim = at("dim")
        val share = at("share"); val sky = at("sky"); val amount = at("amount"); val k = at("k"); val strand = at("strand"); val tint = at("tint"); val tall = at("tall")
        val where = IntArray(3) { at("where$it") }; val blow = IntArray(3) { at("blow$it") }
    }

    private var trails: Paint? = null
    private var glow: Paint? = null
    private var aurora: Paint? = null
    /** How much there is of the silk and of the northern lights. */
    private val amount = FloatArray(2)
    /** The lights are soft and slow: half the lines and every other picture are enough. */
    private var sky = 0
    private var skyBuffer = 0
    private var skip = false
    private var copy: Paint? = null
    private val alchemy = Alchemy()
    private var thread: Paint? = null
    private var light: Paint? = null
    private val sparks = ByteBuffer.allocateDirect(Alchemy.LIGHTS * Alchemy.EACH * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val beat = Beat()
    private val gain = Gain()
    private var louder = 1f
    private var before: Sound.Heard? = null
    private var since = 0f
    private val line = ByteBuffer.allocateDirect((STEPS + 1) * 16).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        for (i in 0..STEPS) { put(i / STEPS.toFloat()); put(-1f); put(i / STEPS.toFloat()); put(1f) }
        position(0)
    }
    private var served = 0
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
        trails = program(SHARED + FLOW); glow = program(SHARED + GLOW); aurora = program(AURORA)
        copy = program(SHARED + COPY)
        thread = program(SHARED + THREAD, SPIN)
        light = program(SHARED + GLIMMER, LIGHT)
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
        val music = mode == Mode.MUSIC
        listen(seconds, step, mode == Mode.CALM)
        val asked = wanted
        if (asked != served) { alchemy.move(if (asked > served) 1 else -1); served = asked }
        aim(step * if (mode == Mode.CALM) 0.12f else 1.6f)
        if (mode == Mode.GLOW) { onto(0, w, h); return paint(glow, 0, seconds, step) }

        alchemy.step(step, beat, mode == Mode.CALM, before?.shape)
        turnTo(0, !(music && lights), step); turnTo(1, music && lights, step)
        val threads = amount[0] > 0f
        skip = !skip
        val far = aurora
        if (amount[1] > 0f && !skip && far != null) { onto(skyBuffer, w / 2, h / 2); silk(far); paint(far, 0, seconds, step) }
        if (threads) { onto(buffers[turn], w, h); paint(trails, canvases[1 - turn], seconds, step); thread?.let { spin(it) } }
        onto(0, w, h)
        paint(copy, canvases[turn], seconds, step)
        if (threads) { light?.let { scatter(it) }; turn = 1 - turn }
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
        glUniform4fv(p.flow, 1, alchemy.flow, 0); glUniform1f(p.dim, 1f - 0.32f * alchemy.rest)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, square)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun silk(p: Paint) {
        glUseProgram(p.id)
        glUniform1f(p.aspect, w.toFloat() / h); glUniform1f(p.tint, alchemy.tint); glUniform1f(p.clock, alchemy.clock); glUniform3fv(p.sound, 1, alchemy.sound, 0); glUniform3fv(p.punch, 1, alchemy.punch, 0)
        glUniform3fv(p.flash, 1, alchemy.flash, 0); glUniform3fv(p.pulse, 1, alchemy.pulse, 0); glUniform3fv(p.air, 1, alchemy.air, 0)
        glUniform3fv(p.c1, 1, shown, 0); glUniform3fv(p.c2, 1, shown, 3); glUniform3fv(p.c3, 1, shown, 6)
        glUniform4fv(p.shape, 1, alchemy.now, 0); glUniform4fv(p.weave, 1, alchemy.now, 4); glUniform4fv(p.effect, 1, alchemy.now, 8)
        for (k in 0..2) { glUniform4fv(p.where[k], 1, alchemy.places, k * 4); glUniform4fv(p.blow[k], 1, alchemy.blows, k * 4) }
    }

    /** The three threads, laid over the trails like wet paint. */
    private fun spin(p: Paint) {
        silk(p)
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, line)
        for (i in 0..1) glUniform4fv(p.flare[i], 1, alchemy.flares, i * 4)
        // First what has come off, so that it lies behind the silk.
        for (line in alchemy.peels) if (line.alive) {
            glUniform1f(p.k, line.thread.toFloat()); glUniform1f(p.strand, 0f); glUniform1f(p.share, line.light)
            glUniform4f(p.peel, line.off, line.swing, line.place, 1f); glUniform1fv(p.curve, SHAPE, line.shape, 0)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, (STEPS + 1) * 2)
        }
        glUniform4f(p.peel, 0f, 0f, 0f, 0f)
        for (k in 0..2) for (layer in LAYERS[k]) {
            // The middle strand is the thread, the others are its finer company.
            glUniform1f(p.k, k.toFloat()); glUniform1f(p.strand, layer); glUniform1f(p.share, if (layer == 0f) 1f else alchemy.fine)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, (STEPS + 1) * 2)
        }
        glDisable(GL_BLEND)
    }

    private fun scatter(p: Paint) {
        val count = alchemy.lights(sparks)
        if (count == 0) return
        silk(p)
        // The lights go with the silk, but a blow that runs along a thread passes under it.
        for (blow in p.blow) glUniform4f(blow, 0f, 0f, 0f, 0f)
        glUniform1f(p.tall, h.toFloat()); glUniform1f(p.share, amount[0])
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

    private fun program(fragment: String, vertex: String = VERTEX): Paint? {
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
        return if (IntArray(1).also { glGetProgramiv(out, GL_LINK_STATUS, it, 0) }[0] == 0) null else Paint(out)
    }

    companion object {
        const val BANDS = 64
        const val POINTS = 256
        const val SHAPE = 16
        private val LAYERS = arrayOf(floatArrayOf(-1f, 1f, 0f), floatArrayOf(-1f, -0.5f, 0.5f, 1f, 0f), floatArrayOf(-1f, 1f, 0f))
        private const val LINES = 540
        /** Pieces a thread is made of. */
        private const val STEPS = 360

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
  gl_FragColor = vec4(max(old * pow(0.970, pace) - 0.0028 * pace, 0.0), 1.0);
}"""

        /**
         * Silk: long waves from beyond one edge of the screen to beyond the other. Along a thread x only ever grows, so
         * a thread cannot loop, crease or close around a hole, whatever its mood. Each thread is three strands, which
         * lie on one another in some places and part in others.
         */
        private const val SILK = """
precision highp float;
uniform vec4 shape;     // height of the long wave, height of the short one, how close the waves are, depth
uniform vec4 weave;     // how far the strands part, how far the threads fan out, how much they wind round each other, sway
uniform vec4 effect;    // glint, fireflies, blur of what is far, shimmer
uniform vec3 sound;     // the held notes: low, middle, high
uniform vec3 punch;     // how far the last blows have pushed, in the same three
uniform vec3 flash;     // and how brightly: light is quick, cloth is not
uniform vec3 pulse;     // a clock for each thread
uniform vec3 air;       // the held notes darker or brighter, how much they change, the rattle up high
uniform float aspect, clock;
// The threads are three players, not one: k 0 is the bass, broad and heavy; 1 the melody; 2 the hats, light and quick.
float mine(vec3 v, float k) { return k < 0.5 ? v.x : k < 1.5 ? v.y : v.z; }
uniform vec4 where0, where1, where2, blow0, blow1, blow2;   // four blows running along each thread
vec4 blows(float s, float k) {
  vec4 d = s - (k < 0.5 ? where0 : k < 1.5 ? where1 : where2);
  return exp(-d * d * mine(vec3(16.0, 26.0, 44.0), k)) * (k < 0.5 ? blow0 : k < 1.5 ? blow1 : blow2);
}
vec2 at(float s, float k, float strand, out float depth) {
  float t = clock * 0.33;
  float o = mine(pulse, k) * 0.33;
  float held = mine(sound, k), hit = mine(punch, k);
  // The held notes raise and lower the long waves, slowly.
  float swell = 0.66 + 0.62 * held + 0.20 * hit;
  float close = shape.z * mine(vec3(0.80, 1.0, 1.22), k);
  float own = shape.x * mine(vec3(1.25, 1.0, 0.72), k) * sin(s * close + o + k * 1.9) * swell
            + shape.y * mine(vec3(0.40, 1.0, 1.40), k) * sin(s * close * 1.76 - o * 1.31 + k * 1.1) * (0.6 + 0.8 * held);
  // Wound round one another they share a step, and each still leans ahead or behind it.
  float turn = s * shape.z * 1.25 + t * 1.2 + k * 2.0944 + 0.35 * sin(o * 0.7 + k * 2.0);
  float y = mix(own, shape.x * 1.15 * sin(turn) * swell * (0.70 + 0.30 * sin(s * 1.3 - t * 0.5)), weave.z);
  depth = mix(sin(s * 2.2 - o * 0.8 + k * 1.4), cos(turn), weave.z) * shape.w;
  // Each has a height of its own to come back to, so they meet and part instead of lying on one another.
  y += (k - 1.0) * 0.17 * (1.0 - 0.8 * weave.z);
  // When the harmony moves, the melody bends with it, and the bass a little the other way.
  y += air.x * mine(vec3(-0.035, 0.085, 0.045), k) * cos(s * 1.2 + k * 1.3 - t * 0.6);
  // A kick heaves the bass in one wide curve; a snare throws the strands of the melody apart.
  y += hit * mine(vec3(0.140, 0.055, 0.0), k) * cos(s * 1.5 + k * 2.1 + t * 0.5);
  // The bass is one solid band, the melody lies in open layers, the hats are a few loose hairs.
  float apart = (weave.x + 0.020) * mine(vec3(0.30, 1.55, 0.80), k) + hit * mine(vec3(0.010, 0.068, 0.022), k);
  // The strands swing apart and back together, each place at its own time.
  float part = sin(s * 1.9 + o * 0.7 + k * 2.3);
  y += strand * apart * part * (0.8 + 0.7 * held) + strand * strand * apart * 0.35 * sin(s * 3.1 - o * 0.9 + k);
  depth += strand * apart * 1.6 * cos(s * 1.9 + o * 0.7 + k * 2.3);
  // A blow plucks the thread, and the wave runs along it.
  y += mine(vec3(0.098, 0.078, 0.044), k) * dot(blows(s, k), vec4(1.0)) * (1.0 + 0.25 * strand);
  vec2 p = vec2(s * 1.55, y) / (1.0 - 0.30 * depth);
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
  float blur = effect.z * (1.0 - smoothstep(-0.45, 0.25, depth));
  float wide = 0.022 * (1.0 + 1.3 * blur);
  // The bass is the thickest, the hats the finest.
  float thick = mix(mine(vec3(2.3, 0.95, 0.55), k), 0.42, peel.w);
  float lit = (flares(flare0, s) + flares(flare1, s)) * (1.0 - peel.w);
  lit *= 1.0 - 0.6 * abs(strand);
  thick *= 1.0 + 0.15 * lit;
  p += vec2(-way.y, way.x) * corner.y * wide * thick;
  // A gleam wanders along each strand at its own pace, and every blow carries a light of its own.
  float along = fract(s * 0.42 - clock * (0.050 + 0.011 * k) + k * 0.37 + strand * 0.21) - 0.5;
  float gleam = exp(-along * along * 260.0) * effect.x + min(dot(abs(blows(s, k)), vec4(1.0)), 1.0) * (1.0 - 0.45 * abs(strand));
  gleam += 0.65 * lit;
  float ripple = 0.86 + 0.40 * lit + 0.30 * mine(sound, k) + 0.50 * mine(flash, k) + 0.30 * effect.w * sin(s * 17.0 - clock * 1.1 + k * 2.0) * sin(s * 6.0 + clock * 0.5);
  v = vec4(corner.y * wide, (0.30 + 0.70 * smoothstep(-0.7, 0.5, depth)) * mix(ripple, exp(-(s - peel.z) * (s - peel.z) * 4.0), peel.w), blur, wide);
  // Held notes that change play over the silk as a change of colour, travelling along it.
  shine = vec2(0.09 * s + 0.07 * air.x + air.y * 0.11 * sin(s * 3.4 - clock * 0.8 + k * 1.3) + effect.w * 0.13 * sin(s * 7.0 + clock * 0.6 + k * 1.7), gleam);
  gl_Position = place(p);
}"""

        private const val THREAD = """
varying vec4 v;
varying vec2 shine;
uniform float tint, k, share;
void main() {
  float d = abs(v.x);
  float soft = 1.0 / (1.0 + 3.0 * v.z);
  float core = exp(-d * d * 70000.0 * soft * soft);
  float light = v.y * share;
  float glow = max(exp(-d * 120.0 * soft) - exp(-v.w * 120.0 * soft), 0.0);
  float a = min((core * 0.92 * soft + (0.13 + 0.16 * shine.y) * glow) * light * (1.0 + 0.5 * shine.y), 1.0);
  vec3 c = mix(hue(shine.x + k * 0.33 + tint + 6.0 * v.x * shine.y), vec3(1.0), core * (k < 0.5 ? 0.6 : 1.0) * (0.30 + 0.45 * min(shine.y, 1.0)) * light * soft);
  // What lies in front keeps a dark rim, so that two threads crossing stay two.
  float rim = 0.28 * exp(-d * d * 9000.0) * share * share * (1.0 - v.z * 0.6);
  gl_FragColor = vec4(c * a, max(a, rim));
}"""

        /** Fireflies and sparks. They are drawn over the finished picture, so the trails of the silk don't smear them. */
        private const val LIGHT = SILK + """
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
  if (amount.y > 0.0) back = view() * amount.y;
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
    val fine get() = 0.30f + 0.35f * (now[4] / 0.085f).coerceAtMost(1f) + 0.30f * punch[1]
    val punch = FloatArray(3); val flash = FloatArray(3); private val aim = FloatArray(3); private val speed = FloatArray(3)
    /** Each thread keeps its own time: the bass slow and pushed on by kicks, the melody by the harmony, the third by the hats. */
    val pulse = FloatArray(3) { random.nextFloat() * 500f }
    /** Darker or brighter, how much the harmony is changing, the rattle. */
    val air = FloatArray(3)
    var clock = random.nextFloat() * 500f; private set
    var tint = random.nextFloat(); private set
    private var kick = 0f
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

    fun step(time: Float, beat: Beat, calm: Boolean = false, shape: FloatArray? = null) {
        rest += ((if (calm) 1f else 0f) - rest) * (time * 0.7f).coerceAtMost(1f)
        val seconds = time * (1f - 0.45f * rest)
        rush += (beat.rush - rush) * (seconds * 0.8f).coerceAtMost(1f)
        // Cloth has weight. A blow doesn't put it somewhere else, it sets it moving, and it swings out and back without a
        // jerk; only the light on it is quick. In fast music the pushes run together into one long swing.
        val let = (seconds * (4.0f + 3f * rush)).coerceAtMost(1f)
        for (g in 0..2) {
            val hit = beat.hit[g]
            // What is strong should look much stronger, not a little.
            // Where nothing is struck, the cloth rises and falls with the swells of the held notes instead.
            aim[g] = maxOf(aim[g] - aim[g] * let, hit * sqrt(hit), SWELL * beat.bed[g] * (1 - beat.struck) * (1 - rest))
            flash[g] += (aim[g] - flash[g]) * (seconds * 20f).coerceAtMost(1f)
            val stiff = STIFF[g]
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
        for (i in 0..2) sound[i] += (maxOf(beat.bed[i], 0.35f * rest) - sound[i]) * soft
        air[0] += (beat.drift - air[0]) * soft; air[1] += (beat.glide - air[1]) * soft
        air[2] += (beat.rattle - air[2]) * (seconds * 12f).coerceAtMost(1f)
        pulse[0] += seconds * (0.65f + 0.35f * sound[0] + 2.1f * punch[0])
        pulse[1] += seconds * (0.85f + 0.90f * air[1] + 1.5f * punch[1])
        pulse[2] += seconds * (1.25f + 0.90f * air[2] + 1.2f * punch[2])
        for (g in 0..2) if (beat.hit[g] > 0f) pluck(g, beat.hit[g])
        glow(seconds)
        run(seconds)
        shed(seconds, beat, shape)

        age += seconds
        if (way == 1f && age > HOLD - 17f * rush) turnTo((mood + 1 + random.nextInt(count - 1)) % count, CHANGE - 6f * rush)
        way = (way + seconds / length).coerceAtMost(1f)
        val e = way * way * way * (way * (way * 6 - 15) + 10)
        val to = moods[mood]
        for (i in now.indices) now[i] = from[i] + (to[i] - from[i]) * e

        clock += seconds * (1f + 0.9f * kick + 0.5f * air[1] + 0.5f * rush)
        tint += seconds * (0.011f + 0.030f * air[1] + 0.008f * rush)
        // Six breaths a minute, the pace of rest.
        breath = (breath + seconds * 0.6283f) % 6.2831855f
        val wind = 1f + 0.20f * sin(breath) + 1.0f * kick + 0.3f * rush
        flow[2] = now[12] * wind * sin(clock * 0.047f); flow[3] = now[13] * wind * cos(clock * 0.061f)
    }

    /** Low notes have the first thread, middle ones the second, high ones the third. */
    private fun pluck(thread: Int, strength: Float) {
        var free = -1
        for (i in thread * 4 until thread * 4 + 4) if (power[i] < 0.03f) free = i
        val ahead = random.nextBoolean()
        val s = -0.55f + 1.1f * random.nextFloat()
        // When all four are still running, a new blow leaves it alone: taking one away would make the thread jump.
        if (free >= 0) {
            power[free] = strength * sqrt(strength); since[free] = 0f; places[free] = s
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
        private const val SWELL = 0.42f
        private val PACE = floatArrayOf(0.36f, 0.52f, 0.75f)
        /** How readily each thread follows: the bass is heavy. */
        private val STIFF = floatArrayOf(15f, 18f, 21f)
    }
}
