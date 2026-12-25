package com.mich.facelessnative.engine

import org.json.JSONArray
import org.json.JSONObject

// Times here are TimeSpec values: plain numbers keep their 0..1 progress meaning, and narration anchors
// such as "word:launch" are converted to progress when the frame is drawn.
class Key(val t: TimeSpec, val v: Double, val ease: String?)
class Timing(val start: TimeSpec, val end: TimeSpec, val enter: String, val exit: String, val pulse: Boolean, val motion: String = "")
class Morph(val to: Layer, val start: TimeSpec, val end: TimeSpec, val ease: String)
class Repeat(val kind: String, val count: Int, val cx: Double, val cy: Double, val radius: Double,
             val startAngle: Double, val sweep: Double, val dx: Double, val dy: Double)
class Shadow(val color: String, val x: Double, val y: Double, val blur: Double)
class Gradient(val colors: List<String>, val angle: Double)

class Layer(o: JSONObject) {
    val type: String = o.optString("type")
    val id: String = o.optString("id")
    val nums: Map<String, Double> = HashMap<String, Double>().also { m ->
        val names = o.keys()
        while (names.hasNext()) {
            val k = names.next()
            (o.opt(k) as? Number)?.let { m[k] = it.toDouble() }
        }
        // Import aliases accepted by the web app.
        if (type == "rect") { m["w"]?.let { m.putIfAbsent("width", it) }; m["h"]?.let { m.putIfAbsent("height", it) } }
        if (type == "circle") m["radius"]?.let { m.putIfAbsent("r", it) }
    }
    val fill: String? = o.str("fill")
    val stroke: String? = o.str("stroke")
    val color: String? = o.str("color")
    val text: String = o.str("text") ?: o.str("label") ?: ""
    val font: String = o.str("font") ?: "sans"
    val align: String = o.str("align") ?: "center"
    val direction: String = o.str("direction") ?: "out"
    val preset: String? = o.str("preset")
    val follow: String? = o.str("follow")
    val smooth = o.optBoolean("smooth")
    val closed = o.optBoolean("closed")
    val wire = o.optBoolean("wire")
    val dash: List<Double> = o.optJSONArray("dash")?.numbers()
        ?: nums["dash"]?.let { listOf(it, it) } ?: emptyList()
    val colors: List<String> = o.optJSONArray("colors")?.strings() ?: emptyList()
    val points: List<Pair<Double, Double>> = o.optJSONArray("points")?.let { a ->
        (0 until a.length()).mapNotNull { i ->
            val p = a.optJSONArray(i)
            if (p != null) p.optDouble(0) to p.optDouble(1)
            else a.optJSONObject(i)?.let { it.optDouble("x") to it.optDouble("y") }
        }
    } ?: emptyList()
    val vertices: List<DoubleArray> = o.optJSONArray("vertices")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONArray(it)?.numbers()?.toDoubleArray() }
    } ?: emptyList()
    val faces: List<List<Int>> = o.optJSONArray("faces")?.let { a ->
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.numbers()?.map { it.toInt() } }
    } ?: emptyList()
    val gradient: Gradient? = o.optJSONObject("gradient")?.let {
        val c = it.optJSONArray("colors")?.strings() ?: emptyList()
        if (c.size < 2) null else Gradient(c, it.optDouble("angle", Math.PI / 2))
    }
    val shadow: Shadow? = o.optJSONObject("shadow")?.let {
        Shadow(it.str("color") ?: "#000000", it.optDouble("x", 0.0), it.optDouble("y", .012), it.optDouble("blur", .02))
    }
    val timing: Timing? = o.optJSONObject("timing")?.let {
        Timing(TimeSpec.cue(it.plain("at"), false) ?: TimeSpec.parse(it.plain("start"), false, TimeSpec.progress(0.0)),
            TimeSpec.parse(it.plain("end"), false, TimeSpec.progress(1.0)),
            it.str("enter") ?: "fade", it.str("exit") ?: "none", it.optBoolean("pulse"), it.str("motion") ?: "")
    }
    val tracks: List<Pair<String, List<Key>>> = o.optJSONArray("tracks")?.objects()?.map { it.optString("prop") to keys(it) } ?: emptyList()
    val alongKeys: List<Key>? = o.optJSONObject("along")?.let { keys(it) }
    val morph: Morph? = o.optJSONObject("morph")?.let { m ->
        m.optJSONObject("to")?.let {
            Morph(Layer(it), TimeSpec.parse(m.plain("start"), false, TimeSpec.progress(0.0)),
                TimeSpec.parse(m.plain("end"), false, TimeSpec.progress(1.0)), m.str("ease") ?: "easeInOut")
        }
    }
    /** Effects (v1.7): shake, wiggle, spin, pulse, flicker, blur, typewriter, countUp. Times are seconds. */
    val effects: List<Fx> = o.optJSONArray("effects")?.objects()?.mapNotNull { Fx.parse(it.toPlain()) } ?: emptyList()
    val repeat: Repeat? = o.optJSONObject("repeat")?.let {
        Repeat(it.optString("kind"), it.optInt("count", 1), it.optDouble("cx", .5), it.optDouble("cy", .5),
            it.optDouble("radius", .2), it.optDouble("startAngle", -Math.PI / 2), it.optDouble("sweep", Math.PI * 2),
            it.optDouble("dx", .1), it.optDouble("dy", 0.0))
    }

    fun num(name: String, fallback: Double) = nums[name] ?: fallback

    /** Keyframes keep their order in the file; the renderer sorts them once their anchors are resolved. */
    private fun keys(o: JSONObject) = (o.optJSONArray("keys")?.objects() ?: emptyList())
        .mapNotNull { k -> TimeSpec.parse(k.plain("t"), false)?.let { Key(it, k.optDouble("v"), k.str("ease")) } }
}

