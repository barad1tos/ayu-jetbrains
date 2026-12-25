package dev.ayuislands.accent.elements

import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.ChromeBaseColors
import dev.ayuislands.accent.ChromeTarget
import dev.ayuislands.accent.ChromeTintBlender
import dev.ayuislands.accent.ChromeTintContext
import dev.ayuislands.accent.ClassFqn
import dev.ayuislands.accent.LiveChromeRefresher
import dev.ayuislands.accent.TintIntensity
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.accent.putAccentUiDefault
import dev.ayuislands.settings.AyuIslandsSettings
import java.awt.Color

internal class ChromeTintColors(
    val backgrounds: Map<String, Color>,
    val foregrounds: Map<String, Color>,
    val clearedBackgrounds: List<String>,
    val peerTarget: ChromeTarget?,
)

/**
 * Base class for chrome tinting [AccentElement]s.
 *
 * The five chrome elements (`StatusBarElement`, `MainToolbarElement`,
 * `NavBarElement`, `PanelBorderElement`, `ToolWindowStripeElement`) share the
 * same recipe: read intensity → for each bg key → [ChromeBaseColors.get] →
 * [ChromeTintBlender.blend] → [putAccentUiDefault] → sample WCAG foreground → write to
 * fg keys → push tinted background to the live peer via [LiveChromeRefresher].
 * Revert mirrors it: null every key, clear the peer. This base centralises the
 * template so subclasses declare *what* to tint:
 *
 *  - [backgroundKeys] — every UIManager key that receives a tinted color on apply
 *    and is nulled on revert.
 *  - [foregroundKeys] — every UIManager key that receives a WCAG-picked contrast
 *    color on apply and is nulled on revert. May be empty (e.g. panel borders).
 *  - [foregroundTextTarget] — WCAG minimum-ratio band the picker must satisfy.
 *    `PRIMARY_TEXT` for widget text (4.5:1), `ICON` for stripe buttons (3.0:1).
 *  - [peerTarget] — typed description of the Swing peer to refresh. `null` means
 *    no live peer walk (element only writes UIManager keys).
 *  - [isEnabled] — optional gate. `MainToolbarElement` overrides this to
 *    short-circuit `apply` when JBR custom decorations are inactive. `revert`
 *    ignores it so keys written before the gate flipped are still cleaned up.
 *
 * Elements with split-fg pick requirements (StatusBar's normal vs hover fg,
 * ToolWindowStripe's stripe vs selected fg) override [foregroundColors] to pick
 * the contrast per sampling-bg; the default implementation picks one contrast
 * color against the first tinted background key and writes it to every entry in
 * [foregroundKeys].
 *
 * Elements with first-apply diagnostic logging (PanelBorder, ToolWindowStripe)
 * stay in their own subclass because the one-shot gate is per-element state and
 * the logged fields (keysSeen / keysMissed / walk target class) differ per
 * element.
 *
 * EDT: palette and peer writes are applied on the event dispatch thread.
 */
abstract class AbstractChromeElement : AccentElement {
    /** UIManager keys that receive a tinted color on apply, nulled on revert. */
    protected abstract val backgroundKeys: List<String>

    /** UIManager keys that receive a WCAG-picked contrast color on apply, nulled on revert. May be empty. */
    protected abstract val foregroundKeys: List<String>

    protected open val clearedBackgroundKeys: List<String> get() = emptyList()

    /** WCAG target band for the contrast pick. [foregroundKeys] empty → ignored. */
    protected abstract val foregroundTextTarget: WcagForeground.TextTarget

    /** Typed peer descriptor for [LiveChromeRefresher]. `null` skips the live peer walk. */
    protected abstract val peerTarget: ChromeTarget?

    /** Gate for `apply` (MainToolbar uses this for the probe). Always `true` by default. `revert` ignores it. */
    protected open val isEnabled: Boolean
        get() = true

    internal val tintKeys: List<String>
        get() =
            buildList {
                addAll(backgroundKeys)
                addAll(clearedBackgroundKeys)
                addAll(foregroundKeys)
            }
    internal val tintBackgroundKeys: List<String> get() = backgroundKeys

    internal fun prepareTintColors(
        color: Color,
        intensity: TintIntensity,
    ): ChromeTintColors? {
        if (!isEnabled) return null
        val backgrounds = tintBackgrounds(color, intensity).toMap()
        if (backgrounds.isEmpty()) return null
        return ChromeTintColors(backgrounds, foregroundColors(backgrounds), clearedBackgroundKeys, peerTarget)
    }

