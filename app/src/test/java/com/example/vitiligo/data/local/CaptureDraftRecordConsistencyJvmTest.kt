package com.example.vitiligo.data.local

import com.example.vitiligo.domain.model.*
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

/** 测试服务实际调用的纯转换边界，确保草稿转历史不更换身份、不丢失拍摄元数据。 */
class CaptureDraftRecordConsistencyJvmTest {
    private val draft = CaptureDraftEntity("stable-id", "lesion", "captures/photo.jpg", "phone", 123L, "editor")
    private val calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 3.0, qualityScore = 0.9,
        swatchRgb = listOf(RgbColor(10, 10, 10), RgbColor(128, 128, 128), RgbColor(245, 245, 245)),
        colorCorrection = ColorCorrection(1.0, 0.0, 1.0, 0.0, 1.0, 0.0))
    private val analysis = AnalysisResult(12.0, LabColor(50.0, 1.0, 2.0), 3.0)
    private val annotation = LesionAnnotation(listOf(ImagePoint(0f, 0f), ImagePoint(10f, 0f), ImagePoint(0f, 10f)), 10, 10, "v1", true)

    @Test fun newMeasurementWithoutVerifiedStickerIsRejectedAtArchiveBoundary() {
        assertThrows(IllegalArgumentException::class.java) {
            draft.completedRecord(calibration.copy(markerId = "manual-marker"), analysis, annotation)
        }
    }

    /** 验证草稿完成后保留身份、照片、时间及分析快照。 */
    @Test fun completedRecordKeepsIdentityPhotoTimeAndAnalysisSnapshot() {
        val result = draft.completedRecord(calibration, analysis, annotation).toDomain()
        assertEquals(draft.captureId, result.id)
        assertEquals(draft.lesionId, result.lesionId)
        assertEquals(draft.imagePath, result.imagePath)
        assertEquals(draft.deviceModel, result.deviceModel)
        assertEquals(draft.capturedAt, result.capturedAt)
        assertEquals(calibration, result.calibration)
        assertEquals(analysis, result.analysis)
        assertEquals(annotation, result.annotation)
        assertEquals(SyncStatus.PENDING, result.syncStatus)
    }

    /** 验证仅照片记录不携带定量结果，并保留参考用途说明。 */
    @Test fun photoOnlyRecordHasNoQuantitativeValuesAndPersistsReferenceReason() {
        val result = draft.copy(referenceOnly = true, qualityNote = "反光严重").photoOnlyRecord().toDomain()
        assertEquals(draft.captureId, result.id)
        assertEquals(draft.capturedAt, result.capturedAt)
        assertEquals(draft.imagePath, result.imagePath)
        assertEquals(SyncStatus.PENDING, result.syncStatus)
        assertNull(result.calibration)
        assertNull(result.annotation)
        assertEquals(true, draft.photoOnlyRecord().toDomain().referenceOnly)
        val savedAnalysis = requireNotNull(result.analysis)
        assertFalse(savedAnalysis.isValid)
        assertNull(savedAnalysis.areaMm2)
        assertNull(savedAnalysis.lesionColor)
        assertNull(savedAnalysis.colorDifference)
        assertEquals("仅照片记录，未完成定量分析；仅供参考；反光严重", savedAnalysis.failureReason)
        assertEquals("仅照片记录，未完成定量分析", draft.photoOnlyRecord().analysisFailureReason)
    }

    /** 验证参考照片及无效或非有限分析值不能作为有效分析完成。 */
    @Test fun completionRejectsReferenceOnlyAndInvalidOrNonFiniteAnalysis() {
        assertThrows(IllegalArgumentException::class.java) {
            draft.copy(referenceOnly = true).completedRecord(calibration, analysis, annotation)
        }
        for (invalid in listOf(
            analysis.copy(isValid = false), analysis.copy(failureReason = "失败"),
            analysis.copy(areaMm2 = null), analysis.copy(areaMm2 = 0.0), analysis.copy(areaMm2 = Double.NaN),
            analysis.copy(colorDifference = Double.POSITIVE_INFINITY),
            analysis.copy(lesionColor = LabColor(1.0, Double.NaN, 2.0)),
        )) assertThrows(IllegalArgumentException::class.java) { draft.completedRecord(calibration, invalid, annotation) }
    }

    /** 验证无法持久化的标注会阻止完成采集。 */
    @Test fun completionRejectsAnnotationThatCannotBePersisted() {
        assertThrows(IllegalArgumentException::class.java) {
            draft.completedRecord(calibration, analysis, annotation.copy(points = listOf(ImagePoint(Float.NaN, 0f))))
        }
    }

    @Test fun onlyMarkerGatedDoctorCaptureWithVerifiedStickerIsStandard() {
        val verified = calibration
        val gated = draft.copy(editorState = "v2||||MTA=|-|0|0|0|bGVzaW9u||-|1")
        fun kind(record: CaptureEntity) =
            JsonParser.parseString(record.metadataJson).asJsonObject["clinicCaptureKind"]?.asString
        assertEquals("STANDARD", kind(gated.completedRecord(verified, analysis, annotation)))
        assertEquals("NON_STANDARD", kind(draft.completedRecord(verified, analysis, annotation)))
        assertThrows(IllegalArgumentException::class.java) { gated.completedRecord(verified.copy(colorCorrection = null), analysis, annotation) }
        assertThrows(IllegalArgumentException::class.java) { gated.completedRecord(verified.copy(swatchRgb = emptyList()), analysis, annotation) }
        assertEquals("NON_STANDARD", kind(gated.copy(deviceModel = "相册导入 · phone").completedRecord(verified, analysis, annotation)))
        assertEquals("NON_STANDARD", kind(gated.copy(referenceOnly = true).photoOnlyRecord()))
        assertEquals("NON_STANDARD", kind(gated.photoOnlyRecord()))
    }

    @Test fun originalCandidateGoesToMetadataWhileFinalContourStaysInAnnotation() {
        val withCandidate = draft.copy(editorState = "v2||||MTA=|-|0|0|0|bGVzaW9u|2,3;7,2;4,5|djE=|0")
        val result = withCandidate.completedRecord(calibration, analysis, annotation).toDomain()
        val candidate = JsonParser.parseString(result.metadataJson).asJsonObject.getAsJsonObject("originalAutoCandidate")
        assertEquals("v1", candidate["segmentationVersion"].asString)
        assertEquals(3, candidate["points"].asJsonArray.size())
        assertEquals(2f, candidate["points"].asJsonArray[0].asJsonObject["x"].asFloat)
        assertEquals(annotation, result.annotation)
    }
}
