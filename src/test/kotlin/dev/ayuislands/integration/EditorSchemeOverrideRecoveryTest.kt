package dev.ayuislands.integration

import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.options.SchemeManager
import com.intellij.openapi.options.SchemeManagerFactory
import com.intellij.openapi.options.SchemeProcessor
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.ApplicationRule
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import dev.ayuislands.theme.EditorSchemeOwner
import dev.ayuislands.theme.OverrideWriteResult
import org.jdom.Element
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorSchemeOverrideRecoveryTest {
    @get:Rule
    val applicationRule = ApplicationRule()

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scheme: InterruptedColorScheme
    private lateinit var factory: SchemeManagerFactory
    private lateinit var schemeManager: SchemeManager<EditorColorsSchemeImpl>

    @Before
    fun setUp() {
        val parent =
            requireNotNull(EditorColorsManager.getInstance().getScheme(EditorColorsManager.getDefaultSchemeName()))
        scheme =
            InterruptedColorScheme(parent).apply {
                name = "Personal Accent"
                setSaveNeeded(true)
            }
        factory = SchemeManagerFactory.getInstance()
        schemeManager =
            factory.create(
                "editor-override-recovery",
                object : SchemeProcessor<EditorColorsSchemeImpl, EditorColorsSchemeImpl>() {
                    override fun writeScheme(scheme: EditorColorsSchemeImpl): Element = scheme.writeScheme()
                },
                null,
                temporaryFolder.newFolder("schemes").toPath(),
                SettingsCategory.UI,
            )
        schemeManager.addScheme(scheme)
    }

    @After
    fun tearDown() {
        if (::schemeManager.isInitialized) factory.dispose(schemeManager)
        EditorSchemeOverrides.reset()
    }

    @Test
    fun interruptedApplyRestoresPreviousAccentOnReopenedScheme() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        val owner = EditorSchemeOwner.AlwaysOn
        scheme.setColor(key, Color.BLUE)
        EditorSchemeOverrides.writeColor(scheme, owner, key, Color.CYAN)
        val metadataKey = EditorSchemeOverrides.SchemeEntry.ColorEntry(key).metadataKey
        val previousMetadata = scheme.metaProperties.getProperty(metadataKey)
        schemeManager.save()

        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, Color.ORANGE)
        val recovery = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        val reloaded = saveAndReload()
        assertEquals(Color.ORANGE, reloaded.getColor(key))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))

        assertEquals(Color.CYAN, reloaded.getColor(key))
        assertEquals(previousMetadata, reloaded.metaProperties.getProperty(metadataKey))
        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))
        EditorSchemeOverrides.restore(reloaded, owner)
        assertEquals(Color.BLUE, reloaded.getColor(key))
    }

    @Test
    fun interruptedApplyRestoresInheritedAttributes() {
        val key = DefaultLanguageHighlighterColors.KEYWORD
        val original = assertNotNull(scheme.getAttributes(key)).clone()
        val requested = original.clone().apply { foregroundColor = Color.ORANGE }
        val prepared =
            EditorSchemeOverrides.prepareAttributeOverride(scheme, EditorSchemeOwner.AlwaysOn, key, requested)
        val recovery = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        val reloaded = saveAndReload()
        assertEquals(requested, reloaded.getAttributes(key))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))

        assertEquals(original, reloaded.getAttributes(key))
        assertNull(reloaded.metaProperties.getProperty(recovery.metadataKey))
        val direct = reloaded.directlyDefinedAttributes[key.externalName]
        assertTrue(direct == null || direct === AbstractColorsScheme.INHERITED_ATTRS_MARKER)
    }

    @Test
    fun recoveryPreservesAUserColorChangedAfterApply() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        scheme.setColor(key, Color.BLUE)
        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, key, Color.ORANGE)
        val recovery = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        scheme.setColor(key, Color.GREEN)
        val reloaded = saveAndReload()
        val currentMetadata = reloaded.metaProperties.getProperty(recovery.metadataKey)
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.FOREIGN, Recovery.restore(reloaded, recovery))

        assertEquals(Color.GREEN, reloaded.getColor(key))
        assertEquals(currentMetadata, reloaded.metaProperties.getProperty(recovery.metadataKey))
    }

    @Test
    fun recoveryRestoresMetadataWhenApplyStopsBeforeSettingColor() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        scheme.setColor(key, Color.BLUE)
        schemeManager.save()
        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, key, Color.ORANGE)
        val recovery = assertNotNull(prepared.recovery)
        scheme.failOnColor = key
        assertFailsWith<IllegalStateException> { prepared.apply() }
        val reloaded = saveAndReload()
        assertEquals(Color.BLUE, reloaded.getColor(key))
        assertEquals(recovery.written.metadata, reloaded.metaProperties.getProperty(recovery.metadataKey))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))

        schemeManager.addScheme(reloaded)
        val recovered = saveAndReload()
        assertEquals(Color.BLUE, recovered.getColor(key))
        assertNull(recovered.metaProperties.getProperty(recovery.metadataKey))
    }

    private class InterruptedColorScheme(
        parent: EditorColorsScheme,
    ) : EditorColorsSchemeImpl(parent) {
        var failOnColor: ColorKey? = null

        override fun setColor(
            key: ColorKey,
            color: Color?,
        ) {
            check(key != failOnColor) { "Interrupted before setting the color" }
            super.setColor(key, color)
        }
    }

    private fun saveAndReload(): EditorColorsSchemeImpl {
        schemeManager.save()
        val saved =
            schemeManager.rootDirectory
                .listFiles()
                .orEmpty()
                .single()
        return EditorColorsSchemeImpl(scheme.parentScheme).apply { readExternal(JDOMUtil.load(saved)) }
    }
}
