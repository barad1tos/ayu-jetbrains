package dev.ayuislands.studio.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.onboarding.OnboardingUrls
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.settings.SettingsOpenContextSource
import dev.ayuislands.studio.StudioService
import javax.swing.JComponent

// Each tab has its own scroll pane. An outer pane would scroll past the end of shorter tabs.
internal class StudioSettingsConfigurable :
    Configurable,
    Configurable.NoScroll {
    private var settings: StudioNativeSettings? = null
    private var noticePane: JBScrollPane? = null

    override fun getDisplayName(): String = "Ayu Islands"

    override fun createComponent(): JComponent {
        val opened = settings ?: openSettings().also { settings = it }
        val content = opened.createComponent()
        if (content is StudioSettingsPanel) return content

        // Unavailable and migration notices have no tab to scroll long messages into view.
        return noticePane ?: JBScrollPane(content).apply {
            border = JBUI.Borders.empty()
            noticePane = this
        }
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
        noticePane = null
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
