package com.foolfox.reader.ui.reader

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.provider.AlarmClock
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.exp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.view.WindowCompat
import com.foolfox.reader.data.BookEntity
import com.foolfox.reader.data.FontRepository
import com.foolfox.reader.ui.shelf.ShelfAuthGate
import com.foolfox.reader.ui.theme.ShelfStatusBarColor
import java.util.Locale

// —— 对齐 AnyView 横向平移松手动画：Android Scroller 默认 ViscousFluidInterpolator ——
private const val VISCOUS_FLUID_SCALE = 8.0f
private const val VISCOUS_FLUID_START = 0.36787944117f // 1/e == exp(-1)

private fun viscousFluidRaw(t: Float): Float {
    var x = t * VISCOUS_FLUID_SCALE
    if (x < 1.0f) {
        x -= (1.0f - exp(-x.toDouble())).toFloat()
    } else {
        x = 1.0f - exp(1.0f - x.toDouble()).toFloat()
        x = VISCOUS_FLUID_START + x * (1.0f - VISCOUS_FLUID_START)
    }
    return x
}

private val VISCOUS_FLUID_NORMALIZE = 1.0f / viscousFluidRaw(1.0f)

/** 与 Android Scroller 默认插值器一致的缓动，AnyView 拖动松手即走此曲线。 */
private val ViscousFluidEasing = Easing { t ->
    (VISCOUS_FLUID_NORMALIZE * viscousFluidRaw(t)).coerceIn(0f, 1f)
}

/** 按加权亮度判断状态栏该用深色图标（浅底）还是浅色图标（深底）。 */
private fun Color.isLightBackground(): Boolean {
    val r = (red * 255f).toInt()
    val g = (green * 255f).toInt()
    val b = (blue * 255f).toInt()
    return (0.299f * r + 0.587f * g + 0.114f * b) / 255f > 0.62f
}

/**
 * 翻页动画状态集中放置：每帧变化的 [progress] 与 [dragProgress] 只由 TurnCanvas 订阅，
 * ReaderScreen 顶层仅订阅 dir/pages，避免 560ms 动画期间整屏反复重组。
 */
private class TurnState {
    /** 0 静止；1 下一页；-1 上一页。 */
    var dir by mutableIntStateOf(0)
    /** 1 点击动画；2 跟手拖动。 */
    var phase by mutableIntStateOf(0)
    var dragProgress by mutableFloatStateOf(0f)
    var pages by mutableStateOf<Pair<RenderedPage, RenderedPage>?>(null)
    val progress = Animatable(0f)
    var job by mutableStateOf<kotlinx.coroutines.Job?>(null)
    var pending by mutableStateOf(false)
    var crossChapter by mutableStateOf(false)
}

