// ============================================================
// reader_core.cpp —— 统一 C 接口实现
// 所有返回字符串为 JSON，调用方必须用 reader_free 释放。
// ============================================================

#include "reader_core.h"

#include "encoding.h"
#include "epub_parser.h"
#include "file_util.h"
#include "json_builder.h"
#include "txt_parser.h"
#ifndef READER_ANDROID
// 旧版 C++ 分页/JSON 解析仅桌面 CLI 与 typesetter_test 使用，Android 走 Kotlin 排版引擎。
#include "json_parser.h"
#include "typesetter.h"
#endif

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#ifdef _WIN32
#include <sys/stat.h>
#define READER_STAT_STRUCT struct _stat64
#define READER_STAT_FUNC _stat64
#else
#include <sys/stat.h>
#define READER_STAT_STRUCT struct stat
#define READER_STAT_FUNC stat
#endif

namespace {

// 分配一块可由 reader_free 释放的 C 字符串。
const char* dupString(const std::string& s) {
    char* p = static_cast<char*>(std::malloc(s.size() + 1));
    if (p == nullptr) {
        return nullptr;
    }
    std::memcpy(p, s.c_str(), s.size() + 1);
    return p;
}

const char* errorJson(const std::string& message) {
    reader::JsonBuilder jb;
    jb.beginObject().kv("error", message).endObject();
    return dupString(jb.str());
}

// 根据扩展名创建对应 Parser。
std::unique_ptr<reader::BookParser> createParser(const std::string& path) {
    const std::string ext = reader::pathExtension(path);
    if (ext == ".epub") {
        return std::unique_ptr<reader::BookParser>(new reader::EpubParser());
    }
    // TXT 及未知格式默认按 TXT 处理（编码识别会兜底）
    return std::unique_ptr<reader::BookParser>(new reader::TxtParser());
}

// 文件签名：大小 + 修改时间，文件变化时自动失效缓存。
std::string fileSignature(const std::string& path) {
    READER_STAT_STRUCT st;
    if (READER_STAT_FUNC(path.c_str(), &st) != 0) {
        return "missing";
    }
    return std::to_string(static_cast<long long>(st.st_size)) + ":" +
           std::to_string(static_cast<long long>(st.st_mtime));
}

// 解析器缓存（容量 1 本）：常驻内存只保留一本全本书的 UTF-32 文本，降低低内存触发回收的概率。
// 调用方持 shared_ptr，即使缓存条目被淘汰也不会出现悬空指针。
struct ParserEntry {
    std::string path;
    std::string signature;
    std::shared_ptr<reader::BookParser> parser;
};
constexpr size_t kMaxCachedParsers = 1;
std::mutex g_parserMutex;
std::vector<ParserEntry> g_parserCache;  // 队首为最近使用

std::shared_ptr<reader::BookParser> acquireParser(const std::string& path) {
    const std::string sig = fileSignature(path);
    if (sig == "missing") {
        return nullptr;
    }
    std::lock_guard<std::mutex> lock(g_parserMutex);
    for (size_t i = 0; i < g_parserCache.size(); ++i) {
        if (g_parserCache[i].path == path && g_parserCache[i].signature == sig) {
            ParserEntry hit = std::move(g_parserCache[i]);
            g_parserCache.erase(g_parserCache.begin() + static_cast<ptrdiff_t>(i));
            g_parserCache.insert(g_parserCache.begin(), std::move(hit));
            return g_parserCache.front().parser;
        }
    }
    std::unique_ptr<reader::BookParser> parser = createParser(path);
    if (!parser->open(path)) {
        return nullptr;
    }
    // 移除同路径旧签名条目
    for (size_t i = 0; i < g_parserCache.size();) {
        if (g_parserCache[i].path == path) {
            g_parserCache.erase(g_parserCache.begin() + static_cast<ptrdiff_t>(i));
        } else {
            ++i;
        }
    }
    g_parserCache.insert(g_parserCache.begin(), ParserEntry{path, sig, std::shared_ptr<reader::BookParser>(parser.release())});
    while (g_parserCache.size() > kMaxCachedParsers) {
        g_parserCache.pop_back();
    }
    return g_parserCache.front().parser;
}

}  // namespace

