#pragma once

#include "structural.h"
#include <qpdf/QPDFPageObjectHelper.hh>
#include <string>
#include <vector>

class QPDF;
class QPDFWriter;

namespace structural {
struct Compression {
    int dpi;
    int quality;
    int tone;
    int flags;
    bool lossy() const { return dpi != 0; }
};

Compression compression_request(std::span<const int> values);
void compression_info(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, Result& result);
void extract_images(std::vector<QPDFPageObjectHelper>& pages, std::span<const int> settings, FILE* output, Result& result);
void optimize(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, Compression options, Result& result);
void compression_writer(QPDFWriter& writer, Compression options);
std::vector<std::string> page_content_digests(std::vector<QPDFPageObjectHelper>& pages);
}
