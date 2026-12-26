package dev.ayuislands.settings

import io.mockk.unmockkAll
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Decay-model locks for [SettingsBadges]: seeing is acknowledging, fresh
 * installs are exempt, the registry bounds the persisted set, and the
 * independent lifetime caps retire only the anchors that are due.
 */
class SettingsBadgesTest {
    @AfterTest
    fun tearDown() {
        unmockkAll()
        SettingsBadges.clearSessionWiring()
    }

    private fun updatedState(): AyuIslandsState = AyuIslandsState().apply { lastSeenVersion = "2.8.0" }

    @Test
    fun `fresh install has nothing pending even with an empty acknowledged set`() {
        val state = AyuIslandsState()

        assertTrue(SettingsBadges.pendingAnchors(state).isEmpty())
    }

    @Test
    fun `updated install pends every registry anchor until acknowledged`() {
        val state = updatedState()

        assertEquals(
            SettingsBadges.registry.map { it.id },
            SettingsBadges.pendingAnchors(state).map { it.id },
        )
    }

    @Test
    fun `chaotic routing remains pending after the waveform badge was acknowledged`() {
        val anchorId = "glow-chaotic-routing"
        val state = updatedState()
        state.acknowledgedSettingsBadges.addAll(
            SettingsBadges.registry.map { it.id }.filterNot { it == anchorId },
        )

        assertTrue(SettingsBadges.isPending(state, anchorId))
        assertEquals(
            "Chaotic waveform routing",
            SettingsBadges.registry.single { it.id == anchorId }.title,
        )
    }

    @Test
    fun `tab visit retires a direct anchor only after its row becomes visible`() {
        val anchorId = "glow-chaotic-routing"
        val state = updatedState()
        var isRowVisible = false
        SettingsBadges.registerAnchorVisible(anchorId) { isRowVisible }

        SettingsBadges.acknowledgeTab(state, "Glow")

        assertTrue(SettingsBadges.isPending(state, anchorId))

        isRowVisible = true
        SettingsBadges.acknowledgeTab(state, "Glow")

        assertFalse(SettingsBadges.isPending(state, anchorId))
    }

    @Test
    fun `acknowledging a tab retires its directly visible anchors only`() {
        val state = updatedState()

        SettingsBadges.acknowledgeTab(state, "Plugins")

        assertFalse(SettingsBadges.isPending(state, "chrome-tint-external-themes"))
        assertTrue(SettingsBadges.isPending(state, "glow-placement"))
        assertTrue(SettingsBadges.isPending(state, "accent-from-project-icon"))
    }

    @Test
    fun `a tab visit does not retire an anchor hidden behind a collapsed group`() {
        val state = updatedState()
        SettingsBadges.registerGroupExpanded("accent-from-project-icon") { false }

        SettingsBadges.acknowledgeTab(state, "Accent")

        assertTrue(
            SettingsBadges.isPending(state, "accent-from-project-icon"),
            "a collapsed spoiler hides its anchor — visiting the tab must not count as seeing it",
        )
    }

    @Test
    fun `a tab visit retires a grouped anchor whose group is expanded`() {
        val state = updatedState()
        SettingsBadges.registerGroupExpanded("accent-from-project-icon") { true }

        SettingsBadges.acknowledgeTab(state, "Accent")

        assertFalse(SettingsBadges.isPending(state, "accent-from-project-icon"))
    }

    @Test
    fun `a tab visit retires a grouped anchor when its group never got built`() {
        // Stub tab or hidden section: no supplier registered — the spoiler
        // cannot gate the anchor, so the badge must not become unreachable.
        val state = updatedState()

        SettingsBadges.acknowledgeTab(state, "Accent")

        assertFalse(SettingsBadges.isPending(state, "accent-from-project-icon"))
    }

    @Test
    fun `clearing session wiring drops suppliers and the refresh hook`() {
        val state = updatedState()
        var refreshed = false
        SettingsBadges.registerGroupExpanded("accent-from-project-icon") { false }
        SettingsBadges.registerAnchorVisible("glow-chaotic-routing") { false }
        SettingsBadges.onBadgesChanged = { refreshed = true }

        SettingsBadges.clearSessionWiring()

        SettingsBadges.acknowledgeAnchor(state, "chrome-tint-external-themes")
        assertFalse(refreshed, "cleared refresh hook must not fire for a closed dialog")
        SettingsBadges.acknowledgeTab(state, "Accent")
        assertFalse(
            SettingsBadges.isPending(state, "accent-from-project-icon"),
            "cleared supplier must fall back to visit-acknowledgement",
        )
        SettingsBadges.acknowledgeTab(state, "Glow")
        assertFalse(
            SettingsBadges.isPending(state, "glow-chaotic-routing"),
            "cleared row visibility must fall back to visit-acknowledgement",
        )
    }

    @Test
    fun `acknowledging an anchor directly retires it and fires the refresh hook`() {
        val state = updatedState()
        var refreshed = false
        SettingsBadges.onBadgesChanged = { refreshed = true }

        SettingsBadges.acknowledgeAnchor(state, "accent-from-project-icon")

        assertFalse(SettingsBadges.isPending(state, "accent-from-project-icon"))
        assertTrue(refreshed, "panel-side acknowledgement must refresh the badge view live")
    }

