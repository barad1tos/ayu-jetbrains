package dev.ayuislands.studio

import com.intellij.openapi.application.PathManager
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.StudioApplyLeases
import kotlinx.coroutines.CoroutineDispatcher
import java.nio.file.Path
import java.util.UUID

internal fun createStudioPlatformApplication(
    ioDispatcher: CoroutineDispatcher,
    observeEffects: suspend (ApplyRequest, StudioDocument) -> EffectObservation,
    applyLeases: StudioApplyLeases,
    startupTarget: suspend (StudioDocument) -> StudioTarget = { StudioTarget.Global },
    configDirectory: Path = PathManager.getConfigDir(),
): StudioApplication {
    val targets = StudioPlatformTargets(ioDispatcher = ioDispatcher)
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
        applyLeases = applyLeases,
        transactionId = { UUID.randomUUID().toString() },
        startupTarget = startupTarget,
    )
}
