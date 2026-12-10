package com.decentespresso.dcamp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** User-selectable appearance (matches the web's dcamp_theme ui-pref; "" == system). */
enum class ThemeMode(val serverValue: String, val label: String) {
    SYSTEM("", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun from(raw: String?): ThemeMode = when (raw) {
            "light" -> LIGHT
            "dark" -> DARK
            else -> SYSTEM
        }
    }
}

/**
 * My settings → Text size, as on iOS (`TextSizePreference`): saved on this device only.
 * SYSTEM follows Android's font size; the others replace it with a fixed scale, the iOS
 * body size at that choice over the standard 17 pt (15, 17, 19, 23, 28 pt).
 */
enum class TextSize(val raw: String, val label: String, val scale: Float?) {
    SYSTEM("system", "Follow Android", null),
    SMALL("small", "Small", 15f / 17),
    STANDARD("standard", "Standard", 1f),
    LARGE("large", "Large", 19f / 17),
    EXTRA_LARGE("extraLarge", "Extra large", 23f / 17),
    EXTRA_EXTRA_LARGE("extraExtraLarge", "Extra extra large", 28f / 17);

    companion object {
        fun from(raw: String?): TextSize = entries.firstOrNull { it.raw == raw } ?: SYSTEM
    }
}

/** Reactive text size so a change in Settings applies immediately. */
object TextSizeState {
    private val _size = androidx.compose.runtime.mutableStateOf(TextSize.SYSTEM)
    var size: TextSize
        get() = _size.value
        set(v) { _size.value = v }
}

/** Layout constants mirrored from the iOS `DC` enum / dcamp.css `--maxw`. */
object DC {
    val radius = 14.dp
    val maxContentWidth = 1560.dp
}

/** Access dcamp design tokens: `DcampTheme.colors.accent`. */
object DcampTheme {
    val colors: DcampColors
        @Composable @ReadOnlyComposable get() = LocalDcampColors.current
}

/** Reactive app-wide theme selection so a change in Settings applies immediately. */
object ThemeState {
    private val _mode = androidx.compose.runtime.mutableStateOf(ThemeMode.SYSTEM)
    var mode: ThemeMode
        get() = _mode.value
        set(v) { _mode.value = v }
}

private val DcampTypography = Typography(
    // Body defaults tuned to match the iOS 14–15pt content sizing.
    bodyLarge = Typography().bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = Typography().bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
)

@Composable
fun DcampTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val dc = if (dark) DcampDarkColors else DcampLightColors

    // Map dcamp tokens onto a Material3 scheme so stock M3 components inherit the palette.
    val m3 = if (dark) {
        darkColorScheme(
            primary = dc.accent, onPrimary = androidx.compose.ui.graphics.Color.White,
            background = dc.bg, onBackground = dc.ink,
            surface = dc.panel, onSurface = dc.ink,
            surfaceVariant = dc.panel, onSurfaceVariant = dc.inkSoft,
            outline = dc.lineStrong, outlineVariant = dc.line, error = dc.danger,
            // menus, dialogs and switch tracks: the palette, not M3's baseline lavender/purple greys
            surfaceContainerLowest = dc.panel, surfaceContainerLow = dc.panel, surfaceContainer = dc.panel,
            surfaceContainerHigh = dc.panel, surfaceContainerHighest = dc.bubbleOther,
        )
    } else {
        lightColorScheme(
            primary = dc.accent, onPrimary = androidx.compose.ui.graphics.Color.White,
            background = dc.bg, onBackground = dc.ink,
            surface = dc.panel, onSurface = dc.ink,
            surfaceVariant = dc.panel, onSurfaceVariant = dc.inkSoft,
            outline = dc.lineStrong, outlineVariant = dc.line, error = dc.danger,
            // menus, dialogs and switch tracks: the palette, not M3's baseline lavender/purple greys
            surfaceContainerLowest = dc.panel, surfaceContainerLow = dc.panel, surfaceContainer = dc.panel,
            surfaceContainerHigh = dc.panel, surfaceContainerHighest = dc.bubbleOther,
        )
    }

    // Text()/Icon() with no explicit colour read LocalContentColor, which is BLACK outside a
    // Material Surface (we draw backgrounds with Modifier.background) — invisible on dark.
    // Text size: every sp in the app (and in dialogs and popups, which inherit locals) follows
    // the density's fontScale, so replacing it resizes all text at once.
    val density = LocalDensity.current
    val scaled = TextSizeState.size.scale?.let { Density(density.density, it) } ?: density
    CompositionLocalProvider(LocalDcampColors provides dc,
        androidx.compose.material3.LocalContentColor provides dc.ink,
        LocalDensity provides scaled) {
        MaterialTheme(colorScheme = m3, typography = DcampTypography, content = content)
    }
}
