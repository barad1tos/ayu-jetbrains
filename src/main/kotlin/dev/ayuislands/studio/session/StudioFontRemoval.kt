package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.removeInstalledFont
import java.util.UUID

/** Releases only native preferences owned for this family and removes its inventory record. */
internal fun planFontRemoval(
    document: StudioDocument,
    removal: StudioNativeChange.FontRemoval,
    operation: UUID,
): AcceptancePlan.Commit {
    val header = document.header.copy(revision = document.header.revision + 1, transactionId = operation.toString())
    return AcceptancePlan.Commit(
        target = StudioTarget.Global,
        document = document.removeInstalledFont(removal.removal.family).copy(header = header),
        route = StudioEffectRoute(owners = StudioList(listOf(EffectOwner.FONT)), fontRemoval = removal),
        limitations = StudioList(emptyList()),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(document.header.revision, targetGeneration = 0, capabilityRevision = 0),
        rotation = null,
        trigger = AcceptanceTrigger.FONT_REMOVAL,
        requiresActiveTarget = false,
    )
}
