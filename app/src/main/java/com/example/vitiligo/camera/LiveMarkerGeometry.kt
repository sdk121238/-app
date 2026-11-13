package com.example.vitiligo.camera

import org.opencv.core.Point
import kotlin.math.hypot
import kotlin.math.sqrt

internal data class LiveMarkerGeometry(
    val shortestSidePx: Double,
    val sidePxFromArea: Double,
    val perspectiveRatio: Double,
)

internal fun measureLiveMarkerGeometry(points: List<Point>): LiveMarkerGeometry? {
    if (!isClockwiseConvexQuad(points)) return null

    val edges = points.indices.map { i ->
        val a = points[i]
        val b = points[(i + 1) % 4]
        hypot(b.x - a.x, b.y - a.y)
    }
    val area = (cross(points[0], points[1], points[2]) + cross(points[0], points[2], points[3])) / 2
    val horizontal = (edges[0] + edges[2]) / 2
    val vertical = (edges[1] + edges[3]) / 2

    // Opposite edges alone cannot detect a projected square compressed along one axis or sheared.
    val perspective = minOf(
        ratio(edges[0], edges[2]),
        ratio(edges[1], edges[3]),
        ratio(horizontal, vertical),
        area / (horizontal * vertical),
    )
    return LiveMarkerGeometry(edges.min(), sqrt(area), perspective)
}

/** OpenCV orders marker corners clockwise in image coordinates, where y increases downward. */
internal fun isClockwiseConvexQuad(points: List<Point>): Boolean =
    points.size == 4 && points.all { it.x.isFinite() && it.y.isFinite() } && points.indices.all { i ->
        cross(points[i], points[(i + 1) % 4], points[(i + 2) % 4]) > 0
    }

private fun cross(origin: Point, a: Point, b: Point): Double =
    (a.x - origin.x) * (b.y - origin.y) - (a.y - origin.y) * (b.x - origin.x)

private fun ratio(a: Double, b: Double): Double = minOf(a, b) / maxOf(a, b)
