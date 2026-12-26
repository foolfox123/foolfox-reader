#pragma once

#include <cstddef>
#include <string>
#include <string_view>
#include <vector>

namespace reader {

// 章节信息：index 为序号，title 为标题，charOffset 为章节首字符在全书文本中的码点偏移。
struct Chapter {
    size_t index = 0;
    std::string title;   // UTF-8
    size_t charOffset = 0;
};

// Parser 抽象基类：TXT / EPUB 各自实现。
// 约定：open() 后 chapters() 与 chapterView() 才有效。
class BookParser {
public:
    virtual ~BookParser() = default;

    // 打开书籍文件，成功返回 true。
    virtual bool open(const std::string& path) = 0;

    // 只读元数据（书名/作者），不解析正文。默认不支持。
    virtual bool openMetaOnly(const std::string& path) { return open(path); }

    // 返回章节列表（const 引用，避免每次 JNI 调用复制整张表）。
    virtual const std::vector<Chapter>& chapters() const = 0;

    // 返回指定章节的正文视图（Unicode 码点序列，零拷贝；视图在 parser 存活期间有效）。
    virtual std::u32string_view chapterView(size_t index) = 0;

    // 返回指定章节的码点长度，不复制正文（供全书总字数统计）。
    virtual size_t chapterLength(size_t index) const = 0;

    // 书名（从文件名或 EPUB 元数据提取）。
    virtual std::string title() const = 0;

    // 作者（EPUB 元数据；TXT 为空）。
    virtual std::string author() const = 0;

    // 检测到的编码名，便于 UI 显示与手动切换。
    virtual std::string encodingName() const = 0;
};

}  // namespace reader
