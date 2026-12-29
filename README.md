# 狐狸阅读器（Fox Reader）

一款面向中文长篇小说、以「本地、纯净、省电、像纸书一样顺手」为目标的 Android 阅读器。
界面与翻页手感参考 AnyView，核心解析引擎为纯 C++17 实现，可从同一套源码移植到 HarmonyOS。

- **零联网**：Manifest 不申请 `INTERNET`，无账号、无广告、无书城、无遥测。
- **零存储权限**：只访问应用外部私有目录 `Android/data/com.foolfox.reader/files/books1|books2`；书架「＋」通过系统文件选择器（SAF）一次性只读授权导入，无需申请读写外部存储。
- **纯本地离线**：书籍不离开设备，打开即读。
- **大书友好**：30 MB 级 GBK 长篇实测解析、搜索、排版、翻页流畅。

---

## 功能总览

### 1. 书架

| 功能 | 说明 |
|---|---|
| 双书架 | `books1` 公开书架、`books2` 加密书架；公开→加密需验证，加密→公开无需验证 |
| 书架加密 | 生物识别优先（指纹/人脸），生物失败 3 次 / 被锁定 / 不可用时自动降级数字口令；默认口令 `456`；验证弹窗标题为「书架加密」 |
| 改密 | 阅读页「更多设置」倒计时栏输入大于 100 的数字并确认，经同一验证组件验证通过后修改口令，不跳转、不提示 |
| 自动扫描 | 启动时自动扫描两个书架目录（含子目录），自动识别 TXT / EPUB，新增/移除同步到 Room 数据库 |
| 文件导入 | 书架右上角「＋」弹「选择文件 / 选择文件夹」：支持多选文件，或整目录递归导入（限深 6 层、单次 500 文件 / 1GB、带进度与取消）；`.txt`/`.epub` 按当前所在书架落入 `books1` 或 `books2`，`.ttf`/`.otf`/`.ttc` 固定进 `books1/fonts` 根目录，同名自动改名递增保存；零存储权限 |
| 封面与网格 | 手机 3 列（≥600dp 4 列、≥800dp 5 列）自适应网格，10 张内置封面随机分配，80% 缩放居中 + 3dp 圆角，深棕格子 + 浅木隔板视觉；最后一行自动补齐不可点击空格 |
| 进度展示 | 封面下方点状进度条 + 百分比；书籍轻度下沉；已读按最近阅读时间倒序，未读按书名拼音升序 |
| 书籍管理 | 长按卡片进行重命名 / 删除 / 移动书架；重命名与移动会同步改动实际文件 |

### 2. 阅读排版

| 功能 | 说明 |
|---|---|
| 格式 | TXT、EPUB（OPF spine 顺序、XHTML 正文提取；NCX / 正文标题提取真实章节名，保守跳过封面页） |
| 编码自动识别 | **单遍扫描**同时完成 UTF-8 / UTF-16LE/BE / GBK / GB2312 / BIG5 判别；支持 BOM 与无 BOM；无法解码字节替换为 `U+FFFD`，不崩溃 |
| 章节识别 | 中文/阿拉伯数字 + 章/回/卷/部/篇/集，码点层面全文扫描与投票校验，不依赖正则 |
| 逐字实测排版 | 参考 AnyView 思路：`Paint.measureText` 逐字实测宽度并断行，非 `TextView`/`StaticLayout` 自动折行；左右边距恒等；正文最大宽 360dp（默认 20sp 约 18 字/行）并水平居中，阔屏手机不拉长行宽，普通手机零影响 |
| 中文排版细节 | 首行缩进 2 全角空格；标点避头尾（挤压法）；段间距固定 1.2 倍行高；左右边距与行距净空均 0~100 每 5 一档、默认 25；每章首行 1.2 倍字号 + 约半行留白（无下划线）；支持 surrogate pair / emoji |
| 主题 | 12 套配色（9 套 AnyView 系统配色 + 3 套护眼配色） |
| 字体 | 系统默认 + 从 `books1/fonts` 加载 TTF / OTF / TTC 自定义字体，字体目录签名缓存 + Typeface 缓存；字体文件缺失自动回退系统默认 |
| 字体加粗 | Skia 合成粗体（`Paint.isFakeBoldText`），对已粗字体同样允许叠加；位于「选择字体」面板，遵循预览 / 确认 / 取消 |
| 字号与边距 | 菜单「字体大小」调字号、更多设置左右边距与行间距，拖动实时预览正文，确认才落盘，取消完整还原 |

### 3. 翻页与交互

