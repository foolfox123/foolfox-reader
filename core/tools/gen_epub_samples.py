#!/usr/bin/env python3
"""生成 3 本不同结构的 EPUB 测试样例。"""

import os
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
OUT = os.path.join(ROOT, "samples")

MIMETYPE = "application/epub+zip"
CONTAINER = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
"""

def opf(title, author, chapters, images=False):
    manifest = "".join(
        '    <item id="c%d" href="%s" media-type="application/xhtml+xml"/>\n' % (i, href)
        for i, href in enumerate(chapters)
    )
    if images:
        manifest += '    <item id="img1" href="cover.jpg" media-type="image/jpeg"/>\n'
    spine = "".join('    <itemref idref="c%d"/>\n' % i for i in range(len(chapters)))
    return """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>%s</dc:title>
    <dc:creator>%s</dc:creator>
    <dc:identifier id="bookid">urn:uuid:12345</dc:identifier>
  </metadata>
  <manifest>
%s  </manifest>
  <spine>
%s  </spine>
</package>
""" % (title, author, manifest, spine)

def xhtml(title, body):
    return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml">
<head><title>%s</title><style>body{color:red}</style></head>
<body>
<div><h1>%s</h1></div>
<p>%s</p>
<p>第二段包含实体：&amp; &lt; &gt; &quot; 测试。</p>
</body></html>
""" % (title, title, body)

def make_epub(path, title, author, chapter_defs, nested=False, image=False):
    chapters = []
    for i, (name, body) in enumerate(chapter_defs):
        chapters.append("Text/%s.xhtml" % name if nested else "%s.xhtml" % name)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("mimetype", MIMETYPE)
        z.writestr("META-INF/container.xml", CONTAINER)
        z.writestr("OEBPS/content.opf", opf(title, author, chapters, image))
        for (name, body), href in zip(chapter_defs, chapters):
            z.writestr("OEBPS/" + href, xhtml(name, body))
        if image:
            # 1x1 红色 JPEG 占位
            z.writestr("OEBPS/cover.jpg", b"\xff\xd8\xff\xe0" + b"\x00" * 100 + b"\xff\xd9")

def main():
    os.makedirs(OUT, exist_ok=True)
    make_epub(
        os.path.join(OUT, "book1.epub"),
        "测试小说一", "作者甲",
        [("第一章", "这是第一章的正文内容。"), ("第二章", "这是第二章的正文内容。")]
    )
    make_epub(
        os.path.join(OUT, "book2.epub"),
        "测试小说二", "作者乙",
        [("序章", "序章内容。"), ("第一章", "嵌套目录下的第一章。"), ("尾声", "尾声内容。")],
        nested=True
    )
    make_epub(
        os.path.join(OUT, "book3.epub"),
        "测试小说三", "作者丙",
        [("第一章", "带图片和实体的章节。")],
        image=True
    )
    print("generated book1.epub, book2.epub, book3.epub")

if __name__ == "__main__":
    main()
