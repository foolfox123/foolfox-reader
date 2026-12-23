#pragma once

#include <cstddef>
#include <string>
#include <vector>

namespace reader {

// 一行排版结果。text 为 UTF-8；x/y 为像素坐标；charOffset 为该行首字符在章节中的码点偏移。
struct Line {
    std::string text;
    float x = 0.0f;
    float y = 0.0f;
    size_t charOffset = 0;
};

// 图片引用（EPUB）。path 为 ZIP 内路径或本地路径。
struct ImageRef {
    std::string path;
    float x = 0.0f;
    float y = 0.0f;
    float width = 0.0f;
    float height = 0.0f;
};

// 一页。
struct Page {
    std::vector<Line> lines;
    std::vector<ImageRef> images;
    size_t startCharOffset = 0;
    size_t endCharOffset = 0;
};

// 排版配置。
struct LayoutConfig {
    int fontSize = 18;
    float lineSpacing = 1.5f;
    int marginLeft = 16;
    int marginRight = 16;
    int marginTop = 24;
    int marginBottom = 24;
    bool paragraphIndent = true;
    int widthPx = 400;
    int heightPx = 700;
};

// 标点避头尾：返回 true 表示该字符不能出现在行首。
bool isForbiddenAtLineStart(char32_t c);
// 返回 true 表示该字符不能出现在行尾。
bool isForbiddenAtLineEnd(char32_t c);

// 排版分页引擎：纯函数式，相同输入 + 相同配置 → 相同结果。
class Typesetter {
public:
    explicit Typesetter(const LayoutConfig& cfg);

    // 对章节文本分页。baseCharOffset 为该章节首字符在全书中的码点偏移。
    std::vector<Page> paginate(const std::u32string& text, size_t baseCharOffset = 0) const;

private:
    LayoutConfig cfg_;
};

}  // namespace reader
