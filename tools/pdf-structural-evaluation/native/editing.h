#pragma once

#include <cstdio>
#include <span>
#include <string>
#include <vector>

class QPDF;
class QPDFPageObjectHelper;

namespace structural {
struct EditCheck {
    int page;
    int index;
    std::string subtype;
    std::string value;
};
std::vector<EditCheck> apply_edits(QPDF&, std::vector<QPDFPageObjectHelper>&, std::span<const int>);
void verify_edits(QPDF&, std::vector<QPDFPageObjectHelper>&, const std::vector<EditCheck>&);
std::string editing_info(FILE*, int page);
}
