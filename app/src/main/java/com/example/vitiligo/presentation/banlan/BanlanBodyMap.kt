package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** 原生身体图仅作部位标签选择，保留文字替代入口，不从图示推断皮肤状况。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BanlanBodyMapSheet(current: String, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    var back by rememberSaveable { mutableStateOf(current in setOf("后背", "后脑", "手背")) }
    val sites = if (back) listOf("后脑", "颈部", "后背", "前臂", "手背", "腿部")
        else listOf("面部", "颈部", "躯干", "前臂", "手掌", "腿部")
    var selectedSite by rememberSaveable { mutableStateOf(current) }
    val currentSelection = selectedSite.takeIf { it in sites }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("在身体图上选部位", style = MaterialTheme.typography.headlineSmall)
            Text("点圆点或下方部位，两处会同步高亮。左右位置可写在名字里。", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterChip(selected = !back, onClick = { back = false }, label = { Text("正面") })
                FilterChip(selected = back, onClick = { back = true }, label = { Text("背面") })
            }
            BanlanBodyFigure(back, currentSelection.orEmpty(), { selectedSite = it }, Modifier.align(Alignment.CenterHorizontally))
            Text(currentSelection?.let { "已选：$it" } ?: "请选择当前这面的部位", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sites.forEach { site ->
                    FilterChip(selected = selectedSite == site, onClick = { selectedSite = site }, label = { Text(site) })
                }
            }
            Button(onClick = { currentSelection?.let(onSelect) }, enabled = currentSelection != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("完成部位选择")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** 图与触控区共用固定设计坐标；每个区域至少 48dp，支持 TalkBack 点击。 */
@Composable
private fun BanlanBodyFigure(back: Boolean, selectedSite: String, onSelect: (String) -> Unit, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.outline
    val fill = MaterialTheme.colorScheme.primaryContainer
    val head = if (back) "后脑" else "面部"
    val torso = if (back) "后背" else "躯干"
    val hand = if (back) "手背" else "手掌"
    Box(modifier.size(240.dp, 360.dp)) {
        Canvas(Modifier.matchParentSize()) {
            val unit = size.width / 240f
            fun part(site: String, x: Float, y: Float, width: Float, height: Float, radius: Float = 16f) {
                val point = Offset(x * unit, y * unit)
                val dimensions = Size(width * unit, height * unit)
                val corners = CornerRadius(radius * unit)
                drawRoundRect(if (selectedSite == site) BanlanViolet.copy(alpha = 0.28f) else fill, point, dimensions, corners)
                drawRoundRect(line, point, dimensions, corners, style = Stroke(1.3f * unit))
            }
            part(head, 96f, 8f, 48f, 50f, 22f)
            part("颈部", 109f, 59f, 22f, 23f, 6f)
            part(torso, 82f, 84f, 76f, 114f, 24f)
            part("前臂", 42f, 99f, 32f, 110f)
            part("前臂", 166f, 99f, 32f, 110f)
            part(hand, 35f, 215f, 34f, 42f, 12f)
            part(hand, 171f, 215f, 34f, 42f, 12f)
            part("腿部", 81f, 204f, 35f, 132f)
            part("腿部", 124f, 204f, 35f, 132f)
            if (back) {
                drawLine(line, Offset(120f * unit, 95f * unit), Offset(120f * unit, 180f * unit), 1f * unit)
            } else {
                listOf(107f, 133f).forEach { x ->
                    drawCircle(line, 1.5f * unit, Offset(x * unit, 25f * unit))
                }
                drawLine(line, Offset(113f * unit, 45f * unit), Offset(127f * unit, 45f * unit), 1f * unit)
            }
        }
        BodyHotspot(head, 96, 10, 48, 48, selectedSite, onSelect)
        BodyHotspot("颈部", 96, 58, 48, 48, selectedSite, onSelect)
        BodyHotspot(torso, 83, 109, 74, 78, selectedSite, onSelect)
        BodyHotspot("前臂", 30, 135, 48, 66, selectedSite, onSelect)
        BodyHotspot("前臂", 162, 135, 48, 66, selectedSite, onSelect)
        BodyHotspot(hand, 28, 213, 48, 48, selectedSite, onSelect)
        BodyHotspot(hand, 164, 213, 48, 48, selectedSite, onSelect)
        BodyHotspot("腿部", 82, 268, 76, 64, selectedSite, onSelect)
    }
}

/** 圆点为可点击热区，整块透明触控区比视觉圆点大。 */
@Composable
private fun BodyHotspot(site: String, x: Int, y: Int, width: Int, height: Int, current: String, onSelect: (String) -> Unit) {
    val marker = if (current == site) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Box(Modifier.offset(x.dp, y.dp).size(width.dp, height.dp)
        .semantics { contentDescription = "在身体图选择$site"; selected = current == site }
        .clickable(role = Role.Button, onClick = { onSelect(site) }), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(14.dp)) {
            drawCircle(marker)
            drawCircle(Color.White, radius = size.width * 0.22f)
        }
    }
}
