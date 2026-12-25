package com.mich.facelessnative.engine

import kotlin.math.*

val extraShapes = setOf("burst", "spiral", "wave")

/** Shapes drawn as a single outline: the extras, a heart, ngon or ring that draws itself on,
 *  and a plain ring (no fill, no "inner"). Everything else uses the 1.7 shape code. */
fun outlineTypes(l: Layer): Set<String> {
    val drawOn = l.type in setOf("heart", "ngon", "ring") && l.timing?.enter == "draw"
    val plainRing = l.type == "ring" && l.fill == null && l.gradient == null && "inner" !in l.nums
    return if (drawOn || plainRing) extraShapes + l.type else extraShapes
}

/** Outline of an extra shape centred on (cx, cy). The flag says whether it is closed. */
fun shapePoints(type: String, cx: Double, cy: Double, r: Double, sides: Int): Pair<List<Pt>, Boolean> {
    fun loop(n: Int, f: (Double) -> Pt) = (0..n).map { f(it.toDouble() / n) }
    fun polar(a: Double, d: Double) = Pt(cx + cos(a) * d, cy + sin(a) * d)
    return when (type) {
        "heart" -> loop(80) {
            val a = it * 2 * PI
            Pt(cx + r * sin(a).pow(3), cy - r / 16 * (13 * cos(a) - 5 * cos(2 * a) - 2 * cos(3 * a) - cos(4 * a)))
        } to true
        "ngon" -> loop(sides.coerceIn(3, 24)) { polar(-PI / 2 + it * 2 * PI, r) } to true
        "ring" -> loop(90) { polar(-PI / 2 + it * 2 * PI, r) } to false
        "burst" -> loop(48) { polar(it * 2 * PI, if ((it * 48).roundToInt() % 2 == 0) r else r * .72) } to true
        "spiral" -> loop(160) { polar(it * 6 * PI, r * it) } to false
        else -> loop(100) { Pt(cx - r + 2 * r * it, cy + sin(it * 4 * PI) * r * .2) } to false
    }
}

