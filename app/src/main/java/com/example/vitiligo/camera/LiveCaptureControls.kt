package com.example.vitiligo.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveCaptureHeader(
    identity: CaptureIdentity,
    enabled: Boolean,
    onBack: () -> Unit,
    onFraming: (() -> Unit)?,
    onGallery: (() -> Unit)?,
    onHelp: () -> Unit,
) {
    val shortDetails = listOfNotNull(
        identity.hospitalChartNumber?.takeIf(String::isNotBlank)?.let { "医院病历号 $it" },
        identity.phoneLast4?.takeIf(String::isNotBlank)?.let { "电话尾号 $it" },
    )
    val systemNumber = "系统编号 ${identity.systemNumber}"
    var showInfo by rememberSaveable(identity.systemNumber) { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveCaptureBackButton(enabled, onBack)
                Text("拍照采集", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                onFraming?.let { LiveCaptureTextAction("构图", enabled, it) }
                onGallery?.let { LiveCaptureTextAction("相册", enabled, it) }
                LiveCaptureTextAction("帮助", enabled, onHelp)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        identity.patientName,
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(identity.lesionLabel, style = MaterialTheme.typography.bodyMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        shortDetails.ifEmpty { listOf(systemNumber) }.forEach { detail ->
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (shortDetails.isNotEmpty()) {
                    LiveCaptureTextAction("信息", enabled, { showInfo = true })
                }
            }
        }
    }
    if (showInfo && shortDetails.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("患者信息") },
            text = { Text(systemNumber) },
            confirmButton = { LiveCaptureTextAction("关闭", true, { showInfo = false }) },
        )
    }
}

@Composable
private fun LiveCaptureTextAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label)
    }
}

@Composable
private fun LiveCaptureBackButton(enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = "返回" },
    ) {
        val tint = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val scale = size.width / 24f
            val stroke = 1.8f * scale
            fun line(fromX: Float, fromY: Float, toX: Float, toY: Float) = drawLine(
                tint, Offset(fromX * scale, fromY * scale), Offset(toX * scale, toY * scale),
                stroke, StrokeCap.Round,
            )
            line(5f, 12f, 20f, 12f)
            line(5f, 12f, 11f, 6f)
            line(5f, 12f, 11f, 18f)
        }
    }
}

@Composable
internal fun LiveCaptureStatusRow(
    decision: LiveCaptureQuality,
    enabled: Boolean,
    onDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier, color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                decision.guidance,
                Modifier.weight(1f),
                color = liveStatusColor(decision.tone),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LiveCaptureTextAction("质控详情", enabled, onDetails)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveCaptureQualitySheet(
    quality: LiveCaptureQuality,
    onDismissRequest: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("质控详情", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            quality.checks.forEach { check ->
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(check.name, style = MaterialTheme.typography.titleSmall)
                        Text(check.status.label, style = MaterialTheme.typography.bodySmall)
                        check.measurement?.let {
                            Text(
                                it,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Text(
                        check.status.tone.displayLabel,
                        color = liveStatusColor(check.status.tone),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(
                "实时提示用于调整取景，测量条件以原图复核为准。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LiveCaptureTextAction("返回取景", true, onDismissRequest)
            }
        }
    }
}

private val LiveStatusTone.displayLabel: String
    get() = when (this) {
        LiveStatusTone.Good -> "✓ 通过"
        LiveStatusTone.Adjust, LiveStatusTone.Unavailable -> "○ 待确认"
        LiveStatusTone.Fail -> "× 未通过"
    }

@Composable
private fun liveStatusColor(tone: LiveStatusTone): Color {
    val darkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.35f
    return when (tone) {
        LiveStatusTone.Good -> if (darkSurface) Color(0xFF8EDBA3) else Color(0xFF1C6434)
        LiveStatusTone.Adjust, LiveStatusTone.Unavailable ->
            if (darkSurface) Color(0xFFFFCB73) else Color(0xFF785000)
        LiveStatusTone.Fail -> if (darkSurface) Color(0xFFFFB4AB) else Color(0xFF9B261F)
    }
}
