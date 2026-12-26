#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>

namespace reader {

// 支持的文本编码。UNKNOWN 表示无法可靠识别，调用方应回退 UTF-8。
enum class Encoding {
    UTF8,
    UTF16LE,
    UTF16BE,
    GBK,
    BIG5,
    UNKNOWN,
};

// 编码识别：先查 BOM；无 BOM 时按特征字节统计推断。
Encoding detectEncoding(const uint8_t* data, size_t len);

// 将字节流解码为 Unicode 码点序列（std::u32string，每个元素为一个码点）。
// enc 为 UNKNOWN 时按 UTF-8 处理（任务书约定的回退策略）。
// 无法解码的字节序列替换为 U+FFFD，不抛异常。
std::u32string decodeBytes(const uint8_t* data, size_t len, Encoding enc);

// 编码名，便于 JSON 输出与调试。
const char* encodingName(Encoding enc);

// UTF-8 与 Unicode 码点序列互转（供各模块复用）。
std::u32string utf8ToU32(const std::string& text);
std::string u32ToUtf8(std::u32string_view text);

}  // namespace reader
