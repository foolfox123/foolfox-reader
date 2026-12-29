# 狐狸阅读器 — 技术架构与 HarmonyOS 端移植指南

> 基线版本：`Android 1.0.60`（versionCode 62，2026-12-29）
> 用途：为后续 HarmonyOS 端（ArkTS + ArkUI + NAPI）提供可直接照做的架构、接口、参数与避坑清单。
> 原则：**复用 `core/` 的 C++17 源码，只重写平台绑定层与 UI 层**，保证两端解析、编码、章节、进度口径一致。

---

## 一、架构总览

```text
┌───────────────────────────────────────────────────────────────────────────┐
│                        平台 UI 层（必须各端实现）                          │
│  Android: Jetpack Compose / Kotlin         HarmonyOS: ArkUI / ArkTS        │
│  ├─ ui/shelf   书架、加密门、封面网格         ├─ 书架、加密门、封面网格       │
│  ├─ ui/reader  翻页手势、菜单、面板           ├─ 翻页手势、菜单、面板         │
│  └─ ui/theme   主题配色、字形、图标           └─ 主题配色、字形、图标         │
├───────────────────────────────────────────────────────────────────────────┤
│                        平台状态与数据层（各端实现，口径须一致）            │
│  ReaderViewModel / Typesetter / ReaderPrefs / ReaderStats                  │
│  BookRepository + Room(AppDatabase v3: books, progress) + FontRepository   │
│  → 鸿蒙端： ArkTS ViewModel + 首选项/关系型数据库 + 文件签名缓存            │
├───────────────────────────────────────────────────────────────────────────┤
│                        平台绑定层（各端实现，薄胶水）                      │
│  Android JNI: reader_jni.cpp ↔ ReaderCore.kt                               │
│  HarmonyOS NAPI: napi_init.cpp ↔ ReaderCore.ets（本指南第四节给出设计）     │
├───────────────────────────────────────────────────────────────────────────┤
│                共享 C++17 引擎 core/（零平台依赖，直接复用）                │
│  reader_core.cpp   C 接口 + Parser LRU(=1) + 全书搜索 + 解析缓存签名        │
│  encoding.cpp      detectEncoding 单遍扫描 / decodeBytes 静态查表           │
│  encoding_tables.cpp（gen_encoding_tables.py 生成，GBK 21791 / BIG5 13710）│
│  txt_parser.cpp    章节智能识别 + fullText_ UTF-32 常驻 + spans_           │
│  epub_parser.cpp   miniz 解 ZIP + pugixml 读 OPF/NCX/XHTML                 │
│  zip_reader.cpp / xml_util.cpp / file_util.cpp / json_builder.cpp          │
│  typesetter.cpp / json_parser.cpp（仅桌面 CLI 使用，移动端不调用）          │
│  third_party: miniz-3.1.2、pugixml-1.16                                   │
└───────────────────────────────────────────────────────────────────────────┘
```

**主调用链（打开并阅读一本书）**

```text
启动扫描 → nativeParseMeta(path) → Room books 表
点击封面 → nativeParseBook(path) → 解析缓存命中? → JSON → ChapterInfo[]
         → progressDao 读取 {chapterIndex, charOffset}
         → nativeChapterCodePoints(path, index, IntArray) → CachedChapter(cps, charOffset)
         → Typesetter.paginate(cps, config) → List<RenderedPage> → Canvas 绘制
翻页     → tapTurn / finishDrag → graphicsLayer.translationX 两页平移
         → commitTurnTarget → saveProgress(60s 节流) → preloadNext
搜索     → nativeSearchBookPage(path, keyword, chapter, offset, 100) 分批 → JSON → SearchHit[] 流式追加
```

---

## 二、共享核心 `core/` 复用说明

### 2.1 为什么可以直接复用

- 纯 C++17，**不调用任何平台编码 API**（不用 iconv / Win32 / Android TextUtils），GBK/BIG5 由 Python 生成的静态 `uint16_t` 查表实现，三端行为完全一致。
- 全部对外能力收敛在 `core/include/reader_core.h` 的 C 接口，`extern "C"` 无 C++ ABI 兼容问题。
- 第三方依赖仅 `miniz`（ZIP）与 `pugixml`（XML），均为 header/单文件级轻量实现，许可均为 MIT，已随源码入库。
- 数据单位统一为 **Unicode 码点（UTF-32）**，不是 UTF-16 单元、不是字节。全书进度、搜索百分比、章节 `charOffset` 全用码点偏移，跨平台一致。

