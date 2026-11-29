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

internal sealed interface StudioPinEdit {
    data class Put(
        val kind: StudioPinKind,
        val key: String,
        val color: AccentHex,
    ) : StudioPinEdit

    data class PutProject(
        val key: String,
        val name: String,
        val color: AccentHex,
    ) : StudioPinEdit

    data class Remove(
        val kind: StudioPinKind,
        val key: String,
    ) : StudioPinEdit
}
