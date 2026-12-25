package com.mich.facelessnative.engine

import kotlin.math.*

class Face(val points: List<Pt>, val depth: Double, val brightness: Double, val facing: Boolean)

private fun v(x: Double, y: Double, z: Double) = doubleArrayOf(x, y, z)

private val cubeV = listOf(v(-.5, -.5, -.5), v(.5, -.5, -.5), v(.5, .5, -.5), v(-.5, .5, -.5), v(-.5, -.5, .5), v(.5, -.5, .5), v(.5, .5, .5), v(-.5, .5, .5))
private val cubeF = listOf(listOf(0, 1, 2, 3), listOf(5, 4, 7, 6), listOf(4, 0, 3, 7), listOf(1, 5, 6, 2), listOf(3, 2, 6, 7), listOf(4, 5, 1, 0))
private val pyramidV = listOf(v(-.5, -.5, -.5), v(.5, -.5, -.5), v(.5, -.5, .5), v(-.5, -.5, .5), v(0.0, .5, 0.0))
private val pyramidF = listOf(listOf(0, 1, 2, 3), listOf(0, 4, 1), listOf(1, 4, 2), listOf(2, 4, 3), listOf(3, 4, 0))
private val prismV = listOf(v(-.5, -.5, -.4), v(.5, -.5, -.4), v(0.0, .5, -.4), v(-.5, -.5, .4), v(.5, -.5, .4), v(0.0, .5, .4))
private val prismF = listOf(listOf(0, 1, 2), listOf(3, 5, 4), listOf(0, 3, 4, 1), listOf(1, 4, 5, 2), listOf(2, 5, 3, 0))

private fun unit(a: DoubleArray): DoubleArray {
    val len = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]).takeIf { it > 0 } ?: 1.0
    return v(a[0] / len, a[1] / len, a[2] / len)
}
private val light = unit(v(-.45, .6, .66))
private fun centroid(p: List<DoubleArray>) = DoubleArray(3) { k -> p.sumOf { it[k] } / max(1, p.size) }

private fun rotate(a: DoubleArray, rx: Double, ry: Double, rz: Double): DoubleArray {
    var c = cos(rx); var s = sin(rx)
    val y1 = a[1] * c - a[2] * s; val z1 = a[1] * s + a[2] * c; val x1 = a[0]
    c = cos(ry); s = sin(ry)
    val x2 = x1 * c + z1 * s; val z2 = -x1 * s + z1 * c
    c = cos(rz); s = sin(rz)
    return v(x2 * c - y1 * s, x2 * s + y1 * c, z2)
}

/** Faces come back farthest first, so painting them in order overlaps correctly. */
fun projectMesh(l: Layer, rx: Double, ry: Double, rz: Double, camera: Double, cx: Double, cy: Double, size: Double): List<Face> {
    val (verts, faces) = when (l.preset) {
        "cube" -> cubeV to cubeF
        "pyramid" -> pyramidV to pyramidF
        "prism" -> prismV to prismF
        else -> l.vertices to l.faces
    }
    val rotated = verts.map { rotate(it, rx, ry, rz) }
    val centre = centroid(rotated)
    return faces.mapNotNull { indexes ->
        val local = indexes.mapNotNull { rotated.getOrNull(it) }
        if (local.size < 3) return@mapNotNull null
        val cf = centroid(local)
        var nx = 0.0; var ny = 0.0; var nz = 0.0
        for (i in local.indices) {
            val a = local[i]; val b = local[(i + 1) % local.size]
            nx += (a[1] - b[1]) * (a[2] + b[2]); ny += (a[2] - b[2]) * (a[0] + b[0]); nz += (a[0] - b[0]) * (a[1] + b[1])
        }
        var n = unit(v(nx, ny, nz))
        if (n[0] * (cf[0] - centre[0]) + n[1] * (cf[1] - centre[1]) + n[2] * (cf[2] - centre[2]) < 0) n = v(-n[0], -n[1], -n[2])
        val facing = -n[0] * cf[0] - n[1] * cf[1] + n[2] * (camera - cf[2]) > 0
        val brightness = .3 + .7 * max(0.0, n[0] * light[0] + n[1] * light[1] + n[2] * light[2])
        val points = if (local.any { camera - it[2] <= .02 }) emptyList() else local.map {
            val z = camera - it[2]
            Pt(cx + it[0] * camera / z * size, cy - it[1] * camera / z * size)
        }
        Face(points, camera - local.sumOf { it[2] } / local.size, brightness, facing)
    }.sortedByDescending { it.depth }
}
