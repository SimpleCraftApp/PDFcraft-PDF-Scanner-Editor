# Design system

See [Herbarium](HERBARIUM.md) for the active semantic palette, platform typography and interaction rules.

The appearance screen is available under Settings. Theme choices are system, light, dark and AMOLED, with black behind near-black AMOLED sheets. Accent choices include presets, custom RGB hex and wallpaper colors. Wallpaper colors use Android dynamic Material colors on Android 12 and later. Older versions fall back to blue. Preset and custom accents are adjusted to provide 4.5:1 contrast against the main surface. Private local preferences restore these choices on launch and fall back to defaults for invalid values.

The shell uses a compact toolbar, section dividers, a restrained accent for active navigation and Open PDF, and local stroke vectors. Shared rows, document states, tool items, search, sort and contextual menus use the theme and typography in `ui/theme/DesignTokens.kt`. Navigation uses selected tab semantics. Section headings, labelled controls, wrapping filters, start-relative layout and mirrored directional icons support accessibility. Use Material sheets and dialogs when a live feature needs them.

The predictive back content fade respects `LocalReducedMotion` and the system animation setting. Tabs change immediately and the tonal track springs to the active tab. Material control feedback follows the system motion setting.

## Debug catalogue

Open **Settings**, then **Component catalogue** in the debug APK. Use Android back or the toolbar Back button to return. The debug catalogue includes buttons and states, a settings switch and text colors.

## Temporary launcher icon

The temporary icon uses the supplied Direction 03 Mono light palette and original document and fold paths. Adaptive foreground and monochrome layers are scaled to fit the launcher safe zone; the legacy vector retains the original rounded-square shape. The splash uses the same foreground and cream background. Launcher masks and Android themed icons are controlled by the device. These resources can be replaced independently of the appearance system.

## Validation

On 2026-12-02, `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` succeeded locally after the icon change. The user reports that the previous APK installed and launched on a physical device; the updated icon and splash have not yet been verified on a device. Checks remain outstanding for launcher masks and themed icons, persistence after a full app restart, wallpaper colors on Android 12+, fallback on Android 10/11, AMOLED, contrast, large fonts, screen readers, rotation and tablet layouts.

Lint reports dependency update suggestions, a backup/data-extraction warning, a preference API style suggestion, and warnings caused by retaining a legacy launcher fallback alongside versioned adaptive and monochrome resources. Dependency upgrades and a device-transfer backup policy need separate evaluation; `allowBackup` remains false and must not be assumed to control all Android 12+ device transfers. See the generated lint report for details.

No new dependencies were added. Do not claim device or accessibility verification until it has been performed.
