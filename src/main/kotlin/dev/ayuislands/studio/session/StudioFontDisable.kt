package dev.ayuislands.studio.session

import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import kotlinx.coroutines.CoroutineDispatcher
import java.util.UUID

internal data class StudioFontSchemeChanges(
    val target: StudioFontSchemeTarget,
    val records: Map<StudioFontOwner, FontOwnershipRecord?>,
    val expected: Map<FontSurface, FontSnapshot>,
    val preservedManualPreferences: Boolean,
)

internal data class StudioFontDisable(
    val schemes: List<StudioFontSchemeChanges>,
    val operation: StudioOwnerOperation?,
)

/** Captures releases on confirmed native schemes from the Font ownership records. */
internal fun captureStudioFontDisable(
    ownership: StudioFontOwnership,
    transaction: UUID,
    nativeDispatcher: CoroutineDispatcher,
    observeSchemes: () -> FontSchemeCensus,
): StudioFontDisable? {
    val captured = mutableListOf<StudioFontSchemeChanges>()
    val operations = mutableListOf<StudioOwnerOperation>()
    for ((id, scheme) in observeSchemes().uniqueSchemes()) {
        val target = StudioFontSchemeTarget(UUID.fromString(id), scheme)
        val releases = captureFontReleases(target, ownership)
        if (releases.isEmpty()) continue
        val fields = releases.values.mapNotNull(StudioFontReleasePlan::fields)
        val fieldOperation =
            StudioFontFieldOperation.captureObserved(transaction, target, fields, nativeDispatcher, observeSchemes)
        if (fieldOperation != null) operations.add(fieldOperation)
        val editorBefore = releases[FontSurface.EDITOR]?.inheritedEditorBefore
        if (editorBefore != null) {
            val release =
                StudioFontInheritanceRelease.capture(
                    target,
                    transaction,
                    editorBefore,
                    nativeDispatcher,
                    observeSchemes,
                )
            operations.add(release)
        }
        val records =
            releases
                .mapKeys { (surface, _) -> StudioFontOwner(target.id, surface) }
                .mapValues { it.value.record }
        val expected = releases.mapNotNull { (surface, release) -> release.restored?.let { surface to it } }.toMap()
        captured.add(
            StudioFontSchemeChanges(
                target,
                records,
                expected,
                releases.values.any(StudioFontReleasePlan::preservedManualPreferences),
            ),
        )
    }
    if (captured.isEmpty()) return null
    val operation = operations.takeIf { it.isNotEmpty() }?.let(::StudioOwnerOperations)
    return StudioFontDisable(captured.toList(), operation)
}

private fun captureFontReleases(
    target: StudioFontSchemeTarget,
    ownership: StudioFontOwnership,
): Map<FontSurface, StudioFontReleasePlan> =
    buildMap {
        for (surface in FontSurface.entries.asReversed()) {
            val record = ownership.read(StudioFontOwner(target.id, surface)) ?: continue
            if (!surface.isAvailable(target.scheme)) continue
            val release = planStudioFontRelease(surface, record, surface.captureExact(target.scheme)) ?: continue
            put(surface, release)
        }
    }
