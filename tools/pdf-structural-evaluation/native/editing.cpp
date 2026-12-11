#include "editing.h"
#include "structural.h"

#include <qpdf/QPDF.hh>
#include <qpdf/QPDFAcroFormDocumentHelper.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>

#include <algorithm>
#include <array>
#include <cmath>
#include <iomanip>
#include <locale>
#include <set>
#include <sstream>
#include <utility>

namespace structural {
namespace {
using Obj = QPDFObjectHandle;
using Point = std::array<double, 2>;
constexpr int max_commands = 64;
constexpr int max_widgets = 100;
constexpr int max_points = 1024;
constexpr int max_text = 512;
constexpr double grid = 10000;

Obj nums(std::initializer_list<double> values)
{
    std::vector<Obj> objects;
    for (auto value : values) objects.push_back(Obj::newReal(value, 4));
    return Obj::newArray(objects);
}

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

    Point point(double u, double v) const
    {
        u /= grid;
        v /= grid;
        switch (rotation) {
        case 90: return {x + w * v, y + h * u};
        case 180: return {x + w * (1 - u), y + h * v};
        case 270: return {x + w * (1 - v), y + h * (1 - u)};
        default: return {x + w * u, y + h * (1 - v)};
        }
    }
};

struct Command {
    int kind, page, color, width, index;
    std::vector<Point> points;
    std::string value;
};

Command read_command(std::span<const int>& wire)
{
    if (wire.size() < 7) throw Code::invalid_request;
    Command command{wire[0], wire[1], wire[2], wire[3], wire[5], {}, {}};
    int count = wire[4], size = wire[6];
    wire = wire.subspan(7);
    if (command.kind < 0 || command.kind > 12 || command.page < 0 ||
        command.color < 0 || command.color > 0xffffff || command.width < 1 || command.width > 20 ||
        count < 0 || count > max_points || size < 0 || size > max_text ||
        wire.size() < static_cast<size_t>(2 * count + size)) throw Code::invalid_request;
    for (int i = 0; i < count; ++i) {
        int x = wire[i * 2], y = wire[i * 2 + 1];
        if (x < 0 || x > grid || y < 0 || y > grid) throw Code::invalid_request;
        command.points.push_back({double(x), double(y)});
    }
    for (int byte : wire.subspan(2 * count, size)) {
        if (byte < 1 || byte > 255) throw Code::invalid_request;
        command.value.push_back(static_cast<char>(byte));
    }
    wire = wire.subspan(2 * count + size);
    if ((command.kind == 12 && (count != 0 || command.index < 0)) ||
        (command.kind != 12 && (count < 2 || ((command.kind != 4 && command.kind != 10) && count != 2))))
        throw Code::invalid_request;
    return command;
}

std::string pdf_text(const std::string& text)
{
    if (text.empty()) throw Code::invalid_request;
    std::string escaped;
    for (unsigned char c : text) {
        if (c < 32 || c > 126) throw Code::preservation;
        if (c == '(' || c == ')' || c == '\\') escaped.push_back('\\');
        escaped.push_back(static_cast<char>(c));
    }
    return escaped;
}

EditCheck annotation(QPDF& pdf, QPDFPageObjectHelper& page, const Command& command)
{
    static constexpr std::array<const char*, 12> types{"/Highlight", "/Underline", "/StrikeOut", "/Squiggly",
        "/Ink", "/Square", "/Circle", "/Line", "/Text", "/FreeText", "/Ink", "/Stamp"};
    const auto type = types[command.kind];
    CoordinateMap transform(page);
    const auto& points = command.points;
    double left = grid, top = grid, right = 0, bottom = 0;
    for (auto point : points) {
        left = std::min(left, point[0]); right = std::max(right, point[0]);
        top = std::min(top, point[1]); bottom = std::max(bottom, point[1]);
    }
    if (command.kind != 4 && command.kind != 7 && command.kind != 10 &&
        (right - left < 20 || bottom - top < 20)) throw Code::invalid_request;
    auto p = transform.point(left, top), q = transform.point(right, bottom);
    const double pad = command.width + 8;
    const double x = std::min(p[0], q[0]) - pad, y = std::min(p[1], q[1]) - pad;
    const double w = std::abs(p[0] - q[0]) + 2 * pad, h = std::abs(p[1] - q[1]) + 2 * pad;
    auto obj = Obj::newDictionary();
    obj.replaceKey("/Type", Obj::newName("/Annot"));
    obj.replaceKey("/Subtype", Obj::newName(type));
    obj.replaceKey("/Rect", nums({x, y, x + w, y + h}));
    obj.replaceKey("/F", Obj::newInteger(4));
    if (!command.value.empty()) obj.replaceKey("/Contents", Obj::newUnicodeString(command.value));
    double red = ((command.color >> 16) & 255) / 255.0;
    double green = ((command.color >> 8) & 255) / 255.0;
    double blue = (command.color & 255) / 255.0;
    obj.replaceKey("/C", nums({red, green, blue}));
    auto border = Obj::newDictionary();
    border.replaceKey("/W", Obj::newInteger(command.width));
    border.replaceKey("/S", Obj::newName("/S"));
    obj.replaceKey("/BS", border);
    std::ostringstream draw;
    draw.imbue(std::locale::classic());
    draw << std::fixed << std::setprecision(4) << "q\n" << red << ' ' << green << ' ' << blue << " RG\n"
         << red << ' ' << green << ' ' << blue << " rg\n" << command.width << " w 1 J 1 j\n";
    auto xy = [&](double u, double v) {
        auto real = transform.point(u, v);
        draw << (real[0] - x) << ' ' << (real[1] - y) << ' ';
    };
    auto move = [&](double u, double v) { xy(u, v); draw << "m\n"; };
    auto line = [&](double u, double v) { xy(u, v); draw << "l\n"; };
    auto rect = [&]() { move(left, top); line(right, top); line(right, bottom); line(left, bottom); draw << "h "; };
    auto resources = Obj::newDictionary();
    if (command.kind <= 3) {
        auto tl = transform.point(left, top), tr = transform.point(right, top);
        auto bl = transform.point(left, bottom), br = transform.point(right, bottom);
        obj.replaceKey("/QuadPoints", nums({tl[0], tl[1], tr[0], tr[1], bl[0], bl[1], br[0], br[1]}));
        if (command.kind == 0) {
            auto gs = Obj::newDictionary();
            gs.replaceKey("/ca", Obj::newReal("0.34"));
            gs.replaceKey("/BM", Obj::newName("/Multiply"));
            auto states = Obj::newDictionary();
            states.replaceKey("/Highlight", gs);
            resources.replaceKey("/ExtGState", states);
            draw << "/Highlight gs ";
            rect();
            draw << "f\n";
        } else if (command.kind == 3) {
            move(left, bottom);
            for (int step = 1; step <= 20; ++step) line(left + (right - left) * step / 20, bottom - (step % 2) * (bottom - top) / 5);
            draw << "S\n";
        } else {
            auto baseline = command.kind == 1 ? bottom : (top + bottom) / 2;
            move(left, baseline); line(right, baseline); draw << "S\n";
        }
    } else if (command.kind == 4 || command.kind == 10) {
        auto stroke = Obj::newArray();
        for (size_t i = 0; i < points.size(); ++i) {
            auto real = transform.point(points[i][0], points[i][1]);
            stroke.appendItem(Obj::newReal(real[0], 4));
            stroke.appendItem(Obj::newReal(real[1], 4));
            if (i == 0) move(points[i][0], points[i][1]); else line(points[i][0], points[i][1]);
        }
        obj.replaceKey("/InkList", Obj::newArray({stroke}));
        draw << "S\n";
    } else if (command.kind == 7) {
        auto a = transform.point(points[0][0], points[0][1]);
        auto b = transform.point(points[1][0], points[1][1]);
        auto length = std::hypot(b[0] - a[0], b[1] - a[1]);
        if (length < 2) throw Code::invalid_request;
        obj.replaceKey("/L", nums({a[0], a[1], b[0], b[1]}));
        obj.replaceKey("/LE", Obj::newArray({Obj::newName("/None"), Obj::newName("/OpenArrow")}));
        move(points[0][0], points[0][1]); line(points[1][0], points[1][1]); draw << "S\n";
        auto ux = (b[0] - a[0]) / length, uy = (b[1] - a[1]) / length;
        auto tip = std::min(length / 2, 7.0);
        draw << b[0] - x - tip * (ux - uy / 2) << ' ' << b[1] - y - tip * (uy + ux / 2) << " m "
             << b[0] - x << ' ' << b[1] - y << " l " << b[0] - x - tip * (ux + uy / 2) << ' '
             << b[1] - y - tip * (uy - ux / 2) << " l S\n";
    } else if (command.kind == 6) {
        auto cx = (left + right) / 2, cy = (top + bottom) / 2;
        auto rx = (right - left) / 2, ry = (bottom - top) / 2;
        constexpr double k = .55228475;
        move(cx + rx, cy);
        xy(cx + rx, cy + k * ry); xy(cx + k * rx, cy + ry); xy(cx, cy + ry); draw << "c\n";
        xy(cx - k * rx, cy + ry); xy(cx - rx, cy + k * ry); xy(cx - rx, cy); draw << "c\n";
        xy(cx - rx, cy - k * ry); xy(cx - k * rx, cy - ry); xy(cx, cy - ry); draw << "c\n";
        xy(cx + k * rx, cy - ry); xy(cx + rx, cy - k * ry); xy(cx + rx, cy); draw << "c S\n";
    } else {
        rect();
        draw << (command.kind == 8 ? "f\n" : "S\n");
        if (command.kind == 8) obj.replaceKey("/Name", Obj::newName("/Comment"));
        if (command.kind == 9 || command.kind == 11) {
            auto text = pdf_text(command.value);
            auto font = Obj::newDictionary();
            font.replaceKey("/Type", Obj::newName("/Font"));
            font.replaceKey("/Subtype", Obj::newName("/Type1"));
            font.replaceKey("/BaseFont", Obj::newName("/Helvetica"));
            font.replaceKey("/Encoding", Obj::newName("/WinAnsiEncoding"));
            auto fonts = Obj::newDictionary();
            fonts.replaceKey("/F1", font);
            resources.replaceKey("/Font", fonts);
            auto origin = transform.point(left, bottom);
            auto end = transform.point(right, bottom);
            auto cap = transform.point(left, top);
            auto width = std::hypot(end[0] - origin[0], end[1] - origin[1]);
            auto height = std::hypot(cap[0] - origin[0], cap[1] - origin[1]);
            auto ux = (end[0] - origin[0]) / width, uy = (end[1] - origin[1]) / width;
            auto size = std::min({18.0, height * 0.62, width / (static_cast<double>(command.value.size()) + 1)});
            if (size < 4) throw Code::preservation;
            draw << "BT /F1 " << size << " Tf " << ux << ' ' << uy << ' ' << -uy << ' ' << ux << ' '
                 << origin[0] - x + size * (ux - uy) / 4 << ' '
                 << origin[1] - y + size * (uy + ux) / 4 << " Tm (" << text << ") Tj ET\n";
            if (command.kind == 9) obj.replaceKey("/DA", Obj::newString("/Helvetica 12 Tf 0 g"));
            else obj.replaceKey("/Name", Obj::newName("/Approved"));
        }
    }
    draw << "Q\n";
    auto appearance = pdf.newStream(draw.str());
    auto dictionary = appearance.getDict();
    dictionary.replaceKey("/Type", Obj::newName("/XObject"));
    dictionary.replaceKey("/Subtype", Obj::newName("/Form"));
    dictionary.replaceKey("/BBox", nums({0, 0, w, h}));
    dictionary.replaceKey("/Resources", resources);
    auto ap = Obj::newDictionary();
    ap.replaceKey("/N", appearance);
    obj.replaceKey("/AP", ap);
    auto owner = page.getObjectHandle();
    auto annotations = owner.getKey("/Annots");
    if (annotations.isNull()) {
        annotations = Obj::newArray();
        owner.replaceKey("/Annots", annotations);
    }
    if (!annotations.isArray() || annotations.getArrayNItems() > 2000) throw Code::preservation;
    const int index = annotations.getArrayNItems();
    obj.replaceKey("/P", owner);
    annotations.appendItem(pdf.makeIndirectObject(obj));
    return {command.page, index, type, command.value};
}

bool safe_form(QPDF& pdf)
{
    auto root = pdf.getRoot();
    auto acro = root.getKey("/AcroForm");
    return (acro.isNull() || (acro.isDictionary() && acro.getKey("/XFA").isNull())) &&
        root.getKey("/AA").isNull() && root.getKey("/OpenAction").isNull() &&
        root.getKey("/Names").getKeyIfDict("/JavaScript").isNull();
}

std::vector<std::string> choices(QPDFFormFieldObjectHelper& field, QPDFAnnotationObjectHelper& widget)
{
    if (field.isCheckbox() || field.isRadioButton()) {
        auto normal = widget.getObjectHandle().getKeyIfDict("/AP").getKeyIfDict("/N");
        if (!normal.isDictionary()) return {};
        auto keys = normal.getKeys();
        if (keys.size() != 2 || !keys.contains("/Off")) return {};
        std::vector<std::string> names;
        if (field.isCheckbox()) names.push_back("/Off");
        for (auto& name : keys) if (name != "/Off") names.push_back(name);
        return names;
    }
    if (!field.isChoice()) return {};
    auto array = field.getInheritableFieldValue("/Opt");
    if (!array.isArray() || array.getArrayNItems() > 30) return {};
    std::vector<std::string> result;
    for (int i = 0; i < array.getArrayNItems(); ++i) {
        auto val = array.getArrayItem(i);
        if (!val.isString() || val.getUTF8Value().size() > 128) return {};
        result.push_back(val.getUTF8Value());
    }
    return result;
}

int field_kind(QPDFFormFieldObjectHelper& field, QPDFAnnotationObjectHelper& widget)
{
    if (field.isNull() || (field.getFlags() & (1 | (1 << 13) | (1 << 20) | (1 << 25))) ||
        !field.getInheritableFieldValue("/AA").isNull() ||
        !widget.getObjectHandle().getKey("/AA").isNull() || !widget.getObjectHandle().getKey("/A").isNull()) return 0;
    if (field.isText()) return 1;
    if (field.isCheckbox() || field.isRadioButton() || field.isChoice()) return choices(field, widget).empty() ? 0 : 2;
    return 0;
}

EditCheck fill(QPDF& pdf, QPDFPageObjectHelper& page, const Command& command, std::set<QPDFObjGen>& changed)
{
    QPDFAcroFormDocumentHelper forms(pdf);
    auto widgets = forms.getWidgetAnnotationsForPage(page);
    if (widgets.size() > max_widgets || static_cast<size_t>(command.index) >= widgets.size()) throw Code::preservation;
    auto& widget = widgets[command.index];
    auto field = forms.getFieldForAnnotation(widget);
    auto kind = field_kind(field, widget);
    if (!kind || !field.getObjectHandle().isIndirect() ||
        !changed.insert(field.getObjectHandle().getObjGen()).second) throw Code::preservation;
    auto field_widgets = forms.getAnnotationsForField(field);
    if (field_widgets.empty() || field_widgets.size() > max_widgets) throw Code::preservation;
    for (auto& item : field_widgets) {
        auto ref = item.getObjectHandle();
        if (!ref.getKey("/AA").isNull() || !ref.getKey("/A").isNull()) throw Code::preservation;
    }
    bool button = field.isCheckbox() || field.isRadioButton();
    if (kind == 2) {
        auto options = choices(field, widget);
        if (std::find(options.begin(), options.end(), command.value) == options.end()) throw Code::invalid_request;
    }
    if (!button) {
        auto limit = field.getInheritableFieldValue("/MaxLen");
        if ((limit.isInteger() && static_cast<long long>(command.value.size()) > limit.getIntValue()) ||
            !std::all_of(command.value.begin(), command.value.end(), [](unsigned char c) { return c >= 32 && c <= 126; }))
            throw Code::preservation;
    }
    field.setV(button ? Obj::newName(command.value) : Obj::newUnicodeString(command.value), false);
    if (!button) {
        field.getObjectHandle().removeKey("/I");
        for (auto& item : field_widgets) {
            field.generateAppearance(item);
            if (!item.getObjectHandle().getKeyIfDict("/AP").getKeyIfDict("/N").isStream()) throw Code::preservation;
        }
    }
    return {command.page, command.index, "", command.value};
}

std::string value_string(Obj value)
{
    return value.isName() ? value.getName() : value.isString() ? value.getUTF8Value() : "";
}

std::string signature_report(QPDF& pdf, QPDFAcroFormDocumentHelper& forms, long file_size)
{
    auto range_report = [file_size](Obj signature) -> std::string {
        auto ranges = signature.getKey("/ByteRange");
        if (!ranges.isArray() || ranges.getArrayNItems() != 4 ||
            !signature.getKey("/Contents").isString()) return "The signature structure is incomplete.";
        std::array<long long, 4> bytes{};
        for (size_t i = 0; i < bytes.size(); ++i) {
            auto item = ranges.getArrayItem(static_cast<int>(i));
            if (!item.isInteger()) return "The declared byte range is malformed.";
            bytes[i] = item.getIntValue();
        }
        if (bytes[0] != 0 || bytes[1] <= 0 || bytes[2] <= bytes[1] || bytes[2] >= file_size ||
            bytes[3] <= 0 || bytes[3] > file_size - bytes[2]) return "The declared byte range is out of bounds.";
        auto uncovered = file_size - bytes[2] - bytes[3];
        return uncovered == 0 ? "The declared byte range reaches the file end."
            : std::to_string(uncovered) + " bytes follow the declared signed revision.";
    };
    std::vector<std::pair<std::string, std::string>> rows;
    auto fields = forms.getFormFields();
    if (fields.size() > max_pages) throw Code::size_limit;
    for (auto& field : fields) {
        if (field.getFieldType() != "/Sig") continue;
        if (rows.size() == 99) throw Code::size_limit;
        auto signature = field.getValue();
        std::string details = "Empty or unsupported signature field.";
        if (signature.isDictionary()) {
            auto format = value_string(signature.getKey("/SubFilter")).substr(0, 80);
            details = (format.empty() ? "" : format + ". ") + range_report(signature);
        }
        rows.emplace_back(field.getFullyQualifiedName(), details);
    }
    auto perms = pdf.getRoot().getKey("/Perms");
    if (!perms.isNull()) rows.emplace_back("Document permissions", "Certification or usage restrictions are present.");
    auto encode = [](const std::string& value) { return std::to_string(value.size()) + ':' + value; };
    auto data = encode(std::to_string(rows.size()));
    for (auto& [name, details] : rows) {
        if (name.size() > 1024 || data.size() + name.size() + details.size() + 20 > 24000) throw Code::size_limit;
        data += encode(name) + encode(details) + "1:01:0";
    }
    return data;
}
}

