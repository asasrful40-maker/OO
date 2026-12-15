package com.mytok.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Tailwind palette values used by the Blade templates, so the app matches the web pixel-for-pixel. */
object C {
    val Black = Color(0xFF000000)
    val White = Color(0xFFFFFFFF)
    val Zinc950 = Color(0xFF09090B)
    val Zinc900 = Color(0xFF18181B)
    val Zinc800 = Color(0xFF27272A)
    val Zinc700 = Color(0xFF3F3F46)
    val Zinc500 = Color(0xFF71717A)
    val Zinc400 = Color(0xFFA1A1AA)
    val Zinc300 = Color(0xFFD4D4D8)
    val Pink600 = Color(0xFFDB2777)
    val Pink500 = Color(0xFFEC4899)
    val Pink400 = Color(0xFFF472B6)
    val Red500 = Color(0xFFEF4444)
    val Red300 = Color(0xFFFCA5A5)
    val Red400 = Color(0xFFF87171)
    val Green300 = Color(0xFF86EFAC)
    val Green600 = Color(0xFF16A34A)
    val Yellow400 = Color(0xFFFACC15)

    // admin (light) theme
    val Slate50 = Color(0xFFF8FAFC)
    val Slate100 = Color(0xFFF1F5F9)
    val Slate200 = Color(0xFFE2E8F0)
    val Slate400 = Color(0xFF94A3B8)
    val Slate500 = Color(0xFF64748B)
    val Slate800 = Color(0xFF1E293B)
    val Slate900 = Color(0xFF0F172A)
    val Blue600 = Color(0xFF2563EB)
    val Blue700 = Color(0xFF1D4ED8)
    val Red50 = Color(0xFFFEF2F2)
    val Red100 = Color(0xFFFEE2E2)
    val Red600 = Color(0xFFDC2626)
    val Red700 = Color(0xFFB91C1C)
    val Green100 = Color(0xFFDCFCE7)
    val Green700 = Color(0xFF15803D)
    val Yellow100 = Color(0xFFFEF9C3)
    val Yellow700 = Color(0xFFA16207)
    val Purple50 = Color(0xFFFAF5FF)
    val Purple100 = Color(0xFFF3E8FF)
    val Purple600 = Color(0xFF9333EA)
    val Purple700 = Color(0xFF7E22CE)
}

@Composable
fun MyTokTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Pink600, onPrimary = C.White,
            background = C.Black, onBackground = C.White,
            surface = C.Zinc900, onSurface = C.White,
            surfaceVariant = C.Zinc800, onSurfaceVariant = C.Zinc400,
            outline = C.Zinc700,
        ),
        content = content,
    )
}

/** Admin panel uses the light slate theme (resources/views/admin/layout.blade.php). */
@Composable
fun AdminTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = C.Blue600, onPrimary = C.White,
            background = C.Slate100, onBackground = C.Slate800,
            surface = C.White, onSurface = C.Slate800,
            surfaceVariant = C.Slate50, onSurfaceVariant = C.Slate500,
            outline = C.Slate200,
        ),
        content = content,
    )
}
