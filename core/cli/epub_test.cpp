// ============================================================
// epub_test —— EPUB 解析器验证程序
// 用法：epub_test <epub-file>
// ============================================================

#include "epub_parser.h"
#include "encoding.h"  // u32ToUtf8

#include <iostream>

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "usage: epub_test <epub-file>\n";
        return 2;
    }

    reader::EpubParser parser;
    if (!parser.open(argv[1])) {
        std::cerr << "failed to open: " << argv[1] << '\n';
        return 1;
    }

    std::cout << "title: " << parser.title() << '\n';
    std::cout << "author: " << parser.author() << '\n';
    std::cout << "encoding: " << parser.encodingName() << '\n';
    std::vector<reader::Chapter> chapters = parser.chapters();
    std::cout << "chapters: " << chapters.size() << '\n';
    std::cout << "images: " << parser.imagePaths().size() << '\n';

    for (const reader::Chapter& ch : chapters) {
        std::cout << "--- [" << ch.index << "] " << ch.title
                  << " (offset=" << ch.charOffset << ") ---\n";
        std::cout << reader::u32ToUtf8(parser.chapterText(ch.index)) << '\n';
    }
    return 0;
}
