# PDF reader

Stage 3B.2 adds the tiled reader on top of the existing Android framework renderer and isolated PDF service. Open the reader from Home, Files, or Android’s Open with and Share actions. The compact header gives the filename, page position, thumbnails and overflow actions. Sharing uses the system chooser and the original document provider grant.

## Reading and navigation

| Mode | Navigation |
| --- | --- |
| Continuous | Default. Scroll through a lazy vertical list. The header reports the page nearest the viewport centre and the saved position includes the first visible page and its fractional offset. |
| Horizontal | Swipe between snapping pages. Android layout direction controls swipe direction. Keyboard arrows and page keys, Previous and Next, and page jump also work. |
| Single page | Inspect one page at a time. Navigate with Previous, Next, keyboard or the page jump. |

Tap the page count to jump to a numbered page. The thumbnail panel opens at the current page. It uses a sidebar in wide windows and a sheet on phones. Thumbnails come from the same renderer and are requested only for visible thumbnail rows. Tap a page to navigate.

Fit page and fit width work in all modes. Pinch or optionally double-tap to zoom toward the touch point. A zoomed page uses panning until reset. Fit width in a paged view can also pan a page that exceeds the viewport height. Page navigation remains available through the controls while panning. Tapping the paper toggles controls. Fullscreen hides system bars with Android’s transient swipe behavior. Back closes the panel, restores hidden controls, resets zoom or exits the reader. The reader uses the current reduce-motion setting.

Reader preferences store the selected reading mode, fit, canvas, page colours, double tap, orientation and keep-awake options. Dark and AMOLED canvas settings only change the surrounding area. Optional Night reading inverts displayed page pixels and thumbnails. Original page appearance is the default and the theme never transforms it automatically. Activity orientation uses reader-only requests on phones and defers to the system on large screens. The keep-awake flag applies while reading is active.

## Viewport and storage

- Lazy lists and the pager compose on demand. Page dimensions are fetched through the worker as needed. Unknown geometry initially uses a letter-shaped placeholder. Stable page keys and restored fractional offsets maintain the reading position, although first-time aspect-ratio correction can move nearby edges when a page has unusual dimensions.
- Visible previews have first priority, followed by detail tiles for the active page, one page in the current scroll direction and visible thumbnails. Each normalized, bounded demand has a new generation. The renderer finishes or times out an in-flight call, but an older generation cannot replace new content. No document plaintext or bitmap is stored on disk by this reader layer.
- The 512-pixel grid uses a shared rounded raster scale and clipped edge tiles. Fitted previews remain underneath newly arriving tiles. Demand is capped at four visible page previews, 16 tiles, one directional page and six thumbnails. Low-RAM devices cap tiles at nine and use lower pixel density. A memory trim disables speculative prefetch and cached rasters for the active ViewModel and limits detail demand to four tiles. These are initial policies. [Rendering and memory details](PDF_RENDERING.md).
- SQLite schema version 3 stores at most 1,000 indexed reading positions using document identifiers and timestamps. Debounced writes and close/background checkpoints persist a page, fractional scroll offset, mode and fit. History clearing and document removal delete their positions. Document rename transfers positions with the existing index identity migration. Restored positions clamp to the current page count. Transient pan and manual zoom reset on reopening.
- Document loading, read-only descriptors, bounded shared memory, capability checks and worker deadlines are inherited from the platform reader. A renderer restart starts a fresh revision. File details, document management, and original file bytes remain available through the established application flows.

## Accessibility and release gate

Toolbar buttons have labels and 48 dp targets. The page number is reachable as a jump control. Each canvas exposes one PDF page label, and tiles share that page's focus target. Thumbnails indicate selection. Keyboard Page Up, Page Down and horizontal direction keys work in the viewport. Stage 3B.3 adds accessible text tools and personal bookmarks. [Advanced reader](PDF_ADVANCED_READER.md)

The local build validates compilation and host tests only. No Android device or emulator was available. Gesture interaction, mixed geometry, tile seams, renderer recovery, TalkBack, right-to-left layout, orientation, memory, and frame pacing across refresh rates remain device qualification gates. Use the [device procedure](TESTING.md#stage-3b2-reader-qualification) and [benchmark harness](PDF_ENGINE_BENCHMARKS.md#stage-3b2-viewport-workloads).

Stage 3B.3 adds an on-demand search toolbar and PDF-space overlays that follow the tiled viewport. The page and overflow panels expose bookmarks and capability-gated text actions. Android runtime testing still needs to verify viewport tuning, text alignment, gesture handoff and accessibility. [Text interaction](PDF_TEXT_INTERACTION.md)

## Editing the current page

The reader menu opens the qualification editor at the current page while preserving the source PDF. [PDF annotations](PDF_ANNOTATIONS.md)

## Recognise a page

The qualification reader offers Recognise current page. Open an exported searchable PDF to use the existing text selection and search on supported Android devices. [Searchable PDFs](SEARCHABLE_PDF_GENERATION.md)

## Edit the current page

The reader opens the current page in the content editor when the structural qualification build is enabled. The editor renders a verified draft using the same reader engine. [Content editor](PDF_CONTENT_EDITING.md)
