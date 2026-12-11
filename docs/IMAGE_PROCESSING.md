# Offline scanner image processing

The qualification candidate uses a JVM detector and Android pixel processing. Selectively compiled OpenCV could supply contour and perspective routines under Apache 2.0, with additional ABI, security and 16 KiB integration work. A compact model would add redistribution and runtime qualification without measured accuracy gains for this corpus. OSS Document Scanner informed the workflow comparison. ML Kit Document Scanner uses a Play Services download for its models, scanning logic and UI. The implementation keeps scan acquisition and correction inside PDFcraft with no new native dependency. [OpenCV licensing](https://opencv.org/LICENSE/) · [OSS Document Scanner](https://github.com/ossappscollective/OSS-DocumentScanner) · [ML Kit scanner](https://developers.google.com/ml-kit/vision/doc-scanner/android)

The detector calculates a luminance histogram on a bounded sample and evaluates both threshold polarities. It finds connected regions, estimates a quadrilateral using directional extrema, and scores area, shape and mode-appropriate aspect ratio. It rejects degenerate or out-of-bounds corners and requires the complete outline for automatic capture. Lost, obscured or low-contrast boundaries can be corrected manually.

Android ImageDecoder validates JPEG, PNG, WebP and platform-supported HEIF content and applies the underlying orientation metadata. Decode bounds limit encoded sources to 32 MiB and declared dimensions to 100 million pixels. The decoder and perspective output admit about four million pixels at most, with lower final processing limits on low-memory devices. Projective mapping sends four validated corners into a rectangle using a checked, invertible platform matrix and bilinear sampling. Rotation composes with that mapping. The original file stays unmodified.

Original and Photo preserve colour after geometry. Auto and High contrast use a locally estimated illumination surface and bounded contrast. Colour adjusts contrast and saturation conservatively. Grayscale preserves intensity, and Black and white applies a local threshold with tunable offset. Preview and export use the same adjustment parameters. Abrupt shadows, strong glare and underlying book curvature remain limitations.

The shared image-page writer handles scanner pages and organiser image inputs. It streams baseline single-scan JFIF bytes only when dimensions, component identifiers, orientation and metadata satisfy strict eligibility. Scanner passthrough additionally requires Maximum quality, unchanged pixel geometry and no enhancement. Others use upright sRGB pixels. The scanner writes RGB Flate, grayscale Flate, packed one-bit Flate, or a single final JPEG encode according to the selected mode. JPEG and PNG exports re-encode the finished pixels without copying camera EXIF or location metadata. Individual output sizes depend on image content.

## Embedded PDF images

PDF compression uses QPDF placement geometry to transform eligible embedded streams with the existing native codecs. Camera and scanner image correction retain their separate capture pipeline. [Embedded image optimisation](PDF_IMAGE_OPTIMISATION.md)

## Stage 6B conversion

Conversion uses the shared image decoder and PDF image writer without scanner enhancement. PDF raster export uses bounded reader tiles and Android encoders. [Image conversion](IMAGE_CONVERSION.md)

## OCR preprocessing

OCR reuses the bounded image decoder and offers optional grayscale contrast and right-angle orientation. [OCR preprocessing](OCR_IMAGE_PREPROCESSING.md)
