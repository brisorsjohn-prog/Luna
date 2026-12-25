// Integration test for the v1.7 feature project: parses a project JSON with the real Project.fromJson,
// checks that every narration anchor resolves to a finite time, checks several anchors against the
// narration words they name, and renders the whole timeline through the new drawing paths.
//
// Needs the engine sources plus stubs for android.graphics and org.json (see jvm-tests/README notes in
// CHANGELOG-1.7.0.md). Run with: java -cp <classes> com.mich.facelessnative.engine.FeatureProjectTestKt <project.json>
package com.mich.facelessnative.engine

import android.graphics.Canvas
import android.graphics.Typeface
import java.io.File
import kotlin.math.abs

private var passed = 0
private var failed = 0

private fun check(name: String, ok: Boolean, detail: String = "") {
    if (ok) passed++ else { failed++; println("FAIL: $name $detail") }
}

/** The scene clock, built the same way Renderer.sceneTime builds it. */
private fun contextFor(project: Project, slice: Slice): TimeCtx {
    val scene = slice.scene
    val tokens = SyncMath.tokens(scene.narration)
    val pDenom = if (slice.stretch || (slice.fit && slice.duration < slice.anim)) slice.duration else slice.anim
    val words = scene.sync?.words.orEmpty()
    if (words.size != tokens.size) return TimeCtx.build(tokens, null, null, slice.duration, pDenom)
    var prevEnd = slice.start
    val starts = ArrayList<Double>(); val ends = ArrayList<Double>()
    for (w in words) {
        starts.add((w.start ?: prevEnd) - slice.start); ends.add(w.end - slice.start); prevEnd = w.end
    }
    return TimeCtx.build(tokens, starts, ends, slice.duration, pDenom)
}

/** Absolute start time of the first word spelled [text] in the scene's narration, from its sync block. */
private fun wordStart(slice: Slice, text: String, nth: Int = 1): Double? {
    var seen = 0
    for ((i, tok) in SyncMath.tokens(slice.scene.narration).withIndex()) {
        if (TimeCtx.normalise(tok) == text) {
            seen++
            if (seen == nth) return slice.scene.sync?.words?.getOrNull(i)?.start?.minus(slice.start)
        }
    }
    return null
}

private fun Layer.allTimes(ctx: TimeCtx): List<Pair<String, Double>> {
    val out = ArrayList<Pair<String, Double>>()
    timing?.let { out.add("timing.start" to it.start.progress(ctx)); out.add("timing.end" to it.end.progress(ctx)) }
    for ((prop, keys) in tracks) keys.forEachIndexed { i, k -> out.add("track $prop key $i" to k.t.progress(ctx)) }
    for ((i, fx) in effects.withIndex()) {
        out.add("effect $i ${fx.kind} start" to fx.start.seconds(ctx))
        out.add("effect $i ${fx.kind} end" to fx.end.seconds(ctx))
    }
    return out
}

fun main(args: Array<String>) {
    val path = args.firstOrNull() ?: "feature-test-v1.7.json"
    val project = Project.fromJson(File(path).readText())

    check("five scenes", project.scenes.size == 5, "${project.scenes.size}")
    check("aspect 9:16", project.aspect == "9:16")
    check("timeline ends after 30 s", project.total > 30.0, "${project.total}")

    // 1. Every anchor and every keyframe resolves to a finite time.
    var anchors = 0
    var unresolved = 0
    for ((i, slice) in project.slices.withIndex()) {
        val ctx = contextFor(project, slice)
        for (layer in slice.scene.layers) {
            for ((name, value) in layer.allTimes(ctx)) {
                anchors++
                if (!value.isFinite()) { unresolved++; println("unresolved: scene ${i + 1} ${layer.type} $name") }
            }
        }
        slice.scene.camera?.keys?.forEachIndexed { k, key ->
            anchors++
            if (!key.at.seconds(ctx).isFinite()) { unresolved++; println("unresolved camera key scene ${i + 1} key $k") }
        }
    }
    check("all anchors resolve", unresolved == 0, "$unresolved of $anchors unresolved")
    check("anchors were found", anchors > 60, "$anchors")
    println("anchors checked: $anchors")

    // 2. Semantic checks: anchors point at the narration word they name.
    val s1 = project.slices[0]; val s2 = project.slices[1]; val s3 = project.slices[2]; val s5 = project.slices[4]
    val ctx1 = contextFor(project, s1)
    val hex = s1.scene.layers.first { it.id == "hex" }
    check("hex enters at 'welcome'", abs(hex.timing!!.start.seconds(ctx1) - (wordStart(s1, "welcome") ?: -9.0)) < 1e-9)
    val ctx2 = contextFor(project, s2)
    val typewriter = s2.scene.layers[0].effects[0]
    check("typewriter starts at 'titles'", abs(typewriter.start.seconds(ctx2) - (wordStart(s2, "titles") ?: -9.0)) < 1e-9)
    check("typewriter ends at second 'word'", abs(typewriter.end.seconds(ctx2) - (wordStart(s2, "word", 2) ?: -9.0)) < 1e-9)
    val counter = s2.scene.layers[1].effects[0]
    check("countUp ends at 'total'", abs(counter.end.seconds(ctx2) - (wordStart(s2, "total") ?: -9.0)) < 1e-9)
    val ctx3 = contextFor(project, s3)
    val cam = s3.scene.camera!!
    check("camera pushes in on 'detail'", abs(cam.sample(ctx3, wordStart(s3, "detail") ?: -9.0).zoom - 2.0) < 1e-6)
    check("camera pulls back by 'pulls'", abs(cam.sample(ctx3, (wordStart(s3, "pulls") ?: -9.0) + 0.01).zoom - 1.0) < 0.05)
    val ctx5 = contextFor(project, s5)
    check("arc draws on from sentence start", abs(s5.scene.layers[1].timing!!.start.seconds(ctx5)) < 1e-9)

    // 2b. Transcript-editor retiming: shifting every word by 1 s moves the anchors with it and leaves slices alone.
    val allWords = project.scenes.flatMap { sc -> sc.sync!!.words.map { w -> (w.start ?: w.end) to w.end } }
    val retimed = project.withWordTimes(allWords.map { (s, e) -> (s + 1.0) to (e + 1.0) })
    val ctxRetimed = contextFor(retimed, retimed.slices[0])
    val hexStartRetimed = retimed.slices[0].scene.layers.first { it.id == "hex" }.timing!!.start.seconds(ctxRetimed)
    check("anchor follows retime", abs(hexStartRetimed - ((wordStart(s1, "welcome") ?: -9.0) + 1.0)) < 1e-6, "$hexStartRetimed")
    check("slices unchanged by retime", retimed.slices.zip(project.slices).all { (a, b) -> a.start == b.start && a.end == b.end })
    check("mismatched word count is ignored", project.withWordTimes(emptyList()) === project)

    // 3. Render the whole timeline through the new paths (stub canvas: checks logic and crashes, not pixels).
    val fonts = Fonts(Typeface(), Typeface(), Typeface(), Typeface())
    val renderer = Renderer(fonts)
    var frames = 0
    var t = 0.0
    while (t <= project.total) {
        renderer.render(Canvas(), 1080, 1920, project, t)
        frames++
        t += 0.1
    }
    check("rendered every 0.1 s", frames > 300, "$frames")
    println("rendered $frames frames")

    println("PASS $passed, FAIL $failed")
    if (failed > 0) throw IllegalStateException("$failed check(s) failed")
}
