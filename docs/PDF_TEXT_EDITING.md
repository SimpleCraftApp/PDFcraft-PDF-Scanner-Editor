# PDF text editing

Qualified visible text uses one printable ASCII run in a single Tj operation, a standard font, integer font size, an isolated graphics-state group and a simple placement matrix. Existing text can be replaced, moved, styled or deleted. Insertion and page-local literal search and replace use the same typed edit path. Replacements and insertions are bounded to 160 characters and use a conservative page-fit check.

Layered text, complex encodings, arbitrary TJ sequences, reshaping, line wrapping, paragraph reconstruction and multilingual visible text remain open. Spot overlap and typography using the rendered draft.

OCR correction changes existing Unicode mappings for the PDFcraft-generated invisible layer on qualified raster pages. It retains page drawing operators, image resources and word geometry. The processed word can contain multilingual text. Visible scanned content remains the original image. Third-party OCR layouts and document reconstruction need separate qualification.
