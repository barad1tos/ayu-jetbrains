package dev.ayuislands.studio.session

import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import java.util.UUID
import kotlin.coroutines.CoroutineContext

internal data class StudioFontSchemeChanges(
    val target: StudioFontSchemeTarget,
    val records: Map<StudioFontOwner, FontOwnershipRecord?>,
    val expected: Map<FontSurface, FontSnapshot>,
    val preservedManualPreferences: Boolean,
)

internal data class StudioFontRelease(
    val schemes: List<StudioFontSchemeChanges>,
    val operation: StudioOwnerOperation?,
)

/** Captures releases on confirmed native schemes, optionally limited to the deleted family. */
internal fun captureStudioFontRelease(
    ownership: StudioFontOwnership,
    transaction: UUID,
    nativeContext: CoroutineContext,
    observeSchemes: () -> FontSchemeCensus,
    family: String?,
): StudioFontRelease? {
    val captured = mutableListOf<StudioFontSchemeChanges>()
    val operations = mutableListOf<StudioOwnerOperation>()
    for ((id, scheme) in observeSchemes().uniqueSchemes()) {
        val target = StudioFontSchemeTarget(UUID.fromString(id), scheme)
        val releases = captureFontReleases(target, ownership, family)
        if (releases.isEmpty()) continue
        val fields = releases.values.mapNotNull(StudioFontReleasePlan::fields)
        val fieldOperation =
            StudioFontFieldOperation.captureObserved(transaction, target, fields, nativeContext, observeSchemes)
        if (fieldOperation != null) operations.add(fieldOperation)
        val editorBefore = releases[FontSurface.EDITOR]?.inheritedEditorBefore
        if (editorBefore != null) {
            val release =
                StudioFontInheritanceRelease.capture(
                    target,
                    transaction,
                    editorBefore,
                    nativeContext,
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
    return StudioFontRelease(captured.toList(), operation)
}

private fun captureFontReleases(
    target: StudioFontSchemeTarget,
    ownership: StudioFontOwnership,
    family: String?,
): Map<FontSurface, StudioFontReleasePlan> =
    buildMap {
        for (surface in FontSurface.entries.asReversed()) {
            val record = ownership.read(StudioFontOwner(target.id, surface)) ?: continue
            if (!surface.isAvailable(target.scheme)) continue
            val current = surface.captureExact(target.scheme)
            val release = planStudioFontRelease(surface, record, current, family) ?: continue
            put(surface, release)
        }
    }
