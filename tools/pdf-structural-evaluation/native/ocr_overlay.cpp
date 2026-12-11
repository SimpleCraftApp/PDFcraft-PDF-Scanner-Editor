#include "ocr_overlay.h"
#include "page_coordinates.h"

#include <qpdf/Buffer.hh>
#include <qpdf/Pipeline.hh>
#include <qpdf/QPDF.hh>

#include <algorithm>
#include <array>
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

std::vector<Obj> original_streams(QPDFPageObjectHelper& page)
{
    auto streams = page.getPageContents();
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
    page.parsePageContents(&check);
    return streams;
}

Obj word_font(QPDF& pdf, std::span<const Word> words)
{
    std::ostringstream cmap;
    cmap << "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
         << "/CIDSystemInfo << /Registry (PDFcraft) /Ordering (Unicode) /Supplement 0 >> def\n"
         << "/CMapName /PDFcraftOCRUnicode def\n/CMapType 2 def\n"
         << "1 begincodespacerange\n<00> <FF>\nendcodespacerange\n";
    auto encoding = Obj::newDictionary();
    auto differences = Obj::newArray();
    differences.appendItem(Obj::newInteger(1));
    auto charprocs = Obj::newDictionary();
    auto widths = Obj::newArray();
    auto empty_glyph = pdf.newStream("1000 0 0 0 1000 1000 d1\n");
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
    cmap << "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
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
}
