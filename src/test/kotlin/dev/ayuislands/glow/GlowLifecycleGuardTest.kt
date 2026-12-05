package dev.ayuislands.glow

import com.intellij.openapi.util.io.FileUtil
import java.io.File
import kotlin.test.Test
import kotlin.test.fail

/** Companion to [GlowFallbackBannedApiGuardTest] for delayed attachment entry points. */
class GlowLifecycleGuardTest {
    private val source: String by lazy {
        val file =
            File(
                System.getProperty("user.dir"),
                "src/main/kotlin/dev/ayuislands/glow/GlowOverlayManager.kt",
            )
        stripComments(FileUtil.loadFile(file))
    }

    private fun stripComments(input: String): String {
        val noBlock = input.replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
        return noBlock
            .lineSequence()
            .joinToString("\n") { line -> line.replaceFirst(Regex("//.*$"), "") }
    }

    private fun extractFunctionBody(signaturePrefix: String): String {
        val start = source.indexOf(signaturePrefix)
        require(start >= 0) { "Could not locate '$signaturePrefix' in stripped source" }
        val openBrace = source.indexOf('{', start)
        require(openBrace >= 0) { "Could not locate opening brace for '$signaturePrefix'" }
        var depth = 1
        var i = openBrace + 1
        while (i < source.length && depth > 0) {
            when (source[i]) {
                '{' -> depth++
                '}' -> depth--
            }
            if (depth == 0) return source.substring(openBrace + 1, i)
            i++
        }
        error("Unbalanced braces while extracting body for '$signaturePrefix'")
    }

    @Test
    fun `focus ring and late overlay attach honor external glow allow-list`() {
        val focusBody = extractFunctionBody("fun initializeFocusRingGlow(")
        val attachBody = extractFunctionBody("fun attachOverlay(")

        if (!focusBody.contains("isExternalGlowBlocked(context, render, \"initializeFocusRingGlow\")")) {
            fail("initializeFocusRingGlow must guard AccentContext.External through isExternalGlowBlocked")
        }
        if (!attachBody.contains("isExternalGlowBlocked(context, render, \"attachOverlay($")) {
            fail("attachOverlay must guard AccentContext.External through isExternalGlowBlocked")
        }
    }
}
