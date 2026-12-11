#include "content_edit.h"
#include "ocr_overlay.h"
#include "page_coordinates.h"

#include <qpdf/Buffer.hh>
#include <qpdf/Pipeline.hh>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>

#include <algorithm>
#include <array>
#include <iomanip>
#include <locale>
#include <map>
#include <set>
#include <sstream>

namespace structural {
namespace {
using Obj = QPDFObjectHandle;
constexpr size_t stream_limit = 2 * 1024 * 1024;
constexpr size_t object_limit = 128;
constexpr int command_limit = 48;
constexpr int grid = 10000;
enum Kind { text, image, rectangle, ocr_word };
enum Action {
    remove, rewrite_text, move_image, duplicate_image, insert_text, insert_image, replace_image,
    move_rectangle, correct_ocr, insert_rectangle, reorder,
};

class Bytes : public Pipeline {
  public:
    Bytes(): Pipeline("bounded page contents", nullptr) {}
    void write(const unsigned char* buffer, size_t size) override {
        if (size > stream_limit - value.size()) throw Code::size_limit;
        value.append(reinterpret_cast<const char*>(buffer), size);
    }
    void finish() override {}
    std::string value;
};

std::string decoded(Obj stream, Code error = Code::preservation)
{
    Bytes sink;
    if (!stream.isStream() || !stream.pipeStreamData(&sink, 0, qpdf_dl_generalized, true)) throw error;
    return std::move(sink.value);
}

struct Token {
    Obj value;
    size_t offset, length;
    bool op(const char* name) const { return value.isOperator() && value.getOperatorValue() == name; }
};
class Tokens : public Obj::ParserCallbacks {
  public:
    void handleObject(Obj value, size_t offset, size_t length) override {
        if (values.size() >= 20000) throw Code::size_limit;
        values.push_back({value, offset, length});
    }
    void handleEOF() override {}
    std::vector<Token> values;
};

struct Item {
    Kind kind;
    size_t start, end;
    std::string name, content, detail;
    double x, y, width, height;
    int size = 0, rgb = 0;
    std::string paint;
    int rotation = 0;
    bool reflected = false;
    std::string color_program;
};

struct Page {
    CoordinateMap coordinates;
    std::string bytes;
    Obj resources;
    std::vector<Item> items;
    bool append_safe = true;
    bool had_stream = false;
    OcrMappings ocr;
    bool can_reorder = false;
};

bool ascii(const std::string& value)
{
    return value.size() <= 160 && std::all_of(value.begin(), value.end(), [](unsigned char next) {
        return next >= 32 && next <= 126;
    });
}

double number(const Token& token)
{
    if (!token.value.isNumber()) throw Code::invalid_request;
    double d = token.value.getNumericValue();
    if (!std::isfinite(d) || std::abs(d) > 100000) throw Code::invalid_request;
    return d;
}

int color(const Token& r, const Token& g, const Token& b)
{
    auto convert = [](double value) {
        if (value < 0 || value > 1) throw Code::invalid_request;
        return static_cast<int>(std::round(value * 255));
    };
    return (convert(number(r)) << 16) | (convert(number(g)) << 8) | convert(number(b));
}

bool numbers(std::span<const Token> row)
{
    return std::all_of(row.begin(), row.end(), [](const Token& token) { return token.value.isNumber(); });
}

std::string standard_font(Obj font)
{
    if (!font.isDictionary() || !font.getKey("/Subtype").isNameAndEquals("/Type1") ||
        !font.getKey("/FontDescriptor").isNull() || !font.getKey("/ToUnicode").isNull() ||
        !font.getKey("/Widths").isNull()) return {};
    auto base = font.getKey("/BaseFont");
    auto encoding = font.getKey("/Encoding");
    if (!base.isName() || (!encoding.isNull() && !encoding.isNameAndEquals("/WinAnsiEncoding") &&
        !encoding.isNameAndEquals("/StandardEncoding"))) return {};
    const std::set<std::string> supported{"/Helvetica", "/Helvetica-Bold", "/Helvetica-Oblique", "/Helvetica-BoldOblique",
        "/Courier", "/Courier-Bold", "/Courier-Oblique", "/Courier-BoldOblique",
        "/Times-Roman", "/Times-Bold", "/Times-Italic", "/Times-BoldItalic"};
    auto name = base.getName();
    return supported.contains(name) ? name.substr(1) : std::string();
}

bool image_object(Obj object)
{
    if (!object.isStream()) return false;
    auto dict = object.getDict();
    auto width = dict.getKey("/Width"), height = dict.getKey("/Height");
    return dict.getKey("/Subtype").isNameAndEquals("/Image") && width.isInteger() && height.isInteger() &&
        width.getIntValue() > 0 && width.getIntValue() <= 20000 && height.getIntValue() > 0 && height.getIntValue() <= 20000;
}

void inspect_group(Page& page, std::span<const Token> group)
{
    const auto start = group.front().offset;
    const auto end = group.back().offset + group.back().length;
    auto body = group.subspan(1, group.size() - 2);
    if (body.size() == 9 && numbers(body.first(6)) && body[6].op("cm") &&
        body[7].value.isName() && body[8].op("Do")) {
        auto name = body[7].value.getName();
        auto resource = page.resources.getKeyIfDict("/XObject").getKeyIfDict(name);
        if (!image_object(resource)) return;
        const auto a = number(body[0]), b = number(body[1]), c = number(body[2]), d = number(body[3]);
        const auto x = number(body[4]), y = number(body[5]);
        // Rectangular unskewed matrices, including outputs of earlier supported rotations.
        if (!((b == 0 && c == 0 && a != 0 && d != 0) || (a == 0 && d == 0 && b != 0 && c != 0))) return;
        auto bounds_x = std::min({x, x + a, x + c, x + a + c});
        auto bounds_y = std::min({y, y + b, y + d, y + b + d});
        auto dict = resource.getDict();
        auto detail = std::to_string(dict.getKey("/Width").getIntValue()) + " × " +
            std::to_string(dict.getKey("/Height").getIntValue()) + " px";
        const bool reflected = a * d - b * c < 0;
        const auto horizontal = reflected ? -a : a;
        const auto vertical = reflected ? -b : b;
        const int rotation = horizontal != 0 ? (horizontal > 0 ? 0 : 180) : (vertical > 0 ? 90 : 270);
        page.items.push_back({image, start, end, name, "", detail, bounds_x, bounds_y,
            std::abs(a) + std::abs(c), std::abs(b) + std::abs(d), 0, 0, {}, rotation, reflected});
        return;
    }
    if (body.size() == 10 && numbers(body.first(3)) && (body[3].op("rg") || body[3].op("RG")) &&
        numbers(body.subspan(4, 4)) && body[8].op("re") && (body[9].op("f") || body[9].op("S"))) {
        auto w = number(body[6]), h = number(body[7]);
        if (w <= 0 || h <= 0 || (body[3].op("rg") != body[9].op("f"))) return;
        page.items.push_back({rectangle, start, end, "", "", "Rectangle", number(body[4]), number(body[5]), w, h,
            0, color(body[0], body[1], body[2]), body[9].value.getOperatorValue()});
        page.items.back().color_program = page.bytes.substr(body[0].offset, body[3].offset + body[3].length - body[0].offset);
        return;
    }
    if (body.size() < 10 || !body[0].op("BT") || !body.back().op("ET") ||
        !body[1].value.isName() || !body[2].value.isNumber() || !body[3].op("Tf")) return;
    const auto font_key = body[1].value.getName();
    auto font = standard_font(page.resources.getKeyIfDict("/Font").getKeyIfDict(font_key));
    if (font.empty()) return;
    double font_size = number(body[2]);
    if (font_size < 4 || font_size > 96 || std::round(font_size) != font_size) return;
    size_t pos = 4;
    int rgb = 0;
    std::string color_program;
    if (body.size() >= pos + 4 && numbers(body.subspan(pos, 3)) && body[pos + 3].op("rg")) {
        rgb = color(body[pos], body[pos + 1], body[pos + 2]);
        color_program = page.bytes.substr(body[pos].offset, body[pos + 3].offset + body[pos + 3].length - body[pos].offset);
        pos += 4;
    }
    double x, y;
    if (body.size() == pos + 10 && numbers(body.subspan(pos, 6)) && body[pos + 6].op("Tm") &&
        number(body[pos]) == 1 && number(body[pos + 1]) == 0 &&
        number(body[pos + 2]) == 0 && number(body[pos + 3]) == 1) {
        x = number(body[pos + 4]); y = number(body[pos + 5]); pos += 7;
    } else if (body.size() == pos + 6 && numbers(body.subspan(pos, 2)) && body[pos + 2].op("Td")) {
        x = number(body[pos]); y = number(body[pos + 1]); pos += 3;
    } else return;
    if (!body[pos].value.isString() || !body[pos + 1].op("Tj")) return;
    auto content = body[pos].value.getStringValue();
    if (content.empty() || !ascii(content)) return;
    page.items.push_back({text, start, end, font_key, content, font, x, y, 0, 0,
        static_cast<int>(font_size), rgb});
    page.items.back().color_program = std::move(color_program);
}

bool only_separators(std::string_view bytes)
{
    for (size_t i = 0; i < bytes.size(); ++i) {
        switch (bytes[i]) {
        case '%':
            for (++i; i < bytes.size() && bytes[i] != '\n' && bytes[i] != '\r'; ++i) {}
            break;
        case ' ': case '\t': case '\n': case '\r': case '\f': case '\0':
            break;
        default:
            return false;
        }
    }
    return true;
}

Page read_page(QPDFPageObjectHelper& source)
{
    Page page{CoordinateMap(source)};
    if (page.coordinates.rotation != 0) throw Code::preservation;
    auto object = source.getObjectHandle();
    if (!object.getKey("/Annots").isNull() || !object.getKey("/AA").isNull() ||
        !object.getKey("/Group").isNull() || !object.getKey("/StructParents").isNull()) throw Code::preservation;
    auto resources = source.getAttribute("/Resources", false);
    if (!resources.isNull() && !resources.isDictionary()) throw Code::preservation;
    page.resources = resources.isDictionary() ? resources : Obj::newDictionary();
    auto streams = source.getPageContents();
    if (streams.empty()) return page;
    if (streams.size() != 1) {
        page.ocr = read_ocr_mappings(source);
        page.append_safe = false;
        for (const auto& word : page.ocr.words) {
            const auto& b = word.bounds;
            page.items.push_back({ocr_word, 0, 0, word.font, word.text, "Searchable text",
                b[0], b[1], b[2], b[3]});
        }
        return page;
    }
    page.had_stream = true;
    page.bytes = decoded(streams.front());
    Tokens tokens;
    streams.front().parseAsContents(&tokens);
    int depth = 0, marked = 0;
    size_t start = 0;
    bool eligible = false;
    int text_depth = 0;
    bool path_open = false;
    for (size_t i = 0; i < tokens.values.size(); ++i) {
        auto& token = tokens.values[i];
        if (token.offset > page.bytes.size() || token.length > page.bytes.size() - token.offset) throw Code::damaged;
        if (token.op("BT")) { if (++text_depth != 1) throw Code::damaged; }
        if (token.op("ET")) { if (--text_depth != 0) throw Code::damaged; }
        if (token.op("BMC") || token.op("BDC")) ++marked;
        else if (token.op("EMC") && --marked < 0) throw Code::damaged;
        if (token.op("m") || token.op("l") || token.op("c") || token.op("v") || token.op("y") ||
            token.op("h") || token.op("re")) path_open = true;
        else if (token.value.isOperator()) {
            static const std::set<std::string> consumes{"n", "S", "s", "f", "F", "f*", "B", "B*", "b", "b*"};
            if (consumes.contains(token.value.getOperatorValue())) path_open = false;
        }
        if (token.op("q")) {
            if (depth++ == 0) { start = i; eligible = marked == 0 && text_depth == 0 && !path_open && page.append_safe; }
            if (depth > 64) throw Code::size_limit;
        } else if (token.op("Q")) {
            if (--depth < 0) throw Code::damaged;
            if (depth == 0 && eligible && marked == 0 && text_depth == 0) {
                inspect_group(page, std::span<const Token>(tokens.values).subspan(start, i - start + 1));
                if (page.items.size() > object_limit) throw Code::size_limit;
            }
        } else if (depth == 0 && token.value.isOperator()) {
            static const std::set<std::string> state_changes{"cm", "W", "W*", "gs", "rg", "RG", "g", "G", "k", "K",
                "sc", "SC", "scn", "SCN", "cs", "CS", "w", "d", "i", "J", "j", "M", "ri",
                "Tc", "Tw", "Tz", "TL", "Tr", "Ts"};
            if (state_changes.contains(token.value.getOperatorValue())) page.append_safe = false;
        }
    }
    if (depth != 0 || marked != 0 || text_depth != 0) throw Code::damaged;
    if (path_open) page.append_safe = false;
    const auto& bounds = page.coordinates;
    std::erase_if(page.items, [&](const Item& item) {
        return item.x < bounds.x || item.y < bounds.y ||
            item.x + item.width > bounds.x + bounds.w || item.y + item.height > bounds.y + bounds.h;
    });
    if (page.append_safe && page.items.size() >= 2) {
        size_t last = 0;
        page.can_reorder = std::all_of(page.items.begin(), page.items.end(), [&](const Item& item) {
            const auto safe = only_separators(std::string_view(page.bytes).substr(last, item.start - last));
            last = item.end;
            return safe;
        }) && only_separators(std::string_view(page.bytes).substr(last));
    }
    return page;
}

void check_catalog(QPDF& pdf)
{
    if (pdf.isEncrypted()) throw Code::unsupported_security;
    auto root = pdf.getRoot();
    for (const char* key : {"/AcroForm", "/Perms", "/AA", "/OpenAction", "/StructTreeRoot", "/OCProperties"}) {
        if (!root.getKey(key).isNull()) throw Code::preservation;
    }
    if (!root.getKey("/Names").getKeyIfDict("/JavaScript").isNull()) throw Code::preservation;
}

int take(std::span<const int>& source)
{
    if (source.empty()) throw Code::invalid_request;
    const int value = source.front();
    source = source.subspan(1);
    return value;
}

struct Change {
    int action, page, id, alternate, x, y, w, h, angle, rgb, style;
    std::string text;
    std::vector<int> ocr;
};

Change read_change(std::span<const int>& wire)
{
    Change c{take(wire), take(wire), take(wire), take(wire), take(wire), take(wire),
        take(wire), take(wire), take(wire), take(wire), take(wire), {}, {}};
    auto length = take(wire);
    if (c.action < remove || c.action > reorder || c.id < -1 || c.alternate < -1 ||
        c.x < 0 || c.x > grid || c.y < 0 || c.y > grid || c.w < 0 || c.w > grid || c.h < 0 || c.h > grid ||
        (c.angle != 0 && c.angle != 90 && c.angle != 180 && c.angle != 270) ||
        c.rgb < 0 || c.rgb > 0xffffff || c.style < 0 || c.style > 4 ||
        length < 0 || length > 160 || static_cast<size_t>(length) > wire.size()) throw Code::invalid_request;
    for (int i = 0; i < length; ++i) {
        auto ch = take(wire);
        if (c.action == correct_ocr) c.ocr.push_back(ch);
        else {
            if (ch < 32 || ch > 126) throw Code::invalid_request;
            c.text.push_back(static_cast<char>(ch));
        }
    }
    return c;
}

std::string name_for(Obj dict, const std::string& prefix)
{
    for (int i = 1; i <= 128; ++i) {
        auto key = prefix + std::to_string(i);
        if (!dict.hasKey(key)) return key;
    }
    throw Code::size_limit;
}

Obj copy_dict(Obj resources, const char* key)
{
    auto sub = resources.getKey(key);
    if (sub.isNull()) return Obj::newDictionary();
    if (!sub.isDictionary()) throw Code::preservation;
    return sub.shallowCopy();
}

void paint(std::ostream& stream, int rgb, const char* op)
{
    stream << ((rgb >> 16) & 255) / 255.0 << ' ' << ((rgb >> 8) & 255) / 255.0 << ' '
        << (rgb & 255) / 255.0 << ' ' << op << '\n';
}

const Item& get_item(const Page& page, int index)
{
    if (index < 0 || static_cast<size_t>(index) >= page.items.size()) throw Code::invalid_request;
    return page.items[index];
}

std::string write_change(QPDF& pdf, Page& page, Obj resources, const Change& c, QPDF* donor, std::vector<std::string>& copied)
{
    const bool insertion = c.action == insert_text || c.action == insert_image || c.action == insert_rectangle;
    const auto* old = insertion ? nullptr : &get_item(page, c.id);
    if (c.action == remove) return {};
    auto& map = page.coordinates;
    auto pos = map.point(c.x, c.y);
    std::ostringstream out;
    out.imbue(std::locale::classic());
    out << std::fixed << std::setprecision(5) << "q\n";
    const auto write_color = [&](const char* op) {
        if (old && c.rgb == old->rgb && !old->color_program.empty()) out << old->color_program << '\n';
        else paint(out, c.rgb, op);
    };
    if (c.action == rewrite_text || c.action == insert_text) {
        if ((old && old->kind != text) || c.text.empty() || c.w < 4 || c.w > 96) throw Code::invalid_request;
        // A one-em bound covers every printable ASCII advance in the allowed standard fonts.
        if (pos[0] + c.w * c.text.size() > map.x + map.w || pos[1] + c.w > map.y + map.h ||
            pos[1] - c.w / 4.0 < map.y) throw Code::preservation;
        auto key = old ? old->name : std::string();
        if (c.style != 0 || !old) {
            static constexpr const char* fonts[]{"/Helvetica", "/Helvetica-Bold", "/Helvetica-Oblique", "/Courier", "/Times-Roman"};
            auto font_resources = copy_dict(resources, "/Font");
            auto font = Obj::newDictionary();
            font.replaceKey("/Type", Obj::newName("/Font"));
            font.replaceKey("/Subtype", Obj::newName("/Type1"));
            font.replaceKey("/BaseFont", Obj::newName(fonts[c.style]));
            font.replaceKey("/Encoding", Obj::newName("/WinAnsiEncoding"));
            key = name_for(font_resources, "/PDFcraftText");
            font_resources.replaceKey(key, pdf.makeIndirectObject(font));
            resources.replaceKey("/Font", font_resources);
            copied.push_back("/Font:" + key);
        }
        out << "BT " << key << ' ' << c.w << " Tf\n";
        write_color("rg");
        out << "1 0 0 1 " << pos[0] << ' ' << pos[1] << " Tm " << Obj::newString(c.text).unparse() << " Tj ET\n";
    } else {
        const double w = map.w * c.w / grid, h = map.h * c.h / grid;
        if (w < 1 || h < 1 || c.x + c.w > grid || c.y + c.h > grid) throw Code::invalid_request;
        const auto x = pos[0], y = pos[1] - h;
        if (c.action == move_rectangle || c.action == insert_rectangle) {
            if ((old && old->kind != rectangle) || c.angle != 0) throw Code::invalid_request;
            auto operation = old ? old->paint : "f";
            write_color(operation == "S" ? "RG" : "rg");
            out << x << ' ' << y << ' ' << w << ' ' << h << " re " << operation << '\n';
        } else {
            if (old && old->kind != image) throw Code::invalid_request;
            std::string name = old ? old->name : std::string();
            if (c.action == insert_image || c.action == replace_image) {
                if (c.alternate >= 0) {
                    auto& replace = get_item(page, c.alternate);
                    if (replace.kind != image) throw Code::invalid_request;
                    name = replace.name;
                } else {
                    if (!donor) throw Code::invalid_request;
                    auto donor_pages = QPDFPageDocumentHelper(*donor).getAllPages();
                    if (donor_pages.size() != 1) throw Code::invalid_request;
                    auto imported = donor_pages.front().getAttribute("/Resources", false).getKeyIfDict("/XObject");
                    if (!imported.isDictionary() || imported.getKeys().size() != 1) throw Code::preservation;
                    auto picture = imported.getKey(*imported.getKeys().begin());
                    if (!image_object(picture) || !picture.isIndirect()) throw Code::preservation;
                    auto xobjects = copy_dict(resources, "/XObject");
                    name = name_for(xobjects, "/PDFcraftImage");
                    xobjects.replaceKey(name, pdf.copyForeignObject(picture));
                    resources.replaceKey("/XObject", xobjects);
                    copied.push_back("/XObject:" + name);
                }
            }
            std::array<double, 6> m;
            switch (c.angle) {
            case 90: m = {0, h, -w, 0, x + w, y}; break;
            case 180: m = {-w, 0, 0, -h, x + w, y + h}; break;
            case 270: m = {0, -h, w, 0, x, y + h}; break;
            default: m = {w, 0, 0, h, x, y};
            }
            if (c.style == 1) {
                m[4] += m[0]; m[5] += m[1]; m[0] = -m[0]; m[1] = -m[1];
            }
            for (const auto value : m) out << value << ' ';
            out << "cm " << name << " Do\n";
        }
    }
    out << "Q\n";
    return out.str();
}

std::string decimal(double value)
{
    return std::to_string(std::clamp(static_cast<int>(std::round(value)), 0, grid));
}
}

std::string inspect_content(FILE* input, int page_number)
{
    if (page_number < 0 || std::fseek(input, 0, SEEK_SET) != 0) throw Code::invalid_request;
    QPDF pdf;
    pdf.setSuppressWarnings(true);
    pdf.setAttemptRecovery(false);
    pdf.setMaxWarnings(20);
    pdf.processFile("descriptor", input, false, "");
    check_catalog(pdf);
    auto pages = QPDFPageDocumentHelper(pdf).getAllPages();
    if (pages.size() > max_pages || static_cast<size_t>(page_number) >= pages.size()) throw Code::invalid_request;
    auto page = read_page(pages[page_number]);
    if (pdf.anyWarnings()) throw Code::warnings;
    std::string result;
    auto put = [&](const std::string& s) {
        if (result.size() + s.size() + 6 > max_content_inspection) throw Code::size_limit;
        result += std::to_string(s.size()) + ':' + s;
    };
    put(std::to_string(page.items.size()));
    put(page.append_safe ? "1" : "0");
    put(page.can_reorder ? "1" : "0");
    auto& map = page.coordinates;
    for (const auto& item : page.items) {
        put(std::to_string(item.kind)); put(item.content); put(item.detail);
        put(decimal((item.x - map.x) * grid / map.w));
        put(decimal((map.y + map.h - item.y - item.height) * grid / map.h));
        put(decimal((item.kind == text ? item.size * item.content.size() : item.width) * grid / map.w));
        put(decimal((item.kind == text ? item.size : item.height) * grid / map.h));
        put(std::to_string(item.size)); put(std::to_string(item.rgb));
        put(std::to_string(item.rotation)); put(item.reflected ? "1" : "0");
    }
    return result;
}

std::vector<ContentRewrite> edit_content(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, QPDF* donor,
    std::span<const int> wire)
{
    check_catalog(pdf);
    if (donor) check_catalog(*donor);
    auto count = take(wire);
    if (count < 1 || count > command_limit) throw Code::invalid_request;
    std::map<int, std::vector<Change>> by_page;
    for (int i = 0; i < count; ++i) {
        auto change = read_change(wire);
        if (change.page < 0 || static_cast<size_t>(change.page) >= pages.size()) throw Code::invalid_request;
        by_page[change.page].push_back(std::move(change));
    }
    if (!wire.empty() || by_page.size() > 8) throw Code::invalid_request;
    std::vector<ContentRewrite> reviews;
    for (auto& [index, changes] : by_page) {
        auto& page = pages[index];
        auto original = read_page(page);
        auto resources = original.resources.shallowCopy();
        if (!original.ocr.words.empty()) {
            auto fonts = copy_dict(resources, "/Font");
            std::map<std::string, std::map<size_t, std::pair<size_t, std::string>>> edits;
            for (const auto& change : changes) {
                if (change.action != correct_ocr || change.ocr.empty() || change.id < 0 ||
                    static_cast<size_t>(change.id) >= original.ocr.words.size()) throw Code::invalid_request;
                const auto& word = original.ocr.words[change.id];
                if (!edits[word.font].emplace(word.start, std::pair(word.length, unicode_hex(change.ocr))).second)
                    throw Code::invalid_request;
            }
            ContentRewrite review{index, false, {}, {}, {}, {}};
            for (const auto& [key, replacements] : edits) {
                auto cmap = original.ocr.cmaps.at(key);
                for (auto item = replacements.rbegin(); item != replacements.rend(); ++item)
                    cmap.replace(item->first, item->second.first, item->second.second);
                auto font = fonts.getKey(key).shallowCopy();
                font.replaceKey("/ToUnicode", pdf.newStream(cmap));
                fonts.replaceKey(key, pdf.makeIndirectObject(font));
                review.ocr_cmaps.emplace(key, std::move(cmap));
            }
            resources.replaceKey("/Font", fonts);
            page.getObjectHandle().replaceKey("/Resources", resources);
            reviews.push_back(std::move(review));
            continue;
        }
        std::map<size_t, std::pair<size_t, std::string>> replacements;
        std::vector<std::string> new_resources;
        std::vector<size_t> order;
        std::string appended;
        for (const auto& change : changes) {
            if (change.action == correct_ocr) throw Code::invalid_request;
            if (change.action == reorder) {
                get_item(original, change.id);
                if (!original.can_reorder || change.style > 1) throw Code::preservation;
                if (order.empty()) {
                    for (size_t i = 0; i < original.items.size(); ++i) order.push_back(i);
                }
                const auto selected = std::find(order.begin(), order.end(), static_cast<size_t>(change.id));
                if (change.style == 0) std::rotate(order.begin(), selected, selected + 1);
                else std::rotate(selected, selected + 1, order.end());
                continue;
            }
            bool append = change.action == insert_text || change.action == insert_image ||
                change.action == duplicate_image || change.action == insert_rectangle;
            if (append && !original.append_safe) throw Code::preservation;
            auto program = write_change(pdf, original, resources, change, donor, new_resources);
            if (append) {
                if (change.action == duplicate_image && get_item(original, change.id).kind != image) throw Code::invalid_request;
                appended += "\n" + program;
            } else {
                const auto& item = get_item(original, change.id);
                if (!replacements.emplace(item.start, std::pair{item.end, std::move(program)}).second)
                    throw Code::invalid_request;
            }
        }
        size_t offset = 0;
        std::string updated;
        if (!order.empty()) {
            // Move whole isolated groups between their original slots and retain the separators.
            std::map<size_t, std::pair<size_t, std::string>> reordered;
            for (size_t i = 0; i < order.size(); ++i) {
                const auto& slot = original.items[i];
                const auto& item = original.items[order[i]];
                auto edit = replacements.find(item.start);
                auto program = edit != replacements.end() ? edit->second.second :
                    original.bytes.substr(item.start, item.end - item.start);
                // Keep tokens separated even if their original separator was adjacent delimiters.
                if (!program.empty()) program = "\n" + program + "\n";
                reordered.emplace(slot.start, std::pair{slot.end, std::move(program)});
            }
            replacements = std::move(reordered);
        }
        for (auto& [start, replacement] : replacements) {
            auto& [end, program] = replacement;
            if (start < offset || end > original.bytes.size()) throw Code::damaged;
            updated += original.bytes.substr(offset, start - offset) + program;
            offset = end;
        }
        updated += original.bytes.substr(offset) + appended;
        if (updated.size() > stream_limit) throw Code::size_limit;
        auto handle = page.getObjectHandle();
        handle.replaceKey("/Contents", pdf.newStream(updated));
        if (!new_resources.empty()) handle.replaceKey("/Resources", resources);
        reviews.push_back({index, original.had_stream, std::move(original.bytes), std::move(updated), std::move(new_resources), {}});
    }
    return reviews;
}

void verify_content(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, const std::vector<ContentRewrite>& reviews)
{
    for (const auto& review : reviews) {
        auto& page = pages.at(review.page);
        if (!review.ocr_cmaps.empty()) {
            const auto mappings = read_ocr_mappings(page);
            for (const auto& [key, cmap] : review.ocr_cmaps) {
                auto actual = mappings.cmaps.find(key);
                if (actual == mappings.cmaps.end() || actual->second != cmap) throw Code::invalid_output;
            }
            continue;
        }
        auto streams = page.getPageContents();
        if (streams.size() != 1 || decoded(streams.front(), Code::invalid_output) != review.after)
            throw Code::invalid_output;
        auto resources = page.getAttribute("/Resources", false);
        for (auto& key : review.resources) {
            auto colon = key.find(':');
            auto object = resources.getKeyIfDict(key.substr(0, colon)).getKeyIfDict(key.substr(colon + 1));
            if (key.starts_with("/Font:") ? standard_font(object).empty() : !image_object(object))
                throw Code::invalid_output;
        }
        if (!review.had_stream) page.getObjectHandle().removeKey("/Contents");
        else page.getObjectHandle().replaceKey("/Contents", pdf.newStream(review.before));
    }
}
}
