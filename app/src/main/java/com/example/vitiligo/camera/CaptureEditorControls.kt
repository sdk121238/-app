package com.example.vitiligo.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph

internal enum class ContourTool(val mode: String, val label: String, val hint: String, val icon: EditorIcon) {
    DRAW("lesion", "手动勾画", "沿边界继续加点，画完后点「确认轮廓」闭合。", EditorIcon.DRAW),
    MOVE("edit", "移动顶点", "先点选顶点，再点新位置。", EditorIcon.MOVE),
    INSERT("insert", "插入顶点", "点轮廓边插入顶点。沿边界继续勾画可切回左侧「手动勾画」。", EditorIcon.ADD),
    DELETE("delete", "删除顶点", "点选要删除的顶点。", EditorIcon.DELETE),
    SEED("seed", "点选病灶中心", "点选病灶中心，再用自动识别灵敏度重新生成轮廓。", EditorIcon.SEED);

    /** 手动勾画保留开放端点，确认后再连接首尾。边缘修正时展示闭合轮廓。 */
    fun closesOutline(editor: EditorDraftSnapshot): Boolean =
        editor.points.size >= 3 && (this != DRAW || editor.step == 2 && editor.confirmed)

    companion object {
        fun fromDraft(editor: EditorDraftSnapshot): ContourTool =
            entries.firstOrNull { it.mode == editor.mode } ?: if (editor.points.isEmpty()) DRAW else MOVE
    }
}

@Composable
internal fun ContourToolbar(
    tool: ContourTool,
    enabled: Boolean,
    hasPoints: Boolean,
    canUndo: Boolean,
    onTool: (ContourTool) -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onSensitivity: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically) {
        ContourTool.entries.forEach { item ->
            IconToggleButton(
                checked = tool == item,
                onCheckedChange = { onTool(item) },
                modifier = Modifier.size(48.dp).semantics { contentDescription = item.label },
                enabled = enabled && (hasPoints || item == ContourTool.DRAW || item == ContourTool.SEED),
                colors = IconButtonDefaults.iconToggleButtonColors(
                    checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) { EditorGlyph(item.icon) }
        }
        EditorIconButton(EditorIcon.SLIDERS, "自动识别灵敏度", enabled, onSensitivity)
        EditorIconButton(EditorIcon.UNDO, "撤销修改", enabled && canUndo, onUndo)
        EditorIconButton(EditorIcon.CLEAR, "清空轮廓", enabled && hasPoints, onClear)
    }
}

/** 用进度条和当前步骤文字标出复核位置，不占用编辑画布的交互区域。 */
@Composable
internal fun CaptureReviewProgress(step: Int, total: Int, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("第 $step 步，共 $total 步", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary)
        LinearProgressIndicator(progress = { step.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun CaptureEditorHeader(
    title: String,
    contextLabel: String,
    backLabel: String,
    enabled: Boolean,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onBack: () -> Unit,
    menu: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = enabled,
            modifier = Modifier.size(48.dp).semantics { contentDescription = backLabel }) {
            AppGlyph(Glyph.BACK, tint = LocalContentColor.current)
        }
        Column(Modifier.weight(1f)) {
            if (contextLabel.isNotBlank()) Text(contextLabel, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Box {
            EditorIconButton(EditorIcon.MORE, "更多操作", enabled) { onMenu(true) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }, content = menu)
        }
    }
}

internal enum class EditorIcon { DRAW, MOVE, ADD, DELETE, SEED, UNDO, CLEAR, SLIDERS, MORE }

@Composable
private fun EditorIconButton(icon: EditorIcon, label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label }) { EditorGlyph(icon) }
}

@Composable
private fun EditorGlyph(icon: EditorIcon) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24
        fun point(x: Int, y: Int) = Offset(x * unit, y * unit)
        fun line(x: Int, y: Int, xx: Int, yy: Int) =
            drawLine(tint, point(x, y), point(xx, yy), 1.8f * unit, StrokeCap.Round)
        fun dot(x: Int, y: Int) = drawCircle(tint, 1.6f * unit, point(x, y))
        when (icon) {
            EditorIcon.DRAW -> {
                line(4, 19, 9, 5); line(9, 5, 20, 15); line(20, 15, 4, 19)
                dot(4, 19); dot(9, 5); dot(20, 15)
            }
            EditorIcon.MOVE -> {
                line(4, 12, 20, 12); line(12, 4, 12, 20)
                line(4, 12, 7, 9); line(4, 12, 7, 15); line(20, 12, 17, 9); line(20, 12, 17, 15)
                line(12, 4, 9, 7); line(12, 4, 15, 7); line(12, 20, 9, 17); line(12, 20, 15, 17)
            }
            EditorIcon.ADD -> { line(4, 12, 20, 12); line(12, 4, 12, 20) }
            EditorIcon.DELETE -> { line(4, 12, 20, 12); dot(4, 12); dot(20, 12) }
            EditorIcon.SEED -> {
                drawCircle(tint, 6f * unit, point(12, 12), style = Stroke(1.8f * unit))
                line(12, 3, 12, 7); line(12, 17, 12, 21); line(3, 12, 7, 12); line(17, 12, 21, 12)
            }
            EditorIcon.UNDO -> {
                line(4, 10, 9, 5); line(4, 10, 9, 15); line(4, 10, 15, 10); line(15, 10, 20, 14); line(20, 14, 20, 19)
            }
            EditorIcon.CLEAR -> { line(5, 5, 19, 19); line(19, 5, 5, 19) }
            EditorIcon.SLIDERS -> {
                line(4, 6, 20, 6); line(4, 12, 20, 12); line(4, 18, 20, 18)
                line(8, 3, 8, 9); line(15, 9, 15, 15); line(11, 15, 11, 21)
            }
            EditorIcon.MORE -> { dot(12, 5); dot(12, 12); dot(12, 19) }
        }
    }
}
