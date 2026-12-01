/**
 * 随访界面的共享视觉组件。组件只接收显示数据和点击回调，不读取数据库，也不自行导航。
 * 图标以 Canvas 绘制矢量线条，避免引入大图资源或额外的图标依赖；装饰图标不重复朗读文字。
 */
package com.example.vitiligo.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.example.vitiligo.domain.model.SyncStatus

enum class Glyph { HOME, PATIENT, CAMERA, TASKS, TARGET, BACK, PLUS, CHART, CHECK, USB, SYNC, ACCOUNT, DOCUMENT, SETTINGS, BELL }

/** 统一使用 24×24 的逻辑坐标，随 Modifier 大小缩放，在不同密度屏幕上仍保持锐利。 */
@Composable
fun AppGlyph(kind: Glyph, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    Canvas(modifier.size(24.dp)) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        /** 把图标的逻辑坐标换算为当前画布上的像素位置。 */
        fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
        val line = 1.8f * sx
        /** 按统一颜色、线宽和圆形端点绘制图标线段。 */
        fun segment(x: Float, y: Float, xx: Float, yy: Float) = drawLine(tint, p(x, y), p(xx, yy), line, StrokeCap.Round)
        /** 按画布缩放绘制圆角矩形轮廓，用于组合不同图标。 */
        fun box(x: Float, y: Float, w: Float, h: Float) = drawRoundRect(tint, p(x, y), Size(w * sx, h * sy), CornerRadius(2 * sx), style = Stroke(line))
        when (kind) {
            Glyph.BELL -> {
                val bell = Path().apply {
                    moveTo(5 * sx, 17 * sy)
                    cubicTo(7 * sx, 15 * sy, 7 * sx, 13 * sy, 7 * sx, 9 * sy)
                    cubicTo(7 * sx, 2 * sy, 17 * sx, 2 * sy, 17 * sx, 9 * sy)
                    cubicTo(17 * sx, 13 * sy, 17 * sx, 15 * sy, 19 * sx, 17 * sy)
                    close()
                }
                drawPath(bell, tint, style = Stroke(line))
                drawArc(tint, 0f, 180f, false, p(10f, 18.5f), Size(4 * sx, 2.5f * sy), style = Stroke(line))
            }
            Glyph.SETTINGS -> {
                drawCircle(tint, 3f * sx, p(12f, 12f), style = Stroke(line))
                val gear = Path().apply {
                    for (step in 0 until 32) {
                        val angle = (step / 32.0 - .25) * 2.0 * Math.PI
                        val radius = if (step % 4 == 0 || step % 4 == 3) 8f else 10f
                        val point = p(12 + radius * kotlin.math.cos(angle).toFloat(), 12 + radius * kotlin.math.sin(angle).toFloat())
                        if (step == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
                    }
                    close()
                }
                drawPath(gear, tint, style = Stroke(line))
            }
            Glyph.ACCOUNT -> {
                drawCircle(tint, 9.5f * sx, p(12f, 12f), style = Stroke(line))
                drawCircle(tint, 2.8f * sx, p(12f, 9.2f), style = Stroke(line))
                drawArc(tint, 185f, 170f, false, p(6.5f, 13.7f), Size(11 * sx, 7 * sy), style = Stroke(line))
            }
            Glyph.DOCUMENT -> {
                box(5f, 3f, 14f, 18f)
                segment(8f, 8f, 16f, 8f); segment(8f, 12f, 16f, 12f); segment(8f, 16f, 13f, 16f)
            }
            Glyph.SYNC -> {
                drawArc(tint, 195f, 152f, false, p(4f, 4f), Size(16 * sx, 16 * sy), style = Stroke(line))
                drawArc(tint, 15f, 152f, false, p(4f, 4f), Size(16 * sx, 16 * sy), style = Stroke(line))
                segment(20f, 6f, 20f, 11f); segment(20f, 11f, 15f, 11f)
                segment(4f, 18f, 4f, 13f); segment(4f, 13f, 9f, 13f)
            }
            Glyph.HOME -> { segment(3f, 11f, 12f, 3f); segment(12f, 3f, 21f, 11f); box(6f, 10f, 12f, 11f); segment(12f, 16f, 12f, 21f) }
            Glyph.PATIENT -> { drawCircle(tint, 3.6f * sx, p(12f, 7f), style = Stroke(line)); drawArc(tint, 180f, 180f, false, p(4f, 13f), Size(16 * sx, 14 * sy), style = Stroke(line)) }
            Glyph.CAMERA -> { box(2f, 7f, 20f, 14f); segment(7f, 7f, 9f, 3f); segment(9f, 3f, 15f, 3f); segment(15f, 3f, 17f, 7f); drawCircle(tint, 4f * sx, p(12f, 14f), style = Stroke(line)) }
            Glyph.TASKS -> { box(4f, 3f, 16f, 19f); segment(8f, 8f, 16f, 8f); segment(8f, 12f, 16f, 12f); segment(8f, 16f, 13f, 16f) }
            Glyph.TARGET -> { box(3f, 3f, 18f, 18f); box(6f, 6f, 4f, 4f); box(14f, 6f, 4f, 4f); box(6f, 14f, 4f, 4f); segment(15f, 15f, 18f, 18f); segment(15f, 18f, 18f, 15f) }
            Glyph.BACK -> { segment(15f, 5f, 8f, 12f); segment(8f, 12f, 15f, 19f) }
            Glyph.PLUS -> { segment(12f, 4f, 12f, 20f); segment(4f, 12f, 20f, 12f) }
            Glyph.CHART -> { segment(3f, 3f, 3f, 21f); segment(3f, 21f, 22f, 21f); val path = Path().apply { moveTo(6 * sx, 15 * sy); lineTo(11 * sx, 9 * sy); lineTo(15 * sx, 12 * sy); lineTo(21 * sx, 5 * sy) }; drawPath(path, tint, style = Stroke(line, cap = StrokeCap.Round)) }
            Glyph.CHECK -> { drawCircle(tint, 9f * sx, p(12f, 12f), style = Stroke(line)); segment(7f, 12f, 10f, 15f); segment(10f, 15f, 17f, 8f) }
            Glyph.USB -> { segment(12f, 21f, 12f, 3f); segment(12f, 3f, 9f, 6f); segment(12f, 3f, 15f, 6f); segment(12f, 15f, 6f, 11f); segment(6f, 11f, 6f, 7f); segment(12f, 17f, 18f, 13f); segment(18f, 13f, 18f, 9f) }
        }
    }
}

