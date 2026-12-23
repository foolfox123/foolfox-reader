cmake_minimum_required(VERSION 3.22.1)
project("reader-jni")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 直接引用阶段 1 的 C++ 共享引擎源码，避免复制导致双端算法分叉。
# app/src/main/cpp -> E:/1/core 共 5 级上级目录。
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
    ${CORE_DIR}/third_party/pugixml-1.16/src/pugixml.cpp
)

target_include_directories(reader-jni PRIVATE
    ${CORE_DIR}/include
    ${CORE_DIR}/third_party/miniz-3.1.2
    ${CORE_DIR}/third_party/pugixml-1.16/src
)

# NDK Clang 默认以 UTF-8 读取源码，无需 MSVC 的 /utf-8。
find_library(log-lib log)
target_link_libraries(reader-jni ${log-lib})

# 正式版瘦身：按函数分段并在链接时丢弃未引用代码（如旧的 C++ 分页/版本号接口）。
target_compile_options(reader-jni PRIVATE -Os -ffunction-sections -fdata-sections)
target_link_options(reader-jni PRIVATE -Wl,--gc-sections)
# Android 排版不渲染 EPUB 图片，编译期去掉 zip 图片路径收集（CLI 侧保留）。
target_compile_definitions(reader-jni PRIVATE READER_ANDROID)
