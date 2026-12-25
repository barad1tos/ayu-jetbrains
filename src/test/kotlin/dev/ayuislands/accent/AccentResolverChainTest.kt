package dev.ayuislands.accent

import com.intellij.openapi.project.Project
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.mappings.AccentMappingsState
import dev.ayuislands.settings.mappings.testResolutionRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Strict diagnostics record each override attempt in order. A missing winner
 * leaves the choice of native or external fallback to the platform adapter.
 */
class AccentResolverChainTest {
    private lateinit var mappingsState: AccentMappingsState
    private val stubsDir = File(System.getProperty("java.io.tmpdir"), "chain-test")

    @BeforeTest
    fun setUp() {
        mappingsState = AccentMappingsState()

        mockkObject(ProjectLanguageDetector)
        every { ProjectLanguageDetector.dominant(any()) } returns null
        every { ProjectLanguageDetector.verdict(any()) } returns ProjectLanguageVerdict.Cold
        every { ProjectLanguageDetector.verdict(any(), any<Boolean>()) } returns ProjectLanguageVerdict.Cold

        // Default: licensed. Individual tests override to verify the unlicensed path.
        mockkObject(LicenseChecker)
        every { LicenseChecker.isLicensedOrGrace() } returns true

        AccentResolver.resetWarnGatesForTest()
        AccentResolver.resetUiColorProviderForTest()
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    // Null, default, and disposed project

    @Test
    fun `no override wins with NOT_APPLICABLE premium steps when project is null`() {
        val (steps, verdict, winner) = trace(null)

        assertEquals(4, steps.size)

        steps.forEach { step ->
            with(step) {
                assertEquals(StepOutcome.NOT_APPLICABLE, outcome, "$source should be NOT_APPLICABLE")
                assertEquals("No project open", detail)
                assertNull(hex)
            }
        }
        val sourceSet = steps.map { it.source }.toSet()
        assertEquals(
            setOf(
                AccentResolver.Source.PROJECT_OVERRIDE,
                AccentResolver.Source.FORCED_LANGUAGE_OVERRIDE,
                AccentResolver.Source.LANGUAGE_OVERRIDE,
                AccentResolver.Source.PROJECT_FALLBACK,
            ),
            sourceSet,
        )

        assertNull(winner)
        assertNull(verdict, "Verdict should be null when no project")
    }

    @Test
    fun `no override wins when project is default`() {
        val project = mockk<Project>()
        every { project.isDefault } returns true
        every { project.isDisposed } returns false
        every { project.basePath } returns File(stubsDir, "default-proj").path
        every { project.name } returns "default-proj"

        val (steps, verdict, winner) = trace(project)

        assertEquals(4, steps.size)
        steps.forEach { step ->
            with(step) {
                assertEquals(StepOutcome.NOT_APPLICABLE, outcome, "$source should be NOT_APPLICABLE")
            }
        }
        assertNull(winner)
        assertNull(verdict)
    }

    @Test
    fun `no override wins when project is disposed`() {
        val project = mockk<Project>()
        every { project.isDefault } returns false
        every { project.isDisposed } returns true
        every { project.basePath } returns File(stubsDir, "disposed-proj").path
        every { project.name } returns "disposed-proj"

        val (steps, verdict, winner) = trace(project)

        assertEquals(4, steps.size)
        steps.forEach { step ->
            with(step) {
                assertEquals(StepOutcome.NOT_APPLICABLE, outcome, "$source should be NOT_APPLICABLE")
            }
        }
        assertNull(winner)
        assertNull(verdict)
    }

    // Unlicensed

    @Test
    fun `no override wins when unlicensed`() {
        every { LicenseChecker.isLicensedOrGrace() } returns false

        val (steps, verdict, winner) = trace(null)

        assertEquals(4, steps.size)

        steps.forEach { step ->
            with(step) {
                assertEquals(StepOutcome.LICENSE_BLOCKED, outcome, "$source should be LICENSE_BLOCKED")
                assertEquals("Premium feature — license required", detail)
                assertNull(hex)
            }
        }

        assertNull(winner)
        assertNull(verdict, "Verdict should be null when unlicensed")
    }

    @Test
    fun `no override wins when unlicensed even with stored mappings`() {
        every { LicenseChecker.isLicensedOrGrace() } returns false
        val tmp = File(stubsDir, "unlicensed-proj").canonicalPath
        mappingsState.projectAccents[tmp] = "#111111"
        mappingsState.languageAccents["kotlin"] = "#222222"
        val project = stubProject(File(tmp))
        every { ProjectLanguageDetector.dominant(project) } returns "kotlin"

        val (steps, verdict, winner) = trace(project)

        assertEquals(4, steps.size)
        steps.forEach { step ->
            with(step) {
                assertEquals(StepOutcome.LICENSE_BLOCKED, outcome, "$source should be LICENSE_BLOCKED")
            }
        }
        assertNull(winner)
        assertNull(verdict)
    }

    // Project override wins

    @Test
    fun `project override wins and short-circuits remaining steps`() {
        val tmp = File(stubsDir, "proj-override").canonicalPath
        mappingsState.projectAccents[tmp] = "#123456"
        val project = stubProject(File(tmp))

        val (steps, verdict, winner) = trace(project)

        assertEquals(1, steps.size, "Only PROJECT_OVERRIDE step should exist (short-circuit)")

        val step = steps.single()
        assertEquals(AccentResolver.Source.PROJECT_OVERRIDE, step.source)
        assertEquals("#123456", step.hex)
        assertEquals(StepOutcome.WON, step.outcome)
        assertEquals("Pinned accent for this project", step.detail)

        assertEquals(step, winner)
        assertNull(verdict, "Verdict should be null after early short-circuit")
    }

    @Test
    fun `strict diagnostics reject an invalid project pin`() {
        val tmp = File(stubsDir, "proj-invalid-hex").canonicalPath
        mappingsState.projectAccents[tmp] = "not-a-hex"
        val project = stubProject(File(tmp))

        val (steps, verdict, winner) = trace(project)

        assertNull(verdict)
        with(steps.first()) {
            assertEquals(AccentResolver.Source.PROJECT_OVERRIDE, source)
            assertEquals(StepOutcome.NOT_SET, outcome)
            assertNull(hex)
            assertEquals("Invalid hex in project override", detail)
        }

        assertNull(winner)
    }

    // Forced language override wins

    @Test
    fun `forced language override wins`() {
        val tmp = File(stubsDir, "forced-lang").canonicalPath
        mappingsState.forcedProjectLanguages[tmp] = "typescript"
        mappingsState.languageAccents["typescript"] = "#3178C6"
        val project = stubProject(File(tmp))

        val (steps, verdict, winner) = trace(project)

        assertEquals(2, steps.size, "Should short-circuit after forced language wins")

        // Step 0: PROJECT_OVERRIDE not set
        assertEquals(AccentResolver.Source.PROJECT_OVERRIDE, steps[0].source)
        assertEquals(StepOutcome.NOT_SET, steps[0].outcome)

        // Step 1: FORCED_LANGUAGE_OVERRIDE wins
        val forcedStep = steps[1]
        assertEquals(AccentResolver.Source.FORCED_LANGUAGE_OVERRIDE, forcedStep.source)
        assertEquals("#3178C6", forcedStep.hex)
        assertEquals(StepOutcome.WON, forcedStep.outcome)
        assertNotNull(forcedStep.detail)
        assertEquals(forcedStep, winner)

        assertNull(verdict)
    }

    @Test
    fun `forced language override with missing accent mapping leaves the winner unset`() {
        val tmp = File(stubsDir, "forced-no-map").canonicalPath
        mappingsState.forcedProjectLanguages[tmp] = "typescript"
        // No languageAccent for "typescript"
        val project = stubProject(File(tmp))

        val (steps, verdict, winner) = trace(project)

        // PROJECT_OVERRIDE NOT_SET, FORCED_LANGUAGE_OVERRIDE NO_MAPPING,
        // LANGUAGE_OVERRIDE NOT_APPLICABLE
        assertEquals(3, steps.size)

        assertEquals(StepOutcome.NOT_SET, steps[0].outcome)
        assertEquals(StepOutcome.NO_MAPPING, steps[1].outcome)
        assertEquals(StepOutcome.NOT_APPLICABLE, steps[2].outcome)

        assertNull(winner)
        assertNull(verdict)
    }

    @Test
    fun `forced language missing accent warms cache before project fallback`() {
        val tmp = File(stubsDir, "forced-no-map-project-fallback").canonicalPath
        mappingsState.forcedProjectLanguages[tmp] = "typescript"
        mappingsState.projectFallbackAccents[tmp] = "#5CCFE6"
        val project = stubProject(File(tmp))
        val noWinnerVerdict =
            ProjectLanguageVerdict.NoWinner(
                mapOf("typescript" to 500L, "javascript" to 500L),
            )
        every { ProjectLanguageDetector.verdict(project) } returns noWinnerVerdict
        every { ProjectLanguageDetector.verdict(project, warmCache = true) } returns noWinnerVerdict

        with(trace(project)) {
            with(assertNotNull(winner)) {
                assertEquals(AccentResolver.Source.PROJECT_FALLBACK, source)
                assertEquals("#5CCFE6", hex)
                assertEquals(StepOutcome.WON, outcome)
            }
            assertEquals(noWinnerVerdict, verdict)
        }
        verify(atLeast = 1) { ProjectLanguageDetector.verdict(project, warmCache = true) }
    }

    @Test
    fun `forced language uses language fallback when exact mapping is missing`() {
        val tmp = File(stubsDir, "forced-language-fallback").canonicalPath
        mappingsState.forcedProjectLanguages[tmp] = "typescript"
        mappingsState.languageFallbackAccent = "#73D0FF"
        val project = stubProject(File(tmp))

        val (steps, verdict, winner) = trace(project)

        assertTrue(
            steps.any { step ->
                with(step) {
                    source == AccentResolver.Source.FORCED_LANGUAGE_OVERRIDE &&
                        outcome == StepOutcome.NO_MAPPING
                }
            },
            "Chain should keep the missing forced-language mapping diagnostic",
        )
        assertNotNull(winner)
        assertEquals(AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE, winner.source)
        assertEquals("#73D0FF", winner.hex)
        assertEquals(StepOutcome.WON, winner.outcome)
        assertNull(verdict)
    }

    @Test
    fun `forced language override short-circuits before language override step`() {
        val tmp = File(stubsDir, "forced-skip-lang").canonicalPath
        mappingsState.forcedProjectLanguages[tmp] = "typescript"
        mappingsState.languageAccents["typescript"] = "#3178C6"
        val project = stubProject(File(tmp))
        every { ProjectLanguageDetector.dominant(any()) } returns "javascript"

        val chain = trace(project)

        // Only 2 steps — language-override step was never collected (short-circuit)
        assertEquals(2, chain.steps.size)
        assertEquals(AccentResolver.Source.PROJECT_OVERRIDE, chain.steps[0].source)
        assertEquals(AccentResolver.Source.FORCED_LANGUAGE_OVERRIDE, chain.steps[1].source)
        assertEquals(StepOutcome.WON, chain.steps[1].outcome)
    }

    // Language override wins

    @Test
    fun `language override wins with verdict`() {
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        val project = stubProject(File(stubsDir, "lang-override"))

        every { ProjectLanguageDetector.dominant(project) } returns "kotlin"
        val expectedVerdict =
            ProjectLanguageVerdict.Detected(
                languageId = "kotlin",
                weights = mapOf("kotlin" to 800L, "java" to 200L),
            )
        every { ProjectLanguageDetector.verdict(project) } returns expectedVerdict

        val (steps, verdict, winner) = trace(project)

        assertEquals(3, steps.size, "Should short-circuit after language override wins")

        // PROJECT_OVERRIDE NOT_SET
        assertEquals(StepOutcome.NOT_SET, steps[0].outcome)
        // FORCED_LANGUAGE_OVERRIDE NOT_SET
        assertEquals(StepOutcome.NOT_SET, steps[1].outcome)
        // LANGUAGE_OVERRIDE WON
        val langStep = steps[2]
        assertEquals(AccentResolver.Source.LANGUAGE_OVERRIDE, langStep.source)
        assertEquals("#ABCDEF", langStep.hex)
        assertEquals(StepOutcome.WON, langStep.outcome)
        assertEquals("Detected kotlin 80%, java 20%", langStep.detail)
        assertEquals(langStep, winner)

        assertNotNull(verdict, "Verdict should be present when language detection consulted")
        assertEquals(expectedVerdict, verdict)
    }

    @Test
    fun `unmapped language records NO_MAPPING without a winner`() {
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        val project = stubProject(File(stubsDir, "lang-no-map"))
        every { ProjectLanguageDetector.dominant(project) } returns "python"
        every { ProjectLanguageDetector.verdict(project) } returns
            ProjectLanguageVerdict.Detected("python", mapOf("python" to 1_000L))

        val (steps, verdict, winner) = trace(project)

        assertEquals(ProjectLanguageVerdict.Detected("python", mapOf("python" to 1_000L)), verdict)
        assertEquals(4, steps.size)

        with(steps[2]) {
            assertEquals(AccentResolver.Source.LANGUAGE_OVERRIDE, source)
            assertEquals(StepOutcome.NO_MAPPING, outcome)
            assertNull(hex)
            assertTrue(detail.contains("python"))
        }

        assertNull(winner)
    }

    @Test
    fun `language fallback wins when detected language has no exact mapping`() {
        mappingsState.languageFallbackAccent = "#73D0FF"
        val project = stubProject(File(stubsDir, "detected-language-fallback"))
        every { ProjectLanguageDetector.dominant(project) } returns "python"
        val expectedVerdict = ProjectLanguageVerdict.Detected("python", mapOf("python" to 1_000L))
        every { ProjectLanguageDetector.verdict(project) } returns expectedVerdict

        val (steps, verdict, winner) = trace(project)

        assertTrue(
            steps.any { step ->
                with(step) {
                    source == AccentResolver.Source.LANGUAGE_OVERRIDE &&
                        outcome == StepOutcome.NO_MAPPING
                }
            },
            "Chain should explain that the detected language has no exact mapping",
        )
        assertNotNull(winner)
        assertEquals(AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE, winner.source)
        assertEquals("#73D0FF", winner.hex)
        assertEquals(expectedVerdict, verdict)
    }

    @Test
    fun `language override shows Cold verdict when detection not yet run`() {
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        val project = stubProject(File(stubsDir, "lang-cold"))
        every { ProjectLanguageDetector.dominant(project) } returns null
        every { ProjectLanguageDetector.verdict(project) } returns ProjectLanguageVerdict.Cold

        val (steps, verdict, winner) = trace(project)

        assertEquals(4, steps.size)

        with(steps[2]) {
            assertEquals(AccentResolver.Source.LANGUAGE_OVERRIDE, source)
            assertEquals(StepOutcome.NOT_SET, outcome)
            assertEquals("Detection pending", detail)
        }

        assertEquals(ProjectLanguageVerdict.Cold, verdict)
        assertNull(winner)
    }

    // Project fallback wins

    @Test
    fun `project fallback wins when verdict is NoWinner`() {
        val tmp = File(stubsDir, "fallback-no-winner").canonicalPath
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        mappingsState.projectFallbackAccents[tmp] = "#5CCFE6"
        val project = stubProject(File(tmp))

        every { ProjectLanguageDetector.dominant(project) } returns null
        val noWinnerVerdict =
            ProjectLanguageVerdict.NoWinner(
                mapOf("typescript" to 500L, "javascript" to 500L),
            )
        every { ProjectLanguageDetector.verdict(project) } returns noWinnerVerdict
        every { ProjectLanguageDetector.verdict(project, warmCache = true) } returns noWinnerVerdict

        val (steps, verdict, winner) = trace(project)

        assertEquals(4, steps.size)

        // PROJECT_OVERRIDE NOT_SET
        assertEquals(StepOutcome.NOT_SET, steps[0].outcome)
        // FORCED_LANGUAGE_OVERRIDE NOT_SET
        assertEquals(StepOutcome.NOT_SET, steps[1].outcome)
        // LANGUAGE_OVERRIDE NOT_DOMINANT
        assertEquals(StepOutcome.NOT_DOMINANT, steps[2].outcome)
        // PROJECT_FALLBACK WON
        val fallbackStep = steps[3]
        assertEquals(AccentResolver.Source.PROJECT_FALLBACK, fallbackStep.source)
        assertEquals("#5CCFE6", fallbackStep.hex)
        assertEquals(StepOutcome.WON, fallbackStep.outcome)
        assertEquals(fallbackStep, winner)

        assertEquals(noWinnerVerdict, verdict)
    }

    @Test
    fun `project fallback wins when no language accents are configured`() {
        val tmp = File(stubsDir, "fallback-no-language-accents").canonicalPath
        mappingsState.projectFallbackAccents[tmp] = "#5CCFE6"
        val project = stubProject(File(tmp))

        every { ProjectLanguageDetector.dominant(project) } returns null
        val noWinnerVerdict =
            ProjectLanguageVerdict.NoWinner(
                mapOf("typescript" to 500L, "javascript" to 500L),
            )
        every { ProjectLanguageDetector.verdict(project) } returns noWinnerVerdict
        every { ProjectLanguageDetector.verdict(project, warmCache = true) } returns noWinnerVerdict

        with(trace(project)) {
            with(assertNotNull(winner)) {
                assertEquals(AccentResolver.Source.PROJECT_FALLBACK, source)
                assertEquals("#5CCFE6", hex)
                assertEquals(StepOutcome.WON, outcome)
            }
            assertEquals(noWinnerVerdict, verdict)
        }
    }

    @Test
    fun `project fallback does not apply for Cold verdict`() {
        val tmp = File(stubsDir, "fallback-cold").canonicalPath
        mappingsState.projectFallbackAccents[tmp] = "#5CCFE6"
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        val project = stubProject(File(tmp))

        every { ProjectLanguageDetector.verdict(project) } returns ProjectLanguageVerdict.Cold

        val (steps, verdict, winner) = trace(project)

        assertEquals(ProjectLanguageVerdict.Cold, verdict)
        assertEquals(4, steps.size)

        with(steps[3]) {
            assertEquals(AccentResolver.Source.PROJECT_FALLBACK, source)
            assertEquals(StepOutcome.NOT_APPLICABLE, outcome)
            assertEquals("Fallback only applies when no dominant language", detail)
            assertNull(hex)
        }

        assertNull(winner)
    }

    @Test
    fun `project fallback does not apply for Detected verdict when language has accent`() {
        val tmp = File(stubsDir, "fallback-detected").canonicalPath
        mappingsState.projectFallbackAccents[tmp] = "#5CCFE6"
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        val project = stubProject(File(tmp))

        every { ProjectLanguageDetector.dominant(project) } returns "kotlin"
        every { ProjectLanguageDetector.verdict(project) } returns
            ProjectLanguageVerdict.Detected("kotlin", mapOf("kotlin" to 1_000L))

        val (steps, verdict, winner) = trace(project)

        assertEquals(ProjectLanguageVerdict.Detected("kotlin", mapOf("kotlin" to 1_000L)), verdict)
        // Language wins, short-circuits at step 2
        assertEquals(3, steps.size)
        val langStep = steps[2]
        assertEquals(StepOutcome.WON, langStep.outcome)
        assertEquals(langStep, winner)
    }

    @Test
    fun `strict diagnostics reject an invalid project fallback`() {
        val tmp = File(stubsDir, "fallback-invalid").canonicalPath
        mappingsState.languageAccents["kotlin"] = "#ABCDEF"
        mappingsState.projectFallbackAccents[tmp] = "bad-hex"
        val project = stubProject(File(tmp))

        every { ProjectLanguageDetector.dominant(project) } returns null
        every { ProjectLanguageDetector.verdict(project) } returns
            ProjectLanguageVerdict.NoWinner(mapOf("typescript" to 500L, "javascript" to 500L))

        val (steps, verdict, winner) = trace(project)

        assertEquals(ProjectLanguageVerdict.NoWinner(mapOf("typescript" to 500L, "javascript" to 500L)), verdict)
        with(steps[3]) {
            assertEquals(AccentResolver.Source.PROJECT_FALLBACK, source)
            assertEquals(StepOutcome.NOT_SET, outcome)
            assertEquals("Invalid hex in project fallback", detail)
        }

        assertNull(winner)
    }

    @Test
    fun `no configured overrides leave the winner unset`() {
        val project = stubProject(File(stubsDir, "no-overrides"))

        val (steps, verdict, winner) = trace(project)

        assertEquals(3, steps.size)

        steps.forEach { step ->
            with(step) {
                assertEquals(StepOutcome.NOT_SET, outcome, "$source should be NOT_SET")
                assertNull(hex)
            }
        }

        assertNull(winner)
        assertNull(verdict, "Verdict should be null — detector not consulted")
    }

    private fun trace(project: Project?): AccentOverrideTrace {
        val request = mappingsState.testResolutionRequest(AccentDetectorLookup.CacheOnlyLookup, AccentHexPolicy.STRICT)
        return AccentResolutionChainBuilder.traceOverrides(project, request)
    }

    private fun stubProject(baseDir: File): Project {
        val project = mockk<Project>()
        every { project.isDefault } returns false
        every { project.isDisposed } returns false
        every { project.basePath } returns baseDir.path
        every { project.name } returns baseDir.name
        return project
    }
}