### 2.2 编译宏

| 宏 | 用途 |
|---|---|
| `READER_CORE_EXPORTS` | 桌面构建 `libreader_core` 时导出符号；移动端不需要 |
| `READER_ANDROID` | Android CMake 定义，跳过 EPUB 图片路径收集（移动端不渲染 EPUB 图片）；**鸿蒙端建议同样定义**，或另设 `READER_HARMONY` 并在 `epub_parser.cpp` 加入同一条件 |

Android 侧 CMake 通过相对路径直接引用共享源码，不复制文件：

```cmake
set(CORE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../core)
add_library(reader-jni SHARED
    reader_jni.cpp
    ${CORE_DIR}/src/reader_core.cpp
    ${CORE_DIR}/src/encoding.cpp
    ${CORE_DIR}/src/encoding_tables.cpp
    ${CORE_DIR}/src/file_util.cpp
    ${CORE_DIR}/src/txt_parser.cpp
    ${CORE_DIR}/src/zip_reader.cpp
    ${CORE_DIR}/src/xml_util.cpp
    ${CORE_DIR}/src/epub_parser.cpp
    ${CORE_DIR}/src/typesetter.cpp
    ${CORE_DIR}/src/json_builder.cpp
    ${CORE_DIR}/src/json_parser.cpp
    ${CORE_DIR}/third_party/miniz-3.1.2/miniz.c
    ${CORE_DIR}/third_party/pugixml-1.16/src/pugixml.cpp)
target_compile_options(reader-jni PRIVATE -Os -ffunction-sections -fdata-sections)
target_link_options(reader-jni PRIVATE -Wl,--gc-sections)
```

> 注意：NDK 链接带 `-Wl,--no-undefined`。`reader_core.cpp` 中旧的 `reader_paginate` 会依赖 `typesetter.cpp` / `json_parser.cpp`；上述源文件列表已全部包含，因此可通过。若精简源文件列表，须先移除导出函数再验证无 `reader::` UND 符号，否则 dlopen 会崩。

### 2.3 C 接口速查（详见 `docs/API.md`）

| 函数 | 作用 | 返回 / 内存约定 |
|---|---|---|
| `reader_version()` | 引擎版本 | JSON 字符串，`reader_free` |
| `reader_parse_meta(path)` | 只读书名/作者，不解析正文 | JSON，`reader_free` |
| `reader_parse_book(path)` | 全书解析、章节列表、`charOffset`、`totalChars` | JSON，`reader_free` |
| `reader_chapter_text(path, index)` | 章节 UTF-8 正文 + `charOffset`（CLI / 调试用） | JSON，`reader_free` |
| `reader_chapter_cps(path, index, int32_t* out, int capacity)` | **移动端主路径**：码点直传 | 实际码点数；`> capacity` 表示缓冲不足且 `out` 未写入；`-1` 失败 |
| `reader_search_book_page(path, keyword, startChapter, startCharOffset, maxMatches)` | **移动端主路径**：游标式分批全书搜索，含 `hasMore` / `nextChapter` / `nextCharOffset` / `scannedPercent` | JSON，`reader_free` |
| `reader_search_book(path, keyword)` | 全书搜索兼容包装，等价于从第 0 章 0 偏移取 200 条 | JSON，`reader_free` |
| `reader_release_cache()` | 释放解析器缓存（低内存时调用） | void |
| `reader_free(ptr)` | 释放上述字符串 | void |

`reader_chapter_cps` 的两段式缓冲协议（鸿蒙端照搬）：
1. 调用方按「下一章 `charOffset` − 本章 `charOffset`」预分配精确大小 `Int32Array`；
2. 一次调用写入并返回实际码点数；若返回 `-n`（缓冲不足），按 `n` 重新分配后重试；失败返回 `-1`。

### 2.4 字符串编码坑（重要）

