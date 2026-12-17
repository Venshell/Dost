package com.dost.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Brand anchors: fixed across wallpaper / dynamic color so safety semantics
 * (danger, approval, logo) keep the same meaning on every device.
 * Screen code must use MaterialTheme.colorScheme tokens or these anchors,
 * never bare hex.
 */
object DostBrand {
    /** Logo black. */
    val Logo = Color(0xFF111111)
    /** Approval / countdown-start blue. */
    val Approval = Color(0xFF1B66D1)
    /**
     * Countdown-end / warning dark red, low saturation so it reads as a
     * calm warning instead of a glaring yellow. Never used as "healthy".
     * Light/dark pairs keep text contrast >= 4.5:1 on their containers.
     */
    val WarnLight = Color(0xFF8C2434)
    val WarnContainerLight = Color(0xFFF0D7DA)
    val OnWarnContainerLight = Color(0xFF5C1220)
    val WarnDark = Color(0xFFD98A94)
    val WarnContainerDark = Color(0xFF4A141C)
    val OnWarnContainerDark = Color(0xFFF2C9CE)
    /** Danger: Autonomous, emergency stop, camera/mic indicators. */
    val Danger = Color(0xFFC62828)
    val DangerContainer = Color(0xFFF9DEDC)
    val OnDangerContainer = Color(0xFF410E0B)
    /** Healthy / connected green (only for genuinely healthy states). */
    val Healthy = Color(0xFF1E7A34)
}

/**
 * Warning colour for the active theme (dark red, never bright yellow).
 * Keyed on isSystemInDarkTheme() — the same signal DostTheme uses to pick
 * the colour scheme — rather than background luminance, so dynamic colour
 * can never flip the warning into the wrong (light) container on a dark UI.
 */
@Composable
fun warnColor(): Color =
    if (isSystemInDarkTheme()) DostBrand.WarnDark else DostBrand.WarnLight

@Composable
fun warnContainerColor(): Color =
    if (isSystemInDarkTheme()) DostBrand.WarnContainerDark else DostBrand.WarnContainerLight

@Composable
fun onWarnContainerColor(): Color =
    if (isSystemInDarkTheme()) DostBrand.OnWarnContainerDark else DostBrand.OnWarnContainerLight

private val FallbackLight = lightColorScheme(
    primary = DostBrand.Approval,
    error = DostBrand.Danger,
    errorContainer = DostBrand.DangerContainer,
    onErrorContainer = DostBrand.OnDangerContainer,
)

private val FallbackDark = darkColorScheme(
    primary = Color(0xFF9CC2FF),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** Chinese body text keeps lineHeight >= 1.5x font size. */
private val DostTypography = Typography(
    displaySmall = TextStyle(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

/**
 * Radius is a hierarchy, not one skin (dost-design 2.2): small controls
 * 8/12, cards 16/20, sheets and the approval card 28, buttons pill.
 */
private val DostShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun DostTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val base = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> FallbackDark
        else -> FallbackLight
    }
    // Pin danger semantics so dynamic color cannot drift them.
    val colors = if (darkTheme) {
        base.copy(error = Color(0xFFFFB4AB))
    } else {
        base.copy(
            error = DostBrand.Danger,
            errorContainer = DostBrand.DangerContainer,
            onErrorContainer = DostBrand.OnDangerContainer,
        )
    }
    MaterialTheme(colorScheme = colors, typography = DostTypography, shapes = DostShapes, content = content)
}
