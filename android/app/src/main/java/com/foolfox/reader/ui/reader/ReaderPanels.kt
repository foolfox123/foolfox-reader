package com.foolfox.reader.ui.reader

import android.content.Context
import android.graphics.Typeface
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import java.util.Locale
import com.foolfox.reader.data.FontRepository

/**
 * 深灰面板统一滑块（B 方案 · 自绘圆点）：
 * 4dp 细轨（未激活 #666666 / 激活白色，圆角端头、无 gap、无末端停点、无刻度）+ 20dp 白色圆点 thumb，按压不形变。
 * Material3 1.3 默认 thumb 为 4×44dp 竖条、轨道 16dp 且 Track 不暴露轨高，故自绘 thumb/track；
 * 触控热区、点击轨道跳转、steps 吸附仍由 Slider 核心负责。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MonoSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        onValueChangeFinished = onValueChangeFinished,
        steps = steps,
        valueRange = valueRange,
        thumb = { MonoThumb() },
        track = { state -> MonoTrack(state) },
    )
}

/** 20dp 白色圆点 thumb：自绘，避免 M3 默认竖条与按压形变。 */
@Composable
private fun MonoThumb() {
    Box(Modifier.size(20.dp).background(Color.White, CircleShape))
}

/** 4dp 细轨：整条 #666666 圆角轨 + 左侧白色激活段；无 gap、无停点、无刻度。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MonoTrack(state: SliderState) {
    val span = state.valueRange.endInclusive - state.valueRange.start
    val fraction = if (span > 0f) {
        ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f)
    } else 0f
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val h = size.height
        drawRoundRect(Color(0xFF666666), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2f, h / 2f))
        val activeW = size.width * fraction
        if (activeW > 0f) {
            // 激活段很短时圆角半径随宽度收缩，避免圆角颠倒
            val r = minOf(activeW, h) / 2f
            drawRoundRect(Color.White, size = Size(activeW, h), cornerRadius = CornerRadius(r, r))
        }
    }
}

/**
 * 面板通用顶部工具栏：返回(取消) + 可选标题 + 可选搜索。
 * 统一处理状态栏 inset，避免图标被状态栏遮挡；所有面板复用同一实现。
 */
@Composable
internal fun PanelTopBar(
    background: Color,
    onBack: () -> Unit,
    backLabel: String = "返回",
    title: String? = null,
    onSearch: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(background)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel, tint = Color.White)
        }
        if (title != null) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        }
        if (onSearch != null) {
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                IconButton(onClick = onSearch) {
                    Icon(Icons.Default.Search, contentDescription = "搜索", tint = Color.White)
                }
            }
        }
    }
}

/** 通用面板骨架：顶部工具栏 + 内容。 */
@Composable
private fun PanelShell(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF333333))) {
        PanelTopBar(background = Color(0xFF333333), onBack = onDismiss, title = title)
        Box(modifier = Modifier.fillMaxSize().padding(16.dp).navigationBarsPadding()) { content() }
    }
}

/**
 * 跳转/更多设置/主题/字号/选择字体五个面板共用的上半屏正文预览区：
 * 与正文同一套 PageBody 自绘引擎，配色由调用方传入，点按即确认。
 */
@Composable
private fun ColumnScope.PreviewArea(
    page: RenderedPage?,
    theme: ReadingTheme,
    fontSize: Float,
    typeface: Typeface,
    lineSpacingExtra: Float,
    leftMargin: Float,
    extraLeftDp: Float,
    bold: Boolean,
    onClick: () -> Unit,
    showLoadingHint: Boolean = false,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .background(theme.background)
            .clickable(onClick = onClick),
    ) {
        if (page != null) {
            PageBody(
                lines = page.lines,
                fgColor = theme.foreground,
                fontSize = fontSize,
                typeface = typeface,
                lineSpacingExtra = lineSpacingExtra,
                leftMargin = leftMargin,
                extraLeftDp = extraLeftDp,
                bold = bold,
            )
        } else if (showLoadingHint) {
            Text("正在加载预览…", fontSize = fontSize.sp, color = Color.Gray, modifier = Modifier.padding(24.dp))
        }
    }
}

