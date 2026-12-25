package com.mich.facelessnative.engine

import kotlin.math.abs

/** One thing to tap in the sync screen: words [from, to) of a scene's narration. */
class SyncUnit(val scene: Int, val from: Int, val to: Int, val text: String)

/** Narration timing without speech recognition. Pure maths, shared by captions and sync. */
object SyncMath {
    private val vowels = Regex("[aeiouy]+")
    private val trim = Regex("^[^A-Za-z0-9']+|[^A-Za-z0-9']+$")

    fun tokens(text: String) = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Rough spoken length of a word. */
    fun weight(token: String): Double {
        val core = token.replace(trim, "").lowercase()
        var w = .55 + minOf(4, vowels.findAll(core).count()) * .35 + minOf(12, core.length) * .045
        if (token.last() in ",;:") w += .3
        if (token.last() in ".!?") w += .22
        return w
    }

    /** Caption phrases: break at punctuation after 3 words, or after 8 words. */
    fun phrases(tokens: List<String>): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        for (i in tokens.indices) {
            val size = i - start + 1
            if (i == tokens.size - 1 || size >= 8 || (size >= 3 && tokens[i].last() in ".!?,;:\u2014")) {
                out.add(start..i)
                start = i + 1
            }
        }
        return out
    }

    fun units(scenes: List<Scene>, everyLine: Boolean): List<SyncUnit> = scenes.flatMapIndexed { i, scene ->
        val t = tokens(scene.narration)
        when {
            t.isEmpty() -> listOf(SyncUnit(i, 0, 0, "(no narration) ${scene.name}"))
            everyLine -> phrases(t).map { SyncUnit(i, it.first, it.last + 1, t.slice(it).joinToString(" ")) }
            else -> listOf(SyncUnit(i, 0, t.size, t.joinToString(" ")))
        }
    }

    /**
     * Times words inside [from, to]. Words only take up time where there is sound,
     * so a pause in the narration also pauses the captions.
     */
    fun words(tokens: List<String>, from: Double, to: Double, silences: List<Pair<Double, Double>>): List<Word> {
        if (tokens.isEmpty()) return emptyList()
        var voiced = ArrayList<Pair<Double, Double>>()
        var at = from
        for ((a, b) in silences) {
            if (b <= at || a >= to) continue
            if (a > at) voiced.add(at to a)
            at = maxOf(at, b)
        }
        if (at < to) voiced.add(at to to)
        if (voiced.sumOf { it.second - it.first } < .1) voiced = arrayListOf(from to maxOf(to, from + .01))
        val length = voiced.sumOf { it.second - it.first }
        /** Real time of a position counted in voiced seconds. */
        fun real(position: Double, starting: Boolean): Double {
            var left = position
            for ((i, part) in voiced.withIndex()) {
                val size = part.second - part.first
                val here = if (starting) left < size - 1e-9 else left <= size + 1e-9
                if (here || i == voiced.lastIndex) return part.first + minOf(left, size)
                left -= size
            }
            return to
        }
        val weights = tokens.map { weight(it) }
        val total = weights.sum()
        var sum = 0.0
        return weights.map { w ->
            val start = real(sum / total * length, true)
            sum += w
            Word(real(sum / total * length, false), start)
        }
    }

    /** Removes reaction delay, then moves to where speech restarts after a pause if that is close. */
    fun correctTap(time: Double, delay: Double, silences: List<Pair<Double, Double>>): Double {
        val t = maxOf(0.0, time - delay)
        val onset = silences.map { it.second }.minByOrNull { abs(it - t) }
        return if (onset != null && abs(onset - t) <= .3) onset else t
    }

    /**
     * Start time of every unit. [taps] holds the times already known, from the first unit on.
     * The rest share the remaining narration in proportion to their length.
     */
    fun fill(units: List<SyncUnit>, taps: List<Double>, duration: Double): List<Double> {
        val count = units.size
        val known = taps.take(count).toMutableList()
        if (known.isEmpty()) known.add(0.0)
        known[0] = 0.0
        val gap = minOf(.15, duration / (count + 1))
        for (i in 1 until known.size)
            known[i] = known[i].coerceIn(known[i - 1] + gap, maxOf(known[i - 1] + gap, duration - gap * (count - i)))
        val from = known.size - 1
        val weights = units.drop(from).map { u -> if (u.to > u.from) tokens(u.text).sumOf { weight(it) } else 2.0 }
        val total = weights.sum()
        val begin = known[from]
        var sum = 0.0
        for (i in 0 until weights.size - 1) {
            sum += weights[i]
            known.add(begin + (duration - begin) * sum / total)
        }
        return known
    }

    /** A timed copy of the project from one start time per unit. */
    fun apply(project: Project, units: List<SyncUnit>, starts: List<Double>, duration: Double,
              silences: List<Pair<Double, Double>>, stretch: Boolean,
              aligned: List<DoubleArray>? = null): Project {
        // Index of each scene's first word in the whole-narration word list.
        val offsets = project.scenes.runningFold(0) { sum, scene -> sum + tokens(scene.narration).size }
        val syncs = project.scenes.indices.map { s ->
            val mine = units.indices.filter { units[it].scene == s }
            val start = starts[mine.first()]
            val end = if (mine.last() + 1 < units.size) starts[mine.last() + 1] else duration
            val t = tokens(project.scenes[s].narration)
            val estimated = mine.flatMap { i ->
                val u = units[i]
                val next = if (i + 1 < units.size) starts[i + 1] else duration
                words(t.subList(u.from, u.to), starts[i], next, silences)
            }
            // Forced-alignment times win; words it could not time keep the estimate.
            val words = if (aligned == null) estimated else t.indices.map { k ->
                val a = aligned.getOrNull(offsets[s] + k)
                if (a != null && a[0].isFinite() && a[1].isFinite()) Word(a[1], a[0])
                else estimated.getOrNull(k) ?: Word(start)
            }
            Sync(start, end, true, words, stretch)
        }
        return project.withSyncs(syncs)
    }
}
