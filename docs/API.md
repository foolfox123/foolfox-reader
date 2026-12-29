# 接口说明

> 基线：1.0.60（versionCode 62）。对外唯一绑定面是 `core/include/reader_core.h` 的 C 接口；所有字符串均为标准 UTF-8，返回字符串必须由 `reader_free()` 释放。
> Android JNI / HarmonyOS NAPI 绑定层只需处理 C 字符串与码点数组，不接触 C++ 对象。
> 注意：JNI 的 Modified UTF-8 与标准 UTF-8 不一致，绑定层应走 UTF-16 转换（见 `docs/HARMONY_PORT_GUIDE.md` 2.4）。

## 函数总览

| 函数 | 用途 | 移动端是否使用 |
|---|---|---|
| `reader_version()` | 引擎版本信息 | 否（CLI/诊断） |
| `reader_parse_meta(path)` | 轻量读取书名/作者 | 是（书架扫描） |
| `reader_parse_book(path)` | 全书解析、章节列表、总字数 | 是（打开书） |
| `reader_chapter_cps(path, index, out, capacity)` | 章节码点直传 | **是（阅读页主路径）** |
| `reader_chapter_text(path, index)` | 章节 UTF-8 正文 JSON | 否（CLI/调试） |
| `reader_search_book_page(path, keyword, startChapter, startCharOffset, maxMatches)` | 游标式分批全书搜索 | **是（搜索面板主路径）** |
| `reader_search_book(path, keyword)` | 全书搜索（兼容包装，等价于从第 0 章 0 偏移取 200 条） | 否（CLI/兼容） |
| `reader_release_cache()` | 释放解析器缓存 | 是（低内存） |
| `reader_free(ptr)` | 释放返回字符串 | 是 |
| `reader_paginate(chapterJson, configJson)` | 估算式分页（旧实现） | 否（移动端由 Kotlin `Typesetter` 逐字实测排版） |

---

## `reader_version()`

```json
{"version":"0.1.0","abi":1}
```

## `reader_parse_meta(path)`

轻量读取书名/作者，不解析正文。TXT 取文件名（去扩展名），EPUB 仅读取 OPF 元数据。

```json
{"title": "测试小说一", "author": "作者甲"}
```

失败返回 `{"error":"..."}`。

## `reader_parse_book(path)`

解析全书并返回章节列表与全书码点总数。`path` 为本地绝对路径（UTF-8）。

```json
{
  "title": "测试小说一",
  "author": "作者甲",
  "format": ".txt",
  "encoding": "GBK",
  "chapters": [
    {"index": 0, "title": "第一章", "charOffset": 0}
  ],
  "totalChars": 123456
}
```

- `format`：`.txt` 或 `.epub`
- `encoding`：`UTF-8` / `UTF-16LE` / `UTF-16BE` / `GBK` / `BIG5`（EPUB 固定 UTF-8）
- `charOffset`：章节首字符在全书文本中的**码点偏移**
- `totalChars`：末章 `charOffset` + 末章章节长度，与搜索百分比同口径；阅读页「本书进度」另按当前页末偏移计算，末章末页强制 100%
- 失败返回 `{"error":"..."}`

## `reader_chapter_cps(path, index, out, capacity)`

把指定章节正文以 Unicode 码点（UTF-32）直接写入调用方缓冲区，避免 UTF-8/JSON 多份拷贝。

```c
int reader_chapter_cps(const char* path, int index, int32_t* out, int capacity);
```

- 返回 `n`（`0 <= n <= capacity`）：成功，写入 `n` 个码点
- 返回 `n > capacity`：缓冲区不足，`out` **未被写入**，调用方按 `n` 重新分配后重试
- 返回 `-1`：参数非法、打开失败或章节越界

Android JNI 的 `nativeChapterCodePoints` 将「缓冲不足」转码为 `-n`，成功返回 `n`，失败返回 `-1`；Kotlin 侧按相邻章 `charOffset` 差值预分配精确容量，通常一次命中。

## `reader_chapter_text(path, index)`

返回章节 UTF-8 正文与起始偏移（CLI/调试用，移动端走 `reader_chapter_cps`）。

```json
{"text": "正文文本（UTF-8）", "charOffset": 0}
```

失败返回 `{"error":"..."}`。

## `reader_search_book_page(path, keyword, startChapter, startCharOffset, maxMatches)`

