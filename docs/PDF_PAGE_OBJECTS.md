# PDF page objects

Object IDs are occurrence ordinals within one page inspected against the original source SHA-256. The typed request uses the page index and occurrence ID. QPDF byte spans and resource names are re-derived on each worker call. Lifetime and process boundaries require no native pointers.

The coordinate map uses the intersection of MediaBox and CropBox and supports non-zero origins for unrotated unit-scale pages. Positions use a 10,000-unit top-left grid. Visible text points use the baseline. Text hit regions use conservative font-size and advance estimates. Image and rectangle hit regions use their qualified bounds.

Qualified page objects are simple text blocks, image placements, single RGB rectangles and the separate PDFcraft searchable words format. The editor skips nested Form XObjects, arbitrary glyph runs, drawn paths, masks that are separate content programs, and unsupported transforms. Rotated pages and nonstandard UserUnit are gated. [Coordinate system](PDF_COORDINATE_SYSTEM.md)
