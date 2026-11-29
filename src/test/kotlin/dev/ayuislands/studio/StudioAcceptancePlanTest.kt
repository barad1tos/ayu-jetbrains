package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.FullIntervalReason
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.planRotationAppointment
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceChoices
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftTracking
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldResolution
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.SessionAvailability
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.DecodeResult
import dev.ayuislands.studio.persistence.StudioStateCodec
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAcceptancePlanner
import dev.ayuislands.studio.session.StudioApplyCandidate
import dev.ayuislands.studio.session.StudioCatalogPolicy
import dev.ayuislands.studio.session.StudioDraftPolicy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioAcceptancePlanTest {
    @Test
    fun `clean Apply has no durable operation`() {
        val latest = catalogTestDocument()
        assertEquals(AcceptancePlan.NoChanges, plan(latest, journalRecord(latest)))
    }

    @Test
    fun `one prepared snapshot advances Current shared settings and the submitting draft together`() {
        val original = catalogTestDocument()
        val edited = editedJournalRecord(original)
        val field =
            original.shared.workspace.records
                .single { it.key.name == "hideEditorVScrollbar" }
        val after = field.copy(value = RawValue.BooleanValue(!(field.value as RawValue.BooleanValue).value))
        val session =
            edited.copy(
                work = edited.work.copy(shared = StudioList(listOf(SharedIntent.Field(field, after)))),
            )
        val recovery = edited.copy(id = "other", availability = SessionAvailability.RECOVERED)
        val latest = original.copy(sessions = StudioList(listOf(recovery, session)))

        val accepted = assertIs<AcceptancePlan.Commit>(plan(latest, session))
        assertEquals(latest.header.revision, accepted.lease.documentRevision)
        assertEquals(latest.header.revision + 1, accepted.document.header.revision)
        assertEquals(transaction.toString(), accepted.document.header.transactionId)
        assertEquals(listOf(EffectOwner.GLOW, EffectOwner.WORKSPACE), accepted.route.owners)
        assertEquals(session.target, accepted.target)
        assertEquals(recovery, accepted.document.sessions.first())
        val saved = accepted.document.sessions.last()
        assertEquals(session.id, saved.id)
        assertEquals(session.generation + 1, saved.generation)
        assertEquals(accepted.document.header.revision, saved.baseDocumentRevision)
        assertFalse(StudioApplyCandidate.hasPending(saved.work))
        assertEquals(
            after.value,
            accepted.document.shared.workspace.records
                .single { it.key == field.key }
                .value,
        )
        val current = accepted.document.currents.global
        assertEquals(
            edited.work.drafts
                .single()
                .appearance.glow,
            current.appearance.glow,
        )
        assertEquals(
            current,
            saved.work.drafts
                .single()
                .base,
        )
        assertEquals(
            current.appearance,
            saved.work.drafts
                .single()
                .appearance,
        )
        val decoded = assertIs<DecodeResult.Ready>(StudioStateCodec.decode(StudioStateCodec.encode(accepted.document)))
        assertEquals(accepted.document, decoded.document)
    }

    @Test
    fun `saving a hidden draft clears its edits without activating it or touching untouched drafts`() {
        val opened = catalogTestDocument()
        val current = journalRecord(opened)
        val hidden =
            editedJournalRecord(opened)
                .work.drafts
                .single()
                .copy(id = DraftId("hidden"))
        val acceptedElsewhere = opened.currents.global.copy(appearance = hidden.appearance, revision = 1)
        val latest = opened.copy(currents = opened.currents.copy(global = acceptedElsewhere))
        val untouched =
            current.work.drafts
                .single()
                .copy(id = DraftId("untouched"))
        val work = current.work.copy(drafts = StudioList(listOf(hidden, current.work.drafts.single(), untouched)))
        val command = CatalogCommand.Create(hidden.id, ProfileId("saved"), "Saved appearance")
        val staged = assertIs<CatalogStage.Staged>(StudioCatalogPolicy.stage(latest, work, command)).work
        val session = current.copy(work = staged)

        val accepted = assertIs<AcceptancePlan.Commit>(plan(latest, session))
        assertEquals(latest.currents, accepted.document.currents)
        assertEquals(
            hidden.appearance,
            accepted.document.catalog
                .last()
                .appearance,
        )
        assertTrue(accepted.route.owners.isEmpty())
        assertNull(accepted.rotation?.resume)
        val finalized =
            accepted.document.sessions
                .single()
                .work
        assertEquals(work.selected, finalized.selected)
        assertEquals(work.drafts.map { it.id }, finalized.drafts.map { it.id })
        assertFalse(StudioApplyCandidate.hasPending(finalized))
        assertFalse(StudioDraftPolicy.isDirty(finalized.drafts.first()))
        assertEquals(DraftTracking(hidden.appearance), finalized.drafts.first().tracking)
        assertEquals(hidden.appearance, finalized.drafts.first().appearance)
        assertEquals(current.work.drafts.single(), finalized.drafts.single { it.id == finalized.selected })
        assertEquals(untouched, finalized.drafts.last())
    }

    @Test
    fun `a reverted rotation edit does not tag a later workspace Apply`() {
        val latest = catalogTestDocument()
        val current = journalRecord(latest)
        val draft = current.work.drafts.single()
        val key = LegacyFieldKey(LegacyStore.SETTINGS, "accentRotationEnabled")
        val rotation =
            draft.appearance.accent.records
                .single { it.key == key }
                .value as RawValue.BooleanValue
        val address = FieldAddress(key)
        val changed =
            StudioDraftPolicy.edit(
                draft,
                address,
                FieldValue.Present(RawValue.BooleanValue(!rotation.value)),
                RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
            )
        val reverted = StudioDraftPolicy.edit(changed, address, FieldValue.Present(rotation))
        assertFalse(StudioDraftPolicy.isDirty(reverted))
        val width =
            latest.shared.workspace.records
                .single { it.key.name == "hideEditorVScrollbar" }
        val after = width.copy(value = RawValue.BooleanValue(!(width.value as RawValue.BooleanValue).value))
        val work =
            current.work.copy(
                drafts = StudioList(listOf(reverted)),
                shared = StudioList(listOf(SharedIntent.Field(width, after))),
            )

        val accepted = assertIs<AcceptancePlan.Commit>(plan(latest, current.copy(work = work)))
        assertNull(accepted.rotation?.resume)
        assertEquals(listOf(EffectOwner.WORKSPACE), accepted.route.owners)
    }

    @Test
    fun `choosing the same appearance as a full profile is not a local rotation rebind`() {
        val latest = catalogTestDocument()
        val session = journalRecord(latest)
        val work =
            StudioDraftPolicy.select(session.work, latest.catalog.last(), DraftId("activate"), latest.currents.global)
        val accepted = assertIs<AcceptancePlan.Commit>(plan(latest, session.copy(work = work)))

        assertIs<RotationResumePlan.Off>(accepted.rotation?.resume)
        assertEquals(latest.currents.global.revision + 1, accepted.document.currents.global.revision)
        assertEquals(latest.runtime, accepted.document.runtime)
    }

    @Test
    fun `an inactive project can save Glow without rebinding the outgoing rotation owner`() {
        val initial = catalogTestDocument()
        val target = StudioTarget.Project(StudioProjectKey("background"))
        val project = StudioProjectRecord(target.key, "Background", initial.currents.global)
        val initialRotation = requireNotNull(initial.runtime.rotation)
        val rotation = initialRotation.copy(owner = RuntimeOwner(target, project.current.revision))
        val latest =
            initial.copy(
                currents = initial.currents.copy(projects = StudioList(listOf(project))),
                runtime = initial.runtime.copy(rotation = rotation),
            )
        val session = editedJournalRecord(latest).copy(target = target)
        val accepted = assertIs<AcceptancePlan.Commit>(plan(latest, session, TargetPresence.INACTIVE))

        assertEquals(
            project.current.revision + 1,
            accepted.document.currents.projects
                .single()
                .current.revision,
        )
        assertTrue(accepted.route.owners.isEmpty())
        assertNull(accepted.rotation?.resume)
        assertEquals(latest.runtime, accepted.document.runtime)
    }

    @Test
    fun `pending review leaves the exact draft and staged work eligible for retry`() {
        val latest = catalogTestDocument()
        val edited = editedJournalRecord(latest)
        val selected =
            journalRecord(latest)
                .work.drafts
                .single()
                .copy(id = DraftId("current"))
        val session =
            edited.copy(
                work = edited.work.copy(drafts = StudioList(edited.work.drafts + selected), selected = selected.id),
            )

        val review = assertIs<AcceptancePlan.Review>(plan(latest, session))
        assertEquals(1, review.items.size)
        assertTrue(StudioApplyCandidate.hasPending(session.work))
        assertTrue(latest.sessions.isEmpty())
    }

    @Test
    fun `keeping the newer swatch during review leaves its rotation output untouched`() {
        val document = catalogTestDocument()
        val base = journalRecord(document).work.drafts.single()
        val saved = AccentHex.unsafeOf("#FFCD66")
        val retained = AccentHex.unsafeOf("#F07178")
        val original = StudioAccentEditing.choose(base, AyuVariant.MIRAGE, saved).appearance
        val current = document.currents.global.copy(appearance = original)
        val start = document.copy(currents = document.currents.copy(global = current))
        val session = journalRecord(start)
        val draft = StudioAccentEditing.choose(session.work.drafts.single(), AyuVariant.MIRAGE, saved, retained)
        val pending = session.copy(work = session.work.copy(drafts = StudioList(listOf(draft))))
        val replacement = AccentHex.unsafeOf("#F28779")
        val coral = StudioAccentEditing.choose(session.work.drafts.single(), AyuVariant.MIRAGE, replacement)
        val accepted = current.copy(appearance = coral.appearance, revision = current.revision + 1)
        val owner = RuntimeOwner(StudioTarget.Global, accepted.revision)
        val output = RotationOutput(owner, AyuVariant.MIRAGE, "#5CCFE6")
        val rotation = RotationRuntimeCheckpoint(owner, 2, 1, 1000, output)
        val latest =
            start.copy(
                currents = start.currents.copy(global = accepted),
                runtime = start.runtime.copy(rotation = rotation),
            )

        val review = assertIs<AcceptancePlan.Review>(plan(latest, pending))
        val conflict = assertIs<AcceptanceReview.Field>(review.items.single()).conflict
        val decision = FieldResolution(conflict, ConflictChoice.KEEP_LATEST)
        val choices = AcceptanceChoices(fields = StudioList(listOf(decision)))
        val result = assertIs<AcceptancePlan.Commit>(plan(latest, pending, choices = choices))

        assertEquals(accepted, result.document.currents.global)
        assertEquals(rotation, result.document.runtime.rotation)
        assertTrue(result.route.owners.isEmpty())
    }

    @Test
    fun `an explicit enable prepares one immediate step from the applied draft`() {
        val latest = catalogTestDocument()
        val enabled = enable(journalRecord(latest))

        val proposal = accept(latest, enabled)

        val rotation = assertIs<RotationResumePlan.Reconcile>(proposal.rotation?.resume)
        assertEquals(RotationResume.ImmediateEnable, rotation.resume)
        assertEquals(availability, rotation.availability)
        assertEquals(latest.runtime, proposal.document.runtime)
    }

    @Test
    fun `a later palette edit preserves the configuration step for an accepted mode change`() {
        val latest = enabledDocument()
        val mode =
            editAccent(
                journalRecord(latest),
                "accentRotationMode",
                RawValue.Text("RANDOM"),
                RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
            )
        val edited =
            editAccent(mode, "mirageAccent", RawValue.Text("#FEDCBA"), RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT)

        val proposal = accept(latest, edited)

        val rotation = assertIs<RotationResumePlan.Reconcile>(proposal.rotation?.resume)
        assertEquals(RotationResume.ImmediateConfiguration, rotation.resume)
        assertEquals(latest.runtime, proposal.document.runtime)
    }

    @Test
    fun `active enable waits for a qualified rotation observation`() {
        val latest = catalogTestDocument()
        val session = enable(journalRecord(latest))

        assertEquals(AcceptancePlan.Blocked(AcceptanceBlock.ROTATION_REFRESH), plan(latest, session, rotation = null))
        assertIs<AcceptancePlan.Commit>(plan(latest, session))
    }

    @Test
    fun `an enabled profile with a different interval retains the appointment`() {
        val latest = enabledDocument()
        val session = journalRecord(latest)
        val edited =
            editAccent(
                session,
                "accentRotationIntervalHours",
                RawValue.Integer(23),
                RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
            )
        val selected = edited.work.drafts.single()
        val profile = ProfileDefinition.User(ProfileId("other-enabled"), "Other", selected.appearance, 1)
        val catalog = latest.copy(catalog = StudioList(latest.catalog + profile))
        val work = StudioDraftPolicy.select(session.work, profile, DraftId("activate"), latest.currents.global)

        val proposal = accept(catalog, session.copy(work = work))

        val rotation = assertIs<RotationResumePlan.Reconcile>(proposal.rotation?.resume)
        assertEquals(RotationResume.KeepDeadline, rotation.resume)
        assertEquals(latest.runtime, proposal.document.runtime)
    }

    @Test
    fun `a transient Unknown entitlement preserves the confirmed rotation appointment across profile activation`() {
        val latest = enabledDocument()
        val session = journalRecord(latest)
        val appearance = latest.currents.global.appearance
        val profile = ProfileDefinition.User(ProfileId("other-enabled"), "Other", appearance, 1)
        val catalog = latest.copy(catalog = StudioList(latest.catalog + profile))
        val work = StudioDraftPolicy.select(session.work, profile, DraftId("activate"), latest.currents.global)
        val transient = rotationObservation.copy(current = availability.copy(entitlement = LicenseEntitlement.UNKNOWN))

        val proposal = assertIs<AcceptancePlan.Commit>(plan(catalog, session.copy(work = work), rotation = transient))

        val timing = assertIs<RotationResumePlan.Reconcile>(proposal.rotation?.resume)
        assertEquals(RotationResume.KeepDeadline, timing.resume)
        assertEquals(LicenseEntitlement.LICENSED, timing.availability.entitlement)
    }

    @Test
    fun `activating an enabled profile from Off waits a full interval`() {
        val latest = catalogTestDocument()
        val session = journalRecord(latest)
        val enabled = enable(session)
        val enabledAppearance =
            enabled.work.drafts
                .single()
                .appearance
        val profile = ProfileDefinition.User(ProfileId("rotation-on"), "Rotation on", enabledAppearance, 1)
        val catalog = latest.copy(catalog = StudioList(latest.catalog + profile))
        val work = StudioDraftPolicy.select(session.work, profile, DraftId("activate"), latest.currents.global)

        val proposal = accept(catalog, session.copy(work = work))

        val rotation = assertIs<RotationResumePlan.Reconcile>(proposal.rotation?.resume)
        assertEquals(RotationResume.FullInterval(FullIntervalReason.INTERRUPTED_HANDOFF), rotation.resume)
    }

    @Test
    fun `disabling rotation keeps its raw mode and interval`() {
        val latest = enabledDocument()
        val session = journalRecord(latest)
        val parameters = rotationParameters(session)
        val disabled =
            editAccent(
                session,
                "accentRotationEnabled",
                RawValue.BooleanValue(false),
                RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
            )

        val proposal = accept(latest, disabled)

        assertIs<RotationResumePlan.Off>(proposal.rotation?.resume)
        assertEquals(parameters, rotationParameters(journalRecord(proposal.document)))
    }

    @Test
    fun `shared Follow accepted with enable pauses rotation and retains granular values`() {
        val latest = catalogTestDocument()
        val enabled = enable(journalRecord(latest))
        val policy = SharedIntent.SystemPolicy(latest.shared.systemAccentPolicy, SystemAccentPolicy.FORCE_ON)
        val session = enabled.copy(work = enabled.work.copy(shared = StudioList(listOf(policy))))

        val proposal = accept(latest, session)

        val rotation = assertIs<RotationResumePlan.Reconcile>(proposal.rotation?.resume)
        assertEquals(RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM), rotation.resume)
        assertTrue(rotation.availability.effectiveFollowSystem)
        val draft = enabled.work.drafts.single()
        assertEquals(draft.appearance, proposal.document.currents.global.appearance)
    }

    @Test
    fun `shared Follow alone requires a rotation observation while rotation is on`() {
        val latest = enabledDocument()
        val opened = journalRecord(latest)
        val policy = SharedIntent.SystemPolicy(latest.shared.systemAccentPolicy, SystemAccentPolicy.FORCE_ON)
        val session = opened.copy(work = opened.work.copy(shared = StudioList(listOf(policy))))

        assertEquals(AcceptancePlan.Blocked(AcceptanceBlock.ROTATION_REFRESH), plan(latest, session, rotation = null))
        val accepted = accept(latest, session)
        val timing = assertIs<RotationResumePlan.Reconcile>(accepted.rotation?.resume)
        assertEquals(RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM), timing.resume)
        assertEquals(latest.currents, accepted.document.currents)
    }

    @Test
    fun `an unrelated Apply does not borrow an immediate resume from accepted history`() {
        val latest = enabledDocument()
        val checkpoint = requireNotNull(latest.runtime.rotation).copy(resume = RotationResume.ImmediateEnable)
        val loaded = latest.copy(runtime = latest.runtime.copy(rotation = checkpoint))

        val proposal = accept(loaded, editedJournalRecord(loaded))

        assertNull(proposal.rotation?.resume)
        val retained = proposal.document.runtime.rotation
        assertEquals(checkpoint.resume, retained?.resume)
    }

    @Test
    fun `an inactive target can save rotation preferences without preparing a step`() {
        val latest = catalogTestDocument()
        val session = enable(journalRecord(latest))

        val proposal = assertIs<AcceptancePlan.Commit>(plan(latest, session, TargetPresence.INACTIVE))

        val draft = session.work.drafts.single()
        assertEquals(draft.appearance, proposal.document.currents.global.appearance)
        assertNull(proposal.rotation?.resume)
        assertEquals(latest.runtime, proposal.document.runtime)
        assertEquals(proposal, plan(latest, session, TargetPresence.INACTIVE, rotation = null))
    }

    private fun enabledDocument(): StudioDocument {
        val initial = catalogTestDocument()
        val session = enable(journalRecord(initial))
        val accepted = accept(initial, session).document
        val checkpoint = requireNotNull(accepted.runtime.rotation)
        val scheduled =
            checkpoint.copy(
                owner = RuntimeOwner(session.target, accepted.currents.global.revision),
                schedule = requireNotNull(planRotationAppointment(43_200_000, 21_600_000, 0)),
            )
        return accepted.copy(sessions = StudioList(emptyList()), runtime = accepted.runtime.copy(rotation = scheduled))
    }

    private fun enable(session: StudioSessionRecord): StudioSessionRecord =
        editAccent(
            session,
            "accentRotationEnabled",
            RawValue.BooleanValue(true),
            RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE,
        )

    private fun editAccent(
        session: StudioSessionRecord,
        field: String,
        value: RawValue,
        origin: RotationAcceptanceOrigin,
    ): StudioSessionRecord {
        val address = FieldAddress(LegacyFieldKey(LegacyStore.SETTINGS, field))
        val edited = StudioDraftPolicy.edit(session.work.drafts.single(), address, FieldValue.Present(value), origin)
        return session.copy(work = session.work.copy(drafts = StudioList(listOf(edited))))
    }

    private fun rotationParameters(session: StudioSessionRecord) =
        session.work.drafts.single().appearance.accent.records.filter {
            it.key.name == "accentRotationMode" || it.key.name == "accentRotationIntervalHours"
        }

    private fun accept(
        latest: StudioDocument,
        session: StudioSessionRecord,
    ): AcceptancePlan.Commit = assertIs<AcceptancePlan.Commit>(plan(latest, session))

    private val availability =
        RotationAvailability(
            entitlement = LicenseEntitlement.LICENSED,
            effectiveFollowSystem = false,
            variant = AyuVariant.MIRAGE,
            targetValid = true,
            recoveryPending = false,
        )

    private val rotationObservation = RotationAvailabilityObservation(availability, LicenseEntitlement.LICENSED)

    private fun plan(
        latest: StudioDocument,
        session: StudioSessionRecord,
        presence: TargetPresence = TargetPresence.ACTIVE,
        rotation: RotationAvailabilityObservation? = rotationObservation,
        choices: AcceptanceChoices = AcceptanceChoices(),
    ): AcceptancePlan =
        StudioAcceptancePlanner.plan(
            ApplyRequest(session, 1, choices = choices),
            latest,
            ApplyContext(
                AcceptanceObservation(
                    AuthorityStatus.READY,
                    TargetObservation(session.target, 1, presence),
                ),
                StudioList(emptyList()),
            ),
            EffectObservation(1, rotationAvailability = rotation),
            transaction,
        )

    private val transaction = UUID.fromString("9e1bbb9a-7376-451d-9f0f-4897c1142add")
}
