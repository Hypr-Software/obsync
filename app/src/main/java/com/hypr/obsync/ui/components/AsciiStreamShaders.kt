package com.hypr.obsync.ui.components

import kotlin.math.PI
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import android.graphics.Color as AndroidColor

enum class AsciiStreamMode {
    UNCLONED,
    IDLE,
    ACTIVE_PULL,
    ACTIVE_PUSH,
    STOP,
}

data class AsciiStreamConfig(
    val mode: AsciiStreamMode = AsciiStreamMode.UNCLONED,
    val colorA: Int = AndroidColor.parseColor("#71717A"),
    val colorB: Int = AndroidColor.parseColor("#FFFFFF"),
    val backgroundColor: Int = AndroidColor.parseColor("#0A0A0A"),
    val characters: String = "ABCEGKRSXZ0235689",
    val text: String = "Obsync",
    val scramble: Float = 0.2f,
    val shuffle: Float = 0.4f,
    val size: Float = 15f,
    val spacing: Float = 1.2f,
    val angle: Float = 0f,
    val originX: Float = -0.65f,
    val originY: Float = 0f,
    val spread: Float = 1.75f,
    val curve: Float = 1.1f,
    val skew: Float = 0.12f,
    val streams: Int = 5,
    val rows: Int = 5,
    val lines: Float = 0.5f,
    val speed: Float = 1f,
    val variance: Float = 0.5f,
    val glyphs: Float = 0.6f,
    val pulse: Float = 1f,
    val pulseSpeed: Float = 0f,
    val sheen: Float = 1f,
    val beam: Float = 1.6f,
    val flare: Float = 0.6f,
    val glow: Float = 1f,
    val grain: Float = 0.2f,
    val intensity: Float = 1f,
    val fade: Float = 0f,
    val burstEvery: Float = 6f,
    val ignite: Float = 1f,
    val burst: Float = 1f,
    val seed: Int = 0,
    val intro: Boolean = true,
) {
    companion object {
        fun forMode(mode: AsciiStreamMode): AsciiStreamConfig = when (mode) {
            AsciiStreamMode.UNCLONED -> AsciiStreamConfig(
                mode = mode,
                colorA = AndroidColor.parseColor("#71717A"),
                colorB = AndroidColor.parseColor("#FFFFFF"),
                beam = 0.00f,
                sheen = 0.00f,
                intensity = 0.20f,
                speed = 1.0f,
                pulseSpeed = 0.0f,
                grain = 0.20f,
                burstEvery = 6.0f,
            )

            AsciiStreamMode.IDLE -> AsciiStreamConfig(
                mode = mode,
                colorA = AndroidColor.parseColor("#71717A"),
                colorB = AndroidColor.parseColor("#FFFFFF"),
                beam = 1.60f,
                sheen = 1.00f,
                intensity = 1.00f,
                speed = 1.0f,
                pulseSpeed = 0.0f,
                grain = 0.20f,
                burstEvery = 6.0f,
            )

            AsciiStreamMode.ACTIVE_PULL -> AsciiStreamConfig(
                mode = mode,
                colorA = AndroidColor.parseColor("#5227FF"),
                colorB = AndroidColor.parseColor("#B6C4FF"),
                speed = 12.0f,
                beam = 1.25f,
                sheen = 2.00f,
                pulseSpeed = 3.0f,
                burstEvery = 3.0f,
                intensity = 2.00f,
                grain = 0.20f,
            )

            AsciiStreamMode.ACTIVE_PUSH -> AsciiStreamConfig(
                mode = mode,
                colorA = AndroidColor.parseColor("#5227FF"),
                colorB = AndroidColor.parseColor("#B6C4FF"),
                speed = -10.0f,
                beam = 1.25f,
                sheen = 2.00f,
                pulseSpeed = 3.0f,
                burstEvery = 3.0f,
                intensity = 2.00f,
                grain = 0.20f,
            )

            AsciiStreamMode.STOP -> AsciiStreamConfig(
                mode = mode,
                colorA = AndroidColor.parseColor("#2A0402"),
                colorB = AndroidColor.parseColor("#8D706F"),
                speed = 0.0f,
                grain = 0.80f,
                intensity = 0.25f,
                beam = 1.60f,
                sheen = 1.00f,
                pulseSpeed = 0.0f,
                burstEvery = 0.0f,
            )
        }
    }
}

internal object AsciiStreamMath {
    const val MAX_LINES = 24
    const val MAX_BANDS = 8
    const val COLUMNS = 8
    const val CELL_WIDTH = 108
    const val CELL_HEIGHT = 180
    const val BURSTS = 4
    const val INTRO_SECONDS = 2.6f
    const val TAU = (PI * 2.0).toFloat()
    const val RAD = (PI / 180.0).toFloat()
    val GLINT_FROM = ln(0.16f)
    val GLINT_SPAN = ln(1.7f) - GLINT_FROM

