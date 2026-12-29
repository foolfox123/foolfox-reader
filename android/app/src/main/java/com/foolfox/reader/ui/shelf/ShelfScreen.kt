package com.foolfox.reader.ui.shelf

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import java.text.Collator
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import com.foolfox.reader.R
import com.foolfox.reader.data.BookEntity
import com.foolfox.reader.data.BookRepository
import com.foolfox.reader.ui.reader.ProgressFlushTracker

@Composable
fun ShelfScreen(
    currentShelf: String = BookRepository.SHELF_BOOKS1,
    onShelfChange: (String) -> Unit = {},
    onOpenBook: (BookEntity) -> Unit,
) {
    val context = LocalContext.current
    val vm: ShelfViewModel = viewModel(factory = ShelfViewModel.Factory(context))
    val allBooks by vm.books.collectAsState()
    val allProgress by vm.progress.collectAsState()
    val progressMap = remember(allProgress) { allProgress.associateBy { it.bookId } }
    // 排序：已读(lastReadAt>0)按阅读时间新→旧；未读放最后，按清洗后书名拼音首字母升序(A→Z)。
    val pinyinCollator = remember { Collator.getInstance(Locale.CHINA) }
    val books = remember(allBooks, currentShelf, pinyinCollator) {
        val inShelf = allBooks.filter { it.shelf == currentShelf }
        val read = inShelf.filter { it.lastReadAt > 0L }.sortedByDescending { it.lastReadAt }
        val unread = inShelf.filter { it.lastReadAt == 0L }
            .sortedWith(compareBy(pinyinCollator) { TitleCleaner.clean(it.title) })
        read + unread
    }
    var deleteBook by remember { mutableStateOf<BookEntity?>(null) }
    var renameBook by remember { mutableStateOf<BookEntity?>(null) }
    var showCloseDialog by remember { mutableStateOf(false) }
    var verifyTrigger by remember { mutableIntStateOf(0) }
    var treeImportState by remember { mutableStateOf<TreeImportProgress?>(null) }
    // 拉起选择器时捕获当前书架，避免选文件期间重组导致导入目标漂移
    var importTargetShelf by remember { mutableStateOf(BookRepository.SHELF_BOOKS1) }
    val importCancel = remember { AtomicBoolean(false) }
    val scope = rememberCoroutineScope()
    // 各厂商/卓易通文件选择器对 MIME 过滤支持不一，统一放行选择、在导入时严格按扩展名白名单校验。
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val result = vm.importFiles(uris, targetShelf = importTargetShelf)
            vm.scanBooks()
            val msg = buildString {
                appendImportSummary(this, result.imported, result.renamed, result.rejected, result.failed)
                if (isEmpty()) append("仅支持 TXT / EPUB / TTF / OTF / TTC")
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val collected = vm.collectTree(treeUri)
            if (collected.uris.isEmpty()) {
                Toast.makeText(
                    context,
                    collected.emptyReason ?: "所选文件夹没有可导入的文件",
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }
            importCancel.set(false)
            treeImportState = TreeImportProgress(0, collected.uris.size, "", collected.capped)
            val result = vm.importFiles(
                collected.uris,
                onProgress = { i, total, name ->
                    treeImportState = TreeImportProgress(i, total, name, collected.capped)
                },
                shouldCancel = { importCancel.get() },
                targetShelf = importTargetShelf,
            )
            treeImportState = null
            vm.scanBooks()
            val msg = buildString {
                appendImportSummary(this, result.imported, result.renamed, result.rejected, result.failed)
                if (result.cancelled) {
                    if (isNotEmpty()) append("，")
                    append("已取消，已完成的文件已保留")
                }
                if (collected.capped) {
                    if (isNotEmpty()) append("；")
                    append("超出单次上限（500 个文件 / 1 GB），请分批导入")
                }
                if (isEmpty()) append("仅支持 TXT / EPUB / TTF / OTF / TTC")
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ShelfWoodBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        ShelfTopBar(
            shelf = currentShelf,
            onPickFiles = { importTargetShelf = currentShelf; importLauncher.launch(arrayOf("*/*")) },
            onPickFolder = { importTargetShelf = currentShelf; treeLauncher.launch(null) },
            onTitleClick = {
                if (currentShelf == BookRepository.SHELF_BOOKS1) {
                    verifyTrigger++
                } else {
                    onShelfChange(BookRepository.SHELF_BOOKS1)
                }
            },
            onCloseRequest = { showCloseDialog = true },
        )
        if (books.isEmpty()) {
            EmptyShelfHint(shelf = currentShelf)
        } else {
            // 窄屏（<400dp）保持 3 列；≥400dp 显示 4 列、≥800dp 显示 5 列，避免格子被拉得过大
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val columns = when {
                    maxWidth >= 800.dp -> 5
                    maxWidth >= 400.dp -> 4
                    else -> 3
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(books, key = { it.id }) { book ->
                        val target = if (currentShelf == BookRepository.SHELF_BOOKS1) {
                            BookRepository.SHELF_BOOKS2
                        } else {
                            BookRepository.SHELF_BOOKS1
                        }
                        // 深棕不透明格子盖住浅木底，格间 8dp 露出底色即浅木隔板
                        ShelfCellBox {
                            BookCard(
                                book = book,
                                percent = progressMap[book.id]?.percent ?: 0f,
                                onClick = { onOpenBook(book) },
                                onRename = { renameBook = book },
                                onDelete = { deleteBook = book },
                                onMove = {
                                    scope.launch {
                                        val ok = vm.move(book, target)
                                        Toast.makeText(
                                            context,
                                            if (ok) "已移动到 $target（源文件同步移动）" else "移动失败",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                            )
                        }
                    }
                    // 只补齐最后一行空位：纯装饰深棕格子，不可点击，高度与有书格子严格一致
                    val emptyCells = (columns - books.size % columns) % columns
                    items(emptyCells, key = { "empty_$it" }) {
                        ShelfCellBox { }
                    }
                }
            }
        }
    }

    deleteBook?.let { book ->
        AlertDialog(
            onDismissRequest = { deleteBook = null },
            title = { Text("删除书籍") },
            text = { Text("确定删除《${TitleCleaner.clean(book.title)}》吗？\n源 TXT 文件也会一并删除，此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(book)
                    deleteBook = null
                    Toast.makeText(context, "已删除《${TitleCleaner.clean(book.title)}》及其源文件", Toast.LENGTH_SHORT).show()
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteBook = null }) { Text("取消") } },
        )
    }

    renameBook?.let { book ->
        RenameDialog(
            book = book,
            onDismiss = { renameBook = null },
            onConfirm = { title ->
                scope.launch {
                    val ok = vm.rename(book, title)
                    Toast.makeText(
                        context,
                        if (ok) "已重命名（源文件同步改名）" else "重命名失败（名称无效或同名文件已存在）",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                renameBook = null
            },
        )
    }

    if (showCloseDialog) {
        AlertDialog(
            onDismissRequest = { showCloseDialog = false },
            title = { Text("关闭应用") },
            text = { Text("确定要关闭应用吗？") },
            confirmButton = {
                TextButton(onClick = {
                    showCloseDialog = false
                    // 同步等待尚未完成的进度写盘（最多 500ms），避免 exitProcess 丢最后进度与已读时间
                    runBlocking { withTimeoutOrNull(500L) { ProgressFlushTracker.awaitAll() } }
                    (context as? Activity)?.finishAndRemoveTask()
                    exitProcess(0)
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showCloseDialog = false }) { Text("取消") } },
        )
    }

    treeImportState?.let { st ->
        AlertDialog(
            onDismissRequest = { importCancel.set(true) },
            title = { Text("正在导入") },
            text = {
                Column {
                    Text("正在导入 ${st.current}/${st.total}：${st.name}", fontSize = 14.sp)
                    if (st.capped) {
                        Text(
                            "文件夹超出单次上限，仅导入前 ${st.total} 个文件",
                            fontSize = 12.sp,
                            color = Color(0xFF999999),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { importCancel.set(true) }) { Text("取消") } },
            dismissButton = null,
        )
    }

    ShelfAuthGate(
        trigger = verifyTrigger,
        onVerified = { onShelfChange(BookRepository.SHELF_BOOKS2) },
    )
}

private data class TreeImportProgress(
    val current: Int,
    val total: Int,
    val name: String,
    val capped: Boolean,
)

private fun appendImportSummary(
    sb: StringBuilder,
    imported: Int,
    renamed: Int,
    rejected: Int,
    failed: Int,
) {
    if (imported > 0) {
        sb.append("已导入 $imported 个文件")
        if (renamed > 0) sb.append("（$renamed 个自动改名）")
    }
    if (rejected > 0) {
        if (sb.isNotEmpty()) sb.append("，")
        sb.append("$rejected 个格式不支持")
    }
    if (failed > 0) {
        if (sb.isNotEmpty()) sb.append("，")
        sb.append("$failed 个导入失败")
    }
}

/**
 * 统一书格容器：深棕底 + 固定高度，有书格子与末尾补空位共用，保证行底边严格齐平。
 * 上留白 16dp、下留白 4dp，让「封面 + 进度行」整体轻度下沉，像书立在隔板上。
 * 高度构成：封面高(0.8×列宽 / 0.72) + 进度行 16dp + 上 16dp + 下 4dp。
 */
@Composable
private fun ShelfCellBox(content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(ShelfCellBg),
    ) {
        val coverHeight = maxWidth * 0.8f / 0.72f
        val cellHeight = coverHeight + 36.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(cellHeight)
                .padding(top = 16.dp, bottom = 4.dp),
            content = content,
        )
    }
}

@Composable
private fun ShelfTopBar(
    shelf: String,
    onPickFiles: () -> Unit,
    onPickFolder: () -> Unit,
    onTitleClick: () -> Unit,
    onCloseRequest: () -> Unit,
) {
    val label = if (shelf == BookRepository.SHELF_BOOKS2) "我的书架" else "书架"
    var addMenuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF7D5532)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCloseRequest) {
            Icon(Icons.Default.Close, contentDescription = "关闭应用", tint = Color(0xFFFFF0D8))
        }
        Text(
            label,
            color = Color(0xFFFFF0D8),
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).clickable(onClick = onTitleClick),
            textAlign = TextAlign.Center,
        )
        Box {
            IconButton(onClick = { addMenuExpanded = true }) {
                Icon(Icons.Default.Add, contentDescription = "添加书籍", tint = Color(0xFFFFF0D8))
            }
            DropdownMenu(
                expanded = addMenuExpanded,
                onDismissRequest = { addMenuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("选择文件") },
                    onClick = { addMenuExpanded = false; onPickFiles() },
                )
                DropdownMenuItem(
                    text = { Text("选择文件夹") },
                    onClick = { addMenuExpanded = false; onPickFolder() },
                )
            }
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookCard(
    book: BookEntity,
    percent: Float = 0f,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onMove: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var pressOffset by remember { mutableStateOf(Offset.Zero) }
    // 按书籍相对路径哈希固定封面：同一本书（路径不变）永远同一张图，
    // 离开页面/滚动复用/删书重扫回来都不变，不依赖会变化的 book.id。
    val coverRes = COVER_RES_IDS[(book.relativePath.hashCode() and Int.MAX_VALUE) % COVER_RES_IDS.size]
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { onClick() },
                        onLongPress = { offset ->
                            pressOffset = offset
                            menuExpanded = true
                        },
                    )
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .align(Alignment.CenterHorizontally)
                    .aspectRatio(0.72f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFFFFFDF7)),
            ) {
                Image(
                    painter = painterResource(coverRes),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Text(
                    TitleCleaner.clean(book.title),
                    fontSize = 13.sp,
                    // 压紧书名行间净空（默认行高约 1.4×字号，净空约 5.2sp → 2.0sp）
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    color = Color(0xFF333333),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 14.dp)
                        .align(Alignment.TopCenter),
                )
            }
            Box(modifier = Modifier.fillMaxWidth(0.8f).align(Alignment.CenterHorizontally)) {
                DotProgress(percent = percent)
            }
        }
        // 锚点放在长按位置，DropdownMenu 默认出现在锚点下方，即点击处附近
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(pressOffset.x.roundToInt(), pressOffset.y.roundToInt())
                }
                .size(1.dp),
        ) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(text = { Text("重命名") }, onClick = { onRename(); menuExpanded = false })
                DropdownMenuItem(text = { Text("删除") }, onClick = { onDelete(); menuExpanded = false })
                DropdownMenuItem(text = { Text("移动") }, onClick = { onMove(); menuExpanded = false })
            }
        }
    }
}

