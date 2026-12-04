package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.CgpViewport
import dev.ayuislands.accent.ExternalAccentSource
import dev.ayuislands.indent.IndentPreset
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.studio.model.AcceptanceChoices
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.FieldOrigin
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.OpaqueRecord
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedPreferences
import dev.ayuislands.studio.model.SourcePresence
import dev.ayuislands.studio.model.StudioBytes
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFieldCatalog
import dev.ayuislands.studio.model.StudioFieldOwner
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioCodeGlanceOwnership
import dev.ayuislands.studio.session.StudioIndentRainbowOwnership
import dev.ayuislands.studio.session.StudioIntegrationClaim
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioSharedMerge
import dev.ayuislands.studio.session.codeGlanceViewport
import dev.ayuislands.studio.session.indentRainbowPalette
import dev.ayuislands.studio.session.planCodeGlance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioPluginsEditingTest {
    @Test
    fun `CodeGlance permission keeps external and global choices separate`() {
        val enabled =
            fields(
                "cgpIntegrationEnabled" to boolean(true),
                "externalThemeEnhancementsEnabled" to boolean(true),
                "externalThemeCodeGlanceProEnabled" to boolean(false),
            )
        val accent = "34ABCD"
        val viewport = CgpViewport(accent, accent, 1)
        assertEquals(viewport, StudioPluginsEditing.settings(enabled).codeGlanceViewport(accent, external = false))
        assertNull(StudioPluginsEditing.settings(enabled).codeGlanceViewport(accent, external = true))
        val external =
            assertChanges(
                enabled,
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_CODE_GLANCE, true),
                "externalThemeCodeGlanceProEnabled" to boolean(true),
            )
        assertEquals(viewport, StudioPluginsEditing.settings(external).codeGlanceViewport(accent, external = true))
        val disabled =
            assertChanges(
                external,
                StudioPluginsEdit.Toggle(StudioPluginsToggle.CODE_GLANCE_INTEGRATION, false),
                "cgpIntegrationEnabled" to boolean(false),
            )
        assertNull(StudioPluginsEditing.settings(disabled).codeGlanceViewport(accent, external = true))
    }

    @Test
    fun `CodeGlance recovery restores only a matching viewport and preserves a partial legacy baseline`() {
        val runtime = catalogTestDocument().runtime
        val original = CgpViewport("", "my border", 7)
        val previous = CgpViewport("34ABCD", "34ABCD", 1)
        val pending = StudioIntegrationClaim(true, IntegrationOwnership.RECOVERY_PENDING, original, previous)
        val saved = StudioCodeGlanceOwnership.publish(runtime, pending)
        val restoredClaim = StudioCodeGlanceOwnership.read(saved)
        assertEquals(pending, restoredClaim)
        val release = assertNotNull(restoredClaim.planCodeGlance(previous, null, explicitEnable = false))
        assertEquals(original, release.target)
        assertEquals(IntegrationOwnership.UNOWNED, release.claim.ownership)

        val manual = previous.copy(border = "manually changed")
        val foreign = assertNotNull(restoredClaim.planCodeGlance(manual, null, explicitEnable = false))
        assertNull(foreign.target)
        assertEquals(IntegrationOwnership.SUSPENDED, foreign.claim.ownership)
        val records =
            saved.legacy.records.map {
                if (it.key.name == "cgpBaseBorder") it.copy(value = RawValue.Null) else it
            }
        val partial = saved.copy(legacy = saved.legacy.copy(records = StudioList(records)))
        val claim = StudioCodeGlanceOwnership.read(partial)
        val suspended = assertNotNull(claim.planCodeGlance(previous, null, explicitEnable = false))
        assertNull(suspended.target)
        val after = StudioCodeGlanceOwnership.publish(partial, suspended.claim)
        val changes =
            partial.legacy.records
                .zip(after.legacy.records)
                .filter { (before, next) -> before != next }
        assertEquals(listOf("cgpOwnership"), changes.map { (before, _) -> before.key.name })
        assertEquals(IntegrationOwnership.SUSPENDED, StudioCodeGlanceOwnership.read(after).ownership)
    }

    @Test
    fun `Indent Rainbow palette follows the variant and explicit external permissions`() {
        val global = "irIntegrationEnabled"
        val external = "externalThemeEnhancementsEnabled"
        val indent = "externalThemeIndentRainbowEnabled"
        val accent = "34ABCD"
        val selected =
            fields(
                global to boolean(true),
                external to boolean(false),
                indent to boolean(false),
                "indentPresetName" to text("CUSTOM"),
                "indentCustomAlpha" to RawValue.Integer(96),
                "irErrorHighlightEnabled" to boolean(true),
            )
        val preferences = StudioPluginsEditing.settings(selected)
        assertNull(preferences.indentRainbowPalette(accent, null))
        val ayu = assertNotNull(preferences.indentRainbowPalette(accent, AyuVariant.DARK))
        assertEquals("CUSTOM", ayu.type)
        assertEquals(11, ayu.colorCount)
        assertEquals("60F26D78", ayu.palette?.substringBefore(", "))
        val externalEnabled =
            assertChanges(
                selected,
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS, true),
                external to boolean(true),
            )
        assertNull(StudioPluginsEditing.settings(externalEnabled).indentRainbowPalette(accent, null))
        val allowed =
            assertChanges(
                externalEnabled,
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_INDENT_RAINBOW, true),
                indent to boolean(true),
            )
        val vendor = assertNotNull(StudioPluginsEditing.settings(allowed).indentRainbowPalette(accent, null))
        assertEquals("60F27983", vendor.palette?.substringBefore(", "))
        val disabled =
            assertChanges(
                allowed,
                StudioPluginsEdit.Toggle(StudioPluginsToggle.INDENT_RAINBOW_INTEGRATION, false),
                global to boolean(false),
            )
        assertNull(StudioPluginsEditing.settings(disabled).indentRainbowPalette(accent, AyuVariant.DARK))
    }

    @Test
    fun `legacy Indent Rainbow choices survive until an explicit enable`() {
        val original = IrPalette("RAINBOW", "user's palette", 5)
        val applied = IrPalette("CUSTOM", "Studio palette", 11)
        val legacy = StudioIndentRainbowOwnership(false, IntegrationOwnership.UNOWNED, null, null)
        val suspended = assertNotNull(legacy.plan(original, applied, explicitEnable = false))
        assertNull(suspended.palette)
        assertEquals(IntegrationOwnership.SUSPENDED, suspended.ownership.ownership)
        assertNull(suspended.ownership.plan(original, applied, explicitEnable = false))
        assertNull(suspended.ownership.plan(original, requested = null, explicitEnable = false))

        val enabled = assertNotNull(suspended.ownership.plan(original, applied, explicitEnable = true))
        assertEquals(applied, enabled.palette)
        val expected = StudioIndentRainbowOwnership(true, IntegrationOwnership.OWNED, original, applied)
        assertEquals(expected, enabled.ownership)
        val edited = applied.copy(palette = "changed outside Ayu")
        val preserved = assertNotNull(enabled.ownership.plan(edited, applied, explicitEnable = false))
        assertNull(preserved.palette)
        assertEquals(IntegrationOwnership.SUSPENDED, preserved.ownership.ownership)
        assertEquals(original, preserved.ownership.base)
    }

    @Test
    fun `reapplying and disabling Indent Rainbow retain the exact original claim`() {
        val initial = catalogTestDocument().runtime
        val original = IrPalette("RAINBOW", null, 5)
        val before = IrPalette("CUSTOM", "Studio palette", 11)
        val desired = before.copy(palette = "new accent")
        val owned = StudioIndentRainbowOwnership(true, IntegrationOwnership.OWNED, original, before)
        val updated = assertNotNull(owned.plan(before, desired, explicitEnable = false))
        assertEquals(original, updated.ownership.base)
        assertEquals(desired, updated.ownership.applied)
        val saved = updated.ownership.publish(initial)
        assertEquals(updated.ownership, StudioIndentRainbowOwnership.read(saved))
        assertEquals(initial.legacy.records.map { it.key }, saved.legacy.records.map { it.key })
        val released = assertNotNull(updated.ownership.plan(desired, requested = null, explicitEnable = false))
        assertEquals(original, released.palette)
        assertEquals(IntegrationOwnership.UNOWNED, released.ownership.ownership)
        assertEquals(released.ownership, StudioIndentRainbowOwnership.read(released.ownership.publish(saved)))

        val pending = owned.copy(ownership = IntegrationOwnership.RECOVERY_PENDING)
        assertFailsWith<IllegalStateException> { pending.plan(before, desired, explicitEnable = false) }
        assertFailsWith<IllegalStateException> { owned.copy(base = null).plan(before, null, explicitEnable = false) }
    }

    @Test
    fun `each Plugins toggle stages just its own field and preserves disabled preferences`() {
        val original = fields()
        assertEquals(StudioPluginsToggle.entries.toSet(), toggles.keys)

        for ((toggle, name) in toggles) {
            val initial = (original.records.single { it.key.name == name }.value as RawValue.BooleanValue).value
            assertEquals(initial, StudioPluginsEditing.settings(original).isEnabled(toggle))
            val changed = assertChanges(original, StudioPluginsEdit.Toggle(toggle, !initial), name to boolean(!initial))
            assertEquals(!initial, StudioPluginsEditing.settings(changed).isEnabled(toggle))
            val restored = assertChanges(changed, StudioPluginsEdit.Toggle(toggle, initial), name to boolean(initial))
            assertEquals(original.records.map { it.value }, restored.records.map { it.value })
        }
    }

    @Test
    fun `mode selection preserves raw fallback and a swatch explicitly chooses Manual`() {
        val original = fields()
        val automatic =
            assertChanges(
                original,
                StudioPluginsEdit.AccentSource(ExternalAccentSource.AUTOMATIC),
                "externalThemeAccentSource" to text("AUTOMATIC"),
            )
        val accent = AccentHex.require("#34AbCd")
        val manual =
            assertChanges(
                automatic,
                StudioPluginsEdit.Accent(accent),
                "externalThemeAccentSource" to text("MANUAL"),
                "externalThemeAccent" to text("#34AbCd"),
            )
        assertChanges(manual, StudioPluginsEdit.Accent(accent))
        assertChanges(
            manual,
            StudioPluginsEdit.Accent(AccentHex.require("#FFCD66")),
            "externalThemeAccent" to text("#FFCD66"),
        )
        assertChanges(
            fields("externalThemeAccent" to text("#34AbCd")),
            StudioPluginsEdit.Accent(accent),
            "externalThemeAccentSource" to text("MANUAL"),
        )
    }

    @Test
    fun `preset and custom alpha are independent explicit edits`() {
        val original = fields()
        val preset =
            assertChanges(
                original,
                StudioPluginsEdit.IndentPresetChoice(IndentPreset.NEON),
                "indentPresetName" to text("NEON"),
            )
        val alpha =
            assertChanges(preset, StudioPluginsEdit.IndentAlpha(117), "indentCustomAlpha" to RawValue.Integer(117))
        assertChanges(alpha, StudioPluginsEdit.IndentPresetChoice(IndentPreset.NEON))
        assertChanges(alpha, StudioPluginsEdit.IndentAlpha(117))
        assertChanges(
            alpha,
            StudioPluginsEdit.IndentPresetChoice(IndentPreset.CUSTOM),
            "indentPresetName" to text("CUSTOM"),
        )
    }

    @Test
    fun `projection reads all owned settings without normalizing unknown null or historical values`() {
        val original = fields()
        val catalog = StudioFieldCatalog.fields.filter { it.owner == StudioFieldOwner.PLUGINS }
        val expectedKeys = catalog.map { LegacyFieldKey(it.source, it.name) }.toSet()
        assertEquals(expectedKeys, original.records.map { it.key }.toSet())

        val view = StudioPluginsEditing.settings(original)
        assertEquals("FUTURE_SOURCE", view.externalAccentSource)
        assertEquals("  #a1B2c3  ", view.externalAccent)
        assertEquals(null, view.indentPreset)
        assertEquals(310, view.indentAlpha)

        val future = StudioPluginsEditing.settings(fields("indentPresetName" to text("FUTURE_PRESET")))
        assertEquals("FUTURE_PRESET", future.indentPreset)
        val missing =
            StudioPluginsEditing.settings(
                fields("externalThemeAccentSource" to RawValue.Null, "externalThemeAccent" to RawValue.Null),
            )
        assertEquals(null, missing.externalAccentSource)
        assertEquals(null, missing.externalAccent)
    }

    @Test
    fun `same toggle and source choices retain the original lexemes`() {
        val original = fields("externalThemeAccentSource" to text("AUTOMATIC"))
        assertChanges(original, StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_GLOW, true))
        assertChanges(original, StudioPluginsEdit.AccentSource(ExternalAccentSource.AUTOMATIC))
    }

    private fun assertChanges(
        original: StudioFields,
        edit: StudioPluginsEdit,
        vararg expectedChanges: Pair<String, RawValue>,
    ): StudioFields {
        val expected = expectedChanges.toMap()
        val edits = StudioPluginsEditing.edits(original, edit)
        assertEquals(expected, edits.associate { it.after.key.name to it.after.value })
        assertEquals(expected.size, edits.size)
        for ((before, after) in edits) {
            assertEquals(original.records.single { it.key == before.key }, before)
            assertEquals(before.key, after.key)
        }
        val empty = StudioFields(StudioList(emptyList()))
        val shared = SharedPreferences(original, empty, empty, empty, SystemAccentPolicy.BY_PROFILE)
        val review = mutableListOf<AcceptanceReview>()
        val accepted = StudioSharedMerge.merge(shared, edits, AcceptanceChoices(), review)
        val expectedRecords =
            original.records.map { record ->
                val value = expected[record.key.name] ?: return@map record
                record.copy(value = value, origin = FieldOrigin(SourcePresence.VALUE))
            }
        assertTrue(review.isEmpty())
        assertEquals(shared.copy(plugins = original.copy(records = StudioList(expectedRecords))), accepted)
        return accepted.plugins
    }

    private fun fields(vararg overrides: Pair<String, RawValue>): StudioFields {
        val values =
            linkedMapOf(
                "externalThemeEnhancementsEnabled" to boolean(false),
                "externalThemeQuickSwitcherEnabled" to boolean(true),
                "externalThemeGlowEnabled" to boolean(true),
                "externalThemeCodeGlanceProEnabled" to boolean(true),
                "externalThemeIndentRainbowEnabled" to boolean(false),
                "externalThemeChromeTintEnabled" to boolean(false),
                "externalThemeAccentOverrideEnabled" to boolean(true),
                "cgpIntegrationEnabled" to boolean(false),
                "irIntegrationEnabled" to boolean(true),
                "irErrorHighlightEnabled" to boolean(false),
                "ignorePluginSyntaxColorsEnabled" to boolean(true),
                "externalThemeAccentSource" to text("FUTURE_SOURCE"),
                "externalThemeAccent" to text("  #a1B2c3  "),
                "indentPresetName" to RawValue.Null,
                "indentCustomAlpha" to RawValue.Integer(310),
            ).apply { putAll(overrides) }
        val records =
            values.map { (name, value) ->
                val origin = if (value == RawValue.Null) SourcePresence.NULL else SourcePresence.VALUE
                StudioField(
                    LegacyFieldKey(LegacyStore.SETTINGS, name),
                    value,
                    FieldOrigin(origin, StudioBytes("legacy bytes for $name".encodeToByteArray())),
                )
            }
        return StudioFields(
            StudioList(records),
            StudioList(listOf(OpaqueRecord("future-plugin", StudioBytes(byteArrayOf(0, 7, -1, 4))))),
        )
    }

    private fun boolean(value: Boolean): RawValue = RawValue.BooleanValue(value)

    private fun text(value: String): RawValue = RawValue.Text(value)

    private companion object {
        val toggles =
            mapOf(
                StudioPluginsToggle.EXTERNAL_ENHANCEMENTS to "externalThemeEnhancementsEnabled",
                StudioPluginsToggle.EXTERNAL_QUICK_SWITCHER to "externalThemeQuickSwitcherEnabled",
                StudioPluginsToggle.EXTERNAL_GLOW to "externalThemeGlowEnabled",
                StudioPluginsToggle.EXTERNAL_CODE_GLANCE to "externalThemeCodeGlanceProEnabled",
                StudioPluginsToggle.EXTERNAL_INDENT_RAINBOW to "externalThemeIndentRainbowEnabled",
                StudioPluginsToggle.EXTERNAL_CHROME_TINT to "externalThemeChromeTintEnabled",
                StudioPluginsToggle.OVERRIDE_NATIVE_ACCENT to "externalThemeAccentOverrideEnabled",
                StudioPluginsToggle.CODE_GLANCE_INTEGRATION to "cgpIntegrationEnabled",
                StudioPluginsToggle.INDENT_RAINBOW_INTEGRATION to "irIntegrationEnabled",
                StudioPluginsToggle.INDENT_ERRORS to "irErrorHighlightEnabled",
                StudioPluginsToggle.IGNORE_SYNTAX_COLORS to "ignorePluginSyntaxColorsEnabled",
            )
    }
}
