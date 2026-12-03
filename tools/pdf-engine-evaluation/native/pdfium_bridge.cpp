#include <android/bitmap.h>
#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>
#include <fcntl.h>

#include <cerrno>
#include <cmath>
#include <cstdint>
#include <memory>
#include <mutex>
#include <new>
#include <type_traits>
#include <unordered_map>

#include "fpdfview.h"

namespace {
constexpr uint64_t kFileLimit = 512ULL * 1024 * 1024;
constexpr int kDimensionLimit = 4096;
constexpr uint64_t kPixelLimit = 16ULL * 1024 * 1024;

struct Document {
    explicit Document(int descriptor) : fd(descriptor) {}
    ~Document() {
        if (pdf) FPDF_CloseDocument(pdf);
        close(fd);
    }
    int fd;
    FPDF_FILEACCESS access{};
    FPDF_DOCUMENT pdf = nullptr;
};
std::mutex gate;  // PDFium public APIs require external serialization.
std::unordered_map<jlong, std::unique_ptr<Document>> open_documents;
jlong next_id = 1;
bool started = false;

void fail(JNIEnv* env, const char* type, const char* reason) {
    if (env->ExceptionCheck()) return;
    jclass exception = env->FindClass(type);
    if (exception) {
        env->ThrowNew(exception, reason);
        env->DeleteLocalRef(exception);
    }
}

int read_at(void* context, unsigned long position, unsigned char* bytes, unsigned long count) {
    auto* document = static_cast<Document*>(context);
    const auto limit = document->access.m_FileLen;
    if (!bytes || position > limit || count > limit - position) return 0;
    unsigned long read = 0;
    while (read < count) {
        const ssize_t n = pread64(document->fd, bytes + read, count - read,
                                  static_cast<off64_t>(position + read));
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        read += static_cast<unsigned long>(n);
    }
    return 1;
}

Document* find(jlong id) {
    const auto item = open_documents.find(id);
    return item == open_documents.end() ? nullptr : item->second.get();
}

struct PageCloser {
    void operator()(std::remove_pointer_t<FPDF_PAGE>* page) const { FPDF_ClosePage(page); }
};
using Page = std::unique_ptr<std::remove_pointer_t<FPDF_PAGE>, PageCloser>;

Page open_page(JNIEnv* env, jlong id, jint index) {
    auto* doc = find(id);
    if (!doc || index < 0 || index >= FPDF_GetPageCount(doc->pdf)) {
        fail(env, "java/lang/IllegalArgumentException", "Invalid document or page");
        return {};
    }
    Page page(FPDF_LoadPage(doc->pdf, index));
    if (!page) fail(env, "java/io/IOException", "Could not load PDFium page");
    return page;
}
}

