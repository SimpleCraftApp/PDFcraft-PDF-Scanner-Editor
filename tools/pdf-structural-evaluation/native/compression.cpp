#include "compression.h"
#include "jpeg_codec.h"

#include <qpdf/Pipeline.hh>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFCryptoImpl.hh>
#include <qpdf/QPDFCryptoProvider.hh>
#include <qpdf/QPDFWriter.hh>
#include <qpdf/QPDFXRefEntry.hh>
#include <zlib.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>
#include <map>
#include <optional>
#include <set>

namespace structural {
namespace {
using Object = QPDFObjectHandle;
constexpr size_t mb = 1024 * 1024;
constexpr size_t content_limit = 2 * mb;
constexpr size_t max_replacements = 48 * mb;
constexpr size_t max_pixels = 12'000'000;
constexpr int max_dimension = 8192;
constexpr int flag_streams = 1, flag_objects = 2, flag_duplicates = 4, flag_flate = 8;

class Sink : public Pipeline {
  public:
    explicit Sink(size_t limit, bool retain = false, std::shared_ptr<QPDFCryptoImpl> hash = {}) :
        Pipeline("bounded compression input", nullptr), limit(limit), retain(retain), hash(std::move(hash)) {}
    void write(const unsigned char* data, size_t n) override
    {
        if (n > limit - size) throw Code::size_limit;
        size += n;
        if (retain) bytes.insert(bytes.end(), data, data + n);
        if (hash) hash->SHA2_update(data, n);
    }
    void finish() override {}
    size_t size = 0;
    std::vector<unsigned char> bytes;
  private:
    size_t limit;
    bool retain;
    std::shared_ptr<QPDFCryptoImpl> hash;
};

bool pipe(Object stream, Sink& output, qpdf_stream_decode_level_e level)
{
    bool filtering = false;
    return stream.pipeStreamData(&output, &filtering, 0, level, true, false);
}

std::vector<unsigned char> raw(Object image, size_t limit = 32 * mb)
{
    Sink output(limit, true);
    if (!pipe(image, output, qpdf_dl_none)) throw Code::damaged;
    return std::move(output.bytes);
}

size_t length(Object stream)
{
    auto value = stream.getDict().getKey("/Length");
    if (!value.isInteger()) return 0;
    auto n = value.getIntValue();
    return n > 0 && n <= static_cast<long long>(max_bytes) ? static_cast<size_t>(n) : 0;
}

struct Matrix {
    double a = 1, b = 0, c = 0, d = 1, e = 0, f = 0;
    Matrix then(Matrix next) const
    {
        return {a*next.a+c*next.b, b*next.a+d*next.b, a*next.c+c*next.d,
            b*next.c+d*next.d, a*next.e+c*next.f+e, b*next.e+d*next.f+f};
    }
    bool valid() const
    {
        for (double x : {a,b,c,d,e,f})
            if (!std::isfinite(x) || std::abs(x) > 1e8) return false;
        return std::abs(a*d-b*c) > 1e-10;
    }
};

std::optional<Matrix> matrix(const std::vector<Object>& values)
{
    if (values.size() != 6) return {};
    std::array<double,6> n{};
    for (size_t i = 0; i < n.size(); ++i) {
        auto value = values[i];
        if (!value.isNumber()) return {};
        n[i] = value.getNumericValue();
    }
    Matrix transform{n[0],n[1],n[2],n[3],n[4],n[5]};
    return transform.valid() ? std::optional<Matrix>(transform) : std::nullopt;
}

struct Slot {
    Object dictionary;
    std::string name;
};
struct Use {
    Object stream;
    double inches_x = 0, inches_y = 0;
    std::vector<Slot> slots;
};

struct Placement {
    std::map<QPDFObjGen, Use> used;
    std::set<QPDFObjGen> stack;
    bool safe = true;
    size_t visits = 0, decoded = 0;
    int graphics = 0;

    size_t guard(Object contents)
    {
        std::vector<Object> streams;
        if (contents.isNull()) return 0;
        if (contents.isStream()) streams.push_back(contents);
        else if (contents.isArray() && contents.getArrayNItems() <= 128) streams = contents.getArrayAsVector();
        else throw Code::preservation;
        size_t sum = 0;
        for (auto item : streams) {
            if (!item.isStream()) throw Code::damaged;
            Sink output(content_limit - sum);
            if (!pipe(item, output, qpdf_dl_generalized)) throw Code::preservation;
            sum += output.size;
        }
        if (sum > 64 * mb - decoded) throw Code::size_limit;
        decoded += sum;
        return sum;
    }

