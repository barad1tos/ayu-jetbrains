package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioGlowField
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

private typealias AccentReadback = (AccentContext) -> AccentResolutionChain?

/** One popup's accepted baseline and captured target for immediate appearance commands. */
internal class StudioQuickSwitcherSession private constructor(
    document: StudioDocument,
    private val target: TargetObservation,
    private val coordinator: StudioApplyCoordinator,
    initialReadback: AccentReadback,
    private val prepareReadback: suspend (StudioDocument) -> AccentReadback,
) {
    constructor(
        document: StudioDocument,
        target: TargetObservation,
        coordinator: StudioApplyCoordinator,
        readAccent: (StudioDocument, TargetObservation, AccentContext) -> AccentResolutionChain?,
    ) : this(
        document,
        target,
        coordinator,
        { context -> readAccent(document, target, context) },
        { latest -> { context -> readAccent(latest, target, context) } },
    )

    private val current =
        StudioTargets.current(document, target.target).takeUnless {
            target.presence ==
                TargetPresence.UNAVAILABLE
        }
    private var confirmed = ConfirmedAppearance(document, initialReadback)
    private val accepted get() = confirmed.document

    val hasTarget = current != null
    val hasProject = hasTarget && target.target is StudioTarget.Project
    val profiles = if (current == null) StudioList(emptyList()) else document.catalog
    val currentProfile = current?.source?.id
    val systemAccentPolicy: SystemAccentPolicy get() = accepted.shared.systemAccentPolicy
    val rotationPausedBySystemAccent: Boolean
        get() {
            val appearance = StudioTargets.current(accepted, target.target)?.appearance ?: return false
            return toggleSelected(StudioQuickToggle.ROTATION) &&
                StudioAccentPolicy.followsSystem(appearance, systemAccentPolicy)
        }

    /** The host returns null if the accepted revision and captured target can no longer be confirmed. */
    fun confirmedAccent(context: AccentContext): AccentResolutionChain? =
        if (hasTarget) confirmed.readAccent(context) else null

    fun toggleSelected(toggle: StudioQuickToggle): Boolean {
        val appearance = StudioTargets.current(accepted, target.target)?.appearance ?: return false
        val fields = if (toggle == StudioQuickToggle.GLOW) appearance.glow else appearance.accent
        val enabled = fields.records.single { it.key.name == toggle.field }.value == RawValue.BooleanValue(true)
        if (!enabled || toggle != StudioQuickToggle.CHROME) return enabled
        return StudioChromeTintEditing.hasSelectedSurface(appearance)
    }

    suspend fun setToggle(
        toggle: StudioQuickToggle,
        selected: Boolean,
    ): Submission<ApplyExecution> =
        submit { work, _ ->
            val draft = work.drafts.single()
            val next =
                if (toggle == StudioQuickToggle.GLOW) {
                    StudioGlowEditing.edit(draft, StudioGlowEdit.Enable(selected))
                } else {
                    val field =
                        draft.appearance.accent.records
                            .single { it.key.name == toggle.field }
                    val origin =
                        when {
                            toggle != StudioQuickToggle.ROTATION -> null
                            selected -> RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE
                            else -> RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT
                        }
                    StudioDraftPolicy.edit(
                        draft,
                        FieldAddress(field.key),
                        FieldValue.Present(RawValue.BooleanValue(selected)),
                        origin,
                    )
                }
            work.copy(drafts = StudioList(listOf(next)))
        }

    suspend fun activate(profileId: ProfileId): Submission<ApplyExecution> =
        submit { work, _ ->
            val profile = profiles.singleOrNull { it.id == profileId } ?: return@submit null
            StudioDraftPolicy.select(work, profile, DraftId("profile"), work.drafts.single().base)
        }

    suspend fun chooseTheme(choice: StudioThemeChoice): Submission<ApplyExecution> =
        submit(choice) { work, baseline ->
            if (choice.source == choice.selected) return@submit null
            val edit =
                StudioThemeEditing.rememberSelection(baseline.shared.system, choice.selected) ?: return@submit null
            // A retry still asks Apply to check the captured value against newer System preferences.
            work.copy(shared = StudioList(listOf(edit)))
        }

    suspend fun chooseAccent(
        context: AccentContext,
        color: AccentHex,
        qualifyCommand: (() -> Boolean)? = null,
    ): Submission<ApplyExecution> =
        submit(qualifyCommand = qualifyCommand) { work, baseline ->
            when (context) {
                is AccentContext.Ayu -> {
                    val variant = context.ayuVariant
                    val retained = StudioAccentContinuationPolicy.retainedColor(baseline, target.target, variant)
                    val draft = StudioAccentEditing.choose(work.drafts.single(), variant, color, retained)
                    work.copy(drafts = StudioList(listOf(draft)))
                }
                AccentContext.External ->
                    work.copy(
                        shared = StudioPluginsEditing.edits(baseline.shared.plugins, StudioPluginsEdit.Accent(color)),
                    )
            }
        }

    suspend fun pinProjectAccent(
        context: AccentContext.Ayu,
        qualifyCommand: (() -> Boolean)? = null,
    ): Submission<ApplyExecution> = editProjectPin(context, removeExisting = false, qualifyCommand = qualifyCommand)

    suspend fun toggleProjectPin(
        context: AccentContext.Ayu,
        qualifyCommand: (() -> Boolean)? = null,
    ): Submission<ApplyExecution> = editProjectPin(context, removeExisting = true, qualifyCommand = qualifyCommand)

    private suspend fun editProjectPin(
        context: AccentContext.Ayu,
        removeExisting: Boolean,
        qualifyCommand: (() -> Boolean)?,
    ): Submission<ApplyExecution> {
        val project =
            target.target as? StudioTarget.Project ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val winner = confirmedAccent(context)?.winner ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val color = AccentHex.of(winner.hex) ?: return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
        val pinned = winner.source == AccentResolver.Source.PROJECT_OVERRIDE
        if (pinned && !removeExisting) return Submission.NoChanges
        val key = project.key.value
        return submit(qualifyCommand = qualifyCommand) { work, baseline ->
            val mappings = baseline.shared.mappings
            val edit =
                if (pinned) {
                    StudioOverrideEdit.Remove(StudioPinKind.PROJECT, key)
                } else {
                    val record = baseline.currents.projects.single { it.key == project.key }
                    val savedName = StudioMappingsSnapshot(mappings, emptyList()).projectDisplayName(key)
                    StudioOverrideEdit.PutProject(key, savedName ?: record.displayName, color)
                }
            work.copy(shared = StudioOverrideEdits.edit(mappings, work.shared, edit))
        }
    }

    private suspend fun submit(
        themeChoice: StudioThemeChoice? = null,
        qualifyCommand: (() -> Boolean)? = null,
        edit: (SessionWork, StudioDocument) -> SessionWork?,
    ): Submission<ApplyExecution> {
        if (!hasTarget) return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val baseline = accepted
        val operation = UUID.randomUUID()
        val session =
            requireNotNull(
                StudioSessionRecords.current(baseline, target.target, operation.toString(), DraftId("current")),
            )
        val work = edit(session.work, baseline) ?: return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
        val request =
            ApplyRequest(
                session.copy(generation = 1, work = work),
                target.generation,
                ApplyOrigin.QUICK_SWITCHER,
                themeChoice = themeChoice,
            )
        val result: Submission<ApplyExecution>
        val snapshot: ConfirmedAppearance?
        try {
            result = coordinator.submit(request, operation, qualifyCommand)
            val acceptedDocument =
                when (val settlement = (result as? Submission.Admitted)?.result?.settlement) {
                    is ApplySettlement.Accepted -> settlement.document
                    is ApplySettlement.AcceptedCleanupPending -> settlement.document
                    else -> null
                }
            // A durable acceptance survives cancellation of the popup's readback.
            snapshot = acceptedDocument?.let { ConfirmedAppearance(it) { null } }
            if (snapshot != null) confirmed = snapshot
        } finally {
            withContext(NonCancellable) { coordinator.acknowledge(operation) }
        }
        if (snapshot != null) confirmed = snapshot.copy(readAccent = prepareReadback(snapshot.document))
        return result
    }

    private data class ConfirmedAppearance(
        val document: StudioDocument,
        val readAccent: AccentReadback,
    )

    companion object {
        suspend fun open(
            document: StudioDocument,
            target: TargetObservation,
            coordinator: StudioApplyCoordinator,
            prepareReadback: suspend (StudioDocument) -> AccentReadback,
        ): StudioQuickSwitcherSession =
            StudioQuickSwitcherSession(document, target, coordinator, prepareReadback(document), prepareReadback)
    }
}

internal enum class StudioQuickToggle(
    val field: String,
) {
    CHROME(StudioChromeTintEditing.ENABLED_FIELD),
    GLOW(StudioGlowField.ENABLED.key.name),
    ROTATION(StudioRotationEditing.ENABLED_FIELD),
    FOLLOW_SYSTEM("followSystemAccent"),
}
