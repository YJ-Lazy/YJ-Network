// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import io.nekohasekai.sfa.BuildConfig

internal val newYearEdition = BuildConfig.VERSION_NAME.endsWith("-NY2027")

internal fun newYearPalette(dark: Boolean) = if (dark) {
    darkColorScheme(
        primary = Color(0xFFFFB5A5), onPrimary = Color(0xFF610B16),
        primaryContainer = Color(0xFF852231), onPrimaryContainer = Color(0xFFFFDAD2),
        secondary = Color(0xFFF2C67D), onSecondary = Color(0xFF422C03),
        secondaryContainer = Color(0xFF584027), onSecondaryContainer = Color(0xFFFFE3AD),
        tertiary = Color(0xFFA5D7C1), onTertiary = Color(0xFF08392B),
        tertiaryContainer = Color(0xFF24513F), onTertiaryContainer = Color(0xFFBFF4DC),
        surfaceDim = Color(0xFF170F12), surfaceBright = Color(0xFF493538),
        surfaceContainerLowest = Color(0xFF120C0E), surfaceContainerLow = Color(0xFF211619),
        surfaceContainer = Color(0xFF2B1D21), surfaceContainerHigh = Color(0xFF38272A),
        surfaceContainerHighest = Color(0xFF443237), surfaceTint = Color(0xFFFFB5A5),
        onSurface = Color(0xFFFFEDE4), onBackground = Color(0xFFFFEDE4),
        surfaceVariant = Color(0xFF513E40), onSurfaceVariant = Color(0xFFDEC2BD),
        outline = Color(0xFFAF9390), outlineVariant = Color(0xFF584346),
        inversePrimary = Color(0xFFA42030),
    )
} else {
    lightColorScheme(
        primary = Color(0xFFA52030), onPrimary = Color.White,
        primaryContainer = Color(0xFFFFDED5), onPrimaryContainer = Color(0xFF731220),
        secondary = Color(0xFF795019), onSecondary = Color.White,
        secondaryContainer = Color(0xFFFFE9BD), onSecondaryContainer = Color(0xFF563407),
        tertiary = Color(0xFF28674F), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFC8EFDC), onTertiaryContainer = Color(0xFF124833),
        surfaceContainerLowest = Color(0xFFFFFDF9), surfaceContainerLow = Color(0xFFFFF5ED),
        surfaceContainer = Color(0xFFFBEAE0), surfaceContainerHigh = Color(0xFFF7E4DC),
        surfaceContainerHighest = Color(0xFFF1DCD3), surfaceTint = Color(0xFFA52030),
        onSurface = Color(0xFF301C1B), onBackground = Color(0xFF301C1B),
        surfaceVariant = Color(0xFFF5E1D9), onSurfaceVariant = Color(0xFF69504B),
        outline = Color(0xFF91756F), outlineVariant = Color(0xFFE5CCC1),
        inversePrimary = Color(0xFFFFB5A5),
    )
}
