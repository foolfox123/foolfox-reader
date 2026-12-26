#pragma once

#include <string>
#include <vector>

#include "book_parser.h"

namespace reader {

class EpubParser : public BookParser {
public:
    bool open(const std::string& path) override;
    bool openMetaOnly(const std::string& path) override;
    const std::vector<Chapter>& chapters() const override;
    const std::u32string& chapterText(size_t index) override;
    size_t chapterLength(size_t index) const override;
    std::string title() const override;
    std::string author() const override;
    std::string encodingName() const override;

    // EPUB 包内图片路径列表（供排版图片引用）。
    std::vector<std::string> imagePaths() const;

private:
    std::vector<Chapter> chapters_;
    std::vector<std::u32string> chapterTexts_;
    std::vector<std::string> imagePaths_;
    std::string title_;
    std::string author_;
};

}  // namespace reader
