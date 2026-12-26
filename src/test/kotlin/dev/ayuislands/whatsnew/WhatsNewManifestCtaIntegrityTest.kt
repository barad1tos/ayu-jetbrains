package dev.ayuislands.whatsnew

import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Checks shipped images and settings IDs against plugin resources. Opening the selected page needs an IDE test. */
class WhatsNewManifestCtaIntegrityTest {
    @Test
    fun `all shipped manifest ctaOpenSettingsTargetIds are real applicationConfigurable ids`() {
        val pluginXml = readPluginXml()
        val configurableIds = extractApplicationConfigurableIds(pluginXml)

        forEachShippedManifest { version, manifest ->
            val targetId = manifest.ctaOpenSettingsTargetId
            assertNotNull(targetId, "v$version manifest must declare a CTA target id")

            assertTrue(
                targetId in configurableIds,
                "v$version ctaOpenSettingsTargetId='$targetId' must match an applicationConfigurable id; " +
                    "found ids: $configurableIds",
            )
        }
    }

    @Test
    fun `all shipped manifest slide images exist and decode`() {
        forEachShippedManifest { version, manifest ->
            manifest.slides.forEach { assertSlideImageDecodes(version, it) }
        }
    }

    @Test
    fun `the release preview shows the full profile workflow in order`() {
        with(assertNotNull(WhatsNewManifestLoader.load("3.0.0-preview"))) {
            assertTrue(!ctaOpenSettingsLabel.isNullOrBlank(), "The preview must label the settings button")
            assertEquals(
                listOf("slide-preview.png", "slide-create.png", "slide-switch.png"),
                slides.map { it.image },
            )
        }
    }

    private fun assertSlideImageDecodes(
        version: String,
        slide: WhatsNewSlide,
    ) {
        val image = slide.image ?: return
        val slideLabel = "v$version slide '${slide.title}'"
        val resourcePath = "whatsnew/v$version/$image"
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
        assertNotNull(stream, "$slideLabel image must exist at $resourcePath")

        val decoded = stream.use(ImageIO::read)
        assertNotNull(decoded, "$slideLabel image must decode as a PNG")
        assertTrue(decoded.width > 0 && decoded.height > 0, "$slideLabel image must have non-zero dimensions")
    }

    private fun readPluginXml(): String {
        val stream = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
        assertNotNull(stream, "META-INF/plugin.xml must be on the test classpath")
        return stream.use { it.readBytes() }.toString(Charsets.UTF_8)
    }

    private fun extractApplicationConfigurableIds(xml: String): List<String> {
        // Cheap regex over the XML — avoids pulling in a full XML parser for
        // a meta-test. The pattern matches both <applicationConfigurable id="X"...>
        // and the multi-attribute form with id on a different line.
        val pattern =
            Regex(
                """<applicationConfigurable\b[^>]*?\bid="([^"]+)"""",
                RegexOption.DOT_MATCHES_ALL,
            )
        return pattern.findAll(xml).map { it.groupValues[1] }.toList()
    }

    private fun forEachShippedManifest(block: (String, WhatsNewManifest) -> Unit) {
        for (version in SHIPPED_MANIFEST_VERSIONS) {
            val manifest = WhatsNewManifestLoader.load(version)
            assertNotNull(manifest, "v$version manifest must load — it ships with the plugin")
            block(version, manifest)
        }
    }

    private companion object {
        val SHIPPED_MANIFEST_VERSIONS = listOf("2.5.0", "2.6.0", "2.7.0", "3.0.0")
    }
}
