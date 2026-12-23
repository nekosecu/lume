package tv.lume.launcher

/**
 * The silk behind the clock, when there is no music to follow: a few broad threads that melt into their own trails.
 * It knows nothing of blows and prints; [VisualView] draws the livelier silk that does.
 */
internal object Resting {
    /** The strands of each thread, the thread itself last: bass, melody, hats. */
    val LAYERS = arrayOf(floatArrayOf(-1f, 1f, 0f), floatArrayOf(-1f, -0.5f, 0.5f, 1f, 0f), floatArrayOf(-1f, 1f, 0f))

    const val SILK = """
precision highp float;
uniform vec4 shape;     // height of the long wave, height of the short one, how close the waves are, depth
uniform vec4 weave;     // how far the strands part, how far the threads fan out, how much they wind round each other, sway
uniform vec4 effect;    // glint, fireflies, blur of what is far, shimmer
uniform vec3 sound;     // the held notes: low, middle, high
uniform vec3 pulse;     // a clock for each thread
uniform vec3 air;       // the held notes darker or brighter, how much they change, the rattle up high
uniform float aspect, clock;
// The threads are three players, not one: k 0 is the bass, broad and heavy; 1 the melody; 2 the hats, light and quick.
float mine(vec3 v, float k) { return k < 0.5 ? v.x : k < 1.5 ? v.y : v.z; }
vec2 at(float s, float k, float strand, out float depth) {
  float t = clock * 0.33;
  float o = mine(pulse, k) * 0.33;
  float held = mine(sound, k);
  // The held notes raise and lower the long waves, slowly.
  float swell = 0.66 + 0.62 * held;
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
  // The bass is one solid band, the melody lies in open layers, the hats are a few loose hairs.
  float apart = (weave.x + 0.020) * mine(vec3(0.30, 1.55, 0.80), k);
  // The strands swing apart and back together, each place at its own time.
  float part = sin(s * 1.9 + o * 0.7 + k * 2.3);
  y += strand * apart * part * (0.8 + 0.7 * held) + strand * strand * apart * 0.35 * sin(s * 3.1 - o * 0.9 + k);
  depth += strand * apart * 1.6 * cos(s * 1.9 + o * 0.7 + k * 2.3);
  vec2 p = vec2(s * 1.55, y) / (1.0 - 0.30 * depth);
  // All of them sway as one, and the fan stays narrow: threads meet at a gentle angle, never as a cross.
  float lean = (k - 1.0) * weave.y * (0.75 + 0.25 * sin(t * 0.43)) + weave.w * sin(t * 0.37);
  p = mat2(cos(lean), sin(lean), -sin(lean), cos(lean)) * p;
  return p + vec2(0.24 * sin(o * 0.29 + k * 2.1), 0.09 * cos(o * 0.41 + k * 2.6)) * (1.0 - 0.7 * weave.z);
}
vec4 place(vec2 p) { return vec4(p.x * 2.0 / aspect, p.y * 2.0 + 0.08, 0.0, 1.0); }
"""

    const val SPIN = SILK + """
attribute vec2 corner;  // how far along, and which edge
uniform float k, strand;
varying vec4 v;         // distance from the middle, light, blur, half the width
varying vec2 shine;     // hue, whiteness
void main() {
  float s = corner.x * 2.0 - 1.0;
  float depth, skip;
  vec2 p = at(s, k, strand, depth);
  vec2 way = normalize(at(s + 0.004, k, strand, skip) - at(s - 0.004, k, strand, skip));
  float blur = effect.z * (1.0 - smoothstep(-0.45, 0.25, depth));
  float wide = 0.022 * (1.0 + 1.3 * blur);
  p += vec2(-way.y, way.x) * corner.y * wide * mine(vec3(2.3, 0.95, 0.55), k);
  // A gleam wanders along each strand at its own pace.
  float along = fract(s * 0.42 - clock * (0.050 + 0.011 * k) + k * 0.37 + strand * 0.21) - 0.5;
  float gleam = exp(-along * along * 260.0) * effect.x;
  float ripple = 0.86 + 0.30 * mine(sound, k) + 0.30 * effect.w * sin(s * 17.0 - clock * 1.1 + k * 2.0) * sin(s * 6.0 + clock * 0.5);
  v = vec4(corner.y * wide, (0.30 + 0.70 * smoothstep(-0.7, 0.5, depth)) * ripple, blur, wide);
  shine = vec2(0.09 * s + 0.07 * air.x + air.y * 0.11 * sin(s * 3.4 - clock * 0.8 + k * 1.3) + effect.w * 0.13 * sin(s * 7.0 + clock * 0.6 + k * 1.7), gleam);
  gl_Position = place(p);
}"""

    const val THREAD = """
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
}
