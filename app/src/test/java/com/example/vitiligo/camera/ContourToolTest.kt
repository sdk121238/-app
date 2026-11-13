package com.example.vitiligo.camera

import com.example.vitiligo.algorithms.ContourGeometry
import com.example.vitiligo.domain.model.ImagePoint
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContourToolTest {
    @Test
    fun manualOutlineStaysOpenUntilConfirmedAndAcceptsFourVertices() {
        val points = listOf(ImagePoint(2f, 2f), ImagePoint(10f, 2f), ImagePoint(10f, 10f), ImagePoint(2f, 10f))
        val triangle = EditorDraftSnapshot(points = points.take(3), step = 1, mode = ContourTool.DRAW.mode)
        val rectangle = triangle.copy(points = points)

        assertFalse(ContourTool.DRAW.closesOutline(triangle))
        assertFalse(ContourTool.DRAW.closesOutline(rectangle))
        assertTrue(ContourGeometry.isValid(rectangle.points))
        assertTrue(ContourTool.DRAW.closesOutline(rectangle.copy(step = 2, confirmed = true)))
        assertTrue(ContourTool.INSERT.closesOutline(rectangle))
    }
}
