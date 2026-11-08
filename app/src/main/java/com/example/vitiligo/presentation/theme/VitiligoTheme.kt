/**
 * 全应用的视觉规范：固定使用清晰的浅色界面，避免设备动态取色改变采集状态和按钮的辨识度。
 * 主题仅影响 Compose 控件外观，不改变相机原图、分析颜色或数据库中的颜色数值。
 */
package com.example.vitiligo.presentation.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val FollowUpColors = lightColorScheme(
    primary = Color(0xFF7154B3), onPrimary = Color.White,
    primaryContainer = Color(0xFFF0E9FA), onPrimaryContainer = Color(0xFF493278),
    secondary = Color(0xFF736682), secondaryContainer = Color(0xFFF1ECF6),
    onSecondaryContainer = Color(0xFF493D58),
    tertiary = Color(0xFF3D776B), tertiaryContainer = Color(0xFFE3F2ED),
    background = Color(0xFFFAF9FC), onBackground = Color(0xFF28233A),
    surface = Color.White, onSurface = Color(0xFF28233A),
    surfaceVariant = Color(0xFFF1EDF5), onSurfaceVariant = Color(0xFF71697D),
    outline = Color(0xFF93899F), outlineVariant = Color(0xFFE7E1EE),
    error = Color(0xFFAF3E53), errorContainer = Color(0xFFFCE9ED),
)

/** 为页面统一应用浅色配色、文字层级与圆角尺寸。 */
@Composable
fun VitiligoTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = FollowUpColors,
        typography = base.copy(
            headlineMedium = base.headlineMedium.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
            headlineSmall = base.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
            titleLarge = base.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            bodyMedium = base.bodyMedium.copy(lineHeight = 22.sp),
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
