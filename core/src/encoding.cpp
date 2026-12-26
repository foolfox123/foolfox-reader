// ============================================================
// encoding.cpp —— 编码识别与解码
// 纯 C++ 实现，无平台 API 依赖，可在 Windows / Android NDK / HarmonyOS NDK 编译。
// GBK / BIG5 使用 gen_encoding_tables.py 生成的静态查表。
// ============================================================

#include "encoding.h"

#include "encoding_tables.h"

#include <vector>

namespace reader {

namespace {

constexpr uint8_t kBomUtf8[] = {0xEF, 0xBB, 0xBF};
constexpr uint8_t kBomUtf16LE[] = {0xFF, 0xFE};
constexpr uint8_t kBomUtf16BE[] = {0xFE, 0xFF};

bool startsWith(const uint8_t* data, size_t len, const uint8_t* bom, size_t bomLen) {
    if (len < bomLen) {
        return false;
    }
    for (size_t i = 0; i < bomLen; ++i) {
        if (data[i] != bom[i]) {
            return false;
        }
    }
    return true;
}

// 查 GBK 表，返回码点（0 表示无效）。
uint32_t lookupGbk(uint8_t lead, uint8_t trail) {
    if (lead < kGbkLeadMin || lead > kGbkLeadMax || trail == 0x7F) {
        return 0;
    }
    if (!((trail >= 0x40 && trail <= 0x7E) || (trail >= 0x80 && trail <= 0xFE))) {
        return 0;
    }
    size_t idx = (static_cast<size_t>(lead) - kGbkLeadMin) * 256 + trail;
    return (idx < kGbkTableSize) ? kGbkTable[idx] : 0;
}

// 查 BIG5 表，返回码点（0 表示无效）。
uint32_t lookupBig5(uint8_t lead, uint8_t trail) {
    if (lead < kBig5LeadMin || lead > kBig5LeadMax) {
        return 0;
    }
    if (!((trail >= 0x40 && trail <= 0x7E) || (trail >= 0xA1 && trail <= 0xFE))) {
        return 0;
    }
    size_t idx = (static_cast<size_t>(lead) - kBig5LeadMin) * 256 + trail;
    return (idx < kBig5TableSize) ? kBig5Table[idx] : 0;
}

void appendCodePoint(std::u32string& out, uint32_t cp) {
    if (cp <= 0x10FFFF && !(cp >= 0xD800 && cp <= 0xDFFF)) {
        out.push_back(static_cast<char32_t>(cp));
    } else {
        out.push_back(U'\uFFFD');
    }
}

std::u32string decodeUtf8(const uint8_t* data, size_t len) {
    std::u32string out;
    out.reserve(len);
    size_t i = 0;
    while (i < len) {
        uint8_t b = data[i];
        if (b < 0x80) {
            out.push_back(static_cast<char32_t>(b));
            ++i;
            continue;
        }
        uint32_t cp = 0;
        size_t need = 0;
        if (b >= 0xC2 && b <= 0xDF) {
            cp = b & 0x1F;
            need = 1;
        } else if (b >= 0xE0 && b <= 0xEF) {
            cp = b & 0x0F;
            need = 2;
        } else if (b >= 0xF0 && b <= 0xF4) {
            cp = b & 0x07;
            need = 3;
        } else {
            out.push_back(U'\uFFFD');
            ++i;
            continue;
        }
        if (i + need >= len) {
            out.push_back(U'\uFFFD');
            break;
        }
        bool ok = true;
        for (size_t j = 1; j <= need; ++j) {
            uint8_t c = data[i + j];
            if ((c & 0xC0) != 0x80) {
                ok = false;
                break;
            }
            cp = (cp << 6) | (c & 0x3F);
        }
        if (!ok) {
            out.push_back(U'\uFFFD');
            ++i;
            continue;
        }
        appendCodePoint(out, cp);
        i += need + 1;
    }
    return out;
}

std::u32string decodeUtf16(const uint8_t* data, size_t len, bool littleEndian) {
    std::u32string out;
    out.reserve(len / 2);
    size_t i = 0;
    while (i + 1 < len) {
        uint16_t unit = littleEndian
            ? static_cast<uint16_t>(data[i] | (data[i + 1] << 8))
            : static_cast<uint16_t>((data[i] << 8) | data[i + 1]);
        i += 2;
        if (unit >= 0xD800 && unit <= 0xDBFF) {
            if (i + 1 < len) {
                uint16_t low = littleEndian
                    ? static_cast<uint16_t>(data[i] | (data[i + 1] << 8))
                    : static_cast<uint16_t>((data[i] << 8) | data[i + 1]);
                if (low >= 0xDC00 && low <= 0xDFFF) {
                    i += 2;
                    uint32_t cp = 0x10000 + ((static_cast<uint32_t>(unit) - 0xD800) << 10) +
                                  (static_cast<uint32_t>(low) - 0xDC00);
                    appendCodePoint(out, cp);
                    continue;
                }
            }
            out.push_back(U'\uFFFD');
        } else if (unit >= 0xDC00 && unit <= 0xDFFF) {
            out.push_back(U'\uFFFD');
        } else {
            out.push_back(static_cast<char32_t>(unit));
        }
    }
    return out;
}

std::u32string decodeDoubleByte(const uint8_t* data, size_t len, Encoding enc) {
    std::u32string out;
    out.reserve(len);
    size_t i = 0;
    while (i < len) {
        uint8_t b = data[i];
        if (b < 0x80) {
            out.push_back(static_cast<char32_t>(b));
            ++i;
            continue;
        }
        if (i + 1 >= len) {
            out.push_back(U'\uFFFD');
            ++i;
            continue;
        }
        uint8_t t = data[i + 1];
        uint32_t cp = (enc == Encoding::GBK) ? lookupGbk(b, t) : lookupBig5(b, t);
        if (cp == 0) {
            out.push_back(U'\uFFFD');
        } else {
            out.push_back(static_cast<char32_t>(cp));
        }
        i += 2;
    }
    return out;
}

// GBK/BIG5 判别：用 lead/trail 两态变量步长扫描，并收集三个强特征：
//   1. GBK 专属 lead(0x81..0xA0) 或 trail(0x80..0xA0) -> GBK（BIG5 无此区间）
//   2. 只在 BIG5 表命中、不在 GBK 表命中的字节对 -> BIG5
//   3. BIG5 大量使用 trail(0x40..0x7E)；GBK 常用字 trail 多在 0xA1..0xFE -> BIG5
// 仅在 UTF-8 与 UTF-16 均未命中时调用，避免常见 UTF-8 文件做无谓的双表查表。
Encoding detectDoubleByteEncoding(const uint8_t* data, size_t len) {
    bool expectTrail = false;
    uint8_t lead = 0;
    bool hasGbkOnly = false;
    size_t big5Pairs = 0;
    size_t big5Only = 0;
    size_t big5TrailLow = 0;  // lead>=0xA1 且 trail 在 0x40..0x7E

    for (size_t i = 0; i < len; ++i) {
        const uint8_t c = data[i];
        if (expectTrail) {
            expectTrail = false;
            if (c >= 0x80 && c <= 0xA0) {
                hasGbkOnly = true;  // BIG5 无此 trail 区间
            }
            const uint32_t gbkCp = lookupGbk(lead, c);
            const uint32_t big5Cp = lookupBig5(lead, c);
            if (big5Cp != 0) {
                ++big5Pairs;
                if (gbkCp == 0) ++big5Only;
            }
            if (lead >= 0xA1 && c >= 0x40 && c <= 0x7E) ++big5TrailLow;
        } else if (c >= 0x81 && c <= 0xA0) {
            hasGbkOnly = true;  // BIG5 无此 lead 区间
        } else if (c >= 0x80) {
            lead = c;
            expectTrail = true;
        }
    }

    if (hasGbkOnly) return Encoding::GBK;
    if (big5Only > 0) return Encoding::BIG5;
    if (big5Pairs > 0 && big5TrailLow > 0 &&
        static_cast<double>(big5TrailLow) / big5Pairs >= 0.15) {
        return Encoding::BIG5;
    }
    return Encoding::GBK;
}

}  // namespace

// 判定优先级：BOM > UTF-8 > UTF-16 无 BOM > GBK/BIG5。
// 第一遍只做轻量 UTF-8 状态机 + UTF-16 零字节统计；双字节查表仅在需要时跑第二遍。
Encoding detectEncoding(const uint8_t* data, size_t len) {
    if (data == nullptr || len == 0) {
        return Encoding::UTF8;
    }

    // 1. BOM
    if (startsWith(data, len, kBomUtf8, sizeof(kBomUtf8))) {
        return Encoding::UTF8;
    }
    if (startsWith(data, len, kBomUtf16LE, sizeof(kBomUtf16LE))) {
        return Encoding::UTF16LE;
    }
    if (startsWith(data, len, kBomUtf16BE, sizeof(kBomUtf16BE))) {
        return Encoding::UTF16BE;
    }

    const bool checkUtf16 = len >= 4 && (len % 2) == 0;
    size_t evenZero = 0;
    size_t oddZero = 0;

    // UTF-8 状态机：utf8Need 为剩余续字节数，[utf8Min, utf8Max] 为首续字节允许范围（拒绝过长编码/代理区）。
    bool utf8Valid = true;
    size_t utf8Need = 0;
    uint8_t utf8Min = 0x80;
    uint8_t utf8Max = 0xBF;

    for (size_t i = 0; i < len; ++i) {
        const uint8_t c = data[i];
        if (utf8Valid) {
            if (utf8Need > 0) {
                if (c < utf8Min || c > utf8Max) {
                    utf8Valid = false;
                }
                utf8Min = 0x80;
                utf8Max = 0xBF;
                --utf8Need;
            } else if (c >= 0xC2 && c <= 0xDF) {
                utf8Need = 1;
            } else if (c >= 0xE0 && c <= 0xEF) {
                utf8Need = 2;
                if (c == 0xE0) utf8Min = 0xA0;
                else if (c == 0xED) utf8Max = 0x9F;
            } else if (c >= 0xF0 && c <= 0xF4) {
                utf8Need = 3;
                if (c == 0xF0) utf8Min = 0x90;
                else if (c == 0xF4) utf8Max = 0x8F;
            } else if (c >= 0x80) {
                utf8Valid = false;
            }
        }
        if (checkUtf16 && c == 0) {
            if ((i & 1u) == 0) ++evenZero;
            else ++oddZero;
        }
    }

    // 2. 合法 UTF-8（含纯 ASCII）；utf8Need > 0 表示末尾多字节序列不完整。
    if (utf8Valid && utf8Need == 0) {
        return Encoding::UTF8;
    }

    // 3. UTF-16 无 BOM 启发式：0x00 偏置 > 8% 且为另一字节序的 2 倍以上。
    if (checkUtf16) {
        const size_t pairs = len / 2;
        const double evenRatio = static_cast<double>(evenZero) / pairs;
        const double oddRatio = static_cast<double>(oddZero) / pairs;
        if (evenRatio > 0.08 && evenRatio > oddRatio * 2) {
            return Encoding::UTF16BE;
        }
        if (oddRatio > 0.08 && oddRatio > evenRatio * 2) {
            return Encoding::UTF16LE;
        }
    }

    // 4. GBK / BIG5（仅在前三级均未命中时查表）
    return detectDoubleByteEncoding(data, len);
}

std::u32string decodeBytes(const uint8_t* data, size_t len, Encoding enc) {
    if (data == nullptr || len == 0) {
        return std::u32string();
    }

    // 跳过 BOM 后再解码
    size_t offset = 0;
    if (enc == Encoding::UTF8 && startsWith(data, len, kBomUtf8, sizeof(kBomUtf8))) {
        offset = sizeof(kBomUtf8);
    } else if (enc == Encoding::UTF16LE && startsWith(data, len, kBomUtf16LE, sizeof(kBomUtf16LE))) {
        offset = sizeof(kBomUtf16LE);
    } else if (enc == Encoding::UTF16BE && startsWith(data, len, kBomUtf16BE, sizeof(kBomUtf16BE))) {
        offset = sizeof(kBomUtf16BE);
    }

    const uint8_t* p = data + offset;
    size_t n = len - offset;

    switch (enc) {
        case Encoding::UTF8:
        case Encoding::UNKNOWN:
            return decodeUtf8(p, n);
        case Encoding::UTF16LE:
            return decodeUtf16(p, n, true);
        case Encoding::UTF16BE:
            return decodeUtf16(p, n, false);
        case Encoding::GBK:
            return decodeDoubleByte(p, n, Encoding::GBK);
        case Encoding::BIG5:
            return decodeDoubleByte(p, n, Encoding::BIG5);
    }
    return decodeUtf8(p, n);
}

const char* encodingName(Encoding enc) {
    switch (enc) {
        case Encoding::UTF8:
            return "UTF-8";
        case Encoding::UTF16LE:
            return "UTF-16LE";
        case Encoding::UTF16BE:
            return "UTF-16BE";
        case Encoding::GBK:
            return "GBK";
        case Encoding::BIG5:
            return "BIG5";
        case Encoding::UNKNOWN:
            return "UNKNOWN";
    }
    return "UNKNOWN";
}

std::u32string utf8ToU32(const std::string& text) {
    const uint8_t* p = reinterpret_cast<const uint8_t*>(text.data());
    return decodeBytes(p, text.size(), Encoding::UTF8);
}

std::string u32ToUtf8(std::u32string_view text) {
    std::string out;
    out.reserve(text.size() * 3);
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

}  // namespace reader
