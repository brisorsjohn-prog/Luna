// JVM unit tests for the v1.7 pure-Kotlin engine modules (no Android needed).
//
// Build and run (kotlinc 2.x; the Gradle-bundled compiler works too):
//   K=path/to/kotlinc
//   $K app/src/main/java/com/mich/facelessnative/engine/{Util,Anchors,Motion,Shapes,TimeRemap}.kt \
//      jvm-tests/FeatureMathTest.kt -d build/jvm-kt
//   java -cp build/jvm-kt:$KOTLIN_STDLIB com.mich.facelessnative.engine.FeatureMathTestKt
package com.mich.facelessnative.engine

import kotlin.math.abs
import kotlin.math.max

private var passed = 0
private var failed = 0

private fun check(name: String, ok: Boolean, detail: String = "") {
    if (ok) passed++ else { failed++; println("FAIL: $name $detail") }
}

private fun near(a: Double, b: Double, eps: Double = 1e-6) = abs(a - b) <= eps

fun main() {
    // ---------- Anchors ----------
    // "The launch is at noon. Next step." -> 7 words, sentence starts at 0 and 5.
    val tokens = listOf("The", "launch", "is", "at", "noon.", "Next", "step.")
    val starts = listOf(0.0, 0.5, 1.0, 1.4, 1.6, 2.2, 2.6)
    val ends = listOf(0.4, 0.9, 1.3, 1.5, 2.0, 2.5, 3.0)
    val ctx = TimeCtx.build(tokens, starts, ends, duration = 4.0, progressSeconds = 4.0)

    check("sentence starts", ctx.sentenceStarts == listOf(0, 5), "${ctx.sentenceStarts}")
    check("word:launch start", near(TimeSpec.parse("word:launch", true)!!.secondsOr(ctx, -1.0), 0.5))
    check("w0 start", near(TimeSpec.parse("w0", true)!!.secondsOr(ctx, -1.0), 0.0))
    check("word:launch+0.2", near(TimeSpec.parse("word:launch+0.2", true)!!.secondsOr(ctx, -1.0), 0.7))
    check("word:launch@end", near(TimeSpec.parse("word:launch@end", true)!!.secondsOr(ctx, -1.0), 0.9))
    check("word:launch@end-0.1", near(TimeSpec.parse("word:launch@end-0.1", true)!!.secondsOr(ctx, -1.0), 0.8))
    check("text match ignores punctuation", near(TimeSpec.parse("text:noon", true)!!.secondsOr(ctx, -1.0), 1.6))
    check("text with #2", near(TimeSpec.parse("text:the#1", true)!!.secondsOr(ctx, -1.0), 0.0))
    check("missing word is NaN, fallback used", TimeSpec.parse("word:zebra", true)!!.secondsOr(ctx, 9.0) == 9.0)
    check("sentence:1 start", near(TimeSpec.parse("sentence:1", true)!!.secondsOr(ctx, -1.0), 2.2))
    check("sentence:0@end is end of first sentence", near(TimeSpec.parse("s0@end", true)!!.secondsOr(ctx, -1.0), 2.0))
    check("map word+edge+offset", near(TimeSpec.parse(mapOf("word" to 2, "edge" to "end", "offset" to 0.1), true)!!.secondsOr(ctx, -1.0), 1.4))
    check("map text nth", near(TimeSpec.parse(mapOf("text" to "step", "nth" to 1), true)!!.secondsOr(ctx, -1.0), 2.6))
    check("map sec", near(TimeSpec.parse(mapOf("sec" to 1.5), true)!!.secondsOr(ctx, -1.0), 1.5))
    check("'2.5s' seconds", near(TimeSpec.parse("2.5s", false)!!.secondsOr(ctx, -1.0), 2.5))
    check("bare number is seconds in effects", near(TimeSpec.parse(1.25, true)!!.secondsOr(ctx, -1.0), 1.25))
    check("bare number is progress in timing", near(TimeSpec.parse(0.5, false)!!.progressOr(ctx, -1.0), 0.5))
    check("word anchor as progress", near(TimeSpec.parse("word:launch", true)!!.progressOr(ctx, -1.0), 0.5 / 4.0))
    check("scene end progress is 1", near(TimeSpec.parse("end", false)!!.progressOr(ctx, -1.0), 1.0))
    check("negative seconds parse", near(TimeSpec.parse(-0.5, true)!!.secondsOr(ctx, 0.0), -0.5))
    check("garbage string rejected", TimeSpec.parse("sometime soon", true) == null)
    check("bool rejected", TimeSpec.parse(true, true) == null)

    // Spread evenly when the scene has no timed words.
    val even = TimeCtx.build(listOf("a", "b", "c", "d"), null, null, duration = 8.0, progressSeconds = 8.0)
    check("even spread word 2", near(TimeSpec.parse("w2", true)!!.secondsOr(even, -1.0), 4.0))
    check("even spread word 3 end", near(TimeSpec.parse("w3@end", true)!!.secondsOr(even, -1.0), 8.0))

    // ---------- Easing ----------
    val names = listOf(
        "linear", "easeOut", "easeIn", "backIn", "backOut", "bounceOut", "bounceIn", "elasticOut", "elasticIn",
        "expoOut", "expoIn", "easeInQuad", "easeOutQuad", "easeInOutQuad", "easeInQuart", "easeOutQuart",
        "easeInOutQuart", "easeInExpo", "easeInOutExpo", "easeInBack", "easeInOutBack", "easeInSine",
        "easeOutSine", "easeInOutSine", "easeInBounce", "easeOutElastic", "easeInElastic",
    )
    for (n in names) {
        check("ease $n starts at 0", near(ease(n, 0.0), 0.0, 1e-6), "${ease(n, 0.0)}")
        check("ease $n ends at 1", near(ease(n, 1.0), 1.0, 1e-6), "${ease(n, 1.0)}")
        check("ease $n finite mid", ease(n, 0.37).isFinite())
    }
    check("unknown ease falls back to in-out cubic", near(ease("nope", 0.3), easeInOutCubic(0.3)))
    check("easeInOutBack overshoots", (0..100).any { ease("easeInOutBack", it / 100.0) < 0 })

    // ---------- Shapes ----------
    val hex = Shapes.ngon(6, 1.0)
    check("hexagon 6 vertices", hex.size == 6)
    check("hexagon on unit circle", hex.all { near(kotlin.math.hypot(it.x, it.y), 1.0, 1e-9) })
    check("hexagon first vertex up", near(hex[0].x, 0.0, 1e-9) && near(hex[0].y, -1.0, 1e-9))
    check("ngon clamps sides", Shapes.ngon(1, 1.0).size == 3)
    val heart = Shapes.heart(1.0)
    val hx0 = heart.minOf { it.x }; val hx1 = heart.maxOf { it.x }
    check("heart symmetric in x", near(hx0, -hx1, 1e-6), "$hx0 $hx1")
    check("heart width about 2r", hx1 - hx0 > 1.8 && hx1 - hx0 < 2.05, "${hx1 - hx0}")
    val hy0 = heart.minOf { it.y }; val hy1 = heart.maxOf { it.y }
    check("heart roughly centred vertically", abs((hy0 + hy1) / 2) < 0.2, "${(hy0 + hy1) / 2}")
    check("plus has 12 vertices", Shapes.plus(1.0).size == 12)
    check("arc endpoints", near(Shapes.arc(1.0, -90.0, 180.0).first().y, -1.0, 1e-9) &&
        near(Shapes.arc(1.0, -90.0, 180.0).last().y, 1.0, 1e-9))
    val bubble = Shapes.speechBubble(200.0, 100.0, 20.0, -40.0, 30.0, 14.0)
    check("bubble has tail below body", bubble.any { it.y > 50.0 + 25.0 }, "${bubble.maxOf { it.y }}")
    check("bubble stays within width", bubble.all { abs(it.x) <= 100.0 + 1e-9 })

    // ---------- Motion: effects ----------
    val fxCtx = TimeCtx.build(tokens, starts, ends, 4.0, 4.0)
    val typeFx = Fx.parse(mapOf("kind" to "typewriter", "start" to "word:launch", "end" to "word:noon", "mode" to "word"))!!
    check("typewriter starts hidden", evalFx(listOf(typeFx), fxCtx, 0.4).reveal == 0.0)
    check("typewriter ends full", evalFx(listOf(typeFx), fxCtx, 3.0).reveal == 1.0)
    val mid = evalFx(listOf(typeFx), fxCtx, 1.0).reveal ?: -1.0
    check("typewriter mid in (0,1)", mid > 0.0 && mid < 1.0, "$mid")

    val countFx = Fx.parse(mapOf("kind" to "countUp", "start" to 0, "end" to 2, "from" to 0, "to" to 1280))!!
    check("countUp reaches target", near(evalFx(listOf(countFx), fxCtx, 2.0).count ?: -1.0, 1280.0))
    check("countUp kind via count-up alias", FxKind.parse("count-up") == FxKind.COUNT_UP)

    val shakeFx = Fx.parse(mapOf("kind" to "shake", "start" to 1.0, "end" to 2.0, "amount" to 0.05))!!
    check("shake inactive before window", evalFx(listOf(shakeFx), fxCtx, 0.5).dx == 0.0)
    check("shake moves inside window", evalFx(listOf(shakeFx), fxCtx, 1.2).let { it.dx != 0.0 || it.dy != 0.0 })
    val blurFx = Fx.parse(mapOf("kind" to "blur", "start" to 0.0, "end" to 1.0, "amount" to 0.03))!!
    check("blur-in starts at full amount", near(evalFx(listOf(blurFx), fxCtx, 0.0).blur, 0.03))
    check("blur-in clears by end", near(evalFx(listOf(blurFx), fxCtx, 1.5).blur, 0.0))
    val spinFx = Fx.parse(mapOf("kind" to "spin", "start" to 0.0, "end" to 1.0, "amount" to 360.0))!!
    check("spin holds after end", near(evalFx(listOf(spinFx), fxCtx, 3.0).rot, Math.toRadians(360.0), 1e-9))
    val flickerFx = Fx.parse(mapOf("kind" to "flicker", "start" to 0.0, "end" to 2.0, "amount" to 0.5))!!
    val fl = (0 until 200).map { evalFx(listOf(flickerFx), fxCtx, it / 100.0).alpha }
    check("flicker alpha in [0.5,1]", fl.all { it >= 0.5 - 1e-9 && it <= 1.0 + 1e-9 })
    check("unknown fx kind ignored", Fx.parse(mapOf("kind" to "explode")) == null)

    check("shake noise bounded", (0 until 1000).all { i ->
        val (x, y) = shakeNoise(i / 97.0, 16.0); abs(x) <= 1.0 && abs(y) <= 1.0
    })
    check("hash01 in [0,1)", (0L until 500L).all { val h = hash01(it); h >= 0.0 && h < 1.0 })
    check("glitch values", (0 until 300).all { glitchTick(it / 18.0) in setOf(-1.0, 0.0, 1.0) })

    check("reveal char", revealText("hello", 0.5, "char") == "hel")
    check("reveal word keeps words whole", revealText("one two three", 0.5, "word") == "one two")
    check("reveal empty at 0", revealText("abc", 0.0, "char") == "")
    check("reveal full at 1", revealText("abc", 1.0, "char") == "abc")
    check("count text grouping", countText(1234.5, 2, "$", "k") == "\$1,234.50k", countText(1234.5, 2, "$", "k"))
    check("count text 0 decimals", countText(1280.0, 0, "", "%") == "1,280%")

    // ---------- Motion: camera ----------
    val cam = CameraTrack.parse(mapOf("keys" to listOf(
        mapOf("at" to 0, "zoom" to 1.0, "x" to 0.5, "y" to 0.5),
        mapOf("at" to 2, "zoom" to 2.0, "x" to 0.2, "ease" to "linear"),
    )))!!
    val c0 = cam.sample(fxCtx, -1.0)
    check("camera holds before first key", near(c0.zoom, 1.0) && near(c0.x, 0.5))
    val c1 = cam.sample(fxCtx, 1.0)
    check("camera interpolates zoom", near(c1.zoom, 1.5, 1e-6), "${c1.zoom}")
    check("camera carries x forward then eases", near(c1.x, 0.35, 1e-6), "${c1.x}")
    val c2 = cam.sample(fxCtx, 2.0)
    check("camera hits key", near(c2.zoom, 2.0) && near(c2.x, 0.2))
    check("camera holds after last key", near(cam.sample(fxCtx, 9.0).zoom, 2.0))
    check("camera rejects keys without time", CameraTrack.parse(mapOf("keys" to listOf(mapOf("zoom" to 2.0)))) == null)

    // Narration-anchored camera key: the push-in lands exactly on the word "noon" (1.6 s).
    val camAnchor = CameraTrack.parse(mapOf("keys" to listOf(
        mapOf("at" to 0, "zoom" to 1.0),
        mapOf("at" to "word:noon", "zoom" to 3.0, "ease" to "linear"),
    )))!!
    check("anchored camera hits word time", near(camAnchor.sample(fxCtx, 1.6).zoom, 3.0))
    check("anchored camera halfway", near(camAnchor.sample(fxCtx, 0.8).zoom, 2.0, 1e-6), "${camAnchor.sample(fxCtx, 0.8).zoom}")

    // ---------- Scene time remapping (ported from FrameStudio's motion timing model) ----------
    val remapCurves = listOf("linear", "easeIn", "easeOut", "easeInOut", "punchFinish", "slowBuild")
    for (curve in remapCurves) {
        val remap = SceneTimeRemap(curve = curve, speed = 1.0)
        check("time remap $curve starts at zero", near(TimeRemapMath.map(0.0, remap), 0.0))
        check("time remap $curve ends at one", near(TimeRemapMath.map(1.0, remap), 1.0))
        check("time remap $curve midpoint finite", TimeRemapMath.map(0.5, remap).isFinite())
    }
    check("time remap null is identity", near(TimeRemapMath.map(0.37, null), 0.37))
    check("time remap speed-up reaches end early", near(TimeRemapMath.map(0.5, SceneTimeRemap(speed = 2.0)), 1.0))
    check("time remap slow speed progresses less", TimeRemapMath.map(0.5, SceneTimeRemap(speed = 0.5)) < 0.5)
    check("time remap holds opening frame", near(TimeRemapMath.map(0.1, SceneTimeRemap(holdStart = 0.2)), 0.0))
    check("time remap holds ending frame", near(TimeRemapMath.map(0.9, SceneTimeRemap(holdEnd = 0.2)), 1.0))
    check("time remap clamps out-of-range progress", near(TimeRemapMath.map(2.0, SceneTimeRemap()), 1.0))

    println("PASS $passed, FAIL $failed")
    if (failed > 0) throw IllegalStateException("$failed test(s) failed")
}
