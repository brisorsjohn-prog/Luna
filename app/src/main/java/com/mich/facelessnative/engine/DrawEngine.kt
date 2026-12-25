package com.mich.facelessnative.engine

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.*

private const val TAU = PI * 2

/**
 * Everything one layer needs to draw itself at one moment.
 * [t] is local scene time in seconds, [p] is the scene's 0..1 progress, and [time] resolves narration anchors.
 */
class DrawEnv(
    val w: Double, val h: Double, val u: Double, val t: Double, val p: Double, val seed: Int, val theme: Theme,
    val time: TimeCtx = TimeCtx.EMPTY,
    val anchorT: Double = t,
    val anchorP: Double = p,
)

/** Evaluates a track at the env's progress. Keys with unresolved anchors are ignored. */
private fun evalKeys(keys: List<Key>, env: DrawEnv, fallback: Double): Double {
    val size = keys.size
    if (size == 0) return fallback
    if (size == 1) {
        val p = keys[0].t.progress(env.time)
        return if (p.isFinite()) keys[0].v else fallback
    }
    var count = 0
    var sorted = true
    var prevT = Double.NEGATIVE_INFINITY
    val ts = DoubleArray(size)
    val ks = arrayOfNulls<Key>(size)
    for (i in 0 until size) {
        val k = keys[i]
        val tp = k.t.progress(env.time)
        if (!tp.isFinite()) continue
        if (tp < prevT) sorted = false
        prevT = tp
        ts[count] = tp
        ks[count] = k
        count++
    }
    if (count == 0) return fallback
    if (count == 1) return ks[0]!!.v
    if (!sorted) {
        for (i in 1 until count) {
            val ct = ts[i]
            val ck = ks[i]
            var j = i - 1
            while (j >= 0 && ts[j] > ct) {
                ts[j + 1] = ts[j]
                ks[j + 1] = ks[j]
                j--
            }
            ts[j + 1] = ct
            ks[j + 1] = ck
        }
    }
    val t = if (keys.any { it.t.isAnchor }) env.anchorP else env.p
    if (t <= ts[0]) return ks[0]!!.v
    if (t >= ts[count - 1]) return ks[count - 1]!!.v
    for (i in 0 until count - 1) {
        val ta = ts[i]
        val tb = ts[i + 1]
        if (t >= ta && t <= tb) {
            val a = ks[i]!!
            val b = ks[i + 1]!!
            return lerp(a.v, b.v, ease(b.ease ?: a.ease ?: "easeInOut", (t - ta) / max(.00001, tb - ta)))
        }
    }
    return ks[count - 1]!!.v
}

private val propDefaults = mapOf(
    "rotation" to 0.0, "scale" to 1.0, "opacity" to 1.0, "progress" to 1.0, "along" to .5, "size" to .036,
    "width" to .004, "strokeWidth" to .003, "count" to 24.0, "x" to 0.0, "y" to 0.0, "r" to .02,
    "x1" to 0.0, "y1" to 0.0, "x2" to .1, "y2" to 0.0,
)

private fun baseGeom(l: Layer): HashMap<String, Double> {
    val g = hashMapOf("opacity" to clamp(l.num("opacity", 1.0)), "rotation" to 0.0, "scale" to 1.0)
    fun take(name: String, fallback: Double) { g[name] = l.num(name, fallback) }
    fun strokeOr(fallback: Double) { g["strokeWidth"] = l.nums["strokeWidth"] ?: fallback }
    when (l.type) {
        "circle", "sphere", "star" -> { take("x", 0.0); take("y", 0.0); take("r", .02); strokeOr(.003) }
        "rect" -> { take("x", 0.0); take("y", 0.0); take("width", .2); take("height", .1); take("radius", 0.0); strokeOr(.003) }
        "ellipse" -> { take("x", 0.0); take("y", 0.0); take("width", .2); take("height", .1); strokeOr(.003) }
        "line", "arrow" -> { take("x1", 0.0); take("y1", 0.0); take("x2", .1); take("y2", 0.0); g["progress"] = 1.0; strokeOr(l.num("width", .004)) }
        "polyline" -> { g["progress"] = 1.0; strokeOr(l.num("width", .004)) }
        "polygon" -> { g["progress"] = 1.0; strokeOr(.004) }
        "text" -> { take("x", 0.0); take("y", 0.0); take("size", .036) }
        "cube" -> { take("x", 0.0); take("y", 0.0); take("width", .2); strokeOr(.003) }
        "mesh" -> { take("x", 0.0); take("y", 0.0); take("width", .2); take("rotX", 0.0); take("rotY", 0.0); take("rotZ", 0.0); strokeOr(.003) }
        "emitter" -> { take("x", 0.0); take("y", 0.0); take("count", 24.0); take("size", .006); take("speed", .2); take("spreadX", .2); take("spreadY", .2); take("trail", 0.0) }
        // v1.7 shapes. "start" and "sweep" are degrees; the arc is an open stroke, so it can draw on.
        "ngon", "triangle", "heart", "plus", "ring" -> { take("x", 0.0); take("y", 0.0); take("r", .02); strokeOr(.003) }
        "arc" -> { take("x", 0.0); take("y", 0.0); take("r", .06); take("start", -90.0); take("sweep", 270.0); g["progress"] = 1.0; strokeOr(.004) }
        in extraShapes -> { take("x", 0.0); take("y", 0.0); take("r", .1); g["progress"] = 1.0; strokeOr(.005) }
        "bubble" -> { take("x", 0.0); take("y", 0.0); take("width", .24); take("height", .14); strokeOr(.003) }
    }
    if (l.type in outlineTypes(l)) g["progress"] = 1.0
    return g
}

