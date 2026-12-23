package com.foolfox.reader.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    // 排序由 ShelfScreen 按已读时间 + 书名拼音在 Kotlin 端完成，SQL 不再重复排序
    @Query("SELECT * FROM books")
    fun allBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE shelf = :shelf")
    suspend fun allBooksOnceInShelf(shelf: String): List<BookEntity>

    @Query("SELECT * FROM books WHERE id = :id LIMIT 1")
    suspend fun byId(id: Long): BookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(book: BookEntity): Long

    @Delete
    suspend fun delete(book: BookEntity)

    @Query("UPDATE books SET title = :title, relativePath = :path WHERE id = :id")
    suspend fun renameWithPath(id: Long, title: String, path: String)

    @Query("UPDATE books SET lastReadAt = :time WHERE id = :id")
    suspend fun touch(id: Long, time: Long = System.currentTimeMillis())

    @Query("UPDATE books SET shelf = :shelf WHERE id = :id")
    suspend fun setShelf(id: Long, shelf: String)
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM progress WHERE bookId = :bookId LIMIT 1")
    suspend fun forBook(bookId: Long): ProgressEntity?

    @Query("SELECT * FROM progress")
    fun all(): Flow<List<ProgressEntity>>

    @Query("SELECT * FROM progress")
    suspend fun allOnce(): List<ProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(progress: ProgressEntity)

    @Query("DELETE FROM progress WHERE bookId = :bookId")
    suspend fun deleteForBook(bookId: Long)
}
