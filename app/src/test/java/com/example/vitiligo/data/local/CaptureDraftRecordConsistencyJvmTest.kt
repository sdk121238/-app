package com.example.vitiligo.data.local

import com.example.vitiligo.domain.model.*
import org.junit.Assert.*
import org.junit.Test

/** 测试服务实际调用的纯转换边界，确保草稿转历史不更换身份、不丢失拍摄元数据。 */
class CaptureDraftRecordConsistencyJvmTest {
    private val draft = CaptureDraftEntity("stable-id", "lesion", "captures/photo.jpg", "phone", 123L, "editor")
    private val calibration = CalibrationInfo("marker", 10.0, 3.0, qualityScore = 0.9)
    private val analysis = AnalysisResult(12.0, LabColor(50.0, 1.0, 2.0), 3.0)
    private val annotation = LesionAnnotation(listOf(ImagePoint(0f, 0f), ImagePoint(10f, 0f), ImagePoint(0f, 10f)), 10, 10, "v1", true)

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
}