private fun applyTracks(l: Layer, g: HashMap<String, Double>, env: DrawEnv) {
    for ((prop, keys) in l.tracks) g[prop] = evalKeys(keys, env, g[prop] ?: propDefaults[prop] ?: 0.0)
}

private fun morphAmount(l: Layer, env: DrawEnv): Double {
    val m = l.morph ?: return 0.0
    val anchored = m.start.isAnchor || m.end.isAnchor
    val current = if (anchored) env.anchorP else env.p
    return ease(m.ease, segment(current, m.start.progressOr(env.time, 0.0), m.end.progressOr(env.time, 1.0)))
}

private fun anchor(byId: Map<String, Layer>, id: String, along: Double, env: DrawEnv): Pt? {
    val l = byId[id] ?: return null
    val g = baseGeom(l)
    applyTracks(l, g, env)
    return when (l.type) {
        "line" -> pointAlong(listOf(Pt(g.getValue("x1") * env.w, g.getValue("y1") * env.h), Pt(g.getValue("x2") * env.w, g.getValue("y2") * env.h)), along)
        "polyline", "polygon" -> {
            val pts = l.points.map { Pt(it.first * env.w, it.second * env.h) }
            pointAlong(if (l.smooth) smooth(pts) else pts, along)
        }
        "circle" -> {
            val r = l.repeat?.takeIf { it.kind == "radial" }
            val rad = if (r != null) r.radius * env.u else g.getValue("r") * env.u
            val cx = if (r != null) r.cx * env.w else g.getValue("x") * env.w
            val cy = if (r != null) r.cy * env.h else g.getValue("y") * env.h
            val angle = (r?.startAngle ?: -PI / 2) + (r?.sweep ?: TAU) * along
            Pt(cx + cos(angle) * rad, cy + sin(angle) * rad)
        }
        else -> Pt((g["x"] ?: 0.0) * env.w, (g["y"] ?: 0.0) * env.h)
    }
}

