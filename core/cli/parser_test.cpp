// ============================================================
// parser_test —— TXT 解析器验证程序
// 打印章节列表与每章正文（UTF-8），用于人工与脚本核对。
// 用法：parser_test <txt-file>
// ============================================================

#include "txt_parser.h"
#include "encoding.h"  // u32ToUtf8

#include <iostream>
#include <string>
#include <string_view>

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "usage: parser_test <txt-file>\n";
        return 2;
    }

    reader::TxtParser parser;
    if (!parser.open(argv[1])) {
        std::cerr << "failed to open: " << argv[1] << '\n';
        return 1;
    }

    std::cout << "title: " << parser.title() << '\n';
    std::cout << "encoding: " << parser.encodingName() << '\n';
    std::vector<reader::Chapter> chapters = parser.chapters();
    std::cout << "chapters: " << chapters.size() << '\n';

    for (const reader::Chapter& ch : chapters) {
        std::cout << "--- [" << ch.index << "] " << ch.title
                  << " (offset=" << ch.charOffset << ") ---\n";
        std::u32string_view text = parser.chapterView(ch.index);
        std::cout << reader::u32ToUtf8(text) << '\n';
    }
    return 0;
}