/** 目录页：顶部章节标题查找框 + 章节列表，当前章与首个匹配章共用 #565656 高亮。 */
@Composable
fun DirectoryPanel(chapters: List<ChapterInfo>, current: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val imm = remember(context) {
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    }
    // 目录页不自动弹键盘，点输入框才弹；关闭面板时兜底收起，避免键盘残留到阅读页
    fun hideIme() {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (view.windowToken != null) imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }
    DisposableEffect(Unit) {
        onDispose { hideIme() }
    }

    // 打开目录时把当前章滚到列表顶部（仿 anyview）；输入关键词后滚到首个包含匹配项，
    // 清空或无匹配时静默滚回当前章。
    val listState = rememberLazyListState()
    var query by remember { mutableStateOf("") }
    val matchIndex = if (query.isBlank()) -1 else chapters.indexOfFirst {
        it.title.contains(query.trim(), ignoreCase = true)
    }
    LaunchedEffect(query, matchIndex, current, chapters.size) {
        if (chapters.isEmpty()) return@LaunchedEffect
        val target = if (query.isNotBlank() && matchIndex >= 0) matchIndex else current
        listState.scrollToItem(target.coerceIn(0, chapters.lastIndex))
    }

    PanelShell("目录", onDismiss) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .height(40.dp)
                    .background(Color(0xFF444444), RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        "查找章节标题",
                        color = Color(0xFFAAAAAA),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(Color.White),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                )
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                DraggableScrollbarBox(listState = listState, thumbColor = Color.White) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(chapters) { index, ch ->
                            val selected = index == current || (query.isNotBlank() && index == matchIndex)
                            Text(
                                ch.title,
                                color = Color.White,
                                fontSize = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (selected) Color(0xFF565656) else Color.Transparent)
                                    .clickable { onSelect(index) }
                                    .padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 跳转页（仿 Anyview）：上半屏正文实时预览 + 底部深灰面板。
 * 底部面板：上一章 / 百分比 / 下一章，下方 ‹ 滑块 ›。
 * 交互：拖动滑块或点上一章/下一章仅实时预览；点正文预览区确认跳转；点左上返回箭头取消。
 */
@Composable
fun JumpPanel(
    chapters: List<ChapterInfo>,
    current: Int,
    percent: Float,
    theme: ReadingTheme,
    fontSize: Float,
    typeface: Typeface,
    margin: Float,
    lineSpacing: Float,
    bold: Boolean = false,
    extraLeftDp: Float = 0f,
    onPreview: suspend (Int) -> RenderedPage?,
    onSelect: (Int) -> Unit,
    onCancel: () -> Unit,
    onSearch: () -> Unit,
) {
    val panelBg = Color(0xFF333333)
    val maxIndex = maxOf(chapters.size - 1, 0)
    var slider by remember { mutableStateOf(current.toFloat()) }
    // committed：已提交预览的目标章；只有松手/点按钮才更新，拖动过程中不动预览正文。
    var committed by remember { mutableStateOf(current) }
    var preview by remember { mutableStateOf<RenderedPage?>(null) }
    // 回调里必须现场读 slider 当前值：直接捕获合成期算出的 target 会拿到旧值
    // （快速点击时 onValueChange 已改 slider 但尚未重组，onValueChangeFinished 拿到的是旧 target）。
    fun liveTarget(): Int = slider.toInt().coerceIn(0, maxIndex)
    val target = liveTarget()
    // 章节名直接从 chapters 取，随滑块拖动实时更新（与预览正文是否加载无关）。
    val targetTitle = chapters.getOrNull(target)?.title ?: "第 ${target + 1} 章"

    // 进入面板先加载当前章预览；之后仅当 committed 变化（松手/点按钮）才重新加载。
    LaunchedEffect(committed) {
        preview = onPreview(committed)
    }

    Column(modifier = Modifier.fillMaxSize().background(panelBg).navigationBarsPadding()) {
        // 顶部工具栏（深灰，无标题）：返回 + 搜索
        PanelTopBar(background = panelBg, onBack = onCancel, backLabel = "取消", onSearch = onSearch)

        // 上半屏：正文预览（与正文同一套自绘引擎、当前字体/字号/行距/边距）。点此区确认跳转。
        PreviewArea(
            page = preview,
            theme = theme,
            fontSize = fontSize,
            typeface = typeface,
            lineSpacingExtra = lineSpacing,
            leftMargin = margin,
            extraLeftDp = extraLeftDp,
            bold = bold,
            onClick = { onSelect(liveTarget()) },
            showLoadingHint = true,
        )

        // 底部面板：上一章 | 百分比 | 下一章
        Row(
            Modifier.fillMaxWidth().background(panelBg).padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "上一章",
                color = Color.White,
                fontSize = 16.sp,
                modifier = Modifier.clickable {
                    val t = (liveTarget() - 1).coerceIn(0, maxIndex)
                    slider = t.toFloat(); committed = t
                }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(String.format(Locale.US, "%.2f%%", percent), color = Color.White, fontSize = 16.sp)
            Text(
                "下一章",
                color = Color.White,
                fontSize = 16.sp,
                modifier = Modifier.clickable {
                    val t = (liveTarget() + 1).coerceIn(0, maxIndex)
                    slider = t.toFloat(); committed = t
                }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        // 底部面板：目标章节标题，随滑块拖动实时更新
        Text(
            targetTitle,
            color = Color.White,
            fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        )

        // 底部面板：‹ 滑块 › —— 拖动只更新章节名，松手才提交预览加载
        Row(
            Modifier.fillMaxWidth().background(panelBg).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "‹", color = Color.White, fontSize = 26.sp,
                modifier = Modifier.clickable {
                    val t = (liveTarget() - 1).coerceIn(0, maxIndex)
                    slider = t.toFloat(); committed = t
                }.padding(horizontal = 12.dp),
            )
            MonoSlider(
                value = slider,
                onValueChange = { slider = it },
                onValueChangeFinished = { committed = liveTarget() },
                valueRange = 0f..maxIndex.toFloat(),
                modifier = Modifier.weight(1f),
            )
            Text(
                "›", color = Color.White, fontSize = 26.sp,
                modifier = Modifier.clickable {
                    val t = (liveTarget() + 1).coerceIn(0, maxIndex)
                    slider = t.toFloat(); committed = t
                }.padding(horizontal = 12.dp),
            )
        }
    }
}

/**
 * 更多设置页（仿 Anyview，与主题/字体面板同构）：
 * 上半屏正文实时预览 + 下半屏深灰面板。
 * 保留左右边距、行间距、选择字体、左右手互换、音量键翻页、倒计时。
 * 左右边距/行距拖动仅实时预览；点正文预览区确认，点返回箭头取消（恢复进面板前的值）。
 * 音量键翻页、左右手互换开关点按即生效并瞬时落盘，不参与确认/取消；字体加粗已迁至「选择字体」面板。
 * 倒计时栏输入 1~100 设系统倒计时（分钟），>100 走加密口令验证后修改书架口令。
 * 已移除字体颜色、背景颜色、使用背景图片、阴影颜色、阴影大小、下划线（用户确认不需要）。
 */
@Composable
fun MoreSettingsPanel(
    theme: ReadingTheme,
    previewPage: RenderedPage?,
    typeface: Typeface,
    fontSize: Float,
    margin: Float,
    lineSpacing: Float,
    bold: Boolean = false,
    extraLeftDp: Float = 0f,
    currentFontName: String,
    volumeKeyTurn: Boolean,
    tapSwap: Boolean = false,
    onVolumeKeyChange: (Boolean) -> Unit,
    onTapSwapChange: (Boolean) -> Unit = {},
    onMarginChange: (Float) -> Unit,
    onLineSpacingChange: (Float) -> Unit,
    onSelectFont: () -> Unit,
    onCountdownSubmit: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onSearch: () -> Unit,
) {
    val context = LocalContext.current
    val versionName = remember(context) {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (e: Exception) {
            ""
        }
    }
    val panelBg = Color(0xFF333333)
    Column(modifier = Modifier.fillMaxSize().background(panelBg).navigationBarsPadding()) {
        // 顶部工具栏（深灰，无标题）：返回(取消) + 搜索
        PanelTopBar(background = panelBg, onBack = onCancel, backLabel = "取消", onSearch = onSearch)

        // 上半屏：正文实时预览（新引擎按当前参数重排），点击此区确认
        PreviewArea(
            page = previewPage,
            theme = theme,
            fontSize = fontSize,
            typeface = typeface,
            lineSpacingExtra = lineSpacing,
            leftMargin = margin,
            extraLeftDp = extraLeftDp,
            bold = bold,
            onClick = onConfirm,
        )

        // 下半屏：深灰设置面板（固定 7 行，用 Column 避免 LazyColumn 测量与组合开销）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(panelBg)
                .padding(horizontal = 16.dp, vertical = 2.dp),
        ) {
            SettingSliderRow("左右边距", margin, 0f..100f, onMarginChange)
            // 行距每 5 一档由 onLineSpacingChange 回调统一吸附（见 ReaderScreen），Slider 本身保持连续
            SettingSliderRow("行间距(%)", lineSpacing, 0f..100f, onLineSpacingChange)
            SettingTextRow("选择字体", currentFontName, onClick = onSelectFont)
            // 左右手互换：标签在左、开关在右，单行整宽，即时落盘
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("左右手互换", color = Color.White, fontSize = 15.sp)
                CompactSwitch(checked = tapSwap, onChange = onTapSwapChange)
            }
            // 音量键翻页：标签在左、开关在右，单行整宽
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("音量键翻页", color = Color.White, fontSize = 15.sp)
                CompactSwitch(checked = volumeKeyTurn, onChange = onVolumeKeyChange)
            }
            CountdownRow(onSubmit = onCountdownSubmit)
            // hint 与版本号合并在底部一行，版本号仍在面板底部
            Row(
                Modifier.fillMaxWidth().padding(vertical = 1.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "菜单/面板打开时音量键都可调音量",
                    color = Color(0xFF999999),
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text("v$versionName", color = Color(0xFF999999), fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

/**
 * 主题页：仿 Anyview —— 上半屏是正文实时预览（跟随当前选中主题），
 * 下半屏是深灰底色的色块面板；选中项左上角为黑色三角 + 白勾。
 * 12 套配色：9 套 Anyview 系统配色 + 3 套新增护眼配色。
 * 交互与其他面板一致：点色块只预览；点正文预览区确认；点左上返回箭头取消（恢复原主题）。
 */
@Composable
fun ThemePanel(
    themes: List<ReadingTheme>,
    selected: ReadingTheme,
    previewPage: RenderedPage?,
    typeface: Typeface,
    fontSize: Float,
    margin: Float,
    lineSpacing: Float,
    bold: Boolean = false,
    extraLeftDp: Float = 0f,
    onSelect: (ReadingTheme) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onSearch: () -> Unit,
) {
    val panelBg = Color(0xFF333333)
    Column(modifier = Modifier.fillMaxSize().background(panelBg).navigationBarsPadding()) {
        // 顶部工具栏（深灰）
        PanelTopBar(background = panelBg, onBack = onCancel, backLabel = "取消", onSearch = onSearch)

        // 上半屏：正文实时预览，背景/文字跟随当前选中主题。点击此区确认选择。
        PreviewArea(
            page = previewPage,
            theme = selected,
            fontSize = fontSize,
            typeface = typeface,
            lineSpacingExtra = lineSpacing,
            leftMargin = margin,
            extraLeftDp = extraLeftDp,
            bold = bold,
            onClick = onConfirm,
        )

        // 下半屏：深灰底色块面板，每行 4 个
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(panelBg)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (row in themes.chunked(4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { theme ->
                        ThemeSwatch(
                            theme = theme,
                            selected = theme.name == selected.name,
                            onClick = { onSelect(theme) },
                        )
                    }
                }
            }
        }
    }
}

/** 主题色块：直角方块 + 可选纹理；选中时左上角黑色三角 + 白勾。 */
@Composable
private fun ThemeSwatch(theme: ReadingTheme, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(76.dp)
            .background(theme.background)
            .clickable { onClick() },
    ) {
        // Anyview 部分系统色块带纹理（格纹 / 布纹 / 木纹）
        if (theme.pattern != ThemePattern.NONE) {
            androidx.compose.foundation.Canvas(modifier = Modifier.matchParentSize()) {
                val step = 10.dp.toPx()
                when (theme.pattern) {
                    ThemePattern.GRID -> {
                        var x = 0f; while (x < size.width) {
                            drawLine(Color(0x14000000), androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f)
                            x += step
                        }
                        var y = 0f; while (y < size.height) {
                            drawLine(Color(0x14000000), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
                            y += step
                        }
                    }
                    ThemePattern.FABRIC -> {
                        var x = 0f; while (x < size.width) {
                            drawLine(Color(0x0A000000), androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f)
                            x += 6.dp.toPx()
                        }
                        var y = 0f; while (y < size.height) {
                            drawLine(Color(0x0A000000), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
                            y += 6.dp.toPx()
                        }
                    }
                    ThemePattern.WOOD -> {
                        var y = 0f; while (y < size.height) {
                            drawLine(Color(0x1A000000), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
                            y += 9.dp.toPx()
                        }
                    }
                    else -> Unit
                }
            }
        }
        if (selected) {
            androidx.compose.foundation.Canvas(modifier = Modifier.size(22.dp).align(Alignment.TopStart)) {
                drawPath(
                    path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, 0f)
                        lineTo(0f, size.height)
                        close()
                    },
                    color = Color(0xFF222222),
                )
            }
            Text(
                "✓",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 2.dp, top = 0.dp),
            )
        }
    }
}

/**
 * 字体选择页（仿 Anyview，与主题面板同构）：
 * 上半屏正文实时预览（跟随当前预览字体/主题/字号/边距/行距/加粗），点此区确认；
 * 下半屏深灰面板列出「系统默认 + books/fonts 下的字体」，选中项显示 ✓；
 * 列表下方固定一行「字体加粗」开关，同样只预览，点正文确认，点左上返回取消。
 */
@Composable
fun FontSelectPanel(
    fonts: List<FontRepository.FontItem>,
    selectedName: String,
    previewTypeface: Typeface,
    theme: ReadingTheme,
    previewPage: RenderedPage?,
    fontSize: Float,
    margin: Float,
    lineSpacing: Float,
    bold: Boolean = false,
    extraLeftDp: Float = 0f,
    onBoldChange: (Boolean) -> Unit,
    onPreview: (FontRepository.FontItem) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onSearch: () -> Unit,
) {
    val panelBg = Color(0xFF333333)
    Column(modifier = Modifier.fillMaxSize().background(panelBg).navigationBarsPadding()) {
        // 顶部工具栏（深灰，无标题）：返回(取消) + 搜索
        PanelTopBar(background = panelBg, onBack = onCancel, backLabel = "取消", onSearch = onSearch)

        // 上半屏：正文实时预览，跟随当前预览字体/主题/字号/边距/行距（新引擎重排）。点击此区确认。
        PreviewArea(
            page = previewPage,
            theme = theme,
            fontSize = fontSize,
            typeface = previewTypeface,
            lineSpacingExtra = lineSpacing,
            leftMargin = margin,
            extraLeftDp = extraLeftDp,
            bold = bold,
            onClick = onConfirm,
        )

        // 下半屏：深灰面板，字体列表（系统默认 + 自定义字体，超出可滚动）
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(panelBg)
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            items(fonts, key = { it.displayName }) { item ->
                val selected = item.displayName == selectedName
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPreview(item) }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        item.displayName,
                        color = if (selected) Color.White else Color(0xFFBBBBBB),
                        fontSize = 16.sp,
                        maxLines = 1,
                    )
                    if (selected) Text("✓", color = Color.White, fontSize = 18.sp)
                }
            }
        }
        // 字体列表下方固定一行：字体加粗开关（只预览，随面板确认/取消）
        Row(
            Modifier
                .fillMaxWidth()
                .background(panelBg)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("字体加粗", color = Color.White, fontSize = 15.sp)
            CompactSwitch(checked = bold, onChange = onBoldChange)
        }
    }
}

