# OCR text geometry

Tesseract's word iterator supplies the original rectangle and recognition confidence. The worker reverses temporary right-angle preprocessing and normalises the boxes to a 10,000-point display grid. The caller validates dimensions, order, ranges and limits before using them. Word boxes can be displayed in the review workspace over a bounded source preview.

The QPDF writer shares the Stage 7 transformation for effective crop, PDF origin, page rotation and real page units. Each invisible word's baseline and width derive from the original word rectangle. Corrections for geometry-dependent output must have one replacement token per detected box. Line flow and full Unicode text remain available to regular text and editable export. Character quads and rotated polygon geometry remain unqualified.
