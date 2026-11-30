package dev.ayuislands.integration

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.FontPreferences
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.testFramework.ApplicationRule
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFamily
import dev.ayuislands.font.FontFieldChange
import dev.ayuislands.font.FontFieldCheckpoint
import dev.ayuislands.font.FontFieldRollback
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import org.junit.Rule
import org.junit.Test
import javax.swing.SwingUtilities
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FontFieldWritesTest {
    @get:Rule
    val application = ApplicationRule()

    @Test
    fun capturesRawFamilySizes() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val original = FontSurface.EDITOR.read(scheme)

            assertEquals(listOf("Dialog", "Unavailable fallback", "Monospaced"), original.effectiveFamilies)
            assertEquals(listOf(16.5f, 0f, null), original.families.map(FontFamily::size))
            assertEquals(13.25f, original.templateSize)
            assertEquals(original, FontData.captureExact(original.toPreferences()))
        }
    }

    @Test
    fun restoresOwnedSpacingAndKeepsForeignLigatures() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            val owner = scheme.fontPreferences
            val before = editor.read(scheme)
            val console = FontSurface.CONSOLE.read(scheme)
            val changed = before.copy(lineSpacing = 1.5f)
            assertTrue(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, changed)))
            scheme.isUseLigatures = true

            assertTrue(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, changed, before)))

            assertEquals(before.copy(ligatures = true), editor.read(scheme))
            assertEquals(console, FontSurface.CONSOLE.read(scheme))
            assertSame(owner, scheme.fontPreferences)
        }
    }

    @Test
    fun restoresOrderedFallbackFamilies() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            val owner = scheme.fontPreferences
            val before = editor.read(scheme)
            val changed =
                before.copy(
                    effectiveFamilies = listOf("Monospaced"),
                    families = listOf(FontFamily("Monospaced", 18f)),
                    templateSize = 18f,
                )
            editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.FAMILIES, before, changed))
            scheme.lineSpacing = 1.8f

            assertTrue(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.FAMILIES, changed, before)))

            assertEquals(before.copy(lineSpacing = 1.8f), editor.read(scheme))
        }
    }

    @Test
    fun writesIndependentConsolePreferences() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR.read(scheme)
            val console = FontSurface.CONSOLE
            val owner = scheme.consoleFontPreferences
            val before = console.read(scheme)
            val changed = before.copy(ligatures = true, regularSubFamily = "Regular", boldSubFamily = "Bold")
            val fields =
                listOf(
                    FontPreferenceField.LIGATURES,
                    FontPreferenceField.REGULAR_SUBFAMILY,
                    FontPreferenceField.BOLD_SUBFAMILY,
                )
            for (field in fields) {
                assertTrue(console.writeField(scheme, owner, FontFieldChange(field, before, changed)))
            }

            assertEquals(changed, console.read(scheme))
            assertEquals(editor, FontSurface.EDITOR.read(scheme))
        }
    }

    @Test
    fun refusesStaleGroupsAndInheritedOwners() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            val owner = scheme.fontPreferences
            val before = editor.read(scheme)
            val changed = before.copy(lineSpacing = 1.5f)
            assertFalse(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, before)))

            scheme.lineSpacing = 1.8f
            assertFailsWith<IllegalStateException> {
                editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, changed))
            }
            assertEquals(1.8f, editor.read(scheme).lineSpacing)

            scheme.setUseAppFontPreferencesInEditor()
            assertFailsWith<IllegalStateException> {
                editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, changed))
            }
            assertEquals(FontSnapshot.Inherited, editor.captureExact(scheme))
        }
    }

    @Test
    fun restoresLastAcceptedSpacing() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            scheme.lineSpacing = 1.4f
            val accepted = editor.read(scheme)
            val checkpoint = spacingChange(scheme, 1.7f)

            checkpoint.apply()
            scheme.isUseLigatures = true
            assertEquals(FontFieldRollback.RESTORED, checkpoint.restore())

            assertEquals(accepted.copy(ligatures = true), editor.read(scheme))
        }
    }

    @Test
    fun keepsForeignSpacing() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val checkpoint = spacingChange(scheme, 1.5f)
            checkpoint.apply()
            scheme.lineSpacing = 1.8f

            assertEquals(FontFieldRollback.FOREIGN, checkpoint.restore())
            assertEquals(1.8f, scheme.lineSpacing)
            scheme.lineSpacing = 1.5f
            assertEquals(FontFieldRollback.FOREIGN, checkpoint.restore())
            assertEquals(1.5f, scheme.lineSpacing)
        }
    }

    @Test
    fun keepsNewConsoleInheritance() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val console = FontSurface.CONSOLE
            val target = console.read(scheme).copy(lineSpacing = 1.5f)
            val checkpoint =
                checkNotNull(FontFieldCheckpoint.capture(scheme, console, FontPreferenceField.SPACING, target))
            checkpoint.apply()
            scheme.setUseEditorFontPreferencesInConsole()

            assertEquals(FontFieldRollback.FOREIGN, checkpoint.restore())
            assertEquals(FontSnapshot.Inherited, console.captureExact(scheme))
        }
    }

    @Test
    fun restoresAfterSetterThrows() {
        SwingUtilities.invokeAndWait {
            val scheme = failingScheme()
            val accepted = FontSurface.EDITOR.read(scheme)
            val checkpoint = spacingChange(scheme, 1.5f)
            scheme.failAfterCopy = true

            assertFailsWith<IllegalStateException> { checkpoint.apply() }
            assertEquals(1.5f, scheme.lineSpacing)

            assertEquals(FontFieldRollback.RESTORED, checkpoint.restore())
            assertEquals(accepted, FontSurface.EDITOR.read(scheme))
        }
    }

    @Test
    fun retryRecognizesCompletedRestore() {
        SwingUtilities.invokeAndWait {
            val scheme = failingScheme()
            val accepted = FontSurface.EDITOR.read(scheme)
            val checkpoint = spacingChange(scheme, 1.5f)
            checkpoint.apply()
            scheme.failAfterCopy = true
            assertFailsWith<IllegalStateException> { checkpoint.restore() }
            assertEquals(accepted, FontSurface.EDITOR.read(scheme))
            val copies = scheme.copies

            assertEquals(FontFieldRollback.RESTORED, checkpoint.restore())

            assertEquals(copies, scheme.copies)
            assertEquals(accepted, FontSurface.EDITOR.read(scheme))
        }
    }

    @Test
    fun rejectedWriteLeavesNewerValue() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val checkpoint = spacingChange(scheme, 1.5f)
            scheme.lineSpacing = 1.5f

            assertFailsWith<IllegalStateException> { checkpoint.apply() }
            assertEquals(FontFieldRollback.SKIPPED, checkpoint.restore())
            assertEquals(1.5f, scheme.lineSpacing)
        }
    }

    private fun spacingChange(
        scheme: EditorColorsScheme,
        spacing: Float,
    ): FontFieldCheckpoint =
        checkNotNull(
            FontFieldCheckpoint.capture(
                scheme,
                FontSurface.EDITOR,
                FontPreferenceField.SPACING,
                FontSurface.EDITOR.read(scheme).copy(lineSpacing = spacing),
            ),
        )

    private fun FontSurface.read(scheme: EditorColorsScheme): FontData =
        (captureExact(scheme) as FontSnapshot.Explicit).preferences

    private fun scheme(): EditorColorsScheme =
        EditorColorsSchemeImpl(EditorColorsManager.getInstance().globalScheme).also(::initializeFonts)

    private fun failingScheme(): FailingFontScheme =
        FailingFontScheme(EditorColorsManager.getInstance().globalScheme).also(::initializeFonts)

    private fun initializeFonts(scheme: EditorColorsScheme) {
        with(scheme) {
            val familyNames = listOf("Dialog", "Unavailable fallback", "Monospaced")
            val baseline =
                FontData(
                    effectiveFamilies = familyNames,
                    families =
                        listOf(
                            FontFamily(familyNames[0], 16.5f),
                            FontFamily(familyNames[1], 0f),
                            FontFamily(familyNames[2], null),
                        ),
                    templateSize = 13.25f,
                    lineSpacing = 1.2f,
                    ligatures = false,
                    regularSubFamily = null,
                    boldSubFamily = null,
                )
            fontPreferences = baseline.toPreferences()
            val console =
                baseline.copy(
                    effectiveFamilies = listOf("Monospaced"),
                    families = listOf(FontFamily("Monospaced", 14.5f)),
                )
            consoleFontPreferences = console.toPreferences()
        }
    }

    private class FailingFontScheme(
        parent: EditorColorsScheme,
    ) : EditorColorsSchemeImpl(parent) {
        var failAfterCopy = false
        var copies = 0
            private set

        override fun setFontPreferences(preferences: FontPreferences) {
            super.setFontPreferences(preferences)
            copies++
            if (failAfterCopy) {
                failAfterCopy = false
                error("Font setter lost its acknowledgement")
            }
        }
    }
}
