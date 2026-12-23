// ============================================================
// encoding_test —— 编码识别与解码验证程序
// 读取测试样例，输出检测到的编码名，并把解码后的码点写回 UTF-8 文件。
// 用法：encoding_test <input> <output-utf8>
// ============================================================

#include "encoding.h"

#include <cstdint>
#include <fstream>
#include <iostream>
#include <iterator>
#include <string>
#include <vector>

namespace {

std::vector<uint8_t> readAll(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    return std::vector<uint8_t>((std::istreambuf_iterator<char>(in)),
                                std::istreambuf_iterator<char>());
}

// 将 Unicode 码点序列编码为 UTF-8。
std::string toUtf8(const std::u32string& text) {
    std::string out;
    for (char32_t cp : text) {
        if (cp <= 0x7F) {
            out.push_back(static_cast<char>(cp));
        } else if (cp <= 0x7FF) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp <= 0xFFFF) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return out;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "usage: encoding_test <input> <output-utf8>\n";
        return 2;
    }

    std::vector<uint8_t> data = readAll(argv[1]);
    reader::Encoding enc = reader::detectEncoding(data.data(), data.size());
    std::cout << "encoding: " << reader::encodingName(enc) << '\n';

    std::u32string text = reader::decodeBytes(data.data(), data.size(), enc);
    std::cout << "codepoints: " << text.size() << '\n';

    std::string utf8 = toUtf8(text);
    std::ofstream out(argv[2], std::ios::binary);
    out.write(utf8.data(), static_cast<std::streamsize>(utf8.size()));

    return 0;
}
