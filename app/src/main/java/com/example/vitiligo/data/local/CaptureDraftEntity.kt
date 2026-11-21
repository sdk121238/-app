package com.example.vitiligo.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 尚未进入历史记录的原图与编辑快照，captureId 在完成时保持不变。 */
@Entity(tableName = "capture_drafts")
data class CaptureDraftEntity(
    @PrimaryKey val captureId: String,
    val lesionId: String,
    val imagePath: String,
    val deviceModel: String,
    val capturedAt: Long,
    val editorState: String? = null,
    val referenceOnly: Boolean = false,
    val qualityNote: String? = null,
    val banlanOrigin: String? = null,
    val replacesCaptureId: String? = null,
)
