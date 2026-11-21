package com.example.vitiligo.camera

/** Provisional engineering settings until they are measured on the target phones. */
internal object BanlanCaptureSettings {
    val live = LiveCaptureThresholds()
    const val liveReportMaxAgeMs = 900L
    const val alignmentToleranceRatio = 0.025f
    const val lockTimeoutMs = 3_500L
    const val postLockQualityTimeoutMs = 1_500L
    const val stillResultTimeoutMs = 750L

    val stillExposureRange = 0.18..0.88
    const val stillMinimumEdgeEnergy = 2.5

    // 工程保护值。真实样本验证前不作为精度或临床阈值。
    val segmentationTolerances = listOf(22, 26, 30)
    const val contourMarginPx = 1f
    const val maxSegmentationVariation = 0.10
    const val minimumComparisonGapMs = 86_400_000L
    const val maxBoxAreaDifference = 0.25

    fun passesStillQuality(report: ImageQualityReport): Boolean = banlanPhotoQualityIssue(report) == null
}

internal enum class BanlanAppearanceReason(val guidance: String) {
    BLURRED("照片有点糊，小贴不容易认清。对准小贴对焦，拿稳手机再拍。"),
    DARK("照片光线太暗。换到光线均匀的地方再拍。"),
    BRIGHT("照片过亮或有反光。避开直射光，让小贴的图案清楚可见。"),
    STICKER("这张没认出小贴。把小贴放在小斑点旁边，让整张小贴入镜。"),
    ALIGNMENT("这次没有对齐。把小斑点对准参考位置，确认后再拍。"),
    LIVE_CHECKS("这次拍照时还有检查项没通过。放上小贴，等检查项都亮绿灯再拍。"),
    RANGE("这次没有量出可靠的大小。重拍后把小斑点完整框住，留一点边缘。"),
    CHOSEN("这次选了只记录外观。想量大小时，可以放上小贴再拍。"),
    ALBUM("相册照片只保存外观。想量大小时，请用相机和小贴一起拍。"),
    UNAVAILABLE("这次没能确认测量条件。放上小贴，等检查项都亮绿灯再拍。"),
}

internal fun banlanPhotoQualityIssue(quality: ImageQualityReport): BanlanAppearanceReason? = when {
    !quality.meanExposure.isFinite() || !quality.edgeEnergy.isFinite() -> BanlanAppearanceReason.UNAVAILABLE
    quality.meanExposure < BanlanCaptureSettings.stillExposureRange.start -> BanlanAppearanceReason.DARK
    quality.meanExposure > BanlanCaptureSettings.stillExposureRange.endInclusive -> BanlanAppearanceReason.BRIGHT
    quality.edgeEnergy < BanlanCaptureSettings.stillMinimumEdgeEnergy -> BanlanAppearanceReason.BLURRED
    else -> null
}

internal const val BANLAN_LOCK_UNAVAILABLE = "这台手机的相机不支持标准拍摄所需的对焦、曝光或白平衡锁定。可以只记录外观。"
internal const val BANLAN_LOCK_RETRY = "相机未能锁定对焦、曝光或白平衡。请换到光线均匀的地方，拿稳手机再试。"
internal const val BANLAN_FRAMING_RETRY = "刚才的取景检查有变化。请重新对准，拿稳手机后再拍。"
internal const val BANLAN_CAPTURE_RETRY = "这张没拍下来，可以再试一次"
internal const val BANLAN_SESSION_RETRY = "拍摄会话刚刚变化。请等取景恢复后再试。"

internal val LiveCaptureQuality.banlanShutterLabel: String
    get() = when (stage) {
        LiveCaptureStage.ManualReady -> "拍下来"
        LiveCaptureStage.Busy -> "正在拍照…"
        LiveCaptureStage.CameraNotReady -> "等待相机"
        LiveCaptureStage.Recognition -> "等待识别小贴"
        LiveCaptureStage.Quality -> "暂不能标准拍摄"
        LiveCaptureStage.Alignment -> if (canAlign) "我已对准" else "等待对齐"
        LiveCaptureStage.Stabilizing -> "等画面稳定"
    }

