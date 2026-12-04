# Testing strategy

Stage 1B unit tests cover internal route restoration, back behavior, debug-only routing, layout breakpoints, tool availability, genuine empty document views, appearance preference recovery, motion settings and custom accent contrast. The manifest smoke test checks that the launcher remains exported and the app requests no permissions.

Local tests, lint, debug assembly and unsigned release assembly passed on 2026-12-02. The debug suite passed all 14 tests. Debug lint reported zero errors and 11 existing warnings concerning dependencies, data extraction, preference API style and launcher resource qualifiers. Both packaged APKs contain the existing AndroidX signature-level receiver permission. No dependencies or permissions were added.

Device acceptance remains open for Stage 1B. Check tab and scroll restoration after rotation and recreation, predictive back and cancellation, Files search with the keyboard, PDF picker cancellation and viewer handoff, default and large text, screen-reader traversal, keyboard focus, RTL, light/dark/AMOLED contrast, and tablet and landscape navigation.

Maintain representative, legally usable corpora for future document engines, including large, malformed, encrypted and varied-language documents. Verify output integrity and fidelity with independent readers or validators. Test cancellation, interruptions, low storage and memory, and preservation of originals. Benchmark release builds as described in PERFORMANCE.md.

## Stage 2A document access

The local suite exercises metadata and PDF signature checks, literal search terms, stable identity, duplicate imports, recent tracking, revoked grants, inaccessible files, incremental reconciliation and cancellation. The instrumentation APK runs Android SQLite against a separate test database and verifies persistence after reopen, alias reconciliation, search and sorting, incoming Intent parsing and a private provider. The harness creates and removes only its own synthetic fixtures.

Run locally from the repository root:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest --offline
python tools/benchmark_document_index.py
```

For the instrumented checks, use a connected test device with Android 10 (API 29) or a newer Android release. Install both APKs, then look for “Stage 2A checks passed” in the output:

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.simplecraft.pdfcraft.test/com.simplecraft.pdfcraft.documents.DocumentAccessInstrumentation
```

For physical-device acceptance, create a test folder containing several PDFs, a nested folder, and an unrelated file. Open one PDF, select several PDFs, then add that folder. Verify one entry per reachable document, nested browsing, literal filename search, both sort directions and recent history after force-stopping and reopening PDFcraft. In a file manager, use Open with and Share to send a PDF into PDFcraft with the app closed and while it is running. Check cancelled pickers, expired grants, renamed or removed files and a disconnected provider. Where available, repeat with removable storage and an offline local folder. Check large text, split-screen and Back navigation from details.

No suitable device or emulator was available for this Stage 2A delivery. The instrumentation APK was built. Runtime provider behavior, API 29 and newer Android compatibility, and UI accessibility remain device acceptance checks.

The final local build passed all 21 unit tests. Debug lint reported zero errors and nine existing warnings for dependency versions and launcher resources. Debug, unsigned release and instrumentation assembly passed. The debug APK signature verified. The packaged manifest targets SDK 36 with minSdk 29, and its only requested permission is the existing AndroidX signature receiver permission.

## Stage 2B document management

The host tests cover Unicode filename folding, path and filename restrictions, conflict names, rename previews, visible-page selection, streaming copy fingerprints, exact comparison, cancellation and interrupted streams. The Android instrumentation harness extends Stage 2A checks with a real version 1 to version 2 database migration, favourite and recent preservation, Unicode and metadata search, query totals, annotations, collection deletion and hash-cache invalidation.

Use the same offline Gradle and instrumentation commands as Stage 2A. On Android 10 and a newer release, use only disposable PDFs in a test folder. Test read-only and editable grants, reauthorisation and revocation; verify selection resets when narrowing or paging results. Test favouriting, collection and tag edits, app restart, history removal and cross-provider copying. Reopen the original and copy to compare independent hashes. Induce collisions, a cancelled copy and removable storage disconnection. Test native moves only on a provider that advertises them. Verify that delete confirmation, index removal and eligible Android trash have distinct effects. Test native sharing, loading and errors with large fonts and TalkBack.

No Android device or emulator was available for Stage 2B. The instrumentation APK compiled. Provider mutations, migration at runtime, and UI and accessibility checks remain pending on device.

The final local build passed all 26 unit tests and assembled the debug, unsigned release and instrumentation APKs. Debug lint reported zero errors and nine existing dependency and launcher warnings. APK inspection confirmed the existing AndroidX signature receiver permission as the sole requested permission.

