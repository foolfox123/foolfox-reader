cmake_minimum_required(VERSION 3.20)
project(reader_core VERSION 0.1.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

# 源码含中文注释，MSVC 需强制以 UTF-8 解码，否则按 GBK 代码页会误判预处理指令
if(MSVC)
  add_compile_options(/utf-8)
endif()

# 第三方轻量依赖：miniz（ZIP）、pugixml（XML）
add_library(miniz STATIC third_party/miniz-3.1.2/miniz.c)
target_include_directories(miniz PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/third_party/miniz-3.1.2)

add_library(pugixml STATIC third_party/pugixml-1.16/src/pugixml.cpp)
target_include_directories(pugixml PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/third_party/pugixml-1.16/src)

# 共享核心库：Windows 产出 reader_core.dll(+reader_core.lib)，类 Unix 产出 libreader_core.so
add_library(reader_core SHARED
  src/reader_core.cpp
  src/encoding.cpp
  src/encoding_tables.cpp
  src/file_util.cpp
  src/txt_parser.cpp
  src/zip_reader.cpp
  src/xml_util.cpp
  src/epub_parser.cpp
  src/typesetter.cpp
  src/json_builder.cpp
  src/json_parser.cpp
)
target_include_directories(reader_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_link_libraries(reader_core PRIVATE miniz pugixml)
target_compile_definitions(reader_core PRIVATE READER_CORE_EXPORTS)

# 命令行测试程序
add_executable(reader_cli cli/main.cpp)
target_link_libraries(reader_cli PRIVATE reader_core)

# 编码测试程序（编码接口是 C++ 内部 API，直接编译源码而非走 C 接口）
add_executable(encoding_test cli/encoding_test.cpp src/encoding.cpp src/encoding_tables.cpp)
target_include_directories(encoding_test PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}/include
)

# TXT 解析器测试程序（直接编源码）
add_executable(parser_test cli/parser_test.cpp
  src/txt_parser.cpp src/encoding.cpp src/encoding_tables.cpp src/file_util.cpp)
target_include_directories(parser_test PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}/include
)

# EPUB 解析器测试程序（直接编源码）
add_executable(epub_test cli/epub_test.cpp
  src/epub_parser.cpp src/zip_reader.cpp src/xml_util.cpp
  src/encoding.cpp src/encoding_tables.cpp src/file_util.cpp src/txt_parser.cpp)
target_include_directories(epub_test PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}/include
  ${CMAKE_CURRENT_SOURCE_DIR}/third_party/miniz-3.1.2
  ${CMAKE_CURRENT_SOURCE_DIR}/third_party/pugixml-1.16/src
)
target_link_libraries(epub_test PRIVATE miniz pugixml)

# 排版分页测试程序
add_executable(typesetter_test cli/typesetter_test.cpp
  src/typesetter.cpp src/encoding.cpp src/encoding_tables.cpp)
target_include_directories(typesetter_test PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}/include
)

if(MSVC)
  target_compile_options(miniz PRIVATE /W1)
endif()
