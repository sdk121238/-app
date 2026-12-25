package com.example.vitiligo.presentation.banlan

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import kotlin.math.cos
import kotlin.math.sin

/** 绘制光圈与渐变刻度，作为品牌插图，不代表测量值。 */
@Composable
internal fun LensArtwork(connected: Boolean = false, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val radius = size.minDimension * .44f
        val gold = Color(0xFFE8CCA3)
        val mint = Color(0xFFB7E5D4)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF99646D), Color(0xFF35212B))), radius)
        drawCircle(gold.copy(.45f), radius, style = Stroke(1.dp.toPx()))
        repeat(48) { i ->
            val angle = Math.PI * i / 24
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(if (i % 6 == 0) gold else gold.copy(.48f),
                center + dir * (radius * if (i % 6 == 0) .75f else .82f),
                center + dir * (radius * .89f), 1.dp.toPx(), StrokeCap.Round)
        }
        drawCircle(Brush.sweepGradient(listOf(gold, BanlanOrange, mint, gold)), radius * .63f,
            style = Stroke(radius * .06f))
        drawCircle(Color(0xFF241924), radius * .55f)
        drawCircle(if (connected) mint else gold, radius * .22f)
        drawCircle(Color.White.copy(.82f), radius * .08f, center - Offset(radius * .2f, radius * .23f))
    }
}

/** 三步流程只在相关页面出现。短屏上保留当前步骤的文字。 */
@Composable
internal fun CaptureSteps(step: Int, labels: List<String>) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        stateDescription = "第 ${step + 1} 步，共 ${labels.size} 步"
    }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, label ->
            val tint = if (i <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(tint, CircleShape))
                Text(if (i < step) "✓ $label" else "0${i + 1}  $label", style = MaterialTheme.typography.labelMedium,
                    color = if (i == step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 只显示一行标题，用户需要时再展开操作依据或说明。 */
@Composable
internal fun QuickHelp(title: String, detail: String) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(role = Role.Button) { expanded = !expanded }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(22.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center) {
                Text("?", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(if (expanded) "收起" else "展开", color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium)
        }
        if (expanded) Text(detail, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 首次打开首页时只提供一个建档入口，说明两种相机的用途。 */
@Composable
internal fun FirstJournalCard(onCreate: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
        .background(Brush.linearGradient(listOf(BanlanPlum, Color(0xFF623B48)))).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LensArtwork(modifier = Modifier.size(106.dp).align(Alignment.CenterHorizontally))
        Text("从一处皮肤开始", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text("给想观察的部位起个名字。以后拍同一处，就能在足迹里一起回看。",
            style = MaterialTheme.typography.bodyMedium, color = Color(0xFFF3E6E1))
        Button(onClick = onCreate, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEBD3AE), contentColor = BanlanPlum)) {
            AppGlyph(Glyph.PLUS, Modifier.size(18.dp), BanlanPlum)
            Spacer(Modifier.width(6.dp))
            Text("新建第一个小斑点")
        }
    }
}

/** 拍摄帮助按需要选择相机，新用户不必先读设备说明。 */
@Composable
internal fun CameraChoices() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("用哪种相机？", style = MaterialTheme.typography.titleMedium)
        listOf(
            Triple(Glyph.CAMERA, "手机相机", "拍外观。想量大小时，将小贴放在旁边。"),
            Triple(Glyph.USB, "光谱相机", "接上光谱设备，在拍拍顶部切换。取景时留出一块邻近皮肤作参照。"),
            Triple(Glyph.TARGET, "联合拍摄", "先用手机拍照并保存，再点「为这次拍摄补充光谱」。")
        ).forEach { (icon, title, body) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center) { AppGlyph(icon, Modifier.size(20.dp)) }
                Column {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
