package com.mich.facelessnative.engine

import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native Kotlin port of Lumen Studio's 11 glowing-dot metaphor templates.
 * Deterministic per scene seed and normalized progress [0..1], scaling cleanly from
 * small project thumbnails to 1080p MP4 export.
 */
object TemplateRenderer {

    val allKinds: List<Pair<String, String>> = listOf(
        "draw" to "Custom Draw",
        "journey" to "Journey",
        "audience-grid" to "Audience Grid",
        "decision-branch" to "Decision Branch",
        "signal-morph" to "Signal Morph",
        "scatter-to-point" to "Scatter to Point",
        "path-diagram" to "Path Diagram",
        "rambler-loop" to "Rambler Loop",
        "noise-cut" to "Noise Cut",
        "particle-metaphor" to "Particle Metaphor",
        "waveform-compare" to "Waveform Compare",
        "pause-breathe" to "Pause & Breathe",
    )

    private class SeededRng(seed: Int) {
        private var state: Long = (seed.toLong() xor 0x5DEECE66DL) and ((1L shl 48) - 1)
        fun next(): Double {
            state = (state * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1)
            return (state ushr 17).toDouble() / (1L shl 31).toDouble()
        }
    }

    fun render(g: Gfx, scene: Scene, w: Double, h: Double, localSec: Double, progress: Double, theme: Theme, glowScale: Double) {
        val u = min(w, h)
        val signal = Css.parse(theme.signal)
        val listener = Css.parse(theme.listener)
        val accent = Css.parse(theme.accent)
        val text = Css.parse(theme.text)
        val dim = Css.parse(theme.textDim)
        val coral = 0xFFFF6B5E.toInt()
        val p = clamp(progress)
        val t = localSec * (0.65 + scene.energy * 0.7)
        val gMul = (0.4 + glowScale * 0.8).coerceIn(0.2, 1.5)

        fun lbl(idx: Int, fallback: String) = scene.labels.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: fallback
        fun sub(idx: Int, fallback: String = "") = scene.subLabels.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: fallback

        fun drawTag(textStr: String, x: Double, y: Double, color: Int, sizeFrac: Double = 0.036, alpha: Double = 0.9) {
            if (textStr.isBlank()) return
            val fs = max(9.0, u * sizeFrac)
            g.text(textStr.uppercase(), x, y, fs, Css.alpha(color, alpha), "mono", 700, "center", 0.08, middle = true)
        }

        fun roundBar(cx: Double, cy: Double, bw: Double, bh: Double, fillColor: Int) {
            val left = (cx - bw / 2).toFloat()
            val top = (cy - bh / 2).toFloat()
            val r = (bh / 2).toFloat()
            g.canvas.drawRoundRect(RectF(left, top, left + bw.toFloat(), top + bh.toFloat()), r, r, g.fill(fillColor))
        }

        fun drawMeterBar(cx: Double, cy: Double, bw: Double, bh: Double, label: String, value: Double, color: Int) {
            val v = (value * easeOutCubic(clamp(p / 0.75))).coerceIn(0.0, 1.0)
            roundBar(cx, cy, bw, bh, Css.alpha(dim, 0.2))
            if (v > 0.01) {
                val fillW = max(bh, bw * v)
                val left = (cx - bw / 2).toFloat()
                val top = (cy - bh / 2).toFloat()
                val r = (bh / 2).toFloat()
                g.canvas.drawRoundRect(RectF(left, top, left + fillW.toFloat(), top + bh.toFloat()), r, r, g.fill(Css.alpha(color, 0.92)))
            }
            if (label.isNotBlank()) {
                drawTag("$label  ${(v * 100).toInt()}%", cx, cy - bh * 1.9, text, 0.028, 0.8)
            }
        }

        when (scene.kind) {
            "journey" -> {
                val x0 = w * 0.16; val y0 = h * 0.64
                val x1 = w * 0.84; val y1 = h * 0.32
                val cx1 = w * 0.38; val cy1 = h * 0.28
                val cx2 = w * 0.62; val cy2 = h * 0.68
                val pts = (0..40).map { i ->
                    val s = i / 40.0
                    val inv = 1.0 - s
                    val x = inv * inv * inv * x0 + 3 * inv * inv * s * cx1 + 3 * inv * s * s * cx2 + s * s * s * x1
                    val y = inv * inv * inv * y0 + 3 * inv * inv * s * cy1 + 3 * inv * s * s * cy2 + s * s * s * y1
                    Pt(x, y)
                }
                g.polyline(pts, Css.alpha(dim, 0.32), max(1.5, u * 0.006))
                val prog = easeInOutCubic(p)
                g.polyline(pts, Css.alpha(signal, 0.88), max(2.2, u * 0.009), progress = prog, glow = 0.6 * gMul)
                val cur = pts[(prog * 40).toInt().coerceIn(pts.indices)]
                val pulse = 1.0 + 0.15 * sin(t * 5.0)
                g.circle(cur.x, cur.y, u * 0.06 * pulse, g.stroke(Css.alpha(accent, 0.35), max(1.2, u * 0.004)))
                g.glowDot(x0, y0, u * 0.024, listener, 0.7 * gMul)
                g.glowDot(x1, y1, u * 0.028, accent, 0.9 * gMul)
                g.glowDot(cur.x, cur.y, u * 0.032, signal, 1.2 * gMul)
                drawTag(lbl(0, "Start"), x0, y0 + u * 0.09, listener)
                drawTag(lbl(1, "Destination"), x1, y1 - u * 0.09, accent)
                val m = scene.meters.firstOrNull()
                drawMeterBar(w * 0.5, h * 0.84, w * 0.56, max(6.0, u * 0.018), m?.label ?: "Progress", m?.value ?: 0.72, signal)
            }
            "audience-grid" -> {
                val cx = w * 0.5; val cy = h * 0.46
                val cols = 5; val rows = 3
                val gx = w * 0.14; val gy = h * 0.18
                for (r in 0 until rows) for (c in 0 until cols) {
                    val nx = w * 0.5 + (c - (cols - 1) / 2.0) * gx
                    val ny = cy + (r - (rows - 1) / 2.0) * gy
                    val dist = sqrt((nx - cx) * (nx - cx) + (ny - cy) * (ny - cy)) / max(1.0, u * 0.55)
                    val active = easeOutCubic(clamp((p - dist * 0.25) / 0.4))
                    val col = if (r == 1 && c == 2) accent else listener
                    val rad = u * (0.018 + active * 0.008)
                    if (!(r == 1 && c == 2) && active > 0.15) {
                        g.line(cx, cy, nx, ny, g.stroke(Css.alpha(signal, 0.18 * active), max(1.0, u * 0.003)))
                    }
                    g.glowDot(nx, ny, rad, col, (0.35 + active * 0.65) * gMul)
                }
                val ringR = u * (0.08 + ((t * 0.5) % 1.0) * 0.34)
                val ringA = (1.0 - ((t * 0.5) % 1.0)) * 0.45
                g.circle(cx, cy, ringR, g.stroke(Css.alpha(signal, ringA), max(1.5, u * 0.005)))
                g.glowDot(cx, cy, u * 0.042, signal, 1.3 * gMul)
                drawTag(lbl(0, "Centre Signal"), cx, h * 0.80, signal)
                drawTag(sub(0, "Shared Attention"), cx, h * 0.87, dim, 0.028, 0.7)
            }
            "decision-branch" -> {
                val rx = w * 0.5; val ry = h * 0.24
                val ax = w * 0.27; val ay = h * 0.62
                val bx = w * 0.73; val by = h * 0.62
                val prog = easeInOutCubic(p)
                g.line(rx, ry, rx + (ax - rx) * prog, ry + (ay - ry) * prog, g.stroke(Css.alpha(signal, 0.9), max(2.2, u * 0.009)))
                g.line(rx, ry, rx + (bx - rx) * prog, ry + (by - ry) * prog, g.stroke(Css.alpha(coral, 0.72), max(2.0, u * 0.007)))
                g.glowDot(rx, ry, u * 0.032, text, 0.9 * gMul)
                if (prog > 0.2) {
                    g.glowDot(ax, ay, u * 0.036, signal, prog * 1.1 * gMul)
                    g.glowDot(bx, by, u * 0.028, coral, prog * 0.8 * gMul)
                }
                drawTag(lbl(0, "Decision"), rx, ry - u * 0.08, text)
                drawTag(lbl(1, "Option A"), ax, ay + u * 0.09, signal)
                drawTag(lbl(2, "Option B"), bx, by + u * 0.09, coral)
                val m0 = scene.meters.getOrNull(0)
                val m1 = scene.meters.getOrNull(1)
                drawMeterBar(ax, h * 0.82, w * 0.34, max(6.0, u * 0.016), m0?.label ?: "Path A", m0?.value ?: 0.74, signal)
                drawMeterBar(bx, h * 0.82, w * 0.34, max(6.0, u * 0.016), m1?.label ?: "Path B", m1?.value ?: 0.34, coral)
            }
            "signal-morph" -> {
                val n = 64
                val morph = easeInOutCubic(clamp((p - 0.1) / 0.75))
                val cy = h * 0.48
                val amp = h * 0.18
                val pts = (0..n).map { i ->
                    val s = i.toDouble() / n
                    val x = w * 0.1 + s * w * 0.8
                    val noise = (sin(s * 34.0 + t * 4.0) * 0.55 + sin(s * 71.0 - t * 3.0) * 0.45) * amp
                    val clean = sin(s * PI * 3.0 - t * 2.2) * amp * 0.72
                    Pt(x, cy + lerp(noise, clean, morph))
                }
                val color = Css.mix(coral, signal, morph)
                g.polyline(pts, Css.alpha(color, 0.92), max(2.2, u * 0.01), glow = 0.7 * gMul)
                drawTag(if (morph < 0.5) lbl(0, "Noisy Signal") else lbl(1, "Clear Signal"), w * 0.5, h * 0.20, color)
                val m = scene.meters.firstOrNull()
                drawMeterBar(w * 0.5, h * 0.82, w * 0.56, max(6.0, u * 0.018), m?.label ?: "Clarity", max(morph, m?.value ?: 0.86), signal)
            }
            "scatter-to-point" -> {
                val cx = w * 0.5; val cy = h * 0.48
                val conv = easeInOutCubic(p)
                val rng = SeededRng(scene.seed * 7919 + 13)
                for (i in 0 until 28) {
                    val sx = w * (0.1 + rng.next() * 0.8)
                    val sy = h * (0.14 + rng.next() * 0.64)
                    val x = lerp(sx, cx + cos(t + i) * u * 0.025 * (1.0 - conv * 0.5), conv)
                    val y = lerp(sy, cy + sin(t + i) * u * 0.025 * (1.0 - conv * 0.5), conv)
                    g.glowDot(x, y, u * (0.012 + (1.0 - conv) * 0.008), if (i % 5 == 0) accent else listener, (0.45 + conv * 0.5) * gMul)
                }
                if (conv > 0.3) {
                    g.glowDot(cx, cy, u * (0.02 + conv * 0.03), signal, conv * 1.2 * gMul)
                    g.circle(cx, cy, u * (0.09 + conv * 0.05), g.stroke(Css.alpha(accent, conv * 0.45), max(1.4, u * 0.005)))
                }
                drawTag(lbl(0, "The One Point"), cx, h * 0.82, signal)
            }
            "path-diagram" -> {
                val count = max(3, min(4, scene.labels.size.takeIf { it >= 3 } ?: 4))
                val y = h * 0.48
                val startX = w * 0.14; val endX = w * 0.86
                val stepW = (endX - startX) / (count - 1).toDouble()
                g.line(startX, y, endX, y, g.stroke(Css.alpha(dim, 0.3), max(2.0, u * 0.006)))
                val lit = easeOutCubic(p) * (count - 1)
                g.line(startX, y, startX + lit * stepW, y, g.stroke(Css.alpha(signal, 0.9), max(2.6, u * 0.01)))
                for (i in 0 until count) {
                    val nx = startX + i * stepW
                    val on = clamp((lit - i + 0.5) * 1.6)
                    val col = Css.mix(dim, if (i == count - 1) accent else signal, on)
                    g.glowDot(nx, y, u * (0.024 + on * 0.01), col, (0.4 + on * 0.8) * gMul)
                    drawTag("${i + 1}", nx, y - u * 0.09, col, 0.03, 0.75 + on * 0.25)
                    drawTag(lbl(i, "Step ${i + 1}"), nx, y + u * 0.10, if (on > 0.3) text else dim, 0.028, 0.65 + on * 0.35)
                }
            }
            "rambler-loop" -> {
                val cx = w * 0.5; val cy = h * 0.42
                val loopPts = (0..60).map { i ->
                    val a = i * 0.28 + t * 0.5
                    val r = u * (0.14 + 0.06 * sin(a * 2.1))
                    Pt(cx + cos(a) * r * 1.25, cy + sin(a) * r * 0.72)
                }
                val direct = easeInOutCubic(clamp((p - 0.25) / 0.6))
                g.polyline(loopPts, Css.alpha(coral, 0.55 * (1.0 - direct * 0.55)), max(1.8, u * 0.006))
                val x0 = w * 0.16; val x1 = w * 0.84; val dy = h * 0.66
                g.line(x0, dy, lerp(x0, x1, direct), dy, g.stroke(Css.alpha(accent, 0.95), max(3.0, u * 0.011)))
                g.glowDot(lerp(x0, x1, direct), dy, u * 0.028, accent, 1.1 * gMul)
                drawTag(lbl(0, "Roundabout"), cx, h * 0.18, coral, 0.03, 0.8)
                drawTag(lbl(1, "The Point"), cx, dy + u * 0.09, accent, 0.034, 0.95)
            }
            "noise-cut" -> {
                val bladeX = w * lerp(0.18, 0.82, easeInOutCubic(p))
                val rng = SeededRng(scene.seed * 101 + 7)
                for (i in 0 until 24) {
                    val nx = w * (0.12 + rng.next() * 0.76)
                    val ny = h * (0.2 + rng.next() * 0.58)
                    val cut = nx < bladeX
                    val col = if (cut && i % 4 != 0) dim else if (i % 4 == 0) signal else coral
                    val a = if (cut && i % 4 != 0) 0.12 else 0.78
                    g.circle(nx, ny, u * (if (i % 4 == 0) 0.022 else 0.014), g.fill(Css.alpha(col, a)))
                }
                g.line(bladeX, h * 0.16, bladeX, h * 0.80, g.stroke(Css.alpha(accent, 0.25), max(8.0, u * 0.028)))
                g.line(bladeX, h * 0.16, bladeX, h * 0.80, g.stroke(Css.alpha(accent, 0.95), max(2.2, u * 0.008)))
                drawTag(lbl(0, "What Stays"), w * 0.5, h * 0.87, signal)
            }
            "particle-metaphor" -> {
                val cx = w * 0.5; val cy = h * 0.46; val rad = u * 0.25
                g.circle(cx, cy, rad, g.stroke(Css.alpha(signal, 0.65), max(2.2, u * 0.008)))
                g.circle(cx, cy, rad * 0.96, g.fill(Css.alpha(signal, 0.06)))
                val rng = SeededRng(scene.seed * 313 + 5)
                for (i in 0 until 22) {
                    val ang = rng.next() * PI * 2.0
                    val drift = ((t * 0.35 + rng.next()) % 1.0)
                    val r = rad * (0.15 + drift * 0.75)
                    val px = cx + cos(ang + t * 0.4) * r
                    val py = cy + sin(ang + t * 0.4) * r
                    g.glowDot(px, py, u * 0.014, if (i % 3 == 0) accent else signal, (0.55 + 0.45 * (1.0 - drift)) * gMul)
                }
                drawTag(lbl(0, "Container"), cx, cy - rad - u * 0.06, text)
                val m = scene.meters.firstOrNull()
                drawMeterBar(cx, h * 0.84, w * 0.54, max(6.0, u * 0.018), m?.label ?: "Level", m?.value ?: 0.58, signal)
            }
            "waveform-compare" -> {
                val yTop = h * 0.34; val yBot = h * 0.64; val amp = h * 0.09
                val ptsA = (0..48).map { i ->
                    val s = i / 48.0
                    val x = w * 0.12 + s * w * 0.76
                    Pt(x, yTop + (sin(s * 28.0 + t * 5.0) * 0.6 + sin(s * 63.0 - t * 4.0) * 0.4) * amp)
                }
                val ptsB = (0..48).map { i ->
                    val s = i / 48.0
                    val x = w * 0.12 + s * w * 0.76
                    Pt(x, yBot + sin(s * PI * 4.0 - t * 2.6) * amp * 0.68)
                }
                g.polyline(ptsA, Css.alpha(coral, 0.85), max(2.0, u * 0.008), glow = 0.4 * gMul)
                g.polyline(ptsB, Css.alpha(signal, 0.92), max(2.2, u * 0.009), glow = 0.6 * gMul)
                drawTag(lbl(0, "Before"), w * 0.5, yTop - amp * 1.4, coral, 0.03)
                drawTag(lbl(1, "After"), w * 0.5, yBot - amp * 1.4, signal, 0.03)
            }
            "pause-breathe" -> {
                val cx = w * 0.5; val cy = h * 0.47
                val breath = 0.5 + 0.5 * sin(t * 1.6)
                for (i in 0 until 4) {
                    val r = u * (0.08 + i * 0.065 + breath * 0.035)
                    val a = (0.75 - i * 0.16) * (0.65 + 0.35 * breath)
                    g.circle(cx, cy, r, g.stroke(Css.alpha(listener, a), max(1.6, u * 0.006)))
                }
                g.glowDot(cx, cy, u * (0.03 + breath * 0.014), signal, (1.0 + breath * 0.3) * gMul)
                val beats = 4
                val activeBeat = (p * beats).toInt().coerceIn(0, beats - 1)
                for (i in 0 until beats) {
                    val bx = w * 0.32 + i * (w * 0.36 / (beats - 1))
                    val on = i <= activeBeat
                    g.circle(bx, h * 0.82, u * 0.016, g.fill(Css.alpha(if (on) accent else dim, if (on) 0.95 else 0.3)))
                }
                drawTag(lbl(activeBeat, "Breathe"), cx, h * 0.74, text, 0.034)
            }
            else -> {
                g.glowDot(w * 0.5, h * 0.48, u * 0.04, signal, 0.9 * gMul)
                drawTag(scene.name.ifBlank { scene.kind }, w * 0.5, h * 0.68, text, 0.034)
            }
        }
    }

    private fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t
}