| 功能 | 说明 |
|---|---|
| 横向平移 | 对齐 AnyView「横向平移」：两页纯横向平移，无翻起页变暗、无书脊阴影 |
| 时长与曲线 | 点击翻页 560ms；拖动松手按剩余距离计算时长（最低 120ms、上限 560ms）；统一 `ViscousFluidEasing`；长按连翻无动画 |
| 硬件加速路径 | 两个 `Box + graphicsLayer { translationX } + background` 直接承载正文页面，不创建离屏 Bitmap，避免部分机型翻页时字体回退默认字体，同时省内存 |
| 手势 | 左右 1/3 点击翻页、中部呼出菜单、拖动翻页带跟手与回弹；「更多设置」可开「左右手互换」整体对调点击分区（拖动与音量键方向不变，默认关、即时落盘）；音量键翻页可开关（开关即时生效，面板打开时仍只调音量不翻页） |
| 跨章预取 | 提前一次排完整章目标（1000ms 超时降级直切），避免新章第一页卡顿；动画中断时先原子提交目标再处理连点 |
| 菜单 | 目录 / 跳转 / 字体大小 / 主题 / 更多；顶部搜索入口 |

### 4. 目录、搜索与跳转

| 功能 | 说明 |
|---|---|
| 目录 | 深灰 `#333333` 底 + 白字，当前章高亮 `#565656`；顶部「查找章节标题」输入框按标题包含匹配（忽略大小写），输入即滚动并高亮首个匹配章，无匹配静默回当前章；进入目录不自动弹键盘、点输入框才弹；可拖动滚动条（静止 6dp/50%，拖动 9dp/80%，32dp 透明触控区） |
| 全书搜索 | 进入即自动聚焦并弹出输入法、清空上次结果；码点层面匹配中文，从全书开头后台分批流式扫描（每批 100 条、软上限 2000 条、可停止、支持后半部章节）；点放大镜自动收起输入法；每条显示所属章节标题 + 命中百分比（浅蓝 `#64B5F6`）+ 上下文与关键词高亮（亮红 `#FF7043`）；结果超一屏显示可拖动滚动条；输入框 `#444444` 底白字、无边框、白色光标 |
| 跳转 | 滑块拖动时按锚点提前终止分页，实时预览目标章节首页，无需整章等待 |

### 5. 更多设置与实用工具

| 功能 | 说明 |
|---|---|
| 紧凑单行设置 | 七行：左右边距、行间距（自绘 20dp 圆点 + 4dp 细轨滑块，48dp 触控区）、选择字体、左右手互换、音量键翻页、倒计时；底行提示「菜单/面板打开时音量键都可调音量」+ 版本号 |
| 阅读倒计时 | 输入 1–100 分钟直接调起系统时钟计时（`AlarmClock.ACTION_SET_TIMER`，`EXTRA_SKIP_UI=true`），尽量自动开始计时；输入大于 100 进入改密验证；输入框 64dp 宽、限高 36dp、白字白光标无边框，右侧两行明示「≤100倒计时 / >100改密码」（100 算倒计时） |
| 阅读统计 | `elapsedRealtime` 单调时钟计时，前台/阅读页双状态，按会话开始日归属；切后台或离开阅读页自动暂停落盘 |
| 进度记忆 | 以 `{章节索引, 全书码点偏移}` 为锚点，改字号/边距后仍可准确定位；60 秒节流落盘 + 切页/退出强制落盘；解析缓存签名 `v2:<size>:<mtime>` |
| 低内存保护 | `onTrimMemory` 触发清理 C++ 解析器缓存与 Kotlin 章节 LRU |

---

## 核心优点

1. **真正离线私密的本地阅读**：不联网、不申请存储和定位权限，书和阅读记录只在本机。
2. **跨平台同源 C++ 引擎**：`core/` 为纯 C++17 + 两个轻量第三方库（miniz、pugixml），不调用任何平台编码 API；Android 通过 JNI 链接同一份源码，HarmonyOS 可直接复用并写 NAPI 绑定，双端算法不会分叉。
3. **面向中文长篇的编码与排版**：静态查表覆盖 UTF-8 / UTF-16 / GBK / GB2312 / BIG5，单遍扫描判别；逐字实测宽度 + 标点避头尾，视觉整齐。
4. **低耗电设计**：
   - 编码识别单遍扫描（大书从 4 遍全文件降为 1 遍）；
   - 章节正文 JNI 直传 `IntArray` 码点，省掉 UTF-8→JSON→UTF-16→JSONObject 多次拷贝；
   - C++ 解析器缓存容量 1、Kotlin 章节 LRU 5、字宽 LRU 4096；
   - 跳转预览按需提前终止分页；跨章一次排完整章，避免两段式补排与翻页争 CPU；
   - 静态页只在翻页时绘制，动画走 `graphicsLayer` 硬件层，不逐帧重绘文字；
   - 无后台服务、无轮询、无网络心跳，进度与统计均节流落盘。
5. **无外部 SDK 依赖**：仅 AndroidX 基础组件（Compose / Room / Biometric）+ 两个随源码提供的 C/C++ 库，构建轻量、可离线编译。
6. **已验证的稳定性**：8 类编码样本、30 MB GBK 长篇、EPUB 跨章翻页、搜索与跳转均在模拟器完成回归；同签名覆盖安装，修复过 recycled bitmap 与字体回退等真机崩溃/显示问题。

---

## 编码支持范围

