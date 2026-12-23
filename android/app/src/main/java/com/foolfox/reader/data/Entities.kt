package com.foolfox.reader.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 书籍。path 为相对所属书架根的路径（含子文件夹），用于精确定位。 */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String,
    val relativePath: String,   // 相对所属书架根的路径，如 "小说/第一章.txt"
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L,
    val shelf: String = "books1", // 所属书架：books1 | books2
)

/** 阅读进度（每本书一条）。 */
@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val bookId: Long,
    val chapterIndex: Int,
    val charOffset: Long,
    val percent: Float = 0f,
    val updatedAt: Long = System.currentTimeMillis(),
)
