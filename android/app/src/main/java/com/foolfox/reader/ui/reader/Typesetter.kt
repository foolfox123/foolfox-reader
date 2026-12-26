package com.foolfox.reader.ui.reader

import android.graphics.Paint
import android.graphics.Typeface

/**
 * 逐字实测排版引擎（仿 Anyview）。
 *
 * 与旧的 C++ 分页（按 em 估算字宽）不同，这里用 [Paint.measureText] 逐字测量真实宽度后再断行，
 * 从根源上消除孤字行、末字挤出、左右边距偏差。断行后把行宽与实测文字宽的差额均摊到字间距，
 * 实现两端对齐；段末短行保持自然宽度。中文标点按避头尾规则处理。
 *
 * 所有像素坐标相对正文区左上角（正文区宽度已扣掉左右边距），绘制时由调用方 translate 到正文区原点，
 * 与 Anyview 的 Canvas.translate(leftPadding, topPadding) 思路一致。
 */

/**
 * 一页的一行：共享整章源码点数组 + 行起止下标，不再为每行复制字符串或码点数组。
 * 源 cps 由本章所有 PageLine 与 LineDrawMetrics 共同持有，生命周期与页列表一致。
 */
data class PageLine(
    val cps: IntArray,
    val start: Int,             // 行首在 cps 中的下标（含）
    val end: Int,               // 行尾在 cps 中的下标（不含）
    val x: Float,               // 行首 x（含段首缩进，px）
    val gap: Float,             // 两端对齐均摊到每个字间距的补偿（px）
    val y: Float,               // 基线 y（相对正文区顶部，px）
    val charOffset: Long,       // 行首的全局码点偏移
    val endCharOffset: Long,    // 行尾（不含）的全局码点偏移
    val isParagraphEnd: Boolean,// 段末行：不参与两端对齐
    val isTitle: Boolean = false,// 每章首行：大字号 + 标题后留白，不做两端对齐
) {
    // 段末整行 drawText 需要 String；按需生成并缓存，避免每次翻页重复构建。
    private var cachedText: String? = null
    val text: String get() = cachedText ?: buildString {
        for (k in start until end) append(String(Character.toChars(cps[k])))
    }.also { cachedText = it }
}

/** 一页渲染数据：排版产物与绘制共用同一套结构。 */
data class RenderedPage(
    val lines: List<PageLine>,
    val startCharOffset: Long,
    val endCharOffset: Long,
)

/** 一行绘制所需的源码点区间与逐字实测字宽（不保存逐字 String 数组）。 */
data class LineDrawMetrics(
    val cps: IntArray,
    val start: Int,
    val end: Int,
    val widths: FloatArray,
)

/** 排版参数（单位已统一换算为 px）。 */
data class TypesetConfig(
    val fontSizeSp: Float,
    val lineHeightSp: Float,
    val contentWidthPx: Float,   // 正文区宽度 = 屏宽 - 左右边距
    val contentHeightPx: Float,  // 正文区高度 = 屏高 - 上下 padding
    val typeface: Typeface?,
    val density: Float,
    val fontScale: Float,
    val bold: Boolean = false,
    val titleScale: Float = 1.2f, // 每章首行相对正文的字号倍数
)

object Typesetter {

    /** 章首行相对正文的字号倍数（排版与绘制共用）。 */
    const val TITLE_SCALE = 1.2f

    /** 章标题后追加的留白，相对正文行高（替代原下划线，拉开标题与正文层次）。 */
    const val TITLE_AFTER_SPACING = 0.5f

