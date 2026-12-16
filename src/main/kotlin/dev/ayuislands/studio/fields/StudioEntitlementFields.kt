package dev.ayuislands.studio.fields

import dev.ayuislands.licensing.EntitlementResult
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.licenseRecheckDelayMs
import dev.ayuislands.licensing.resolveEntitlement
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioRuntimeState

private val lastLicensedKey = LegacyFieldKey(LegacyStore.SETTINGS, "lastKnownLicensedMs")
private val confirmedEntitlementKey = LegacyFieldKey(LegacyStore.SETTINGS, "lastConfirmedEntitlement")

internal fun StudioRuntimeState.confirmedEntitlement(): LicenseEntitlement {
    val value = legacy.records.single { it.key == confirmedEntitlementKey }.value
    return LicenseEntitlement.fromName((value as? RawValue.Text)?.value)
}

internal fun StudioRuntimeState.resolveEntitlement(
    rawLicense: Boolean?,
    observedAtMs: Long,
): EntitlementResult = resolveEntitlement(rawLicense, lastLicensedMs(), observedAtMs)

internal fun StudioRuntimeState.licenseRecheckDelayMs(nowMs: Long): Long? =
    confirmedEntitlement().licenseRecheckDelayMs(lastLicensedMs(), nowMs)

internal fun StudioRuntimeState.observeEntitlement(
    rawLicense: Boolean?,
    observedAtMs: Long,
): StudioRuntimeState {
    if (rawLicense == null) return this
    val observed = resolveEntitlement(rawLicense, observedAtMs)
    val records =
        legacy.records.map { field ->
            val value =
                when (field.key) {
                    lastLicensedKey -> RawValue.LongValue(observed.lastLicensedMs)
                    confirmedEntitlementKey -> RawValue.Text(observed.entitlement.name)
                    else -> field.value
                }
            if (value == field.value) field else field.copy(value = value)
        }
    return if (records == legacy.records) this else copy(legacy = legacy.copy(records = StudioList(records)))
}

private fun StudioRuntimeState.lastLicensedMs(): Long =
    (legacy.records.single { it.key == lastLicensedKey }.value as RawValue.LongValue).value