private fun JSONObject.str(name: String): String? = opt(name) as? String
private fun JSONArray.numbers() = (0 until length()).map { optDouble(it) }
private fun JSONArray.strings() = (0 until length()).map { optString(it) }
private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

/** A JSON value as plain Kotlin data (Map, List, String, Number, Boolean or null), so the pure parsers can read it. */
private fun plainValue(v: Any?): Any? = when (v) {
    is JSONObject -> v.toPlain()
    is JSONArray -> (0 until v.length()).map { plainValue(v.opt(it)) }
    JSONObject.NULL -> null
    else -> v
}

private fun JSONObject.plain(name: String): Any? = plainValue(opt(name))

fun JSONObject.toPlain(): Map<String, Any?> = keys().asSequence().associateWith { plainValue(opt(it)) }

class Word(val end: Double, val start: Double? = null)
class Sync(val start: Double?, val end: Double?, val fit: Boolean, val words: List<Word>, val stretch: Boolean = false)
class Meter(val label: String, val value: Double, val color: String = "signal")
class Scene(
    val name: String, val kind: String, val kicker: String, val narration: String, val keywords: List<String>,
    val durationSec: Double, val transition: String, val seed: Int, val layers: List<Layer>, val sync: Sync?,
    val sourceIndex: Int = -1,
    /** Scene camera (v1.7). Null means the camera stays on the full stage. */
    val camera: CameraTrack? = null,
    val labels: List<String> = emptyList(),
    val subLabels: List<String> = emptyList(),
    val meters: List<Meter> = emptyList(),
    val energy: Double = 0.62,
    val timeRemap: SceneTimeRemap? = null,
) {
    /** Cached lookup map so DrawEngine never allocates a HashMap per frame. */
    val layerById: Map<String, Layer> by lazy {
        val map = HashMap<String, Layer>(layers.size)
        for (l in layers) if (l.id.isNotEmpty()) map[l.id] = l
        map
    }
    fun withSync(value: Sync?) = Scene(name, kind, kicker, narration, keywords, durationSec, transition, seed, layers, value, sourceIndex, camera, labels, subLabels, meters, energy, timeRemap)
    fun withNarration(text: String) = Scene(name, kind, kicker, text, keywords, durationSec, transition, seed, layers, sync, sourceIndex, camera, labels, subLabels, meters, energy, timeRemap)
    fun withMeta(newName: String = name, newTransition: String = transition, newKind: String = kind) =
        Scene(newName, newKind, kicker, narration, keywords, durationSec, newTransition, seed, layers, sync, sourceIndex, camera, labels, subLabels, meters, energy, timeRemap)
}
class Style(
    val energy: Double, val particleDensity: Double, val glow: Double, val grain: Double, val vignette: Double,
    val grid: Boolean, val particles: Boolean, val captions: Boolean, val footer: Boolean, val title: Boolean, val karaoke: Boolean,
)
class Theme(val bgTop: String, val bgBottom: String, val grid: String, val signal: String, val listener: String,
            val accent: String, val text: String, val textDim: String,
            val paper: Boolean = false)

