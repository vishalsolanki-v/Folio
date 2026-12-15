package com.folio.app.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Bookmarks, and the page each document was left at. Files are known by their content (core.files.FileKey), so both
 * survive a rename, a move, or getting the same file again. No names or locations are stored.
 */
class Reading(
    private val dao: ReadingDao,
    private val maxPlaces: Int = 500,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** In page order. */
    fun bookmarks(fileKey: String): Flow<List<Bookmark>> = dao.observeBookmarks(fileKey)

    /** Keeps the name of a bookmark that is already there. */
    suspend fun addBookmark(fileKey: String, page: Int) = dao.addBookmark(Bookmark(fileKey, page, "", clock()))

    /** Adds or removes the mark on [page]. Returns the removed one, or null after adding. */
    suspend fun toggleBookmark(fileKey: String, page: Int): Bookmark? = dao.toggleBookmark(Bookmark(fileKey, page, "", clock()))

    suspend fun nameBookmark(fileKey: String, page: Int, name: String) = dao.nameBookmark(fileKey, page, name.trim().take(200).trimEnd(Char::isHighSurrogate))

    suspend fun removeBookmark(fileKey: String, page: Int) = dao.deleteBookmark(fileKey, page)

    /** Undo of [removeBookmark], with its name. */
    suspend fun restoreBookmark(bookmark: Bookmark) = dao.upsert(bookmark)

    /** 0-based, or null to start at the beginning. */
    suspend fun lastPage(fileKey: String): Int? = dao.place(fileKey)?.page

    suspend fun setLastPage(fileKey: String, page: Int) {
        if (page <= 0) return dao.deletePlace(fileKey)
        dao.upsert(ReadingPlace(fileKey, page, clock()))
        dao.trimPlaces(maxPlaces)
    }

    /** [setLastPage] for a screen that is closing and can't wait. */
    fun keepLastPage(fileKey: String, page: Int) {
        scope.launch { setLastPage(fileKey, page) }
    }

    suspend fun forgetPlaces() = dao.deletePlaces()
}
