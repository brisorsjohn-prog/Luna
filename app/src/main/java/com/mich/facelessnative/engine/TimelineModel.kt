package com.mich.facelessnative.engine

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Origin of a word's timestamp on the master narration timeline. */
enum class TimingSource(val tag: String) {
    ALIGNED("CTC"),
    MANUAL("MAN"),
    ESTIMATED("EST");

    companion object {
        fun fromName(raw: String?): TimingSource =
            values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ESTIMATED
    }
}

/** Snap targets used while dragging or trimming on the multitrack timeline. */
enum class SnapMode(val label: String) {
    OFF("Off"),
    WORD("Word"),
    SENTENCE("Sentence"),
    PAUSE("Pause");

    fun next(): SnapMode = values()[(ordinal + 1) % values().size]
}

/** Visual events attachable to spoken words or master timestamps. */
enum class CueKind(val label: String, val shortTag: String, val colorHex: Int) {
    TRANSITION("Transition", "TRN", 0xFFD6AE5B.toInt()),
    CAMERA_ZOOM("Camera zoom", "ZOM", 0xFF6CB8FF.toInt()),
    CAMERA_PAN("Camera pan", "PAN", 0xFF7BE3B5.toInt()),
    TEXT_POP("Text pop", "TXT", 0xFFFF9F6E.toInt()),
    HIGHLIGHT("Highlight glow", "GLW", 0xFFE9E26B.toInt()),
    ANIMATION("Pulse animation", "ANM", 0xFFD28CFF.toInt()),
    /** v1.7: decaying camera shake on the stage, for impacts or emphasis on a word. */
    SHAKE("Camera shake", "SHK", 0xFFFF6F91.toInt()),
    /** v1.7: brief horizontal stutter on the stage, for a glitch or tech feel. */
    GLITCH("Glitch", "GLT", 0xFF5CE1E6.toInt());

    companion object {
        fun fromName(raw: String?): CueKind =
            values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: HIGHLIGHT
    }
}

/** A single word on the audio master clock. */
data class TimedWord(
    val index: Int,
    val text: String,
    val start: Double,
    val end: Double,
    val source: TimingSource = TimingSource.ESTIMATED,
    val locked: Boolean = false,
) {
    val duration: Double get() = (end - start).coerceAtLeast(0.01)

    fun toJson(): JSONObject = JSONObject()
        .put("i", index)
        .put("t", text)
        .put("s", start)
        .put("e", end)
        .put("src", source.name)
        .put("lk", locked)

    companion object {
        fun fromJson(o: JSONObject, fallbackIndex: Int): TimedWord = TimedWord(
            index = o.optInt("i", fallbackIndex),
            text = o.optString("t"),
            start = o.optDouble("s", 0.0),
            end = o.optDouble("e", 0.1),
            source = TimingSource.fromName(o.optString("src")),
            locked = o.optBoolean("lk", false),
        )
    }
}

/** Sentence segment derived from word timestamps, punctuation, and pauses. */
data class SentenceSegment(
    val index: Int,
    val text: String,
    val start: Double,
    val end: Double,
    val wordStart: Int,
    val wordEndInclusive: Int,
    val paragraphIndex: Int = 0,
    val assignedSceneIndex: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("i", index)
        .put("text", text)
        .put("s", start)
        .put("e", end)
        .put("ws", wordStart)
        .put("we", wordEndInclusive)
        .put("p", paragraphIndex)
        .apply { assignedSceneIndex?.let { put("scene", it) } }

    companion object {
        fun fromJson(o: JSONObject, fallbackIndex: Int): SentenceSegment = SentenceSegment(
            index = o.optInt("i", fallbackIndex),
            text = o.optString("text"),
            start = o.optDouble("s", 0.0),
            end = o.optDouble("e", 0.0),
            wordStart = o.optInt("ws", 0),
            wordEndInclusive = o.optInt("we", 0),
            paragraphIndex = o.optInt("p", 0),
            assignedSceneIndex = if (o.has("scene") && !o.isNull("scene")) o.optInt("scene") else null,
        )
    }
}

