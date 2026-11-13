package com.example.vitiligo.camera

import java.util.Locale

internal enum class LiveStatusTone { Good, Adjust, Unavailable, Fail }

internal data class LiveStatus(val label: String, val tone: LiveStatusTone)

internal data class LiveQualityCheck(
    val name: String,
    val status: LiveStatus,
    val measurement: String? = null,
)

internal enum class LiveCaptureStage {
    CameraNotReady,
    Busy,
    Recognition,
    Quality,
    Alignment,
    Stabilizing,
    ManualReady,
}

internal data class LiveCaptureQuality(
    val stage: LiveCaptureStage,
    val guidance: String,
    val tone: LiveStatusTone,
    val checks: List<LiveQualityCheck>,
) {
    val canAlign: Boolean get() = stage == LiveCaptureStage.Alignment && tone == LiveStatusTone.Adjust
    val canShoot: Boolean get() = stage == LiveCaptureStage.ManualReady
    val canCapture: Boolean get() = canShoot
    val canCaptureReference: Boolean
        get() = stage != LiveCaptureStage.CameraNotReady && stage != LiveCaptureStage.Busy
    val buttonLabel: String
        get() = when {
            canAlign -> "我已对齐"
            stage == LiveCaptureStage.Busy -> "正在保存…"
            else -> "拍照并复核"
        }
}

private val liveThresholds = LiveCaptureThresholds()
private val notMeasured = LiveStatus("等待检测", LiveStatusTone.Unavailable)

internal fun liveCaptureDecision(
    report: LiveFrameReport?,
    cameraReady: Boolean,
    busy: Boolean,
    openCvReady: Boolean,
    cameraError: String?,
    needsAlignment: Boolean,
    manuallyAligned: Boolean,
    referenceLoading: Boolean,
): LiveCaptureQuality {
    val decision = liveCaptureQuality(
        report = report.takeIf { openCvReady },
        hasHistory = needsAlignment || referenceLoading,
        alignment = captureAlignmentStatus(manuallyAligned, referenceLoading),
        cameraReady = cameraReady,
        busy = busy,
    )
    return when {
        decision.stage == LiveCaptureStage.CameraNotReady && cameraError != null ->
            decision.copy(guidance = cameraError, tone = LiveStatusTone.Fail)
        decision.stage == LiveCaptureStage.Recognition && !openCvReady ->
            decision.copy(guidance = "实时检测暂不可用")
        else -> decision
    }
}

private fun captureAlignmentStatus(confirmed: Boolean, loading: Boolean): LiveStatus = when {
    loading -> LiveStatus("正在加载历史参考…", LiveStatusTone.Unavailable)
    confirmed -> pass("已目视确认")
    else -> pending("请对齐历史轮廓并确认")
}

/**
 * The caller supplies only a fresh report. The analyzer owns the per-frame QC
 * and stability gates. Alignment is a separate confirmation for loaded history.
 */
internal fun liveCaptureQuality(
    report: LiveFrameReport?,
    hasHistory: Boolean,
    alignment: LiveStatus,
    cameraReady: Boolean,
    busy: Boolean,
): LiveCaptureQuality {
    val current = report.takeIf { cameraReady }
    val markerStatus = current.recognitionStatus()
    val recognized = markerStatus.tone == LiveStatusTone.Good
    val qualityPassed = current?.passesMarkerQualityChecks == true
    val distance = current.distanceCheck()
    val angle = current.angleCheck()
    val exposure = current.exposureCheck()
    val clarity = current.clarityCheck()
    val otherQualityFailure = listOfNotNull(distance, angle, exposure, clarity)
        .any { it.status.tone == LiveStatusTone.Fail }
    val stickerStatus = when {
        !recognized || current == null -> markerStatus
        current.referenceBlocksVisible == false -> fail("${markerStatus.label} · 检查参考色块")
        current.referenceBlocksVisible == null -> pending("${markerStatus.label} · 等待检查参考色块")
        !qualityPassed && !otherQualityFailure -> fail("${markerStatus.label} · ${current.guidance}")
        else -> markerStatus
    }
    val stickerMeasurement = listOfNotNull(
        current?.markerPixelsPerMm.finite()?.takeIf { recognized }?.let { "比例 ${metric(it)} 像素/mm" },
        current?.referenceBlockContrast.finite()?.let { "灰阶对比 ${metric(it)}" },
    ).joinToString(" · ").takeIf(String::isNotEmpty)
    val alignmentStatus = if (hasHistory) alignment else pass("无需历史对齐")
    val stable = recognized && qualityPassed && current?.canCapture == true
    val stabilityStatus = when {
        stable -> pass("画面稳定")
        !recognized || !qualityPassed -> pending("等待画面条件合格")
        else -> {
            val required = liveThresholds.minimumStableFrames
            val progress = checkNotNull(current).stableFrames.coerceIn(0, required)
            pending("保持稳定 · $progress/$required")
        }
    }
    val checks = listOfNotNull(
        LiveQualityCheck("标定贴", stickerStatus, stickerMeasurement),
        distance,
        angle,
        exposure,
        LiveQualityCheck("对齐", alignmentStatus),
        LiveQualityCheck("稳定", stabilityStatus),
        clarity,
    )
    val (stage, status) = when {
        !cameraReady -> LiveCaptureStage.CameraNotReady to pending("正在启动相机…")
        busy -> LiveCaptureStage.Busy to pending("正在保存照片…")
        !recognized -> LiveCaptureStage.Recognition to markerStatus
        !qualityPassed -> LiveCaptureStage.Quality to fail(checkNotNull(current).guidance)
        alignmentStatus.tone != LiveStatusTone.Good -> LiveCaptureStage.Alignment to alignmentStatus
        !stable -> LiveCaptureStage.Stabilizing to stabilityStatus
        else -> LiveCaptureStage.ManualReady to pass("比例已确定，可以手动拍照")
    }
    return LiveCaptureQuality(stage, status.label, status.tone, checks)
}