    struct Reader final : Object::ParserCallbacks {
        Placement& owner;
        Object resources;
        Matrix ctm;
        size_t depth;
        std::vector<Object> args;
        std::vector<Matrix> saved;

        Reader(Placement& owner, Object resources, Matrix matrix, size_t depth) :
            owner(owner), resources(resources), ctm(matrix), depth(depth) {}
        void contentSize(size_t n) override { if (n > content_limit) throw Code::size_limit; }
        void handleEOF() override { if (!saved.empty() || !args.empty()) owner.safe = false; }
        void handleObject(Object token) override
        {
            if (++owner.visits > 1'200'000) throw Code::size_limit;
            if (!token.isOperator()) {
                if (token.isInlineImage()) owner.graphics |= 4;
                else if (args.size() >= 16) throw Code::preservation;
                else args.push_back(token);
                return;
            }
            const auto op = token.getOperatorValue();
            if (op == "q") {
                if (saved.size() >= 48 || !args.empty()) throw Code::preservation;
                saved.push_back(ctm);
            } else if (op == "Q") {
                if (saved.empty() || !args.empty()) throw Code::preservation;
                ctm = saved.back();
                saved.pop_back();
            } else if (op == "cm") {
                auto transform = matrix(args);
                if (!transform) throw Code::preservation;
                ctm = ctm.then(*transform);
                if (!ctm.valid()) throw Code::preservation;
            } else if (op == "Do") {
                if (args.size() != 1 || !args[0].isName()) throw Code::preservation;
                auto xobjects = resources.getKeyIfDict("/XObject");
                const auto name = args[0].getName();
                auto stream = xobjects.getKeyIfDict(name);
                owner.xobject(stream, resources, xobjects, name, ctm, depth);
            } else if (op == "Tj" || op == "TJ" || op == "'" || op == "\"") owner.graphics |= 1;
            else if (op == "re" || op == "l" || op == "c" || op == "sh") owner.graphics |= 2;
            else if (op == "BI" || op == "ID" || op == "EI") owner.graphics |= 4;
            args.clear();
        }
    };

    void resources_safe(Object resources)
    {
        if (resources.isNull()) return;
        if (!resources.isDictionary()) throw Code::preservation;
        auto colors = resources.getKey("/ColorSpace");
        for (const auto* key : {"/DefaultGray", "/DefaultRGB", "/DefaultCMYK"})
            if (!colors.getKeyIfDict(key).isNull()) safe = false;
        // Transparency, patterns and Type 3 fonts may invoke the same image through an
        // additional graphics context. Their references are preserved.
        if (!resources.getKey("/Pattern").isNull() || !resources.getKey("/ExtGState").isNull()) safe = false;
    }

