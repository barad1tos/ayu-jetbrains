package dev.ayuislands.font

import com.intellij.openapi.editor.colors.FontPreferences
import com.intellij.openapi.editor.colors.ModifiableFontPreferences

/** Copy a single group through the supported scheme write callback. */
internal class FontPreferenceWrite(
    private val owner: FontPreferences,
    private val change: FontFieldChange,
    private val beforeWrite: (FontWriteStep) -> Unit,
) : FontPreferences() {
    var applied = false
        private set

    override fun copyTo(preferences: FontPreferences) {
        check(preferences === owner) { "Font preference owner changed" }
        val writable = preferences as? ModifiableFontPreferences ?: error("Font preferences are not writable")
        val actual = FontData.captureExact(writable)
        check(change.field.matches(actual, change.before)) { "Font preference group changed" }

        val target = change.target

        fun writeScalar(action: () -> Unit) {
            beforeWrite(FontWriteStep(actual, target))
            action()
        }

        when (change.field) {
            FontPreferenceField.FAMILIES -> writeFamilies(writable, actual)
            FontPreferenceField.LIGATURES -> writeScalar { writable.setUseLigatures(target.ligatures) }
            FontPreferenceField.SPACING -> writeScalar { writable.lineSpacing = target.lineSpacing }
            FontPreferenceField.REGULAR_SUBFAMILY -> writeScalar { writable.regularSubFamily = target.regularSubFamily }
            FontPreferenceField.BOLD_SUBFAMILY -> writeScalar { writable.boldSubFamily = target.boldSubFamily }
        }
        applied = true
    }

    private fun writeFamilies(
        preferences: ModifiableFontPreferences,
        actual: FontData,
    ) {
        val target = change.target
        val recordedNames = actual.families.map(FontFamily::name).toSet()
        val relevantNames =
            buildSet {
                addAll(actual.effectiveFamilies)
                addAll(target.effectiveFamilies)
                target.families.forEach { add(it.name) }
            }
        check(relevantNames.none { it !in recordedNames && preferences.hasSize(it) }) {
            "An observed font size is outside the recorded family list"
        }
        val states = fontFamilyWriteStates(actual, target).iterator()
        var observed = actual

        fun write(action: () -> Unit) {
            val planned = states.next()
            beforeWrite(FontWriteStep(observed, planned))
            action()
            observed = FontData.captureExact(preferences)
            check(change.field.matches(observed, planned)) {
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
