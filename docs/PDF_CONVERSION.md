# PDF conversion

Open **Convert from PDF**, **Export PDF text**, or **Extract embedded images** in Tools in the structural qualification build. Files and document details open the same flow. The reader can start with its current page, and the scanner can send a verified scan to conversion.

Choose all, odd, or even pages, or enter ranges in the order you want them exported. JPEG, PNG and WebP use the requested DPI and the renderer's rotated page geometry. DPI controls pixel dimensions. A DPI metadata tag is currently unavailable. An export that exceeds the selected device budget fails with an explicit size message. PDF raster output uses an opaque white or black background.

Embedded extraction works on supported JPEG objects. It can keep identical JPEG bytes or transcode qualified objects to PNG or WebP. It follows painted nested Form XObjects, can consolidate repeated JPEGs, and offers page-range and minimum-size filtering. Inline images, masks, other colour spaces and image filters, and unsupported placements remain unavailable. The result reports skipped resources or pages.

Converted files are separate copies. Generated PDFs can open in the reader, organiser, or compression tool. Images and text exports can be previewed, shared, opened through Android, exported to a folder, or deleted from this session. [Format and runtime matrix](CONVERSION_CAPABILITIES.md)
