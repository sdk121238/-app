package com.example.vitiligo.data.local

import com.example.vitiligo.domain.model.*

/** 完成时沿用草稿身份和拍摄时间，不把复核时间误写成拍摄时间。 */
internal fun CaptureDraftEntity.completedRecord(
    calibration: CalibrationInfo,
    analysis: AnalysisResult,
    annotation: LesionAnnotation,
): CaptureEntity {
    require(!referenceOnly) { "此照片仅供参考，不能完成定量分析" }
    require(analysis.isValid && analysis.failureReason == null) { "分析结果无效，不能完成采集" }
    require(analysis.areaMm2?.let { it.isFinite() && it > 0.0 } == true) { "分析面积无效" }
    require(analysis.colorDifference?.let { it.isFinite() && it >= 0.0 } != false) { "色差无效" }
    require(analysis.lesionColor?.let { it.l.isFinite() && it.a.isFinite() && it.b.isFinite() } != false) { "颜色结果无效" }
    val entity = record(calibration, analysis, annotation)
    // 映射层遇到损坏标注会返回 null；完成操作必须保留调用者提交的完整标注。
    require(entity.annotation != null) { "病灶标注无效" }
    return entity
}

/** 仅照片记录明确标记分析无效，并把质量限制理由随历史持久保存。 */
internal fun CaptureDraftEntity.photoOnlyRecord(): CaptureEntity {
    val reason = buildList {
        add("仅照片记录，未完成定量分析")
        if (referenceOnly) add("仅供参考")
        qualityNote?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString("；")
    return record(null, AnalysisResult(isValid = false, failureReason = reason), null)
}

/** 沿用草稿的原图与采集身份生成待同步历史行，并补充来源元数据。 */
private fun CaptureDraftEntity.record(
    calibration: CalibrationInfo?, analysis: AnalysisResult, annotation: LesionAnnotation?,
) = CaptureRecord(
    id = captureId, lesionId = lesionId, imagePath = imagePath, capturedAt = capturedAt,
    calibration = calibration, analysis = analysis, deviceModel = deviceModel,
    syncStatus = SyncStatus.PENDING, annotation = annotation,
    source = if (deviceModel.startsWith("相册导入")) "GALLERY" else "CAMERA",
    assetKind = if (deviceModel.startsWith("相册导入")) "ANALYSIS_COPY" else "CAPTURE_IMAGE",
    referenceOnly = referenceOnly, qualityNote = qualityNote,
    metadataJson = if (deviceModel.startsWith("相册导入"))
        "{\"importedAt\":$capturedAt,\"liveQc\":{\"liveGateExecuted\":false}}" else "{}",
).toEntity()
