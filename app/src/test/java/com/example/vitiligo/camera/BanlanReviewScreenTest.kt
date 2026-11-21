package com.example.vitiligo.camera

import com.example.vitiligo.data.local.CaptureDraftEntity
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LabColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BanlanReviewScreenTest {
    @Test fun lifeAndFeelingTagsCanBeSavedTogetherAndOldDraftsStillDecode() {
        val selected = setOf(BanlanReviewTag.SUN, BanlanReviewTag.CARE, BanlanReviewTag.PAIN)
        val mode = banlanReviewMode(photoOnly = true, tags = selected)
        assertEquals(selected, banlanReviewTags(mode))
        assertEquals(setOf(BanlanReviewTag.PAIN), banlanReviewTags("banlan-review:measure:pain"))
        assertTrue(banlanReviewTags("banlan-review:photo:unknown").isEmpty())
    }
    private val draft = CaptureDraftEntity("draft", "subject", "photo.jpg", "camera", 123L)
    private val gate = EditorDraftSnapshot(doctorLiveMarkerGatePassed = true).encode()

    @Test fun onlyLiveCameraDraftsWithPersistedGateMayRequestMeasurement() {
        assertFalse(draft.hasBanlanLiveMarkerGate())
        assertFalse(draft.copy(editorState = "broken").hasBanlanLiveMarkerGate())
        assertFalse(draft.copy(editorState = gate, referenceOnly = true).hasBanlanLiveMarkerGate())
        assertFalse(draft.copy(editorState = gate, deviceModel = "相册导入 · 图片").hasBanlanLiveMarkerGate())
        assertFalse(draft.copy(editorState = gate).hasBanlanLiveMarkerGate())
        assertTrue(draft.copy(editorState = gate, banlanOrigin = "CAMERA_LIVE").hasBanlanLiveMarkerGate())
    }

    @Test fun rectangleMovesAndResizesWithinOriginalImage() {
        val box = BanlanRoi(10f, 20f, 40f, 60f)
        assertEquals(BanlanRoi(70f, 0f, 100f, 40f), box.move(100f, -80f, 100, 120))
        assertEquals(BanlanRoi(10f, 20f, 100f, 120f), box.resize(2, 100f, 100f, 100, 120))
        val collapsed = box.resize(0, 100f, 100f, 100, 120)
        assertFalse(collapsed.hasDetailPixels)
        assertNull(BanlanRoi.restore(box.points, 39, 120))
    }

    @Test fun referenceMustBeOnThePhotoOutsideTheRectangleAndTheWholeSticker() {
        val box = BanlanRoi(10f, 20f, 40f, 60f)
        val sticker = BanlanRoi(60f, 30f, 90f, 55f).points
        assertFalse(banlanReferenceIsValid(ImagePoint(100f, 20f), box, sticker, 100, 120))
        assertFalse(banlanReferenceIsValid(ImagePoint(20f, 30f), box, sticker, 100, 120))
        assertFalse(banlanReferenceIsValid(ImagePoint(85f, 40f), box, sticker, 100, 120))
        assertTrue(banlanReferenceIsValid(ImagePoint(50f, 40f), box, sticker, 100, 120))
        assertTrue(box.intersects(BanlanRoi(20f, 0f, 30f, 120f).points))
        assertFalse(box.intersects(sticker))
    }

    @Test fun snapshotRoundTripKeepsCoordinatesReferenceAndOptionalTag() {
        val box = BanlanRoi(10f, 20f, 40f, 60f)
        val reference = ImagePoint(50f, 40f)
        val editor = EditorDraftSnapshot.decode(gate)!!.copy(
            points = box.points, reference = reference, step = 2, confirmed = true,
            mode = banlanReviewMode(photoOnly = false, tag = BanlanReviewTag.PAIN),
        )
        val restored = EditorDraftSnapshot.decode(editor.encode())!!
        assertEquals(box, BanlanRoi.restore(restored.points, 100, 120))
        assertEquals(reference, restored.reference)
        assertEquals(2, restored.step)
        assertTrue(restored.confirmed)
        assertTrue(restored.doctorLiveMarkerGatePassed)
        assertEquals(BanlanReviewTag.PAIN, banlanReviewTag(restored.mode))
        assertNull(banlanReviewTag(banlanReviewMode(photoOnly = true, tag = null)))
    }

    @Test fun invalidOrOutOfBoundsAnalysisCannotProduceNumbers() {
        val result = AnalysisResult(areaMm2 = 12.0, lesionColor = LabColor(40.0, 0.0, 0.0), colorDifference = 0.0)
        assertTrue(result.fitsBanlanRoi(12.0))
        assertFalse(result.copy(areaMm2 = 0.0).fitsBanlanRoi(12.0))
        assertFalse(result.copy(areaMm2 = 12.01).fitsBanlanRoi(12.0))
        assertFalse(result.copy(colorDifference = null).fitsBanlanRoi(12.0))
        assertFalse(result.copy(colorDifference = Double.NaN).fitsBanlanRoi(12.0))
        assertFalse(result.copy(isValid = false).fitsBanlanRoi(12.0))
    }
}
