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
- Motion uses 0.97 scale over 65 ms and a spring with damping ratio 0.9 and stiffness 650. The destination track retargets on selection. Option panel resizing uses 220 ms. App reduced motion skips custom scaling, track travel, panel resizing and scanner item placement. Platform controls retain system animation settings. Native feedback uses the view's haptic policy plus the app preference for tab changes, settings switches, document long press and manual shutter input. Capture feedback indicates the press only.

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

Stage 10 is absent. Reconcile its lock and vault entry routes, secure surfaces, biometric challenges, recovery, re-lock events and sensitive file lifecycle before merging. Keep vault IDs, thumbnails, reading history, bookmarks and tool usage outside the public index and preferences. Review concurrent changes to AppShell, ToolRegistry, SettingsPages and document queries. No Pro destination or legal links should be added until configured.
