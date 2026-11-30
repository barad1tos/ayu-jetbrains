package dev.ayuislands.font

import com.intellij.openapi.editor.colors.FontPreferences
import com.intellij.openapi.editor.colors.ModifiableFontPreferences

/** Copy a single group through the supported scheme write callback. */
internal class FontPreferenceWrite(
    private val owner: FontPreferences,
    private val field: FontPreferenceField,
    private val expected: FontData,
    private val target: FontData,
) : FontPreferences() {
    var applied = false
        private set

    override fun copyTo(preferences: FontPreferences) {
        check(preferences === owner) { "Font preference owner changed" }
        val writable = preferences as? ModifiableFontPreferences ?: error("Font preferences are not writable")
        check(field.matches(FontData.captureExact(writable), expected)) { "Font preference group changed" }
        when (field) {
            FontPreferenceField.FAMILIES -> writeFamilies(writable)
            FontPreferenceField.LIGATURES -> writable.setUseLigatures(target.ligatures)
            FontPreferenceField.SPACING -> writable.lineSpacing = target.lineSpacing
            FontPreferenceField.REGULAR_SUBFAMILY -> writable.regularSubFamily = target.regularSubFamily
            FontPreferenceField.BOLD_SUBFAMILY -> writable.boldSubFamily = target.boldSubFamily
        }
        applied = true
    }

    private fun writeFamilies(preferences: ModifiableFontPreferences) {
        val recordedNames = expected.families.map(FontFamily::name).toSet()
        val relevantNames =
            buildSet {
                addAll(expected.effectiveFamilies)
                addAll(target.effectiveFamilies)
                target.families.forEach { add(it.name) }
            }
        check(relevantNames.none { it !in recordedNames && preferences.hasSize(it) }) {
            "An observed font size is outside the recorded family list"
        }
        val states = fontFamilyWriteStates(expected, target).iterator()

        fun write(action: () -> Unit) {
            action()
            check(field.matches(FontData.captureExact(preferences), states.next())) {
                "Font family write did not settle"
            }
        }
        write { preferences.setEffectiveFontFamilies(target.effectiveFamilies) }
        write { preferences.setRealFontFamilies(target.families.map(FontFamily::name)) }
        write { preferences.setTemplateFontSize(target.templateSize) }
        write { preferences.resetFontSizes() }
        for ((name, size) in target.families) {
            if (size != null) write { preferences.setFontSize(name, size) }
        }
    }
}