    void xobject(Object stream, Object resources, Object dictionary, const std::string& name, Matrix ctm, size_t depth)
    {
        if (!stream.isStream() || !stream.isIndirect()) throw Code::preservation;
        auto dict = stream.getDict();
        if (dict.getKey("/Subtype").isNameAndEquals("/Image")) {
            if (used.size() >= 10'000) throw Code::size_limit;
            auto [it, fresh] = used.try_emplace(stream.getObjGen(), Use{stream});
            auto& item = it->second;
            // The diagonal can only increase the required sampling rate under shear.
            const auto ux = std::hypot(ctm.a, ctm.b);
            const auto uy = std::hypot(ctm.c, ctm.d);
            const auto shear = std::abs(ctm.a*ctm.c + ctm.b*ctm.d) / (ux * uy);
            if (!(ux > 0 && uy > 0) || shear > .98) { safe = false; return; }
            const auto inflation = std::sqrt(1 + shear);
            item.inches_x = std::max(item.inches_x, ux * inflation / 72);
            item.inches_y = std::max(item.inches_y, uy * inflation / 72);
            if (std::none_of(item.slots.begin(), item.slots.end(), [&](const Slot& slot) {
                return slot.name == name && slot.dictionary.isSameObjectAs(dictionary);
            })) {
                if (item.slots.size() >= 256) throw Code::size_limit;
                item.slots.push_back({dictionary, name});
            }
            return;
        }
        if (!dict.getKey("/Subtype").isNameAndEquals("/Form") || depth >= 12 ||
            !stack.insert(stream.getObjGen()).second) throw Code::preservation;
        if (!dict.getKey("/Group").isNull() || !dict.getKey("/Ref").isNull()) safe = false;
        auto form_matrix = dict.getKey("/Matrix");
        if (!form_matrix.isNull()) {
            if (!form_matrix.isArray() || form_matrix.getArrayNItems() != 6) throw Code::preservation;
            auto value = matrix(form_matrix.getArrayAsVector());
            if (!value) throw Code::preservation;
            ctm = ctm.then(*value);
            if (!ctm.valid()) throw Code::preservation;
        }
        auto local = dict.getKey("/Resources");
        if (!local.isNull()) resources = local;
        resources_safe(resources);
        guard(stream);
        Reader parser(*this, resources, ctm, depth + 1);
        stream.parseAsContents(&parser);
        stack.erase(stream.getObjGen());
    }

    void read(std::vector<QPDFPageObjectHelper>& pages)
    {
        try {
            for (auto& page : pages) {
                auto resource = page.getAttribute("/Resources", false);
                auto obj = page.getObjectHandle();
                if (!obj.getKey("/Group").isNull() || !obj.getKey("/VP").isNull()) safe = false;
                auto unit = page.getAttribute("/UserUnit", false);
                if (!unit.isNull() && (!unit.isNumber() || unit.getNumericValue() < .01 || unit.getNumericValue() > 75))
                    throw Code::preservation;
                const auto points = unit.isNull() ? 1.0 : unit.getNumericValue();
                resources_safe(resource);
                guard(obj.getKey("/Contents"));
                Reader parser(*this, resource, {points,0,0,points,0,0}, 0);
                page.parseContents(&parser);
            }
        } catch (Code error) {
            if (error != Code::preservation && error != Code::size_limit) throw;
            safe = false;
        }
    }
};

// Count all incoming references. An eligible image's only references must be the exact
// XObject dictionary slots reached through page and form placement.
std::map<QPDFObjGen,size_t> image_references(QPDF& pdf, const std::map<QPDFObjGen, Use>& used)
{
    std::map<QPDFObjGen,size_t> counts;
    size_t nodes = 0;
    auto follow = [&](auto&& self, Object value, int depth, bool root) -> void {
        if (++nodes > 900'000 || depth > 24) throw Code::size_limit;
        if (!root && value.isIndirect()) {
            auto id = value.getObjGen();
            if (used.contains(id)) counts[id]++;
            return;
        }
        if (value.isStream()) value = value.getDict();
        if (value.isDictionary()) {
            for (const auto& key : value.getKeys()) self(self, value.getKey(key), depth + 1, false);
        } else if (value.isArray()) {
            if (value.getArrayNItems() > 100'000) throw Code::size_limit;
            for (int i = 0; i < value.getArrayNItems(); i++) self(self, value.getArrayItem(i), depth + 1, false);
        }
    };
    for (auto object : pdf.getAllObjects()) follow(follow, object, 0, true);
    return counts;
}

struct ImageSpec { int w, h, channels; bool jpeg, flate; };

std::optional<ImageSpec> spec(Object stream)
{
    auto d = stream.getDict();
    static const std::set<std::string> keys{
        "/Type", "/Subtype", "/Width", "/Height", "/ColorSpace", "/BitsPerComponent",
        "/Filter", "/Length", "/Interpolate"};
    for (const auto& key : d.getKeys()) if (!keys.contains(key) && !d.getKey(key).isNull()) return {};
    auto w = d.getKey("/Width"), h = d.getKey("/Height"), b = d.getKey("/BitsPerComponent");
    if (!w.isInteger() || !h.isInteger() || !b.isInteger() || b.getIntValue() != 8) return {};
    auto x = w.getIntValue(), y = h.getIntValue();
    if (x < 1 || y < 1 || x > max_dimension || y > max_dimension || x*y > max_pixels) return {};
    auto colors = d.getKey("/ColorSpace");
    const int n = colors.isNameAndEquals("/DeviceRGB") ? 3 : colors.isNameAndEquals("/DeviceGray") ? 1 : 0;
    auto filter = d.getKey("/Filter");
    const bool jpeg = filter.isNameAndEquals("/DCTDecode"), flate = filter.isNameAndEquals("/FlateDecode");
    if (!n || (!jpeg && !flate && !filter.isNull())) return {};
    return ImageSpec{static_cast<int>(x), static_cast<int>(y), n, jpeg, flate};
}

std::vector<unsigned char> unflate(const std::vector<unsigned char>& input, size_t maximum, bool exact)
{
    if (!maximum || input.empty() || input.size() > 32 * mb || maximum > 36 * mb) return {};
    std::vector<unsigned char> output(maximum);
    uLongf size = static_cast<uLongf>(maximum);
    uLong bytes = static_cast<uLong>(input.size());
    if (uncompress2(output.data(), &size, input.data(), &bytes) != Z_OK ||
        bytes != input.size() || (exact && size != maximum)) return {};
    output.resize(size);
    return output;
}

std::vector<unsigned char> deflate(const std::vector<unsigned char>& pixels, size_t capacity)
{
    std::vector<unsigned char> output(capacity);
    uLongf bytes = static_cast<uLongf>(capacity);
    if (compress2(output.data(), &bytes, pixels.data(), static_cast<uLong>(pixels.size()), Z_BEST_COMPRESSION) != Z_OK)
        return {};
    output.resize(bytes);
    return output;
}

std::vector<unsigned char> resample(const std::vector<unsigned char>& input, ImageSpec source, int width, int height, int channels)
{
    std::vector<unsigned char> result(static_cast<size_t>(width)*height*channels);
    for (int y = 0; y < height; ++y) {
        const int top = y * source.h / height, bottom = (y+1)*source.h / height;
        for (int x = 0; x < width; ++x) {
            const int left = x * source.w / width, right = (x+1)*source.w / width;
            std::array<unsigned int, 3> sums{};
            const auto count = static_cast<unsigned>((bottom-top)*(right-left));
            for (int j = top; j < bottom; ++j) for (int i = left; i < right; ++i) {
                const auto* px = input.data() + (static_cast<size_t>(j)*source.w+i)*source.channels;
                if (channels == 1 && source.channels == 3) sums[0] += (77*px[0]+150*px[1]+29*px[2]) >> 8;
                else for (int channel = 0; channel < channels; ++channel) sums[channel] += px[channel];
            }
            for (int channel = 0; channel < channels; ++channel)
                result[(static_cast<size_t>(y)*width+x)*channels+channel] =
                    static_cast<unsigned char>((sums[channel] + count/2) / count);
        }
    }
    return result;
}

std::vector<unsigned char> binary(const std::vector<unsigned char>& gray, int w, int h)
{
    // Same 8x8 local high-percentile paper estimate as the scanner's text enhancement.
    std::array<int,64> background{};
    for (int by = 0; by < 8; ++by) for (int bx = 0; bx < 8; ++bx) {
        std::array<int,16> bins{};
        int count = 0;
        for (int y = by*h/8; y < (by+1)*h/8; y += 3) for (int x = bx*w/8; x < (bx+1)*w/8; x += 3) {
            bins[gray[static_cast<size_t>(y)*w+x] >> 4]++;
            ++count;
        }
        int mass = 0, bin = 0;
        for (; bin < 15; ++bin) {
            mass += bins[bin];
            if (mass * 4 >= 3 * count) break;
        }
        background[by*8+bx] = bin * 16 + 8;
    }
    const int stride = (w+7)/8;
    std::vector<unsigned char> bits(static_cast<size_t>(stride)*h);
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) {
        const double a = std::clamp(x * 8.0 / w - .5, 0.0, 7.0), b = std::clamp(y * 8.0 / h - .5, 0.0, 7.0);
        const int i = static_cast<int>(a), j = static_cast<int>(b);
        const int u = std::min(7,i+1), v = std::min(7,j+1);
        const double top = std::lerp(background[j*8+i], background[j*8+u], a-i);
        const double bottom = std::lerp(background[v*8+i], background[v*8+u], a-i);
        const auto threshold = std::clamp(std::lerp(top,bottom,b-j)-34, 75.0, 221.0);
        if (gray[static_cast<size_t>(y)*w+x] >= threshold)
            bits[static_cast<size_t>(y)*stride+x/8] |= static_cast<unsigned char>(128 >> (x%8));
    }
    return bits;
}

size_t image_optimize(Use& use, Compression options, size_t budget)
{
    auto image = use.stream;
    const auto known = spec(image);
    const auto bytes = length(image);
    if (!known || bytes < 2048 || bytes > 32*mb || budget < 128 || use.inches_x <= 0 || use.inches_y <= 0) return 0;
    const auto s = *known;
    if ((s.w < 320 || s.h < 320) && options.tone == 0) return 0;
    const double scale = std::min(1.0, std::max(options.dpi*use.inches_x/s.w, options.dpi*use.inches_y/s.h));
    const int w = std::clamp(static_cast<int>(std::ceil(s.w*scale)), 1, s.w);
    const int h = std::clamp(static_cast<int>(std::ceil(s.h*scale)), 1, s.h);
    if (w < 16 || h < 16) return 0;
    // A small image or a high quality image already at target resolution is left alone.
    if (s.jpeg && scale > .97 && options.tone == 0 && options.quality >= 90) return 0;
    const auto source = raw(image);
    if (source.size() != bytes) return 0;
    const auto expected = static_cast<size_t>(s.w)*s.h*s.channels;
    std::vector<unsigned char> pixels;
    if (s.jpeg) {
        pixels.resize(expected);
        if (!pdfcraft_decode_jpeg(source.data(), source.size(), s.w, s.h, s.channels, pixels.data())) return 0;
    } else if (s.flate) pixels = unflate(source, expected, true);
    else pixels = source;
    if (pixels.size() != expected) return 0;
    const int n = options.tone == 0 ? s.channels : 1;
    auto scaled = (w == s.w && h == s.h && n == s.channels) ? std::move(pixels) : resample(pixels, s, w, h, n);
    const auto capacity = std::min({budget, bytes - std::max<size_t>(128, bytes / 50), 32*mb});
    std::vector<unsigned char> encoded;
    if (options.tone == 2) encoded = deflate(binary(scaled, w, h), capacity);
    else {
        encoded.resize(capacity);
        const auto size = pdfcraft_encode_jpeg(scaled.data(), w, h, n, options.quality, encoded.data(), capacity);
        encoded.resize(size);
    }
    if (encoded.empty()) return 0;
    auto dict = image.getDict();
    dict.replaceKey("/Width", Object::newInteger(w));
    dict.replaceKey("/Height", Object::newInteger(h));
    dict.replaceKey("/BitsPerComponent", Object::newInteger(options.tone == 2 ? 1 : 8));
    dict.replaceKey("/ColorSpace", Object::newName(n == 1 ? "/DeviceGray" : "/DeviceRGB"));
    image.replaceStreamData(std::string(reinterpret_cast<char*>(encoded.data()), encoded.size()),
        Object::newName(options.tone == 2 ? "/FlateDecode" : "/DCTDecode"), Object::newNull());
    image.setFilterOnWrite(false);
    return encoded.size();
}

std::string hash(const std::vector<unsigned char>& data)
{
    auto digest = QPDFCryptoProvider::getImpl();
    digest->SHA2_init(256);
    if (!data.empty()) digest->SHA2_update(data.data(), data.size());
    digest->SHA2_finalize();
    return digest->SHA2_digest();
}
}

Compression compression_request(std::span<const int> values)
{
    if (values.size() != 4) throw Code::invalid_request;
    const auto dpi = values[0], quality = values[1], tone = values[2], flags = values[3];
    if (flags < 0 || flags > 15 || tone < 0 || tone > 2 || (dpi == 0 ? quality != 0 || tone != 0 :
        dpi < 72 || dpi > 600 || quality < 35 || quality > 98)) throw Code::invalid_request;
    return {dpi,quality,tone,flags};
}

void compression_info(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, Result& result)
{
    if (pdf.getObjectCount() > 120'000) throw Code::size_limit;
    size_t total = 0;
    for (auto obj : pdf.getAllObjects())
        if (obj.isStream() && obj.getDict().getKey("/Subtype").isNameAndEquals("/Image")) {
            if (result.images >= 10'000) throw Code::size_limit;
            result.images++;
            total += length(obj);
        }
    result.image_kib = static_cast<int>(std::min<size_t>(total / 1024, max_bytes / 1024));
    auto version = pdf.getPDFVersion();
    if (version.size() == 3 && version[0] >= '0' && version[0] <= '9' &&
        version[2] >= '0' && version[2] <= '9') result.pdf_version = 10*(version[0]-'0') + version[2]-'0';
    for (auto const& pair : pdf.getXRefTable()) {
        if (pair.second.getType() == 2) { result.graphics |= 8; break; }
    }
    Placement placement;
    placement.read(pages);
    result.graphics |= placement.graphics;
    if (!placement.safe) result.graphics |= 16;
    for (auto& entry : placement.used) {
        auto d = entry.second.stream.getDict();
        if (d.getKey("/ColorSpace").isNameAndEquals("/DeviceRGB")) result.graphics |= 32;
        if (d.getKey("/ColorSpace").isNameAndEquals("/DeviceGray")) result.graphics |= 64;
        if (d.getKey("/Filter").isNameAndEquals("/DCTDecode")) result.graphics |= 128;
        if (d.getKey("/Filter").isNameAndEquals("/FlateDecode")) result.graphics |= 256;
        if (!spec(entry.second.stream)) result.graphics |= 512;
    }
}

void extract_images(std::vector<QPDFPageObjectHelper>& pages, std::span<const int> settings, FILE* output, Result& result)
{
    if (settings.size() < 4 || settings.size() > 514 || settings[0] < 1 || settings[0] > 4096 ||
        (settings[1] != 0 && settings[1] != 1)) throw Code::invalid_request;
    constexpr size_t budget = 96 * mb;
    size_t total = 0;
    std::set<int> visited;
    std::set<std::string> exported;
    auto write_number = [&](unsigned value) {
        const unsigned char bytes[] = {static_cast<unsigned char>(value >> 24), static_cast<unsigned char>(value >> 16),
            static_cast<unsigned char>(value >> 8), static_cast<unsigned char>(value)};
        if (std::fwrite(bytes, 1, sizeof(bytes), output) != sizeof(bytes)) throw Code::output;
    };
    write_number(0x50444349); // PDCI, followed by bounded image records.
    for (size_t i = 2; i < settings.size(); i += 2) {
        const int index = settings[i];
        if (index < 0 || static_cast<size_t>(index) >= pages.size() || settings[i + 1] != 0 ||
            !visited.insert(index).second) throw Code::invalid_request;
        std::vector<QPDFPageObjectHelper> selected{pages[index]};
        Placement placement;
        placement.read(selected);
        if (!placement.safe) { ++result.skipped; continue; }
        for (auto& [id, use] : placement.used) {
            const auto s = spec(use.stream);
            const auto size = length(use.stream);
            if (!s || !s->jpeg || std::min(s->w,s->h) < settings[0] || size < 4 || size > 16 * mb) {
                ++result.skipped;
                continue;
            }
            auto bytes = raw(use.stream,16 * mb);
            if (bytes.size() != size || bytes[bytes.size()-2] != 0xff || bytes.back() != 0xd9) { ++result.skipped; continue; }
            if (settings[1] && !exported.insert(hash(bytes)).second) { ++result.deduplicated; continue; }
            // Decode the whole narrow JPEG profile before treating its stream as a standalone file.
            std::vector<unsigned char> pixels(static_cast<size_t>(s->w) * s->h * s->channels);
            if (!pdfcraft_decode_jpeg(bytes.data(), bytes.size(), s->w, s->h, s->channels, pixels.data())) {
                ++result.skipped;
                continue;
            }
            if (result.images >= 32 || size > budget - total) throw Code::size_limit;
            write_number(static_cast<unsigned>(size));
            write_number(static_cast<unsigned>(index));
            write_number(static_cast<unsigned>(s->w));
            write_number(static_cast<unsigned>(s->h));
            if (std::fwrite(bytes.data(), 1, bytes.size(), output) != bytes.size()) throw Code::output;
            total += bytes.size();
            ++result.images;
        }
    }
    write_number(0);
    if (std::fflush(output)) throw Code::output;
    result.image_kib = static_cast<int>((total + 1023) / 1024);
}

void optimize(QPDF& pdf, std::vector<QPDFPageObjectHelper>& pages, Compression options, Result& result)
{
    if (pdf.getObjectCount() > 120'000) throw Code::size_limit;
    size_t remaining = max_replacements;
    const bool simple = !(result.features & (complex_catalog | page_annotations));
    Placement placement;
    if (simple && (options.lossy() || options.flags & flag_duplicates)) placement.read(pages);
    std::map<QPDFObjGen,size_t> references;
    if (simple && placement.safe && !placement.used.empty()) {
        try { references = image_references(pdf, placement.used); }
        catch (Code error) { if (error != Code::size_limit) throw; placement.safe = false; }
    }
    if (options.lossy() && !simple) throw Code::preservation;
    // Exact dictionary and byte equivalence, with no unseen image references.
    std::map<std::pair<std::string,std::string>, Object> canonical;
    if (simple && placement.safe) for (auto& [id,use] : placement.used) {
        if (references[id] != use.slots.size()) { ++result.skipped; continue; }
        const auto bytes = length(use.stream);
        if ((options.flags & flag_duplicates) && spec(use.stream) && bytes >= 128 && bytes <= 8*mb && canonical.size() < 192) {
            auto data = raw(use.stream,8*mb);
            auto d = use.stream.getDict().shallowCopy();
            d.removeKey("/Length");
            auto key = std::make_pair(d.unparse(),hash(data));
            if (auto existing = canonical.find(key); existing != canonical.end() && raw(existing->second,8*mb) == data) {
                // Combine physical sizes before deciding a shared image's target DPI.
                auto& first = placement.used.at(existing->second.getObjGen());
                first.inches_x = std::max(first.inches_x,use.inches_x);
                first.inches_y = std::max(first.inches_y,use.inches_y);
                for (auto& slot : use.slots) slot.dictionary.replaceKey(slot.name, existing->second);
                ++result.deduplicated;
                continue;
            }
            canonical.emplace(std::move(key),use.stream);
        }
        use.slots.clear(); // Mark the canonical replacement as authorised after exact ref checks.
    }
    if (options.lossy()) {
        size_t processed = 0;
        for (auto& [id,use] : placement.used) {
            if (!placement.safe || !use.slots.empty()) { if (!placement.safe) ++result.skipped; continue; }
            if (++processed > 96 || remaining < 2048) { ++result.skipped; continue; }
            const auto updated = image_optimize(use, options, remaining);
            if (updated) { remaining -= updated; ++result.optimized; }
            else ++result.skipped;
        }
        if (!placement.safe) result.graphics |= 16;
    }
    if (options.flags & flag_flate) {
        for (auto stream : pdf.getAllObjects()) {
            if (remaining < 2048 || result.recompressed >= 128) break;
            if (!stream.isStream() || !stream.getFilterOnWrite()) continue;
            auto dict = stream.getDict();
            const auto n = length(stream);
            if (n < 4096 || n > mb || !dict.getKey("/Filter").isNameAndEquals("/FlateDecode") ||
                !dict.getKey("/DecodeParms").isNull() || dict.getKey("/Type").isNameAndEquals("/Metadata")) continue;
            auto decoded = unflate(raw(stream,mb),4*mb,false);
            if (decoded.empty()) continue;
            auto encoded = deflate(decoded,std::min(remaining,n-128));
            if (encoded.empty()) continue;
            remaining -= encoded.size();
            stream.replaceStreamData(std::string(reinterpret_cast<char*>(encoded.data()), encoded.size()),
                Object::newName("/FlateDecode"), Object::newNull());
            stream.setFilterOnWrite(false);
            ++result.recompressed;
        }
    }
}

void compression_writer(QPDFWriter& writer, Compression options)
{
    writer.setCompressStreams((options.flags & flag_streams) != 0);
    writer.setDecodeLevel(qpdf_dl_none);
    writer.setObjectStreamMode(options.flags & flag_objects ? qpdf_o_generate : qpdf_o_preserve);
}

std::vector<std::string> page_content_digests(std::vector<QPDFPageObjectHelper>& pages)
{
    std::vector<std::string> result;
    size_t total = 0;
    for (auto& page : pages) {
        auto digest = QPDFCryptoProvider::getImpl();
        digest->SHA2_init(256);
        auto contents = page.getObjectHandle().getKey("/Contents");
        std::vector<Object> streams;
        if (contents.isStream()) streams.push_back(contents);
        else if (contents.isArray() && contents.getArrayNItems() <= 128) streams = contents.getArrayAsVector();
        else if (!contents.isNull()) throw Code::preservation;
        for (auto stream : streams) {
            if (!stream.isStream() || total > 64*mb) throw Code::preservation;
            Sink output(std::min(content_limit,64*mb-total), false, digest);
            if (!pipe(stream,output,qpdf_dl_generalized)) throw Code::preservation;
            total += output.size;
            const unsigned char separator = 0;
            digest->SHA2_update(&separator,1);
        }
        digest->SHA2_finalize();
        result.push_back(digest->SHA2_digest());
    }
    return result;
}
}
