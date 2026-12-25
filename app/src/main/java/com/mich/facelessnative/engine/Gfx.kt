package com.mich.facelessnative.engine

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.*

class Fonts(
    val sans: Typeface, val serif: Typeface, val mono: Typeface, val monoBold: Typeface,
    private val poppinsBold: Typeface? = null, private val poppinsMedium: Typeface? = null,
) {
    private val cache = HashMap<String, Typeface>()
    fun get(family: String, weight: Int): Typeface = cache.getOrPut("$family$weight") {
        when (family) {
            "poppins" -> (if (weight >= 700) poppinsBold else poppinsMedium) ?: sans
            "mono" -> if (weight >= 600) monoBold else mono
            "serif" -> Typeface.create(serif, weight, false)
            else -> Typeface.create(sans, weight, false)
        }
    }
}

class Pt(val x: Double, val y: Double)

/** A Canvas with the web renderer's inherited globalAlpha. */
class Gfx(val canvas: Canvas, val fonts: Fonts, val fastPreview: Boolean = false) {
    var alpha = 1.0
    var paper = false
    /** Blur radius in pixels for everything painted next (v1.7 blur effect). Zero means sharp. */
    var blurPx = 0.0
    private val stack = ArrayList<Double>(16)
    private val paint = Paint()
    private val scratchPath = Path()
    private val scratchRect = RectF()
    private val dashCache = HashMap<Int, DashPathEffect>()

    fun save() { canvas.save(); stack.add(alpha) }
    fun restore() { canvas.restore(); alpha = stack.removeAt(stack.size - 1) }
    fun translate(x: Double, y: Double) = canvas.translate(x.toFloat(), y.toFloat())
    fun scale(s: Double) = canvas.scale(s.toFloat(), s.toFloat())
    fun rotate(rad: Double) = canvas.rotate(Math.toDegrees(rad).toFloat())

    /** A clean fill paint. [a] multiplies the colour's own alpha and the inherited alpha. */
    fun fill(color: Int, a: Double = 1.0): Paint {
        paint.reset()
        paint.isAntiAlias = true
        paint.isDither = !fastPreview
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.alpha = (((color ushr 24) and 255) * clamp(a * alpha)).roundToInt()
        paint.maskFilter = if (!fastPreview && blurPx > .5) BlurMaskFilter(blurPx.toFloat(), BlurMaskFilter.Blur.NORMAL) else null
        return paint
    }

    fun stroke(color: Int, width: Double, a: Double = 1.0, dash: List<Double> = emptyList()): Paint {
        val p = fill(color, a)
        p.style = Paint.Style.STROKE
        p.strokeWidth = width.toFloat()
        if (dash.isNotEmpty()) {
            val key = dash.hashCode()
            p.pathEffect = dashCache.getOrPut(key) {
                val d = if (dash.size % 2 == 0) dash else dash + dash
                DashPathEffect(FloatArray(d.size) { d[it].toFloat() }, 0f)
            }
        }
        return p
    }

    /** Equivalent of canvas 2D shadowBlur/shadowColor. Skipped on non-text shapes in live preview to prevent GPU stalls. */
    fun shadow(p: Paint, color: Int, blur: Double, dx: Double = 0.0, dy: Double = 0.0, sigma: Double = blur / 2) {
        if (blur <= 0.01) return
        if (fastPreview) return
        val radius = max(0.1, (sigma - .5) / .57735)
        val a = ((color ushr 24) and 255) * (p.alpha / 255.0)
        p.setShadowLayer(radius.toFloat(), dx.toFloat(), dy.toFloat(), Css.alpha(color, a / 255.0))
    }