/**
 * 字体页（仿 Anyview）：上半屏正文实时预览 + 底部深灰面板（小A — 滑块 — 大A）。
 * 交互：拖动滑块仅实时预览字号；点正文预览区确认；点左上返回箭头取消（恢复原字号）。
 */
@Composable
fun FontPanel(
    theme: ReadingTheme,
    previewPage: RenderedPage?,
    typeface: Typeface,
    fontSize: Float,
    margin: Float,
    lineSpacing: Float,
    bold: Boolean = false,
    extraLeftDp: Float = 0f,
    onPreview: (Float) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onSearch: () -> Unit,
) {
    val panelBg = Color(0xFF333333)
    val fontRange = 12f..36f
    // 滑块值本地保存：拖动只动滑块，松手才提交预览重排（避免拖动中反复重排整章）。
    var slider by remember(fontSize) { mutableStateOf(fontSize) }
    Column(modifier = Modifier.fillMaxSize().background(panelBg).navigationBarsPadding()) {
        // 顶部工具栏（深灰，无标题）：返回 + 搜索
        PanelTopBar(background = panelBg, onBack = onCancel, backLabel = "取消", onSearch = onSearch)

        // 上半屏：正文预览，跟随主题背景与当前字号（新引擎重排）。点击此区确认字号。
        PreviewArea(
            page = previewPage,
            theme = theme,
            fontSize = fontSize,
            typeface = typeface,
            lineSpacingExtra = lineSpacing,
            leftMargin = margin,
            extraLeftDp = extraLeftDp,
            bold = bold,
            onClick = onConfirm,
        )

        // 底部面板：A（小）— 滑块 — A（大）
        Row(
            Modifier.fillMaxWidth().background(panelBg).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "A",
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier.clickable {
                    val next = (slider - 2f).coerceIn(fontRange)
                    slider = next
                    onPreview(next)
                }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            MonoSlider(
                value = slider,
                // 12~36sp 共 25 档：steps=24（间隔数），回调再圆整杜绝浮点残留
                onValueChange = { slider = Math.round(it).toFloat().coerceIn(12f, 36f) },
                onValueChangeFinished = { onPreview(slider) },
                valueRange = fontRange,
                steps = 24,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            )
            Text(
                "A",
                color = Color.White,
                fontSize = 30.sp,
                modifier = Modifier.clickable {
                    val next = (slider + 2f).coerceIn(fontRange)
                    slider = next
                    onPreview(next)
                }.padding(horizontal = 10.dp, vertical = 2.dp),
            )
            Text(
                slider.toInt().toString(),
                color = Color(0xFFBBBBBB),
                fontSize = 14.sp,
                modifier = Modifier.width(28.dp),
            )
        }
    }
}

