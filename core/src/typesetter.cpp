// ============================================================
// typesetter.cpp —— 排版分页引擎
// 纯函数式：相同输入 + 相同配置 -> 相同分页结果。
// ============================================================

#include "typesetter.h"

#include "encoding.h"  // u32ToUtf8

#include <algorithm>
#include <cmath>

namespace reader {

namespace {

// 估算码点宽度（以 em 为单位）：CJK 全角 1.0，ASCII 半角 0.5。
float charWidthEm(char32_t c) {
    if (c < 0x80) {
        return 0.5f;
    }
    // 常见全角标点与 CJK 统一表意文字
    if ((c >= 0x2E80 && c <= 0x9FFF) ||
        (c >= 0xAC00 && c <= 0xD7AF) ||
        (c >= 0xF900 && c <= 0xFAFF) ||
        (c >= 0xFF01 && c <= 0xFF60) ||
        (c >= 0x3000 && c <= 0x303F)) {
        return 1.0f;
    }
    return 0.5f;
}

bool isLineBreak(char32_t c) {
    return c == U'\n' || c == U'\r';
}

// 已在 typesetter.h 声明，这里实现
}  // namespace

bool isForbiddenAtLineStart(char32_t c) {
    // 行首禁则：句号、逗号、顿号、分号、冒号、问号、感叹号、右引号、右括号、右书名号等
    return c == U'。' || c == U'，' || c == U'、' || c == U'；' || c == U'：' ||
           c == U'？' || c == U'！' || c == U'）' || c == U'』' || c == U'」' ||
           c == U'》' || c == U'】' || c == U'”' || c == U'’' ||
           c == U'.' || c == U',' || c == U';' || c == U':' || c == U'?' || c == U'!' ||
           c == U')' || c == U']' || c == U'}';
}

bool isForbiddenAtLineEnd(char32_t c) {
    // 行尾禁则：左引号、左括号、左书名号等
    return c == U'（' || c == U'‘' || c == U'“' || c == U'『' || c == U'「' ||
           c == U'《' || c == U'【' || c == U'（' ||
           c == U'(' || c == U'[' || c == U'{';
}

Typesetter::Typesetter(const LayoutConfig& cfg) : cfg_(cfg) {}

std::vector<Page> Typesetter::paginate(const std::u32string& text, size_t baseCharOffset) const {
    std::vector<Page> pages;

    const float fontSize = static_cast<float>(cfg_.fontSize);
    const float lineHeight = fontSize * cfg_.lineSpacing;
    const float contentWidth = static_cast<float>(cfg_.widthPx - cfg_.marginLeft - cfg_.marginRight);
    const float contentHeight = static_cast<float>(cfg_.heightPx - cfg_.marginTop - cfg_.marginBottom);
    if (contentWidth <= 0 || contentHeight <= 0 || lineHeight <= 0) {
        return pages;
    }
    const float maxCharsEm = contentWidth / fontSize;  // 每行可容纳的 em 数

    // 按段落切分（保留每段的起始码点偏移）
    struct Para {
        std::u32string text;
        size_t offset;
    };
    std::vector<Para> paras;
    {
        size_t i = 0;
        size_t paraStart = 0;
        while (i < text.size()) {
            if (isLineBreak(text[i])) {
                paras.push_back({text.substr(paraStart, i - paraStart), paraStart});
                // 跳过连续换行
                while (i < text.size() && isLineBreak(text[i])) {
                    ++i;
                }
                paraStart = i;
            } else {
                ++i;
            }
        }
        if (paraStart < text.size()) {
            paras.push_back({text.substr(paraStart), paraStart});
        } else if (text.empty()) {
            paras.push_back({U"", 0});
        }
    }

    // 当前页
    Page currentPage;
    float y = static_cast<float>(cfg_.marginTop);
    size_t linesInPage = 0;
    size_t pageStartOffset = 0;
    bool pageHasContent = false;

    size_t lastLineEndOffset = 0;  // 本页最后一行的末尾码点偏移

    auto newPage = [&]() {
        if (pageHasContent) {
            currentPage.startCharOffset = baseCharOffset + pageStartOffset;
            currentPage.endCharOffset = baseCharOffset + lastLineEndOffset;
            pages.push_back(currentPage);
        }
        currentPage = Page();
        y = static_cast<float>(cfg_.marginTop);
        linesInPage = 0;
        pageHasContent = false;
    };

    for (const Para& para : paras) {
        if (para.text.empty()) {
            // 空行：占一行高度
            if (linesInPage > 0 && y + lineHeight > cfg_.marginTop + contentHeight) {
                newPage();
            }
            y += lineHeight;
            ++linesInPage;
            pageHasContent = true;
            continue;
        }

        // 段首缩进：补两个全角空格（估算宽度 2em）
        std::u32string paraText = para.text;
        size_t paraOffset = para.offset;
        float indentEm = 0.0f;
        if (cfg_.paragraphIndent && paraText.size() >= 2 &&
            paraText[0] == U'\u3000' && paraText[1] == U'\u3000') {
            indentEm = 2.0f;  // 文本中已有全角空格缩进
        }

        // 逐行拆分
        size_t pos = 0;
        while (pos < paraText.size()) {
            float usedEm = (pos == 0) ? indentEm : 0.0f;
            size_t lineStart = pos;

            while (pos < paraText.size()) {
                char32_t c = paraText[pos];
                float w = charWidthEm(c);
                if (usedEm + w > maxCharsEm) {
                    break;  // 放不下
                }
                usedEm += w;
                ++pos;
            }

            // 标点避头尾（挤压法）：
            // 若下一个字符是行首禁则标点，把它挤到当前行末尾（允许略微超宽），
            // 避免标点孤立在下一行开头。
            size_t lineEnd = pos;
            while (lineEnd < paraText.size() && isForbiddenAtLineStart(paraText[lineEnd])) {
                ++lineEnd;
                ++pos;
            }

            // 行尾禁则：若行尾是左括号/左引号等，把它移到下一行
            while (lineEnd > lineStart && isForbiddenAtLineEnd(paraText[lineEnd - 1])) {
                --lineEnd;
                --pos;
            }

            if (lineEnd == lineStart) {
                // 单个字符超宽，强制放一个
                lineEnd = lineStart + 1;
                pos = lineEnd;
            }

            // 检查是否需要换页
            if (linesInPage > 0 && y + lineHeight > cfg_.marginTop + contentHeight) {
                newPage();
                pageStartOffset = paraOffset + lineStart;
            }

            // 生成行
            Line line;
            line.text = u32ToUtf8(paraText.substr(lineStart, lineEnd - lineStart));
            line.x = static_cast<float>(cfg_.marginLeft);
            line.y = y;
            line.charOffset = baseCharOffset + paraOffset + lineStart;
            currentPage.lines.push_back(line);
            lastLineEndOffset = paraOffset + lineEnd;

            y += lineHeight;
            ++linesInPage;
            pageHasContent = true;

            if (!pageHasContent) {
                pageStartOffset = paraOffset + lineStart;
            }
        }
    }

    // 最后一页
    if (pageHasContent) {
        currentPage.startCharOffset = baseCharOffset + pageStartOffset;
        currentPage.endCharOffset = baseCharOffset + lastLineEndOffset;
        pages.push_back(currentPage);
    }

    return pages;
}

}  // namespace reader
