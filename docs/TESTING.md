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
| Files picker, Files, Android Open with and Share with a read grant | Show real pages and add recent history only after parser success. Confirm file details and actions remain accessible. |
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

## Stage 3B.3 advanced reading

The Windows build passed Kotlin and AIDL compilation, all 53 unit tests, debug lint with zero errors and five existing warnings, and all three APK assemblies. The host suite covers Unicode search spans, query modes, cancellation, bounded hit retention, rotated placement, URI validation and offline voice filtering. The reader instrumentation includes real framework extraction, match geometry, selection and classic gating through the isolated worker, plus bookmark migration, rename transfer and history independence. The APK compiled. ADB found no authorised device and the emulator executable was unavailable, so Android instrumentation, visuals and timing remain pending.

Install the signed debug and instrumentation APKs and run both instrumentation suites with the commands in [Stage 3B.1 reader foundation](#stage-3b1-reader-foundation). On each device record model, ABI, Android build, S extension and page size. Include API 29, APIs 30–34 on both sides of S extension 13, API 35+, current ARM64, low memory and a 16 KB environment. Run the [text and raster benchmark](PDF_ENGINE_BENCHMARKS.md#stage-3b3-text-and-navigation) on the same synthetic corpus.

| Exercise | Expected outcome |
| --- | --- |
| Search while scrolling and zooming, replace and stop a query, and close or reopen the PDF | First results arrive before completion. Only current revision results survive. Partial results are labeled. Raster interaction remains responsive. |
| Long-press, drag both handles, copy, share and use Select all on known text | Text and visible selection agree. Compare UTF-8 exports with fixture text. Check rotated, cropped, multilingual, mixed-size and scanned pages. |
| Navigate between search matches, bookmarks and internal links in each reading mode | Active highlight stays in view. Return to previous location restores the previous position. Restart after adding a bookmark and clear recents to test persistence. |
| Cancel a multi-page export, revoke access and stop the isolated worker with the test debugger | Original PDF stays intact. Staged files are cleaned up, stale results disappear and a fresh worker can reopen the PDF. |
| Use the link sheet with HTTPS, file, content and intent scheme examples | Only the displayed, confirmed eligible web URL opens. The launched intent has no file grants or document actions. |
| Use TalkBack, large font, keyboard and RTL on canvas and plain-text view | Controls can be found and activated. Search and page position are announced. Visual alignment and text order match the underlying renderer when available. |
| Switch airplane mode on and test installed, missing and uninstalled voices. Interrupt audio, background and close | Installed offline speech succeeds. Unavailable voices report a state. Focus loss or background pauses and close stops playback. |

Capture actual APK screenshots in each theme and on mixed-page, search, selection and bookmark screens. Use System Trace or frame stats for responsiveness during search. Sample app and worker memory at open, during search, after cache trim and after close. Record selection, navigation, cancellation and TTS latency separately from isolated benchmark calls.

## Stage 4A.1 structural lab

The production Kotlin, AIDL and host test build passed all 53 unit tests and reported zero lint errors and five existing warnings. The standalone lab compiled Kotlin, AIDL and native code and passed eight unit tests. The Windows source harness passed the synthetic corpus and independent checks. Both Android instrumentation packages compiled. Local ADB showed no device and the emulator executable was unavailable. Live compatibility, provider behavior, cancellation, process isolation and 16 KiB loading remain device gates.

Build using the pinned recipe, then use the matching signed lab pair on a test device. Commands are run from the repository. [Build and host tests](PDF_STRUCTURAL_BENCHMARKS.md#reproduce)

```powershell
adb devices -l
adb -s $deviceSerial shell getprop ro.build.fingerprint
adb -s $deviceSerial shell getprop ro.product.cpu.abi
adb -s $deviceSerial shell getconf PAGE_SIZE
$labApks = '.\tools\pdf-structural-evaluation\work\artifacts'
adb -s $deviceSerial install -r "$labApks\structural-lab-debug.apk"
adb -s $deviceSerial install -r "$labApks\structural-lab-androidTest.apk"
adb -s $deviceSerial shell am instrument -w com.simplecraft.pdfcraft.structural.test/com.simplecraft.pdfcraft.structural.StructuralInstrumentation
```

Look for `structural=PASS`. The runner creates a synthetic private PDF, checks split ordering via the real Binder and JNI paths, samples output with PdfRenderer, exercises a pipe, denies a simulated revoked source and cancels before publication. It verifies source hashes and removes its intermediate files. Production reader suites can also run on the same device. [Production test commands](#stage-3b1-reader-foundation)

Run on API 29, recent ARM64, a low-memory device, an x86_64 emulator and Android reporting 16384-byte pages. Verify worker process isolation with ADB while running the fixture tests. On a lab device, stop only the isolated structural worker during processing and verify typed failure, a fresh bind, cleanup and a live reader in the separate app. Add cancellation during native writing and immediately before publish. Use a test document provider with pipe input, revoked access, write refusal, sync failure and read-back changes. Repeat against removable storage and a remote provider's authorized sandbox when practical. Verify that partial publication never returns success. Measure actual worker startup, cancellation, end-to-end time, app and worker PSS and temporary storage, including while the production renderer is also active. Use matching local debug symbols for native crash triage and avoid logging document content or passwords.

## Stage 4A.2 app qualification

Build the pinned native libraries and the lab first with the commands in [PDF structural benchmarks](PDF_STRUCTURAL_BENCHMARKS.md#reproduce). Build the app with `gradlew.bat --offline -PstructuralTools=true :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest :app:bundleRelease`. A separate unsigned ARM64 release can be built with both `-PstructuralTools=true` and `-PstructuralAbi=arm64-v8a`. Default builds use neither property.

Install the matching gated debug and instrumentation APK pair on an authorized test device. Run the existing `DocumentAccessInstrumentation` runner with `-e suite structural`, `-e suite reader` and the default document suite. Record SDK, `getconf PAGE_SIZE`, fingerprint and ABI. The structural test generates benign synthetic PDFs and exercises all six operations, an invalid delete, source hashes and independent page geometry. The standalone lab also covers pipe staging and cancellation before publication. Both app configurations passed 58 unit tests and lint with zero errors and three launcher-resource warnings. The three app instrumentation suites and standalone lab passed on Android 10 (API 29, 4 KiB) and Android 15 (API 35, 16 KiB) x86_64. [Android validation evidence](../tools/pdf-structural-evaluation/evidence/stage-4a2-android.json)

For the optimized-build check, sign a separate copy with the existing debug identity and run Rotate pages on the synthetic vector fixture. Confirm the PDFcraft result, export to a dedicated test folder and compare the exported bytes and dimensions. Force-stop after commit and verify the result returns on next launch. The captured run precedes the final legacy SQLite rename metadata correction. Actual screenshots are available for [rotation](../tools/pdf-structural-evaluation/evidence/stage-4a2-rotate.png) and [verified SAF export](../tools/pdf-structural-evaluation/evidence/stage-4a2-export.png).

Before ordinary-user activation, still exercise physical ARM64 and ARMv7, TalkBack and varied layouts, SD and USB providers, remote and non-seekable providers, write and read-back failures, cancellation while writing, worker interruption, low memory and encrypted output policy. The demonstrated optimized Android workflow is rotation and local SAF export. Broader UI workflows require further device coverage.

## Stage 4B organiser tests

Use the existing JDK, Android SDK and Gradle cache. Run the app unit tests, lint, APK builds and instrumentation with `-PstructuralTools=true`. Run the app unit tests, lint and ordinary APK builds again without the property to verify the default configuration. The signed optimized APK is a separate device copy using the existing local debug identity. A release-distribution identity requires approval.

On an authorised x86_64, ARM64 or ARMv7 device, install the matching qualification debug APK and instrumentation APK. Record the SDK, ABI and `getconf PAGE_SIZE`. Run the existing `DocumentAccessInstrumentation` test runner with `-e suite organiser`, `-e suite structural`, `-e suite reader` and `-e suite documents`. Run the standalone lab with its separately matched APKs. The organiser test composes two PDFs with a rotated crop, fitted resize, deletion, insertion, a blank page and a real PNG. It checks page dimensions, raster samples, source hashes, stale-source refusal, cancellation with no publication and success on retry. Both Android 10 and Android 15 with 16 KiB pages passed all five suites. The default and qualification app each passed 62 unit tests and lint with zero errors and three existing launcher-resource warnings. Eight lab unit tests passed.

A signed optimized Android 15 session opened a prior synthetic PDF result, dragged a page, inserted a blank page and saved from the unsaved-changes prompt. The result screen showed a verified new PDF. Independent Windows checks confirmed crop and both resize modes. Physical ARM, TalkBack, long-document performance, image codec and provider fault coverage remain open. [Android evidence](../tools/pdf-structural-evaluation/evidence/stage-4b-android.json) · [Windows evidence](../tools/pdf-structural-evaluation/evidence/stage-4b-windows.json)

## Stage 5 scanner qualification

Run the app unit tests and lint in default and qualification configurations. Install the matching qualification debug and instrumentation APKs. Run `DocumentAccessInstrumentation` with `-e suite scanner`, then the organiser, structural, reader and documents suites. Run the standalone lab. The scanner test covers scoped sharing, EXIF rotation, size admission, physical paper geometry, crop, enhancement, original preservation, journal recovery, ID pairing, verified publication, provider refusal and cancellation. The fixture runner records labelled detection and JPEG passthrough evidence.

Both Android 10 x86_64 with 4 KiB pages and Android 15 x86_64 with live 16 KiB pages passed. One Android 15 reader run timed out and passed on an isolated retry. The app passed 65 unit tests in each configuration and lint reported zero errors and three existing launcher-resource warnings. All eight lab unit tests passed. The signed optimized universal package reopened a verified simulated camera scan. Both signed optimized packages passed APK alignment and signer comparison with Stage 4B.

Physical camera testing should cover both lenses, focus, torch and flash, orientation, automatic capture, diverse documents, warnings, and sustained thermal and low-memory behaviour. Repeat provider fault and accessibility tests before release. [Scanner measurements](SCANNER_BENCHMARKS.md)

## Stage 6A compression

Run the existing default and `-PstructuralTools=true` app test, lint and build commands. The `compression` instrumentation suite verifies the isolated worker, source readback, lossless rendering, a reachable target, an impossible target, cancellation, and a subsequent successful job. The Windows harness independently verifies document preservation and quality. [Compression benchmarks](COMPRESSION_BENCHMARKS.md)

## Stage 6B conversion

Use the `conversion` instrumentation suite on Android 29 and live 16 KiB Android 35. The independent Windows harness verifies original embedded image bytes. [Conversion benchmarks](CONVERSION_BENCHMARKS.md)

## Stage 6C

Run the `office` Android instrumentation suite and use the Windows Office verifier for independent output inspection. Fixtures are included only in the instrumentation APK. [Office benchmarks](OFFICE_CONVERSION_BENCHMARKS.md)

## Stage 7 checks

Use the editing instrumentation suite for annotation and form persistence and erroneous signature fields. Independent fixtures and validation commands live under tools/pdf-structural-evaluation. [Benchmarks](ANNOTATION_FORM_SIGNATURE_BENCHMARKS.md)

## Offline OCR tests

Run the ocr instrumentation suite against the consolidated build. Use the independent verifier to read the Unicode layer and compare visible page pixels. [OCR benchmarks](OCR_BENCHMARKS.md)

## Stage 9 editing qualification

Run the content instrumentation alongside the regression suites and verify saved copies with the host fixture lab. [Qualification procedure](PDF_EDITING_QUALIFICATION.md)

## Herbarium review

Follow [build and signing instructions](HERBARIUM.md). Check Files first launch, scroll each tab independently, rotate, recreate, cancel predictive back and return from Settings. Verify that Search and multi-select clear safely, including after folder changes. Test adding and removing a bookmark without favouriting the PDF. Check that pinning and launching tools survives restart and unavailable capabilities stay absent. Repeat with reduced motion, haptics off, wallpaper and custom colours, 200% text, TalkBack, RTL and landscape rail. Inspect camera, reader, verified output, cancellation and unsaved edits on a qualification device.

The Stage 10.5 Cloud run compiled standard debug Kotlin, passed all 91 JVM tests and packaged the standard debug APK. The synthetic host index benchmark ran through 10,000 rows. The minimum foreground/background ratio among default ink, supporting ink and accent on the three base backgrounds was 6.21 to 1. ADB reported no attached devices. The pinned QPDF arm64-v8a library and OCR inputs were unavailable, so device, screenshot and consolidated qualification results are pending.

## Stage 10 qualification

Run DocumentAccessInstrumentation with suite security on the combined debug profile. See the evidence and independent verification procedures below.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)

## Herbarium local integration

Local Windows integration supersedes the cloud-only build limitations above. Default and structural plus OCR builds passed 91 tests each and lint with seven warnings. The API 35 x86_64 16 KiB emulator passed security, documents, reader, content, editing, OCR, organiser, structural, compression, conversion, office, scanner and scanner-corpus instrumentation. Vault encryption checks still use an injected test key.

Standard debug captures cover Files, Recent, Saved, Tools, Settings, reader, light, dark, AMOLED and a 2000 by 1450 rail. Verified AMOLED persistence across restart and restored system mode. The optimised combined build exposed eight security results, password and redaction picker routes, and denied vault and app lock access without screen lock. No secure screenshots were taken. No physical credential, camera, TalkBack or Poco F6 performance claim. See tools/pdf-structural-evaluation/evidence/stage-10-5-android.json.

## Stage 10.5.1 on API 35

Use the combined structural and OCR profile for screenshot checks. The old signed APK returned black even on Files. The new signed universal build captured public library, search, Tools, Settings, reader and sheet surfaces. Password, lock, vault and opt-in capture returned black. Leaving the vault restored visible Privacy content. A synthetic emulator without credentials cannot qualify an enrolled unlock or authenticated preview.

Inspected dark and AMOLED, tool search, document results, toolbar return from licence text, reader choices, sorting, filtering, selection, rename and copy cancellation. The history confirmation was cancelled to preserve data. Checked the final model size label after correcting encoding. Local Gradle runs passed both profiles with 93 JVM tests each and seven lint warnings. All 13 instrumentation suites passed before the last string-only correction. See tools/pdf-structural-evaluation/evidence/stage-10-5-1-android.json. User visual review remains open.
