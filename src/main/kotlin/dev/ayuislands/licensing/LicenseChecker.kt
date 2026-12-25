package dev.ayuislands.licensing

import com.intellij.ide.BrowserUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.ui.LicensingFacade
import dev.ayuislands.AyuPlugin
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.fields.resolveEntitlement
import org.jetbrains.annotations.VisibleForTesting
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal enum class LicenseEntitlement {
    LICENSED,
    UNLICENSED,
    UNKNOWN,

    ;

    companion object {
        fun fromName(value: String?): LicenseEntitlement = entries.firstOrNull { it.name == value } ?: UNKNOWN
    }
}

internal data class EntitlementResult(
    val entitlement: LicenseEntitlement,
    val lastLicensedMs: Long,
    val isStampReset: Boolean = false,
)

/**
 * Resolves the effective runtime entitlement without reading or mutating application state.
 *
 * | Marketplace result | Stored stamp | Runtime entitlement | Stored stamp result |
 * |---|---|---|---|
 * | `true` | any | `LICENSED` | monotonic maximum with `nowMs` |
 * | `null` | any | `UNKNOWN` | unchanged |
 * | `false` | future | `UNLICENSED` | reset to zero |
 * | `false` | within 48-hour grace | `LICENSED` | unchanged |
 * | `false` | expired or absent | `UNLICENSED` | unchanged |
 */
internal fun resolveEntitlement(
    rawLicense: Boolean?,
    lastLicensedMs: Long,
    nowMs: Long,
): EntitlementResult =
    when {
        rawLicense == true ->
            EntitlementResult(
                entitlement = LicenseEntitlement.LICENSED,
                lastLicensedMs = maxOf(lastLicensedMs, nowMs),
            )
        rawLicense == null ->
            EntitlementResult(
                entitlement = LicenseEntitlement.UNKNOWN,
                lastLicensedMs = lastLicensedMs,
            )
        lastLicensedMs > nowMs ->
            EntitlementResult(
                entitlement = LicenseEntitlement.UNLICENSED,
                lastLicensedMs = 0,
                isStampReset = true,
            )
        remainingGraceMs(lastLicensedMs, nowMs) != null ->
            EntitlementResult(
                entitlement = LicenseEntitlement.LICENSED,
                lastLicensedMs = lastLicensedMs,
            )
        else ->
            EntitlementResult(
                entitlement = LicenseEntitlement.UNLICENSED,
                lastLicensedMs = lastLicensedMs,
            )
    }

internal fun LicenseEntitlement.licenseRecheckDelayMs(
    lastLicensedMs: Long,
    nowMs: Long,
): Long? = if (this == LicenseEntitlement.LICENSED) remainingGraceMs(lastLicensedMs, nowMs) else null

private fun remainingGraceMs(
    lastLicensedMs: Long,
    nowMs: Long,
): Long? {
    if (lastLicensedMs !in 1..nowMs) return null
    return (OFFLINE_GRACE_MS - (nowMs - lastLicensedMs)).takeIf { it > 0 }
}

object LicenseChecker {
    const val PRODUCT_CODE = "PAYUISLANDS"

    private val LOG = logger<LicenseChecker>()
    private val verifier = LicenseVerifier()

    /**
     * Test seam for the wall-clock reads inside [isLicensedOrGrace].
     *
     * Production code uses the real system clock; tests can pin it to a deterministic
     * value to exercise the rollback guard and grace-window boundaries without relying
     * on real-time jitter. Always restore the default supplier in a tearDown to avoid
     * leaking state across tests.
     */
    @VisibleForTesting
    @Volatile
    internal var nowMsSupplier: () -> Long = System::currentTimeMillis

    /**
     * Test seam for the UTC "today" read inside [getTrialDaysRemaining]. Same rules
     * as [nowMsSupplier] — overridable in tests, must be reset in teardown.
     */
    @VisibleForTesting
    @Volatile
    internal var todayUtcSupplier: () -> LocalDate = { LocalDate.now(ZoneId.of("UTC")) }

    /**
     * Check license state.
     *
     * @return true if licensed/trial active, false if not licensed,
     *         null if LicensingFacade not yet initialized.
     */
    fun isLicensed(): Boolean? {
        if (isDevBuild()) return true
        val facade = LicensingFacade.getInstance() ?: return null
        val stamp = facade.getConfirmationStamp(PRODUCT_CODE)
        if (stamp == null) {
            LOG.info("License stamp: null (no confirmation from Marketplace)")
            return false
        }
        val result =
            when {
                stamp.startsWith("key:") -> verifier.isKeyValid(stamp.substring(KEY_PREFIX_LENGTH))
                stamp.startsWith("stamp:") -> verifier.isStampValid(stamp.substring(STAMP_PREFIX_LENGTH))
                stamp.startsWith("eval:") -> true
                else -> false
            }
        if (!result) {
            LOG.info("License stamp validation failed: ${stamp.take(STAMP_LOG_PREFIX_LENGTH)}...")
        }
        return result
    }

    /** Read the current Marketplace result and the last accepted grace timestamp. */
    fun isLicensedOrGrace(): Boolean = hasAccess(retainConfirmed = true)

    /** A missing Marketplace response can preserve effects but cannot authorize a new edit. */
    internal fun canEditPremiumSettings(): Boolean = hasAccess(retainConfirmed = false)

    private fun hasAccess(retainConfirmed: Boolean): Boolean {
        val runtime =
            service<StudioService>()
                .application.platform.studio
                .confirmedDocument()
                ?.runtime
        val rawLicense = isLicensed()
        val observedAtMs = nowMsSupplier()
        val observed =
            runtime?.resolveEntitlement(rawLicense, observedAtMs) ?: resolveEntitlement(rawLicense, 0, observedAtMs)
        return when (observed.entitlement) {
            LicenseEntitlement.LICENSED -> true
            LicenseEntitlement.UNLICENSED -> false
            LicenseEntitlement.UNKNOWN ->
                retainConfirmed && runtime?.confirmedEntitlement() != LicenseEntitlement.UNLICENSED
        }
    }