/** 阅读页：仿 Anyview 五分区点击立即切页（无动画）+ 底部信息栏 + 设置菜单。 */
@Composable
fun ReaderScreen(book: BookEntity, onBack: () -> Unit) {
    val context = LocalContext.current
    // 按书籍 id 区分 ViewModel：返回书架再进另一本时重建实例，避免仍显示第一本书。
    val vm: ReaderViewModel = viewModel(
        key = book.id.toString(),
        factory = ReaderViewModel.Factory(
            context,
            book,
            ReaderPrefs.fontSize(context),
            ReaderPrefs.lineSpacing(context),
            ReaderPrefs.margin(context),
            ReaderPrefs.fontItem(context),
            ReaderPrefs.fontBold(context),
        )
    )
    val pages by vm.pages.collectAsState()
    val pageIndex by vm.pageIndex.collectAsState()
    val chapterIndex by vm.chapterIndex.collectAsState()
    val chapters by vm.chapters.collectAsState()
    val error by vm.error.collectAsState()
    val searchHits by vm.searchHits.collectAsState()
    val searchStatus by vm.searchStatus.collectAsState()

    var menuVisible by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<ReaderPanel?>(null) }
    // 阅读设置从 SharedPreferences 恢复（字号/边距/行距/主题/字体/音量键开关）
    // 当前阅读配色方案（主题 = 背景色 + 文字色的搭配）
    var theme by remember { mutableStateOf(ReaderPrefs.theme(context)) }
    // 进入主题面板前的主题快照：点返回箭头取消时恢复到它
    var themeBeforePanel by remember { mutableStateOf(theme) }
    // 正文字号（字体面板可调）；进入字体面板前的快照用于取消恢复
    var fontSize by remember { mutableStateOf(ReaderPrefs.fontSize(context)) }
    var fontSizeBeforePanel by remember { mutableStateOf(fontSize) }
    // 正文左右边距(dp)与行距增量(sp)（更多面板可调）；快照用于取消恢复
    var leftMargin by remember { mutableStateOf(ReaderPrefs.margin(context)) }
    var lineSpacingExtra by remember { mutableStateOf(ReaderPrefs.lineSpacing(context)) }
    var marginBeforePanel by remember { mutableStateOf(leftMargin) }
    var spacingBeforePanel by remember { mutableStateOf(lineSpacingExtra) }
    // 当前正文字体项（默认系统 Serif）；进入字体面板前的快照用于取消恢复
    var fontItem by remember { mutableStateOf(ReaderPrefs.fontItem(context)) }
    var fontItemBeforePanel by remember { mutableStateOf(fontItem) }
    // 字体面板内的实时预览字体项；字体列表在进入面板时重新扫描
    var fontPreview by remember { mutableStateOf(fontItem) }
    var fontList by remember { mutableStateOf<List<FontRepository.FontItem>>(emptyList()) }
    // 字体加粗：fontBold 为正文实际生效态；boldPreview 仅用于「选择字体」面板内预览，确认才落盘
    var fontBold by remember { mutableStateOf(ReaderPrefs.fontBold(context)) }
    var boldPreview by remember { mutableStateOf(fontBold) }
    // 音量键翻页开关：点按即落盘，不参与面板确认/取消；面板打开时仍由遮挡保护禁用
    var volumeKeyTurn by remember { mutableStateOf(ReaderPrefs.volumeKey(context)) }
    // 左右手互换：点击分区整体对调，点按即落盘，不影响拖动与音量键方向
    var tapSwap by remember { mutableStateOf(ReaderPrefs.tapSwap(context)) }
    val currentTypeface = remember(fontItem) { FontRepository.resolveTypeface(fontItem) }
    val previewTypeface = remember(fontPreview) { FontRepository.resolveTypeface(fontPreview) }
    // 面板实时预览页：参数变化时用新引擎重排，取当前阅读位置所在页
    var previewPage by remember { mutableStateOf<RenderedPage?>(null) }
    var searchVisible by remember { mutableStateOf(false) }
    // 每次进入搜索面板都是干净的新搜索，统一清空上次结果（不论从菜单还是任一子面板进入）
    LaunchedEffect(searchVisible) {
        if (searchVisible) vm.clearSearch()
    }
    var statsVisible by remember { mutableStateOf(false) }
    // 更多设置→倒计时：>100 时走加密口令验证后修改书架口令（验证通过留在阅读页，不跳转）
    var passwordVerifyTrigger by remember { mutableIntStateOf(0) }
    var pendingNewPassword by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val viewWpx = with(density) { config.screenWidthDp.dp.toPx().toInt() }

    // —— 翻页动画 / 拖动状态（每帧进度由 TurnCanvas 内部订阅） ——
    val turn = remember { TurnState() }

    val bgColor = theme.background
    val fgColor = theme.foreground

    // 状态栏跟随当前阅读主题：深色底用浅色图标、浅色底用深色图标；
    // 菜单/面板/统计打开时顶部栏为 #333333，状态栏同步，退出阅读页恢复书架木色。
    val statusBarColor = if (menuVisible || panel != null || searchVisible || statsVisible) {
        Color(0xFF333333)
    } else {
        bgColor
    }
    LaunchedEffect(statusBarColor) {
        val window = (context as Activity).window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        window.statusBarColor = statusBarColor.toArgb()
        controller.isAppearanceLightStatusBars = statusBarColor.isLightBackground()
    }
    // 只在退出阅读页（返回书架）时恢复书架木色，避免颜色切换时先写木色再写新色
    DisposableEffect(Unit) {
        onDispose {
            val window = (context as Activity).window
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            window.statusBarColor = ShelfStatusBarColor.toArgb()
            controller.isAppearanceLightStatusBars = false
        }
    }

    // 系统手势区（底部上滑切后台、左右边缘返回）：从这些区域起手的手势交给系统，不触发翻页
    val gestureInsets = WindowInsets.systemGestures
    val leftGesturePx = gestureInsets.getLeft(density, LayoutDirection.Ltr)
    val rightGesturePx = gestureInsets.getRight(density, LayoutDirection.Ltr)
    val bottomGesturePx = gestureInsets.getBottom(density)

    val page = pages.getOrNull(pageIndex)

    // 面板参数（字号/边距/行距/预览字体）变化时，同步用新引擎重排当前阅读位置所在页。
    // 字体面板只预览字面、不改字号，故用 fontPreview；其余面板用已确认的 fontItem。
    LaunchedEffect(panel, fontSize, lineSpacingExtra, leftMargin, fontPreview, fontBold, boldPreview) {
        if (panel == null) return@LaunchedEffect
        // 拖动滑块时合并连续变更，整章重排放到后台线程，避免阻塞 UI
        delay(80L)
        val anchor = page?.startCharOffset ?: 0L
        val previewFont = if (panel == ReaderPanel.FONT_SELECT) fontPreview else fontItem
        val previewBold = if (panel == ReaderPanel.FONT_SELECT) boldPreview else fontBold
        val result = withContext(Dispatchers.Default) {
            vm.previewLayout(fontSize, lineSpacingExtra, leftMargin, previewFont, anchor, bold = previewBold)
        }
        previewPage = result.firstOrNull { anchor in it.startCharOffset..it.endCharOffset }
            ?: result.firstOrNull()
    }

    /** 当前页是否存在同章内的目标页（跨章走相邻章预排缓存与 VM 目标解析）。 */
    fun hasTarget(dir: Int): Boolean {
        // 直接读 VM 当前值，避免快速连点时快照未重组导致目标页判断错误
        val target = vm.pageIndex.value + dir
        return target in vm.pages.value.indices
    }

    /**
     * 开始一次翻页：锁定当前页与目标页，由 TurnCanvas 直接平移两页硬件加速图层。
     * targetOverride 用于跨章动画传入预取的相邻章目标页。
     */
    fun beginTurn(dir: Int, phase: Int, targetOverride: RenderedPage? = null): Boolean {
        if (turn.dir != 0) return false
        if (targetOverride != null && !vm.isPendingTurnValid(dir)) return false
        val ps = vm.pages.value
        val idx = vm.pageIndex.value
        val target = targetOverride ?: (ps.getOrNull(idx + dir) ?: return false)
        val cur = ps.getOrNull(idx) ?: return false
        // 拒绝同页动画（过期预取或状态已切到目标页）：否则表现为「停一下再翻」
        if (cur.startCharOffset == target.startCharOffset &&
            cur.endCharOffset == target.endCharOffset
        ) return false
        turn.pages = cur to target
        turn.dir = dir
        turn.phase = phase
        turn.dragProgress = 0f
        turn.crossChapter = targetOverride != null
        return true
    }

    /** 翻页结束清理：解除两页引用，恢复普通正文绘制。 */
    fun endTurn() {
        turn.pages = null
        turn.dir = 0
        turn.phase = 0
        turn.dragProgress = 0f
        turn.pending = false
        turn.crossChapter = false
    }

    /** 跨章点击动画：与章内同一条 560ms 曲线，结束后原子提交预排好的目标章页列表。 */
    fun playCrossTurn(dir: Int) {
        turn.job = scope.launch {
            turn.progress.snapTo(0f)
            turn.progress.animateTo(1f, animationSpec = tween(560, easing = FastOutSlowInEasing))
            val committed = vm.commitTurnTarget(dir)
            endTurn()
            if (!committed) {
                if (dir > 0) vm.nextPage() else vm.prevPage()
            }
        }
    }

    /**
     * 点击翻页：同章内做 560ms 两页平移动画；跨章优先命中后台预排缓存并播同一动画，
     * 未命中最多等待 350ms，超时/失败则降级为直接切页。
     * 动画中再次点击：先把当前动画立即提交到目标页，再发起新的翻页，不吞操作。
     */
    fun tapTurn(dir: Int) {
        if (turn.dir != 0) {
            // 结束当前动画：跨章必须先原子提交预取目标，否则 vm.nextPage() 只会启动
            // 异步 loadChapter，与本次点击的 prepareTurnTarget 争用导致「首页停一下」
            turn.job?.cancel()
            val pendingDir = turn.dir
            endTurn()
            if (!vm.commitTurnTarget(pendingDir)) {
                if (pendingDir > 0) vm.nextPage() else vm.prevPage()
            }
        } else if (turn.pending) {
            turn.job?.cancel()
            endTurn()
            vm.cancelPendingTurn()
        }
        if (hasTarget(dir)) {
            if (!beginTurn(dir, 1)) {
                if (dir > 0) vm.nextPage() else vm.prevPage()
                return
            }
            turn.job = scope.launch {
                turn.progress.snapTo(0f)
                turn.progress.animateTo(1f, animationSpec = tween(560, easing = FastOutSlowInEasing))
                val d = turn.dir
                endTurn()
                if (d > 0) vm.nextPage() else vm.prevPage()
            }
            return
        }
        // 跨章：优先命中后台预排缓存（零等待与章内同构）；未命中短等 350ms
        val instantTarget = vm.resolveAdjacentTurn(dir)
        if (instantTarget != null && beginTurn(dir, 1, instantTarget)) {
            playCrossTurn(dir)
            return
        }
        turn.pending = true
        turn.job = scope.launch {
            val target = try {
                kotlinx.coroutines.withTimeoutOrNull(350L) { vm.prepareTurnTarget(dir) }
            } catch (e: Exception) {
                null
            }
            if (target != null && beginTurn(dir, 1, target)) {
                turn.pending = false
                playCrossTurn(dir)
            } else {
                turn.pending = false
                vm.cancelPendingTurn()
                if (dir > 0) vm.nextPage() else vm.prevPage()
            }
        }
    }

    /** 拖动结束：按位移/速度决定翻页或回弹。 */
    fun finishDrag(velocityX: Float) {
        if (turn.dir == 0) return
        val p = turn.dragProgress
        val fastFling = abs(velocityX) > 600f
        val commit = p > 0.5f || (fastFling && ((velocityX < 0 && turn.dir > 0) || (velocityX > 0 && turn.dir < 0)))
        val d = turn.dir
        // 对齐 AnyView PaperWidget.i()：时长按剩余距离线性计算（约 1 页/秒），
        // 极短距离加 120ms 下限；曲线与 Scroller 默认 ViscousFluid 一致。
        // 同时将 turn.phase 切回 1，让画面读取 turn.progress 而不是冻结的 dragProgress。
        val remaining = if (commit) 1f - p else p
        val duration = (remaining * 1000f).toInt().coerceAtLeast(120)
        turn.job = scope.launch {
            turn.phase = 1
            turn.progress.snapTo(p)
            if (commit) {
                turn.progress.animateTo(1f, animationSpec = tween(duration, easing = ViscousFluidEasing))
                val cross = turn.crossChapter
                val committed = if (cross) vm.commitTurnTarget(d) else false
                endTurn()
                if (!cross || !committed) {
                    if (d > 0) vm.nextPage() else vm.prevPage()
                }
            } else {
                turn.progress.animateTo(0f, animationSpec = tween(duration, easing = ViscousFluidEasing))
                endTurn()
            }
        }
    }

    // —— 音量键翻页：把当前阅读状态与翻页回调注册到桥接单例 ——
    fun volumePrev() {
        // 直接读 VM 实时值，避免回调绑定时捕获旧快照
        if (vm.pageIndex.value <= 0 && vm.chapterIndex.value <= 0) {
            Toast.makeText(context, "已经是第一页", Toast.LENGTH_SHORT).show()
            return
        }
        tapTurn(-1)
    }

    fun volumeNext() {
        if (vm.pageIndex.value >= vm.pages.value.lastIndex &&
            vm.chapterIndex.value >= vm.chapters.value.lastIndex
        ) {
            Toast.makeText(context, "已经是最后一页", Toast.LENGTH_SHORT).show()
            return
        }
        tapTurn(1)
    }

    /** 长按连翻：无动画直切（560ms 平移动画跟不上 70~200ms 的加速节奏），先取消进行中的动画。 */
    fun volumeFast(dir: Int) {
        if (turn.dir != 0 || turn.pending) {
            turn.job?.cancel()
            endTurn()
            vm.cancelPendingTurn()
        }
        // 直接读 VM 当前值判断边界，避免闭包捕获旧状态
        val atStart = vm.pageIndex.value <= 0 && vm.chapterIndex.value <= 0
        val atEnd = vm.pageIndex.value >= vm.pages.value.lastIndex &&
                vm.chapterIndex.value >= vm.chapters.value.lastIndex
        if ((dir < 0 && atStart) || (dir > 0 && atEnd)) return
        // 长按跨过章边界时优先命中预排缓存同步提交，避免异步读章/排版导致连翻停顿
        val atEdge = if (dir > 0) vm.pageIndex.value >= vm.pages.value.lastIndex else vm.pageIndex.value <= 0
        if (atEdge && vm.resolveAdjacentTurn(dir) != null && vm.commitTurnTarget(dir)) return
        if (dir > 0) vm.nextPage() else vm.prevPage()
    }

    // 阅读统计会话由 AppNavigation 统一管理（双状态驱动），此处只负责进度落盘：
    // 切后台/回前台时强制写进度。切书不中断统计，交给上层处理。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    // 低内存回收过相邻章预排缓存时，回前台补排前后相邻章，保证首次跨章仍有动画
                    vm.rebuildAdjacentIfNeeded()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    // A3：长按音量键切后台时可能收不到 onKeyUp，必须主动停止连翻，避免后台持续排版耗电
                    ReaderKeyController.reset()
                    vm.cancelAdjacentPreload()
                    vm.flushProgress()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        ReaderKeyController.active = true
        ReaderKeyController.reset()
        onDispose {
            ReaderKeyController.active = false
            ReaderKeyController.enabled = false
            ReaderKeyController.reset()
            ReaderKeyController.onPrev = null
            ReaderKeyController.onNext = null
            ReaderKeyController.onFastPrev = null
            ReaderKeyController.onFastNext = null
        }
    }

    // 面板/菜单/搜索遮挡或开关关闭时禁用音量键；回调内部只读 VM 实时值，无需依赖页码
    LaunchedEffect(volumeKeyTurn, menuVisible, panel, searchVisible) {
        val canTurn = volumeKeyTurn && !menuVisible && panel == null && !searchVisible
        ReaderKeyController.enabled = canTurn
        if (!canTurn) ReaderKeyController.reset() // 面板弹出时立即停止长按连翻
        ReaderKeyController.onPrev = { volumePrev() }
        ReaderKeyController.onNext = { volumeNext() }
        ReaderKeyController.onFastPrev = { volumeFast(-1) }
        ReaderKeyController.onFastNext = { volumeFast(1) }
    }

    // 进入字体选择面板：重新扫描目录、快照当前字体、初始化预览
    fun openFontSelect() {
        fontList = FontRepository.scan(context)
        fontItemBeforePanel = fontItem
        fontPreview = fontItem
        boldPreview = fontBold
        panel = ReaderPanel.FONT_SELECT
    }

    // 关闭设置子面板：恢复进入面板前的预览快照，与面板「取消」箭头行为一致
    fun cancelPanel() {
        when (panel) {
            ReaderPanel.MORE -> {
                leftMargin = marginBeforePanel
                lineSpacingExtra = spacingBeforePanel
            }
            ReaderPanel.THEME -> theme = themeBeforePanel
            ReaderPanel.FONT -> fontSize = fontSizeBeforePanel
            ReaderPanel.FONT_SELECT -> {
                fontItem = fontItemBeforePanel
                boldPreview = fontBold
            }
            ReaderPanel.JUMP, ReaderPanel.DIRECTORY, null -> Unit
        }
        panel = null
    }

    // 阅读页接管系统返回手势/返回键：从最上层依次关闭浮层，纯阅读态回书架（不再直接退出应用）
    BackHandler {
        when {
            statsVisible -> statsVisible = false
            panel != null -> cancelPanel()
            searchVisible -> { vm.cancelSearch(); searchVisible = false }
            menuVisible -> menuVisible = false
            else -> onBack()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(bgColor)) {
        // 正文：五分区点击翻页 + 左右拖动跟手翻页；翻页时平移两页硬件加速图层。
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(leftGesturePx, rightGesturePx, bottomGesturePx) {
                    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 从系统手势区起手（底部上滑切后台 / 左右边缘返回）整次手势不参与翻页
                        val fromSystemGesture = (leftGesturePx > 0f && down.position.x <= leftGesturePx) ||
                            (rightGesturePx > 0f && down.position.x >= size.width - rightGesturePx) ||
                            (bottomGesturePx > 0f && down.position.y >= size.height - bottomGesturePx)
                        var dxTotal = 0f
                        var dragging = false
                        var lastX = down.position.x
                        var lastY = down.position.y
                        var lastTime = down.uptimeMillis
                        var velocityX = 0f
                        var consumed = false
                        var systemCancelled = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            // Compose 1.7 把系统 ACTION_CANCEL（通知栏/来电/边缘返回）映射为 Unknown，
                            // 必须在 !pressed 判断之前捕获，避免退出循环后仍按抬手结算误翻页
                            if (event.type == PointerEventType.Unknown) {
                                systemCancelled = true
                                break
                            }
                            if (event.changes.all { !it.pressed }) break
                            val change = event.changes.firstOrNull() ?: break
                            val now = change.uptimeMillis
                            val dt = (now - lastTime).coerceAtLeast(1L)
                            velocityX = (change.position.x - lastX) * 1000f / dt
                            dxTotal = change.position.x - down.position.x
                            lastX = change.position.x
                            lastY = change.position.y
                            lastTime = now
                            if (fromSystemGesture) continue
                            if (!dragging && abs(dxTotal) > touchSlop) {
                                // 判定为水平拖动：按方向发起翻页（左滑=下一页，右滑=上一页）
                                // 章内无目标页时，若相邻章预排缓存命中则允许跨章拖动，与章内同曲线
                                val dir = if (dxTotal < 0f) 1 else -1
                                dragging = beginTurn(dir, 2) ||
                                    (vm.resolveAdjacentTurn(dir)?.let { beginTurn(dir, 2, it) } == true)
                            }
                            if (dragging) {
                                // 位移→进度，跟手平移；左滑 dxTotal<0 对应 dir=1
                                val wpx = viewWpx.coerceAtLeast(1)
                                turn.dragProgress = (abs(dxTotal) / wpx).coerceIn(0f, 1f)
                                change.consume()
                                consumed = true
                            }
                        }
                        when {
                            systemCancelled -> {
                                // 跳过翻页结算并复位可能残留的跟手拖动/动画状态，避免下次点击误提交
                                if (turn.dir != 0) {
                                    turn.job?.cancel()
                                    endTurn()
                                }
                            }
                            fromSystemGesture -> Unit
                            dragging -> finishDrag(velocityX)
                            // 未发生拖动且非明显纵向滑动：按五分区处理点击
                            !consumed && abs(lastY - down.position.y) < touchSlop * 2f -> {
                                val side = minOf(size.width, size.height) / 2f
                                val cx = (size.width - side) / 2f
                                // 菜单区中心落在屏高 44%（原为 40%）：菜单区=[cy, cy+side]，中心=cy+side/2
                                val cy = size.height * 0.44f - side / 2f
                                val x = down.position.x
                                val y = down.position.y
                                // 左右手互换只影响点击分区方向；拖动与音量键方向保持不变
                                val leftDir = if (tapSwap) 1 else -1
                                val rightDir = -leftDir
                                when {
                                    x < cx -> tapTurn(leftDir)
                                    y < cy && x < cx + side -> tapTurn(leftDir)
                                    x >= cx + side -> tapTurn(rightDir)
                                    y >= cy + side && x > cx -> tapTurn(rightDir)
                                    else -> menuVisible = true
                                }
                            }
                        }
                    }
                },
        ) {
            // 用 Compose 实际内容区高度校正分页：菜单/面板是浮层，不占正文高度，
            // 底部只留信息栏高度，避免纯阅读态出现一块菜单大小的空白。
            val h = maxHeight
            LaunchedEffect(h) { vm.setContentHeight(h.value) }

            val tp = turn.pages
            if (turn.dir != 0 && tp != null) {
                // 翻页/拖动中：两页硬件加速图层纯横向平移；进度由 TurnCanvas 内部订阅，
                // 每帧只重组 TurnCanvas，不牵动 ReaderScreen 整屏
                TurnCanvas(
                    turn = turn,
                    cur = tp.first,
                    tgt = tp.second,
                    widthPx = viewWpx,
                    fgColor = fgColor,
                    fontSize = fontSize,
                    typeface = currentTypeface,
                    lineSpacingExtra = lineSpacingExtra,
                    leftMargin = leftMargin,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    bold = fontBold,
                    bgColor = bgColor,
                )
            } else {
                PageContent(
                    page = page,
                    error = error,
                    fgColor = fgColor,
                    fontSize = fontSize,
                    typeface = currentTypeface,
                    lineSpacingExtra = lineSpacingExtra,
                    leftMargin = leftMargin,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    bold = fontBold,
                )
            }
        }

        // 底部信息栏：章节进度 / 本书进度 / 本次阅读时长，随翻页重组刷新，无定时器
        BottomInfoBar(
            chapterPercent = vm.currentChapterPercent(),
            percent = vm.currentPercent(),
            color = fgColor,
            onStatsClick = { statsVisible = true },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // 阅读统计浮层
        if (statsVisible) {
            StatsDialog(context = context, onDismiss = { statsVisible = false })
        }

        // 设置菜单
        if (menuVisible) {
            ReaderMenu(
                onDismiss = { menuVisible = false },
                onBack = onBack,
                onSearch = { menuVisible = false; searchVisible = true },
                onPanel = { p ->
                    if (p == ReaderPanel.THEME) themeBeforePanel = theme
                    if (p == ReaderPanel.FONT) fontSizeBeforePanel = fontSize
                    if (p == ReaderPanel.MORE) {
                        marginBeforePanel = leftMargin
                        spacingBeforePanel = lineSpacingExtra
                    }
                    // 进入面板即隐藏菜单，关闭面板（确认/取消）后直接回到纯阅读窗口
                    menuVisible = false
                    if (p == ReaderPanel.FONT_SELECT) openFontSelect()
                    else panel = p
                },
            )
        }

        // 子面板
        panel?.let { p ->
            when (p) {
                ReaderPanel.DIRECTORY -> DirectoryPanel(
                    chapters = chapters,
                    current = chapterIndex,
                    onSelect = { vm.jumpToChapter(it); panel = null },
                    onDismiss = { cancelPanel() },
                )
                ReaderPanel.JUMP -> JumpPanel(
                    chapters = chapters,
                    current = chapterIndex,
                    percent = vm.currentPercent(),
                    theme = theme,
                    fontSize = fontSize,
                    typeface = currentTypeface,
                    margin = leftMargin,
                    lineSpacing = lineSpacingExtra,
                    bold = fontBold,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    onPreview = { vm.previewChapterPage(it) },
                    onSelect = { vm.jumpToChapter(it); panel = null },
                    onCancel = { cancelPanel() },
                    onSearch = { panel = null; searchVisible = true },
                )
                ReaderPanel.MORE -> MoreSettingsPanel(
                    theme = theme,
                    previewPage = previewPage,
                    typeface = currentTypeface,
                    fontSize = fontSize,
                    margin = leftMargin,
                    lineSpacing = lineSpacingExtra,
                    bold = fontBold,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    currentFontName = fontItem.displayName,
                    volumeKeyTurn = volumeKeyTurn,
                    tapSwap = tapSwap,
                    onVolumeKeyChange = {
                        volumeKeyTurn = it
                        ReaderPrefs.saveVolumeKey(context, it)
                    }, // 即时落盘；面板打开时仍由遮挡保护禁用音量键翻页
                    onTapSwapChange = {
                        tapSwap = it
                        ReaderPrefs.saveTapSwap(context, it)
                    }, // 即时落盘，只影响点击分区方向
                    // 左右边距每 5dp 一档：与行距同样在回调里圆整，不依赖 Slider 内部 steps 吸附
                    onMarginChange = { leftMargin = (Math.round(it / 5f) * 5f).coerceIn(0f, 100f) },
                    // 行距每 5 一档：不依赖 Slider 内部 steps 吸附，把回调值圆整到最近的 5 的倍数
                    onLineSpacingChange = { lineSpacingExtra = (Math.round(it / 5f) * 5f).coerceIn(0f, 100f) },
                    onSelectFont = { openFontSelect() },
                    onCountdownSubmit = { value ->
                        val minutes = value.toIntOrNull()
                        if (minutes != null && minutes in 1..100) {
                            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                                putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
                                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            }
                            try {
                                context.startActivity(intent)
                            } catch (e: ActivityNotFoundException) {
                                Toast.makeText(context, "未找到系统时钟应用", Toast.LENGTH_SHORT).show()
                            }
                        } else if (minutes != null && minutes > 100) {
                            pendingNewPassword = value
                            passwordVerifyTrigger++
                        }
                    },
                    onConfirm = {
                        vm.updateLayout(fontSize, lineSpacingExtra, leftMargin, fontItem)
                        ReaderPrefs.saveLayout(context, fontSize, lineSpacingExtra, leftMargin)
                        panel = null
                    }, // 点正文预览区确认，保留边距/行距并重排
                    onCancel = { cancelPanel() }, // 点返回恢复原边距/行距；音量键翻页开关不受影响
                    onSearch = { panel = null; searchVisible = true },
                )
                ReaderPanel.THEME -> ThemePanel(
                    themes = READING_THEMES,
                    selected = theme,
                    previewPage = previewPage,
                    typeface = currentTypeface,
                    fontSize = fontSize,
                    margin = leftMargin,
                    lineSpacing = lineSpacingExtra,
                    bold = fontBold,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    onSelect = { picked -> theme = picked }, // 点色块只实时预览，不关闭面板
                    onConfirm = { ReaderPrefs.saveTheme(context, theme); panel = null }, // 点正文预览区确认，保留当前主题
                    onCancel = { cancelPanel() }, // 点返回箭头取消，恢复原主题
                    onSearch = { panel = null; searchVisible = true },
                )
                ReaderPanel.FONT -> FontPanel(
                    theme = theme,
                    previewPage = previewPage,
                    typeface = currentTypeface,
                    fontSize = fontSize,
                    margin = leftMargin,
                    lineSpacing = lineSpacingExtra,
                    bold = fontBold,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    // 字号强制整数档（12~36），拖滑块只实时预览字号，松手才重排
                    onPreview = { fontSize = Math.round(it).toFloat().coerceIn(12f, 36f) },
                    onConfirm = {
                        vm.updateLayout(fontSize, lineSpacingExtra, leftMargin, fontItem)
                        ReaderPrefs.saveLayout(context, fontSize, lineSpacingExtra, leftMargin)
                        panel = null
                    },  // 点正文预览区确认，保留字号并重排
                    onCancel = { cancelPanel() }, // 点返回恢复原字号
                    onSearch = { panel = null; searchVisible = true },
                )
                ReaderPanel.FONT_SELECT -> FontSelectPanel(
                    fonts = fontList,
                    selectedName = fontPreview.displayName,
                    previewTypeface = previewTypeface,
                    theme = theme,
                    previewPage = previewPage,
                    fontSize = fontSize,
                    margin = leftMargin,
                    lineSpacing = lineSpacingExtra,
                    bold = boldPreview,
                    extraLeftDp = vm.contentLeftOffsetDp,
                    onBoldChange = { boldPreview = it }, // 点加粗开关只预览，随面板确认/取消
                    onPreview = { fontPreview = it }, // 点字体项只实时预览
                    // 不同字体的实际字宽不同，确认后强制重排，避免孤字行/末字被挤出
                    onConfirm = {
                        fontItem = fontPreview
                        fontBold = boldPreview
                        vm.updateLayout(fontSize, lineSpacingExtra, leftMargin, fontItem, force = true, bold = fontBold)
                        ReaderPrefs.saveFont(context, fontItem)
                        ReaderPrefs.saveFontBold(context, fontBold)
                        panel = null
                    },
                    onCancel = { cancelPanel() }, // 点返回恢复原字体与加粗态
                    onSearch = { panel = null; searchVisible = true },
                )
            }
        }

        // 搜索面板（覆盖全屏，深灰白字配色与目录页一致）
        if (searchVisible) {
            SearchPanel(
                hits = searchHits,
                chapters = chapters,
                status = searchStatus,
                onSearch = { keyword -> vm.search(keyword) },
                onStop = { vm.cancelSearch() },
                onHitClick = { hit -> vm.jumpToHit(hit); searchVisible = false },
                onDismiss = { vm.cancelSearch(); searchVisible = false },
            )
        }

        // 改密验证：与书架切换同一套生物识别/数字口令流程；验证通过仅落盘新口令，留在阅读页
        ShelfAuthGate(
            trigger = passwordVerifyTrigger,
            subtitle = "验证以修改密码",
            wrongPasswordText = "没有正确口令",
            onVerified = {
                pendingNewPassword?.let { ReaderPrefs.saveShelfPassword(context, it) }
                pendingNewPassword = null
            },
        )
    }
}

