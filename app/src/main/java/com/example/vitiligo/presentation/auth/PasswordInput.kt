package com.example.vitiligo.presentation.auth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** 登录与改密共用的密码框；只切换显示方式，不修改文本或持久保存密码/可见状态。 */
@Composable
internal fun PasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    // 每个输入框独立控制，离开页面或关闭对话框后重新进入默认隐藏。
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) },
        modifier = modifier, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }, enabled = enabled,
                modifier = Modifier.semantics {
                    contentDescription = if (visible) "隐藏$label" else "显示$label"
                    stateDescription = if (visible) "密码可见" else "密码已隐藏"
                }) { PasswordEye(visible) }
        },
    )
}

/** 用矢量路径画眼睛，不引入整套图标库；按钮本身提供读屏名称和 48dp 触控区。 */
@Composable
private fun PasswordEye(visible: Boolean) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(24.dp)) {
        val scale = size.width / 24f
        val outline = Path().apply {
            moveTo(2f * scale, 12f * scale)
            cubicTo(7f * scale, 3f * scale, 17f * scale, 3f * scale, 22f * scale, 12f * scale)
            cubicTo(17f * scale, 21f * scale, 7f * scale, 21f * scale, 2f * scale, 12f * scale)
            close()
        }
        drawPath(outline, tint, style = Stroke(1.7f * scale))
        drawCircle(tint, 3f * scale, center, style = Stroke(1.7f * scale))
        if (!visible) drawLine(tint, Offset(4f * scale, 3f * scale), Offset(20f * scale, 21f * scale),
            strokeWidth = 1.8f * scale, cap = StrokeCap.Round)
    }
}
