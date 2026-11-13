package com.example.vitiligo.camera

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.vitiligo.domain.model.ImagePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveCaptureAlignmentTest {
    @Test
    fun keepsCenterCropWhenOutlineIsVisible() {
        val image = IntSize(400, 200)
        val outline = listOf(ImagePoint(110f, 10f), ImagePoint(290f, 10f), ImagePoint(200f, 170f))
        val crop = checkNotNull(referenceCrop(image, IntSize(200, 200), outline))

        assertEquals(IntOffset(-100, 0), crop.origin)
        assertEquals(IntSize(400, 200), crop.destination)
        assertEquals(Offset(10f, 10f), crop.map(outline.first(), image))
    }

    @Test
    fun fitsWholeImageWhenCenterCropWouldCutOffOutline() {
        val image = IntSize(400, 200)
        val outline = listOf(ImagePoint(40f, 20f), ImagePoint(220f, 20f), ImagePoint(220f, 120f))
        val crop = checkNotNull(referenceCrop(image, IntSize(200, 200), outline))

        assertEquals(IntOffset(0, 50), crop.origin)
        assertEquals(IntSize(200, 100), crop.destination)
        assertEquals(Offset(20f, 60f), crop.map(outline.first(), image))
    }

    @Test
    fun fitsWholePortraitWhenCenterCropWouldCutOffOutlineVertically() {
        val image = IntSize(200, 400)
        val outline = listOf(ImagePoint(40f, 20f), ImagePoint(120f, 220f), ImagePoint(100f, 120f))
        val crop = checkNotNull(referenceCrop(image, IntSize(200, 200), outline))

        assertEquals(IntOffset(50, 0), crop.origin)
        assertEquals(IntSize(100, 200), crop.destination)
    }

    @Test
    fun keepsCenterCropForPhotoWithoutOutline() {
        val crop = checkNotNull(referenceCrop(IntSize(400, 200), IntSize(200, 200), emptyList()))

        assertEquals(IntOffset(-100, 0), crop.origin)
        assertEquals(IntSize(400, 200), crop.destination)
    }

    @Test
    fun waitsForNonemptyImageAndPreviewSizes() {
        assertNull(referenceCrop(IntSize(400, 200), IntSize.Zero, emptyList()))
        assertNull(referenceCrop(IntSize.Zero, IntSize(200, 200), emptyList()))
    }

    @Test
    fun handBackWithLateralityUsesHandGuidance() {
        assertEquals(bodyFramingGuidance("手背"), bodyFramingGuidance(" 右手背外侧 "))
        assertNotEquals(bodyFramingGuidance("上背"), bodyFramingGuidance("手背"))
        assertNotEquals(bodyFramingGuidance(null), bodyFramingGuidance("手背"))
    }

    @Test
    fun unknownAndBlankSitesUseGenericGuidance() {
        assertEquals(bodyFramingGuidance(null), bodyFramingGuidance("自定义位置"))
        assertEquals(bodyFramingGuidance(null), bodyFramingGuidance(" "))
    }
}
