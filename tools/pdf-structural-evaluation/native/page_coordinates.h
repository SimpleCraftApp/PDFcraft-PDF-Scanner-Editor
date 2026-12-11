#pragma once

#include "structural.h"
#include <qpdf/QPDFPageObjectHelper.hh>
#include <algorithm>
#include <array>
#include <cmath>

namespace structural {
struct CoordinateMap {
    double x, y, w, h;
    int rotation;
    explicit CoordinateMap(QPDFPageObjectHelper& page)
    {
        auto media = page.getMediaBox().getArrayAsRectangle();
        auto crop = page.getCropBox().getArrayAsRectangle();
        x = std::max(crop.llx, media.llx);
        y = std::max(crop.lly, media.lly);
        w = std::min(crop.urx, media.urx) - x;
        h = std::min(crop.ury, media.ury) - y;
        if (!std::isfinite(x) || !std::isfinite(y) || std::abs(x) > 100000 || std::abs(y) > 100000 ||
            !(w >= 12 && w <= 20000 && h >= 12 && h <= 20000)) throw Code::preservation;
        auto unit = page.getAttribute("/UserUnit", false);
        if (!unit.isNull() && (!unit.isNumber() || unit.getNumericValue() != 1)) throw Code::preservation;
        auto angle = page.getAttribute("/Rotate", false);
        if (!angle.isNull() && !angle.isInteger()) throw Code::preservation;
        rotation = angle.isNull() ? 0 : static_cast<int>((angle.getIntValue() % 360 + 360) % 360);
        if (rotation % 90) throw Code::preservation;
    }

    std::array<double, 2> point(double u, double v) const
    {
        u /= 10000;
        v /= 10000;
        switch (rotation) {
        case 90: return {x + w * v, y + h * u};
        case 180: return {x + w * (1 - u), y + h * v};
        case 270: return {x + w * (1 - v), y + h * (1 - u)};
        default: return {x + w * u, y + h * (1 - v)};
        }
    }
};
}
