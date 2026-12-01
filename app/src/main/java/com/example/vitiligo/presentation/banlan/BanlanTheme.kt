package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal val BanlanViolet = Color(0xFF7C5CFF)
internal val BanlanInk = Color(0xFF190F36)
private val BanlanBackground = Color(0xFFFBF8FF)
internal val BanlanMint = Color(0xFF4FD1C5)
internal val BanlanOrange = Color(0xFFFF8A5B)
internal val BanlanYellow = Color(0xFFFFD15C)

private val BanlanColors = lightColorScheme(
    primary = Color(0xFF5636C5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE6FF),
    onPrimaryContainer = BanlanInk,
    secondary = Color(0xFF615377),
    secondaryContainer = Color(0xFFEDE6FF),
    onSecondaryContainer = BanlanInk,
    background = BanlanBackground,
    onBackground = BanlanInk,
    surface = BanlanBackground,
    onSurface = BanlanInk,
    surfaceVariant = Color(0xFFF0EBF8),
    onSurfaceVariant = Color(0xFF574B66),
    surfaceContainer = Color(0xFFF4EEFC),
    outline = Color(0xFF776887),
    outlineVariant = Color(0xFFD8CFE2),
)

@Composable
internal fun BanlanTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = BanlanColors,
        typography = base.copy(
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        ),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}

@Composable
internal fun BanlanMark() {
    Canvas(Modifier.size(42.dp)) {
        val unit = size.width / 42f
        drawCircle(BanlanViolet, 13 * unit, Offset(15 * unit, 23 * unit))
        drawCircle(BanlanOrange, 8 * unit, Offset(32 * unit, 16 * unit))
        drawCircle(BanlanMint, 5 * unit, Offset(31 * unit, 33 * unit))
        drawCircle(BanlanYellow, 4 * unit, Offset(19 * unit, 6 * unit))
    }
}
