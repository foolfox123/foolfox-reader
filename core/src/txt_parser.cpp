// ============================================================
// txt_parser.cpp —— TXT 解析器
// 章节识别 + 智能分段，全部在 Unicode 码点序列上处理。
// ============================================================

#include "txt_parser.h"

#include "encoding.h"
#include "file_util.h"

#include <cctype>
#include <cstdint>

namespace reader {

namespace {

constexpr char32_t kFullWidthSpace = U'\u3000';
// UTF-8 BOM 解码后可能残留在行首（U+FEFF），按空白处理，避免「第一章」识别不到。
constexpr char32_t kBom = U'\uFEFF';

bool isLineBreak(char32_t c) {
    return c == U'\n' || c == U'\r';
}

bool isSpace(char32_t c) {
    return c == U' ' || c == U'\t' || c == kFullWidthSpace || c == kBom;
}

// 中文数字字符集（用于章节号识别）。
// 仿 Anyview：补充 廿/〇/佰/仟/大写壹-玖/拾/佰/仟/零，覆盖繁体与大写数字章节号。
bool isCnDigit(char32_t c) {
    return (c >= U'0' && c <= U'9') ||
           c == U'一' || c == U'二' || c == U'三' || c == U'四' || c == U'五' ||
           c == U'六' || c == U'七' || c == U'八' || c == U'九' || c == U'十' ||
           c == U'百' || c == U'千' || c == U'零' || c == U'两' ||
           c == U'廿' || c == U'〇' || c == U'佰' || c == U'仟' ||
           c == U'壹' || c == U'贰' || c == U'叁' || c == U'肆' || c == U'伍' ||
           c == U'陆' || c == U'柒' || c == U'捌' || c == U'玖' || c == U'拾';
}

// 章节标记字。
bool isChapterMark(char32_t c) {
    return c == U'章' || c == U'节' || c == U'卷' || c == U'部' ||
           c == U'回' || c == U'篇' || c == U'集';
}

// 识别章节标题行：匹配 "第<数字/中文数字>+<章节卷部回篇集>" 及其变体。
// 要求：行的起始（可含空白）即为标题，标题标记后可以是空白、标点或文字。
bool matchChapterTitle(const std::u32string& line, std::string& outTitle) {
    size_t i = 0;
    while (i < line.size() && isSpace(line[i])) {
        ++i;
    }
    if (i >= line.size() || line[i] != U'第') {
        return false;
    }
    ++i;

    // "第" 后允许空白
    while (i < line.size() && isSpace(line[i])) {
        ++i;
    }
    size_t digitStart = i;
    while (i < line.size() && isCnDigit(line[i])) {
        ++i;
    }
    if (i == digitStart) {
        return false;
    }
    while (i < line.size() && isSpace(line[i])) {
        ++i;
    }
    if (i >= line.size() || !isChapterMark(line[i])) {
        return false;
    }
    // 仿 Anyview「回合」排除：标记为「回」且整行含「回合」→ 多为正文叙述，非章节。
    if (line[i] == U'回' && line.find(U"回合") != std::u32string::npos) {
        return false;
    }
    ++i;

    // 标题行不能过长（避免把正文误判为章节）
    if (line.size() > 40) {
        return false;
    }

    // 提取标题：从 "第" 到行尾，去掉首尾空白
    size_t start = 0;
    while (start < line.size() && isSpace(line[start])) {
        ++start;
    }
    size_t end = line.size();
    while (end > start && (isSpace(line[end - 1]) || line[end - 1] == U'\r')) {
        --end;
    }
    // 章节标题一般不以句号/点结尾；"第二章的内容开始了。" 这类正文应排除。
    // 注意：书名号式标题常以「！」「？」收尾（如「第二章驯养关系确立！」），
    // 双段式标题常含逗号/分号（如「第9章：安布雷拉，你们的皇帝回来了」），
    // 标记后也常接「的/是/也」（如「第16章景婷的爱」）。这些都不能误杀。
    if (end > start) {
        char32_t last = line[end - 1];
        if (last == U'。' || last == U'.') {
            return false;
        }
    }
    // 仿 Anyview「回合」排除只挡正文叙述：仅当标记是「回」且整行含「回合」时排除。
    // 「X的回合（番外）」这类标题标记是「章」，不受影响，已在上方判断。
    outTitle = u32ToUtf8(line.substr(start, end - start));
    return true;
}

}  // namespace

bool TxtParser::open(const std::string& path) {
    chapters_.clear();
    spans_.clear();
    fullText_.clear();
    cachedChapterIndex_ = static_cast<size_t>(-1);
    cachedChapterText_.clear();
    title_.clear();
    encoding_.clear();

    std::vector<uint8_t> bytes = readFileBytes(path);
    if (bytes.empty()) {
        return false;
    }

    Encoding enc = detectEncoding(bytes.data(), bytes.size());
    encoding_ = reader::encodingName(enc);
    std::u32string text = decodeBytes(bytes.data(), bytes.size(), enc);

    // 按行扫描，识别章节标题，记录每章起始码点偏移。
    struct ChapterSpan {
        size_t offset;
        std::string title;
    };
    std::vector<ChapterSpan> spans;

    // 仿 Anyview：先全文收集候选，再用全文投票确认章节模式。
    // 前 10 行规则只是候选过滤/防误判，绝不能把文件开头的正文整段裁掉：
    // 许多小说的第一章就在前 10 行，旧实现从第一个候选开始切段，导致第一章整段丢失。
    constexpr size_t kMinChapterHits = 3;   // 命中 < 3 → 整篇单章（防散文/短文误判）

    struct Candidate {
        size_t offset;      // 标题行起始码点偏移
        size_t afterLine;   // 标题行之后（跳过换行）的码点偏移
        std::string title;
    };
    std::vector<Candidate> candidates;

    size_t pos = 0;
    while (pos <= text.size()) {
        size_t lineEnd = pos;
        while (lineEnd < text.size() && !isLineBreak(text[lineEnd])) {
            ++lineEnd;
        }
        std::string title;
        if (matchChapterTitle(text.substr(pos, lineEnd - pos), title)) {
            size_t after = lineEnd;
            if (after < text.size()) {
                if (text[after] == U'\r' && after + 1 < text.size() && text[after + 1] == U'\n') {
                    after += 2;
                } else {
                    after += 1;
                }
            }
            candidates.push_back({pos, after, std::move(title)});
        }
        if (lineEnd >= text.size()) {
            break;
        }
        // 跳过换行
        if (text[lineEnd] == U'\r' && lineEnd + 1 < text.size() && text[lineEnd + 1] == U'\n') {
            pos = lineEnd + 2;
        } else {
            pos = lineEnd + 1;
        }
    }

    // 全文投票：命中数不足则整篇作为单章（在降级之前执行，避免短篇被误合并）。
    if (candidates.size() < kMinChapterHits) {
        candidates.clear();
    }

    // 空标题降级（取代旧的 <100 码点留前删后目录去重）：
    // 若某候选与下一个候选之间只有空白（换行 + 半角/全角/不换行空格、Tab、BOM），
    // 该候选不做标题对待，文字并入上一章末尾；后一个候选上位。
    // 链式向前看一次判定；文件末尾最后一个候选无后继标题，即使后面全空白也保留。
    // 目录页连续标题行因此整体降级并入第一章开头，只留真正有正文的章标题。
    auto onlyBlankBetween = [&text](size_t from, size_t to) {
        for (size_t k = from; k < to; ++k) {
            char32_t c = text[k];
            if (!isLineBreak(c) && c != U' ' && c != U'\t' &&
                c != kFullWidthSpace && c != U'\u00A0' && c != kBom) {
                return false;
            }
        }
        return true;
    };

    for (size_t i = 0; i < candidates.size(); ++i) {
        bool demote = (i + 1 < candidates.size()) &&
                      onlyBlankBetween(candidates[i].afterLine, candidates[i + 1].offset);
        if (!demote) {
            spans.push_back({candidates[i].offset, candidates[i].title});
        }
    }

    // 没有识别到章节：整篇作为单章
    if (spans.empty()) {
        spans.push_back({0, "正文"});
    } else if (spans[0].offset > 0) {
        // 文件开头的封面/简介/站点广告并入第一章，不新增目录项；
        // 目录第一项仍是真正的「第一章」，正文也不会从第二章开始。
        spans[0].offset = 0;
    }

    // 仅生成章节目录与区间；分段与缩进完全由 Kotlin 排版引擎按原文处理。
    fullText_ = std::move(text);
    for (size_t i = 0; i < spans.size(); ++i) {
        size_t begin = spans[i].offset;
        size_t end = (i + 1 < spans.size()) ? spans[i + 1].offset : fullText_.size();
        Chapter ch;
        ch.index = i;
        ch.title = spans[i].title;
        ch.charOffset = begin;
        chapters_.push_back(ch);
        spans_.push_back({begin, end});
    }

    title_ = pathFilename(path);
    // 去掉扩展名
    const size_t dot = title_.find_last_of('.');
    if (dot != std::string::npos) {
        title_.resize(dot);
    }
    return true;
}

const std::vector<Chapter>& TxtParser::chapters() const {
    return chapters_;
}

const std::u32string& TxtParser::chapterText(size_t index) {
    static const std::u32string empty;
    if (index >= spans_.size()) {
        return empty;
    }
    if (cachedChapterIndex_ != index) {
        const auto& span = spans_[index];
        cachedChapterText_ = fullText_.substr(span.first, span.second - span.first);
        cachedChapterIndex_ = index;
    }
    return cachedChapterText_;
}

size_t TxtParser::chapterLength(size_t index) const {
    if (index >= spans_.size()) {
        return 0;
    }
    return spans_[index].second - spans_[index].first;
}

std::string TxtParser::title() const {
    return title_;
}

std::string TxtParser::author() const {
    return {};
}

std::string TxtParser::encodingName() const {
    return encoding_;
}

}  // namespace reader
