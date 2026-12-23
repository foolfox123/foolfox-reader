#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace reader {

// 轻量 ZIP 读取封装（基于 miniz），仅用于 EPUB 解包。
class ZipReader {
public:
    ~ZipReader();

    bool open(const std::string& path);
    void close();

    // 列出所有文件名（含路径）。
    std::vector<std::string> fileNames() const;

    // 按文件名读取文件内容，失败返回 false。exact 为 ZIP 内的完整路径。
    bool readFile(const std::string& exact, std::vector<uint8_t>& out) const;

    // 查找路径以 suffix 结尾的文件名（如 "META-INF/container.xml"），返回完整路径。
    bool findBySuffix(const std::string& suffix, std::string& out) const;

private:
    void* archive_ = nullptr;  // mz_zip_archive*
};

}  // namespace reader
