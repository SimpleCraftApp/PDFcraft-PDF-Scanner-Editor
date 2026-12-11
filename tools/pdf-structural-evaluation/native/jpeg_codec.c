#include "jpeg_codec.h"

#include <setjmp.h>
#include <stdio.h>
#include <stdlib.h>
#include <jpeglib.h>
#include <jerror.h>

struct jump_error {
    struct jpeg_error_mgr base;
    jmp_buf jump;
};

static void stop(j_common_ptr state)
{
    struct jump_error* error = (struct jump_error*) state->err;
    longjmp(error->jump, 1);
}

static void reject_warning(j_common_ptr state, int level)
{
    if (level < 0) stop(state);
}

static int valid(int width, int height, int components)
{
    return width > 0 && width <= 8192 && height > 0 && height <= 8192 &&
        (size_t) width * height <= 12000000 && (components == 1 || components == 3);
}

int pdfcraft_decode_jpeg(const unsigned char* encoded, size_t length, int width, int height, int components,
    unsigned char* pixels)
{
    if (!valid(width, height, components) || !encoded || !pixels || length == 0 || length > 33554432) return 0;
    // The legacy JPEG error API uses longjmp. Dynamically allocated state is stable across it.
    struct jpeg_decompress_struct* state = calloc(1, sizeof(*state));
    if (!state) return 0;
    struct jump_error error;
    state->err = jpeg_std_error(&error.base);
    error.base.error_exit = stop;
    error.base.emit_message = reject_warning;
    if (setjmp(error.jump)) {
        jpeg_destroy_decompress(state);
        free(state);
        return 0;
    }
    jpeg_create_decompress(state);
    state->mem->max_memory_to_use = 48000000;
    jpeg_mem_src(state, encoded, (unsigned long) length);
    // Reject private profiles, metadata-bearing transforms and progressive/arithmetic input
    // for this narrow PDF image path. The caller keeps the original stream.
    jpeg_save_markers(state, JPEG_APP0 + 1, 8);
    jpeg_save_markers(state, JPEG_APP0 + 2, 14);
    jpeg_save_markers(state, JPEG_APP0 + 14, 14);
    jpeg_read_header(state, TRUE);
    if (state->marker_list || state->progressive_mode || state->arith_code ||
        state->image_width != (JDIMENSION) width || state->image_height != (JDIMENSION) height ||
        state->data_precision != 8 || state->num_components != components ||
        (components == 3 ? state->jpeg_color_space != JCS_YCbCr : state->jpeg_color_space != JCS_GRAYSCALE))
        stop((j_common_ptr) state);
    state->out_color_space = components == 3 ? JCS_RGB : JCS_GRAYSCALE;
    if (!jpeg_start_decompress(state) || state->output_components != components) stop((j_common_ptr) state);
    while (state->output_scanline < state->output_height) {
        JSAMPROW row = pixels + (size_t) state->output_scanline * width * components;
        if (jpeg_read_scanlines(state, &row, 1) != 1) stop((j_common_ptr) state);
    }
    if (!jpeg_finish_decompress(state)) stop((j_common_ptr) state);
    jpeg_destroy_decompress(state);
    free(state);
    return 1;
}

static void destination_start(j_compress_ptr state) { (void) state; }
static boolean destination_full(j_compress_ptr state)
{
    ERREXIT(state, JERR_BUFFER_SIZE);
    return FALSE;
}
static void destination_finish(j_compress_ptr state) { (void) state; }

size_t pdfcraft_encode_jpeg(const unsigned char* pixels, int width, int height, int components,
    int quality, unsigned char* output, size_t capacity)
{
    if (!valid(width, height, components) || !pixels || !output || capacity < 128 ||
        capacity > 33554432 || quality < 35 || quality > 98) return 0;
    struct jpeg_compress_struct* state = calloc(1, sizeof(*state));
    struct jpeg_destination_mgr* destination = calloc(1, sizeof(*destination));
    if (!state || !destination) { free(state); free(destination); return 0; }
    struct jump_error error;
    state->err = jpeg_std_error(&error.base);
    error.base.error_exit = stop;
    error.base.emit_message = reject_warning;
    if (setjmp(error.jump)) {
        jpeg_destroy_compress(state);
        free(destination);
        free(state);
        return 0;
    }
    jpeg_create_compress(state);
    state->mem->max_memory_to_use = 48000000;
    destination->next_output_byte = output;
    destination->free_in_buffer = capacity;
    destination->init_destination = destination_start;
    destination->empty_output_buffer = destination_full;
    destination->term_destination = destination_finish;
    state->dest = destination;
    state->image_width = (JDIMENSION) width;
    state->image_height = (JDIMENSION) height;
    state->input_components = components;
    state->in_color_space = components == 3 ? JCS_RGB : JCS_GRAYSCALE;
    jpeg_set_defaults(state);
    for (int i = 0; i < state->num_components; ++i) {
        state->comp_info[i].h_samp_factor = 1;
        state->comp_info[i].v_samp_factor = 1;
    }
    jpeg_set_quality(state, quality, TRUE);
    jpeg_start_compress(state, TRUE);
    while (state->next_scanline < state->image_height) {
        JSAMPROW row = (JSAMPROW) (pixels + (size_t) state->next_scanline * width * components);
        if (jpeg_write_scanlines(state, &row, 1) != 1) stop((j_common_ptr) state);
    }
    jpeg_finish_compress(state);
    size_t bytes = capacity - destination->free_in_buffer;
    jpeg_destroy_compress(state);
    free(destination);
    free(state);
    return bytes;
}
