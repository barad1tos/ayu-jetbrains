package dev.ayuislands.accent.toolbar

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.util.messages.MessageBus
import com.intellij.util.messages.MessageBusConnection
import dev.ayuislands.accent.AccentChangeListener
import dev.ayuislands.accent.AccentChangedTopic
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.studio.StudioApplicationLifetime
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import java.awt.Color
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class QuickSwitcherChipFocusSwapTest {
    private lateinit var studio: StudioApplicationLifetime
    private val accentListener = slot<AccentChangeListener>()
    private val activationListener = slot<ApplicationActivationListener>()

    @BeforeTest
    fun setUp() {
        val application = mockk<Application>(relaxed = true)
        val messageBus = mockk<MessageBus>(relaxed = true)
        val connection = mockk<MessageBusConnection>(relaxed = true)
        mockkStatic(ApplicationManager::class)
        every { ApplicationManager.getApplication() } returns application
        every { application.messageBus } returns messageBus
        every { messageBus.connect(any<Disposable>()) } returns connection
        every { connection.subscribe(AccentChangedTopic.TOPIC, capture(accentListener)) } returns Unit
        every { connection.subscribe(ApplicationActivationListener.TOPIC, capture(activationListener)) } returns Unit
        studio = stubToolbarStudio(application)
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `activation paints the confirmed accent of the newly focused project`() {
        every { studio.quickSwitcherAccent() } returns ResolvedAccent(AccentResolver.Source.GLOBAL, "#FFCC66")
        val chip = QuickSwitcherChipComponent()
        chip.addNotify()
        try {
            val previous = chip.icon
            every { studio.quickSwitcherAccent() } returns null
            activationListener.captured.applicationActivated(mockk(relaxed = true))
            assertSame(previous, chip.icon)

            val pinned = ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, "#5CCFE6")
            every { studio.quickSwitcherAccent() } returns pinned
            activationListener.captured.applicationActivated(mockk(relaxed = true))
            assertEquals(Color(0x5CCFE6), (chip.icon as LayeredAccentIcon).accentColor)
            assertEquals("#5CCFE6 — Project override", chip.toolTipText)
        } finally {
            chip.removeNotify()
        }
    }

    @Test
    fun `accent notifications refresh the latest confirmed color on the EDT`() {
        every { studio.quickSwitcherAccent() } returns ResolvedAccent(AccentResolver.Source.GLOBAL, "#FFCC66")
        val chip = QuickSwitcherChipComponent()
        chip.addNotify()
        try {
            every { studio.quickSwitcherAccent() } returns ResolvedAccent(AccentResolver.Source.GLOBAL, "#DFBFFF")
            accentListener.captured.accentChanged(
                mockk(relaxed = true),
                AccentHex.unsafeOf("#FFCC66"),
                AccentResolver.Source.GLOBAL,
            )
            SwingUtilities.invokeAndWait { }

            assertEquals(Color(0xDFBFFF), (chip.icon as LayeredAccentIcon).accentColor)
        } finally {
            chip.removeNotify()
        }
    }
}
