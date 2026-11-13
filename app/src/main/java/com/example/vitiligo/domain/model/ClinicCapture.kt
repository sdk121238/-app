package com.example.vitiligo.domain.model

import com.google.gson.JsonParser

/** 确认有门诊标准采集来源且有可用测量，未知旧记录只用于查看原图。 */
fun CaptureRecord.isStandardClinicCapture(): Boolean {
    if (source != "CAMERA" || calibration?.markerId != CLINIC_STICKER_ID || !hasFollowUpMeasurement()) return false
    return runCatching {
        JsonParser.parseString(metadataJson).asJsonObject["clinicCaptureKind"].asString == "STANDARD"
    }.getOrDefault(false)
}