private fun resolve(l: Layer, env: DrawEnv, byId: Map<String, Layer>, skipMorph: Boolean): HashMap<String, Double> {
    val g = baseGeom(l)
    applyTracks(l, g, env)
    val m = l.morph
    if (!skipMorph && m != null && m.to.type == l.type) {
        val target = baseGeom(m.to)
        applyTracks(m.to, target, env)
        val k = morphAmount(l, env)
        for (key in g.keys.toList()) if (key != "opacity") target[key]?.let { g[key] = lerp(g.getValue(key), it, k) }
        g["opacity"] = lerp(g["opacity"] ?: 1.0, target["opacity"] ?: 1.0, k)
    }

    var alpha = 1.0
    var scale = 1.0
    val canDraw = l.type == "line" || l.type == "polyline" || l.type == "polygon" || l.type == "arrow" || l.type == "arc" || l.type in outlineTypes(l)
    l.timing?.let { tm ->
        val start = clamp(tm.start.progressOr(env.time, 0.0))
        val end = clamp(max(tm.end.progressOr(env.time, 1.0), start + .01))
        val p = if (tm.start.isAnchor || tm.end.isAnchor) env.anchorP else env.p
        if (p < start || p > end) alpha = 0.0 else {
            val span = end - start
            val inT = segment(p, start, start + max(.0001, min(.12, span / 2)))
            if (tm.enter == "draw" && canDraw) g["progress"] = easeInOutCubic(segment(p, start, start + span * .6))
            else if (tm.enter == "pop") { alpha = easeOutCubic(inT); scale = easeOutBack(inT) }
            else if (tm.enter == "fade" || tm.enter == "draw") alpha = easeOutCubic(inT)
            if (tm.exit == "fade") alpha *= 1 - easeInOutCubic(segment(p, end - min(.1, span / 2), end))
            val k = easeOutCubic(inT)
            when (tm.enter) {
                "slideUp" -> { g["dy"] = .12 * (1 - k); alpha *= k }
                "slideLeft" -> { g["dx"] = .2 * (1 - k); alpha *= k }
                "slideRight" -> { g["dx"] = -.2 * (1 - k); alpha *= k }
                "zoom" -> { scale *= 1.8 - .8 * k; alpha *= k }
                "bounce" -> scale *= ease("bounceOut", inT)
                "elastic" -> scale *= ease("elasticOut", inT)
                "spin" -> { g["rotation"] = (g["rotation"] ?: 0.0) - TAU * (1 - k); scale *= k }
            }
            if (tm.exit == "shrink") scale *= 1 - easeInOutCubic(segment(p, end - min(.1, span / 2), end))
            val wave = sin(env.t * TAU * .6)
            when (tm.motion) {
                "float" -> g["dy"] = (g["dy"] ?: 0.0) + wave * .012
                "shake" -> g["dx"] = (g["dx"] ?: 0.0) + sin(env.t * 45) * .006
                "breathe" -> scale *= 1 + .05 * wave
                "rotate" -> g["rotation"] = (g["rotation"] ?: 0.0) + env.t
                "swing" -> g["rotation"] = (g["rotation"] ?: 0.0) + wave * .15
            }
            if (tm.pulse) scale *= 1 + .035 * sin(p * TAU * 2)
        }
    }
    g["opacity"] = clamp((g["opacity"] ?: 1.0) * alpha)
    g["scale"] = (g["scale"] ?: 1.0) * scale

    l.follow?.let { id ->
        val along = l.alongKeys?.let { evalKeys(it, env, .5) } ?: l.num("along", .5)
        anchor(byId, id, clamp(along), env)?.let { a ->
            when (l.type) {
                "line", "arrow" -> {
                    g["x1"] = g.getValue("x1") + a.x / env.w; g["x2"] = g.getValue("x2") + a.x / env.w
                    g["y1"] = g.getValue("y1") + a.y / env.h; g["y2"] = g.getValue("y2") + a.y / env.h
                }
                "polyline", "polygon" -> { g["fx"] = a.x / env.w; g["fy"] = a.y / env.h }
                else -> { g["x"] = a.x / env.w; g["y"] = a.y / env.h }
            }
        }
    }

    // Layer effects (v1.7). The state is in stage fractions, so the same numbers work at any size.
    if (l.effects.isNotEmpty()) {
        val fx = evalFx(l.effects, env.time, env.t, env.anchorT)
        if (g.containsKey("x")) { g["x"] = g.getValue("x") + fx.dx; g["y"] = g.getValue("y") + fx.dy }
        if (g.containsKey("x1")) {
            g["x1"] = g.getValue("x1") + fx.dx; g["x2"] = g.getValue("x2") + fx.dx
            g["y1"] = g.getValue("y1") + fx.dy; g["y2"] = g.getValue("y2") + fx.dy
        }
        g["fx"] = (g["fx"] ?: 0.0) + fx.dx
        g["fy"] = (g["fy"] ?: 0.0) + fx.dy
        g["rotation"] = (g["rotation"] ?: 0.0) + fx.rot
        g["scale"] = (g["scale"] ?: 1.0) * fx.scale
        g["opacity"] = clamp((g["opacity"] ?: 1.0) * fx.alpha)
        g["fxBlur"] = fx.blur
        fx.reveal?.let { g["fxReveal"] = it }
        fx.count?.let { g["fxCount"] = it }
    }
    return g
}

private fun offsets(l: Layer, env: DrawEnv): List<Pair<Double, Double>> {
    val r = l.repeat ?: return listOf(0.0 to 0.0)
    val n = r.count.coerceIn(1, 64)
    return (0 until n).map { i ->
        if (r.kind == "linear") r.dx * i to r.dy * i
        else {
            val a = r.startAngle + r.sweep * i / n
            cos(a) * r.radius * env.u / env.w to sin(a) * r.radius * env.u / env.h
        }
    }
}

