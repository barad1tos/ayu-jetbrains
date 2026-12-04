package dev.ayuislands.commitpanel

import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.settings.CommitPathDisplayMode
import dev.ayuislands.settings.PanelWidthMode

internal data class CommitPathPresentation(
    val widthMode: PanelWidthMode,
    val pathMode: CommitPathDisplayMode,
    val minimum: Int,
    val maximum: Int,
) {
    companion object {
        fun from(
            widthMode: String?,
            pathMode: String?,
            minimum: Int,
            maximum: Int,
        ): CommitPathPresentation =
            CommitPathPresentation(
                PanelWidthMode.fromString(widthMode),
                CommitPathDisplayMode.fromString(pathMode),
                minimum,
                maximum,
            )
    }
}

internal fun AyuIslandsState.commitPathPresentation(acceptedWidthMode: PanelWidthMode? = null): CommitPathPresentation =
    CommitPathPresentation(
        acceptedWidthMode ?: PanelWidthMode.fromString(commitPanelWidthMode),
        CommitPathDisplayMode.fromString(commitPanelPathDisplayMode),
        commitPanelPathMinHiddenLevels,
        commitPanelPathMaxHiddenLevels,
    )