    data class Glint(val at: Float, val span: Float, val amp: Float, val pace: Float)

    data class Strand(
        val side: Float,
        val at: Float,
        val level: Float,
        val thick: Float,
        val tone: Float,
        val hot: Float,
        val drift: Float,
        val out: Float,
        val outLevel: Float,
        val outTone: Float,
        val inn: Float,
        val innLevel: Float,
        val band: Pair<Float, Float>?,
        val glints: List<Glint>,
    )

    private fun strand(
        side: Float,
        at: Float,
        level: Float,
        thick: Float,
        tone: Float,
        hot: Float,
        glints: List<Glint> = emptyList(),
        band: Pair<Float, Float>? = null,
        out: Float = 0f,
        outLevel: Float = 0f,
        inn: Float = 0f,
        innLevel: Float = 0f,
    ) = Strand(side, at, level, thick, tone, hot, 0.12f, out, outLevel, tone, inn, innLevel, band, glints)

    val MAINS: List<Strand> = listOf(
        strand(1f, 0.56f, 1f, 1.05f, 0.05f, 0.1f, listOf(Glint(0.97f, 0.3f, 1.6f, 1f)), 0.6f to 0.78f, 0.3f, 0.36f, 0.16f, 0.5f),
        strand(-1f, 0.7f, 1f, 1.05f, 0.3f, 1f, listOf(Glint(0.93f, 0.26f, 1.25f, 0.9f)), 0.57f to 0.81f, 0.2f, 0.3f, 0.24f, 0.36f),
        strand(-1f, 0.3f, 0.8f, 1.4f, 0f, 0.05f, listOf(Glint(0.4f, 0.32f, 1f, 0.6f)), 0.33f to 0.46f, 0.16f, 0.5f, 0.08f, 0.3f),
        strand(1f, 0.83f, 0.8f, 1f, 0.45f, 1f, listOf(Glint(0.6f, 0.24f, 1.2f, 1.15f)), 0.79f to 0.94f, 0.1f, 0.24f, 0.12f, 0.24f),
        strand(1f, 0.27f, 0.7f, 1.4f, 0f, 0.05f, listOf(Glint(0.55f, 0.34f, 0.9f, 0.65f)), 0.3f to 0.41f, 0.14f, 0.4f, 0.1f, 0.44f),
        strand(-1f, 0.97f, 0.75f, 1f, 0.5f, 1f, listOf(Glint(0.66f, 0.24f, 1.15f, 1.1f)), 0.9f to 1.06f, 0.1f, 0.2f, 0.12f, 0.2f),
        strand(1f, 1.24f, 0.6f, 1f, 0.35f, 0.8f, listOf(Glint(0.45f, 0.24f, 0.9f, 1.25f)), 1.16f to 1.32f, 0.08f, 0.18f, 0.08f, 0.18f),
        strand(-1f, 1.3f, 0.55f, 1f, 0.4f, 0.9f, listOf(Glint(0.5f, 0.24f, 0.85f, 1.2f)), 1.22f to 1.38f, 0.08f, 0.18f, 0.08f, 0.18f),
    )

    val ACCENTS: List<Strand> = listOf(
        strand(1f, 1f, 0.7f, 0.85f, 0.05f, 0.1f, listOf(Glint(0.72f, 0.26f, 0.95f, 1.3f))),
        strand(-1f, 0.15f, 0.5f, 0.9f, 0.75f, 1f, listOf(Glint(0.9f, 0.5f, 0.5f, 0.7f)), null, 0.05f, 0.16f),
        strand(1f, 0.15f, 0.3f, 0.8f, 0.4f, 0.6f, listOf(Glint(1.05f, 0.5f, 0.3f, 0.6f))),
        strand(-1f, 1.12f, 0.22f, 0.8f, 0.4f, 0.5f, emptyList(), null, 0.12f, 0.12f),
        strand(1f, 0.68f, 0.2f, 0.75f, 0.35f, 0.5f),
        strand(-1f, 0.5f, 0.18f, 0.75f, 0.3f, 0.5f, emptyList(), null, 0f, 0f, 0.1f, 0.1f),
        strand(1f, 0.44f, 0.16f, 0.75f, 0.2f, 0.4f),
        strand(-1f, 1.23f, 0.18f, 0.75f, 0.4f, 0.5f, emptyList(), null, 0.1f, 0.1f),
        strand(1f, 0.94f, 0.15f, 0.7f, 0.4f, 0.5f),
        strand(-1f, 0.86f, 0.17f, 0.7f, 0.45f, 0.5f),
        strand(-1f, 1.42f, 0.16f, 0.75f, 0.4f, 0.5f, emptyList(), null, 0.12f, 0.1f),
        strand(1f, 1.12f, 0.13f, 0.7f, 0.3f, 0.4f),
        strand(-1f, 0.21f, 0.16f, 0.75f, 0.2f, 0.4f),
        strand(-1f, 1.6f, 0.12f, 0.7f, 0.4f, 0.5f),
        strand(1f, 1.36f, 0.1f, 0.7f, 0.35f, 0.4f),
        strand(1f, 0.38f, 0.14f, 0.75f, 0.15f, 0.3f),
    )

