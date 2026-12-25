package com.mich.facelessnative.engine

import java.util.Locale
import kotlin.math.*

/*
 * Layer effects, scene camera and text reveals (v1.7). Pure Kotlin with no Android types.
 * Every function here is deterministic in its inputs, so preview and MP4 export match frame for frame.
 *
 * Effect and camera times are in seconds from the scene start. Anchors (see Anchors.kt) can be used
 * in place of numbers, which is how narration sync works: "start": "word:launch".
 */

/** Effect kinds a layer can carry in its "effects" list. */
enum class FxKind {
    SHAKE, WIGGLE, SPIN, PULSE, FLICKER, BLUR, TYPEWRITER, COUNT_UP;

    companion object {
        /** Accepts "countUp", "count_up", "COUNT-UP" and so on. */
        fun parse(raw: String?): FxKind? {
            val key = (raw ?: return null).filter { it.isLetter() }
            return values().firstOrNull { it.name.filter { c -> c.isLetter() }.equals(key, ignoreCase = true) }
        }
    }
}

private fun Map<*, *>.num(key: String): Double? = (this[key] as? Number)?.toDouble() ?: (this[key] as? String)?.toDoubleOrNull()
private fun Map<*, *>.text(key: String): String? = this[key] as? String

/**
 * One effect on one layer. Numbers in the JSON mean seconds; the defaults below are tuned to look good
 * without extra tuning.
 *   amount   size of the effect (shake: fraction of the unit, wiggle/spin: degrees, pulse: scale fraction, flicker: 0..1, blur: fraction of the unit)
 *   freq     cycles per second (shake, wiggle, pulse) or samples per second (flicker)
 *   ease     easing curve over the effect window (typewriter, count-up, blur)
 *   mode     "char" or "word" for typewriter
 *   from/to  count-up range
 */
class Fx(
    val kind: FxKind,
    val start: TimeSpec,
    val end: TimeSpec,
    val amount: Double,
    val freq: Double,
    val ease: String,
    val mode: String,
    val from: Double,
    val to: Double,
    val decimals: Int,
    val prefix: String,
    val suffix: String,
) {
    companion object {
        fun parse(m: Map<*, *>): Fx? {
            val kind = FxKind.parse(m.text("kind") ?: m.text("type")) ?: return null
            val start = TimeSpec.parse(m["start"], true) ?: TimeSpec.seconds(0.0)
            val end = TimeSpec.parse(m["end"], true) ?: TimeSpec.sceneEnd()
            val amount = m.num("amount") ?: when (kind) {
                FxKind.SHAKE -> .012
                FxKind.WIGGLE -> 4.0
                FxKind.SPIN -> 90.0
                FxKind.PULSE -> .06
                FxKind.FLICKER -> .5
                FxKind.BLUR -> .02
                else -> 0.0
            }
            val freq = m.num("freq") ?: when (kind) {
                FxKind.SHAKE -> 16.0
                FxKind.WIGGLE -> 3.0
                FxKind.PULSE -> 2.0
                FxKind.FLICKER -> 24.0
                else -> 0.0
            }
            val ease = m.text("ease") ?: if (kind == FxKind.TYPEWRITER) "linear" else "easeOut"
            return Fx(
                kind, start, end, amount, freq, ease,
                mode = (m.text("mode") ?: "char").lowercase(),
                from = m.num("from") ?: 0.0,
                to = m.num("to") ?: 100.0,
                decimals = m.num("decimals")?.toInt() ?: 0,
                prefix = m.text("prefix") ?: "",
                suffix = m.text("suffix") ?: "",
            )
        }
    }
}

/** What all of a layer's effects add up to at one instant. Neutral values mean "no effect". */
class FxState {
    var dx = 0.0          // shift, fraction of the stage width
    var dy = 0.0          // shift, fraction of the stage height
    var rot = 0.0         // extra rotation, radians
    var scale = 1.0
    var alpha = 1.0
    var blur = 0.0        // blur radius, fraction of the unit (min of stage width and height)
    var reveal: Double? = null   // typewriter progress 0..1, null when no typewriter
    var count: Double? = null    // count-up value, null when no count-up
}

