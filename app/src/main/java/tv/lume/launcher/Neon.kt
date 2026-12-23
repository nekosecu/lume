package tv.lume.launcher

import android.opengl.GLES20.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bundles of neon threads: in each a soft sheet of light, five bright threads and a fan of fine ones behind them. Three are
 * always there, two more light up at the edges when the music is full, which is also when the fans open. Blows run along
 * the threads as light and part them in rings. All of it is drawn from [Score].
 *
 * Light is added up in half floats and only then brought into what a screen can show, so crossings glow instead of burning out.
 */
class Neon(private val link: (fragment: String, vertex: String) -> Int?) {
    val score = Score()
    private val dance = Dance()
    private val places = HashMap<Long, Int>()
    private var threads = 0; private var flies = 0; private var blur = 0; private var haze = 0; private var show = 0
    private var strip = 0; private var points = 0; private var count = 0
    private val canvases = IntArray(6); private val buffers = IntArray(6)
    private var w = 0; private var h = 0
    var able = false; private set
    private var time = kotlin.random.Random.nextFloat() * 400f
    /** Goes on to other places and colours, gently. */
    private var paleness = 0f
    private val colours = FloatArray(15)
    private val rows = FloatArray(AGES * 4); private val glow = FloatArray(AGES * 4)


    private fun at(program: Int, name: String) = places.getOrPut(program.toLong() shl 32 or (name.hashCode().toLong() and 0xFFFFFFFFL)) { glGetUniformLocation(program, name) }