@Composable
private fun SettingTextRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, fontSize = 15.sp)
        Text(value, fontSize = 14.sp, color = Color(0xFFBBBBBB))
    }
}

/** 紧凑单行滑块：标签 + 圆点滑轨 + 数值，与字号/跳转滑块统一样式（B 圆点）。 */
@Composable
private fun SettingSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, color = Color.White, fontSize = 15.sp, modifier = Modifier.width(76.dp))
        MonoSlider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        // 32dp + 单行：三位数「100」在 14sp 下需约 27dp，原 24dp 会折成两行
        Text(
            value.toInt().toString(),
            fontSize = 14.sp,
            color = Color(0xFFBBBBBB),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(32.dp),
        )
    }
}

/** 紧凑开关：视觉约 46×28dp，白色圆点 + 绿色轨道，用于并排开关行。 */
@Composable
private fun CompactSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.scale(0.88f),
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = Color(0xFF4CAF50),
            uncheckedThumbColor = Color(0xFFBBBBBB),
            uncheckedTrackColor = Color(0xFF666666),
        ),
    )
}

/**
 * 倒计时栏：只收正整数、最多 8 位、默认 15。
 * 1~100 由调用方设为系统倒计时（分钟），>100 由调用方走加密口令验证后修改书架口令。
 */
