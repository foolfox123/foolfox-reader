// ============================================================
// file_util.cpp —— 文件读取与路径工具
// ============================================================

#include "file_util.h"

#include <algorithm>
#include <fstream>
#include <iterator>

namespace reader {

std::vector<uint8_t> readFileBytes(const std::string& path) {
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in) {
        return {};
    }
    const std::streamoff size = in.tellg();
    if (size < 0) {
        return {};
    }
    std::vector<uint8_t> out(static_cast<size_t>(size));
    in.seekg(0, std::ios::beg);
    if (!in.read(reinterpret_cast<char*>(out.data()), size)) {
        // 文件在读取期间被截断时按实际读取长度收尾
        out.resize(static_cast<size_t>(in.gcount()));
    }
    return out;
}

std::string pathExtension(const std::string& path) {
    const size_t slash = path.find_last_of("/\\");
    const size_t dot = path.find_last_of('.');
    if (dot == std::string::npos || (slash != std::string::npos && dot < slash)) {
        return {};
    }
    std::string ext = path.substr(dot);
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return ext;
}

std::string pathFilename(const std::string& path) {
    const size_t slash = path.find_last_of("/\\");
    return (slash == std::string::npos) ? path : path.substr(slash + 1);
}

}  // namespace reader
