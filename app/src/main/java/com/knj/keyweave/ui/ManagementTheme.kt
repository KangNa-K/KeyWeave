package com.knj.keyweave.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightBackground = Color(0xFFF2F4F7)
private val DarkBackground = Color(0xFF111316)

private val ManagementLightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAF2FF),
    onPrimaryContainer = Color(0xFF174FBF),
    secondary = Color(0xFF555F70),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF0F2F5),
    onSecondaryContainer = Color(0xFF354050),
    tertiary = Color(0xFF087D5B),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC0ECE0),
    onTertiaryContainer = Color(0xFF05543F),
    error = Color(0xFFB42332),
    onError = Color.White,
    errorContainer = Color(0xFFFFE8EB),
    onErrorContainer = Color(0xFF8A1628),
    surface = LightBackground,
    surfaceContainer = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F8FA),
    surfaceContainerHigh = Color(0xFFF0F2F5),
    surfaceContainerHighest = Color(0xFFE2E7EF),
    surfaceVariant = Color(0xFFF0F2F5),
    background = LightBackground,
    onBackground = Color(0xFF1B2029),
    onSurface = Color(0xFF1B2029),
    onSurfaceVariant = Color(0xFF555F70),
    outline = Color(0xFF707B8D),
    outlineVariant = Color(0xFFE1E6ED),
)

private val ManagementDarkColors = darkColorScheme(
    primary = Color(0xFF63A6FF),
    onPrimary = Color(0xFF002452),
    primaryContainer = Color(0xFF203752),
    onPrimaryContainer = Color(0xFF99C7FF),
    secondary = Color(0xFFB3BAC8),
    onSecondary = Color(0xFF253148),
    secondaryContainer = Color(0xFF292E36),
    onSecondaryContainer = Color(0xFFD9DFE9),
    tertiary = Color(0xFF4DD2A0),
    onTertiary = Color(0xFF002F23),
    tertiaryContainer = Color(0xFF0C5045),
    onTertiaryContainer = Color(0xFFA5F7DA),
    error = Color(0xFFFFA6AC),
    onError = Color(0xFF500917),
    errorContainer = Color(0xFF54232E),
    onErrorContainer = Color(0xFFFFD9DE),
    surface = DarkBackground,
    surfaceContainer = Color(0xFF1B1E23),
    surfaceContainerLowest = Color(0xFF0B0E13),
    surfaceContainerLow = Color(0xFF23272E),
    surfaceContainerHigh = Color(0xFF292E36),
    surfaceContainerHighest = Color(0xFF3B424D),
    surfaceVariant = Color(0xFF292E36),
    background = DarkBackground,
    onBackground = Color(0xFFEFF2F7),
    onSurface = Color(0xFFEFF2F7),
    onSurfaceVariant = Color(0xFFB3BAC8),
    outline = Color(0xFF98A3B6),
    outlineVariant = Color(0xFF343A43),
)

private val ManagementShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

private val ManagementTypography = Typography().let { base ->
    base.copy(
        titleLarge = base.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
        titleMedium = base.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        bodyMedium = base.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
        bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
    )
}

@Composable
fun KeyWeaveManagementTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) ManagementDarkColors else ManagementLightColors,
        typography = ManagementTypography,
        shapes = ManagementShapes,
        content = content,
    )
}

@Composable
private fun defaultPanelPadding(): Dp {
    val width = LocalWindowInfo.current.containerSize.width
    return if (width < with(LocalDensity.current) { 600.dp.roundToPx() }) 12.dp else 16.dp
}

@Composable
internal fun ManagementPanel(
    modifier: Modifier = Modifier,
    padding: Dp = defaultPanelPadding(),
    intro: DeviceLaunchIntro? = null,
    content: @Composable ColumnScope.(NestedCorners) -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val corners = rememberNestedCorners(shape)
    Surface(
        modifier = modifier.fillMaxWidth().then(corners.modifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .72f)),
    ) {
        val background = MaterialTheme.colorScheme.background
        val backdrop = if (intro == null) Modifier else Modifier.drawBehind {
            drawRect(background, alpha = 1f - intro.frame.workspaceAlpha)
        }
        Column(
            modifier = backdrop.padding(padding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content(corners) }
    }
}
