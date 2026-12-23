# 已知限制与架构决策

> 基线：1.0.44。早期「阶段 1」文档中关于字宽估算、手动切换编码、页面缓存的描述已过时，以本文与 [docs/HARMONY_PORT_GUIDE.md](HARMONY_PORT_GUIDE.md) 为准。

## 核心架构决策

1. **动态库产物命名**：类 Unix 下 `libreader_core.so` / `libreader-jni.so`，Windows 下 `reader_core.dll` + `reader_core.lib`，HarmonyOS 按 DevEco 规范产出 `.so`。
2. **GBK/BIG5 解码方式**：未使用 iconv 或 Win32 API，改用 Python 生成的静态 `uint16_t` 查表（`core/src/encoding_tables.cpp`）。理由：核心引擎需跨平台（Windows/Android/HarmonyOS NDK），纯 C++ 查表无平台依赖、行为一致。GBK 21791 项、BIG5 13710 项，均在 BMP 内。
3. **章节识别**：未用 `std::regex`（`std::u32string` 正则跨平台不一致），改用码点层面手工扫描，支持中文/阿拉伯数字 + 章节卷部回篇集。
4. **标点避头尾**：采用「挤压法」——行首禁则标点挤到当前行末尾（允许略微超宽），而非把上一行末字符拉下来。
5. **JSON 实现**：自研极简 `JsonBuilder`（仅序列化）与 `parseJson`，无第三方 JSON 库，零网络依赖。
6. **移动端排版在平台层**：桌面 CLI 保留 `reader_paginate` 估算式分页；Android 由 `Typesetter.kt` 用真实字体 `Paint.measureText` 逐字实测，HarmonyOS 建议同样在 ArkTS 实现，以精确控制字体、加粗与边距。
7. **章节正文直传码点**：移动端走 `reader_chapter_cps` 直传 UTF-32 码点数组，避免 UTF-8/JSON 多份拷贝。

## 当前已知限制

1. **编码范围**：支持 UTF-8（含 BOM）、UTF-16LE/BE（含/不含 BOM，含代理对）、GBK/GB2312、BIG5；**不支持** GB18030 四字节区（双字节部分等同 GBK 故多数可用）、UTF-32、Big5-HKSCS、Shift-JIS/EUC-JP/EUC-KR。无 BOM 且几乎全中文（ASCII 极少）的 UTF-16 因 0x00 偏置低于 8% 可能漏判；TXT 不读取文件内编码声明，无手动选编码入口。用户已确认当前范围「够了」。
2. **EPUB 图片未渲染**：Android 侧 `READER_ANDROID` 宏跳过 zip 图片路径收集；EPUB 内嵌 XHTML 固定按 UTF-8 解析，非 UTF-8 会乱码。
3. **EPUB 章节标题**：按 spine 顺序生成「第 N 节」占位标题，未从 `<h1>`/`<title>` 提取真实标题。
4. **BIG5 判别**：GBK 常用字字节对几乎全部落在 BIG5 合法区间内，判别依赖三个启发式特征（专属 lead/trail 区间、单表命中、trail 0x40-0x7E 比例）；极端短文本或特殊用字可能误判。
5. **全文内存驻留**：TXT 解析器将全文解码为 `std::u32string` 常驻（C++ 解析器 LRU=1），10MB 文件约 40MB native 内存；30MB GBK 长篇已实测正常，>50MB 需评估流式改造。
6. **跨章上一页**：`prepareTurnTarget(dir>0)` 支持提前终止只排首页；跨章上一页（取末页）仍需整章排版。
7. **加密口令存储**：Android 默认口令 `456`，明文存于 SharedPreferences，无找回入口；HarmonyOS 端建议改用系统安全存储，但保持同口径生物识别→口令降级逻辑。
8. **已移除的 UI 入口**：取消「我的」页后，阅读统计、休息提醒与「我的」页版本号无 UI 入口；版本号仍在「更多设置」面板底行显示。
