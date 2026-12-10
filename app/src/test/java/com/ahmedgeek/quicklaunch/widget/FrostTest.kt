package com.ahmedgeek.quicklaunch.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrostTest {
    private fun rgb(c: Int) = Triple((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)

    @Test
    fun matchesOneUiSearchBarOverDarkGreenWallpaper() {
        // Measured on One UI 9: the Home screen search bar over a #1A3B37 wallpaper renders ~#435459.
        val (r, g, b) = rgb(Frost.surface(0xFF1A3B37.toInt(), dark = false))
        assertTrue("r=$r", r in 62..72)
        assertTrue("g=$g", g in 79..89)
        assertTrue("b=$b", b in 80..94)
    }

    @Test
    fun darkModeIsDarkerThanLight() {
        val light = rgb(Frost.surface(0xFF808080.toInt(), dark = false))
        val dark = rgb(Frost.surface(0xFF808080.toInt(), dark = true))
        assertTrue(dark.first < light.first)
    }

    @Test
    fun inkContrast() {
        assertTrue(Frost.isLight(Frost.surface(0xFFF0F0F0.toInt(), dark = false)))
        assertFalse(Frost.isLight(Frost.surface(0xFF1A3B37.toInt(), dark = false)))
        assertEquals(0xFF808080.toInt(), Frost.mix(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f + 0.5f / 255f))
    }
}
