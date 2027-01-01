package moe.n4tsu.dextop.plasma.root

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive + AOSP SystemUI tonal token hierarchy for Root Plasma.
 *
 * Uses Android 12+ Material You dynamic colors (`dynamicDarkColorScheme` /
 * `dynamicLightColorScheme`) with strict high-contrast surfaces and zero per-frame allocations.
 */
@Immutable
internal data class RootPlasmaTokens(
    val dark: Boolean,
    val barBg: Color,
    val dockBg: Color,
    val sheetBg: Color,
    val cardBg: Color,
    val cardActiveBg: Color,
    val chipBg: Color,
    val chipActiveBg: Color,
    val destructiveBg: Color,
    val destructiveText: Color,
    val border: Color,
    val accent: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val privacyGreen: Color,
    val scrim: Color,
)

/** Adaptive layout sizing for phones, foldables, tablets, and external monitors. */
@Immutable
internal data class RootAdaptiveMetrics(
    val compact: Boolean,
    val topBarHeight: Dp,
    val dockHeight: Dp,
    val qsWidth: Dp,
    val launcherMaxWidth: Dp,
    val launcherHeight: Dp,
    val launcherColumns: Int,
    val notifWidth: Dp,
    val powerWidth: Dp,
)

internal object RootPlasmaTheme {
    @Volatile private var cachedDark: RootPlasmaTokens? = null
    @Volatile private var cachedLight: RootPlasmaTokens? = null

    fun invalidateCache() {
        cachedDark = null
        cachedLight = null
    }

    fun colorScheme(context: Context, dark: Boolean): ColorScheme {
        if (Build.VERSION.SDK_INT >= 31) {
            return runCatching {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }.getOrElse {
                if (dark) darkColorScheme() else lightColorScheme()
            }
        }
        return if (dark) darkColorScheme() else lightColorScheme()
    }

    fun tokens(context: Context, dark: Boolean): RootPlasmaTokens {
        val existing = if (dark) cachedDark else cachedLight
        if (existing != null) return existing
        val built = tokensFromScheme(colorScheme(context, dark), dark)
        if (dark) cachedDark = built else cachedLight = built
        return built
    }

    internal fun tokensFromScheme(scheme: ColorScheme, dark: Boolean): RootPlasmaTokens {
        return if (dark) {
            RootPlasmaTokens(
                dark = true,
                barBg = scheme.surfaceContainerLowest.copy(alpha = 0.86f),
                dockBg = scheme.surfaceContainerLow.copy(alpha = 0.90f),
                sheetBg = scheme.surfaceContainer.copy(alpha = 0.96f),
                cardBg = scheme.surfaceContainerHigh,
                cardActiveBg = scheme.primaryContainer,
                chipBg = scheme.surfaceContainerHighest.copy(alpha = 0.78f),
                chipActiveBg = scheme.primaryContainer,
                destructiveBg = scheme.errorContainer,
                destructiveText = scheme.onErrorContainer,
                border = scheme.outlineVariant.copy(alpha = 0.55f),
                accent = scheme.primary,
                onAccent = scheme.onPrimary,
                textPrimary = scheme.onSurface,
                textSecondary = scheme.onSurfaceVariant,
                privacyGreen = Color(0xFF4ADE80),
                scrim = Color(0x66000000),
            )
        } else {
            RootPlasmaTokens(
                dark = false,
                barBg = scheme.surfaceContainerLowest.copy(alpha = 0.90f),
                dockBg = scheme.surfaceContainerLow.copy(alpha = 0.94f),
                sheetBg = scheme.surfaceContainer.copy(alpha = 0.97f),
                cardBg = scheme.surfaceContainerHigh,
                cardActiveBg = scheme.primaryContainer,
                chipBg = scheme.surfaceContainerHighest.copy(alpha = 0.85f),
                chipActiveBg = scheme.primaryContainer,
                destructiveBg = scheme.errorContainer,
                destructiveText = scheme.onErrorContainer,
                border = scheme.outlineVariant.copy(alpha = 0.70f),
                accent = scheme.primary,
                onAccent = scheme.onPrimary,
                textPrimary = scheme.onSurface,
                textSecondary = scheme.onSurfaceVariant,
                privacyGreen = Color(0xFF15803D),
                scrim = Color(0x44000000),
            )
        }
    }

    fun adaptiveMetrics(widthDp: Int, heightDp: Int): RootAdaptiveMetrics {
        val compact = widthDp < 600
        return when {
            compact -> RootAdaptiveMetrics(
                compact = true,
                topBarHeight = 36.dp,
                dockHeight = 76.dp,
                qsWidth = (widthDp - 24).coerceIn(280, 400).dp,
                launcherMaxWidth = (widthDp - 24).coerceAtLeast(300).dp,
                launcherHeight = (heightDp - 140).coerceIn(260, 420).dp,
                launcherColumns = 3,
                notifWidth = (widthDp - 24).coerceIn(280, 380).dp,
                powerWidth = (widthDp - 48).coerceIn(260, 340).dp,
            )
            widthDp < 960 -> RootAdaptiveMetrics(
                compact = false,
                topBarHeight = 36.dp,
                dockHeight = 78.dp,
                qsWidth = 396.dp,
                launcherMaxWidth = 620.dp,
                launcherHeight = (heightDp - 144).coerceIn(300, 440).dp,
                launcherColumns = 4,
                notifWidth = 380.dp,
                powerWidth = 340.dp,
            )
            else -> RootAdaptiveMetrics(
                compact = false,
                topBarHeight = 36.dp,
                dockHeight = 80.dp,
                qsWidth = 420.dp,
                launcherMaxWidth = 720.dp,
                launcherHeight = (heightDp - 160).coerceIn(340, 480).dp,
                launcherColumns = 5,
                notifWidth = 400.dp,
                powerWidth = 360.dp,
            )
        }
    }
}
