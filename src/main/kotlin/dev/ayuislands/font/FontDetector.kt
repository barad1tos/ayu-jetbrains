package dev.ayuislands.font

import com.intellij.openapi.diagnostic.logger
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.font.FontRenderContext
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs

/**
 * Three-tier health check result returned by [FontDetector.status].
 * See [FontDetector.status] KDoc for the exact semantics of each tier.
 */
enum class FontStatus {
    NOT_INSTALLED,
    HEALTHY,
    CORRUPTED,
}

/** Detects installed Nerd Fonts via GraphicsEnvironment. Caches results for the session. */
object FontDetector {
    private val LOG = logger<FontDetector>()

    private const val MONOSPACE_PROBE_SIZE = 12
    private const val MONOSPACE_WIDTH_TOLERANCE = 0.01

    @Volatile
    private var cache: Set<String>? = null

    @Volatile
    private var monospaceCache: List<String>? = null

    private fun installedFonts(): Set<String> = observeFamilies(refresh = false).getOrNull().orEmpty()

    @Synchronized
    private fun observeFamilies(refresh: Boolean): Result<Set<String>> {
        if (!refresh) cache?.let { return Result.success(it) }
        val names =
            try {
                val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
                environment.availableFontFamilyNames.mapTo(mutableSetOf()) { it.lowercase() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RuntimeException) {
                LOG.warn("Could not read the installed font families", failure)
                cache = null
                return Result.failure(failure)
            }
        cache = names
        return Result.success(names)
    }

    /** A successful null means the requested family is absent from the JVM census. */
    internal fun observeInstalledFamily(
        settings: FontSettings,
        refresh: Boolean = false,
    ): Result<String?> =
        observeFamilies(refresh).map { names ->
            if (settings.preset.isCurated) {
                resolveFamily(settings.preset, names)
            } else {
                settings.fontFamily.takeIf { it.lowercase() in names }
            }
        }

    /** Return all monospace font families installed on the system (sorted). */
    @Synchronized
    fun listMonospaceFonts(): List<String> {
        monospaceCache?.let { return it }
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val frc = FontRenderContext(null, true, true)
        val result =
            environment.availableFontFamilyNames
                .filter { name ->
                    val font = Font(name, Font.PLAIN, MONOSPACE_PROBE_SIZE)
                    val narrowWidth = font.getStringBounds("i", frc).width
                    val wideWidth = font.getStringBounds("M", frc).width
                    narrowWidth > 0 && abs(narrowWidth - wideWidth) < MONOSPACE_WIDTH_TOLERANCE
                }.sorted()
        monospaceCache = result
        return result
    }

    /**
     * Returns true if the JVM's `availableFontFamilyNames` contains [family]
     * (case-insensitive). Use [isInstalled] when you have a [FontPreset] —
     * that helper also walks `preset.fontAliases` AND the runtime
     * `state.installedFonts` record, which this single-string lookup does
     * NOT do. Calling this with a curated `preset.fontFamily` will return
     * the wrong answer when the user has an alias installed or when the
     * JVM cache lags a freshly-installed font.
     *
     * A temporarily unavailable JVM font inventory is retried on the next lookup.
     */
    fun isFamilyInstalled(family: String): Boolean = installedFonts().contains(family.lowercase())

    /**
     * Check if any alias of the preset's font is installed on the system OR has been
     * recorded as installed via the runtime [FontInstaller] (state.installedFonts).
     *
     * The state-side check covers the window between FontInstaller registering a font
     * and `GraphicsEnvironment.availableFontFamilyNames` reflecting the new family —
     * the JVM occasionally lags here, especially on the first IDE launch after install.
     */
    fun isInstalled(preset: FontPreset): Boolean {
        if (resolveFamily(preset) != null) return true
        val recorded: Set<String> =
            try {
                AyuIslandsSettings
                    .getInstance()
                    .state.installedFonts
                    .toSet()
            } catch (_: IllegalStateException) {
                return false
            } catch (_: NullPointerException) {
                return false
            }
        return preset.fontAliases.any { recorded.contains(it) }
    }

    /**
     * Three-state font health check.
     *
     * - [FontStatus.NOT_INSTALLED]: the plugin has no record of this family AND
     *   the JVM doesn't see it. Settings UI shows "Install automatically".
     * - [FontStatus.HEALTHY]: the plugin recorded this family AND either (a) no
     *   file paths are persisted (legacy installs), (b) every persisted path
     *   still exists on disk, or (c) files are missing but
     *   `availableFontFamilyNames` still registers the family (JVM font
     *   registration survives file deletion until next restart).
     * - [FontStatus.CORRUPTED]: the plugin recorded this family, at least one
     *   persisted file is missing from disk, AND `availableFontFamilyNames` no
     *   longer contains the family. Settings UI shows "file missing — Reinstall".
     *
     * Call [invalidateCache] before [status] if fresh disk state is needed.
     * The underlying font family list is cached across calls within a single
     * cache epoch (see [installedFonts]), but filesystem path existence checks
     * (`File.exists()`) are re-evaluated on each call. In practice this is
     * fast (typical installs have fewer than 10 files) and
     * [FontPresetPanel][dev.ayuislands.settings.FontPresetPanel] calls
     * [status] only once per refresh cycle.
     *
     * **Runtime note (macOS):** on JBR 25 / macOS, deleting a font file from
     * `~/Library/Fonts` does NOT propagate to `availableFontFamilyNames` within
     * the same JVM session. As a result, CORRUPTED is usually only reachable on
     * the next IDE launch — the "file gone but JVM still sees it" branch is
     * hit first during the current session (returns HEALTHY).
     *
     * **Security note:** this function reads paths from `state.installedFontFiles`
     * and probes them with `File.exists()`. It assumes trusted state input — an
     * attacker with write access to `ayuIslands.xml` already has local file
     * access, so probing paths outside the plugin sandbox is not a privilege
     * elevation. Never follow the paths for read / execute / delete here.
     */
    fun status(preset: FontPreset): FontStatus {
        if (!isInstalled(preset)) return FontStatus.NOT_INSTALLED

        val state =
            try {
                AyuIslandsSettings.getInstance().state
            } catch (_: IllegalStateException) {
                return FontStatus.NOT_INSTALLED
            } catch (_: NullPointerException) {
                return FontStatus.NOT_INSTALLED
            }

        val family =
            preset.fontAliases.firstOrNull { alias -> state.installedFonts.contains(alias) }
                ?: return FontStatus.HEALTHY

        val paths = AyuIslandsState.decodeFontPaths(state.installedFontFiles[family])
        if (paths.isEmpty()) return FontStatus.HEALTHY

        val anyMissing = paths.any { !File(it).exists() }
        if (!anyMissing) return FontStatus.HEALTHY

        val jvmSees = installedFonts().any { it.equals(family, ignoreCase = true) }
        return if (jvmSees) FontStatus.HEALTHY else FontStatus.CORRUPTED
    }

    /** Return the actual installed font family name (first matching alias), or null. */
    fun resolveFamily(preset: FontPreset): String? {
        if (preset.fontAliases.isEmpty()) return null
        return resolveFamily(preset, installedFonts())
    }

    private fun resolveFamily(
        preset: FontPreset,
        families: Set<String>,
    ): String? = preset.fontAliases.firstOrNull { it.lowercase() in families }

    /** Clear the cached font list so the next check re-queries the system. */
    fun invalidateCache() {
        cache = null
        monospaceCache = null
    }

    /** Check all presets at once — used by the settings panel. */
    fun detectAll(): Map<FontPreset, Boolean> = FontPreset.entries.associateWith { !it.isCurated || isInstalled(it) }
}
