#!/usr/bin/env python3
"""生成多编码 TXT 测试样例，用于验证编码识别与解码。

所有简体样例的原始 Unicode 文本相同（golden_simplified.txt 为对照）；
BIG5 样例使用繁体文本（golden_traditional.txt 为对照）。
"""

import os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
OUT = os.path.join(ROOT, "samples")

SIMPLE = "第一章 初见。这是一个测试文本，包含中文、English、123 和数字。段落结束。"
TRAD = "第一章 初見。這是一個測試文字，包含中文、English、123 和數字。段落結束。"


def write(name, text, enc, bom=b""):
    data = bom + text.encode(enc)
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(data)


def main():
    os.makedirs(OUT, exist_ok=True)
    write("utf8_bom.txt", SIMPLE, "utf-8", b"\xef\xbb\xbf")
    write("utf8_nobom.txt", SIMPLE, "utf-8")
    write("gbk.txt", SIMPLE, "gbk")
    write("utf16le_bom.txt", SIMPLE, "utf-16-le", b"\xff\xfe")
    write("utf16be_bom.txt", SIMPLE, "utf-16-be", b"\xfe\xff")
    write("utf16le_nobom.txt", SIMPLE, "utf-16-le")
    write("big5.txt", TRAD, "big5")
    # 对照文件（UTF-8，无 BOM）
    write("golden_simplified.txt", SIMPLE, "utf-8")
    write("golden_traditional.txt", TRAD, "utf-8")
    print("generated %d sample files in %s" % (len(os.listdir(OUT)), OUT))


if __name__ == "__main__":
    main()
