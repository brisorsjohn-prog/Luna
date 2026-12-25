package com.mich.facelessnative.engine

import android.graphics.Canvas
import kotlin.math.*

class Box(val x: Double, val y: Double, val w: Double, val h: Double)

/** All positions come from the canvas size, so preview and export match. */
class Layout(val w: Double, val h: Double, aspect: String, designAspect: String = aspect) {
    private val wide = Frame.ratio(aspect) > 1.3
    private val square = !wide && Frame.ratio(aspect) >= 0.75
    val padX = w * if (wide) .052 else if (square) .06 else .068
    val kickerY = h * if (wide) .068 else if (square) .07 else .06
    val kickerSize = if (wide) h * .0235 else w * if (square) .021 else .0215
    val titleSize = if (wide) min(w * .043, h * .086) else if (square) min(w * .078, h * .078) else w * .094
    val titleY1 = h * if (wide) .142 else if (square) .132 else .118
    val titleGap = titleSize * if (wide) 1.01 else if (square) 1.02 else 1.03
    val titleMax = w - padX * 2
    private val area = if (wide) Box(w * .072, h * .276, w * .856, h * .464)
        else if (square) Box(w * .07, h * .256, w * .86, h * .452)
        else Box(padX, h * .224, w - padX * 2, h * .46)

    /** The visuals keep the shape they were made for, centred in the space this frame has. */
    val stage = if (aspect == designAspect) area else keepShape(area, designAspect)

    private fun keepShape(area: Box, designAspect: String): Box {
        val (dw, dh) = Frame.size(designAspect, 720)
        val design = Layout(dw.toDouble(), dh.toDouble(), designAspect).stage
        val k = min(area.w / design.w, area.h / design.h)
        val sw = design.w * k
        val sh = design.h * k
        return Box(area.x + (area.w - sw) / 2, area.y + (area.h - sh) / 2, sw, sh)
    }
    val capFont = if (wide) min(w * .04, h * .058) else if (square) min(w * .048, h * .05) else w * .0555
    val capCentered = wide || square
    val capX = if (capCentered) w / 2 else padX
    val capBottom = h * if (square) .908 else .9
    val capMax = if (wide) w * .76 else w - padX * 2
    val capLines = if (wide) 2 else if (square) 3 else 4
    val footY = h * if (wide) .962 else if (square) .958 else .956
    val footSize = if (wide) h * .0235 else w * .0205
    val markSize = if (wide) h * .028 else w * .026
    val ruleY = h * if (square) .93 else .932
}

private val trim = Regex("^[^A-Za-z0-9']+|[^A-Za-z0-9']+$")
private fun normalise(t: String) = t.replace(trim, "").lowercase()

/**
 * Paints one frame of a project into any canvas of size width x height.
 * One instance must only be used from one thread at a time.
 */
class Renderer(private val fonts: Fonts, private val fastPreview: Boolean = false) {
    private val background = Background(fonts)

    fun render(canvas: Canvas, width: Int, height: Int, project: Project, time: Double) {
        val g = Gfx(canvas, fonts, fastPreview = fastPreview)
        g.paper = project.theme.paper
        val layout = Layout(width.toDouble(), height.toDouble(), project.aspect, project.designAspect)
        val t = clamp(time - project.syncOffsetSec, 0.0, max(0.0, project.total))
        val seed = fnv("${project.name}|${project.scenes.firstOrNull()?.seed ?: 1}")
        val slice = project.slices.firstOrNull { t < it.end } ?: project.slices.lastOrNull()
        background.draw(g, layout, project, seed, t)
        title(g, layout, project)
        if (slice != null) scene(g, layout, project, slice, clamp(t - slice.start, 0.0, slice.duration))
        footer(g, layout, project, slice?.index ?: -1)
        background.grain(g, layout, project.style, seed, t)
    }