/** Evaluates a layer's effects at local scene time [t] (seconds). */
fun evalFx(list: List<Fx>, ctx: TimeCtx, t: Double, anchorTime: Double = t): FxState {
    val st = FxState()
    for (fx in list) {
        val s = fx.start.secondsOr(ctx, Double.NaN)
        val rawEnd = fx.end.secondsOr(ctx, Double.NaN)
        if (!s.isFinite() || !rawEnd.isFinite()) continue
        val e = max(rawEnd, s + .01)
        // Word/sentence-anchored effects stay locked to narration. Ordinary time-based
        // effects follow the remapped visual clock.
        val clock = if (fx.start.isAnchor || fx.end.isAnchor) anchorTime else t
        val p = segment(clock, s, e)
        val inside = clock >= s && clock <= e
        when (fx.kind) {
            FxKind.SHAKE -> if (inside) {
                val amp = fx.amount * (1 - p)
                val (nx, ny) = shakeNoise(clock, fx.freq)
                st.dx += nx * amp
                st.dy += ny * amp
            }
            FxKind.WIGGLE -> if (inside) {
                st.rot += Math.toRadians(fx.amount) * sin(TAU * fx.freq * (clock - s)) * (1 - p)
            }
            FxKind.SPIN -> if (clock >= s) {
                st.rot += Math.toRadians(fx.amount) * (min(clock, e) - s)
            }
            FxKind.PULSE -> if (inside) {
                st.scale *= 1 + fx.amount * sin(TAU * fx.freq * (clock - s)) * sin(PI * p)
            }
            FxKind.FLICKER -> if (inside) {
                st.alpha *= 1 - fx.amount * hash01(floor(clock * fx.freq).toLong())
            }
            FxKind.BLUR -> {
                // Starts at full blur before the window and clears to sharp by the end.
                st.blur = max(st.blur, fx.amount * (1 - ease(fx.ease, p)))
            }
            FxKind.TYPEWRITER -> st.reveal = ease(fx.ease, p)
            FxKind.COUNT_UP -> st.count = lerp(fx.from, fx.to, ease(fx.ease, p))
        }
    }
    return st
}

private const val TAU = PI * 2

/** Two smooth, deterministic noise values in -1..1. Layered sines, so it looks organic rather than random. */
fun shakeNoise(t: Double, freq: Double): Pair<Double, Double> {
    val a = t * freq * TAU
    val x = (sin(a) + .5 * sin(a * 2.31 + 1.3) + .25 * sin(a * 4.7 + 2.1)) / 1.75
    val y = (sin(a * 1.17 + 0.7) + .5 * sin(a * 2.73 + 0.2) + .25 * sin(a * 5.3 + 2.9)) / 1.75
    return x to y
}

/** Stable pseudo-random value in 0..1 for an integer, used for flicker and glitch. */
fun hash01(n: Long): Double {
    val x = sin(n * 12.9898 + 78.233) * 43758.5453
    return x - floor(x)
}

/** Glitch offset for one 1/18 s tick: -1, 0 or +1, with 12% of ticks left and 12% right. */
fun glitchTick(t: Double): Double {
    val h = hash01(floor(t * 18.0).toLong())
    return if (h < .12) 1.0 else if (h < .24) -1.0 else 0.0
}

/**
 * The first [fraction] of [text], shown as typewriter reveal. "char" reveals characters; "word" reveals
 * whole words and keeps the original spacing. Never splits a word in word mode.
 */