/**
 * 单页正文：用自绘 Canvas 按排版引擎算好的逐字坐标绘制。
 * 供普通显示与翻页动画复用；预览面板通过 [PageBody] 复用同一套绘制。
 */
@Composable
private fun PageContent(
    page: RenderedPage?,
    error: String?,
    fgColor: Color,
    fontSize: Float,
    typeface: Typeface,
    lineSpacingExtra: Float,
    leftMargin: Float,
    extraLeftDp: Float,
    bold: Boolean,
) {
    if (error != null && page == null) {
        Text("加载失败：$error", color = Color.Red, fontSize = 16.sp, modifier = Modifier.padding(24.dp))
    } else if (page == null) {
        Text("正在加载…", color = fgColor, fontSize = 16.sp, modifier = Modifier.padding(24.dp))
    } else {
        PageBody(
            lines = page.lines,
            fgColor = fgColor,
            fontSize = fontSize,
            typeface = typeface,
            lineSpacingExtra = lineSpacingExtra,
            leftMargin = leftMargin,
            extraLeftDp = extraLeftDp,
            bold = bold,
        )
    }
}

/** 一页绘制所需的样式（正文/章标题 Paint、基线、边距）。 */
private data class PageDrawStyle(
    val paint: Paint,
    val baselineInLine: Float,
    val titlePaint: Paint?,
    val titleBaselineInLine: Float,
    val translateX: Float,
    val translateY: Float,
)

