package com.folio.app.core.data

import com.folio.app.core.files.FileKey
import java.io.FileInputStream
import android.os.Build
import com.folio.app.core.files.LocalCopies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Recents, pinned files and added folders, plus the limits from plan §4.7:
 * at most [maxRows] recents, and persisted URI grants (recents + folders) kept under [persistedBudget],
 * because Android silently drops the oldest grants past 128 (API < 30) / 512.
 */
class Library(
    private val recents: RecentDao,
    private val folders: PinnedFolderDao,
    private val copies: LocalCopies,
    /** Releases our persisted permission for a URI string. */
    private val releasePermission: (String) -> Unit,
    private val persistedBudget: Int = defaultPersistedBudget(),
    private val maxRows: Int = 500,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Space the private copies may take, from Settings. */
    private val copiesLimitBytes: suspend () -> Long = { LocalCopies.MAX_TOTAL_BYTES },
) {
    companion object {
        fun defaultPersistedBudget(): Int = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) 100 else 450
    }

    fun observeRecents(): Flow<List<RecentFile>> = recents.observeAll()

    /** What "Continue reading" opens, or null when there is nothing to continue. */
    fun observeLastRead(): Flow<RecentFile?> = recents.observeLastRead()

    /** Remembers the page a document in Recents is at (0-based). */
    suspend fun setPlace(uri: String, page: Int, pages: Int) = recents.setPlace(uri, page, pages)

    fun observeFolders(): Flow<List<PinnedFolder>> = folders.observeAll()

    /**
     * Records that [file] was just opened. Keeps its pinned state and any earlier copy or grant.
     * Returns the URI of the row that now stands for it, which is another URI when [file] only has temporary access
     * and the same file is already here with lasting access.
     */
    suspend fun recordOpen(file: RecentFile): String {
        val existing = recents.get(file.uri)
        // One file can arrive under several URIs (e.g. two forms from the Downloads provider). Keep only one row; it
        // inherits a pin. shortcut: matches on name + size + type, so two distinct identical-looking files share a row.
        val duplicates = if (file.sizeBytes < 0) emptyList()
        else recents.sameFileOtherUri(file.uri, file.name, file.sizeBytes, file.mime).filterNot { differs(it, file) }
        // A lasting grant can't be taken again later, so it is never given up for a row that doesn't hold one.
        val lasting = file.persisted || existing?.persisted == true
        val keeper = if (lasting) null else duplicates.filter { it.persisted }.maxByOrNull { it.pinned }
        if (keeper != null && existing == null) {
            duplicates.filter { it != keeper }.forEach { forget(it) }
            val copy = copies.move(file.uri, keeper.uri, keeper.name) // stands in if the original is ever deleted
            recents.upsert(
                keeper.copy(
                    lastOpenedAt = clock(),
                    pinned = file.pinned || duplicates.any { it.pinned },
                    sourceApp = keeper.sourceApp ?: file.sourceApp,
                    localCopyPath = copy?.path ?: keeper.localCopyPath,
                ),
            )
            enforceLimits()
            return keeper.uri
        }
        duplicates.filter { lasting || !it.persisted }.forEach { forget(it) }
        recents.upsert(
            file.copy(
                lastOpenedAt = clock(),
                pinned = existing?.pinned ?: (file.pinned || duplicates.any { it.pinned }),
                sourceApp = file.sourceApp ?: existing?.sourceApp,
                localCopyPath = file.localCopyPath ?: existing?.localCopyPath,
                persisted = lasting,
                page = existing?.page ?: 0,
                pages = existing?.pages ?: 0,
            ),
        )
        enforceLimits()
        return file.uri
    }

    /** Two files can share a name and a size. When both copies are here that can be seen, and neither may be lost. */
    private suspend fun differs(a: RecentFile, b: RecentFile): Boolean {
        if (a.localCopyPath == null) return false
        if (b.localCopyPath == null) return !b.persisted // can't tell, and the copy may be all that is left of the other one
        return withContext(Dispatchers.IO) {
            fun key(path: String) = runCatching { FileInputStream(path).use { FileKey.of(it.channel) } }.getOrNull()
            val known = key(a.localCopyPath)
            known != null && known != key(b.localCopyPath)
        }
    }

    suspend fun setPinned(uri: String, pinned: Boolean) = recents.setPinned(uri, pinned)

    suspend fun setPinnedAll(uris: Collection<String>, pinned: Boolean) {
        uris.forEach { setPinned(it, pinned) }
    }

    /** Removes from Recents, dropping its private copy and permission. */
    suspend fun remove(uri: String) {
        recents.get(uri)?.let { forget(it) }
    }

    suspend fun removeAll(uris: Collection<String>) {
        uris.forEach { remove(it) }
    }

    /** Follows a renamed file. [persisted]: Folio holds a lasting grant for [newUri] (see Sharing.renameFile). */
    suspend fun rename(oldUri: String, newName: String, newUri: String, persisted: Boolean) {
        if (oldUri == newUri) return recents.rename(oldUri, newName)
        val old = recents.get(oldUri) ?: return
        val copy = withContext(Dispatchers.IO) {
            if (old.persisted) releasePermission(oldUri)
            copies.move(oldUri, newUri, newName)
        }
        recents.moveTo(oldUri, newUri, newName, persisted, copy?.path)
    }

    /** "Clear recents and copies" in Settings. Folders stay. */
    suspend fun clearRecents() {
        recents.all().filter { it.persisted }.forEach { releasePermission(it.uri) }
        recents.deleteAll()
        withContext(Dispatchers.IO) { copies.clear() }
    }

    suspend fun addFolder(folder: PinnedFolder) {
        folders.upsert(folder)
        enforceLimits()
    }

    suspend fun removeFolder(treeUri: String) {
        releasePermission(treeUri)
        folders.delete(treeUri)
    }

    suspend fun enforceLimits() {
        recents.unpinnedBeyond(maxOf(0, maxRows - recents.pinnedCount())).forEach { forget(it) }

        val over = recents.persistedCount() + folders.count() - persistedBudget
        if (over > 0) {
            recents.oldestPersistedUnpinned(over).forEach { row ->
                releasePermission(row.uri)
                // Without the grant the row only stays useful if a private copy can stand in for it.
                if (row.localCopyPath != null && File(row.localCopyPath).exists()) recents.clearPersisted(row.uri)
                else forget(row.copy(persisted = false))
            }
        }

        copies.evict(keep = recents.all().filter { it.pinned }.map { it.uri }.toSet(), maxTotalBytes = copiesLimitBytes())
    }

    private suspend fun forget(row: RecentFile) {
        if (row.persisted) releasePermission(row.uri)
        withContext(Dispatchers.IO) { copies.delete(row.uri) }
        recents.delete(row.uri)
    }
}
