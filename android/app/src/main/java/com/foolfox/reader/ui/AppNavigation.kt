package com.foolfox.reader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.foolfox.reader.data.BookEntity
import com.foolfox.reader.data.BookRepository
import com.foolfox.reader.ui.reader.ReaderScreen
import com.foolfox.reader.ui.reader.ReaderStats
import com.foolfox.reader.ui.shelf.ShelfScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 顶层导航：书架列表（含「我的」Tab）与阅读页之间的切换。 */
@Composable
fun AppNavigation() {
    var readingBook by remember { mutableStateOf<BookEntity?>(null) }
    // 当前书架仅内存保存：进入默认 books1，验证通过后切到 books2，重启应用回到 books1。
    var currentShelf by remember { mutableStateOf(BookRepository.SHELF_BOOKS1) }

    // 章节解析规则修复后，按绝对字符偏移把旧进度映射到新章节索引（各只执行一次）。
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val repo = BookRepository(context)
        withContext(Dispatchers.IO) {
            repo.migrateProgressChapters()
            repo.migrateTxtBlankTitleProgress()
        }
    }

    // —— 阅读统计：双状态驱动 ——
    // 状态1：是否在阅读页。用 readingBook != null 作 key，切书（书A→书B）时布尔值不变，
    // 不会重新触发，因此「本次」连续累计不中断；只有从书架进书 / 返回书架才切换。
    val inReader = readingBook != null
    LaunchedEffect(inReader) {
        ReaderStats.setReader(inReader, context)
    }

    // 状态2：是否前台。跟随 Activity 生命周期，切后台/锁屏暂停并结算，回前台恢复。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> ReaderStats.setForeground(true, context)
                Lifecycle.Event.ON_PAUSE -> ReaderStats.setForeground(false, context)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ReaderStats.setForeground(false, context)
        }
    }

    val book = readingBook
    if (book != null) {
        // 每本书独立 ViewModelStore：退出阅读页立即 clear() 触发 onCleared()（落盘进度、取消任务、反注册缓存），
        // 避免按 book.id 的实例常驻 Activity ViewModelStore，每读一本累积一份章节正文 LRU。
        val readerStore = remember(book.id) { ViewModelStore() }
        DisposableEffect(readerStore) {
            onDispose { readerStore.clear() }
        }
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = readerStore
            },
        ) {
            ReaderScreen(book = book, onBack = { readingBook = null })
        }
    } else {
        ShelfScreen(
            currentShelf = currentShelf,
            onShelfChange = { currentShelf = it },
            onOpenBook = { readingBook = it },
        )
    }
}
