package com.mich.facelessnative.engine

import kotlin.math.*

fun clamp(v: Double, lo: Double = 0.0, hi: Double = 1.0) = min(hi, max(lo, v))
fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t
fun segment(p: Double, a: Double, b: Double) = clamp((p - a) / max(0.00001, b - a))
fun easeOutCubic(t: Double) = 1 - (1 - clamp(t)).pow(3)
fun easeInOutCubic(t: Double): Double { val x = clamp(t); return if (x < .5) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2 }
fun easeOutBack(t: Double): Double { val x = clamp(t); return 1 + 2.4 * (x - 1).pow(3) + 1.4 * (x - 1).pow(2) }

private fun bounce(t: Double): Double {
    var x = clamp(t); val n = 7.5625; val d = 2.75
    if (x < 1 / d) return n * x * x
    if (x < 2 / d) { x -= 1.5 / d; return n * x * x + .75 }
    if (x < 2.5 / d) { x -= 2.25 / d; return n * x * x + .9375 }
    x -= 2.625 / d; return n * x * x + .984375
}

// ---- Professional easing set (v1.7). Every function maps 0..1 to 0..1 and fixes both ends. ----

fun easeInQuad(t: Double): Double { val x = clamp(t); return x * x }
fun easeOutQuad(t: Double): Double { val x = clamp(t); return 1 - (1 - x) * (1 - x) }
fun easeInOutQuad(t: Double): Double { val x = clamp(t); return if (x < .5) 2 * x * x else 1 - (-2 * x + 2).pow(2) / 2 }
fun easeInQuart(t: Double): Double { val x = clamp(t); return x.pow(4) }
fun easeOutQuart(t: Double): Double { val x = clamp(t); return 1 - (1 - x).pow(4) }
fun easeInOutQuart(t: Double): Double { val x = clamp(t); return if (x < .5) 8 * x.pow(4) else 1 - (-2 * x + 2).pow(4) / 2 }
fun easeInExpo(t: Double): Double { val x = clamp(t); return if (x == 0.0) 0.0 else 2.0.pow(10 * x - 10) }
fun easeInOutExpo(t: Double): Double {
    val x = clamp(t)
    return when {
        x == 0.0 -> 0.0
        x == 1.0 -> 1.0
        x < .5 -> 2.0.pow(20 * x - 10) / 2
        else -> (2 - 2.0.pow(-20 * x + 10)) / 2
    }
}
/** Pulls back first, then shoots forward. */
fun easeInBack(t: Double): Double { val x = clamp(t); val c1 = 1.70158; return (c1 + 1) * x * x * x - c1 * x * x }
fun easeInOutBack(t: Double): Double {
    val x = clamp(t); val c2 = 1.70158 * 1.525
    return if (x < .5) ((2 * x).pow(2) * ((c2 + 1) * 2 * x - c2)) / 2
    else ((2 * x - 2).pow(2) * ((c2 + 1) * (2 * x - 2) + c2) + 2) / 2
}
fun easeInSine(t: Double): Double = 1 - cos(clamp(t) * PI / 2)
fun easeOutSine(t: Double): Double = sin(clamp(t) * PI / 2)
fun easeInOutSine(t: Double): Double = -(cos(PI * clamp(t)) - 1) / 2
fun easeInBounce(t: Double): Double = 1 - bounce(1 - clamp(t))
fun easeInElastic(t: Double): Double {
    val x = clamp(t)
    return if (x == 0.0 || x == 1.0) x else -(2.0.pow(10 * x - 10)) * sin((x * 10 - 10.75) * 2 * PI / 3)
}

fun ease(name: String, t: Double): Double {
    val x = clamp(t)
    return when (name) {
        "linear" -> x
        "easeOut" -> easeOutCubic(x)
        "easeIn" -> x.pow(3)
        "backIn" -> 1 - easeOutBack(1 - x)
        "backOut" -> easeOutBack(x)
        "bounceOut", "easeOutBounce" -> bounce(x)
        "bounceIn", "easeInBounce" -> easeInBounce(x)
        "elasticOut", "easeOutElastic" -> if (x == 0.0 || x == 1.0) x else 2.0.pow(-10 * x) * sin((x * 10 - .75) * 2 * PI / 3) + 1
        "elasticIn", "easeInElastic" -> easeInElastic(x)
        "expoOut", "easeOutExpo" -> if (x == 1.0) 1.0 else 1 - 2.0.pow(-10 * x)
        "expoIn", "easeInExpo" -> easeInExpo(x)
        "easeInOutExpo" -> easeInOutExpo(x)
        "easeInQuad" -> easeInQuad(x)
        "easeOutQuad" -> easeOutQuad(x)
        "easeInOutQuad" -> easeInOutQuad(x)
        "easeInQuart" -> easeInQuart(x)
        "easeOutQuart" -> easeOutQuart(x)
        "easeInOutQuart" -> easeInOutQuart(x)
        "easeInBack" -> easeInBack(x)
        "easeInOutBack" -> easeInOutBack(x)
        "easeInSine" -> easeInSine(x)
        "easeOutSine" -> easeOutSine(x)
        "easeInOutSine" -> easeInOutSine(x)
        else -> easeInOutCubic(x)
    }
}

/** Same sequence as the web app's mulberry32, so particles land in the same places. */
class Mulberry(seed: Int) {
    private var a = seed
    fun next(): Double {
        a += 0x6d2b79f5
        var t = a
        t = (t xor (t ushr 15)) * (t or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        return (t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0
    }
}

fun fnv(text: String): Int {
    var h = 2166136261u.toInt()
    for (ch in text) { h = h xor ch.code; h *= 16777619 }
    return h
}

/** Parses the CSS colour forms used by projects: #rgb, #rrggbb, #rrggbbaa, rgb() and rgba(). */
object Css {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    fun parse(s: String): Int = cache.getOrPut(s) { read(s.trim()) ?: argb(255, 255, 255, 255) }
    private fun read(s: String): Int? {
        if (s.startsWith("#")) {
            var h = s.substring(1)
            if (h.length == 3) h = h.map { "$it$it" }.joinToString("")
            val v = h.toLongOrNull(16) ?: return null
            return when (h.length) {
                6 -> (0xFF000000L or v).toInt()
                8 -> (((v and 0xFF) shl 24) or (v ushr 8)).toInt()
                else -> null
            }
        }
        if (s.startsWith("rgb")) {
            val n = s.substringAfter('(').substringBefore(')').split(',').mapNotNull { it.trim().toDoubleOrNull() }
            if (n.size < 3) return null
            val a = if (n.size > 3) n[3] else 1.0
            return argb((clamp(a) * 255).roundToInt(), n[0].toInt(), n[1].toInt(), n[2].toInt())
        }
        if (s == "transparent") return 0
        return null
    }
    fun alpha(color: Int, alpha: Double) = (color and 0xFFFFFF) or ((clamp(alpha) * 255).roundToInt() shl 24)
    fun mix(a: Int, b: Int, t: Double): Int {
        val k = clamp(t)
        fun ch(shift: Int) = lerp(((a shr shift) and 255).toDouble(), ((b shr shift) and 255).toDouble(), k).roundToInt()
        return argb(255, ch(16), ch(8), ch(0))
    }
}