    /** 排版与绘制共享的字宽缓存：按字体/字号/加粗分桶 LRU，正文与标题互不驱逐。 */
    private data class WidthKey(val typeface: Typeface?, val textSizePx: Float, val bold: Boolean)
    private const val WIDTH_BUCKET_MAX = 2048
    private const val WIDTH_BUCKET_COUNT = 4
    private val widthBuckets = object : LinkedHashMap<WidthKey, LinkedHashMap<Int, Float>>(WIDTH_BUCKET_COUNT, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<WidthKey, LinkedHashMap<Int, Float>>?,
        ): Boolean = size > WIDTH_BUCKET_COUNT
    }

    private fun newBucket() = object : LinkedHashMap<Int, Float>(WIDTH_BUCKET_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Float>?): Boolean =
            size > WIDTH_BUCKET_MAX
    }

    /** 单字符 String 缓存池：逐字绘制时每码点最多常驻一个 String，消除翻页临时对象。 */
    private const val CHAR_STRING_CACHE_MAX = 8192
    private val charStrings = object : LinkedHashMap<Int, String>(4096, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean =
            size > CHAR_STRING_CACHE_MAX
    }

    /** 取单码点对应的 String（正确处理增补平面字符如 emoji）。 */
    fun charString(cp: Int): String = synchronized(charStrings) {
        charStrings[cp] ?: String(Character.toChars(cp)).also { charStrings[cp] = it }
    }

    private fun charWidth(cp: Int, paint: Paint, key: WidthKey): Float = synchronized(widthBuckets) {
        val bucket = widthBuckets[key] ?: newBucket().also { widthBuckets[key] = it }
        bucket[cp] ?: paint.measureText(charString(cp)).also { bucket[cp] = it }
    }

    fun computeLineDrawMetrics(
        lines: List<PageLine>,
        paint: Paint,
        titlePaint: Paint? = null,
    ): List<LineDrawMetrics> {
        val key = WidthKey(paint.typeface, paint.textSize, paint.isFakeBoldText)
        val titleKey = titlePaint?.let { WidthKey(it.typeface, it.textSize, it.isFakeBoldText) }
        return lines.map { line ->
            val p = if (line.isTitle && titlePaint != null) titlePaint else paint
            val k = if (line.isTitle && titleKey != null) titleKey else key
            val len = line.end - line.start
            val widths = FloatArray(len) { i -> charWidth(line.cps[line.start + i], p, k) }
            LineDrawMetrics(line.cps, line.start, line.end, widths)
        }
    }

    /**
     * Anyview 行高公式：行高 = 字号 × (1 + lineSpace/100)。
     * lineSpace 为百分比（0 = 1.0 倍，-40 = 0.6 倍，100 = 2.0 倍），
     * 与 Anyview 的 ReadConfigureBean.lineSpace 及 b.b.r.j.b() 计算完全一致。
     */
    fun lineHeightSp(fontSizeSp: Float, lineSpacePct: Float): Float =
        fontSizeSp * (1f + lineSpacePct / 100f)

    // 行首禁则：不能出现在行首的标点
    private val NO_START = setOf(
        '。', '，', '、', '；', '：', '？', '！', '）', '』', '」', '》', '】', '”', '’',
        '.', ',', ';', ':', '?', '!', ')', ']', '}', '〉', '］', '｝', '％', '‰',
    )
    // 行尾禁则：不能出现在行尾的标点
    private val NO_END = setOf(
        '（', '‘', '“', '『', '「', '《', '【', '(', '[', '{', '〈', '［', '｛',
    )

    private fun forbiddenAtLineStart(cp: Int): Boolean =
        cp <= 0xFFFF && NO_START.contains(cp.toChar())

    private fun forbiddenAtLineEnd(cp: Int): Boolean =
        cp <= 0xFFFF && NO_END.contains(cp.toChar())

    // 段落用源 cps 的下标区间表示，避免每段 copyOfRange 复制产生大量小数组与 GC 压力。
    private data class Para(val start: Int, val end: Int, val offset: Int)

    /** 段首/行首需要清理的空白：半角空格、全角空格、不换行空格。 */
    private fun isSpaceCp(cp: Int): Boolean =
        cp == 0x20 || cp == 0x3000 || cp == 0x00A0

    /** 段间距：1.2 × 净空（行高 − 字号）；净空为 0 时段距也为 0，段落紧贴（与行距语义一致）。 */
    private const val PARA_SPACING_RATIO = 1.2f

    private val CHAPTER_MARKS = setOf('章'.code, '节'.code, '卷'.code, '部'.code, '回'.code, '篇'.code, '集'.code)

    private fun isCnDigitCp(cp: Int): Boolean =
        (cp in '0'.code..'9'.code) || when (cp) {
            '一'.code, '二'.code, '三'.code, '四'.code, '五'.code, '六'.code, '七'.code, '八'.code, '九'.code,
            '十'.code, '百'.code, '千'.code, '零'.code, '两'.code, '廿'.code, '〇'.code,
            '壹'.code, '贰'.code, '叁'.code, '肆'.code, '伍'.code, '陆'.code, '柒'.code, '捌'.code, '玖'.code,
            '拾'.code, '佰'.code, '仟'.code -> true
            else -> false
        }

    /**
     * 判断段落首行是否为章节标题（与 C++ txt_parser 的 matchChapterTitle 规则一致）。
     * 标题行顶格显示，不缩进。
     */
    private fun isChapterTitleLine(cps: IntArray, start: Int, end: Int): Boolean {
        var i = start
        while (i < end && isSpaceCp(cps[i])) i++
        if (i >= end || cps[i] != '第'.code) return false
        i++
        while (i < end && isSpaceCp(cps[i])) i++
        val digitStart = i
        while (i < end && isCnDigitCp(cps[i])) i++
        if (i == digitStart) return false
        while (i < end && isSpaceCp(cps[i])) i++
        if (i >= end || !CHAPTER_MARKS.contains(cps[i])) return false
        // 「回合」排除
        if (cps[i] == '回'.code) {
            val text = buildString { for (k in start until end) append(Char(cps[k])) }
            if (text.contains("回合")) return false
        }
        if (end > start) {
            val last = cps[end - 1]
            if (last == '。'.code || last == '.'.code) return false
        }
        return end - start <= 40
    }

    /**
     * 排版核心：接受已转换好的码点数组，避免同一章在预览/重排时反复 codePoints().toArray()。
     * @param stopAfterOffset 非空时排到覆盖该偏移的那一页即停（供滑块预览按需分页）。
     */
    fun paginate(
        cps: IntArray,
        baseCharOffset: Long,
        cfg: TypesetConfig,
        stopAfterOffset: Long? = null,
        titleOffsets: Set<Long>? = null,
    ): List<RenderedPage> {
        val fontSizePx = cfg.fontSizeSp * cfg.density * cfg.fontScale
        val lineHeightPx = cfg.lineHeightSp * cfg.density * cfg.fontScale
        val titleFontSizePx = fontSizePx * cfg.titleScale
        val titleLineHeightPx = lineHeightPx * cfg.titleScale
        val cw = cfg.contentWidthPx
        val ch = cfg.contentHeightPx
        if (cw <= 0f || ch <= 0f || lineHeightPx <= 0f) return emptyList()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSizePx
            style = Paint.Style.FILL
            isAntiAlias = true
            if (cfg.typeface != null) typeface = cfg.typeface
            isFakeBoldText = cfg.bold
        }
        val titlePaint = Paint(paint).apply { textSize = titleFontSizePx }
        val widthKey = WidthKey(paint.typeface, paint.textSize, cfg.bold)
        val titleWidthKey = WidthKey(titlePaint.typeface, titlePaint.textSize, cfg.bold)
        // 与绘制共享字宽缓存，避免跨章/重排重复 measureText
        fun cpWidth(cp: Int, p: Paint = paint, key: WidthKey = widthKey): Float = charWidth(cp, p, key)
        // 段首缩进宽度：固定 2 个汉字宽，完全仿 Anyview —— 用 Paint 实测「安阅」两字，
        // 不再依赖原文空格（原文段首空格已在切段时清除），避免某些字体下全角空格宽度与汉字不一致。
        val indentW = paint.measureText("安阅")

        // 按换行切段；连续换行（空行）直接丢弃；段首/行首的多余空格也去掉。
        // 段落只记录源 cps 的下标区间，不再复制数组。
        val paras = ArrayList<Para>()
        var i = 0
        var start = 0
        fun addPara(from: Int, to: Int) {
            var a = from
            var b = to
            // 去掉段首空白（含半角/全角空格、不换行空格）
            while (a < b && isSpaceCp(cps[a])) a++
            // 去掉段尾空白
            while (b > a && isSpaceCp(cps[b - 1])) b--
            // 空行/纯空白行整段丢弃
            if (a < b) paras.add(Para(a, b, a))
        }
        while (i < cps.size) {
            if (cps[i] == '\n'.code || cps[i] == '\r'.code) {
                addPara(start, i)
                while (i < cps.size && (cps[i] == '\n'.code || cps[i] == '\r'.code)) i++
                start = i
            } else {
                i++
            }
        }
        if (start < cps.size) addPara(start, cps.size)
        if (paras.isEmpty()) return emptyList()

        val pages = ArrayList<RenderedPage>()
        var pageLines = ArrayList<PageLine>()
        var y = 0f
        var pageStartOffset = 0L
        var pageEndOffset = 0L
        // 净空 = 行高 − 字号（行距百分比产生的额外空白）；段间距 = 1.2 × 净空，净空为 0 时无段距。
        val netSpacePx = lineHeightPx - fontSizePx
        val paraSpacingPx = netSpacePx * PARA_SPACING_RATIO
        var paraIndex = 0

        /** 输出当前页；返回 true 表示已排到 stopAfterOffset，可提前结束整章排版。 */
        fun flushPage(): Boolean {
            if (pageLines.isEmpty()) return false
            pages.add(RenderedPage(pageLines.toList(), pageStartOffset, pageEndOffset))
            pageLines = ArrayList()
            return stopAfterOffset != null && pageEndOffset >= stopAfterOffset
        }

        for (para in paras) {
            // 每章首行（TXT 章节标题 / EPUB 章内首行）加大并顶格；
            // 正文段落首行缩进 2 字。原文空格已在切段时清除，不会叠加。
            // TXT 传入真章首偏移集合：被降级的空标题行虽形如标题，也按普通正文缩进。
            val isTitlePara = paraIndex == 0
            val isRealChapterStart = titleOffsets != null && (baseCharOffset + para.start) in titleOffsets
            val paraIndent = if (isTitlePara || isRealChapterStart ||
                (titleOffsets == null && isChapterTitleLine(cps, para.start, para.end))
            ) 0f else indentW
            var pos = para.start
            var firstLineOfPara = true
            while (pos < para.end) {
                val lineStart = pos
                val isTitleLine = isTitlePara && firstLineOfPara
                val linePaint = if (isTitleLine) titlePaint else paint
                val lineKey = if (isTitleLine) titleWidthKey else widthKey
                val lineHeight = if (isTitleLine) titleLineHeightPx else lineHeightPx
                var used = if (pos == para.start) paraIndent else 0f

                // 逐字累加实测宽度，超过正文宽度即断行
                while (pos < para.end) {
                    val w = cpWidth(cps[pos], linePaint, lineKey)
                    if (used + w > cw) break
                    used += w
                    pos++
                }

                // 行首禁则：把禁则标点挤到当前行末（允许略微超宽）
                while (pos < para.end && forbiddenAtLineStart(cps[pos])) pos++
                // 行尾禁则：把左括号/左引号移到下一行，但不能移空当前行
                while (pos > lineStart + 1 && forbiddenAtLineEnd(cps[pos - 1])) pos--
                if (pos == lineStart) pos = lineStart + 1 // 单字超宽，强制放一个
                val lineEnd = pos

                val isParaEnd = lineEnd >= para.end
                val startX = if (lineStart == para.start) paraIndent else 0f
                // 只累加实测字宽，不创建逐字对象；绘制时按同样的字宽与字距还原坐标
                var naturalW = 0f
                for (k in lineStart until lineEnd) naturalW += cpWidth(cps[k], linePaint, lineKey)

                // 两端对齐：满行把 (行宽 - 实测字宽) 均摊到字间距；段末行与标题行不拉伸
                val extra = if (!isParaEnd && !isTitleLine) (cw - startX - naturalW) else 0f
                val count = lineEnd - lineStart
                val gap = if (extra > 0f && count > 1) extra / (count - 1) else 0f

                // 段间距：每个非首段的第一行上方追加一段空白（1.2×净空）；页首（pageLines 为空）不加，避免浪费顶部空间。
                val spacingBefore = if (firstLineOfPara && paraIndex > 0) paraSpacingPx else 0f
                // 换页判断：把段间距也算进去，避免段间距把首行挤出页底。
                if (pageLines.isNotEmpty() && y + spacingBefore + lineHeight > ch) {
                    if (flushPage()) return pages
                    y = 0f
                }
                // 应用段间距（仅当本页已有内容，即真正处于段落之间）
                if (spacingBefore > 0f && pageLines.isNotEmpty()) {
                    y += spacingBefore
                }
                firstLineOfPara = false
                // 相对全书偏移 = 段落起始偏移 + 本行在该段内的字符下标
                val lineRelStart = para.offset + (lineStart - para.start)
                val lineRelEnd = para.offset + (lineEnd - para.start)
                if (pageLines.isEmpty()) {
                    pageStartOffset = baseCharOffset + lineRelStart.toLong()
                }

                pageLines.add(
                    PageLine(
                        cps = cps,
                        start = lineStart,
                        end = lineEnd,
                        x = startX,
                        gap = gap,
                        y = y,
                        charOffset = baseCharOffset + lineRelStart.toLong(),
                        endCharOffset = baseCharOffset + lineRelEnd.toLong(),
                        isParagraphEnd = isParaEnd,
                        isTitle = isTitleLine,
                    )
                )
                // 章标题行后追加 0.5 倍正文行高的留白（替代下划线），并计入换页判断
                y += lineHeight + (if (isTitleLine) lineHeightPx * TITLE_AFTER_SPACING else 0f)
                pageEndOffset = baseCharOffset + lineRelEnd.toLong()
            }
            paraIndex++
        }

        flushPage()
        return pages
    }
}