std::vector<EditCheck> apply_edits(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, std::span<const int> wire)
{
    if (!safe_form(pdf)) throw Code::preservation;
    auto acro = pdf.getRoot().getKey("/AcroForm");
    if (acro.getKeyIfDict("/CO").isArray()) {
        auto calculations = acro.getKey("/CO");
        if (calculations.getArrayNItems() != 0) throw Code::preservation;
    }
    if (wire.empty() || wire[0] < 1 || wire[0] > max_commands) throw Code::invalid_request;
    auto count = wire.front();
    wire = wire.subspan(1);
    std::set<QPDFObjGen> changed;
    std::vector<EditCheck> check;
    for (int i = 0; i < count; ++i) {
        auto command = read_command(wire);
        if (static_cast<size_t>(command.page) >= pages.size()) throw Code::invalid_request;
        auto& page = pages[command.page];
        check.push_back(command.kind == 12 ? fill(pdf, page, command, changed) : annotation(pdf, page, command));
    }
    if (!wire.empty()) throw Code::invalid_request;
    return check;
}

void verify_edits(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, const std::vector<EditCheck>& checks)
{
    QPDFAcroFormDocumentHelper forms(pdf);
    for (const auto& edit : checks) {
        auto& page = pages.at(edit.page);
        if (edit.subtype.empty()) {
            auto widgets = forms.getWidgetAnnotationsForPage(page);
            auto field = forms.getFieldForAnnotation(widgets.at(edit.index));
            if (value_string(field.getValue()) != edit.value) throw Code::invalid_output;
        } else {
            auto annotations = page.getObjectHandle().getKey("/Annots");
            auto annot = annotations.getArrayItem(edit.index);
            if (!annot.getKeyIfDict("/Subtype").isNameAndEquals(edit.subtype) ||
                !annot.getKeyIfDict("/AP").getKeyIfDict("/N").isStream() ||
                value_string(annot.getKey("/Contents")) != edit.value) throw Code::invalid_output;
        }
    }
}