    fun arrange(streams: Int, lines: Float, seed: Int): List<Strand> {
        val accentCount = min(ACCENTS.size, (lines * ACCENTS.size).toInt().coerceAtLeast(0))
        val picked = MAINS.take(streams.coerceIn(0, MAINS.size)) + ACCENTS.take(accentCount)
        if (seed == 0) return picked.take(MAX_LINES)
        var state = (seed * 7919 + 4421).toUInt()
        fun nextRand(): Float {
            state = state + 0x6d2b79f5u
            var t = state
            t = (t xor (t shr 15)) * (t or 1u)
            t = t xor (t + (t xor (t shr 7)) * (t or 61u))
            return ((t xor (t shr 14)).toDouble() / 4294967296.0).toFloat()
        }
        return picked.take(MAX_LINES).map { item ->
            val shift = (nextRand() - 0.5f) * 0.09f
            item.copy(
                at = max(0.12f, item.at + shift),
                level = item.level * (0.8f + 0.4f * nextRand()),
                tone = (item.tone + (nextRand() - 0.5f) * 0.4f).coerceIn(0f, 1f),
                band = item.band?.let { (it.first + shift) to (it.second + shift) },
                glints = item.glints.map { g -> g.copy(at = 0.2f + 0.9f * nextRand(), pace = g.pace * (0.8f + 0.4f * nextRand())) },
            )
        }
    }