private fun gradient(l: Layer, x: Double, y: Double, w: Double, h: Double): Shader? {
    val g = l.gradient ?: return null
    val dx = cos(g.angle); val dy = sin(g.angle)
    val half = max(.5, (abs(dx) * w + abs(dy) * h) / 2)
    val cx = x + w / 2; val cy = y + h / 2
    return LinearGradient((cx - dx * half).toFloat(), (cy - dy * half).toFloat(), (cx + dx * half).toFloat(), (cy + dy * half).toFloat(),
        IntArray(g.colors.size) { Css.parse(g.colors[it]) }, null, Shader.TileMode.CLAMP)
}

/** Complementary error function (Numerical Recipes), used for soft blurred discs. */
private fun erfc(x: Double): Double {
    val z = abs(x)
    val t = 1 / (1 + .5 * z)
    val r = t * exp(-z * z - 1.26551223 + t * (1.00002368 + t * (.37409196 + t * (.09678418 + t * (-.18628806 +
        t * (.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-.82215223 + t * .17087277)))))))))
    return if (x >= 0) r else 2 - r
}

/**
 * The web version blurs with a CSS filter. Phone GPUs cannot do that cheaply, so a
 * blurred disc or ellipse is painted as one radial gradient with a matching falloff.
 */
private fun softEllipse(g: Gfx, cx: Double, cy: Double, rx: Double, ry: Double, color: Int, sigma: Double) {
    if (rx <= 0 || ry <= 0) return
    val r = sqrt(rx * ry)
    val outer = r + 2.5 * sigma
    val peak = 1 - exp(-r * r / (2 * sigma * sigma))
    val n = 12
    val stops = FloatArray(n) { it / (n - 1f) }
    val colors = IntArray(n) {
        val d = outer * it / (n - 1)
        val edge = .5 * erfc((d - r) / (sigma * sqrt(2.0)))
        val a = if (it == n - 1) 0.0 else min(edge, peak)
        Css.alpha(color, a * ((color ushr 24) and 255) / 255.0)
    }
    val p = g.fill(-1)
    g.save()
    g.translate(cx, cy)
    g.canvas.scale((rx / r).toFloat(), (ry / r).toFloat())
    p.shader = RadialGradient(0f, 0f, outer.toFloat(), colors, stops, Shader.TileMode.CLAMP)
    g.circle(0.0, 0.0, outer, p)
    g.restore()
}

/** Fill and/or stroke a closed path (ellipse, star, cube, mesh faces and v1.7 shapes). */
private fun paintClosed(g: Gfx, env: DrawEnv, l: Layer, path: Path, fill: String?, shader: Shader?, stroke: String?, width: Double) {
    val glow = if (l.num("glow", 0.0) > .01) env.u * .02 * l.num("glow", 0.0) else 0.0
    if (fill != null || shader != null) {
        val p = g.fill(if (shader != null) -1 else Css.parse(fill!!))
        p.shader = shader
        g.shadow(p, Css.parse(stroke ?: fill ?: "transparent"), glow)
        g.path(path, p)
    }
    if (stroke != null) {
        val p = g.stroke(Css.parse(stroke), max(.5, width * env.u), 1.0, l.dash.map { max(.5, it * env.u) })
        g.shadow(p, Css.parse(stroke), glow)
        g.path(path, p)
    }
}

