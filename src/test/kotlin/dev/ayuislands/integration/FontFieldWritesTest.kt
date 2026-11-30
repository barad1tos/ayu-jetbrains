package dev.ayuislands.integration

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.testFramework.ApplicationRule
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFamily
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
            assertTrue(editor.writeField(scheme, FontPreferenceField.SPACING, owner, before, changed))
            scheme.isUseLigatures = true

            assertTrue(editor.writeField(scheme, FontPreferenceField.SPACING, owner, changed, before))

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
            editor.writeField(scheme, FontPreferenceField.FAMILIES, owner, before, changed)
            scheme.lineSpacing = 1.8f

            assertTrue(editor.writeField(scheme, FontPreferenceField.FAMILIES, owner, changed, before))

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
                assertTrue(console.writeField(scheme, field, owner, before, changed))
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
            assertFalse(editor.writeField(scheme, FontPreferenceField.SPACING, owner, before, before))

            scheme.lineSpacing = 1.8f
            assertFailsWith<IllegalStateException> {
                editor.writeField(scheme, FontPreferenceField.SPACING, owner, before, changed)
            }
            assertEquals(1.8f, editor.read(scheme).lineSpacing)

            scheme.setUseAppFontPreferencesInEditor()
            assertFailsWith<IllegalStateException> {
                editor.writeField(scheme, FontPreferenceField.SPACING, owner, before, changed)
            }
            assertEquals(FontSnapshot.Inherited, editor.captureExact(scheme))
        }
    }

    private fun FontSurface.read(scheme: EditorColorsScheme): FontData =
        (captureExact(scheme) as FontSnapshot.Explicit).preferences

    private fun scheme(): EditorColorsScheme =
        EditorColorsSchemeImpl(EditorColorsManager.getInstance().globalScheme).apply {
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
