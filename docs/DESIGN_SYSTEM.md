# Design system

The appearance screen is available from the launch screen. Theme choices are system, light, dark and AMOLED; AMOLED uses black for the main background and surface. Accent choices include preset colors, a custom RGB hexadecimal value, and wallpaper colors. Wallpaper colors use Android 12's dynamic Material color schemes on Android 12 and later; older versions use the blue preset. Custom colors are adjusted for readability. Appearance settings are stored in private local preferences and restored on launch; unknown or invalid stored values fall back to defaults.

Shared settings components live in `ui/components`, including accessible selectable rows and a switch row. The app uses Material buttons, and spacing and text styles are defined in `ui/theme/DesignTokens.kt`. Document-specific components remain to be designed as the product grows. Document features are not implemented.

The reduced-motion preference is exposed as `LocalReducedMotion` for future app-owned animations. There are currently no app-owned decorative animations to suppress. Material controls may still animate according to system settings, and the preference does not override those animations. New app-owned motion must respect this preference and the system animation scale.

## Debug catalogue

Install and launch the **debug** APK, then tap **Component catalogue** on the opening screen. The link is absent from release builds. Use Android's back gesture or the Back button to return. The catalogue shows buttons and states, a settings switch and text colors.

## Validation

On 2026-12-02, `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` succeeded locally (51 tasks: 13 executed, 38 up-to-date) after fixing a test compilation error. Lint reports warnings; see the generated report. Device checks remain outstanding: persistence after a full app restart, wallpaper colors on Android 12+, fallback on Android 10/11, AMOLED, contrast, large fonts, screen readers, rotation and tablet layouts.

No new dependencies were added. Do not claim device or accessibility verification until it has been performed.