class Slice(val index: Int, val scene: Scene, val start: Double, var end: Double, val anim: Double, val fit: Boolean,
            val stretch: Boolean = false) {
    val duration get() = end - start
}

class Project(
    val name: String, val aspect: String, val title1: String, val title2: String, val footerLabel: String,
    val theme: Theme, val style: Style, val scenes: List<Scene>, val captionsAuto: Boolean, val hasVoiceover: Boolean,
    val source: String,
    val visualCues: List<VisualCue> = emptyList(),
    val audioFirstMeta: JSONObject? = null,
    /** The shape the visuals were made for. Changing [aspect] never changes it. */
    val designAspect: String = aspect,
    val themeId: String = "obsidian-gold",
    /** Global audio-to-visual sync offset in seconds (positive delays visuals relative to audio). */
    val syncOffsetSec: Double = 0.0,
) {
    val slices: List<Slice> = buildList<Slice> {
        var cursor = 0.0
        scenes.forEachIndexed { i, s ->
            val anim = maxOf(.2, s.durationSec)
            // Synced clips own absolute master-clock positions. Preserve intentional gaps
            // (and do not ripple later clips when an earlier clip is trimmed).
            val start = s.sync?.start?.coerceAtLeast(0.0) ?: cursor
            val end = s.sync?.end?.let { maxOf(start + .05, it) } ?: (start + anim)
            add(Slice(i, s, start, end, anim, s.sync?.fit ?: false, s.sync?.stretch ?: false))
            cursor = maxOf(cursor, end)
        }
        // Deliberate gaps are first-class timeline space. Never stretch a clip to its neighbour.
    }
    val total: Double get() = slices.maxOfOrNull { it.end } ?: 0.0

    /**
     * A copy whose timeline lasts [seconds]: every scene is stretched or shortened by the
     * same factor. A longer scene holds its last picture; a shorter one plays faster.
     * The imported project itself is not changed.
     */
    fun fittedTo(seconds: Double): Project {
        if (total <= 0 || seconds <= 0) return this
        val k = seconds / total
        val timed = slices.map { s ->
            s.scene.withSync(Sync(s.start * k, s.end * k, true,
                s.scene.sync?.words.orEmpty().map { w -> Word(w.end * k, w.start?.let { it * k }) }, s.scene.sync?.stretch ?: false))
        }
        return Project(name, aspect, title1, title2, footerLabel, theme, style, timed, captionsAuto, hasVoiceover, source, visualCues, audioFirstMeta, designAspect, themeId, syncOffsetSec)
    }

    /** A copy with one new [Sync] per scene. */
    fun withSyncs(syncs: List<Sync>) = Project(name, aspect, title1, title2, footerLabel, theme, style,
        scenes.mapIndexed { i, s -> s.withSync(syncs[i]) }, captionsAuto, hasVoiceover, source, visualCues, audioFirstMeta, designAspect, themeId, syncOffsetSec)

    /** A copy with updated scenes, cues, or master metadata without mutating original visuals. */
    fun withScenes(newScenes: List<Scene>) = Project(
        name, aspect, title1, title2, footerLabel, theme, style, newScenes,
        captionsAuto, hasVoiceover, source, visualCues, audioFirstMeta, designAspect, themeId, syncOffsetSec,
    )

    /**
     * A copy whose scene word timings come from the transcript editor's master timeline (v1.7), so narration
     * anchors and captions follow manual retiming. Only scenes that already have a sync block are changed, and
     * slice timing is untouched. Does nothing when the word count does not match the narration.
     */
    fun withWordTimes(words: List<Pair<Double, Double>>): Project {
        val counts = scenes.map { SyncMath.tokens(it.narration).size }
        if (words.size != counts.sum()) return this
        var at = 0
        val updated = scenes.mapIndexed { i, sc ->
            val n = counts[i]
            val part = words.subList(at, at + n)
            at += n
            val sync = sc.sync
            if (sync == null || n == 0) sc
            else sc.withSync(Sync(sync.start, sync.end, sync.fit, part.map { (s, e) -> Word(e, s) }, sync.stretch))
        }
        return withScenes(updated)
    }

    fun withCues(cues: List<VisualCue>) = Project(
        name, aspect, title1, title2, footerLabel, theme, style, scenes,
        captionsAuto, hasVoiceover, source, cues, audioFirstMeta, designAspect, themeId, syncOffsetSec,
    )

    fun withAudioFirstMeta(meta: JSONObject?) = Project(
        name, aspect, title1, title2, footerLabel, theme, style, scenes,
        captionsAuto, hasVoiceover, source, visualCues, meta, designAspect, themeId, syncOffsetSec,
    )

    /** A copy rendered at a different aspect ratio, written "width:height". */
    fun withAspect(newAspect: String) = Project(
        name, newAspect, title1, title2, footerLabel, theme, style, scenes,
        captionsAuto, hasVoiceover, source, visualCues, audioFirstMeta, designAspect, themeId, syncOffsetSec,
    )

    /** A copy with a global audio-to-visual offset in seconds. */
    fun withSyncOffset(offsetSec: Double) = Project(
        name, aspect, title1, title2, footerLabel, theme, style, scenes,
        captionsAuto, hasVoiceover, source, visualCues, audioFirstMeta, designAspect, themeId, offsetSec,
    )

    /** Splits the scene covering [atTime] into two independent slices sharing the same visual JSON layers. */
    fun splitSceneAt(sceneIndex: Int, atTime: Double): Project {
        val sl = slices.getOrNull(sceneIndex) ?: return this
        val cut = atTime.coerceIn(sl.start + 0.2, sl.end - 0.2)
        if (sl.end - sl.start < 0.45) return this
        val toks = SyncMath.tokens(sl.scene.narration)
        val frac = ((cut - sl.start) / maxOf(0.01, sl.duration)).coerceIn(0.1, 0.9)
        val splitWord = if (toks.size >= 2) (toks.size * frac).toInt().coerceIn(1, toks.lastIndex) else toks.size
        val existingWords = sl.scene.sync?.words.orEmpty()
        val firstWords = if (existingWords.size == toks.size) existingWords.take(splitWord) else emptyList()
        val secondWords = if (existingWords.size == toks.size) existingWords.drop(splitWord) else emptyList()

        val firstText = if (toks.size >= 2) toks.take(splitWord).joinToString(" ") else sl.scene.narration
        val secondText = if (toks.size >= 2) toks.drop(splitWord).joinToString(" ") else sl.scene.narration
        val st = sl.scene.sync?.stretch ?: false

        val first = sl.scene.withNarration(firstText)
            .withSync(Sync(sl.start, cut, true, firstWords, st))
        val second = sl.scene.withMeta(newName = "${sl.scene.name} (B)")
            .withNarration(secondText)
            .withSync(Sync(cut, sl.end, true, secondWords, st))

        val out = scenes.toMutableList()
        out.removeAt(sceneIndex)
        out.add(sceneIndex, first)
        out.add(sceneIndex + 1, second)
        return withScenes(out)
    }

    /** Moves a scene clip earlier or later while preserving the total narration timebase. */
    fun moveSceneOrder(fromIndex: Int, toIndex: Int): Project {
        if (fromIndex !in scenes.indices || toIndex !in scenes.indices || fromIndex == toIndex) return this
        val oldSlices = slices
        val reordered = scenes.toMutableList()
        val moved = reordered.removeAt(fromIndex)
        reordered.add(toIndex, moved)
        val synced = reordered.mapIndexed { i, sc ->
            val slot = oldSlices[i]
            sc.withSync(Sync(slot.start, slot.end, true, sc.sync?.words.orEmpty(), sc.sync?.stretch ?: false))
        }
        return withScenes(synced)
    }

    /** Updates only the selected clip. Adjacent clips retain their absolute positions, leaving gaps. */
    fun updateSliceBounds(sceneIndex: Int, newStart: Double, newEnd: Double, maxDuration: Double): Project {
        val current = slices
        if (sceneIndex !in current.indices) return this
        val old = current[sceneIndex]
        val minDur = 0.2
        val latest = maxOf(maxDuration, total, newEnd)
        val s = newStart.coerceIn(0.0, maxOf(0.0, latest - minDur))
        val e = newEnd.coerceIn(s + minDur, latest)
        val oldDur = maxOf(0.01, old.duration)
        val newDur = e - s
        val sc = old.scene
        val words = sc.sync?.words.orEmpty().map { w ->
            val wf = w.start?.let { ((it - old.start) / oldDur).coerceIn(0.0, 1.0) }
            val wef = ((w.end - old.start) / oldDur).coerceIn(0.0, 1.0)
            Word(s + wef * newDur, wf?.let { s + it * newDur })
        }
        val updated = scenes.toMutableList()
        updated[sceneIndex] = sc.withSync(Sync(s, e, true, words, sc.sync?.stretch ?: false))
        return withScenes(updated)
    }

    /**
     * Builds a new timed timeline by assigning imported JSON visuals to specific narration sentences
     * (used by Assisted Sync and approved Script-to-Visual Matching).
     */
    fun applySentenceAssignments(
        assignments: List<Pair<SentenceSegment, Int>>,
        libraryScenes: List<Scene>,
        duration: Double,
        silences: List<Pair<Double, Double>>,
        stretch: Boolean,
    ): Project {
        if (assignments.isEmpty() || libraryScenes.isEmpty()) return this
        val ordered = assignments.sortedBy { it.first.start }
        val built = ordered.mapIndexed { i, (seg, scIdx) ->
            val base = libraryScenes[scIdx.coerceIn(libraryScenes.indices)]
            val start = if (i == 0) 0.0 else seg.start.coerceIn(0.0, duration)
            val end = if (i == ordered.lastIndex) maxOf(duration, seg.end) else ordered[i + 1].first.start.coerceIn(start + 0.1, duration)
            val toks = SyncMath.tokens(seg.text)
            val words = SyncMath.words(toks, start, end, silences)
            base.withNarration(seg.text).withSync(Sync(start, end, true, words, stretch))
        }
        return withScenes(built)
    }

    /** The imported JSON with this copy's timing and audioFirstSync metadata written in. */
    fun syncedJson(): String {
        val root = JSONObject(source)
        root.put("aspectRatio", aspect)
        root.put("designAspect", designAspect)
        val list = root.optJSONArray("scenes") ?: JSONArray()
        if (scenes.size == list.length()) {
            var n = 0
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val sc = scenes[n++]
                val sync = sc.sync
                if (sync != null) {
                    val words = JSONArray()
                    val tokens = SyncMath.tokens(sc.narration)
                    sync.words.forEachIndexed { w, word ->
                        val item = JSONObject().put("w", tokens.getOrElse(w) { "" }).put("e", word.end)
                        word.start?.let { item.put("s", it) }
                        words.put(item)
                    }
                    o.put("narration", sc.narration)
                    o.put("sync", JSONObject().put("startSec", sync.start).put("endSec", sync.end)
                        .put("fit", sync.fit).put("stretch", sync.stretch).put("words", words))
                }
                sc.timeRemap?.let { tr ->
                    o.put("timeRemap", JSONObject().put("curve", tr.curve).put("speed", tr.speed)
                        .put("holdStart", tr.holdStart).put("holdEnd", tr.holdEnd))
                } ?: o.remove("timeRemap")
            }
        } else {
            // Scenes were split or reassigned: write the exact active scene sequence referencing original layer definitions.
            val origObjects = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            val newArr = JSONArray()
            scenes.forEach { sc ->
                val template = if (sc.sourceIndex in origObjects.indices) JSONObject(origObjects[sc.sourceIndex].toString())
                else JSONObject().put("kind", sc.kind).put("kicker", sc.kicker).put("durationSec", sc.durationSec).put("transition", sc.transition).put("seed", sc.seed)
                template.put("name", sc.name).put("narration", sc.narration).put("transition", sc.transition)
                sc.timeRemap?.let { tr ->
                    template.put("timeRemap", JSONObject().put("curve", tr.curve).put("speed", tr.speed)
                        .put("holdStart", tr.holdStart).put("holdEnd", tr.holdEnd))
                } ?: template.remove("timeRemap")
                sc.sync?.let { sync ->
                    val words = JSONArray()
                    val tokens = SyncMath.tokens(sc.narration)
                    sync.words.forEachIndexed { w, word ->
                        val item = JSONObject().put("w", tokens.getOrElse(w) { "" }).put("e", word.end)
                        word.start?.let { item.put("s", it) }
                        words.put(item)
                    }
                    template.put("sync", JSONObject().put("startSec", sync.start).put("endSec", sync.end)
                        .put("fit", sync.fit).put("stretch", sync.stretch).put("words", words))
                }
                newArr.put(template)
            }
            root.put("scenes", newArr)
        }
        val meta = audioFirstMeta?.let { JSONObject(it.toString()) } ?: JSONObject()
        if (visualCues.isNotEmpty() && !meta.has("cues")) {
            meta.put("cues", JSONArray().apply { visualCues.forEach { put(it.toJson()) } })
        }
        if (kotlin.math.abs(syncOffsetSec) > 1e-4) {
            meta.put("syncOffsetSec", syncOffsetSec)
        } else {
            meta.remove("syncOffsetSec")
        }
        if (meta.length() > 0) root.put("audioFirstSync", meta)
        return root.toString(2)
    }

    companion object {
        private val themes = mapOf(
            "paper-band" to Theme("#fdfdfd", "#fdfdfd", "#000000", "#ffd23f", "#2f7cf6", "#2f7cf6", "#14161f", "#8a8f99", true),
            "obsidian-gold" to Theme("#060a14", "#03050b", "#8ea6ce", "#f6c453", "#7fb2ff", "#c8f26b", "#f7f4ec", "#b8c0cc"),
            "midnight-ice" to Theme("#050b1b", "#02050d", "#7fa6d9", "#98d9ff", "#7e8cff", "#d5f06d", "#f2f7ff", "#aab8cd"),
            "noir-coral" to Theme("#0c0709", "#050304", "#b38e91", "#ffb35c", "#93a9d6", "#ff7d6b", "#fbf3ed", "#c4b5b2"),
            "charcoal-mint" to Theme("#080d0c", "#040706", "#7ca89e", "#ffd166", "#8fb6d9", "#8ff0c0", "#f3f7f1", "#aebcb4"),
        )

        fun fromJson(raw: String, visualsOnly: Boolean = false): Project {
            val root = JSONObject(raw)
            val list = root.optJSONArray("scenes")?.objects() ?: emptyList()
            require(list.isNotEmpty()) { "The project contains no scenes." }
            val scenes = list.mapIndexed { i, s ->
                val sync = if (visualsOnly) null else s.optJSONObject("sync")?.let { y ->
                    Sync((y.opt("startSec") as? Number)?.toDouble(), (y.opt("endSec") as? Number)?.toDouble(),
                        y.optBoolean("fit", true), y.optJSONArray("words")?.objects()?.map { Word(it.optDouble("e"), (it.opt("s") as? Number)?.toDouble()) } ?: emptyList(),
                        y.optBoolean("stretch"))
                }
                val labels = s.optJSONArray("labels")?.strings() ?: emptyList()
                val subLabels = s.optJSONArray("subLabels")?.strings() ?: emptyList()
                val meters = s.optJSONArray("meters")?.objects()?.map { m ->
                    Meter(m.str("label") ?: "", m.optDouble("value", 0.5).coerceIn(0.0, 1.0), m.str("color") ?: "signal")
                } ?: emptyList()
                val energy = s.optDouble("energy", 0.62).coerceIn(0.1, 1.0)
                val timeRemap = s.optJSONObject("timeRemap")?.let { tr ->
                    val curve = tr.optString("curve", "linear").takeIf {
                        it in setOf("linear", "easeIn", "easeOut", "easeInOut", "punchFinish", "slowBuild")
                    } ?: "linear"
                    SceneTimeRemap(
                        curve = curve,
                        speed = tr.optDouble("speed", 1.0).coerceIn(0.25, 4.0),
                        holdStart = tr.optDouble("holdStart", 0.0).coerceIn(0.0, 0.45),
                        holdEnd = tr.optDouble("holdEnd", 0.0).coerceIn(0.0, 0.45),
                    )
                }
                val dur = if (visualsOnly) 3.0 else s.optDouble("durationSec", 2.4).coerceAtLeast(0.5)
                Scene(
                    s.str("name") ?: "Scene ${i + 1}",
                    s.str("kind") ?: "draw",
                    s.str("kicker") ?: "",
                    s.str("narration") ?: "",
                    s.optJSONArray("keywords")?.strings() ?: emptyList(),
                    dur,
                    s.str("transition") ?: "cut",
                    s.optInt("seed", i + 1),
                    s.optJSONArray("draw")?.objects()?.map { Layer(it) } ?: emptyList(),
                    sync,
                    sourceIndex = i,
                    camera = s.optJSONObject("camera")?.toPlain()?.let { CameraTrack.parse(it) },
                    labels = labels,
                    subLabels = subLabels,
                    meters = meters,
                    energy = energy,
                    timeRemap = timeRemap,
                )
            }
            val st = root.optJSONObject("style") ?: JSONObject()
            val t = st.optJSONObject("toggles") ?: JSONObject()
            val style = Style(st.optDouble("energy", .62), st.optDouble("particleDensity", .5), st.optDouble("glowIntensity", .7),
                st.optDouble("grain", .35), st.optDouble("vignette", .55), t.optBoolean("grid", true), t.optBoolean("particles", true),
                t.optBoolean("captions", true), t.optBoolean("footer", true), t.optBoolean("title", true), t.optBoolean("karaoke", true))
            val audio = root.optJSONObject("audio")
            val meta = if (visualsOnly) null else root.optJSONObject("audioFirstSync")
            val cues = meta?.optJSONArray("cues")?.objects()?.map(VisualCue::fromJson) ?: emptyList()
            val themeKey = root.str("themeId")?.takeIf { it in themes } ?: "obsidian-gold"
            val offsetSec = meta?.optDouble("syncOffsetSec", 0.0)?.takeIf { it.isFinite() } ?: 0.0
            return Project(root.str("name") ?: "Imported project", root.str("aspectRatio") ?: "9:16",
                root.str("titleLine1") ?: "", root.str("titleLine2") ?: "", root.str("footerLabel") ?: "",
                themes.getValue(themeKey), style, scenes,
                audio?.optBoolean("captionsAuto", true) ?: true, !visualsOnly && !audio?.str("src").isNullOrEmpty(), raw, cues, meta,
                root.str("designAspect") ?: root.str("aspectRatio") ?: "9:16", themeKey, offsetSec)
        }
    }
}
