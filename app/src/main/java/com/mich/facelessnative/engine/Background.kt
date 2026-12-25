package com.mich.facelessnative.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.*

private const val TAU = PI * 2
private const val BLACK = 0xFF000000.toInt()

/** Gradients, grid and vignette never move, so they are painted once into a bitmap. */
class Background(private val fonts: Fonts) {
    private var cached: Bitmap? = null
    private var cachedKey = ""
    private var grain: BitmapShader? = null
    private var grainSeed = 0
    private var particleKey = ""
    private var particleSpecs = emptyArray<ParticleSpec>()

    private class ParticleSpec(
        val baseX: Double, val baseY: Double, val r: Double, val speed: Double,
        val amp: Double, val freq: Double, val phase: Double, val alphaBase: Double, val tint: Int,
    )

    fun draw(g: Gfx, layout: Layout, project: Project, seed: Int, time: Double) {
        val st = project.style
        val key = "${layout.w.toInt()}x${layout.h.toInt()}|${project.aspect}|${project.designAspect}|${project.themeId}|" +
            "${st.grid}|${(st.glow * 100).toInt()}|${(st.vignette * 100).toInt()}|${(st.energy * 100).toInt()}"
        if (key != cachedKey || cached == null) {
            val bitmap = Bitmap.createBitmap(layout.w.toInt().coerceAtLeast(1), layout.h.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            paintStatic(Gfx(Canvas(bitmap), fonts), layout, project)
            cached = bitmap
            cachedKey = key
        }
        g.canvas.drawBitmap(cached!!, 0f, 0f, null)
        particles(g, layout, project, seed, time)
    }

    private fun radial(g: Gfx, l: Layout, x: Double, y: Double, r0: Double, r1: Double, colors: IntArray, stops: FloatArray) {
        // Android gradients start at the centre, so an inner radius becomes a shifted stop.
        val inner = (r0 / r1).toFloat()
        val c = IntArray(colors.size + 1) { colors[max(0, it - 1)] }
        val s = FloatArray(stops.size + 1) { if (it == 0) 0f else inner + stops[it - 1] * (1 - inner) }
        val p = g.fill(-1)
        p.shader = RadialGradient(x.toFloat(), y.toFloat(), r1.toFloat(), c, s, Shader.TileMode.CLAMP)
        g.rect(0.0, 0.0, l.w, l.h, p)
    }

    private fun paintStatic(g: Gfx, l: Layout, project: Project) {
        val w = l.w; val h = l.h
        val theme = project.theme
        val style = project.style
        val big = max(w, h)
        if (theme.paper) {
            g.rect(0.0, 0.0, w, h, g.fill(Css.parse(theme.bgTop)))
            g.rect(0.0, l.stage.y, w, l.stage.h, g.fill(BLACK))
            return
        }
        fun tint(c: String, a: Double) = Css.alpha(Css.parse(c), a)
        val base = g.fill(-1)
        base.shader = g.vertical(0.0, h, intArrayOf(Css.parse(theme.bgTop), Css.parse(theme.bgBottom)), null)
        g.rect(0.0, 0.0, w, h, base)
        radial(g, l, w * .12, h * .08, 0.0, big * .72, intArrayOf(tint(theme.listener, .1), tint(theme.listener, .03), tint(theme.listener, 0.0)), floatArrayOf(0f, .5f, 1f))
        radial(g, l, w * .9, h * .46, 0.0, big * .55, intArrayOf(tint(theme.signal, .055 + style.glow * .025), tint(theme.signal, 0.0)), floatArrayOf(0f, 1f))
        if (style.grid) grid(g, l, project)

        val st = l.stage
        val stageBig = max(st.w, st.h)
        radial(g, l, st.x + st.w / 2, st.y + st.h * .48, min(w, h) * .05, stageBig * .7,
            intArrayOf(tint(theme.signal, .075 + style.glow * .05), tint(theme.accent, .022 + style.glow * .018), tint(theme.signal, 0.0)), floatArrayOf(0f, .45f, 1f))
        radial(g, l, st.x + st.w * .18, st.y + st.h * .82, 0.0, stageBig * .42, intArrayOf(tint(theme.listener, .06), tint(theme.listener, 0.0)), floatArrayOf(0f, 1f))

        if (style.vignette > .005) {
            val s = clamp(style.vignette)
            fun black(a: Double) = Css.alpha(BLACK, a)
            radial(g, l, w * .5, h * .46, min(w, h) * .3, big * .82, intArrayOf(black(0.0), black(.1 * s), black(.62 * s)), floatArrayOf(0f, .62f, 1f))
            val p = g.fill(-1)
            p.shader = g.vertical(0.0, h, intArrayOf(black(.24 * s), black(0.0), black(0.0), black(.34 * s)), floatArrayOf(0f, .14f, .86f, 1f))
            g.rect(0.0, 0.0, w, h, p)
        }
    }

    private fun grid(g: Gfx, l: Layout, project: Project) {
        val w = l.w; val h = l.h
        val wide = Frame.ratio(project.aspect) > 1.3
        val horizon = h * if (wide) .66 else .615
        val width = max(.75, min(w, h) * .0011)
        val color = Css.parse(project.theme.grid)
        val energy = project.style.energy
        val rows = if (wide) 9 else 11
        for (i in 1..rows) {
            val y = horizon + (i.toDouble() / rows).pow(2.15) * (h - horizon)
            g.line(0.0, y, w, y, g.stroke(color, width, .052 + energy * .015))
        }
        val vp = w * .5
        g.save()
        g.canvas.clipRect(0f, horizon.toFloat(), w.toFloat(), h.toFloat())
        for (j in -15..15) g.line(vp, horizon, w * .5 + j * w * .084, h * 1.04, g.stroke(color, width, .045 + energy * .012))
        g.restore()
        g.line(0.0, horizon, w, horizon, g.stroke(color, width, .08))
        for (j in doubleArrayOf(-3.0, -1.5, 0.0, 1.5, 3.0)) g.line(vp, horizon, w * .5 + j * w * .22, 0.0, g.stroke(color, width, .022))
    }

    private fun particles(g: Gfx, l: Layout, project: Project, seed: Int, time: Double) {
        val style = project.style
        if (!style.particles || style.particleDensity <= .005) return
        val w = l.w; val h = l.h
        val theme = project.theme
        val count = (6 + clamp(style.particleDensity) * 40).roundToInt()
        val key = "$seed|$count|${project.themeId}|${w.toInt()}x${h.toInt()}"
        if (key != particleKey) {
            val rnd = Mulberry(seed xor 0xa511e9b3u.toInt())
            val tints = intArrayOf(Css.parse(theme.signal), Css.parse(theme.accent), Css.parse(theme.listener), Css.parse(theme.text))
            particleSpecs = Array(count) {
                ParticleSpec(
                    baseX = rnd.next() * w,
                    baseY = rnd.next() * h,
                    r = min(w, h) * (.0008 + rnd.next().pow(1.8) * .0024),
                    speed = .006 + rnd.next() * .02,
                    amp = w * (.004 + rnd.next() * .016),
                    freq = .12 + rnd.next() * .28,
                    phase = rnd.next() * TAU,
                    alphaBase = .12 + rnd.next() * .34,
                    tint = tints[(rnd.next() * tints.size).toInt() % tints.size],
                )
            }
            particleKey = key
        }
        val flow = .32 + style.energy * .9
        val span = h + 48
        val useGlow = !g.fastPreview && style.glow > .2
        val glowAmount = .45 + .5 * style.glow
        for (p in particleSpecs) {
            val y = (p.baseY - time * flow * p.speed * h).mod(span) - 24
            val x = p.baseX + sin(time * p.freq + p.phase) * p.amp
            val alpha = p.alphaBase * (.72 + .28 * sin(time * .9 + p.phase * 2.3))
            if (useGlow) g.glowDot(x, y, p.r, p.tint, glowAmount, alpha)
            else g.circle(x, y, p.r, g.fill(p.tint, alpha))
        }
    }

    /** Film grain: a small noise tile repeated over the finished frame. */
    fun grain(g: Gfx, l: Layout, style: Style, seed: Int, time: Double) {
        if (style.grain <= .005) return
        if (grain == null || grainSeed != seed) {
            val size = 96
            val rnd = Mulberry(seed xor 0x51ed270b)
            val pixels = IntArray(size * size)
            for (i in pixels.indices) {
                val r = rnd.next(); val gr = rnd.next(); val b = rnd.next()
                if (r < .45) continue
                val v = (150 + gr * 105).roundToInt()
                pixels[i] = Css.argb((16 + b * 92).roundToInt(), v, v, min(255, v + (b * 12).roundToInt()))
            }
            val tile = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
            grain = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            grainSeed = seed
        }
        val step = floor(time * 24).toLong()
        val p = g.fill(-1, clamp(style.grain * .34, 0.0, .42))
        p.shader = grain
        g.save()
        g.translate(((step * 13) % 96).toDouble(), ((step * 7) % 96).toDouble())
        g.rect(-96.0, -96.0, l.w + 192, l.h + 192, p)
        g.restore()
    }
}
