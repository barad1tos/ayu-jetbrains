package dev.ayuislands.accent

import com.intellij.ui.ColorUtil
import dev.ayuislands.accent.elements.linkUiKeys
import dev.ayuislands.accent.elements.progressBarUiKeys
import dev.ayuislands.accent.elements.scrollbarUiKeys
import dev.ayuislands.accent.elements.searchResultUiKeys
import dev.ayuislands.glow.GlowTabMode
import java.awt.Color
import javax.swing.SwingUtilities
import javax.swing.UIDefaults
import javax.swing.UIManager

// UIDefaults is a heterogeneous native table; null here means an absent raw override.
internal data class UiOverrideValue(
    val raw: Any?,
)

internal sealed interface UiOverrideState {
    data object Unowned : UiOverrideState

    data class Owned(
        val original: UiOverrideValue,
        val expected: UiOverrideValue,
    ) : UiOverrideState

    data object Relinquished : UiOverrideState
}

internal data class UiOverrideTransition(
    val next: UiOverrideState,
    val write: UiOverrideValue? = null,
)

/** Decides a single override transition without consulting platform state. */
internal fun planUiOverride(
    state: UiOverrideState,
    observed: UiOverrideValue,
    requested: UiOverrideValue?,
): UiOverrideTransition {
    val owned = state as? UiOverrideState.Owned
    val stillOwned = owned != null && observed.raw === owned.expected.raw
    if (requested == null) {
        return UiOverrideTransition(UiOverrideState.Unowned, if (stillOwned) owned.original else null)
    }
    return when {
        state == UiOverrideState.Unowned -> UiOverrideTransition(UiOverrideState.Owned(observed, requested), requested)
        owned != null && stillOwned -> UiOverrideTransition(UiOverrideState.Owned(owned.original, requested), requested)
        else -> UiOverrideTransition(UiOverrideState.Relinquished)
    }
}

/** Settles writes using the actual result, including listeners that mutate or throw. */
internal fun settleUiOverride(
    before: UiOverrideState,
    observed: UiOverrideValue,
    transition: UiOverrideTransition,
    actual: UiOverrideValue,
): UiOverrideState =
    when {
        transition.write == null || actual.raw === transition.write.raw -> transition.next
        actual.raw === observed.raw -> before
        transition.next == UiOverrideState.Unowned -> UiOverrideState.Unowned
        else -> UiOverrideState.Relinquished
    }

/** Recovers a savepoint without claiming values installed by another writer. */
internal fun recoverUiOverride(
    previous: UiOverrideState,
    current: UiOverrideState?,
    observed: UiOverrideValue,
): UiOverrideState =
    when {
        previous is UiOverrideState.Owned && observed.raw === previous.expected.raw -> previous
        current is UiOverrideState.Owned && observed.raw === current.original.raw -> previous
        current is UiOverrideState.Owned && observed.raw === current.expected.raw -> current
        current == UiOverrideState.Unowned || previous == UiOverrideState.Relinquished -> previous
        else -> UiOverrideState.Relinquished
    }

/** Owns only proven developer overrides across successful applies; all effects run on EDT. */
internal class UiDefaultsOwnership {
    private var defaults: UIDefaults? = null
    private val claims = linkedMapOf<String, UiOverrideState>()

    fun record(checkpoint: UiDefaultsCheckpoint) {
        val table = currentDefaults()
        val saved = claims.toMap()
        checkpoint.onRestore {
            if (currentDefaults() === table) {
                for (key in (saved.keys + claims.keys)) {
                    val observed = readRawUiDefault(table, key)
                    val previous = saved[key] ?: UiOverrideState.Unowned
                    val current = claims[key]
                    claims[key] = recoverUiOverride(previous, current, UiOverrideValue(observed))
                }
            }
        }
    }

    fun put(
        key: String,
        value: Any?,
        checkpoint: UiDefaultsCheckpoint,
    ) {
        change(key, UiOverrideValue(value), checkpoint)
    }

    /** Captures the raw field and ownership transition before either is changed. */
    fun prepareOverride(
        key: String,
        requested: UiOverrideValue?,
        checkpoint: UiDefaultsCheckpoint,
    ): PreparedOverride? {
        val table = currentDefaults()
        val captured = claims[key]
        val previous = captured ?: UiOverrideState.Unowned
        val observed = UiOverrideValue(readRawUiDefault(table, key))
        val transition = planUiOverride(previous, observed, requested)
        val value = transition.write
        val native =
            if (value != null) {
                checkpoint.prepare(key, value.raw) ?: return null
            } else {
                if (transition.next == previous) return null
                checkpoint.observe(key)
            }
        return PreparedOverride(native, checkpoint, captured, transition)
    }

