package dev.ayuislands.font

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.FontPreferences
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.editor.colors.impl.FontPreferencesImpl

/** Independent preference owners; inherited console fonts continue following the editor. */
internal enum class FontSurface {
    EDITOR,
    CONSOLE,
    ;

    fun isAvailable(scheme: EditorColorsScheme): Boolean {
        if (this == EDITOR) return true
        // Inheritance is observable even when global preferences mask the scheme's console getter.
        if (scheme.isUseEditorFontPreferencesInConsole) return true
        val native = scheme as? AbstractColorsScheme ?: return false
        val capture = ConsolePreferencesCapture()
        native.copyTo(capture)
        // The public getter may expose global preferences while its setter targets the scheme.
        return capture.capturedPreferences === scheme.consoleFontPreferences
    }

    fun preferences(scheme: EditorColorsScheme): FontPreferences =
        when (this) {
            EDITOR -> scheme.fontPreferences
            CONSOLE -> scheme.consoleFontPreferences
        }

    fun explicitOwner(scheme: EditorColorsScheme): FontPreferences? =
        if (isAvailable(scheme) && !inherits(scheme)) preferences(scheme) else null

    fun capture(scheme: EditorColorsScheme): FontSnapshot = capture(scheme, FontData::capture)

    fun captureExact(scheme: EditorColorsScheme): FontSnapshot = capture(scheme, FontData::captureExact)

    private fun capture(
        scheme: EditorColorsScheme,
        read: (FontPreferences) -> FontData,
    ): FontSnapshot {
        if (inherits(scheme)) return FontSnapshot.Inherited
        return FontSnapshot.Explicit(read(preferences(scheme)))
    }

    private fun inherits(scheme: EditorColorsScheme): Boolean =
        when (this) {
            EDITOR -> scheme.isUseAppFontPreferencesInEditor
            CONSOLE -> scheme.isUseEditorFontPreferencesInConsole
        }

    fun write(
        scheme: EditorColorsScheme,
        snapshot: FontSnapshot,
    ) {
        // Native preference setters do not mark the scheme for saving, even after partial writes.
        (scheme as? AbstractColorsScheme)?.setSaveNeeded(true)
        when (snapshot) {
            FontSnapshot.Inherited ->
                when (this) {
                    EDITOR -> scheme.setUseAppFontPreferencesInEditor()
                    CONSOLE -> scheme.setUseEditorFontPreferencesInConsole()
                }
            is FontSnapshot.Explicit -> writePreferences(scheme, snapshot.preferences.toPreferences())
        }
    }

    /** Apply one group to the still-explicit owner observed by the caller. */
    fun writeField(
        scheme: EditorColorsScheme,
        owner: FontPreferences,
        change: FontFieldChange,
        beforeWrite: (FontWriteStep) -> Unit = {},
    ): Boolean {
        check(explicitOwner(scheme) === owner) { "Font preference owner changed" }
        val (field, expected, target) = change
        val actual = FontData.captureExact(owner)
        check(field.matches(actual, expected)) { "Font preference group changed" }
        if (field.matches(actual, target)) return false
        val mutation = FontPreferenceWrite(owner, change, beforeWrite)
        (scheme as? AbstractColorsScheme)?.setSaveNeeded(true)
        writePreferences(scheme, mutation)
        check(
            mutation.applied && preferences(scheme) === owner && field.matches(FontData.captureExact(owner), target),
        ) { "Font preference write did not settle" }
        return true
    }

    private fun writePreferences(
        scheme: EditorColorsScheme,
        preferences: FontPreferences,
    ) {
        when (this) {
            EDITOR -> scheme.fontPreferences = preferences
            CONSOLE -> scheme.consoleFontPreferences = preferences
        }
    }
}

/** Public copyTo callback exposes the local owner without querying internal application services. */
private class ConsolePreferencesCapture : EditorColorsSchemeImpl(null) {
    var capturedPreferences: FontPreferences? = null
        private set

    override fun setConsoleFontPreferences(preferences: FontPreferences) {
        capturedPreferences = preferences
    }
}

/** Inheritance is a live user choice, not a copy of the current global font values. */
internal sealed interface FontSnapshot {
    data object Inherited : FontSnapshot

    data class Explicit(
        val preferences: FontData,
    ) : FontSnapshot
}

internal data class FontFamily(
    val name: String,
    val size: Float?,
)

/** Exact ordered native preference data, including unavailable families and absent sizes. */
internal data class FontData(
    val effectiveFamilies: List<String>,
    val families: List<FontFamily>,
    val templateSize: Float,
    val lineSpacing: Float,
    val ligatures: Boolean,
    val regularSubFamily: String?,
    val boldSubFamily: String?,
) {
    fun toPreferences(): FontPreferencesImpl =
        FontPreferencesImpl().apply {
            setEffectiveFontFamilies(this@FontData.effectiveFamilies)
            setRealFontFamilies(families.map(FontFamily::name))
            setTemplateFontSize(templateSize)
            for ((name, size) in families) {
                size?.let { setFontSize(name, it) }
            }
            lineSpacing = this@FontData.lineSpacing
            setUseLigatures(ligatures)
            regularSubFamily = this@FontData.regularSubFamily
            boldSubFamily = this@FontData.boldSubFamily
        }

    companion object {
        fun capture(preferences: FontPreferences): FontData = capture(preferences, exact = false)

        fun captureExact(preferences: FontPreferences): FontData = capture(preferences, exact = true)

        private fun capture(
            preferences: FontPreferences,
            exact: Boolean,
        ): FontData {
            val captured = CapturedFontPreferences(exact)
            preferences.copyTo(captured)
            return FontData(
                effectiveFamilies = captured.effectiveFontFamilies.toList(),
                families = captured.realFontFamilies.map { FontFamily(it, captured.size(it)) },
                templateSize = captured.templateSize,
                lineSpacing = captured.lineSpacing,
                ligatures = captured.useLigatures(),
                regularSubFamily = captured.regularSubFamily,
                boldSubFamily = captured.boldSubFamily,
            )
        }
    }
}

/** Native copyTo supplies template and raw per-family sizes through public setters. */
private class CapturedFontPreferences(
    exact: Boolean,
) : FontPreferencesImpl() {
    private val rawSizes = if (exact) mutableMapOf<String, Float>() else null
    var templateSize: Float = DEFAULT_FONT_SIZE.toFloat()
        private set

    fun size(family: String): Float? =
        if (rawSizes == null) {
            if (hasSize(family)) getSize2D(family) else null
        } else {
            rawSizes[family]
        }

    override fun resetFontSizes() {
        rawSizes?.clear()
        super.resetFontSizes()
    }

    override fun setFontSize(
        fontFamily: String,
        size: Float,
    ) {
        rawSizes?.set(fontFamily, size)
        super.setFontSize(fontFamily, size)
    }

    override fun setTemplateFontSize(size: Float) {
        templateSize = size
        super.setTemplateFontSize(size)
    }
}
