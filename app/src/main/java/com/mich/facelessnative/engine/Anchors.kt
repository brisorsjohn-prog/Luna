package com.mich.facelessnative.engine

import kotlin.math.max

/*
 * Narration anchors (v1.7): let a visual start when the narrator says something, instead of
 * a hand-typed number. Pure Kotlin with no Android types, so it is unit tested on a plain JVM.
 *
 * Accepted forms (strings may end with an offset such as "+0.2" or "-0.1", and "@end" for the
 * end of the word or sentence instead of its start):
 *   0.5                      plain number (see units below)
 *   "w5", "word:5"           scene word 5, counted from 0
 *   "word:launch"            first word that reads "launch" (case and punctuation ignored)
 *   "word:launch#2"          second occurrence of that word
 *   "s2", "sentence:2"       start of sentence 2 (0-based)
 *   "start", "end"           scene start and scene end
 *   "2.5s" / {"sec": 2.5}    seconds from the scene start
 *   {"word": 5, "edge": "end", "offset": 0.2}
 *   {"text": "launch", "nth": 2, "offset": 0.1}
 *   {"sentence": 1, "edge": "end"}
 *
 * Units: layer timing and keyframes use the scene's 0..1 progress, so a bare number there is
 * progress. Camera and effect times use seconds, so a bare number there is seconds.
 * Anchors always mean seconds and are converted to whichever unit the caller needs.
 */

/** One narration word on the scene's own clock, in seconds from the scene start. */
class WordSpan(val text: String, val start: Double, val end: Double)

/**
 * The scene's clock as animation code sees it.
 * [words] and [sentenceStarts] are scene-local. [progressSeconds] is how many seconds make up
 * one unit of the 0..1 progress used by layer timing and keyframes.
 */
class TimeCtx(
    val words: List<WordSpan>,
    val sentenceStarts: List<Int>,
    val duration: Double,
    val progressSeconds: Double,
) {
    companion object {
        val EMPTY = TimeCtx(emptyList(), emptyList(), 0.0, 1.0)

        private val trim = Regex("^[^A-Za-z0-9']+|[^A-Za-z0-9']+$")

        /** Same normalisation the captions use to match keywords: lower case, outer punctuation removed. */
        fun normalise(text: String): String = text.replace(trim, "").lowercase()

        /**
         * Builds the context from narration tokens. When [starts] and [ends] are null, or do not line
         * up one-to-one with the tokens, the words are spread evenly over [duration] so anchors still work.
         */
        fun build(
            tokens: List<String>, starts: List<Double>?, ends: List<Double>?,
            duration: Double, progressSeconds: Double,
        ): TimeCtx {
            val n = tokens.size
            val st = starts?.takeIf { it.size == n }
            val en = ends?.takeIf { it.size == n }
            val words = tokens.mapIndexed { i, tok ->
                if (st != null && en != null) WordSpan(tok, st[i], en[i])
                else WordSpan(tok, duration * i / n, duration * (i + 1) / n)
            }
            val sentences = ArrayList<Int>()
            if (n > 0) sentences.add(0)
            for (i in 1 until n) if ((tokens[i - 1].lastOrNull() ?: ' ') in ".!?") sentences.add(i)
            return TimeCtx(words, sentences, duration, max(1e-3, progressSeconds))
        }
    }
}