private fun paintLayer(g: Gfx, l: Layer, geom: Map<String, Double>, ox: Double, oy: Double, env: DrawEnv) {
    val w = env.w; val h = env.h; val u = env.u
    fun v(name: String) = geom[name] ?: 0.0
    val opacity = clamp(geom["opacity"] ?: 1.0)
    if (opacity <= .002) return
    val sc = geom["scale"] ?: 1.0
    val glow = l.num("glow", 0.0)
    val glowPx = if (glow > .01) u * .02 * glow else 0.0
    val dash = l.dash.map { max(.5, it * u) }
    val explicit = l.stroke ?: l.color
    val cx = (v("x") + ox) * w
    val cy = (v("y") + oy) * h
    val blur = l.num("blur", 0.0) * u * .03
    g.save()
    g.alpha *= opacity
    g.blurPx = (geom["fxBlur"] ?: 0.0) * u
    when (l.type) {
        "circle" -> {
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                if (blur > .5 && l.gradient == null) {
                    l.fill?.let { softEllipse(g, cx, cy, r, r, Css.parse(it), blur) }
                } else {
                    val shader = gradient(l, cx - r, cy - r, r * 2, r * 2)
                    if (shader != null) {
                        val p = g.fill(-1); p.shader = shader
                        g.shadow(p, Css.parse(l.stroke ?: "transparent"), glowPx)
                        g.circle(cx, cy, r, p)
                    } else l.fill?.let { f ->
                        if (glow > .01) g.glowDot(cx, cy, r, Css.parse(f), glow) else g.circle(cx, cy, r, g.fill(Css.parse(f)))
                    }
                }
                l.stroke?.let {
                    val p = g.stroke(Css.parse(it), max(.5, v("strokeWidth") * u), 1.0, dash)
                    g.shadow(p, Css.parse(it), glowPx)
                    g.circle(cx, cy, r, p)
                }
            }
        }
        "rect" -> {
            val rw = max(0.0, v("width") * u * sc)
            val rh = max(0.0, v("height") * u * sc)
            if (rw > 0 && rh > 0) {
                val x = (v("x") + ox) * w
                val y = (v("y") + oy) * h
                val radius = max(0.0, min(v("radius") * u, min(rw / 2, rh / 2))).toFloat()
                g.translate(x + rw / 2, y + rh / 2); g.rotate(v("rotation")); g.translate(-(x + rw / 2), -(y + rh / 2))
                val path = Path()
                path.addRoundRect(x.toFloat(), y.toFloat(), (x + rw).toFloat(), (y + rh).toFloat(), radius, radius, Path.Direction.CW)
                val shader = gradient(l, x, y, rw, rh)
                val drop = l.shadow
                fun shadowFor(p: Paint, glowColor: String?) {
                    if (drop != null) g.shadow(p, Css.parse(drop.color), max(.02, drop.blur * u), drop.x * u, drop.y * u, drop.blur * u)
                    else g.shadow(p, Css.parse(glowColor ?: "transparent"), glowPx)
                }
                val filled = shader != null || l.fill != null
                if (filled) {
                    val p = g.fill(if (shader != null) -1 else Css.parse(l.fill!!))
                    p.shader = shader
                    shadowFor(p, l.stroke ?: l.fill)
                    g.path(path, p)
                }
                l.stroke?.let {
                    val p = g.stroke(Css.parse(it), max(.5, v("strokeWidth") * u), 1.0, dash)
                    if (!filled || drop == null) shadowFor(p, it)
                    g.path(path, p)
                }
            }
        }
        "line" -> g.polyline(listOf(Pt((v("x1") + ox) * w, (v("y1") + oy) * h), Pt((v("x2") + ox) * w, (v("y2") + oy) * h)),
            Css.parse(explicit ?: env.theme.text), v("strokeWidth") * u, clamp(v("progress")), dash, glowPx)
        "polyline", "polygon" -> {
            var pts = l.points.map { Pt((it.first + ox + v("fx")) * w, (it.second + oy + v("fy")) * h) }
            if (pts.isNotEmpty()) {
                if (l.smooth) pts = smooth(pts)
                if ((l.type == "polygon" || l.closed) && pts.size > 2) pts = pts + pts[0]
                val progress = clamp(v("progress"))
                var shader: Shader? = null
                if (l.gradient != null) {
                    val x0 = pts.minOf { it.x }; val y0 = pts.minOf { it.y }
                    shader = gradient(l, x0, y0, pts.maxOf { it.x } - x0, pts.maxOf { it.y } - y0)
                }
                val filled = shader != null || l.fill != null
                if (filled && progress >= .999 && pts.size > 2) {
                    val p = g.fill(if (shader != null) -1 else Css.parse(l.fill!!))
                    p.shader = shader
                    g.shadow(p, Css.parse(explicit ?: l.fill ?: "transparent"), glowPx)
                    g.path(g.pathOf(pts, true), p)
                }
                if (explicit != null || !filled)
                    g.polyline(pts, Css.parse(explicit ?: env.theme.text), v("strokeWidth") * u, progress, dash, glowPx)
            }
        }
        "ellipse" -> {
            val rx = max(0.0, v("width") * u * sc / 2)
            val ry = max(0.0, v("height") * u * sc / 2)
            if (rx > 0 && ry > 0) {
                val soft = blur > .5 && l.fill != null && l.gradient == null
                if (soft) softEllipse(g, cx, cy, rx, ry, Css.parse(l.fill!!), blur)
                val path = Path()
                path.addOval((cx - rx).toFloat(), (cy - ry).toFloat(), (cx + rx).toFloat(), (cy + ry).toFloat(), Path.Direction.CW)
                paintClosed(g, env, l, path, if (soft) null else l.fill, gradient(l, cx - rx, cy - ry, rx * 2, ry * 2), l.stroke, v("strokeWidth"))
            }
        }
        "star" -> {
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                val spikes = l.num("spikes", 5.0).roundToInt().coerceIn(3, 12)
                val inner = clamp(l.num("inner", .5), .1, .95)
                val pts = (0 until spikes * 2).map {
                    val radius = if (it % 2 == 0) r else r * inner
                    val a = -PI / 2 + it * PI / spikes
                    Pt(cx + cos(a) * radius, cy + sin(a) * radius)
                }
                paintClosed(g, env, l, g.pathOf(pts, true), l.fill, gradient(l, cx - r, cy - r, r * 2, r * 2), l.stroke, v("strokeWidth"))
            }
        }
        in outlineTypes(l) -> {
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                g.translate(cx, cy); g.rotate(v("rotation")); g.translate(-cx, -cy)
                val (pts, closed) = shapePoints(l.type, cx, cy, r, l.num("sides", 6.0).roundToInt())
                val progress = clamp(v("progress"))
                val shader = gradient(l, cx - r, cy - r, r * 2, r * 2)
                if (closed && progress >= .999 && (l.fill != null || shader != null))
                    paintClosed(g, env, l, g.pathOf(pts, true), l.fill, shader, null, 0.0)
                val line = explicit ?: if (closed && l.fill != null) null else env.theme.accent
                if (line != null) g.polyline(pts, Css.parse(line), v("strokeWidth") * u, progress, dash, glowPx)
            }
        }
        "ngon", "triangle", "heart", "plus" -> {
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                val unit = when (l.type) {
                    "ngon" -> Shapes.ngon(l.num("sides", 6.0).roundToInt(), 1.0)
                    "triangle" -> Shapes.ngon(3, 1.0)
                    "heart" -> Shapes.heart(1.0)
                    else -> Shapes.plus(1.0, l.num("thickness", .34))
                }
                val rot = v("rotation")
                val c = cos(rot); val s = sin(rot)
                val pts = unit.map { Pt(cx + (it.x * c - it.y * s) * r, cy + (it.x * s + it.y * c) * r) }
                paintClosed(g, env, l, g.pathOf(pts, true), l.fill, gradient(l, cx - r, cy - r, r * 2, r * 2), l.stroke, v("strokeWidth"))
            }
        }
        "ring" -> {
            // Outer circle plus inner circle, filled with the even-odd rule so the middle is a hole.
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                val inner = clamp(l.num("inner", .6), .05, .95)
                val path = Path()
                path.fillType = Path.FillType.EVEN_ODD
                path.addCircle(cx.toFloat(), cy.toFloat(), r.toFloat(), Path.Direction.CW)
                path.addCircle(cx.toFloat(), cy.toFloat(), (r * inner).toFloat(), Path.Direction.CW)
                paintClosed(g, env, l, path, l.fill, gradient(l, cx - r, cy - r, r * 2, r * 2), l.stroke, v("strokeWidth"))
            }
        }
        "arc" -> {
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                val pts = Shapes.arc(r, v("start"), v("sweep")).map { Pt(cx + it.x, cy + it.y) }
                g.polyline(pts, Css.parse(explicit ?: env.theme.text), v("strokeWidth") * u, clamp(v("progress")), dash, glowPx)
            }
        }
        "bubble" -> {
            val bw = max(0.0, v("width") * u * sc)
            val bh = max(0.0, v("height") * u * sc)
            if (bw > 0 && bh > 0) {
                val pts = Shapes.speechBubble(bw, bh, min(bw, bh) * l.num("radius", .25),
                    l.num("tailX", -.22) * bw, l.num("tail", .22) * bh, l.num("tailWidth", .08) * bw)
                    .map { Pt(cx + it.x, cy + it.y) }
                paintClosed(g, env, l, g.pathOf(pts, true), l.fill, gradient(l, cx - bw / 2, cy - bh / 2, bw, bh), l.stroke, v("strokeWidth"))
            }
        }
        "sphere" -> {
            val r = max(0.0, v("r") * u * sc)
            if (r > 0) {
                val base = Css.parse(l.fill ?: l.stroke ?: "#ffffff")
                val p = g.fill(-1)
                p.shader = RadialGradient((cx - r * .35).toFloat(), (cy - r * .35).toFloat(), (r * 1.45).toFloat(),
                    intArrayOf(Css.mix(base, -1, .55), base, Css.mix(base, 0xFF000000.toInt(), .55)), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
                g.circle(cx, cy, r, p)
                l.stroke?.let {
                    val s = g.stroke(Css.parse(it), max(.5, v("strokeWidth") * u))
                    g.shadow(s, Css.parse(it), glowPx)
                    g.circle(cx, cy, r, s)
                }
            }
        }
        "arrow" -> {
            val a = Pt((v("x1") + ox) * w, (v("y1") + oy) * h)
            val b = Pt((v("x2") + ox) * w, (v("y2") + oy) * h)
            val color = Css.parse(explicit ?: env.theme.text)
            val progress = clamp(v("progress"))
            val head = max(4.0, l.num("head", .03) * u * sc)
            val angle = atan2(b.y - a.y, b.x - a.x)
            fun wing(side: Double) = Pt(b.x - cos(angle + side) * head, b.y - sin(angle + side) * head)
            val width = v("strokeWidth") * u
            g.polyline(listOf(a, b), color, width, progress, dash, glowPx)
            val hp = clamp((progress - .8) / .2)
            if (hp > 0) g.polyline(listOf(wing(-.45), b, wing(.45)), color, width, hp, glow = glowPx)
        }
        "cube" -> {
            val s = max(0.0, v("width") * u * sc)
            if (s > 0) {
                val off = s * l.num("depth", .5)
                val x0 = cx - s / 2 - off / 2
                val y0 = cy - s / 2 + off / 2
                fun lit(amount: Double): String? = l.fill?.let {
                    val c = Css.mix(Css.parse(it), if (amount > 0) -1 else 0xFF000000.toInt(), abs(amount))
                    "#%06x".format(c and 0xFFFFFF)
                }
                fun face(fill: String?, vararg pts: Pt) = paintClosed(g, env, l, g.pathOf(pts.toList(), true), fill, null, l.stroke, v("strokeWidth"))
                face(l.fill, Pt(x0, y0), Pt(x0 + s, y0), Pt(x0 + s, y0 + s), Pt(x0, y0 + s))
                face(lit(.25), Pt(x0, y0), Pt(x0 + s, y0), Pt(x0 + s + off, y0 - off), Pt(x0 + off, y0 - off))
                face(lit(-.3), Pt(x0 + s, y0), Pt(x0 + s + off, y0 - off), Pt(x0 + s + off, y0 + s - off), Pt(x0 + s, y0 + s))
            }
        }
        "mesh" -> {
            val size = max(0.0, v("width") * u * sc)
            if (size > 0) for (face in projectMesh(l, v("rotX"), v("rotY"), v("rotZ"), l.num("camera", 4.0), cx, cy, size)) {
                if (face.points.size < 3 || (!face.facing && !l.wire)) continue
                val fill = if (l.wire) null else l.fill?.let {
                    "#%06x".format(Css.mix(Css.parse(it), 0xFF000000.toInt(), (1 - face.brightness) * .7) and 0xFFFFFF)
                }
                paintClosed(g, env, l, g.pathOf(face.points, true), fill, null, l.stroke, v("strokeWidth"))
            }
        }
        "text" -> {
            // Effects can replace the text: countUp shows a number, typewriter reveals characters or words.
            var shown = l.text
            geom["fxCount"]?.let { value ->
                val cfx = l.effects.lastOrNull { it.kind == FxKind.COUNT_UP }
                shown = countText(value, cfx?.decimals ?: 0, cfx?.prefix ?: "", cfx?.suffix ?: "")
            }
            geom["fxReveal"]?.let { fraction ->
                shown = revealText(shown, fraction, l.effects.lastOrNull { it.kind == FxKind.TYPEWRITER }?.mode ?: "char")
            }
            if (shown.isNotEmpty()) {
                val size = max(1.0, v("size") * u * sc)
                val color = Css.parse(l.color ?: env.theme.text)
                g.translate(cx, cy)
                g.rotate(v("rotation"))
                g.text(shown, 0.0, 0.0, size, color, l.font, l.num("weight", 500.0).toInt(), l.align,
                    l.num("letterSpacing", 0.0), middle = true, shadowColor = color, shadowBlur = if (glow > .01) size * .5 * glow else 0.0)
            }
        }
        "emitter" -> emitter(g, l, geom, cx, cy, env)
    }
    g.blurPx = 0.0
    g.restore()
}

