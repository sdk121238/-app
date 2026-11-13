package com.example.vitiligo.camera

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.COLOR_REFERENCE_NOTE
import com.example.vitiligo.domain.model.SyncStatus
import com.example.vitiligo.domain.model.formatClinicArea
import com.example.vitiligo.domain.model.isStandardClinicCapture
import com.example.vitiligo.presentation.components.ClinicCaptureKindPill
import com.example.vitiligo.presentation.components.ClinicStatusTone
import com.example.vitiligo.presentation.components.MetricCard
import com.example.vitiligo.presentation.components.PageHeading
import com.example.vitiligo.presentation.components.StatusPill
import java.util.Locale

/** Used by capture callers that do not supply a post-save route. */
@Composable
internal fun SavedCaptureScreen(
    record: CaptureRecord,
    contextLabel: String,
    onBack: () -> Unit,
    onOpenHistory: (() -> Unit)?,
    onContinue: () -> Unit,
) {
    val photo = rememberCapturePhoto(record.imagePath)
    val analysis = record.analysis?.takeIf { it.isValid }
    val preview: @Composable (Modifier) -> Unit = { modifier ->
        val bitmap = photo.bitmap
        if (bitmap != null) {
            val outline = record.annotation?.takeIf { it.imageWidth == bitmap.width && it.imageHeight == bitmap.height }?.points.orEmpty()
            CapturePhotoCanvas(bitmap, modifier, points = outline, closed = outline.size >= 3, confirmed = outline.size >= 3)
        } else {
            Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) {
                    if (photo.finished) Text("原图暂不可用") else CircularProgressIndicator(Modifier.size(28.dp))
                }
            }
        }
    }
    val details: @Composable () -> Unit = {
        val (status, tone) = when (record.syncStatus) {
            SyncStatus.LOCAL_ONLY -> "仅在本机" to ClinicStatusTone.NEUTRAL
            SyncStatus.PENDING -> "待同步" to ClinicStatusTone.WAITING
            SyncStatus.UPLOADING -> "正在同步" to ClinicStatusTone.BRAND
            SyncStatus.SYNCED -> "已同步" to ClinicStatusTone.DONE
            SyncStatus.FAILED -> "同步待处理" to ClinicStatusTone.WAITING
        }
        StatusPill(status, tone)
        ClinicCaptureKindPill(record.isStandardClinicCapture(), if (record.referenceOnly == true) "参考照片" else "非标准采集")
        if (analysis != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("病灶面积", formatClinicArea(analysis.areaMm2), Modifier.weight(1f))
                val delta = analysis.colorDifference?.takeIf(Double::isFinite)
                MetricCard("色差 ΔE", delta?.let { String.format(Locale.SIMPLIFIED_CHINESE, "%.2f", it) } ?: "—", Modifier.weight(1f))
            }
            if (analysis.colorDifference?.isFinite() == true) Text(COLOR_REFERENCE_NOTE, style = MaterialTheme.typography.bodySmall)
            record.calibration?.takeIf { it.pixelsPerMm.isFinite() && it.pixelsPerMm > 0.0 }?.let {
                val mmPerPx = String.format(Locale.SIMPLIFIED_CHINESE, "%.4f", 1.0 / it.pixelsPerMm)
                Text("标定比例 $mmPerPx mm/px", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Text("参考照片已保存", style = MaterialTheme.typography.titleMedium)
            Text("仅照片记录，不计入面积、色差或趋势。", style = MaterialTheme.typography.bodySmall)
        }
        if (onOpenHistory != null) Button(onClick = onOpenHistory, modifier = Modifier.fillMaxWidth()) { Text("查看历史记录") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onContinue, modifier = Modifier.weight(1f)) { Text("继续拍摄") }
            TextButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("完成") }
        }
    }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PageHeading("本次记录已保存", contextLabel, onBack, eyebrowMaxLines = 1)
        if (analysis != null) CaptureReviewProgress(3, 3)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth >= 560.dp && maxHeight < 440.dp) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(.8f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) { details() }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    preview(Modifier.weight(1f).fillMaxWidth())
                    details()
                }
            }
        }
    }
}
