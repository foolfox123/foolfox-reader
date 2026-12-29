package com.foolfox.reader.ui.shelf

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.foolfox.reader.data.BookEntity
import com.foolfox.reader.data.BookRepository
import com.foolfox.reader.data.ProgressEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ShelfViewModel(private val repo: BookRepository) : ViewModel() {

    val books: StateFlow<List<BookEntity>> = repo.books
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val progress: StateFlow<List<ProgressEntity>> = repo.progress
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch { repo.scanBooks() }
    }

    /** 重新扫描 books1/ 与 books2/，返回新增本数（供 UI 反馈）。 */
    suspend fun scanBooks(): Int = repo.scanBooks().added

    /** 从系统文件选择器导入书籍或字体，返回导入结果；书籍落入 targetShelf，字体固定 books1/fonts。 */
    suspend fun importFiles(
        uris: List<Uri>,
        onProgress: ((index: Int, total: Int, name: String) -> Unit)? = null,
        shouldCancel: (() -> Boolean)? = null,
        targetShelf: String = BookRepository.SHELF_BOOKS1,
    ): BookRepository.ImportResult = repo.importUris(uris, onProgress, shouldCancel, targetShelf)

    /** 递归收集目录树中的可导入文件 URI。 */
    fun collectTree(treeUri: Uri): BookRepository.TreeCollectResult = repo.collectTreeFiles(treeUri)

    fun delete(book: BookEntity) {
        viewModelScope.launch { repo.delete(book) }
    }

    /** 重命名：同时改源文件名，返回是否成功。 */
    suspend fun rename(book: BookEntity, title: String): Boolean = repo.rename(book, title)

    /** 把书移动到另一书架，源 txt 同步移动。返回是否成功。 */
    suspend fun move(book: BookEntity, targetShelf: String): Boolean = repo.move(book, targetShelf)

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ShelfViewModel(BookRepository(context.applicationContext)) as T
        }
    }
}
