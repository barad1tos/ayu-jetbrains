package dev.ayuislands.accent

import com.intellij.lang.Language
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project

private typealias Source = AccentResolver.Source

private val LOG = logger<AccentResolutionChainBuilder>()

internal data class AccentOverrideTrace(
    val steps: List<AccentResolutionStep>,
    val verdict: ProjectLanguageVerdict?,
    val winner: AccentResolutionStep?,
)

/** Walks the override priority ladder using the supplied mappings and detector. */
internal object AccentResolutionChainBuilder {
    private const val PROPORTIONS_TOP_N = 3
    private const val NO_WINNER_TOP_N = 2
    private const val PERCENTAGE_SCALE = 100
    private const val DETAIL_LICENSE_BLOCKED = "Premium feature — license required"
    private const val DETAIL_NO_PROJECT = "No project open"
    private const val DETAIL_NO_PROJECT_KEY = "Project path unavailable"

    fun overrideWinner(
        project: Project?,
        request: AccentResolutionRequest,
        canonicalProjectKey: String? = null,
    ): ResolvedAccent? {
        val steps = mutableListOf<AccentResolutionStep>()
        collectOverrideChainSteps(project, steps, request, canonicalProjectKey)
        val winner = steps.firstOrNull { it.outcome == StepOutcome.WON } ?: return null
        val hex = overrideHex(winner) ?: return null
        return ResolvedAccent(winner.source, hex)
    }

    fun traceOverrides(
        project: Project?,
        request: AccentResolutionRequest,
        canonicalProjectKey: String? = null,
    ): AccentOverrideTrace {
        val steps = mutableListOf<AccentResolutionStep>()
        val verdict = collectOverrideChainSteps(project, steps, request, canonicalProjectKey)
        val winner = steps.firstOrNull { it.outcome == StepOutcome.WON }?.takeIf { overrideHex(it) != null }
        return AccentOverrideTrace(steps, verdict, winner)
    }

    private fun collectOverrideChainSteps(
        project: Project?,
        steps: MutableList<AccentResolutionStep>,
        request: AccentResolutionRequest,
        canonicalProjectKey: String? = null,
    ): ProjectLanguageVerdict? {
        if (!request.isLicensed()) {
            collectPremiumUnavailableSteps(steps, StepOutcome.LICENSE_BLOCKED, DETAIL_LICENSE_BLOCKED)
            return null
        }

        val activeProject =
            project
                ?.takeUnless { it.isDefault }
                ?.takeUnless { it.isDisposed }
        if (activeProject == null) {
            collectPremiumUnavailableSteps(steps, StepOutcome.NOT_APPLICABLE, DETAIL_NO_PROJECT)
            return null
        }

        val projectKey = canonicalProjectKey ?: AccentResolver.projectKey(activeProject)
        if (projectKey == null) {
            collectPremiumUnavailableSteps(steps, StepOutcome.NOT_APPLICABLE, DETAIL_NO_PROJECT_KEY)
            return null
        }

        if (collectProjectOverrideStep(projectKey, request, steps)) {
            return null
        }
        if (collectForcedLanguageStep(request.view.forcedLanguageId(projectKey), request, steps)) {
            return null
        }

        val hasForcedLanguageEntry = request.view.hasForcedLanguageEntry(projectKey)
        val hasFallbackCandidate = request.view.hasProjectFallbackCandidate(projectKey)
        val languageVerdict =
            collectLanguageOverrideStep(activeProject, hasForcedLanguageEntry, hasFallbackCandidate, request, steps)
        if (steps.lastOrNull()?.outcome == StepOutcome.WON) {
            return languageVerdict
        }
        if (languageVerdict == null && !hasFallbackCandidate) {
            return null
        }

        val fallbackVerdict = collectProjectFallbackStep(projectKey, activeProject, languageVerdict, request, steps)
        return languageVerdict ?: fallbackVerdict
    }

