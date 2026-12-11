
# Advanced PDF reader

## Use the reader

Open a file from Files or Android's picker. On an enhanced Android renderer, use the search icon to find text and use Prev or Next to jump to its highlight. The menu offers page text, plain-text export, Select all, Read aloud and Links on this page. Long-press visible text to select a word or passage. The existing continuous, horizontal, single-page, fit, orientation, night and fullscreen controls remain available.

Open Pages, then Bookmarks, or use Bookmarks from the reader menu. Add a bookmark with an optional label, sort by page or date, rename it, select bookmarks to delete, or open a saved position. A standalone bookmark is independent of favourites and recent history. Database version 4 adds bookmark storage and preserves existing reading checkpoints. One bookmark per page, up to 128 per document and 4,096 across the app. Known provider renames transfer bookmarks to the resolved identity. Shorter replacements can leave a bookmark whose page is no longer available. Deleting the document through PDFcraft removes its bookmarks. External source changes are resolved through the existing document index.

Links are shown in a page-scoped sheet. An internal link with a valid page index jumps to that page, using its vertical destination where available and keeping up to 16 previous positions for Return to previous location. External HTTP(S) links require a confirmation showing the destination. PDFcraft passes a fresh browsable intent to Android after rechecking the URL. The app does not execute PDF actions, grant file access, fetch link resources or include arbitrary intents. The external handler is responsible for its own networking. Embedded outline trees and custom page labels are unavailable on the installed platform interfaces.

## Speech and accessibility

Read aloud starts only when requested, using the system's installed offline voices. The voice list displays language and voice names. A page or selected passage is read in short segments with play, pause, stop, skip, rate and pitch controls. Continuous reading loads one page at a time and skips pages without text. The current segment is shown in the playback sheet. Pause restarts at the current segment. Audio-focus loss or moving the app to the background pauses playback. Dismissing the reader or the speech sheet stops speech and releases its resources. Devices without an installed offline voice show a message. PDFcraft adds speech service discovery, with no network permission, cloud voice path or bundled voice model. The system engine reports whether its voice can work offline. See [Android TextToSpeech.Engine](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine).

Controls are labeled, page and search status have accessibility semantics, and bookmarks and links can be activated from standard Android controls. Page Up and Page Down and left/right arrows work when the reader has focus. Ctrl+F opens search, F3 moves to the next result, and Shift+F3 goes to the previous result. The separate plain-text view exposes extracted paragraphs with adjustable text size. Text order, linguistic boundaries and quality depend on how the PDF was authored and what the renderer returns. The PDF canvas does not expose tagged semantics. TalkBack, large font, RTL handles and real speech interruptions remain device qualification items.

## Validation and remaining work

Stage 3B.3 is implemented and compilation-tested on Windows. No connected device or installed emulator was available for Android instrumentation or screenshots. The fixture-based Windows PDFium probes are recorded separately from Android performance. Reproduce the device checks in [Testing](TESTING.md#stage-3b3-advanced-reading) and record model, build fingerprint, ABI, SDK extensions and page size when collecting timings.

Stage 3B.2 limitations still needing device evidence include geometry shifts with unusual page ratios, reopening at the saved fit without manual zoom, zoomed-page navigation, tile refinement under rapid gestures, thumbnail scheduling and memory-pressure behavior. Sepia was evaluated as a potential display-only filter and left for later visual qualification. Outlines, original page labels, tagged PDF semantics and cross-page selection remain unavailable. OCR for scanned pages is planned separately.

The Windows PDFium evidence supports continued evaluation of a single-engine fallback if Android results reveal a material gap. A cross-engine text overlay needs matched crop, rotation, glyph and layout evidence first. Stage 4A preparation can evaluate QPDF separately for structural operations in a controlled lab, with an audited licence and update path, atomic output, source preservation and independent integrity checks. Stage 3B.3 does not integrate QPDF or a production fallback. See [engine evaluation](PDF_ENGINE_EVALUATION.md#stage-3b3-fallback-assessment).

## Annotation preview

The editor uses the isolated page renderer for a bounded preview and transforms draft points into original PDF coordinates. [Coordinate system](PDF_COORDINATE_SYSTEM.md)

## OCR review and speech

Review OCR text before export and use the existing offline speech panel to read a recognised passage. [OCR layout](OCR_DOCUMENT_LAYOUT.md)

## Content editing entry

Use the reader menu to open eligible page objects in a separate editing session. Reader rendering also supplies the saved draft proof. [Content editor](PDF_CONTENT_EDITING.md)
