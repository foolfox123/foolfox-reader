#!/usr/bin/env python3
"""生成 GBK / BIG5 双字节 -> Unicode(BMP) 静态查表。

设计目标：核心引擎为纯 C++、跨平台、无第三方依赖。
生成物：src/encoding_tables.cpp 与 include/encoding_tables.h。

表结构（直接寻址，命中即查，0 表示无效）：
  GBK : 索引 = (lead - 0x81) * 256 + trail,  lead 0x81..0xFE, trail 0x40..0xFE
  BIG5: 索引 = (lead - 0xA1) * 256 + trail,  lead 0xA1..0xF9, trail 0x40..0x7E / 0xA1..0xFE
"""

import os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)


def build_table(enc, lead_lo, lead_hi, trail_ranges):
    span = (lead_hi - lead_lo + 1) * 256
    table = [0] * span
    count = 0
    for lead in range(lead_lo, lead_hi + 1):
        for tlo, thi in trail_ranges:
            for trail in range(tlo, thi + 1):
                if trail == 0x7F:
                    continue
                try:
                    text = bytes([lead, trail]).decode(enc)
                except (UnicodeDecodeError, LookupError):
                    continue
                if len(text) == 1:
                    cp = ord(text)
                    if cp <= 0xFFFF:
                        idx = (lead - lead_lo) * 256 + trail
                        table[idx] = cp
                        count += 1
    return table, count


def emit_header(path):
    content = """#pragma once

#include <cstddef>
#include <cstdint>

namespace reader {

// GBK: index = (lead - 0x81) * 256 + trail
extern const uint16_t kGbkTable[];
extern const size_t kGbkTableSize;
constexpr uint8_t kGbkLeadMin = 0x81;
constexpr uint8_t kGbkLeadMax = 0xFE;

// BIG5: index = (lead - 0xA1) * 256 + trail
extern const uint16_t kBig5Table[];
extern const size_t kBig5TableSize;
constexpr uint8_t kBig5LeadMin = 0xA1;
constexpr uint8_t kBig5LeadMax = 0xF9;

}  // namespace reader
"""
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(content)


def emit_source(path, gbk, big5):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("// 本文件由 tools/gen_encoding_tables.py 生成，请勿手工编辑。\n")
        f.write('#include "encoding_tables.h"\n\n')
        f.write("namespace reader {\n\n")
        for name, table in (("Gbk", gbk), ("Big5", big5)):
            f.write("const uint16_t k%sTable[] = {\n" % name)
            for i in range(0, len(table), 16):
                row = table[i:i + 16]
                f.write("    " + ",".join("0x%04X" % v for v in row) + ",\n")
            f.write("};\n")
            f.write("const size_t k%sTableSize = sizeof(k%sTable) / sizeof(k%sTable[0]);\n\n"
                    % (name, name, name))
        f.write("}  // namespace reader\n")


def main():
    gbk, gcnt = build_table("gbk", 0x81, 0xFE, [(0x40, 0x7E), (0x80, 0xFE)])
    big5, bcnt = build_table("big5", 0xA1, 0xF9, [(0x40, 0x7E), (0xA1, 0xFE)])
    print("GBK: %d entries, table size %d" % (gcnt, len(gbk)))
    print("BIG5: %d entries, table size %d" % (bcnt, len(big5)))

    emit_header(os.path.join(ROOT, "include", "encoding_tables.h"))
    emit_source(os.path.join(ROOT, "src", "encoding_tables.cpp"), gbk, big5)
    print("generated include/encoding_tables.h and src/encoding_tables.cpp")


if __name__ == "__main__":
    main()
