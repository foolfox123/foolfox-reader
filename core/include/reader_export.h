#pragma once

// 动态库符号导出宏。
// Windows 下构建 DLL 时导出，使用时导入；类 Unix 平台使用默认可见性。
#if defined(_WIN32) || defined(_WIN64)
  #ifdef READER_CORE_EXPORTS
    #define READER_API __declspec(dllexport)
  #else
    #define READER_API __declspec(dllimport)
  #endif
#else
  #define READER_API __attribute__((visibility("default")))
#endif
