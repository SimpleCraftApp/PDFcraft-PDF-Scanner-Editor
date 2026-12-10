#include "structural.h"

#include <qpdf/Pipeline.hh>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFExc.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>
#include <qpdf/QPDFPageObjectHelper.hh>
#include <qpdf/QPDFWriter.hh>

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <memory>
#include <set>
#include <vector>
#ifdef __ANDROID__
#include <sys/statvfs.h>
#endif

namespace structural {
namespace {
using Clock = std::chrono::steady_clock;

int elapsed(Clock::time_point start)
{
    return static_cast<int>(std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - start).count());
}

class BoundedFile : public Pipeline {
  public:
    explicit BoundedFile(FILE* file) : Pipeline("bounded output", nullptr), file(file) {}
    void write(const unsigned char* data, size_t length) override
    {
        if (length > max_bytes - written) throw Code::size_limit;
#ifdef __ANDROID__
        if (written >= next_check) {
            struct statvfs space{};
            constexpr std::uint64_t reserve = 64ULL * 1024 * 1024;
            if (fstatvfs(fileno(file), &space) != 0 || space.f_frsize == 0 ||
                space.f_bavail <= (reserve + length) / space.f_frsize) throw Code::output;
            next_check = written + 1024 * 1024;
        }
#endif
        if (std::fwrite(data, 1, length, file) != length) throw Code::output;
        written += length;
    }

    void finish() override
    {
        if (std::fflush(file) != 0) throw Code::output;
    }

  private:
    FILE* file;
    std::uint64_t written = 0;
#ifdef __ANDROID__
    std::uint64_t next_check = 0;
#endif
};

void open_pdf(QPDF& pdf, FILE* file, const char* password)
{
    if (std::fseek(file, 0, SEEK_SET) != 0) throw Code::source;
    pdf.setSuppressWarnings(true);
    pdf.setAttemptRecovery(false);
    pdf.setMaxWarnings(20);
    pdf.processFile("descriptor", file, false, password);
    if (pdf.anyWarnings()) throw Code::warnings;
}

bool signed_fields(QPDFObjectHandle root)
{
    if (!root.getKey("/Perms").isNull()) return true;
    auto acro = root.getKey("/AcroForm");
    if (acro.isNull()) return false;
    if (!acro.isDictionary()) throw Code::damaged;
    auto flags = acro.getKey("/SigFlags");
    if (flags.isInteger() && flags.getIntValue() != 0) return true;
    auto fields = acro.getKey("/Fields");
    if (fields.isNull()) return false;
    std::vector<QPDFObjectHandle> pending;
    std::set<QPDFObjGen> seen;
    auto push = [&](QPDFObjectHandle array) {
        if (!array.isArray() || array.getArrayNItems() > max_pages - static_cast<int>(pending.size()))
            throw Code::preservation;
        for (int i = 0; i < array.getArrayNItems(); ++i) pending.push_back(array.getArrayItem(i));
    };
    push(fields);
    int visits = 0;
    while (!pending.empty()) {
        if (++visits > max_pages) throw Code::preservation;
        auto field = pending.back();
        pending.pop_back();
        if (!field.isDictionary()) throw Code::preservation;
        if (field.isIndirect() && !seen.insert(field.getObjGen()).second) throw Code::preservation;
        auto value = field.getKey("/V");
        if (field.getKey("/FT").isNameAndEquals("/Sig") ||
            (value.isDictionary() && (!value.getKey("/ByteRange").isNull() || value.getKey("/Type").isNameAndEquals("/Sig"))))
            return true;
        auto kids = field.getKey("/Kids");
        if (!kids.isNull()) push(kids);
    }
    return false;
}

bool complex(QPDFObjectHandle root)
{
    for (const auto& key : root.getKeys()) {
        if (key == "/Type" || key == "/Pages" || key == "/Version") continue;
        if (key == "/PageMode" && root.getKey(key).isNameAndEquals("/UseNone")) continue;
        if (!root.getKey(key).isNull()) return true;
    }
    return false;
}

struct PageShape {
    std::array<double, 4> media;
    std::array<double, 4> crop;
    int angle;
    bool operator==(const PageShape&) const = default;
};

std::array<double, 4> rectangle(QPDFObjectHandle box)
{
    if (!box.isArray() || box.getArrayNItems() != 4) throw Code::damaged;
    std::array<double, 4> values{};
    for (int i = 0; i < 4; ++i) {
        auto item = box.getArrayItem(i);
        if (!item.isNumber()) throw Code::damaged;
        values[i] = item.getNumericValue();
        if (!std::isfinite(values[i]) || std::abs(values[i]) > 1'000'000) throw Code::size_limit;
    }
    if (values[0] >= values[2] || values[1] >= values[3]) throw Code::damaged;
    return values;
}

PageShape shape(QPDFPageObjectHelper& page)
{
    auto rotate = page.getAttribute("/Rotate", false);
    if (!rotate.isNull() && !rotate.isInteger()) throw Code::damaged;
    auto angle = rotate.isNull() ? 0 : rotate.getIntValue() % 360;
    if (angle % 90 != 0) throw Code::damaged;
    return {rectangle(page.getMediaBox()), rectangle(page.getCropBox()), static_cast<int>((angle + 360) % 360)};
}

std::vector<QPDFPageObjectHelper> checked_pages(QPDF& pdf)
{
    auto root = pdf.getRoot();
    auto tree = root.getKey("/Pages");
    auto count = tree.getKey("/Count");
    if (!root.isDictionaryOfType("/Catalog") || !tree.isDictionaryOfType("/Pages") || !count.isInteger())
        throw Code::damaged;
    int64_t expected = count.getIntValue();
    if (expected < 1 || expected > max_pages) throw Code::size_limit;
    auto pages = QPDFPageDocumentHelper(pdf).getAllPages();
    if (pages.size() != static_cast<size_t>(expected)) throw Code::damaged;
    std::set<QPDFObjGen> seen;
    for (auto& page : pages) {
        auto obj = page.getObjectHandle();
        if (!obj.isIndirect() || !obj.isDictionaryOfType("/Page") || !seen.insert(obj.getObjGen()).second ||
            !obj.getKey("/Parent").isDictionaryOfType("/Pages"))
            throw Code::damaged;
        (void) shape(page);
    }
    if (pdf.anyWarnings()) throw Code::warnings;
    return pages;
}

Code convert(const QPDFExc& error)
{
    switch (error.getErrorCode()) {
    case qpdf_e_password: return Code::password;
    case qpdf_e_unsupported: return Code::unsupported_security;
    case qpdf_e_system: return Code::source;
    case qpdf_e_damaged_pdf:
    case qpdf_e_pages:
    case qpdf_e_object: return Code::damaged;
    default: return Code::internal;
    }
}
}

