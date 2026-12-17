package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.ApplyCandidate
import dev.ayuislands.studio.model.DraftIntent
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioDomain
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioGlowSelection
import dev.ayuislands.studio.model.StudioIntegrationSelection
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence

/** Projects accepted values onto existing effect owners without accessing any native state. */
internal object StudioEffectPolicy {
    fun focusRoute(
        appearance: AppearanceSnapshot,
        syncAppearance: Boolean = false,
    ): StudioEffectRoute {
        val editor = editorRoute(appearance, StudioDomain.entries)
        if (!syncAppearance) return editor
        return editor.copy(owners = StudioList(listOf(EffectOwner.SYSTEM) + editor.owners), syncAppearance = true)
    }

    fun entitlementRoute(
        appearance: AppearanceSnapshot,
        workspaceFields: StudioFields,
    ): StudioEffectRoute {
        val editor = editorRoute(appearance, StudioDomain.entries - StudioDomain.FONT)
        val workspace = StudioWorkspaceProjection.entitlementFields(workspaceFields)
        if (workspace.isEmpty()) return editor
        return editor.copy(owners = StudioList(editor.owners + EffectOwner.WORKSPACE), workspace = workspace)
    }

    fun licensedStartupRoute(
        before: StudioDocument,
        after: StudioDocument,
        target: StudioTarget,
    ): StudioEffectRoute {
        val previous = requireNotNull(StudioTargets.current(before, target)).appearance
        val updated = requireNotNull(StudioTargets.current(after, target)).appearance
        val editor =
            if (previous.glow == updated.glow) StudioEffectRoute() else editorRoute(updated, listOf(StudioDomain.GLOW))
        val appearance = editor.withTabGeometry(previous, updated)
        val workspace = changedFields(before.shared.workspace, after.shared.workspace)
        if (workspace.isEmpty()) return appearance
        return appearance.copy(owners = StudioList(appearance.owners + EffectOwner.WORKSPACE), workspace = workspace)
    }

    private fun editorRoute(
        appearance: AppearanceSnapshot,
        domains: List<StudioDomain>,
    ): StudioEffectRoute =
        StudioEffectRoute(
            owners = StudioList(domains.map(::owner).sorted()),
            glow =
                StudioGlowSelection(
                    fields = StudioList(appearance.glow.records.map { FieldAddress(it.key) }),
                    dependencies = StudioList(listOf(GlowDependency.ACCENT)),
                ),
        )

    fun route(
        before: StudioDocument,
        candidate: ApplyCandidate.Ready,
        observed: TargetObservation,
        themeChoice: StudioThemeChoice? = null,
    ): StudioEffectRoute {
        if (observed.presence != TargetPresence.ACTIVE) return StudioEffectRoute()
        val after = candidate.document
        val owners =
            if (themeChoice == null) {
                appearanceOwners(before, candidate, observed)
            } else {
                StudioDomain.entries.mapTo(mutableSetOf(), ::owner)
            }
        val syncAppearance = StudioGlowSelectionPolicy.shouldSyncAppearance(before, after)
        val glow =
            StudioGlowSelectionPolicy.select(
                before,
                after,
                candidate.draft,
                observed.target,
                themeChoice != null || syncAppearance,
            )
        if (glow.fields.isNotEmpty() || glow.dependencies.isNotEmpty()) owners.add(EffectOwner.GLOW)
        if (GlowDependency.ACCENT in glow.dependencies) owners.add(EffectOwner.ACCENT)

        val workspace = changedFields(before.shared.workspace, after.shared.workspace)
        if (workspace.isNotEmpty()) owners.add(EffectOwner.WORKSPACE)
        if (themeChoice != null || StudioAcceptanceMerge.changed(before.shared.system, after.shared.system)) {
            owners.add(EffectOwner.SYSTEM)
        }
        if (StudioAcceptanceMerge.changed(before.shared.mappings, after.shared.mappings) ||
            before.shared.systemAccentPolicy != after.shared.systemAccentPolicy
        ) {
            owners.add(EffectOwner.ACCENT)
        }
        owners.addAll(pluginOwners(before.shared.plugins, after.shared.plugins))

        val requested =
            StudioEffectRoute(
                owners = StudioList(EffectOwner.entries.filter { it in owners }),
                workspace = workspace,
                integrations = integrations(before.shared.plugins, after.shared.plugins),
                glow = glow,
                syncAppearance = syncAppearance,
                themeChoice = themeChoice,
            )
        if (glow.fields.isEmpty() || EffectOwner.ACCENT in owners) return requested
        val current = requireNotNull(StudioTargets.current(before, observed.target)).appearance
        val proposed = requireNotNull(StudioTargets.current(after, observed.target)).appearance
        return requested.withTabGeometry(current, proposed)
    }

