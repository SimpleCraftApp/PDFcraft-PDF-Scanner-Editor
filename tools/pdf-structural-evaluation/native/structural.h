#pragma once

#include <cstddef>
#include <cstdio>
#include <cstdint>
#include <span>

namespace structural {
enum class Mode { inspect, select, rotate, assemble, compress, compression_info, extract_images, edit, ocr_overlay, content_edit, security };
constexpr int max_edit_wire = 24'000;
constexpr int max_ocr_wire = 72'000;
constexpr int max_content_wire = 9'000;
enum class Code {
    success, invalid_request, source, size_limit, damaged, password, unsupported_security,
    signed_document, preservation, warnings, output, invalid_output, memory, internal
};
enum Feature {
    encrypted = 1, has_signature = 2, metadata_omitted = 4, complex_catalog = 8,
    page_annotations = 16, forms = 32, outlines = 64, navigation = 128, attachments = 256, tagged = 512
};
constexpr int max_pages = 10'000;
constexpr int max_selections = 10'000;
constexpr int assembly_stride = 11;
constexpr int max_inputs = 100;
constexpr int max_password = 256;
constexpr std::uint64_t max_bytes = 512ULL * 1024 * 1024;

struct Result {
    Code code = Code::success;
    int pages = 0;
    int features = 0;
    int open_ms = 0;
    int write_ms = 0;
    int validate_ms = 0;
    int images = 0;
    int image_kib = 0;
    int optimized = 0;
    int skipped = 0;
    int deduplicated = 0;
    int recompressed = 0;
    int pdf_version = 0;
    int graphics = 0;
    int optimize_ms = 0;
};

Result run(Mode mode, std::span<FILE* const> input, FILE* output,
    std::span<const int> pairs, int angle, const char* password) noexcept;
void erase(char* text, std::size_t size) noexcept;
}
