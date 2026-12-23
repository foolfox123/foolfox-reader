// ============================================================
// zip_reader.cpp —— ZIP 读取封装（miniz）
// ============================================================

#include "zip_reader.h"

#include "miniz.h"

#include <cstring>

namespace reader {

ZipReader::~ZipReader() {
    close();
}

bool ZipReader::open(const std::string& path) {
    close();
    mz_zip_archive* zip = new mz_zip_archive();
    std::memset(zip, 0, sizeof(*zip));
    if (!mz_zip_reader_init_file(zip, path.c_str(), 0)) {
        delete zip;
        return false;
    }
    archive_ = zip;
    return true;
}

void ZipReader::close() {
    if (archive_ != nullptr) {
        mz_zip_archive* zip = static_cast<mz_zip_archive*>(archive_);
        mz_zip_reader_end(zip);
        delete zip;
        archive_ = nullptr;
    }
}

std::vector<std::string> ZipReader::fileNames() const {
    std::vector<std::string> names;
    if (archive_ == nullptr) {
        return names;
    }
    mz_zip_archive* zip = static_cast<mz_zip_archive*>(archive_);
    const mz_uint count = mz_zip_reader_get_num_files(zip);
    names.reserve(count);
    for (mz_uint i = 0; i < count; ++i) {
        char buf[MZ_ZIP_MAX_ARCHIVE_FILENAME_SIZE];
        const mz_uint len = mz_zip_reader_get_filename(zip, i, buf, sizeof(buf));
        // miniz 返回的 len 包含结尾 NUL，需去掉
        size_t nameLen = len;
        if (nameLen > 0 && buf[nameLen - 1] == '\0') {
            --nameLen;
        }
        if (nameLen > 0) {
            names.emplace_back(buf, nameLen);
        }
    }
    return names;
}

bool ZipReader::readFile(const std::string& exact, std::vector<uint8_t>& out) const {
    if (archive_ == nullptr) {
        return false;
    }
    mz_zip_archive* zip = static_cast<mz_zip_archive*>(archive_);
    const int index = mz_zip_reader_locate_file(zip, exact.c_str(), nullptr, 0);
    if (index < 0) {
        return false;
    }
    size_t size = 0;
    void* data = mz_zip_reader_extract_to_heap(zip, static_cast<mz_uint>(index), &size, 0);
    if (data == nullptr) {
        return false;
    }
    out.assign(static_cast<uint8_t*>(data), static_cast<uint8_t*>(data) + size);
    mz_free(data);
    return true;
}

bool ZipReader::findBySuffix(const std::string& suffix, std::string& out) const {
    for (const std::string& name : fileNames()) {
        if (name.size() >= suffix.size() &&
            name.compare(name.size() - suffix.size(), suffix.size(), suffix) == 0) {
            out = name;
            return true;
        }
    }
    return false;
}

}  // namespace reader
