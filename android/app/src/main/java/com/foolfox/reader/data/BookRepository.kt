package com.foolfox.reader.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.foolfox.reader.nativebridge.ReaderCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * 书籍仓库：扫描应用外部私有目录下的 books1/ 与 books2/ 两个书架（均含子文件夹），
 * 用 JNI parseBook 读取元数据后入库。每个书架独立扫描、独立去重。
 */
class BookRepository(private val context: Context) {
    private val db = AppDatabase.get(context)
    private val bookDao = db.bookDao()

    val books: Flow<List<BookEntity>> = bookDao.allBooks()

    /** 全部阅读进度（书架卡片显示百分比用）。 */
    val progress: Flow<List<ProgressEntity>> = db.progressDao().all()

    /** 扫描 books1/ 与 books2/，增量入库新书、移除各书架中已不存在的书。 */
    suspend fun scanBooks(): ScanResult = withContext(Dispatchers.IO) {
        val root = context.getExternalFilesDir(null)
            ?: return@withContext ScanResult(0, 0, 0)
        migrateLegacyBooks(root)

        var added = 0
        var removed = 0
        var total = 0
        for (shelf in SHELVES) {
            val dir = File(root, shelf)
            if (!dir.exists()) dir.mkdirs()
            val files = dir.walkTopDown()
                .filter { it.isFile && isBookFile(it) }
                .toList()
            total += files.size

            val existing = bookDao.allBooksOnceInShelf(shelf).associateBy { it.relativePath }

            for (file in files) {
                val rel = relativePath(dir, file)
                if (existing.containsKey(rel)) continue
                val meta = parseMeta(file.absolutePath, file.nameWithoutExtension)
                bookDao.insert(
                    BookEntity(
                        title = meta.title,
                        author = meta.author,
                        relativePath = rel,
                        shelf = shelf,
                    )
                )
                added++
            }

            val currentPaths = files.map { relativePath(dir, it) }.toSet()
            for (old in existing.values) {
                if (old.relativePath !in currentPaths) {
                    bookDao.delete(old)
                    removed++
                }
            }
        }
        ScanResult(added, removed, total)
    }