Android JNI **不能用 `GetStringUTFChars` / `NewStringUTF`**：JNI 的 Modified UTF-8 把 `U+0000` 编成 `0xC0 0x80`，且对增补平面代理对处理与标准 UTF-8 不一致，会导致 emoji / 生僻字乱码。`reader_jni.cpp` 自写了 `utf16ToUtf8`（`GetStringChars` + 手写代理对转换）和 `cResultToJstring`（标准 UTF-8 解码后 `NewString`）。

**鸿蒙 NAPI 注意**：NAPI 的 `napi_get_value_string_utf16` / `napi_create_string_utf16` 直接以 UTF-16 码元交互，天然避开 Modified UTF-8 问题；路径与关键词用 UTF-16 → 标准 UTF-8 转换后传给 C 接口，返回结果按同样方式转回 UTF-16 即可。

---

## 三、Android 模块清单与鸿蒙对应关系

| Android 文件 | 职责 | 鸿蒙端建议实现 |
|---|---|---|
| `MainActivity.kt` | 按键桥接、`onTrimMemory` 透传 | EntryAbility + 按键监听 / 内存回调 |
| `ui/AppNavigation.kt` | 书架/阅读页切换、统计双状态、一次性进度迁移 | 路由栈 + 全局阅读状态 |
| `data/AppDatabase.kt`, `BookDao.kt`, `Entities.kt` | Room v3（`books` / `progress`） | 关系型数据库或 KV + JSON，字段保持一致 |
| `data/BookRepository.kt` | 扫描 books1/books2、迁移、增删改移、解析缓存 |  equivalent 文件扫描 + 元数据缓存 |
| `data/FontRepository.kt` | `books1/fonts` 目录签名缓存 + Typeface 缓存 | 目录签名缓存 + 自定义字体注册 |
| `nativebridge/ReaderCore.kt` | JNI 门面（5 个接口） | `ReaderCore.ets` + NAPI `.so` |
| `ui/shelf/ShelfScreen.kt`, `ShelfViewModel.kt`, `data/BookRepository.kt` | 自适应列数书架、封面、进度、长按重命名/删除/移动、「＋」SAF 文件导入 | ArkUI Grid 复用同一套配色和尺寸；文件导入用鸿蒙系统文件选择器 |
| `ui/shelf/ShelfAuthGate.kt` | 生物识别→降级口令的公共验证组件 | 鸿蒙生物识别 + 同一套降级逻辑 |
| `ui/shelf/TitleCleaner.kt` | 书名清洗 | 直接移植算法（纯字符串） |
| `ui/reader/ReaderScreen.kt` | 手势、翻页状态机、面板调度 | 核心移植对象，见第六节 |
| `ui/reader/ReaderViewModel.kt` | 章节 LRU、缓存、预取、搜索、进度 | 状态层等价实现 |
| `ui/reader/Typesetter.kt` | 逐字实测分页、字宽缓存 | **算法可直接翻译为 ArkTS**，依赖 Canvas 测字 API |
| `ui/reader/ReaderPanels.kt` | 目录/跳转/搜索/字体大小/主题/更多面板 | ArkUI 组件，复用配色和布局参数 |
| `ui/reader/ReaderPrefs.kt` | SharedPreferences 阅读设置 | 首选项（键名建议沿用以便迁移） |
| `ui/reader/ReaderStats.kt` | 阅读时长统计 | 单调时钟 + 会话归属逻辑等价实现 |
| `ui/reader/ReaderCacheManager.kt` | 解析缓存文件管理 | 等价实现，签名 `v2:<size>:<mtime>` |
| `ui/reader/ReaderKeyController.kt` | 音量键翻页桥接 | 鸿蒙按键事件 |
| `ui/reader/ReaderMenu.kt`, `ReadingTheme.kt`, `ReadingTheme` 绘制 | 菜单与 12 套主题、纹理绘制 | 复用主题色值与纹理参数 |

---

## 四、HarmonyOS NAPI 对接设计（建议）

### 4.1 绑定层文件

```text
harmony/entry/src/main/cpp/
├── CMakeLists.txt            # 链接 ../../../../../core 的相同源文件
├── napi_init.cpp             # 注册 5 个 NAPI 函数 + 字符串转换辅助
└── types/libreader_core.d.ts # 类型声明
```