## Stage 3A PDF engine evaluation

The production baseline reproduced with 26 passing unit tests, zero lint errors and nine existing warnings, plus both APKs. The separate Android lab APKs compiled with the platform and PDFium render paths. See [benchmark reproduction](PDF_ENGINE_BENCHMARKS.md) for local commands, corpus coverage, observed results and pending device validation.

## Stage 3B.1 reader foundation

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest --offline
```

Unit tests cover SDK/extension gating, dimension and overflow limits, tile boundaries, staging budgets, render priority and coalescing, cache eviction and manifest isolation. Instrumentation creates generated PDFs and exercises file and pipe staging, descriptor ownership, cancellation, repeated isolated opens, known pixels, invalid indexes, tile alignment, bitmap lifetime and basic reader session transitions.

```powershell
adb -s $deviceSerial install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $deviceSerial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s $deviceSerial shell am instrument -w com.simplecraft.pdfcraft.test/com.simplecraft.pdfcraft.documents.DocumentAccessInstrumentation
adb -s $deviceSerial shell am instrument -w -e suite reader com.simplecraft.pdfcraft.test/com.simplecraft.pdfcraft.documents.DocumentAccessInstrumentation
```

Check for the success marker from each suite. The [benchmark script](PDF_ENGINE_BENCHMARKS.md#stage-3b1-production-path) adds fixture timing, visual captures and password qualification.

| Device exercise | Expected outcome |
| --- | --- |
| Home picker, Files, Android Open with and Share with a read grant | Show real pages and add recent history only after parser success. Confirm file details and actions remain accessible. |
| Change pages rapidly, rotate, background and return, back out and reopen | Visible page follows the current request. Saved page survives recreation where the grant survives. |
| Use no password, a wrong password, then the known synthetic password | Enhanced paths handle retry. Classic provides a limitation. Password is requested again after a background reopen. |
| Cancel pipe acquisition, revoke a grant, detach removable storage | Stream is bounded and incomplete files are removed. Show an accurate recovery path for access errors. |
| Observe and stop only the isolated worker with authorised debugger tools on a test device | Host survives and presents retry. Retry creates a fresh instance. Verify app process termination/restoration separately. |
| Evaluate API 29, API 30–34 below/at S Extensions 13, current ARM64, and 16 KB environments | Compare known rendering and rotated/mixed page geometry, cache memory, forms, annotations, large documents and malformed input. |

Final local compilation and all three APK assemblies succeeded. All 37 unit tests passed. Android lint reported zero errors and nine existing warnings. No phone or emulator was available to run the instrumentation locally. Device fidelity, SDK extension behavior, real provider revocation and worker termination remain qualification gates.

## Stage 3B.2 reader qualification

Run the existing local compile, unit test, lint and three-APK build commands from Stage 3B.1. The host suite covers focal anchoring, fit and bounds, tile geometry, selection of the current page, and prioritisation. On a test device install the debug and instrumentation APKs, then run the existing `-e suite reader` instrumentation command. It runs a real isolated session, requests visible pages, tiles and thumbnails, replaces queued demands, verifies a saved position and checks migration and history clearing.

Use the [corpus driver](PDF_ENGINE_BENCHMARKS.md#stage-3b2-viewport-workloads) on API 29, API 30–34 with and without S Extensions 13, recent ARM64, and 16 KB Android. Include a low-memory phone and a wide or resizable device where available. Check:

- Continuous scroll through mixed page dimensions and the 1,000-page file. Jump near both ends and change reading mode without changing the document.
- Pinch and double-tap at an off-centre point, pan between tile boundaries, then reset. Try one- and two-finger transitions and native edge Back. Compare rendered detail and seams against independent references.
- Open, scroll and close thumbnails during active rendering. Test narrow sheets and wide sidebars. Confirm rapid navigation shows the final destination.
- Rotate, resize, background, restart, and reopen. Verify saved positions, passwords, worker retry, removed permissions, and memory release. Clear history and confirm the position is forgotten.
- Use light, dark, AMOLED and custom accent. Toggle Night reading and share the original. Test large text, TalkBack, keyboard, right-to-left paging, orientation preferences and fullscreen recovery.

Local Kotlin compilation passed, all 43 unit tests passed and lint reported zero errors and five existing dependency and launcher-resource warnings. The signed debug, optimised unsigned release, and instrumentation APKs were generated. Debug and instrumentation signatures and static release ZIP alignment verified. No Android device or emulator was available locally. The runtime benchmark and device instrumentation remain pending.