游标式分批全书搜索，在码点层面匹配，支持中文。从 `startChapter` 章的章内码点偏移 `startCharOffset` 起，最多返回 `maxMatches` 条；把返回的 `nextChapter` / `nextCharOffset` 原样传回即可续扫，直到 `hasMore` 为 `false`。游标从上批命中的 `pos + needle.size()` 继续，不重不漏；复用解析器缓存，多批调用不重复解析。上下文窗口为关键词前 12 / 后 24 码点，连续空白压成单空格并重新计算 `matchStart`。

```json
{
  "matches": [
    {
      "chapterIndex": 0,
      "charOffset": 123,
      "percent": 1.88,
      "context": "前文关键词后文",
      "matchStart": 8,
      "matchLen": 2
    }
  ],
  "total": 1,
  "hasMore": true,
  "nextChapter": 0,
  "nextCharOffset": 125,
  "scannedPercent": 1.92
}
```

- `chapterIndex` / `charOffset`：命中位置锚点（章节索引 + 全书码点偏移），供阅读页跳转定位
- `percent`：命中点在全书中的百分比（`charOffset / totalChars * 100`）
- `context`：压缩后的上下文
- `matchStart` / `matchLen`：关键词在 `context` 中的码点范围，供 UI 高亮（`CharSequence` 需按码点与 UTF-16 下标换算）
- `hasMore`：是否可能还有后续命中
- `nextChapter` / `nextCharOffset`：下批扫描游标（章内码点偏移）
- `scannedPercent`：游标位置占全书比例（0~100），供进度显示

`reader_search_book(path, keyword)` 保留为兼容包装，等价于 `reader_search_book_page(path, keyword, 0, 0, 200)`。

Android 侧 `nativeSearchBookPage` 直接对应本接口；`ReaderViewModel` 以每批 100 条后台循环追加、软上限 2000 条，点击跳转 / 关闭搜索 / 切书时取消任务。
- 无匹配时 `matches` 为空数组、`total` 为 0；失败返回 `{"error":"..."}`

## `reader_release_cache()`

释放 C++ 解析器 LRU 缓存（容量 1），不影响已返回的字符串。内存紧张时由上层 `onTrimMemory` 调用。

## `reader_free(ptr)`

释放上述任一接口返回的字符串。

## `reader_paginate(chapterJson, configJson)`（桌面 CLI 保留）

旧估算式分页接口，移动端不使用。输入 `chapterJson`（`{"text":"...","charOffset":0}`）与 `configJson`：

```json
{
  "fontSize": 18,
  "lineSpacing": 1.5,
  "marginLeft": 16, "marginRight": 16,
  "marginTop": 24, "marginBottom": 24,
  "paragraphIndent": true,
  "widthPx": 400, "heightPx": 700
}
```

输出 `{"pageCount":1,"pages":[{"startCharOffset":0,"endCharOffset":120,"lines":[{"text":"第一行文本","x":16.0,"y":24.0,"charOffset":0}]}]}`。

> 移动端实际排版见 `android/app/src/main/java/com/foolfox/reader/ui/reader/Typesetter.kt`：基于真实字体 `Paint.measureText` 逐字实测断行，带标点避头尾、字宽 LRU（4096）；每章首行以 `titleScale = 1.2` 加大、顶格、不两端对齐，标题后留 0.5 倍正文行高空白（1.0.53 起去掉下划线）；跳转面板预览用 `stopAfterOffset` 提前终止，跨章翻页一次排完整章。鸿蒙端按同一算法在 ArkTS 中实现。

## C++ 内部接口（绑定层可见）

- `reader::detectEncoding(data, len)` / `reader::decodeBytes(...)` —— 单遍编码识别与静态查表解码
- `reader::BookParser` / `reader::TxtParser` / `reader::EpubParser` —— 解析器抽象与实现，`chapterLength()` 返回章节码点长度
- `reader::Typesetter` / `reader::JsonBuilder` / `parseJson` —— 桌面侧排版与 JSON 工具

## 锚点定位约定

阅读进度用 `{章节索引, 全书码点偏移}` 表示。`charOffset` 是码点偏移（非字节、非 UTF-16 单元），因此字号/页边距/主题变更后仍可据此重新定位；该口径在 Android 与 HarmonyOS 两端须保持一致。
