package com.example

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.ui.theme.EditorialDarkColorScheme
import com.example.ui.theme.EditorialLightColorScheme
import com.example.ui.theme.NoteColorTint
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * High-contrast check of the app's colours: every text colour must reach WCAG AA (4.5:1) on the
 * backgrounds it is drawn on, in light and dark themes, including on every note colour. The web
 * app runs the same check with axe-core (web/tests/a11y.spec.ts).
 */
class ThemeContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return maxOf(la, lb).toDouble() / minOf(la, lb).toDouble()
    }

    private fun pairs(s: ColorScheme) = listOf(
        "onBackground/background" to (s.onBackground to s.background),
        "onSurface/surface" to (s.onSurface to s.surface),
        "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
        "onSurfaceVariant/surfaceVariant" to (s.onSurfaceVariant to s.surfaceVariant),
        "primary/surface" to (s.primary to s.surface),
        "primary/background" to (s.primary to s.background),
        "onPrimary/primary" to (s.onPrimary to s.primary),
        "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
        "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
        "error/surface" to (s.error to s.surface),
    )

    @Test fun `theme text colours meet WCAG AA in light and dark`() {
        val failures = mutableListOf<String>()
        for ((theme, scheme) in listOf("light" to EditorialLightColorScheme, "dark" to EditorialDarkColorScheme)) {
            for ((name, p) in pairs(scheme)) {
                val r = ratio(p.first, p.second)
                if (r < 4.5) failures += "$theme $name = ${"%.2f".format(r)}"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `note text is readable on every note colour`() {
        val failures = mutableListOf<String>()
        NoteColorTint.entries.forEach { t ->
            listOf(
                "light ink" to ratio(EditorialLightColorScheme.onSurface, t.lightBg),
                "light secondary" to ratio(EditorialLightColorScheme.onSurfaceVariant, t.lightBg),
                "dark ink" to ratio(EditorialDarkColorScheme.onSurface, t.darkBg),
                "dark secondary" to ratio(EditorialDarkColorScheme.onSurfaceVariant, t.darkBg),
            ).forEach { (what, r) -> if (r < 4.5) failures += "${t.key} $what = ${"%.2f".format(r)}" }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
