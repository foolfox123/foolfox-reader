// JNI 桥接层：把 Java/Kotlin 的字符串调用转发给 C++ 共享核心的 C 接口。
// 包名：com.foolfox.reader.nativebridge.ReaderCore
// 所有 C 接口返回的字符串都由 reader_free 释放。
// 字符串统一走 UTF-16 JNI（GetStringChars/NewString），避免 Modified UTF-8
// 与 C++ 标准 UTF-8 对 emoji / 增补平面字符处理不一致导致乱码。

#include <jni.h>
#include <cstdint>
#include <string>
#include <vector>

#include "reader_core.h"

namespace {

std::string utf16ToUtf8(const jchar* chars, jsize len) {
    std::string out;
    out.reserve(static_cast<size_t>(len) * 3);
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < len) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xDC00 && low <= 0xDFFF) {
                cp = 0x10000u + ((cp - 0xD800u) << 10) + (low - 0xDC00u);
                ++i;
            }
        }
        if (cp < 0x80u) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800u) {
            out.push_back(static_cast<char>(0xC0u | (cp >> 6)));
            out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
        } else if (cp < 0x10000u) {
            out.push_back(static_cast<char>(0xE0u | (cp >> 12)));
            out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
            out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
        } else {
            out.push_back(static_cast<char>(0xF0u | (cp >> 18)));
            out.push_back(static_cast<char>(0x80u | ((cp >> 12) & 0x3Fu)));
            out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
            out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
        }
    }
    return out;
}

// jstring -> std::string（标准 UTF-8）。失败返回空串。
std::string jstringToUtf8(JNIEnv* env, jstring s) {
    if (s == nullptr) {
        return std::string();
    }
    const jchar* chars = env->GetStringChars(s, nullptr);
    if (chars == nullptr) {
        return std::string();
    }
    const jsize len = env->GetStringLength(s);
    std::string result = utf16ToUtf8(chars, len);
    env->ReleaseStringChars(s, chars);
    return result;
}

// C 接口返回的 UTF-8 const char* -> jstring，随后释放 C 字符串。
jstring cResultToJstring(JNIEnv* env, const char* ptr) {
    if (ptr == nullptr) {
        return env->NewStringUTF("{\"error\":\"native returned null\"}");
    }
    const unsigned char* p = reinterpret_cast<const unsigned char*>(ptr);
    std::vector<jchar> units;
    while (*p != 0) {
        uint32_t cp = 0;
        int extra = 0;
        if (*p < 0x80u) {
            cp = *p++;
        } else if ((*p & 0xE0u) == 0xC0u) {
            cp = *p & 0x1Fu;
            extra = 1;
            ++p;
        } else if ((*p & 0xF0u) == 0xE0u) {
            cp = *p & 0x0Fu;
            extra = 2;
            ++p;
        } else if ((*p & 0xF8u) == 0xF0u) {
            cp = *p & 0x07u;
            extra = 3;
            ++p;
        } else {
            ++p;
            continue;
        }
        for (int k = 0; k < extra && *p != 0; ++k) {
            cp = (cp << 6) | (*p & 0x3Fu);
            ++p;
        }
        if (cp <= 0xFFFFu) {
            units.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000u;
            units.push_back(static_cast<jchar>(0xD800u + (cp >> 10)));
            units.push_back(static_cast<jchar>(0xDC00u + (cp & 0x3FFu)));
        }
    }
    jstring result = env->NewString(units.data(), static_cast<jsize>(units.size()));
    reader_free(ptr);
    return result;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_foolfox_reader_nativebridge_ReaderCore_nativeParseBook(
        JNIEnv* env, jclass, jstring path) {
    const std::string p = jstringToUtf8(env, path);
    return cResultToJstring(env, reader_parse_book(p.c_str()));
}

JNIEXPORT jstring JNICALL
Java_com_foolfox_reader_nativebridge_ReaderCore_nativeParseMeta(
        JNIEnv* env, jclass, jstring path) {
    const std::string p = jstringToUtf8(env, path);
    return cResultToJstring(env, reader_parse_meta(p.c_str()));
}

// 章节码点直传：Kotlin 按章节区间预分配 IntArray，JNI 直接写入并写回，
// 省掉 u32ToUtf8 -> JSON -> malloc -> UTF-16 解码 -> JSONObject -> codePoints 的多份正文拷贝。
// 返回实际码点数；若缓冲不足返回 -n（调用方按 n 重新分配后重试）；失败返回 -1。
JNIEXPORT jint JNICALL
Java_com_foolfox_reader_nativebridge_ReaderCore_nativeChapterCodePoints(
        JNIEnv* env, jclass, jstring path, jint index, jintArray out) {
    if (out == nullptr) return -1;
    const std::string p = jstringToUtf8(env, path);
    const jsize cap = env->GetArrayLength(out);
    jint* ptr = env->GetIntArrayElements(out, nullptr);
    if (ptr == nullptr) return -1;
    const int n = reader_chapter_cps(
        p.c_str(), static_cast<int>(index), reinterpret_cast<int32_t*>(ptr), static_cast<int>(cap));
    env->ReleaseIntArrayElements(out, ptr, n > cap ? JNI_ABORT : 0);
    if (n < 0) return -1;
    return (n > cap) ? -n : n;
}

JNIEXPORT jstring JNICALL
Java_com_foolfox_reader_nativebridge_ReaderCore_nativeSearchBook(
        JNIEnv* env, jclass, jstring path, jstring keyword) {
    const std::string p = jstringToUtf8(env, path);
    const std::string kw = jstringToUtf8(env, keyword);
    return cResultToJstring(env, reader_search_book(p.c_str(), kw.c_str()));
}

JNIEXPORT jstring JNICALL
Java_com_foolfox_reader_nativebridge_ReaderCore_nativeSearchBookPage(
        JNIEnv* env, jclass, jstring path, jstring keyword,
        jint startChapter, jlong startCharOffset, jint maxMatches) {
    const std::string p = jstringToUtf8(env, path);
    const std::string kw = jstringToUtf8(env, keyword);
    return cResultToJstring(env, reader_search_book_page(
        p.c_str(), kw.c_str(), static_cast<int>(startChapter),
        static_cast<size_t>(startCharOffset), static_cast<int>(maxMatches)));
}

JNIEXPORT void JNICALL
Java_com_foolfox_reader_nativebridge_ReaderCore_nativeReleaseCache(JNIEnv*, jclass) {
    reader_release_cache();
}

}  // extern "C"
