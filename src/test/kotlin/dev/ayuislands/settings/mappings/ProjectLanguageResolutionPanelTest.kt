package dev.ayuislands.settings.mappings

import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.EmptyIcon
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ProjectLanguageVerdict
import java.awt.BorderLayout
import java.awt.Rectangle
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectLanguageResolutionPanelTest {
    @Test
    fun `detected percentages stay visible above actions when the panel narrows and widens`() {
        checkResizing(
            weights = mapOf("kotlin" to 87L, "python" to 9L, "java" to 4L),
            narrowText = "Kotlin (87%) • Python (9%) • Java (4%)",
        )
    }

    @Test
    fun `a long breakdown wraps between pairs without losing the other percentage`() {
        checkResizing(
            weights = mapOf("kotlin" to 62L, "python" to 21L, "java" to 12L, "ruby" to 3L, "swift" to 2L),
            narrowText = "Kotlin (62%) • Python (21%)\nJava (12%) • other (5%)",
        )
    }

    @Test
    fun `an iconless breakdown keeps a language name and its percentage together when pairs no longer fit`() {
        checkResizing(
            weights = mapOf("kotlin" to 56L, "custom • a&b" to 24L, "java" to 15L, "ruby" to 5L),
            narrowText = "Kotlin (56%)\nCustom • a&b (24%)\nJava (15%)\nother (5%)",
            iconWidth = null,
        )
    }

    @Test
    fun `a single oversized plugin name keeps its share and exposes the full name on hover`() {
        val name = "dialect".repeat(10)
        checkResizing(
            weights = mapOf("kotlin" to 65L, name to 35L),
            expectClipping = true,
            narrowText = "Kotlin (65%)\n${name.replaceFirstChar { it.uppercase() }} (35%)",
        )
    }

    private fun checkResizing(
        weights: Map<String, Long>,
        narrowText: String,
        iconWidth: Int? = 16,
        expectClipping: Boolean = false,
    ) {
        val calls = ResolutionCalls()
        lateinit var host: ResolutionHost
        SwingUtilities.invokeAndWait {
            val languageIcon = iconWidth?.let { EmptyIcon.create(it) }
            val panel = panel(calls = calls, languageIconForId = { languageIcon })
            panel.refresh(
                ProjectLanguageResolutionPanel.State(
                    verdict = ProjectLanguageVerdict.Detected(languageId = "kotlin", weights = weights),
                    forcedLanguageId = null,
                    fallbackHex = null,
                    activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                    canMutate = true,
                    canRescan = true,
                ),
            )
            host = ResolutionHost(panel, narrowText, iconWidth, expectClipping)
        }
        try {
            SwingUtilities.invokeAndWait { host.addNotify() }
            for (narrow in listOf(false, true, false)) {
                SwingUtilities.invokeAndWait { host.resizePanel(narrow) }
                // Let Swing deliver the resize before the next validation.
                SwingUtilities.invokeAndWait {
                    host.checkRows(narrow)
                    if (narrow) host.actionLinks.forEach { it.doClick(0) }
                }
            }
            assertEquals(listOf("kotlin"), calls.forcedLanguages)
            assertEquals(1, calls.rescanCount)
        } finally {
            SwingUtilities.invokeAndWait { host.removeNotify() }
        }
    }

    private class ResolutionHost(
        private val panel: ProjectLanguageResolutionPanel,
        private val narrowText: String,
        private val iconWidth: Int?,
        private val expectClipping: Boolean,
    ) : JPanel(BorderLayout()) {
        private val rows = panel.components.filterIsInstance<JPanel>()
        private val labels = rows.flatMap { it.components.toList() }.filterIsInstance<JLabel>()
        private val prefix = labels.single { it.text == "Detected in this project:" }
        private val fullText = narrowText.replace("\n", " • ")
        private val breakdown = labels.single { it.parent === prefix.parent && it !== prefix }
        private val wide = panel.preferredSize
        private val narrowWidth =
            when {
                narrowText == fullText -> wide.width - prefix.preferredSize.width / 2
                narrowText.lines().size == 2 && !expectClipping -> breakdown.preferredSize.width
                else -> breakdown.preferredSize.width / 2
            }
        val actionLinks = rows.last().components.filterIsInstance<ActionLink>()

        init {
            add(panel, BorderLayout.NORTH)
        }

        fun resizePanel(narrow: Boolean) {
            setSize(if (narrow) narrowWidth else wide.width, wide.height * 2)
            validate()
        }

        fun checkRows(narrow: Boolean) {
            validate()
            if (narrow) {
                assertTrue(breakdown.y >= prefix.y + prefix.height)
            } else {
                assertTrue(breakdown.x >= prefix.x + prefix.width)
                assertEquals(wide.height, panel.height)
            }
            assertTrue(Rectangle(breakdown.parent.size).contains(breakdown.bounds), "The percentages are clipped")
            val visibleText = breakdown.text.removeSurrounding("<html>", "</html>").replace("<br>", "\n")
            assertEquals(fullText, breakdown.accessibleContext.accessibleName)
            if (narrow && expectClipping) {
                assertTrue(visibleText.startsWith("Kotlin (65%)\nDialect"))
                assertTrue(visibleText.endsWith(" (35%)"))
                assertEquals(fullText, breakdown.toolTipText)
            } else {
                assertEquals(if (narrow) narrowText.replace("&", "&amp;") else fullText, visibleText)
                assertNull(breakdown.toolTipText)
            }
            assertEquals(iconWidth, breakdown.icon?.iconWidth)
            val lineHeight = breakdown.getFontMetrics(breakdown.font).height
            assertTrue(breakdown.height >= lineHeight * visibleText.lines().size)
            val actions = rows.last()
            assertTrue(breakdown.parent.y + breakdown.parent.height <= actions.y)
            assertTrue(Rectangle(panel.size).contains(actions.bounds))
            assertEquals(listOf("Force Kotlin", "Rescan"), actionLinks.map { it.text })
            for (link in actionLinks) {
                assertTrue(link.isShowing && Rectangle(actions.size).contains(link.bounds), link.text)
            }
        }
    }

    @Test
    fun `summary renders detected winner with active source`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "kotlin",
                        weights = mapOf("kotlin" to 900L, "java" to 100L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            "Accent source: Language override (Kotlin, 90%)\n" +
                "Detected in this project: Kotlin (90%) • Java (10%)",
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `summary renders detected winner when scan proportions are unavailable`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "kotlin",
                        weights = null,
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            "Accent source: Language override (Kotlin)\n" +
                "Detected in this project: Kotlin",
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `detected language icon renders beside scan value instead of source value`() {
        val icon = EmptyIcon.create(16)
        val panel = panel(languageIconForId = { icon })

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "java",
                        weights = mapOf("java" to 1_000L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.PROJECT_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest()

        assertNull(labels.first { it.second == "Project override" }.first)
        assertEquals(icon, labels.first { it.second == "Java (100%)" }.first)
    }

    @Test
    fun `detected language with visible tail renders icon beside detected breakdown`() {
        val icon = EmptyIcon.create(16)
        val panel = panel(languageIconForId = { icon })

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "kotlin",
                        weights = mapOf("kotlin" to 900L, "java" to 100L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest()

        assertEquals(icon, labels.first { it.second == "Kotlin (90%) • Java (10%)" }.first)
    }

    @Test
    fun `summary renders detected winner with language fallback source`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "typescript",
                        weights = mapOf("typescript" to 900L, "javascript" to 100L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            listOf(
                "Accent source: Language fallback override (TypeScript, 90%)",
                "Detected in this project: TypeScript (90%) • JavaScript (10%)",
            ).joinToString("\n"),
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `summary renders manual language when fallback source is active`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "kotlin",
                        weights = mapOf("kotlin" to 1_000L),
                    ),
                forcedLanguageId = "typescript",
                fallbackHex = "#5CCFE6",
                activeSource = AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            "Accent source: Language fallback override (TypeScript, manual)\n" +
                "Detected in this project: TypeScript (manual)",
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `summary renders no winner proportions with active source`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("typescript" to 500L, "javascript" to 500L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            "Accent source: Global\n" +
                "Detected in this project: Polyglot — no single dominant language. Global accent applies.\n" +
                "JavaScript 50% · TypeScript 50%",
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `summary explains polyglot project override keeps project accent`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("typescript" to 500L, "javascript" to 500L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.PROJECT_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            "Accent source: Project override\n" +
                "Detected in this project: Polyglot — no single dominant language. Project override applies.\n" +
                "JavaScript 50% · TypeScript 50%",
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `no winner detail renders language icons beside each named percentage`() {
        val icon = EmptyIcon.create(16)
        val panel = panel(languageIconForId = { icon })

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("kotlin" to 700L, "java" to 300L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest()

        assertEquals(icon, labels.first { it.second == "Kotlin 70%" }.first)
        assertEquals(icon, labels.first { it.second == "Java 30%" }.first)
        assertNull(labels.first { it.second == "·" }.first)
    }

    @Test
    fun `forced language state renders source and clear action`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Detected("typescript", mapOf("typescript" to 1_000L)),
                forcedLanguageId = "typescript",
                fallbackHex = null,
                activeSource = AccentResolver.Source.FORCED_LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = true,
                canSetFallbackToCurrentAccent = true,
            ),
        )

        assertEquals(
            "Accent source: Language override (TypeScript, manual)\n" +
                "Detected in this project: TypeScript (manual)",
            panel.currentSummaryForTest(),
        )
        assertTrue(
            ProjectLanguageResolutionPanel.CLEAR_FORCED_LANGUAGE_LABEL in
                panel.labelsForTest().map { it.second },
        )
    }

    @Test
    fun `summary appends fallback hex when project fallback is active`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("typescript" to 500L, "javascript" to 500L),
                    ),
                forcedLanguageId = null,
                fallbackHex = "#5CCFE6",
                activeSource = AccentResolver.Source.PROJECT_FALLBACK,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            listOf(
                "Accent source: Project fallback #5CCFE6",
                "Detected in this project: Polyglot — no single dominant language. Project fallback applies.",
                "JavaScript 50% · TypeScript 50%",
            ).joinToString("\n"),
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `summary renders clear one-line states for cold empty and unavailable verdicts`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Cold,
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )
        assertEquals(
            "Accent source: Global\nDetected in this project: Detection pending",
            panel.currentSummaryForTest(),
        )

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Empty,
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )
        assertEquals(
            "Accent source: Global\nDetected in this project: No project languages detected",
            panel.currentSummaryForTest(),
        )

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Unavailable,
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )
        assertEquals(
            "Accent source: Global\nDetected in this project: Project language detection unavailable",
            panel.currentSummaryForTest(),
        )
    }

    @Test
    fun `no winner actions set fallback to current accent without forcing tied top language`() {
        val calls = ResolutionCalls()
        val panel = panel(calls = calls)

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("typescript" to 500L, "javascript" to 500L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest().map { it.second }
        assertTrue(ProjectLanguageResolutionPanel.SET_FALLBACK_LABEL in labels)
        assertFalse(labels.any { it.startsWith("Force ") })

        panel.triggerActionForTest(ProjectLanguageResolutionPanel.SET_FALLBACK_LABEL)

        assertEquals(listOf("#5CCFE6"), calls.fallbacks)
        assertEquals(emptyList(), calls.forcedLanguages)
    }

    @Test
    fun `no winner without current accent hides fallback action`() {
        val calls = ResolutionCalls()
        val panel = panel(calls = calls, currentAccentHex = { null })

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("typescript" to 700L, "javascript" to 300L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
                canSetFallbackToCurrentAccent = false,
            ),
        )

        val labels = panel.labelsForTest().map { it.second }
        assertFalse(ProjectLanguageResolutionPanel.SET_FALLBACK_LABEL in labels)
        assertTrue("Force TypeScript" in labels)
        assertEquals(emptyList(), calls.fallbacks)
    }

    @Test
    fun `no winner actions force unique top language`() {
        val calls = ResolutionCalls()
        val panel = panel(calls = calls)

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.NoWinner(
                        mapOf("typescript" to 700L, "javascript" to 300L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest().map { it.second }
        assertTrue("Force TypeScript" in labels)

        panel.triggerActionForTest("Force TypeScript")

        assertEquals(listOf("typescript"), calls.forcedLanguages)
    }

    @Test
    fun `empty no-winner scan explains unresolved proportions`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.NoWinner(emptyMap()),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = false,
            ),
        )

        assertEquals(
            "Accent source: Global\n" +
                "Detected in this project: Polyglot — no single dominant language. Global accent applies.\n" +
                "unresolved",
            panel.currentSummaryForTest(),
        )
        assertTrue("unresolved" in panel.labelsForTest().map { it.second })
    }

    @Test
    fun `detected action forces detected language`() {
        val calls = ResolutionCalls()
        val panel = panel(calls = calls)

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "kotlin",
                        weights = mapOf("kotlin" to 1_000L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        panel.triggerActionForTest("Force Kotlin")

        assertEquals(listOf("kotlin"), calls.forcedLanguages)
    }

    @Test
    fun `rescan action exposes tooltip metadata`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Cold,
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = true,
            ),
        )

        val rescanLabel =
            panel
                .labelsForTest()
                .first { it.second == ProjectLanguageResolutionPanel.RESCAN_LABEL }

        assertEquals(
            ProjectLanguageResolutionPanel.RESCAN_TOOLTIP,
            rescanLabel.third,
        )
    }

    @Test
    fun `rescan action ignores duplicate click while detector is busy`() {
        val calls = ResolutionCalls()
        val panel = panel(calls = calls, canRescanNow = { false })

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Cold,
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.GLOBAL,
                canMutate = true,
                canRescan = true,
            ),
        )

        panel.triggerActionForTest(ProjectLanguageResolutionPanel.RESCAN_LABEL)

        assertEquals(0, calls.rescanCount)
    }

    @Test
    fun `clear actions clear existing forced language and fallback`() {
        val calls = ResolutionCalls()
        val panel = panel(calls = calls)

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = ProjectLanguageVerdict.Cold,
                forcedLanguageId = "typescript",
                fallbackHex = "#5CCFE6",
                activeSource = AccentResolver.Source.FORCED_LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest().map { it.second }
        assertTrue(ProjectLanguageResolutionPanel.CLEAR_FORCED_LANGUAGE_LABEL in labels)
        assertTrue(ProjectLanguageResolutionPanel.CLEAR_FALLBACK_LABEL in labels)

        panel.triggerActionForTest(ProjectLanguageResolutionPanel.CLEAR_FORCED_LANGUAGE_LABEL)
        panel.triggerActionForTest(ProjectLanguageResolutionPanel.CLEAR_FALLBACK_LABEL)

        assertEquals(1, calls.clearForcedCount)
        assertEquals(1, calls.clearFallbackCount)
    }

    @Test
    fun `diagnostics labels do not expose raw html for hostile language ids`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "<html><b>evil</b></html>",
                        weights = mapOf("<html><b>evil</b></html>" to 1_000L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest().map { it.second }
        assertFalse(labels.any { it.contains("<html", ignoreCase = true) })
    }

    @Test
    fun `diagnostics labels escape ampersands in language ids`() {
        val panel = panel()

        panel.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict =
                    ProjectLanguageVerdict.Detected(
                        languageId = "bridge&router",
                        weights = mapOf("bridge&router" to 1_000L),
                    ),
                forcedLanguageId = null,
                fallbackHex = null,
                activeSource = AccentResolver.Source.LANGUAGE_OVERRIDE,
                canMutate = true,
                canRescan = false,
            ),
        )

        val labels = panel.labelsForTest().map { it.second }
        assertTrue(labels.any { it.contains("Bridge&amp;router") })
        assertFalse(labels.any { it.contains("Bridge&router") })
    }

    private fun panel(
        calls: ResolutionCalls = ResolutionCalls(),
        currentAccentHex: () -> String? = { "#5CCFE6" },
        canRescanNow: () -> Boolean = { true },
        languageIconForId: (String) -> Icon? = { null },
    ): ProjectLanguageResolutionPanel =
        ProjectLanguageResolutionPanel(
            currentAccentHex = currentAccentHex,
            onSetFallback = calls.fallbacks::add,
            onSetForcedLanguage = calls.forcedLanguages::add,
            onClearForcedLanguage = { calls.clearForcedCount += 1 },
            onClearFallback = { calls.clearFallbackCount += 1 },
            onRescan = { calls.rescanCount += 1 },
            canRescanNow = canRescanNow,
            languageIconForId = languageIconForId,
        )

    private data class ResolutionCalls(
        val fallbacks: MutableList<String> = mutableListOf(),
        val forcedLanguages: MutableList<String> = mutableListOf(),
        var clearForcedCount: Int = 0,
        var clearFallbackCount: Int = 0,
        var rescanCount: Int = 0,
    )
}