    private fun fit(g: Gfx, text: String, family: String, weight: Int, size: Double, maxWidth: Double, minSize: Double, tracking: Double): Double {
        var s = size
        var i = 0
        while (i++ < 40 && g.measure(text, family, weight, s, tracking) > maxWidth && s > minSize) s = max(minSize, s * .955)
        return s
    }

    private fun title(g: Gfx, l: Layout, project: Project) {
        if (!project.style.title) return
        val a = project.title1.trim(); val b = project.title2.trim()
        if (a.isEmpty() && b.isEmpty()) return
        if (project.theme.paper) { paperTitle(g, l, project, a, b); return }
        val unit = min(l.w, l.h)
        fun size(s: String) = if (s.isEmpty()) l.titleSize else fit(g, s, "sans", 800, l.titleSize, l.titleMax, l.titleSize * .45, -.03)
        val size = min(size(a), size(b))
        val accent = Css.parse(project.theme.accent)
        if (a.isNotEmpty()) g.text(a, l.padX, l.titleY1, size, Css.parse(project.theme.text), weight = 800, trackingEm = -.03,
            shadowColor = Css.alpha(0, .42), shadowBlur = unit * .014)
        if (b.isNotEmpty()) g.text(b, l.padX, l.titleY1 + size * (l.titleGap / l.titleSize), size, accent, weight = 800, trackingEm = -.03,
            shadowColor = Css.alpha(accent, .42), shadowBlur = unit * .016 * project.style.glow + unit * .006)
    }

    /** Centred headline: last word of line 1 in the accent colour, line 2 on a highlight. */
    private fun paperTitle(g: Gfx, l: Layout, project: Project, a: String, b: String) {
        val base = min(l.w, l.h) * .068
        fun size(s: String) = if (s.isEmpty()) base else fit(g, s, "sans", 800, base, l.w * .88, base * .45, 0.0)
        val size = min(size(a), size(b))
        val ink = Css.parse(project.theme.text)
        val y = l.h * if (Frame.ratio(project.aspect) < .75) .085 else .105
        if (a.isNotEmpty()) {
            val cut = a.lastIndexOf(' ') + 1
            val head = a.substring(0, cut)
            val last = a.substring(cut)
            val headW = g.measure(head, "sans", 800, size)
            val x = (l.w - headW - g.measure(last, "sans", 800, size)) / 2
            g.text(head, x, y, size, ink, weight = 800)
            g.text(last, x + headW, y, size, Css.parse(project.theme.accent), weight = 800)
        }
        if (b.isNotEmpty()) {
            val y2 = y + size * 1.35
            val width = g.measure(b, "sans", 800, size)
            g.rect((l.w - width) / 2 - size * .12, y2 - size * .92, width + size * .24, size * 1.22, g.fill(Css.parse(project.theme.signal)))
            g.text(b, l.w / 2, y2, size, ink, weight = 800, align = "center")
        }
    }

    private fun kicker(g: Gfx, l: Layout, project: Project, scene: Scene) {
        val text = scene.kicker.trim().ifEmpty { scene.name.trim() }.ifEmpty { "Scene" }.uppercase()
        val k = l.kickerSize
        val size = fit(g, text, "mono", 600, k, max(20.0, l.titleMax - k * 2.6), k * .7, .12)
        val accent = Css.parse(project.theme.accent)
        val line = g.stroke(Css.alpha(accent, .86), max(1.0, size * .11))
        line.strokeCap = android.graphics.Paint.Cap.ROUND
        g.line(l.padX + size * .25, l.kickerY - size * .33, l.padX + size * 1.15, l.kickerY - size * .33, line)
        g.glowDot(l.padX + size * .25, l.kickerY - size * .33, max(.8, size * .15), accent, .7, .95)
        g.text(text, l.padX + size * 1.65, l.kickerY, size, Css.alpha(Css.parse(project.theme.textDim), .92), "mono", 600, trackingEm = .12)
    }

