package com.foolfox.reader.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookEntity::class,
        ProgressEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun progressDao(): ProgressDao

    companion object {
        /** v1 -> v2：books 表新增 shelf 列，老数据全部归入 books1。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN shelf TEXT NOT NULL DEFAULT 'books1'")
            }
        }

        /**
         * v2 -> v3：删除 bookmarks / settings 表；books 表删除 format/encoding/category 三列。
         * SQLite 不支持 DROP COLUMN（旧版本），采用重建表方式，保留全部有效数据。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS bookmarks")
                db.execSQL("DROP TABLE IF EXISTS settings")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS books_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        title TEXT NOT NULL,
                        author TEXT NOT NULL,
                        relativePath TEXT NOT NULL,
                        addedAt INTEGER NOT NULL,
                        lastReadAt INTEGER NOT NULL,
                        shelf TEXT NOT NULL DEFAULT 'books1'
                    )""".trimIndent()
                )
                db.execSQL(
                    """INSERT INTO books_new (id, title, author, relativePath, addedAt, lastReadAt, shelf)
                       SELECT id, title, author, relativePath, addedAt, lastReadAt,
                              COALESCE(shelf, 'books1') FROM books""".trimIndent()
                )
                db.execSQL("DROP TABLE books")
                db.execSQL("ALTER TABLE books_new RENAME TO books")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "reader.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
    }
}