private fun LiveFrameReport?.recognitionStatus(): LiveStatus {
    val report = this ?: return pending("正在检测标定贴…")
    return when (report.markerStatus) {
        LiveMarkerStatus.VALID -> if (report.markerPixelsPerMm.finite()?.let { it > 0 } == true) {
            pass("已识别，比例已确定")
        } else {
            pending("等待标定贴尺度")
        }
        LiveMarkerStatus.ABSENT -> fail("请将标定贴放入画面")
        LiveMarkerStatus.UNDECODED -> pending("检测到方形候选，尚未解码")
        LiveMarkerStatus.WRONG_ID -> fail("请使用 V1 ID 0 标定贴")
        LiveMarkerStatus.MULTIPLE -> fail("画面中请只保留一张标定贴")
        LiveMarkerStatus.INVALID_GEOMETRY -> fail(report.guidance)
        LiveMarkerStatus.ANALYSIS_ERROR -> pending("检测暂不可用，请重新对准标定贴")
    }
}

private fun LiveFrameReport?.distanceCheck(): LiveQualityCheck {
    val ratio = this?.targetSizeRatio.finite() ?: return LiveQualityCheck("距离", notMeasured)
    val status = when {
        ratio < liveThresholds.minimumTargetSizeRatio -> fail("请靠近")
        ratio > liveThresholds.maximumTargetSizeRatio -> fail("请后退")
        else -> pass("标定贴占比合适")
    }
    return LiveQualityCheck("距离", status, "标定贴占比 ${percent(ratio)}")
}

private fun LiveFrameReport?.angleCheck(): LiveQualityCheck {
    val ratio = this?.perspectiveRatio.finite() ?: return LiveQualityCheck("角度", notMeasured)
    val status = if (ratio < liveThresholds.minimumPerspectiveRatio) fail("请让镜头正对皮肤")
    else pass("透视合适")
    return LiveQualityCheck("角度", status, "透视对称度 ${percent(ratio)}")
}

private fun LiveFrameReport?.exposureCheck(): LiveQualityCheck {
    val mean = this?.meanExposure.finite() ?: return LiveQualityCheck("曝光", notMeasured)
    val clipped = this?.clippedPixelRatio.finite()
    val status = when {
        mean < liveThresholds.minimumExposure -> fail("画面偏暗，请增加环境光")
        mean > liveThresholds.maximumExposure ||
            (clipped != null && clipped > liveThresholds.maximumClippedPixelRatio) ->
            fail("请降低亮度或避开反光")
        clipped == null -> pending("等待高光检测")
        else -> pass("曝光合适")
    }
    val measurement = if (clipped == null) "画面曝光 ${percent(mean)}"
    else "画面曝光 ${percent(mean)} · 高光裁切 ${percent(clipped)}"
    return LiveQualityCheck("曝光", status, measurement)
}

private fun LiveFrameReport?.clarityCheck(): LiveQualityCheck? {
    val sharpness = this?.sharpness.finite() ?: return null
    val status = if (sharpness < liveThresholds.minimumSharpness) fail("请等待对焦并保持手机稳定")
    else pass("对焦清晰")
    return LiveQualityCheck("清晰度", status, metric(sharpness))
}

private fun pass(label: String) = LiveStatus(label, LiveStatusTone.Good)
private fun pending(label: String) = LiveStatus(label, LiveStatusTone.Adjust)
private fun fail(label: String) = LiveStatus(label, LiveStatusTone.Fail)
private fun Double?.finite(): Double? = this?.takeIf(Double::isFinite)
private fun percent(ratio: Double): String = String.format(Locale.ROOT, "%.1f%%", ratio * 100)
private fun metric(value: Double): String = String.format(Locale.ROOT, "%.1f", value)