    private fun collectPremiumUnavailableSteps(
        steps: MutableList<AccentResolutionStep>,
        outcome: StepOutcome,
        detail: String,
    ) {
        val premiumSources =
            listOf(
                Source.PROJECT_OVERRIDE,
                Source.FORCED_LANGUAGE_OVERRIDE,
                Source.LANGUAGE_OVERRIDE,
                Source.PROJECT_FALLBACK,
            )
        for (source in premiumSources) {
            steps.add(AccentResolutionStep(source, null, outcome, detail))
        }
    }

    private fun collectProjectOverrideStep(
        projectKey: String,
        request: AccentResolutionRequest,
        steps: MutableList<AccentResolutionStep>,
    ): Boolean {
        val projectAccent = request.view.projectAccent(projectKey)
        if (projectAccent == null) {
            steps.add(
                AccentResolutionStep(Source.PROJECT_OVERRIDE, null, StepOutcome.NOT_SET, "No project override set"),
            )
            return false
        }

        val hex = request.policy.accept(Source.PROJECT_OVERRIDE, projectAccent)
        if (hex != null) {
            steps.add(
                AccentResolutionStep(Source.PROJECT_OVERRIDE, hex, StepOutcome.WON, "Pinned accent for this project"),
            )
            return true
        }

        steps.add(
            AccentResolutionStep(Source.PROJECT_OVERRIDE, null, StepOutcome.NOT_SET, "Invalid hex in project override"),
        )
        return false
    }

    private fun collectForcedLanguageStep(
        forcedLanguageId: String?,
        request: AccentResolutionRequest,
        steps: MutableList<AccentResolutionStep>,
    ): Boolean {
        if (forcedLanguageId == null) {
            steps.add(
                AccentResolutionStep(
                    Source.FORCED_LANGUAGE_OVERRIDE,
                    null,
                    StepOutcome.NOT_SET,
                    "No forced language set",
                ),
            )
            return false
        }

        val forcedAccent = request.view.languageAccent(forcedLanguageId)
        if (forcedAccent == null) {
            steps.add(
                AccentResolutionStep(
                    Source.FORCED_LANGUAGE_OVERRIDE,
                    null,
                    StepOutcome.NO_MAPPING,
                    "Forced language ${displayNameFor(forcedLanguageId)} has no accent mapping",
                ),
            )
            return collectLanguageFallbackStep(
                request,
                "Language fallback for forced ${displayNameFor(forcedLanguageId)}",
                steps,
            )
        }

        val hex = request.policy.accept(Source.FORCED_LANGUAGE_OVERRIDE, forcedAccent)
        if (hex != null) {
            steps.add(
                AccentResolutionStep(
                    Source.FORCED_LANGUAGE_OVERRIDE,
                    hex,
                    StepOutcome.WON,
                    "Forced language: ${displayNameFor(forcedLanguageId)}",
                ),
            )
            return true
        }

        steps.add(
            AccentResolutionStep(
                Source.FORCED_LANGUAGE_OVERRIDE,
                null,
                StepOutcome.NOT_SET,
                "Invalid hex for forced language ${displayNameFor(forcedLanguageId)}",
            ),
        )
        return collectLanguageFallbackStep(
            request,
            "Language fallback for forced ${displayNameFor(forcedLanguageId)}",
            steps,
        )
    }

