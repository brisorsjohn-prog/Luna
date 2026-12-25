package com.mich.facelessnative.engine

import kotlin.math.roundToInt

/** Frame shapes written "width:height", for example "9:16" or "1080:1350". */
object Frame {
    fun parse(aspect: String): Double? {
        val parts = aspect.split(':')
        if (parts.size != 2) return null
        val w = parts[0].trim().toDoubleOrNull() ?: return null
        val h = parts[1].trim().toDoubleOrNull() ?: return null
        val r = w / h
        return if (w > 0 && h > 0 && r in 0.4..2.5) r else null
    }

    fun ratio(aspect: String) = parse(aspect) ?: (9.0 / 16.0)

    /** Even pixel size whose shorter side is [shortSide]. */
    fun size(aspect: String, shortSide: Int): Pair<Int, Int> {
        val r = ratio(aspect)
        fun even(v: Double) = (v / 2).roundToInt() * 2
        return if (r >= 1) even(shortSide * r) to shortSide else shortSide to even(shortSide / r)
    }
}
