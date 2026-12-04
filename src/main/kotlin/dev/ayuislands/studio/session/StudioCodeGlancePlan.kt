package dev.ayuislands.studio.session

import dev.ayuislands.accent.CgpViewport
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioRuntimeState

internal fun StudioRuntimeState.codeGlanceLicenseAllowsSync(): Boolean {
    val record = legacy.records.single { it.key == LegacyFieldKey(LegacyStore.SETTINGS, "lastConfirmedEntitlement") }
    val entitlement = LicenseEntitlement.fromName((record.value as? RawValue.Text)?.value)
    return entitlement != LicenseEntitlement.UNLICENSED
}

internal fun StudioPluginsSettings.codeGlanceViewport(
    accent: String,
    external: Boolean,
): CgpViewport? {
    if (!isEnabled(StudioPluginsToggle.CODE_GLANCE_INTEGRATION)) return null
    if (external &&
        (!isEnabled(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS) || !isEnabled(StudioPluginsToggle.EXTERNAL_CODE_GLANCE))
    ) {
        return null
    }
    return CgpViewport.fromAccent(accent)
}

internal fun StudioIntegrationClaim<CgpViewport>.planCodeGlance(
    current: CgpViewport,
    requested: CgpViewport?,
    explicitEnable: Boolean,
): StudioIntegrationPlan<CgpViewport>? {
    val pending = ownership == IntegrationOwnership.RECOVERY_PENDING
    val pendingViewportChanged = pending && applied != current
    val missingBaseline = (pending || ownership == IntegrationOwnership.OWNED) && base == null
    if (pendingViewportChanged || missingBaseline) {
        return StudioIntegrationPlan(null, copy(migrated = true, ownership = IntegrationOwnership.SUSPENDED))
    }
    val confirmed = if (pending) copy(ownership = IntegrationOwnership.OWNED) else this
    return confirmed.plan(current, requested, explicitEnable)
}

/** Maps the retained v2 ownership facts without editing any Plugins preferences. */
internal object StudioCodeGlanceOwnership {
    fun read(runtime: StudioRuntimeState): StudioIntegrationClaim<CgpViewport> {
        val values = runtime.legacy.records.associate { it.key to it.value }
        return StudioIntegrationClaim(
            migrated = (values.getValue(fieldKey("isCgpOwnershipMigrated")) as RawValue.BooleanValue).value,
            ownership = IntegrationOwnership.fromName(values.readText("cgpOwnership")),
            base = values.viewport("cgpBase"),
            applied = values.viewport("cgpApplied"),
        )
    }

    fun publish(
        runtime: StudioRuntimeState,
        claim: StudioIntegrationClaim<CgpViewport>,
    ): StudioRuntimeState = replaceFields(runtime, ownershipFields(claim))

    fun confirmExplicitEnable(runtime: StudioRuntimeState): StudioRuntimeState {
        if (!runtime.codeGlanceLicenseAllowsSync()) return runtime
        val claim = read(runtime)
        return when (claim.ownership) {
            IntegrationOwnership.SUSPENDED ->
                publish(runtime, StudioIntegrationClaim(true, IntegrationOwnership.UNOWNED, null, null))

            IntegrationOwnership.UNOWNED ->
                replaceFields(runtime, mapOf(fieldKey("isCgpOwnershipMigrated") to RawValue.BooleanValue(true)))

            IntegrationOwnership.OWNED, IntegrationOwnership.RECOVERY_PENDING -> runtime
        }
    }

    private fun replaceFields(
        runtime: StudioRuntimeState,
        updates: Map<LegacyFieldKey, RawValue>,
    ): StudioRuntimeState {
        val records =
            runtime.legacy.records.map { field ->
                val value = updates[field.key] ?: return@map field
                if (value == field.value) field else field.copy(value = value)
            }
        return runtime.copy(legacy = runtime.legacy.copy(records = StudioList(records)))
    }

    private fun ownershipFields(claim: StudioIntegrationClaim<CgpViewport>): Map<LegacyFieldKey, RawValue> =
        buildMap {
            put(fieldKey("isCgpOwnershipMigrated"), RawValue.BooleanValue(claim.migrated))
            put(fieldKey("cgpOwnership"), RawValue.Text(claim.ownership.name))
            if (claim.ownership != IntegrationOwnership.SUSPENDED) {
                putViewport("cgpBase", claim.base)
                putViewport("cgpApplied", claim.applied)
            }
        }

    private fun MutableMap<LegacyFieldKey, RawValue>.putViewport(
        prefix: String,
        viewport: CgpViewport?,
    ) {
        put(fieldKey("${prefix}Color"), text(viewport?.color))
        put(fieldKey("${prefix}Border"), text(viewport?.border))
        put(fieldKey("${prefix}Thickness"), RawValue.Integer(viewport?.thickness ?: 0))
    }

    private fun Map<LegacyFieldKey, RawValue>.viewport(prefix: String): CgpViewport? {
        val color = readText("${prefix}Color") ?: return null
        val border = readText("${prefix}Border") ?: return null
        val thickness = getValue(fieldKey("${prefix}Thickness")) as RawValue.Integer
        return CgpViewport(color, border, thickness.value)
    }

    private fun Map<LegacyFieldKey, RawValue>.readText(name: String): String? =
        (getValue(fieldKey(name)) as? RawValue.Text)?.value

    private fun fieldKey(name: String): LegacyFieldKey = LegacyFieldKey(LegacyStore.SETTINGS, name)

    private fun text(value: String?): RawValue = value?.let(RawValue::Text) ?: RawValue.Null
}
