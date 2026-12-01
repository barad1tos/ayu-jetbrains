package dev.ayuislands.font

import com.intellij.openapi.editor.colors.EditorColorsScheme
import java.util.UUID

internal const val FONT_OWNERSHIP_ID_KEY = "dev.ayuislands.fontOwnershipId"

/** Available native scheme owners observed for one EDT operation. */
internal class FontSchemeCensus private constructor(
    private val owners: Map<String, List<EditorColorsScheme>>,
    private val observedSchemes: List<EditorColorsScheme>,
) {
    constructor(schemes: Array<EditorColorsScheme>) : this(
        schemes
            .mapNotNull { scheme ->
                val id = canonicalFontSchemeId(scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                id?.let { it to scheme }
            }.groupBy({ it.first }, { it.second }),
        schemes.toList(),
    )

    val duplicateIds: Set<String> = owners.filterValues { it.size > 1 }.keys

    fun uniqueScheme(id: String): EditorColorsScheme? = owners[id]?.singleOrNull()

    fun uniqueSchemes(): Map<String, EditorColorsScheme> =
        owners.mapNotNull { (id, schemes) -> schemes.singleOrNull()?.let { id to it } }.toMap()

    fun observed(scheme: EditorColorsScheme): Boolean = observedSchemes.any { it === scheme }

    operator fun contains(id: String): Boolean = id in owners

    fun withAdoptedScheme(
        id: String,
        scheme: EditorColorsScheme,
    ): FontSchemeCensus = FontSchemeCensus(owners + (id to listOf(scheme)), observedSchemes)
}

internal fun canonicalFontSchemeId(raw: Any?): String? =
    (raw as? String)?.let { value ->
        try {
            value.takeIf { UUID.fromString(it).toString() == it }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
