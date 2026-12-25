package dev.ayuislands.accent

/**
 * Read-side contract over one accent-override mapping set, walked by
 * [AccentResolutionChainBuilder] for accepted appearance and previews.
 * Persisted settings and drafts share the same priority rules.
 *
 * All hex-valued reads return the stored value verbatim: whether an invalid or
 * padded hex wins, loses, or passes through raw is the [AccentHexPolicy]'s decision,
 * not the view's.
 *
 * [hasForcedLanguageEntry] is deliberately separate from [forcedLanguageId]:
 * a forced entry whose id normalizes to `null` (blank after trim) must still
 * suppress language detection — presence of the entry, not validity of the id,
 * gates the detection rung.
 */
internal interface AccentMappingsView {
    /** Raw project-override hex pinned to [projectKey], or `null` when none is stored. */
    fun projectAccent(projectKey: String): String?

    /** Normalized forced-language id for [projectKey]: trimmed, `null` when absent or blank. */
    fun forcedLanguageId(projectKey: String): String?

    /** Whether ANY forced-language entry exists for [projectKey], even a blank one. */
    fun hasForcedLanguageEntry(projectKey: String): Boolean

    /** Raw language-accent hex mapped to [languageId], or `null` when unmapped. */
    fun languageAccent(languageId: String): String?

    /** Whether at least one language-accent mapping exists. */
    val hasLanguageAccents: Boolean

    /** Normalized language-fallback hex: trimmed, `null` when absent or blank. */
    val languageFallbackAccent: String?

    /** Raw project-fallback hex for [projectKey], or `null` when none is stored. */
    fun projectFallbackAccent(projectKey: String): String?

    /** Whether a project-fallback entry exists for [projectKey]. */
    fun hasProjectFallbackCandidate(projectKey: String): Boolean
}