| 编码 | 支持情况 |
|---|---|
| UTF-8（含 BOM、纯 ASCII） | 支持 |
| UTF-16LE / UTF-16BE（含/不含 BOM，含代理对） | 支持 |
| GBK / GB2312（约 21791 个双字节映射） | 支持 |
| BIG5（约 13710 个双字节映射） | 支持 |
| GB18030 四字节区、UTF-32、Big5-HKSCS、Shift-JIS / EUC-JP / EUC-KR | 不支持 |
| EPUB 内嵌 XHTML | 固定按 UTF-8 解析 |

> 无 BOM 且几乎全中文（ASCII 极少）的 UTF-16 因 0x00 偏置低于 8% 可能漏判；TXT 不读取文件内编码声明。

---

## 项目结构

```text
.
├── core/                       # 纯 C++17 共享解析与排版核心（Windows / Android / HarmonyOS 共用）
│   ├── include/                # 统一 C 接口 reader_core.h 及各模块头文件
│   ├── src/                    # encoding / txt_parser / epub_parser / zip_reader / xml_util / reader_core ...
│   ├── third_party/            # miniz-3.1.2 (ZIP)、pugixml-1.16 (XML)
│   ├── cli/                    # 命令行测试程序与 unit tests
│   ├── samples/                # 编码与 EPUB 测试样例
│   └── tools/                  # 码表与样例生成脚本
├── android/                    # Android 客户端（Jetpack Compose + Kotlin + JNI）
│   └── app/src/main/
│       ├── cpp/                # reader_jni.cpp + CMakeLists.txt（直接链接 ../../../../../core）
│       └── java/com/foolfox/reader/
│           ├── nativebridge/   # ReaderCore.kt JNI 门面
│           ├── data/           # Room 数据库、BookRepository、FontRepository
│           └── ui/
│               ├── shelf/      # 书架、加密验证门
│               └── reader/     # 阅读页、排版、状态、面板、偏好、统计
├── docs/                       # 技术文档、接口说明、构建与鸿蒙移植指南
└── pic/                        # 10 张内置封面
```

> 自定义 TTF / OTF / TTC 字体请自行放入 `books1/fonts/`；仓库不含第三方字体文件。

## 快速开始

### 放置书籍

```text
/storage/emulated/0/Android/data/com.foolfox.reader/files/
├── books1/                     # 公开书架（含子目录，含 fonts/ 字体目录）
└── books2/                     # 加密书架
```

把 `.txt` / `.epub` 复制进去，重新打开应用即可自动扫描到书架；也可直接点书架右上角 **「＋」** →「选择文件」选入多本 `.txt`/`.epub` 或 `.ttf`/`.otf`/`.ttc` 字体，或 →「选择文件夹」整目录递归导入，书籍按当前书架落盘、字体固定进 `books1/fonts`，无需知道 `Android/data` 路径，也不申请任何存储权限。同名文件自动以 `书名(1).ext` 形式保留两份。默认书架加密口令 `456`。

### 构建 Android

要求：Android SDK Platform 34、NDK（CMake 3.22.1）、**JDK 21**（Kotlin 2.0.21 不接受 JDK 25 的四段版本号）。

签名配置放在 `android/keystore.properties`（**不入库**）：

```properties
storeFile=foxreader-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

仓库未附带 `gradlew` 脚本与 wrapper jar，使用本机 Gradle 8.13（`android/.gradle-local/gradle-8.13`）：

```bash
cd android
JAVA_HOME=/c/Users/foolf/tools/jdk21 ./.gradle-local/gradle-8.13/bin/gradle assembleRelease --offline
```

测试包 `abiFilters` 为 `arm64-v8a, x86_64`；正式版仅保留 `arm64-v8a`。详见 [docs/BUILD.md](docs/BUILD.md)。

### 构建 C++ 核心（桌面验证）

```bash
cmake -S core -B build
cmake --build build --config Release
```

## 文档索引

- [详细使用说明](docs/USER_GUIDE.md) — 每一项功能的操作方法与常见问题
- [技术架构与鸿蒙端移植指南](docs/HARMONY_PORT_GUIDE.md) — 模块分层、NAPI 对接、UI 规格基线、性能与避坑清单
- [统一 C 接口说明](docs/API.md)
- [构建说明](docs/BUILD.md)
- [已知限制](docs/LIMITATIONS.md)
- [版本更新记录](CHANGELOG.md)

## 路线图

- [x] 跨平台 C++ 解析核心与编码识别
- [x] Android 阅读器完整功能（书架 / 加密 / 排版 / 翻页 / 搜索 / 主题 / 字体 / 统计 / 倒计时）
- [x] 性能与功耗专项优化
- [ ] HarmonyOS 端（复用 `core/`，NAPI 绑定 + ArkUI 实现）
- [x] EPUB 真实章节标题（NCX / h1~h6）与封面页跳过
- [ ] EPUB 内嵌图片渲染
- [ ] 截图与真机演示材料补充

## 许可

本项目代码采用 [MIT License](LICENSE)。随附第三方库保留各自许可：
`core/third_party/miniz-3.1.2/LICENSE`（MIT / public domain）、`core/third_party/pugixml-1.16/LICENSE.md`（MIT）。