    fun rect(x: Double, y: Double, w: Double, h: Double, p: Paint) =
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), p)
    fun circle(x: Double, y: Double, r: Double, p: Paint) = canvas.drawCircle(x.toFloat(), y.toFloat(), r.toFloat(), p)
    fun oval(cx: Double, cy: Double, rx: Double, ry: Double, p: Paint) {
        scratchRect.set((cx - rx).toFloat(), (cy - ry).toFloat(), (cx + rx).toFloat(), (cy + ry).toFloat())
        canvas.drawOval(scratchRect, p)
    }
    fun line(x1: Double, y1: Double, x2: Double, y2: Double, p: Paint) =
        canvas.drawLine(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), p)
    fun path(path: Path, p: Paint) = canvas.drawPath(path, p)

    fun pathOf(points: List<Pt>, close: Boolean): Path {
        scratchPath.rewind()
        for (i in points.indices) {
            val q = points[i]
            if (i == 0) scratchPath.moveTo(q.x.toFloat(), q.y.toFloat()) else scratchPath.lineTo(q.x.toFloat(), q.y.toFloat())
        }
        if (close) scratchPath.close()
        return scratchPath
    }

    fun vertical(y0: Double, y1: Double, colors: IntArray, stops: FloatArray?) =
        LinearGradient(0f, y0.toFloat(), 0f, y1.toFloat(), colors, stops, Shader.TileMode.CLAMP)

    fun measure(text: String, family: String, weight: Int, size: Double, trackingEm: Double = 0.0): Double {
        val p = fill(-1)
        setText(p, family, weight, size, trackingEm)
        return p.measureText(text).toDouble()
    }

    private fun setText(p: Paint, family: String, weight: Int, size: Double, trackingEm: Double) {
        p.typeface = fonts.get(if (paper && family == "sans") "poppins" else family, weight)
        p.textSize = size.toFloat()
        p.letterSpacing = trackingEm.toFloat()
        p.isSubpixelText = true
    }

    fun text(
        value: String, x: Double, y: Double, size: Double, color: Int, family: String = "sans", weight: Int = 500,
        align: String = "left", trackingEm: Double = 0.0, middle: Boolean = false,
        shadowColor: Int = 0, shadowBlur: Double = 0.0,
    ) {
        val p = fill(color)
        setText(p, family, weight, size, trackingEm)
        p.textAlign = when (align) { "center" -> Paint.Align.CENTER; "right" -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
        shadow(p, shadowColor, shadowBlur)
        val baseline = if (middle) y - (p.ascent() + p.descent()) / 2.0 else y
        canvas.drawText(value, x.toFloat(), baseline.toFloat(), p)
    }

    /** Soft glow dot built from concentric translucent discs. */
    fun glowDot(x: Double, y: Double, r: Double, color: Int, glow: Double = 1.0, a: Double = 1.0) {
        if (r <= 0 || a <= 0) return
        val g = clamp(glow, 0.0, 3.0)
        if (g > .02) {
            circle(x, y, r * (3.0 + 1.6 * g), fill(color, a * (.07 + .05 * g)))
            circle(x, y, r * (1.65 + .6 * g), fill(color, a * (.13 + .08 * g)))
        }
        circle(x, y, r, fill(color, a))
    }

    fun polyline(points: List<Pt>, color: Int, width: Double, progress: Double = 1.0, dash: List<Double> = emptyList(), glow: Double = 0.0) {
        val drawn = partial(points, progress)
        if (drawn.isEmpty()) return
        val w = max(.5, width)
        if (drawn.size == 1) { circle(drawn[0].x, drawn[0].y, max(.5, w / 2), fill(color)); return }
        val p = stroke(color, w, 1.0, dash)
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        shadow(p, color, glow)
        path(pathOf(drawn, false), p)
    }
}

private fun dist(a: Pt, b: Pt) = hypot(b.x - a.x, b.y - a.y)
fun length(points: List<Pt>): Double { var t = 0.0; for (i in 1 until points.size) t += dist(points[i - 1], points[i]); return t }

fun partial(points: List<Pt>, progress: Double): List<Pt> {
    if (progress <= 0 || points.isEmpty()) return emptyList()
    if (progress >= 1) return points
    var target = length(points) * progress
    val out = arrayListOf(points[0])
    for (i in 1 until points.size) {
        val a = points[i - 1]; val b = points[i]; val seg = dist(a, b)
        if (seg <= 0) continue
        if (target >= seg) { out.add(b); target -= seg }
        else { val t = target / seg; out.add(Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)); break }
    }
    return out
}

fun pointAlong(points: List<Pt>, progress: Double): Pt? {
    if (points.isEmpty()) return null
    val total = length(points)
    if (points.size == 1 || total <= 0) return points[0]
    var target = total * clamp(progress)
    for (i in 1 until points.size) {
        val a = points[i - 1]; val b = points[i]; val seg = dist(a, b)
        if (seg <= 0) continue
        if (target <= seg) { val t = target / seg; return Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t) }
        target -= seg
    }
    return points.last()
}

/** Catmull-Rom spline through the control points. */
fun smooth(c: List<Pt>, samples: Int = 12): List<Pt> {
    if (c.size < 3) return c
    val out = ArrayList<Pt>()
    for (i in 0 until c.size - 1) {
        val p0 = c[max(0, i - 1)]; val p1 = c[i]; val p2 = c[i + 1]; val p3 = c[min(c.size - 1, i + 2)]
        for (s in 0 until samples) {
            val t = s.toDouble() / samples; val t2 = t * t; val t3 = t2 * t
            fun f(a: Double, b: Double, d: Double, e: Double) =
                .5 * (2 * b + (-a + d) * t + (2 * a - 5 * b + 4 * d - e) * t2 + (-a + 3 * b - 3 * d + e) * t3)
            out.add(Pt(f(p0.x, p1.x, p2.x, p3.x), f(p0.y, p1.y, p2.y, p3.y)))
        }
    }
    out.add(c.last())
    return out
}
