package dev.ayuislands.studio.session

import dev.ayuislands.font.FontPreset
import dev.ayuislands.font.FontSettings
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import java.util.UUID

internal sealed interface StudioFontCommand {
    data class Remove(
        val change: StudioNativeChange.FontRemoval,
    ) : StudioFontCommand

    data class Select(
        val preset: FontPreset,
        val target: TargetObservation,
    ) : StudioFontCommand
}

internal fun planFontSelection(
    document: StudioDocument,
    command: StudioFontCommand.Select,
    operation: UUID,
): AcceptancePlan {
    val target = command.target
    if (target.presence != TargetPresence.ACTIVE || StudioTargets.current(document, target.target) == null) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }
    if (!document.hasInstalledFont(command.preset)) return AcceptancePlan.Blocked(AcceptanceBlock.FONT_INSTALL)
    val header = document.header.copy(revision = document.header.revision + 1, transactionId = operation.toString())
    return AcceptancePlan.Commit(
        target = target.target,
        document = document.copy(header = header),
        route =
            StudioEffectRoute(
                owners = StudioList(listOf(EffectOwner.FONT)),
                fontSelection = FontSettings.fromPreset(command.preset),
            ),
        limitations = StudioList(emptyList()),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(document.header.revision, target.generation, capabilityRevision = 0),
        rotation = null,
        trigger = AcceptanceTrigger.FONT_SELECTION,
    )
}

internal fun StudioDocument.hasInstalledFont(preset: FontPreset): Boolean {
    val inventory = StudioLegacyProjection.project(this, StudioTarget.Global)?.settings ?: return false
    return preset.fontAliases.any(inventory.installedFonts::contains)
}