@Composable
private fun DotProgress(percent: Float) {
    Row(modifier = Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1f)) {
            repeat(10) { i ->
                val filled = percent >= (i + 1) * 10f
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .padding(end = 1.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (filled) Color(0xFF1976D2) else Color(0xFFCCCCCC))
                )
            }
        }
        Text(String.format(Locale.US, "%.2f%%", percent), fontSize = 11.sp, color = Color.Gray)
    }
}

@Composable
private fun EmptyShelfHint(shelf: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            if (shelf == BookRepository.SHELF_BOOKS1) {
                "点右上角 + 导入书籍或字体\n支持 TXT / EPUB / TTF / OTF / TTC\n也可放入 Android/data/com.foolfox.reader/files/books1"
            } else {
                "点右上角 + 导入书籍\n或放入 Android/data/com.foolfox.reader/files/books2"
            },
            textAlign = TextAlign.Center,
            color = Color(0xFF6B4423),
            fontSize = 14.sp,
            lineHeight = 22.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xEEF5E6CC))
                .padding(16.dp),
        )
    }
}

@Composable
private fun RenameDialog(book: BookEntity, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(book.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("书名") },
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 书架内容区浅木底色：格间露出即浅木隔板（纯色，无图片开销）。 */
private val ShelfWoodBg = Color(0xFFC49C6E)
/** 书格子深棕底：不透明盖住浅木底，与隔板形成深浅对比。 */
private val ShelfCellBg = Color(0xFF6B4423)

/** 书架封面背景图（来自 E:/1/pic，已放入 res/drawable-nodpi）。 */
private val COVER_RES_IDS = listOf(
    R.drawable.cover_1, R.drawable.cover_2, R.drawable.cover_3,
    R.drawable.cover_4, R.drawable.cover_5, R.drawable.cover_6,
    R.drawable.cover_7, R.drawable.cover_8, R.drawable.cover_9,
    R.drawable.cover_10,
)
