#pragma once

#include <array>
#include <map>
#include <span>
#include <string>
#include <vector>

class QPDF;
class QPDFPageObjectHelper;

namespace structural {
struct OcrOverlay {
    int page;
    int streams;
    std::string text_program;
    std::vector<std::string> fonts;
};
std::vector<OcrOverlay> add_ocr_layers(QPDF&, std::vector<QPDFPageObjectHelper>&, std::span<const int>);
void verify_ocr_layers(std::vector<QPDFPageObjectHelper>&, const std::vector<OcrOverlay>&);

struct OcrWordMapping {
    std::string font, text;
    size_t start, length;
    std::array<double, 4> bounds;
};
struct OcrMappings {
    std::vector<OcrWordMapping> words;
    std::map<std::string, std::string> cmaps;
};
OcrMappings read_ocr_mappings(QPDFPageObjectHelper&);
std::string unicode_hex(std::span<const int>);
}
