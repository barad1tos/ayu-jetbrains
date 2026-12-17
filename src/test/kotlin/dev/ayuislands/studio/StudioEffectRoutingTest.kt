package dev.ayuislands.studio

import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.ApplyCandidate
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FactoryRecipe
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldOrigin
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.SourcePresence
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioIntegrationSelection
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.StudioAcceptancePlanner
import dev.ayuislands.studio.session.StudioApplyCandidate
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioEffectPolicy
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioGlowEditing
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StudioEffectRoutingTest {
    @Test
    fun `applying a starter profile routes every appearance section in order`() {
        val document = catalogTestDocument()
        val session = journalRecord(document)
        val profile = document.catalog.single { it.id == FactoryRecipe.NEON.id }
        val selection = StudioDraftPolicy.select(session.work, profile, DraftId("neon"), document.currents.global)

        val route = plan(document, session.copy(work = selection))

        assertEquals(
            listOf(EffectOwner.ACCENT, EffectOwner.FONT, EffectOwner.SYNTAX, EffectOwner.VCS, EffectOwner.GLOW),
            route.owners.toList(),
        )
        assertEquals(StudioIntegrationSelection(), route.integrations)
    }

    @Test
    fun `editing one font setting routes only the font owner`() {
        val document = catalogTestDocument()
        val session = journalRecord(document)
        val draft = session.work.drafts.single()
        val fontToggle = toggled(draft.appearance.font, "fontPresetEnabled")
        val address = FieldAddress(fontToggle.before.key)
        val edited = StudioDraftPolicy.edit(draft, address, FieldValue.Present(fontToggle.after.value))

        val route = plan(document, session.copy(work = session.work.copy(drafts = StudioList(listOf(edited)))))

        assertEquals(listOf(EffectOwner.FONT), route.owners.toList())
    }

    @Test
    fun `a shared system accent override reapplies Accent without rearming integrations`() {
        val document = catalogTestDocument()
        val policy = SharedIntent.SystemPolicy(document.shared.systemAccentPolicy, SystemAccentPolicy.FORCE_OFF)

        val route = plan(document, withShared(document, listOf(policy)))

        assertEquals(listOf(EffectOwner.ACCENT), route.owners.toList())
        assertEquals(StudioIntegrationSelection(), route.integrations)
    }

    @Test
    fun `enabling system appearance sync routes theme and dependent effects in order`() {
        val document = catalogTestDocument()
        val followAppearance = enabled(document.shared.system, "followSystemAppearance")

        val route = plan(document, withShared(document, listOf(followAppearance)))

        assertTrue(route.syncAppearance)
        assertEquals(listOf(EffectOwner.SYSTEM, EffectOwner.ACCENT, EffectOwner.GLOW), route.owners.toList())
        assertEquals(listOf(GlowDependency.ACCENT, GlowDependency.AVAILABILITY), route.glow.dependencies.toList())
    }

    @Test
    fun `changing the theme reapplies the accepted appearance without submitting appearance edits`() {
        val sample = catalogTestDocument()
        val current = sample.currents.global
        val appearance = current.appearance
        val fontEnabled = enabled(appearance.font, "fontPresetEnabled").after
        val fontRecords = appearance.font.records.map { if (it.key == fontEnabled.key) fontEnabled else it }
        val font = appearance.font.copy(records = StudioList(fontRecords))
        val choice = StudioThemeChoice("Ayu Mirage", "Ayu Dark")
        val system = sample.shared.system
        val previous = system.records.single { it.key.name == "lastDarkAppearanceTheme" }
        val saved = previous.copy(value = RawValue.Text(choice.selected), origin = FieldOrigin(SourcePresence.VALUE))
        val systemRecords = system.records.map { if (it.key == saved.key) saved else it }
        val remembered = system.copy(records = StudioList(systemRecords))
        val document =
            sample.copy(
                currents = sample.currents.copy(global = current.copy(appearance = appearance.copy(font = font))),
                shared = sample.shared.copy(system = remembered),
            )
        val session = withShared(document, listOf(SharedIntent.Field(saved, saved)))
        val target = TargetObservation(session.target, 1, TargetPresence.ACTIVE)
        val request = ApplyRequest(session, 1, ApplyOrigin.QUICK_SWITCHER, themeChoice = choice)
        val context = ApplyContext(AcceptanceObservation(AuthorityStatus.READY, target), StudioList(emptyList()))
        val applied =
            assertIs<AcceptancePlan.Commit>(
                StudioAcceptancePlanner.plan(request, document, context, EffectObservation(1), UUID.randomUUID()),
            )

        assertEquals(
            listOf(
                EffectOwner.SYSTEM,
                EffectOwner.ACCENT,
                EffectOwner.FONT,
                EffectOwner.SYNTAX,
                EffectOwner.VCS,
                EffectOwner.GLOW,
            ),
            applied.route.owners.toList(),
        )
        assertEquals(choice, applied.route.themeChoice)
        assertFalse(applied.route.syncAppearance)
        assertEquals(
            listOf(GlowDependency.ACCENT, GlowDependency.AVAILABILITY),
            applied.route.glow.dependencies
                .toList(),
        )
        assertTrue(
            applied.route.glow.fields
                .isEmpty(),
        )
        assertEquals(StudioIntegrationSelection(), applied.route.integrations)
        assertEquals(document.currents, applied.document.currents)
        assertEquals(document.shared, applied.document.shared)
    }

    @Test
    fun `Ignore colors select Syntax and only a new integration enable rearms Accent`() {
        val document = catalogTestDocument().withPlugin("ignorePluginSyntaxColorsEnabled", false)
        val before = document.withPlugin("cgpIntegrationEnabled", false)
        val edits =
            listOf(
                enabled(before.shared.plugins, "ignorePluginSyntaxColorsEnabled"),
                enabled(before.shared.plugins, "cgpIntegrationEnabled"),
            )
        val session = withShared(before, edits)
        val together = plan(before, session)
        assertEquals(listOf(EffectOwner.ACCENT, EffectOwner.SYNTAX), together.owners.toList())
        assertEquals(StudioIntegrationSelection(enablesCodeGlance = true), together.integrations)

        val alreadyEnabled = before.withPlugin("cgpIntegrationEnabled", true)
        val remaining = plan(alreadyEnabled, session)
        assertEquals(listOf(EffectOwner.SYNTAX), remaining.owners.toList())
        assertEquals(StudioIntegrationSelection(), remaining.integrations)
    }

    @Test
    fun `an external integration gate never rearms the main integration`() {
        val document = catalogTestDocument().withPlugin("irIntegrationEnabled", true)
        val before = document.withPlugin("externalThemeIndentRainbowEnabled", false)
        val change = enabled(before.shared.plugins, "externalThemeIndentRainbowEnabled")
        val route = plan(before, withShared(before, listOf(change)))
        assertEquals(listOf(EffectOwner.ACCENT), route.owners.toList())
        assertEquals(StudioIntegrationSelection(), route.integrations)
    }

    @Test
    fun `workspace writes only changed values and skips a field already accepted elsewhere`() {
        val document = catalogTestDocument()
        val fields = document.shared.workspace
        val horizontal = toggled(fields, "hideEditorHScrollbar")
        val vertical = toggled(fields, "hideEditorVScrollbar")
        val latestFields =
            fields.copy(
                records =
                    StudioList(
                        fields.records.map {
                            if (it.key ==
                                vertical.before.key
                            ) {
                                vertical.after
                            } else {
                                it
                            }
                        },
                    ),
            )
        val latest = document.copy(shared = document.shared.copy(workspace = latestFields))
        val route = plan(latest, withShared(document, listOf(horizontal, vertical)))

        assertEquals(listOf(EffectOwner.WORKSPACE), route.owners.toList())
        assertEquals(listOf(FieldAddress(horizontal.before.key)), route.workspace.toList())
    }

    @Test
    fun `Glow width updates only Accent geometry when the selected tab mode uses sync`() {
        val initial = catalogTestDocument()
        val draft = journalRecord(initial).work.drafts.single()
        val enabled = StudioGlowEditing.edit(draft, StudioGlowEdit.Enable(true))
        val synced = StudioElementEditing.syncGlowWidth(enabled, enabled = true)
        val width = StudioGlowEditing.edit(synced, StudioGlowEdit.Width(12))
        for (mode in listOf(GlowTabMode.MINIMAL, GlowTabMode.OFF)) {
            val appearance = StudioElementEditing.selectTabMode(width, mode).appearance
            val current = initial.currents.global.copy(appearance = appearance)
            val document = initial.copy(currents = initial.currents.copy(global = current))
            val session = journalRecord(document)
            val resized = StudioGlowEditing.edit(session.work.drafts.single(), StudioGlowEdit.Width(16))
            val route = plan(document, session.copy(work = session.work.copy(drafts = StudioList(listOf(resized)))))

            val geometryChanges = mode == GlowTabMode.MINIMAL
            val owners = if (geometryChanges) listOf(EffectOwner.ACCENT, EffectOwner.GLOW) else listOf(EffectOwner.GLOW)
            assertEquals(owners, route.owners.toList())
            assertEquals(geometryChanges, route.accentGeometryOnly)
            assertTrue(route.glow.dependencies.isEmpty())
        }
    }

    @Test
    fun `inactive project preference can be accepted without running any effects`() {
        val initial = catalogTestDocument()
        val target = StudioTarget.Project(StudioProjectKey("background"))
        val project = StudioProjectRecord(target.key, "Background", initial.currents.global)
        val document = initial.copy(currents = initial.currents.copy(projects = StudioList(listOf(project))))
        val session = editedJournalRecord(document).copy(target = target)
        val active = plan(document, session)
        assertEquals(listOf(EffectOwner.GLOW), active.owners.toList())
        assertTrue(active.glow.fields.isNotEmpty())

        val inactive = plan(document, session, TargetPresence.INACTIVE)
        assertTrue(inactive.owners.isEmpty())
        assertTrue(inactive.glow.fields.isEmpty())
    }

    private fun plan(
        document: StudioDocument,
        session: StudioSessionRecord,
        presence: TargetPresence = TargetPresence.ACTIVE,
    ) = run {
        val target = TargetObservation(session.target, 1, presence)
        val context = ApplyContext(AcceptanceObservation(AuthorityStatus.READY, target), StudioList(emptyList()))
        val candidate =
            assertIs<ApplyCandidate.Ready>(StudioApplyCandidate.plan(ApplyRequest(session, 1), document, context))
        StudioEffectPolicy.route(document, candidate, target)
    }

    private fun withShared(
        document: StudioDocument,
        edits: List<SharedIntent>,
    ): StudioSessionRecord {
        val session = journalRecord(document)
        return session.copy(work = session.work.copy(shared = StudioList(edits)))
    }

    private fun enabled(
        fields: StudioFields,
        name: String,
    ): SharedIntent.Field =
        fields.records.single { it.key.name == name }.let {
            SharedIntent.Field(
                it,
                it.copy(value = RawValue.BooleanValue(true), origin = FieldOrigin(SourcePresence.VALUE)),
            )
        }

    private fun toggled(
        fields: StudioFields,
        name: String,
    ): SharedIntent.Field =
        fields.records.single { it.key.name == name }.let {
            val value = it.value as RawValue.BooleanValue
            SharedIntent.Field(it, it.copy(value = RawValue.BooleanValue(!value.value)))
        }

    private fun StudioDocument.withPlugin(
        name: String,
        value: Boolean,
    ): StudioDocument {
        val fields = shared.plugins
        val changed =
            fields.records.map {
                if (it.key.name ==
                    name
                ) {
                    it.copy(value = RawValue.BooleanValue(value))
                } else {
                    it
                }
            }
        return copy(shared = shared.copy(plugins = fields.copy(records = StudioList(changed))))
    }
}
