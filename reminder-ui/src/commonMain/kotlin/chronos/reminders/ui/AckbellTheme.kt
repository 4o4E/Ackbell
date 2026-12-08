package chronos.reminders.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

private val green = Color(0xff30695c)
private val mint = Color(0xff9ed4c1)
private val pale = Color(0xffb9eedb)
private val deep = Color(0xff103b31)
private val ink = Color(0xff19211e)
private val paper = Color(0xfff7faf6)
private val muted = Color(0xff3f4944)
private val neutral = Color(0xffbec9c1)
private val container = Color(0xffdce6de)
private val forest = Color(0xff254d40)

private val light = lightColorScheme(
    primary=green, onPrimary=Color.White, primaryContainer=pale, onPrimaryContainer=deep, inversePrimary=mint,
    secondary=Color(0xff466559), onSecondary=Color.White, secondaryContainer=Color(0xffcbe8d9), onSecondaryContainer=forest,
    tertiary=Color(0xff355f91), onTertiary=Color.White, tertiaryContainer=Color(0xffd4e4ff), onTertiaryContainer=Color(0xff11365e),
    background=Color(0xffedf3ed), onBackground=ink, surface=paper, onSurface=ink, surfaceVariant=container, onSurfaceVariant=muted,
    surfaceTint=green, inverseSurface=Color(0xff29322e), inverseOnSurface=paper,
    surfaceBright=paper, surfaceDim=Color(0xffd7dfd8), surfaceContainerLowest=Color.White, surfaceContainerLow=Color(0xfff0f5ef),
    surfaceContainer=Color(0xffeaf0ea), surfaceContainerHigh=Color(0xffe4ebe4), surfaceContainerHighest=container,
    outline=Color(0xff707a73), outlineVariant=neutral
)
private val dark = darkColorScheme(
    primary=mint, onPrimary=deep, primaryContainer=forest, onPrimaryContainer=pale, inversePrimary=green,
    secondary=Color(0xffb0cebe), onSecondary=Color(0xff19382c), secondaryContainer=Color(0xff324c40), onSecondaryContainer=Color(0xffcbe8d9),
    tertiary=Color(0xffa3c9ff), onTertiary=Color(0xff0d3158), tertiaryContainer=Color(0xff25476a), onTertiaryContainer=Color(0xffd4e4ff),
    background=Color(0xff101713), onBackground=container, surface=Color(0xff141d18), onSurface=container, surfaceVariant=muted, onSurfaceVariant=neutral,
    surfaceTint=mint, inverseSurface=container, inverseOnSurface=ink,
    surfaceBright=Color(0xff37413b), surfaceDim=Color(0xff101713), surfaceContainerLowest=Color(0xff0c110e), surfaceContainerLow=Color(0xff19221c),
    surfaceContainer=Color(0xff1e2822), surfaceContainerHigh=Color(0xff28322b), surfaceContainerHighest=Color(0xff333d36),
    outline=Color(0xff89958c), outlineVariant=muted
)

// Fixed roles retain the same tone in both modes; semantic error colors keep the M3 defaults.
private fun androidx.compose.material3.ColorScheme.withBrandFixedRoles() = copy(
    primaryFixed=pale, primaryFixedDim=mint, onPrimaryFixed=deep, onPrimaryFixedVariant=forest,
    secondaryFixed=light.secondaryContainer, secondaryFixedDim=dark.secondary, onSecondaryFixed=dark.onSecondary, onSecondaryFixedVariant=dark.secondaryContainer,
    tertiaryFixed=light.tertiaryContainer, tertiaryFixedDim=dark.tertiary, onTertiaryFixed=dark.onTertiary, onTertiaryFixedVariant=dark.tertiaryContainer
)
private val lightTheme = light.withBrandFixedRoles()
private val darkTheme = dark.withBrandFixedRoles()
private val LocalInactiveContent = staticCompositionLocalOf { Color.Unspecified }
private val lightInactive = Color(0xff686868)
private val darkInactive = Color(0xffa2a2a2)

internal val inactiveContentColor: Color
    @Composable get() = LocalInactiveContent.current

@Composable
fun AckbellTheme(darkMode: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkMode) darkTheme else lightTheme) {
        CompositionLocalProvider(LocalInactiveContent provides if (darkMode) darkInactive else lightInactive) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
        }
    }
}
