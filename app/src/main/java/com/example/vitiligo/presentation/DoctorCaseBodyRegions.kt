package com.example.vitiligo.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.vitiligo.domain.model.Lesion

private enum class BodyRegion(val label: String) {
    HEAD("头颈"), TORSO("躯干"), LIMBS("四肢"), OTHER("其他部位"),
}

/** 仅为按钮分组，保存和显示仍使用原部位文本；先识别手背等复合部位。 */
private fun bodyRegion(site: String): BodyRegion = when {
    listOf("臂", "手", "指", "肘", "腕", "腿", "膝", "脚", "足", "趾", "踝").any(site::contains) -> BodyRegion.LIMBS
    listOf("胸", "肚", "腹", "背", "肩", "腰", "臀", "躯干").any(site::contains) -> BodyRegion.TORSO
    listOf("头", "面部", "面颊", "脸", "脖", "颈", "额", "眉", "眼", "耳", "鼻", "唇", "下巴").any(site::contains) -> BodyRegion.HEAD
    else -> BodyRegion.OTHER
}

/** 先从人体示意图筛选区域，再选择实际登记的病灶部位。 */
@Composable
internal fun DoctorCaseBodyMap(lesions: List<Lesion>, selectedId: String?, onSelect: (String?) -> Unit) {
    var region by rememberSaveable { mutableStateOf<BodyRegion?>(null) }
    val visibleSites = remember(lesions, region) {
        val selectedRegion = region
        if (selectedRegion == null) lesions else lesions.filter { bodyRegion(it.bodySite) == selectedRegion }
    }
    val selectRegion: (BodyRegion) -> Unit = { tapped ->
        region = tapped.takeUnless { it == region }
        onSelect(null)
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("身体部位示意", style = MaterialTheme.typography.titleMedium)
            Text("点人体图筛选区域，再选择对应病灶。", style = MaterialTheme.typography.bodySmall)
            if (selectedId != null || region != null) TextButton(onClick = { region = null; onSelect(null) }) { Text("显示全部病灶") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BodyRegionFigure(region, selectRegion)
                Column(Modifier.weight(1f)) {
                    if (visibleSites.isEmpty()) Text("该区域暂无病灶。", style = MaterialTheme.typography.bodySmall)
                    GroupedBodySiteButtons(visibleSites, Lesion::bodySite, { it.id == selectedId }) { onSelect(it.id) }
                }
            }
        }
    }
}

/** 用三个可点击区域表示头颈、躯干和四肢，读屏可用等效的筛选操作。 */
@Composable
private fun BodyRegionFigure(region: BodyRegion?, onSelect: (BodyRegion) -> Unit) {
    val currentSelect by rememberUpdatedState(onSelect)
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    val highlight = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(width = 66.dp, height = 108.dp)
        .semantics {
            contentDescription = "人体示意图"
            customActions = listOf(BodyRegion.HEAD, BodyRegion.TORSO, BodyRegion.LIMBS).map { area ->
                CustomAccessibilityAction("筛选${area.label}") { currentSelect(area); true }
            }
        }
        .pointerInput(Unit) {
            detectTapGestures { touch ->
                val x = touch.x / size.width
                val y = touch.y / size.height
                currentSelect(when {
                    y < 0.24f -> BodyRegion.HEAD
                    y > 0.60f || x < 0.29f || x > 0.71f -> BodyRegion.LIMBS
                    else -> BodyRegion.TORSO
                })
            }
        }) {
        fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)
        fun shade(area: BodyRegion) = if (area == region) highlight else neutral.copy(alpha = 0.58f)
        val limb = shade(BodyRegion.LIMBS)
        val limbWidth = size.width * 0.13f
        drawLine(limb, point(0.30f, 0.28f), point(0.14f, 0.56f), limbWidth, StrokeCap.Round)
        drawLine(limb, point(0.70f, 0.28f), point(0.86f, 0.56f), limbWidth, StrokeCap.Round)
        drawLine(limb, point(0.43f, 0.56f), point(0.38f, 0.95f), limbWidth, StrokeCap.Round)
        drawLine(limb, point(0.57f, 0.56f), point(0.62f, 0.95f), limbWidth, StrokeCap.Round)
        drawRoundRect(shade(BodyRegion.TORSO), point(0.29f, 0.24f),
            Size(size.width * 0.42f, size.height * 0.36f), CornerRadius(size.width * 0.12f))
        drawCircle(shade(BodyRegion.HEAD), size.width * 0.16f, point(0.50f, 0.12f))
    }
}

/** 新增病灶时使用同一组常用部位，选中后仍可继续编辑。 */
@Composable
internal fun DoctorBodySitePresets(value: String, onSelect: (String) -> Unit, enabled: Boolean) {
    GroupedBodySiteButtons(BODY_SITE_PRESETS, { it }, { it == value }, enabled, onSelect)
}

/** 依人体从上到下排列可用分组，在窄屏按宽度换行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> GroupedBodySiteButtons(
    entries: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val groups = remember(entries) { entries.groupBy { bodyRegion(label(it)) } }
    BodyRegion.entries.forEach { region ->
        val sites = groups[region].orEmpty()
        if (sites.isNotEmpty()) {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(region.label, style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sites.forEach { site ->
                            FilterChip(
                                selected = selected(site),
                                onClick = { onSelect(site) },
                                enabled = enabled,
                                label = { Text(label(site).ifBlank { "未标注部位" }) },
                            )
                        }
                    }
                }
            }
        }
    }
}