    private fun footer(g: Gfx, l: Layout, project: Project, index: Int) {
        if (!project.style.footer) return
        val unit = min(l.w, l.h)
        if (project.theme.paper) {
            g.text(project.footerLabel.trim().uppercase(), l.w / 2, l.footY, l.footSize, Css.parse(project.theme.textDim),
                weight = 500, align = "center", trackingEm = .16)
            return
        }
        val text = Css.parse(project.theme.text)
        g.line(l.padX, l.ruleY, l.w - l.padX, l.ruleY, g.stroke(Css.alpha(text, .82), max(1.0, unit * .0014), .13))
        val mx = l.padX + l.markSize * .5
        val my = l.footY - l.footSize * .32
        g.glowDot(mx, my, l.markSize * .16, Css.parse(project.theme.accent), .75 + project.style.glow * .35, .95)
        g.circle(mx, my, l.markSize * .43, g.stroke(Css.alpha(text, .8), max(1.0, unit * .0019), .55))
        val label = project.footerLabel.trim().uppercase()
        if (label.isNotEmpty()) g.text(label, l.padX + l.markSize * 1.12, l.footY, l.footSize, Css.alpha(text, .84), weight = 700, trackingEm = .16)
        fun pad(n: Int) = n.toString().padStart(2, '0')
        g.text("${pad(index + 1)} / ${pad(project.scenes.size)}", l.w - l.padX, l.footY, l.footSize * .88,
            Css.alpha(Css.parse(project.theme.textDim), .62), "mono", 600, "right", .1)
    }

