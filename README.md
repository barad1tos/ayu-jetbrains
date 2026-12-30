

<p align="center">
  <img src="assets/logo.png" alt="Ayu Islands" width="280">
</p>

<p align="center">
  <strong>Not another color swap</strong> — a unified aesthetic engine for every JetBrains IDE.
</p>

<p align="center">
  <a href="https://plugins.jetbrains.com/plugin/30373-ayu-islands">
    <img src="https://img.shields.io/badge/Install-JetBrains%20Marketplace-FFCC66?style=for-the-badge&logo=jetbrains&logoColor=white&colorA=1F2430" alt="Install from Marketplace">
  </a>
</p>

<p align="center">
  <a href="https://github.com/barad1tos/ayu-jetbrains/actions/workflows/build.yml">
    <img src="https://github.com/barad1tos/ayu-jetbrains/actions/workflows/build.yml/badge.svg" alt="Build">
  </a>
  <a href="https://codecov.io/gh/barad1tos/ayu-jetbrains">
    <img src="https://codecov.io/gh/barad1tos/ayu-jetbrains/graph/badge.svg" alt="Coverage">
  </a>
  <a href="https://plugins.jetbrains.com/plugin/30373-ayu-islands">
    <img src="https://img.shields.io/jetbrains/plugin/v/30373-ayu-islands?label=Marketplace&colorA=1F2430&colorB=FFCC66" alt="JetBrains Marketplace">
  </a>
  <a href="https://plugins.jetbrains.com/plugin/30373-ayu-islands">
    <img src="https://img.shields.io/jetbrains/plugin/d/30373-ayu-islands?colorA=1F2430&colorB=73D0FF" alt="Downloads">
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/license-BSL--1.1-FFAD66?colorA=1F2430" alt="License">
  </a>
</p>

<br>

<p align="center">
  <img src="assets/Hero.gif" alt="Ayu Islands preset switching — Whisper, Ambient, Neon, Cyberpunk" width="100%">
</p>

---

