package me.weishu.kernelsu.ui.coui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.itos.coui.theme.CouiColorScheme
import me.weishu.kernelsu.wallpaper.FolkWallpaperTokens

fun cardStep(scheme: ColorScheme, dark: Boolean, amoled: Boolean): Color = when {
    amoled -> Color.White.copy(alpha = 0.06f).compositeOver(scheme.background)
    dark -> scheme.surfaceContainerHigh
    else -> scheme.surfaceContainer
}

fun folkCouiColorScheme(
    scheme: ColorScheme,
    tokens: FolkWallpaperTokens?,
    dark: Boolean,
    amoled: Boolean,
): CouiColorScheme = CouiColorScheme(
    accent = scheme.primary,
    onAccent = scheme.onPrimary,
    surface = tokens?.overlay?.fill ?: scheme.surface,
    container = tokens?.raised?.fill ?: scheme.surfaceContainerHigh,
    onSurface = tokens?.group?.contentColor ?: scheme.onSurface,
    onSurfaceVariant = tokens?.group?.supportingColor ?: scheme.onSurfaceVariant,
    outlineVariant = scheme.outlineVariant,
    accentOnSurface = scheme.primary,
    menuSurface = tokens?.overlay?.fill ?: scheme.surfaceContainerHigh,
    checkboxAccent = scheme.primary,
    menuCheckboxAccent = scheme.primary,
    background = if (tokens != null) Color.Transparent else scheme.background,
    card = tokens?.group?.fill ?: cardStep(scheme, dark, amoled),
    controlAccentOverride = scheme.primary,
)