    fun create() {
        places.clear(); w = 0; canvases.fill(0); buffers.fill(0)
        val room = IntArray(1).also { glGetIntegerv(GL_MAX_VERTEX_UNIFORM_VECTORS, it, 0) }[0]
        able = room >= 2 * AGES + 40
        if (!able) return
        fun make(fragment: String, vertex: String) = link(fragment, vertex).also { if (it == null) able = false } ?: 0
        threads = make(HEAD + THREAD, HEAD + BUNDLE); flies = make(HEAD + FLY, HEAD + FLIES)
        blur = make(HEAD + BLUR, SQUARE); haze = make(HEAD + PAL + HAZE, SQUARE); show = make(HEAD + SHOW, SQUARE)
        // All threads of a bundle in one strip, joined by turns that have no width.
        val all = ArrayList<Float>()
        for (j in 0 until STRANDS) for (i in 0..STEPS) {
            val u = i / STEPS.toFloat()
            if (i == 0 && j > 0) { all += u; all += -1f; all += j.toFloat() }
            for (side in intArrayOf(-1, 1)) { all += u; all += side.toFloat(); all += j.toFloat() }
            if (i == STEPS && j < STRANDS - 1) { all += u; all += 1f; all += j.toFloat() }
        }
        count = all.size / 3
        fun store(values: FloatArray): Int {
            val name = IntArray(1); glGenBuffers(1, name, 0); glBindBuffer(GL_ARRAY_BUFFER, name[0])
            val data = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values); data.position(0)
            glBufferData(GL_ARRAY_BUFFER, values.size * 4, data, GL_STATIC_DRAW); glBindBuffer(GL_ARRAY_BUFFER, 0)
            return name[0]
        }
        strip = store(all.toFloatArray()); points = store(FloatArray(FLIES_MANY * 3) { (it / 3).toFloat() })
    }

    private fun room(width: Int, height: Int) {
        if (w == width && h == height) return
        if (canvases[0] != 0) { glDeleteFramebuffers(6, buffers, 0); glDeleteTextures(6, canvases, 0) }
        w = width; h = height
        glGenTextures(6, canvases, 0); glGenFramebuffers(6, buffers, 0)
        for (i in 0 until 6) {
            glBindTexture(GL_TEXTURE_2D, canvases[i])
            for ((what, how) in listOf(GL_TEXTURE_MIN_FILTER to GL_LINEAR, GL_TEXTURE_MAG_FILTER to GL_LINEAR, GL_TEXTURE_WRAP_S to GL_CLAMP_TO_EDGE, GL_TEXTURE_WRAP_T to GL_CLAMP_TO_EDGE)) glTexParameteri(GL_TEXTURE_2D, what, how)
            glTexImage2D(GL_TEXTURE_2D, 0, RGBA16F, w / PART[i], h / PART[i], 0, GL_RGBA, HALF_FLOAT, null)
            glBindFramebuffer(GL_FRAMEBUFFER, buffers[i])
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, canvases[i], 0)
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) able = false
        }
        while (glGetError() != GL_NO_ERROR) able = false
    }

    private fun onto(i: Int) { glBindFramebuffer(GL_FRAMEBUFFER, buffers[i]); glViewport(0, 0, w / PART[i], h / PART[i]) }
    private fun bind(unit: Int, texture: Int) { glActiveTexture(GL_TEXTURE0 + unit); glBindTexture(GL_TEXTURE_2D, texture) }
    private fun number(p: Int, name: String, v: Float) = glUniform1f(at(p, name), v)

    /** Colours are added as light, so they are taken out of the screen's own curve first. */
    private fun dress(cover: FloatArray) {
        for (i in 0 until 5) {
            // The cover's own colours and nothing between them: yellow and violet make grey. The first is its chief one and comes twice.
            for (k in 0..2) {
                val own = cover[i % 3 * 3 + k]
                val c = own + (MOON[i * 3 + k] - own) * paleness
                colours[i * 3 + k] = c * c * (0.8f + 0.2f * c)
            }
            // Threads are thin and glow into one another, which pales them: purer colours make up for it.
            val grey = colours[i * 3] * 0.3f + colours[i * 3 + 1] * 0.55f + colours[i * 3 + 2] * 0.15f
            for (k in 0..2) colours[i * 3 + k] = (grey + (colours[i * 3 + k] - grey) * (1.55f - 0.55f * paleness)).coerceAtLeast(0.002f)
        }
    }

    /** Draws everything but the last step, off screen. [cover]: three colours. */
    fun draw(width: Int, height: Int, step: Float, cover: FloatArray, moon: Boolean, square: java.nio.FloatBuffer) {
        room(width, height)
        if (!able) return
        time += step
        paleness = (paleness + if (moon) step / 1.2f else -step / 1.2f).coerceIn(0f, 1f)
        dress(cover)
        dance.step(step, score.past(Score.LOUD, 0f), score.beat)
        val aspect = width.toFloat() / height

        onto(0); glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT)
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE); glEnableVertexAttribArray(0)
        common(threads, aspect)
        for (i in 0 until AGES) for (k in 0..3) glow[i * 4 + k] = score.past(Score.PART + k * 2, i.toFloat())
        glUniform4fv(at(threads, "parts"), AGES, glow, 0)
        glUniform3f(at(threads, "flow"), score.past(Score.FLOW, 0f), score.past(Score.FLOW, 12f), score.past(Score.FLOW, 24f))
        glUniform3f(at(threads, "level"), score.level[0], score.level[1], score.level[2])
        number(threads, "beat", score.beat); number(threads, "tall", h.toFloat())
        glBindBuffer(GL_ARRAY_BUFFER, strip); glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0)
        for (i in 0 until AGES) { rows[i * 4] = score.past(Score.BEAT, i.toFloat()); rows[i * 4 + 1] = score.past(Score.TUNE, i.toFloat()); rows[i * 4 + 2] = score.past(Score.LOUD, i.toFloat()) }
        val full = ((score.past(Score.LOUD, 3f) - 0.30f) / 0.30f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        for (k in 0..4) {
            val much = if (k == 0 || k == 4) full else 1f
            if (much <= 0.004f) continue
            for (i in 0 until AGES) rows[i * 4 + 3] = score.past(Score.LIFT + k, i.toFloat())
            glUniform4fv(at(threads, "rows"), AGES, rows, 0)
            number(threads, "k", k.toFloat()); number(threads, "much", much); dance.bundles[k].let { glUniform4fv(at(threads, "before"), 2, it.from, 0); glUniform4fv(at(threads, "after"), 2, it.to, 0); number(threads, "way", it.way) }
            glDrawArrays(GL_TRIANGLE_STRIP, 0, count)
        }
        common(flies, aspect); number(flies, "high", score.level[2]); number(flies, "tall", h.toFloat())
        glBindBuffer(GL_ARRAY_BUFFER, points); glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0)
        glDrawArrays(GL_POINTS, 0, FLIES_MANY)
        glBindBuffer(GL_ARRAY_BUFFER, 0); glDisable(GL_BLEND)

        square.position(0); glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, square)
        soften(0, 1, 1, 0, 0.30f); soften(1, 2, 0, 1, 0f); soften(2, 3, 1, 0, 0f); soften(3, 4, 0, 1, 0f)
        onto(5); common(haze, aspect); number(haze, "bass", score.level[0]); number(haze, "much", 0.35f - 0.13f * paleness); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun common(p: Int, aspect: Float) {
        glUseProgram(p)
        number(p, "aspect", aspect); number(p, "time", time); number(p, "pale", paleness)
        glUniform3fv(at(p, "Q"), 5, colours, 0)
    }

    private fun soften(from: Int, to: Int, x: Int, y: Int, cut: Float) {
        onto(to); glUseProgram(blur); bind(0, canvases[from]); glUniform1i(at(blur, "last"), 0)
        glUniform2f(at(blur, "by"), x * 0.8f * PART[to] / w, y * 0.8f * PART[to] / h); number(blur, "cut", cut)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Lays the picture over what is on screen already; [much] 1 covers it. */
    fun show(much: Float, square: java.nio.FloatBuffer) {
        glUseProgram(show)
        bind(0, canvases[0]); bind(1, canvases[2]); bind(2, canvases[4]); bind(3, canvases[5])
        glUniform1i(at(show, "last"), 0); glUniform1i(at(show, "near"), 1); glUniform1i(at(show, "wide"), 2); glUniform1i(at(show, "haze"), 3)
        number(show, "glow", 0.30f + 0.15f * score.beat); number(show, "much", much); number(show, "time", time % 1f)
        if (much < 1f) { glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA) }
        glEnableVertexAttribArray(0); square.position(0); glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, square)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glDisable(GL_BLEND); glActiveTexture(GL_TEXTURE0)
    }

    private companion object {
        const val RGBA16F = 0x881A; const val HALF_FLOAT = 0x140B
        const val AGES = 90; const val STRANDS = 24; const val STEPS = 112; const val FLIES_MANY = 16
        /** The picture; near glow, twice; wide glow, twice; haze. Each this many times smaller. */
        val PART = intArrayOf(1, 4, 4, 16, 16, 4)
        /** Moonlight. */
        val MOON = floatArrayOf(0.79f, 0.84f, 0.92f, 0.56f, 0.65f, 0.80f, 0.37f, 0.47f, 0.66f, 0.91f, 0.93f, 0.97f, 0.27f, 0.35f, 0.50f)

        const val HEAD = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform float time; uniform float aspect; uniform float pale;
float h1(vec2 p) { p = fract(p * vec2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
"""
        const val SQUARE = "attribute vec2 corner; varying vec2 uv; void main() { uv = corner * 0.5 + 0.5; gl_Position = vec4(corner, 0.0, 1.0); }"
        /** The five colours in a ring. Written without a computed index, which fragment shaders may refuse. */
        const val PAL = """
uniform vec3 Q[5];
vec3 pal(float t) {
  t = fract(t) * 5.0; float f = smoothstep(0.22, 0.78, fract(t));
  return t < 1.0 ? mix(Q[0], Q[1], f) : t < 2.0 ? mix(Q[1], Q[2], f) : t < 3.0 ? mix(Q[2], Q[3], f) : t < 4.0 ? mix(Q[3], Q[4], f) : mix(Q[4], Q[0], f);
}
"""
        const val BUNDLE = PAL + """
attribute vec3 corner;          // along, side, which thread of the bundle
uniform vec4 rows[90];          // blows, tune, fullness, this player: by age
uniform vec4 parts[90];         // four other parts of the sound
uniform vec3 flow, level;
uniform float k, much, beat, tall;
uniform vec4 before[2], after[2]; uniform float way;   // see Dance
varying float y; varying vec3 one, two; varying vec3 fall;
vec4 row(float e) { e = clamp(e, 0.0, 88.0); int i = int(e); return mix(rows[i], rows[i + 1], e - float(i)); }
vec4 part(float e) { e = clamp(e, 0.0, 88.0); int i = int(e); return mix(parts[i], parts[i + 1], e - float(i)); }
// One bundle's course: a slant, a long wave and a short one over it. The music makes the swing.
float course(vec4 a, vec4 b, float s, float o, float lift) {
  return a.x + a.y * s + a.z * (0.55 + 0.85 * lift) * sin(s * a.w + o + b.x) + b.w * (0.5 + 0.9 * lift) * sin(s * a.w * 1.9 - o * 1.31 + b.x * 2.0);
}
vec2 C(float u, float j, float fo, float lag, float o, float open) {
  float s = (u * 2.0 - 1.0) * 2.6;
  vec4 m = row(lag + (s + 2.6) * 12.0);
  float lift = min(m.w, 1.3);
  // The change runs from the left to the right.
  float now = smoothstep(0.0, 1.0, clamp(way * 1.8 - u * 0.8, 0.0, 1.0));
  float y = mix(course(before[0], before[1], s, o, lift), course(after[0], after[1], s, o, lift), now)
          + 0.13 * m.x * cos(s * 1.2 - k * 0.4) + 0.12 * m.y * cos(s * 0.8 - k * 0.35);
  vec2 body = mix(before[1].yz, after[1].yz, now);
  float tw = s * 1.05 + o * 0.8 + k * 2.0;
  y += j < 0.5 ? 0.0 : j < 5.5 ? (j - 3.0) * 0.040 * body.x * (cos(tw) * 1.1 + 0.2) : cos(tw + 0.5) * 0.10 + fo * 0.0285 * open * body.y * cos(tw * 0.8 + 0.6);
  vec2 p = vec2(s * 0.76, y);
  // A blow goes out in a ring from a place that drifts over the screen, and the threads part before it.
  vec2 d = p - vec2(0.95 * sin(time * 0.07), 0.30 * cos(time * 0.09));
  float l = sqrt(dot(d, d) + 0.01);
  return p + d / l * row(l * 22.0).x * exp(-l * 0.5) * smoothstep(0.0, 0.9, l) * 0.17;
}
void main() {
  float u = corner.x, j = corner.z, fo = max(j - 5.0, 0.0);
  float lag = fo * 1.4 + (j > 0.5 && j < 5.5 ? j * 0.6 : 0.0);
  float a = lag / 12.0;
  float flown = flow.x * (1.0 - a) * (2.0 - a) * 0.5 + flow.y * a * (2.0 - a) + flow.z * a * (a - 1.0) * 0.5;
  float o = time * 0.06 + flown * 0.16 + k * 1.9;
  float open = 0.25 + 1.25 * min(row(lag).z * 1.3, 1.0);
  vec2 c = C(u, j, fo, lag, o, open), d = C(u + 0.0024, j, fo, lag, o, open) - c;
  float wide = j < 0.5 ? 0.40 : j < 5.5 ? 0.075 : max(0.020, 4.0 / tall);
  c += normalize(vec2(-d.y, d.x)) * corner.y * 0.5 * wide;
  y = corner.y;
  gl_Position = vec4(c.x / aspect, c.y, 0.0, 1.0);

  // Two lamps wander before the picture: the threads shine where they pass.
  vec3 e1 = vec3(1.5 * sin(time * 0.29) - c.x, 0.75 * cos(time * 0.37) - c.y, 0.75), e2 = vec3(-1.6 * sin(time * 0.21 + 1.0) - c.x, -0.7 * cos(time * 0.26) - c.y, 0.45);
  float a1 = (1.0 + 0.9 * beat + 0.5 * level.x) / (1.0 + 2.8 * dot(e1, e1)), a2 = (1.0 + 0.8 * level.y) / (1.0 + 3.4 * dot(e2, e2));
  float lit = (0.42 + a1 + a2) * 1.1 * much * mix(1.0, 0.35 + 1.9 * max(a1, a2), pale);
  vec4 g = part(u * 62.4); float n = mod(j, 4.0);
  float so = (n < 0.5 ? g.x : n < 1.5 ? g.w : n < 2.5 ? g.z : g.y) * 0.75 + row(u * 62.4).x * 1.2;
  float br = 0.60 + 0.40 * sin(u * 5.0 + time * 0.2 + j * 1.3 + k * 2.0);
  // Each bundle drifts in and out of focus.
  float foc = smoothstep(0.15, 0.95, 0.5 + 0.5 * sin(time * 0.11 + k * 2.1 + u * 1.6));
  float at = k * 0.19 + u * 0.20 + time * 0.012;
  vec3 b = pal(at + (j < 5.5 ? j * 0.006 : 0.0)), b2 = pal(at + 0.10);
  float px = 2.0 / (wide * tall * 0.5), sharp = 1.0 / (px * px);
  if (j < 0.5) { one = b * (0.055 + 0.17 * so) * (0.6 + 1.9 * foc) * mix(1.0, 0.6, pale) * lit; two = vec3(0.0); fall = vec3(4.5, 0.0, 1.0); }
  else if (j < 5.5) {
    float s = (0.30 + 1.05 * so) * br * lit;
    one = b * 1.2 * s; two = mix(b2, vec3(1.0), 0.6) * 0.35 * (1.0 - foc) * s;
    fall = vec3(min(75.0, 0.9 * sharp) * mix(1.0, 0.16, foc), 0.105, min(190.0, 1.6 * sharp));
  } else { one = b2 * 0.21 * exp(-fo * 0.08) * (0.45 + so) * br * lit; two = vec3(0.0); fall = vec3(4.0, 0.0, 1.0); }
}
"""
        const val THREAD = """
varying float y; varying vec3 one, two; varying vec3 fall;
void main() {
  float q = y * y;
  gl_FragColor = vec4(one * (exp(-q * fall.x) + fall.y * exp(-q * 6.0)) + two * exp(-q * fall.z), 1.0);
}
"""
        const val FLIES = PAL + """
attribute vec3 corner;
uniform float high, tall; varying vec3 one;
void main() {
  float k = corner.x, a = h1(vec2(k, 1.0)), b = h1(vec2(k, 2.0));
  vec2 q = vec2(2.0 * sin(time * (0.05 + 0.05 * a) + a * 40.0) + 0.22 * sin(time * 0.6 + k * 3.0), 1.05 * sin(time * (0.06 + 0.05 * b) + b * 40.0) + 0.16 * cos(time * 0.5 + k * 5.0));
  one = mix(pal(a), vec3(1.0), 0.35) * pow(0.5 + 0.5 * sin(time * (0.5 + 0.5 * b) + k * 2.4), 5.0) * (0.4 + high);
  gl_Position = vec4(q.x / aspect, q.y, 0.0, 1.0); gl_PointSize = 0.09 * tall;
}
"""
        const val FLY = """
varying vec3 one;
void main() { vec2 p = (gl_PointCoord - 0.5) * 0.18; float d = dot(p, p); gl_FragColor = vec4(one * (exp(-d * 9000.0) * 2.2 + max(exp(-d * 500.0) - 0.018, 0.0) * 0.16), 1.0); }
"""
        const val BLUR = """
varying vec2 uv; uniform sampler2D last; uniform vec2 by; uniform float cut;
void main() {
  vec3 c = vec3(0.0); float n = 0.0;
  for (int i = -6; i < 7; i++) { float x = float(i), w = exp(-x * x / 14.0); c += max(min(texture2D(last, uv + by * x).rgb, vec3(4.0)) - cut, 0.0) * w; n += w; }
  gl_FragColor = vec4(c / n, 1.0);
}
"""
        const val HAZE = """
varying vec2 uv; uniform float bass, much;
// Bent waves and no lattice: chips round a hash of the same corner differently from cell to cell, and the cells show.
float cloud(vec2 p) {
  p += 0.75 * sin(p.yx * 1.3 + vec2(1.0, 4.0)); p += 0.45 * sin(p.yx * 2.3 + vec2(2.0, 0.5));
  return 0.47 + 0.20 * sin(p.x * 1.4) * cos(p.y * 1.2) + 0.14 * sin(p.x * 2.6 + p.y * 1.9) + 0.07 * sin(p.y * 4.4 - p.x * 2.1);
}
void main() {
  vec2 p = (uv * 2.0 - 1.0) * vec2(aspect, 1.0), a = p - vec2(1.5 * sin(time * 0.29), 0.75 * cos(time * 0.37)), b = p - vec2(-1.6 * sin(time * 0.21 + 1.0), -0.7 * cos(time * 0.26));
  float m = cloud(p * 1.3 + vec2(time * 0.05, -time * 0.03) + 40.0); m *= m;
  gl_FragColor = vec4(m * (pal(0.1 + time * 0.01) * exp(-dot(a, a) * 1.3) + pal(0.45 + time * 0.01) * exp(-dot(b, b) * 1.6)) * (0.10 + 0.08 * bass) * much, 1.0);
}
"""
        const val SHOW = """
varying vec2 uv; uniform sampler2D last, near, wide, haze; uniform float glow, much;
void main() {
  vec3 c = texture2D(last, uv).rgb + texture2D(near, uv).rgb * glow + texture2D(wide, uv).rgb * glow * 0.9 + texture2D(haze, uv).rgb;
  float m = max(c.r, max(c.g, c.b));
  c *= (1.0 - exp(-m * 1.25)) / max(m, 0.0001) * 1.06;
  c = pow(max(c, 0.0), vec3(1.0 / 2.2));
  gl_FragColor = vec4(c + (h1(gl_FragCoord.xy + time) - 0.5) / 170.0, much);
}
"""
    }
}
