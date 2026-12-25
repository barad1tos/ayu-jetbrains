package dev.ayuislands.accent

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import org.jetbrains.annotations.TestOnly
import java.awt.Color
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import javax.swing.UIManager

object AccentResolver {
    enum class Source {
        PROJECT_OVERRIDE,
        FORCED_LANGUAGE_OVERRIDE,
        LANGUAGE_OVERRIDE,
        LANGUAGE_FALLBACK_OVERRIDE,
        PROJECT_FALLBACK,
        MATERIAL_THEME,
        IDE_ACCENT,
        EXTERNAL_ACCENT,
        GLOBAL,
    }

    private val LOG = logger<AccentResolver>()

    /**
     * Per-failure-mode warn gates for [projectKey] — see the [projectKey] KDoc for why.
     * Split across two gates so a project that previously hit one failure mode can still log
     * the other: a project whose `basePath` throws once, then later hands back a path whose
     * canonicalization fails, must not have the second warn silently dropped by a shared gate.
     */
    private val basePathWarnGate = OneShotProjectGate()
    private val canonicalWarnGate = OneShotProjectGate()

    private val uiColorProviderOverride = ThreadLocal<(String) -> Color?>()

    private fun uiColor(key: String): Color? = uiColorProviderOverride.get()?.invoke(key) ?: UIManager.getColor(key)

    /**
     * Human-readable label for the winning source, suitable for tooltips and Settings
     * "Currently active: …" readouts, including the Quick Switcher chip tooltip.
     *
     * Pure pattern-match over the closed [Source] enum; no IO, no reflection.
     * Pattern L regression lock lives in `AccentResolverSourceLabelTest` —
     * adding a new [Source] value without extending this helper fails the
     * `Source.entries.size == 9` assertion so silent "Global" fallback drift
     * cannot land.
     */
    fun sourceLabel(source: Source): String =
        when (source) {
            Source.PROJECT_OVERRIDE -> "Project override"
            Source.FORCED_LANGUAGE_OVERRIDE -> "Forced language override"
            Source.LANGUAGE_OVERRIDE -> "Language override"
            Source.LANGUAGE_FALLBACK_OVERRIDE -> "Language fallback override"
            Source.PROJECT_FALLBACK -> "Project fallback"
            Source.MATERIAL_THEME -> "Material Theme"
            Source.IDE_ACCENT -> "IDE accent"
            Source.EXTERNAL_ACCENT -> "External accent"
            Source.GLOBAL -> "Global"
        }

    // UI-color-dependent helpers stay in this object for uiColorProviderOverride access.

    internal inline fun resolveExternal(
        source: String?,
        fallback: String?,
        overrideWinner: () -> ResolvedAccent?,
    ): ResolvedAccent {
        if (ExternalAccentSource.fromName(source) == ExternalAccentSource.MANUAL) return storedExternalAccent(fallback)
        overrideWinner()?.let { return it }
        uiColorAccent(MATERIAL_ACCENT_KEY, Source.MATERIAL_THEME)?.let { return it }
        uiColorAccent(COMPONENT_ACCENT_KEY, Source.IDE_ACCENT)?.let { return it }
        uiColorAccent(ACTIONS_BLUE_KEY, Source.IDE_ACCENT)?.let { return it }
        return storedExternalAccent(fallback)
    }

    private fun uiColorAccent(
        key: String,
        source: Source,
    ): ResolvedAccent? = uiColor(key)?.let { ResolvedAccent(source, it.toHex()) }