std::string editing_info(FILE* file, int page)
{
    if (page < -1 || std::fseek(file, 0, SEEK_END) != 0) throw Code::invalid_request;
    const auto file_size = std::ftell(file);
    if (file_size < 1 || std::fseek(file, 0, SEEK_SET) != 0) throw Code::source;
    QPDF pdf;
    pdf.setSuppressWarnings(true);
    pdf.setAttemptRecovery(false);
    pdf.setMaxWarnings(20);
    pdf.processFile("descriptor", file, false, "");
    if (pdf.isEncrypted() || pdf.anyWarnings()) return "0:";
    QPDFAcroFormDocumentHelper forms(pdf);
    if (page == -1) {
        auto report = signature_report(pdf, forms, file_size);
        if (pdf.anyWarnings()) throw Code::warnings;
        return report;
    }
    if (!safe_form(pdf)) return "0:";
    auto pages = QPDFPageDocumentHelper(pdf).getAllPages();
    if (pages.size() > max_pages || static_cast<size_t>(page) >= pages.size()) throw Code::invalid_request;
    auto widgets = forms.getWidgetAnnotationsForPage(pages[page]);
    if (widgets.size() > max_widgets) return "0:";
    std::string result;
    auto put = [&](const std::string& value) {
        if (value.size() > 1024 || result.size() + value.size() + 6 > 24000) throw Code::size_limit;
        result += std::to_string(value.size()) + ':' + value;
    };
    put(std::to_string(widgets.size()));
    for (size_t i = 0; i < widgets.size(); ++i) {
        auto& widget = widgets[i];
        auto field = forms.getFieldForAnnotation(widget);
        int kind = field_kind(field, widget);
        put(field.isNull() ? "" : field.getFullyQualifiedName());
        put(field.isNull() ? "" : value_string(field.getValue()));
        put(std::to_string(kind));
        auto options = kind == 2 ? choices(field, widget) : std::vector<std::string>();
        put(std::to_string(options.size()));
        for (const auto& option : options) put(option);
    }
    if (pdf.anyWarnings()) throw Code::warnings;
    return result;
}
}
