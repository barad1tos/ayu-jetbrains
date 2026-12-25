package dev.ayuislands.glow

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.settings.GlowSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlowRuntimeSourceTest {
    @Test
    fun `Glow stays disabled while the settings store is being opened`() {
        val source = GlowRuntimeSource()
        val editor = GlowIsland.EDITOR.id
        val render = source.render()
        val selected = AccentHex.unsafeOf("#547EAE")

        assertFalse(source.isLicensed(null))
        assertNull(source.context(null))
        assertFalse(render.settings.enabled)
        assertFalse(render.externalAllowed)
        assertNull(source.keystrokeAnimation())
        assertEquals(GlowAnimation.NONE, source.animation())
        assertFalse(source.enabledIslands()(editor))
        assertFalse(source.isIslandEnabled(editor))
        assertEquals(WaveformConfig(), source.waveform())
        assertEquals(AyuVariant.MIRAGE.defaultAccent, render.accentHex(AccentContext.External, null))
        assertEquals(selected.value, render.accentHex(AccentContext.External, selected))
    }

    @Test
    fun `confirmed Glow settings retain the selected animation when disabled`() {
        val source = GlowRuntimeSource()
        val editor = GlowIsland.EDITOR.id
        val terminal = GlowIsland.TERMINAL.id
        val selected = AccentHex.unsafeOf("#547EAE")
        val confirmed = AccentHex.unsafeOf("#6EAA55")
        val settings =
            GlowSettings(
                enabled = true,
                animation = GlowAnimation.PULSE,
                islandToggles = mapOf(editor to true),
                waveformAmplitude = 31,
            )
        val input =
            GlowRuntimeInput(
                settings,
                externalAllowed = true,
                accent = { context -> confirmed.takeIf { context is AccentContext.Ayu } },
                isLicensed = { true },
            )
        source.readAccepted = { input }

        assertTrue(source.isLicensed(input))
        assertFalse(source.isLicensed(input.copy(isLicensed = { false })))
        assertEquals(GlowAnimation.PULSE, source.keystrokeAnimation())
        assertTrue(source.enabledIslands()(editor))
        assertFalse(source.enabledIslands()(terminal))
        assertTrue(source.isIslandEnabled(editor))
        assertFalse(source.isIslandEnabled(terminal))
        assertEquals(settings.waveformConfig(), source.waveform())
        assertEquals(confirmed.value, source.render().accentHex(AccentContext.Ayu(AyuVariant.MIRAGE), selected))
        assertEquals(selected.value, source.render().accentHex(AccentContext.External, selected))

        source.readAccepted = { input.copy(settings = settings.copy(enabled = false)) }

        assertNull(source.keystrokeAnimation())
        assertEquals(GlowAnimation.PULSE, source.animation())
        assertEquals(settings.waveformConfig(), source.waveform())
    }
}