/** User-placed marker on the master timeline. */
data class TimingMarker(
    val id: String,
    val time: Double,
    val label: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("t", time)
        .put("label", label)

    companion object {
        fun fromJson(o: JSONObject): TimingMarker = TimingMarker(
            id = o.optString("id"),
            time = o.optDouble("t", 0.0),
            label = o.optString("label", "Marker"),
        )
    }
}

/**
 * Individual visual event synced to narration.
 * When [wordIndex] is non-null, changing that word's timestamp propagates to this cue automatically.
 */
data class VisualCue(
    val id: String,
    val kind: CueKind,
    val time: Double,
    val durationSec: Double = 0.9,
    val wordIndex: Int? = null,
    val anchorOffset: Double = 0.0,
    val sceneIndex: Int? = null,
    val label: String = "",
    val param: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.name)
        .put("t", time)
        .put("dur", durationSec)
        .put("off", anchorOffset)
        .put("label", label)
        .put("param", param)
        .apply {
            wordIndex?.let { put("w", it) }
            sceneIndex?.let { put("scene", it) }
        }

    companion object {
        fun fromJson(o: JSONObject): VisualCue = VisualCue(
            id = o.optString("id"),
            kind = CueKind.fromName(o.optString("kind")),
            time = o.optDouble("t", 0.0),
            durationSec = o.optDouble("dur", 0.9).coerceAtLeast(0.15),
            wordIndex = if (o.has("w") && !o.isNull("w")) o.optInt("w") else null,
            anchorOffset = o.optDouble("off", 0.0),
            sceneIndex = if (o.has("scene") && !o.isNull("scene")) o.optInt("scene") else null,
            label = o.optString("label", ""),
            param = o.optString("param", ""),
        )
    }
}

/** Explainable suggestion produced by [ScriptMatcher]. Never applied without user approval. */
data class MatchSuggestion(
    val sentenceIndex: Int,
    val sentenceText: String,
    val sentenceStart: Double,
    val sentenceEnd: Double,
    val suggestedSceneIndex: Int,
    val suggestedSceneName: String,
    val score: Double,
    val matchedTerms: List<String>,
    var approved: Boolean = true,
)

/**
 * The master audio-first timeline.
 * Narration audio is the single source of truth; words, sentences, visual cues, and scene slices follow it.
 */