extern "C" JNIEXPORT void JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_initialize(JNIEnv*, jclass) {
    std::lock_guard lock(gate);
    if (!started) {
        FPDF_InitLibrary();
        started = true;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_shutdown(JNIEnv*, jclass) {
    std::lock_guard lock(gate);
    open_documents.clear();
    if (started) FPDF_DestroyLibrary();
    started = false;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_openFd(JNIEnv* env, jclass, jint fd, jboolean with_password) {
    std::lock_guard lock(gate);
    if (!started || open_documents.size() >= 4) {
        fail(env, "java/io/IOException", "Native lab session limit");
        return 0;
    }
    const int owned = fcntl(fd, F_DUPFD_CLOEXEC, 0);
    if (owned < 0) {
        fail(env, "java/io/IOException", "Cannot duplicate file descriptor");
        return 0;
    }
    auto doc = std::unique_ptr<Document>(new (std::nothrow) Document(owned));
    if (!doc) {
        close(owned);
        fail(env, "java/lang/OutOfMemoryError", "Cannot allocate document handle");
        return 0;
    }
    struct stat info {};
    if (fstat(owned, &info) != 0 || !S_ISREG(info.st_mode) || info.st_size < 1 ||
        static_cast<uint64_t>(info.st_size) > kFileLimit) {
        fail(env, "java/io/IOException", "Requires a bounded seekable regular file");
        return 0;
    }
    doc->access.m_Param = doc.get();
    doc->access.m_FileLen = static_cast<unsigned long>(info.st_size);
    doc->access.m_GetBlock = read_at;
    // Fixture-only credential. The bridge accepts no production passwords.
    doc->pdf = FPDF_LoadCustomDocument(&doc->access, with_password ? "stage3a-demo" : nullptr);
    if (!doc->pdf) {
        fail(env, "java/io/IOException", "PDFium did not open the fixture");
        return 0;
    }
    try {
        const auto id = next_id++;
        open_documents.emplace(id, std::move(doc));
        return id;
    } catch (const std::bad_alloc&) {
        fail(env, "java/lang/OutOfMemoryError", "Cannot publish document handle");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_closeHandle(JNIEnv*, jclass, jlong id) {
    std::lock_guard lock(gate);
    open_documents.erase(id);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_count(JNIEnv* env, jclass, jlong id) {
    std::lock_guard lock(gate);
    auto* doc = find(id);
    if (!doc) {
        fail(env, "java/lang/IllegalArgumentException", "Closed document");
        return 0;
    }
    return FPDF_GetPageCount(doc->pdf);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_pageSize(JNIEnv* env, jclass, jlong id, jint index) {
    std::lock_guard lock(gate);
    auto page = open_page(env, id, index);
    if (!page) return nullptr;
    const jfloat values[] = {FPDF_GetPageWidthF(page.get()), FPDF_GetPageHeightF(page.get())};
    if (!std::isfinite(values[0]) || !std::isfinite(values[1]) || values[0] <= 0 || values[1] <= 0) {
        fail(env, "java/io/IOException", "Invalid page dimensions");
        return nullptr;
    }
    jfloatArray sizes = env->NewFloatArray(2);
    if (!sizes || env->ExceptionCheck()) return nullptr;
    env->SetFloatArrayRegion(sizes, 0, 2, values);
    return env->ExceptionCheck() ? nullptr : sizes;
}

extern "C" JNIEXPORT void JNICALL
Java_com_simplecraft_pdfcraft_bench_NativePdfium_renderPixels(JNIEnv* env, jclass, jlong id, jint index,
        jobject bitmap, jint full_w, jint full_h, jint x, jint y) {
    std::lock_guard lock(gate);
    AndroidBitmapInfo info{};
    if (!bitmap || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width == 0 || info.height == 0 ||
        full_w < 1 || full_w > kDimensionLimit || full_h < 1 || full_h > kDimensionLimit ||
        info.width > static_cast<uint32_t>(full_w) || info.height > static_cast<uint32_t>(full_h) ||
        x < 0 || y < 0 || static_cast<uint32_t>(x) > static_cast<uint32_t>(full_w) - info.width ||
        static_cast<uint32_t>(y) > static_cast<uint32_t>(full_h) - info.height ||
        info.stride < info.width * 4 || info.stride > kDimensionLimit * 8 ||
        static_cast<uint64_t>(info.width) * info.height > kPixelLimit) {
        fail(env, "java/lang/IllegalArgumentException", "Unsafe bitmap bounds");
        return;
    }
    auto page = open_page(env, id, index);
    if (!page) return;
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        fail(env, "java/io/IOException", "Cannot lock bitmap");
        return;
    }
    const auto handle = pixels ? FPDFBitmap_CreateEx(info.width, info.height, FPDFBitmap_BGRA, pixels, info.stride) : nullptr;
    if (handle) {
        FPDF_RenderPageBitmap(handle, page.get(), -x, -y, full_w, full_h, 0, FPDF_ANNOT | FPDF_REVERSE_BYTE_ORDER);
        FPDFBitmap_Destroy(handle);
    }
    const int unlock_result = AndroidBitmap_unlockPixels(env, bitmap);
    if (!handle || unlock_result != ANDROID_BITMAP_RESULT_SUCCESS)
        fail(env, "java/io/IOException", "Could not render into bitmap");
}
