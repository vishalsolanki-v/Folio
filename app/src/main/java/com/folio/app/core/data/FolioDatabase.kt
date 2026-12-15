package com.folio.app.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [RecentFile::class, PinnedFolder::class, Bookmark::class, ReadingPlace::class], version = 2, exportSchema = true)
abstract class FolioDatabase : RoomDatabase() {
    abstract fun recentDao(): RecentDao
    abstract fun folderDao(): PinnedFolderDao
    abstract fun readingDao(): ReadingDao

    companion object {
        /** Bookmarks and reading places. Only adds tables: Recents and folders are not touched. */
        private val ADD_READING = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `bookmark` (`fileKey` TEXT NOT NULL, `page` INTEGER NOT NULL, `label` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`fileKey`, `page`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `reading` (`fileKey` TEXT NOT NULL, `page` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`fileKey`))")
            }
        }

        fun create(context: Context, name: String = "folio.db"): FolioDatabase =
            Room.databaseBuilder(context, FolioDatabase::class.java, name).addMigrations(ADD_READING).build()
    }
}