    @Test
    fun `badge edits keep live collections and mark only real changes`() {
        val state = updatedState()
        val acknowledgements = state.acknowledgedSettingsBadges
        val deadlines = state.settingsBadgeDeadlines
        val initial = state.modificationCount

        SettingsBadges.acknowledgeAnchor(state, "glow-placement")
        assertEquals(initial + 1, state.modificationCount)
        assertTrue("glow-placement" in acknowledgements)
        SettingsBadges.acknowledgeAnchor(state, "glow-placement")
        assertEquals(initial + 1, state.modificationCount)

        deadlines["future"] = "  raw  "
        SettingsBadges.armExpiry(state, nowMs = 100L)
        val armed = state.modificationCount
        assertTrue("glow-waveform" in deadlines)
        SettingsBadges.armExpiry(state, nowMs = 200L)
        assertEquals(armed, state.modificationCount)
        SettingsBadges.acknowledgeAnchor(state, "glow-waveform")

        assertTrue(state.modificationCount > armed)
        assertSame(acknowledgements, state.acknowledgedSettingsBadges)
        assertSame(deadlines, state.settingsBadgeDeadlines)
        assertTrue("glow-waveform" in acknowledgements)
        assertFalse("glow-waveform" in deadlines)
        assertEquals("  raw  ", deadlines["future"])
    }

    @Test
    fun `seeding acknowledges everything`() {
        val state = updatedState()

        SettingsBadges.seedAllAcknowledged(state)

        assertTrue(SettingsBadges.pendingAnchors(state).isEmpty())
    }

    @Test
    fun `pruning drops ids that left the registry`() {
        val state = updatedState()
        state.acknowledgedSettingsBadges.add("retired-feature-id")
        state.acknowledgedSettingsBadges.add("glow-placement")

        SettingsBadges.pruneStaleIds(state)

        assertEquals(setOf("glow-placement"), state.acknowledgedSettingsBadges.toSet())
    }

    @Test
    fun `expiry cap acknowledges everything pending once due`() {
        val state = updatedState()

        SettingsBadges.armExpiry(state, nowMs = 1_000L)
        assertEquals(
            SettingsBadges.registry.associate { it.id to (1_000L + SettingsBadges.BADGE_LIFETIME_MS).toString() },
            state.settingsBadgeDeadlines,
        )

        SettingsBadges.expireIfDue(state, nowMs = 1_000L + SettingsBadges.BADGE_LIFETIME_MS - 1)
        assertTrue(SettingsBadges.pendingAnchors(state).isNotEmpty(), "cap must not fire early")

        SettingsBadges.expireIfDue(state, nowMs = 1_000L + SettingsBadges.BADGE_LIFETIME_MS)
        assertTrue(SettingsBadges.pendingAnchors(state).isEmpty())
        assertTrue(state.settingsBadgeDeadlines.isEmpty())
    }

    @Test
    fun `expiry does not arm when nothing is pending`() {
        val state = updatedState()
        SettingsBadges.seedAllAcknowledged(state)

        SettingsBadges.armExpiry(state, nowMs = 5L)

        assertTrue(state.settingsBadgeDeadlines.isEmpty())
    }

    @Test
    fun `arming again preserves an existing badge deadline`() {
        val state = updatedState()

        SettingsBadges.armExpiry(state, nowMs = 1_000L)
        val originalDeadlines = state.settingsBadgeDeadlines.toMap()

        SettingsBadges.armExpiry(state, nowMs = 2_000L)

        assertEquals(originalDeadlines, state.settingsBadgeDeadlines)
    }

    @Test
    fun `expiry retires only anchors whose own deadlines are due`() {
        val overdueId = "glow-placement"
        val activeId = "glow-waveform"
        val state = updatedState()
        state.acknowledgedSettingsBadges.addAll(
            SettingsBadges.registry.map { it.id }.filterNot { it == overdueId || it == activeId },
        )
        state.settingsBadgeDeadlines[overdueId] = "100"
        state.settingsBadgeDeadlines[activeId] = "200"

        SettingsBadges.expireIfDue(state, nowMs = 150L)

        assertFalse(SettingsBadges.isPending(state, overdueId))
        assertTrue(SettingsBadges.isPending(state, activeId))
        assertEquals("200", state.settingsBadgeDeadlines[activeId])
    }

    @Test
    fun `legacy shared expiry migrates without extending pending badges`() {
        val legacyId = "glow-placement"
        val mappedId = "glow-waveform"
        val state = updatedState()
        state.acknowledgedSettingsBadges.addAll(
            SettingsBadges.registry.map { it.id }.filterNot { it == legacyId || it == mappedId },
        )
        state.settingsBadgesExpireAtMs = 150L
        state.settingsBadgeDeadlines[mappedId] = "200"

        SettingsBadges.expireIfDue(state, nowMs = 100L)

        assertEquals(0L, state.settingsBadgesExpireAtMs)
        assertEquals("150", state.settingsBadgeDeadlines[legacyId])
        assertEquals("200", state.settingsBadgeDeadlines[mappedId])
    }

    @Test
    fun `invalid far future deadline retires the badge`() {
        val anchorId = "glow-placement"
        val nowMs = 100L
        val state = updatedState()
        state.acknowledgedSettingsBadges.addAll(SettingsBadges.registry.map { it.id }.filterNot { it == anchorId })
        state.settingsBadgeDeadlines[anchorId] = (nowMs + SettingsBadges.BADGE_LIFETIME_MS + 1).toString()

        SettingsBadges.expireIfDue(state, nowMs)

        assertFalse(SettingsBadges.isPending(state, anchorId))
        assertFalse(state.settingsBadgeDeadlines.containsKey(anchorId))
    }
}