    private fun scene(g: Gfx, l: Layout, project: Project, slice: Slice, local: Double) {
        val scene = slice.scene
        val globalTime = slice.start + local
        val activeCues = project.visualCues.filter { globalTime >= it.time && globalTime <= it.time + it.durationSec }
        // Scene clock for narration anchors and the scene camera. Progress units match the draw progress below.
        // Narration-anchored scenes run on the whole slice, so words spoken after durationSec still cue.
        val anchored = scene.camera != null || scene.layers.any { it.timing?.start?.isAnchor == true || it.timing?.end?.isAnchor == true }
        val progressDenom = if (anchored || slice.stretch || (slice.fit && slice.duration < slice.anim)) slice.duration else slice.anim
        val timeCtx = sceneTime(scene, slice, progressDenom)

        val transition = min(.55, max(.2, slice.duration * .25))
        val k = easeOutCubic(if (scene.transition == "cut") 1.0 else clamp(local / transition))
        g.save()
        when (scene.transition) {
            "fade" -> g.alpha *= .12 + .88 * k
            "slide" -> { g.alpha *= .2 + .8 * k; g.translate(0.0, (1 - k) * l.h * .03) }
            "rise" -> { g.alpha *= k; g.translate(0.0, (1 - k) * l.h * .2) }
            "push" -> g.translate((1 - k) * l.w, 0.0)
            "spin" -> {
                g.alpha *= k
                g.translate(l.w / 2, l.h / 2); g.rotate((1 - k) * -.25); g.scale(.8 + .2 * k); g.translate(-l.w / 2, -l.h / 2)
            }
            "zoom" -> {
                g.alpha *= .2 + .8 * k
                g.translate(l.w / 2, l.h / 2); g.scale(1.018 - .018 * k); g.translate(-l.w / 2, -l.h / 2)
            }
        }
        // Apply word-anchored transition cues inside the scene.
        var flashAlpha = 0.0
        for (cue in activeCues) {
            if (cue.kind != CueKind.TRANSITION) continue
            val u = clamp((globalTime - cue.time) / max(.1, cue.durationSec))
            val env = sin(u * PI)
            when (cue.param.lowercase()) {
                "flash" -> flashAlpha = max(flashAlpha, env * 0.45)
                "slide" -> g.translate((1.0 - easeOutCubic(u)) * l.w * 0.04, 0.0)
                "zoom" -> {
                    val s = 1.0 + 0.06 * env
                    g.translate(l.w / 2, l.h / 2); g.scale(s); g.translate(-l.w / 2, -l.h / 2)
                }
                else -> g.alpha *= 0.6 + 0.4 * easeOutCubic(u)
            }
        }

        if (!project.theme.paper) kicker(g, l, project, scene)
        val st = l.stage
        g.save()
        g.canvas.clipRect(st.x.toFloat(), st.y.toFloat(), (st.x + st.w).toFloat(), (st.y + st.h).toFloat())
        g.translate(st.x, st.y)

        // Apply word-anchored camera movements and kinetic pulse animations on the stage.
        var stageScale = 1.0
        var panX = 0.0
        var panY = 0.0
        var glowAlpha = 0.0
        for (cue in activeCues) {
            val u = clamp((globalTime - cue.time) / max(.1, cue.durationSec))
            val env = sin(u * PI)
            when (cue.kind) {
                CueKind.CAMERA_ZOOM -> {
                    val zoomOut = cue.param.contains("out", ignoreCase = true)
                    stageScale *= if (zoomOut) 1.12 - 0.12 * easeOutCubic(u) else 1.0 + 0.12 * easeOutCubic(min(1.0, u * 1.4)) * (1.0 - 0.25 * u)
                }
                CueKind.CAMERA_PAN -> {
                    val mag = min(st.w, st.h) * 0.045 * env
                    when {
                        cue.param.contains("left", ignoreCase = true) -> panX -= mag
                        cue.param.contains("up", ignoreCase = true) -> panY -= mag
                        cue.param.contains("down", ignoreCase = true) -> panY += mag
                        else -> panX += mag
                    }
                }
                CueKind.ANIMATION -> stageScale *= 1.0 + 0.07 * sin(u * PI) * (1.0 - u * 0.4)
                CueKind.HIGHLIGHT -> glowAlpha = max(glowAlpha, env * 0.55)
                CueKind.SHAKE -> {
                    // Decaying shake on a word: strongest at the hit, gone by the end of the cue.
                    val (nx, ny) = shakeNoise(globalTime, 22.0)
                    val amp = min(st.w, st.h) * 0.022 * (1.0 - u)
                    panX += nx * amp
                    panY += ny * amp
                }
                CueKind.GLITCH -> panX += glitchTick(globalTime) * st.w * 0.012 * env
                else -> {}
            }
        }
        if (stageScale != 1.0 || panX != 0.0 || panY != 0.0) {
            g.translate(st.w / 2 + panX, st.h / 2 + panY)
            g.scale(stageScale)
            g.translate(-st.w / 2, -st.h / 2)
        }

        // Time remapping changes the scene's internal animation clock only. The clip's
        // timeline bounds, narration/audio clock, word anchors and neighbouring scenes remain fixed.
        val rawProgress = clamp(local / progressDenom)
        val remappedProgress = TimeRemapMath.map(rawProgress, scene.timeRemap)
        val remappedLocal = if (scene.timeRemap == null) local else remappedProgress * progressDenom

        // Scene camera (v1.7): focal point, zoom, roll and shake, keyed to narration anchors or seconds.
        scene.camera?.let { track ->
            val cam = track.sample(timeCtx, local, rawProgress)
            val amp = min(st.w, st.h) * 0.03 * cam.shake
            val (nx, ny) = shakeNoise(local, 16.0)
            g.translate(st.w / 2 + nx * amp, st.h / 2 + ny * amp)
            g.rotate(Math.toRadians(cam.rot))
            g.scale(cam.zoom.coerceIn(0.1, 8.0))
            g.translate(-cam.x * st.w, -cam.y * st.h)
        }

        if (scene.kind == "draw")
            drawLayers(g, scene.layers, DrawEnv(st.w, st.h, min(st.w, st.h), remappedLocal, remappedProgress, scene.seed, project.theme, timeCtx, local), scene.layerById)
        else
            TemplateRenderer.render(g, scene, st.w, st.h, remappedLocal, remappedProgress, project.theme, project.style.glow)

        if (glowAlpha > 0.01) {
            val accent = Css.parse(project.theme.accent)
            g.rect(2.0, 2.0, st.w - 4.0, st.h - 4.0, g.stroke(Css.alpha(accent, glowAlpha), max(3.0, min(st.w, st.h) * 0.012)))
        }
        if (flashAlpha > 0.01) {
            g.rect(0.0, 0.0, st.w, st.h, g.fill(Css.alpha(0xFFFFFF, flashAlpha)))
        }
        g.restore()

        // Word-anchored TEXT_POP callout badges rendered above the stage.
        for (cue in activeCues) {
            if (cue.kind != CueKind.TEXT_POP) continue
            val text = cue.label.ifBlank { cue.param }.trim()
            if (text.isEmpty()) continue
            val u = clamp((globalTime - cue.time) / max(.1, cue.durationSec))
            val enter = easeOutCubic(clamp(u / 0.22))
            val exit = 1.0 - clamp((u - 0.78) / 0.22)
            val a = enter * exit
            if (a <= 0.01) continue
            val fontSize = fit(g, text.uppercase(), "sans", 800, min(l.w, l.h) * 0.036, st.w * 0.82, min(l.w, l.h) * 0.02, 0.08)
            val tw = g.measure(text.uppercase(), "sans", 800, fontSize, 0.08)
            val pw = tw + fontSize * 1.1
            val ph = fontSize * 1.65
            val cx = st.x + st.w / 2
            val cy = st.y + st.h * 0.14 - (1.0 - enter) * fontSize * 0.6
            g.save()
            g.alpha *= a
            val bg = if (project.theme.paper) Css.parse(project.theme.signal) else Css.alpha(0x0D111A, 0.88)
            val fg = if (project.theme.paper) Css.parse(project.theme.text) else Css.parse(project.theme.accent)
            g.rect(cx - pw / 2, cy - ph / 2, pw, ph, g.fill(bg))
            g.rect(cx - pw / 2, cy - ph / 2, pw, ph, g.stroke(Css.alpha(fg, 0.85), max(1.5, fontSize * 0.08)))
            g.text(text.uppercase(), cx, cy + fontSize * 0.34, fontSize, fg, weight = 800, align = "center", trackingEm = 0.08)
            g.restore()
        }

        captions(g, l, project, slice, local)
        g.restore()
    }

