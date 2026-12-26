// ============================================================
// epub_parser.cpp —— EPUB 解析器
// 流程：container.xml -> OPF -> spine 顺序 -> XHTML 正文 -> UTF-8 文本
// ============================================================

#include "epub_parser.h"

#include "encoding.h"
#include "file_util.h"
#include "xml_util.h"
#include "zip_reader.h"

#include <cctype>
#include <unordered_map>
#include <vector>

namespace reader {

namespace {

std::string baseDirOf(const std::string& path) {
    const size_t slash = path.find_last_of('/');
    return (slash == std::string::npos) ? std::string() : path.substr(0, slash);
}

std::string toLowerAscii(const std::string& s) {
    std::string out = s;
    for (char& c : out) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return out;
}

// 规范化 ZIP 内相对路径，支持 "./" 与 "../" 回退。
std::string joinPath(const std::string& base, const std::string& rel) {
    const std::string combined = (base.empty() || (!rel.empty() && rel[0] == '/'))
        ? rel : (base + "/" + rel);
    std::vector<std::string> parts;
    size_t i = 0;
    while (i < combined.size()) {
        const size_t slash = combined.find('/', i);
        const std::string seg = (slash == std::string::npos)
            ? combined.substr(i) : combined.substr(i, slash - i);
        if (seg.empty() || seg == ".") {
            // 忽略
        } else if (seg == "..") {
            if (!parts.empty()) parts.pop_back();
        } else {
            parts.push_back(seg);
        }
        if (slash == std::string::npos) break;
        i = slash + 1;
    }
    std::string out;
    for (const std::string& p : parts) {
        if (!out.empty()) out.push_back('/');
        out += p;
    }
    return out;
}

size_t nonSpaceCodePoints(const std::u32string& s) {
    size_t n = 0;
    for (char32_t c : s) {
        if (c != U' ' && c != U'\t' && c != U'\r' && c != U'\n' &&
            c != U'\u3000' && c != U'\uFEFF') {
            ++n;
        }
    }
    return n;
}

// 保守的封面特征：manifest id / 文件href / NCX标题含 cover/封面。
bool looksLikeCoverEntry(const std::string& id, const std::string& href, const std::string& ncxTitle) {
    const std::string hay = toLowerAscii(id) + " " + toLowerAscii(href) + " " + toLowerAscii(ncxTitle);
    return hay.find("cover") != std::string::npos || ncxTitle.find("封面") != std::string::npos;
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
    std::string tocId;
    if (!parseOpf(opfData.data(), opfData.size(), spine, manifest, &tocId)) {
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

    // 2b. 定位 NCX（优先 spine toc 属性 -> manifest 类型 -> 任意 .ncx），建立 路径/文件名 -> 真标题 映射
    std::string ncxPath;
    for (const ManifestItem& item : manifest) {
        if (!tocId.empty() && item.id == tocId) {
            ncxPath = joinPath(opfBase, item.href);
            break;
        }
    }
    if (ncxPath.empty()) {
        for (const ManifestItem& item : manifest) {
            if (item.mediaType == "application/x-dtbncx+xml") {
                ncxPath = joinPath(opfBase, item.href);
                break;
            }
        }
    }
    if (ncxPath.empty()) {
        std::string found;
        if (zip.findBySuffix(".ncx", found)) {
            ncxPath = found;
        }
    }
    std::unordered_map<std::string, std::string> ncxTitles;
    std::unordered_map<std::string, std::string> ncxBaseTitles;
    if (!ncxPath.empty()) {
        std::vector<uint8_t> ncxData;
        if (zip.readFile(ncxPath, ncxData)) {
            const std::string ncxBase = baseDirOf(ncxPath);
            for (const NcxNavPoint& np : parseNcxNavPoints(ncxData.data(), ncxData.size())) {
                if (np.title.empty()) continue;
                const std::string key = joinPath(ncxBase, np.src);
                ncxTitles[key] = np.title;
                ncxBaseTitles[pathFilename(key)] = np.title;
            }
        }
    }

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

        // 保守跳过封面页：仅 spine 首项、名称/标签像封面、且正文去空白 ≤ 60 码点；
        // 被跳过的页不计入 charOffset，保证全局偏移与章节正文始终自洽。
        std::string ncxTitle;
        auto ncxIt = ncxTitles.find(chapterPath);
        if (ncxIt != ncxTitles.end()) ncxTitle = ncxIt->second;
        else {
            auto baseIt = ncxBaseTitles.find(pathFilename(chapterPath));
            if (baseIt != ncxBaseTitles.end()) ncxTitle = baseIt->second;
        }
        if (i == 0 && spine.size() > 1 &&
            looksLikeCoverEntry(idref, chapterPath, ncxTitle) &&
            nonSpaceCodePoints(u32) <= 60) {
            continue;
        }

        // 真标题优先级：NCX <navLabel><text> -> XHTML 首个 h1~h6 / <title> -> 「第 N 节」
        std::string chTitle;
        if (!ncxTitle.empty() && utf8ToU32(ncxTitle).size() <= 80) {
            chTitle = ncxTitle;
        } else {
            const std::string htmlTitle = extractXhtmlTitle(chapterData.data(), chapterData.size());
            if (!htmlTitle.empty() && utf8ToU32(htmlTitle).size() <= 80) {
                chTitle = htmlTitle;
            } else if (!ncxTitle.empty()) {
                chTitle = ncxTitle.substr(0, 240); // 异常超长标题兜底截断
            }
        }
        if (chTitle.empty()) {
            chTitle = "第 " + std::to_string(chapters_.size() + 1) + " 节";
        }

        Chapter ch;
        ch.index = chapters_.size();
        ch.title = chTitle;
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

const std::u32string& EpubParser::chapterText(size_t index) {
    static const std::u32string empty;
    if (index >= chapterTexts_.size()) {
        return empty;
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
