#include "structural.h"
#include "compression.h"
#include "editing.h"
#include "ocr_overlay.h"
#include "content_edit.h"
#include <cstring>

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
#include <optional>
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

constexpr int min_visible = 12;
constexpr int max_side = 4000;

QPDFObjectHandle box(const std::array<double, 4>& values)
{
    return QPDFObjectHandle::newArray(QPDFObjectHandle::Rectangle(
        values[0], values[1], values[2], values[3]));
}

bool paper(int width, int height)
{
    return width >= min_visible && width <= max_side && height >= min_visible && height <= max_side;
}

QPDFPageObjectHelper blank_page(QPDF& pdf, int width, int height)
{
    if (!paper(width, height)) throw Code::invalid_request;
    auto page = QPDFObjectHandle::newDictionary();
    page.replaceKey("/Type", QPDFObjectHandle::newName("/Page"));
    page.replaceKey("/MediaBox", box({0, 0, double(width), double(height)}));
    page.replaceKey("/Resources", QPDFObjectHandle::newDictionary());
    return QPDFPageObjectHelper(pdf.makeIndirectObject(page));
}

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

void assemble_page(QPDF& pdf, QPDFPageObjectHelper& page, std::span<const int> edit)
{
    const int angle = edit[2], width = edit[7], height = edit[8], margin = edit[9], resize = edit[10];
    if (angle < 0 || angle > 270 || angle % 90 != 0 || resize < 0 || resize > 2 ||
        std::any_of(edit.begin() + 3, edit.begin() + 7, [](int value) { return value < 0 || value > max_side; }) ||
        (resize ? (edit[0] < 0 || !paper(width, height) || margin < 0 ||
            margin > (std::min(width, height) - min_visible) / 2)
            : margin != 0 || (edit[0] >= 0 && (width != 0 || height != 0))))
        throw Code::invalid_request;

    const bool crop = std::any_of(edit.begin() + 3, edit.begin() + 7, [](int i) { return i != 0; });
    if (angle != 0) page.rotatePage(angle, true);
    if (!crop && !resize) return;

    auto obj = page.getObjectHandle();
    // Auxiliary print geometry, viewports and non-default units need separate qualification.
    for (const auto* key : {"/UserUnit", "/BleedBox", "/TrimBox", "/ArtBox", "/VP", "/Measure", "/Trans", "/PresSteps"})
        if (!page.getAttribute(key, false).isNull()) throw Code::preservation;
    auto geometry = shape(page);
    auto visible = geometry.crop;
    if (visible[0] < geometry.media[0] || visible[1] < geometry.media[1] ||
        visible[2] > geometry.media[2] || visible[3] > geometry.media[3]) throw Code::preservation;
    // Read visual left/top/right/bottom as the original PDF's left/bottom/right/top.
    constexpr int order[4][4] = {{0, 3, 2, 1}, {1, 0, 3, 2}, {2, 1, 0, 3}, {3, 2, 1, 0}};
    for (size_t side = 0; side < visible.size(); ++side)
        visible[side] += (side < 2 ? 1 : -1) * edit[3 + order[geometry.angle / 90][side]];
    if (visible[2] - visible[0] < min_visible || visible[3] - visible[1] < min_visible)
        throw Code::invalid_request;
    if (crop) obj.replaceKey("/CropBox", box(visible));
    if (!resize) return;

    const bool rotated = geometry.angle % 180 != 0;
    const auto original_width = visible[rotated ? 3 : 2] - visible[rotated ? 1 : 0];
    const auto original_height = visible[rotated ? 2 : 3] - visible[rotated ? 0 : 1];
    if (resize == 1 && (original_width > width - 2 * margin || original_height > height - 2 * margin))
        throw Code::invalid_request;

    // The form streams the old page content at write time. Keep the original content dictionary
    // independent of the page whose content and resources are about to be replaced.
    QPDFPageObjectHelper original(pdf.makeIndirectObject(obj.shallowCopy()));
    auto form = original.getFormXObjectForPage();
    auto objects = QPDFObjectHandle::newDictionary();
    objects.replaceKey("/PageContent", form);
    auto resources = QPDFObjectHandle::newDictionary();
    resources.replaceKey("/XObject", objects);
    auto canvas = box({0, 0, double(width), double(height)});
    auto placement = page.placeFormXObject(form, "/PageContent",
        {double(margin), double(margin), double(width - margin), double(height - margin)},
        false, resize == 2, resize == 2);
    if (placement.empty()) throw Code::invalid_output;
    obj.replaceKey("/MediaBox", canvas);
    obj.replaceKey("/CropBox", canvas);
    obj.removeKey("/Rotate");
    obj.removeKey("/Group");
    obj.replaceKey("/Resources", resources);
    obj.replaceKey("/Contents", pdf.newStream(placement));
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
        const bool security = mode == Mode::security;
        struct Secrets {
            char bytes[max_password + 1]{};
            ~Secrets() { erase(bytes, sizeof(bytes)); }
        } secrets;
        const char* user = "";
        const char* owner = "";
        bool protect = false, printing = false, copying = false;
        if (security) {
            if (pairs.size() != 2 || pairs[0] < 0 || pairs[0] > 2 || pairs[1] < 0 || pairs[1] > 3 ||
                !password || std::strlen(password) > max_password) throw Code::invalid_request;
            std::strcpy(secrets.bytes, password);
            auto first = std::strchr(secrets.bytes, 31);
            auto second = first ? std::strchr(first + 1, 31) : nullptr;
            if (!second) throw Code::invalid_request;
            *first = *second = 0;
            password = secrets.bytes;
            user = first + 1;
            owner = second + 1;
            protect = pairs[0] != 2;
            printing = pairs[1] & 1;
            copying = pairs[1] & 2;
            auto valid = [](const char* value) {
                size_t length = std::strlen(value);
                return length >= 12 && length <= 80 &&
                    std::all_of(value, value + length, [](unsigned char c) { return c >= 33 && c <= 126; });
            };
            if ((pairs[0] == 0) != (*password == 0) || std::strlen(password) > 80 ||
                (protect && (!valid(user) || !valid(owner) || !std::strcmp(user, owner) ||
                    !std::strcmp(user, password) || !std::strcmp(owner, password)))) throw Code::invalid_request;
        }
        const bool assembling = mode == Mode::assemble;
        const bool selecting = mode == Mode::select || assembling;
        const bool compressing = mode == Mode::compress;
        const bool editing = mode == Mode::edit;
        const bool overlaying = mode == Mode::ocr_overlay;
        const bool content_editing = mode == Mode::content_edit;
        const bool inspection = mode == Mode::inspect || mode == Mode::compression_info;
        const size_t stride = editing || overlaying || content_editing ? 1 : assembling ? assembly_stride : compressing ? 4 : 2;
        if (input.empty() || input.size() > max_inputs || pairs.size() % stride != 0 ||
            pairs.size() > (content_editing ? max_content_wire : overlaying ? max_ocr_wire : editing ? max_edit_wire : stride * max_selections) ||
            (!selecting && input.size() != 1 && !(content_editing && input.size() == 2)) ||
            (inspection ? output || !pairs.empty() || angle : !output || pairs.empty()) ||
            (mode == Mode::rotate ? angle != 90 && angle != 180 && angle != 270 : angle != 0))
            throw Code::invalid_request;
        const auto compression = compressing ? std::optional<Compression>(compression_request(pairs)) : std::nullopt;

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
            if (mode == Mode::inspect && std::any_of(pdf_pages.begin(), pdf_pages.end(), [](auto& page) {
                auto unit = page.getAttribute("/UserUnit", false);
                return !unit.isNull() && (!unit.isNumber() || unit.getNumericValue() != 1.0);
            })) result.graphics |= 1024;
            if (pdf->anyWarnings()) throw Code::warnings;
            pages.push_back(std::move(pdf_pages));
            sources.push_back(std::move(pdf));
        }
        result.open_ms = elapsed(start);
        result.pages = static_cast<int>(opened_pages);
        if (mode == Mode::inspect) return result;
        if (mode == Mode::compression_info) {
            start = Clock::now();
            compression_info(*sources.front(), pages.front(), result);
            result.optimize_ms = elapsed(start);
            if (sources.front()->anyWarnings()) throw Code::warnings;
            return result;
        }
        if (mode == Mode::extract_images) {
            if (result.features & encrypted) throw Code::unsupported_security;
            extract_images(pages.front(), pairs, output, result);
            if (sources.front()->anyWarnings()) throw Code::warnings;
            return result;
        }
        if (result.features & has_signature) throw Code::signed_document;
        if ((selecting || compressing || editing || overlaying || content_editing) && (result.features & encrypted))
            throw Code::unsupported_security;
        if (selecting && (result.features & complex_catalog)) throw Code::preservation;
        if (assembling && (result.features & page_annotations)) throw Code::preservation;

        QPDF selected;
        QPDF* destination = sources.front().get();
        QPDFPageDocumentHelper target(selected);
        if (selecting) {
            selected.emptyPDF();
            destination = &selected;
            for (const auto& source : sources)
                if (!source->getTrailer().getKey("/Info").isNull()) result.features |= metadata_omitted;
        }
        std::set<int> rotations;
        std::vector<PageShape> expected_shapes;
        std::vector<std::string> expected_streams;
        std::vector<EditCheck> edits;
        std::vector<OcrOverlay> overlays;
        std::vector<ContentRewrite> rewrites;
        if (security) {
            if (destination->isEncrypted() != (pairs[0] != 0) ||
                (destination->isEncrypted() && !destination->ownerPasswordMatched())) throw Code::unsupported_security;
            expected_streams = page_content_digests(pages.front());
            for (auto& page : pages.front()) expected_shapes.push_back(shape(page));
        }
        if (editing || overlaying || content_editing) {
            expected_streams = page_content_digests(pages.front());
            for (auto& page : pages.front()) expected_shapes.push_back(shape(page));
            if (editing) edits = apply_edits(*destination, pages.front(), pairs);
            else if (overlaying) overlays = add_ocr_layers(*destination, pages.front(), pairs);
            else rewrites = edit_content(*destination, pages.front(), sources.size() == 2 ? sources[1].get() : nullptr, pairs);
        }
        if (compression) {
            start = Clock::now();
            expected_streams = page_content_digests(pages.front());
            for (auto& page : pages.front()) expected_shapes.push_back(shape(page));
            optimize(*destination, pages.front(), *compression, result);
            result.optimize_ms = elapsed(start);
        }
        for (size_t i = 0; !compressing && !editing && !overlaying && !content_editing && !security && i < pairs.size(); i += stride) {
            int doc = pairs[i];
            int page = pairs[i + 1];
            if (assembling && doc == -1) {
                if (page != 0) throw Code::invalid_request;
                target.addPage(blank_page(selected, pairs[i + 7], pairs[i + 8]), false);
                continue;
            }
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
                if (!assembling) expected_shapes.push_back(shape(item));
                target.addPage(item, false);
            }
        }
        if (mode == Mode::rotate)
            for (auto& page : pages.front()) expected_shapes.push_back(shape(page));
        if (assembling) {
            auto ordered = target.getAllPages();
            if (ordered.size() != pairs.size() / stride) throw Code::invalid_output;
            for (size_t i = 0; i < ordered.size(); ++i) {
                assemble_page(selected, ordered[i], pairs.subspan(i * stride, stride));
                expected_shapes.push_back(shape(ordered[i]));
            }
        }
        auto expected = static_cast<int>(expected_shapes.size());
        start = Clock::now();
        BoundedFile sink(output);
        QPDFWriter writer(*destination);
        writer.setOutputPipeline(&sink);
        writer.setStreamDataMode(qpdf_s_preserve);
        writer.setDecodeLevel(qpdf_dl_none);
        writer.setPreserveEncryption(!security);
        if (protect) writer.setR6EncryptionParameters(user, owner, true, copying, false, false, false, false,
            printing ? qpdf_r3p_full : qpdf_r3p_none, true);
        if (compression) compression_writer(writer, *compression);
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
            if (security) {
                result.features &= ~encrypted;
                if (protect) {
                    result.features |= encrypted;
                    QPDF admin;
                    open_pdf(admin, output, owner);
                    if (!admin.ownerPasswordMatched()) throw Code::invalid_output;
                    QPDF refused;
                    try {
                        open_pdf(refused, output, password);
                        throw Code::invalid_output;
                    } catch (const QPDFExc& error) {
                        if (error.getErrorCode() != qpdf_e_password) throw;
                    }
                }
            }
            open_pdf(verify, output, security ? user : password);
            if (protect && (!verify.userPasswordMatched() || verify.allowExtractAll() != copying ||
                verify.allowPrintHighRes() != printing || verify.allowModifyOther() ||
                verify.getTrailer().getKey("/Encrypt").getKey("/R").getIntValue() != 6)) throw Code::invalid_output;
            auto verified = checked_pages(verify);
            if (static_cast<int>(verified.size()) != expected ||
                verify.isEncrypted() != bool(result.features & encrypted)) throw Code::invalid_output;
            for (int i = 0; i < expected; ++i) {
                auto actual = shape(verified[i]);
                const auto& expected_shape = expected_shapes[i];
                auto close = [](double a, double b) { return std::abs(a - b) <= 0.00001; };
                if (actual.angle != expected_shape.angle ||
                    !std::equal(actual.media.begin(), actual.media.end(), expected_shape.media.begin(), close) ||
                    !std::equal(actual.crop.begin(), actual.crop.end(), expected_shape.crop.begin(), close))
                    throw Code::invalid_output;
            }
            if (overlaying) verify_ocr_layers(verified, overlays);
            if (content_editing) verify_content(verify, verified, rewrites);
            if ((security || compression || editing || overlaying || content_editing) && page_content_digests(verified) != expected_streams)
                throw Code::invalid_output;
            if (editing) verify_edits(verify, verified, edits);
            if (!security && verify.isEncrypted()) {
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