internal fun banlanCaptureQuality(
    report: LiveFrameReport?,
    cameraReady: Boolean,
    busy: Boolean,
    openCvReady: Boolean,
    lockSupported: Boolean,
    aligned: Boolean,
    referenceLoading: Boolean,
    hasReference: Boolean,
    lastCaptureFeedback: String? = null,
    hasReferenceOutline: Boolean = hasReference,
): LiveCaptureQuality {
    val live = BanlanCaptureSettings.live
    val frame = report.takeIf { cameraReady && openCvReady }
    fun good(copy: String) = LiveStatus(copy, LiveStatusTone.Good)
    fun fail(copy: String) = LiveStatus(copy, LiveStatusTone.Fail)
    fun adjust(copy: String) = LiveStatus(copy, LiveStatusTone.Adjust)
    fun waiting(copy: String) = LiveStatus(copy, LiveStatusTone.Unavailable)
    fun Double?.valid() = this?.takeIf(Double::isFinite)

    val sticker = when {
        !openCvReady -> waiting("暂时认不了小贴，可以只记录外观")
        frame == null -> waiting("等待画面")
        frame.markerStatus == LiveMarkerStatus.ABSENT -> fail("未找到小贴")
        frame.markerStatus == LiveMarkerStatus.UNDECODED -> adjust("正在认小贴")
        frame.markerStatus == LiveMarkerStatus.MULTIPLE -> fail("画面中有多张小贴")
        frame.markerStatus != LiveMarkerStatus.VALID -> fail("小贴无法识别")
        (frame.markerPixelsPerMm.valid() ?: 0.0) <= 0 || frame.referenceBlocksVisible != true ->
            fail("色块不全或反光")
        else -> good("比例已确定")
    }
    val distance = frame?.targetSizeRatio.valid()?.let {
        when {
            it < live.minimumTargetSizeRatio -> fail("距离过远")
            it > live.maximumTargetSizeRatio -> fail("距离过近")
            else -> good("距离刚刚好")
        }
    } ?: waiting("等小贴进画面")
    val angle = frame?.perspectiveRatio.valid()?.let {
        if (it < live.minimumPerspectiveRatio) fail("手机倾斜过大") else good("角度刚刚好")
    } ?: waiting("等小贴进画面")
    val exposure = frame?.meanExposure.valid()
    val clipped = frame?.clippedPixelRatio.valid()
    val light = when {
        exposure == null || clipped == null -> waiting("正在看光线")
        exposure < live.minimumExposure -> fail("光线过暗")
        exposure > live.maximumExposure || clipped > live.maximumClippedPixelRatio -> fail("过亮或反光")
        else -> good("光线刚刚好")
    }
    val sharp = (frame?.sharpness.valid() ?: 0.0) >= live.minimumSharpness
    val stable = when {
        frame == null -> waiting("等待画面")
        !sharp -> fail("画面不清晰")
        frame.canCapture && frame.stableFrames >= live.minimumStableFrames -> good("画面已稳定")
        else -> adjust("请先拿稳手机")
    }
    val alignment = when {
        referenceLoading -> waiting("正在找上一张照片")
        aligned -> good("已对准")
        hasReferenceOutline -> adjust("对准上次的虚线")
        hasReference -> adjust("对准上次的虚线参考框")
        else -> adjust("对准小斑点，然后点我")
    }
    val checks = listOf(
        LiveQualityCheck("小贴", sticker), LiveQualityCheck("距离", distance),
        LiveQualityCheck("角度", angle), LiveQualityCheck("光线", light),
        LiveQualityCheck("稳定", stable), LiveQualityCheck("对齐", alignment),
    )
    val firstAdjustment = listOf(distance, angle, light).firstOrNull { it.tone != LiveStatusTone.Good }
    val (stage, status) = when {
        !cameraReady -> LiveCaptureStage.CameraNotReady to waiting(lastCaptureFeedback ?: "正在启动相机…")
        busy -> LiveCaptureStage.Busy to waiting("稳住手机，正在拍照…")
        !lockSupported -> LiveCaptureStage.Quality to adjust(BANLAN_LOCK_UNAVAILABLE)
        sticker.tone != LiveStatusTone.Good -> LiveCaptureStage.Recognition to sticker.copy(label = when {
            !openCvReady -> "暂时认不了小贴，可选择只记录外观。"
            frame == null -> "正在检查画面，请稍等。"
            frame.markerStatus == LiveMarkerStatus.UNDECODED -> "正在识别小贴，请拿稳手机。"
            else -> "${sticker.label}。把完整的小贴放进画面，或选择只记录外观。"
        })
        firstAdjustment != null -> LiveCaptureStage.Quality to firstAdjustment
        frame?.passesMarkerQualityChecks != true -> LiveCaptureStage.Quality to if (!sharp) stable else {
            val cause = frame?.guidance?.takeIf(String::isNotBlank)?.replace("标定贴", "小贴")?.replace("病灶", "小斑点")
            adjust(cause ?: "把整张小贴放进画面，避开反光")
        }
        alignment.tone != LiveStatusTone.Good -> LiveCaptureStage.Alignment to alignment
        stable.tone != LiveStatusTone.Good -> LiveCaptureStage.Stabilizing to stable
        else -> LiveCaptureStage.ManualReady to (lastCaptureFeedback?.let(::adjust) ?: good("对准啦，可以拍下来"))
    }
    return LiveCaptureQuality(stage, status.label, status.tone, checks)
}