    internal inner class PreparedOverride(
        val observation: UiDefaultObservation,
        private val checkpoint: UiDefaultsCheckpoint,
        private val captured: UiOverrideState?,
        private val transition: UiOverrideTransition,
    ) {
        private val table = observation.target.defaults
        private val key = observation.key
        private val previous = captured ?: UiOverrideState.Unowned
        private val observed = UiOverrideValue(observation.before)
        private var isClaimOnlyApplied = false

        val planned: Any?
            get() = if (observation is UiDefaultWrite) observation.planned else observation.before

        fun apply(): Boolean {
            if (!isCurrentTarget() || claims[key] !== captured) {
                checkpoint.discard(observation)
                return false
            }
            val native = observation
            if (native is UiDefaultWrite) return applyWrite(native)
            if (!checkpoint.confirm(native)) return false
            installClaim()
            isClaimOnlyApplied = true
            return true
        }

        fun observe(): AccentWriteState {
            val state = checkpoint.stateOf(observation)
            return when {
                state == AccentWriteState.RELINQUISHED -> state
                state == AccentWriteState.OWNED || isClaimOnlyApplied ->
                    if (stillOwnsClaim()) AccentWriteState.OWNED else AccentWriteState.RELINQUISHED
                else -> state
            }
        }

        fun restore(isBlocked: Boolean) {
            checkpoint.restoreFields(if (isBlocked) setOf(key) else emptySet())
            isClaimOnlyApplied = false
        }

        fun accept() = checkpoint.commit()

        fun relinquish() {
            val claim = claims[key]
            if (isCurrentTarget() && isOwnedClaim(claim)) claims[key] = UiOverrideState.Relinquished
            checkpoint.commit()
            isClaimOnlyApplied = false
        }

        private fun applyWrite(write: UiDefaultWrite): Boolean =
            try {
                checkpoint.apply(write, ::installClaim)
            } finally {
                if (stillOwnsClaim()) {
                    claims[key] =
                        settleUiOverride(previous, observed, transition, UiOverrideValue(readRawUiDefault(table, key)))
                }
            }

        private fun installClaim() {
            claims[key] = transition.next
            checkpoint.onRestore {
                if (stillOwnsClaim()) {
                    val actual = UiOverrideValue(readRawUiDefault(table, key))
                    claims[key] = recoverUiOverride(rollbackClaim(), transition.next, actual)
                }
            }
        }

        private fun rollbackClaim(): UiOverrideState =
            if (previous is UiOverrideState.Owned && previous.expected.raw !== observed.raw) {
                UiOverrideState.Relinquished
            } else {
                previous
            }

        private fun stillOwnsClaim() = isCurrentTarget() && claims[key] === transition.next

        private fun isCurrentTarget() = observation.target.isCurrent() && defaults === table

        private fun isOwnedClaim(claim: UiOverrideState?): Boolean =
            claim is UiOverrideState.Owned && (claim === captured || claim === transition.next)
    }

    /** Restores only surviving claims, reobserving each key after earlier listeners have run. */
    fun restore(
        keys: Set<String>? = null,
        checkpoint: UiDefaultsCheckpoint? = null,
    ) {
        currentDefaults()
        var failure: Throwable? = null
        for (key in (keys ?: claims.keys.toSet())) {
            val error = runCatching { change(key, null, checkpoint) }.exceptionOrNull()
            if (error is VirtualMachineError) throw error
            if (error != null) failure = combineUiFailures(failure, error)
        }
        failure?.let { throw it }
    }

    fun ownsAny(keys: Set<String>): Boolean {
        val table = currentDefaults()
        return keys.any { key ->
            val claim = claims[key]
            claim is UiOverrideState.Owned && readRawUiDefault(table, key) === claim.expected.raw
        }
    }

    private fun change(
        key: String,
        requested: UiOverrideValue?,
        checkpoint: UiDefaultsCheckpoint?,
    ) {
        val table = currentDefaults()
        val before = claims[key] ?: UiOverrideState.Unowned
        val observed = UiOverrideValue(readRawUiDefault(table, key))
        val transition = planUiOverride(before, observed, requested)
        claims[key] = transition.next
        val write = transition.write ?: return
        try {
            if (checkpoint == null) UIManager.put(key, write.raw) else checkpoint.put(key, write.raw)
        } finally {
            // A nested apply may have installed a newer claim while a property listener ran.
            if (claims[key] === transition.next) {
                claims[key] =
                    settleUiOverride(before, observed, transition, UiOverrideValue(readRawUiDefault(table, key)))
            }
        }
    }

    private fun currentDefaults(): UIDefaults {
        check(SwingUtilities.isEventDispatchThread()) { "UI defaults ownership must run on EDT" }
        val current = UIManager.getDefaults()
        if (defaults !== current) {
            claims.clear()
            defaults = current
        }
        return current
    }
}

