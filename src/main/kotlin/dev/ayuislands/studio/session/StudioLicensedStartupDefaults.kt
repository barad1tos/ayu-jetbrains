package dev.ayuislands.studio.session

import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.fields.editUiFields
import dev.ayuislands.studio.fields.shownField
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SourcePresence
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.runtime.rebindRotationOwner

/** Converts the one-shot licensed startup writes into a single accepted candidate. */
internal fun StudioDocument.withLicensedStartupDefaults(
    target: StudioTarget,
    defaults: Map<String, RawValue>,
    transactionId: String,
): StudioDocument {
    val trialEnded = auxiliary.ui.hasFlag("trialExpiredNotified")
    val markers = auxiliary.legacyMarkers
    val initializePro = trialEnded || !markers.hasFlag("proDefaultsApplied")
    val initializeWorkspace = !markers.hasFlag("workspaceDefaultsApplied")
    if (!initializePro && !initializeWorkspace) return this

    val withGlow =
        if (initializePro && !runtime.legacy.hasFlag("everBeenPro")) {
            seedFirstGlow(StudioTarget.Global, defaults).seedFirstGlow(target, defaults)
        } else {
            this
        }
    val withUi =
        if (trialEnded) {
            withGlow.editUiFields(
                mapOf(
                    "trialExpiredNotified" to RawValue.BooleanValue(false),
                    WizardAction.ShowPremiumWizard.shownField to RawValue.BooleanValue(false),
                ),
                transactionId,
            )
        } else {
            withGlow
        }
    val completed =
        buildMap {
            if (initializePro) put("proDefaultsApplied", RawValue.BooleanValue(true))
            if (initializeWorkspace) put("workspaceDefaultsApplied", RawValue.BooleanValue(true))
        }
    val initializedRuntime =
        if (initializePro) {
            withUi.runtime.copy(
                legacy = withUi.runtime.legacy.applyValues(mapOf("everBeenPro" to RawValue.BooleanValue(true))),
            )
        } else {
            withUi.runtime
        }
    val workspace =
        if (initializeWorkspace) {
            shared.workspace.seedAbsent(defaults)
        } else {
            shared.workspace
        }
    return withUi.copy(
        runtime = initializedRuntime,
        shared = shared.copy(workspace = workspace),
        auxiliary = withUi.auxiliary.copy(legacyMarkers = markers.applyValues(completed)),
    )
}

private fun StudioDocument.seedFirstGlow(
    target: StudioTarget,
    defaults: Map<String, RawValue>,
): StudioDocument {
    val current = StudioTargets.current(this, target) ?: return this
    if (current.source != null) return this
    val glow = current.appearance.glow
    val seeded = glow.seedAbsent(defaults)
    if (seeded == glow) return this
    val updated = current.copy(appearance = current.appearance.copy(glow = seeded), revision = current.revision + 1)
    return StudioTargets.replace(this, target, updated).copy(
        runtime =
            rebindRotationOwner(
                runtime,
                RuntimeOwner(target, current.revision),
                RuntimeOwner(target, updated.revision),
            ),
    )
}

private fun StudioFields.hasFlag(name: String): Boolean =
    records.single { it.key.name == name }.value == RawValue.BooleanValue(true)

private fun StudioFields.seedAbsent(values: Map<String, RawValue>): StudioFields {
    val absent = records.filter { it.origin.presence == SourcePresence.ABSENT }.map { it.key.name }.toSet()
    return applyValues(values.filterKeys { it in absent })
}

private fun StudioFields.applyValues(values: Map<String, RawValue>): StudioFields =
    copy(
        records =
            StudioList(
                records.map { field ->
                    val value = values[field.key.name]
                    if (value == null) {
                        field
                    } else {
                        StudioFieldEdits.edit(field, FieldPart.Value, FieldValue.Present(value))
                    }
                },
            ),
    )