private fun emitter(g: Gfx, l: Layer, geom: Map<String, Double>, bx: Double, by: Double, env: DrawEnv) {
    val count = (geom["count"] ?: 24.0).roundToInt().coerceIn(0, 500)
    if (count <= 0) return
    val colorList = l.colors.ifEmpty { listOf(env.theme.signal, env.theme.accent, env.theme.listener) }
    val palette = IntArray(colorList.size) { Css.parse(colorList[it]) }
    val speed = max(.001, geom["speed"] ?: .2)
    val sx = max(0.0, geom["spreadX"] ?: .2) * env.w
    val sy = max(0.0, geom["spreadY"] ?: .2) * env.h
    val trail = clamp(geom["trail"] ?: 0.0)
    val seedMix = l.num("seed", 0.0).toInt()
    val baseSeed = env.seed * 31 + seedMix * 17 + 0x9e3779b9.toInt()
    val glow = l.num("glow", .6)
    val baseSize = (geom["size"] ?: .006) * env.u
    val useGlow = !g.fastPreview && glow > .02
    val drawTrail = trail > .01 && !g.fastPreview
    for (i in 0 until count) {
        val rnd = Mulberry(baseSeed xor (i * 0x85ebca6b.toInt()))
        val angle = rnd.next() * TAU
        val phase = rnd.next()
        val sizeF = .65 + rnd.next() * .7
        val color = palette[(rnd.next() * palette.size).toInt() % palette.size]
        val distF = rnd.next()
        val cycle = (env.t * speed * (.6 + distF * .8) + phase).mod(1.0)
        var dx = 0.0; var dy = 0.0; val a: Double
        when (l.direction) {
            "out" -> { val d = easeOutCubic(cycle); dx = cos(angle) * sx * .5 * d; dy = sin(angle) * sy * .5 * d; a = (1 - cycle).pow(1.2) }
            "in" -> { val d = 1 - easeOutCubic(cycle); dx = cos(angle) * sx * .5 * d; dy = sin(angle) * sy * .5 * d; a = sin(PI * cycle) }
            "up" -> { dx = sin(angle + cycle * 2.4) * sx * .12 * cycle; dy = -sy * easeOutCubic(cycle); a = 1 - cycle }
            else -> { dx = sin(angle + cycle * 2.4) * sx * .12 * cycle; dy = sy * easeOutCubic(cycle); a = 1 - cycle }
        }
        val radius = max(.4, baseSize * sizeF)
        if (a <= .008) continue
        if (drawTrail) {
            for (lag in doubleArrayOf(.06, .12)) {
                val c2 = (cycle - lag + 1) % 1
                var dy2 = dy
                if (l.direction == "down") dy2 = sy * easeOutCubic(c2)
                if (l.direction == "up") dy2 = -sy * easeOutCubic(c2)
                g.glowDot(bx + dx * .92, by + dy2 * .92, radius * .7, color, glow * .4, a * trail * .32)
            }
        }
        if (useGlow) g.glowDot(bx + dx, by + dy, radius, color, glow, a)
        else g.circle(bx + dx, by + dy, radius, g.fill(color, a))
    }
}

