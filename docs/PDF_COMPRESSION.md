# PDF compression

Open **Compress PDF** from Home or Tools in the structural qualification build. The Files selection, document details, reader menu, and verified scanner and manipulation results can also send a PDF to compression. Select one or more PDFs, review the preflight assessment, and choose a preset. Results show exact byte counts, savings, attempts and processing observations. Comparison uses the original and verified copy at the same page, with a toggle on narrow screens and both versions side by side on wider screens.

| Preset | Image policy |
|---|---|
| Lossless | Preserves image samples and page content. Compresses eligible streams, generates object streams, and deduplicates exact resources. |
| High quality | Eligible images downsample towards 300 DPI and use JPEG quality 92. |
| Balanced | Eligible images downsample towards 200 DPI and use JPEG quality 82. |
| Maximum | Eligible images downsample towards 120 DPI and use JPEG quality 62. Colour remains the default. |
| Custom | Choose lossless, or 72–600 DPI and JPEG quality 35–98. Choose colour, grayscale, or one-bit scans. The structural controls are independent. |
| Target size | Enters at 300 DPI and JPEG quality 92. Set the byte target, allowed minimum DPI and quality, and whether to try stronger settings or opt into grayscale. |

Target size tries the initial settings, the midpoint to the chosen floor, the floor, and optionally grayscale at the floor. Identical settings are removed. It returns the first verified result that meets the requested size. If every eligible result is above the target, it returns the smallest verified copy that saves space and shows that the target was missed. A document that cannot be made smaller produces no exported copy.

Batches run sequentially and accept up to 16 PDFs and 512 MiB total, or four PDFs and 128 MiB on devices Android classifies as low RAM. Common settings can be overridden with a preset per document. Every result is a separate, verified copy. Cancellation leaves completed results available. A failed source leaves its own status and does not stop the other documents. Export through the Android folder picker, or open and share a private verified copy.

The default APK omits the native structural worker. The qualification build includes it behind the existing structural tools build option. See [image optimisation](PDF_IMAGE_OPTIMISATION.md), [preservation policy](COMPRESSION_PRESERVATION_POLICY.md), and [benchmarks](COMPRESSION_BENCHMARKS.md).
