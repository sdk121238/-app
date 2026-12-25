package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.CaptureRecord
import com.google.gson.JsonObject
import com.example.vitiligo.domain.model.isStandardClinicCapture
import com.google.gson.JsonParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 图库只按已保存的测量依据分组，不能把旧版无标记的算法结果当成标准测量。 */
internal enum class BanlanPhotoFilter(val label: String) {
    ALL("全部"), MEASURED("已测量"), APPEARANCE("只记样子"), SPECTRAL("光谱"), JOINT("联合");

    fun accepts(record: CaptureRecord): Boolean = when (this) {
        ALL -> true
        MEASURED -> record.isBanlanMeasured()
        APPEARANCE -> !record.hasSpectrum && !record.isBanlanMeasured()
        SPECTRAL -> record.hasSpectrum
        JOINT -> record.hasSpectrum && !record.spectralOnly
    }
}

internal data class BanlanFootprintDay(val date: LocalDate, val records: List<CaptureRecord>)

/** 日期使用手机所在时区；输入无需预先排序，照片 ID 在同一时间下稳定排序。 */
internal fun banlanFootprintDays(
    records: List<CaptureRecord>, filter: BanlanPhotoFilter, zone: ZoneId,
): List<BanlanFootprintDay> = records.asSequence().filter(filter::accepts)
    .sortedWith(compareByDescending<CaptureRecord> { it.capturedAt }.thenBy { it.id })
    .groupBy { Instant.ofEpochMilli(it.capturedAt).atZone(zone).toLocalDate() }
    .map { (day, rows) -> BanlanFootprintDay(day, rows) }

/** 测量标记与原有采集质量门控都满足时才显示为可测量照片。 */
internal fun CaptureRecord.isBanlanTestRecord(): Boolean =
    source == "DEBUG_INJECTED" || deviceModel == "合成测试"

internal fun CaptureRecord.isBanlanMeasured(): Boolean = !isBanlanTestRecord() &&
    source == "CAMERA_LIVE" && isStandardClinicCapture() && runCatching {
        JsonParser.parseString(metadataJson).asJsonObject.get("banlanCaptureType")?.asString == "MEASURED" &&
            analysis?.algorithmVersion?.startsWith("banlan-segment-v1/") == true
    }.getOrDefault(false)

internal fun CaptureRecord.banlanDetails(): JsonObject? =
    runCatching { JsonParser.parseString(metadataJson).asJsonObject }.getOrNull()

internal fun CaptureRecord.banlanSourceLabel(): String {
    if (spectralOnly) return "光谱相机 · 单波段灰度预览"
    if (hasSpectrum) return "联合拍摄 · 手机照片与光谱"
    val origin = when (source) {
        "CAMERA_LIVE" -> "相机实拍"
        "ALBUM_IMPORT", "GALLERY" -> "相册导入"
        "DEBUG_INJECTED" -> "测试图片"
        else -> "旧记录 · 来源未核实"
    }
    return if (banlanDetails()?.get("banlanWorkflow")?.asString == "RESUMED_DRAFT") {
        "$origin · 从草稿恢复"
    } else origin
}

internal const val BANLAN_COLOR_REFERENCE = "ΔE*ab（无量纲），与同一张照片中所选正常皮肤参考点比较。"

internal fun banlanArea(areaMm2: Double?, signed: Boolean = false): String =
    com.example.vitiligo.domain.model.formatClinicArea(areaMm2, signed)

/** 对照照片始终可用，数值比较沿用既有标定/算法版本规则并说明限制。 */
internal fun banlanComparisonGuidance(left: CaptureRecord, right: CaptureRecord): String = when {
    left.lesionId != right.lesionId -> "请选择同一个小斑点的照片。"
    left.id == right.id -> "请选择两张不同的照片。"
    !left.isBanlanMeasured() || !right.isBanlanMeasured() -> "包含外观记录，可以对照照片，不能比较大小变化。"
    banlanMeasurementChange(left, right) == null -> "拍摄间隔、框选范围或测量版本不满足比较要求，仅对照照片。"
    else -> "两张照片均已测量，可比较平面大小。色差参照各自照片中所选的正常皮肤。"
}

/** 页面照片按方向处理后的比例显示；极窄长图限制画框，完整内容仍以 Fit 保留。 */
internal fun banlanPhotoAspect(width: Int, height: Int): Float =
    if (width <= 0 || height <= 0) 1f else (width.toFloat() / height).coerceIn(0.6f, 1.8f)