/** 依据当前主题/字号/行距/边距构建绘制样式。 */
private fun buildPageStyle(
    fgColor: Color,
    fontSize: Float,
    typeface: Typeface,
    lineSpacingExtra: Float,
    leftMargin: Float,
    extraLeftDp: Float,
    bold: Boolean,
    density: androidx.compose.ui.unit.Density,
): PageDrawStyle {
    val textSizePx = fontSize * density.density * density.fontScale
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        color = android.graphics.Color.argb(
            (fgColor.alpha * 255).toInt(),
            (fgColor.red * 255).toInt(),
            (fgColor.green * 255).toInt(),
            (fgColor.blue * 255).toInt(),
        )
        this.textSize = textSizePx
        style = Paint.Style.FILL
        isAntiAlias = true
        isFakeBoldText = bold
    }
    val lineHeightPx = Typesetter.lineHeightSp(fontSize, lineSpacingExtra) * density.density * density.fontScale
    val fm = paint.fontMetrics
    val baselineInLine = (lineHeightPx - (fm.descent - fm.ascent)) / 2f - fm.ascent
    // 每章首行：1.2× 字号，继承正文字体/颜色/加粗；标题后留白由排版引擎计入 y
    val titleSizePx = textSizePx * Typesetter.TITLE_SCALE
    val titlePaint = Paint(paint).apply { textSize = titleSizePx }
    val titleLineHeightPx = lineHeightPx * Typesetter.TITLE_SCALE
    val titleFm = titlePaint.fontMetrics
    val titleBaselineInLine =
        (titleLineHeightPx - (titleFm.descent - titleFm.ascent)) / 2f - titleFm.ascent
    return PageDrawStyle(
        paint = paint,
        baselineInLine = baselineInLine,
        titlePaint = titlePaint,
        titleBaselineInLine = titleBaselineInLine,
        translateX = (leftMargin + extraLeftDp) * density.density,
        translateY = 56f * density.density,
    )
}

