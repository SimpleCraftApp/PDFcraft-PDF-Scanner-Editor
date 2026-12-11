# PDF coordinate system

The preview uses the renderer's display-oriented page dimensions. Gesture points are normalised to a 0–10,000 grid measured from the top-left of the visible page. The native writer intersects CropBox and MediaBox, accounts for the non-zero origin, inverts the vertical axis and applies the inverse of page rotation. The same transform maps annotation rectangle, markup quads, appearance path, ink and line endpoints.

Existing content, MediaBox, CropBox and rotation are verified again after saving. The writer rejects non-unit UserUnit and invalid or excessive dimensions. Freeform marks are bounded inside the preview when edited. The native crop transform uses exact coordinates independently of the integer dimensions exposed by Android.

## OCR regions

The OCR writer uses the shared display-to-page mapping for crop and page rotation and reverses recognition preprocessing. [OCR text geometry](OCR_TEXT_GEOMETRY.md)

## Content editor coordinates

Stage 9 reuses the crop and media intersection and top-left 10,000-unit grid. Text positioning uses a baseline. Visible edits currently qualify unrotated unit-scale pages. [Page objects](PDF_PAGE_OBJECTS.md)
