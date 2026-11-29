package dev.ayuislands.integration

import com.intellij.testFramework.ApplicationRule
import dev.ayuislands.studio.ui.StudioAccentSettingsScenarios
import org.junit.Rule
import org.junit.Test

class StudioSystemSettingsTest {
    @get:Rule
    val app = ApplicationRule()

    @Test
    fun `system appearance stages both night theme flavors and preserves other settings`() =
        StudioAccentSettingsScenarios.editSystemAppearance()

    @Test
    fun `system accent rules mask an editable profile value until apply`() =
        StudioAccentSettingsScenarios.editSystemAccentRule()

    @Test
    fun `a pending system accent rule replaces a retained color only in draft`() =
        StudioAccentSettingsScenarios.previewChangedSystemRule()

    @Test
    fun `the System rule reveals and persists the migrated disclosure independently of Cancel`() =
        StudioAccentSettingsScenarios.restoreSystemDisclosure()

    @Test
    fun `Apply accepts the existing draft after saving System disclosure`() =
        StudioAccentSettingsScenarios.applyAfterSystemDisclosure()

    @Test
    fun `System disclosure reports failed or unconfirmed saves and preserves the appearance draft`() =
        StudioAccentSettingsScenarios.reportUnconfirmedSystemDisclosure()
}