@Composable
private fun CountdownRow(onSubmit: (String) -> Unit) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("15") }
    // 320dp 窄屏（内容宽 < 300dp）或大字体时收窄标签到 60dp 给提示让位，常规屏仍与上方 76dp 列对齐
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelWidth = if (maxWidth < 300.dp) 60.dp else 76.dp
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("倒计时", color = Color.White, fontSize = 14.sp, modifier = Modifier.width(labelWidth))
            // 缩短为 64dp 的无边框输入框，剩余空间让给右侧两行提醒；与「确认」等高 36dp
            Box(
                modifier = Modifier
                    .width(64.dp)
                    .height(36.dp)
                    .background(Color(0xFF444444), RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = input,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        input = when {
                            digits.isEmpty() -> ""
                            digits.all { it == '0' } -> "0"
                            else -> digits.trimStart('0').take(8)
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                Text("≤100倒计时", color = Color(0xFF999999), fontSize = 11.sp, maxLines = 1)
                Text(">100改密码", color = Color(0xFF999999), fontSize = 11.sp, maxLines = 1)
            }
            TextButton(
                onClick = {
                    val n = input.toLongOrNull()
                    if (n == null || n <= 0L) {
                        Toast.makeText(context, "请输入正整数", Toast.LENGTH_SHORT).show()
                    } else {
                        onSubmit(input)
                    }
                },
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("确认", color = Color.White, fontSize = 14.sp) }
        }
    }
}

