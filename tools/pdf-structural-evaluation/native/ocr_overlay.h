#pragma once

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
}
