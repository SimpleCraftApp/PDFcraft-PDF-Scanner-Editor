
# PDF text interaction

The Android system renderer parses the read-only document in the existing isolated process. The app works with bounded text, validated page-relative coordinates and navigation destinations. The source PDF stays unchanged.

## Capability matrix

| Runtime | Raster, page count and dimensions | Text, search, page selection and links | Personal bookmarks |
| --- | --- | --- | --- |
| Android 10 (API 29) | Classic renderer | Unavailable | Available |
| Android 11–14 (API 30–34), S extension below 13 | Classic renderer | Unavailable | Available |
| Android 11–14 (API 30–34), S extension 13 or newer | Enhanced extension path | Available where the individual PDF exposes usable data | Available |
| Android 15 and newer (API 35+) | Enhanced platform path | Available where the individual PDF exposes usable data | Available |

The classic path also skips password entry. Text widgets and their actions follow the same enhanced gate. Page-level copy, select-all, speech, reflow and UTF-8 export build on the framework's page text and selections. Neither enhanced path exposes a suitable public embedded outline tree, custom page labels, or a tagged-PDF accessibility tree. The reader uses numbered pages. Extraction order and layout come from the renderer and PDF. Image-only pages may have no extractable text. See [PdfRenderer.Page](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer.Page), [PdfRendererPreV.Page](https://developer.android.com/reference/android/graphics/pdf/PdfRendererPreV.Page), and [SelectionBoundary](https://developer.android.com/reference/android/graphics/pdf/models/selection/SelectionBoundary).

## Search, selection and coordinates

Search starts with the current page and wraps through the document. It publishes results incrementally, supports case, substring and whole-word options, and cancels replaced queries. Page calls are serial. Search yields between pages and waits behind visible raster work. Each query has a generation and each response belongs to a particular document revision. Closing, replacing or losing access to a document invalidates pending results. Query text and search results stay in memory and no index is built on open.

Search uses NFC and locale-neutral case matching with original UTF-16 offsets at complete grapheme boundaries. Whole-word tests use the Android runtime's Unicode word boundaries. A mapped candidate needs exact selection text plus valid geometry. An ordinary case-insensitive substring can also use the framework match at the same native offset. When the framework returns unusable offsets or boxes, the reader marks results partial. Limits are 160 query code units, 24 confirmed results per page and the first 320 navigable hits across the document. The count can exceed 320. A stopped or partial search reports the confirmed count, and a narrower query or a restart from the current page can surface other matches.

Long-press uses the framework's point selection on the page below the gesture. Handles drag native boundaries where the framework returns points. Multiline and RTL behavior depends on that geometry. Select all works on a short complete page. The toolbar offers copy, share and read aloud for a complete selection. Separate cross-page selection is unavailable. Oversized or partially mapped selections stay visible as partial and cannot be copied as complete passages.

Text, match and link rectangles are accepted in the framework's displayed page points. The reader scales that same display rectangle to the raster at its current position and zoom. It uses the inverse for touch and a display-only overlay for highlights. Mixed page sizes use their own geometry. A rotated or cropped page relies on the framework to report geometry consistent with its raster. Device alignment and handle behavior across all modes still require validation. See [PageMatchBounds](https://developer.android.com/reference/android/graphics/pdf/models/PageMatchBounds).

## Text output and resource limits

The worker validates source, offsets and response size. It carries up to 8,000 UTF-16 code units per chunk or selection, 160,000 extracted code units per page, at most 64 rectangles per result and 32 links per page. Invalid surrogate sequences are replaced and the page is marked partial. The app validates response sizes, continuations, Unicode, finite page-bound rectangles and destinations before use. Text caches are limited to approximately 640 KB in the worker and 480 KB in the app. They are revision-scoped and cleared on memory pressure or closure. Each native text call has an eight-second worker deadline. A single framework call is synchronous and its own allocations can exceed the retained cache size. Cancellation takes effect between calls and stale calls cannot update the active reader.

Copy preserves the returned Unicode and uses Android's sensitive clipboard flag. Sharing opens Android's chooser and is limited to 32,000 UTF-16 code units. Plain-text view has independent font sizing and keeps the PDF rendering available. A page or document export writes UTF-8 in page order, with form-feed separators. It stages one page at a time up to 32 MiB in private cache and opens Android's Create Document picker only after staging a complete result. Visual layout is not encoded in this output. If a write fails or is cancelled, the app attempts to remove the incomplete output. A provider that denies deletion or an interruption during the picker can require manual cleanup. Stale private staging files are swept when an export starts.

[Advanced reader guide](PDF_ADVANCED_READER.md) · [Windows fixture results and Android measurement procedure](PDF_ENGINE_BENCHMARKS.md#stage-3b3-text-and-navigation)
