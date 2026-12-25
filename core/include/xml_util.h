#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace reader {

struct ManifestItem {
    std::string id;
    std::string href;
    std::string mediaType;
};

// NCX 目录点：<content src> 与 <navLabel><text>。
struct NcxNavPoint {
    std::string src;
    std::string title;
};

// 从 container.xml 找 OPF 文件路径（rootfile full-path）。
bool parseContainerOpfPath(const uint8_t* data, size_t len, std::string& out);

// 解析 OPF：提取 spine 顺序（idref 列表）与 manifest 项；tocIdOut 为 spine 的 toc 属性（NCX 的 manifest id）。
bool parseOpf(const uint8_t* data, size_t len,
              std::vector<std::string>& spineIdRefs,
              std::vector<ManifestItem>& manifest,
              std::string* tocIdOut = nullptr);

// 从 NCX 的 navMap 提取所有 navPoint 的 src -> 标题映射。
std::vector<NcxNavPoint> parseNcxNavPoints(const uint8_t* data, size_t len);

// 从 XHTML 提取章节标题：首个 h1~h6，回退 head/title；返回清理后的 UTF-8。
std::string extractXhtmlTitle(const uint8_t* data, size_t len);

// 从 XHTML 提取正文文字（去掉标签与 script/style，保留段落换行），返回 UTF-8。
std::string extractXhtmlText(const uint8_t* data, size_t len);

// 从 OPF 元数据提取 dc:title / dc:creator。
void parseOpfMetadata(const uint8_t* data, size_t len, std::string& title, std::string& author);

// HTML 实体解码（&amp; &lt; &gt; &quot; &apos; &nbsp; 及数字实体）。
std::string decodeHtmlEntities(const std::string& text);

}  // namespace reader