    /**
     * 从系统文件选择器导入文件：txt/epub → books1，ttf/otf/ttc → books1/fonts。
     * 只读 content:// URI，不申请任何存储权限；同名自动改名递增保存，非白名单扩展名拒绝。
     */
    suspend fun importUris(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        val root = context.getExternalFilesDir(null)
            ?: return@withContext ImportResult(failed = uris.size)
        val booksDir = File(root, SHELF_BOOKS1).apply { mkdirs() }
        val fontsDir = File(root, FontRepository.FONT_DIR).apply { mkdirs() }
        var imported = 0
        var renamed = 0
        var rejected = 0
        var failed = 0
        for (uri in uris) {
            val rawName = displayName(uri)?.trim()?.replace(Regex("[\\/:*?\"<>|]"), "_")
            if (rawName.isNullOrBlank() || !rawName.contains('.')) {
                rejected++
                continue
            }
            val ext = rawName.substringAfterLast('.').lowercase(Locale.ROOT)
            val dir = when (ext) {
                "txt", "epub" -> booksDir
                "ttf", "otf", "ttc" -> fontsDir
                else -> {
                    rejected++
                    continue
                }
            }
            val dst = uniqueDestination(dir, rawName)
            if (dst.name != rawName) renamed++
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw java.io.IOException("openInputStream returned null")
                input.use { inp ->
                    dst.outputStream().use { out -> inp.copyTo(out, 64 * 1024) }
                }
                imported++
            } catch (e: Exception) {
                Log.w(TAG, "importUris failed: $rawName", e)
                dst.delete()
                failed++
            }
        }
        ImportResult(imported, renamed, rejected, failed)
    }

    private fun displayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) return cursor.getString(idx)
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun uniqueDestination(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base($i)$ext")
            i++
        }
        return candidate
    }

    data class ImportResult(
        val imported: Int = 0,
        val renamed: Int = 0,
        val rejected: Int = 0,
        val failed: Int = 0,
    )

    /**
     * 一次性迁移：章节解析修复后，第一章会重新出现在索引 0，旧进度的 chapterIndex 整体偏移。
     * charOffset 是全书绝对码点偏移，不受章节切分影响，用它重新映射到新章节索引。
     */
    suspend fun migrateProgressChapters() = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("reader_settings", Context.MODE_PRIVATE)
        val key = "chapter_index_migration_done"
        if (prefs.getBoolean(key, false)) return@withContext
        try {
            val progressDao = db.progressDao()
            for (p in progressDao.allOnce()) {
                val book = bookDao.byId(p.bookId) ?: continue
                val offsets = chapterOffsets(absolutePath(book))
                if (offsets.isEmpty()) continue
                val newIndex = chapterIndexFor(offsets, p.charOffset)
                if (newIndex != p.chapterIndex) {
                    progressDao.save(p.copy(chapterIndex = newIndex))
                }
            }
            // 只在全部成功后写入标记，失败则下次启动重试。
            prefs.edit().putBoolean(key, true).apply()
        } catch (e: Exception) {
            Log.e(TAG, "migrateProgressChapters failed", e)
        }
    }

    private fun chapterOffsets(path: String): List<Long> {
        val json = JSONObject(ReaderCore.nativeParseBook(path))
        if (json.has("error")) return emptyList()
        val arr = json.optJSONArray("chapters") ?: return emptyList()
        val list = mutableListOf<Long>()
        for (i in 0 until arr.length()) {
            list.add(arr.getJSONObject(i).optLong("charOffset"))
        }
        return list
    }

    private fun chapterIndexFor(offsets: List<Long>, charOffset: Long): Int {
        var idx = 0
        for (i in offsets.indices) {
            if (offsets[i] <= charOffset) idx = i
        }
        return idx
    }

    /** 把旧版 books/ 下的书（不含字体）迁移到 books1/，保留相对路径；字体由 FontRepository 迁到 books1/fonts。 */
    private fun migrateLegacyBooks(root: File) {
        val legacy = File(root, LEGACY_BOOKS)
        if (!legacy.exists()) return
        val target = File(root, SHELF_BOOKS1)
        val files = legacy.walkTopDown().filter { it.isFile && isBookFile(it) }.toList()
        for (file in files) {
            val rel = file.relativeTo(legacy).path
            val dst = File(target, rel)
            if (dst.exists()) {
                file.delete()
                continue
            }
            dst.parentFile?.mkdirs()
            val moved = try {
                file.renameTo(dst)
            } catch (e: Exception) {
                false
            }
            if (!moved) {
                try {
                    file.copyTo(dst, overwrite = false)
                    file.delete()
                } catch (e: Exception) {
                    Log.e(TAG, "migrateLegacyBooks: failed ${file.absolutePath}", e)
                }
            }
        }
    }

    private fun isBookFile(file: File): Boolean =
        file.extension.equals("txt", true) || file.extension.equals("epub", true)

    private fun relativePath(dir: File, file: File): String =
        file.relativeTo(dir).path.replace(File.separatorChar, '/')

    private data class Meta(val title: String, val author: String)

    companion object {
        const val SHELF_BOOKS1 = "books1"
        const val SHELF_BOOKS2 = "books2"
        const val LEGACY_BOOKS = "books"
        val SHELVES = listOf(SHELF_BOOKS1, SHELF_BOOKS2)
        private const val TAG = "ReaderScan"
    }

    private fun parseMeta(path: String, fallbackTitle: String): Meta = try {
        val raw = ReaderCore.nativeParseMeta(path)
        val json = JSONObject(raw ?: "{}")
        if (json.has("error")) {
            Meta(fallbackTitle, "未知")
        } else {
            Meta(
                title = json.optString("title").ifBlank { fallbackTitle },
                author = json.optString("author").ifBlank { "未知" },
            )
        }
    } catch (e: Exception) {
        Meta(fallbackTitle, "未知")
    }

    /** 某本书的绝对路径（按所属书架解析）。 */
    fun absolutePath(book: BookEntity): String =
        File(File(context.getExternalFilesDir(null), book.shelf), book.relativePath).absolutePath

    /** 书架根目录绝对路径。 */
    fun shelfDir(shelf: String): File = File(context.getExternalFilesDir(null), shelf)

    /** 重命名：同时修改源 txt/epub 文件名与数据库 title + relativePath。返回是否成功。 */
    suspend fun rename(book: BookEntity, newTitle: String): Boolean = withContext(Dispatchers.IO) {
        val title = newTitle.trim()
        if (title.isBlank()) return@withContext false
        val root = context.getExternalFilesDir(null) ?: return@withContext false
        val shelfDir = File(root, book.shelf)
        val src = File(shelfDir, book.relativePath)
        // 去掉文件名非法字符
        val safeTitle = title.replace(Regex("[\\/:*?\"<>|]"), "_")
        val ext = src.extension.let { if (it.isBlank()) "" else ".$it" }
        val parent = src.parentFile
        val dst = if (parent != null) File(parent, "$safeTitle$ext") else File(shelfDir, "$safeTitle$ext")
        if (src.exists() && src.absolutePath != dst.absolutePath) {
            if (dst.exists()) {
                Log.w(TAG, "rename: target exists ${dst.absolutePath}")
                return@withContext false
            }
            if (!src.renameTo(dst)) {
                Log.w(TAG, "rename: failed to rename ${src.absolutePath}")
                return@withContext false
            }
        }
        val newRel = dst.relativeTo(shelfDir).path.replace(File.separatorChar, '/')
        bookDao.renameWithPath(book.id, title, newRel)
        Log.d(TAG, "rename: ${book.title} -> $title, path ${book.relativePath} -> $newRel")
        true
    }
    /** 删除书籍：同时删除源 txt/epub 文件、进度记录与解析缓存。 */
    suspend fun delete(book: BookEntity) = withContext(Dispatchers.IO) {
        val file = File(absolutePath(book))
        if (file.exists() && !file.delete()) {
            Log.w(TAG, "delete: failed to delete file ${file.absolutePath}")
        }
        bookDao.delete(book)
        db.progressDao().deleteForBook(book.id)
        clearParseCache(book.id)
    }

    /** 清理某本书的章节解析缓存（每书独立文件 + SP 小字段），避免反复增删书导致缓存膨胀。 */
    fun clearParseCache(bookId: Long) {
        val prefs = context.getSharedPreferences("book_parse_cache", Context.MODE_PRIVATE)
        prefs.edit()
            .remove("${bookId}_json") // 清理旧版塞在 SP 里的大字段
            .remove("${bookId}_sig")
            .remove("${bookId}_total")
            .apply()
        File(File(context.filesDir, "parse_cache"), "$bookId.json").delete()
    }

    /** 移动到另一书架：同时移动源 txt/epub 文件，并更新数据库 shelf 字段。返回是否成功。 */
    suspend fun move(book: BookEntity, targetShelf: String): Boolean = withContext(Dispatchers.IO) {
        if (book.shelf == targetShelf || targetShelf !in SHELVES) return@withContext false
        val root = context.getExternalFilesDir(null) ?: return@withContext false
        val src = File(absolutePath(book))
        val dstDir = File(root, targetShelf).apply { mkdirs() }
        val dst = File(dstDir, book.relativePath)
        if (src.exists()) {
            dst.parentFile?.mkdirs()
            if (dst.exists() && !dst.delete()) {
                Log.w(TAG, "move: failed to overwrite ${dst.absolutePath}")
                return@withContext false
            }
            val moved = src.renameTo(dst)
            if (!moved) {
                try {
                    src.copyTo(dst, overwrite = true)
                    src.delete()
                } catch (e: Exception) {
                    Log.e(TAG, "move: failed ${src.absolutePath}", e)
                    return@withContext false
                }
            }
        }
        bookDao.setShelf(book.id, targetShelf)
        Log.d(TAG, "move: ${book.title} ${book.shelf} -> $targetShelf")
        true
    }

    suspend fun touch(book: BookEntity) = bookDao.touch(book.id)

    data class ScanResult(val added: Int, val removed: Int, val total: Int)
}