/**
 * 翻页层：与 AnyView「横向平移」一致，两页直接走硬件加速 Canvas 并用 graphicsLayer 平移，
 * 与静止页共用同一套字体绘制路径（避免离屏软件 Canvas 对部分自定义字体回退默认字体）。
 * 两页内容用 remember 固定 content lambda，动画每帧只更新 translationX，不逐帧重绘文字。
 * dir=1（下一页）：当前页左移、目标页从右进入；dir=-1（上一页）反向。
 */
@Composable
private fun TurnCanvas(
    turn: TurnState,
    cur: RenderedPage,
    tgt: RenderedPage,
    widthPx: Int,
    fgColor: Color,
    fontSize: Float,
    typeface: Typeface,
    lineSpacingExtra: Float,
    leftMargin: Float,
    extraLeftDp: Float,
    bold: Boolean,
    bgColor: Color,
) {
    // 每帧状态读取限定在此 Composable 内：PageBody content 由 remember 固定，仅更新 translationX
    val p = (if (turn.phase == 2) turn.dragProgress else turn.progress.value).coerceIn(0f, 1f)
    val w = widthPx.toFloat()
    val dir = turn.dir
    val curX: Float
    val tgtX: Float
    if (dir > 0) {
        // 当前页向左移出，目标页从右进入
        curX = -w * p
        tgtX = w * (1f - p)
    } else {
        // 当前页向右移出，目标页从左进入
        curX = w * p
        tgtX = -w * (1f - p)
    }
    val curContent: @Composable BoxScope.() -> Unit = remember(
        cur, fgColor, fontSize, typeface, lineSpacingExtra, leftMargin, extraLeftDp, bold,
    ) {
        {
            PageBody(
                lines = cur.lines,
                fgColor = fgColor,
                fontSize = fontSize,
                typeface = typeface,
                lineSpacingExtra = lineSpacingExtra,
                leftMargin = leftMargin,
                extraLeftDp = extraLeftDp,
                bold = bold,
            )
        }
    }
    val tgtContent: @Composable BoxScope.() -> Unit = remember(
        tgt, fgColor, fontSize, typeface, lineSpacingExtra, leftMargin, extraLeftDp, bold,
    ) {
        {
            PageBody(
                lines = tgt.lines,
                fgColor = fgColor,
                fontSize = fontSize,
                typeface = typeface,
                lineSpacingExtra = lineSpacingExtra,
                leftMargin = leftMargin,
                extraLeftDp = extraLeftDp,
                bold = bold,
            )
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(bgColor)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = tgtX }
                .background(bgColor),
            content = tgtContent,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = curX }
                .background(bgColor),
            content = curContent,
        )
    }
}

