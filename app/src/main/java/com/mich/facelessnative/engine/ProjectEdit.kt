package com.mich.facelessnative.engine

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** Manual editing. Every edit changes the project JSON, which is then parsed again. */
object ProjectEdit {
    private const val LEN = "_len"

    /** The project as JSON with its scenes in their current order. */
    fun canonical(p: Project): JSONObject {
        val root = JSONObject(p.syncedJson())
        val original = JSONObject(p.source).optJSONArray("scenes") ?: JSONArray()
        // Persist absolute clip positions for every scene, not only narration-synced projects.
        // This makes blank gaps first-class and prevents ripple edits when a clip is trimmed.
        val synced = true
        val scenes = p.slices.map { slice ->
            val sc = slice.scene
            val from = original.optJSONObject(sc.sourceIndex)
            val o = if (from != null) JSONObject(from.toString())
            else JSONObject().put("kind", sc.kind).put("seed", sc.seed)
            o.put("name", sc.name).put("kicker", sc.kicker).put("narration", sc.narration)
                .put("transition", sc.transition).put("durationSec", sc.durationSec)
            sc.timeRemap?.let { tr ->
                o.put("timeRemap", JSONObject().put("curve", tr.curve).put("speed", tr.speed)
                    .put("holdStart", tr.holdStart).put("holdEnd", tr.holdEnd))
            } ?: o.remove("timeRemap")
            if (synced) {
                val words = JSONArray()
                val tokens = SyncMath.tokens(sc.narration)
                sc.sync?.words.orEmpty().forEachIndexed { i, w ->
                    val item = JSONObject().put("w", tokens.getOrElse(i) { "" }).put("e", w.end)
                    w.start?.let { item.put("s", it) }
                    words.put(item)
                }
                o.put("sync", JSONObject().put("startSec", slice.start).put("endSec", slice.end)
                    .put("fit", sc.sync?.fit ?: false).put("stretch", sc.sync?.stretch ?: false).put("words", words))
            }
            o
        }
        setScenes(root, scenes)
        return root
    }

