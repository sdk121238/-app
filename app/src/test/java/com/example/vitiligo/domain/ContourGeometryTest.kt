/** 点序错误应被拒绝，不能将自交轮廓计算为病灶面积。 */
package com.example.vitiligo.domain
import com.example.vitiligo.algorithms.ContourGeometry
import com.example.vitiligo.domain.model.ImagePoint
import org.junit.Assert.*
import org.junit.Test
class ContourGeometryTest {
    @Test fun acceptsRectangle() { assertTrue(ContourGeometry.isValid(listOf(ImagePoint(0f,0f),ImagePoint(20f,0f),ImagePoint(20f,20f),ImagePoint(0f,20f)))) }
    @Test fun rejectsCrossing() { assertFalse(ContourGeometry.isValid(listOf(ImagePoint(0f,0f),ImagePoint(20f,20f),ImagePoint(20f,0f),ImagePoint(0f,20f)))) }
    @Test fun rejectsRepeatedAndCollinearPoints() { assertFalse(ContourGeometry.isValid(listOf(ImagePoint(0f,0f),ImagePoint(2f,2f),ImagePoint(4f,4f)))) }
}