extern "C" {

const char* reader_version(void) {
    reader::JsonBuilder jb;
    jb.beginObject()
        .kv("version", "0.1.0")
        .kv("abi", 1)
        .kv("stage", "1.6")
        .endObject();
    return dupString(jb.str());
}

const char* reader_parse_book(const char* path) {
    if (path == nullptr || path[0] == '\0') {
        return errorJson("empty path");
    }

    std::shared_ptr<reader::BookParser> parser = acquireParser(path);
    if (!parser) {
        return errorJson("failed to open book: " + std::string(path));
    }

    const std::string format = reader::pathExtension(path);

    reader::JsonBuilder jb;
    jb.beginObject();
    jb.kv("title", parser->title());
    jb.kv("author", parser->author());
    jb.kv("format", format);
    jb.kv("encoding", parser->encodingName());
    jb.key("chapters").beginArray();
    for (const reader::Chapter& ch : parser->chapters()) {
        jb.beginObject();
        jb.kv("index", ch.index);
        jb.kv("title", ch.title);
        jb.kv("charOffset", ch.charOffset);
        jb.endObject();
    }
    jb.endArray();
    // 全书码点总数：末章起始偏移 + 末章原文长度，与搜索百分比和阅读页进度同口径。
    const std::vector<reader::Chapter>& chapters = parser->chapters();
    const size_t totalChars = chapters.empty()
        ? 0
        : chapters.back().charOffset + parser->chapterLength(chapters.size() - 1);
    jb.kv("totalChars", totalChars);
    jb.endObject();
    return dupString(jb.str());
}

const char* reader_parse_meta(const char* path) {
    if (path == nullptr || path[0] == '\0') {
        return errorJson("empty path");
    }
    reader::JsonBuilder jb;
    jb.beginObject();
    if (reader::pathExtension(path) != ".epub") {
        std::string title = reader::pathFilename(path);
        const size_t dot = title.find_last_of('.');
        if (dot != std::string::npos) {
            title.resize(dot);
        }
        jb.kv("title", title).kv("author", "").endObject();
        return dupString(jb.str());
    }
    std::unique_ptr<reader::BookParser> parser = createParser(path);
    if (!parser->openMetaOnly(path)) {
        return errorJson("failed to open book: " + std::string(path));
    }
    jb.kv("title", parser->title()).kv("author", parser->author()).endObject();
    return dupString(jb.str());
}

#ifndef READER_ANDROID
const char* reader_chapter_text(const char* path, int index) {
    if (path == nullptr || path[0] == '\0' || index < 0) {
        return errorJson("invalid argument");
    }

    std::shared_ptr<reader::BookParser> parser = acquireParser(path);
    if (!parser) {
        return errorJson("failed to open book: " + std::string(path));
    }

    const std::vector<reader::Chapter>& chapters = parser->chapters();
    if (static_cast<size_t>(index) >= chapters.size()) {
        return errorJson("chapter index out of range");
    }

    const std::u32string_view text = parser->chapterView(static_cast<size_t>(index));
    const std::string textUtf8 = reader::u32ToUtf8(text);

    reader::JsonBuilder jb;
    jb.beginObject()
        .kv("text", textUtf8)
        .kv("charOffset", chapters[static_cast<size_t>(index)].charOffset)
        .endObject();
    return dupString(jb.str());
}
#endif  // !READER_ANDROID

int reader_chapter_cps(const char* path, int index, int32_t* out, int capacity) {
    if (path == nullptr || path[0] == '\0' || index < 0 || capacity < 0) {
        return -1;
    }
    std::shared_ptr<reader::BookParser> parser = acquireParser(path);
    if (!parser) {
        return -1;
    }
    const std::vector<reader::Chapter>& chapters = parser->chapters();
    if (static_cast<size_t>(index) >= chapters.size()) {
        return -1;
    }
    const std::u32string_view text = parser->chapterView(static_cast<size_t>(index));
    const int n = static_cast<int>(text.size());
    if (n > capacity || (n > 0 && out == nullptr)) {
        return n;  // 缓冲区不足，调用方按返回值重新分配后重试
    }
    for (int i = 0; i < n; ++i) {
        out[i] = static_cast<int32_t>(text[i]);
    }
    return n;
}

#ifndef READER_ANDROID
const char* reader_paginate(const char* chapterJson, const char* configJson) {
    if (chapterJson == nullptr || configJson == nullptr) {
        return errorJson("null argument");
    }

    reader::JsonValue chapter;
    if (!reader::parseJson(chapterJson, chapter)) {
        return errorJson("invalid chapter JSON");
    }
    reader::JsonValue config;
    if (!reader::parseJson(configJson, config)) {
        return errorJson("invalid config JSON");
    }

    // 解析章节文本
    const reader::JsonValue* textVal = chapter.get("text");
    const std::string textUtf8 = (textVal != nullptr) ? textVal->asString() : "";
    const reader::JsonValue* offsetVal = chapter.get("charOffset");
    const size_t baseOffset = static_cast<size_t>(
        (offsetVal != nullptr) ? offsetVal->asInt() : 0);
    const std::u32string text = reader::utf8ToU32(textUtf8);

    // 解析排版配置
    reader::LayoutConfig cfg;
    const reader::JsonValue* v = nullptr;
    if ((v = config.get("fontSize")) != nullptr) cfg.fontSize = v->asInt(cfg.fontSize);
    if ((v = config.get("lineSpacing")) != nullptr) cfg.lineSpacing = v->asFloat(cfg.lineSpacing);
    if ((v = config.get("marginLeft")) != nullptr) cfg.marginLeft = v->asInt(cfg.marginLeft);
    if ((v = config.get("marginRight")) != nullptr) cfg.marginRight = v->asInt(cfg.marginRight);
    if ((v = config.get("marginTop")) != nullptr) cfg.marginTop = v->asInt(cfg.marginTop);
    if ((v = config.get("marginBottom")) != nullptr) cfg.marginBottom = v->asInt(cfg.marginBottom);
    if ((v = config.get("paragraphIndent")) != nullptr) cfg.paragraphIndent = v->asBool(cfg.paragraphIndent);
    if ((v = config.get("widthPx")) != nullptr) cfg.widthPx = v->asInt(cfg.widthPx);
    if ((v = config.get("heightPx")) != nullptr) cfg.heightPx = v->asInt(cfg.heightPx);

    reader::Typesetter typesetter(cfg);
    const std::vector<reader::Page> pages = typesetter.paginate(text, baseOffset);

    reader::JsonBuilder jb;
    jb.beginObject();
    jb.kv("pageCount", pages.size());
    jb.key("pages").beginArray();
    for (const reader::Page& page : pages) {
        jb.beginObject();
        jb.kv("startCharOffset", page.startCharOffset);
        jb.kv("endCharOffset", page.endCharOffset);
        jb.key("lines").beginArray();
        for (const reader::Line& line : page.lines) {
            jb.beginObject();
            jb.kv("text", line.text);
            jb.kv("x", line.x);
            jb.kv("y", line.y);
            jb.kv("charOffset", line.charOffset);
            jb.endObject();
        }
        jb.endArray();
        jb.endObject();
    }
    jb.endArray();
    jb.endObject();
    return dupString(jb.str());
}
#endif  // !READER_ANDROID

const char* reader_search_book_page(
        const char* path, const char* keyword,
        int startChapter, size_t startCharOffset, int maxMatches) {
    if (path == nullptr || path[0] == '\0' || keyword == nullptr || keyword[0] == '\0'
        || maxMatches <= 0) {
        return errorJson("invalid argument");
    }

    std::shared_ptr<reader::BookParser> parser = acquireParser(path);
    if (!parser) {
        return errorJson("failed to open book: " + std::string(path));
    }

    const std::u32string needle = reader::utf8ToU32(std::string(keyword));
    if (needle.empty()) {
        return errorJson("empty keyword");
    }

    const std::vector<reader::Chapter>& chapters = parser->chapters();
    // 全书总字数与阅读页进度分母一致：末章起始偏移 + 末章文本长度，不复制末章正文。
    const size_t totalChars = chapters.empty()
        ? 0
        : chapters.back().charOffset + parser->chapterLength(chapters.size() - 1);

    // 上下文窗口：关键词前 12 码点、后 24 码点。
    const size_t CONTEXT_BEFORE = 12;
    const size_t CONTEXT_AFTER = 24;
    const size_t limit = static_cast<size_t>(maxMatches);

    reader::JsonBuilder jb;
    jb.beginObject();
    jb.key("matches").beginArray();

    size_t matchCount = 0;
    size_t cursorChapter = chapters.size();
    size_t cursorOffset = 0;
    bool exhausted = true;
    const size_t firstChapter = (startChapter > 0) ? static_cast<size_t>(startChapter) : 0;

    // 逐章取文匹配，本批命中上限后立即退出；游标停在最后一条命之后的码点位置，
    // 下一批携 cursor 续扫，保证不重不漏且不会一次性分配全部结果。
    for (size_t ci = firstChapter; ci < chapters.size() && matchCount < limit; ++ci) {
        const std::u32string_view text = parser->chapterView(ci);
        const size_t baseOffset = chapters[ci].charOffset;
        size_t searchFrom = (ci == firstChapter && startCharOffset > 0)
            ? std::min(startCharOffset, text.size())
            : 0;
        while (searchFrom <= text.size()) {
            const size_t pos = text.find(needle, searchFrom);
            if (pos == std::u32string_view::npos) {
                break;
            }

            // 构造上下文（码点层面切窗，零拷贝视图）。
            const size_t ctxBegin = (pos > CONTEXT_BEFORE) ? (pos - CONTEXT_BEFORE) : 0;
            const size_t ctxEnd = std::min(text.size(), pos + needle.size() + CONTEXT_AFTER);
            std::u32string_view ctxU32 = text.substr(ctxBegin, ctxEnd - ctxBegin);
            // 连续空白（含换行/制表符/全角空格以外的半角空格）压成单空格，
            // 避免原文连续空行在上下文里堆出多个空格与控制字符。
            std::u32string ctxCompact;
            ctxCompact.reserve(ctxU32.size());
            bool prevSpace = false;
            for (char32_t c : ctxU32) {
                if (c == U'\n' || c == U'\r' || c == U'\t' || c == U' ') {
                    if (!prevSpace) ctxCompact.push_back(U' ');
                    prevSpace = true;
                } else {
                    ctxCompact.push_back(c);
                    prevSpace = false;
                }
            }
            const std::string context = reader::u32ToUtf8(ctxCompact);
            const size_t compactPos = ctxCompact.find(needle);
            const int matchStart = static_cast<int>(
                compactPos == std::u32string::npos ? pos - ctxBegin : compactPos);

            const size_t globalOffset = baseOffset + pos;
            const float percent = (totalChars > 0)
                ? static_cast<float>(static_cast<double>(globalOffset) / static_cast<double>(totalChars) * 100.0)
                : 0.0f;

            jb.beginObject();
            jb.kv("chapterIndex", static_cast<int>(ci));
            jb.kv("charOffset", globalOffset);
            jb.kv("percent", percent);
            jb.kv("context", context);
            jb.kv("matchStart", matchStart);
            jb.kv("matchLen", static_cast<int>(needle.size()));
            jb.endObject();

            ++matchCount;
            cursorChapter = ci;
            cursorOffset = pos + needle.size();
            searchFrom = cursorOffset;
            if (matchCount >= limit) {
                exhausted = false;
                break;
            }
        }
    }

    jb.endArray();
    jb.kv("total", matchCount);
    jb.kv("hasMore", !exhausted);
    jb.kv("nextChapter", static_cast<int>(cursorChapter));
    jb.kv("nextCharOffset", cursorOffset);
    const float scanned = (totalChars > 0 && cursorChapter < chapters.size())
        ? static_cast<float>(
            std::min(1.0, static_cast<double>(chapters[cursorChapter].charOffset + cursorOffset)
                         / static_cast<double>(totalChars)) * 100.0)
        : 100.0f;
    jb.kv("scannedPercent", scanned);
    jb.endObject();
    return dupString(jb.str());
}

#ifndef READER_ANDROID
const char* reader_search_book(const char* path, const char* keyword) {
    return reader_search_book_page(path, keyword, 0, 0, 200);
}
#endif  // !READER_ANDROID

void reader_release_cache(void) {
    std::lock_guard<std::mutex> lock(g_parserMutex);
    g_parserCache.clear();
}

void reader_free(const char* ptr) {
    std::free(const_cast<char*>(ptr));
}

}  // extern "C"
