package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ThemeChoiceTest {
    /** Round-trip persisted identifiers and recover safely from absent or obsolete values. */
    @Test
    fun `stored theme keys round trip and unknown keys follow the device`() {
        for (choice in ThemeChoice.entries) assertEquals(choice, ThemeChoice.fromKey(choice.key))
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromKey(null))
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromKey("obsolete"))
    }

    /** Only device mode follows day and night changes. */
    @Test
    fun `device night mode changes only the automatic appearance`() {
        assertEquals(ThemeChoice.LIGHT, ThemeChoice.SYSTEM.resolve(false))
        assertEquals(ThemeChoice.DARK, ThemeChoice.SYSTEM.resolve(true))
        for (choice in ThemeChoice.entries.filter { it != ThemeChoice.SYSTEM }) {
            assertEquals(choice, choice.resolve(false))
            assertEquals(choice, choice.resolve(true))
        }
    }

    /** Each effective mode selects its own palette. */
    @Test
    fun `light dark and contrast map to distinct palettes`() {
        assertEquals(ThemePalette.light, ThemePalette.forChoice(ThemeChoice.LIGHT))
        assertEquals(ThemePalette.dark, ThemePalette.forChoice(ThemeChoice.DARK))
        assertEquals(ThemePalette.contrast, ThemePalette.forChoice(ThemeChoice.HIGH_CONTRAST))
        assertEquals(ThemePalette.light, ThemePalette.forChoice(ThemeChoice.SYSTEM))
        assertTrue(ThemePalette.dark.dark)
        assertTrue(ThemePalette.contrast.highContrast)
    }

    /** Enabled semantic text and icon combinations remain readable across all surfaces. */
    @Test
    fun `enabled theme colors meet contrast targets`() {
        for (palette in listOf(ThemePalette.light, ThemePalette.dark, ThemePalette.contrast)) {
            val pairs =
                listOf(
                    palette.ink to palette.background,
                    palette.ink to palette.card,
                    palette.ink to palette.selected,
                    palette.ink to palette.lifted,
                    palette.muted to palette.card,
                    palette.accent to palette.surface,
                    palette.accent to palette.preview,
                    palette.danger to palette.card,
                    palette.onAccent to palette.accent,
                    palette.onDanger to palette.danger,
                    palette.onWarning to palette.warning,
                )
            for ((foreground, background) in pairs) {
                val ratio = contrast(foreground, background)
                assertTrue("Contrast ratio: $ratio", ratio >= if (palette.highContrast) 7.0 else 4.5)
            }
        }
    }

    /** Calculate WCAG relative contrast with sRGB channel linearization. */
    private fun contrast(
        first: Int,
        second: Int,
    ): Double {
        val a = luminance(first)
        val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    /** Convert packed RGB to linear-light relative luminance. */
    private fun luminance(color: Int): Double {
        val channels =
            listOf(16, 8, 0).map { shift ->
                val value = ((color shr shift) and 255) / 255.0
                if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
        return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722
    }
}