    /**
     * Language-override rung. Returns the verdict the detector produced, or
     * `null` when the rung was skipped — either because a forced-language
     * entry suppresses detection (any entry, even a blank-id one) or because
     * the [AccentDetectorLookup] declined to consult for the candidate set.
     */
    private fun collectLanguageOverrideStep(
        activeProject: Project,
        hasForcedLanguageEntry: Boolean,
        hasFallbackCandidate: Boolean,
        request: AccentResolutionRequest,
        steps: MutableList<AccentResolutionStep>,
    ): ProjectLanguageVerdict? {
        if (hasForcedLanguageEntry) {
            collectSkippedLanguageOverrideStep(hasForcedLanguageEntry = true, steps)
            return null
        }
        val hasLanguageCandidate = request.view.hasLanguageAccents || request.view.languageFallbackAccent != null
        val verdict = request.lookup.languageRungVerdict(activeProject, hasLanguageCandidate, hasFallbackCandidate)
        if (verdict == null) {
            collectSkippedLanguageOverrideStep(hasForcedLanguageEntry = false, steps)
            return null
        }
        when (verdict) {
            is ProjectLanguageVerdict.Detected -> {
                collectDetectedLanguageStep(verdict, request, steps)
            }

            is ProjectLanguageVerdict.NoWinner -> {
                collectNoWinnerLanguageStep(verdict, steps)
            }

            ProjectLanguageVerdict.Cold -> {
                steps.add(
                    AccentResolutionStep(Source.LANGUAGE_OVERRIDE, null, StepOutcome.NOT_SET, "Detection pending"),
                )
            }

            ProjectLanguageVerdict.Empty -> {
                steps.add(
                    AccentResolutionStep(
                        Source.LANGUAGE_OVERRIDE,
                        null,
                        StepOutcome.NOT_SET,
                        "No project languages detected",
                    ),
                )
            }

            ProjectLanguageVerdict.Unavailable -> {
                steps.add(
                    AccentResolutionStep(
                        Source.LANGUAGE_OVERRIDE,
                        null,
                        StepOutcome.UNAVAILABLE,
                        "Language detection unavailable",
                    ),
                )
            }
        }
        return verdict
    }

    private fun collectSkippedLanguageOverrideStep(
        hasForcedLanguageEntry: Boolean,
        steps: MutableList<AccentResolutionStep>,
    ) {
        val detail =
            if (hasForcedLanguageEntry) {
                "Skipped — forced language takes priority"
            } else {
                "No language accent mappings configured"
            }
        val outcome = if (hasForcedLanguageEntry) StepOutcome.NOT_APPLICABLE else StepOutcome.NOT_SET
        steps.add(AccentResolutionStep(Source.LANGUAGE_OVERRIDE, null, outcome, detail))
    }

    private fun collectNoWinnerLanguageStep(
        verdict: ProjectLanguageVerdict.NoWinner,
        steps: MutableList<AccentResolutionStep>,
    ) {
        val total = verdict.weights.values.sum()
        val detail =
            verdict.weights.entries
                .sortedByDescending { it.value }
                .take(NO_WINNER_TOP_N)
                .joinToString(", ") { (lang, weight) ->
                    "${displayNameFor(lang)} ${proportionPct(weight, total)}"
                }
        steps.add(
            AccentResolutionStep(
                Source.LANGUAGE_OVERRIDE,
                null,
                StepOutcome.NOT_DOMINANT,
                "No dominant language: $detail",
            ),
        )
    }

    private fun collectDetectedLanguageStep(
        verdict: ProjectLanguageVerdict.Detected,
        request: AccentResolutionRequest,
        steps: MutableList<AccentResolutionStep>,
    ) {
        val languageAccent = request.view.languageAccent(verdict.languageId)
        val hex = languageAccent?.let { request.policy.accept(Source.LANGUAGE_OVERRIDE, it) }
        if (hex != null) {
            steps.add(
                AccentResolutionStep(
                    Source.LANGUAGE_OVERRIDE,
                    hex,
                    StepOutcome.WON,
                    detectedLanguageDetail(verdict),
                ),
            )
            return
        }

        steps.add(
            AccentResolutionStep(
                Source.LANGUAGE_OVERRIDE,
                null,
                StepOutcome.NO_MAPPING,
                "Detected ${displayNameFor(verdict.languageId)} but no accent mapping",
            ),
        )
        collectLanguageFallbackStep(
            request,
            "Language fallback for ${displayNameFor(verdict.languageId)}",
            steps,
        )
    }

