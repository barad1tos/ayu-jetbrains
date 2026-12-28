# ProGuard rules for Ayu Islands JetBrains plugin
# Goal: obfuscate licensing internals, keep all plugin.xml references

-dontoptimize
-dontshrink

# JDK modules for Waveform CPU timing and Studio XML transport.
-libraryjars <java.home>/jmods/java.management.jmod(!**.jar;!module-info.class)
-libraryjars <java.home>/jmods/java.xml.jmod(!**.jar;!module-info.class)

# Kotlin metadata
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# plugin.xml: Settings and lifecycle entry points
-keep class dev.ayuislands.studio.ui.StudioSettingsConfigurable { *; }
-keep class dev.ayuislands.studio.StudioStartupActivity { *; }
-keep class dev.ayuislands.studio.StudioAppListener { *; }
-keep class dev.ayuislands.studio.StudioLicenseListener { *; }

# Read-only settings service
-keep class dev.ayuislands.settings.AyuIslandsSettings { *; }

# Extension point interface + all implementations
-keep interface dev.ayuislands.accent.AccentElement { *; }
-keep class dev.ayuislands.accent.elements.** { *; }

# Preserve the field names used when importing 2.x preferences.
-keep class dev.ayuislands.settings.AyuIslandsState { *; }

# Application service reading confirmed project and language overrides
-keep class dev.ayuislands.settings.mappings.AccentMappingsSettings { *; }
# Preserve legacy XML map names during import.
-keep class dev.ayuislands.settings.mappings.AccentMappingsState { *; }
# Resolver + detector singletons called from kept classes
-keep class dev.ayuislands.accent.AccentResolver { *; }
-keep class dev.ayuislands.accent.ProjectLanguageDetector { *; }
# Project service for language detector cache invalidation
-keep class dev.ayuislands.accent.ProjectLanguageRootChangeListener { *; }

# MessageBus pub/sub for component-tree refresh. Topic is accessed reflectively by the
# platform's message-bus machinery to deserialize listeners; the fun interface is the
# listener type registered via project.messageBus.connect(this).subscribe(TOPIC, ...).
-keep class dev.ayuislands.ui.ComponentTreeRefresher { *; }
-keep class dev.ayuislands.ui.ComponentTreeRefreshedTopic { *; }
-keep class dev.ayuislands.ui.ComponentTreeRefreshedListener { *; }

# Enums — serialized by name
-keep enum dev.ayuislands.accent.AyuVariant { *; }
-keep enum dev.ayuislands.accent.AccentElementId { *; }
-keep enum dev.ayuislands.accent.AccentGroup { *; }
# Step names appear verbatim in torn-apply/revert WARN logs — obfuscation
# would break the triage grep contract ("Accent apply torn at <step>").
-keep enum dev.ayuislands.accent.AccentApplyStep { *; }
-keep enum dev.ayuislands.glow.GlowStyle { *; }
-keep enum dev.ayuislands.glow.GlowAnimation { *; }
-keep enum dev.ayuislands.glow.GlowTabMode { *; }
-keep enum dev.ayuislands.glow.GlowPreset { *; }
-keep enum dev.ayuislands.glow.GlowPlacement { *; }
-keep enum dev.ayuislands.glow.GlowShape { *; }
-keep enum dev.ayuislands.glow.waveform.WaveformMovement { *; }
-keep enum dev.ayuislands.glow.waveform.WaveformBaseline { *; }
-keep enum dev.ayuislands.font.FontWeight { *; }
-keep enum dev.ayuislands.font.FontPreset { *; }
-keep enum dev.ayuislands.vcs.VcsColorPreset { *; }
-keep enum dev.ayuislands.vcs.VcsColorCategory { *; }
-keep enum dev.ayuislands.syntax.SyntaxPreset { *; }
-keep enum dev.ayuislands.syntax.PrimitiveCategory { *; }
-keep enum dev.ayuislands.syntax.FontStyleOverride { *; }
-keep enum dev.ayuislands.syntax.FontEmphasis { *; }
-keep enum dev.ayuislands.settings.PanelWidthMode { *; }
-keep enum dev.ayuislands.settings.CommitPathDisplayMode { *; }

# Project service for Project View tweaks
-keep class dev.ayuislands.projectview.ProjectViewScrollbarManager { *; }
-keep class dev.ayuislands.projectview.ProjectViewScrollbarManager$Companion { *; }

# Project service for editor scrollbars
-keep class dev.ayuislands.editor.EditorScrollbarManager { *; }
-keep class dev.ayuislands.editor.EditorScrollbarManager$Companion { *; }

# Application services for syntax presets, overlays and confirmed settings
-keep class dev.ayuislands.syntax.SyntaxOverlayLoader { *; }
-keep class dev.ayuislands.syntax.SyntaxIntensityService { *; }
-keep class dev.ayuislands.syntax.SyntaxIntensityState { *; }

# Project services for workspace panels
-keep class dev.ayuislands.commitpanel.CommitPanelAutoFitManager { *; }
-keep class dev.ayuislands.gitpanel.GitPanelAutoFitManager { *; }

# plugin.xml: fileEditorProvider (onboarding wizard)
-keep class dev.ayuislands.onboarding.OnboardingEditorProvider { *; }

# plugin.xml: fileEditorProvider (free onboarding wizard)
-keep class dev.ayuislands.onboarding.FreeOnboardingEditorProvider { *; }

# plugin.xml: fileEditorProvider (What's New release showcase)
-keep class dev.ayuislands.whatsnew.WhatsNewEditorProvider { *; }

# plugin.xml: action (Tools → Show What's New…)
-keep class dev.ayuislands.whatsnew.ShowWhatsNewAction { *; }

# plugin.xml: action (Tools → Ayu Islands → Rescan Project Language)
-keep class dev.ayuislands.actions.RescanLanguageAction { *; }

# plugin.xml: action + CustomComponentAction (MainToolbarRight Quick-Switcher chip)
-keep class dev.ayuislands.accent.toolbar.QuickSwitcherWidgetAction { *; }

# plugin.xml: statusBarWidgetFactory (Accent diagnostics widget)
-keep class dev.ayuislands.accent.statusbar.AccentStatusBarWidgetFactory { *; }

# Public API singletons (called from kept classes)
-keep class dev.ayuislands.accent.AccentColor { *; }
-keep class dev.ayuislands.glow.GlowOverlayManager { *; }


# plugin.xml: applicationListeners (drop language-detector cache on project close)
-keep class dev.ayuislands.accent.ProjectLanguageCacheInvalidator { *; }

# LicenseChecker — keep class name + public API, obfuscate private crypto internals
# Kotlin `object` compiles to instance methods (public final), not static
-keep class dev.ayuislands.licensing.LicenseChecker {
    public static final java.lang.String PRODUCT_CODE;
    public final *** isLicensed();
    public final *** isLicensedOrGrace();
    public final *** requestLicense(java.lang.String);
    public final *** notifyTrialExpired(...);
}

# Kotlin singleton INSTANCE fields
-keepclassmembers class * {
    public static final ** INSTANCE;
}

# Suppress warnings for IDE platform APIs and JDK modules
-dontwarn com.intellij.**
-dontwarn org.jetbrains.**
-dontwarn kotlin.**
-dontwarn kotlinx.**
-dontwarn java.awt.datatransfer.**