`napi_init.cpp` 对应导出（命名建议与 Android 门面一致，便于对照）：

| NAPI 导出 | 底层 C 接口 | 入参 | 返回 |
|---|---|---|---|
| `parseBook(path)` | `reader_parse_book` | string | JSON string |
| `parseMeta(path)` | `reader_parse_meta` | string | JSON string |
| `chapterCodePoints(path, index, capacityHint)` | `reader_chapter_cps` | string, number, number | `Int32Array`（内部处理两段式分配） |
| `searchBookPage(path, keyword, chapter, offset, maxMatches)` | `reader_search_book_page` | string, string, number, number, number | JSON string |
| `searchBook(path, keyword)` | `reader_search_book`（兼容包装） | string, string | JSON string |
| `releaseCache()` | `reader_release_cache` | — | void |

`chapterCodePoints` 建议封装两段式协议，ArkTS 侧一次调用直接拿到 `Int32Array`：
先用 `capacityHint` 创建 `napi_create_arraybuffer` / `Int32Array`，调用 `reader_chapter_cps`；若返回 `-n`，释放并按 `n` 重建再调一次；成功时按实际码点数截取返回。内存紧张时 C++ 侧仍有 Parser LRU=1 保底。

### 4.2 字符串与线程

- 路径、关键词：`napi_get_value_string_utf16` → UTF-16 → 标准 UTF-8 → `const char*`（`std::string` 持有生命期）。
- 返回 JSON：`reader_free` 必须在转成 `napi_value` 之后调用，避免内存泄漏。
- 解析/搜索均为 CPU 密集：放到 NAPI 异步工作队列（`napi_create_async_work` / `napi_queue_async_work`）或 ArkTS `taskpool` / `worker`，不要阻塞 UI 线程。Android 侧对应 `Dispatchers.IO`（解析/搜索）与 `Dispatchers.Default`（排版）。

---

## 五、数据与计算口径（跨端必须一致）

### 5.1 进度与锚点

- 进度锚点 = `{chapterIndex: Int, charOffset: Long}`，其中 `charOffset` 是**全书 Unicode 码点偏移**（非字节、非 UTF-16 单元）。
- `totalChars` = 末章 `charOffset` + 末章 `chapterLength()`（1.0.44 起新增 `chapterLength()`，不再复制末章全文）。
- 阅读页本书进度 = `page.endCharOffset / totalChars`，末章末页强制 100%；本章进度 = 当前页位置 / 本章页数。搜索命中百分比 = `hit.charOffset / totalChars`，按命中点独立计算，不与阅读页进度强行拉齐（1.0.58 起）。
- 进度落盘：60 秒节流 + 切页 / 离开阅读页 / 翻页提交强制落盘；`touchRead()` 更新最近阅读时间（书架排序依赖）。
- 解析缓存签名：`v2:<fileSize>:<lastModified>`，文件变化自动重建；鸿蒙端沿用可复用已有缓存策略。

### 5.2 章节识别与编码

- 编码单遍扫描（`detectEncoding`，`core/src/encoding.cpp:180`）：一次遍历同时统计 UTF-8 严格状态机、UTF-16 偶/奇位 `0x00` 偏置、GBK/BIG5 三特征；判定顺序 BOM → UTF-8 → UTF-16 无 BOM（偏置 >8% 且 >2 倍）→ GBK/BIG5。
- 章节识别在码点层面扫描全文：`isCnDigit` / `isChapterMark` / `matchChapterTitle`，支持中文数字与阿拉伯数字 + 章节卷部回篇集；不依赖 `std::regex`，跨平台一致。
- 无手动选编码入口；无法解码字节替换 `U+FFFD`。

### 5.3 阅读统计

- 使用单调时钟（Android `SystemClock.elapsedRealtime`，鸿蒙可用 `hiTrace` / `systemTime` 单调源或等价 API），不受用户改系统时间影响。
- 双状态：应用在前台 **且** 处于阅读页才累计；按「会话开始日」归属统计日；暂停时落盘。

---

## 六、UI 规格与交互参数基线

> 下表为 Android 1.0.60 实测确认值，鸿蒙端若要观感一致请直接采用。

### 6.1 阅读页

