package com.example.vitiligo.domain.model

import com.google.gson.JsonParser

/** 确认有门诊标准采集来源且有可用测量，未知旧记录只用于查看原图。 */
fun CaptureRecord.isStandardClinicCapture(): Boolean {
    if (source !in setOf("CAMERA", "CAMERA_LIVE") || calibration?.markerId != CLINIC_STICKER_ID || !hasFollowUpMeasurement()) return false
    return runCatching {
        val details = JsonParser.parseString(metadataJson).asJsonObject
        details["clinicCaptureKind"].asString == "STANDARD" &&
            (source == "CAMERA" || details["banlanOriginalSource"]?.asString == "CAMERA_LIVE" &&
                details.getAsJsonObject("liveQc")?.get("allChecksPassed")?.asBoolean == true)
    }.getOrDefault(false)
}