/**
 * 自绘正文：逐字 drawText。行首 x 与两端对齐字距由排版引擎给出，绘制时按实测字宽还原每个字的位置；
 * 把原点平移到正文区左上角（leftMargin, 56dp），与 Anyview 的 Canvas.translate 一致。
 */
@Composable
internal fun PageBody(
    lines: List<PageLine>,
    fgColor: Color,
    fontSize: Float,
    typeface: Typeface,
    lineSpacingExtra: Float,
    leftMargin: Float,
    extraLeftDp: Float = 0f,
    bold: Boolean = false,
) {
    val density = LocalDensity.current
    val textSizePx = fontSize * density.density * density.fontScale
    val style = remember(textSizePx, typeface, fgColor, lineSpacingExtra, leftMargin, extraLeftDp, bold) {
        buildPageStyle(fgColor, fontSize, typeface, lineSpacingExtra, leftMargin, extraLeftDp, bold, density)
    }
    // 只在页面/字体/字号/加粗变化时测量一次；翻页动画的每一帧复用这些字宽
    val lineMetrics = remember(lines, textSizePx, typeface, bold) {
        Typesetter.computeLineDrawMetrics(lines, style.paint, style.titlePaint)
    }
    val paint = style.paint
    val titlePaint = style.titlePaint
    val baselineInLine = style.baselineInLine
    val titleBaselineInLine = style.titleBaselineInLine
    val translateX = style.translateX
    val translateY = style.translateY
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            for (i in lines.indices) {
                val line = lines[i]
                val m = lineMetrics[i]
                val useTitle = line.isTitle && titlePaint != null
                val p = if (useTitle) titlePaint ?: paint else paint
                // line.y / indentX / gap 均为排版引擎算好的 px，绘制时直接使用，不再乘 density
                val baseline = translateY + line.y + if (useTitle) titleBaselineInLine else baselineInLine
                var x = translateX + line.x
                // 段末行无两端对齐字距：整行一次 drawText，减少逐字调用（并让字体 kerning 生效）
                if (line.isParagraphEnd && line.gap == 0f) {
                    native.drawText(line.text, x, baseline, p)
                } else {
                    val widths = m.widths
                    val cps = m.cps
                    val from = m.start
                    for (k in widths.indices) {
                        native.drawText(Typesetter.charString(cps[from + k]), x, baseline, p)
                        x += widths[k] + line.gap
                    }
                }
            }
        }
    }
}