internal val uiDefaultsOwner = UiDefaultsOwnership()

// Declarative keys are shared by palette generation and ownership release.
internal object AccentUiKeys {
    val accent =
        listOf(
            // GotItTooltip
            "GotItTooltip.background",
            "GotItTooltip.borderColor",
            // Default button
            "Button.default.startBackground",
            "Button.default.endBackground",
            // Focus border
            "Component.focusedBorderColor",
            "Component.focusColor",
            // Drag and drop
            "DragAndDrop.borderColor",
            // Trial widget
            "TrialWidget.Alert.borderColor",
            "TrialWidget.Alert.foreground",
            // Native tab indicators and editor tab underline
            "ToolWindow.HeaderTab.underlineColor",
            "TabbedPane.underlineColor",
            TAB_UNDERLINE,
        )
    val foregrounds =
        listOf("GotItTooltip.foreground", "GotItTooltip.Button.foreground", "GotItTooltip.Header.foreground")
    val borders =
        listOf("Button.default.focusedBorderColor", "Button.default.startBorderColor", "Button.default.endBorderColor")
    const val TAB_UNDERLINE = "EditorTabs.underlinedBorderColor"
    const val TAB_BACKGROUND = "EditorTabs.underlinedTabBackground"
    const val TAB_UNDERLINE_HEIGHT = "EditorTabs.underlineHeight"
    const val TAB_UNDERLINE_ARC = "EditorTabs.underlineArc"
    const val ISLAND_ARC = "Island.arc"
    val colors =
        buildSet {
            addAll(accent)
            addAll(foregrounds)
            addAll(borders)
            add(TAB_BACKGROUND)
        }
    val tabGeometry = setOf(TAB_UNDERLINE_HEIGHT, TAB_UNDERLINE_ARC)
    val managed = colors + tabGeometry + progressBarUiKeys + scrollbarUiKeys + linkUiKeys + searchResultUiKeys
    const val TAB_ALPHA = 50
    const val DARK_FOREGROUND_RGBA = 0xFF1F2430.toInt()
}

internal fun resolveTabUnderlineHeight(
    mode: GlowTabMode,
    manualHeight: Int,
    syncGlowWidth: Boolean,
    activeGlowWidth: () -> Int?,
): Int = if (mode != GlowTabMode.OFF && syncGlowWidth) activeGlowWidth() ?: manualHeight else manualHeight

internal fun resolveTabUnderlineArc(islandArc: Int): Int = islandArc.takeIf { it > 0 } ?: DEFAULT_TAB_UNDERLINE_ARC

private const val DEFAULT_TAB_UNDERLINE_ARC = 8

internal data class AccentUiPolicy(
    val overrideNative: Boolean,
    val tintTabColors: Boolean,
    val overrideTabGeometry: Boolean,
)

internal fun accentUiPolicy(
    external: Boolean,
    overrideEnabled: Boolean,
    chromeAllowed: Boolean,
    tabMode: GlowTabMode,
): AccentUiPolicy {
    val native = !external || overrideEnabled
    val geometry = !external || (chromeAllowed && tabMode != GlowTabMode.OFF)
    return AccentUiPolicy(native, native || (chromeAllowed && tabMode != GlowTabMode.OFF), geometry)
}

internal data class AccentUiInput(
    val accent: Color,
    val neutral: Color?,
    val tabMode: GlowTabMode,
    val foregroundOnDark: Int,
    val policy: AccentUiPolicy,
)

/** Produces packed ARGB colors; omitted keys are released by the adapter. */
internal fun accentUiPalette(input: AccentUiInput): Map<String, Int?> =
    buildMap {
        if (input.policy.overrideNative) {
            AccentUiKeys.accent.forEach { put(it, input.accent.rgb) }
            val darkAccent = ColorUtil.isDark(input.accent)
            val foreground = if (darkAccent) input.foregroundOnDark else AccentUiKeys.DARK_FOREGROUND_RGBA
            AccentUiKeys.foregrounds.forEach { put(it, foreground) }
            val border = ColorUtil.darker(input.accent, 1)
            AccentUiKeys.borders.forEach { put(it, border.rgb) }
        }
        if (input.policy.tintTabColors) {
            val underline = if (input.tabMode == GlowTabMode.OFF) input.neutral?.rgb else input.accent.rgb
            put(AccentUiKeys.TAB_UNDERLINE, underline)
            val background =
                if (input.tabMode == GlowTabMode.FULL) {
                    ColorUtil.toAlpha(input.accent, AccentUiKeys.TAB_ALPHA).rgb
                } else {
                    0
                }
            put(AccentUiKeys.TAB_BACKGROUND, background)
        }
    }
