package dev.ayuislands.studio.model

import dev.ayuislands.accent.AccentHex

internal enum class StudioPinKind(
    val fieldName: String,
) {
    PROJECT("projectAccents"),
    LANGUAGE("languageAccents"),
}

internal data class StudioPinRow(
    val key: String,
    val name: String?,
    val color: String,
)

internal sealed interface StudioOverrideEdit {
    data class Put(
        val kind: StudioPinKind,
        val key: String,
        val color: AccentHex,
    ) : StudioOverrideEdit

    data class PutProject(
        val key: String,
        val name: String,
        val color: AccentHex,
    ) : StudioOverrideEdit

    data class Remove(
        val kind: StudioPinKind,
        val key: String,
    ) : StudioOverrideEdit

    data class ForceLanguage(
        val projectKey: String,
        val languageId: String?,
    ) : StudioOverrideEdit

    data class FallbackAccent(
        val projectKey: String,
        val color: AccentHex?,
    ) : StudioOverrideEdit
}