Ayu Islands synchronizes palette, font, glow, and accent color into a cohesive look — one click, entire mood shift. Built on [ayu-colors](https://github.com/ayu-theme/ayu-colors) (MIT) and **endorsed by [Ike Ku](https://github.com/dempfi)**, the original Ayu author, who called the project *"brilliant"* and invited it to [ayutheme.com](https://ayutheme.com).

> **30-day premium trial included.** All premium features unlocked on install, no credit card. The free tier is a complete theme — not a teaser.

## What sets it apart

- **Aesthetic engine, not a skin** — 500+ hand-tuned UI properties, expanded semantic highlighting, and dedicated settings panels to shape how the IDE looks and feels
- **4 curated presets** — Whisper, Ambient, Neon, Cyberpunk — each synchronizes font, glow intensity, and indent colors into one cohesive mood
- **Syntax control surface** — language-aware syntax presets for everyone, plus Pro-level Custom tuning and readability controls when you want comments, docs, and operators to recede
- **Plugin ecosystem** — accent color propagates into CodeGlance Pro and Indent Rainbow. As far as I know, no other JetBrains theme does this
- **Creator-endorsed** — the original Ayu author endorsed this project and invited it to the official Ayu site

## Profiles and preview

Open **Settings → Appearance & Behavior → Ayu Islands** and pick **Whisper**, **Ambient**, **Neon**, **Cyberpunk**, or **Custom**. Use the **Current** and **Draft** previews to compare your active appearance with the selected profile and any edits before you click **Apply**.

To keep a draft as a reusable profile, choose **Create profile…** from **Profile actions** and click **Apply**. Manual profiles are available in the free tier. Individual settings use their existing feature tiers.

## Premium — make the IDE feel yours

|                                                                                                                                                                                   |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| <img src="assets/feature-project-pins.png" width="360" alt="Project pins with an accent for each project"><br><img src="assets/feature-language-pins.png" width="360" alt="Language pins and the detected project languages"> | **Accent control** lets you choose which editor elements use your accent, from links and scrollbars to bracket matches. **Accent rotation** cycles through a preset list or picks a random color with enough contrast.<br><br>**Per-project** pins take priority over **per-language** pins. In this example, Kotlin uses orange and Python uses cyan. Check the **language-proportions** breakdown and **language override diagnostics** to see which pin applies. Run **Rescan Project Language** to refresh the result.<br><br>With **chrome tinting**, the status bar, navigation bar, tool window stripes and panel borders can follow the accent. Turn on **Accent from project icon** to use the color from `.idea/icon.png` when a project has no pin.                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| <img src="assets/feature-glow.png" width="360" alt="Glow preview and effect controls">                                                                                            | **Glow** frames the editor and selected tool windows. Choose Soft, Sharp Neon, Gradient or an ECG waveform. For a solid glow, choose Pulse, Breathe or Reactive animation. Adjust the effect while you watch the preview.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| <img src="assets/feature-font.png" width="360" alt="Font preset, code preview and font controls">                                                                                 | **4 font presets** pair Whisper, Ambient, Neon and Cyberpunk with a typeface. Preview the code, then adjust size, spacing, weight and ligatures. You can install, delete or **reinstall fonts** from Settings after confirming the change.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| <img src="assets/feature-workspace.png" width="360" alt="Workspace preview and Project View settings">                                                                            | **Workspace** controls the editor and tool windows. Hide the filesystem path and horizontal scrollbar in Project View. Set a fixed width or use **auto-fit** with minimum and maximum widths for Project View, Commit and Git. The **Git panel splitter** adjusts the space for branches and file changes. **Commit Panel path display** can shorten paths or show them in tooltips.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| <img src="assets/feature-integrations.png" width="360" alt="Plugin integrations and external theme support">                                                                      | **Plugin sync** can tint the CodeGlance Pro viewport and color Indent Rainbow guides when those plugins are installed. In **External Theme Support**, choose which Ayu features stay active when you switch to another IDE theme.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |
| <img src="assets/feature-bracket-scope.png" width="360" alt="Bracket scope in the Accent tab">                                                                                    | **Bracket scope** draws an accent stripe in the gutter when the caret is on a bracket. The stripe spans the matching pair.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |

**Quick-Switcher Widget** — click the outer edge of the accent chip in the main toolbar to choose a profile, change the theme variant, toggle Islands UI or pick a color. The popup also offers Follow system, Copy Hex and, with Premium, Chrome tinting, Glow, Accent rotation, Pin, Random, Lighter and Darker.

With Premium and an Ayu theme active, click the center of the chip to pin or unpin the accent for the focused project. Otherwise, the center opens the popup too. Right-click for a keyboard-friendly menu. Its Pin action always pins the accent. To hide the chip, turn off **Show quick-switcher widget in main toolbar** under **Settings → Ayu Islands → Accent → More Settings → Quick Switcher**.

**Tab styling** — Islands UI offers underline, full accent bar, or none; Classic UI has underline thickness from hairline to bold.

**VCS color customization** — *Settings → Ayu Islands → VCS* tunes intensity across five surfaces (diff viewer, Project View file status, editor gutter, conflict markers, Git blame annotations). Each section carries its own profile — **Whisper**, **Ambient**, **Neon**, **Cyberpunk**, or **Custom** with per-surface sliders. Master toggle off by default; 2.6.2 colors stay byte-identical until you opt in.

**Syntax tuning** — *Settings → Ayu Islands → Syntax* gives Pro users per-language sliders for declarations, identifiers, keywords/docs, literals, and operators. Each confirmed primitive also has a compact **Bold / Italic** control: emphasis layers on top of its inherited Color Scheme style by default, while **Replace inherited style** applies an exact font style when explicitly selected. Add global readability controls — **Dim comments**, **Soften documentation**, **Quiet operators**, **Emphasize declarations** — when you want dense code to breathe without editing individual Color Scheme keys.

**Font preset recovery** — turning presets off restores your earlier font settings only when they still belong to the same color scheme and match what Ayu Islands applied. Manual changes and console inheritance are preserved. If recovery cannot be matched safely, your current fonts and a recovery backup are kept, with a warning. Applying a new preset after disabling starts from your current settings.

**New or renamed schemes** — choose a font preset and Apply in Settings to manage fonts for a newly selected, renamed, or copied color scheme. To keep the same preset and options, open **Customize**, select **Reapply preset**, then click **Apply**. Earlier settings from before an IDE scheme rename are kept as a backup and are not restored automatically.

**Onboarding wizard** — a full-tab welcome opens on first install with preset cards, theme variant picker, and accent swatches. After upgrades, a **release showcase** tab opens automatically with captioned screenshots of the marquee features; reopen anytime via *Tools → Ayu Islands → Show What's New*.

## Free — a complete theme, not a teaser

6 theme variants (Mirage, Dark, Light — Classic & Islands UI). 40+ individually crafted language syntaxes, expanded semantic highlighting, and four one-click syntax presets. 12 accent presets + custom picker + macOS system sync. 4 font presets with one-click apply and live preview. Full VCS/diff colors and a 16-color terminal scheme. All free. No time limit. No feature degradation.

## Theme variants

<details open>
<summary><strong>Mirage</strong> — warm blue-gray</summary>
<br>
<img src="assets/preview-mirage-islands.png" alt="Ayu Islands Mirage preview" width="100%">
</details>

<details>
<summary><strong>Dark</strong> — deep midnight</summary>
<br>
<img src="assets/preview-dark-islands.png" alt="Ayu Islands Dark preview" width="100%">
</details>

<details>
<summary><strong>Light</strong> — warm daylight</summary>
<br>
<img src="assets/preview-light-islands.png" alt="Ayu Islands Light preview" width="100%">
</details>

## Installation

### From JetBrains Marketplace

**Settings** → **Plugins** → **Marketplace** → search **"Ayu Islands"** → **Install**

Then activate: **Settings** → **Appearance & Behavior** → **Appearance** → **Theme** → pick your variant.

### Manual

1. Download the `.zip` from [Releases](https://github.com/barad1tos/ayu-jetbrains/releases/latest)
2. **Settings** → **Plugins** → **⚙** → **Install Plugin from Disk...**
3. Select the downloaded `.zip` and restart the IDE

## Supported languages

Ayu Islands provides hand-tuned syntax highlighting for 40+ languages and formats:

Java, Kotlin, Scala, C# / .NET (Rider / ReSharper), Swift, Rust, Go, Erlang, Lua, Python, Ruby, PHP, Dart, JavaScript / TypeScript, CoffeeScript, HTML, CSS, HAML, SLIM, JSP, Qute, Django Templates, GraphQL, JSON, XML, YAML, Properties, Puppet, Bash / Shell, Markdown, Regular Expressions, and more.

Languages without explicit overrides inherit from themed `DEFAULT_*` attributes — so every language benefits from the Ayu palette.

## Building from source

```bash
./gradlew buildPlugin        # Build the distribution ZIP
./gradlew runIde             # Launch a sandboxed IDE with the plugin
./gradlew verifyPlugin       # Verify against 12 IDE targets
```

Output: `build/distributions/ayu-jetbrains-<version>.zip`

See [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines and [CHANGELOG.md](CHANGELOG.md) for the release history.

## Community

Got ideas, questions, or a setup you're proud of?

- [**Feature Requests**](https://github.com/barad1tos/ayu-jetbrains/discussions/categories/feature-requests) — suggest and vote on what's next
- [**Show Your Setup**](https://github.com/barad1tos/ayu-jetbrains/discussions/categories/show-your-setup) — share your config and screenshots
- [**Q&A**](https://github.com/barad1tos/ayu-jetbrains/discussions/categories/q-a) — ask anything about Ayu Islands

Found a bug? [Open an issue](https://github.com/barad1tos/ayu-jetbrains/issues/new?template=bug_report.yml) with our bug report template.

## Credits

- Built on [Ayu](https://ayutheme.com) by Ike Ku ([@dempfi](https://github.com/dempfi)) — color palettes from [ayu-theme/ayu-colors](https://github.com/ayu-theme/ayu-colors) (MIT)
- [IntelliJ Platform SDK](https://plugins.jetbrains.com/docs/intellij/welcome.html) by JetBrains

## License

[BSL-1.1](LICENSE) — source-available, converts to [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0) on 2030-02-24.
