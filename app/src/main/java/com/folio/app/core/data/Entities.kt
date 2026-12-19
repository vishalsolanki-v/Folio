package com.folio.app.core.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One file in Recents (plan §4.7). [family] is a FileFamily name. */
@Entity(tableName = "recent", indices = [Index("lastOpenedAt")])
data class RecentFile(
    @PrimaryKey val uri: String,
    val name: String,
    val mime: String,
    val family: String,
    val sizeBytes: Long,
    val lastOpenedAt: Long,
    val pinned: Boolean = false,
    val sourceApp: String? = null,
    /** Private copy for temporarily shared files, see LocalCopies. */
    val localCopyPath: String? = null,
    /** We hold a persisted URI permission for [uri]. */
    val persisted: Boolean = false,
    /** Where a PDF or presentation was left (0-based), and how many pages it has; 0 for anything else. For the widget. */
    @ColumnInfo(defaultValue = "0") val page: Int = 0,
    @ColumnInfo(defaultValue = "0") val pages: Int = 0,
)

@Entity(tableName = "folder")
data class PinnedFolder(
    @PrimaryKey val treeUri: String,
    val name: String,
    val addedAt: Long,
)

/** A page the user marked. [fileKey] is a FileKey; [page] counts from 0; [label] is empty until they name it. */
@Entity(tableName = "bookmark", primaryKeys = ["fileKey", "page"])
data class Bookmark(
    val fileKey: String,
    val page: Int,
    val label: String,
    val addedAt: Long,
)

/** Where a document was left. The first page has no row. */
@Entity(tableName = "reading")
data class ReadingPlace(
    @PrimaryKey val fileKey: String,
    val page: Int,
    val updatedAt: Long,
)
