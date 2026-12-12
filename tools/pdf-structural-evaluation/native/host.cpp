#define NOMINMAX
#include <windows.h>
#include <psapi.h>
#include "structural.h"

#include <array>
#include <charconv>
#include <filesystem>
#include <memory>
#include <string_view>
#include <vector>

namespace {
using structural::Code;
using structural::Mode;

struct Close {
    void operator()(FILE* file) const { std::fclose(file); }
};
using File = std::unique_ptr<FILE, Close>;
struct Password {
    std::array<char, structural::max_password + 2> bytes{};
    ~Password() { structural::erase(bytes.data(), bytes.size()); }
};

int integer(std::string_view text)
{
    int value = 0;
    auto [end, ec] = std::from_chars(text.data(), text.data() + text.size(), value);
    if (ec != std::errc{} || end != text.data() + text.size()) throw Code::invalid_request;
    return value;
}

structural::Result execute(int argc, char** argv)
{
    if (argc < 6 || argc - 5 > structural::max_inputs) return {Code::invalid_request};
    int mode = integer(argv[1]);
    if (mode < 0 || mode > 10) return {Code::invalid_request};
    std::vector<int> mapping;
    std::string_view raw(argv[4]);
    while (!raw.empty()) {
        const size_t stride = mode == 3 ? structural::assembly_stride : 2;
        if (mapping.size() == (mode == 9 ? structural::max_content_wire : mode == 8 ? structural::max_ocr_wire :
            mode == 7 ? structural::max_edit_wire : stride * structural::max_selections))
            return {Code::invalid_request};
        auto split = raw.find(',');
        mapping.push_back(integer(raw.substr(0, split)));
        if (split == std::string_view::npos) break;
        raw.remove_prefix(split + 1);
    }

    std::vector<File> inputs;
    std::vector<FILE*> streams;
    std::uint64_t total = 0;
    for (int i = 5; i < argc; ++i) {
        auto size = std::filesystem::file_size(argv[i]);
        if (size == 0 || size > structural::max_bytes - total) return {Code::size_limit};
        total += size;
        inputs.emplace_back(std::fopen(argv[i], "rb"));
        if (!inputs.back()) return {Code::source};
        streams.push_back(inputs.back().get());
    }

    Password password;
    if (std::fgets(password.bytes.data(), static_cast<int>(password.bytes.size()), stdin)) {
        size_t i = 0;
        while (i < password.bytes.size() && password.bytes[i] &&
               password.bytes[i] != '\r' && password.bytes[i] != '\n') ++i;
        if (i > structural::max_password) return {Code::invalid_request};
        password.bytes[i] = 0;
    }

    File output;
    if (mode != 0 && mode != 5) {
        output.reset(std::fopen(argv[2], "w+bx"));
        if (!output) return {Code::output};
    }
    auto result = structural::run(static_cast<Mode>(mode), streams, output.get(),
        mapping, integer(argv[3]), password.bytes.data());
    output.reset();
    if (mode != 0 && mode != 5 && result.code != Code::success) std::filesystem::remove(argv[2]);
    return result;
}
}

int main(int argc, char** argv)
{
    structural::Result result;
    try { result = execute(argc, argv); }
    catch (Code code) { result.code = code; }
    catch (...) { result.code = Code::internal; }
    PROCESS_MEMORY_COUNTERS memory{};
    memory.cb = sizeof(memory);
    GetProcessMemoryInfo(GetCurrentProcess(), &memory, sizeof(memory));
    std::printf("{\"code\":%d,\"pages\":%d,\"features\":%d,\"open_ms\":%d,\"write_ms\":%d,"
        "\"validate_ms\":%d,\"peak_working_set_bytes\":%llu,\"images\":%d,\"image_kib\":%d,"
        "\"optimized\":%d,\"skipped\":%d,\"deduplicated\":%d,\"recompressed\":%d,"
        "\"pdf_version\":%d,\"graphics\":%d,\"optimize_ms\":%d}\n", static_cast<int>(result.code), result.pages,
        result.features, result.open_ms, result.write_ms, result.validate_ms,
        static_cast<unsigned long long>(memory.PeakWorkingSetSize), result.images, result.image_kib, result.optimized,
        result.skipped, result.deduplicated, result.recompressed, result.pdf_version, result.graphics, result.optimize_ms);
    return 0;
}
