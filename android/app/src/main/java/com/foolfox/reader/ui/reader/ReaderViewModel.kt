package com.foolfox.reader.ui.reader

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.foolfox.reader.data.AppDatabase
import com.foolfox.reader.data.BookEntity
import com.foolfox.reader.data.ProgressEntity
import com.foolfox.reader.data.FontRepository
import com.foolfox.reader.nativebridge.ReaderCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** 章节信息。 */
data class ChapterInfo(val index: Int, val title: String, val charOffset: Long)

/** 搜索命中项。 */
data class SearchHit(
    val chapterIndex: Int,
    val charOffset: Long,
    val percent: Float,
    val context: String,
    val matchStart: Int,
    val matchLen: Int,
)

/** 流式搜索状态：running 结果逐批追加，可停止；capped 表示达到软上限。 */
data class SearchStatus(
    val running: Boolean = false,
    val scannedPercent: Float = 0f,
    val capped: Boolean = false,
    val hasSearched: Boolean = false,
)

/**
 * 排版参数：字号/行距/边距统一用 sp/dp，交给 Kotlin 排版引擎换算为 px。
 */
data class LayoutParams(
    val fontSize: Float,     // 正文字号 sp
    val lineHeight: Float,   // 每行高度 sp = fontSize * (1 + 行距百分比/100)，仿 Anyview
    val leftMargin: Float,   // 左右边距 dp（等宽）
    val availWidth: Float,   // 正文可用宽度 dp = min(屏宽 - 左右边距, 最大行宽)
    val availHeight: Float,  // 正文可用高度 dp = 屏高 - 上下 padding
    val bold: Boolean = false, // 合成加粗（Paint.isFakeBoldText）
    val extraLeftDp: Float = 0f, // 宽屏正文居中产生的额外左留白 dp
)

