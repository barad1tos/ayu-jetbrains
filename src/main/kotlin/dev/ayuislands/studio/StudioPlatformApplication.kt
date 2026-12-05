package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import dev.ayuislands.accent.SystemAppearanceProvider
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.withSystemAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun createStudioPlatformApplication(
    storage: StudioPlatformStorage,
    observeEffects: suspend (ApplyRequest, StudioDocument) -> EffectObservation,
    observeEntitlement: () -> LicenseEntitlement,
    applyLeases: StudioApplyLeases,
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
            ApplyInputs(context, observeEffects(request, document))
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
    )
}