private data class ScrollThumbState(
    val canScroll: Boolean,
    val viewport: Float,
    val thumbHeight: Float,
    val thumbY: Float,
    val maxScroll: Float,
)

/**
 * 列表 + 可拖动滚动条容器（目录页、搜索页共用）。
 * 静止 6dp / 拖动 9dp 圆角条，叠加 32dp 宽透明触控区（上下各 12dp 容错），
 * 拖动按 thumb 行程比例调用 listState.dispatchRawDelta 驱动列表。
 */
@Composable
private fun DraggableScrollbarBox(
    listState: LazyListState,
    thumbColor: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    val thumbState = remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            val first = visible.firstOrNull()
            val last = visible.lastOrNull()
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
            if (first == null || last == null || info.totalItemsCount == 0 || viewport <= 0f) {
                ScrollThumbState(false, 0f, 0f, 0f, 1f)
            } else {
                val canScroll = first.index > 0 ||
                    last.index < info.totalItemsCount - 1 ||
                    (last.offset + last.size) > info.viewportEndOffset
                val span = last.offset + last.size - first.offset
                val avgRow = if (last.index > first.index) {
                    span.toFloat() / (last.index - first.index + 1)
                } else {
                    first.size.toFloat()
                }
                val totalHeight = (avgRow * info.totalItemsCount).coerceAtLeast(viewport)
                val maxScroll = (totalHeight - viewport).coerceAtLeast(1f)
                val scrolled = (first.index * avgRow - first.offset.toFloat()).coerceIn(0f, maxScroll)
                val thumbHeight = (viewport * viewport / totalHeight).coerceAtLeast(viewport * 0.08f)
                val thumbY = (scrolled / maxScroll * (viewport - thumbHeight))
                    .coerceIn(0f, viewport - thumbHeight)
                ScrollThumbState(canScroll, viewport, thumbHeight, thumbY, maxScroll)
            }
        }
    }
    val thumb by thumbState
    Box(modifier = Modifier.fillMaxSize()) {
        content()
        if (thumb.canScroll) {
            val density = LocalDensity.current
            val thumbHeightDp = with(density) { thumb.thumbHeight.toDp() }
            val thumbYDp = with(density) { thumb.thumbY.toDp() }
            val barWidth = if (dragging) 9.dp else 6.dp
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(32.dp)
                    .offset(y = (thumbYDp - 12.dp).coerceAtLeast(0.dp))
                    .height(thumbHeightDp + 24.dp)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta ->
                            val st = thumbState.value
                            val travel = (st.viewport - st.thumbHeight).coerceAtLeast(1f)
                            listState.dispatchRawDelta(delta * st.maxScroll / travel)
                        },
                        onDragStarted = { dragging = true },
                        onDragStopped = { dragging = false },
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 2.dp)
                    .offset(y = thumbYDp)
                    .width(barWidth)
                    .height(thumbHeightDp)
                    .background(
                        thumbColor.copy(alpha = if (dragging) 0.8f else 0.5f),
                        RoundedCornerShape(barWidth / 2),
                    )
            )
        }
    }
}

