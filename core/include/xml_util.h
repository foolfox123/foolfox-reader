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

// 从 container.xml 找 OPF 文件路径（rootfile full-path）。
bool parseContainerOpfPath(const uint8_t* data, size_t len, std::string& out);

// 解析 OPF：提取 spine 顺序（idref 列表）与 manifest 项。
bool parseOpf(const uint8_t* data, size_t len,
              std::vector<std::string>& spineIdRefs,
              std::vector<ManifestItem>& manifest);

// 从 XHTML 提取正文文字（去掉标签与 script/style，保留段落换行），返回 UTF-8。
std::string extractXhtmlText(const uint8_t* data, size_t len);

// 从 OPF 元数据提取 dc:title / dc:creator。
void parseOpfMetadata(const uint8_t* data, size_t len, std::string& title, std::string& author);

// HTML 实体解码（&amp; &lt; &gt; &quot; &apos; &nbsp; 及数字实体）。
std::string decodeHtmlEntities(const std::string& text);

}  // namespace reader
