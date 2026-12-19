package com.quorfee.quinnie.phone.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.quorfee.quinnie.phone.R
import com.quorfee.quinnie.shared.QuinnieBrand

val QuinnieCream = Color(QuinnieBrand.WARM_CREAM_ARGB)
val QuinnieEspresso = Color(QuinnieBrand.ESPRESSO_BROWN_ARGB)
val QuinnieCreamSurfaceVariant = Color(0xFFEDE2D8)
val QuinnieEspressoSurfaceVariant = Color(0xFF4F2E20)

val QuinnieLightColorScheme = lightColorScheme(
    primary = QuinnieEspresso,
    onPrimary = QuinnieCream,
    secondary = QuinnieEspressoSurfaceVariant,
    onSecondary = QuinnieCream,
    background = QuinnieCream,
    onBackground = QuinnieEspresso,
    surface = QuinnieCream,
    onSurface = QuinnieEspresso,
    surfaceVariant = QuinnieCreamSurfaceVariant,
    onSurfaceVariant = QuinnieEspresso,
    outline = QuinnieEspresso.copy(alpha = 0.28f),
)

val QuinnieDarkColorScheme = darkColorScheme(
    primary = QuinnieCream,
    onPrimary = QuinnieEspresso,
    secondary = QuinnieCreamSurfaceVariant,
    onSecondary = QuinnieEspresso,
    background = QuinnieEspresso,
    onBackground = QuinnieCream,
    surface = QuinnieEspresso,
    onSurface = QuinnieCream,
    surfaceVariant = QuinnieEspressoSurfaceVariant,
    onSurfaceVariant = QuinnieCream,
    outline = QuinnieCream.copy(alpha = 0.28f),
)

@OptIn(ExperimentalTextApi::class)
val FredokaFontFamily = FontFamily(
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
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(500),
            FontVariation.width(105f),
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

val QuinnieTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FredokaFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FredokaFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FredokaFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FredokaFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FredokaFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun QuinniePhoneTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) QuinnieDarkColorScheme else QuinnieLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = QuinnieTypography,
        content = content,
    )
}