/**
 * 全书搜索面板：深灰白字配色（与目录页一致），顶部搜索栏 + 结果列表。
 * 每条结果显示 (进度%) 上下文，关键词以亮红高亮，点击跳转到命中位置。
 */
@Composable
fun SearchPanel(
    hits: List<SearchHit>,
    chapters: List<ChapterInfo>,
    status: SearchStatus = SearchStatus(),
    onSearch: (String) -> Unit,
    onStop: () -> Unit = {},
    onHitClick: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val imm = remember(context) {
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    }
    // 收起软键盘：输入法未打开时为空操作，无需预先检测；清焦点避免部分输入法自动重弹
    fun hideIme() {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (view.windowToken != null) {
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }
    // 面板关闭（X / 系统返回 / 点结果跳转）时兜底收起，避免键盘残留到下一屏
    DisposableEffect(Unit) {
        onDispose { hideIme() }
    }

    var text by remember { mutableStateOf(TextFieldValue("")) }
    val focusRequester = remember { FocusRequester() }
    // 进入搜索面板即聚焦并弹出软键盘，直接可输入关键词
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        if (keyboardController != null) keyboardController.show()
        else if (view.windowToken != null) imm?.showSoftInput(view, 0)
    }
    val doSearch = {
        hideIme()
        onSearch(text.text)
    }

    // 与目录页一致的深灰底 + 白字配色：顶部深灰搜索栏 + 深灰底白字输入框 + 结果列表。
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF333333))) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF333333))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("在书籍中搜索", color = Color(0xFFAAAAAA), fontSize = 14.sp) },
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color(0xFF444444),
                    unfocusedContainerColor = Color(0xFF444444),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedPlaceholderColor = Color(0xFFAAAAAA),
                    unfocusedPlaceholderColor = Color(0xFFAAAAAA),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    errorIndicatorColor = Color.Transparent,
                    cursorColor = Color.White,
                ),
            )
            IconButton(onClick = doSearch) {
                Icon(Icons.Default.Search, contentDescription = "搜索", tint = Color.White)
            }
        }

        // 结果列表：深灰底白字，内容超出一屏时右侧显示可拖动滚动条
        val listState = rememberLazyListState()
        Column(modifier = Modifier.fillMaxSize().weight(1f)) {
            DraggableScrollbarBox(listState = listState, thumbColor = Color.White) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(hits) { _, hit ->
                        val chapterTitle = chapters.getOrNull(hit.chapterIndex)?.title
                            ?: "第 ${hit.chapterIndex + 1} 节"
                        SearchHitRow(hit = hit, chapterTitle = chapterTitle, onClick = { onHitClick(hit) })
                    }
                }
            }
        }
        // 底部状态行：流式搜索进度/停止、完成总数与软上限提示，仿 AnyView 的加载中脚视图
        val footerText = when {
            status.running -> "搜索中… 已找到 ${hits.size} 条 · 已扫描 ${String.format("%.0f", status.scannedPercent)}%"
            status.capped -> "已显示前 ${hits.size} 条，请换更精确的关键词"
            status.hasSearched -> if (hits.isEmpty()) "未找到结果" else "共 ${hits.size} 条结果"
            else -> ""
        }
        if (footerText.isNotEmpty() || status.running) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF333333))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(footerText, color = Color(0xFFBBBBBB), fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (status.running) {
                    TextButton(onClick = onStop) {
                        Text("停止", color = Color.White, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchHitRow(hit: SearchHit, chapterTitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = "$chapterTitle · (${String.format("%.2f", hit.percent)}%)",
            color = Color(0xFF64B5F6),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = buildAnnotatedString {
                val ctx = hit.context
                // C++ 返回的 matchStart/matchLen 是码点下标，Context 为 UTF-16 String，
                // 含代理对（emoji / 增补平面汉字）时必须按码点换算，否则高亮整体错位。
                val cpTotal = ctx.codePointCount(0, ctx.length)
                val cpStart = hit.matchStart.coerceIn(0, cpTotal)
                val cpEnd = (cpStart + hit.matchLen).coerceIn(cpStart, cpTotal)
                val start = ctx.offsetByCodePoints(0, cpStart)
                val end = ctx.offsetByCodePoints(0, cpEnd)
                append(ctx.substring(0, start))
                withStyle(SpanStyle(color = Color(0xFFFF7043), fontWeight = FontWeight.Bold)) {
                    append(ctx.substring(start, end))
                }
                append(ctx.substring(end))
            },
            color = Color.White,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
