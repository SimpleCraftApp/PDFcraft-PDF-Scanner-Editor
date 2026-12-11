# PDF image editing

A qualified image appears in an isolated graphics-state group containing one orthogonal placement matrix and one image XObject invocation. Operations can change the occurrence position, size, right-angle rotation or reflection, reuse a resource for duplication, replace with a selected image, insert an image, or remove the occurrence.

Imported images use the existing local raster decoder with bounded sRGB decode and a maximum side of 2,048 pixels. The result is carried in an app-owned single-page PDF before import. One external image is pinned per undo history. Its source fingerprint is checked before publishing. Existing image data is reused for geometry changes.

Image filters, destructive crop, clipping, colour grading, perspective adjustment, inline images and nested form editing are outside the qualified controls. [Shared resources](PDF_SHARED_RESOURCE_EDITING.md)
