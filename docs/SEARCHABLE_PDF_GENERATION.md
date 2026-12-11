# Searchable PDF generation

For qualified image-only pages, the structural worker appends a separate invisible text program. It uses non-painting custom Type 3 word glyphs with explicit Unicode mappings. The original PDF images, page content streams, page order, boxes and rotation stay intact. For imported images, the existing decoded image is first placed onto a newly created page, then processed by the same writer. Its image is subject to the documented decoder resolution cap.

The writer accepts guarded top-level image resources and rejects page text operators, nested form content, ambiguous graphics state, signed or encrypted documents, active forms and unqualified page resources. It preserves other pages. The worker reparses the result, verifies the new streams and font resources and fingerprints every original content stream before publication. On supported Android text APIs the editor additionally reopens and tests extracted words. The independent fixture test uses pypdf for text and Poppler for pixel comparisons. Replacing existing OCR, OCR inside selected regions and text overlays on complex image forms remain unqualified.

## Correct a saved word

The content editor verifies the PDFcraft layer structure and corrects a selected Unicode mapping in a new copy. The scan and its drawing operators are preserved. [Shared resource editing](PDF_SHARED_RESOURCE_EDITING.md)
