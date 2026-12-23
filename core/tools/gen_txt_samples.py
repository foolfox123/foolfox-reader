#!/usr/bin/env python3
"""生成 TXT 解析器测试样例：章节识别 + 智能分段。"""

import os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
OUT = os.path.join(ROOT, "samples")

# 含章节标题、连续空行、行尾空白、已有缩进的样例
CONTENT = (
    "第一章 楔子\n"
    "这是第一段。\n"
    "这是第二行，属于同一段。   \n"
    "\n"
    "\n"
    "\n"
    "  这一段原本就有缩进。\n"
    "\n"
    "第二章 初见\n"
    "第二章的内容开始了。\n"
    "\n"
    "第三章 离别\n"
    "这是第三章。\n"
    "第123章 数字章节\n"
    "用阿拉伯数字的章节标题。\n"
)


def main():
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "chapters.txt"), "wb") as f:
        f.write(CONTENT.encode("utf-8"))
    with open(os.path.join(OUT, "chapters_gbk.txt"), "wb") as f:
        f.write(CONTENT.encode("gbk"))
    print("generated chapters.txt and chapters_gbk.txt")


if __name__ == "__main__":
    main()
