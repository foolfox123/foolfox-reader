package com.foolfox.reader.nativebridge

/**
 * C++ 共享引擎的 Kotlin 门面。
 * 目录/搜索等元数据接口返回 JSON 字符串；章节正文走码点直传，避免多次编码转换与拷贝。
 */
object ReaderCore {

    init {
        System.loadLibrary("reader-jni")
    }

    external fun nativeParseBook(path: String): String
    external fun nativeParseMeta(path: String): String
    external fun nativeSearchBook(path: String, keyword: String): String
    external fun nativeSearchBookPage(
        path: String,
        keyword: String,
        startChapter: Int,
        startCharOffset: Long,
        maxMatches: Int,
    ): String
    external fun nativeReleaseCache()

    /**
     * 将章节正文的 Unicode 码点直接写入 [out]。
     * @return 实际码点数；若大于 [out].size 表示缓冲不足（返回负值 -n，调用方按 n 重分配后重试）；失败返回 -1。
     */
    external fun nativeChapterCodePoints(path: String, index: Int, out: IntArray): Int
}
