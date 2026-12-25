package com.mich.facelessnative.audio

import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/** Offline pause detection and scene timing. This is not speech recognition. */
object AutoSync {
    private const val WINDOW = 0.02

    /** Midpoints (seconds) of the quiet stretches. */
    fun pauses(pcm: File, rate: Int, channels: Int): List<Double> =
        silences(pcm, rate, channels).filter { it.first > 0 }.map { (it.first + it.second) / 2 }

    /** Quiet stretches (start to end, seconds) of at least 0.25 s in 16-bit little-endian PCM. */
    fun silences(pcm: File, rate: Int, channels: Int): List<Pair<Double, Double>> {
        val block = ByteArray((rate * WINDOW).toInt() * channels * 2)
        val levels = ArrayList<Double>()
        pcm.inputStream().buffered().use { input ->
            while (true) {
                var n = 0
                while (n < block.size) { val r = input.read(block, n, block.size - n); if (r < 0) break; n += r }
                if (n < 2) break
                var sum = 0.0
                for (i in 0 until n - 1 step 2) {
                    val v = ((block[i].toInt() and 255) or (block[i + 1].toInt() shl 8)) / 32768.0
                    sum += v * v
                }
                levels.add(sqrt(sum / (n / 2)))
                if (n < block.size) break
            }
        }
        if (levels.isEmpty()) return emptyList()
        // Threshold relative to the loud parts, so quiet recordings still work.
        val limit = levels.sorted()[levels.size * 9 / 10] * 0.1
        val step = (rate * WINDOW).toInt().toDouble() / rate
        val found = ArrayList<Pair<Double, Double>>()
        var from = -1
        levels.forEachIndexed { i, level ->
            if (level <= limit) { if (from < 0) from = i }
            else {
                if (from >= 0 && (i - from) * step >= 0.25) found.add(from * step to i * step)
                from = -1
            }
        }
        if (from >= 0 && (levels.size - from) * step >= 0.25) found.add(from * step to levels.size * step)
        return found
    }

    /** Returns weights.size + 1 rising times. Each cut moves to a pause within 1.5 s if one fits. */
    fun cuts(weights: List<Int>, duration: Double, pauses: List<Double>): List<Double> {
        val total = weights.sum().toDouble()
        val out = arrayListOf(0.0)
        var used = 0
        for (i in 0 until weights.size - 1) {
            used += weights[i]
            val guess = duration * used / total
            val latest = duration - 0.2 * (weights.size - 1 - i)
            val snap = pauses.filter { it > out.last() + 0.2 && it <= latest && abs(it - guess) <= 1.5 }
                .minByOrNull { abs(it - guess) }
            out.add(snap ?: guess.coerceAtMost(latest).coerceAtLeast(out.last() + 0.01))
        }
        out.add(duration)
        return out
    }

    /** Health summary of current visual-to-audio synchronization. */
    class SyncHealth(
        val audioDuration: Double,
        val visualDuration: Double,
        val driftSec: Double,
        val totalCuts: Int,
        val cutsOnPause: Int,
        val isHealthy: Boolean,
        val summary: String,
    )

    /** Measures how well current scene boundaries match the narration audio clock and natural pauses. */
    fun diagnose(sceneEnds: List<Double>, audioDuration: Double, pauses: List<Double>): SyncHealth {
        val visualDuration = sceneEnds.lastOrNull() ?: 0.0
        val drift = visualDuration - audioDuration
        val internalCuts = if (sceneEnds.size > 1) sceneEnds.dropLast(1) else emptyList()
        val onPause = internalCuts.count { c -> pauses.any { abs(it - c) <= 0.45 } }
        val healthy = abs(drift) <= 0.25 && (internalCuts.isEmpty() || onPause * 2 >= internalCuts.size)
        val summary = buildString {
            append(if (healthy) "In sync" else "Needs sync fix")
            append(" · Δ ")
            append(if (drift >= 0) "+%.2fs".format(drift) else "%.2fs".format(drift))
            if (internalCuts.isNotEmpty()) append(" · $onPause/${internalCuts.size} cuts on pause")
        }
        return SyncHealth(audioDuration, visualDuration, drift, internalCuts.size, onPause, healthy, summary)
    }
}
