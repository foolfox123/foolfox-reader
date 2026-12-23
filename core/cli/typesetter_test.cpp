// ============================================================
// typesetter_test —— 排版分页引擎验证程序
// ============================================================

#include "typesetter.h"
#include "encoding.h"

#include <iostream>
#include <vector>

int main() {
    reader::LayoutConfig cfg;
    cfg.fontSize = 18;
    cfg.lineSpacing = 1.5f;
    cfg.widthPx = 200;   // 窄页，强制多行
    cfg.heightPx = 200;  // 矮页，强制多页
    cfg.marginLeft = 16;
    cfg.marginRight = 16;
    cfg.marginTop = 24;
    cfg.marginBottom = 24;

    // 测试数据：长段落 + 标点在行首风险 + 空行分段
    std::u32string text = reader::utf8ToU32(
        "　　这是一个用于测试排版分页的长段落，包含大量中文字符，"
        "用来验证按宽度拆行以及标点避头尾是否正确，逗号句号引号都不能出现在行首。"
        "这是引用的例子，右引号应该在行尾。"
        "\n"
        "　　第二段内容，验证空行分段后继续分页。"
    );

    reader::Typesetter typesetter(cfg);
    std::vector<reader::Page> pages = typesetter.paginate(text, 100);

    std::cout << "pages: " << pages.size() << '\n';
    for (size_t pi = 0; pi < pages.size(); ++pi) {
        const reader::Page& page = pages[pi];
        std::cout << "--- page " << pi << " lines=" << page.lines.size()
                  << " offset=" << page.startCharOffset << ".." << page.endCharOffset << " ---\n";
        for (const reader::Line& line : page.lines) {
            // 检查行首禁则
            std::u32string u32 = reader::utf8ToU32(line.text);
            bool badStart = !u32.empty() && reader::isForbiddenAtLineStart(u32[0]);
            bool badEnd = !u32.empty() && reader::isForbiddenAtLineEnd(u32.back());
            std::cout << "  y=" << line.y << " off=" << line.charOffset
                      << (badStart ? " [BAD-START]" : "") << (badEnd ? " [BAD-END]" : "")
                      << " | " << line.text << '\n';
        }
    }
    return 0;
}
