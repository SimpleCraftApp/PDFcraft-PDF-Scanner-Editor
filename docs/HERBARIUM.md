# Herbarium for Android

The Stage 10.5 branch starts at f7b92f7, including the merged annotation, OCR and content editing stages. The attached design laboratory supplied the light palette, book headings, integrated navigation track, quick actions and ruled library. No prototype files, sample documents or fonts ship with the app.

## Materials and type

| Role | Paper | Night |
|---|---|---|
| Background | #F5F5EB | #141914 |
| Sheet | #FCFCF5 | #1C221D |
| Secondary | #E8EDDF | #283129 |
| Ink | #263326 | #EDF1E6 |
| Supporting ink | #535E50 | #BEC9BA |
| Rule | #D6DDCF | #424F44 |
| Herbarium | #355E43 | #A5D5AE |
| Selection | #E0EAD8 | #334937 |

AMOLED uses black behind #101510 sheets. System follows Android. PdfcraftTheme maps these values into Material roles. The default accent applies to new preferences. Explicit blue, custom RGB and Android 12 wallpaper choices survive. Accent adjustment targets 4.5 to 1 on the secondary surface. Use onSecondaryContainer on selection fills. DocumentTypography uses platform serif at 21, 22 and 17 sp for brand, titles and sections. Filenames and action labels retain Android sans and platform fallback.

## Components and interaction

- AppShell keeps saveable route scopes and the existing predictive back handler. Search shares the Files scope. Settings remembers the calling destination. Use a rail from 600 dp or at 520 dp in short landscape windows.
- FilesPage pages the existing index. Its illustrated document marks use deterministic ink variation. They contain no PDF data. Recent groups default list results by local day. Added is the index timestamp. Saved lists PDFs with reading bookmarks separately from favourites and collections. Choosing a PDF in Bookmarks requests the reader’s page-level manager when the document is ready.
- ToolRegistry remains authoritative. Search matches label, category or identifier. Long press pins a tool. The private tool_usage preferences contain tool IDs and counts only. Frequent starts at two launches. The grid adapts to available width and font scale. Use local 24-unit vectors with rounded 1.75-unit strokes and keep the launcher independent.
- DocumentSpacing defines 48 dp controls, 14 dp corners and 1 dp rules. Management actions open in a draggable sheet. Confirmations remain separate. OptionsPanel keeps expanded settings in the originating screen. WorkflowNote announces status changes politely.
- Motion uses 0.97 scale over 55 ms and a spring with damping ratio 0.9 and stiffness 650. The destination track retargets on selection. Option panels and chevrons share the settling spring. App reduced motion skips custom scaling, track travel, panel resizing and scanner item placement. Platform controls retain system animation settings. Native feedback uses the view's haptic policy plus the app preference for tab changes, settings switches, document long press and manual shutter input. Capture feedback indicates the press only.

## Qualification

For the standard build run `bash gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest` with JDK 17+ and SDK 36. The standard build omits optional engines.

For the consolidated local development build use the existing development Windows profile and its original debug keystore. Prepare the pinned SDK/NDK and lab prerequisites in [structural benchmarks](PDF_STRUCTURAL_BENCHMARKS.md) and the verified OCR AAR and licence directory in [OCR benchmarks](OCR_BENCHMARKS.md). Run from the repository root in PowerShell.

```powershell
.\tools\pdf-structural-evaluation\build-native.ps1 -Target arm64-v8a,x86_64
.\tools\ocr-qualification\prepare.ps1 -Aar $verifiedAar -Notices $verifiedNotices
.\gradlew.bat -PstructuralTools=true -PocrTools=true :app:signingReport :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
apksigner verify --print-certs app\build\outputs\apk\debug\app-debug.apk
```

Set the two variables to verified local inputs. Compare the signer SHA-256 with the existing development build before any update. Keep the installed app and its private data intact if the certificates differ. Follow [editing qualification](PDF_EDITING_QUALIFICATION.md) before enabling release capabilities.

## Integration

PR 21 incorporates main at b7aa552 (Stage 10). Security tools use the existing structural capability gate. Lock and vault also appear in Settings. Security launches bypass the recent and frequent preferences. Explicit pins store only tool IDs. Public document queries still use the public database. Never insert decrypted previews, titles, paths or vault IDs there.

## Stage 10.5R refinement

