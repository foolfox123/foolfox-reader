#pragma once

#include "reader_export.h"

#include <stddef.h>
#include <stdint.h>

// ============================================================
// 对外统一 C 接口
// 约定：所有返回的字符串均为 JSON，由 reader_free 释放。
//       JNI / NAPI 绑定层只需处理 C 字符串，不接触 C++ 对象。
// ============================================================

#ifdef __cplusplus
extern "C" {
#endif

// 引擎版本信息，JSON: {"version":"0.1.0","abi":1}
READER_API const char* reader_version(void);

// 解析书籍，返回章节列表 JSON。
// 输入 path 为书籍的本地绝对路径（UTF-8）。
// 输出示例：
//   {"format":"txt","chapters":[{"index":0,"title":"第一章","charOffset":0}, ...]}
// 失败时返回 {"error":"..."}。
READER_API const char* reader_parse_book(const char* path);

// 轻量读取书名/作者，不解析正文。TXT 取文件名，EPUB 仅读 OPF 元数据。
READER_API const char* reader_parse_meta(const char* path);

// 取指定章节正文，返回 {"text":"正文UTF-8","charOffset":N} 或 {"error":"..."}。
// 阅读页渲染需要先取得章节文本，再交给 reader_paginate 排版。
READER_API const char* reader_chapter_text(const char* path, int index);

// 取指定章节的 Unicode 码点数组（Android 阅读页直传，避免 UTF-8/JSON 多次拷贝）。
// out 为调用方缓冲区，capacity 为其码点容量。返回实际码点数；
// 若返回值 > capacity 表示缓冲区不足，out 未被写入，调用方按返回值重新分配后重试；失败返回 -1。
READER_API int reader_chapter_cps(const char* path, int index, int32_t* out, int capacity);

// 排版分页，返回页数据 JSON。
// chapterJson 为章节文本对象，configJson 为排版配置对象，字段见 docs/API.md。
// 输出示例：
//   {"pages":[{"lines":[{"text":"...","x":16.0,"y":24.0,"charOffset":0}, ...],"images":[]}, ...]}
READER_API const char* reader_paginate(const char* chapterJson, const char* configJson);

// 全书搜索关键词，返回匹配列表 JSON（兼容包装，等价于从第 0 章 0 偏移起取 200 条）。
// keyword 为 UTF-8 关键词；在码点层面匹配，支持中文。
// 输出示例：
//   {"matches":[{"chapterIndex":0,"charOffset":123,"percent":1.88,
//     "context":"前文关键词后文","matchStart":8,"matchLen":2}, ...], "total":1,
//     "hasMore":false, "nextChapter":0, "nextCharOffset":125, "scannedPercent":100.0}
// 其中 charOffset 为全书码点偏移（用于定位锚点），matchStart/matchLen 为关键词在 context 中的码点范围（供 UI 高亮）。
READER_API const char* reader_search_book(const char* path, const char* keyword);

// 游标式分批全书搜索：从 startChapter 章的章内码点偏移 startCharOffset 起，
// 最多返回 maxMatches 条，并把续扫游标与扫描进度一并返回。
// 输出在 reader_search_book 的 matches/total 基础上增加：
//   hasMore（是否可能还有后续命中）、nextChapter、nextCharOffset（章内码点偏移）、
//   scannedPercent（游标位置占全书比例 0~100）。
// 分批调用时把上一批的 nextChapter/nextCharOffset 原样传回，直到 hasMore 为 false。
READER_API const char* reader_search_book_page(
    const char* path, const char* keyword,
    int startChapter, size_t startCharOffset, int maxMatches);

// 释放解析器缓存（内存紧张时由上层调用），不影响已返回的字符串。
READER_API void reader_release_cache(void);

// 释放由上述接口返回的字符串。
READER_API void reader_free(const char* ptr);

#ifdef __cplusplus
}
#endif