| 项目 | 值 |
|---|---|
| 顶部留白 | 56 dp |
| 底部信息栏高度 | 24 dp（左「本章 xx.xx%」、中「本书 xx.xx%」、右「本次 x分」；1.0.58 起去掉时钟，随翻页重组刷新，无定时器；点「本次」弹统计浮层） |
| 菜单触控区 | 屏幕中部，`size.height * 0.44f - side / 2f` 为中心 |
| 正文绘制 | Canvas 逐字 `drawText`，字宽缓存 4096 LRU（键含字体、字号、**bold**） |
| 行距 | 净空 0%~100%，默认 25%，每 5 一档；行高 = `fontSize × (1 + pct/100)` |
| 段间距 | 固定 `(lineHeightPx - fontSizePx) * 1.2`，无下限 |
| 每章首行 | `titleScale = 1.2`：字号与行高均为正文 1.2 倍，顶格、不做两端对齐，行后追加 0.5 倍正文行高留白（1.0.53 起无下划线；继承正文 typeface / bold / 颜色） |
| 首行缩进 | 2 个全角空格（章首行除外） |
| 标点避头尾 | 挤压法：行首禁则标点挤到当前行末尾（允许略超宽） |
| 字号默认 / 边距默认 | 字号 20 sp（12~36，每 1 sp 一档共 25 档，小 A / 大 A 每次 ±2 sp）/ 边距 25 dp（左右边距每 5 一档） |

### 6.2 翻页动画

| 项目 | 值 |
|---|---|
| 模式 | 两页纯横向平移，无变暗、无书脊阴影 |
| 点击翻页 | 560 ms，`FastOutSlowInEasing` |
| 拖动松手提交判定 | `dragProgress > 0.5f` 或 `abs(velocityX) > 600` 且方向一致 |
| 拖动松手时长 | `(remaining * 1000f).toInt().coerceAtLeast(120)` ms，`ViscousFluidEasing`（与 Android `Scroller` 默认插值器一致） |
| 跨章预取超时 | 350 ms，失败降级直接切页 |
| 长按连翻 | 无动画，直接切页 |
| 渲染方式 | 两个 `Box + graphicsLayer { translationX } + background(bgColor)` 承载正文；**Modifier 顺序必须 `graphicsLayer` 在 `background` 之前**；平移宽度用 `viewWpx` |

**最关键的避坑点（1.0.37 修复）**：松手动画开始前**必须先把 `turnPhase` 切回 `1`**，让画面读取 `turnProgress` 而不是冻结的 `dragProgress`；否则无论如何调时长/曲线，收尾动画都会表现异常。动画期间再次点击时，先立即提交当前目标页再发起新翻页，不吞操作。

### 6.3 配色与面板

| 区域 | 色值 |
|---|---|
| 目录页 / 跳转 / 更多设置 / 主题 / 字体大小 / 搜索面板 | 底 `#333333`，主文字白，副文字 `#BBBBBB` / `#999999`，轨道 `#666666` / `#555555` |
| 目录当前章高亮 | `#565656` |
| 搜索输入框 | `#444444` 底、白字、白色光标、无边框（focused/unfocused/disabled/error indicator 全透明） |
| 搜索百分比 / 关键词高亮 | 浅蓝 `#64B5F6` / 亮红 `#FF7043` |
| 书架 | 顶栏木色 `#7D5532`、底栏 `#88684E`、浅木纯色底 `#C49C6E`、深棕格子 `#6B4423`、8 dp 格缝露出浅木隔板 |
| 书架封面 | 缩至 80% 居中、圆角 3 dp、叠加书名 13 sp / 行高 15 sp；书本上边距 16 dp、下边距 4 dp、进度行 16 dp；列数自适应（手机 3 列，≥600 dp 4 列，≥800 dp 5 列），最后一行以不可点击深棕空格补齐 |

### 6.4 文件导入与宽屏行宽

