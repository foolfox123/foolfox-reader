#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace reader {

// 读取文件全部字节；失败返回空 vector。
std::vector<uint8_t> readFileBytes(const std::string& path);

// 路径末尾的小写扩展名（含点），如 ".txt"；无扩展名返回空串。
std::string pathExtension(const std::string& path);

// 路径中的文件名（含扩展名）。
std::string pathFilename(const std::string& path);

}  // namespace reader
