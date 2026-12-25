package com.mich.facelessnative.engine

import kotlin.math.pow

data class SceneTimeRemap(
    val curve: String = "linear",
    val speed: Double = 1.0,
    val holdStart: Double = 0.0,
    val holdEnd: Double = 0.0,
)

/** Maps clip-local normalized time to source animation time without changing clip placement or duration. */
object TimeRemapMath {
    private fun clamp01(value: Double) = value.coerceIn(0.0, 1.0)

    fun map(progress: Double, remap: SceneTimeRemap?): Double {
        val p = clamp01(progress)
        if (remap == null) return p
        val holdStart = remap.holdStart.coerceIn(0.0, 0.45)
        val holdEnd = remap.holdEnd.coerceIn(0.0, 0.45)
        val activeSpan = (1.0 - holdStart - holdEnd).coerceAtLeast(0.05)
        var u = clamp01((p - holdStart) / activeSpan)
        u = clamp01(u * remap.speed.coerceIn(0.25, 4.0))
        return when (remap.curve) {
            "easeIn" -> u * u * u
            "easeOut" -> 1.0 - (1.0 - u).pow(3.0)
            "easeInOut" -> if (u < 0.5) 4.0 * u * u * u else 1.0 - (-2.0 * u + 2.0).pow(3.0) / 2.0
            "punchFinish" -> if (u < 0.65) (u / 0.65) * 0.42
                else 0.42 + (1.0 - (1.0 - (u - 0.65) / 0.35).pow(3.0)) * 0.58
            "slowBuild" -> if (u < 0.25) (1.0 - (1.0 - u / 0.25).pow(2.0)) * 0.45
                else 0.45 + ((u - 0.25) / 0.75) * 0.55
            else -> u
        }.coerceIn(0.0, 1.0)
    }
}