class AudioMasterTimeline(
    val audioSha256: String,
    val audioDuration: Double,
    words: List<TimedWord>,
    pauses: List<Pair<Double, Double>>,
    markers: List<TimingMarker> = emptyList(),
    cues: List<VisualCue> = emptyList(),
    var snapMode: SnapMode = SnapMode.WORD,
) {
    val words: MutableList<TimedWord> = words.toMutableList()
    val pauses: MutableList<Pair<Double, Double>> = pauses.toMutableList()
    val markers: MutableList<TimingMarker> = markers.sortedBy { it.time }.toMutableList()
    val cues: MutableList<VisualCue> = cues.sortedBy { it.time }.toMutableList()
    var sentences: List<SentenceSegment> = segmentSentences(this.words, this.pauses)
        private set

    fun recomputeSentences(keepAssignments: Boolean = true) {
        val prevAssignments = if (keepAssignments) sentences.associate { it.index to it.assignedSceneIndex } else emptyMap()
        sentences = segmentSentences(words, pauses).map { seg ->
            seg.copy(assignedSceneIndex = prevAssignments[seg.index])
        }
    }

    fun assignScene(sentenceIndex: Int, sceneIndex: Int?) {
        sentences = sentences.map { if (it.index == sentenceIndex) it.copy(assignedSceneIndex = sceneIndex) else it }
    }

    /** Edits a single word's text and/or start/end time and propagates timing to anchored cues. */
    fun updateWord(index: Int, newText: String? = null, newStart: Double? = null, newEnd: Double? = null, markManual: Boolean = true) {
        if (index !in words.indices) return
        val cur = words[index]
        val minStart = if (index > 0) words[index - 1].start + 0.01 else 0.0
        val maxEnd = if (index + 1 < words.size) maxOf(audioDuration, words[index + 1].end) else maxOf(audioDuration, cur.end)
        val s = (newStart ?: cur.start).coerceIn(minStart, maxOf(minStart, audioDuration - 0.02))
        val e = (newEnd ?: cur.end).coerceIn(s + 0.02, maxOf(s + 0.02, maxEnd))
        val source = if (markManual && (newStart != null || newEnd != null)) TimingSource.MANUAL else cur.source
        words[index] = cur.copy(
            text = newText?.trim()?.ifEmpty { cur.text } ?: cur.text,
            start = s,
            end = e,
            source = source,
            locked = markManual && (newStart != null || newEnd != null) || cur.locked,
        )
        // Propagate master clock change to any cue anchored to this word.
        propagateCueAnchors()
        recomputeSentences()
    }

    /** Shifts an entire sentence by [deltaSec] and updates all anchored visual cues automatically. */
    fun shiftSentence(sentenceIndex: Int, deltaSec: Double) {
        val seg = sentences.firstOrNull { it.index == sentenceIndex } ?: return
        val first = words.getOrNull(seg.wordStart) ?: return
        val last = words.getOrNull(seg.wordEndInclusive) ?: return
        val clampedDelta = deltaSec.coerceIn(-first.start, maxOf(0.0, audioDuration - last.end))
        if (abs(clampedDelta) < 1e-4) return
        for (i in seg.wordStart..seg.wordEndInclusive) {
            val w = words[i]
            words[i] = w.copy(
                start = (w.start + clampedDelta).coerceIn(0.0, audioDuration),
                end = (w.end + clampedDelta).coerceIn(0.02, audioDuration),
                source = TimingSource.MANUAL,
                locked = true,
            )
        }
        propagateCueAnchors()
        recomputeSentences()
    }

    /** Updates all cues whose [VisualCue.wordIndex] points to a valid word so they follow narration edits. */
    fun propagateCueAnchors() {
        for (i in cues.indices) {
            val c = cues[i]
            val wi = c.wordIndex ?: continue
            val w = words.getOrNull(wi) ?: continue
            cues[i] = c.copy(time = (w.start + c.anchorOffset).coerceIn(0.0, maxOf(0.01, audioDuration)))
        }
        cues.sortBy { it.time }
    }

    fun addOrUpdateCue(cue: VisualCue) {
        val anchored = cue.wordIndex?.let { wi ->
            words.getOrNull(wi)?.let { w -> cue.copy(time = (w.start + cue.anchorOffset).coerceIn(0.0, maxOf(0.01, audioDuration))) }
        } ?: cue.copy(time = cue.time.coerceIn(0.0, maxOf(0.01, audioDuration)))
        val idx = cues.indexOfFirst { it.id == anchored.id }
        if (idx >= 0) cues[idx] = anchored else cues.add(anchored)
        cues.sortBy { it.time }
    }

    fun removeCue(id: String) {
        cues.removeAll { it.id == id }
    }

    fun addMarker(time: Double, label: String): TimingMarker {
        val marker = TimingMarker(
            id = "m-${System.nanoTime()}",
            time = time.coerceIn(0.0, maxOf(0.01, audioDuration)),
            label = label.trim().ifEmpty { "Marker ${markers.size + 1}" },
        )
        markers.add(marker)
        markers.sortBy { it.time }
        return marker
    }

    fun removeMarker(id: String) {
        markers.removeAll { it.id == id }
    }

    fun nearestWordIndex(time: Double): Int? {
        if (words.isEmpty()) return null
        return words.indices.minByOrNull { i ->
            val w = words[i]
            when {
                time in w.start..w.end -> 0.0
                time < w.start -> w.start - time
                else -> time - w.end
            }
        }
    }

    /** Snaps [rawSec] to the nearest enabled timeline anchor within [thresholdSec]. */
    fun snap(rawSec: Double, thresholdSec: Double = 0.22): Pair<Double, Double?> {
        val clamped = rawSec.coerceIn(0.0, maxOf(0.01, audioDuration))
        if (snapMode == SnapMode.OFF) return clamped to null
        val candidates = ArrayList<Double>()
        // Always include user timing markers as gentle snap targets.
        markers.forEach { candidates.add(it.time) }
        when (snapMode) {
            SnapMode.WORD -> words.forEach { candidates.add(it.start); candidates.add(it.end) }
            SnapMode.SENTENCE -> sentences.forEach { candidates.add(it.start); candidates.add(it.end) }
            SnapMode.PAUSE -> pauses.forEach { candidates.add(it.first); candidates.add(it.second); candidates.add((it.first + it.second) / 2.0) }
            SnapMode.OFF -> {}
        }
        val hit = candidates.minByOrNull { abs(it - clamped) }
        return if (hit != null && abs(hit - clamped) <= thresholdSec) hit to hit else clamped to null
    }

    fun alignedCount(): Int = words.count { it.source == TimingSource.ALIGNED }
    fun manualCount(): Int = words.count { it.source == TimingSource.MANUAL }

    fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("audioSha256", audioSha256)
        .put("audioDuration", audioDuration)
        .put("snapMode", snapMode.name)
        .put("words", JSONArray().apply { words.forEach { put(it.toJson()) } })
        .put("sentences", JSONArray().apply { sentences.forEach { put(it.toJson()) } })
        .put("pauses", JSONArray().apply { pauses.forEach { put(JSONArray().put(it.first).put(it.second)) } })
        .put("markers", JSONArray().apply { markers.forEach { put(it.toJson()) } })
        .put("cues", JSONArray().apply { cues.forEach { put(it.toJson()) } })

    companion object {
        /** Builds an [AudioMasterTimeline] from a project's scenes, silences, and optional CTC alignment array. */
        fun fromProject(
            project: Project,
            audioSha256: String,
            audioDuration: Double,
            silences: List<Pair<Double, Double>>,
            aligned: List<DoubleArray>? = null,
            transcriptOverride: String? = null,
            existing: AudioMasterTimeline? = null,
        ): AudioMasterTimeline {
            val allWords = ArrayList<TimedWord>()
            var globalIdx = 0
            if (transcriptOverride != null && transcriptOverride.isNotBlank() && aligned != null &&
                SyncMath.tokens(transcriptOverride).size == aligned.size) {
                val toks = SyncMath.tokens(transcriptOverride)
                val est = SyncMath.words(toks, 0.0, audioDuration, silences)
                toks.forEachIndexed { i, tok ->
                    val a = aligned.getOrNull(i)
                    if (a != null && a[0].isFinite() && a[1].isFinite()) {
                        allWords.add(TimedWord(i, tok, a[0], maxOf(a[0] + 0.02, a[1]), TimingSource.ALIGNED))
                    } else {
                        val e = est[i]
                        allWords.add(TimedWord(i, tok, e.start ?: 0.0, e.end, TimingSource.ESTIMATED))
                    }
                }
            } else {
                project.slices.forEach { slice ->
                    val toks = SyncMath.tokens(slice.scene.narration)
                    val sceneWords = slice.scene.sync?.words.orEmpty()
                    val est = if (sceneWords.size == toks.size && sceneWords.all { it.start != null }) null
                    else SyncMath.words(toks, slice.start, slice.end, silences)

                    toks.forEachIndexed { k, tok ->
                        val a = aligned?.getOrNull(globalIdx)
                        val prev = existing?.words?.getOrNull(globalIdx)
                        val word = when {
                            prev != null && prev.locked && prev.text.equals(tok, ignoreCase = true) ->
                                prev.copy(index = globalIdx)
                            a != null && a[0].isFinite() && a[1].isFinite() ->
                                TimedWord(globalIdx, tok, a[0], maxOf(a[0] + 0.02, a[1]), TimingSource.ALIGNED)
                            est == null -> {
                                val sw = sceneWords[k]
                                TimedWord(globalIdx, tok, sw.start ?: slice.start, maxOf((sw.start ?: slice.start) + 0.02, sw.end), TimingSource.ESTIMATED)
                            }
                            else -> {
                                val ew = est[k]
                                TimedWord(globalIdx, tok, ew.start ?: slice.start, maxOf((ew.start ?: slice.start) + 0.02, ew.end), TimingSource.ESTIMATED)
                            }
                        }
                        allWords.add(word)
                        globalIdx++
                    }
                }
            }
            val timeline = AudioMasterTimeline(
                audioSha256 = audioSha256,
                audioDuration = maxOf(0.01, audioDuration),
                words = allWords,
                pauses = silences,
                markers = existing?.markers.orEmpty(),
                cues = existing?.cues.orEmpty(),
                snapMode = existing?.snapMode ?: SnapMode.WORD,
            )
            timeline.propagateCueAnchors()
            return timeline
        }

        /** Groups timed words into sentences and paragraphs using punctuation and pause gaps. */
        fun segmentSentences(words: List<TimedWord>, pauses: List<Pair<Double, Double>>): List<SentenceSegment> {
            if (words.isEmpty()) return emptyList()
            val out = ArrayList<SentenceSegment>()
            var startIdx = 0
            var para = 0
            for (i in words.indices) {
                val w = words[i]
                val next = words.getOrNull(i + 1)
                val gap = if (next != null) next.start - w.end else 0.0
                val endsPunct = w.text.isNotEmpty() && w.text.last() in ".!?"
                val longPause = gap >= 0.65
                val paraBreak = gap >= 1.15 || (endsPunct && gap >= 0.85)
                val count = i - startIdx + 1
                if (i == words.lastIndex || endsPunct || longPause || count >= 20) {
                    val text = words.subList(startIdx, i + 1).joinToString(" ") { it.text }
                    out.add(SentenceSegment(
                        index = out.size,
                        text = text,
                        start = words[startIdx].start,
                        end = maxOf(words[startIdx].start + 0.05, w.end),
                        wordStart = startIdx,
                        wordEndInclusive = i,
                        paragraphIndex = para,
                    ))
                    if (paraBreak) para++
                    startIdx = i + 1
                }
            }
            return out
        }

        fun fromJson(o: JSONObject): AudioMasterTimeline {
            val wordsArr = o.optJSONArray("words") ?: JSONArray()
            val words = (0 until wordsArr.length()).mapNotNull { wordsArr.optJSONObject(it)?.let { w -> TimedWord.fromJson(w, it) } }
            val pausesArr = o.optJSONArray("pauses") ?: JSONArray()
            val pauses = (0 until pausesArr.length()).mapNotNull { i ->
                pausesArr.optJSONArray(i)?.let { p -> p.optDouble(0) to p.optDouble(1) }
            }
            val markersArr = o.optJSONArray("markers") ?: JSONArray()
            val markers = (0 until markersArr.length()).mapNotNull { markersArr.optJSONObject(it)?.let(TimingMarker::fromJson) }
            val cuesArr = o.optJSONArray("cues") ?: JSONArray()
            val cues = (0 until cuesArr.length()).mapNotNull { cuesArr.optJSONObject(it)?.let(VisualCue::fromJson) }
            val snap = SnapMode.values().firstOrNull { it.name == o.optString("snapMode") } ?: SnapMode.WORD
            val tl = AudioMasterTimeline(
                audioSha256 = o.optString("audioSha256"),
                audioDuration = o.optDouble("audioDuration", 1.0),
                words = words,
                pauses = pauses,
                markers = markers,
                cues = cues,
                snapMode = snap,
            )
            val sentArr = o.optJSONArray("sentences")
            if (sentArr != null && sentArr.length() == tl.sentences.size) {
                tl.sentences = tl.sentences.mapIndexed { idx, seg ->
                    val saved = sentArr.optJSONObject(idx)
                    val assigned = if (saved != null && saved.has("scene") && !saved.isNull("scene")) saved.optInt("scene") else null
                    seg.copy(assignedSceneIndex = assigned)
                }
            }
            return tl
        }
    }
}