fun revealText(text: String, fraction: Double, mode: String): String {
    val f = clamp(fraction)
    if (f >= 1.0) return text
    if (f <= 0.0) return ""
    if (mode == "word") {
        val words = Regex("\\S+").findAll(text).toList()
        if (words.isEmpty()) return text
        val n = ceil(f * words.size - 1e-9).toInt().coerceIn(0, words.size)
        return if (n == 0) "" else text.substring(0, words[n - 1].range.last + 1)
    }
    val n = ceil(f * text.length - 1e-9).toInt().coerceIn(0, text.length)
    return text.substring(0, n)
}

/** A count-up value formatted with thousands separators, fixed decimals and optional prefix and suffix. */
fun countText(value: Double, decimals: Int, prefix: String, suffix: String): String {
    val d = decimals.coerceIn(0, 6)
    return prefix + String.format(Locale.US, "%,.${d}f", value) + suffix
}

/** A camera stop: framing at one moment. x and y are the focal point as fractions of the stage (0.5 = centre). */
class CameraState(val zoom: Double, val x: Double, val y: Double, val rot: Double, val shake: Double)

/** One keyframe. Missing values are carried forward from the previous keyframe. */
class CameraKey(
    val at: TimeSpec,
    val zoom: Double?,
    val x: Double?,
    val y: Double?,
    val rot: Double?,
    val shake: Double?,
    val ease: String?,
)

/**
 * A scene camera: a list of framings that the camera moves between. Each key's "ease" controls the move
 * into that key. Before the first key and after the last, the camera holds still.
 */
class CameraTrack(val keys: List<CameraKey>, private val baseShake: Double = 0.0) {

    fun sample(ctx: TimeCtx, t: Double, animationTime: Double = t): CameraState {
        // Pure animation-time camera tracks follow scene remapping; tracks containing narration
        // anchors remain locked to the master audio clock.
        val sampleTime = if (keys.any { it.at.isAnchor }) t else animationTime
        class Stop(val sec: Double, val state: CameraState, val ease: String)

        val timed = keys.mapNotNull { k -> k.at.secondsOr(ctx, Double.NaN).takeIf { it.isFinite() }?.let { it to k } }
            .sortedBy { it.first }
        if (timed.isEmpty()) return CameraState(1.0, .5, .5, 0.0, baseShake)

        val stops = ArrayList<Stop>()
        var prev = CameraState(1.0, .5, .5, 0.0, baseShake)
        for ((sec, k) in timed) {
            val s = CameraState(k.zoom ?: prev.zoom, k.x ?: prev.x, k.y ?: prev.y, k.rot ?: prev.rot, k.shake ?: prev.shake)
            stops.add(Stop(sec, s, k.ease ?: "easeInOutCubic"))
            prev = s
        }
        if (sampleTime <= stops.first().sec) return stops.first().state
        if (sampleTime >= stops.last().sec) return stops.last().state
        for (i in 0 until stops.size - 1) {
            val a = stops[i]; val b = stops[i + 1]
            if (sampleTime >= a.sec && sampleTime <= b.sec) {
                val k = ease(b.ease, (sampleTime - a.sec) / max(1e-5, b.sec - a.sec))
                return CameraState(
                    lerp(a.state.zoom, b.state.zoom, k), lerp(a.state.x, b.state.x, k), lerp(a.state.y, b.state.y, k),
                    lerp(a.state.rot, b.state.rot, k), lerp(a.state.shake, b.state.shake, k),
                )
            }
        }
        return stops.last().state
    }

    companion object {
        fun parse(m: Map<*, *>): CameraTrack? {
            val raw = m["keys"] as? List<*> ?: return null
            val keys = raw.mapNotNull { item ->
                val k = item as? Map<*, *> ?: return@mapNotNull null
                val at = TimeSpec.cue(k["at"], true) ?: return@mapNotNull null
                CameraKey(at, k.num("zoom"), k.num("x"), k.num("y"), k.num("rot"), k.num("shake"), k.text("ease"))
            }
            return if (keys.isEmpty()) null else CameraTrack(keys, m.num("shake") ?: 0.0)
        }
    }
}
