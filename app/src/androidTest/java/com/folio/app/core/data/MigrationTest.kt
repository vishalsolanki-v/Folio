package com.folio.app.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Opens a database made exactly as Folio 1.0.1 made it. Room itself checks the upgraded tables when it opens. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-test.db"

    @Before @After fun clean() { context.deleteDatabase(name) }

    /** From app/schemas/…/1.json. Never change this: it is what people have on their phones. */
    private fun createVersion1() {
        context.getDatabasePath(name).parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `recent` (`uri` TEXT NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, `family` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `lastOpenedAt` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `sourceApp` TEXT, `localCopyPath` TEXT, `persisted` INTEGER NOT NULL, PRIMARY KEY(`uri`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_recent_lastOpenedAt` ON `recent` (`lastOpenedAt`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `folder` (`treeUri` TEXT NOT NULL, `name` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`treeUri`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'e1cabae6b9f7bc5c6c38befe3ebe9fdc')")
            db.execSQL("INSERT INTO recent VALUES('content://a','Book “1”.pdf','application/pdf','PDF',123456789012,1000,1,'WhatsApp','/data/copy.pdf',0)")
            db.execSQL("INSERT INTO recent VALUES('content://b','notes.md','text/markdown','MARKDOWN',-1,2000,0,NULL,NULL,1)")
            db.execSQL("INSERT INTO folder VALUES('content://tree/x','Books',5)")
            db.version = 1
        }
    }

    @Test fun everythingFrom101IsStillThere() = runTest {
        createVersion1()
        val db = FolioDatabase.create(context, name)
        try {
            assertEquals(
                listOf(
                    RecentFile("content://b", "notes.md", "text/markdown", "MARKDOWN", -1, 2000, persisted = true),
                    RecentFile("content://a", "Book “1”.pdf", "application/pdf", "PDF", 123456789012, 1000, pinned = true, sourceApp = "WhatsApp", localCopyPath = "/data/copy.pdf"),
                ),
                db.recentDao().observeAll().first(),
            )
            assertEquals(listOf(PinnedFolder("content://tree/x", "Books", 5)), db.folderDao().observeAll().first())
            assertTrue(db.readingDao().observeBookmarks("k").first().isEmpty())
            db.readingDao().upsert(Bookmark("k", 4, "", 1))
            assertEquals(listOf(4), db.readingDao().observeBookmarks("k").first().map { it.page })
        } finally {
            db.close()
        }
    }

    /** The test builds of 1.1.0 had version 2. */
    @Test fun version2KeepsItsRowsAndPlaces() = runTest {
        createVersion1()
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `bookmark` (`fileKey` TEXT NOT NULL, `page` INTEGER NOT NULL, `label` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`fileKey`, `page`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `reading` (`fileKey` TEXT NOT NULL, `page` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`fileKey`))")
            db.execSQL("INSERT INTO reading VALUES('k',7,1)")
            db.version = 2
        }
        val db = FolioDatabase.create(context, name)
        try {
            assertEquals(listOf(0 to 0, 0 to 0), db.recentDao().all().map { it.page to it.pages })
            assertEquals(7, db.readingDao().place("k")?.page)
        } finally {
            db.close()
        }
    }

    @Test fun opensAgainAfterTheUpgrade() = runTest {
        createVersion1()
        repeat(2) {
            val db = FolioDatabase.create(context, name)
            assertEquals(2, db.recentDao().all().size)
            db.close()
        }
    }
}