/**
 * 底部信息栏：本章进度（按页数）+ 本书进度（两位小数）+ 本次阅读时长（点按看详情）。
 * 三项均随翻页/切章重组刷新，无定时器；无背景、小字号、贴底，文字随主题色但降低对比度。
 */
@Composable
private fun BottomInfoBar(
    chapterPercent: Float,
    percent: Float,
    color: Color,
    onStatsClick: () -> Unit,
    modifier: Modifier,
) {
    val sessionMinutes = ReaderStats.format(ReaderStats.sessionSeconds())
    val muted = color.copy(alpha = 0.65f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "本章 ${String.format(Locale.US, "%.2f%%", chapterPercent)}",
            color = muted,
            fontSize = 10.sp,
            maxLines = 1,
        )
        Text(
            "本书 ${String.format(Locale.US, "%.2f%%", percent)}",
            color = muted,
            fontSize = 10.sp,
            maxLines = 1,
        )
        Text(
            "本次 $sessionMinutes",
            color = muted,
            fontSize = 10.sp,
            maxLines = 1,
            modifier = Modifier.clickable { onStatsClick() },
        )
    }
}

/** 阅读统计浮层：本次 / 今日 / 累计。点空白处关闭。 */
@Composable
private fun StatsDialog(
    context: android.content.Context,
    onDismiss: () -> Unit,
) {
    val textColor = Color.White
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .background(Color(0xFF333333), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .padding(horizontal = 28.dp, vertical = 20.dp)
                .clickable(enabled = false) {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            Text("阅读统计", color = textColor, fontSize = 16.sp)
            Text("本次：${ReaderStats.format(ReaderStats.sessionSeconds())}", color = textColor, fontSize = 14.sp)
            Text("今日：${ReaderStats.format(ReaderStats.todaySeconds(context))}", color = textColor, fontSize = 14.sp)
            Text("累计：${ReaderStats.format(ReaderStats.totalSeconds(context))}", color = textColor, fontSize = 14.sp)
        }
    }
}

enum class ReaderPanel { DIRECTORY, JUMP, MORE, THEME, FONT, FONT_SELECT }
