# OCR image preprocessing

The pipeline uses the established bounded Android PDF renderer and image decoder. It aims for up to 200 DPI on a PDF before applying the existing 2,048-pixel edge cap. Imported images retain their decoded bounds and avoid upscaling. Grayscale contrast is an opt-in conservative luminance adjustment. No image transformation is written back to the original.

Manual rotation supports four right angles. Auto orientation compares recognition confidence and text support on reduced rasters across those orientations, then recognises the selected full raster. It changes the temporary recognition image. The inverse transformation maps word rectangles back to the original display orientation. Scanner perspective correction can be applied before recognising an exported scan. Deskewing, dewarping and a dedicated orientation classifier remain outside the current qualification.