- 书架「＋」弹「选择文件 / 选择文件夹」：选择文件走 Android SAF `ACTION_OPEN_DOCUMENT` 多选；选择文件夹走 `ACTION_OPEN_DOCUMENT_TREE`，递归限深 6 层、单次上限 500 个文件 / 1 GB，扁平化复制并带进度与取消；白名单 `.txt`/`.epub` → 当前所在书架（`books1` 或 `books2`），`.ttf`/`.otf`/`.ttc` → 固定 `books1/fonts` 根目录；同名自动改名 `书名(1).ext`（不做同名同大小去重）；一次性只读授权，不申请任何存储权限、不取持久目录权限；应用启动自动扫描两个书架目录。
- 正文排版宽度 `min(屏宽 - 左右边距×2, 360dp)`，水平居中（`extraLeftDp` 计入 `LayoutParams` 与绘制 `translateX`）；默认 20sp 下约 18 字/行，360dp 手机不触发，阔直板（如 Pura X View 440dp）行宽回到舒适区间。
| 12 套主题 | 见 `ReadingTheme.kt`，默认 `READING_THEMES[2]` |

### 6.5 可拖动滚动条

目录页与搜索页共用 `DraggableScrollbarBox`：内容超出一屏才显示；静止 6 dp / 50% 透明度，拖动时 9 dp / 80%；32 dp 宽透明触控区（thumb 上下各 12 dp 容错）+ 拖动手势；位置按 `first.index * avgRow - first.offset` 计算；白色条。

### 6.6 滑块与输入框

- 统一滑块（B 圆点，1.0.59 起）：用 Material3 `Slider` 的 `thumb` / `track` 插槽自绘——20 dp 白色圆点（按压不变形，不用默认 thumb）+ 4 dp 圆角细轨（未激活 `#666666`、激活白色，无 gap、无末端停点、无刻度），外层保留 48 dp 触控区；跳转章、左右边距、行间距、字号四处统一。Material3 1.3.1 默认 thumb 为 4×44 dp 竖条、轨道 16 dp 且不暴露轨高，不要直接用默认外观。
- 字号滑块：`steps = 24`（12~36 共 25 档）+ 回调 `Math.round` 夹取；`ReaderPrefs.fontSize()` 读取时圆整并夹到 12~36，保存时同样归一化（兼容旧存档小数）；大 A 右侧显示当前整数（14 sp `#BBBBBB`、宽 28 dp），拖动实时刷新数值、松手才重排预览。
- 更多设置滑块行：标签列 76 dp + 滑块 + 数值列 32 dp（`maxLines = 1`、`softWrap = false`，防三位数「100」折行）。
- 倒计时行：标签列常规 76 dp、内容宽 < 300 dp（320 dp 窄屏 / 大字体）时缩到 60 dp；输入框固定宽 64 dp × 高 36 dp（`BasicTextField`，**不要用 `OutlinedTextField` 限高**，会裁掉文字），白字 14 sp、白光标、无边框；仅正整数、默认 15、去前导 0、最多 8 位；右侧两行 11 sp `#999999`「≤100倒计时 / >100改密码」（100 算倒计时），确认按钮 36 dp。
- 更多设置面板底行：左「菜单/面板打开时音量键都可调音量」（开关开 / 关都显示，`weight(1f)`、单行 11 sp `#999999`）、右 `v<versionName>`。

### 6.7 交互规则

