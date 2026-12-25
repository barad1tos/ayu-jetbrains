package dev.ayuislands.accent

import com.intellij.openapi.extensions.ExtensionPointName
import dev.ayuislands.accent.elements.AbstractChromeElement

private val accentElements = ExtensionPointName<AccentElement>("com.ayuislands.theme.accentElement")

internal fun registeredChromeElements(): List<AbstractChromeElement> =
    accentElements.extensionList.filterIsInstance<AbstractChromeElement>()