Result run(Mode mode, std::span<FILE* const> input, FILE* output,
    std::span<const int> pairs, int angle, const char* password) noexcept
{
    Result result;
    try {
        if (input.empty() || input.size() > max_inputs || pairs.size() % 2 != 0 ||
            pairs.size() > 2 * max_selections || (mode != Mode::select && input.size() != 1) ||
            (mode == Mode::inspect ? output || !pairs.empty() || angle : !output || pairs.empty()) ||
            (mode == Mode::rotate ? angle != 90 && angle != 180 && angle != 270 : angle != 0))
            throw Code::invalid_request;

        auto start = Clock::now();
        std::vector<std::unique_ptr<QPDF>> sources;
        std::vector<std::vector<QPDFPageObjectHelper>> pages;
        size_t opened_pages = 0;
        for (auto* file : input) {
            if (!file) throw Code::invalid_request;
            auto pdf = std::make_unique<QPDF>();
            open_pdf(*pdf, file, password);
            auto root = pdf->getRoot();
            auto pdf_pages = checked_pages(*pdf);
            opened_pages += pdf_pages.size();
            if (opened_pages > max_pages) throw Code::size_limit;
            if (pdf->isEncrypted()) result.features |= encrypted;
            if (signed_fields(root)) result.features |= has_signature;
            if (complex(root)) result.features |= complex_catalog;
            if (!root.getKey("/AcroForm").isNull()) result.features |= forms;
            if (!root.getKey("/Outlines").isNull()) result.features |= outlines;
            if (!root.getKey("/PageLabels").isNull() || !root.getKey("/Dests").isNull() ||
                !root.getKey("/Names").getKeyIfDict("/Dests").isNull()) result.features |= navigation;
            if (!root.getKey("/AF").isNull() || !root.getKey("/Names").getKeyIfDict("/EmbeddedFiles").isNull())
                result.features |= attachments;
            if (!root.getKey("/StructTreeRoot").isNull() || !root.getKey("/MarkInfo").isNull()) result.features |= tagged;
            if (std::any_of(pdf_pages.begin(), pdf_pages.end(), [](auto& page) {
                return !page.getObjectHandle().getKey("/Annots").isNull();
            })) result.features |= page_annotations;
            if (mode == Mode::inspect && !pdf->getTrailer().getKey("/Info").isNull())
                result.features |= metadata_omitted;
            if (pdf->anyWarnings()) throw Code::warnings;
            pages.push_back(std::move(pdf_pages));
            sources.push_back(std::move(pdf));
        }
        result.open_ms = elapsed(start);
        result.pages = static_cast<int>(opened_pages);
        if (mode == Mode::inspect) return result;
        if (result.features & has_signature) throw Code::signed_document;
        if (mode == Mode::select && (result.features & encrypted)) throw Code::unsupported_security;
        if (mode == Mode::select && (result.features & complex_catalog)) throw Code::preservation;

        QPDF selected;
        QPDF* destination = sources.front().get();
        QPDFPageDocumentHelper target(selected);
        if (mode == Mode::select) {
            selected.emptyPDF();
            destination = &selected;
            for (const auto& source : sources)
                if (!source->getTrailer().getKey("/Info").isNull()) result.features |= metadata_omitted;
        }
        std::set<int> rotations;
        std::vector<PageShape> expected_shapes;
        for (size_t i = 0; i < pairs.size(); i += 2) {
            int doc = pairs[i];
            int page = pairs[i + 1];
            if (doc < 0 || static_cast<size_t>(doc) >= pages.size() ||
                page < 0 || static_cast<size_t>(page) >= pages[doc].size()) throw Code::invalid_request;
            auto& item = pages[doc][page];
            if (mode == Mode::rotate) {
                if (!rotations.insert(page).second) throw Code::invalid_request;
                item.rotatePage(angle, true);
            } else {
                auto obj = item.getObjectHandle();
                if (!obj.getKey("/Annots").isNull() || !obj.getKey("/AA").isNull() ||
                    !obj.getKey("/StructParents").isNull() || !obj.getKey("/AF").isNull() ||
                    !obj.getKey("/Metadata").isNull() || !obj.getKey("/B").isNull())
                    throw Code::preservation;
                expected_shapes.push_back(shape(item));
                target.addPage(item, false);
            }
        }
        if (mode == Mode::rotate)
            for (auto& page : pages.front()) expected_shapes.push_back(shape(page));
        auto expected = static_cast<int>(expected_shapes.size());
        start = Clock::now();
        BoundedFile sink(output);
        QPDFWriter writer(*destination);
        writer.setOutputPipeline(&sink);
        writer.setStreamDataMode(qpdf_s_preserve);
        writer.setDecodeLevel(qpdf_dl_none);
        writer.setPreserveEncryption(true);
        for (auto& source : sources) writer.setMinimumPDFVersion(source->getPDFVersion(), source->getExtensionLevel());
        writer.write();
        sink.finish();
        for (const auto& source : sources)
            if (source->anyWarnings()) throw Code::warnings;
        if (destination->anyWarnings()) throw Code::warnings;
        result.write_ms = elapsed(start);

        start = Clock::now();
        try {
            QPDF verify;
            open_pdf(verify, output, password);
            auto verified = checked_pages(verify);
            if (static_cast<int>(verified.size()) != expected ||
                verify.isEncrypted() != bool(result.features & encrypted)) throw Code::invalid_output;
            for (int i = 0; i < expected; ++i)
                if (shape(verified[i]) != expected_shapes[i]) throw Code::invalid_output;
            if (verify.isEncrypted()) {
                auto encryption = [](QPDF& pdf) {
                    int r = 0, p = 0, v = 0;
                    QPDF::encryption_method_e stream{}, string{}, file{};
                    pdf.isEncrypted(r, p, v, stream, string, file);
                    return std::array<int, 6>{r, p, v, stream, string, file};
                };
                if (encryption(verify) != encryption(*sources.front())) throw Code::invalid_output;
            }
        } catch (const QPDFExc&) { throw Code::invalid_output; }
        result.validate_ms = elapsed(start);
        result.pages = expected;
    } catch (const QPDFExc& error) {
        result.code = convert(error);
    } catch (Code code) {
        result.code = code;
    } catch (const std::bad_alloc&) {
        result.code = Code::memory;
    } catch (...) {
        result.code = Code::internal;
    }
    return result;
}

void erase(char* text, size_t size) noexcept
{
    auto* bytes = static_cast<volatile char*>(text);
    for (size_t i = 0; i < size; ++i) bytes[i] = 0;
}
}
