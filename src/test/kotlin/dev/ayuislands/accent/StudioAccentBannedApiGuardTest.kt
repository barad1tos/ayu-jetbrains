package dev.ayuislands.accent

import dev.ayuislands.studio.StudioPlatformAccent
import dev.ayuislands.studio.session.StudioAccentUiOperation
import dev.ayuislands.studio.session.StudioAccentUiOwner
import dev.ayuislands.studio.session.StudioChromePeerOwner
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertFalse

/** Guards Accent Apply and its EDT dispatch against recursive theme refresh. */
class StudioAccentBannedApiGuardTest {
    private val bytecode: String by lazy {
        listOf(
            StudioPlatformAccent::class.java,
            StudioAccentUiOperation::class.java,
            StudioAccentUiOwner::class.java,
            StudioChromePeerOwner::class.java,
            AccentApplyPlanRunner::class.java,
        ).joinToString("\n", transform = ::disassemble)
    }

    private fun disassemble(owner: Class<*>): String {
        val resource = checkNotNull(owner.getResource("${owner.simpleName}.class"))
        val classpath =
            when (resource.protocol) {
                "file" ->
                    generateSequence(Path.of(resource.toURI()).parent) { it.parent }
                        .drop(owner.packageName.count { it == '.' } + 1)
                        .first()

                "jar" -> Path.of(URI.create(resource.toURI().rawSchemeSpecificPart.substringBefore("!/")))
                else -> error("Unsupported class resource: $resource")
            }
        val classes =
            classFiles(classpath, owner.packageName.replace('.', '/'))
                .filter { file ->
                    val enclosing = file.removeSuffix(".class").substringBefore('$')
                    enclosing == owner.simpleName || enclosing == "${owner.simpleName}Kt"
                }.map { "${owner.packageName}.${it.removeSuffix(".class")}" }
        check(owner.name in classes) { "Could not find compiled ${owner.name}" }

        val arguments = listOf("javap", "-v", "-p", "-classpath", classpath.toString()) + classes
        val process = ProcessBuilder(arguments).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { "Could not disassemble ${owner.name}: $output" }
        return output
    }

    private fun classFiles(
        classpath: Path,
        directory: String,
    ): List<String> {
        if (Files.isDirectory(classpath)) {
            return Files.list(classpath.resolve(directory)).use { entries ->
                entries.map { it.fileName.toString() }.filter { it.endsWith(".class") }.toList()
            }
        }
        return JarFile(classpath.toFile()).use { jar ->
            jar
                .entries()
                .asSequence()
                .map { it.name }
                .filter { it.endsWith(".class") && it.substringBeforeLast('/') == directory }
                .map { it.substringAfterLast('/') }
                .toList()
        }
    }

    @Test
    fun `Studio Accent Apply does not call SwingUtilities updateComponentTreeUI`() {
        assertFalse(
            bytecode.contains("javax/swing/SwingUtilities.updateComponentTreeUI:"),
            "Studio Accent Apply must not use SwingUtilities.updateComponentTreeUI " +
                "(triggers ActionToolbar.updateUI → SlowOperations SEVERE crash). " +
                "Use ComponentTreeRefresher.notifyOnly or window.repaint() instead.",
        )
    }

    @Test
    fun `Studio Accent Apply does not call LafManager updateUI`() {
        assertFalse(
            bytecode.contains("com/intellij/ide/ui/LafManager.updateUI:"),
            "Studio Accent Apply must not call LafManager.updateUI — it re-enters the " +
                "LAF cycle and recurses during apply/revert. Use notifyOnly.",
        )
    }

    @Test
    fun `Studio Accent Apply does not reference LafManagerListener`() {
        assertFalse(
            bytecode.contains("LafManagerListener"),
            "Studio Accent Apply must not publish or subscribe to LafManagerListener.TOPIC. " +
                "Publishing lookAndFeelChanged from the apply path would recurse. " +
                "notifyOnly only.",
        )
    }
}
