#include "structural.h"
#include "editing.h"
#include "content_edit.h"

#include <fcntl.h>
#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>

#include <array>
#include <memory>
#include <vector>

namespace {
using structural::Code;
using structural::Mode;
using structural::Result;
struct CloseFile { void operator()(FILE* file) const { fclose(file); } };
using File = std::unique_ptr<FILE, CloseFile>;

jintArray wire(JNIEnv* env, Result result)
{
    const jint values[] = {static_cast<jint>(result.code), result.pages, result.features,
        result.open_ms, result.write_ms, result.validate_ms, result.images, result.image_kib,
        result.optimized, result.skipped, result.deduplicated, result.recompressed, result.pdf_version,
        result.graphics, result.optimize_ms};
    const auto length = static_cast<jsize>(sizeof(values) / sizeof(values[0]));
    jintArray output = env->NewIntArray(length);
    if (output && !env->ExceptionCheck()) env->SetIntArrayRegion(output, 0, length, values);
    return output;
}

File duplicate(int fd, const char* mode)
{
    int owned = fcntl(fd, F_DUPFD_CLOEXEC, 0);
    FILE* file = owned >= 0 ? fdopen(owned, mode) : nullptr;
    if (owned >= 0 && !file) close(owned);
    return File(file);
}

struct Password {
    std::array<char, structural::max_password + 1> bytes{};
    ~Password() { structural::erase(bytes.data(), bytes.size()); }
};

jbyteArray inspection(JNIEnv* env, jint fd, jint page, std::string (*inspect)(FILE*, int), size_t limit)
{
    try {
        struct stat source{};
        int flags = fcntl(fd, F_GETFL);
        if (flags < 0 || (flags & O_ACCMODE) != O_RDONLY || fstat(fd, &source) != 0 ||
            !S_ISREG(source.st_mode) || source.st_size < 1 ||
            static_cast<std::uint64_t>(source.st_size) > structural::max_bytes) return nullptr;
        auto input = duplicate(fd, "rb");
        if (!input) return nullptr;
        auto info = inspect(input.get(), page);
        if (info.size() > limit) return nullptr;
        auto bytes = env->NewByteArray(static_cast<jsize>(info.size()));
        if (bytes && !env->ExceptionCheck() && !info.empty())
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(info.size()), reinterpret_cast<const jbyte*>(info.data()));
        return bytes;
    } catch (...) { return nullptr; }
}
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_simplecraft_pdfcraft_structural_NativeBridge_nativeRun(
    JNIEnv* env, jclass, jint mode, jintArray descriptors, jint output, jintArray mapping, jint angle, jbyteArray password)
{
    try {
        if (mode < 0 || mode > 10 || !descriptors || !mapping || !password)
            return wire(env, {Code::invalid_request});
        int count = env->GetArrayLength(descriptors);
        int length = env->GetArrayLength(mapping);
        int secret_size = env->GetArrayLength(password);
        int stride = mode >= 7 ? 1 : mode == 3 ? structural::assembly_stride : 2;
        if (count < 1 || count > 16 || length < 0 ||
            length > (mode == 9 ? structural::max_content_wire : mode == 8 ? structural::max_ocr_wire :
                mode == 7 ? structural::max_edit_wire : stride * structural::max_selections) ||
            length % stride != 0 || (mode == 4 && (length != 4 || count != 1)) ||
            (mode == 5 && (length != 0 || count != 1)) || secret_size < 0 || secret_size > structural::max_password ||
            (mode == 6 && (length < 4 || length > 514 || count != 1 || secret_size != 0)) ||
            (mode == 7 && (length < 8 || length > structural::max_edit_wire || count != 1 || secret_size != 0)) ||
            (mode == 8 && (length < 10 || count != 1 || secret_size != 0)) ||
            (mode == 9 && (length < 13 || count > 2 || secret_size != 0)) ||
            (mode == 0 || mode == 5 ? output != -1 : output < 0))
            return wire(env, {Code::invalid_request});

        std::array<jint, 16> fds{};
        std::vector<jint> pairs(length);
        env->GetIntArrayRegion(descriptors, 0, count, fds.data());
        if (env->ExceptionCheck()) return nullptr;
        if (length) env->GetIntArrayRegion(mapping, 0, length, pairs.data());
        if (env->ExceptionCheck()) return nullptr;
        Password secret;
        if (secret_size) {
            env->GetByteArrayRegion(password, 0, secret_size, reinterpret_cast<jbyte*>(secret.bytes.data()));
            if (env->ExceptionCheck()) return nullptr;
            for (int i = 0; i < secret_size; ++i)
                if (!secret.bytes[i]) return wire(env, {Code::invalid_request});
        }

        struct stat target{};
        if (output >= 0) {
            int flags = fcntl(output, F_GETFL);
            if (flags < 0 || (flags & O_ACCMODE) != O_RDWR || fstat(output, &target) != 0 ||
                !S_ISREG(target.st_mode) || target.st_size != 0)
                return wire(env, {Code::output});
        }

        std::array<FILE*, 16> borrowed{};
        std::array<File, 16> owned{};
        std::uint64_t total = 0;
        for (int i = 0; i < count; ++i) {
            struct stat source{};
            int flags = fcntl(fds[i], F_GETFL);
            if (flags < 0 || (flags & O_ACCMODE) != O_RDONLY || fstat(fds[i], &source) != 0 ||
                !S_ISREG(source.st_mode) || source.st_size < 1 || lseek(fds[i], 0, SEEK_CUR) < 0)
                return wire(env, {Code::source});
            if (output >= 0 && source.st_dev == target.st_dev && source.st_ino == target.st_ino)
                return wire(env, {Code::output});
            auto size = static_cast<std::uint64_t>(source.st_size);
            if (size > structural::max_bytes - total) return wire(env, {Code::size_limit});
            total += size;
            owned[i] = duplicate(fds[i], "rb");
            if (!owned[i]) return wire(env, {Code::source});
            borrowed[i] = owned[i].get();
        }
        auto sink = output < 0 ? File() : duplicate(output, "r+b");
        if (output >= 0 && !sink) return wire(env, {Code::output});
        auto result = structural::run(static_cast<Mode>(mode), {borrowed.data(), static_cast<size_t>(count)},
            sink.get(), {pairs.data(), static_cast<size_t>(length)}, angle, secret.bytes.data());
        if (output >= 0 && result.code == Code::success && fsync(output) != 0) result.code = Code::output;
        return wire(env, result);
    } catch (...) {
        return wire(env, {Code::internal});
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_simplecraft_pdfcraft_structural_NativeBridge_nativeEditingInfo(JNIEnv* env, jclass, jint fd, jint page)
{
    return inspection(env, fd, page, structural::editing_info, 32000);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_simplecraft_pdfcraft_structural_NativeBridge_nativeContentInfo(JNIEnv* env, jclass, jint fd, jint page)
{
    return inspection(env, fd, page, structural::inspect_content, structural::max_content_inspection);
}
