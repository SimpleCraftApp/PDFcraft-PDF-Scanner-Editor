
# Structural PDF engine

The standalone Android lab uses a managed operation contract and a dedicated non-exported isolated process. Its package has no launcher workflow, database access or network permission. QPDF is loaded only inside the lab service. PDFcraft's reader continues using its own platform worker. The lab and reader compile the same descriptor staging code, while the app's provider authorization and index remain in the existing adapter.

## Typed operations

| Operation | Lab policy |
| --- | --- |
| Inspect | Checks structure, encryption and signature indicators without writing. |
| Merge, split and extract | Explicit page mappings, including non-consecutive and mixed-source pages. A split can create up to 32 private outputs. |
| Delete, reorder and duplicate | Ordered page mappings. Delete rejects an empty document and reorder requires a full permutation. Only explicit duplicate and merge mappings can repeat pages. |
| Rotate | Relative 90°, 180° or 270° changes. Selects only valid distinct pages and retains the original document catalog in the output. |
| Encrypted input | Password-protected open and isolated rotate are eligible. Native validation compares encryption revision, permissions and stream, string and attachment methods. The Android lab blocks publication when it cannot independently validate encrypted output. |
| Signed or complex input | Signature indicators block transformation. Page remapping refuses complex catalogs and selected annotated, structured or attachment-bearing pages. Standard document Info metadata can be omitted with an explicit result flag when assembling from page mappings. |

Signatures are conservatively detected from the catalog permissions dictionary, AcroForm flags and a bounded traversal of fields, widgets and signature dictionaries. The lab cannot establish trust, verify byte ranges or guarantee that unusual, damaged or historical signature structures can always be found. The fixtures contain a mock signature indicator with no real certificate. Keep the original and make any future signature-invalidation policy an explicit product decision.

## JNI and worker lifecycle

The host passes read-only input descriptors, a new read-write output descriptor, bounded page pairs and a short password byte array. JNI verifies descriptor flags, type, size, aggregate limits and output identity, duplicates the descriptors, and uses RAII for its owned handles. It never receives a path. Native QPDF gets seekable FILE streams and produces bounded results. Native errors map to stable enum values and carry neither source names nor exception text. Logical passwords are bounded at 256 bytes, never persisted or logged, and controlled Kotlin and JNI buffers are wiped. Managed, Binder and QPDF internal copies may outlive those buffers briefly.

A single job owns a uniquely named isolated service instance and keeps at most one native request in flight. A cancelled native call triggers the service's one-way cancellation method, which terminates only that isolated process. An independent watchdog applies a 30–286 second per-call deadline scaled to input size. Host disconnection maps to a recoverable worker failure. Gradual processing and writing progress remain indeterminate. Long calls lack a reliable internal stall signal. API 29 supplies the isolation API used by the lab. [Android isolated service contract](https://developer.android.com/reference/android/content/Context#bindIsolatedService(android.content.Intent,int,java.lang.String,java.util.concurrent.Executor,android.content.ServiceConnection))

The Android lab admits up to 16 source descriptors, 512 MiB total input, 10,000 pages across inputs, 32 outputs and 512 MiB total staged output. The Windows benchmark separately permitted 100 synthetic inputs and reports that run as host-only. The native writer checks its output byte budget and free-space reserve. QPDF can allocate decompression buffers, object caches and parsing structures internally. Its public APIs do not provide a universal heap or CPU quota. In-memory and concurrent reader-worker budgets, OS kill behavior and low-resource operation require device qualification. Job work is owned by its caller. There is no background service, durable queue or continuation after the app closes.

## Validation and security policy

Strict parsing disables repair. Warnings abort validation. Reopening checks catalog, page count, page references, finite page and crop boxes, rotation, expected page mapping geometry and relevant encryption properties. The writer preserves stream encoding and does not perform image recompression. Android additionally compares sampled page dimensions with an independent platform renderer in the isolated lab. Windows uses pypdf and Poppler to check content and representative visual output. The Android geometry comparison alone cannot establish content fidelity. Important annotations, forms, links, outlines, labels, attachments, metadata and tagged structure were checked on a controlled rotate fixture. Crop, rotation, text, vector and scan fixtures require continued validation for other operation types.

QPDF and the lab treat embedded actions as PDF data. No document action, attachment, JavaScript or external resource is followed. Future policy needs richer checks for colour profiles, tagged-PDF fidelity and existing form/link associations across page remapping. Structural operations never write through the source descriptor. [Output transaction](PDF_OUTPUT_TRANSACTIONS.md) · [Windows evidence](PDF_STRUCTURAL_BENCHMARKS.md)

## Stage 4A.2 app integration

The app and lab compile the same managed worker contract and JNI source. An explicit Gradle property controls whether the app bundles the libraries and notices and enables the separate isolated service. All six tool workflows use the same transaction API. The reader remains a separate platform worker. The app reports structural feature flags before processing and retains the stricter Android encryption policy. [Tool scope](PDF_MANIPULATION.md) · [Preservation policy](PDF_PRESERVATION_POLICY.md)

## Stage 4B assembly

Assembly uses QPDF 12.4.3 in the existing isolated process. The new fixed-width plan carries a source page, relative rotation, visual crop margins, and optional resize parameters, or blank-paper geometry. Reopening validates page order geometry, crop boxes and rotations. Android samples dimensions independently and the host checks representative raster bounds and text. The engine preserves vector streams and applies a form placement for both resizing modes. [Assembly architecture](PDF_DOCUMENT_ASSEMBLY.md)

## Stage 6A compression

The same isolated worker accepts typed compression preflight and transformation requests. Compression rewrites the existing QPDF object graph and checks the copy on reopen. For supported image streams it uses the already bundled JPEG and Flate codecs. See [embedded image optimisation](PDF_IMAGE_OPTIMISATION.md).

## Stage 6B embedded images

The isolated QPDF worker can extract original bytes from qualified standalone JPEG streams. It follows painted forms with bounded traversal, respects page selections and prevents encrypted export. [Conversion architecture](CONVERSION_ARCHITECTURE.md)

## In-place object graph editing of a copy

Stage 7 mode writes new appearance streams and supported widget values in the existing QPDF graph. It validates page shape and content before the Android transaction can publish. [Annotation architecture](PDF_ANNOTATION_ARCHITECTURE.md)

## Content edit operation

The isolated QPDF worker accepts typed page-operator and OCR-mapping updates. It reopens the output and verifies edited and untouched content before publication. [Stream editing](PDF_CONTENT_STREAM_EDITING.md)
