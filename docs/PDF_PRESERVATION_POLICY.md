# PDF preservation policy

Sources are read-only. Each operation creates a separate output. The native worker uses strict QPDF parsing, discards warning-producing output, and preserves encoded streams. It checks the resulting page tree, count, media and crop boxes, rotation, and encryption properties. Android independently samples page dimensions. The Windows corpus supplements those checks with content, text, form, annotation and representative raster comparisons.

| Operation | What changes and what is preserved |
| --- | --- |
| Merge | Page order follows the chosen source order. Existing page dimensions and rotations follow each selected page. Native remapping rejects unqualified catalogs and annotated or structured pages. |
| Split | The requested page groups produce separate verified PDFs. Range order is explicit. Overlaps and empty groups are rejected. |
| Extract | Output keeps the selected pages in source order. The native structural restrictions apply. |
| Rotate | Only selected relative rotations change. The original catalog stays in the output, subject to structural verification. Stage 4A.1 and 4A.2 Windows fixtures verify forms, widgets, attachments, annotations and links on a controlled case. |
| Delete | The new document retains the remaining page order. Removing every page is rejected. The remapping restrictions apply. |
| Duplicate | Each selected page is followed by the requested number of copies. Interactive page references require a qualified remapping policy before duplication. |

Preflight identifies signature fields, encryption, catalog features and page annotations. Remapping conservatively blocks documents with known annotations or unsupported catalog features. For eligible remapping, document-level Info metadata can be omitted, and the UI announces that before processing. Preservation of arbitrary forms, links, outlined and tagged document structure, page labels, ICC profiles and attachments cannot be inferred from raster or geometry checks alone.

The tools reject signatures when indicators are found. Detection is not certificate or signature verification. Password entry is used for preflight inspection. Failed retries clear the temporary password buffer. Protected inputs cannot be published in the Android qualification build. Controlled Windows rotation of an encrypted fixture preserved encryption. Android independent encrypted-output verification and commercial crypto distribution remain activation gates.

[Structural engine policy](PDF_STRUCTURAL_ENGINE.md) · [Independent evidence](PDF_STRUCTURAL_BENCHMARKS.md)

## Stage 4B operation-specific checks

The organiser conservatively blocks source annotations and complex catalogs, including interactive forms, links and navigation structures, tagged content, attachments, document-level output intents and signatures. Encrypted output remains disabled. Crop and resize also reject unqualified auxiliary boxes, viewports and alternate user units. Crop changes the visible rectangle and can retain hidden content. Resize keeps content as a vector form and centres it at its original scale or with a proportional fit. A canvas too small for unchanged content is refused. Independent evidence covers synthetic source order, rotated crop, image and blank geometry, fitted vector marks and extractable text. It does not establish general semantic preservation across complex structures. [Known issues](KNOWN_ISSUES.md)

## Stage 6A compression

The whole-document compression policy preserves decoded page content and verifies page geometry. Detected encryption and signatures block compression. See the [compression preservation policy](COMPRESSION_PRESERVATION_POLICY.md).

## Annotation and form exports

Stage 7 retains the original file and checks geometry and content streams for every page. Signature and encryption restrictions still apply. Existing manipulation routes retain their previous annotation and form restrictions. [Verified editing](PDF_ANNOTATION_ARCHITECTURE.md)

## OCR overlay eligibility

Add an OCR layer only on qualified image-only pages. Keep existing page streams and block signed, encrypted and complex inputs before publication. [Searchable PDF generation](SEARCHABLE_PDF_GENERATION.md)

## Content edits

Stage 9 uses copy-on-write resources and verifies intended operator changes in a new output. Signed, encrypted and other unqualified documents are declined. [Content preservation policy](PDF_EDITING_PRESERVATION_POLICY.md)

## Stage 10 qualification

Signed inputs are declined for security rewrites. Raster reconstruction requires explicit consent to lose interactive and searchable content.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
