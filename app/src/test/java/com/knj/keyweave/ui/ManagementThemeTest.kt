package com.knj.keyweave.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagementThemeTest {
    @Test
    fun midToneAccentUsesDarkTextWithAccessibleContrast() {
        val background = Color(0xFF808080)

        val foreground = contrastingForeground(background)

        assertEquals(Color(0xFF101418), foreground)
        assertTrue(contrastRatio(background, foreground) >= 4.5f)
    }

    @Test
    fun darkAccentKeepsLightText() {
        assertEquals(Color.White, contrastingForeground(Color(0xFF1A2B45)))
    }

    private fun contrastRatio(first: Color, second: Color): Float {
        val firstLuminance = first.luminance()
        val secondLuminance = second.luminance()
        val lighter = maxOf(firstLuminance, secondLuminance)
        val darker = minOf(firstLuminance, secondLuminance)
        return (lighter + .05f) / (darker + .05f)
    }
}