    /** Open the JetBrains registration / purchase dialog. */
    fun requestLicense(message: String) {
        ApplicationManager.getApplication().invokeLater({
            LOG.info("Opening Ayu Islands Marketplace license page: $message")
            BrowserUtil.browse(MARKETPLACE_URL)
        }, ModalityState.nonModal())
    }

    /** Show one-time conversion-oriented notification after trial expiry. */
    fun notifyTrialExpired(project: Project?) {
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(
                "Ayu Islands trial ended",
                "Your appearance preferences are saved. " +
                    "A license re-enables glow, accent toggles, auto-fit, and plugin sync.",
                NotificationType.INFORMATION,
            ).addAction(
                object : NotificationAction("Get license") {
                    override fun actionPerformed(
                        e: AnActionEvent,
                        notification: Notification,
                    ) {
                        notification.expire()
                        requestLicense(NOTIFICATION_GROUP)
                    }
                },
            ).notify(project)
    }

    /**
     * Calculate remaining trial days from [LicensingFacade] expiration date.
     *
     * JetBrains Marketplace stores the expiration as UTC midnight. Converting to
     * [ZoneId.systemDefault] before extracting the date shifts it 1 day backward
     * for timezones west of UTC, causing premature trial lockout. We extract the
     * date in UTC instead so the day boundary matches the Marketplace's intent.
     *
     * @return days remaining (>= 0), or null if not on trial / facade unavailable / already expired.
     */
    fun getTrialDaysRemaining(): Long? {
        val facade = LicensingFacade.getInstance() ?: return null
        if (!facade.isEvaluationLicense) return null
        val expirationDate = facade.getExpirationDate(PRODUCT_CODE) ?: return null
        val expirationDay = expirationDate.toInstant().atZone(ZoneId.of("UTC")).toLocalDate()
        val today = todayUtcSupplier()
        val days = ChronoUnit.DAYS.between(today, expirationDay)
        return if (days >= 0) days else null
    }

    private const val KEY_PREFIX_LENGTH = 4
    private const val STAMP_PREFIX_LENGTH = 6
    private const val STAMP_LOG_PREFIX_LENGTH = 10
    private const val MARKETPLACE_URL = "https://plugins.jetbrains.com/plugin/30373-ayu-islands"

    /**
     * Dev mode: requires all three gates to match. Each gate alone is bypassable
     * with an end-user sysprop; all three together demand a Gradle-produced sandbox
     * install, which requires compiling from source — at which point the user is
     * already a developer and "bypassing" is moot.
     *
     *  1. `-Dayu.islands.dev=true` — explicit opt-in.
     *  2. `PathManager.getConfigPath()` under `idea-sandbox` — the config dir that
     *     `runIde` creates. An attacker can forge this with `-Didea.config.path`,
     *     so it is insufficient on its own.
     *  3. Plugin install path under `idea-sandbox` — `runIde` installs the plugin
     *     under `build/idea-sandbox/plugins/`. Production installs sit under the
     *     user's JetBrains plugins dir or are bundled in the IDE. The IDE discovers
     *     plugin paths from its filesystem scan, not from a JVM sysprop, so this
     *     gate is not trivially forgeable.
     */
    private fun isDevBuild(): Boolean {
        if (System.getProperty("ayu.islands.dev") != "true") return false
        val configPath = PathManager.getConfigPath()
        if (!configPath.contains("idea-sandbox")) return false
        // Reaching this branch means the operator explicitly requested dev
        // mode AND IDE is in a sandbox config — so a `false` return from here
        // is a SURPRISING demotion and must be auditable. INFO (not DEBUG)
        // so the message lands in `idea.log` without enabling category-level
        // debug; the two preconditions above guarantee this branch can't spam
        // regular users (only dev sandboxes ever reach it). Both descriptor-
        // null and pluginPath-null paths are logged for symmetry.
        val descriptor = AyuPlugin.findLoadedPlugin(AyuPlugin.ID)
        val pluginPath = descriptor?.pluginPath?.toString().orEmpty()
        val isDev = pluginPath.contains("idea-sandbox")
        if (!isDev) {
            LOG.info(
                "isDevBuild: returning false despite dev sandbox request — " +
                    "descriptor=${descriptor != null}, pluginPath=$pluginPath",
            )
        }
        return isDev
    }
}

/** Displays the shared countdown after the caller records the due warning markers. */
internal fun notifyTrialExpiryWarning(
    project: Project?,
    daysRemaining: Long,
) {
    NotificationGroupManager
        .getInstance()
        .getNotificationGroup(NOTIFICATION_GROUP)
        .createNotification(
            "Ayu Islands trial: $daysRemaining days remaining",
            "Glow, accent toggles, auto-fit, and plugin sync " +
                "will revert to defaults when your trial ends. " +
                "A license keeps them \u2014 one-time, forever.",
            NotificationType.INFORMATION,
        ).addAction(
            object : NotificationAction("Get license") {
                override fun actionPerformed(
                    e: AnActionEvent,
                    notification: Notification,
                ) {
                    notification.expire()
                    LicenseChecker.requestLicense(NOTIFICATION_GROUP)
                }
            },
        ).notify(project)
}

private const val NOTIFICATION_GROUP = "Ayu Islands"
private const val MS_PER_HOUR = 3_600_000L
private const val OFFLINE_GRACE_HOURS = 48L
private const val OFFLINE_GRACE_MS = OFFLINE_GRACE_HOURS * MS_PER_HOUR
