# 构建说明

## 环境要求

- CMake 3.20+（Android NDK 侧 3.22.1）
- C++17 编译器（Windows: MSVC；Android: NDK Clang；HarmonyOS: DevEco NDK）
- 第三方依赖已随源码提供：`core/third_party/miniz-3.1.2`、`core/third_party/pugixml-1.16`
- Android 构建：**JDK 21**（Kotlin 2.0.21 不接受 JDK 25 的四段版本号如 `25.0.5.1`）、Android SDK Platform 34、KSP 插件

## 构建 C++ 核心（Windows / 桌面）

```bat
cmake -S core -B build
cmake --build build --config Release
```

产物在 `build/Release/`：

- `reader_core.dll` + `reader_core.lib` —— 共享库（Windows 上等价于类 Unix 的 `libreader_core.so`）
- `reader_cli.exe` —— 统一 C 接口测试程序
- `encoding_test.exe` / `parser_test.exe` / `epub_test.exe` / `typesetter_test.exe` —— 各模块测试程序

> MSVC 下 CMakeLists 已加 `/utf-8`，因为源码含中文注释。

## 测试

```bat
cd core\samples
..\..\build\Release\encoding_test.exe utf8_bom.txt decoded.txt
..\..\build\Release\parser_test.exe chapters.txt
..\..\build\Release\epub_test.exe book1.epub
..\..\build\Release\typesetter_test.exe
cd ..\..
build\Release\reader_cli.exe core\samples\chapters.txt
```

## 生成码表与测试样例

码表与样例已生成并提交，无需重跑。若需重新生成：

```bat
python core\tools\gen_encoding_tables.py
python core\tools\gen_test_samples.py
python core\tools\gen_txt_samples.py
python core\tools\gen_epub_samples.py
```

## 构建 Android

1. 在 `android/local.properties` 配置 `sdk.dir`（本地文件，不入库）。
2. 在 `android/keystore.properties` 配置签名信息（**不入库**，模板见下）：

```properties
storeFile=foxreader-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

3. 构建：

仓库未附带 `gradlew` 脚本与 wrapper jar，使用本机 Gradle 8.13（位于 `android/.gradle-local/gradle-8.13`）；若系统默认 Java 不是 21，需显式设置 `JAVA_HOME`：

```bash
cd android
JAVA_HOME=/c/Users/foolf/tools/jdk21 ./.gradle-local/gradle-8.13/bin/gradle assembleRelease --offline --no-daemon
```

产物：`android/app/build/outputs/apk/release/app-release.apk`（当前基线 SHA-256 `93803e2c…`，v2 证书 `ceb130de…`，与 `FoxReader_1.0.59.apk` 一致）。

### ABI 约定

| 包类型 | `abiFilters` | 说明 |
|---|---|---|
| 测试包 | `arm64-v8a, x86_64` | 便于模拟器直接安装验证；文件名带「测试包」 |
| 正式版 | `arm64-v8a` | 仅 64 位 ARM；产出前从 `build.gradle.kts` 去掉 `x86_64` |

签名证书 `android/foxreader-release.jks` 与 `android/keystore.properties` 仅本地保存，**禁止提交到仓库**。同证书签名的版本可直接覆盖安装。

## HarmonyOS

HarmonyOS 端通过 NAPI 直接链接 `core/` 同一份源码，不复制算法文件。具体 CMake 配置与绑定层设计见 [docs/HARMONY_PORT_GUIDE.md](HARMONY_PORT_GUIDE.md)。