    fun smooth(from: Float, to: Float, value: Float): Float {
        val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun toLinear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    fun toLab(rgb: FloatArray): FloatArray {
        val out = FloatArray(3)
        toLab(rgb, out)
        return out
    }

    fun toLab(rgb: FloatArray, out: FloatArray) {
        val l = cbrt(0.4122214708 * rgb[0] + 0.5363325363 * rgb[1] + 0.0514459929 * rgb[2]).toFloat()
        val m = cbrt(0.2119034982 * rgb[0] + 0.6806995451 * rgb[1] + 0.1073969566 * rgb[2]).toFloat()
        val s = cbrt(0.0883024619 * rgb[0] + 0.2817188376 * rgb[1] + 0.6299787005 * rgb[2]).toFloat()
        out[0] = 0.2104542553f * l + 0.793617785f * m - 0.0040720468f * s
        out[1] = 1.9779984951f * l - 2.428592205f * m + 0.4505937099f * s
        out[2] = 0.0259040371f * l + 0.7827717662f * m - 0.808675766f * s
    }

    fun fromLab(lab: FloatArray): FloatArray {
        val l = (lab[0] + 0.3963377774f * lab[1] + 0.2158037573f * lab[2]).pow(3f)
        val m = (lab[0] - 0.1055613458f * lab[1] - 0.0638541728f * lab[2]).pow(3f)
        val s = (lab[0] - 0.0894841775f * lab[1] - 1.291485548f * lab[2]).pow(3f)
        return floatArrayOf(
            max(0f, 4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s),
            max(0f, -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s),
            max(0f, -0.0041960863f * l - 0.7034186147f * m + 1.707614701f * s),
        )
    }

    fun shade(lightness: Float, chroma: Float, hue: Float): FloatArray = fromLab(floatArrayOf(lightness, chroma * cos(hue), chroma * sin(hue)))

    fun shadeInto(lightness: Float, chroma: Float, hue: Float, out: FloatArray) {
        val b = chroma * cos(hue)
        val c = chroma * sin(hue)
        val l = (lightness + 0.3963377774f * b + 0.2158037573f * c).pow(3f)
        val m = (lightness - 0.1055613458f * b - 0.0638541728f * c).pow(3f)
        val s = (lightness - 0.0894841775f * b - 1.291485548f * c).pow(3f)
        out[0] = max(0f, 4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s)
        out[1] = max(0f, -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s)
        out[2] = max(0f, -0.0041960863f * l - 0.7034186147f * m + 1.707614701f * s)
    }

    fun colorIntToLinearRgb(color: Int): FloatArray {
        val out = FloatArray(3)
        colorIntToLinearRgb(color, out)
        return out
    }

    fun colorIntToLinearRgb(color: Int, out: FloatArray) {
        out[0] = toLinear(AndroidColor.red(color) / 255f)
        out[1] = toLinear(AndroidColor.green(color) / 255f)
        out[2] = toLinear(AndroidColor.blue(color) / 255f)
    }

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

internal object AsciiStreamShaders {
    const val PASS_VERTEX = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;

void main() {
  vUv = aPos * 0.5 + 0.5;
  gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val STREAM_FRAGMENT = """#version 300 es
precision highp float;
precision highp int;

uniform vec2 uResolution;
uniform vec2 uOrigin;
uniform vec2 uAxis;
uniform float uLength;
uniform float uBack;
uniform float uPixel;
uniform float uUnit;
uniform float uThick;
uniform float uFunnel;
uniform vec2 uKappa;
uniform vec2 uWide;
uniform int uLineCount;
uniform vec4 uLineA[${AsciiStreamMath.MAX_LINES}];
uniform vec4 uLineB[${AsciiStreamMath.MAX_LINES}];
uniform vec4 uLineC[${AsciiStreamMath.MAX_LINES}];
uniform vec4 uGlintA[${AsciiStreamMath.MAX_LINES}];
uniform vec4 uGlintB[${AsciiStreamMath.MAX_LINES}];
uniform int uBandCount;
uniform vec4 uBandA[${AsciiStreamMath.MAX_BANDS}];
uniform vec4 uBandB[${AsciiStreamMath.MAX_BANDS}];
uniform float uRow;
uniform float uAspect;
uniform sampler2D uAtlas;
uniform vec4 uGrid;
uniform sampler2D uText;
uniform float uTextLength;
uniform float uScramble;
uniform float uShuffle;
uniform float uTime;
uniform float uFlow;
uniform float uVariance;
uniform float uGlyphs;
uniform float uPulse;
uniform float uSheen;
uniform float uBeam;
uniform float uFlare;
uniform float uFade;
uniform float uSeed;
uniform float uIntro;
uniform float uWhite;
uniform float uFlip;
uniform vec3 uLabA;
uniform vec3 uLabB;
uniform vec3 uHot;
uniform vec3 uAzure;
uniform vec3 uWarm;
uniform vec3 uCream;
uniform vec3 uBursts[${AsciiStreamMath.BURSTS}];

out vec4 fragColor;

uint pcg(uint v) {
  uint state = v * 747796405u + 2891336453u;
  uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
  return (word >> 22u) ^ word;
}

float rnd(float a, float b) {
  uint h = pcg(pcg(uint(int(a))) + uint(int(b)) * 2654435761u + uint(int(uSeed)));
  return float(h >> 8) * (1.0 / 16777216.0);
}

vec3 fromLab(vec3 c) {
  float l = c.x + 0.3963377774 * c.y + 0.2158037573 * c.z;
  float m = c.x - 0.1055613458 * c.y - 0.0638541728 * c.z;
  float s = c.x - 0.0894841775 * c.y - 1.2914855480 * c.z;
  l = l * l * l;
  m = m * m * m;
  s = s * s * s;
  return max(
    vec3(
      4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
      -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
      -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    ),
    0.0
  );
}

vec3 ramp(float t) {
  return fromLab(mix(uLabA, uLabB, clamp(t, 0.0, 1.0)));
}

float letter(float along, float up, float read, float rid, float pitch, out float tone) {
  tone = 0.0;
  float k = floor(along);
  float fx = along - k;
  if (read < 0.0) {
    fx = 1.0 - fx;
    k = -k - 1.0;
    up = 1.0 - up;
  }
  vec2 cell = vec2((fx - 0.5) * uAspect / 0.69 + 0.5, (up - 0.5) / 1.15 + 0.5);
  if (cell.x <= 0.0 || cell.x >= 1.0 || cell.y <= 0.0 || cell.y >= 1.0) return 0.0;
  float n = rnd(rid + 31.0, k);
  float tick = floor(uTime * uShuffle + n * 9.0);
  float index = floor(rnd(rid + 61.0, k + tick * 131.0) * uGrid.z);
  if (uTextLength > 0.5 && rnd(rid + 53.0, k + tick * 17.0) >= uScramble) {
    float at = mod(k + floor(rnd(rid, 12.0) * 64.0), uTextLength + 3.0);
    if (at >= uTextLength) return 0.0;
    index = floor(texelFetch(uText, ivec2(int(at), 0), 0).r * 255.0 + 0.5);
    if (index > 254.5) return 0.0;
  }
  tone = n * n;
  vec2 slot = vec2(mod(index, uGrid.x), floor(index / uGrid.x));
  vec2 uv = vec2((slot.x + cell.x) / uGrid.x, (slot.y + 1.0 - cell.y) / uGrid.y);
  float lod = max(log2(uGrid.w / (1.15 * pitch)) - 0.65, 0.0);
  return 1.05 * textureLod(uAtlas, uv, lod).r + 0.35 * textureLod(uAtlas, uv, lod + 1.4).r;
}

float glint(vec4 a, vec4 b, float lt, float wide, float way) {
  float sum = uPulse * (a.z * exp(-pow((lt - a.x) / (a.y * wide), 2.0)) + b.z * exp(-pow((lt - b.x) / (b.y * wide), 2.0)));
  if (b.w * way > 0.0) sum += abs(b.w) * exp(-pow((lt - a.w) / (0.26 * wide), 2.0));
  return sum;
}

void main() {
  vec2 p = gl_FragCoord.xy - uOrigin;
  vec2 q = vec2(dot(p, uAxis), dot(p, vec2(-uAxis.y, uAxis.x)));
  float Ts = q.x / uLength;
  float T = uFunnel > 0.5 ? abs(Ts) : Ts;
  float inbound = uFunnel > 0.5 && Ts < 0.0 ? 1.0 : 0.0;
  float way = inbound > 0.5 ? -1.0 : 1.0;
  float d0 = abs(q.y);
  float sideways = q.y >= 0.0 ? 1.0 : -1.0;
  float boost = 0.0;
  for (int i = 0; i < ${AsciiStreamMath.BURSTS}; i++) {
    float gap = Ts - uBursts[i].x;
    boost += uBursts[i].y * (gap > 0.0 ? exp(-pow(gap / 0.035, 2.0)) : exp(gap / uBursts[i].z));
  }
  vec3 light = vec3(0.0);
  float ink = 0.0;
  if (T > 0.012) {
    float kappa = sideways > 0.0 ? uKappa.x : uKappa.y;
    float Y = d0 / uLength;
    float z = Y;
    if (kappa > 1e-4) {
      float A = Y / (2.0 * kappa);
      float D = sqrt(A * A + 1.0 / (27.0 * kappa * kappa * kappa));
      float c1 = pow(A + D, 1.0 / 3.0);
      float c2 = pow(max(D - A, 0.0), 1.0 / 3.0);
      z = 2.0 * A / (c1 * c1 + c1 * c2 + c2 * c2);
    }
    float w = z / T;
    float m = 1.0 + 3.0 * kappa * z * z;
    float slope = w * m;
    float c = inversesqrt(1.0 + slope * slope);
    float J = uLength * T * m * c;
    float lt = log(T);
    float emerge = smoothstep(0.03, 0.26, T);
    float inside = 1.0 - smoothstep(0.75, 1.5, w / (sideways > 0.0 ? uWide.x : uWide.y));
    light += ramp(0.45 + 0.3 * T) * (uSheen * 0.05 * T * T * inside * (0.7 + 0.3 * sin(w / (sideways > 0.0 ? uWide.x : uWide.y) * 9.0 + 1.3)));
    for (int i = 0; i < ${AsciiStreamMath.MAX_LINES}; i++) {
      if (i >= uLineCount) break;
      vec4 A = uLineA[i];
      if (A.x * sideways <= 0.0) continue;
      vec4 B = uLineB[i];
      float dw = w - abs(A.x);
      float d = dw * J;
      if (abs(d) > 46.0 * uPixel && (dw > B.x || -dw > B.z)) continue;
      vec4 C = uLineC[i];
      float g = glint(uGlintA[i], uGlintB[i], lt, 1.0, way);
      float far = smoothstep(0.1, 0.75, T);
      float tone = A.w * far + C.x * T;
      float rise = smoothstep(0.03, 0.26 + 0.3 * (1.0 - A.y), T);
      float sig = uPixel * max(0.62, A.z * uThick * (0.45 + 0.6 * T) * (1.0 + 0.45 * min(g, 1.7)));
      float core = exp(-d * d / (sig * sig));
      float halo = exp(-d * d / (sig * sig * 36.0));
      float flick = 0.74 + 0.26 * sin(lt * 5.0 + C.z - uTime * 0.45);
      float amp = A.y * rise * ((0.2 + 0.8 * T) * flick + 1.7 * g);
      vec3 col = ramp(tone);
      vec3 lit = ramp(mix(tone, C.w, clamp(g, 0.0, 1.0) * far));
      light += mix(lit, vec3(1.0), uWhite * clamp(g * 0.55 - 0.25, 0.0, 0.6) * core * core) * (amp * (1.15 * core + 0.16 * halo));
      float bloomy = uUnit * 26.0 * (0.35 + 0.65 * T) * A.z;
      light += lit * (A.y * rise * g * (0.34 * exp(-d * d / (bloomy * bloomy)) + 0.3 * exp(-abs(d) / (0.55 * bloomy))));
      ink += A.y * rise * core * (0.4 + g);
      float sheet = emerge * (0.3 + 0.7 * T) * (0.55 + 0.9 * g) * uSheen;
      if (dw > 0.0 && dw < B.x) {
        float s = 1.0 - dw / B.x;
        light += ramp(C.y * far + C.x * T) * (B.y * s * s * (0.6 + 0.4 * s) * sheet);
      }
      if (dw < 0.0 && -dw < B.z) {
        float s = 1.0 + dw / B.z;
        light += col * (B.w * s * s * (0.6 + 0.4 * s) * sheet);
      }
    }
    for (int b = 0; b < ${AsciiStreamMath.MAX_BANDS}; b++) {
      if (b >= uBandCount) break;
      vec4 Ba = uBandA[b];
      if (Ba.x * sideways <= 0.0) continue;
      float w0 = abs(Ba.x);
      if (w < w0 || w >= Ba.y) continue;
      float dW = (Ba.y - w0) / Ba.z;
      float pitch = dW * J;
      float show = smoothstep(3.6 * uPixel, 7.5 * uPixel, pitch) * emerge * smoothstep(2.5 * uRow, 3.4 * uRow, d0);
      if (show <= 0.0) break;
      float rf = (w - w0) / dW;
      float r = min(floor(rf), Ba.z - 1.0);
      float fy = rf - r;
      float wc = w0 + (r + 0.5) * dW;
      float Tf = max(T + (w - wc) * J * slope * c / uLength, 1e-3);
      float mm = 3.0 * kappa * wc * wc;
      float sigma = ((1.0 + wc * wc) * log(Tf) - 0.5 * log(1.0 + mm * Tf * Tf) + 0.5 * wc * wc * mm * Tf * Tf) / (uAspect * dW);
      float rid = Ba.w + r;
      float pace = max(1.0 + uVariance * (rnd(rid, 11.0) * 2.0 - 1.0), 0.2);
      float along = sigma + (inbound > 0.5 ? 1.0 : -1.0) * uFlow * pace + floor(rnd(rid, 12.0) * 173.0);
      float tone;
      float cover = letter(along, sideways > 0.0 ? fy : 1.0 - fy, uFlip * (inbound > 0.5 ? -1.0 : 1.0), rid, pitch, tone);
      if (cover > 0.0) {
        vec4 Bb = uBandB[b];
        int li = int(Bb.w + 0.5);
        float g = glint(uGlintA[li], uGlintB[li], lt, 1.5, way);
        float lit = Bb.x * show * (0.3 + 0.7 * tone) * (0.16 + 0.3 * T + 0.8 * min(g, 1.2)) * (1.0 - smoothstep(Bb.y, Bb.y + 0.4, T));
        vec3 col = mix(ramp(0.05 + (0.5 + 0.4 * min(g, 1.0)) * smoothstep(0.1, 0.75, T) * Bb.z), vec3(1.0), uWhite * 0.16 * tone * tone * min(1.0, g));
        light += col * (uGlyphs * cover * lit);
        ink += uGlyphs * cover * lit * 1.3;
      }
      break;
    }
  }
  float source = uFunnel > 0.5 ? exp(-pow(T / 0.24, 2.0)) : 1.0 - smoothstep(-0.02, 0.34, Ts);
  float flare = uFlare * pow(smoothstep(0.42, 0.92, Ts), 1.15);
  float thin = uPixel * max(0.8, 1.2 * uUnit / uPixel);
  float wide = thin + uUnit * (5.0 * source * source + 9.0 * flare + 3.2 * boost);
  float core = exp(-pow(d0 / wide, 2.0));
  float heat = clamp(0.5 * source + 2.0 * flare + boost, 0.0, 1.0);
  light += mix(uHot, vec3(1.0), heat * uWhite) * (uBeam * core * (1.4 + 2.2 * source + 2.6 * flare + 3.0 * boost));
  ink += uBeam * exp(-pow(d0 / thin, 2.0)) * 0.7;
  vec3 cool = ramp(0.0);
  float tight = exp(-d0 / (uUnit * 5.0));
  light += cool * (uBeam * tight * (0.12 + 0.6 * boost));
  float aura = source * exp(-pow(d0 / (uUnit * 50.0), 2.0));
  light += mix(cool, uAzure, smoothstep(0.3, 0.95, aura)) * (uBeam * aura * 1.05);
  light += cool * (uBeam * exp(-d0 / (uUnit * 95.0)) * 0.2 * source);
  float fi = (flare + 0.6 * boost) * exp(-pow(d0 / (uUnit * (24.0 + 38.0 * min(flare, 1.4))), 3.0));
  vec3 rim = mix(uWarm, ramp(1.0), sideways < 0.0 ? 0.55 : 0.0);
  vec3 fc = mix(mix(ramp(1.0), rim, 0.35), rim, smoothstep(0.04, 0.4, fi));
  fc = mix(fc, uCream, smoothstep(0.58, 0.96, fi));
  light += fc * (uBeam * fi * (0.85 + 0.3 * fi));
  float off = d0 / uRow - 0.3;
  if (off > 0.0 && off < 3.0) {
    float r = floor(off);
    float near = uFunnel > 0.5 ? source : (1.0 - smoothstep(0.06, 0.36, Ts)) * smoothstep(uBack - 0.01, uBack + 0.09, Ts);
    float env = max(max(near, smoothstep(0.42, 0.75, Ts) * min(uFlare, 1.5)), 0.035 + boost);
    float rid = 900.0 + r + (sideways > 0.0 ? 0.0 : 7.0);
    float pace = max(1.0 + uVariance * (rnd(rid, 11.0) * 2.0 - 1.0), 0.2);
    float along = q.x / (uAspect * uRow) - uFlow * pace + floor(rnd(rid, 12.0) * 173.0);
    float tone;
    float cover = letter(along, sideways > 0.0 ? off - r : 1.0 - (off - r), uFlip, rid, uRow, tone);
    if (cover > 0.0) {
      float lit = env * (r < 0.5 ? 0.8 : (r < 1.5 ? 0.55 : 0.34 * clamp(fi * 3.0, 0.0, 1.0))) * (0.3 + 0.7 * tone);
      vec3 col = mix(mix(mix(uAzure, uHot, 0.45), mix(fc, vec3(1.0), 0.35 * uWhite), clamp(fi * 2.2, 0.0, 1.0)), vec3(1.0), uWhite * 0.2 * tone * tone);
      light += col * (uGlyphs * uBeam * cover * lit);
      ink += uGlyphs * uBeam * cover * lit * 1.3;
    }
  }
  if (uIntro < 1.0) {
    float eased = 1.0 - pow(1.0 - uIntro, 3.0);
    float shown = smoothstep(0.0, 0.5, eased * 1.55 - (Ts - uBack) / (1.0 - uBack)) * smoothstep(0.0, 0.25, uIntro);
    light *= shown;
    ink *= shown;
  }
  vec2 edge = min(gl_FragCoord.xy, uResolution - gl_FragCoord.xy) / (0.5 * min(uResolution.x, uResolution.y));
  float keep = mix(1.0, smoothstep(0.0, 0.6, edge.x) * smoothstep(0.0, 0.6, edge.y), uFade);
  fragColor = vec4(light * keep, ink * keep);
}
"""

    const val DOWN_FRAGMENT = """#version 300 es
precision highp float;

uniform sampler2D uSource;
uniform vec2 uTexel;
uniform float uFirst;
uniform float uThreshold;

in vec2 vUv;
out vec4 fragColor;

void main() {
  vec4 a = texture(uSource, vUv + uTexel * vec2(-1.0, -1.0));
  vec4 b = texture(uSource, vUv + uTexel * vec2(1.0, -1.0));
  vec4 c = texture(uSource, vUv + uTexel * vec2(-1.0, 1.0));
  vec4 d = texture(uSource, vUv + uTexel * vec2(1.0, 1.0));
  vec4 color = (a + b + c + d) * 0.125 + texture(uSource, vUv) * 0.5;
  if (uFirst > 0.5) {
    float peak = max(color.r, max(color.g, color.b));
    float knee = uThreshold * 0.6 + 1e-4;
    float soft = clamp(peak - uThreshold + knee, 0.0, 2.0 * knee);
    color.rgb *= max(soft * soft / (4.0 * knee), peak - uThreshold) / max(peak, 1e-4);
  }
  fragColor = color;
}
"""

    const val UP_FRAGMENT = """#version 300 es
precision highp float;

uniform sampler2D uSource;
uniform sampler2D uBase;
uniform vec2 uTexel;
uniform float uKeep;

in vec2 vUv;
out vec4 fragColor;

void main() {
  vec4 sum = texture(uSource, vUv) * 4.0;
  sum += texture(uSource, vUv + uTexel * vec2(-1.0, 0.0)) * 2.0;
  sum += texture(uSource, vUv + uTexel * vec2(1.0, 0.0)) * 2.0;
  sum += texture(uSource, vUv + uTexel * vec2(0.0, -1.0)) * 2.0;
  sum += texture(uSource, vUv + uTexel * vec2(0.0, 1.0)) * 2.0;
  sum += texture(uSource, vUv + uTexel * vec2(-1.0, -1.0));
  sum += texture(uSource, vUv + uTexel * vec2(1.0, -1.0));
  sum += texture(uSource, vUv + uTexel * vec2(-1.0, 1.0));
  sum += texture(uSource, vUv + uTexel * vec2(1.0, 1.0));
  fragColor = texture(uBase, vUv) + sum * (uKeep / 16.0);
}
"""

    const val COMPOSITE_FRAGMENT = """#version 300 es
precision highp float;

uniform sampler2D uScene;
uniform sampler2D uBloom;
uniform vec3 uBackdrop;
uniform float uGlow;
uniform float uExposure;
uniform float uInk;
uniform float uGrain;
uniform float uFilm;
uniform float uSeed;
uniform vec4 uBlurRect;
uniform vec2 uSurfaceSize;
uniform float uBlurRadius;

in vec2 vUv;
out vec4 fragColor;

float hash(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}

vec3 encode(vec3 c) {
  c = clamp(c, 0.0, 1.0);
  return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
}

vec3 shadeLight(vec3 light, float sceneAlpha, out float body) {
  float peak = max(light.r, max(light.g, light.b));
  vec3 color;
  if (uInk < 0.5) {
    float knee = 0.72;
    float mapped = peak <= knee ? peak : knee + (1.0 - knee) * (1.0 - exp(-(peak - knee) / (1.0 - knee)));
    vec3 seen = peak > 1e-5 ? light * (mapped / peak) : vec3(0.0);
    seen = mix(seen, vec3(mapped), smoothstep(1.0, 3.4, peak) * 0.94);
    color = uBackdrop + (1.0 - uBackdrop) * seen;
    body = mapped;
  } else {
    vec3 hue = peak > 1e-5 ? light / peak : vec3(1.0);
    float wash = 1.0 - exp(-peak * 1.7);
    float mark = clamp(sceneAlpha * uExposure * 1.4, 0.0, 1.0);
    vec3 paper = uBackdrop * mix(vec3(1.0), pow(hue, vec3(1.15)), 0.78 * wash);
    float vivid = 1.0 - min(hue.r, min(hue.g, hue.b));
    vec3 pigment = uBackdrop * pow(hue, vec3(1.9)) * (mix(0.52, 0.3, mark) * mix(0.42, 1.0, vivid));
    color = mix(paper, pigment, mark * mark * (3.0 - 2.0 * mark));
    body = max(wash, mark);
  }
  return encode(color);
}

vec3 litAt(vec2 uv) {
  vec4 scene = texture(uScene, uv);
  vec3 light = max(scene.rgb + texture(uBloom, uv).rgb * uGlow, 0.0) * uExposure;
  float body;
  return shadeLight(light, scene.a, body);
}

void main() {
  vec4 scene = texture(uScene, vUv);
  vec3 light = max(scene.rgb + texture(uBloom, vUv).rgb * uGlow, 0.0) * uExposure;
  float body;
  vec3 shown = shadeLight(light, scene.a, body);
  if (uBlurRadius > 0.0) {
    vec2 halfSize = uBlurRect.zw * 0.5;
    vec2 center = uBlurRect.xy + halfSize;
    float radius = min(halfSize.x, halfSize.y);
    vec2 box = max(halfSize - vec2(radius), vec2(0.0));
    vec2 q = abs(gl_FragCoord.xy - center) - box;
    float sd = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
    float mask = 1.0 - smoothstep(-1.0, 1.0, sd);
    if (mask > 0.0) {
      vec2 stepUv = vec2(uBlurRadius / uSurfaceSize.x, uBlurRadius / uSurfaceSize.y);
      vec3 acc = litAt(vUv) * 0.16;
      acc += (
        litAt(vUv + stepUv * vec2(0.6, 0.0)) +
        litAt(vUv + stepUv * vec2(-0.6, 0.0)) +
        litAt(vUv + stepUv * vec2(0.0, 0.6)) +
        litAt(vUv + stepUv * vec2(0.0, -0.6))
      ) * 0.105;
      acc += (
        litAt(vUv + stepUv * vec2(0.85, 0.85)) +
        litAt(vUv + stepUv * vec2(-0.85, 0.85)) +
        litAt(vUv + stepUv * vec2(0.85, -0.85)) +
        litAt(vUv + stepUv * vec2(-0.85, -0.85))
      ) * 0.06;
      acc += (
        litAt(vUv + stepUv * vec2(1.15, 0.0)) +
        litAt(vUv + stepUv * vec2(-1.15, 0.0)) +
        litAt(vUv + stepUv * vec2(0.0, 1.15)) +
        litAt(vUv + stepUv * vec2(0.0, -1.15))
      ) * 0.045;
      shown = mix(shown, acc, mask);
    }
  }
  if (uGrain > 0.0) {
    float speck = hash(gl_FragCoord.xy + uFilm * vec2(17.0, 59.0)) + hash(gl_FragCoord.xy * 1.31 + uFilm * 7.0) - 1.0;
    shown += speck * uGrain * 0.2 * (0.25 + body) * smoothstep(0.0, 0.06, body);
  }
  fragColor = vec4(shown + (hash(gl_FragCoord.xy + uSeed * 311.0) - 0.5) / 255.0, 1.0);
}
"""
}
