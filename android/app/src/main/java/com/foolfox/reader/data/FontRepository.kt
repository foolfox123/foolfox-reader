package com.foolfox.reader.data

import android.content.Context
import android.graphics.Typeface
import android.util.Log
import java.io.File

/**
 * 字体仓库：扫描应用外部私有目录 books1/fonts/ 下的字体文件（ttf/otf/ttc）。
 * 用户往该目录增删字体文件即可，重启或重新进入字体面板会重新扫描。
 * 提供「系统默认」项 + 用 Typeface.createFromFile 加载的自定义字体。
 */
object FontRepository {
    private const val TAG = "ReaderFont"
    const val FONT_DIR = "books1/fonts"

    // 进程内缓存：扫描结果与 Typeface 实例，避免重复 listFiles / createFromFile。
    private val cacheLock = Any()
    private var cachedDirSignature: String? = null
    private var cachedScan: List<FontItem>? = null
    private val typefaceCache = HashMap<String, Typeface>()

    /**
     * 内存回收：清空字体扫描结果与 Typeface 实例缓存。
     * 字体目录会在下次进入字体面板时重新扫描，Typeface 会在下次排版时按路径重建，功能不受影响。
     */
    fun trimMemory() {
        synchronized(cacheLock) {
            cachedDirSignature = null
            cachedScan = null
            typefaceCache.clear()
        }
    }

    /** 字体目录的绝对路径。 */
    fun fontsDir(context: Context): File = File(context.getExternalFilesDir(null), FONT_DIR)

    /** 字体项：displayName 用于界面显示，file 为空表示系统默认。 */
    data class FontItem(
        val displayName: String,
        val file: File?,
    ) {
        val isDefault: Boolean get() = file == null
    }

    /** 扫描字体目录，返回「系统默认」+ 所有字体文件（按文件名排序）。目录签名未变时复用缓存。 */
    fun scan(context: Context): List<FontItem> {
        val dir = fontsDir(context)
        migrateLegacyFonts(context, dir)
        if (!dir.exists()) dir.mkdirs()
        val files = dir.listFiles { f ->
            f.isFile && f.extension.let { ext ->
                ext.equals("ttf", true) || ext.equals("otf", true) || ext.equals("ttc", true)
            }
        }?.sortedBy { it.name } ?: emptyList()
        // 以文件名+大小+修改时间做签名，目录无变化直接返回缓存
        val signature = files.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
        synchronized(cacheLock) {
            cachedScan?.let { if (signature == cachedDirSignature) return it }
            val result = listOf(FontItem("系统默认", null)) + files.map { FontItem(it.nameWithoutExtension, it) }
            cachedDirSignature = signature
            cachedScan = result
            // 目录变化时清掉失效的 Typeface 缓存
            val validPaths = result.mapNotNull { it.file?.absolutePath }.toSet()
            typefaceCache.keys.removeAll { it !in validPaths }
            return result
        }
    }

    /** 把旧版 books/fonts 下的字体搬到 books1/fonts，老版本升级后字体不丢。 */
    private fun migrateLegacyFonts(context: Context, target: File) {
        val root = context.getExternalFilesDir(null) ?: return
        val legacy = File(root, "books/fonts")
        if (!legacy.exists()) return
        val files = legacy.listFiles { f ->
            f.isFile && f.extension.let { it.equals("ttf", true) || it.equals("otf", true) || it.equals("ttc", true) }
        } ?: return
        if (files.isEmpty()) return
        target.mkdirs()
        for (file in files) {
            val dst = File(target, file.name)
            if (dst.exists()) {
                file.delete()
                continue
            }
            try {
                if (!file.renameTo(dst)) {
                    file.copyTo(dst, overwrite = false)
                    file.delete()
                }
            } catch (e: Exception) {
                Log.e(TAG, "migrateLegacyFonts: failed ${file.absolutePath}", e)
            }
        }
    }

    /** 解析为 Typeface，供自绘排版逐字测量使用。系统默认用 SERIF，与 Compose 的 FontFamily.Serif 一致。 */
    fun resolveTypeface(item: FontItem): Typeface {
        val file = item.file ?: return Typeface.SERIF
        val key = file.absolutePath
        synchronized(cacheLock) {
            typefaceCache[key]?.let { return it }
            val created = try {
                Typeface.createFromFile(file)
            } catch (e: Exception) {
                Log.e(TAG, "resolveTypeface failed: ${file.absolutePath}", e)
                Typeface.SERIF
            }
            typefaceCache[key] = created
            return created
        }
    }
}
