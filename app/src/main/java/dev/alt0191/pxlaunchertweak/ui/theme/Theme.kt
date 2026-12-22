package dev.alt0191.pxlaunchertweak.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
internal fun PxLauncherTheme(dark: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(
        colorScheme =
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        shapes =
            Shapes(
                medium = RoundedCornerShape(20.dp),
                large = RoundedCornerShape(28.dp),
                extraLarge = RoundedCornerShape(36.dp),
            ),
        content = { CompositionLocalProvider(LocalDarkTheme provides dark, content = content) },
    )
}