    private fun StudioEffectRoute.withTabGeometry(
        before: AppearanceSnapshot,
        after: AppearanceSnapshot,
    ): StudioEffectRoute {
        val height = StudioElementEditing::resolveUnderlineHeight
        if (height(before) == height(after)) return this
        return copy(owners = StudioList((owners + EffectOwner.ACCENT).sorted()), accentGeometryOnly = true)
    }

    private fun appearanceOwners(
        before: StudioDocument,
        candidate: ApplyCandidate.Ready,
        observed: TargetObservation,
    ): MutableSet<EffectOwner> {
        val current = requireNotNull(StudioTargets.current(before, observed.target)).appearance
        val proposed = requireNotNull(StudioTargets.current(candidate.document, observed.target)).appearance
        val draft = candidate.draft
        val reapply = StudioAcceptanceMerge.reapplyOwners(draft, proposed)
        return buildSet {
            for (domain in StudioDomain.entries) {
                if (domain == StudioDomain.GLOW) continue
                val previous = StudioAcceptanceMerge.fields(current, domain)
                val requested = StudioAcceptanceMerge.fields(proposed, domain)
                if (draft.tracking.intent == DraftIntent.FULL_PROFILE ||
                    domain in reapply ||
                    StudioAcceptanceMerge.changed(previous, requested)
                ) {
                    add(owner(domain))
                }
            }
        }.toMutableSet()
    }

    private fun changedFields(
        before: StudioFields,
        after: StudioFields,
    ): StudioList<FieldAddress> {
        val previous = before.records.associate { it.key to it.value }
        return StudioList(after.records.filter { previous[it.key] != it.value }.map { FieldAddress(it.key) })
    }

    private fun pluginOwners(
        before: StudioFields,
        after: StudioFields,
    ): Set<EffectOwner> =
        changedFields(before, after).mapTo(mutableSetOf()) {
            if (it.field.name == "ignorePluginSyntaxColorsEnabled") EffectOwner.SYNTAX else EffectOwner.ACCENT
        }

    private fun integrations(
        before: StudioFields,
        after: StudioFields,
    ): StudioIntegrationSelection =
        StudioIntegrationSelection(
            enablesCodeGlance = newlyEnabled(before, after, "cgpIntegrationEnabled"),
            enablesIndentRainbow = newlyEnabled(before, after, "irIntegrationEnabled"),
        )

    private fun newlyEnabled(
        before: StudioFields,
        after: StudioFields,
        field: String,
    ): Boolean =
        before.records.single { it.key.name == field }.value == RawValue.BooleanValue(false) &&
            after.records.single { it.key.name == field }.value == RawValue.BooleanValue(true)

    private fun owner(domain: StudioDomain): EffectOwner =
        when (domain) {
            StudioDomain.ACCENT -> EffectOwner.ACCENT
            StudioDomain.FONT -> EffectOwner.FONT
            StudioDomain.GLOW -> EffectOwner.GLOW
            StudioDomain.SYNTAX -> EffectOwner.SYNTAX
            StudioDomain.VCS -> EffectOwner.VCS
        }
}
