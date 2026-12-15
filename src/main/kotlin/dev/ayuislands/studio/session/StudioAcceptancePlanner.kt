package dev.ayuislands.studio.session

import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumeChange
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.planRotationResume
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.AcceptedAppearance
import dev.ayuislands.studio.model.ApplyCandidate
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyPreflight
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftIntent
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.DraftTracking
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.RotationApplyPlan
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.runtime.rebindRotationOwner
import dev.ayuislands.studio.runtime.rotationAcceptanceOrigin
import java.util.UUID

internal object StudioAcceptancePlanner {
    fun plan(
        request: ApplyRequest,
        latest: StudioDocument,
        context: ApplyContext,
        effects: EffectObservation,
        operation: UUID,
    ): AcceptancePlan =
        when (val result = StudioApplyPreflight.plan(request, latest, context, effects)) {
            is ApplyPreflight.Blocked -> AcceptancePlan.Blocked(result.reason)
            is ApplyPreflight.Review -> AcceptancePlan.Review(result.items)
            is ApplyPreflight.Ready -> {
                if (!result.candidate.hasWork) {
                    AcceptancePlan.NoChanges
                } else {
                    prepare(result, request, operation, latest, context.observation.target)
                }
            }
        }

    private fun prepare(
        ready: ApplyPreflight.Ready,
        request: ApplyRequest,
        operation: UUID,
        latest: StudioDocument,
        observed: TargetObservation,
    ): AcceptancePlan.Commit {
        val candidate = ready.candidate.document
        val target = request.session.target
        val current = requireNotNull(StudioTargets.current(candidate, target))
        val rotation = rotationAfterApply(latest, ready.candidate, current, observed, ready.rotationAvailability)
        val rotationOwnsRebind = rotation != null
        val continuation = StudioAccentContinuationPolicy.afterApply(latest, ready.candidate, observed)
        val runtime =
            runtimeAfterLocalEdit(latest, ready.candidate, current, observed, rotationOwnsRebind)
                .copy(effectiveContinuation = continuation)
        val revision = ready.lease.documentRevision + 1
        val appliesAppearance = StudioAcceptanceMerge.hasAppearanceIntent(ready.candidate.draft)
        val hasSharedEdits =
            request.session.work.shared
                .isNotEmpty()
        val requiresActiveTarget = ready.route.owners.isNotEmpty() || hasSharedEdits
        val sessions =
            candidate.sessions.map { record ->
                if (record.id != request.session.id) return@map record
                val drafts =
                    record.work.drafts.map { draft ->
                        when {
                            draft.id == record.work.selected ->
                                if (appliesAppearance) {
                                    acceptedDraft(
                                        draft,
                                        current,
                                    )
                                } else {
                                    draft
                                }
                            StudioDraftPolicy.isDirty(draft) ->
                                draft.copy(tracking = DraftTracking(draft.appearance, intent = draft.tracking.intent))
                            else -> draft
                        }
                    }
                record.copy(
                    generation = record.generation + 1,
                    baseDocumentRevision = revision,
                    work =
                        record.work.copy(
                            drafts = StudioList(drafts),
                            catalog = StudioList(emptyList()),
                            shared = StudioList(emptyList()),
                        ),
                )
            }
        return AcceptancePlan.Commit(
            target = target,
            document =
                candidate.copy(
                    header = candidate.header.copy(revision = revision, transactionId = operation.toString()),
                    sessions = StudioList(sessions),
                    runtime = runtime,
                ),
            route = ready.route,
            limitations = ready.limitations,
            native = ready.native,
            lease = ready.lease,
            rotation = rotation,
            trigger = AcceptanceTrigger.USER_APPLY,
            requiresActiveTarget = requiresActiveTarget,
        )
    }

    private fun rotationAfterApply(
        latest: StudioDocument,
        candidate: ApplyCandidate.Ready,
        current: AcceptedAppearance,
        observed: TargetObservation,
        observation: RotationAvailabilityObservation?,
    ): RotationApplyPlan? {
        if (observed.presence != TargetPresence.ACTIVE || observation == null) return null
        val previous = requireNotNull(StudioTargets.current(latest, observed.target))
        val previousOwner = RuntimeOwner(observed.target, previous.revision)
        val saved =
            latest.runtime.rotation
                ?.takeIf { it.owner == previousOwner }
                ?.resume ?: RotationResume.KeepDeadline
        val previousPolicy = latest.shared.systemAccentPolicy
        val proposedPolicy = candidate.document.shared.systemAccentPolicy
        val before = StudioAccentPolicy.rotationInput(previous.appearance, previousPolicy, observation)
        val proposed = StudioAccentPolicy.rotationInput(current.appearance, proposedPolicy, observation)
        val fullProfile = candidate.draft.tracking.intent == DraftIntent.FULL_PROFILE
        val origin = rotationAcceptanceOrigin(before, proposed, fullProfile) ?: return null
        val timing = planRotationResume(saved, before, proposed, RotationResumeChange.Accepted(origin))
        val owner = RuntimeOwner(observed.target, current.revision)
        return RotationApplyPlan(previousOwner, owner, proposed.intent, origin, timing)
    }

    private fun runtimeAfterLocalEdit(
        latest: StudioDocument,
        candidate: ApplyCandidate.Ready,
        current: AcceptedAppearance,
        observed: TargetObservation,
        rotationOwnsRebind: Boolean,
    ): StudioRuntimeState {
        val runtime = candidate.document.runtime
        if (observed.presence != TargetPresence.ACTIVE ||
            candidate.draft.tracking.intent != DraftIntent.EDITS
        ) {
            return runtime
        }
        val previous = requireNotNull(StudioTargets.current(latest, observed.target))
        val revisionChanged = previous.revision != current.revision
        val reapply = StudioAcceptanceMerge.reappliedFields(candidate.draft, current.appearance)
        if (!revisionChanged && reapply.isEmpty()) return runtime
        val previousOwner = RuntimeOwner(observed.target, previous.revision)
        val checkpoint = runtime.rotation?.takeIf { it.owner == previousOwner } ?: return runtime
        val nextCheckpoint =
            StudioAccentPolicy.clearSupersededRotationOutput(
                checkpoint,
                previous.appearance,
                current.appearance,
                reapply,
            )
        val updated = runtime.copy(rotation = nextCheckpoint)
        if (rotationOwnsRebind || !revisionChanged) return updated
        return rebindRotationOwner(
            updated,
            previousOwner,
            RuntimeOwner(observed.target, current.revision),
        )
    }

    private fun acceptedDraft(
        draft: DraftRecord,
        current: AcceptedAppearance,
    ): DraftRecord =
        draft.copy(base = current, appearance = current.appearance, tracking = DraftTracking(current.appearance))
}
