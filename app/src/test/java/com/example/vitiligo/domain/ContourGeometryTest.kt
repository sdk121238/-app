/** 点序错误应被拒绝，不能将自交轮廓计算为病灶面积。 */
package com.example.vitiligo.domain
import com.example.vitiligo.algorithms.ContourGeometry
import com.example.vitiligo.domain.model.ImagePoint
import org.junit.Assert.*
import org.junit.Test
class ContourGeometryTest {
    /** 验证普通矩形可作为合法轮廓。 */
    @Test fun acceptsRectangle() { assertTrue(ContourGeometry.isValid(listOf(ImagePoint(0f,0f),ImagePoint(20f,0f),ImagePoint(20f,20f),ImagePoint(0f,20f)))) }
    /** 验证自交轮廓被拒绝，避免产生错误面积。 */
    @Test fun rejectsCrossing() { assertFalse(ContourGeometry.isValid(listOf(ImagePoint(0f,0f),ImagePoint(20f,20f),ImagePoint(20f,0f),ImagePoint(0f,20f)))) }
    /** 验证退化的共线点集不能构成有效轮廓。 */
    @Test fun rejectsRepeatedAndCollinearPoints() { assertFalse(ContourGeometry.isValid(listOf(ImagePoint(0f,0f),ImagePoint(2f,2f),ImagePoint(4f,4f)))) }
}