private fun core(g: Gfx, l: Layer, env: DrawEnv, byId: Map<String, Layer>, alphaMul: Double, skipMorph: Boolean) {
    val geom = resolve(l, env, byId, skipMorph)
    for ((ox, oy) in offsets(l, env)) {
        g.save()
        g.alpha *= clamp(alphaMul)
        paintLayer(g, l, geom, ox + (geom["dx"] ?: 0.0), oy + (geom["dy"] ?: 0.0), env)
        g.restore()
    }
}

private fun tree(g: Gfx, l: Layer, env: DrawEnv, byId: Map<String, Layer>, alphaMul: Double, depth: Int) {
    if (depth > 6) return
    val m = l.morph
    if (m != null && m.to.type != l.type) {
        val k = morphAmount(l, env)
        if (k < .999) core(g, l, env, byId, alphaMul * (1 - k), true)
        if (k > .001) tree(g, m.to, env, byId, alphaMul * k, depth + 1)
        return
    }
    core(g, l, env, byId, alphaMul, false)
}

/** Layers are painted in array order; the caller clips to the stage. */
fun drawLayers(g: Gfx, layers: List<Layer>, env: DrawEnv, cachedById: Map<String, Layer>? = null) {
    val byId = cachedById ?: HashMap<String, Layer>(layers.size).also { map ->
        for (l in layers) if (l.id.isNotEmpty()) map[l.id] = l
    }
    for (i in layers.indices) tree(g, layers[i], env, byId, 1.0, 0)
}
