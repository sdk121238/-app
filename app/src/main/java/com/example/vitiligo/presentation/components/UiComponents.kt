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

enum class Glyph { HOME, PATIENT, CAMERA, TASKS, TARGET, BACK, PLUS, CHART, CHECK, USB }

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
fun PageHeading(title: String, subtitle: String, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            // 文本语义为无障碍读屏提供明确的返回名称。
            IconContentBack()
        }
        Column(Modifier.weight(1f)) {
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
fun StatusPill(text: String) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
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
