// ============================================================
// epub_parser.cpp —— EPUB 解析器
// 流程：container.xml -> OPF -> spine 顺序 -> XHTML 正文 -> UTF-8 文本
// ============================================================

#include "epub_parser.h"

#include "encoding.h"
#include "file_util.h"
#include "xml_util.h"
#include "zip_reader.h"

#include <vector>

namespace reader {

namespace {

std::string baseDirOf(const std::string& path) {
    const size_t slash = path.find_last_of('/');
    return (slash == std::string::npos) ? std::string() : path.substr(0, slash);
}

std::string joinPath(const std::string& base, const std::string& rel) {
    std::string r = rel;
    while (!r.empty() && r[0] == '/') {
        r.erase(r.begin());
    }
    while (r.size() >= 2 && r[0] == '.' && r[1] == '/') {
        r.erase(0, 2);
    }
    if (base.empty()) {
        return r;
    }
    return base + "/" + r;
}

}  // namespace

bool EpubParser::open(const std::string& path) {
    chapters_.clear();
    chapterTexts_.clear();
    imagePaths_.clear();
    title_.clear();
    author_.clear();

    ZipReader zip;
    if (!zip.open(path)) {
        return false;
    }

    // 1. container.xml -> OPF 路径
    std::string containerPath;
    if (!zip.findBySuffix("META-INF/container.xml", containerPath)) {
        return false;
    }
    std::vector<uint8_t> containerData;
    if (!zip.readFile(containerPath, containerData)) {
        return false;
    }
    std::string opfPath;
    if (!parseContainerOpfPath(containerData.data(), containerData.size(), opfPath)) {
        return false;
    }
    // 若 OPF 路径带前导 "/"，去掉
    while (!opfPath.empty() && opfPath[0] == '/') {
        opfPath.erase(opfPath.begin());
    }
    std::vector<uint8_t> opfData;
    if (!zip.readFile(opfPath, opfData)) {
        return false;
    }

    // 2. OPF -> spine + manifest + 元数据
    std::vector<std::string> spine;
    std::vector<ManifestItem> manifest;
    if (!parseOpf(opfData.data(), opfData.size(), spine, manifest)) {
        return false;
    }
    parseOpfMetadata(opfData.data(), opfData.size(), title_, author_);
    if (title_.empty()) {
        title_ = pathFilename(path);
        const size_t dot = title_.find_last_of('.');
        if (dot != std::string::npos) {
            title_.resize(dot);
        }
    }

    const std::string opfBase = baseDirOf(opfPath);

    // 3. 按 spine 顺序提取章节
    size_t charOffset = 0;
    for (size_t i = 0; i < spine.size(); ++i) {
        const std::string& idref = spine[i];
        std::string href;
        for (const ManifestItem& item : manifest) {
            if (item.id == idref) {
                href = item.href;
                break;
            }
        }
        if (href.empty()) {
            continue;
        }
        const std::string chapterPath = joinPath(opfBase, href);
        std::vector<uint8_t> chapterData;
        if (!zip.readFile(chapterPath, chapterData)) {
            continue;
        }

        std::string text = extractXhtmlText(chapterData.data(), chapterData.size());
        std::u32string u32 = utf8ToU32(text);

        Chapter ch;
        ch.index = chapters_.size();
        ch.title = "第 " + std::to_string(ch.index + 1) + " 节";
        ch.charOffset = charOffset;
        charOffset += u32.size();
        chapters_.push_back(ch);
        chapterTexts_.push_back(u32);
    }

    // 4. 收集图片路径（仅 CLI 测试使用；Android 排版不渲染图片，省一次 zip 目录遍历）
#ifndef READER_ANDROID
    for (const std::string& name : zip.fileNames()) {
        const std::string ext = pathExtension(name);
        if (ext == ".jpg" || ext == ".jpeg" || ext == ".png" || ext == ".gif" || ext == ".svg") {
            imagePaths_.push_back(name);
        }
    }
#endif

    return !chapters_.empty();
}

const std::vector<Chapter>& EpubParser::chapters() const {
    return chapters_;
}

std::u32string EpubParser::chapterText(size_t index) {
    if (index >= chapterTexts_.size()) {
        return {};
    }
    return chapterTexts_[index];
}

size_t EpubParser::chapterLength(size_t index) const {
    if (index >= chapterTexts_.size()) {
        return 0;
    }
    return chapterTexts_[index].size();
}

bool EpubParser::openMetaOnly(const std::string& path) {
    chapters_.clear();
    chapterTexts_.clear();
    imagePaths_.clear();
    title_.clear();
    author_.clear();

    ZipReader zip;
    if (!zip.open(path)) {
        return false;
    }
    std::string containerPath;
    if (!zip.findBySuffix("META-INF/container.xml", containerPath)) {
        return false;
    }
    std::vector<uint8_t> containerData;
    if (!zip.readFile(containerPath, containerData)) {
        return false;
    }
    std::string opfPath;
    if (!parseContainerOpfPath(containerData.data(), containerData.size(), opfPath)) {
        return false;
    }
    while (!opfPath.empty() && opfPath[0] == '/') {
        opfPath.erase(opfPath.begin());
    }
    std::vector<uint8_t> opfData;
    if (!zip.readFile(opfPath, opfData)) {
        return false;
    }
    parseOpfMetadata(opfData.data(), opfData.size(), title_, author_);
    if (title_.empty()) {
        title_ = pathFilename(path);
        const size_t dot = title_.find_last_of('.');
        if (dot != std::string::npos) {
            title_.resize(dot);
        }
    }
    return true;
}

std::string EpubParser::title() const {
    return title_;
}

std::string EpubParser::author() const {
    return author_;
}

std::string EpubParser::encodingName() const {
    return "UTF-8";
}

std::vector<std::string> EpubParser::imagePaths() const {
    return imagePaths_;
}

}  // namespace reader