/** 页面标题与返回按钮共用一行，标题区域可自动换行，不压缩返回按钮的触控范围。 */
@Composable
fun PageHeading(title: String, subtitle: String, onBack: (() -> Unit)? = null, eyebrowMaxLines: Int = Int.MAX_VALUE) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            // 文本语义为无障碍读屏提供明确的返回名称。
            IconContentBack()
        }
        Column(Modifier.weight(1f)) {
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = eyebrowMaxLines, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

/** 为返回箭头提供明确的读屏名称，供标题栏按钮复用。 */
@Composable
private fun IconContentBack() {
    Box(Modifier.size(24.dp).semantics { contentDescription = "返回" }) { AppGlyph(Glyph.BACK) }
}

/** 以统一胶囊样式突出简短状态文字。 */
@Composable
fun StatusPill(text: String, tone: ClinicStatusTone = ClinicStatusTone.BRAND) {
    val (background, foreground) = when (tone) {
        ClinicStatusTone.BRAND -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ClinicStatusTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        ClinicStatusTone.VERIFIED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ClinicStatusTone.WAITING -> Color(0xFFFFF1D5) to ClinicPendingTextColor
        ClinicStatusTone.DONE -> Color(0xFFE0F3E5) to Color(0xFF175231)
        ClinicStatusTone.OVERDUE -> Color(0xFFFFEBD7) to Color(0xFF804409)
        ClinicStatusTone.FAILURE -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(color = background, shape = CircleShape) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (tone.symbol.isNotEmpty()) Text(tone.symbol, color = foreground, style = MaterialTheme.typography.labelSmall)
            Text(text, style = MaterialTheme.typography.labelSmall, color = foreground)
        }
    }
}

/** 色彩和标记并用，文字始终保留明确的业务状态。 */
enum class ClinicStatusTone(val symbol: String) {
    BRAND(""), NEUTRAL(""), VERIFIED("✓"), WAITING("○"), DONE("✓"), OVERDUE("!"), FAILURE("×"),
}

internal val ClinicPendingTextColor = Color(0xFF734C12)

/** 只有服务器确认同步成功后，使用已完成的绿色。 */
internal fun clinicSyncTone(status: SyncStatus, localOnly: Boolean = false): ClinicStatusTone =
    when {
        localOnly || status == SyncStatus.LOCAL_ONLY -> ClinicStatusTone.NEUTRAL
        status == SyncStatus.SYNCED -> ClinicStatusTone.DONE
        status == SyncStatus.UPLOADING -> ClinicStatusTone.BRAND
        else -> ClinicStatusTone.WAITING
    }

/** 采集分类是测量属性，绿色留给已完成或已同步的操作状态。 */
@Composable
fun ClinicCaptureKindPill(standard: Boolean, fallback: String = "非标准采集") {
    if (standard) StatusPill("标准采集", ClinicStatusTone.VERIFIED)
    else StatusPill(fallback, ClinicStatusTone.NEUTRAL)
}

/** 用统一提示卡展示说明标题和操作指导。 */
@Composable
fun InfoCard(title: String, description: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** 在列表无数据时展示原因与下一步提示。 */
@Composable
fun EmptyState(title: String, description: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) { AppGlyph(Glyph.TASKS, Modifier.size(30.dp)) }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 以统一卡片展示指标名称和数值，并允许调用方控制布局。 */
@Composable
fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    OutlinedCard(modifier, colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
