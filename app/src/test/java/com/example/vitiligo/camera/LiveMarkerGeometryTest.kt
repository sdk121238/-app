package com.example.vitiligo.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.opencv.core.Point
import kotlin.math.sqrt

class LiveMarkerGeometryTest {
    @Test
    fun areaAndPerspectiveAreInvariantUnderInPlaneRotation() {
        val diagonal = 80.0 / sqrt(2.0)
        val corners = listOf(
            Point(160.0, 100.0),
            Point(160.0 + diagonal, 100.0 + diagonal),
            Point(160.0, 100.0 + 2 * diagonal),
            Point(160.0 - diagonal, 100.0 + diagonal),
        )
        val geometry = requireNotNull(measureLiveMarkerGeometry(corners))
        assertEquals(80.0, geometry.shortestSidePx, 1e-8)
        assertEquals(80.0, geometry.sidePxFromArea, 1e-8)
        assertEquals(1.0, geometry.perspectiveRatio, 1e-8)
    }

    @Test
    fun equalOppositeEdgesDoNotHideForeshorteningOrShear() {
        val foreshortened = listOf(Point(0.0, 0.0), Point(80.0, 0.0), Point(80.0, 40.0), Point(0.0, 40.0))
        val sheared = listOf(Point(0.0, 0.0), Point(80.0, 0.0), Point(144.0, 48.0), Point(64.0, 48.0))

        assertEquals(0.5, requireNotNull(measureLiveMarkerGeometry(foreshortened)).perspectiveRatio, 1e-8)
        assertEquals(0.6, requireNotNull(measureLiveMarkerGeometry(sheared)).perspectiveRatio, 1e-8)
    }

    @Test
    fun malformedQuadsHaveNoGeometry() {
        val a = Point(0.0, 0.0)
        val b = Point(80.0, 0.0)
        val c = Point(80.0, 80.0)
        val d = Point(0.0, 80.0)
        listOf(
            listOf(a, b, c),
            listOf(a, b, b, d),
            listOf(a, c, b, d),
            listOf(a, d, c, b),
            listOf(a, b, Point(Double.NaN, 80.0), d),
        ).forEach { assertNull(measureLiveMarkerGeometry(it)) }
    }
}
