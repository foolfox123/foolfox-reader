#pragma once

#include <cstddef>
#include <string>
#include <utility>
#include <vector>

#include "book_parser.h"

namespace reader {

class TxtParser : public BookParser {
public:
    bool open(const std::string& path) override;
    const std::vector<Chapter>& chapters() const override;
    const std::u32string& chapterText(size_t index) override;
    size_t chapterLength(size_t index) const override;
    std::string title() const override;
    std::string author() const override;
    std::string encodingName() const override;

private:
    std::vector<Chapter> chapters_;
    // 解码后的全书原始文本与章节区间；分段与缩进完全由 Kotlin 排版引擎处理。
    std::u32string fullText_;
    std::vector<std::pair<size_t, size_t>> spans_;
    // 单章正文缓存：让 chapterText() 返回稳定的 const 引用，避免搜索逐章复制。
    mutable size_t cachedChapterIndex_ = static_cast<size_t>(-1);
    mutable std::u32string cachedChapterText_;
    std::string title_;
    std::string encoding_;
};

}  // namespace reader