| Before | After | Why |
|---|---|---|
| Bottom track translation ran in layout. The indicator was based on a fixed height. | The existing spring translates one graphics layer. Its height follows the measured navigation row. | A new target interrupts the spring, while translated or enlarged labels keep their full selected background. |
| Some chrome compressed the actionable container or gave no press response. | Toolbar and reader glyphs compress inside fixed 48 dp actions. Destination and tool artwork compresses inside the existing target. | Immediate feedback with a stable touch area and native focus indication. |
| Pins added a second text line, and frequent tools could lag a repeated launch. | A small badge and spoken pin state preserve tile height. Session counts refresh the group even when recency order stays the same. | More even scanning and accurate discovery state. |
| Disclosure controls changed labels when expanded and used a fixed-duration resize. | A single, whole-row header exposes its state. Its content settles with the shared spring or updates immediately with reduced motion. | Users can find the same control in either state and reverse it during motion. |
| Settings entries used mixed row and button treatments. | Appearance and Reader preferences share the same icon, title and destination alignment. | The existing choices and routes read as one family. |
| Library entry points and loading feedback had uneven spacing. | Quick actions use a compact internal rhythm. Section headings, a spoken loading state and tabular metadata support scanning. | More room for files and steadier alignment across reflow. |

The shared disclosure applies to conversion filenames and structural compression. Existing verified-output descriptions, cancellation, camera capture handling, OCR data, editing engines and capability gates carry forward. Follow the original local structural, OCR and editing qualification before enabling those capabilities.

### Stage 10 integration checks

- **AppShell and navigation**: Preserve the public route scopes, predictive back and Settings return location while adding lock and vault routes. A re-lock should retire any sensitive visible surface before the next frame can show it again.
- **ToolRegistry**: Resolve authorisation and capability gates before emitting tools or launch events for protected files. Keep protected tool history separate.
- **Settings**: Reuse the row hierarchy for lock and vault entries. Keep appearance, reduced motion and haptics independent of authentication state.
- **Protected surfaces**: Review reader, sheet, scanner, thumbnails, previews, recents and pending results for visibility and lifecycle. The generic press, disclosure and disclosure-state components require no document data.

## Herbarium local integration

### Integration conventions for Stages 11 and 12

Use one serif screen title and sans labels. Use the existing surface and on-surface pairs, 24-unit rounded vectors, a minimum 48 dp actionable area and stable outer bounds. Keep tools behind registry gates. Use a whole-row control for a single choice, a disclosure for secondary settings and a persistent explanation before irreversible work. Announce asynchronous results using WorkflowNote.

Selection changes immediately. The track mirrors in RTL and the selected symbol lifts 2 dp with damping 0.85 and stiffness 850. The disclosure rotates 180 degrees. Read these animated values in the graphics layer and redirect the spring on reversal. Never transform a PDF viewport or shift hit testing for decorative feedback. Reduced motion snaps these transitions. Emit a single policy-controlled tick for a disclosure or committed manual mask and long-press feedback for pinning. Do not signal successful authentication before Android returns success.

The app gate uses a centred, scrollable prompt. Credential entry stays with Android. A cancelled challenge has a retry state. Vault screens retain recovery warnings and secure windows. Keep the existing Stage 10 qualification restrictions. Phone layout uses bottom destinations and wide windows use the rail. Settings returns to its caller. The security screen handles its own back action.

## Stage 10.5.1

Search replaces the Files header in a separate saveable scope. It keeps the 200 ms cancellable library query delay. Tools filters its small local registry immediately, with separate browse and result scroll positions. Use HerbSearch for a labelled single-line query with clear and IME Search actions. Use SettingsEntry for a single destination, ChoiceSheet for short lists and HerbDialog for confirmations. Never place a second modal over a pending action.

Settings routes cover Appearance, Reader preferences, Storage & data, Privacy & security and About. Licence detail returns to the filtered list, then About. History uses the existing destructive confirmation. Offline language status checks existing model digests on IO. Changes to the screenshot preference use the existing appearance store. Theme samples and accent swatches retain text labels. Legal information is under About, outside Tools.

Panel entry moves six dp over 155 ms with no outgoing screen retained. Search focus uses a 110 ms border transition. App reduced motion bypasses both. Keep keyboard focus and native ripple targets independent of motion. The settings glyph uses eight teeth and an open circular centre.