    /**
     * Stable key for a [project]: the canonicalized absolute path of `basePath`.
     * Returns `null` when:
     *  - the project has no base path
     *  - the project is being disposed concurrently (basePath / name access throws
     *    `AlreadyDisposedException` — possible when focus swap / rotation races with
     *    a project-close event)
     *  - canonicalization throws (permission error, symlink loop, missing directory,
     *    network-share unreachable)
     *
     * Failures are logged once per project per failure mode — this runs on hot paths
     * (focus swap, rotation tick) so we guard against log spam via per-mode
     * [OneShotProjectGate]s ([basePathWarnGate] and [canonicalWarnGate]). `basePath` /
     * `name` access are each wrapped in [runCatchingPreservingCancellation] so a race
     * mid-dispose degrades to "return null" silently instead of escalating through the
     * resolver — while still letting [kotlin.coroutines.cancellation.CancellationException]
     * propagate, since the resolver is reachable from coroutine contexts
     * (`StudioStartupActivity.execute`) where swallowing cancellation would keep
     * a cancelled coroutine alive past its structured-concurrency boundary.
     */
    fun projectKey(project: Project): String? {
        val raw =
            runCatchingPreservingCancellation { project.basePath }
                .onFailure { exception ->
                    // Symmetric with the canonicalization branch below: a platform regression
                    // making `project.basePath` throw for any project type would silently
                    // demote every project to global accent without a breadcrumb unless we
                    // log here too. `project.name` is read defensively for the same reason —
                    // when basePath throws, name access is likely to throw from the same
                    // mid-dispose race, and we'd rather log a marker than a NPE.
                    if (basePathWarnGate.tryAcquire(project)) {
                        val name =
                            runCatchingPreservingCancellation { project.name }
                                .getOrDefault("<disposed>")
                        LOG.warn(
                            "Failed to read basePath for project '$name'; falling back to global accent",
                            exception,
                        )
                    }
                }.getOrNull() ?: return null
        return runCatchingPreservingCancellation { File(raw).canonicalPath }
            .onFailure { exception ->
                if (canonicalWarnGate.tryAcquire(project)) {
                    val name =
                        runCatchingPreservingCancellation { project.name }
                            .getOrDefault("<disposed>")
                    LOG.warn(
                        "Failed to canonicalize basePath for '$name' ($raw); " +
                            "project-override resolution will fall back to global accent",
                        exception,
                    )
                }
            }.getOrNull()
    }

    /**
     * Test-only seam: clear both warn gates so each test gets a fresh budget. Without this,
     * `object`-scoped state leaks across test methods when a Project mock happens to be
     * reused, silently dropping dedup-assertable warns under test-ordering variance.
     */
    @TestOnly
    internal fun resetWarnGatesForTest() {
        basePathWarnGate.clear()
        canonicalWarnGate.clear()
    }

    @TestOnly
    internal fun resetUiColorProviderForTest() {
        uiColorProviderOverride.remove()
    }

    @TestOnly
    internal fun <T> withUiColorProviderForTest(
        provider: (String) -> Color?,
        block: () -> T,
    ): T {
        val previous = uiColorProviderOverride.get()
        uiColorProviderOverride.set(provider)
        return try {
            block()
        } finally {
            if (previous == null) {
                uiColorProviderOverride.remove()
            } else {
                uiColorProviderOverride.set(previous)
            }
        }
    }

    /**
     * One-shot per-project warn gate. [tryAcquire] returns `true` the first time a given
     * project is seen and `false` on every subsequent call — so hot-path callers can emit
     * a warn at first failure without spamming idea.log every focus swap / rotation tick.
     *
     * Backed by a synchronized WeakHashMap because the resolver is called from multiple
     * threads (EDT from the AWT listener, coroutine from
     * [dev.ayuislands.studio.StudioStartupActivity], background from rotation). Weak references
     * let entries age out with project disposal, so long-running IDE sessions don't
     * accumulate unbounded gate state as projects open and close.
     *
     * Encapsulated as its own type so the invariant ("membership = warn-has-fired; only
     * `add()`'s return value is load-bearing") lives in the type instead of comments, and
     * the `Set.clear / contains / remove / iterate` surface is hidden from callers.
     */
    private class OneShotProjectGate {
        private val seen: MutableSet<Project> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        fun tryAcquire(project: Project): Boolean = seen.add(project)

        fun clear() {
            seen.clear()
        }
    }

    private const val MATERIAL_ACCENT_KEY = "material.accent"
    private const val COMPONENT_ACCENT_KEY = "Component.accentColor"
    private const val ACTIONS_BLUE_KEY = "Actions.Blue"
}

private fun Color.toHex(): String = "#%02X%02X%02X".format(Locale.ROOT, red, green, blue)

/**
 * Winning `(source, hex)` pair of one override-ladder walk. Produced by
 * [AccentResolutionChainBuilder.overrideWinner] and by the global / external
 * fallbacks in [AccentResolver]; the `hex` is non-null by construction so no
 * consumer needs a defensive null check before handing it to the applicator.
 */
internal data class ResolvedAccent(
    val source: AccentResolver.Source,
    val hex: String,
)

private fun storedExternalAccent(raw: String?): ResolvedAccent {
    val hex = AccentHex.of(raw)?.value ?: AyuVariant.MIRAGE.defaultAccent
    return ResolvedAccent(AccentResolver.Source.EXTERNAL_ACCENT, hex)
}
