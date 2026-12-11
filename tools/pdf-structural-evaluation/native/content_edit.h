#pragma once

#include <cstdio>
#include <map>
#include <span>
#include <string>
#include <vector>

class QPDF;
class QPDFPageObjectHelper;

namespace structural {
constexpr size_t max_content_inspection = 512 * 1024;
struct ContentRewrite {
    int page;
    bool had_stream;
    std::string before;
    std::string after;
    std::vector<std::string> resources;
    std::map<std::string, std::string> ocr_cmaps;
};
std::string inspect_content(FILE*, int page);
std::vector<ContentRewrite> edit_content(QPDF&, std::vector<QPDFPageObjectHelper>&, QPDF*, std::span<const int>);
void verify_content(QPDF&, std::vector<QPDFPageObjectHelper>&, const std::vector<ContentRewrite>&);
}