    fun scenes(root: JSONObject): List<JSONObject> {
        val a = root.optJSONArray("scenes") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    fun layers(scene: JSONObject): List<JSONObject> {
        val a = scene.optJSONArray("draw") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    fun setScenes(root: JSONObject, list: List<JSONObject>) {
        root.put("scenes", JSONArray().also { a -> list.forEach { a.put(it) } })
    }

    fun setLayers(scene: JSONObject, list: List<JSONObject>) {
        scene.put("draw", JSONArray().also { a -> list.forEach { a.put(it) } })
    }

    private fun length(scene: JSONObject): Double {
        val set = scene.optDouble(LEN)
        if (!set.isNaN()) return set
        val s = scene.optJSONObject("sync") ?: return scene.optDouble("durationSec", 2.4)
        return s.optDouble("endSec") - s.optDouble("startSec")
    }

    /** Lays synced scenes end to end again after a scene was added, removed, moved or resized. */
    private fun retime(list: List<JSONObject>, lead: Double) {
        var cursor = lead
        for (o in list) {
            val len = max(.2, length(o))
            val s = o.optJSONObject("sync")
            if (s != null) {
                val start = s.optDouble("startSec")
                val scale = len / max(.01, s.optDouble("endSec") - start)
                val words = s.optJSONArray("words") ?: JSONArray()
                for (i in 0 until words.length()) {
                    val w = words.optJSONObject(i) ?: continue
                    w.put("e", cursor + (w.optDouble("e") - start) * scale)
                    if (w.has("s")) w.put("s", cursor + (w.optDouble("s") - start) * scale)
                }
                s.put("startSec", cursor).put("endSec", cursor + len)
            }
            o.put(LEN, null)
            cursor += len
        }
    }

    /** Silence before the first scene, which edits must keep so the narration stays lined up. */
    private fun lead(list: List<JSONObject>) = list.firstOrNull()?.optJSONObject("sync")?.optDouble("startSec") ?: 0.0

    fun move(root: JSONObject, from: Int, to: Int) {
        val list = scenes(root).toMutableList()
        val start = lead(list)
        if (from !in list.indices || to !in list.indices) return
        list.forEach { it.put(LEN, length(it)) }
        list.add(to, list.removeAt(from))
        retime(list, start)
        setScenes(root, list)
    }

    fun duplicate(root: JSONObject, index: Int) {
        val list = scenes(root).toMutableList()
        val start = lead(list)
        val source = list.getOrNull(index) ?: return
        list.add(index + 1, JSONObject(source.toString()))
        retime(list, start)
        setScenes(root, list)
    }

    fun delete(root: JSONObject, index: Int) {
        val list = scenes(root).toMutableList()
        if (list.size < 2 || index !in list.indices) return
        // Deletion removes only this clip; later clips keep their master-clock positions.
        list.removeAt(index)
        setScenes(root, list)
    }

    fun addAfter(root: JSONObject, index: Int) {
        val list = scenes(root).toMutableList()
        val start = lead(list)
        val o = JSONObject().put("kind", "draw").put("name", "New scene").put("kicker", "")
            .put("narration", "").put("durationSec", 3.0).put("transition", "fade")
            .put("seed", list.size + 1).put("draw", JSONArray())
        if (list.any { it.has("sync") }) {
            o.put("sync", JSONObject().put("startSec", 0.0).put("endSec", 3.0)
                .put("fit", true).put("stretch", false).put("words", JSONArray()))
        }
        list.add((index + 1).coerceIn(0, list.size), o)
        retime(list, start)
        setScenes(root, list)
    }

    fun changeLength(root: JSONObject, index: Int, delta: Double) {
        val list = scenes(root)
        val o = list.getOrNull(index) ?: return
        val sync = o.optJSONObject("sync")
        val oldLen = if (sync != null) (sync.optDouble("endSec") - sync.optDouble("startSec")).coerceAtLeast(.2)
                     else o.optDouble("durationSec", 2.4).coerceAtLeast(.2)
        val nextLen = max(.4, oldLen + delta)
        if (sync != null) {
            val start = sync.optDouble("startSec")
            val oldEnd = sync.optDouble("endSec")
            val scale = nextLen / max(.01, oldEnd - start)
            val words = sync.optJSONArray("words") ?: JSONArray()
            for (i in 0 until words.length()) {
                val w = words.optJSONObject(i) ?: continue
                w.put("e", start + (w.optDouble("e") - start) * scale)
                if (w.has("s")) w.put("s", start + (w.optDouble("s") - start) * scale)
            }
            sync.put("endSec", start + nextLen)
        } else o.put("durationSec", nextLen)
    }

    /** Sets scene playback rate by changing its timeline duration while preserving its start time. */
    fun setSpeed(root: JSONObject, index: Int, speed: Double) {
        val o = scenes(root).getOrNull(index) ?: return
        val next = speed.coerceIn(0.25, 4.0)
        val previous = o.optDouble("playbackSpeed", 1.0).coerceIn(0.25, 4.0)
        val ratio = previous / next
        val sync = o.optJSONObject("sync")
        if (sync != null) {
            val start = sync.optDouble("startSec")
            val oldEnd = sync.optDouble("endSec")
            val newEnd = start + max(.4, (oldEnd - start) * ratio)
            val words = sync.optJSONArray("words") ?: JSONArray()
            for (i in 0 until words.length()) {
                val w = words.optJSONObject(i) ?: continue
                w.put("e", start + (w.optDouble("e") - start) * ratio)
                if (w.has("s")) w.put("s", start + (w.optDouble("s") - start) * ratio)
            }
            sync.put("endSec", newEnd)
        } else {
            o.put("durationSec", max(.4, o.optDouble("durationSec", 2.4) * ratio))
        }
        o.put("playbackSpeed", next)
    }

    /** Applies non-destructive internal animation retiming; clip start/end and audio timing do not move. */
    fun setTimeRemap(
        root: JSONObject,
        index: Int,
        curve: String,
        speed: Double,
        holdStart: Double,
        holdEnd: Double,
    ) {
        val scene = scenes(root).getOrNull(index) ?: return
        val safeCurve = curve.takeIf { it in setOf("linear", "easeIn", "easeOut", "easeInOut", "punchFinish", "slowBuild") } ?: "linear"
        scene.put("timeRemap", JSONObject()
            .put("curve", safeCurve)
            .put("speed", speed.coerceIn(0.25, 4.0))
            .put("holdStart", holdStart.coerceIn(0.0, 0.45))
            .put("holdEnd", holdEnd.coerceIn(0.0, 0.45)))
    }

    fun clearTimeRemap(root: JSONObject, index: Int) {
        scenes(root).getOrNull(index)?.remove("timeRemap")
    }

    /** New narration drops the old word times; they are estimated again from the new words. */
    fun setNarration(scene: JSONObject, text: String) {
        if (scene.optString("narration") == text) return
        scene.put("narration", text)
        scene.optJSONObject("sync")?.put("words", JSONArray())
    }

    fun newLayer(type: String): JSONObject {
        val o = JSONObject().put("type", type).put("stroke", "#f6c453")
        fun point(x: Double, y: Double) = JSONArray().put(x).put(y)
        when (type) {
            "rect" -> o.put("x", .35).put("y", .35).put("width", .3).put("height", .3).put("radius", .01)
            "circle" -> o.put("x", .5).put("y", .5).put("r", .15)
            "line" -> o.put("x1", .2).put("y1", .5).put("x2", .8).put("y2", .5).put("strokeWidth", .006)
            "polygon" -> o.put("points", JSONArray().put(point(.5, .25)).put(point(.75, .7)).put(point(.25, .7)))
            "text" -> o.put("x", .5).put("y", .5).put("size", .07).put("text", "Text").put("color", "#f7f4ec")
        }
        return o
    }

    fun freehand(points: List<Pair<Double, Double>>): JSONObject {
        val a = JSONArray()
        points.forEach { a.put(JSONArray().put(it.first).put(it.second)) }
        return JSONObject().put("type", "polyline").put("stroke", "#f6c453").put("strokeWidth", .006).put("points", a)
    }

    private fun shiftKeys(layer: JSONObject, prop: String, delta: Double) {
        val tracks = layer.optJSONArray("tracks") ?: return
        for (i in 0 until tracks.length()) {
            val track = tracks.optJSONObject(i) ?: continue
            if (track.optString("prop") != prop) continue
            val keys = track.optJSONArray("keys") ?: continue
            for (k in 0 until keys.length()) {
                val key = keys.optJSONObject(k) ?: continue
                key.put("v", key.optDouble("v") + delta)
            }
        }
    }

    /** Moves a layer by a fraction of the stage, including its position keyframes. */
    fun moveLayer(layer: JSONObject, dx: Double, dy: Double) {
        for ((name, delta) in listOf("x" to dx, "x1" to dx, "x2" to dx, "y" to dy, "y1" to dy, "y2" to dy)) {
            if (layer.has(name)) {
                layer.put(name, layer.optDouble(name) + delta)
                shiftKeys(layer, name, delta)
            }
        }
        val points = layer.optJSONArray("points") ?: return
        val moved = JSONArray()
        for (i in 0 until points.length()) {
            val p = points.optJSONArray(i)
            if (p != null) moved.put(JSONArray().put(p.optDouble(0) + dx).put(p.optDouble(1) + dy))
            else points.optJSONObject(i)?.let {
                moved.put(JSONObject().put("x", it.optDouble("x") + dx).put("y", it.optDouble("y") + dy))
            }
        }
        layer.put("points", moved)
    }

    fun resizeLayer(layer: JSONObject, factor: Double) {
        for (name in listOf("width", "height", "w", "h", "r", "size")) {
            if (layer.has(name)) layer.put(name, layer.optDouble(name) * factor)
        }
        // "radius" is the size of a circle written with the web alias, but the corner of a rect.
        if (layer.optString("type") == "circle" && layer.has("radius")) layer.put("radius", layer.optDouble("radius") * factor)
        if (layer.has("x1")) {
            val cx = (layer.optDouble("x1") + layer.optDouble("x2")) / 2
            val cy = (layer.optDouble("y1") + layer.optDouble("y2")) / 2
            for (n in listOf("x1", "x2")) layer.put(n, cx + (layer.optDouble(n) - cx) * factor)
            for (n in listOf("y1", "y2")) layer.put(n, cy + (layer.optDouble(n) - cy) * factor)
        }
        val points = layer.optJSONArray("points") ?: return
        val list = (0 until points.length()).mapNotNull { points.optJSONArray(it) }
        if (list.isEmpty()) return
        val cx = list.sumOf { it.optDouble(0) } / list.size
        val cy = list.sumOf { it.optDouble(1) } / list.size
        val out = JSONArray()
        list.forEach {
            out.put(JSONArray().put(cx + (it.optDouble(0) - cx) * factor).put(cy + (it.optDouble(1) - cy) * factor))
        }
        layer.put("points", out)
    }

    val presets = listOf("fade in", "draw on", "pulse", "rise", "spin", "none")

    /** Replaces the layer's keyframe tracks with one of the web app's presets. */
    fun animate(layer: JSONObject, preset: String) {
        fun key(t: Double, v: Double) = JSONObject().put("t", t).put("v", v).put("ease", "easeInOut")
        fun track(prop: String, vararg keys: JSONObject) =
            JSONObject().put("prop", prop).put("keys", JSONArray().also { a -> keys.forEach { a.put(it) } })
        val o = layer.optDouble("opacity", 1.0)
        val tracks = JSONArray()
        when (preset) {
            "fade in" -> tracks.put(track("opacity", key(0.0, 0.0), key(.18, o), key(1.0, o)))
            "draw on" -> tracks.put(track("progress", key(.05, 0.0), key(.65, 1.0), key(1.0, 1.0)))
            "pulse" -> tracks.put(track("opacity", key(0.0, .35), key(.4, 1.0), key(.7, .65), key(1.0, 1.0)))
            "rise" -> {
                if (layer.has("y")) {
                    val y = layer.optDouble("y")
                    tracks.put(track("y", key(0.0, y + .08), key(.35, y), key(1.0, y)))
                }
                tracks.put(track("opacity", key(0.0, 0.0), key(.2, o), key(1.0, o)))
            }
            "spin" -> tracks.put(track("rotation", key(0.0, -.12), key(.55, .12), key(1.0, -.06)))
        }
        layer.put("tracks", tracks)
    }
}