- 字号/行距/边距/主题/字体/加粗：面板内**预览不落盘**，确认才写偏好，取消完整还原（进入面板时保存 before 快照）。
- 音量键翻页、字体加粗：字体加粗跟随字体面板的预览/确认/取消；音量键翻页开关点按即生效并落盘，**面板打开期间仍不翻页、只调音量**。
- 字体加粗实现方式：`Paint.isFakeBoldText`（Skia 合成粗体），对已粗字体照常允许叠加；字宽缓存的 key 必须包含 `bold`。
- 每章首行样式：排版阶段给 `PageLine.isTitle` 打标；绘制时用 `titlePaint`（`textSize × 1.2`）按实测字宽绘制，排版时在标题行后追加 `lineHeightPx × 0.5` 留白（计入换页判断），不画下划线；翻页层复用 `PageBody` 自动一致。
- 底部进度口径：本章进度按当前页位置、本书进度按 `endCharOffset`，末章末页强制 100%；搜索结果的 `percent` 仍按命中点 `charOffset` 独立计算。
- 加密书架：生物识别优先，失败 3 次 / 锁定 / 不可用 → 降级数字口令（默认 `456`，明文存偏好）；书架切换与改密共用 `ShelfAuthGate`；改密成功不提示、不跳转，留在「更多设置」面板；倒计时输入 1–100 分钟跳系统时钟并尽量自动开始计时。
- 左右手互换：默认关、即时落盘、跨书保存；只对调点击分区方向（左 / 上 ↔ 右 / 下），在点击判断处取反即可，不要写进 `tapTurn` 内部（音量键短按复用 `tapTurn`，会被连带翻转）；拖动、音量键、长按音量键连翻方向不变。
- 搜索面板：进入即 `requestFocus` + 弹出输入法，并清空上次结果（`clearSearch`，取消任务 + 清空命中与状态）；点放大镜与退出面板时收起键盘。
- 目录查找：顶部「查找章节标题」输入框（`#444444` 底白字无边框），按标题包含匹配（忽略大小写），保留全部章节、滚动到首个匹配并高亮 `#565656`（与当前章同色）；无匹配或清空时静默滚回当前章；进入目录不自动弹键盘、退出收键盘。
- 底部安全区：跳转 / 更多设置 / 主题 / 选择字体 / 字体大小 5 个全屏面板的根 Column 在 `.background(panelBg)` 之后加 `navigationBarsPadding()`（背景仍为 `#333333` 不留白），否则最底部滑块、倒计时/提示行会被系统手势条遮挡或抢走触摸。

---

## 七、性能与功耗设计（不要回退的优化）

| 项 | 实现 | 收益 |
|---|---|---|
| 编码检测单遍扫描 | `detectEncoding` 合并 UTF-8 / UTF-16 / GBK-BIG5 统计 | 大书从 4 遍全文件降为 1 遍，首开/迁移 CPU 大幅降低 |
| 章节码点直传 | `reader_chapter_cps` + JNI `IntArray` | 消除 `u32ToUtf8 → JSON → malloc → UTF-16 解码 → JSONObject → codePoints()` 多份拷贝与 GC |
| `chapterLength()` | `BookParser` 新增虚接口 | 打开书与搜索不再复制末章整章正文 |
| Parser LRU = 1 | `kMaxCachedParsers = 1` | 常驻 native 内存只保留一本全书 UTF-32；低内存时 `reader_release_cache()` |
| 章节 LRU = 5 | `LinkedHashMap` 容量 5 | 正文码点数组复用，控制 Java/ArkTS 堆占用 |
| 字宽 LRU = 4096 | `WidthKey`（字体/字号/bold） | 逐字测量只做一次 |
| 按需分页与整章预排 | `prepareTurnTarget` 一次排完整章，去掉两段式后台重排；仅滑块预览按需 `stopAfterOffset` 提前终止 | 跨章页列表始终完整，避免新章第一页卡顿与两段式补排尖峰 |
| 硬件层翻页动画 | `graphicsLayer` 两页平移，无离屏 Bitmap | 逐帧不重绘文字；规避 P40 上 PingFang Heavy 翻页回退默认字体 |
| 节流与暂停 | 进度 60s、统计暂停落盘；底栏无定时器，随翻页重组刷新 | 无后台轮询与无谓 IO |
| 包体积 | `-Os -ffunction-sections -Wl,--gc-sections`、仅 `material-icons-core` 5 个图标 | `libreader-jni.so` 约 512 KB，正式包仅 `arm64-v8a` 约 4 MB |

**明确不要做的回退**：
1. 不要改回离屏软件 Canvas 双 Bitmap 翻页 —— 1.0.32 已证实会导致华为 P40 翻页时字体回退默认字体，且增加内存。
2. 不要把静态页逐字绘制改成每帧重绘或加 `Shadow`/复杂滤镜 —— 会显著增加 GPU 与耗电。
3. 不要扩展编码范围（用户已确认当前 UTF-8 / UTF-16 / GBK / GB2312 / BIG5「够了」）。
4. 不要放宽 `-Wl,--no-undefined` 去删 `typesetter.cpp`/`json_parser.cpp`，否则残留 `reader::` UND 符号有 dlopen 崩溃风险。

---

## 八、已知问题、真机坑与回归清单

### 8.1 已知限制

