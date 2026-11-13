package com.example.vitiligo.data.local

import com.example.vitiligo.camera.ReferenceCaptureReason
import com.example.vitiligo.data.sync.P0Mapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceCaptureReasonTest {
    private val draft = CaptureDraftEntity("capture", "lesion", "captures/photo.jpg", "phone", 123L)

    @Test fun selectedReasonsSurviveArchiveAndSyncRoundTrip() {
        val cases = listOf(
            ReferenceCaptureReason.NO_STICKER to "参考拍摄原因：未带标定贴",
            ReferenceCaptureReason.CANNOT_ALIGN to "参考拍摄原因：无法对齐",
            ReferenceCaptureReason.OTHER to "参考拍摄原因：其他",
        )
        for ((reason, canonicalNote) in cases) {
            assertEquals(canonicalNote, reason.qualityNote)
            assertEquals(reason, ReferenceCaptureReason.fromQualityNote(canonicalNote))
            val qualityNote = "${reason.qualityNote}；照片质控未通过：反光严重"
            val archived = draft.copy(referenceOnly = true, qualityNote = qualityNote).photoOnlyRecord().toDomain()
            val payload = P0Mapping.captureCreate(archived, "remote-photo")

            assertEquals(qualityNote, payload["qualityNote"].asString)
            assertTrue(payload["referenceOnly"].asBoolean)
            assertEquals("CAMERA", payload["source"].asString)
            assertEquals(setOf("clinicCaptureKind", "liveQc"), payload.getAsJsonObject("metadata").keySet())
            assertFalse(archived.analysis!!.isValid)

            val downloaded = P0Mapping.capture(payload.apply { addProperty("revision", 1L) }, draft.imagePath)
            assertEquals(qualityNote, downloaded.qualityNote)
            assertEquals(reason, ReferenceCaptureReason.fromQualityNote(downloaded.qualityNote))
        }
    }

    @Test fun galleryAndLegacyReferenceNotesKeepTheirExistingText() {
        val galleryNote = "相册导入，记录时间为导入时间"
        val gallery = draft.copy(deviceModel = "相册导入 · phone", qualityNote = galleryNote).photoOnlyRecord().toDomain()
        assertEquals("GALLERY", gallery.source)
        assertEquals("ANALYSIS_COPY", gallery.assetKind)
        assertEquals(galleryNote, gallery.qualityNote)
        assertNull(ReferenceCaptureReason.fromQualityNote(gallery.qualityNote))

        val legacyNote = "用户选择仅拍参考照片，本次按参考记录保存"
        val legacy = draft.copy(referenceOnly = true, qualityNote = legacyNote).photoOnlyRecord().toDomain()
        assertEquals(legacyNote, legacy.qualityNote)
        assertNull(ReferenceCaptureReason.fromQualityNote(legacy.qualityNote))
    }

    @Test fun unknownOrIncompleteReasonNotesDoNotBecomeOther() {
        assertNull(ReferenceCaptureReason.fromQualityNote(null))
        assertNull(ReferenceCaptureReason.fromQualityNote("参考拍摄原因：画面模糊"))
        assertNull(ReferenceCaptureReason.fromQualityNote("参考拍摄原因："))
        assertNull(ReferenceCaptureReason.fromQualityNote("照片质控未通过：其他"))
    }
}
