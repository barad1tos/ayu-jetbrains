package dev.ayuislands.studio.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.onboarding.OnboardingUrls
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.settings.SettingsOpenContextSource
import dev.ayuislands.studio.StudioService
import javax.swing.JComponent

internal class StudioSettingsConfigurable : Configurable {
    private var settings: StudioNativeSettings? = null

    override fun getDisplayName(): String = "Ayu Islands"

    override fun createComponent(): JComponent {
        val opened = settings ?: openSettings().also { settings = it }
        return opened.createComponent()
    }

    override fun isModified(): Boolean = settings?.isModified == true

    override fun apply() {
        settings?.apply()
    }

    override fun reset() {
        settings?.reset()
    }

    override fun cancel() {
        settings?.cancel()
    }

    override fun disposeUIResources() {
        settings?.disposeUIResources()
        settings = null
    }

    private fun openSettings(): StudioNativeSettings {
        val context = SettingsOpenContextSource().capture()
        val variant = AyuVariant.detect() ?: AyuVariant.MIRAGE
        val application = service<StudioService>().application
        val opened =
            runWithModalProgressBlocking(
                ModalTaskOwner.guess(),
                "Opening Ayu Islands",
                TaskCancellation.cancellable(),
            ) {
                application.openSettings(
                    variant = variant,
                    context = context,
                    createAccentSection = { edit, revealSystemRule ->
                        StudioAccentSection(
                            onDraftChanged = edit,
                            shuffleColor = { selected ->
                                AccentHex.require(ContrastAwareColorGenerator.generate(selected))
                            },
                            revealSystemRule = revealSystemRule,
                        )
                    },
                    openCommunityLink = ::openCommunityLink,
                )
            }
        return opened ?: StudioNativeSettings(createHost = { null })
    }

    private fun openCommunityLink(link: StudioCommunityLink) {
        val url =
            when (link) {
                StudioCommunityLink.SHARE_SETUP -> OnboardingUrls.DISCUSSIONS_SHOW_SETUP
                StudioCommunityLink.REQUEST_FEATURE -> OnboardingUrls.DISCUSSIONS_FEATURE_REQUESTS
            }
        BrowserUtil.browse(url)
    }
}