    private fun tintBackgrounds(
        color: Color,
        intensity: TintIntensity,
    ): Sequence<Pair<String, Color>> =
        backgroundKeys.asSequence().mapNotNull { key ->
            ChromeBaseColors[key]?.let { base -> key to ChromeTintBlender.blend(color, base, intensity) }
        }

    override fun apply(color: Color) {
        applyTint(
            color = color,
            canHandleEmpty = true,
            claimOwnership = {},
        )
    }

    internal fun applyExternal(
        color: Color,
        claimOwnership: () -> Unit,
    ) {
        applyTint(
            color = color,
            canHandleEmpty = false,
            claimOwnership = claimOwnership,
        )
    }

    private fun applyTint(
        color: Color,
        canHandleEmpty: Boolean,
        claimOwnership: () -> Unit,
    ) {
        if (!isEnabled) return
        val state = AyuIslandsSettings.getInstance().state
        val intensity =
            ChromeTintContext.currentIntensity(
                state?.chromeTintIntensity?.let(TintIntensity::of) ?: TintIntensity.DEFAULT,
            )
        val tintedBackgrounds = LinkedHashMap<String, Color>()
        var hasClaimedOwnership = false
        for (background in tintBackgrounds(color, intensity)) {
            val key = background.first
            val tinted = background.second
            if (!hasClaimedOwnership) {
                // Claim before the scoped write: property listeners can throw
                // after the native table has already changed.
                claimOwnership()
                hasClaimedOwnership = true
            }
            putAccentUiDefault(key, tinted)
            ChromeBaseColors.rememberPluginTint(key, tinted)
            tintedBackgrounds[key] = tinted
        }
        if (tintedBackgrounds.isEmpty() && !canHandleEmpty) return
        onBackgroundsTinted(tintedBackgrounds)
        for (entry in foregroundColors(tintedBackgrounds).entries) putAccentUiDefault(entry.key, entry.value)
        val samplingBg = tintedBackgrounds.values.firstOrNull()
        if (samplingBg != null) {
            refreshPeer(samplingBg)
        }
    }

    override fun revert() {
        for (key in backgroundKeys) {
            putAccentUiDefault(key, null)
            ChromeBaseColors.forgetPluginTint(key)
        }
        for (key in foregroundKeys) {
            putAccentUiDefault(key, null)
        }
        clearPeer()
    }

    /**
     * Hook for subclasses that need to observe which bg keys resolved vs missed
     * without rewriting the whole apply template. Default no-op. PanelBorder and
     * ToolWindowStripe use this for their first-apply M-3 diagnostic log.
     */
    protected open fun onBackgroundsTinted(tintedBackgrounds: Map<String, Color>) {
        // default no-op
    }

    /**
     * Default single-contrast fg write: samples [WcagForeground.pickForeground]
     * against the first tinted background and writes that color to every entry
     * in [foregroundKeys]. Subclasses with non-default fg-pick semantics override
     * this — currently `StatusBarElement` (single light-family pick against the
     * opaque root bg, fan-out to every Breadcrumbs state) and
     * `ToolWindowStripeElement` (per-stripe vs selected sample).
     */
    protected open fun foregroundColors(tintedBackgrounds: Map<String, Color>): Map<String, Color> {
        if (foregroundKeys.isEmpty()) return emptyMap()
        val samplingBg = tintedBackgrounds.values.firstOrNull() ?: return emptyMap()
        val contrast = WcagForeground.pickForeground(samplingBg, foregroundTextTarget)
        return foregroundKeys.associateWith { contrast }
    }

    /**
     * Dispatches the live peer refresh to [LiveChromeRefresher] per the typed
     * [peerTarget]. Subclasses never touch the [LiveChromeRefresher] surface
     * directly.
     */
    private fun refreshPeer(color: Color) {
        val target = peerTarget ?: return
        LiveChromeRefresher.refresh(target, color)
    }

    /** Pattern G mirror of [refreshPeer] — unconditional, ignores [isEnabled]. */
    private fun clearPeer() {
        val target = peerTarget ?: return
        LiveChromeRefresher.clear(target)
    }

    /**
     * Helper for subclasses that need to look up a [ClassFqn] for a constant peer
     * class name. Exposed here so per-element code can keep its PEER_CLASS string
     * constants collocated with the element's KDoc (where the javap verification
     * reasoning lives) without each subclass having to re-import [ClassFqn].
     */
    protected fun classFqn(value: String): ClassFqn = ClassFqn.require(value)
}
