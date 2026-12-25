package com.mich.facelessnative.engine

import kotlin.math.*

/*
 * Shape geometry (v1.7). Pure Kotlin with no Android types. Each generator builds a shape around the
 * origin. The caller scales and moves the points onto the stage, so the same shape works at any size.
 * Y grows downwards, as on screen.
 */

/** A point in shape space. */
data class Vec(val x: Double, val y: Double)

object Shapes {

    /** Regular polygon with [sides] vertices on a circle of [radius]. The first vertex is at [rotation] radians (default: pointing up). */
    fun ngon(sides: Int, radius: Double, rotation: Double = -PI / 2): List<Vec> {
        val n = sides.coerceIn(3, 64)
        return (0 until n).map { i ->
            val a = rotation + 2 * PI * i / n
            Vec(cos(a) * radius, sin(a) * radius)
        }
    }

    /**
     * Heart from the classic parametric curve, fitted so its extent is about [radius] wide.
     * The bounding box is centred on the origin.
     */
    fun heart(radius: Double, samples: Int = 96): List<Vec> {
        val k = radius / 16.5
        return (0 until samples).map { i ->
            val t = 2 * PI * i / samples
            val x = 16 * sin(t).pow(3)
            val y = 13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)
            Vec(x * k, -(y + 2.5) * k)
        }
    }

    /** Plus sign: arms reach [radius] from the centre. [thickness] is the half-width of each arm as a fraction of [radius]. */
    fun plus(radius: Double, thickness: Double = .34): List<Vec> {
        val r = radius
        val h = r * thickness.coerceIn(.05, .95)
        return listOf(
            Vec(h, -r), Vec(h, -h), Vec(r, -h), Vec(r, h), Vec(h, h), Vec(h, r),
            Vec(-h, r), Vec(-h, h), Vec(-r, h), Vec(-r, -h), Vec(-h, -h), Vec(-h, -r),
        )
    }

    /** Circular arc from [startDeg] sweeping [sweepDeg] (degrees, clockwise on screen). Returns an open polyline. */
    fun arc(radius: Double, startDeg: Double, sweepDeg: Double, samples: Int = 96): List<Vec> {
        val a0 = Math.toRadians(startDeg)
        val sw = Math.toRadians(sweepDeg)
        val n = max(2, samples)
        return (0..n).map { i ->
            val a = a0 + sw * i / n
            Vec(cos(a) * radius, sin(a) * radius)
        }
    }

    /**
     * Speech bubble: a rounded rectangle of [width] x [height] with one tail on the bottom edge.
     * The tail's tip sits at [tailX] (horizontal position, same units as width), [tailDrop] below the bottom
     * edge, and its base is [tailHalf] either side of [tailX]. Keep |tailX| + tailHalf under width/2 - radius.
     */
    fun speechBubble(
        width: Double, height: Double, radius: Double,
        tailX: Double, tailDrop: Double, tailHalf: Double, corner: Int = 6,
    ): List<Vec> {
        val w2 = width / 2
        val h2 = height / 2
        val r = radius.coerceIn(0.0, min(w2, h2))
        fun arcPoints(cx: Double, cy: Double, fromDeg: Double, toDeg: Double): List<Vec> =
            (0..corner).map { i ->
                val a = Math.toRadians(fromDeg + (toDeg - fromDeg) * i / corner)
                Vec(cx + cos(a) * r, cy + sin(a) * r)
            }
        val out = ArrayList<Vec>()
        out += arcPoints(-w2 + r, -h2 + r, 180.0, 270.0)   // top left
        out += arcPoints(w2 - r, -h2 + r, 270.0, 360.0)    // top right
        out += arcPoints(w2 - r, h2 - r, 0.0, 90.0)        // bottom right
        out += Vec(tailX + tailHalf, h2)                    // tail base, right
        out += Vec(tailX, h2 + tailDrop)                    // tail tip
        out += Vec(tailX - tailHalf, h2)                    // tail base, left
        out += arcPoints(-w2 + r, h2 - r, 90.0, 180.0)     // bottom left
        return out
    }
}
