package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal val BanlanPlum = Color(0xFF432731)
internal val BanlanGold = Color(0xFFC2A476)
internal val BanlanMint = Color(0xFFA8C5B3)
internal val BanlanOrange = Color(0xFFCA8463)
private val BanlanCameraPlum = Color(0xFF2C2027)
private val BanlanInk = Color(0xFF34262A)
private val BanlanPaper = Color(0xFFFDFAF5)

/** 手账页面共用纸色、梅色与低对比装饰分隔线。交互和正文使用更深的颜色。 */
private val BanlanColors = lightColorScheme(
    primary = BanlanPlum,
    onPrimary = BanlanPaper,
    primaryContainer = Color(0xFFF2E7E5),
    onPrimaryContainer = BanlanInk,
    secondary = Color(0xFF624654),
    secondaryContainer = Color(0xFFECE0D5),
    onSecondaryContainer = BanlanInk,
    background = BanlanPaper,
    onBackground = BanlanInk,
    surface = BanlanPaper,
    onSurface = BanlanInk,
    surfaceVariant = Color(0xFFF1E8E1),
    onSurfaceVariant = Color(0xFF675750),
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFF9F3ED),
    surfaceContainer = Color(0xFFF5EEE6),
    surfaceContainerHigh = Color(0xFFF1E8E1),
    surfaceContainerHighest = Color(0xFFECE1D8),
    outline = Color(0xFF837268),
    outlineVariant = Color(0xFFDED0C3),
)

/** 拍拍使用深色底，让取景与绿、黄、红检查状态保持清楚。 */
private val BanlanCameraColors = darkColorScheme(
    primary = BanlanGold,
    onPrimary = Color(0xFF29171E),
    primaryContainer = Color(0xFF583744),
    onPrimaryContainer = BanlanPaper,
    secondary = Color(0xFFE5D2B5),
    secondaryContainer = Color(0xFF583744),
    onSecondaryContainer = BanlanPaper,
    surface = BanlanCameraPlum,
    background = BanlanCameraPlum,
    onBackground = BanlanPaper,
    onSurface = BanlanPaper,
    surfaceVariant = Color(0xFF583744),
    onSurfaceVariant = Color(0xFFEAD8DC),
    surfaceContainerLow = Color(0xFF3A232D),
    surfaceContainer = Color(0xFF3A232D),
    surfaceContainerHigh = Color(0xFF4B303A),
    outline = Color(0xFFB69DA5),
    outlineVariant = Color(0xFF7C5F68),
)

@Composable
internal fun BanlanTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = BanlanColors,
        typography = base.copy(
            displaySmall = base.displaySmall.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium),
            headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold),
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        ),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(18.dp),
            extraLarge = RoundedCornerShape(22.dp),
        ),
        content = content,
    )
}

@Composable
internal fun BanlanCameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = BanlanCameraColors, content = content)
}

@Composable
internal fun BanlanBrand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BanlanMark(Modifier.size(30.dp))
        Text("斑斓", style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif))
    }
}

@Composable
internal fun BanlanMark(modifier: Modifier = Modifier.size(42.dp)) {
    Canvas(modifier) {
        val unit = size.width / 42f
        drawCircle(BanlanPlum, 9 * unit, Offset(11 * unit, 11 * unit))
        drawCircle(Color(0xFF874D62), 9 * unit, Offset(31 * unit, 11 * unit))
        drawCircle(Color(0xFFAC7681), 9 * unit, Offset(11 * unit, 31 * unit))
        drawCircle(BanlanGold, 9 * unit, Offset(31 * unit, 31 * unit))
    }
}
