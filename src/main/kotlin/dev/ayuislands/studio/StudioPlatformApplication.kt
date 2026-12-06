package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.SystemAppearanceProvider
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.withSystemAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun createStudioPlatformApplication(
    storage: StudioPlatformStorage,
    observeEffects: suspend (ApplyRequest, StudioDocument) -> EffectObservation,
    observeEntitlement: () -> LicenseEntitlement,
    applyLeases: StudioApplyLeases,
    rotationBindings: StudioRotationBindings? = null,
): StudioApplication {
    val ioDispatcher = storage.ioDispatcher
    val configDirectory = storage.directory
    val targets = StudioPlatformTargets(ioDispatcher = ioDispatcher)
    val accent = StudioPlatformAccent(targets, ioDispatcher, observeEntitlement)
    return StudioApplication(
        openStore = { StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio"))) },
        optionsDirectory = configDirectory.resolve("options"),
        userHome = System.getProperty("user.home"),
        ioDispatcher = ioDispatcher,
        observeApply = { request, document ->
            val target = targets.observe(request.session.target)
            val context = ApplyContext(AcceptanceObservation(AuthorityStatus.READY, target), StudioList(emptyList()))
            val effects = observeEffects(request, document)
            val observed =
                withContext(Dispatchers.EDT) { effects.withPlatformRotation(document, target, observeEntitlement) }
            ApplyInputs(context, observed)
        },
        applyLeases =
            applyLeases
                .withSystemAppearance(
                    nativeContext = { Dispatchers.EDT },
                    observeAppearance = { withContext(ioDispatcher) { SystemAppearanceProvider.resolve() } },
                ).withPlatformEditorEffects(
                    ioDispatcher,
                    observeEntitlement,
                    storage.editorSchemes,
                    accent::observe,
                ).withPlatformWorkspaceEffects(observeEntitlement)
                .withPlatformGlowEffects(targets, accent, observeEntitlement),
        transactionId = { UUID.randomUUID().toString() },
        rotationBindings = rotationBindings,
    )
}

@RequiresEdt
internal fun EffectObservation.withPlatformRotation(
    document: StudioDocument,
    target: TargetObservation,
    observeEntitlement: () -> LicenseEntitlement,
): EffectObservation {
    if (target.presence != TargetPresence.ACTIVE) return this
    val current = StudioTargets.current(document, target.target) ?: return this
    val followsSystem = StudioAccentPolicy.followsSystem(current.appearance, document.shared.systemAccentPolicy)
    val availability =
        RotationAvailability(
            entitlement = observeEntitlement(),
            effectiveFollowSystem = followsSystem,
            variant = AyuVariant.detect(),
            targetValid = true,
            recoveryPending = document.runtime.rotation?.recoveryFault != null,
        )
    val rotation = RotationAvailabilityObservation(availability, document.runtime.confirmedEntitlement())
    return copy(rotationAvailability = rotation)
}
