// ============================================================
// reader_cli —— C++ 引擎命令行测试程序
// 验证统一 C 接口（经 DLL 导出）可调用、返回合法 JSON。
// 用法：reader_cli <book-path>
// ============================================================

#include "reader_core.h"

#include <iostream>
#include <string>

int main(int argc, char** argv) {
    std::cout << "reader_cli (reader_core)\n";

    const char* version = reader_version();
    std::cout << "version: " << (version != nullptr ? version : "(null)") << '\n';
    reader_free(version);

    if (argc < 2) {
        std::cout << "usage: reader_cli <book-path>\n";
        return 0;
    }

    const char* path = argv[1];
    const char* parsed = reader_parse_book(path);
    std::cout << "\n=== parse_book ===\n"
              << (parsed != nullptr ? parsed : "(null)") << '\n';

    // 取第 0 章正文，再交给 paginate（模拟阅读页真实链路）
    const char* chapter = reader_chapter_text(path, 0);
    std::cout << "\n=== chapter_text(0) ===\n"
              << (chapter != nullptr ? chapter : "(null)") << '\n';

    const char* configJson = "{\"fontSize\":18,\"lineSpacing\":1.5,\"marginLeft\":16,\"marginRight\":16,"
                             "\"marginTop\":24,\"marginBottom\":24,\"paragraphIndent\":true,"
                             "\"widthPx\":200,\"heightPx\":200}";
    const char* pages = reader_paginate(chapter, configJson);
    std::cout << "\n=== paginate ===\n"
              << (pages != nullptr ? pages : "(null)") << '\n';

    // 若有第三个参数，作为关键词验证搜索接口
    if (argc >= 3) {
        const char* search = reader_search_book(path, argv[2]);
        std::cout << "\n=== search('" << argv[2] << "') ===\n"
                  << (search != nullptr ? search : "(null)") << '\n';
        reader_free(search);
    }

    reader_free(parsed);
    reader_free(chapter);
    reader_free(pages);
    return 0;
}
