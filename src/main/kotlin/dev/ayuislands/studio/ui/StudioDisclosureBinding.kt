package dev.ayuislands.studio.ui

import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave

internal class StudioDisclosureBinding(
    private val disclosure: StudioDisclosure,
    val initial: Boolean,
    private val write: (StudioDisclosure, Boolean, (StudioDisclosureSave) -> Unit) -> Unit,
) {
    private var confirmed = initial
    private var generation = 0L

    fun save(
        expanded: Boolean,
        render: (String?, Boolean?) -> Unit,
    ) {
        val current = ++generation
        write(disclosure, expanded) { result ->
            result.confirmedExpansion?.let { confirmed = it }
            if (current == generation) {
                when (result) {
                    is StudioDisclosureSave.Saved -> render(null, null)
                    StudioDisclosureSave.Pending -> render("${disclosure.title} expansion save pending", null)
                    is StudioDisclosureSave.Failed -> render("Couldn't save ${disclosure.title} expansion", confirmed)
                }
            }
        }
    }
}