- GB18030 四字节区、UTF-32、Big5-HKSCS、日韩编码不支持；EPUB 固定 UTF-8，内嵌非 UTF-8 XHTML 会乱码。
- EPUB 图片未渲染；章节标题优先取 NCX `<navLabel><text>`，回退正文首个 `<h1>~<h6>` / `<title>`，再回退「第 N 节」，并保守跳过 spine 首位封面页（名称/标签含 cover/封面且去空白正文 ≤ 60 码点）；`docs/LIMITATIONS.md` 早期关于「字宽估算」「手动切编码」的描述已过时，以本文和 `README.md` 为准。
- 取消「我的」页后，阅读统计、休息提醒与「我的」页版本号无 UI 入口；版本号仍在「更多设置」面板底行显示。
- 加密口令明文存储于 SharedPreferences，默认 `456`，无找回入口；鸿蒙端建议改用系统安全存储（如 `huks` / 加密首选项），但须保持同口径降级逻辑。
- 跨章上一页（取末页）仍需整章排版，未做反向分页。

### 8.2 已踩过的坑

| 坑 | 结论 |
|---|---|
| P40 翻页 recycled bitmap 闪退 | 1.0.25 修复；不要再引入离屏 Bitmap 复用 |
| P40 PingFang Heavy 翻页变默认字体 | 1.0.32 改硬件加速两页平移根治 |
| `turnPhase` 未切回 1 | 1.0.37 修复，见 6.2 |
| `OutlinedTextField` 限高 36dp 裁字 | 改 `BasicTextField + Box(36.dp)` |
| 去掉 `Scaffold` 后顶栏被状态栏遮挡 | 补 `statusBarsPadding() + navigationBarsPadding()` |
| Gradle JVM 用 JDK 25 四段版本号 | Kotlin 2.0.21 解析失败；**必须用 JDK 21** |
| JNI `GetStringUTFChars` | Modified UTF-8 与标准 UTF-8 对 emoji/增补平面不一致；自写 UTF-16 转换 |
| Material3 `Slider` `drawTicks` | 1.3.1 无此参数，且本身不绘制刻度 |

### 8.3 鸿蒙端最小回归用例

1. **编码**：UTF-8 / BOM / UTF-16LE / BE ± BOM / GBK / BIG5 八类样本，正文与搜索结果一致。
2. **大书**：30 MB GBK 长篇，打开、目录、全文搜索、跳转预览、连续跨章翻页、进度记忆。
3. **EPUB**：自制 3 章 EPUB，元数据、真实章节标题、封面页跳过、章节数、总字数百分比、跨章翻页；另测无 NCX 的 EPUB3 标题回退。
4. **排版**：标点避头尾、段间距、行距 5% 档、自定义 TTF + 加粗叠加、surrogate pair/emoji。
5. **交互**：拖动松手提交/回弹时长与曲线、点击 560ms、长按连翻、音量键开关、面板预览/确认/取消。
6. **稳定性**：低内存触发 `releaseCache`、切后台/回前台统计不丢、进程重启进度恢复、加密门生物/口令降级路径。

---

## 九、建议实施顺序

1. **阶段 A — 核心复用**：按第 2、4 节编译 `core/` 为鸿蒙 `.so`，跑通 8 类编码样本 + EPUB 的 NAPI 单测，验证码点口径与 C 接口返回。
2. **阶段 B — 数据层**：迁移 Room 表结构、解析缓存签名 `v2:<size>:<mtime>`、`ReaderPrefs` 键名、阅读统计逻辑。
3. **阶段 C — 阅读页骨架**：按第 5、6 节实现 Typesetter + 翻页状态机 + Canvas 绘制，优先保证翻页手感与排版对齐。
4. **阶段 D — 书架与面板**：书架网格、加密门、12 套主题、目录/搜索/跳转/更多设置/倒计时。
5. **阶段 E — 回归与调优**：执行 8.3 清单，验证功耗与大书表现。

---

## 十、参考资料

- `docs/API.md` — 统一 C 接口与 JSON 字段
- `docs/BUILD.md` — 桌面与 Android 构建命令
- 本文第六节即最终 UI 规格基线（初始参考规格与 AnyView 逆向分析记录仅本地保留，不入库）