class ReaderViewModel(
    private val context: Context,
    private val book: BookEntity,
    initialFontSize: Float = 20f,
    initialLineSpacing: Float = 25f,
    initialMargin: Float = 25f,
    initialFontItem: FontRepository.FontItem = FontRepository.FontItem("系统默认", null),
    initialBold: Boolean = false,
) : ViewModel() {

    private val db = AppDatabase.get(context)
    private val progressDao = db.progressDao()

    private val _chapters = MutableStateFlow<List<ChapterInfo>>(emptyList())
    val chapters: StateFlow<List<ChapterInfo>> = _chapters

    private val _pages = MutableStateFlow<List<RenderedPage>>(emptyList())
    val pages: StateFlow<List<RenderedPage>> = _pages

    private val _chapterIndex = MutableStateFlow(0)
    val chapterIndex: StateFlow<Int> = _chapterIndex

    private val _pageIndex = MutableStateFlow(0)
    val pageIndex: StateFlow<Int> = _pageIndex

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _searchHits = MutableStateFlow<List<SearchHit>>(emptyList())
    val searchHits: StateFlow<List<SearchHit>> = _searchHits

    private val _searchStatus = MutableStateFlow(SearchStatus())
    val searchStatus: StateFlow<SearchStatus> = _searchStatus
    private var searchJob: Job? = null

    private val bookPath = com.foolfox.reader.data.BookRepository(context).absolutePath(book)

    // 屏幕尺寸（dp/px/density），供 Kotlin 排版引擎做 px 换算
    private val metrics = context.resources.displayMetrics
    private val screenWidthDp = metrics.widthPixels / metrics.density
    private val screenHeightDp = metrics.heightPixels / metrics.density
    // Compose 实际内容区高度（dp）。进入阅读页后由 BoxWithConstraints 校正；
    // 菜单/面板是浮层，不参与正文分页，底部只保留信息栏高度。
    private var contentHeightDp: Float = screenHeightDp
    private val readingAvailHeightDp: Float
        get() = (contentHeightDp - TOP_PADDING_DP - BOTTOM_INFO_DP).coerceAtLeast(1f)
    private val fontScale = context.resources.configuration.fontScale

    // 全书总字数（码点），用于计算准确进度百分比
    private var totalChars = 1L

    // 章节 LRU 缓存（当前章 ±2，上限 5 章）：只缓存原文与码点数组，避免翻章/预览反复读 JNI。
    // 访问顺序 LRU 在 IO/Default 线程读写，trimMemory 可能从主线程触发，统一加锁保护。
    private data class CachedChapter(val cps: IntArray, val charOffset: Long)
    private val lruLock = Any()
    private val chapterLru = object : LinkedHashMap<Int, CachedChapter>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, CachedChapter>?): Boolean = size > 5
    }

    private fun lruGet(index: Int): CachedChapter? = synchronized(lruLock) { chapterLru[index] }
    private fun lruPut(index: Int, chapter: CachedChapter) = synchronized(lruLock) { chapterLru[index] = chapter }
    private fun lruContains(index: Int): Boolean = synchronized(lruLock) { chapterLru.containsKey(index) }

    // 单一章节加载任务：切章/跳转/搜索跳转时取消旧任务，防止旧章后完成覆盖新章。
    private var chapterLoadJob: kotlinx.coroutines.Job? = null
    private fun launchChapterLoad(block: suspend () -> Unit) {
        chapterLoadJob?.cancel()
        chapterLoadJob = viewModelScope.launch { block() }
    }

    // 解析结果缓存：每书独立 JSON 文件 + SP 小字段（签名/总字数），避免整本 XML 反复重写。
    private data class ParseCache(val signature: String, val chaptersJson: String, val totalChars: Long)
    private val parseCachePrefs = context.getSharedPreferences("book_parse_cache", Context.MODE_PRIVATE)
    private val parseCacheFile = File(File(context.filesDir, "parse_cache"), "${book.id}.json")

    // 进度写入节流：距上次写入 <60 秒跳过，退出/切后台/翻章强制写
    private var lastProgressSaveAt = 0L
    private var pendingProgress: ProgressEntity? = null

    // 当前字体项，用进入阅读页时持久化的设置初始化，避免首次进入重复重排
    private var currentFontItem = initialFontItem

    /** 宽屏限宽并居中：返回 (正文可用宽 dp, 额外左留白 dp)；普通手机未超上限时偏移为 0。 */
    private fun contentWidthAndOffset(marginDp: Float): Pair<Float, Float> {
        val rawAvail = (screenWidthDp - marginDp * 2f).coerceAtLeast(1f)
        val avail = minOf(rawAvail, MAX_CONTENT_WIDTH_DP)
        return avail to (rawAvail - avail) / 2f
    }

    /** 正文绘制时的额外左留白 dp，供阅读页与设置面板预览保持一致。 */
    val contentLeftOffsetDp: Float get() = layoutParams.extraLeftDp

    // 当前排版参数（单位 sp/dp），由持久化设置初始化
    private val initialContent = contentWidthAndOffset(initialMargin)
    private var layoutParams = LayoutParams(
        fontSize = initialFontSize,
        lineHeight = Typesetter.lineHeightSp(initialFontSize, initialLineSpacing),
        leftMargin = initialMargin,
        availWidth = initialContent.first,
        availHeight = readingAvailHeightDp,
        bold = initialBold,
        extraLeftDp = initialContent.second,
    )

    /** 用当前页起始偏移重新排版，尽量保持阅读位置；已有缓存时直接复用，不重复读 JNI。 */
    private fun relayoutCurrent() {
        // 启动期 loadBook 尚未就绪，此时触发 loadChapter 会因章节列表为空而误报错误
        if (_chapters.value.isEmpty()) return
        val offset = _pages.value.getOrNull(_pageIndex.value)?.startCharOffset ?: 0L
        launchChapterLoad {
            val idx = _chapterIndex.value
            val chapter = lruGet(idx)
            if (chapter != null) {
                applyTypeset(idx, chapter, offset)
            } else {
                loadChapter(idx, offset)
            }
        }
    }

    /**
     * UI 字号/边距/行距/字体变化后调用，重新按当前章当前页排版。
     * fontItem 传入当前字体；force = true 用于参数没变但字体字面变了的情况。
     */
    fun updateLayout(
        fontSizeSp: Float,
        lineSpacingExtraSp: Float,
        leftMarginDp: Float,
        fontItem: FontRepository.FontItem = currentFontItem,
        force: Boolean = false,
        bold: Boolean? = null,
    ) {
        val effectiveBold = bold ?: layoutParams.bold
        val (availWidth, extraLeft) = contentWidthAndOffset(leftMarginDp)
        val lp = LayoutParams(
            fontSize = fontSizeSp,
            lineHeight = Typesetter.lineHeightSp(fontSizeSp, lineSpacingExtraSp),
            leftMargin = leftMarginDp,
            availWidth = availWidth,
            availHeight = readingAvailHeightDp,
            bold = effectiveBold,
            extraLeftDp = extraLeft,
        )
        val fontChanged = fontItem.displayName != currentFontItem.displayName
        val boldChanged = effectiveBold != layoutParams.bold
        if (lp == layoutParams && !force && !fontChanged && !boldChanged) return
        layoutParams = lp
        currentFontItem = fontItem
        relayoutCurrent()
    }

    /**
     * 由 Compose 实际内容区高度校正分页高度。菜单/面板是浮层，不占用正文高度；
     * 只有顶部 40dp 与底部信息栏约 24dp 属于正文区外的固定间距。
     */
    fun setContentHeight(dp: Float) {
        val newAvail = (dp - TOP_PADDING_DP - BOTTOM_INFO_DP).coerceAtLeast(1f)
        if (kotlin.math.abs(newAvail - layoutParams.availHeight) < 0.5f) return
        contentHeightDp = dp
        layoutParams = layoutParams.copy(availHeight = newAvail)
        // relayoutCurrent 内含启动期空章节保护，由 loadBook 完成后按最终高度排版
        relayoutCurrent()
    }

    /** 用给定参数重排缓存的当前章，排到覆盖 anchor 的那一页即停（同步供面板拖动预览）。 */
    fun previewLayout(
        fontSizeSp: Float,
        lineSpacingExtraSp: Float,
        leftMarginDp: Float,
        fontItem: FontRepository.FontItem,
        anchor: Long,
        bold: Boolean = false,
    ): List<RenderedPage> {
        val cached = lruGet(_chapterIndex.value) ?: return emptyList()
        return doTypeset(
            cps = cached.cps,
            baseOffset = cached.charOffset,
            fontSizeSp = fontSizeSp,
            lineSpacingExtraSp = lineSpacingExtraSp,
            leftMarginDp = leftMarginDp,
            fontItem = fontItem,
            availHeightDp = readingAvailHeightDp,
            stopAfterOffset = anchor,
            bold = bold,
        )
    }

    /** 排版核心：把章节码点数组用 Kotlin 引擎排成页列表。 */
    private fun doTypeset(
        cps: IntArray,
        baseOffset: Long,
        fontSizeSp: Float,
        lineSpacingExtraSp: Float,
        leftMarginDp: Float,
        fontItem: FontRepository.FontItem,
        availHeightDp: Float,
        stopAfterOffset: Long? = null,
        bold: Boolean = false,
    ): List<RenderedPage> {
        if (cps.isEmpty()) return emptyList()
        val cfg = TypesetConfig(
            fontSizeSp = fontSizeSp,
            lineHeightSp = Typesetter.lineHeightSp(fontSizeSp, lineSpacingExtraSp),
            contentWidthPx = minOf(screenWidthDp - leftMarginDp * 2f, MAX_CONTENT_WIDTH_DP) * metrics.density,
            contentHeightPx = availHeightDp * metrics.density,
            typeface = FontRepository.resolveTypeface(fontItem),
            density = metrics.density,
            fontScale = fontScale,
            bold = bold,
            titleScale = Typesetter.TITLE_SCALE,
        )
        // TXT：只有目录中的真章首偏移才顶格；降级为空章标题的行按普通正文缩进 2 字。
        // EPUB 保留原有按文本长相顶格的规则。
        val titleOffsets = if (bookPath.endsWith(".epub", ignoreCase = true)) null
        else cachedTitleOffsets()
        return Typesetter.paginate(cps, baseOffset, cfg, stopAfterOffset, titleOffsets)
    }

    // 章节列表引用不变时复用真章首偏移集合，避免每次排版/滑块预览重建 HashSet
    private var titleOffsetsSource: List<ChapterInfo>? = null
    private var titleOffsetsCache: Set<Long> = emptySet()
    private fun cachedTitleOffsets(): Set<Long> {
        val chapters = _chapters.value
        if (titleOffsetsSource !== chapters) {
            titleOffsetsCache = chapters.asSequence().map { it.charOffset }.toSet()
            titleOffsetsSource = chapters
        }
        return titleOffsetsCache
    }

    init {
        ReaderCacheManager.register(this)
        viewModelScope.launch {
            loadBook()
        }
    }

    /**
     * 内存回收：只清掉「非当前章」的 LRU 条目，保留当前章正文与整章排版页。
     * 当前章若被清掉，当前页将无内容可绘制；清掉的其他章下次翻到时重新读 JNI 即可。
     */
    fun trimMemory() {
        val keep = _chapterIndex.value
        synchronized(lruLock) {
            val it = chapterLru.keys.iterator()
            while (it.hasNext()) {
                if (it.next() != keep) it.remove()
            }
        }
        // 同时释放 C++ 层解析器缓存与相邻章预排页，避免低内存时双份全书 UTF-32 常驻
        clearAdjacentCache()
        ReaderCore.nativeReleaseCache()
    }

    /** 文件签名：规则版本 + 大小 + 修改时间，规则变化时升版本使旧解析缓存自动失效。 */
    private fun fileSignature(): String {
        val f = java.io.File(bookPath)
        if (!f.exists()) return "missing"
        // TXT 升 v3：空标题降级取代旧 <100 码点目录去重，触发旧目录缓存重解析；
        // EPUB 同为 v3（真标题与封面页重解析）。
        val prefix = "v3"
        return "$prefix:${f.length()}:${f.lastModified()}"
    }

    @Throws(Exception::class)
    private fun chaptersFromJson(json: String): List<ChapterInfo> {
        val arr = JSONObject(json).optJSONArray("chapters") ?: return emptyList()
        val list = mutableListOf<ChapterInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(ChapterInfo(o.getInt("index"), o.getString("title"), o.optLong("charOffset")))
        }
        return list
    }

    /** 一次性迁移：EPUB v2→v3 跳过封面页后，旧进度的章节索引整体减 1，落在新章开头。 */
    private suspend fun migrateEpubCoverProgressIfNeeded(savedSig: String?, list: List<ChapterInfo>) {
        if (!bookPath.endsWith(".epub", ignoreCase = true)) return
        if (savedSig != null && savedSig.startsWith("v3")) return
        val key = "epub_cover_v3_migrated_${book.id}"
        if (parseCachePrefs.getBoolean(key, false)) return
        val old = progressDao.forBook(book.id)
        if (old != null) {
            val newIndex = (old.chapterIndex - 1).coerceIn(0, (list.size - 1).coerceAtLeast(0))
            val newOffset = list.getOrNull(newIndex)?.charOffset ?: 0L
            val newPercent = newOffset.toFloat() / totalChars.coerceAtLeast(1) * 100f
            progressDao.save(old.copy(chapterIndex = newIndex, charOffset = newOffset, percent = newPercent))
        }
        parseCachePrefs.edit().putBoolean(key, true).apply()
    }

    private suspend fun loadBook() = withContext(Dispatchers.IO) {
        try {
            val sig = fileSignature()
            val cacheKey = book.id.toString()
            val savedSig = parseCachePrefs.getString("${cacheKey}_sig", null)
            // 兼容迁移旧版塞在 SP 里的整本 JSON：优先读每书独立文件，旧字段读到后迁出并清理
            val cached: ParseCache? = if (savedSig == sig && parseCacheFile.exists()) {
                try {
                    ParseCache(savedSig, parseCacheFile.readText(), parseCachePrefs.getLong("${cacheKey}_total", 0L))
                } catch (e: Exception) {
                    null
                }
            } else {
                val legacy = parseCachePrefs.getString("${cacheKey}_json", null)
                if (legacy != null && savedSig == sig) {
                    ParseCache(savedSig, legacy, parseCachePrefs.getLong("${cacheKey}_total", 0L))
                } else null
            }

            val list: List<ChapterInfo>
            if (cached != null) {
                // 命中缓存：直接从 JSON 还原章节列表，跳过 nativeParseBook
                list = chaptersFromJson(cached.chaptersJson)
                totalChars = cached.totalChars.coerceAtLeast(1)
            } else {
                val raw = ReaderCore.nativeParseBook(bookPath)
                val json = JSONObject(raw)
                if (json.has("error")) {
                    _error.value = json.getString("error")
                    return@withContext
                }
                list = chaptersFromJson(raw)
                // 与 C++ 搜索百分比同口径的码点总数，免额外读取末章正文
                totalChars = json.optLong("totalChars", 1L).coerceAtLeast(1)
                // 写入每书独立缓存文件 + SP 小字段，并清理旧版大字段
                try {
                    parseCacheFile.parentFile?.mkdirs()
                    parseCacheFile.writeText(raw)
                    parseCachePrefs.edit()
                        .remove("${cacheKey}_json")
                        .putString("${cacheKey}_sig", sig)
                        .putLong("${cacheKey}_total", totalChars)
                        .apply()
                } catch (e: Exception) {
                    // 缓存写入失败不影响阅读
                }
            }
            _chapters.value = list

            // 老 EPUB 解析缓存（v2）升级到 v3 时，目录跳过了封面页，进度索引需一次性前移
            if (cached == null) {
                migrateEpubCoverProgressIfNeeded(savedSig, list)
            }

            // 恢复上次进度：按绝对 charOffset 兜底重定位章节，防止章节规则变化后索引错位
            val saved = progressDao.forBook(book.id)
            val targetChapter = if (saved != null && saved.charOffset > 0) {
                var idx = 0
                for (i in list.indices) {
                    if (list[i].charOffset <= saved.charOffset) idx = i
                }
                idx
            } else {
                saved?.chapterIndex?.coerceIn(0, (list.size - 1).coerceAtLeast(0)) ?: 0
            }
            // 章节规则变化导致索引错位时即时按 charOffset 校正落盘，取代启动时全库迁移
            if (saved != null && saved.chapterIndex != targetChapter) {
                progressDao.save(saved.copy(chapterIndex = targetChapter))
            }
            _chapterIndex.value = targetChapter
            loadChapter(targetChapter, saved?.charOffset ?: 0L)
        } catch (e: Exception) {
            _error.value = e.message ?: "解析失败"
        }
    }

    /** 从 LRU 缓存或 JNI 直传码点读取某章正文。调用方需处于 Dispatchers.IO。 */
    private fun readChapter(index: Int): CachedChapter? {
        lruGet(index)?.let { return it }
        val chapters = _chapters.value
        if (index !in chapters.indices) return null
        // 中间章正文长度 = 下一章起始偏移 - 本章起始偏移，预分配精确容量，一次调用完成。
        val hint = if (index + 1 < chapters.size) {
            (chapters[index + 1].charOffset - chapters[index].charOffset)
                .toInt().coerceIn(1, 8_000_000)
        } else 65536
        var buf = IntArray(hint)
        var n = ReaderCore.nativeChapterCodePoints(bookPath, index, buf)
        if (n < -1) {
            // 缓冲区不足：-n 为实际码点数
            buf = IntArray(-n)
            n = ReaderCore.nativeChapterCodePoints(bookPath, index, buf)
        }
        if (n < 0 || n > buf.size) return null
        val cps = if (n == buf.size) buf else buf.copyOf(n)
        val chapter = CachedChapter(cps, chapters[index].charOffset)
        lruPut(index, chapter)
        return chapter
    }

    /** 加载某章并排版。savedOffset 用于定位续读页；相邻章预热统一由 applyTypeset 的 preloadAdjacent 负责。 */
    suspend fun loadChapter(index: Int, savedOffset: Long = 0L) = withContext(Dispatchers.IO) {
        try {
            ensureActive()
            val chapter = readChapter(index)
            ensureActive()
            if (chapter == null) {
                _error.value = "章节读取失败"
                return@withContext
            }
            applyTypeset(index, chapter, savedOffset)
        } catch (e: CancellationException) {
            throw e // 切章取消旧任务，不能当作错误提示
        } catch (e: Exception) {
            _error.value = e.message ?: "排版失败"
        }
    }

    /** 用给定章节缓存与当前排版参数生成页列表并定位阅读位置。 */
    private suspend fun applyTypeset(
        index: Int,
        chapter: CachedChapter,
        savedOffset: Long,
    ) = withContext(Dispatchers.Default) {
        val lp = layoutParams
        val rendered = doTypeset(
            cps = chapter.cps,
            baseOffset = chapter.charOffset,
            fontSizeSp = lp.fontSize,
            lineSpacingExtraSp = (lp.lineHeight / lp.fontSize - 1f) * 100f,
            leftMarginDp = lp.leftMargin,
            fontItem = currentFontItem,
            availHeightDp = lp.availHeight,
            bold = lp.bold,
        )
        _pages.value = rendered
        _error.value = null // 正文已成功排好，清掉启动期或切章过程中残留的错误提示
        _chapterIndex.value = index

        // 定位到 savedOffset 所在页
        var target = 0
        if (savedOffset > 0) {
            for (i in rendered.indices) {
                if (rendered[i].startCharOffset <= savedOffset) target = i
            }
        }
        _pageIndex.value = target.coerceIn(0, (rendered.size - 1).coerceAtLeast(0))
        saveProgress()
        preloadAdjacent(index)
    }

    fun nextPage() {
        val p = _pageIndex.value
        if (p < _pages.value.size - 1) {
            _pageIndex.value = p + 1
            saveProgress(markRead = true)
        } else {
            val c = _chapterIndex.value
            if (c < _chapters.value.size - 1) {
                flushProgress(markRead = true) // 切章前把上一章进度与已读时间一并落盘
                launchChapterLoad { loadChapter(c + 1) }
            }
        }
    }

    fun prevPage() {
        val p = _pageIndex.value
        if (p > 0) {
            _pageIndex.value = p - 1
            saveProgress(markRead = true)
        } else {
            val c = _chapterIndex.value
            if (c > 0) {
                flushProgress(markRead = true) // 切章前把上一章进度与已读时间一并落盘
                launchChapterLoad { loadChapter(c - 1, Long.MAX_VALUE) }
            }
        }
    }

    fun jumpToChapter(index: Int) {
        if (index in _chapters.value.indices) {
            flushProgress(markRead = true) // 跳转前落盘并计入已读
            launchChapterLoad { loadChapter(index) }
        }
    }

    /**
     * 跨章翻页动画的目标页预取：只读相邻章正文并排版，暂存结果而不立即切换当前显示状态。
     * 返回目标页供 ReaderScreen 的两页 graphicsLayer 平移承载；动画结束后调用 [commitTurnTarget] 一次性提交。
     */
    suspend fun prepareTurnTarget(dir: Int): RenderedPage? = withContext(Dispatchers.Default) {
        // 预排缓存命中时零等待（点击与拖动共用同一路径）
        resolveAdjacentTurn(dir)?.let { return@withContext it }
        val fromChapter = _chapterIndex.value
        val fromPage = _pageIndex.value
        val pages = _pages.value
        val atEdge = if (dir > 0) fromPage == pages.lastIndex else fromPage == 0
        val targetChapter = fromChapter + dir
        if (!atEdge || targetChapter !in _chapters.value.indices) {
            return@withContext null
        }
        val chapter = withContext(Dispatchers.IO) { readChapter(targetChapter) } ?: return@withContext null
        // 读章挂起期间阅读位置可能已变化（如连点触发后台切章），过期预取直接丢弃
        if (_chapterIndex.value != fromChapter || _pageIndex.value != fromPage) return@withContext null
        val lp = layoutParams
        // 跨章一次排完整章：避免「只有首页」的残缺页列表引发后续翻页误判跨章，
        // 也避免提交后再后台补排与用户翻页争 CPU 导致卡顿/丢动画（跳转预览仍按需提前终止）。
        val rendered = doTypeset(
            cps = chapter.cps,
            baseOffset = chapter.charOffset,
            fontSizeSp = lp.fontSize,
            lineSpacingExtraSp = (lp.lineHeight / lp.fontSize - 1f) * 100f,
            leftMarginDp = lp.leftMargin,
            fontItem = currentFontItem,
            availHeightDp = lp.availHeight,
            bold = lp.bold,
        )
        if (rendered.isEmpty()) return@withContext null
        val sig = currentTypesetSignature()
        synchronized(adjacentLock) {
            if (adjacentSignature == sig) adjacentPages[targetChapter] = rendered
        }
        if (_chapterIndex.value != fromChapter || _pageIndex.value != fromPage) return@withContext null
        val targetPageIndex = if (dir > 0) 0 else rendered.lastIndex
        pendingTurnTarget = PendingTurn(
            fromChapter = fromChapter,
            fromPage = fromPage,
            dir = dir,
            chapterIndex = targetChapter,
            pages = rendered,
            pageIndex = targetPageIndex,
        )
        rendered[targetPageIndex]
    }

    /** 跨章预取结果与当前阅读位置是否仍匹配。 */
    fun isPendingTurnValid(dir: Int): Boolean {
        val p = pendingTurnTarget ?: return false
        return p.dir == dir && p.fromChapter == _chapterIndex.value && p.fromPage == _pageIndex.value
    }

    /** 取消尚未提交的跨章预取结果（预取/动画被用户打断时清理，避免污染后续翻页）。 */
    fun cancelPendingTurn() {
        pendingTurnTarget = null
    }

    /** 提交跨章预取结果；若期间阅读位置已变化则返回 false，由调用方走常规切页。 */
    fun commitTurnTarget(dir: Int): Boolean {
        val pending = pendingTurnTarget ?: return false
        pendingTurnTarget = null
        if (pending.dir != dir ||
            pending.fromChapter != _chapterIndex.value ||
            pending.fromPage != _pageIndex.value
        ) {
            return false
        }
        return commitTurnPages(pending.chapterIndex, pending.pageIndex, pending.pages)
    }

    /** 跨章翻页原子提交：点击与拖动共用，提交后滚动预排新当前章的前后相邻章。 */
    private fun commitTurnPages(chapterIndex: Int, pageIndex: Int, pages: List<RenderedPage>): Boolean {
        chapterLoadJob?.cancel()
        flushProgress()
        _pages.value = pages
        _chapterIndex.value = chapterIndex
        _pageIndex.value = pageIndex
        saveProgress(markRead = true)
        preloadAdjacent(chapterIndex)
        return true
    }

    private data class PendingTurn(
        val fromChapter: Int,
        val fromPage: Int,
        val dir: Int,
        val chapterIndex: Int,
        val pages: List<RenderedPage>,
        val pageIndex: Int,
    )
    private var pendingTurnTarget: PendingTurn? = null

    // —— 相邻章预排版缓存：让跨章点击/拖动与章内翻页零等待同构 ——
    private data class TypesetSignature(
        val fontSize: Float,
        val lineHeight: Float,
        val leftMargin: Float,
        val availHeight: Float,
        val bold: Boolean,
        val fontName: String,
        val screenWidth: Float,
        val density: Float,
        val fontScale: Float,
    )

    private val adjacentLock = Any()
    private val adjacentPages = object : LinkedHashMap<Int, List<RenderedPage>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<RenderedPage>>?): Boolean = size > 3
    }
    private val adjacentInFlight = HashSet<Int>()
    private val adjacentJobs = HashSet<Job>()
    private var adjacentSignature: TypesetSignature? = null

    private fun currentTypesetSignature(): TypesetSignature = TypesetSignature(
        fontSize = layoutParams.fontSize,
        lineHeight = layoutParams.lineHeight,
        leftMargin = layoutParams.leftMargin,
        availHeight = layoutParams.availHeight,
        bold = layoutParams.bold,
        fontName = currentFontItem.displayName,
        screenWidth = screenWidthDp,
        density = metrics.density,
        fontScale = fontScale,
    )

    /** 返回 true 表示签名未变、缓存可复用；参数变化时取消旧预排、清空缓存并返回 false。 */
    private fun checkAdjacentSignature(sig: TypesetSignature): Boolean {
        if (adjacentSignature == sig) return true
        adjacentSignature = sig
        adjacentJobs.forEach { it.cancel() }
        adjacentJobs.clear()
        adjacentPages.clear()
        adjacentInFlight.clear()
        return false
    }

    /** 当前章排版完成后，后台预排前后相邻章完整页列表；排版参数变化时自动失效。 */
    private fun preloadAdjacent(center: Int) {
        val sig = currentTypesetSignature()
        for (idx in listOf(center - 1, center + 1)) {
            if (idx !in _chapters.value.indices) continue
            val started = synchronized(adjacentLock) {
                checkAdjacentSignature(sig)
                if (adjacentPages.containsKey(idx) || !adjacentInFlight.add(idx)) {
                    false
                } else {
                    viewModelScope.launch(Dispatchers.Default) {
                        try {
                            val chapter = withContext(Dispatchers.IO) { readChapter(idx) } ?: return@launch
                            if (currentTypesetSignature() != sig) return@launch
                            val rendered = doTypeset(
                                cps = chapter.cps,
                                baseOffset = chapter.charOffset,
                                fontSizeSp = sig.fontSize,
                                lineSpacingExtraSp = (sig.lineHeight / sig.fontSize - 1f) * 100f,
                                leftMarginDp = sig.leftMargin,
                                fontItem = currentFontItem,
                                availHeightDp = sig.availHeight,
                                bold = sig.bold,
                            )
                            if (rendered.isNotEmpty()) {
                                synchronized(adjacentLock) {
                                    if (adjacentSignature == sig) adjacentPages[idx] = rendered
                                }
                            }
                        } finally {
                            synchronized(adjacentLock) {
                                // 仅当任务未被取消/换签名接管时清理，避免误删新预排的 inFlight 标记
                                if (adjacentJobs.remove(coroutineContext[Job])) adjacentInFlight.remove(idx)
                            }
                        }
                    }.also { adjacentJobs.add(it) }
                    true
                }
            }
            if (!started) continue
        }
    }

    /** 切后台取消尚未完成的相邻章预排，避免后台无谓 CPU/耗电；回前台由 rebuildAdjacentIfNeeded 补排。 */
    fun cancelAdjacentPreload() {
        val jobs = synchronized(adjacentLock) {
            adjacentJobs.toList().also {
                adjacentJobs.clear()
                adjacentInFlight.clear()
            }
        }
        jobs.forEach { it.cancel() }
    }

    /** 回前台时若相邻章预排缓存已被低内存回收清空，重建当前章前后相邻章的预排页。 */
    fun rebuildAdjacentIfNeeded() {
        val center = _chapterIndex.value
        if (center !in _chapters.value.indices) return
        val sig = currentTypesetSignature()
        val missing = synchronized(adjacentLock) {
            checkAdjacentSignature(sig)
            listOf(center - 1, center + 1).any {
                it in _chapters.value.indices && !adjacentPages.containsKey(it)
            }
        }
        if (missing) preloadAdjacent(center)
    }

    /** 同步尝试从相邻章预排缓存取跨章目标页，并锁定为待提交目标（供零等待点击/拖动）。 */
    fun resolveAdjacentTurn(dir: Int): RenderedPage? {
        val fromChapter = _chapterIndex.value
        val targetChapter = fromChapter + dir
        val sig = currentTypesetSignature()
        val rendered = synchronized(adjacentLock) {
            if (checkAdjacentSignature(sig)) adjacentPages[targetChapter] else null
        } ?: return null
        val targetPageIndex = if (dir > 0) 0 else rendered.lastIndex
        pendingTurnTarget = PendingTurn(
            fromChapter = fromChapter,
            fromPage = _pageIndex.value,
            dir = dir,
            chapterIndex = targetChapter,
            pages = rendered,
            pageIndex = targetPageIndex,
        )
        return rendered[targetPageIndex]
    }

    /** 清空相邻章预排缓存（切书、低内存或 ViewModel 销毁时调用）。 */
    fun clearAdjacentCache() {
        val jobs = synchronized(adjacentLock) {
            adjacentPages.clear()
            adjacentInFlight.clear()
            adjacentSignature = null
            adjacentJobs.toList().also { adjacentJobs.clear() }
        }
        jobs.forEach { it.cancel() }
    }

    /**
     * 跳转面板预览：用指定章节正文和当前排版参数（字号/行距/边距/字体）排出首页，
     * 与正文同一套自绘引擎，字体/两端对齐完全一致。松手后才调用一次。
     */
    suspend fun previewChapterPage(index: Int): RenderedPage? {
        if (index !in _chapters.value.indices) return null
        val cps = withContext(Dispatchers.IO) {
            try {
                readChapter(index)?.cps
            } catch (e: Exception) {
                null
            }
        } ?: return null
        val baseOffset = _chapters.value[index].charOffset
        val lp = layoutParams
        return withContext(Dispatchers.Default) {
            doTypeset(
                cps = cps,
                baseOffset = baseOffset,
                fontSizeSp = lp.fontSize,
                lineSpacingExtraSp = (lp.lineHeight / lp.fontSize - 1f) * 100f,
                leftMarginDp = lp.leftMargin,
                fontItem = currentFontItem,
                availHeightDp = lp.availHeight,
                stopAfterOffset = 0L, // 预览只需首页，排完第一页即停
                bold = lp.bold,
            ).firstOrNull()
        }
    }

    /** 全书阅读进度：按当前页末字偏移计算，末章末页强制 100%；底栏/跳转/书架/落盘共用。 */
    fun currentPercent(): Float {
        val pages = _pages.value
        val page = pages.getOrNull(_pageIndex.value) ?: return 0f
        if (_chapterIndex.value >= _chapters.value.lastIndex && _pageIndex.value >= pages.lastIndex) return 100f
        val absoluteOffset = page.endCharOffset.coerceAtLeast(0)
        return (absoluteOffset.toFloat() / totalChars.toFloat() * 100f).coerceIn(0f, 100f)
    }

    /** 当前章按页数计算的进度百分比（0~100），随翻页变化，无需定时器。 */
    fun currentChapterPercent(): Float {
        val total = _pages.value.size
        if (total <= 0) return 0f
        return ((_pageIndex.value + 1).toFloat() / total.toFloat() * 100f).coerceIn(0f, 100f)
    }

    /** 取消正在进行的流式搜索，保留已收集的结果。 */
    fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        _searchStatus.value = _searchStatus.value.copy(running = false)
    }

    /** 进入搜索面板时清空上次结果，恢复空白新搜索状态。 */
    fun clearSearch() {
        cancelSearch()
        _searchHits.value = emptyList()
        _searchStatus.value = SearchStatus()
    }

    /**
     * 流式全书搜索：后台按批拉取并追加到 searchHits，软上限 2000 条，全书开头起搜。
     * 新搜索、关闭搜索、点击结果跳转或 ViewModel 清除时自动取消旧任务。
     */
    fun search(keyword: String) {
        cancelSearch()
        if (keyword.isBlank()) {
            _searchHits.value = emptyList()
            _searchStatus.value = SearchStatus()
            return
        }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            _searchHits.value = emptyList()
            _searchStatus.value = SearchStatus(running = true, hasSearched = true)
            val collected = mutableListOf<SearchHit>()
            var cursorChapter = 0
            var cursorOffset = 0L
            var scanned = 0f
            try {
                while (isActive) {
                    val raw = ReaderCore.nativeSearchBookPage(
                        bookPath, keyword, cursorChapter, cursorOffset, SEARCH_BATCH_SIZE)
                    val json = JSONObject(raw)
                    if (json.has("error")) {
                        _error.value = json.getString("error")
                        break
                    }
                    val arr = json.optJSONArray("matches")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            collected.add(
                                SearchHit(
                                    chapterIndex = o.getInt("chapterIndex"),
                                    charOffset = o.optLong("charOffset"),
                                    percent = o.optDouble("percent").toFloat(),
                                    context = o.optString("context"),
                                    matchStart = o.optInt("matchStart"),
                                    matchLen = o.optInt("matchLen"),
                                )
                            )
                        }
                    }
                    _searchHits.value = collected.toList()
                    scanned = json.optDouble("scannedPercent", 100.0).toFloat().coerceIn(0f, 100f)
                    val hasMore = json.optBoolean("hasMore", false)
                    val capped = collected.size >= SEARCH_MAX_HITS
                    if (!hasMore || capped) {
                        _searchStatus.value = SearchStatus(
                            running = false,
                            scannedPercent = if (capped) scanned else 100f,
                            capped = capped,
                            hasSearched = true,
                        )
                        break
                    }
                    cursorChapter = json.optInt("nextChapter", 0)
                    cursorOffset = json.optLong("nextCharOffset", 0L)
                    _searchStatus.value = SearchStatus(
                        running = true, scannedPercent = scanned, hasSearched = true)
                    ensureActive()
                }
            } catch (e: CancellationException) {
                _searchStatus.value = _searchStatus.value.copy(running = false)
                throw e
            } catch (e: Exception) {
                _error.value = e.message ?: "搜索失败"
                _searchStatus.value = SearchStatus(hasSearched = true)
            }
        }
    }

    /** 从搜索结果跳转：取消后台搜索、加载对应章节并定位到命中偏移所在页。 */
    fun jumpToHit(hit: SearchHit) {
        cancelSearch()
        flushProgress(markRead = true)
        launchChapterLoad { loadChapter(hit.chapterIndex, hit.charOffset) }
    }

    /**
     * 保存续读进度。markRead=true 同时更新 lastReadAt（算作已读）。
     * 节流：距上次实际写入 <60 秒时只更新待写值，不落盘；退出/切后台/翻章调用 flushProgress 强制写。
     */
    private fun saveProgress(markRead: Boolean = false, force: Boolean = false) {
        val page = _pages.value.getOrNull(_pageIndex.value) ?: return
        val entity = ProgressEntity(
            bookId = book.id,
            chapterIndex = _chapterIndex.value,
            charOffset = page.startCharOffset,
            percent = currentPercent(),
        )
        pendingProgress = entity
        if (markRead) pendingTouch = true
        val now = System.currentTimeMillis()
        if (!force && now - lastProgressSaveAt < PROGRESS_SAVE_INTERVAL_MS) return
        flushProgress()
    }

    /**
     * 把待写进度与已读时间合并强制落盘（退出/切后台/切章/跳转/到达间隔时调用）。
     * markRead=true 让本次写入顺带更新 lastReadAt；写盘串行并按时间戳防旧覆盖新。
     */
    fun flushProgress(markRead: Boolean = false) {
        if (markRead) pendingTouch = true
        val entity = pendingProgress
        val touch = pendingTouch
        if (entity == null && !touch) return
        lastProgressSaveAt = System.currentTimeMillis()
        pendingProgress = null
        pendingTouch = false
        val prev = progressWriteJob
        val job = viewModelScope.launch(progressDispatcher) {
            try {
                prev?.join()
            } catch (_: CancellationException) {
                // 上一次被取消不影响本次写入
            }
            if (!isActive) return@launch
            if (entity != null) {
                val existing = progressDao.forBook(book.id)
                if (existing == null || entity.updatedAt >= existing.updatedAt) {
                    progressDao.save(entity)
                }
            }
            if (touch) db.bookDao().touch(book.id)
        }
        progressWriteJob = job
        ProgressFlushTracker.track(job)
    }

    private var pendingTouch: Boolean = false
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val progressDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var progressWriteJob: Job? = null

    override fun onCleared() {
        clearAdjacentCache()
        ReaderCacheManager.unregister(this)
        chapterLoadJob?.cancel()
        searchJob?.cancel()
        // ViewModel 清除时 viewModelScope 已取消，用 NonCancellable 独立协程保证最后进度落盘。
        val entity = pendingProgress
        val touch = pendingTouch
        pendingProgress = null
        pendingTouch = false
        if (entity != null || touch) {
            val job = CoroutineScope(progressDispatcher + NonCancellable).launch {
                try {
                    if (entity != null) {
                        val existing = progressDao.forBook(book.id)
                        if (existing == null || entity.updatedAt >= existing.updatedAt) {
                            progressDao.save(entity)
                        }
                    }
                    if (touch) db.bookDao().touch(book.id)
                } catch (e: Exception) {
                    // 进程退出时的兜底写盘，失败不影响 UI
                }
            }
            ProgressFlushTracker.track(job)
        }
        super.onCleared()
    }

    companion object {
        /** 正文顶部间距，与 PageBody 的 translateY 一致。 */
        private const val TOP_PADDING_DP = 56f
        /** 底部信息栏高度（文字 10sp + 上下各 6dp 左右），仅保留这一条，不为菜单留空。 */
        private const val BOTTOM_INFO_DP = 24f
        /** 进度写入节流间隔：60 秒。 */
        private const val PROGRESS_SAVE_INTERVAL_MS = 60_000L
        /** 正文最大行宽 dp：默认 20sp 下约 18 字/行，宽屏（如 Pura X View 440dp）正文居中不拉长。 */
        private const val MAX_CONTENT_WIDTH_DP = 360f
        /** 流式搜索每批条数与软上限，兼顾覆盖全书与内存安全。 */
        private const val SEARCH_BATCH_SIZE = 100
        private const val SEARCH_MAX_HITS = 2000
    }

    class Factory(
        private val context: Context,
        private val book: BookEntity,
        private val fontSize: Float,
        private val lineSpacing: Float,
        private val margin: Float,
        private val fontItem: FontRepository.FontItem,
        private val bold: Boolean = false,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReaderViewModel(
                context.applicationContext,
                book,
                fontSize,
                lineSpacing,
                margin,
                fontItem,
                bold,
            ) as T
        }
    }
}
