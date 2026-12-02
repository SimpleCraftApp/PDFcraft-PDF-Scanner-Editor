# Document access and discovery

Stage 2A lets a user choose a PDF, select up to 32 PDFs, or add an Android document-provider folder. Home shows files the user has opened. Files shows the local index, with folder browsing, filename search, sorting and list/grid views. Opening an item shows its file information and access status. PDF page viewing and editing are planned for later stages.

## Storage support

| Location | Stage 2A access |
| --- | --- |
| Internal shared storage | Select documents or an eligible folder with the Android system picker. |
| SD card or USB storage | Select documents or an eligible folder if Android exposes the device through a document provider. |
| Cloud storage | Select documents or a folder if the cloud app exposes it through the picker. The provider may require connectivity. |
| PDFcraft private storage | Refresh indexes PDF files in the app-owned documents directory. PDFcraft does not create copies when indexing external files. |
| Downloads and MediaStore | User-selected files are supported through the picker. The app has no permission to enumerate other apps’ PDFs through MediaStore. |

Android scoped storage limits discovery to these locations. Android 11 and later restrict which roots can be granted, including some storage roots and the Downloads root. The user can select individual PDFs where folder selection is restricted. The app requests no broad storage permission and does not walk private or unrelated filesystem locations.

## Grants and discovery

PDFcraft requests read access. It attempts to persist picker grants and does not store temporary access as if it were permanent. Folder discovery requires a persistable read grant. A missing grant is surfaced as access required. A temporarily shared file may appear in history after the system grant expires. Selecting it again can restore access. The app does not request a persistent grant for a file received from another app.

Discovery walks the granted tree off the main thread with one traversal at a time. It reads cursor metadata in batches of 128, without opening PDF streams. A PDF MIME type or PDF filename extension qualifies a file as a discovery candidate. Selected and reopened documents get a bounded 1 KiB PDF signature check. A matching header is an intake check, not validation of the whole PDF.

The walk uses bounded directory IDs, traversal depth, entry counts and visited directories to tolerate unexpected provider trees. Saved results appear before refresh. Manual refresh rechecks direct records and selected roots. Providers that notify changes on the watched tree or root children can trigger a debounced foreground refresh. Provider behaviour varies, and some changes require manual refresh. Cancellation, incomplete results and failed subfolders retain the previously indexed metadata. A complete scan reconciles removed entries. A provider may assign a new URI when a file moves or is renamed, in which case the app can only match the old record if the provider keeps a stable document ID.

## Local index

The repository is the single source of truth. It uses framework SQLite in app-private storage excluded from backup. The database contains metadata, private URI references, history and source relationships. It contains no PDF contents. A document key uses provider authority and document ID when available, and otherwise uses the validated URI. Multiple ways to reach the same document can coexist. One expired route does not remove another route that still works.

Catalogued documents remain in the index until a completed scan confirms their removal. Opened records can remain in history as unavailable. Changes are written in transactions and published through Kotlin Flow. Queries return bounded pages of at most 100 rows and use bound, escaped search terms and stable ordering. Recent lists order by opened time. SQLite indexes names, sizes, modification times, recent activity and location relationships. Any schema change requires an explicit migration and a preservation check. Destructive fallback is disabled.

## External PDFs

The launcher activity accepts PDF `ACTION_VIEW` with a content URI and PDF `ACTION_SEND` for a single attachment. Android's grant is checked before I/O. Incoming links with file schemes, malformed URIs or no read access are rejected. PDFcraft never forwards the Intent, writes to the original or exposes paths in the interface. Details show safe display text, known size/date/type, the provider label and access status. Missing metadata is labelled unavailable. Cold and warm intents use the same validation path, and activity restoration handles the saved details route separately.

## Limits and document management

The host benchmark is reported in [Performance](PERFORMANCE.md), and device verification is outlined in [Testing](TESTING.md). [Stage 2B document management](DOCUMENT_MANAGEMENT.md) adds favourites, collections, tags, batch file actions and optional edit grants. The picker and discovery remain read-only by default. Page counts, rendering, embedded metadata, security details and thumbnails require an appropriate engine. PDFcraft does not upload its index, request network access or scan in the background.
