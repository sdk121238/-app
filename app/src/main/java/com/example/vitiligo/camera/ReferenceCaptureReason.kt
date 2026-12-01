package com.example.vitiligo.camera

/** qualityNote 是草稿和同步共用的固定存储值，独立于选择器文案。 */
internal enum class ReferenceCaptureReason(val label: String, val qualityNote: String, val clinicOption: Boolean = true) {
    NO_STICKER("未带标定贴", "参考拍摄原因：未带标定贴"),
    CANNOT_ALIGN("无法对齐", "参考拍摄原因：无法对齐"),
    OTHER("其他", "参考拍摄原因：其他"),
    APPEARANCE_CHOSEN("只记录外观", "用户选择只记录外观", clinicOption = false);

    companion object {
        fun fromQualityNote(qualityNote: String?): ReferenceCaptureReason? {
            // 复核时可能在拍摄原因之后追加质控说明。
            val captureNote = qualityNote?.substringBefore('；') ?: return null
            return entries.firstOrNull { it.qualityNote == captureNote }
        }
    }
}
