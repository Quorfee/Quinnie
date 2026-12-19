package com.quorfee.quinnie.watch.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Typography
import com.quorfee.quinnie.shared.QuinnieBrand
import com.quorfee.quinnie.watch.R

val QuinnieWatchCream = Color(QuinnieBrand.WARM_CREAM_ARGB)
val QuinnieWatchEspresso = Color(QuinnieBrand.ESPRESSO_BROWN_ARGB)
val QuinnieWatchSurface = Color(0xFF4F2E20)

/**
 * OLED-friendly Dark Mode palette for Wear OS (ADR-012):
 * Warm Cream (#F6EFE9) foreground on Espresso Brown (#3E2217) background.
 */
val QuinnieWatchColors = Colors(
    primary = QuinnieWatchCream,
    primaryVariant = QuinnieWatchCream.copy(alpha = 0.85f),
    secondary = QuinnieWatchCream,
    secondaryVariant = QuinnieWatchCream.copy(alpha = 0.7f),
    background = QuinnieWatchEspresso,
    surface = QuinnieWatchSurface,
    onPrimary = QuinnieWatchEspresso,
    onSecondary = QuinnieWatchEspresso,
    onBackground = QuinnieWatchCream,
    onSurface = QuinnieWatchCream,
    onSurfaceVariant = QuinnieWatchCream.copy(alpha = 0.82f),
)

@OptIn(ExperimentalTextApi::class)
val WatchFredokaFontFamily = FontFamily(
    Font(
        resId = R.font.fredoka,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(400),
            FontVariation.width(100f),
        ),
    ),
    Font(
        resId = R.font.fredoka,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(600),
            FontVariation.width(100f),
        ),
    ),
    Font(
        resId = R.font.fredoka,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(700),
            FontVariation.width(110f),
        ),
    ),
)

val QuinnieWatchTypography = Typography(
    defaultFontFamily = WatchFredokaFontFamily,
    title2 = TextStyle(
        fontFamily = WatchFredokaFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 22.sp,
    ),
    body1 = TextStyle(
        fontFamily = WatchFredokaFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    caption2 = TextStyle(
        fontFamily = WatchFredokaFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun QuinnieWatchTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colors = QuinnieWatchColors,
        typography = QuinnieWatchTypography,
        content = content,
    )
}