    /**
     * Project-fallback rung. Returns the verdict it consulted, or `null`
     * when no fallback accent is stored — in that case the detector is not
     * consulted at all — the zero-work guarantee live resolution relies on.
     */
    private fun collectProjectFallbackStep(
        projectKey: String,
        activeProject: Project,
        languageVerdict: ProjectLanguageVerdict?,
        request: AccentResolutionRequest,
        steps: MutableList<AccentResolutionStep>,
    ): ProjectLanguageVerdict? {
        val fallbackAccent = request.view.projectFallbackAccent(projectKey)
        if (fallbackAccent == null) {
            steps.add(
                AccentResolutionStep(Source.PROJECT_FALLBACK, null, StepOutcome.NOT_SET, "No project fallback set"),
            )
            return null
        }

        val verdict = request.lookup.fallbackRungVerdict(activeProject, languageVerdict)
        if (verdict !is ProjectLanguageVerdict.NoWinner) {
            steps.add(
                AccentResolutionStep(
                    Source.PROJECT_FALLBACK,
                    null,
                    StepOutcome.NOT_APPLICABLE,
                    "Fallback only applies when no dominant language",
                ),
            )
            return verdict
        }

        val hex = request.policy.accept(Source.PROJECT_FALLBACK, fallbackAccent)
        if (hex != null) {
            steps.add(
                AccentResolutionStep(
                    Source.PROJECT_FALLBACK,
                    hex,
                    StepOutcome.WON,
                    "Project fallback (polyglot project)",
                ),
            )
        } else {
            steps.add(
                AccentResolutionStep(
                    Source.PROJECT_FALLBACK,
                    null,
                    StepOutcome.NOT_SET,
                    "Invalid hex in project fallback",
                ),
            )
        }
        return verdict
    }

    private fun collectLanguageFallbackStep(
        request: AccentResolutionRequest,
        detail: String,
        steps: MutableList<AccentResolutionStep>,
    ): Boolean {
        val fallbackHex = request.view.languageFallbackAccent ?: return false
        val hex = request.policy.accept(Source.LANGUAGE_FALLBACK_OVERRIDE, fallbackHex)
        if (hex != null) {
            steps.add(
                AccentResolutionStep(
                    Source.LANGUAGE_FALLBACK_OVERRIDE,
                    hex,
                    StepOutcome.WON,
                    detail,
                ),
            )
            return true
        }

        steps.add(
            AccentResolutionStep(
                Source.LANGUAGE_FALLBACK_OVERRIDE,
                null,
                StepOutcome.NOT_SET,
                "Invalid language fallback accent",
            ),
        )
        return false
    }

    private fun displayNameFor(languageId: String): String =
        Language
            .getRegisteredLanguages()
            .firstOrNull { it.id.equals(languageId, ignoreCase = true) }
            ?.displayName
            ?.takeIf { it.isNotBlank() }
            ?: languageId

    private fun detectedLanguageDetail(verdict: ProjectLanguageVerdict.Detected): String {
        val languageDisplayName = displayNameFor(verdict.languageId)
        val weights = verdict.weights ?: return "Detected $languageDisplayName"
        val total = weights.values.sum()
        val detectedEntry = weights.entries.firstOrNull { it.key.equals(verdict.languageId, ignoreCase = true) }
        val otherEntries =
            weights.entries
                .filterNot { it.key.equals(verdict.languageId, ignoreCase = true) }
                .sortedByDescending { it.value }
                .take(PROPORTIONS_TOP_N - 1)
        val detailSegments =
            buildList {
                detectedEntry?.let { add(proportionPct(it.value, total)) }
                otherEntries.mapTo(this) { (lang, weight) ->
                    "${displayNameFor(lang)} ${proportionPct(weight, total)}"
                }
            }
        if (detailSegments.isEmpty()) return "Detected $languageDisplayName"
        return "Detected $languageDisplayName ${detailSegments.joinToString(", ")}"
    }

    private fun proportionPct(
        weight: Long,
        total: Long,
    ): String {
        if (total == 0L) return "0%"
        val percentage = weight * PERCENTAGE_SCALE / total
        return "$percentage%"
    }
}

private fun overrideHex(winner: AccentResolutionStep): String? {
    val hex = winner.hex
    if (hex == null) {
        // Every winning step carries a hex. Fall back safely if a future source violates that contract.
        LOG.warn("Override winner ${winner.source} carried no hex; treating as no override")
        return null
    }
    return hex
}