    /**
     * The scene clock used by narration anchors. Word times come from the scene's synced words when they
     * line up with the narration; otherwise words are spread evenly so anchors still resolve.
     */
    private fun sceneTime(scene: Scene, slice: Slice, progressDenom: Double): TimeCtx {
        val tokens = SyncMath.tokens(scene.narration)
        val words = scene.sync?.words.orEmpty()
        if (words.size != tokens.size) return TimeCtx.build(tokens, null, null, slice.duration, progressDenom)
        var prevEnd = slice.start
        val starts = ArrayList<Double>(words.size)
        val ends = ArrayList<Double>(words.size)
        for (w in words) {
            val s = w.start ?: prevEnd
            starts.add(s - slice.start)
            ends.add(w.end - slice.start)
            prevEnd = w.end
        }
        return TimeCtx.build(tokens, starts, ends, slice.duration, progressDenom)
    }

    private class WordBox(val index: Int, val width: Double)
    private class Line(val words: MutableList<WordBox> = mutableListOf(), var width: Double = 0.0)

    private fun captions(g: Gfx, l: Layout, project: Project, slice: Slice, local: Double) {
        if (!project.style.captions) return
        val scene = slice.scene
        var tokens = scene.narration.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return
        val keywords = scene.keywords.flatMap { it.split(Regex("[^A-Za-z0-9']+")) }.filter { it.isNotEmpty() }.map { it.lowercase() }.toSet()
        val karaoke = project.style.karaoke && project.captionsAuto
        val weights = tokens.map { SyncMath.weight(it) }
        val threshold = clamp(local / max(.2, slice.duration)) * weights.sum()
        var spoken = 0
        var sum = 0.0
        for (i in tokens.indices) { sum += weights[i]; if (sum <= threshold + 1e-6) spoken = i + 1 }
        if (!karaoke) spoken = tokens.size
        val words = scene.sync?.words.orEmpty()
        // Words with start times light up as they begin; older files only have end times.
        val started = words.isNotEmpty() && words.all { it.start != null }
        if (karaoke && words.isNotEmpty()) {
            val now = slice.start + local + .02
            val count = if (started) words.count { it.start!! <= now } else words.count { it.end <= now }
            spoken = (count.toDouble() / words.size * tokens.size).roundToInt()
        }
        var flags = tokens.map { normalise(it) in keywords }
        if (karaoke) {
            // One short phrase at a time.
            val all = SyncMath.phrases(tokens)
            // With start times, stay on a phrase until the next one's first word begins.
            val range = all.firstOrNull { if (started) spoken <= it.last + 1 else spoken < it.last + 1 } ?: all.last()
            tokens = tokens.subList(range.first, range.last + 1)
            flags = flags.subList(range.first, range.last + 1)
            spoken -= range.first
        }
        fun weight(i: Int) = if (flags[i]) 800 else 600
        fun wrap(size: Double, space: Double): List<Line> {
            val lines = mutableListOf<Line>()
            var line = Line()
            tokens.forEachIndexed { i, tok ->
                val width = g.measure(tok, "sans", weight(i), size)
                val add = if (line.words.isEmpty()) width else space + width
                if (line.words.isNotEmpty() && line.width + add > l.capMax) {
                    lines.add(line)
                    line = Line(mutableListOf(WordBox(i, width)), width)
                } else {
                    line.words.add(WordBox(i, width))
                    line.width += add
                }
            }
            if (line.words.isNotEmpty()) lines.add(line)
            return lines
        }
        var font = l.capFont
        var space = g.measure(" ", "sans", 600, font)
        var lines = wrap(font, space)
        var tries = 0
        while (tries++ < 10 && lines.size > l.capLines && font > l.capFont * .62) {
            font *= .92
            space = g.measure(" ", "sans", 600, font)
            lines = wrap(font, space)
        }
        val lineHeight = font * 1.28
        val paper = project.theme.paper
        // Paper theme: centre the captions in the white area under the black band.
        val top = if (paper) (l.stage.y + l.stage.h + l.footY) / 2 - lines.size * lineHeight / 2
            else l.capBottom - (lines.size - 1) * lineHeight - font
        val text = Css.parse(project.theme.text)
        val accent = Css.parse(project.theme.accent)
        lines.forEachIndexed { n, line ->
            val baseline = top + n * lineHeight + font * .82
            var x = if (paper) (l.w - line.width) / 2 else if (l.capCentered) l.capX - line.width / 2 else l.capX
            for (box in line.words) {
                val said = box.index < spoken
                val key = flags[box.index]
                val color = if (!said) Css.alpha(text, if (key) .42 else .28) else if (key) accent else text
                val shadow = if (!said) Css.alpha(0, .35) else if (key) Css.alpha(accent, .38) else Css.alpha(0, .6)
                val blur = font * if (!said) .1 else if (key) .2 else .16
                if (paper) g.text(tokens[box.index], x, baseline, font, if (said) text else Css.alpha(text, .3), weight = 500)
                else g.text(tokens[box.index], x, baseline, font, color, weight = weight(box.index), shadowColor = shadow, shadowBlur = blur)
                x += box.width + space
            }
        }
    }
}
