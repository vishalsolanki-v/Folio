package com.folio.app.core.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentDao {
    @Query("SELECT * FROM recent ORDER BY lastOpenedAt DESC")
    fun observeAll(): Flow<List<RecentFile>>

    @Query("SELECT * FROM recent WHERE uri = :uri")
    suspend fun get(uri: String): RecentFile?

    @Upsert
    suspend fun upsert(file: RecentFile)

    @Query("UPDATE recent SET pinned = :pinned WHERE uri = :uri")
    suspend fun setPinned(uri: String, pinned: Boolean)

    /** Does nothing when the file isn't in Recents. */
    @Query("UPDATE recent SET page = :page, pages = :pages WHERE uri = :uri")
    suspend fun setPlace(uri: String, page: Int, pages: Int)

    /** The document opened last that has more than one page. */
    @Query("SELECT * FROM recent WHERE pages > 1 ORDER BY lastOpenedAt DESC LIMIT 1")
    fun observeLastRead(): Flow<RecentFile?>

    @Query("UPDATE recent SET persisted = 0 WHERE uri = :uri")
    suspend fun clearPersisted(uri: String)

    @Query("DELETE FROM recent WHERE uri = :uri")
    suspend fun delete(uri: String)

    @Query("UPDATE recent SET name = :newName WHERE uri = :uri")
    suspend fun rename(uri: String, newName: String)

    /** Moves a row to [newUri], merging it into any row already there. [persisted] is about [newUri], not the old one. */
    @Transaction
    suspend fun moveTo(oldUri: String, newUri: String, newName: String, persisted: Boolean, localCopyPath: String?) {
        val previous = get(oldUri) ?: return
        val destination = get(newUri)
        delete(oldUri)
        upsert(
            (destination ?: previous).copy(
                uri = newUri,
                name = newName,
                pinned = previous.pinned || destination?.pinned == true,
                sourceApp = destination?.sourceApp ?: previous.sourceApp,
                localCopyPath = localCopyPath ?: destination?.localCopyPath,
                persisted = persisted,
                page = previous.page,
                pages = previous.pages,
            ),
        )
    }

    /** Rows that look like the same file reached through another URI. */
    @Query("SELECT * FROM recent WHERE name = :name AND sizeBytes = :sizeBytes AND mime = :mime AND uri != :uri")
    suspend fun sameFileOtherUri(uri: String, name: String, sizeBytes: Long, mime: String): List<RecentFile>

    @Query("SELECT * FROM recent")
    suspend fun all(): List<RecentFile>

    @Query("DELETE FROM recent")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM recent WHERE pinned = 1")
    suspend fun pinnedCount(): Int

    /** Unpinned rows beyond the newest [keep], oldest last. These are the ones to trim. */
    @Query("SELECT * FROM recent WHERE pinned = 0 ORDER BY lastOpenedAt DESC LIMIT -1 OFFSET :keep")
    suspend fun unpinnedBeyond(keep: Int): List<RecentFile>

    @Query("SELECT COUNT(*) FROM recent WHERE persisted = 1")
    suspend fun persistedCount(): Int

    /** Oldest unpinned rows that hold a persisted permission, oldest first. */
    @Query("SELECT * FROM recent WHERE persisted = 1 AND pinned = 0 ORDER BY lastOpenedAt ASC LIMIT :limit")
    suspend fun oldestPersistedUnpinned(limit: Int): List<RecentFile>
}

@Dao
interface PinnedFolderDao {
    @Query("SELECT * FROM folder ORDER BY addedAt ASC")
    fun observeAll(): Flow<List<PinnedFolder>>

    @Upsert
    suspend fun upsert(folder: PinnedFolder)

    @Query("DELETE FROM folder WHERE treeUri = :treeUri")
    suspend fun delete(treeUri: String)

    @Query("SELECT COUNT(*) FROM folder")
    suspend fun count(): Int
}

@Dao
interface ReadingDao {
    @Query("SELECT * FROM bookmark WHERE fileKey = :fileKey ORDER BY page")
    fun observeBookmarks(fileKey: String): Flow<List<Bookmark>>

    @Query("SELECT * FROM bookmark WHERE fileKey = :fileKey AND page = :page")
    suspend fun bookmark(fileKey: String, page: Int): Bookmark?

    /** Returns the bookmark it removed, or null when it added one. */
    @Transaction
    suspend fun toggleBookmark(fresh: Bookmark): Bookmark? {
        val existing = bookmark(fresh.fileKey, fresh.page)
        if (existing == null) addBookmark(fresh) else deleteBookmark(fresh.fileKey, fresh.page)
        return existing
    }

    /** Does nothing when the page already has one, so its name stays. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addBookmark(bookmark: Bookmark)

    @Upsert
    suspend fun upsert(bookmark: Bookmark)

    @Query("UPDATE bookmark SET label = :label WHERE fileKey = :fileKey AND page = :page")
    suspend fun nameBookmark(fileKey: String, page: Int, label: String)

    @Query("DELETE FROM bookmark WHERE fileKey = :fileKey AND page = :page")
    suspend fun deleteBookmark(fileKey: String, page: Int)

    @Query("SELECT * FROM reading WHERE fileKey = :fileKey")
    suspend fun place(fileKey: String): ReadingPlace?

    @Upsert
    suspend fun upsert(place: ReadingPlace)

    @Query("DELETE FROM reading WHERE fileKey = :fileKey")
    suspend fun deletePlace(fileKey: String)

    @Query("DELETE FROM reading WHERE fileKey NOT IN (SELECT fileKey FROM reading ORDER BY updatedAt DESC LIMIT :keep)")
    suspend fun trimPlaces(keep: Int)

    @Query("DELETE FROM reading")
    suspend fun deletePlaces()
}
