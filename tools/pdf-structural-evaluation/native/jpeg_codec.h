#pragma once

#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

int pdfcraft_decode_jpeg(const unsigned char* encoded, size_t length, int width, int height, int components,
    unsigned char* pixels);
size_t pdfcraft_encode_jpeg(const unsigned char* pixels, int width, int height, int components, int quality,
    unsigned char* output, size_t capacity);

#ifdef __cplusplus
}
#endif