/** A time value that may refer to narration. Resolve it against a [TimeCtx]. */
class TimeSpec private constructor(
    private val kind: Kind,
    private val number: Double = 0.0,
    private val index: Int = 0,
    private val text: String = "",
    private val nth: Int = 1,
    private val atEnd: Boolean = false,
    private val offset: Double = 0.0,
) {
    private enum class Kind { PROGRESS, SECONDS, WORD, SENTENCE, TEXT, SCENE_START, SCENE_END }

    /** True when the time depends on the narration clock rather than plain 0..1 progress. */
    val isAnchor get() = kind != Kind.PROGRESS

    /** Seconds from the scene start. NaN when an anchor is not found in this narration. */
    fun seconds(ctx: TimeCtx): Double = when (kind) {
        Kind.PROGRESS -> number * ctx.progressSeconds
        Kind.SECONDS -> number
        Kind.SCENE_START -> offset
        Kind.SCENE_END -> ctx.duration + offset
        Kind.WORD -> ctx.words.getOrNull(index)?.let { wordTime(it) } ?: Double.NaN
        Kind.TEXT -> findText(ctx)?.let { wordTime(it) } ?: Double.NaN
        Kind.SENTENCE -> sentenceTime(ctx)
    }

    /** Progress units (0..1 of the scene's animation). NaN when an anchor is not found. */
    fun progress(ctx: TimeCtx): Double = when (kind) {
        Kind.PROGRESS -> number
        Kind.SCENE_START -> offset / ctx.progressSeconds
        Kind.SCENE_END -> 1.0 + offset / ctx.progressSeconds
        else -> seconds(ctx) / ctx.progressSeconds
    }

    private fun wordTime(w: WordSpan): Double = (if (atEnd) w.end else w.start) + offset

    private fun findText(ctx: TimeCtx): WordSpan? {
        var seen = 0
        val want = text.split(" ").map { TimeCtx.normalise(it) }
        for ((i, w) in ctx.words.withIndex()) {
            if (i + want.size <= ctx.words.size && want.indices.all { TimeCtx.normalise(ctx.words[i + it].text) == want[it] }) {
                seen++
                if (seen == nth) return w
            }
        }
        return null
    }

    private fun sentenceTime(ctx: TimeCtx): Double {
        val first = ctx.sentenceStarts.getOrNull(index) ?: return Double.NaN
        val next = ctx.sentenceStarts.getOrNull(index + 1) ?: ctx.words.size
        val base = if (atEnd) ctx.words.getOrNull(next - 1)?.end else ctx.words.getOrNull(first)?.start
        return if (base == null) Double.NaN else base + offset
    }

    companion object {
        private val suffix = Regex("^(.*?)(?:@(start|end))?([+-]\\d*\\.?\\d+)?$")
        private val wordRef = Regex("^(?:w|word:)(\\d+)$")
        private val sentenceRef = Regex("^(?:s|sentence:)(\\d+)$")
        // "word:launch" finds a word by its spelling; "word:5" (checked first) is a word index.
        private val textRef = Regex("^(?:text:|word:|t:)(.+?)(?:#(\\d+))?$")

        fun progress(value: Double) = TimeSpec(Kind.PROGRESS, number = value)
        fun seconds(value: Double) = TimeSpec(Kind.SECONDS, number = value)
        fun sceneStart() = TimeSpec(Kind.SCENE_START)
        fun sceneEnd() = TimeSpec(Kind.SCENE_END)

        /**
         * Reads one time value from parsed JSON (a Number, String or Map), or returns null.
         * [numbersAreSeconds] decides what a bare number means: seconds for camera and effects,
         * progress for layer timing and keyframes.
         */
        fun parse(raw: Any?, numbersAreSeconds: Boolean): TimeSpec? = when (raw) {
            is Number -> raw.toDouble().takeIf { it.isFinite() }?.let { bare(it, numbersAreSeconds) }
            is String -> parseText(raw.trim(), numbersAreSeconds)
            is Map<*, *> -> parseMap(raw)
            else -> null
        }

        /** The short "at" form: an anchor such as "sentence:1", or simply the spoken word or phrase. */
        fun cue(raw: Any?, numbersAreSeconds: Boolean): TimeSpec? = parse(raw, numbersAreSeconds)
            ?: (raw as? String)?.let { parse("text:$it", numbersAreSeconds) }

        /** Like [parse] with a fallback for missing or unreadable values. */
        fun parse(raw: Any?, numbersAreSeconds: Boolean, fallback: TimeSpec): TimeSpec =
            parse(raw, numbersAreSeconds) ?: fallback

        private fun bare(v: Double, numbersAreSeconds: Boolean) =
            if (numbersAreSeconds) TimeSpec(Kind.SECONDS, number = v) else TimeSpec(Kind.PROGRESS, number = v)

        private fun parseText(raw: String, numbersAreSeconds: Boolean): TimeSpec? {
            val s = raw.lowercase()
            if (s.endsWith("s") && s.dropLast(1).toDoubleOrNull() != null) return seconds(s.dropLast(1).toDouble())
            s.toDoubleOrNull()?.let { return bare(it, numbersAreSeconds) }
            val m = suffix.find(s) ?: return null
            val base = m.groupValues[1].trim()
            val atEnd = m.groupValues[2] == "end"
            val off = m.groupValues[3].toDoubleOrNull() ?: 0.0
            if (base.isEmpty() && m.groupValues[3].isEmpty()) return null
            return when {
                base == "start" -> TimeSpec(Kind.SCENE_START, offset = off)
                base == "end" -> TimeSpec(Kind.SCENE_END, offset = off)
                wordRef.matches(base) -> TimeSpec(Kind.WORD, index = wordRef.find(base)!!.groupValues[1].toInt(), atEnd = atEnd, offset = off)
                sentenceRef.matches(base) -> TimeSpec(Kind.SENTENCE, index = sentenceRef.find(base)!!.groupValues[1].toInt(), atEnd = atEnd, offset = off)
                textRef.matches(base) -> {
                    val r = textRef.find(base)!!
                    TimeSpec(Kind.TEXT, text = TimeCtx.normalise(r.groupValues[1]),
                        nth = r.groupValues[2].toIntOrNull() ?: 1, atEnd = atEnd, offset = off)
                }
                else -> null
            }
        }

        private fun parseMap(m: Map<*, *>): TimeSpec? {
            val off = (m["offset"] as? Number)?.toDouble() ?: 0.0
            val atEnd = (m["edge"] as? String)?.lowercase() == "end"
            val nth = (m["nth"] as? Number)?.toInt() ?: 1
            (m["sec"] ?: m["seconds"])?.let { v ->
                val sec = (v as? Number)?.toDouble() ?: (v as? String)?.toDoubleOrNull()
                if (sec != null && sec.isFinite()) return TimeSpec(Kind.SECONDS, number = sec + off)
            }
            (m["progress"] as? Number)?.toDouble()?.let { return TimeSpec(Kind.PROGRESS, number = it + off) }
            when (val w = m["word"]) {
                is Number -> return TimeSpec(Kind.WORD, index = w.toInt(), atEnd = atEnd, offset = off)
                is String -> return TimeSpec(Kind.TEXT, text = TimeCtx.normalise(w), nth = nth, atEnd = atEnd, offset = off)
            }
            (m["sentence"] as? Number)?.toInt()?.let { return TimeSpec(Kind.SENTENCE, index = it, atEnd = atEnd, offset = off) }
            (m["text"] as? String)?.let { return TimeSpec(Kind.TEXT, text = TimeCtx.normalise(it), nth = nth, atEnd = atEnd, offset = off) }
            return null
        }
    }
}

/** Seconds for an anchor, or [fallback] when it cannot be resolved. */
fun TimeSpec.secondsOr(ctx: TimeCtx, fallback: Double): Double = seconds(ctx).let { if (it.isFinite()) it else fallback }

/** Progress units for an anchor, or [fallback] when it cannot be resolved. */
fun TimeSpec.progressOr(ctx: TimeCtx, fallback: Double): Double = progress(ctx).let { if (it.isFinite()) it else fallback }
