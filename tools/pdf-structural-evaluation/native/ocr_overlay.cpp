#include "ocr_overlay.h"
#include "page_coordinates.h"

#include <qpdf/Buffer.hh>
#include <qpdf/Pipeline.hh>
#include <qpdf/QPDF.hh>
#include <qpdf/QUtil.hh>

#include <algorithm>
#include <array>
#include <charconv>
#include <iomanip>
#include <locale>
#include <set>
#include <sstream>

namespace structural {
namespace {
using Obj = QPDFObjectHandle;
constexpr int max_ocr_pages = 16;
constexpr int max_ocr_words = 1000;
constexpr int max_words_per_font = 220;
constexpr std::string_view cmap_start =
    "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
    "/CIDSystemInfo << /Registry (PDFcraft) /Ordering (Unicode) /Supplement 0 >> def\n"
    "/CMapName /PDFcraftOCRUnicode def\n/CMapType 2 def\n"
    "1 begincodespacerange\n<00> <FF>\nendcodespacerange\n";
constexpr std::string_view cmap_end = "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
constexpr const char* empty_glyph_program = "1000 0 0 0 1000 1000 d1\n";

struct Word {
    int left, top, right, bottom;
    std::vector<int> utf16;
};

std::string hex(int value, int width)
{
    std::ostringstream out;
    out << std::uppercase << std::hex << std::setw(width) << std::setfill('0') << value;
    return out.str();
}

int take(std::span<const int>& wire)
{
    if (wire.empty()) throw Code::invalid_request;
    int value = wire.front();
    wire = wire.subspan(1);
    return value;
}

Word read_word(std::span<const int>& wire)
{
    Word word{take(wire), take(wire), take(wire), take(wire), {}};
    int length = take(wire);
    if (word.left < 0 || word.top < 0 || word.right > 10000 || word.bottom > 10000 ||
        word.left >= word.right || word.top >= word.bottom || length < 1 || length > 160 ||
        static_cast<size_t>(length) > wire.size()) throw Code::invalid_request;
    for (int i = 0; i < length; ++i) {
        const int unit = take(wire);
        if (unit < 32 || (unit >= 127 && unit <= 159) || unit > 65535 ||
            unit == 65534 || unit == 65535) throw Code::invalid_request;
        if (unit >= 0xd800 && unit <= 0xdbff) {
            if (++i >= length || wire.empty() || wire[0] < 0xdc00 || wire[0] > 0xdfff) throw Code::invalid_request;
            word.utf16.push_back(unit);
            word.utf16.push_back(take(wire));
        } else {
            if (unit >= 0xdc00 && unit <= 0xdfff) throw Code::invalid_request;
            word.utf16.push_back(unit);
        }
    }
    return word;
}

class ContentSize : public Pipeline {
  public:
    ContentSize(): Pipeline("bounded OCR source content", nullptr) {}
    void write(const unsigned char*, size_t size) override {
        if (size > (2U * 1024U * 1024U) - bytes) throw Code::size_limit;
        bytes += size;
    }
    void finish() override {}
  private:
    size_t bytes = 0;
};

class ImageOperators : public Obj::ParserCallbacks {
  public:
    void handleObject(Obj item) override {
        if (++tokens > 100000) throw Code::size_limit;
        if (!item.isOperator()) return;
        const auto op = item.getOperatorValue();
        if (op == "BT" || op == "Tj" || op == "TJ" || op == "'" || op == "\"") throw Code::preservation;
        if (op == "q") ++depth;
        else if (op == "Q") {
            if (--depth < 0) throw Code::preservation;
        } else if ((op == "cm" || op == "W" || op == "W*") && depth == 0) throw Code::preservation;
    }
    void handleEOF() override { if (depth != 0) throw Code::preservation; }
  private:
    int tokens = 0;
    int depth = 0;
};

std::vector<Obj> original_streams(QPDFPageObjectHelper& page, bool correcting = false)
{
    auto streams = page.getPageContents();
    if (correcting && !streams.empty()) streams.pop_back();
    if (streams.empty() || streams.size() >= 128) throw Code::preservation;
    ContentSize limit;
    for (auto& stream : streams)
        if (!stream.isStream() || !stream.pipeStreamData(&limit, 0, qpdf_dl_generalized, true)) throw Code::preservation;
    auto attributes = page.getAttribute("/Resources", false);
    auto images = attributes.getKeyIfDict("/XObject");
    if (!images.isDictionary() || images.getKeys().empty() || images.getKeys().size() > 128) throw Code::preservation;
    for (const auto& key : images.getKeys()) {
        auto stream = images.getKey(key);
        if (!stream.isStream() || !stream.getDict().getKey("/Subtype").isNameAndEquals("/Image")) throw Code::preservation;
    }
    if (!attributes.getKeyIfDict("/Pattern").isNull()) throw Code::preservation;
    ImageOperators check;
    if (!correcting) page.parsePageContents(&check);
    else for (auto& stream : streams) stream.parseAsContents(&check);
    return streams;
}

Obj word_font(QPDF& pdf, std::span<const Word> words)
{
    std::ostringstream cmap;
    cmap << cmap_start;
    auto encoding = Obj::newDictionary();
    auto differences = Obj::newArray();
    differences.appendItem(Obj::newInteger(1));
    auto charprocs = Obj::newDictionary();
    auto widths = Obj::newArray();
    auto empty_glyph = pdf.newStream(empty_glyph_program);
    for (size_t start = 0; start < words.size(); start += 100) {
        size_t stop = std::min(start + 100, words.size());
        cmap << stop - start << " beginbfchar\n";
        for (size_t i = start; i < stop; ++i) {
            auto key = "/w" + std::to_string(i + 1);
            differences.appendItem(Obj::newName(key));
            charprocs.replaceKey(key, empty_glyph);
            widths.appendItem(Obj::newInteger(1000));
            cmap << '<' << hex(static_cast<int>(i + 1), 2) << "> <";
            for (int unit : words[i].utf16) cmap << hex(unit, 4);
            cmap << ">\n";
        }
        cmap << "endbfchar\n";
    }
    cmap << cmap_end;
    encoding.replaceKey("/Type", Obj::newName("/Encoding"));
    encoding.replaceKey("/Differences", differences);
    auto font = Obj::newDictionary();
    font.replaceKey("/Type", Obj::newName("/Font"));
    font.replaceKey("/Subtype", Obj::newName("/Type3"));
    font.replaceKey("/FontBBox", Obj::parse("[0 0 1000 1000]"));
    font.replaceKey("/FontMatrix", Obj::parse("[.001 0 0 .001 0 0]"));
    font.replaceKey("/FirstChar", Obj::newInteger(1));
    font.replaceKey("/LastChar", Obj::newInteger(static_cast<int>(words.size())));
    font.replaceKey("/Widths", widths);
    font.replaceKey("/Encoding", encoding);
    font.replaceKey("/CharProcs", charprocs);
    font.replaceKey("/Resources", Obj::newDictionary());
    font.replaceKey("/ToUnicode", pdf.newStream(cmap.str()));
    return pdf.makeIndirectObject(font);
}

void place(std::ostringstream& program, const CoordinateMap& map, const Word& word, int angle)
{
    auto start = map.point(word.left, word.bottom);
    auto end = map.point(word.right, word.bottom);
    auto top = map.point(word.left, word.top);
    switch (angle) {
    case 90:
        start = map.point(word.right, word.bottom);
        end = map.point(word.right, word.top);
        top = map.point(word.left, word.bottom);
        break;
    case 180:
        start = map.point(word.right, word.top);
        end = map.point(word.left, word.top);
        top = map.point(word.right, word.bottom);
        break;
    case 270:
        start = map.point(word.left, word.top);
        end = map.point(word.left, word.bottom);
        top = map.point(word.right, word.top);
        break;
    }
    program << end[0] - start[0] << ' ' << end[1] - start[1] << ' ' << top[0] - start[0] << ' '
        << top[1] - start[1] << ' ' << start[0] << ' ' << start[1] << " Tm ";
}
}

std::vector<OcrOverlay> add_ocr_layers(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, std::span<const int> wire)
{
    const int count = take(wire);
    if (count < 1 || count > max_ocr_pages) throw Code::invalid_request;
    auto catalog = pdf.getRoot();
    for (const auto key : {"/AcroForm", "/Perms", "/OpenAction", "/AA", "/StructTreeRoot", "/OCProperties"}) {
        if (!catalog.getKey(key).isNull()) throw Code::preservation;
    }
    std::vector<OcrOverlay> output;
    std::set<int> selected;
    for (int i = 0; i < count; ++i) {
        const int index = take(wire), angle = take(wire), words = take(wire);
        if (index < 0 || static_cast<size_t>(index) >= pages.size() || !selected.insert(index).second ||
            (angle != 0 && angle != 90 && angle != 180 && angle != 270) ||
            words < 1 || words > max_ocr_words) throw Code::invalid_request;
        auto& page = pages[index];
        auto object = page.getObjectHandle();
        if (!object.getKey("/Annots").isNull() || !object.getKey("/AA").isNull()) throw Code::preservation;
        CoordinateMap map(page);
        const auto streams = original_streams(page);
        auto resources = page.getAttribute("/Resources", false);
        auto local = resources.shallowCopy();
        auto prior_fonts = local.getKey("/Font");
        if (!prior_fonts.isNull() && !prior_fonts.isDictionary()) throw Code::preservation;
        auto fonts = prior_fonts.isDictionary() ? prior_fonts.shallowCopy() : Obj::newDictionary();
        std::ostringstream layer;
        layer.imbue(std::locale::classic());
        layer << std::fixed << std::setprecision(5) << "q BT 3 Tr\n";
        std::vector<std::string> keys;
        int font_number = 0;
        for (int start = 0; start < words; start += max_words_per_font) {
            int group = std::min(max_words_per_font, words - start);
            std::vector<Word> entries;
            for (int j = 0; j < group; ++j) entries.push_back(read_word(wire));
            std::string key;
            do {
                if (++font_number > 1000) throw Code::size_limit;
                key = "/PDFcraftOCR" + std::to_string(font_number);
            } while (fonts.hasKey(key));
            fonts.replaceKey(key, word_font(pdf, entries));
            keys.push_back(key);
            layer << key << " 1 Tf\n";
            for (int j = 0; j < group; ++j) {
                place(layer, map, entries[j], angle);
                layer << '<' << hex(j + 1, 2) << "> Tj\n";
            }
        }
        layer << "ET Q\n";
        local.replaceKey("/Font", fonts);
        object.replaceKey("/Resources", local);
        page.addPageContents(pdf.newStream(layer.str()), false);
        output.push_back({index, static_cast<int>(streams.size()), layer.str(), std::move(keys)});
    }
    if (!wire.empty()) throw Code::invalid_request;
    return output;
}

void verify_ocr_layers(std::vector<QPDFPageObjectHelper>& pages, const std::vector<OcrOverlay>& overlays)
{
    for (const auto& overlay : overlays) {
        auto& page = pages.at(overlay.page);
        auto streams = page.getPageContents();
        if (static_cast<int>(streams.size()) != overlay.streams + 1) throw Code::invalid_output;
        auto bytes = streams.back().getStreamData(qpdf_dl_generalized);
        if (overlay.text_program.size() != bytes->getSize() ||
            !std::equal(overlay.text_program.begin(), overlay.text_program.end(), bytes->getBuffer())) throw Code::invalid_output;
        auto fonts = page.getAttribute("/Resources", false).getKeyIfDict("/Font");
        for (const auto& key : overlay.fonts) {
            if (!fonts.getKey(key).getKeyIfDict("/ToUnicode").isStream()) throw Code::invalid_output;
        }
        streams.pop_back();
        // The verifier works on a reopened in-memory copy. Exclude only the verified
        // new layer before comparing every original page stream digest.
        page.getObjectHandle().replaceKey("/Contents", Obj::newArray(streams));
    }
}

namespace {
std::string bounded_data(Obj stream)
{
    ContentSize limit;
    if (!stream.isStream() || !stream.pipeStreamData(&limit, 0, qpdf_dl_generalized, true))
        throw Code::preservation;
    auto data = stream.getStreamData(qpdf_dl_generalized);
    return {reinterpret_cast<const char*>(data->getBuffer()), data->getSize()};
}

std::string_view line(std::string_view& bytes)
{
    const auto split = bytes.find('\n');
    if (split == std::string_view::npos) throw Code::preservation;
    auto value = bytes.substr(0, split);
    bytes.remove_prefix(split + 1);
    return value;
}

std::string decode_mapping(std::string_view value)
{
    if (value.empty() || value.size() > 640 || value.size() % 4) throw Code::preservation;
    std::string binary = "\xfe\xff";
    for (size_t i = 0; i < value.size(); i += 2) {
        unsigned byte;
        const auto* start = value.data() + i;
        auto [end, error] = std::from_chars(start, start + 2, byte, 16);
        if (error != std::errc{} || end != start + 2) throw Code::preservation;
        binary.push_back(static_cast<char>(byte));
    }
    auto text = QUtil::utf16_to_utf8(binary);
    if (QUtil::utf8_to_utf16(text) != binary) throw Code::preservation;
    return text;
}

std::vector<OcrWordMapping> read_font(Obj font, const std::string& key, OcrMappings& page)
{
    auto last = font.getKeyIfDict("/LastChar");
    auto first = font.getKeyIfDict("/FirstChar");
    if (!font.getKeyIfDict("/Subtype").isNameAndEquals("/Type3") ||
        !first.isInteger() || first.getIntValue() != 1 || !last.isInteger() ||
        last.getIntValue() < 1 || last.getIntValue() > max_words_per_font) throw Code::preservation;
    int words = static_cast<int>(last.getIntValue());
    auto differences = font.getKey("/Encoding").getKeyIfDict("/Differences");
    auto glyphs = font.getKey("/CharProcs");
    if (!differences.isArray() || differences.getArrayNItems() != words + 1 ||
        !differences.getArrayItem(0).isInteger() || differences.getArrayItem(0).getIntValue() != 1 ||
        !glyphs.isDictionary() || glyphs.getKeys().size() != static_cast<size_t>(words)) throw Code::preservation;
    // A null painting program plus invisible text mode keeps corrections separate from scan pixels.
    auto empty = glyphs.getKey("/w1");
    if (!empty.isStream() || bounded_data(empty) != empty_glyph_program) throw Code::preservation;
    for (int i = 1; i <= words; ++i) {
        auto name = "/w" + std::to_string(i);
        auto glyph = glyphs.getKey(name);
        if (!differences.getArrayItem(i).isNameAndEquals(name) || !glyph.isIndirect() ||
            glyph.getObjGen() != empty.getObjGen()) throw Code::preservation;
    }
    auto [it, inserted] = page.cmaps.emplace(key, bounded_data(font.getKey("/ToUnicode")));
    if (!inserted || !it->second.starts_with(cmap_start)) throw Code::preservation;
    const auto& cmap = it->second;
    std::string_view bytes(cmap);
    bytes.remove_prefix(cmap_start.size());
    std::vector<OcrWordMapping> result;
    for (int start = 1; start <= words; start += 100) {
        auto count = std::min(100, words - start + 1);
        if (line(bytes) != std::to_string(count) + " beginbfchar") throw Code::preservation;
        for (int i = start; i < start + count; ++i) {
            auto row = line(bytes);
            auto prefix = '<' + hex(i, 2) + "> <";
            if (!row.starts_with(prefix) || !row.ends_with('>')) throw Code::preservation;
            row.remove_prefix(prefix.size());
            row.remove_suffix(1);
            result.push_back({key, decode_mapping(row), static_cast<size_t>(row.data() - cmap.data()), row.size(), {}});
        }
        if (line(bytes) != "endbfchar") throw Code::preservation;
    }
    if (bytes != cmap_end) throw Code::preservation;
    return result;
}
}

OcrMappings read_ocr_mappings(QPDFPageObjectHelper& source)
{
    auto streams = source.getPageContents();
    if (streams.size() < 2) throw Code::preservation;
    auto program = bounded_data(streams.back());
    std::string_view bytes(program);
    if (!bytes.starts_with("q BT 3 Tr\n")) throw Code::preservation;
    original_streams(source, true);
    bytes.remove_prefix(10);
    OcrMappings result;
    auto fonts = source.getAttribute("/Resources", false).getKeyIfDict("/Font");
    while (bytes != "ET Q\n") {
        auto entry = line(bytes);
        if (!entry.starts_with("/PDFcraftOCR") || !entry.ends_with(" 1 Tf")) throw Code::preservation;
        auto name = std::string(entry.substr(0, entry.size() - 5));
        auto words = read_font(fonts.getKeyIfDict(name), name, result);
        for (size_t i = 0; i < words.size(); ++i) {
            std::istringstream row{std::string(line(bytes))};
            row.imbue(std::locale::classic());
            std::array<double, 6> m;
            std::string matrix, glyph, paint, extra;
            if (!(row >> m[0] >> m[1] >> m[2] >> m[3] >> m[4] >> m[5] >> matrix >> glyph >> paint) ||
                row >> extra || matrix != "Tm" || paint != "Tj" || glyph != '<' + hex(static_cast<int>(i + 1), 2) + '>' ||
                !std::all_of(m.begin(), m.end(), [](double value) { return std::isfinite(value) && std::abs(value) <= 125000; }) ||
                !((m[0] != 0 && m[3] != 0 && m[1] == 0 && m[2] == 0) ||
                  (m[1] != 0 && m[2] != 0 && m[0] == 0 && m[3] == 0))) throw Code::preservation;
            auto& word = words[i];
            word.bounds = {
                m[4] + std::min(0.0, m[0]) + std::min(0.0, m[2]),
                m[5] + std::min(0.0, m[1]) + std::min(0.0, m[3]),
                std::abs(m[0]) + std::abs(m[2]), std::abs(m[1]) + std::abs(m[3])
            };
            if (result.words.size() >= max_ocr_words) throw Code::size_limit;
            result.words.push_back(std::move(word));
        }
    }
    if (result.words.empty()) throw Code::preservation;
    return result;
}

std::string unicode_hex(std::span<const int> units)
{
    std::string result;
    for (size_t i = 0; i < units.size(); ++i) {
        int unit = units[i];
        if (unit < 32 || (unit >= 127 && unit <= 159) || unit > 65533 ||
            (unit >= 0xdc00 && unit <= 0xdfff)) throw Code::invalid_request;
        result += hex(unit, 4);
        if (unit >= 0xd800 && unit <= 0xdbff) {
            if (++i >= units.size() || units[i] < 0xdc00 || units[i] > 0xdfff) throw Code::invalid_request;
            result += hex(units[i], 4);
        }
    }
    return result;
}
}
